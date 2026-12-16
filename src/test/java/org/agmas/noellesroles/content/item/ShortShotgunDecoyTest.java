package org.agmas.noellesroles.content.item;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ShortShotgunDecoyTest {
    @Test void bothAreasProcessEachVisibleDecoyOnceWithoutSuppressingOtherTargets() {
        var hits = new ShortShotgunItem.FanHits();
        var strikes = new ArrayList<Integer>();
        assertTrue(hits.claim(1, () -> true));
        assertFalse(hits.hitDecoy());
        hits.strikeDecoy(2, () -> true, () -> strikes.add(2));
        assertTrue(hits.hitDecoy());
        hits.strikeDecoy(2, () -> true, () -> strikes.add(2));
        hits.strikeDecoy(3, () -> true, () -> strikes.add(3));
        assertFalse(hits.claim(1, () -> true));
        assertTrue(hits.claim(4, () -> true));
        assertEquals(List.of(2, 3), strikes);
        assertTrue(hits.hitDecoy());
        assertFalse(new ShortShotgunItem.FanHits().hitDecoy());
    }

    @Test void blockedOrRejectedDecoysDoNotWaiveCooldown() {
        var hits = new ShortShotgunItem.FanHits();
        hits.strikeDecoy(1, () -> false, () -> fail("Obstructed decoy was hit"));
        hits.strikeDecoy(2, () -> true, () -> false);
        assertFalse(hits.hitDecoy());
        hits.strikeDecoy(3, () -> true, () -> true);
        hits.strikeDecoy(4, () -> true, () -> false);
        assertTrue(hits.hitDecoy());
    }
}
