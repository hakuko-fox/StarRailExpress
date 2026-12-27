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

import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.api.TMMRoles;
import io.wifi.starrailexpress.game.utils.RoleInstance;
import java.util.Collection;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.agmas.harpymodloader.Harpymodloader;
import org.agmas.harpymodloader.modded_murder.ForceTeamInfo;
import org.agmas.harpymodloader.modded_murder.ForceTeamInfo.ForceTeamType;
import org.agmas.harpymodloader.modded_murder.PlayerRoleWeightManager;
import net.minecraft.resources.ResourceLocation;
import org.agmas.noellesroles.commands.BroadcastCommand;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Transient draft targets and weights. BackpackState owns the reservation;
 * BackpackManager settles only participating players after their roles are final.
 */
public final class FactionCardForcing {

    public static final float PICK_BOOST_MULTIPLIER = 6.0F;

    /**
     * 指定角色卡的默认加成倍率：只抬「正好抽到这个职业」的权重。
     *
     * <p>
     * 口径与阵营卡一致——保留随机、不写死结果：职业本身仍要在本局职业池里（受地图 / 职业启用 /
     * 数量上限限制），抽到就算兑现，抽不到局末退卡。
     */
    public static final float DEFAULT_ROLE_BOOST_MULTIPLIER = 20.0F;

    /** 分不到目标阵营 / 目标职业时的默认退款文案（带一个卡名参数）。 */
    public static final String REFUND_MESSAGE_KEY = "message.sre.pass.faction.card_refunded";

    /** 本局待兑现的卡：UUID → 当场消耗的卡类型 + 目标（阵营类型 / 具体职业）。 */
    private static final Map<UUID, Pending> PENDING = new ConcurrentHashMap<>();

    private FactionCardForcing() {
    }

    /**
     * 本局待兑现的卡。
     *
     * @param card           当场消耗掉的那张卡（自定义卡就是 {@link FactionCardType#CUSTOM}）
     * @param targetRoleType 目标扮演类型（口径同 {@code PlayerRoleWeightManager.getRoleType}）
     * @param targetRole     指定角色卡的目标职业；{@code null} 表示按阵营强制的老口径
     * @param cardCost       激活时预扣的张数，最终退款以持久化的预约为准
     */
    public record Pending(FactionCardType card, int targetRoleType, ResourceLocation targetRole, int cardCost) {

        /** 老口径（只指定阵营）的便捷构造。 */
        public Pending(FactionCardType card, int targetRoleType) {
            this(card, targetRoleType, null, 1);
        }

        /** 指定目标职业、不翻倍消耗的便捷构造。 */
        public Pending(FactionCardType card, int targetRoleType, ResourceLocation targetRole) {
            this(card, targetRoleType, targetRole, 1);
        }

        /** 这张卡是不是「指定某个角色」而不是「指定某个阵营」。 */
        public boolean roleTargeted() {
            return targetRole != null;
        }
    }

    // ====================== 使用 ======================

    /** 只有背包持久化成功后，派角逻辑才能看见强制要求和加成。 */
    static boolean activate(UUID id, BackpackState state, FactionCardType card, int roleType,
            long now, Runnable persist) {
        BackpackState original = new BackpackState();
        original.copyFrom(state);
        if (!state.reserveFactionCard(card, roleType, now)) return false;
        if (!state.pendingRoleId.isBlank()) {
            state.pendingRoleId = "";
            state.setCardBalance(FactionCardType.NONE, state.cardBalance(FactionCardType.NONE) + 1L);
        }
        try {
            persist.run();
        } catch (RuntimeException failure) {
            state.copyFrom(original);
            throw failure;
        }
        PlayerRoleWeightManager.ForcePlayerTeam.put(id, new ForceTeamInfo(roleType, ForceTeamType.CARD));
        PlayerRoleWeightManager.setCardFactionBoost(id, roleType, PICK_BOOST_MULTIPLIER);
        return true;
    }

    /** 使用卡后的登记：记录消耗的是哪张卡、目标是谁，并叠加本局选人加成。 */
    public static void register(UUID uuid, FactionCardType card, int targetRoleType) {
        register(uuid, card, targetRoleType, 1);
    }

    /** 使用卡后的登记，保留当场实际扣掉的张数（自定义卡当日超限时翻倍为 2），退款按原数退回。 */
    public static void register(UUID uuid, FactionCardType card, int targetRoleType, int cardCost) {
        if (uuid == null || card == null || card == FactionCardType.NONE || targetRoleType <= 0) {
            return;
        }
        PENDING.put(uuid, new Pending(card, targetRoleType, null, normalizeCost(cardCost)));
        PlayerRoleWeightManager.setCardFactionBoost(uuid, targetRoleType, PICK_BOOST_MULTIPLIER);
    }

    /**
     * 登记指定职业；分配阶段优先兑现合法的现有职业实例，不写管理员强制表。
     */
    public static void registerRole(UUID uuid, FactionCardType card, SRERole role) {
        registerRole(uuid, card, role, 1);
    }

    /**
     * 登记指定职业；分配阶段优先兑现合法的现有职业实例，不写管理员强制表。
     * {@code cardCost} 是当场实际扣掉的张数，退款时按原数退回。
     */
    public static void registerRole(UUID uuid, FactionCardType card, SRERole role, int cardCost) {
        if (uuid == null || card == null || card == FactionCardType.NONE || role == null) {
            return;
        }
        int roleType = PlayerRoleWeightManager.getRoleType(role);
        PENDING.put(uuid, new Pending(card, roleType, role.identifier(), normalizeCost(cardCost)));
        PlayerRoleWeightManager.setCardRoleBoost(uuid, role.identifier(), DEFAULT_ROLE_BOOST_MULTIPLIER);
    }

    private static int normalizeCost(int cardCost) {
        return Math.max(1, cardCost);
    }

    /** 登记里的目标职业实例；没有登记、目标不是职业、或该职业已注销时返回 {@code null}。 */
    public static SRERole targetRole(UUID uuid) {
        Pending pending = pending(uuid);
        return pending == null || pending.targetRole() == null ? null : TMMRoles.getRole(pending.targetRole());
    }

    /** 该玩家本局是否在等某个具体职业（指定角色卡）。 */
    public static boolean hasRoleTarget(UUID uuid) {
        return targetRole(uuid) != null;
    }

    /** Reserve only a real instance surviving the normal pool, companion and opposing-role rules. */
    public static RoleInstance findAvailableTarget(UUID uuid, Collection<RoleInstance> available,
            Collection<SRERole> roster, ServerLevel level, int playerCount) {
        Pending pending = pending(uuid);
        if (pending == null || !pending.roleTargeted()) return null;
        for (RoleInstance instance : available) {
            SRERole role = instance.role();
            if (!matchesDelivered(pending, role) || !isRoundTargetAllowed(role, level, playerCount)) continue;
            if (Harpymodloader.ROLE_MAX.getOrDefault(role.identifier(), 1) <= 0
                    && !Harpymodloader.MAP_ENABLED_ROLES.contains(role.identifier())) continue;
            if (role.spawnInfo != null && role.spawnInfo.maxSpawn > 0
                    && roster.stream().filter(role::equals).count() > role.spawnInfo.maxSpawn
                    && !role.occupationRoles.contains(role)) continue;
            if (hasLegalRoleRelations(role, roster)) return instance;
        }
        return null;
    }

    /** Deterministic map/player-count restrictions, in addition to the normal pool's round count. */
    public static boolean isRoundTargetAllowed(SRERole role, ServerLevel level, int playerCount) {
        if (!BackpackManager.isSelectableForCustomCard(role)) return false;
        var areas = io.wifi.starrailexpress.cca.AreasWorldComponent.KEY.get(level);
        if (!role.canSpawnInMap(areas.mapName, areas.areasSettings)) return false;
        return role.spawnInfo == null || ((role.spawnInfo.map.isEmpty() || role.spawnInfo.map.contains(areas.mapName))
                && (role.spawnInfo.minEnabledPlayer < 0 || playerCount >= role.spawnInfo.minEnabledPlayer)
                && (role.spawnInfo.maxEnabledPlayer < 0 || playerCount <= role.spawnInfo.maxEnabledPlayer));
    }

    /** Check both directions of exclusions and the number of required companion instances. */
    public static boolean hasLegalRoleRelations(SRERole role, Collection<SRERole> roster) {
        var required = new java.util.HashMap<SRERole, Long>();
        required.put(role, 1L);
        for (SRERole companion : Harpymodloader.getOccupationRoles(role)) {
            if (companion != null) required.merge(companion, 1L, Long::sum);
        }
        return required.entrySet().stream().allMatch(e ->
                roster.stream().filter(e.getKey()::equals).count() >= e.getValue()
                        && roster.stream().noneMatch(other -> other != null &&
                        (e.getKey().opposingRoles.contains(other) || other.opposingRoles.contains(e.getKey()))));
    }

    public static Pending pending(UUID uuid) {
        return uuid == null ? null : PENDING.get(uuid);
    }

    public static boolean hasPending(UUID uuid) {
        return pending(uuid) != null;
    }
    /** 当前有多少张卡还没结算（诊断 / 测试用）。 */
    public static int pendingCount() {
        return PENDING.size();
    }

    // ====================== 判定 ======================

    /**
     * 退款应当退哪张卡：优先用登记里的「当场消耗的卡」（自定义卡只能靠它），
     * 其次按目标扮演类型反推（兼容历史上直接写 {@code ForcePlayerTeam} 的旧路径）。
     */
    public static FactionCardType refundCardFor(FactionCardType consumed, int roleType) {
        if (consumed != null && consumed != FactionCardType.NONE) {
            return consumed;
        }
        return FactionCardType.fromRoleType(roleType);
    }

    /** 本局实际扮演类型是否兑现了这张卡的目标。 */
    public static boolean matchesTarget(int targetRoleType, int actualRoleType) {
        return targetRoleType > 0 && targetRoleType == actualRoleType;
    }

    // ====================== 兑现 / 退款 ======================

    static void unregister(UUID uuid) {
        PENDING.remove(uuid);
        PlayerRoleWeightManager.clearCardFactionBoost(uuid);
        PlayerRoleWeightManager.clearCardRoleBoost(uuid);
    }

    /**
     * 按预约的实际张数退款并抹掉登记与加成。
     *
     * @return 实际退还的卡类型；{@link FactionCardType#NONE} 表示这次没有可退的卡
     */
    public static FactionCardType refund(UUID uuid, int roleType, ServerPlayer player, String messageKey) {
        if (uuid == null) return FactionCardType.NONE;
        Pending pending = pending(uuid);
        FactionCardType card = refundCardFor(pending == null ? null : pending.card(), roleType);
        ResourceLocation targetId = pending == null ? null : pending.targetRole();
        // Refund against the durable reservation, including when the player disconnected mid-draft.
        if (!BackpackManager.refundFactionCard(uuid, player, card, targetId)) {
            unregister(uuid);
            return FactionCardType.NONE;
        }
        if (player == null) return card;
        // 指定角色卡退款时把目标职业名一起带上，玩家才知道是哪张卡退回来了
        Component cardName = Component.translatable(card.displayName);
        SRERole target = pending == null || pending.targetRole() == null ? null : TMMRoles.getRole(pending.targetRole());
        Component message = target == null
                ? Component.translatable(messageKey, cardName)
                : Component.translatable(messageKey + ".role", cardName, target.getName());
        notify(player, message);
        return card;
    }

    /**
     * 判定本局实际职业有没有兑现这张卡。
     *
     * <p>
     * 指定角色卡要求<b>职业 ID 完全一致</b>（同阵营的别的职业不算兑现）；阵营卡仍按扮演类型比。
     */
    public static boolean matchesDelivered(Pending pending, SRERole actualRole) {
        if (pending == null) {
            return false;
        }
        if (pending.targetRole() != null) {
            return actualRole != null && pending.targetRole().equals(actualRole.identifier());
        }
        return matchesTarget(pending.targetRoleType(), PlayerRoleWeightManager.getRoleType(actualRole));
    }

    /**
     * 模式当场判定「这张强制分不到目标阵营」时的统一处理：撤掉强制、扣一次失败补偿、
     * 卡牌来源退卡，命令 / 保底等非卡牌来源只提示。
     */
    public static void handleForceFailure(ServerPlayer player, UUID uuid, int roleType, ForceTeamType forceType) {
        if (uuid != null) {
            PlayerRoleWeightManager.ForcePlayerTeam.remove(uuid);
            PlayerRoleWeightManager.boostKillerSideAfterForceFailure(uuid);
        }
        Harpymodloader.LOGGER.warn(
                "Couldn't force player [{}]'s role to {} because there are no roles available for him.",
                uuid, roleType);
        if (forceType == ForceTeamType.CARD
                && refund(uuid, roleType, player, REFUND_MESSAGE_KEY) != FactionCardType.NONE) {
            return;
        }
        if (player != null) {
            notify(player, Component.translatable("message.sre.force_team.assign_failed"));
        }
    }

    /**
     * 指定角色卡的失败处理：本局职业池里没有这个职业（地图禁用 / 职业未启用 / 名额耗尽）时调用。
     *
     * <p>
     * 与阵营卡不同，这里<b>不</b>碰 {@code ForcePlayerTeam}（本来就没登记），
     * 也不扣失败补偿——职业枚举不到不是「保底失效」，只是这张卡这局落空。
     */
    public static void handleRoleFailure(ServerPlayer player, UUID uuid) {
        if (uuid == null) {
            return;
        }
        Pending pending = pending(uuid);
        if (pending == null || pending.targetRole() == null) {
            return;
        }
        Harpymodloader.LOGGER.info("Custom card role target {} is unavailable this round for [{}]",
                pending.targetRole(), uuid);
        refund(uuid, pending.targetRoleType(), player, REFUND_MESSAGE_KEY);
    }

    /** Discard only the temporary draft index. Outstanding reservations survive a restart. */
    public static void clearAll() {
        PENDING.clear();
        PlayerRoleWeightManager.clearAllCardFactionBoosts();
        PlayerRoleWeightManager.clearAllCardRoleBoosts();
    }

    private static void notify(ServerPlayer player, Component message) {
        BroadcastCommand.BroadcastMessage(player, message.copy().withStyle(ChatFormatting.RED));
    }
}
