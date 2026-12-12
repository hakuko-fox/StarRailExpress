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
}
