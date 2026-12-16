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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.wifi.starrailexpress.SRE;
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

/**
 * 场外背包数据管理器（MySQL 分区 {@code data_key="backpack"}）。
 * 结构镜像 {@link ProgressionDataManager}：内存缓存 + 入服异步加载 + 脏标记周期 flush + 断线/关服阻塞 flush。
 * 是阵营卡牌迁移后的唯一来源；{@code ProgressionDataManager.addFactionCard/activateFactionCard} 委托至此。
 */
public final class BackpackManager {
    public static final String PART = "backpack";
    public static final UUID CUSTOM_CARD_CATALOG_UUID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    public static final String CUSTOM_CARD_CATALOG_KEY = "custom_card_role_pool_catalog";
    private static final Gson GSON = new GsonBuilder().create();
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
        var reservations = ROUND_RESERVATIONS.remove(world.dimension().location());
        if (reservations == null) return;
        for (var request : reservations.entrySet()) {
            UUID id = request.getKey();
            Entry entry = ENTRIES.get(id);
            clearCardRequest(id);
            if (entry == null || !entry.loaded) continue;
            try {
                ServerPlayer player = world.getServer().getPlayerList().getPlayer(id);
                SRERole actualRole = player != null && player.serverLevel() == world ? game.getRole(player) : null;
                var result = request.getValue().settleIfCurrent(entry.state,
                        actualRole == null || (!request.getValue().customRole().isBlank()
                                && (!isSelectableForCustomCard(actualRole)
                                    || !FactionCardForcing.hasLegalRoleRelations(actualRole, game.getRoles().values())))
                                ? null : actualRole.identifier().toString(),
                        actualRole == null ? -1 : PlayerRoleWeightManager.getRoleType(actualRole));
                if (result == CardSettlement.Result.NONE) continue;
                markDirty(player, entry);
                if (player == null) continue;
                sendPendingCard(player);
                String targetId = request.getValue().customRole();
                Component message = result == CardSettlement.Result.FACTION_REFUNDED && !targetId.isBlank()
                        ? customRefundMessage(targetId) : Component.translatable(switch (result) {
                    case SUCCESS -> "message.sre.backpack.assignment_success";
                    case FACTION_REFUNDED -> "message.sre.backpack.faction_mismatch_refund";
                    default -> "message.sre.backpack.role_mismatch_refund";
                });
                player.sendSystemMessage(message);
                player.displayClientMessage(message, true);
            } finally {
                releaseIfIdle(entry);
            }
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

    public static int getRoleChoiceCards(ServerPlayer player) {
        return getEntry(player.getUUID()).state.roleChoiceCards;
    }

    public static String getPendingRoleId(ServerPlayer player) {
        return getEntry(player.getUUID()).state.pendingRoleId;
    }

    public enum ChoiceResult {
        SUCCESS("message.sre.backpack.choice.success"),
        NOT_LOADED("message.sre.backpack.choice.not_loaded"),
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
        entry.state.vtuberCoinDebt = 0;
        entry.state.vtuberCoins = amount;
        markDirty(player, entry);
        return true;
    }

    public static boolean addVtuberCoins(ServerPlayer player, int amount) {
        if (!isLoaded(player.getUUID())) {
            return false;
        }
        Entry entry = getEntry(player.getUUID());
        long next = (long) entry.state.vtuberCoins + amount;
        if (next < 0L || next > Integer.MAX_VALUE) {
            return false;
        }
        entry.state.vtuberCoins = (int) next;
        markDirty(player, entry);
        return true;
    }

    public static boolean addRoleChoiceCards(ServerPlayer player, int amount) {
        if (!isLoaded(player.getUUID())) {
            return false;
        }
        Entry entry = getEntry(player.getUUID());
        long next = (long) entry.state.roleChoiceCards + amount;
        if (next < 0L || next > Integer.MAX_VALUE) {
            return false;
        }
        entry.state.roleChoiceCards = (int) next;
        markDirty(player, entry);
        return true;
    }

    public static void setCardCount(ServerPlayer player, FactionCardType type, int amount) {
        if (amount < 0 || !isLoaded(player.getUUID())) return;
        Entry entry = getEntry(player.getUUID());
        if (type == FactionCardType.NONE) {
            entry.state.roleChoiceCardDebt = 0;
            entry.state.roleChoiceCards = amount;
        } else {
            entry.state.factionCardDebts.remove(type);
            entry.state.cards.put(type, amount);
        }
        markDirty(player, entry);
    }

    public static boolean tryBuyRoleChoiceCard(ServerPlayer player, int price) {
        if (price < 0 || !isLoaded(player.getUUID())) {
            return false;
        }
        Entry entry = getEntry(player.getUUID());
        if (entry.state.vtuberCoins < price || entry.state.roleChoiceCards == Integer.MAX_VALUE) {
            return false;
        }
        entry.state.vtuberCoins -= price;
        entry.state.roleChoiceCards++;
        markDirty(player, entry);
        return true;
    }

    public static boolean awardVtuberCoins(ServerPlayer player, UUID roundId, int amount) {
        return awardVtuberCoinsInternal(player, roundId, amount, null, false) >= 0;
    }

    /**
     * Awards the round reward and applies the persistent VTuber Coin streak rule.
     * A win streak of three or more adds 25%; a loss streak of three or more adds
     * 10%. Both bonuses are rounded up to the next integer.
     *
     * @return the actual awarded amount, or {@code -1} when the award was rejected
     */
    public static int awardVtuberCoinsForRound(ServerPlayer player, UUID roundId, int baseAmount,
            boolean winner) {
        return awardVtuberCoinsInternal(player, roundId, baseAmount, winner, false);
    }

    public static int awardQueuedVtuberCoins(ServerPlayer player, UUID roundId, int baseAmount, boolean winner) {
        return awardVtuberCoinsInternal(player, roundId, baseAmount, winner, true);
    }

    public static boolean isQueuedVtuberRewardSaved(UUID playerId, UUID roundId) {
        Entry entry = ENTRIES.get(playerId);
        // The reward and its round ID reach the local journal together before markDirty returns.
        return entry != null && entry.loaded && entry.state.appliedQueuedVtuberRewards.contains(roundId.toString());
    }

    private static int awardVtuberCoinsInternal(ServerPlayer player, UUID roundId, int baseAmount,
            Boolean winner, boolean queued) {
        if (roundId == null || baseAmount < 0 || !isLoaded(player.getUUID())) {
            return -1;
        }
        Entry entry = getEntry(player.getUUID());
        String id = roundId.toString();
        if (id.equals(entry.state.lastVtuberCoinRoundId) || entry.state.appliedQueuedVtuberRewards.contains(id)) {
            return -1;
        }

        int amount = baseAmount;
        int nextWinStreak = entry.state.vtuberWinStreak;
        int nextLossStreak = entry.state.vtuberLossStreak;
        if (winner != null) {
            if (winner) {
                nextWinStreak = incrementStreak(nextWinStreak);
                nextLossStreak = 0;
                if (nextWinStreak >= 3) {
                    amount = roundUpPercent(baseAmount, 25);
                }
            } else {
                nextWinStreak = 0;
                nextLossStreak = incrementStreak(nextLossStreak);
                if (nextLossStreak >= 3) {
                    amount = roundUpPercent(baseAmount, 10);
                }
            }
        }
        if (amount < 0) {
            return -1;
        }
        long next = (long) entry.state.vtuberCoins + amount;
        if (next > Integer.MAX_VALUE) {
            return -1;
        }
        entry.state.vtuberCoins = (int) next;
        if (winner != null) {
            entry.state.vtuberWinStreak = nextWinStreak;
            entry.state.vtuberLossStreak = nextLossStreak;
        }
        entry.state.lastVtuberCoinRoundId = id;
        if (queued) {
            entry.state.appliedQueuedVtuberRewards.add(id);
        }
        markDirty(player, entry);
        return amount;
    }

    private static int incrementStreak(int streak) {
        return streak == Integer.MAX_VALUE ? streak : streak + 1;
    }

    private static int roundUpPercent(int amount, int bonusPercent) {
        long numerator = (long) amount * (100L + bonusPercent);
        long rounded = (numerator + 99L) / 100L;
        return rounded > Integer.MAX_VALUE ? -1 : (int) rounded;
    }

    public static boolean tryBuyStoreSkin(ServerPlayer player, String skinType, String skinId, int price) {
        if (price < 0 || !isLoaded(player.getUUID())) {
            return false;
        }
        Entry entry = getEntry(player.getUUID());
        String key = storeSkinKey(skinType, skinId);
        if (entry.state.purchasedSkins.contains(key) || entry.state.vtuberCoins < price) {
            return false;
        }
        entry.state.vtuberCoins -= price;
        entry.state.purchasedSkins.add(key);
        markDirty(player, entry);
        return true;
    }

    public static boolean tryBuyFactionCard(ServerPlayer player, FactionCardType type, int price) {
        if (type == FactionCardType.NONE || price < 0 || !isLoaded(player.getUUID())) {
            return false;
        }
        Entry entry = getEntry(player.getUUID());
        if (entry.state.vtuberCoins < price) {
            return false;
        }
        int current = entry.state.cards.getOrDefault(type, 0);
        if (current == Integer.MAX_VALUE) {
            return false;
        }
        entry.state.vtuberCoins -= price;
        entry.state.cards.put(type, current + 1);
        markDirty(player, entry);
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
        int current = entry.state.cards.getOrDefault(type, 0);
        entry.state.cards.put(type, Math.clamp((long) current + count, 0, Integer.MAX_VALUE));
        markDirty(player, entry);
    }

    public enum ActivateResult {
        SUCCESS,
        INVALID,
        NOT_LOADED,
        GAME_RUNNING,
        NO_CARD,
        ALREADY_ACTIVE,
        ON_COOLDOWN,
        /** 自定义卡必须带上目标阵营（命令里漏参数或传了非法阵营）。 */
        NEEDS_TARGET,
        /** 自定义卡指定的职业不在玩家今日的个人职业池里（或已经不是合法可选职业）。 */
        ROLE_NOT_IN_DAILY_POOL
    }

    /** 固定目标阵营卡：目标就是卡自己的阵营。 */
    public static boolean activateCard(ServerPlayer player, FactionCardType type) {
        return activateCardResult(player, type, type) == ActivateResult.SUCCESS;
    }

    public static ActivateResult activateCardResult(ServerPlayer player, FactionCardType type) {
        return activateCardResult(player, type, type);
    }

    /**
     * 使用自定义卡并指定一个<b>具体职业</b>：目标必须落在该玩家今日的个人 30 职业池里。
     *
     * <p>
     * 不写管理员强制表；只优先分配本局合法的职业实例，分不到则退卡。
     */
    public static ActivateResult activateCardForRole(ServerPlayer player, FactionCardType consumed,
            ResourceLocation roleId) {
        if (!isLoaded(player.getUUID())) return ActivateResult.NOT_LOADED;
        if (SREGameWorldComponent.KEY.get(player.serverLevel()).isRunning()) return ActivateResult.GAME_RUNNING;
        Entry entry = getEntry(player.getUUID());
        int current = consumed == null ? 0 : entry.state.cards.getOrDefault(consumed, 0);
        if (consumed != FactionCardType.CUSTOM || current < 1) {
            return ActivateResult.INVALID;
        }
        SRERole role = roleId == null ? null : TMMRoles.getRole(roleId);
        if (!isSelectableForCustomCard(role) || !dailyRolePool(player).contains(role.identifier().toString())) {
            resendDailyPool(player);
            return ActivateResult.ROLE_NOT_IN_DAILY_POOL;
        }
        if (entry.state.pendingFactionCard != FactionCardType.NONE
                || PlayerRoleWeightManager.ForcePlayerTeam.containsKey(player.getUUID())
                || FactionCardForcing.hasPending(player.getUUID()) || !entry.state.pendingRoleId.isBlank()) {
            return ActivateResult.ALREADY_ACTIVE;
        }
        if (FactionCardCooldown.isOnCooldown(entry.state, consumed)) {
            return ActivateResult.ON_COOLDOWN;
        }
        if (!entry.state.reserveCustomRole(role.identifier().toString(),
                PlayerRoleWeightManager.getRoleType(role), System.currentTimeMillis())) {
            return ActivateResult.INVALID;
        }
        markDirty(player, entry);
        sendPendingCard(player);
        Component message = Component.translatable("message.sre.progression.custom_card_role_activated",
                role.getName());
        player.sendSystemMessage(message);
        player.displayClientMessage(message, true);
        return ActivateResult.SUCCESS;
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
        long day = CustomCardRolePool.dayIndex(System.currentTimeMillis());
        return CustomCardRolePool.build(uuid, day, selectableRoleIds(), SREConfig.instance().customCardDailyRoleCount);
    }

    /** Re-evaluate the live configuration; maxSpawn and enableChance can change without registry changes. */
    private static List<String> selectableRoleIds() {
        List<String> ids = new ArrayList<>();
        for (SRERole role : TMMRoles.ROLES.values()) {
            if (isSelectableForCustomCard(role)) ids.add(role.identifier().toString());
        }
        return ids;
    }

    /** 单个职业能不能被自定义卡选中：非模式专属、非原版特殊职业、且当前没被禁用 / 关掉。 */
    public static boolean isSelectableForCustomCard(SRERole role) {
        return isStructurallySelectable(role) && !SREDisableManager.isRoleDisabled(role)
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
        if (!isLoaded(player.getUUID())) return ActivateResult.NOT_LOADED;
        if (SREGameWorldComponent.KEY.get(player.serverLevel()).isRunning()) return ActivateResult.GAME_RUNNING;
        Entry entry = getEntry(player.getUUID());
        int current = entry.state.cards.getOrDefault(consumed, 0);
        if (current < 1) {
            return ActivateResult.NO_CARD;
        }
        if (entry.state.pendingFactionCard != FactionCardType.NONE
                || FactionCardForcing.hasPending(player.getUUID())
                || PlayerRoleWeightManager.ForcePlayerTeam.containsKey(player.getUUID())) {
            return ActivateResult.ALREADY_ACTIVE;
        }
        if (FactionCardCooldown.isOnCooldown(entry.state, consumed)) {
            return ActivateResult.ON_COOLDOWN;
        }
        if (!entry.state.pendingRoleId.isBlank()) {
            entry.state.pendingRoleId = "";
            entry.state.roleChoiceCards = (int) Math.min(Integer.MAX_VALUE, (long) entry.state.roleChoiceCards + 1L);
        }
        int roleType = target.getTypeRoleId();
        entry.state.reserveFactionCard(consumed, roleType, System.currentTimeMillis());
        PlayerRoleWeightManager.ForcePlayerTeam.put(player.getUUID(), new ForceTeamInfo(roleType, ForceTeamType.CARD));
        PlayerRoleWeightManager.setCardFactionBoost(player.getUUID(), roleType,
                FactionCardForcing.PICK_BOOST_MULTIPLIER);
        markDirty(player, entry);
        sendPendingCard(player);
        Component message = consumed == FactionCardType.CUSTOM
                ? Component.translatable("message.sre.progression.custom_card_activated",
                        Component.translatable(target.displayName))
                : Component.translatable("message.sre.progression.faction_card_activated",
                        Component.translatable(consumed.displayName));
        player.sendSystemMessage(message);
        player.displayClientMessage(message, true);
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
        if (!entry.state.refundFactionCard(type)) {
            return false;
        }
        markDirty(player, entry);
        clearCardRequest(id);
        if (player != null) sendPendingCard(player);
        return true;
    }

    private static void clearCardRequest(UUID id) {
        var forced = PlayerRoleWeightManager.ForcePlayerTeam.get(id);
        if (forced != null && forced.type() == ForceTeamType.CARD) {
            PlayerRoleWeightManager.ForcePlayerTeam.remove(id);
        }
        FactionCardForcing.unregister(id);
    }

    public static ChoiceResult selectRole(ServerPlayer player, String rawRoleId) {
        if (!isLoaded(player.getUUID())) {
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
        if (entry.state.pendingRoleId.isBlank()) {
            if (entry.state.roleChoiceCards < 1) {
                return ChoiceResult.NO_CARD;
            }
            entry.state.roleChoiceCards--;
        }
        boolean replaced = entry.state.refundFactionCard(entry.state.pendingFactionCard);
        entry.state.pendingRoleId = role.identifier().toString();
        markDirty(player, entry);
        if (replaced) {
            clearCardRequest(player.getUUID());
            sendPendingCard(player);
        }
        return ChoiceResult.SUCCESS;
    }

    public static ChoiceResult cancelSelection(ServerPlayer player) {
        if (!isLoaded(player.getUUID())) {
            return ChoiceResult.NOT_LOADED;
        }
        if (SREGameWorldComponent.KEY.get(player.serverLevel()).isRunning()) {
            return ChoiceResult.GAME_RUNNING;
        }
        Entry entry = getEntry(player.getUUID());
        boolean changed = entry.state.refundFactionCard(entry.state.pendingFactionCard);
        if (!entry.state.pendingRoleId.isBlank()) {
            entry.state.pendingRoleId = "";
            entry.state.roleChoiceCards = (int) Math.min(Integer.MAX_VALUE, (long) entry.state.roleChoiceCards + 1L);
            changed = true;
        }
        if (!changed) {
            return ChoiceResult.NO_SELECTION;
        }
        markDirty(player, entry);
        clearCardRequest(player.getUUID());
        sendPendingCard(player);
        return ChoiceResult.SUCCESS;
    }

    /** Rebuild the role-pool weights for this round before GameInitializeEvent computes role maxima. */
    public static void prepareCardTargets(net.minecraft.server.level.ServerLevel world, List<ServerPlayer> players) {
        Map<UUID, CardSettlement.Reservation> reservations = new HashMap<>();
        ROUND_RESERVATIONS.put(world.dimension().location(), reservations);
        for (ServerPlayer player : players) {
            UUID id = player.getUUID();
            Entry entry = ENTRIES.get(id);
            if (entry == null || !entry.loaded) continue;
            var reservation = CardSettlement.Reservation.capture(entry.state);
            if (reservation == null) continue;
            reservations.put(id, reservation);
            if (reservation.customRole().isBlank() || Harpymodloader.FORCED_MODDED_ROLE.containsKey(id)
                    || PlayerRoleWeightManager.ForcePlayerTeam.containsKey(id)) continue;
            ResourceLocation roleId = ResourceLocation.tryParse(reservation.customRole());
            SRERole role = roleId == null ? null : TMMRoles.getRole(roleId);
            if (isSelectableForCustomCard(role, players.size())) {
                FactionCardForcing.registerRole(id, reservation.card(), role);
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
            if (entry == null || !entry.loaded || entry.state.pendingFactionCard == FactionCardType.NONE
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
            if (entry == null || !entry.loaded || entry.state.pendingRoleId.isBlank()) {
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
        if (role == null || role == TMMRoles.DISCOVERY_CIVILIAN || role == TMMRoles.LOOSE_END
                || role.isOtherModeRole() || role.getOccupiedRoleCount() <= 0
                || !role.occupationedRoles.isEmpty() || !role.occupationRoles.isEmpty()
                || SREDisableManager.isRoleDisabled(role) || !RoleRosterManager.isRoleEnabled(role)) {
            return false;
        }
        return true;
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
        if (entry == null || !entry.loaded || entry.state.pendingRoleId.isBlank()) {
            return;
        }
        entry.state.pendingRoleId = "";
        entry.state.roleChoiceCards = (int) Math.min(Integer.MAX_VALUE, (long) entry.state.roleChoiceCards + 1L);
        markDirty(player, entry);
        player.sendSystemMessage(message);
        player.displayClientMessage(message, true);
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

    /** 命令开屏前可调用以保证客户端数据新鲜。 */
    public static void resend(ServerPlayer player) {
        send(player, getEntry(player.getUUID()));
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

        if (bp.migrated && pg.factionCards.entrySet().stream()
                .noneMatch(card -> card.getKey() != FactionCardType.NONE && card.getValue() > 0)) {
            return;
        }
        if (!BackpackCardMigration.migrate(bp, pg.factionCards, () -> {
            markDirty(player, entry);
            return !SREConfig.instance().mysqlPlayerSyncEnabled || flushBlocking(uuid);
        })) {
            return;
        }
        ProgressionDataManager.markFactionCardsCleared(player);
        ProgressionDataManager.flushBlocking(uuid);
        SRE.LOGGER.info("Migrated faction cards from progression to backpack for {}", uuid);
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
        } else {
            migrateIfNeeded(player);
        }
    }

    private static void bind(MinecraftServer server, Entry entry) {
        boolean configured = SREConfig.instance().mysqlPlayerSyncEnabled;
        if (entry.server == server && (!configured || entry.replicaMode)) return;
        BackpackSavedData storage = BackpackSavedData.get(server);
        entry.server = server;
        entry.replicaMode = configured || storage.replicaMetadata(entry.id) != null;
        if (entry.replicaMode || storage.isUnreadable(entry.id)) {
            entry.restore(storage, entry.id);
        } else {
            String json = storage.get(entry.id);
            entry.state = json == null ? BackpackState.createDefault() : fromJson(json);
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
            SRE.LOGGER.error("Could not open the local backpack journal for {}", entry.id, failure);
            return;
        }
        entry.loadInFlight = true;
        MysqlPlayerDataStore.loadBatchAsync(entry.id, List.of(PART, ackKey)).whenComplete((records, failure) ->
                server.execute(() -> {
                    if (ENTRIES.get(entry.id) != entry) return;
                    entry.loadInFlight = false;
                    if (failure != null) {
                        if (!MysqlPlayerDataStore.isConnectionFailure(failure)) {
                            SRE.LOGGER.warn("Failed to read backpack for {}", entry.id, failure);
                        }
                    } else {
                        boolean wasLoaded = entry.loaded;
                        BackpackState previous = entry.state;
                        try {
                            entry.receive(storage, entry.id, records);
                        } catch (RuntimeException e) {
                            entry.expectedRevisions = null;
                            SRE.LOGGER.error("Could not reconcile the cached backpack for {}", entry.id, e);
                            return;
                        }
                        ServerPlayer player = server.getPlayerList().getPlayer(entry.id);
                        if (entry.online && player != null) {
                            send(player, entry);
                            if (!wasLoaded || previous.pendingFactionCard != entry.state.pendingFactionCard
                                    || !previous.pendingCustomRoleId.equals(entry.state.pendingCustomRoleId)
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
            releaseIfIdle(entry);
        }
    }

    private static void releaseIfIdle(Entry entry) {
        if (!entry.online && !entry.dirty && !entry.loadInFlight && entry.write == null
                && ROUND_RESERVATIONS.values().stream().noneMatch(round -> round.containsKey(entry.id))) {
            ENTRIES.remove(entry.id, entry);
        }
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
        if (now < nextSyncAt) return;
        nextSyncAt = now + 1_000L;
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

        // One read at a time; the oldest due entry wins, including disconnected players.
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
            if (!entry.online && !entry.dirty) continue;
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
                        SRE.LOGGER.warn("Failed to publish custom card role catalog", throwable);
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
            SRE.LOGGER.error("Could not persist the pending backpack write for {}", entry.id, e);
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
                SRE.LOGGER.error("Could not checkpoint the backpack acknowledgement for {}", entry.id, e);
            }
        } else {
            // A lost COMMIT response may mean the database already applied this token.
            entry.expectedRevisions = null;
            if (failure != null && !MysqlPlayerDataStore.isConnectionFailure(failure)) {
                SRE.LOGGER.warn("Failed to sync backpack for {}", entry.id, failure);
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
            storage.put(entry.id, toJson(entry.state, entry.updatedAt));
        }
        if (player != null) send(player, entry);
    }

    private static void send(ServerPlayer player, Entry entry) {
        String snapshot = snapshotIfLoaded(entry.state, entry.updatedAt, entry.loaded);
        if (snapshot != null) {
            ServerPlayNetworking.send(player, new PlayerDataPartSyncPayload(player.getUUID(), PART, snapshot, entry.updatedAt));
        }
    }

    static String snapshotIfLoaded(BackpackState state, long updatedAt, boolean loaded) {
        return loaded ? toJson(state, updatedAt) : null;
    }

    private static BackpackState fromJson(String json) {
        try {
            BackpackState state = GSON.fromJson(json, BackpackState.class);
            return state == null ? BackpackState.createDefault() : state.normalized();
        } catch (RuntimeException exception) {
            return BackpackState.createDefault();
        }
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
