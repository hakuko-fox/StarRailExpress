package org.agmas.harpymodloader.modded_murder;

import static org.junit.jupiter.api.Assertions.*;

import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.game.utils.RoleInstance;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import org.agmas.harpymodloader.WeightedUtil;
import org.agmas.noellesroles.role.vtuber.LunaRole;
import org.agmas.noellesroles.role.vtuber.YoruRole;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class LunaYoruNaturalDrawTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void drawingFromCivilianSeatsAlwaysProducesWholePairs() {
        var luna = new LunaRole(ResourceLocation.fromNamespaceAndPath("test", "luna"), 0, true, false,
                SRERole.MoodType.REAL, 10, false);
        var yoru = new YoruRole(ResourceLocation.fromNamespaceAndPath("test", "yoru"), 0, true, false,
                SRERole.MoodType.REAL, 10, false);
        luna.setOccupiedRoleCount(2).addOccupationRoleOnce(yoru);
        var pool = new RoleAssignmentPool("Civilian", new WeightedUtil<>(Map.of(luna, 1.0F)),
                Map.of(luna.identifier(), 2), true);
        pool.setIgnoreRoleOccupiedCount(true);
        assertTrue(pool.selectRoles(1).isEmpty());
        assertEquals(List.of(luna, yoru), pool.selectRoles(2));
        var drawn = pool.selectRoles(5);
        assertEquals(List.of(luna, yoru, luna, yoru), drawn);
        var instances = drawn.stream().map(role -> new RoleInstance(UUID.randomUUID(), role)).toList();
        assertEquals(instances, RoleAssignmentManager.expandWithCompanionRoles(instances));
    }

    @Test
    void oneOrdinaryCivilianCardDoesNotTakeTheLastSeatOfARequestedPair() throws Exception {
        var luna = new LunaRole(ResourceLocation.parse("test:luna"), 1, true, false,
                SRERole.MoodType.REAL, 200, false);
        var yoru = new YoruRole(ResourceLocation.parse("test:yoru"), 1, true, false,
                SRERole.MoodType.REAL, 200, false);
        var ami = new io.wifi.starrailexpress.api.NormalRole(ResourceLocation.parse("test:amimi"),
                1, true, false, SRERole.MoodType.REAL, 200, false);
        luna.setOccupiedRoleCount(2).addOccupationRoleOnce(yoru);
        var reserve = io.wifi.starrailexpress.game.modes.SREMurderGameMode.class
                .getDeclaredMethod("reserveCardRoles", List.class, RoleAssignmentPool.class,
                        int.class, int.class, int.class);
        reserve.setAccessible(true);
        for (int seats : List.of(1, 2)) {
            var pool = new RoleAssignmentPool("Flagged civilians",
                    new WeightedUtil<>(Map.of(luna, .01F, ami, 100F)),
                    Map.of(luna.identifier(), 1, ami.identifier(), 2), true);
            pool.setIgnoreRoleOccupiedCount(true);
            var field = RoleAssignmentPool.class.getDeclaredField("cardRequests");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            var requests = (Map<ResourceLocation, Integer>) field.get(pool);
            requests.put(luna.identifier(), 1);
            var drawn = new java.util.ArrayList<SRERole>();
            reserve.invoke(null, drawn, pool, seats, 1, 1);
            drawn.addAll(pool.selectRoles(seats - drawn.size()));
            assertEquals(seats == 1 ? List.of(ami) : List.of(luna, yoru), drawn);
        }
    }
}
