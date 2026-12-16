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
    public Map<FactionCardType, Long> factionCardDebts = new EnumMap<>(FactionCardType.class);
    /** 已扣除但尚未結算的自選職業 ID；空字串表示沒有預約。 */
    public String pendingRoleId = "";
    /** 已啟用但尚未結算的陣營卡；與 pendingRoleId 互斥。 */
    public FactionCardType pendingFactionCard = FactionCardType.NONE;
    /** Exact target of a custom faction card. Empty for faction-only cards and regular role choices. */
    public String pendingCustomRoleId = "";
    /** Cooldown timestamp to restore if the pending card is refunded. */
    public long pendingFactionCardPreviousUsedAt;
    public int pendingFactionCardTargetRoleType;
    /** 最近一次已發獎的場次 UUID，防止同一結算重複入帳。 */
    public String lastVtuberCoinRoundId = "";
    public Set<String> appliedQueuedVtuberRewards = new HashSet<>();
    /** 一次性「移动」迁移守卫：通行证卡牌已搬入背包后置 true。 */
    public boolean migrated = false;
    /** 各阵营卡最近一次成功激活的墙钟时间（epoch ms）。用于同种类使用间隔。 */
    public Map<FactionCardType, Long> cardLastUsedAt = new EnumMap<>(FactionCardType.class);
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
        setCoinBalance(coinBalance());
        vtuberWinStreak = Math.max(0, vtuberWinStreak);
        vtuberLossStreak = Math.max(0, vtuberLossStreak);
        roleChoiceCards = Math.max(0, roleChoiceCards);
        roleChoiceCardDebt = Math.max(0L, roleChoiceCardDebt);
        int repaidChoiceCards = (int) Math.min(roleChoiceCardDebt, roleChoiceCards);
        roleChoiceCards -= repaidChoiceCards;
        roleChoiceCardDebt -= repaidChoiceCards;
        factionCardDebts = positiveValuesByFaction(factionCardDebts);
        factionCardDebts.replaceAll((type, debt) -> {
            int count = cards.getOrDefault(type, 0);
            int paid = (int) Math.min(debt, count);
            cards.put(type, count - paid);
            return debt - paid;
        });
        factionCardDebts.values().removeIf(debt -> debt == 0L);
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
        pendingFactionCardPreviousUsedAt = pendingFactionCard == FactionCardType.NONE
                ? 0L : Math.max(0L, pendingFactionCardPreviousUsedAt);
        cardLastUsedAt = positiveValuesByFaction(cardLastUsedAt);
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
        setCoinBalance(balance + amount);
        return true;
    }

    void setCoinBalance(long balance) {
        vtuberCoins = (int) Math.clamp(balance, 0L, Integer.MAX_VALUE);
        vtuberCoinReserve = balance > Integer.MAX_VALUE ? balance - Integer.MAX_VALUE : 0;
        vtuberCoinDebt = balance < 0 ? -Math.max(-Long.MAX_VALUE, balance) : 0;
    }

    /** 客户端预览与服务端扣款共用相同的抵债、上限规则。 */
    public record CardPurchase(int current, long debt) {
        public boolean repaysDebt() {
            return debt > 0;
        }

        public boolean atLimit() {
            return current == Integer.MAX_VALUE;
        }

        public int after() {
            return repaysDebt() || atLimit() ? current : current + 1;
        }
    }

    public CardPurchase previewRoleChoiceCard() {
        return new CardPurchase(roleChoiceCards, roleChoiceCardDebt);
    }

    public CardPurchase previewFactionCard(FactionCardType type) {
        return new CardPurchase(cards.getOrDefault(type, 0), factionCardDebts.getOrDefault(type, 0L));
    }

    boolean buyRoleChoiceCard(int price) {
        CardPurchase purchase = previewRoleChoiceCard();
        if (price < 0 || vtuberCoins < price || purchase.atLimit()) return false;
        setCoinBalance(coinBalance() - price);
        if (purchase.repaysDebt()) roleChoiceCardDebt--;
        else roleChoiceCards = purchase.after();
        return true;
    }

    boolean buyFactionCard(FactionCardType type, int price) {
        if (type == null || type == FactionCardType.NONE || price < 0 || vtuberCoins < price) return false;
        CardPurchase purchase = previewFactionCard(type);
        if (purchase.atLimit()) return false;
        setCoinBalance(coinBalance() - price);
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
        setCoinBalance(coinBalance() - price);
        return true;
    }

    boolean hasRoundReward(UUID round) {
        String id = round.toString();
        return id.equals(lastVtuberCoinRoundId) || appliedQueuedVtuberRewards.contains(id);
    }

    /** 收据和余额始终一起写入，金额用 long 计算，避免连胜加成溢出。 */
    long applyRoundReward(UUID round, int base, Boolean winner, boolean queued) {
        if (round == null || base < 0 || hasRoundReward(round)) return -1;
        int bonus = 0;
        if (winner != null) {
            vtuberWinStreak = winner ? (int) Math.min(Integer.MAX_VALUE, vtuberWinStreak + 1L) : 0;
            vtuberLossStreak = winner ? 0 : (int) Math.min(Integer.MAX_VALUE, vtuberLossStreak + 1L);
            if (vtuberWinStreak >= 3) bonus = 25;
            if (vtuberLossStreak >= 3) bonus = 10;
        }
        long amount = (base * (100L + bonus) + 99L) / 100L;
        long balance = coinBalance();
        if (balance > Long.MAX_VALUE - amount) amount = Long.MAX_VALUE - balance;
        setCoinBalance(balance + amount);
        lastVtuberCoinRoundId = round.toString();
        if (queued) appliedQueuedVtuberRewards.add(lastVtuberCoinRoundId);
        return amount;
    }

    public int pendingFactionCardRoleType() {
        return pendingFactionCard == FactionCardType.CUSTOM
                ? pendingFactionCardTargetRoleType : pendingFactionCard.getTypeRoleId();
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
        int count = cards.getOrDefault(type, 0);
        if (targetRoleType <= 0 || type == FactionCardType.NONE || pendingFactionCard != FactionCardType.NONE || count < 1) {
            return false;
        }
        pendingFactionCardPreviousUsedAt = lastUsedAt(type);
        pendingFactionCard = type;
        pendingCustomRoleId = "";
        pendingFactionCardTargetRoleType = targetRoleType;
        cards.put(type, count - 1);
        markUsed(type, now);
        return true;
    }

    public boolean refundFactionCard(FactionCardType type) {
        if (type == FactionCardType.NONE || pendingFactionCard != type) {
            return false;
        }
        cards.put(type, (int) Math.min(Integer.MAX_VALUE, (long) cards.getOrDefault(type, 0) + 1L));
        if (pendingFactionCardPreviousUsedAt > 0L) {
            cardLastUsedAt.put(type, pendingFactionCardPreviousUsedAt);
        } else {
            cardLastUsedAt.remove(type);
        }
        consumeFactionCard();
        return true;
    }

    public void consumeFactionCard() {
        if (pendingFactionCardPreviousUsedAt > lastUsedAt(pendingFactionCard)) {
            markUsed(pendingFactionCard, pendingFactionCardPreviousUsedAt);
        }
        pendingFactionCard = FactionCardType.NONE;
        pendingCustomRoleId = "";
        pendingFactionCardPreviousUsedAt = 0L;
        pendingFactionCardTargetRoleType = 0;
    }

    public void copyFrom(BackpackState other) {
        this.cards = new EnumMap<>(FactionCardType.class);
        if (other.cards != null) {
            this.cards.putAll(other.cards);
        }
        this.migrated = other.migrated;
        this.vtuberCoins = other.vtuberCoins;
        this.vtuberCoinDebt = other.vtuberCoinDebt;
        this.vtuberCoinReserve = other.vtuberCoinReserve;
        this.vtuberWinStreak = other.vtuberWinStreak;
        this.vtuberLossStreak = other.vtuberLossStreak;
        this.roleChoiceCards = other.roleChoiceCards;
        this.roleChoiceCardDebt = other.roleChoiceCardDebt;
        this.factionCardDebts = other.factionCardDebts;
        this.pendingRoleId = other.pendingRoleId;
        this.pendingFactionCard = other.pendingFactionCard;
        this.pendingCustomRoleId = other.pendingCustomRoleId;
        this.pendingFactionCardPreviousUsedAt = other.pendingFactionCardPreviousUsedAt;
        this.pendingFactionCardTargetRoleType = other.pendingFactionCardTargetRoleType;
        this.purchasedSkins = other.purchasedSkins == null
                ? new HashSet<>()
                : new HashSet<>(other.purchasedSkins);
        this.skinPurchasePrices = other.skinPurchasePrices == null
                ? new HashMap<>() : new HashMap<>(other.skinPurchasePrices);
        this.lastVtuberCoinRoundId = other.lastVtuberCoinRoundId;
        this.appliedQueuedVtuberRewards = other.appliedQueuedVtuberRewards == null
                ? new HashSet<>() : new HashSet<>(other.appliedQueuedVtuberRewards);
        this.version = other.version;
        this.cardLastUsedAt = other.cardLastUsedAt;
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
