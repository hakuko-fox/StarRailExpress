package org.agmas.noellesroles.role_data.vtuber;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ZiyuanOldAgeTest {
    @Test void deathIsConsumedBeforeARevivalCanTickAgain() {
        var oldAge = new VtuberRoleData.OldAge(100, 0.79F);
        assertFalse(oldAge.consume(3699));
        assertTrue(oldAge.consume(3700));
        assertFalse(oldAge.consume(3700));
        assertFalse(oldAge.consume(3720));
        assertFalse(oldAge.consume(7400));
    }

    @Test void failedRollNeverExpiresAndAFreshRoleRollsIndependently() {
        var missed = new VtuberRoleData.OldAge(100, 0.8F);
        assertFalse(missed.consume(3700));
        assertFalse(missed.consume(7400));
        assertTrue(new VtuberRoleData.OldAge(3700, 0F).consume(7400));
    }
}
