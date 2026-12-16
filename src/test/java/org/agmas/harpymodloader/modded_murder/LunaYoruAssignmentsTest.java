package org.agmas.harpymodloader.modded_murder;

import static org.junit.jupiter.api.Assertions.*;

import io.wifi.starrailexpress.api.NormalRole;
import io.wifi.starrailexpress.api.RoleTeam;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.api.SRERole.MoodType;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import org.agmas.noellesroles.role.vtuber.LunaRole;
import org.agmas.noellesroles.role.vtuber.YoruRole;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class LunaYoruAssignmentsTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private final SRERole luna = new LunaRole(ResourceLocation.parse("test:luna"), 0, true, false,
            MoodType.REAL, 10, false);
    private final SRERole yoru = new YoruRole(ResourceLocation.parse("test:yoru"), 0, true, false,
            MoodType.REAL, 10, false);
    private final SRERole civilian = role("civilian", RoleTeam.CIVILIAN);
    private final SRERole sheriff = role("sheriff", RoleTeam.SHERIFF);

    private SRERole role(String name, RoleTeam team) {
        return new NormalRole(ResourceLocation.fromNamespaceAndPath("test", name), 0, team, MoodType.REAL, 10, false);
    }

    private void finish(Map<String, SRERole> roles, Set<String> offline, Set<String> fixed) {
        LunaYoruAssignments.balance(roles, id -> !offline.contains(id), fixed::contains, luna, yoru, civilian);
    }

    @Test void sheriffFallbackPrefersFreeSeatsAndReleasesBothSeatsWhenNecessary() {
        var nurse = role("nurse", RoleTeam.CIVILIAN);
        var boom = role("boom", RoleTeam.KILLER);
        boom.addOccupationRoleOnce(nurse);
        assertTrue(LunaYoruAssignments.replacementPriority(civilian) < LunaYoruAssignments.replacementPriority(luna));
        assertTrue(LunaYoruAssignments.replacementPriority(yoru) < LunaYoruAssignments.replacementPriority(nurse));
        var roles = new LinkedHashMap<>(Map.of("a", sheriff, "b", yoru, "c", boom, "d", nurse));
        finish(roles, Set.of(), Set.of());
        assertEquals(Map.of("a", sheriff, "b", civilian, "c", boom, "d", nurse), roles);
    }

    @Test void singlePicksOnlyUseUnreservedCivilianSeatsAndIgnoreDisconnectedSelections() {
        for (var choice : new SRERole[]{luna, yoru}) {
            var partner = choice == luna ? yoru : luna;
            var roles = new LinkedHashMap<>(Map.of("a", choice, "b", partner, "c", civilian, "d", civilian));
            finish(roles, Set.of("b"), Set.of("d"));
            assertEquals(Map.of("a", choice, "b", partner, "c", partner, "d", civilian), roles);
            finish(roles, Set.of("b", "c"), Set.of("d"));
            assertSame(civilian, roles.get("a"));
            assertSame(civilian, roles.get("d"));
        }
    }

    @Test void explicitlyForcedSoloDoesNotConsumeASeatOrBreakNaturalPairs() {
        var roles = new LinkedHashMap<>(Map.of("a", luna, "b", yoru, "solo", luna, "spare", civilian));
        var original = Map.copyOf(roles);
        finish(roles, Set.of(), Set.of("solo"));
        assertEquals(original, roles);
    }

    @Test void duplicateDrawsKeepAllCompletePairsAndOnlyDropUnmatchedMembers() {
        var roles = new LinkedHashMap<String, SRERole>();
        roles.put("a", luna);
        roles.put("b", yoru);
        roles.put("c", luna);
        roles.put("d", luna);
        roles.put("e", civilian);
        finish(roles, Set.of(), Set.of());
        assertEquals(Map.of("a", luna, "b", yoru, "c", luna, "d", civilian, "e", yoru), roles);
    }

    @Test void neitherMemberIsEligibleForSeasonalReplacementOrAnIndividualReroll() {
        assertTrue(LunaYoruAssignments.isMember(luna));
        assertTrue(LunaYoruAssignments.isMember(yoru));
        assertFalse(LunaYoruAssignments.isMember(civilian));
        assertFalse(luna.canBeRandomedDefination());
        assertFalse(yoru.canBeRandomedDefination());
    }
}
