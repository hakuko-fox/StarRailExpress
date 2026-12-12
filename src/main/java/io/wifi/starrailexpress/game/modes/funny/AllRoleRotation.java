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

package io.wifi.starrailexpress.game.modes.funny;

import io.wifi.starrailexpress.api.EggRoleInterface;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.api.TMMRoles;
import io.wifi.starrailexpress.cca.AreasWorldComponent;
import io.wifi.starrailexpress.game.data.AllRoleRotationSavedData;
import io.wifi.starrailexpress.game.modes.SREMurderGameMode;
import io.wifi.starrailexpress.game.utils.RoleInstance;
import io.wifi.starrailexpress.progression.ProgressionDataManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;

import org.agmas.harpymodloader.Harpymodloader;
import org.agmas.harpymodloader.RoleWeightedUtil;
import org.agmas.harpymodloader.SREDisableManager;
import org.agmas.harpymodloader.commands.RoleCountManager;
import org.agmas.harpymodloader.config.HarpyModLoaderConfig;
import org.agmas.harpymodloader.modded_murder.RoleAssignmentManager;
import org.agmas.harpymodloader.modded_murder.PlayerRoleWeightManager;
import org.agmas.harpymodloader.modded_murder.ForceTeamInfo.ForceTeamType;
import org.agmas.harpymodloader.modded_murder.ModdedWeights;
import org.agmas.noellesroles.game.halloween.HalloweenRuntime;
import org.agmas.noellesroles.role.ModRoles;

import java.util.*;

/**
 * Murder 模式的全職業輪選。
 *
 * 跨多局的持久佇列：每局由伺服器依佇列順序自動分配職業，優先派出「從未玩過」的職業，
 * 再派出「最久沒玩過」的職業，直到所有合格職業都曾被遊玩過一遍後持續公平循環。
 *
 * - 維持殺手 / 義警 / 中立 / 平民的比例（沿用 RoleCountManager）。
 * - 每局依「當前地圖」的 disabledRoles 動態排除被禁用的職業（SREDisableManager）。
 * - 進度（每職業的被遊玩次數、上次被遊玩的回合）儲存於世界資料，跨重啟保留。
 */
public final class AllRoleRotation {

    private AllRoleRotation() {
    }

    /**
     * 依佇列順序決定本局各陣營要派出的職業，再對應到玩家身上。
     * 玩家對應邏輯沿用 Murder（強制職業 → 弰營卡 → 反權重），以保留公平性。
     */
    public static Map<Player, SRERole> buildRotationAssignments(ServerLevel serverWorld,
            AllRoleRotationSavedData state, List<ServerPlayer> players) {
        Map<Player, SRERole> roleAssignments = new HashMap<>();
        for (Player player : players)
            roleAssignments.put(player, null);

        RandomSource random = serverWorld.getRandom();

        // 第一步：強制分配的職業
        Map<UUID, SRERole> forcedRoles = new HashMap<>(Harpymodloader.FORCED_MODDED_ROLE);
        Set<ServerPlayer> forcedPlayers = new HashSet<>();
        int killerCount = RoleCountManager.getKillerCount(players.size());
        int vigilanteCount = RoleCountManager.getVigilanteCount(players.size());
        int neutralsCount = RoleCountManager.getNeutralCount(players.size());
        Map<Integer, Integer> factionSeats = new HashMap<>(Map.of(
                4, killerCount, 5, vigilanteCount, 2, neutralsCount,
                1, Math.max(0, players.size() - killerCount - vigilanteCount - neutralsCount)));
        boolean eggAssigned = !players.isEmpty() && reserveHalloweenSeat(serverWorld, factionSeats);
        int eventSlots = eggAssigned ? 1 : 0;
        if (eggAssigned) {
            // An exact reservation for the event role already uses the event's seat.
            ServerPlayer recipient = players.stream()
                    .filter(player -> forcedRoles.get(player.getUUID()) == ModRoles.UNDEAD_LORD)
                    .findFirst().orElse(null);
            if (recipient != null) {
                roleAssignments.put(recipient, ModRoles.UNDEAD_LORD);
                forcedPlayers.add(recipient);
                eventSlots = 0;
            }
            forcedRoles.values().removeIf(role -> role == ModRoles.UNDEAD_LORD);
        }

        List<ServerPlayer> companionPlayers = new ArrayList<>(players);
        companionPlayers.removeIf(player -> forcedPlayers.contains(player) || forcedRoles.containsKey(player.getUUID()));
        Collections.shuffle(companionPlayers, new Random(random.nextLong()));
        for (Map.Entry<UUID, SRERole> entry : forcedRoles.entrySet()) {
            Player player = serverWorld.getPlayerByUUID(entry.getKey());
            SRERole role = entry.getValue();
            int availableSlots = Math.min(companionPlayers.size() + 1,
                    players.size() - forcedPlayers.size() - eventSlots);
            if (!(player instanceof ServerPlayer serverPlayer) || !players.contains(serverPlayer)
                    || role == null || !isRotationEligible(role, serverWorld, availableSlots)) {
                continue;
            }
            Set<SRERole> group = companionGroup(role);
            boolean hasEgg = group.stream().anyMatch(EggRoleInterface.class::isInstance);
            if ((hasEgg && eggAssigned) || !fitsFactionSeats(group, factionSeats)) {
                continue;
            }
            eggAssigned |= hasEgg;
            reserveFactionSeats(group, factionSeats);
            for (SRERole member : group) {
                ServerPlayer recipient = member == role ? serverPlayer : companionPlayers.removeLast();
                roleAssignments.put(recipient, member);
                forcedPlayers.add(recipient);
            }
        }
        int availableSlots = players.size() - forcedPlayers.size();
        List<RoleInstance> instances = selectRotationInstances(serverWorld, state, random, availableSlots - eventSlots,
                roleAssignments.values(), factionSeats, eggAssigned);
        if (eventSlots > 0) {
            instances.add(new RoleInstance(UUID.randomUUID(), ModRoles.UNDEAD_LORD));
        }

        int needCivilian = (players.size() - forcedPlayers.size()) - instances.size();
        for (int i = 0; i < needCivilian; i++)
            instances.add(new RoleInstance(UUID.randomUUID(), TMMRoles.CIVILIAN));

        // 第四步：將展開後的職業分配給未分配的玩家（沿用 Murder 的對應流程）
        return mapInstancesToPlayers(serverWorld, roleAssignments, instances, players);
    }

    /** Reserves the event seat in both the role-choice budget and the rotation budget. */
    public static boolean reserveHalloweenSeat(ServerLevel level, Map<Integer, Integer> factionSeats) {
        if (!HalloweenRuntime.isMapEnabled(level)) {
            return false;
        }
        for (int faction : List.of(4, 1, 5, 2)) {
            if (factionSeats.getOrDefault(faction, 0) > 0) {
                factionSeats.merge(faction, -1, Integer::sum);
                return true;
            }
        }
        return false;
    }

    /** 把職業實例對應到玩家：強制陣營卡 → 反權重分配 → 平民兜底。 */
    private static Map<Player, SRERole> mapInstancesToPlayers(ServerLevel serverWorld,
            Map<Player, SRERole> roleAssignments, List<RoleInstance> instances, List<ServerPlayer> players) {
        // 建立加權表
        LinkedHashMap<RoleInstance, Float> hashMap = new LinkedHashMap<>();
        for (RoleInstance ri : instances) {
            float weight = HarpyModLoaderConfig.HANDLER.instance().roleWeights
                    .getOrDefault(ri.role().getIdentifier(), 1f);
            // Every accepted seat must reach a player, including reserved companion seats.
            hashMap.put(ri, weight > 0 ? weight : 1f);
        }

        List<ServerPlayer> unassignedPlayers = new ArrayList<>();
        for (ServerPlayer player : players)
            if (roleAssignments.get(player) == null)
                unassignedPlayers.add(player);

        FactionCardUtils.assignForcedTeams(unassignedPlayers, ServerPlayer::getUUID,
                PlayerRoleWeightManager.ForcePlayerTeam, hashMap,
                role -> PlayerRoleWeightManager.getRoleType(role.role()),
                slots -> new RoleWeightedUtil(slots).selectRandomKeyBasedOnWeightsAndRemoved(),
                (player, role) -> roleAssignments.put(player, role.role()),
                (player, forced) -> {
                    if (forced.type() == ForceTeamType.CARD)
                        FactionCardUtils.refund(player, forced.roleType());
                });

        // 剩餘職業以反權重方式分配給未分配玩家
        RoleWeightedUtil roleSelector = new RoleWeightedUtil(hashMap);
        Collections.shuffle(unassignedPlayers);
        while (!unassignedPlayers.isEmpty() && roleSelector.size() > 0) {
            RoleInstance ri = roleSelector.selectRandomKeyBasedOnWeightsAndRemoved();
            if (ri == null)
                break;
            int roleType = PlayerRoleWeightManager.getRoleType(ri.role());
            Player selected = SREMurderGameMode.pickPlayerWithProgressBias(serverWorld, unassignedPlayers, roleType, ri.role());
            if (selected != null) {
                unassignedPlayers.remove(selected);
                roleAssignments.put(selected, ri.role());
                ProgressionDataManager.onRoleAssigned((ServerPlayer) selected, ri.role());
            }
        }
        for (Player up : unassignedPlayers) {
            roleAssignments.put(up, TMMRoles.CIVILIAN);
            ProgressionDataManager.onRoleAssigned((ServerPlayer) up, TMMRoles.CIVILIAN);
        }
        return roleAssignments;
    }

    private static boolean isRotationEligible(SRERole role, ServerLevel level, int availableSlots) {
        if (!role.occupationedRoles.isEmpty()) {
            return false;
        }
        Set<SRERole> group = companionGroup(role);
        return group.size() <= availableSlots
                && group.stream().filter(EggRoleInterface.class::isInstance).count() <= 1
                && group.stream().allMatch(member -> canPlay(member, level)
                        && ((member == ModRoles.YORU && role == ModRoles.LUNA)
                                || Harpymodloader.ROLE_MAX.getOrDefault(member.identifier(),
                                        member instanceof EggRoleInterface ? 0 : 1) > 0)
                        && (!HarpyModLoaderConfig.HANDLER.instance().useCustomRoleWeights
                                || ModdedWeights.getRoleWeight(member) > 0
                                || Harpymodloader.MAP_FORCED_ROLES.contains(member.identifier())));
    }

    private static boolean canPlay(SRERole role, ServerLevel level) {
        AreasWorldComponent areas = AreasWorldComponent.KEY.get(level);
        String mapName = Objects.requireNonNullElse(areas.mapName, "unknown");
        return !Harpymodloader.VANNILA_ROLES.contains(role)
                && !role.isOtherModeRole()
                && !role.hasRoundEvent()
                && role != TMMRoles.DISCOVERY_CIVILIAN
                && role != TMMRoles.LOOSE_END
                && !SREDisableManager.isRoleDisabled(role, level)
                && role.canSpawnInMap(mapName, areas.areasSettings)
                && (role.spawnInfo.map.isEmpty() || role.spawnInfo.map.contains(mapName));
    }

    private static Set<SRERole> companionGroup(SRERole role) {
        Set<SRERole> group = new LinkedHashSet<>();
        Deque<SRERole> pending = new ArrayDeque<>();
        pending.add(role);
        while (!pending.isEmpty()) {
            SRERole member = pending.removeFirst();
            if (group.add(member)) {
                for (SRERole companion : RoleAssignmentManager.getCompanionRoles(member)) {
                    if (companion != null) {
                        pending.add(companion);
                    }
                }
            }
        }
        return group;
    }

    private static Comparator<SRERole> rotationPriority(AllRoleRotationSavedData state) {
        return Comparator.comparingInt((SRERole role) -> playedCount(state, role))
                .thenComparingLong(role -> {
                    var track = state.getTrackOrNull(role.identifier().toString());
                    return track == null ? 0L : track.lastPlayedRound;
                });
    }

    private static int playedCount(AllRoleRotationSavedData state, SRERole role) {
        var track = state.getTrackOrNull(role.identifier().toString());
        return track == null ? 0 : track.playedCount;
    }

    public static Set<SRERole> eligibleRotationRoles(ServerLevel level, int slots) {
        Set<SRERole> roles = new LinkedHashSet<>();
        for (SRERole role : TMMRoles.ROLES.values()) {
            if (isSelectable(role, level, slots)) {
                roles.addAll(companionGroup(role));
            }
        }
        return roles;
    }

    private static List<RoleInstance> selectRotationInstances(ServerLevel level, AllRoleRotationSavedData state,
            RandomSource random, int slots, Collection<SRERole> forcedRoles, Map<Integer, Integer> factionSeats,
            boolean eggAssigned) {
        List<SRERole> candidates = new ArrayList<>(TMMRoles.ROLES.values());
        candidates.removeIf(role -> !isSelectable(role, level, slots));
        Collections.shuffle(candidates, new Random(random.nextLong()));
        candidates.sort(rotationPriority(state));

        List<RoleInstance> assignments = new ArrayList<>();
        Set<SRERole> activeRoles = new HashSet<>(forcedRoles);
        activeRoles.remove(null);
        while (assignments.size() < slots) {
            Set<SRERole> next = null;
            for (SRERole role : candidates) {
                if (factionSeats.get(rotationFaction(role)) <= 0) {
                    continue;
                }
                Set<SRERole> group = companionGroup(role);
                if (group.size() > slots - assignments.size()
                        || (eggAssigned && group.stream().anyMatch(EggRoleInterface.class::isInstance))
                        || !fitsFactionSeats(group, factionSeats) || !isCompatible(group, activeRoles)) {
                    continue;
                }
                if (group.stream().noneMatch(activeRoles::contains)) {
                    next = group;
                    break;
                }
                if (next == null) {
                    next = group;
                }
            }
            if (next == null) {
                break;
            }
            reserveFactionSeats(next, factionSeats);
            addGroup(assignments, next);
            activeRoles.addAll(next);
            eggAssigned |= next.stream().anyMatch(EggRoleInterface.class::isInstance);
        }
        return assignments;
    }

    private static boolean isSelectable(SRERole role, ServerLevel level, int slots) {
        return isRotationEligible(role, level, slots)
                && (isKillerEligible(role) || isNeutralEligible(role)
                        || isVigilanteEligible(role) || isCivilianEligible(role));
    }

    private static boolean fitsFactionSeats(Set<SRERole> group, Map<Integer, Integer> available) {
        Map<Integer, Integer> remaining = new HashMap<>(available);
        reserveFactionSeats(group, remaining);
        return remaining.values().stream().noneMatch(seats -> seats < 0);
    }

    private static void reserveFactionSeats(Set<SRERole> group, Map<Integer, Integer> available) {
        for (SRERole role : group) {
            int faction = rotationFaction(role);
            int occupied = role == ModRoles.LUNA && group.contains(ModRoles.YORU) ? 1
                    : faction == 1 ? Math.max(1, role.getOccupiedRoleCount()) : role.getOccupiedRoleCount();
            if (occupied <= 0) {
                available.merge(1, -1, Integer::sum);
            } else {
                available.merge(faction, -occupied, Integer::sum);
            }
        }
    }

    private static int rotationFaction(SRERole role) {
        int type = role.getRoleType();
        return switch (type) {
            case 2, 3 -> 2;
            case 4, 5 -> type;
            default -> 1;
        };
    }

    private static boolean isCompatible(Set<SRERole> group, Set<SRERole> activeRoles) {
        for (SRERole role : group) {
            if (role.opposingRoles.stream().anyMatch(activeRoles::contains)
                    || activeRoles.stream().anyMatch(active -> active.opposingRoles.contains(role))) {
                return false;
            }
        }
        return true;
    }

    private static void addGroup(List<RoleInstance> assignments, Set<SRERole> group) {
        for (SRERole member : group) {
            assignments.add(new RoleInstance(UUID.randomUUID(), member));
        }
    }

    private static boolean isKillerEligible(SRERole role) {
        return role.canUseKiller()
                && !role.isNeutrals()
                && !role.isNeutralForKiller()
                && !role.isInnocent()
                && role != TMMRoles.CIVILIAN;
    }

    private static boolean isVigilanteEligible(SRERole role) {
        return role.isVigilanteTeam();
    }

    private static boolean isNeutralEligible(SRERole role) {
        return ((!role.canUseKiller() && !role.isInnocent()) || role.isNeutrals())
                && role != TMMRoles.CIVILIAN;
    }

    private static boolean isCivilianEligible(SRERole role) {
        boolean enableCivilianInPool = HarpyModLoaderConfig.HANDLER.instance().enableCivilianInPool;
        return !role.isVigilanteTeam()
                && !role.canUseKiller()
                && !role.isNeutrals()
                && role.isInnocent()
                && (enableCivilianInPool || role != TMMRoles.CIVILIAN);
    }

}
