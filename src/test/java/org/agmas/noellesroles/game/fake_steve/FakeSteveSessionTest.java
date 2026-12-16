package org.agmas.noellesroles.game.fake_steve;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FakeSteveSessionTest {
    @Test
    void timeoutCancelsPendingRevivalsAndRejectsLateVirusDeathsAndMoodCollapse() {
        var round = new FakeSteveDirector.Session(null, 8);
        var early = UUID.randomUUID();
        var late = UUID.randomUUID();
        assertTrue(round.activate(ActivationSource.NATURAL_ROLL));
        assertTrue(round.startHunt(100L, () -> true));
        assertFalse(round.startHunt(800L, () -> fail("A hunt cannot register twice")));
        assertFalse(round.shouldRecall(1899L));
        assertTrue(round.shouldRecall(1900L));
        assertTrue(round.queueVirusRevival(early, Vec3.ZERO, 2400L));
        assertEquals(3000L, round.pendingVirusRevival(early).reviveAtTick());
        assertFalse(round.expireHunt(2499L));
        assertTrue(round.expireHunt(2500L));
        assertNull(round.pendingVirusRevival(early));
        assertFalse(round.queueVirusRevival(late, Vec3.ZERO, 2501L));
        assertNull(round.pendingVirusRevival(late));
        assertFalse(round.activate(ActivationSource.VIRUS_SANITY_COLLAPSE));
        assertFalse(round.activate(ActivationSource.COMMAND_EVENT));
        assertFalse(round.startHunt(2600L, () -> fail("A timed-out round cannot register a hunt")));
        assertFalse(round.shouldRecall(3700L));
        assertFalse(round.expireHunt(4900L));

        var next = new FakeSteveDirector.Session(null, 8);
        assertTrue(next.queueVirusRevival(late, Vec3.ZERO, 10L));
        assertFalse(next.queueVirusRevival(late, Vec3.ZERO, 20L));
        assertEquals(610L, next.pendingVirusRevival(late).reviveAtTick());
        assertTrue(next.startHunt(8000L, () -> true));
        assertTrue(next.expireHunt(10400L));
    }

    @Test
    void refusedMomentRegistrationCannotStartAnUntimedHunt() {
        var round = new FakeSteveDirector.Session(null, 8);
        assertFalse(round.startHunt(10L, () -> fail("Inactive events cannot open a hunt")));
        assertTrue(round.activate(ActivationSource.VIRUS_SANITY_COLLAPSE));
        assertFalse(round.startHunt(20L, () -> false));
        assertFalse(round.shouldRecall(1820L));
        assertFalse(round.expireHunt(2420L));
        assertTrue(round.startHunt(3000L, () -> true));
        assertTrue(round.shouldRecall(4800L));
        assertFalse(round.shouldRecall(5400L));
        assertTrue(round.expireHunt(5400L));
    }
}
