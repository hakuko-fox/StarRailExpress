package io.wifi.starrailexpress.game.modes.funny;

import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.api.TMMRoles;
import io.wifi.starrailexpress.api.AreasSettingUtils.MapSpecialFeatures;
import io.wifi.starrailexpress.backpack.BackpackRoleChoiceResolver;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.cca.SREPlayerShopComponent;
import io.wifi.starrailexpress.game.GameConstants;
import io.wifi.starrailexpress.game.modes.SREMurderGameMode;
import io.wifi.starrailexpress.game.utils.RoleInstance;
import io.wifi.starrailexpress.network.original.AnnounceWelcomePayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.agmas.harpymodloader.Harpymodloader;
import org.agmas.harpymodloader.SREDisableManager;
import io.wifi.starrailexpress.cca.AreasWorldComponent;
import io.wifi.starrailexpress.backpack.BackpackManager;
import org.agmas.harpymodloader.commands.RoleCountManager;
import org.agmas.harpymodloader.config.HarpyModLoaderConfig;
import org.agmas.harpymodloader.events.ModdedRoleAssigned;
import org.agmas.harpymodloader.modded_murder.PlayerRoleWeightManager;
import org.agmas.harpymodloader.modded_murder.ForceTeamInfo.ForceTeamType;
import org.agmas.harpymodloader.modded_murder.RoleAssignmentPool;

import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

abstract class SREFlaggedRoleGameMode extends SREMurderGameMode {
    private final String roleFlag;

    protected SREFlaggedRoleGameMode(ResourceLocation identifier, String roleFlag) {
        super(identifier);
        this.roleFlag = roleFlag;
    }

    @Override
    public boolean shouldRecordPlayerStats() {
        return false;
    }

    @Override
    public void initializeGame(ServerLevel serverWorld, SREGameWorldComponent gameWorldComponent,
            List<ServerPlayer> players) {
        Harpymodloader.refreshRoles();
        gameWorldComponent.clearRoleMap();

        int total = players.size();
        var areas = AreasWorldComponent.KEY.get(serverWorld);
        Predicate<SRERole> eligible = role -> role.isFlag(roleFlag) && !role.isOtherModeRole()
                && !SREDisableManager.isRoleDisabled(role)
                && FlaggedRoleAssignments.allowed(role, areas.mapName, areas.areasSettings, total)
                && (role.getSpecialMapRole() == MapSpecialFeatures.ALL
                    || Harpymodloader.ROLE_MAX.getOrDefault(role.identifier(), 0) > 0);
        List<SRERole> roles = TMMRoles.ROLES.values().stream()
                .filter(eligible)
                .filter(role -> role.occupationedRoles.isEmpty())
                .filter(role -> role.occupationRoles.stream().allMatch(eligible))
                .collect(Collectors.toList());
        // 保留此模式允许重复职业的规则，但先按配置生成各阵营的实际名额。
        RoleAssignmentPool killers = RoleAssignmentPool.createPreferDistinct("Flagged killers",
                role -> roles.contains(role) && PlayerRoleWeightManager.getRoleType(role) == 4);
        RoleAssignmentPool vigilantes = RoleAssignmentPool.createPreferDistinct("Flagged vigilantes",
                role -> roles.contains(role) && PlayerRoleWeightManager.getRoleType(role) == 5);
        RoleAssignmentPool neutrals = RoleAssignmentPool.createPreferDistinct("Flagged neutrals",
                role -> roles.contains(role) && (PlayerRoleWeightManager.getRoleType(role) == 2
                        || PlayerRoleWeightManager.getRoleType(role) == 3));
        RoleAssignmentPool civilians = RoleAssignmentPool.createPreferDistinct("Flagged civilians",
                role -> roles.contains(role) && PlayerRoleWeightManager.getRoleType(role) == 1);
        for (var pool : List.of(killers, vigilantes, neutrals, civilians)) pool.prioritizeCards(players);

        Map<UUID, SRERole> forced = new LinkedHashMap<>();
        for (ServerPlayer player : players) {
            SRERole role = Harpymodloader.FORCED_MODDED_ROLE.get(player.getUUID());
            if (role != null) forced.put(player.getUUID(), role);
        }
        var plan = FlaggedRoleAssignments.plan(forced, TMMRoles.ROLES.values(), total, eligible);
        if (plan.memberCount() > total) return;
        List<ServerPlayer> remaining = new ArrayList<>();
        Map<ServerPlayer, SRERole> assignments = new LinkedHashMap<>();
        Map<Integer, Integer> cardRequests = new HashMap<>();
        for (ServerPlayer player : players) {
            SRERole role = plan.applied().get(player.getUUID());
            if (role != null) {
                assignments.put(player, role);
                continue;
            }
            remaining.add(player);
            var team = PlayerRoleWeightManager.ForcePlayerTeam.get(player.getUUID());
            if (team != null && team.type() == ForceTeamType.CARD) cardRequests.merge(team.roleType(), 1, Integer::sum);
        }
        Map<Integer, Integer> factionSlots = Map.of(
                4, Math.max(0, RoleCountManager.getKillerCount(total) - plan.killerSlots()),
                5, Math.max(0, RoleCountManager.getVigilanteCount(total) - plan.vigilanteSlots()),
                2, Math.max(0, RoleCountManager.getNeutralCount(total) - plan.neutralSlots()));
        List<RoleInstance> roleInstances = getAllRoles(
                factionSlots.get(4), factionSlots.get(5), factionSlots.get(2),
                total, plan.memberCount(), killers, neutrals, vigilantes, civilians, true,
                plan, 10, cardRequests, roles::contains);
        Map<Integer, Integer> occupiedSlots = new LinkedHashMap<>();
        for (RoleInstance instance : roleInstances) {
            SRERole role = instance.role();
            int faction = BackpackRoleChoiceResolver.faction(PlayerRoleWeightManager.getRoleType(role));
            occupiedSlots.merge(faction, Math.max(0, role.getOccupiedRoleCount()), Integer::sum);
        }
        if (roleInstances.size() != remaining.size()
                || factionSlots.entrySet().stream().anyMatch(entry ->
                        !entry.getValue().equals(occupiedSlots.getOrDefault(entry.getKey(), 0)))
                || roleInstances.stream().anyMatch(instance -> !eligible.test(instance.role()))) {
            return;
        }
        addPlayersToTeam(serverWorld.getServer().createCommandSourceStack(), players, "harpymodloader_game");
        executeFunction(serverWorld.getServer().createCommandSourceStack(), "harpymodloader:start_game");
        FlaggedRoleAssignments.allocate(remaining, ServerPlayer::getUUID, assignments, roleInstances,
                PlayerRoleWeightManager.ForcePlayerTeam, role -> roles.contains(role)
                        && BackpackManager.isSelectableForCustomCard(role, total),
                (player, team) -> {
                    if (team.type() == ForceTeamType.CARD) FactionCardUtils.refund(player, team.roleType());
                });
        int killerCount = 0;
        for (Map.Entry<ServerPlayer, SRERole> assignment : assignments.entrySet()) {
            gameWorldComponent.addRole(assignment.getKey(), assignment.getValue(), false);
            killerCount += giveKillerStartingMoney(assignment.getKey(), assignment.getValue()) ? 1 : 0;
        }

        gameWorldComponent.syncRoles();
        for (ServerPlayer player : players) {
            SRERole role = gameWorldComponent.getRole(player);
            if (role != null) {
                ServerPlayNetworking.send(player,
                        new AnnounceWelcomePayload(role.getIdentifier().toString(), killerCount,
                                players.size() - killerCount));
                ModdedRoleAssigned.EVENT.invoker().assignModdedRole(player, role);
            }
        }

        int modifierCount = (int) (players.size() * HarpyModLoaderConfig.HANDLER.instance().modifierMultiplier);
        assignModifiers(modifierCount, serverWorld, gameWorldComponent, players);
        Harpymodloader.FORCED_MODDED_ROLE.clear();
        PlayerRoleWeightManager.ForcePlayerTeam.clear();
    }

    private boolean giveKillerStartingMoney(ServerPlayer player, SRERole role) {
        if (!role.canUseKiller())
            return false;
        SREPlayerShopComponent shop = SREPlayerShopComponent.KEY.get(player);
        if (shop.balance < GameConstants.getMoneyStart())
            shop.setBalance(GameConstants.getMoneyStart());
        return true;
    }
}
