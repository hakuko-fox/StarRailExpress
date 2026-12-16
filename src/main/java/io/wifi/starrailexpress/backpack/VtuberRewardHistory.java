package io.wifi.starrailexpress.backpack;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 连胜取决于结束时间。不同服务器的离线场次可能交错，早期收据也必须能还原。 */
final class VtuberRewardHistory {
    private static final int PAGE_SIZE = 128;
    private static final int ROUND_BYTES = Long.BYTES * 3 + Integer.BYTES + Byte.BYTES;
    private static final Comparator<Round> ORDER = Comparator.comparingLong(Round::endedAt).thenComparing(Round::id);
    private final List<String> pages = new ArrayList<>();
    private transient Set<UUID> archivedIds;
    private List<Round> rounds = new ArrayList<>();
    private int openingStreak;
    private long earned;

    private record Round(UUID id, long endedAt, int base, Boolean winner) {
        int nextStreak(int previous) {
            if (winner == null) return previous;
            int count = (int) Math.min(Integer.MAX_VALUE, (winner ? Math.max(0, previous) : Math.max(0, -previous)) + 1L);
            return winner ? count : -count;
        }

        long amount(int streak) {
            int bonus = winner == null ? 0 : streak >= 3 ? 25 : streak <= -3 ? 10 : 0;
            return (base * (100L + bonus) + 99L) / 100L;
        }
    }

    VtuberRewardHistory copy() {
        VtuberRewardHistory result = new VtuberRewardHistory();
        result.pages.addAll(pages);
        result.rounds.addAll(rounds);
        result.openingStreak = openingStreak;
        result.earned = earned;
        return result;
    }

    boolean contains(UUID id) {
        if (rounds.stream().anyMatch(round -> round.id.equals(id))) return true;
        if (pages.isEmpty()) return false;
        if (archivedIds == null) {
            archivedIds = new HashSet<>();
            for (String page : pages) readPage(page, round -> archivedIds.add(round.id));
        }
        return archivedIds.contains(id);
    }

    boolean sameResults(VtuberRewardHistory other) {
        return earned == other.earned && rounds.equals(other.rounds) && pages.equals(other.pages);
    }

    /** 每页按 UUID、结束毫秒、基础额、胜负编码。普通追加只修改尾部，跨服冲突时才展开旧页。 */
    void compact() {
        while (rounds.size() >= 2 * PAGE_SIZE) {
            ByteBuffer buffer = ByteBuffer.allocate(PAGE_SIZE * ROUND_BYTES);
            var page = rounds.subList(0, PAGE_SIZE);
            for (Round round : page) {
                buffer.putLong(round.id.getMostSignificantBits()).putLong(round.id.getLeastSignificantBits());
                buffer.putLong(round.endedAt).putInt(round.base);
                buffer.put((byte) (round.winner == null ? 0 : round.winner ? 1 : 2));
                if (archivedIds != null) archivedIds.add(round.id);
            }
            pages.add(Base64.getEncoder().encodeToString(buffer.array()));
            page.clear();
        }
    }

    private static void readPage(String page, java.util.function.Consumer<Round> accept) {
        ByteBuffer buffer = ByteBuffer.wrap(Base64.getDecoder().decode(page));
        if (buffer.remaining() != PAGE_SIZE * ROUND_BYTES) throw new IllegalArgumentException("场次记录不完整");
        while (buffer.hasRemaining()) {
            UUID id = new UUID(buffer.getLong(), buffer.getLong());
            long endedAt = buffer.getLong();
            int base = buffer.getInt();
            Boolean winner = switch (buffer.get()) {
                case 0 -> null;
                case 1 -> Boolean.TRUE;
                case 2 -> Boolean.FALSE;
                default -> throw new IllegalArgumentException("场次结果无效");
            };
            accept.accept(new Round(id, endedAt, base, winner));
        }
    }

    private List<Round> allRounds() {
        if (pages.isEmpty()) return rounds;
        List<Round> result = new ArrayList<>(pages.size() * PAGE_SIZE + rounds.size());
        for (String page : pages) readPage(page, result::add);
        result.addAll(rounds);
        return result;
    }

    private static int streak(BackpackState state) {
        return state.vtuberWinStreak > 0 ? state.vtuberWinStreak : -state.vtuberLossStreak;
    }

    private void update(BackpackState state, int streak) {
        state.vtuberWinStreak = Math.max(streak, 0);
        state.vtuberLossStreak = Math.max(-streak, 0);
        state.lastVtuberCoinRoundId = rounds.getLast().id.toString();
    }

    long add(BackpackState state, UUID id, int base, Boolean winner, long endedAt) {
        if (endedAt <= 0) {
            endedAt = System.currentTimeMillis();
            if (!rounds.isEmpty()) endedAt = Math.max(endedAt, rounds.getLast().endedAt + 1);
        }
        Round round = new Round(id, endedAt, base, winner);
        if (!rounds.isEmpty() && ORDER.compare(round, rounds.getLast()) < 0) {
            return insert(state, List.of(round));
        }
        int previous = streak(state);
        if (rounds.isEmpty()) openingStreak = previous;
        rounds.add(round);
        compact();
        int next = round.nextStreak(previous);
        long amount = round.amount(next);
        earned += amount;
        update(state, next);
        return amount;
    }

    private long replay(int count, BackpackState state) {
        int streak = openingStreak;
        long amount = 0;
        for (int i = 0; i < count; i++) {
            Round round = rounds.get(i);
            streak = round.nextStreak(streak);
            amount += round.amount(streak);
        }
        if (state != null) update(state, streak);
        return amount;
    }

    private long insert(BackpackState state, List<Round> additions) {
        if (rounds.isEmpty()) openingStreak = streak(state);
        rounds = allRounds();
        pages.clear();
        archivedIds = null;
        long previous = replay(rounds.size(), null);
        rounds.addAll(additions);
        rounds.sort(ORDER);
        long change = replay(rounds.size(), state) - previous;
        earned += change;
        compact();
        return change;
    }

    static BigInteger reconcile(BackpackState before, BackpackState local, BackpackState merged) {
        var source = local.rewardHistory;
        var baseline = before.rewardHistory;
        if (source.sameResults(baseline)) return BigInteger.ZERO;
        // 网站只改余额时可能没有旧连胜字段。没有新场次就沿用本地结算的起点。
        if (merged.rewardHistory.sameResults(baseline)
                && merged.lastVtuberCoinRoundId.equals(before.lastVtuberCoinRoundId)) {
            merged.rewardHistory = source.copy();
            merged.vtuberWinStreak = local.vtuberWinStreak;
            merged.vtuberLossStreak = local.vtuberLossStreak;
            merged.lastVtuberCoinRoundId = local.lastVtuberCoinRoundId;
            return BigInteger.ZERO;
        }
        var known = new HashSet<UUID>();
        for (Round round : baseline.allRounds()) known.add(round.id);
        for (Round round : merged.rewardHistory.allRounds()) known.add(round.id);
        List<Round> missing = new ArrayList<>();
        for (Round round : source.allRounds()) {
            String id = round.id.toString();
            if (known.add(round.id) && !merged.appliedQueuedVtuberRewards.contains(id)
                    && !merged.lastVtuberCoinRoundId.equals(id)) missing.add(round);
        }
        long change = missing.isEmpty() ? 0 : merged.rewardHistory.insert(merged, missing);
        // 普通三方合并已经包含本地获奖额。改用按结束时间去重重算的差额。
        return BigInteger.valueOf(change).subtract(BigInteger.valueOf(source.earned))
                .add(BigInteger.valueOf(baseline.earned));
    }
}
