package io.wifi.starrailexpress.cca;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MoodSyncScheduleTest {
    @Test
    void oneSecondRoleDrainsReachTheHudEvenWithoutTasksOrRegeneration() {
        var sync = new MoodSyncSchedule();
        sync.sent(0);
        assertTrue(sync.changed(1f, 0.995f, 20));
        sync.sent(20);
        assertTrue(sync.changed(0.995f, 0.985f, 40));
        sync.sent(40);
        assertFalse(sync.changed(0.985f, 0.985f, 60));
        assertFalse(sync.due(65));
    }

    @Test
    void burstIsCoalescedButTheLastSmallChangeIsNeverLost() {
        var sync = new MoodSyncSchedule();
        sync.sent(10);
        assertFalse(sync.changed(1f, 0.995f, 11));
        assertFalse(sync.changed(0.995f, 0.990f, 12));
        assertFalse(sync.due(14));
        assertTrue(sync.due(15));
        sync.sent(15);
        assertFalse(sync.due(21));
        assertTrue(sync.changed(0.990f, 0.80f, 16));
        assertTrue(sync.changed(0.005f, 0f, 16));
    }
}
