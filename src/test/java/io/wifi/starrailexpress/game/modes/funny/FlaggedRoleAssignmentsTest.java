package io.wifi.starrailexpress.game.modes.funny;

import io.wifi.starrailexpress.api.NormalRole;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.backpack.FactionCardForcing;
import io.wifi.starrailexpress.game.utils.RoleInstance;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import org.agmas.harpymodloader.modded_murder.ForceTeamInfo;
import org.agmas.noellesroles.role.vtuber.LunaRole;
import org.agmas.noellesroles.role.vtuber.YoruRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class FlaggedRoleAssignmentsTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @AfterEach
    void clear() {
        FactionCardForcing.clearAll();
    }

    private static SRERole civilian(String name) {
        return new NormalRole(ResourceLocation.parse("noellesroles:" + name), 1, true, false,
                SRERole.MoodType.REAL, 200, false).setDefaultMax(1).addFlag("vtuber").addFlag("hkvtuber");
    }

    @Test
    void exactCardReceivesItsSlotBeforeAnOrdinaryCardOrRandomPlayer() {
        var kana = civilian("kana");
        var ami = civilian("amimi");
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        FactionCardForcing.registerRole(a, FactionCardType.CUSTOM, kana);
        for (boolean ordinaryCard : new boolean[]{false, true}) {
            for (int i = 0; i < 100; i++) {
                var remaining = new ArrayList<>(List.of(b, a));
                var requests = new HashMap<UUID, ForceTeamInfo>();
                if (ordinaryCard) requests.put(b, new ForceTeamInfo(1, ForceTeamInfo.ForceTeamType.CARD));
                var assigned = new HashMap<UUID, SRERole>();
                var slots = List.of(new RoleInstance(UUID.randomUUID(), kana), new RoleInstance(UUID.randomUUID(), ami));
                FlaggedRoleAssignments.allocate(remaining, id -> id, assigned, slots, requests, role -> true,
                        (id, force) -> fail("both seats are available"));
                assertEquals(Map.of(a, kana, b, ami), assigned);
            }
        }
    }

    @Test
    void forceLunaReservesHerPartnerExactlyOnce() {
        var luna = new LunaRole(ResourceLocation.parse("test:luna"), 1, true, false,
                SRERole.MoodType.REAL, 200, false);
        var yoru = new YoruRole(ResourceLocation.parse("test:yoru"), 1, true, false,
                SRERole.MoodType.REAL, 200, false);
        luna.setOccupiedRoleCount(2).addOccupationRoleOnce(yoru);
        Map<UUID, SRERole> requests = new LinkedHashMap<>();
        requests.put(UUID.randomUUID(), luna);
        var solo = FlaggedRoleAssignments.plan(requests, List.of(luna, yoru), 8, role -> true);
        assertEquals(List.of(yoru), solo.companions());
        assertEquals(2, solo.memberCount());
        requests.put(UUID.randomUUID(), yoru);
        var pair = FlaggedRoleAssignments.plan(requests, List.of(luna, yoru), 8, role -> true);
        assertTrue(pair.companions().isEmpty());
        assertEquals(2, pair.memberCount());
    }

    @Test
    void defaultMapCategoryDoesNotOverrideCustomLimits() {
        var role = civilian("amimi");
        assertTrue(FlaggedRoleAssignments.allowed(role, null, null, 8));
        role.setDefaultEnableNeededPlayerCount(12);
        assertFalse(FlaggedRoleAssignments.allowed(role, "only_map", null, 8));
        assertFalse(FlaggedRoleAssignments.allowed(role, null, null, 8));
        role.setDefaultSpawnMaps("only_map");
        assertFalse(FlaggedRoleAssignments.allowed(role, "elsewhere", null, 14));
        assertFalse(FlaggedRoleAssignments.allowed(role, null, null, 14));
    }

    @Test
    void singleRoleChoiceExcludesBothEndsOfARequiredPair() {
        var luna = civilian("luna");
        var yoru = civilian("yoru");
        luna.setOccupiedRoleCount(2).addOccupationRoleOnce(yoru);
        var eligible = (java.util.function.Predicate<SRERole>)
                io.wifi.starrailexpress.backpack.BackpackRoleChoiceResolver::canChooseAlone;
        assertFalse(eligible.test(luna));
        assertFalse(eligible.test(yoru));
        assertFalse(eligible.test(civilian("zero").setOccupiedRoleCount(0)));
        assertTrue(eligible.test(civilian("amimi")));
    }
}
