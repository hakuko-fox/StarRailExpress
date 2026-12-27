package io.wifi.starrailexpress.backpack;

import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import io.wifi.starrailexpress.backpack.BackpackState.BalanceSet;

import java.math.BigInteger;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 本服背包快照、最后确认的基线，以及可能已提交但尚未收到回执的一批修改。 */
final class BackpackReplica {
    private static final int FORMAT = 1;
    private static final BigInteger MAX_COUNT = BigInteger.valueOf(Long.MAX_VALUE);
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
                || !Objects.equals(baseline.coinSet, current.coinSet)
                || !baseline.cardSets.equals(current.cardSets)
                || !baseline.cardReserve.equals(current.cardReserve)
                || !baseline.purchasedSkins.equals(current.purchasedSkins)
                || !baseline.appliedQueuedVtuberRewards.equals(current.appliedQueuedVtuberRewards)
                || !baseline.rewardHistory.sameResults(current.rewardHistory)
                || !baseline.cardLastUsedAt.equals(current.cardLastUsedAt)
                || baseline.customCardDailyRoleCount != current.customCardDailyRoleCount
                || baseline.customCardDailyUseDay != current.customCardDailyUseDay
                || baseline.customCardDailyUseCount != current.customCardDailyUseCount
                || !Objects.equals(baseline.customCardCooldownMinutes, current.customCardCooldownMinutes)
                || !Objects.equals(baseline.customCardRoleLastUsedAt, current.customCardRoleLastUsedAt)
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
            merged.pendingReservationId = local.pendingReservationId;
            merged.pendingFactionCard = local.pendingFactionCard;
            merged.pendingFactionCardCost = local.pendingFactionCardCost;
            merged.pendingCustomRoleId = local.pendingCustomRoleId;
            merged.pendingFactionCardTargetRoleType = local.pendingFactionCardTargetRoleType;
            merged.pendingFactionCardPreviousUsedAt = local.pendingFactionCardPreviousUsedAt;
        }
        var reset = reconcileSets(before.coinSet, local.coinSet, remote.coinSet);
        merged.coinSet = reset.latest();
        BigInteger coins = BigInteger.valueOf(remote.coinBalance()).add(BigInteger.valueOf(local.coinBalance()))
                .subtract(reset.base(BigInteger.valueOf(before.coinBalance())));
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
        coins = coins.add(VtuberRewardHistory.reconcile(before, local, merged));
        merged.writeCoinBalance(coins.max(MIN_COUNT).min(MAX_COUNT).longValue());

        // 总张数包含预留的全部卡片。两服同时取消或替换时，按实际预扣张数退回一次。
        for (FactionCardType type : FactionCardType.values()) {
            var cardReset = reconcileSets(before.cardSets.get(type), local.cardSets.get(type), remote.cardSets.get(type));
            if (cardReset.latest() != null) merged.cardSets.put(type, cardReset.latest());
            BigInteger balance = totalCards(remote, type).add(totalCards(local, type))
                    .subtract(cardReset.base(totalCards(before, type)));
            if (!before.migrated && local.migrated) {
                // 一个玩家只有一次旧通行证搬移。已提交的迁移优先，保留本服其他独立交易。
                if (remote.migrated && cardReset.superseded() == null) {
                    balance = balance.subtract(BigInteger.valueOf(local.migrationGrant.getOrDefault(type, 0L)));
                } else if (local.migrationGrant.containsKey(type)) {
                    merged.migrationGrant.put(type, local.migrationGrant.get(type));
                }
            }
            balance = balance.subtract(BigInteger.valueOf(merged.reservedCount(type)));
            merged.setCardBalance(type, balance.max(MIN_COUNT).min(MAX_COUNT).longValue());
            if (type == FactionCardType.NONE) continue;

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
        // 同日已兑现次数取较大值，再加最终保留的预约。已退款或被替换的预约不能占次数。
        long day = Math.max(local.customCardDailyUseDay, remote.customCardDailyUseDay);
        int used = Math.max(settledCustomUses(local, day), settledCustomUses(remote, day));
        merged.customCardDailyUseDay = day;
        merged.customCardDailyUseCount = used;
        if (merged.pendingCustomUseOn(day)) merged.addCustomCardDailyUse(day, 1);

        // 只重放上次确认后本地修改的设置和职业记录，保留其他服务器的独立变更。
        if (local.customCardDailyRoleCount != before.customCardDailyRoleCount) {
            merged.customCardDailyRoleCount = local.customCardDailyRoleCount;
        }
        if (!Objects.equals(local.customCardCooldownMinutes, before.customCardCooldownMinutes)) {
            merged.customCardCooldownMinutes = local.customCardCooldownMinutes;
        }
        merged.customCardRoleLastUsedAt.keySet().removeIf(id -> before.customCardRoleLastUsedAt(id) > 0L
                && local.customCardRoleLastUsedAt(id) == 0L);
        local.customCardRoleLastUsedAt.forEach((id, usedAt) -> {
            if (usedAt != before.customCardRoleLastUsedAt(id)) {
                merged.customCardRoleLastUsedAt.merge(id, usedAt, Math::max);
            }
        });
        mergeSet(merged.purchasedSkins, local.purchasedSkins, before.purchasedSkins);
        merged.skinPurchasePrices.keySet().retainAll(merged.purchasedSkins);
        mergeSet(merged.appliedQueuedVtuberRewards, local.appliedQueuedVtuberRewards, before.appliedQueuedVtuberRewards);
        merged.migrated |= local.migrated;
        if (local.rewardHistory.sameResults(before.rewardHistory) && !sameRound(local, before)
                && (sameRound(remote, before) || local.version >= remote.version)) {
            merged.lastVtuberCoinRoundId = local.lastVtuberCoinRoundId;
            merged.vtuberWinStreak = local.vtuberWinStreak;
            merged.vtuberLossStreak = local.vtuberLossStreak;
        }
        merged.version = Math.max(local.version, remote.version);
        baseline = remote;
        attempt = null;
        return merged;
    }

    private record ResetMerge(BalanceSet latest, BalanceSet superseded) {
        BigInteger base(BigInteger original) {
            // 两边都设置过绝对值时只保留较新的目标值，两边设置之后的独立收支仍然有效。
            return superseded == null ? original : BigInteger.valueOf(superseded.amount());
        }
    }

    private static ResetMerge reconcileSets(BalanceSet before, BalanceSet local, BalanceSet remote) {
        if (local == null || Objects.equals(local, before)) return new ResetMerge(remote, null);
        if (remote == null || Objects.equals(remote, before)) return new ResetMerge(local, null);
        boolean newer = local.time() > remote.time()
                || (local.time() == remote.time() && local.id().compareTo(remote.id()) > 0);
        return newer ? new ResetMerge(local, remote) : new ResetMerge(remote, local);
    }

    private static long settledUse(BackpackState state, FactionCardType type) {
        return state.pendingFactionCard == type ? state.pendingFactionCardPreviousUsedAt : state.lastUsedAt(type);
    }

    private static BigInteger totalCards(BackpackState state, FactionCardType type) {
        return BigInteger.valueOf(state.cardBalance(type)).add(BigInteger.valueOf(state.reservedCount(type)));
    }

    private static int settledCustomUses(BackpackState state, long day) {
        return Math.max(0, state.customCardDailyUses(day) - (state.pendingCustomUseOn(day) ? 1 : 0));
    }

    private static void mergeSet(Set<String> merged, Set<String> local, Set<String> before) {
        merged.removeIf(value -> before.contains(value) && !local.contains(value));
        for (String value : local) {
            if (!before.contains(value)) merged.add(value);
        }
    }

    private static boolean sameReservation(BackpackState a, BackpackState b) {
        return Objects.equals(a.pendingReservationId, b.pendingReservationId)
                && a.pendingRoleId.equals(b.pendingRoleId) && a.pendingFactionCard == b.pendingFactionCard
                && a.pendingFactionCardCost == b.pendingFactionCardCost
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
