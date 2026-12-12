package org.agmas.noellesroles.role.vtuber;

import io.wifi.starrailexpress.api.data.RoleDataContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LaozhangRewindTest {
    private final LaozhangRole.ConnectionData connection =
            new LaozhangRole.ConnectionData(new RoleDataContext(null, null, null, null));

    @Test
    void losingTheConnectionRewindsOnceAtFiveSeconds() {
        connection.scheduleRewind(1000);
        assertFalse(connection.consumeRewind(1099, true));
        assertTrue(connection.consumeRewind(1100, true));
        assertFalse(connection.consumeRewind(1100, true));
    }

    @Test
    void revivalAfterTheDeadlineCannotTriggerTheOldRewind() {
        connection.scheduleRewind(1000);
        assertFalse(connection.consumeRewind(1100, false));
        assertFalse(connection.consumeRewind(1120, true));

        connection.scheduleRewind(2200);
        assertFalse(connection.consumeRewind(2301, true));
        connection.scheduleRewind(3400);
        assertTrue(connection.consumeRewind(3500, true));
    }
}
