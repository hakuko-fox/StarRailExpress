/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package io.wifi.starrailexpress.backpack;

import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 场外背包数据模型（Gson POJO）。卡牌以计数形式存储，复用通行证的 {@link FactionCardType}。
 * 序列化格式与 {@code progression} 分区里的 {@code factionCards} 字节兼容，迁移值可直接搬运。
 */
public final class BackpackState {
    public Map<FactionCardType, Integer> cards = new EnumMap<>(FactionCardType.class);
    /** 跨局 Vtuber Coin。與局內 {@code SREPlayerShopComponent} 金幣完全分離。 */
    public int vtuberCoins;
    /** 多服离线消费超出余额时，保留差额供后续收入抵扣。 */
    public long vtuberCoinDebt;
    /** 超出旧版整型余额的奖励，消费后自动回填可用余额。 */
    public long vtuberCoinReserve;
    /** 連續勝場，用於計算 VTuber Coin 連勝加成。 */
    public int vtuberWinStreak;
    /** 連續敗場，用於計算 VTuber Coin 連敗補償。 */
    public int vtuberLossStreak;
    /** 商店購買的永久皮膚權益，元素格式為 {@code skin:<type>:<id>}。 */
    public Set<String> purchasedSkins = new HashSet<>();
    /** 永久皮肤的实际成交价。旧存档没有价格时不能用当前目录价格猜测退款额。 */
    Map<String, Integer> skinPurchasePrices = new HashMap<>();
    /** 可指定下一局具體職業的自選卡數量。 */
    public int roleChoiceCards;
    public long roleChoiceCardDebt;
    /** 多服同时买到最后一张时保留超出的数量。NONE 表示自选卡。 */
    Map<FactionCardType, Long> cardReserve = new EnumMap<>(FactionCardType.class);
    public Map<FactionCardType, Long> factionCardDebts = new EnumMap<>(FactionCardType.class);
    /** 已扣除但尚未結算的自選職業 ID；空字串表示沒有預約。 */
    public String pendingRoleId = "";
    UUID pendingReservationId;
    /** 已啟用但尚未結算的陣營卡；與 pendingRoleId 互斥。 */
    public FactionCardType pendingFactionCard = FactionCardType.NONE;
    /** 预扣张数随预约持久化。没有此字段的旧预约只退一张，不回滚每日次数。 */
    int pendingFactionCardCost;
    /** Exact target of a custom faction card. Empty for faction-only cards and regular role choices. */
    public String pendingCustomRoleId = "";
    /** Cooldown timestamp to restore if the pending card is refunded. */
    public long pendingFactionCardPreviousUsedAt;
    public int pendingFactionCardTargetRoleType;
    /** 最近一次已發獎的場次 UUID，防止同一結算重複入帳。 */
    public String lastVtuberCoinRoundId = "";
    VtuberRewardHistory rewardHistory = new VtuberRewardHistory();
    public Set<String> appliedQueuedVtuberRewards = new HashSet<>();
    /** 一次性「移动」迁移守卫：通行证卡牌已搬入背包后置 true。 */
    public boolean migrated = false;
    /** 仅记录本次从旧通行证搬入的数量，不能把之后购买的卡一起去重。 */
    Map<FactionCardType, Long> migrationGrant = new EnumMap<>(FactionCardType.class);
    /** 各阵营卡最近一次成功激活的墙钟时间（epoch ms）。用于同种类使用间隔。 */
    public Map<FactionCardType, Long> cardLastUsedAt = new EnumMap<>(FactionCardType.class);
    public transient FactionCardCooldown.ClientClock cooldownClock;
    /**
     * 自定义卡每个目标职业最近一次<b>成功兑现</b>的墙钟时间（职业 ID → epoch ms）。
     * 只有使用自定义卡并在本局真正成为该职业后才写入；退卡不写入。
     */
    public Map<String, Long> customCardRoleLastUsedAt = new LinkedHashMap<>();
    /**
     * 玩家自定义卡职业冷却时长覆盖（分钟）。{@code null} 表示跟随全局配置
     * {@code customCardRoleCooldownMinutes}（默认 60 分钟）；{@code 0} 表示关闭该玩家的自定义卡冷却。
     */
    public Integer customCardCooldownMinutes = null;
    /**
     * 自定义阵营卡每日个人职业池的容量上限覆盖值。{@code 0} 表示跟随服务端全局配置
     * {@code customCardDailyRoleCount}；非 0 时按该玩家自己的上限生成今日职业池。
     */
    public int customCardDailyRoleCount = 0;
    /**
     * 自定义卡当日已使用次数与其所属自然日索引（{@link CustomCardRolePool#dayIndex}）。
     * 当日用满 {@code BackpackManager.CUSTOM_CARD_DAILY_NORMAL_USES} 次后，之后每次使用消耗翻倍；
     * 退卡时回滚，跨日自动归零。
     */
    public long customCardDailyUseDay = -1L;
    public int customCardDailyUseCount = 0;
    public long version;

    public static BackpackState createDefault() {
        BackpackState state = new BackpackState();
        for (FactionCardType type : FactionCardType.values()) {
            if (type != FactionCardType.NONE) {
                state.cards.put(type, 0);
            }
        }
        return state;
    }

    public BackpackState normalized() {
        if (cards == null) {
            cards = new EnumMap<>(FactionCardType.class);
        }
        for (FactionCardType type : FactionCardType.values()) {
            if (type != FactionCardType.NONE) {
                cards.putIfAbsent(type, 0);
            }
        }
        // 钳制负值
        cards.replaceAll((type, count) -> count == null ? 0 : Math.max(0, count));
        writeCoinBalance(coinBalance());
        vtuberWinStreak = Math.max(0, vtuberWinStreak);
        vtuberLossStreak = Math.max(0, vtuberLossStreak);
        roleChoiceCards = Math.max(0, roleChoiceCards);
        roleChoiceCardDebt = Math.max(0L, roleChoiceCardDebt);
        factionCardDebts = positiveValuesByFaction(factionCardDebts);
        migrationGrant = positiveValuesByFaction(migrationGrant);
        if (cardReserve == null) cardReserve = new EnumMap<>(FactionCardType.class);
        if (cardSets == null) cardSets = new EnumMap<>(FactionCardType.class);
        if (purchasedSkins == null) {
            purchasedSkins = new HashSet<>();
        }
        purchasedSkins.removeIf(id -> id == null || id.isBlank());
        if (skinPurchasePrices == null) skinPurchasePrices = new HashMap<>();
        skinPurchasePrices.entrySet().removeIf(entry -> !purchasedSkins.contains(entry.getKey())
                || entry.getValue() == null || entry.getValue() < 0);
        if (appliedQueuedVtuberRewards == null) {
            appliedQueuedVtuberRewards = new HashSet<>();
        }
        if (rewardHistory == null) rewardHistory = new VtuberRewardHistory();
        if (lastVtuberCoinRoundId == null) {
            lastVtuberCoinRoundId = "";
        }
        if (pendingRoleId == null) {
            pendingRoleId = "";
        }
        if (pendingFactionCard == null) {
            pendingFactionCard = FactionCardType.NONE;
        }
        if (!pendingRoleId.isBlank()) {
            pendingFactionCard = FactionCardType.NONE;
        }
        if (pendingFactionCard != FactionCardType.CUSTOM || pendingCustomRoleId == null) {
            pendingCustomRoleId = "";
        }
        pendingFactionCardCost = pendingFactionCard == FactionCardType.NONE ? 0
                : Math.clamp(pendingFactionCardCost, 0, pendingFactionCardCost());
        if (pendingRoleId.isBlank() && pendingFactionCard == FactionCardType.NONE) pendingReservationId = null;
        pendingFactionCardPreviousUsedAt = pendingFactionCard == FactionCardType.NONE
                ? 0L : Math.max(0L, pendingFactionCardPreviousUsedAt);
        cardLastUsedAt = positiveValuesByFaction(cardLastUsedAt);
        for (FactionCardType type : FactionCardType.values()) {
            setCardBalance(type, cardBalance(type));
        }
        customCardRoleLastUsedAt = normalizeRoleLastUsedAt(customCardRoleLastUsedAt);
        if (customCardCooldownMinutes != null) {
            customCardCooldownMinutes = Math.max(0,
                    Math.min(FactionCardCooldown.MAX_CUSTOM_CARD_COOLDOWN_MINUTES, customCardCooldownMinutes));
        }
        customCardDailyRoleCount = Math.max(0, Math.min(CustomCardRolePool.MAX_SIZE, customCardDailyRoleCount));
        customCardDailyUseDay = Math.max(-1L, customCardDailyUseDay);
        customCardDailyUseCount = Math.max(0, customCardDailyUseCount);
        return this;
    }

    public long lastUsedAt(FactionCardType type) {
        if (cardLastUsedAt == null || type == null || type == FactionCardType.NONE) {
            return 0L;
        }
        Long value = cardLastUsedAt.get(type);
        return value == null ? 0L : Math.max(0L, value);
    }

    public void markUsed(FactionCardType type, long epochMs) {
        if (type == null || type == FactionCardType.NONE || epochMs <= 0L) {
            return;
        }
        if (cardLastUsedAt == null) {
            cardLastUsedAt = new EnumMap<>(FactionCardType.class);
        }
        cardLastUsedAt.put(type, epochMs);
    }

    public long coinBalance() {
        long available = Math.max(0, vtuberCoins);
        long reserve = Math.clamp(vtuberCoinReserve, 0L, Long.MAX_VALUE - available);
        return available + reserve - Math.max(0L, vtuberCoinDebt);
    }

    boolean adjustCoins(int amount) {
        long balance = coinBalance();
        if (amount < 0 && balance < -(long) amount) return false;
        if (amount > 0 && balance > Long.MAX_VALUE - amount) return false;
        writeCoinBalance(balance + amount);
        return true;
    }

    /** 管理员设置绝对余额，与普通奖励、消费和存档规范化分开。 */
    record BalanceSet(long time, UUID id, long amount) {
        static BalanceSet create(long amount) {
            return new BalanceSet(System.currentTimeMillis(), UUID.randomUUID(), amount);
        }
    }
    BalanceSet coinSet;
    Map<FactionCardType, BalanceSet> cardSets = new EnumMap<>(FactionCardType.class);

    void setCoinBalance(long balance) {
        writeCoinBalance(balance);
        coinSet = BalanceSet.create(coinBalance());
    }

    void writeCoinBalance(long balance) {
        vtuberCoins = (int) Math.clamp(balance, 0L, Integer.MAX_VALUE);
        vtuberCoinReserve = balance > Integer.MAX_VALUE ? balance - Integer.MAX_VALUE : 0;
        vtuberCoinDebt = balance < 0 ? -Math.max(-Long.MAX_VALUE, balance) : 0;
    }

    boolean adjustCardCount(FactionCardType type, int delta) {
        if (type == null || delta == 0) return false;
        long previous = cardBalance(type);
        if (delta < 0 && previous < -(long) delta) return false;
        long limit = Integer.MAX_VALUE - reservedCount(type);
        if (delta > 0 && previous > limit - delta) return false;
        setCardBalance(type, previous + delta);
        return true;
    }

    boolean setCardCount(FactionCardType type, int value) {
        if (type == null || value < 0 || value > Integer.MAX_VALUE - reservedCount(type)) return false;
        setCardBalance(type, value);
        cardSets.put(type, BalanceSet.create(value + reservedCount(type)));
        return true;
    }

    public int pendingFactionCardCost() {
        if (pendingFactionCard == FactionCardType.NONE) return 0;
        return pendingFactionCard == FactionCardType.CUSTOM && pendingFactionCardCost == BackpackManager.CUSTOM_CARD_DOUBLED_COST
                ? BackpackManager.CUSTOM_CARD_DOUBLED_COST : 1;
    }

    int reservedCount(FactionCardType type) {
        if (type == FactionCardType.NONE) return pendingRoleId.isBlank() ? 0 : 1;
        return pendingFactionCard == type ? pendingFactionCardCost() : 0;
    }

    long cardBalance(FactionCardType type) {
        int count = type == FactionCardType.NONE ? roleChoiceCards : cards.getOrDefault(type, 0);
        long debt = type == FactionCardType.NONE ? roleChoiceCardDebt : factionCardDebts.getOrDefault(type, 0L);
        Long reserve = cardReserve.get(type);
        return count + Math.clamp(reserve == null ? 0L : reserve, 0L, Long.MAX_VALUE - count) - debt;
    }

    void setCardBalance(FactionCardType type, long balance) {
        int limit = Integer.MAX_VALUE - reservedCount(type);
        int count = (int) Math.clamp(balance, 0L, limit);
        long debt = balance < 0 ? -Math.max(-Long.MAX_VALUE, balance) : 0;
        if (type == FactionCardType.NONE) {
            roleChoiceCards = count;
            roleChoiceCardDebt = debt;
        } else {
            cards.put(type, count);
            if (debt > 0) factionCardDebts.put(type, debt);
            else factionCardDebts.remove(type);
        }
        if (balance > limit) cardReserve.put(type, balance - limit);
        else cardReserve.remove(type);
    }

    /** 客户端预览与服务端扣款共用相同的抵债、上限规则。 */
    public record CardPurchase(int current, long debt, int reservedCount) {
        public CardPurchase(int current, long debt) {
            this(current, debt, 0);
        }

        public CardPurchase(int current, long debt, boolean reserved) {
            this(current, debt, reserved ? 1 : 0);
        }

        public boolean reserved() {
            return reservedCount > 0;
        }

        public boolean repaysDebt() {
            return debt > 0;
        }

        public boolean atLimit() {
            return current >= Integer.MAX_VALUE - reservedCount;
        }

        public int after() {
            return repaysDebt() || atLimit() ? current : current + 1;
        }
    }

    public CardPurchase previewRoleChoiceCard() {
        return new CardPurchase(roleChoiceCards, roleChoiceCardDebt, !pendingRoleId.isBlank());
    }

    public CardPurchase previewFactionCard(FactionCardType type) {
        return new CardPurchase(cards.getOrDefault(type, 0), factionCardDebts.getOrDefault(type, 0L), reservedCount(type));
    }

    boolean buyRoleChoiceCard(int price) {
        CardPurchase purchase = previewRoleChoiceCard();
        if (price < 0 || vtuberCoins < price || purchase.atLimit()) return false;
        writeCoinBalance(coinBalance() - price);
        if (purchase.repaysDebt()) roleChoiceCardDebt--;
        else roleChoiceCards = purchase.after();
        return true;
    }

    boolean buyFactionCard(FactionCardType type, int price) {
        if (type == null || type == FactionCardType.NONE || price < 0 || vtuberCoins < price) return false;
        CardPurchase purchase = previewFactionCard(type);
        if (purchase.atLimit()) return false;
        writeCoinBalance(coinBalance() - price);
        if (purchase.repaysDebt()) {
            if (purchase.debt() == 1) factionCardDebts.remove(type);
            else factionCardDebts.put(type, purchase.debt() - 1);
        } else {
            cards.put(type, purchase.after());
        }
        return true;
    }

    boolean buyStoreSkin(String key, int price) {
        if (price < 0 || vtuberCoins < price || !purchasedSkins.add(key)) return false;
        skinPurchasePrices.put(key, price);
        writeCoinBalance(coinBalance() - price);
        return true;
    }

    boolean hasRoundReward(UUID round) {
        String id = round.toString();
        return id.equals(lastVtuberCoinRoundId) || appliedQueuedVtuberRewards.contains(id) || rewardHistory.contains(round);
    }

    /** 收据和余额始终一起写入，金额用 long 计算，避免连胜加成溢出。 */
    long applyRoundReward(UUID round, int base, Boolean winner, boolean queued) {
        return applyRoundReward(round, base, winner, queued, 0);
    }

    long applyRoundReward(UUID round, int base, Boolean winner, boolean queued, long endedAt) {
        if (round == null || base < 0 || hasRoundReward(round)) return -1;
        long amount = rewardHistory.add(this, round, base, winner, endedAt);
        long balance = coinBalance();
        if (amount > 0 && balance > Long.MAX_VALUE - amount) amount = Long.MAX_VALUE - balance;
        if (amount < 0 && balance < -Long.MAX_VALUE - amount) amount = -Long.MAX_VALUE - balance;
        writeCoinBalance(balance + amount);
        if (queued) appliedQueuedVtuberRewards.add(round.toString());
        return Math.max(0L, amount);
    }

    public int pendingFactionCardRoleType() {
        return pendingFactionCard == FactionCardType.CUSTOM
                ? pendingFactionCardTargetRoleType : pendingFactionCard.getTypeRoleId();
    }

    public boolean canSelectRoleChoice() {
        return pendingCustomRoleId.isBlank() && (roleChoiceCards > 0 || !pendingRoleId.isBlank());
    }

    /** 客户端以服务器时钟为准，避免本机日期不准导致翻倍提示错误。 */
    public int cardCost(FactionCardType type) {
        long now = cooldownClock == null ? System.currentTimeMillis() : cooldownClock.now();
        return BackpackManager.cardCost(this, type, now);
    }

    /** 检查持卡和预约冲突，实际扣费张数、冷却与当前局状态另行检查。 */
    public boolean canActivateCard(FactionCardType type) {
        return type != null && type != FactionCardType.NONE && cards.getOrDefault(type, 0) > 0
                && pendingFactionCard == FactionCardType.NONE
                && (type != FactionCardType.CUSTOM || pendingRoleId.isBlank());
    }

    boolean reserveRoleChoice(String roleId) {
        if (roleId == null || roleId.isBlank() || !canSelectRoleChoice()) return false;
        if (pendingRoleId.isBlank()) roleChoiceCards--;
        refundFactionCard(pendingFactionCard);
        pendingRoleId = roleId;
        pendingReservationId = UUID.randomUUID();
        return true;
    }

    public boolean reserveFactionCard(FactionCardType type, long now) {
        return type != null && reserveFactionCard(type, type.getTypeRoleId(), now);
    }

    boolean reserveCustomRole(String roleId, int roleType, long now) {
        if (roleId == null || roleId.isBlank() || !pendingRoleId.isBlank()
                || !reserveFactionCard(FactionCardType.CUSTOM, roleType, now)) {
            return false;
        }
        pendingCustomRoleId = roleId;
        return true;
    }

    boolean reserveFactionCard(FactionCardType type, int targetRoleType, long now) {
        if (targetRoleType <= 0 || !canActivateCard(type)) return false;
        int count = cards.get(type);
        int cost = BackpackManager.cardCost(this, type, now);
        if (count < cost) return false;
        pendingFactionCardPreviousUsedAt = lastUsedAt(type);
        pendingFactionCard = type;
        pendingFactionCardCost = cost;
        pendingReservationId = UUID.randomUUID();
        pendingCustomRoleId = "";
        pendingFactionCardTargetRoleType = targetRoleType;
        cards.put(type, count - cost);
        markUsed(type, now);
        if (type == FactionCardType.CUSTOM) {
            addCustomCardDailyUse(CustomCardRolePool.dayIndex(now), 1);
        }
        return true;
    }

    public boolean refundFactionCard(FactionCardType type) {
        if (type == FactionCardType.NONE || pendingFactionCard != type) {
            return false;
        }
        int cost = pendingFactionCardCost();
        if (pendingCustomUseOn(customCardDailyUseDay)) {
            addCustomCardDailyUse(customCardDailyUseDay, -1);
        }
        if (pendingFactionCardPreviousUsedAt > 0L) {
            cardLastUsedAt.put(type, pendingFactionCardPreviousUsedAt);
        } else {
            cardLastUsedAt.remove(type);
        }
        consumeFactionCard();
        setCardBalance(type, Math.min(Long.MAX_VALUE - cost, cardBalance(type)) + cost);
        return true;
    }

    public void consumeFactionCard() {
        if (pendingFactionCardPreviousUsedAt > lastUsedAt(pendingFactionCard)) {
            markUsed(pendingFactionCard, pendingFactionCardPreviousUsedAt);
        }
        pendingFactionCard = FactionCardType.NONE;
        pendingFactionCardCost = 0;
        pendingReservationId = null;
        pendingCustomRoleId = "";
        pendingFactionCardPreviousUsedAt = 0L;
        pendingFactionCardTargetRoleType = 0;
    }

    /** 该玩家某个职业最近一次因自定义卡成功兑现而进入冷却的时间；没有记录返回 {@code 0}。 */
    public long customCardRoleLastUsedAt(String roleId) {
        if (customCardRoleLastUsedAt == null || roleId == null || roleId.isBlank()) {
            return 0L;
        }
        Long value = customCardRoleLastUsedAt.get(roleId);
        return value == null ? 0L : Math.max(0L, value);
    }

    /** 只有计费当日的预约才算入当日次数，跨日退款不扣新一天的次数。 */
    boolean pendingCustomUseOn(long day) {
        return day >= 0 && pendingFactionCard == FactionCardType.CUSTOM && pendingFactionCardCost > 0
                && CustomCardRolePool.dayIndex(lastUsedAt(FactionCardType.CUSTOM)) == day;
    }

    /** 指定自然日内自定义卡已使用次数；不是该天则返回 {@code 0}。 */
    public int customCardDailyUses(long day) {
        return day >= 0L && customCardDailyUseDay == day ? Math.max(0, customCardDailyUseCount) : 0;
    }

    /** 记（{@code delta = 1}）或回滚（{@code delta = -1}）一次当日自定义卡使用，跨日自动重置；返回该日新计数。 */
    public int addCustomCardDailyUse(long day, int delta) {
        if (day < 0L || delta == 0) {
            return customCardDailyUses(day);
        }
        if (customCardDailyUseDay != day) {
            customCardDailyUseDay = day;
            customCardDailyUseCount = 0;
        }
        customCardDailyUseCount = Math.clamp((long) customCardDailyUseCount + delta, 0, Integer.MAX_VALUE);
        return customCardDailyUseCount;
    }

    /** 记录一次自定义卡成功兑现到具体职业。 */
    public void markCustomCardRoleUsed(String roleId, long epochMs) {
        if (roleId == null || roleId.isBlank() || epochMs <= 0L) {
            return;
        }
        if (customCardRoleLastUsedAt == null) {
            customCardRoleLastUsedAt = new LinkedHashMap<>();
        }
        customCardRoleLastUsedAt.put(roleId, epochMs);
    }

    /** 清空该玩家全部自定义卡职业冷却记录（同时清理旧版本遗留的自定义卡种时间戳），返回清除条目数。 */
    public int clearCustomCardCooldowns() {
        int cleared = customCardRoleLastUsedAt == null ? 0 : customCardRoleLastUsedAt.size();
        customCardRoleLastUsedAt = new LinkedHashMap<>();
        if (pendingFactionCard == FactionCardType.CUSTOM) {
            // 预约时间参与本局结算匹配；只清除退款时需要恢复的旧冷却。
            pendingFactionCardPreviousUsedAt = 0L;
        } else if (cardLastUsedAt != null) {
            cardLastUsedAt.remove(FactionCardType.CUSTOM);
        }
        return cleared;
    }

    public void copyFrom(BackpackState other) {
        this.cards = new EnumMap<>(FactionCardType.class);
        if (other.cards != null) {
            this.cards.putAll(other.cards);
        }
        this.migrated = other.migrated;
        this.migrationGrant = other.migrationGrant;
        this.coinSet = other.coinSet;
        this.cardSets = new EnumMap<>(FactionCardType.class);
        if (other.cardSets != null) this.cardSets.putAll(other.cardSets);
        this.vtuberCoins = other.vtuberCoins;
        this.vtuberCoinDebt = other.vtuberCoinDebt;
        this.vtuberCoinReserve = other.vtuberCoinReserve;
        this.vtuberWinStreak = other.vtuberWinStreak;
        this.vtuberLossStreak = other.vtuberLossStreak;
        this.roleChoiceCards = other.roleChoiceCards;
        this.roleChoiceCardDebt = other.roleChoiceCardDebt;
        this.factionCardDebts = other.factionCardDebts;
        this.cardReserve = new EnumMap<>(FactionCardType.class);
        if (other.cardReserve != null) this.cardReserve.putAll(other.cardReserve);
        this.pendingRoleId = other.pendingRoleId;
        this.pendingReservationId = other.pendingReservationId;
        this.pendingFactionCard = other.pendingFactionCard;
        this.pendingFactionCardCost = other.pendingFactionCardCost;
        this.pendingCustomRoleId = other.pendingCustomRoleId;
        this.pendingFactionCardPreviousUsedAt = other.pendingFactionCardPreviousUsedAt;
        this.pendingFactionCardTargetRoleType = other.pendingFactionCardTargetRoleType;
        this.purchasedSkins = other.purchasedSkins == null
                ? new HashSet<>()
                : new HashSet<>(other.purchasedSkins);
        this.skinPurchasePrices = other.skinPurchasePrices == null
                ? new HashMap<>() : new HashMap<>(other.skinPurchasePrices);
        this.lastVtuberCoinRoundId = other.lastVtuberCoinRoundId;
        this.rewardHistory = other.rewardHistory == null ? new VtuberRewardHistory() : other.rewardHistory.copy();
        this.appliedQueuedVtuberRewards = other.appliedQueuedVtuberRewards == null
                ? new HashSet<>() : new HashSet<>(other.appliedQueuedVtuberRewards);
        this.version = other.version;
        this.cardLastUsedAt = other.cardLastUsedAt;
        this.cooldownClock = other.cooldownClock;
        this.customCardRoleLastUsedAt = other.customCardRoleLastUsedAt;
        this.customCardCooldownMinutes = other.customCardCooldownMinutes;
        this.customCardDailyRoleCount = other.customCardDailyRoleCount;
        this.customCardDailyUseDay = other.customCardDailyUseDay;
        this.customCardDailyUseCount = other.customCardDailyUseCount;
        normalized();
    }

    private static Map<FactionCardType, Long> positiveValuesByFaction(Map<FactionCardType, Long> raw) {
        EnumMap<FactionCardType, Long> used = new EnumMap<>(FactionCardType.class);
        if (raw == null) {
            return used;
        }
        for (Map.Entry<?, ?> entry : ((Map<?, ?>) raw).entrySet()) {
            FactionCardType type = parseType(entry.getKey());
            if (type == FactionCardType.NONE) {
                continue;
            }
            if (entry.getValue() instanceof Number number && number.longValue() > 0L) {
                used.put(type, number.longValue());
            }
        }
        return used;
    }

    private static Map<String, Long> normalizeRoleLastUsedAt(Map<?, ?> raw) {
        Map<String, Long> used = new LinkedHashMap<>();
        if (raw == null) {
            return used;
        }
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            String roleId = entry.getKey() == null ? null : String.valueOf(entry.getKey()).trim();
            if (roleId == null || roleId.isEmpty()) {
                continue;
            }
            if (entry.getValue() instanceof Number number && number.longValue() > 0L) {
                used.put(roleId, number.longValue());
            }
        }
        return used;
    }

    private static FactionCardType parseType(Object key) {
        if (key instanceof FactionCardType type) {
            return type;
        }
        if (key == null) {
            return FactionCardType.NONE;
        }
        return FactionCardType.fromString(String.valueOf(key));
    }

}
