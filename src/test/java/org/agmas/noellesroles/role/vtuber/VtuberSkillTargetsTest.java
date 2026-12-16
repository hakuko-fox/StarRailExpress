package org.agmas.noellesroles.role.vtuber;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VtuberSkillTargetsTest {
    @Test void nearestSkipsACloserIneligiblePlayerAndDoesNotSpendWhenNoneRemain() {
        var distances = List.of(1, 2, 3);
        assertEquals(2, VtuberSkillTargets.nearest(distances, p -> p != 1, Integer::doubleValue));
        assertNull(VtuberSkillTargets.nearest(distances, p -> false, Integer::doubleValue));
    }

    @Test void aBlockedTargetCannotConsumeTheMirrorRollOrStartHalfAChallenge() {
        var events = new ArrayList<String>();
        for (String second : new String[]{"rift", "immune", "first", null}) {
            assertFalse(VtuberSkillTargets.startPair("first", second,
                    target -> "first".equals(target) || "second".equals(target),
                    () -> events.add("roll"), events::add));
        }
        assertTrue(events.isEmpty());
    }

    @Test void oneMirrorRollCoversBothTargetsAndCooldownIsOnlySpentOnSuccess() {
        for (float roll : new float[]{0.01F, 0.99F}) {
            var events = new ArrayList<String>();
            boolean started = VtuberSkillTargets.startPair("first", "second", target -> true, () -> {
                events.add("roll");
                return roll >= .12F;
            }, events::add);
            if (started) events.add("cooldown");
            assertEquals(roll < .12F ? List.of("roll") : List.of("roll", "first", "second", "cooldown"), events);
        }
    }
}
