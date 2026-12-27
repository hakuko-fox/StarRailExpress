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

import com.google.gson.ExclusionStrategy;
import com.google.gson.FieldAttributes;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.wifi.starrailexpress.SREConfig;
import io.wifi.starrailexpress.api.GameMode;
import io.wifi.starrailexpress.api.SREGameModes;
import io.wifi.starrailexpress.game.data.AllRoleRotationSavedData;
import io.wifi.starrailexpress.game.modes.funny.AllRoleRotation;
import org.agmas.noellesroles.role.ModRoles;
import io.wifi.starrailexpress.api.LooseEndRole;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.api.AreasSettings;
import io.wifi.starrailexpress.api.TMMRoles;
import io.wifi.starrailexpress.cca.AreasWorldComponent;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.event.OnGameTrueStarted;
import io.wifi.starrailexpress.event.OnGameStarted;
import io.wifi.starrailexpress.event.OnGameEnd;
import io.wifi.starrailexpress.network.PlayerDataPartSyncPayload;
import io.wifi.starrailexpress.progression.ProgressionDataManager;
import io.wifi.starrailexpress.progression.ProgressionState;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import io.wifi.starrailexpress.roster.RoleRosterManager;
import net.exmo.sre.sync.MysqlPlayerDataStore;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.agmas.harpymodloader.config.HarpyModLoaderConfig;
import org.agmas.harpymodloader.modded_murder.ModdedWeights;
import org.agmas.harpymodloader.modded_murder.ForceTeamInfo;
import org.agmas.harpymodloader.modded_murder.PlayerRoleWeightManager;
import org.agmas.harpymodloader.Harpymodloader;
import org.agmas.harpymodloader.commands.RoleCountManager;
import org.agmas.harpymodloader.SREDisableManager;
import org.agmas.harpymodloader.modded_murder.ForceTeamInfo.ForceTeamType;
import org.agmas.noellesroles.game.roles.special.variant_loose_end.VariantLooseEndRole;

import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 场外背包数据管理器（MySQL 分区 {@code data_key="backpack"}）。
 * 结构镜像 {@link ProgressionDataManager}：内存缓存 + 入服异步加载 + 脏标记周期 flush + 断线/关服阻塞 flush。
 * 是阵营卡牌迁移后的唯一来源；{@code ProgressionDataManager.addFactionCard/activateFactionCard} 委托至此。
 */
public final class BackpackManager {
    private static final Logger LOGGER = LoggerFactory.getLogger(BackpackManager.class);
    public static final String PART = "backpack";
    public static final UUID CUSTOM_CARD_CATALOG_UUID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    public static final String CUSTOM_CARD_CATALOG_KEY = "custom_card_role_pool_catalog";
    /** 自定义卡当日按原价（1 张）计费的次数上限：当天第 1～{@value} 次各消耗 1 张，之后每次消耗翻倍。 */
    public static final int CUSTOM_CARD_DAILY_NORMAL_USES = 5;
    /** 自定义卡当日用满 {@link #CUSTOM_CARD_DAILY_NORMAL_USES} 次后每次消耗的张数。 */
    public static final int CUSTOM_CARD_DOUBLED_COST = 2;
    private static final Gson GSON = new GsonBuilder().create();
    private static final Gson CLIENT_GSON = new GsonBuilder().addSerializationExclusionStrategy(new ExclusionStrategy() {
        @Override
        public boolean shouldSkipField(FieldAttributes field) {
            return field.getDeclaringClass() == BackpackState.class && switch (field.getName()) {
                case "skinPurchasePrices", "appliedQueuedVtuberRewards", "lastVtuberCoinRoundId",
                        "migrationGrant", "cardReserve", "coinSet", "cardSets", "rewardHistory", "pendingReservationId" -> true;
                default -> false;
            };
        }

        @Override public boolean shouldSkipClass(Class<?> type) { return false; }
    }).create();
    private static final long FLUSH_INTERVAL_MS = 5_000L;
    private static final long FLUSH_TIMEOUT_MS = 4_000L;
    private static final long EXTERNAL_REFRESH_INTERVAL_MS = 15_000L;
    private static long nextSyncAt;
    private static final CustomCardRolePool.DailyRefresh DAILY_REFRESH =
            new CustomCardRolePool.DailyRefresh(System.currentTimeMillis());
    private static boolean pendingRestored;
    private static final long CATALOG_SYNC_INTERVAL_MS = 60_000L;
    private static long nextDailyPoolSyncAt;
    private static String lastDailyPoolFingerprint = "";
    private static volatile long nextCatalogSyncAt = 0L;
    private static volatile String lastPublishedCatalogFingerprint = "";
    private static final Map<UUID, Entry> ENTRIES = new ConcurrentHashMap<>();
    private static final java.util.LinkedHashSet<Entry> INITIAL_READS = new java.util.LinkedHashSet<>();
    private static final Map<ResourceLocation, Map<UUID, CardSettlement.Reservation>> ROUND_RESERVATIONS = new HashMap<>();
    private static final Map<UUID, SRERole> ROLE_CHOICE_RESERVATIONS = new HashMap<>();

    private BackpackManager() {
    }

    public static void registerEvents() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> onJoin(handler.getPlayer()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> onDisconnect(handler.getPlayer()));
        ServerLifecycleEvents.SERVER_STARTED.register(server -> publishCustomCardCatalogIfChanged(true));
        ServerTickEvents.END_SERVER_TICK.register(BackpackManager::tick);
        OnGameStarted.EVENT.register(world -> {
            if (SREGameWorldComponent.KEY.get(world).getGameMode().autoTriggerGameTrueStarted()) {
                settleAssignedCards(world);
            }
        });
        OnGameTrueStarted.EVENT.register(BackpackManager::settleAssignedCards);
        OnGameEnd.EVENT.register((world, game) -> cancelRoundRoleChoices(world));
        ServerLifecycleEvents.SERVER_STOPPING.register(BackpackManager::flushPending);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            ENTRIES.clear();
            INITIAL_READS.clear();
            pendingRestored = false;
            nextSyncAt = 0;
            nextDailyPoolSyncAt = 0;
            lastDailyPoolFingerprint = "";
            ROUND_RESERVATIONS.clear();
            clearRoleChoiceReservations();
            FactionCardForcing.clearAll();
            lastPublishedCatalogFingerprint = "";
            nextCatalogSyncAt = 0L;
        });
    }

    // ====================== 公开服务端 API ======================

    private static void settleAssignedCards(net.minecraft.server.level.ServerLevel world) {
        var game = SREGameWorldComponent.KEY.get(world);
        MinecraftServer server = world.getServer();
        var pending = PendingCardSettlements.get(server);
        var reservations = ROUND_RESERVATIONS.remove(world.dimension().location());
        if (reservations == null) return;
        for (var request : reservations.entrySet()) {
            UUID id = request.getKey();
            clearCardRequest(id);
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            SRERole role = player != null && player.serverLevel() == world ? game.getRole(player) : null;
            boolean valid = role != null && (request.getValue().customRole().isBlank()
                    || (isSelectableForCustomCard(role)
                    && FactionCardForcing.hasLegalRoleRelations(role, game.getRoles().values())));
            pending.add(id, request.getValue(), valid ? role.identifier().toString() : null,
                    valid ? PlayerRoleWeightManager.getRoleType(role) : -1);
            settlePlayer(server, pending, id);
        }
    }

    private static void settlePlayer(MinecraftServer server, PendingCardSettlements pending, UUID id) {
        Entry entry = getEntry(id);
        try {
            bind(server, entry);
            var reservation = pending.reservation(id);
            if (reservation == null || !entry.loaded) return;
            int reservedCost = entry.state.pendingFactionCardCost();
            var result = pending.settle(id, entry.state, () -> markDirty(null, entry));
            if (result == CardSettlement.Result.NONE) return;
            if (reservation.card() == FactionCardType.CUSTOM) {
                flushAfterMutation(entry);
            }
            // 通知失败不能重扣卡，也不能中断其他玩家的结算。
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) return;
            send(player, entry);
            sendPendingCard(player);
            String targetId = reservation.customRole();
            Component message = result == CardSettlement.Result.FACTION_REFUNDED && !targetId.isBlank()
                    ? customRefundMessage(targetId) : Component.translatable(switch (result) {
                case SUCCESS -> "message.sre.backpack.assignment_success";
                case FACTION_REFUNDED -> "message.sre.backpack.faction_mismatch_refund";
                default -> "message.sre.backpack.role_mismatch_refund";
            });
            player.sendSystemMessage(message);
            player.displayClientMessage(message, true);
            if (result == CardSettlement.Result.FACTION_REFUNDED) sendRefundReminder(player, reservedCost);
        } catch (RuntimeException failure) {
            LOGGER.error("无法完成玩家 {} 的卡片结算或通知", id, failure);
        } finally {
            entry.awaitingSettlement = pending.reservation(id) != null;
            releaseIfIdle(entry);
        }
    }

    private static Component customRefundMessage(String targetId) {
        ResourceLocation id = ResourceLocation.tryParse(targetId);
        SRERole role = id == null ? null : TMMRoles.getRole(id);
        return Component.translatable(FactionCardForcing.REFUND_MESSAGE_KEY + ".role",
                Component.translatable(FactionCardType.CUSTOM.displayName),
                role == null ? Component.literal(targetId) : role.getName());
    }

    public static Map<FactionCardType, Integer> getCards(ServerPlayer player) {
        return new HashMap<>(getEntry(player.getUUID()).state.cards);
    }

    public static int getCardCount(ServerPlayer player, FactionCardType type) {
        return getEntry(player.getUUID()).state.cards.getOrDefault(type, 0);
    }

    public static int getVtuberCoins(ServerPlayer player) {
        return getEntry(player.getUUID()).state.vtuberCoins;
    }

    public static long getVtuberCoinBalance(ServerPlayer player) {
        return getEntry(player.getUUID()).state.coinBalance();
    }

    public static int getRoleChoiceCards(ServerPlayer player) {
        return getEntry(player.getUUID()).state.roleChoiceCards;
    }

    public static String getPendingRoleId(ServerPlayer player) {
        return getEntry(player.getUUID()).state.pendingRoleId;
    }

    public enum ChoiceResult {
        SUCCESS("message.sre.backpack.choice.success"),
        NOT_LOADED("message.sre.backpack.choice.not_loaded"),
        NOT_SAVED("message.sre.backpack.choice.not_saved"),
        GAME_RUNNING("message.sre.backpack.choice.game_running"),
        NO_CARD("message.sre.backpack.choice.no_card"),
        INVALID_ROLE("message.sre.backpack.choice.invalid_role"),
        ALREADY_FORCED("message.sre.backpack.choice.already_forced"),
        NO_SELECTION("message.sre.backpack.choice.no_selection");

        private final String messageKey;

        ChoiceResult(String messageKey) {
            this.messageKey = messageKey;
        }

        public String messageKey() {
            return messageKey;
        }
    }

    public static boolean ownsStoreSkin(ServerPlayer player, String skinType, String skinId) {
        return getEntry(player.getUUID()).state.purchasedSkins.contains(storeSkinKey(skinType, skinId));
    }

    public static boolean setVtuberCoins(ServerPlayer player, int amount) {
        if (amount < 0 || !isLoaded(player.getUUID())) {
            return false;
        }
        Entry entry = getEntry(player.getUUID());
        entry.state.setCoinBalance(amount);
        markDirty(player, entry);
        return true;
    }

    public static boolean addVtuberCoins(ServerPlayer player, int amount) {
        if (!isLoaded(player.getUUID())) {
            return false;
        }
        Entry entry = getEntry(player.getUUID());
        if (!entry.state.adjustCoins(amount)) return false;
        markDirty(player, entry);
        return true;
    }

    public static boolean addRoleChoiceCards(ServerPlayer player, int amount) {
        return adjustCardCount(player, FactionCardType.NONE, amount);
    }

    public static boolean adjustCardCount(ServerPlayer player, FactionCardType type, int amount) {
        if (!isLoaded(player.getUUID())) return false;
        Entry entry = getEntry(player.getUUID());
        if (!entry.state.adjustCardCount(type, amount)) return false;
        markDirty(player, entry);
        return true;
    }

    public static void setCardCount(ServerPlayer player, FactionCardType type, int amount) {
        trySetCardCount(player, type, amount);
    }

    public static boolean trySetCardCount(ServerPlayer player, FactionCardType type, int amount) {
        if (!isLoaded(player.getUUID())) return false;
        Entry entry = getEntry(player.getUUID());
        if (!entry.state.setCardCount(type, amount)) return false;
        markDirty(player, entry);
        return true;
    }

    public static BackpackState.CardPurchase previewRoleChoiceCard(ServerPlayer player) {
        return getEntry(player.getUUID()).state.previewRoleChoiceCard();
    }

    public static BackpackState.CardPurchase previewFactionCard(ServerPlayer player, FactionCardType type) {
        return getEntry(player.getUUID()).state.previewFactionCard(type);
    }

    public static boolean tryBuyRoleChoiceCard(ServerPlayer player, int price) {
        if (!isLoaded(player.getUUID())) return false;
        Entry entry = getEntry(player.getUUID());
        if (!entry.state.buyRoleChoiceCard(price)) return false;
        markDirty(null, entry);
        return true;
    }

    public static boolean awardVtuberCoins(ServerPlayer player, UUID roundId, int amount) {
        return awardRoundReward(player, roundId, amount, null, false, 0) >= 0;
    }

    /** 保留旧接口的整型返回值，实际入账和通知以完整金额为准。 */
    public static int awardVtuberCoinsForRound(ServerPlayer player, UUID roundId, int baseAmount, boolean winner) {
        return (int) Math.min(Integer.MAX_VALUE, awardRoundReward(player, roundId, baseAmount, winner, false));
    }

    public static int awardQueuedVtuberCoins(ServerPlayer player, UUID roundId, int baseAmount, boolean winner) {
        return (int) Math.min(Integer.MAX_VALUE, awardRoundReward(player, roundId, baseAmount, winner, true));
    }

    public static boolean isQueuedVtuberRewardSaved(UUID playerId, UUID roundId) {
        Entry entry = ENTRIES.get(playerId);
        return roundId != null && entry != null && entry.loaded && entry.state.hasRoundReward(roundId);
    }

    public static long awardRoundReward(ServerPlayer player, UUID roundId, int baseAmount, boolean winner, boolean queued) {
        return awardRoundReward(player, roundId, baseAmount, winner, queued, 0);
    }

    public static long awardRoundReward(ServerPlayer player, UUID roundId, int baseAmount,
            Boolean winner, boolean queued, long endedAt) {
        if (!isLoaded(player.getUUID())) return -1;
        Entry entry = getEntry(player.getUUID());
        long amount = entry.state.applyRoundReward(roundId, baseAmount, winner, queued, endedAt);
        if (amount >= 0) markDirty(player, entry);
        return amount;
    }

    public static boolean tryBuyStoreSkin(ServerPlayer player, String skinType, String skinId, int price) {
        if (price < 0 || !isLoaded(player.getUUID())) {
            return false;
        }
        Entry entry = getEntry(player.getUUID());
        String key = storeSkinKey(skinType, skinId);
        if (!entry.state.buyStoreSkin(key, price)) return false;
        markDirty(null, entry);
        return true;
    }

    public static boolean tryBuyFactionCard(ServerPlayer player, FactionCardType type, int price) {
        if (!isLoaded(player.getUUID())) return false;
        Entry entry = getEntry(player.getUUID());
        if (!entry.state.buyFactionCard(type, price)) return false;
        markDirty(null, entry);
        return true;
    }

    public static String storeSkinKey(String skinType, String skinId) {
        return "skin:" + skinType + ":" + skinId;
    }

    public static void addCard(ServerPlayer player, FactionCardType type, int count) {
        if (type == FactionCardType.NONE || count == 0) {
            return;
        }
        Entry entry = getEntry(player.getUUID());
        bind(player.serverLevel().getServer(), entry);
        long previous = entry.state.cardBalance(type);
        if (count < 0 && previous < -(long) count) return;
        if (count > 0 && previous > Long.MAX_VALUE - count) return;
        entry.state.setCardBalance(type, previous + count);
        markDirty(player, entry);
    }

    public enum ActivateResult {
        SUCCESS,
        INVALID,
        NOT_LOADED,
        NOT_SAVED,
        GAME_RUNNING,
        NO_CARD,
        ALREADY_ACTIVE,
        ON_COOLDOWN,
        /** 自定义卡必须带上目标阵营（命令里漏参数或传了非法阵营）。 */
        NEEDS_TARGET,
        /** 自定义卡指定的职业不在玩家今日的个人职业池里（或已经不是合法可选职业）。 */
        ROLE_NOT_IN_DAILY_POOL,
        /** 自定义卡指定的职业仍在该玩家的成功兑现冷却中。 */
        ROLE_ON_COOLDOWN,
        /** 自定义卡当日使用已超过翻倍阈值，本次需要消耗 2 张而当前持有不足。 */
        INSUFFICIENT_CARDS
    }

    /** 固定目标阵营卡：目标就是卡自己的阵营。 */
    public static boolean activateCard(ServerPlayer player, FactionCardType type) {
        return activateCardResult(player, type, type) == ActivateResult.SUCCESS;
    }

    public static ActivateResult activateCardResult(ServerPlayer player, FactionCardType type) {
        return activateCardResult(player, type, type);
    }

    /**
     * 使用自定义卡并指定一个<b>具体职业</b>：目标必须落在该玩家今日的个人职业池里。
     *
     * <p>
     * 不写管理员强制表；只优先分配本局合法的职业实例，分不到则退卡。
     */
    public static ActivateResult activateCardForRole(ServerPlayer player, FactionCardType consumed,
            ResourceLocation roleId) {
        if (!isLoaded(player.getUUID()) || getEntry(player.getUUID()).awaitingSettlement) return ActivateResult.NOT_LOADED;
        if (SREGameWorldComponent.KEY.get(player.serverLevel()).isRunning()) return ActivateResult.GAME_RUNNING;
        Entry entry = getEntry(player.getUUID());
        int current = consumed == null ? 0 : entry.state.cards.getOrDefault(consumed, 0);
        if (consumed != FactionCardType.CUSTOM || current < 1) {
            return ActivateResult.INVALID;
        }
        long now = System.currentTimeMillis();
        long day = CustomCardRolePool.dayIndex(now);
        int cost = cardCost(entry.state, consumed, now);
        SRERole role = roleId == null ? null : TMMRoles.getRole(roleId);
        if (!isSelectableForCustomCard(role) || !dailyRolePool(player.getUUID(), day).contains(role.identifier().toString())) {
            resendDailyPool(player);
            return ActivateResult.ROLE_NOT_IN_DAILY_POOL;
        }
        if (!entry.state.canActivateCard(consumed)
                || PlayerRoleWeightManager.ForcePlayerTeam.containsKey(player.getUUID())
                || FactionCardForcing.hasPending(player.getUUID())) {
            return ActivateResult.ALREADY_ACTIVE;
        }
        if (FactionCardCooldown.isOnCooldown(entry.state, consumed)) {
            return ActivateResult.ON_COOLDOWN;
        }
        if (FactionCardCooldown.isCustomRoleOnCooldown(entry.state, role.identifier())) {
            return ActivateResult.ROLE_ON_COOLDOWN;
        }
        if (current < cost) {
            return ActivateResult.INSUFFICIENT_CARDS;
        }
        if (!entry.state.reserveCustomRole(role.identifier().toString(),
                PlayerRoleWeightManager.getRoleType(role), now)) {
            return ActivateResult.INVALID;
        }
        if (!persistSelection(player.getUUID(), false, () -> markDirty(null, entry))) return ActivateResult.NOT_SAVED;
        send(player, entry);
        sendPendingCard(player);
        Component message = Component.translatable("message.sre.progression.custom_card_role_activated",
                role.getName());
        player.sendSystemMessage(message);
        player.displayClientMessage(message, true);
        sendCustomCardCostReminder(player, entry.state, consumed, cost, day);
        return ActivateResult.SUCCESS;
    }

    /**
     * 本次使用要消耗几张卡：固定阵营卡恒为 1；自定义卡当日已用满
     * {@link #CUSTOM_CARD_DAILY_NORMAL_USES} 次后翻倍为 {@link #CUSTOM_CARD_DOUBLED_COST} 张。
     */
    public static int cardCost(BackpackState state, FactionCardType consumed, long now) {
        if (state == null || consumed != FactionCardType.CUSTOM) {
            return 1;
        }
        return state.customCardDailyUses(CustomCardRolePool.dayIndex(now)) >= CUSTOM_CARD_DAILY_NORMAL_USES
                ? CUSTOM_CARD_DOUBLED_COST : 1;
    }

    /** 玩家今日自定义卡已使用次数。 */
    public static int customCardDailyUses(ServerPlayer player, long now) {
        return getEntry(player.getUUID()).state.customCardDailyUses(CustomCardRolePool.dayIndex(now));
    }

    private static void sendRefundReminder(ServerPlayer player, int cost) {
        if (cost > 1) {
            player.sendSystemMessage(Component.translatable("message.sre.pass.faction.card_refunded.doubled", cost));
        }
    }

    /** 自定义卡消耗提醒：本次消耗翻倍时说明原因与张数；刚好用满当日正常次数时预告之后翻倍。 */
    static void sendCustomCardCostReminder(ServerPlayer player, BackpackState state, FactionCardType consumed,
            int cost, long day) {
        if (consumed != FactionCardType.CUSTOM) {
            return;
        }
        if (cost > 1) {
            player.sendSystemMessage(Component.translatable(
                    "message.sre.progression.custom_card_doubled_cost",
                    CUSTOM_CARD_DAILY_NORMAL_USES, CUSTOM_CARD_DOUBLED_COST));
            return;
        }
        if (state.customCardDailyUses(day) == CUSTOM_CARD_DAILY_NORMAL_USES) {
            player.sendSystemMessage(Component.translatable(
                    "message.sre.progression.custom_card_double_cost_reminder",
                    CUSTOM_CARD_DAILY_NORMAL_USES, CUSTOM_CARD_DOUBLED_COST));
        }
    }

    // ====================== 自定义卡的每日职业池 ======================

    /**
     * 玩家今日的个人职业池（职业 ID 字符串，见 {@link CustomCardRolePool}）。
     *
     * <p>
     * 候选口径与 {@code RoleAssignmentPool} 一致：排掉原版特殊职业（平民 / 杀手 / 迷失者 / 游客）
     * 与模式专属职业，再排掉被禁用 / 被职业轮换关掉的职业——这些职业本来就进不了本局职业池，
     * 让玩家选到只能白退卡。地图级限制（{@code AreasSettings}）不进这里：地图每局不同，
     * 而池子一天才刷新一次，留给分配阶段裁决。
     */
    public static List<String> dailyRolePool(ServerPlayer player) {
        return dailyRolePool(player.getUUID());
    }

    public static List<String> dailyRolePool(UUID uuid) {
        return dailyRolePool(uuid, CustomCardRolePool.dayIndex(System.currentTimeMillis()));
    }

    private static List<String> dailyRolePool(UUID uuid, long day) {
        return CustomCardRolePool.build(uuid, day, selectableRoleIds(), effectiveDailyRoleCount(uuid));
    }

    /** 玩家自定义卡每日职业池的容量上限覆盖值；0 表示跟随全局配置。 */
    public static int customCardRolePoolLimit(UUID uuid) {
        return getEntry(uuid).state.customCardDailyRoleCount;
    }

    /** 玩家今日职业池实际使用的容量：个人覆盖优先，其次全局配置，最后默认值。 */
    public static int effectiveDailyRoleCount(UUID uuid) {
        int override = customCardRolePoolLimit(uuid);
        if (override > 0) {
            return override;
        }
        int configured = SREConfig.instance().customCardDailyRoleCount;
        return configured > 0 ? configured : CustomCardRolePool.DEFAULT_SIZE;
    }

    /**
     * 设置单个玩家的自定义卡每日职业池容量上限（0 = 跟随全局配置），写入其背包数据并
     * 经由背包分区持久化到数据库，同时立即向该玩家下发新的今日职业池。
     */
    public static void setCustomCardRolePoolLimit(ServerPlayer player, int limit) {
        Entry entry = getEntry(player.getUUID());
        entry.state.customCardDailyRoleCount = Math.max(0,
                Math.min(CustomCardRolePool.MAX_SIZE, limit));
        markDirty(player, entry);
        sendPendingCard(player);
        flushAfterMutation(entry);
    }

    // ====================== 自定义卡的职业冷却 ======================

    /** 玩家自定义卡职业冷却时长的个人覆盖值（分钟）；{@code null} 表示跟随全局配置。 */
    public static Integer customCardCooldownOverrideMinutes(UUID uuid) {
        return getEntry(uuid).state.customCardCooldownMinutes;
    }

    /** 玩家当前实际生效的自定义卡职业冷却分钟数（个人覆盖优先，其次全局配置）。 */
    public static int effectiveCustomCardCooldownMinutes(UUID uuid) {
        return FactionCardCooldown.effectiveCustomRoleCooldownMinutes(getEntry(uuid).state);
    }

    public static long remainingCustomCardRoleCooldownMs(ServerPlayer player, ResourceLocation roleId) {
        return player == null || roleId == null ? 0L
                : remainingCustomCardRoleCooldownMs(player.getUUID(), roleId);
    }

    public static long remainingCustomCardRoleCooldownMs(UUID uuid, ResourceLocation roleId) {
        return FactionCardCooldown.remainingCustomRoleMs(getEntry(uuid).state, roleId);
    }

    public static boolean isCustomCardRoleOnCooldown(ServerPlayer player, ResourceLocation roleId) {
        return remainingCustomCardRoleCooldownMs(player, roleId) > 0L;
    }

    /**
     * 设置单个玩家自定义卡成功兑现后的职业冷却分钟数（0 = 关闭；限制在
     * 0..{@link FactionCardCooldown#MAX_CUSTOM_CARD_COOLDOWN_MINUTES}）。覆盖值写入背包分区并持久化。
     */
    public static void setCustomCardCooldownMinutes(ServerPlayer player, int minutes) {
        Entry entry = getEntry(player.getUUID());
        entry.state.customCardCooldownMinutes = Math.max(0,
                Math.min(FactionCardCooldown.MAX_CUSTOM_CARD_COOLDOWN_MINUTES, minutes));
        markDirty(player, entry);
        flushAfterMutation(entry);
    }

    /** 清除单个玩家的冷却时长覆盖，恢复为跟随全局配置。 */
    public static void resetCustomCardCooldownMinutes(ServerPlayer player) {
        Entry entry = getEntry(player.getUUID());
        entry.state.customCardCooldownMinutes = null;
        markDirty(player, entry);
        flushAfterMutation(entry);
    }

    /**
     * 重置单个玩家当前全部自定义卡职业冷却记录（同时清理旧版自定义卡种时间戳）。
     * 不改变其冷却时长覆盖；返回清除的职业记录条数。
     */
    public static int resetCustomCardCooldowns(ServerPlayer player) {
        Entry entry = getEntry(player.getUUID());
        int cleared = entry.state.clearCustomCardCooldowns();
        markDirty(player, entry);
        flushAfterMutation(entry);
        return cleared;
    }

    /** 当前仍在冷却中的自定义卡职业及剩余毫秒数（供指令查看，不含已过期记录）。 */
    public static Map<ResourceLocation, Long> activeCustomCardRoleCooldowns(UUID uuid, long now) {
        Map<ResourceLocation, Long> active = new LinkedHashMap<>();
        BackpackState state = getEntry(uuid).state;
        if (state.customCardRoleLastUsedAt == null) {
            return active;
        }
        for (String roleId : state.customCardRoleLastUsedAt.keySet()) {
            ResourceLocation id = ResourceLocation.tryParse(roleId);
            if (id == null) {
                continue;
            }
            long remaining = FactionCardCooldown.remainingCustomRoleMs(state, id, now);
            if (remaining > 0L) {
                active.put(id, remaining);
            }
        }
        return active;
    }

    private static void flushAfterMutation(Entry entry) {
        // 没有远端基线或正在同步时，沿用背包日志的周期重试。
        if (entry.loaded && entry.dirty && entry.expectedRevisions != null
                && !entry.loadInFlight && entry.write == null && canSyncNow()) {
            startWrite(entry);
        }
    }

    /** Re-evaluate the live configuration; maxSpawn and enableChance can change without registry changes. */
    private static List<String> selectableRoleIds() {
        List<String> ids = new ArrayList<>();
        for (SRERole role : TMMRoles.ROLES.values()) {
            if (isSelectableForCustomCard(role)) ids.add(role.identifier().toString());
        }
        return ids;
    }

    /** 单个职业能不能被自定义卡选中：非模式专属、非原版特殊职业、未排除且当前没被禁用 / 关掉。 */
    public static boolean isSelectableForCustomCard(SRERole role) {
        return isStructurallySelectable(role)
                && !isExcludedFromCustomCardPool(role)
                && !SREDisableManager.isRoleDisabled(role)
                && (!HarpyModLoaderConfig.HANDLER.instance().useCustomRoleWeights
                    || ModdedWeights.getRoleWeight(role) > 0)
                && Harpymodloader.getOccupationRoles(role).stream()
                    .noneMatch(SREDisableManager::isRoleDisabled);
    }

    /** A card can bypass a failed chance roll, but cannot bypass the round's player limits. */
    public static boolean isSelectableForCustomCard(SRERole role, int playerCount) {
        return withinCustomCardPlayerLimits(role, playerCount) && isSelectableForCustomCard(role);
    }

    static boolean withinCustomCardPlayerLimits(SRERole role, int playerCount) {
        if (role == null) return false;
        var spawn = role.spawnInfo;
        return spawn == null || (playerCount >= spawn.minEnabledPlayer
                && (spawn.maxEnabledPlayer < 0 || playerCount <= spawn.maxEnabledPlayer));
    }

    /** 管理员在自定义卡管理页中显式排除的职业，不进入每日刷新池也不允许兑现。 */
    public static boolean isExcludedFromCustomCardPool(SRERole role) {
        if (role == null) {
            return true;
        }
        HarpyModLoaderConfig config = HarpyModLoaderConfig.HANDLER.instance();
        return config != null && config.isCustomCardRoleDisabled(role.identifier().toString());
    }

    /** 自定义卡刷新池排除列表变更后立即刷新在线玩家每日池与数据库目录。 */
    public static void refreshDailyPoolsNow(MinecraftServer server) {
        if (server == null) {
            return;
        }
        List<String> enabled = selectableRoleIds();
        enabled.sort(Comparator.naturalOrder());
        long now = System.currentTimeMillis();
        lastDailyPoolFingerprint = CustomCardRolePool.dayIndex(now) + "|"
                + SREConfig.instance().customCardDailyRoleCount + "|" + String.join(",", enabled);
        nextDailyPoolSyncAt = now + 5_000L;
        server.getPlayerList().getPlayers().forEach(BackpackManager::sendPendingCard);
        publishCustomCardCatalogIfChanged(true);
    }

    /** 与运行期启用状态无关的那部分过滤（可缓存）。 */
    public static boolean isStructurallySelectable(SRERole role) {
        if (role == null || role.isOtherModeRole()) {
            return false;
        }
        if (Harpymodloader.VANNILA_ROLES.contains(role) || Harpymodloader.SPECIAL_ROLES.contains(role)) {
            return false;
        }
        if (role instanceof LooseEndRole || VariantLooseEndRole.isVariant(role)) {
            return false;
        }
        if (role.isEventNeutral() || role.hasRoundEvent()) {
            return false;
        }
        if (role.defaultMaxCount == 0 || (role.spawnInfo != null && role.spawnInfo.maxSpawn == 0)) {
            return false;
        }
        if (role.defaultEnableChance == 0 || (role.spawnInfo != null && role.spawnInfo.enableChance == 0)) {
            return false;
        }
        return true;
    }

    /**
     * 「志愿海选」一阶段的可选职业判定。
     *
     * <p><b>与 {@link #isStructurallySelectable} 的唯一差别</b>：不排除「自然刷新上限为 0」的职业。
     *
     * <p>{@code setDefaultMax(0)} / {@code setDefaultEnableChance(0)} 表示的是
     * <b>自然刷新</b>的上限（这类职业平时只能随主职业一起出现，例如飞行员、诡客、摘星者），
     * 而不是「不可被玩家选中」。海选是玩家主动点选，候选池应当收录<b>全部职业</b>，
     * 否则这些职业在这一阶段根本搜不到、也志愿不了。
     *
     * <p>其它模式职业、原版特殊职业、亡命徒与命令方块事件职业仍然排除（它们本来就不是职业池的一员）。
     *
     * @param role 职业
     * @return 是否可以出现在海选候选池里
     */
    public static boolean isDraftSelectable(SRERole role) {
        if (role == null || role.isOtherModeRole()) {
            return false;
        }
        if (Harpymodloader.VANNILA_ROLES.contains(role) || Harpymodloader.SPECIAL_ROLES.contains(role)) {
            return false;
        }
        if (role instanceof LooseEndRole || VariantLooseEndRole.isVariant(role)) {
            return false;
        }
        if (role.isEventNeutral() || role.hasRoundEvent()) {
            return false;
        }
        return true;
    }
    /**
     * 统一的「使用一张卡」入口：{@code consumed} 是被扣掉的那张卡，{@code target} 是本局要强制的目标阵营。
     *
     * <p>
     * 固定阵营卡两者相同；自定义卡传 {@code consumed = }{@link FactionCardType#CUSTOM}、
     * {@code target} 为玩家选中的阵营。目标阵营同时决定硬强制（{@code ForcePlayerTeam}）与选人加成，
     * 而分不到时退还的始终是 {@code consumed}（见 {@link FactionCardForcing}）。
     */
    public static ActivateResult activateCardResult(ServerPlayer player, FactionCardType consumed,
            FactionCardType target) {
        if (consumed == null || consumed == FactionCardType.NONE) return ActivateResult.INVALID;
        if (target == null || !target.isSelectableTarget()
                || (consumed != FactionCardType.CUSTOM && consumed != target)) {
            return ActivateResult.NEEDS_TARGET;
        }
        if (!isLoaded(player.getUUID()) || getEntry(player.getUUID()).awaitingSettlement) return ActivateResult.NOT_LOADED;
        if (SREGameWorldComponent.KEY.get(player.serverLevel()).isRunning()) return ActivateResult.GAME_RUNNING;
        Entry entry = getEntry(player.getUUID());
        int current = entry.state.cards.getOrDefault(consumed, 0);
        if (current < 1) {
            return ActivateResult.NO_CARD;
        }
        if (!entry.state.canActivateCard(consumed)
                || FactionCardForcing.hasPending(player.getUUID())
                || PlayerRoleWeightManager.ForcePlayerTeam.containsKey(player.getUUID())) {
            return ActivateResult.ALREADY_ACTIVE;
        }
        if (FactionCardCooldown.isOnCooldown(entry.state, consumed)) {
            return ActivateResult.ON_COOLDOWN;
        }
        long now = System.currentTimeMillis();
        long day = CustomCardRolePool.dayIndex(now);
        int cost = cardCost(entry.state, consumed, now);
        if (current < cost) {
            return ActivateResult.INSUFFICIENT_CARDS;
        }
        try {
            if (!FactionCardForcing.activate(player.getUUID(), entry.state, consumed, target.getTypeRoleId(),
                    now, () -> markDirty(null, entry))) return ActivateResult.INVALID;
        } catch (UncheckedIOException failure) {
            LOGGER.error("阵营卡预留写入失败 {}", player.getUUID(), failure);
            return ActivateResult.NOT_SAVED;
        }
        send(player, entry);
        sendPendingCard(player);
        Component message = consumed == FactionCardType.CUSTOM
                ? Component.translatable("message.sre.progression.custom_card_activated",
                        Component.translatable(target.displayName))
                : Component.translatable("message.sre.progression.faction_card_activated",
                        Component.translatable(consumed.displayName));
        player.sendSystemMessage(message);
        player.displayClientMessage(message, true);
        sendCustomCardCostReminder(player, entry.state, consumed, cost, day);
        return ActivateResult.SUCCESS;
    }

    public static long remainingCooldownMs(ServerPlayer player, FactionCardType type) {
        return FactionCardCooldown.remainingMs(getEntry(player.getUUID()).state, type);
    }

    /** Refund only the outstanding reservation, including its previous cooldown. */
    public static boolean refundFactionCard(ServerPlayer player, FactionCardType type) {
        return refundFactionCard(player.getUUID(), player, type, null);
    }

    static boolean refundFactionCard(UUID id, ServerPlayer player, FactionCardType type, ResourceLocation target) {
        Entry entry = ENTRIES.get(id);
        if (entry == null || !entry.loaded) {
            return false;
        }
        if (!entry.state.pendingCustomRoleId.equals(target == null ? "" : target.toString())) return false;
        if (entry.state.pendingFactionCard == FactionCardType.CUSTOM
                && type == FactionCardType.fromRoleType(entry.state.pendingFactionCardRoleType())) {
            type = FactionCardType.CUSTOM;
        }
        if (type == null || type == FactionCardType.NONE || entry.state.pendingFactionCard != type) return false;
        clearCardRequest(id);
        return persistRefund(player, entry);
    }

    private static void clearCardRequest(UUID id) {
        var forced = PlayerRoleWeightManager.ForcePlayerTeam.get(id);
        if (forced != null && forced.type() == ForceTeamType.CARD) {
            PlayerRoleWeightManager.ForcePlayerTeam.remove(id);
        }
        FactionCardForcing.unregister(id);
    }

    /** 写入失败时保留旧的派角要求，成功后先撤销旧要求再通知客户端。 */
    static boolean persistSelection(UUID id, boolean clearRequest, Runnable persist) {
        try {
            persist.run();
        } catch (UncheckedIOException failure) {
            LOGGER.error("背包预留写入失败 {}", id, failure);
            return false;
        }
        if (clearRequest) clearCardRequest(id);
        return true;
    }

    public static ChoiceResult selectRole(ServerPlayer player, String rawRoleId) {
        if (!isLoaded(player.getUUID()) || getEntry(player.getUUID()).awaitingSettlement) {
            return ChoiceResult.NOT_LOADED;
        }
        if (SREGameWorldComponent.KEY.get(player.serverLevel()).isRunning()) {
            return ChoiceResult.GAME_RUNNING;
        }
        ResourceLocation roleId = ResourceLocation.tryParse(rawRoleId);
        SRERole role = roleId == null ? null : TMMRoles.getRole(roleId);
        if (!isSelectableRole(role)) {
            return ChoiceResult.INVALID_ROLE;
        }

        Entry entry = getEntry(player.getUUID());
        if (!entry.state.pendingCustomRoleId.isBlank()
                || (PlayerRoleWeightManager.ForcePlayerTeam.containsKey(player.getUUID())
                        && entry.state.pendingFactionCard == FactionCardType.NONE)) {
            return ChoiceResult.ALREADY_FORCED;
        }
        boolean replaced = entry.state.pendingFactionCard != FactionCardType.NONE;
        int reservedCost = entry.state.pendingFactionCardCost();
        if (!entry.state.reserveRoleChoice(role.identifier().toString())) return ChoiceResult.NO_CARD;
        if (!persistSelection(player.getUUID(), replaced, () -> markDirty(null, entry))) return ChoiceResult.NOT_SAVED;
        send(player, entry);
        if (replaced) {
            sendPendingCard(player);
            sendRefundReminder(player, reservedCost);
        }
        return ChoiceResult.SUCCESS;
    }

    public static ChoiceResult cancelSelection(ServerPlayer player) {
        if (!isLoaded(player.getUUID()) || getEntry(player.getUUID()).awaitingSettlement) {
            return ChoiceResult.NOT_LOADED;
        }
        if (SREGameWorldComponent.KEY.get(player.serverLevel()).isRunning()) {
            return ChoiceResult.GAME_RUNNING;
        }
        Entry entry = getEntry(player.getUUID());
        int reservedCost = entry.state.pendingFactionCardCost();
        if (CardSettlement.settle(entry.state, null, -1) == CardSettlement.Result.NONE) {
            return ChoiceResult.NO_SELECTION;
        }
        if (!persistSelection(player.getUUID(), true, () -> markDirty(null, entry))) return ChoiceResult.NOT_SAVED;
        send(player, entry);
        sendPendingCard(player);
        sendRefundReminder(player, reservedCost);
        return ChoiceResult.SUCCESS;
    }

    /** Rebuild the role-pool weights for this round before GameInitializeEvent computes role maxima. */
    public static void prepareCardTargets(net.minecraft.server.level.ServerLevel world, List<ServerPlayer> players) {
        Map<UUID, CardSettlement.Reservation> reservations = new HashMap<>();
        ROUND_RESERVATIONS.put(world.dimension().location(), reservations);
        for (ServerPlayer player : players) {
            UUID id = player.getUUID();
            Entry entry = ENTRIES.get(id);
            if (entry == null || !entry.loaded || entry.awaitingSettlement) continue;
            var reservation = CardSettlement.Reservation.capture(entry.state);
            if (reservation == null) continue;
            reservations.put(id, reservation);
            if (reservation.customRole().isBlank() || Harpymodloader.FORCED_MODDED_ROLE.containsKey(id)
                    || PlayerRoleWeightManager.ForcePlayerTeam.containsKey(id)) continue;
            ResourceLocation roleId = ResourceLocation.tryParse(reservation.customRole());
            SRERole role = roleId == null ? null : TMMRoles.getRole(roleId);
            if (isSelectableForCustomCard(role, players.size())) {
                FactionCardForcing.registerRole(id, reservation.card(), role, entry.state.pendingFactionCardCost());
            }
        }
    }

    /** Resolve persistent role choices after the map and mode are finalized. */
    public static void prepareRoleChoices(net.minecraft.server.level.ServerLevel world,
            List<ServerPlayer> players, GameMode mode) {
        var modeId = mode.identifier;
        boolean draftKillerSlots = modeId.equals(SREGameModes.VOLUNTEER_MODE_ID)
                || modeId.equals(SREGameModes.VOLUNTEER_OPEN_SELECT_MODE_ID)
                || modeId.equals(SREGameModes.ROLE_ROTATION_MODE_ID)
                || modeId.equals(SREGameModes.ROLE_ROTATION_HIDE_MODE_ID)
                || modeId.equals(SREGameModes.ROLE_ROTATION_SINGLE_SELECT_MODE_ID)
                || modeId.equals(SREGameModes.ROLE_ROTATION_SINGLE_SELECT_HIDE_MODE_ID);
        boolean hideAndSeek = modeId.equals(SREGameModes.HIDE_AND_SEEK_MODE_ID);
        boolean puppetRestricted = modeId.equals(SREGameModes.CLASS_CHANGE_MODE_ID)
                || modeId.equals(SREGameModes.VOLUNTEER_MODE_ID)
                || modeId.equals(SREGameModes.ROLE_ROTATION_SINGLE_SELECT_MODE_ID)
                || modeId.equals(SREGameModes.ROLE_ROTATION_SINGLE_SELECT_HIDE_MODE_ID);
        boolean supportedMode = draftKillerSlots || hideAndSeek
                || modeId.equals(SREGameModes.MURDER_ID)
                || modeId.equals(SREGameModes.VTUBER_MODE_ID)
                || modeId.equals(SREGameModes.HK_VTUBER_MODE_ID)
                || modeId.equals(SREGameModes.LOVERS_MODE_ID)
                || modeId.equals(SREGameModes.REFUGEE_MODE_ID)
                || modeId.equals(SREGameModes.REFUGEE_LOVER_MODE_ID)
                || modeId.equals(SREGameModes.CLASS_CHANGE_MODE_ID)
                || modeId.equals(SREGameModes.CUSTOM_SELECTED_MODE_ID);
        String requiredFlag = modeId.equals(SREGameModes.HK_VTUBER_MODE_ID) ? "hkvtuber"
                : modeId.equals(SREGameModes.VTUBER_MODE_ID) ? "vtuber" : null;
        for (ServerPlayer player : players) {
            Entry entry = ENTRIES.get(player.getUUID());
            if (entry == null || !entry.loaded || entry.awaitingSettlement || entry.state.pendingFactionCard == FactionCardType.NONE
                    || !entry.state.pendingRoleId.isBlank() || !entry.state.pendingCustomRoleId.isBlank()) {
                continue;
            }
            var forced = PlayerRoleWeightManager.ForcePlayerTeam.get(player.getUUID());
            if (Harpymodloader.FORCED_MODDED_ROLE.containsKey(player.getUUID())
                    || (forced != null && forced.type() != ForceTeamType.CARD)) {
                refundFactionCard(player, entry.state.pendingFactionCard);
                continue;
            }
            int targetRoleType = entry.state.pendingFactionCardRoleType();
            PlayerRoleWeightManager.ForcePlayerTeam.put(player.getUUID(),
                    new ForceTeamInfo(targetRoleType, ForceTeamType.CARD));
            PlayerRoleWeightManager.setCardFactionBoost(player.getUUID(), targetRoleType,
                    FactionCardForcing.PICK_BOOST_MULTIPLIER);
        }
        if (!supportedMode) {
            for (ServerPlayer player : players) {
                refundPendingRole(player, "message.sre.backpack.choice.mode_refund");
            }
            return;
        }

        AreasWorldComponent areas = AreasWorldComponent.KEY.get(world);
        int killers = draftKillerSlots ? RoleCountManager.getDraftKillerCount(players.size())
                : RoleCountManager.getKillerCount(players.size());
        int vigilantes = RoleCountManager.getVigilanteCount(players.size());
        int neutrals = hideAndSeek ? 0 : RoleCountManager.getNeutralCount(players.size());
        Map<Integer, Integer> factionCapacities = new HashMap<>(Map.of(4, killers, 5, vigilantes, 2, neutrals,
                1, Math.max(0, players.size() - killers - vigilantes - neutrals)));
        boolean halloweenSeatReserved = !players.isEmpty() && modeId.equals(SREGameModes.MURDER_ID)
                && AllRoleRotationSavedData.get(world).isEnabled()
                && AllRoleRotation.reserveHalloweenSeat(world, factionCapacities);
        List<BackpackRoleChoiceResolver.Request> applicants = new ArrayList<>();
        Map<String, Integer> reserved = new HashMap<>();
        Map<Integer, Integer> reservedFactions = new HashMap<>();
        for (ServerPlayer player : players) {
            Entry entry = ENTRIES.get(player.getUUID());
            if (entry == null || !entry.loaded || entry.awaitingSettlement || entry.state.pendingRoleId.isBlank()) {
                continue;
            }
            if (Harpymodloader.FORCED_MODDED_ROLE.containsKey(player.getUUID())) {
                refundPendingRole(player, "message.sre.backpack.choice.admin_refund");
                continue;
            }
            ResourceLocation roleId = ResourceLocation.tryParse(entry.state.pendingRoleId);
            SRERole role = roleId == null ? null : TMMRoles.getRole(roleId);
            if (!isSelectableRole(role)) {
                refundPendingRole(player, "message.sre.backpack.choice.unavailable_refund");
                continue;
            }
            int roleType = role.getRoleType();
            if ((requiredFlag != null && !role.isFlag(requiredFlag))
                    || (hideAndSeek && roleType != 1 && roleType != 5)
                    || (puppetRestricted && role == org.agmas.noellesroles.role.ModRoles.PUPPETEER)) {
                refundPendingRole(player, "message.sre.backpack.choice.mode_refund");
                continue;
            }
            if (areas == null || !isRoleAllowedOnMap(role, areas.mapName, areas.areasSettings)) {
                refundPendingRole(player, "message.sre.backpack.choice.map_refund");
                continue;
            }
            int minimumPlayers = role.spawnInfo.minEnabledPlayer;
            if (minimumPlayers > players.size()) {
                Component message = Component.translatable("message.sre.backpack.choice.minimum_players_refund",
                        minimumPlayers, players.size());
                refundPendingRole(player, message);
                continue;
            }
            int maximumPlayers = role.spawnInfo.maxEnabledPlayer;
            if (maximumPlayers >= 0 && players.size() > maximumPlayers) {
                refundPendingRole(player, "message.sre.backpack.choice.unavailable_refund");
                continue;
            }
            int occupiedSlots = halloweenSeatReserved && role == ModRoles.UNDEAD_LORD
                    ? 0 : Math.max(1, role.getOccupiedRoleCount());
            applicants.add(new BackpackRoleChoiceResolver.Request(player.getUUID(), role.identifier().toString(),
                    roleType, occupiedSlots));
        }
        for (ServerPlayer player : players) {
            SRERole role = Harpymodloader.FORCED_MODDED_ROLE.get(player.getUUID());
            if (role != null) {
                reserved.merge(role.identifier().toString(), 1, Integer::sum);
                if (!halloweenSeatReserved || role != ModRoles.UNDEAD_LORD) {
                    reservedFactions.merge(BackpackRoleChoiceResolver.faction(role.getRoleType()),
                            Math.max(1, role.getOccupiedRoleCount()), Integer::sum);
                }
            }
        }

        Map<String, Integer> capacities = new HashMap<>();
        for (BackpackRoleChoiceResolver.Request request : applicants) {
            ResourceLocation roleId = ResourceLocation.tryParse(request.roleId());
            // An enabled role can be reserved even when its random spawn chance is zero.
            int capacity = halloweenSeatReserved && ModRoles.UNDEAD_LORD.identifier().equals(roleId)
                    ? 1 : Math.max(1, Harpymodloader.ROLE_MAX.getOrDefault(roleId, 1));
            capacities.put(request.roleId(), capacity);
        }
        BackpackRoleChoiceResolver.Resolution resolution = BackpackRoleChoiceResolver.resolve(
                applicants, capacities, reserved, factionCapacities, reservedFactions, new Random(world.random.nextLong()));
        for (Map.Entry<UUID, String> winner : resolution.winners().entrySet()) {
            ResourceLocation roleId = ResourceLocation.tryParse(winner.getValue());
            SRERole role = roleId == null ? null : TMMRoles.getRole(roleId);
            ServerPlayer player = world.getServer().getPlayerList().getPlayer(winner.getKey());
            if (player != null && role != null) {
                Harpymodloader.FORCED_MODDED_ROLE.put(player.getUUID(), role);
                ROLE_CHOICE_RESERVATIONS.put(player.getUUID(), role);
            }
        }
        for (UUID loser : resolution.losers()) {
            ServerPlayer player = world.getServer().getPlayerList().getPlayer(loser);
            if (player != null) {
                refundPendingRole(player, "message.sre.backpack.choice.conflict_refund");
            }
        }
    }

    public static SRERole reservedRoleChoice(UUID playerId) {
        return ROLE_CHOICE_RESERVATIONS.get(playerId);
    }

    public static void cancelRoundRoleChoices(net.minecraft.server.level.ServerLevel world) {
        var reservations = ROUND_RESERVATIONS.remove(world.dimension().location());
        if (reservations != null) {
            for (UUID id : reservations.keySet()) {
                clearCardRequest(id);
                Entry entry = ENTRIES.get(id);
                if (entry != null) releaseIfIdle(entry);
            }
        }
        clearRoleChoiceReservations();
    }

    private static void clearRoleChoiceReservations() {
        ROLE_CHOICE_RESERVATIONS.forEach(Harpymodloader.FORCED_MODDED_ROLE::remove);
        ROLE_CHOICE_RESERVATIONS.clear();
    }

    private static boolean isSelectableRole(SRERole role) {
        return BackpackRoleChoiceResolver.canChooseAlone(role)
                && role != TMMRoles.DISCOVERY_CIVILIAN && role != TMMRoles.LOOSE_END
                && !SREDisableManager.isRoleDisabled(role) && RoleRosterManager.isRoleEnabled(role);
    }

    private static boolean isRoleAllowedOnMap(SRERole role, String mapName, AreasSettings settings) {
        if (mapName == null || settings == null) {
            return false;
        }
        if (containsConfiguredRole(settings.disabledRoles, role)) {
            return false;
        }
        // 地图显式启用或强制的职业不受普通地图生成限制。
        if (containsConfiguredRole(settings.enabledRoles, role)
                || containsConfiguredRole(settings.forcedRoles, role)) {
            return true;
        }
        return role.canSpawnInMap(mapName, settings)
                && (role.spawnInfo.map.isEmpty() || role.spawnInfo.map.contains(mapName));
    }

    private static boolean containsConfiguredRole(Set<String> configuredRoles, SRERole role) {
        if (configuredRoles == null) {
            return false;
        }
        String fullId = role.identifier().toString();
        String path = role.identifier().getPath();
        return configuredRoles.stream().anyMatch(id -> id != null
                && (fullId.equals(id.trim()) || path.equals(id.trim())));
    }

    private static void refundPendingRole(ServerPlayer player, String messageKey) {
        refundPendingRole(player, Component.translatable(messageKey));
    }

    private static void refundPendingRole(ServerPlayer player, Component message) {
        Entry entry = ENTRIES.get(player.getUUID());
        if (entry == null || !entry.loaded || entry.awaitingSettlement || entry.state.pendingRoleId.isBlank()) {
            return;
        }
        if (!persistRefund(player, entry)) return;
        player.sendSystemMessage(message);
        player.displayClientMessage(message, true);
    }

    private static boolean persistRefund(ServerPlayer player, Entry entry) {
        if (entry.awaitingSettlement) return false;
        var pending = PendingCardSettlements.get(entry.server);
        var reservation = CardSettlement.Reservation.capture(entry.state);
        if (reservation == null) return false;
        int reservedCost = entry.state.pendingFactionCardCost();
        pending.add(entry.id, reservation, null, -1);
        var result = pending.settle(entry.id, entry.state, () -> markDirty(null, entry));
        entry.awaitingSettlement = pending.reservation(entry.id) != null;
        if (result == CardSettlement.Result.NONE) return false;
        if (reservation.card() == FactionCardType.CUSTOM) flushAfterMutation(entry);
        if (player != null) {
            send(player, entry);
            sendPendingCard(player);
            sendRefundReminder(player, reservedCost);
        }
        return true;
    }

    // ====================== 待生效卡（客户端镜像） ======================

    /** 背包分区之外的第二个分区：本局待兑现的阵营卡，只给界面显示「本局已生效」用。 */
    public static final String CARD_PART = "card_force";

    private static final AtomicLong CARD_PART_STAMP = new AtomicLong();

    /** 客户端缓存按 updatedAt 丢弃旧包，所以这里保证时间戳单调递增。 */
    private static long nextCardPartStamp() {
        return CARD_PART_STAMP.updateAndGet(previous -> Math.max(previous + 1L, System.currentTimeMillis()));
    }

    /**
     * 把「本局待兑现的卡」+「今日个人职业池」推给客户端；没有待生效卡时推空卡状态但保留池子。
     *
     * <p>
     * 池子随这个分区一起下发，客户端打开自定义卡选择界面时就不必再自己算一遍
     * （算法虽然可复现，但职业启用状态只有服务端知道）。
     */
    static void sendPendingCard(ServerPlayer player) {
        BackpackState backpack = getEntry(player.getUUID()).state;
        FactionCardType target = FactionCardType.fromRoleType(backpack.pendingFactionCardRoleType());
        long stamp = nextCardPartStamp();
        PendingCardState state = backpack.pendingFactionCard == FactionCardType.NONE
                ? PendingCardState.none(stamp)
                : PendingCardState.of(backpack.pendingFactionCard, target, backpack.pendingCustomRoleId, stamp);
        state.dailyPool = dailyRolePool(player.getUUID());
        ServerPlayNetworking.send(player,
                new PlayerDataPartSyncPayload(player.getUUID(), CARD_PART, GSON.toJson(state), stamp));
    }

    /** 只重发「今日个人职业池」（例如刚打开选择界面）。 */
    public static void resendDailyPool(ServerPlayer player) {
        sendPendingCard(player);
    }

    /** 订单回执登记后再同步背包，避免网络异常导致同一订单再次扣款。 */
    public static void resendBackpack(ServerPlayer player) {
        send(player, getEntry(player.getUUID()));
    }

    /** 命令开屏前可调用以保证客户端数据新鲜。 */
    public static void resend(ServerPlayer player) {
        resendBackpack(player);
        resendDailyPool(player);
    }

    public static boolean isLoaded(UUID playerUuid) {
        Entry entry = ENTRIES.get(playerUuid);
        return entry != null && entry.loaded;
    }

    public static boolean flushBlocking(UUID playerUuid) {
        Entry entry = ENTRIES.get(playerUuid);
        if (entry == null || !entry.loaded || entry.loadInFlight || entry.expectedRevisions == null
                || !canSyncNow()) return false;
        if (!entry.dirty && entry.write == null) return true;
        CompletableFuture<Boolean> write = entry.write != null ? entry.write : startWrite(entry);
        if (write == null) return false;
        try {
            boolean success = write.get(FLUSH_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            finishWrite(entry, write, success, null);
            return success && !entry.dirty;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            // The callback still reconciles the write if this wait times out.
        }
        return false;
    }

    // ====================== 迁移（移动，一次性） ======================

    /**
     * 把通行证的 {@code factionCards} 计数搬入背包并清零通行证侧。须在背包与通行证两侧 DB 记录都加载完成后调用，
     * 在通行证与背包分别完成远端读取时检查。
     * 严格顺序：先落背包并置 migrated，再清/落通行证 —— 任一步失败都不会丢卡或重复计数。
     */
    public static void migrateIfNeeded(ServerPlayer player) {
        UUID uuid = player.getUUID();
        Entry entry = ENTRIES.get(uuid);
        if (entry == null || !entry.loaded || !ProgressionDataManager.isLoaded(uuid)
                || (SREConfig.instance().mysqlPlayerSyncEnabled && (!canSyncNow()
                    || entry.expectedRevisions == null || entry.write != null || entry.loadInFlight))) {
            return; // 等两侧都加载完，由后完成者再触发
        }
        BackpackState bp = entry.state;
        ProgressionState pg = ProgressionDataManager.get(player);
        entry.lastMigrationAttemptAt = System.currentTimeMillis();

        try {
            if (!BackpackCardMigration.migrate(bp, pg.factionCards, () -> {
                markDirty(null, entry);
                return !SREConfig.instance().mysqlPlayerSyncEnabled || flushBlocking(uuid);
            })) return;
        } catch (UncheckedIOException failure) {
            LOGGER.error("玩家 {} 的旧卡迁移写入失败，保留通行证数据等待重试", uuid, failure);
            return;
        }
        ProgressionDataManager.markFactionCardsCleared(player);
        ProgressionDataManager.flushBlocking(uuid);
        send(player, entry);
        LOGGER.info("Migrated faction cards from progression to backpack for {}", uuid);
    }

    // ====================== 生命周期 ======================

    private static void onJoin(ServerPlayer player) {
        Entry entry = getEntry(player.getUUID());
        entry.online = true;
        bind(player.serverLevel().getServer(), entry);
        send(player, entry);
        sendPendingCard(player);
        if (SREConfig.instance().mysqlPlayerSyncEnabled) {
            if (!entry.loadInFlight && entry.write == null) entry.expectedRevisions = null;
            if (!entry.loaded && !entry.blocked && !entry.loadInFlight) INITIAL_READS.add(entry);
        } else {
            migrateIfNeeded(player);
        }
    }

    private static void bind(MinecraftServer server, Entry entry) {
        boolean configured = SREConfig.instance().mysqlPlayerSyncEnabled;
        if (entry.server == server && (!configured || entry.replicaMode)) return;
        BackpackSavedData storage = BackpackSavedData.get(server);
        entry.server = server;
        entry.awaitingSettlement = PendingCardSettlements.get(server).reservation(entry.id) != null;
        entry.replicaMode = configured || storage.replicaMetadata(entry.id) != null;
        if (entry.replicaMode || storage.isUnreadable(entry.id)) {
            entry.restore(storage, entry.id);
        } else {
            String json = storage.get(entry.id);
            try {
                entry.state = json == null ? BackpackState.createDefault() : fromJson(json);
            } catch (RuntimeException failure) {
                entry.blocked = true;
                entry.loaded = false;
                LOGGER.error("Cannot read local backpack for {}; preserving saved data", entry.id, failure);
                return;
            }
            entry.updatedAt = entry.state.version;
            entry.loaded = true;
        }
    }

    private static boolean canSyncNow() {
        return SREConfig.instance().mysqlPlayerSyncEnabled && MysqlPlayerDataStore.isAvailable()
                && !MysqlPlayerDataStore.isConnectionBackoffActive();
    }

    private static void readRemote(Entry entry) {
        MinecraftServer server = entry.server;
        BackpackSavedData storage = BackpackSavedData.get(server);
        entry.lastReadAt = System.currentTimeMillis();
        String ackKey;
        try {
            ackKey = storage.acknowledgementKey();
        } catch (UncheckedIOException failure) {
            LOGGER.error("Could not open the local backpack journal for {}", entry.id, failure);
            return;
        }
        entry.loadInFlight = true;
        MysqlPlayerDataStore.loadBatchAsync(entry.id, List.of(PART, ackKey)).whenComplete((records, failure) ->
                server.execute(() -> {
                    if (ENTRIES.get(entry.id) != entry) return;
                    entry.loadInFlight = false;
                    if (failure != null) {
                        if (!MysqlPlayerDataStore.isConnectionFailure(failure)) {
                            LOGGER.warn("Failed to read backpack for {}", entry.id, failure);
                        }
                    } else {
                        boolean wasLoaded = entry.loaded;
                        BackpackState previous = entry.state;
                        try {
                            entry.receive(storage, entry.id, records);
                        } catch (RuntimeException e) {
                            entry.expectedRevisions = null;
                            LOGGER.error("Could not reconcile the cached backpack for {}", entry.id, e);
                            return;
                        }
                        if (!java.util.Objects.equals(CardSettlement.Reservation.capture(previous),
                                CardSettlement.Reservation.capture(entry.state))) {
                            clearCardRequest(entry.id);
                        }
                        ServerPlayer player = server.getPlayerList().getPlayer(entry.id);
                        if (entry.online && player != null) {
                            send(player, entry);
                            if (!wasLoaded || previous.pendingFactionCard != entry.state.pendingFactionCard
                                    || !previous.pendingCustomRoleId.equals(entry.state.pendingCustomRoleId)
                                    || previous.customCardDailyRoleCount != entry.state.customCardDailyRoleCount
                                    || previous.pendingFactionCardRoleType() != entry.state.pendingFactionCardRoleType()) {
                                sendPendingCard(player);
                            }
                            migrateIfNeeded(player);
                        }
                    }
                    releaseIfIdle(entry);
                }));
    }

    private static void onDisconnect(ServerPlayer player) {
        Entry entry = ENTRIES.get(player.getUUID());
        if (entry != null) {
            entry.online = false;
            INITIAL_READS.remove(entry);
            releaseIfIdle(entry);
        }
    }

    private static void releaseIfIdle(Entry entry) {
        if (!entry.online && !entry.dirty && !entry.awaitingSettlement && !entry.loadInFlight && entry.write == null
                && ROUND_RESERVATIONS.values().stream().noneMatch(round -> round.containsKey(entry.id))) {
            ENTRIES.remove(entry.id, entry);
        }
    }

    /** 与 MySQL 的两个工作线程对齐。初次读取优先，断线或读取失败仍走原来的退避。 */
    static <T> void dispatchInitialReads(java.util.LinkedHashSet<T> waiting, int inFlight,
            java.util.function.Consumer<T> start) {
        for (int i = inFlight; i < 2 && !waiting.isEmpty(); i++) start.accept(waiting.removeFirst());
    }

    private static void tick(MinecraftServer server) {
        long now = System.currentTimeMillis();
        if (DAILY_REFRESH.due(now) || now >= nextDailyPoolSyncAt) {
            nextDailyPoolSyncAt = now + 5_000L;
            List<String> enabled = selectableRoleIds();
            enabled.sort(Comparator.naturalOrder());
            String fingerprint = CustomCardRolePool.dayIndex(now) + "|"
                    + SREConfig.instance().customCardDailyRoleCount + "|" + String.join(",", enabled);
            if (!fingerprint.equals(lastDailyPoolFingerprint)) {
                lastDailyPoolFingerprint = fingerprint;
                server.getPlayerList().getPlayers().forEach(BackpackManager::resendDailyPool);
            }
        }
        if (!INITIAL_READS.isEmpty() && canSyncNow()) {
            int busy = (int) ENTRIES.values().stream().filter(e -> e.server == server && e.loadInFlight).count();
            dispatchInitialReads(INITIAL_READS, busy, entry -> {
                if (entry.online && entry.server == server && !entry.loaded && !entry.blocked
                        && !entry.loadInFlight && entry.write == null && now - entry.lastReadAt >= FLUSH_INTERVAL_MS) {
                    readRemote(entry);
                }
            });
        }
        if (now < nextSyncAt) return;
        nextSyncAt = now + 1_000L;
        var pending = PendingCardSettlements.get(server);
        if (pending.due(now)) {
            for (UUID id : pending.players()) settlePlayer(server, pending, id);
        }
        if (!SREConfig.instance().mysqlPlayerSyncEnabled) {
            pendingRestored = false;
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                migrateWhenDue(player, getEntry(player.getUUID()), now);
            }
            return;
        }
        if (!pendingRestored) {
            BackpackSavedData storage = BackpackSavedData.get(server);
            for (UUID id : storage.pendingPlayers()) bind(server, getEntry(id));
            for (ServerPlayer player : server.getPlayerList().getPlayers()) bind(server, getEntry(player.getUUID()));
            pendingRestored = true;
        }
        if (!MysqlPlayerDataStore.isAvailable()) MysqlPlayerDataStore.tryReconnect();
        if (!canSyncNow()) return;
        if (now >= nextCatalogSyncAt) publishCustomCardCatalogIfChanged(false);

        // 后台刷新仍按最久未读取的顺序执行，包括已经断开的脏数据。
        Entry candidate = null;
        boolean reading = false;
        for (Entry entry : ENTRIES.values()) {
            if (entry.server != server || entry.blocked || entry.write != null) continue;
            if (entry.loadInFlight) {
                reading = true;
                continue;
            }
            if (entry.expectedRevisions != null && entry.dirty) {
                if (now - entry.lastFlushAt >= FLUSH_INTERVAL_MS) startWrite(entry);
                continue;
            }
            if (!entry.online && !entry.dirty && !entry.awaitingSettlement) continue;
            if (entry.online) {
                ServerPlayer player = server.getPlayerList().getPlayer(entry.id);
                if (player != null) migrateWhenDue(player, entry, now);
                if (entry.expectedRevisions != null && (entry.dirty || entry.write != null)) continue;
            }
            long interval = entry.expectedRevisions == null ? FLUSH_INTERVAL_MS : EXTERNAL_REFRESH_INTERVAL_MS;
            if (now - entry.lastReadAt >= interval && (candidate == null || entry.lastReadAt < candidate.lastReadAt)) {
                candidate = entry;
            }
        }
        if (!reading && candidate != null) readRemote(candidate);
    }

    private static void publishCustomCardCatalogIfChanged(boolean force) {
        long now = System.currentTimeMillis();
        nextCatalogSyncAt = now + CATALOG_SYNC_INTERVAL_MS;
        if (!canSyncNow()) {
            return;
        }
        List<String> ids = new ArrayList<>(selectableRoleIds());
        ids.sort(Comparator.naturalOrder());
        int configuredCount = SREConfig.instance().customCardDailyRoleCount;
        int dailyCount = configuredCount > 0 ? configuredCount : CustomCardRolePool.DEFAULT_SIZE;
        String fingerprint = dailyCount + "|" + String.join(",", ids);
        if (!force && fingerprint.equals(lastPublishedCatalogFingerprint)) {
            return;
        }
        JsonObject payload = new JsonObject();
        JsonArray array = new JsonArray();
        for (String id : ids) {
            array.add(id);
        }
        payload.add("selectableRoleIds", array);
        payload.addProperty("dailyRoleCount", dailyCount);
        payload.addProperty("updatedAt", now);
        String json = GSON.toJson(payload);
        MysqlPlayerDataStore.saveBatchAsync(CUSTOM_CARD_CATALOG_UUID, Map.of(CUSTOM_CARD_CATALOG_KEY, json), now)
                .whenComplete((success, throwable) -> {
                    if (throwable != null) {
                        LOGGER.warn("Failed to publish custom card role catalog", throwable);
                    } else if (Boolean.TRUE.equals(success)) {
                        lastPublishedCatalogFingerprint = fingerprint;
                    }
                });
    }

    private static void migrateWhenDue(ServerPlayer player, Entry entry, long now) {
        if (entry.loaded && now - entry.lastMigrationAttemptAt >= FLUSH_INTERVAL_MS) migrateIfNeeded(player);
    }

    private static CompletableFuture<Boolean> startWrite(Entry entry) {
        BackpackSavedData storage = BackpackSavedData.get(entry.server);
        entry.lastFlushAt = System.currentTimeMillis();
        try {
            Map<String, String> payloads = entry.prepareWrite(storage, entry.id);
            CompletableFuture<Boolean> write = MysqlPlayerDataStore.saveBatchAsyncWithConflictResult(
                    entry.id, payloads, Math.max(1L, entry.updatedAt), entry.expectedRevisions);
            entry.write = write;
            write.whenComplete((success, failure) ->
                    entry.server.execute(() -> finishWrite(entry, write, success, failure)));
            return write;
        } catch (UncheckedIOException e) {
            LOGGER.error("Could not persist the pending backpack write for {}", entry.id, e);
            return null;
        }
    }

    private static void finishWrite(Entry entry, CompletableFuture<Boolean> write, Boolean success, Throwable failure) {
        if (ENTRIES.get(entry.id) != entry || entry.write != write) return;
        entry.write = null;
        if (Boolean.TRUE.equals(success)) {
            try {
                entry.written(BackpackSavedData.get(entry.server), entry.id);
            } catch (UncheckedIOException e) {
                entry.expectedRevisions = null;
                LOGGER.error("Could not checkpoint the backpack acknowledgement for {}", entry.id, e);
            }
        } else {
            // A lost COMMIT response may mean the database already applied this token.
            entry.expectedRevisions = null;
            if (failure != null && !MysqlPlayerDataStore.isConnectionFailure(failure)) {
                LOGGER.warn("Failed to sync backpack for {}", entry.id, failure);
            }
        }
        releaseIfIdle(entry);
    }

    private static void flushPending(MinecraftServer server) {
        if (!canSyncNow()) return;
        for (Entry entry : ENTRIES.values()) {
            if (entry.server == server && entry.dirty && !entry.loadInFlight
                    && entry.write == null && entry.expectedRevisions != null) startWrite(entry);
        }
        // Pending writes already live on disk. Bound the shutdown wait across all players.
        MysqlPlayerDataStore.awaitPendingWrites(FLUSH_TIMEOUT_MS);
    }

    private static Entry getEntry(UUID uuid) {
        return ENTRIES.computeIfAbsent(uuid, Entry::new);
    }

    private static void markDirty(ServerPlayer player, Entry entry) {
        BackpackSavedData storage = BackpackSavedData.get(entry.server);
        if (entry.replicaMode) {
            entry.changed(storage, entry.id);
        } else {
            entry.updatedAt = Math.max(System.currentTimeMillis(), entry.updatedAt + 1L);
            entry.state.rewardHistory.compact();
            storage.put(entry.id, toJson(entry.state, entry.updatedAt));
        }
        if (player != null) send(player, entry);
    }

    private static void send(ServerPlayer player, Entry entry) {
        var config = SREConfig.instance();
        long window = FactionCardCooldown.durationMs(config.enableFactionCardTypeCooldown,
                config.factionCardTypeCooldownMinutes);
        String snapshot = snapshotIfLoaded(entry.state, entry.updatedAt, entry.loaded, System.currentTimeMillis(),
                window, config.customCardRoleCooldownMinutes);
        if (snapshot != null) {
            ServerPlayNetworking.send(player, new PlayerDataPartSyncPayload(player.getUUID(), PART, snapshot, entry.updatedAt));
        }
    }

    static String snapshotIfLoaded(BackpackState state, long updatedAt, boolean loaded) {
        return snapshotIfLoaded(state, updatedAt, loaded, 0L, 0L);
    }

    static String snapshotIfLoaded(BackpackState state, long updatedAt, boolean loaded, long serverTime, long window) {
        return snapshotIfLoaded(state, updatedAt, loaded, serverTime, window,
                FactionCardCooldown.DEFAULT_CUSTOM_CARD_COOLDOWN_MINUTES);
    }

    static String snapshotIfLoaded(BackpackState state, long updatedAt, boolean loaded, long serverTime, long window,
            int configuredRoleMinutes) {
        if (!loaded) return null;
        state.version = updatedAt;
        var json = CLIENT_GSON.toJsonTree(state.normalized()).getAsJsonObject();
        if (serverTime > 0) {
            json.addProperty("cooldownServerTime", serverTime);
            json.addProperty("cooldownWindowMs", window);
            // 客户端只接收生效值，服务端存档仍区分个人覆盖和跟随全局配置。
            json.addProperty("customCardCooldownMinutes",
                    FactionCardCooldown.effectiveCustomRoleCooldownMinutes(state, configuredRoleMinutes));
        }
        return CLIENT_GSON.toJson(json);
    }

    private static BackpackState fromJson(String json) {
        BackpackState state = GSON.fromJson(json, BackpackState.class);
        if (state == null) throw new IllegalArgumentException("Empty backpack data");
        return state.normalized();
    }

    private static String toJson(BackpackState state, long updatedAt) {
        state.version = updatedAt;
        return GSON.toJson(state.normalized());
    }

    private static final class Entry extends BackpackCacheEntry {
        final UUID id;
        MinecraftServer server;
        boolean replicaMode;
        boolean online;
        boolean awaitingSettlement;
        boolean loadInFlight;
        CompletableFuture<Boolean> write;
        long lastFlushAt;
        long lastReadAt;
        long lastMigrationAttemptAt;

        Entry(UUID id) {
            this.id = id;
        }
    }
}
