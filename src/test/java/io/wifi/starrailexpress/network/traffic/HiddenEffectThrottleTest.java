package io.wifi.starrailexpress.network.traffic;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HiddenEffectThrottleTest {
    @Test
    void recipientsEffectsAndEntitiesHaveIndependentRenewals() {
        var first = new HiddenEffectThrottle();
        var second = new HiddenEffectThrottle();
        assertTrue(first.allow(7, 2, 0, 0, 10, 240));
        assertTrue(second.allow(7, 2, 0, 0, 10, 240));
        assertTrue(first.allow(7, 3, 0, 0, 10, 240));
        assertTrue(first.allow(8, 2, 0, 0, 10, 240));
        assertFalse(first.allow(7, 2, 0, 499, 10, 240));
        assertTrue(first.allow(7, 2, 0, 500, 10, 240));
    }

    @Test
    void removalTrackingAndChangedStrengthAllowImmediateUpdates() {
        var throttle = new HiddenEffectThrottle();
        assertTrue(throttle.allow(7, 2, 0, 0, 10, 240));
        assertTrue(throttle.allow(7, 2, 1, 1, 10, 240));
        throttle.remove(7, 2);
        assertTrue(throttle.allow(7, 2, 1, 1, 10, 240));
        throttle.forgetEntity(7);
        assertTrue(throttle.allow(7, 2, 1, 1, 10, 4));
        assertTrue(throttle.allow(7, 2, 1, 101, 10, 4));
    }
}
