package io.wifi.starrailexpress.backpack;

import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;

import java.math.BigInteger;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 本服背包快照、最后确认的基线，以及可能已提交但尚未收到回执的一批修改。 */
final class BackpackReplica {
    private static final int FORMAT = 1;
    private static final BigInteger MAX_COUNT = BigInteger.valueOf(Integer.MAX_VALUE);
    private static final BigInteger MIN_COUNT = BigInteger.valueOf(-Long.MAX_VALUE);

    private final int format;
    private BackpackState baseline;
    private Attempt attempt;

    BackpackReplica(BackpackState baseline) {
        this.format = FORMAT;
        this.baseline = copy(baseline);
    }

    record Attempt(String token, BackpackState sent) {
        @Override
        public BackpackState sent() {
            return copy(sent);
        }
    }

    boolean isValid() {
        if (format != FORMAT || !validSnapshot(baseline)) return false;
        if (attempt == null) return true;
        if (attempt.token == null || !validSnapshot(attempt.sent)) return false;
        try {
            return UUID.fromString(attempt.token).toString().equals(attempt.token);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static boolean validSnapshot(BackpackState snapshot) {
        // 持久化时两个快照都已 normalized；{} 或丢失计数的快照不能充当合并基线。
        if (snapshot == null || snapshot.cards == null || snapshot.purchasedSkins == null
                || snapshot.appliedQueuedVtuberRewards == null || snapshot.cardLastUsedAt == null
                || snapshot.factionCardDebts == null || snapshot.pendingFactionCard == null
                || snapshot.pendingRoleId == null || snapshot.lastVtuberCoinRoundId == null
                || snapshot.vtuberCoins < 0 || snapshot.roleChoiceCards < 0
                || snapshot.vtuberCoinDebt < 0 || snapshot.vtuberCoinReserve < 0 || snapshot.roleChoiceCardDebt < 0) return false;
        for (FactionCardType type : FactionCardType.values()) {
            if (type != FactionCardType.NONE && snapshot.cards.get(type) == null) return false;
        }
        return true;
    }

    BackpackState baseline() {
        return copy(baseline);
    }

    boolean hasAttempt() {
        return attempt != null;
    }

    Attempt beginAttempt(BackpackState current) {
        if (attempt == null) {
            attempt = new Attempt(UUID.randomUUID().toString(), copy(current));
        }
        return attempt;
    }

    void acknowledge() {
        baseline = Objects.requireNonNull(attempt, "No pending backpack write").sent;
        attempt = null;
    }

    boolean hasChanges(BackpackState current) {
        return baseline.vtuberCoins != current.vtuberCoins || baseline.vtuberCoinDebt != current.vtuberCoinDebt
                || baseline.vtuberCoinReserve != current.vtuberCoinReserve
                || baseline.roleChoiceCards != current.roleChoiceCards || baseline.roleChoiceCardDebt != current.roleChoiceCardDebt
                || !baseline.cards.equals(current.cards) || !baseline.factionCardDebts.equals(current.factionCardDebts)
                || !baseline.purchasedSkins.equals(current.purchasedSkins)
                || !baseline.appliedQueuedVtuberRewards.equals(current.appliedQueuedVtuberRewards)
                || !baseline.cardLastUsedAt.equals(current.cardLastUsedAt)
                || baseline.pendingFactionCardPreviousUsedAt != current.pendingFactionCardPreviousUsedAt
                || baseline.migrated != current.migrated || !sameReservation(baseline, current)
                || !sameRound(baseline, current);
    }

    BackpackState receive(BackpackState remote, String remoteToken, BackpackState current) {
        // 回执与背包在同一事务内写入。从已提交的快照继续，只重放它之后的本地操作。
        BackpackState before = attempt != null && attempt.token.equals(remoteToken) ? attempt.sent : baseline;
        BackpackState local = copy(current);
        remote = copy(remote);
        BackpackState merged = copy(remote);
        boolean useLocalReservation = !sameReservation(local, before)
                && (sameReservation(remote, before) || local.version >= remote.version);
        if (useLocalReservation) {
            merged.pendingRoleId = local.pendingRoleId;
            merged.pendingFactionCard = local.pendingFactionCard;
            merged.pendingCustomRoleId = local.pendingCustomRoleId;
            merged.pendingFactionCardTargetRoleType = local.pendingFactionCardTargetRoleType;
            merged.pendingFactionCardPreviousUsedAt = local.pendingFactionCardPreviousUsedAt;
        }
        BigInteger coins = BigInteger.valueOf(remote.coinBalance()).add(BigInteger.valueOf(local.coinBalance()))
                .subtract(BigInteger.valueOf(before.coinBalance()));
        // 已提交的本服购买包含在 before 中。只有两服独立新增同一权益时才撤销本服扣费。
        for (String skin : local.purchasedSkins) {
            if (before.purchasedSkins.contains(skin)) continue;
            Integer paid = local.skinPurchasePrices.get(skin);
            if (paid == null) continue;
            if (remote.purchasedSkins.contains(skin)) {
                coins = coins.add(BigInteger.valueOf(paid));
            } else {
                merged.skinPurchasePrices.put(skin, paid);
            }
        }
        merged.setCoinBalance(coins.max(MIN_COUNT).min(BigInteger.valueOf(Long.MAX_VALUE)).longValue());

        // 总张数包含预留的那一张。两个服务器同时取消或替换预留也只退还对应的一张。
        long choices = mergeCount(totalChoices(remote), totalChoices(local), totalChoices(before),
                merged.pendingRoleId.isBlank() ? 0 : 1);
        merged.roleChoiceCards = (int) Math.max(0L, choices);
        merged.roleChoiceCardDebt = Math.max(0L, -choices);
        for (FactionCardType type : FactionCardType.values()) {
            if (type == FactionCardType.NONE) continue;
            long cards = mergeCount(totalCards(remote, type), totalCards(local, type), totalCards(before, type),
                    merged.pendingFactionCard == type ? 1 : 0);
            merged.cards.put(type, (int) Math.max(0L, cards));
            if (cards < 0) merged.factionCardDebts.put(type, -cards);
            else merged.factionCardDebts.remove(type);

            // 預約時間只跟隨勝出的預約。先合併已真正使用的時間，退卡時才不會
            // 留下落選預約的冷卻，或把另一服已結算的使用紀錄清掉。
            long previous = settledUse(before, type);
            long localUse = settledUse(local, type);
            long remoteUse = settledUse(remote, type);
            long used = localUse == previous ? remoteUse : remoteUse == previous ? localUse
                    : Math.max(localUse, remoteUse);
            if (merged.pendingFactionCard == type) {
                merged.pendingFactionCardPreviousUsedAt = used;
                used = (useLocalReservation ? local : remote).lastUsedAt(type);
            }
            if (used == 0L) merged.cardLastUsedAt.remove(type);
            else merged.markUsed(type, used);
        }
        mergeSet(merged.purchasedSkins, local.purchasedSkins, before.purchasedSkins);
        merged.skinPurchasePrices.keySet().retainAll(merged.purchasedSkins);
        mergeSet(merged.appliedQueuedVtuberRewards, local.appliedQueuedVtuberRewards, before.appliedQueuedVtuberRewards);
        merged.migrated |= local.migrated;
        if (!sameRound(local, before) && (sameRound(remote, before) || local.version >= remote.version)) {
            merged.lastVtuberCoinRoundId = local.lastVtuberCoinRoundId;
            merged.vtuberWinStreak = local.vtuberWinStreak;
            merged.vtuberLossStreak = local.vtuberLossStreak;
        }
        merged.version = Math.max(local.version, remote.version);
        baseline = remote;
        attempt = null;
        return merged;
    }

    private static long settledUse(BackpackState state, FactionCardType type) {
        return state.pendingFactionCard == type ? state.pendingFactionCardPreviousUsedAt : state.lastUsedAt(type);
    }

    private static long totalCards(BackpackState state, FactionCardType type) {
        return state.cards.getOrDefault(type, 0) - state.factionCardDebts.getOrDefault(type, 0L)
                + (state.pendingFactionCard == type ? 1L : 0L);
    }

    private static long totalChoices(BackpackState state) {
        return state.roleChoiceCards - state.roleChoiceCardDebt + (state.pendingRoleId.isBlank() ? 0L : 1L);
    }

    private static long mergeCount(long remote, long local, long before, int reserved) {
        return BigInteger.valueOf(remote).add(BigInteger.valueOf(local)).subtract(BigInteger.valueOf(before))
                .subtract(BigInteger.valueOf(reserved)).max(MIN_COUNT).min(MAX_COUNT).longValue();
    }

    private static void mergeSet(Set<String> merged, Set<String> local, Set<String> before) {
        merged.removeIf(value -> before.contains(value) && !local.contains(value));
        for (String value : local) {
            if (!before.contains(value)) merged.add(value);
        }
    }

    private static boolean sameReservation(BackpackState a, BackpackState b) {
        return a.pendingRoleId.equals(b.pendingRoleId) && a.pendingFactionCard == b.pendingFactionCard
                && Objects.equals(a.pendingCustomRoleId, b.pendingCustomRoleId)
                && a.pendingFactionCardTargetRoleType == b.pendingFactionCardTargetRoleType
                && a.lastUsedAt(a.pendingFactionCard) == b.lastUsedAt(b.pendingFactionCard);
    }

    private static boolean sameRound(BackpackState a, BackpackState b) {
        return a.lastVtuberCoinRoundId.equals(b.lastVtuberCoinRoundId)
                && a.vtuberWinStreak == b.vtuberWinStreak && a.vtuberLossStreak == b.vtuberLossStreak;
    }

    private static BackpackState copy(BackpackState source) {
        BackpackState result = new BackpackState();
        result.copyFrom(source);
        return result;
    }
}
