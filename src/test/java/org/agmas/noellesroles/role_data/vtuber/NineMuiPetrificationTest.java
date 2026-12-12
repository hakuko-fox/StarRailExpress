package org.agmas.noellesroles.role_data.vtuber;

import static org.junit.jupiter.api.Assertions.*;

import io.wifi.starrailexpress.api.data.RoleDataContext;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class NineMuiPetrificationTest {
    @Test void bothTransitionsPublishImmediatelyWithoutWaitingForAnEffectTick() {
        var syncs = new AtomicInteger();
        var data = new NineMuiRoleData(new RoleDataContext(null, null, syncs::incrementAndGet, null));
        assertTrue(data.toggleForm());
        assertTrue(data.isPetrified());
        assertEquals(1, syncs.get());
        assertTrue(data.toggleForm());
        assertFalse(data.isPetrified());
        assertEquals(2, syncs.get());
    }

    @Test void exhaustingEnergyEndsProtectionAndStartsChargingAgain() {
        var data = new NineMuiRoleData(new RoleDataContext(null, null, null, null));
        assertTrue(data.toggleForm());
        for (int i = 1; i < 500; i++) assertFalse(data.tickEnergy());
        assertTrue(data.tickEnergy());
        assertFalse(data.isPetrified());
        assertFalse(data.toggleForm());
        assertFalse(data.tickEnergy());
        assertTrue(data.toggleForm());
        data.clear();
        assertFalse(data.isPetrified());
    }
}
