package io.wifi.starrailexpress.game.modes.funny;

import io.wifi.starrailexpress.api.AreasSettings;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.backpack.FactionCardForcing;
import io.wifi.starrailexpress.game.utils.RoleInstance;
import org.agmas.harpymodloader.RoleWeightedUtil;
import org.agmas.harpymodloader.modded_murder.ForceTeamInfo;
import org.agmas.harpymodloader.modded_murder.ForcedRolePlanner;
import org.agmas.harpymodloader.modded_murder.PlayerRoleWeightManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** 两个 VTuber 模式共用的入池、绑定预留和最终派角规则。 */
final class FlaggedRoleAssignments {
    private FlaggedRoleAssignments() {}

    static boolean allowed(SRERole role, String map, AreasSettings settings, int size) {
        var spawn = role.spawnInfo;
        if (spawn != null && (size < spawn.minEnabledPlayer
                || (spawn.maxEnabledPlayer >= 0 && size > spawn.maxEnabledPlayer)
                || (!spawn.map.isEmpty() && (map == null || !spawn.map.contains(map))))) return false;
        if (settings != null && settings.disabledRoles != null && settings.disabledRoles.stream()
                .anyMatch(id -> id != null && (role.identifier().toString().equals(id.trim())
                        || role.identifier().getPath().equals(id.trim())))) return false;
        return map == null || role.canSpawnInMap(map, settings);
    }

    static ForcedRolePlanner.ForcedSet plan(Map<UUID, SRERole> forced, Collection<SRERole> registry,
            int size, Predicate<SRERole> allowed) {
        return ForcedRolePlanner.resolve(forced, new ForcedRolePlanner.Context(null, null, size, registry, allowed));
    }

    static <P> void allocate(List<P> remaining, Function<P, UUID> id, Map<P, SRERole> assignments,
            List<RoleInstance> roles, Map<UUID, ForceTeamInfo> forced, Predicate<SRERole> eligible,
            BiConsumer<P, ForceTeamInfo> refund) {
        Map<RoleInstance, Float> slots = new LinkedHashMap<>();
        var roster = new ArrayList<>(assignments.values());
        for (var slot : roles) {
            slots.put(slot, 1f);
            roster.add(slot.role());
        }
        // 先分配名册中实际存在的指定职业。多人竞争同一名额时随机决定，未兑现的卡由最终结算退款。
        Collections.shuffle(remaining);
        for (var iterator = remaining.iterator(); iterator.hasNext();) {
            P player = iterator.next();
            var request = FactionCardForcing.pending(id.apply(player));
            if (request == null || !request.roleTargeted()) continue;
            RoleInstance slot = slots.keySet().stream()
                    .filter(s -> FactionCardForcing.matchesDelivered(request, s.role()) && eligible.test(s.role()))
                    .filter(s -> FactionCardForcing.hasLegalRoleRelations(s.role(), roster))
                    .findFirst().orElse(null);
            if (slot == null) continue;
            assignments.put(player, slot.role());
            slots.remove(slot);
            iterator.remove();
        }
        FactionCardUtils.assignForcedTeams(remaining, id, forced, slots,
                slot -> PlayerRoleWeightManager.getRoleType(slot.role()),
                matching -> new RoleWeightedUtil(matching).selectRandomKeyBasedOnWeightsAndRemoved(),
                (player, slot) -> assignments.put(player, slot.role()), refund);
        RoleWeightedUtil selector = new RoleWeightedUtil(slots);
        for (P player : remaining) assignments.put(player, selector.selectRandomKeyBasedOnWeightsAndRemoved().role());
    }
}
