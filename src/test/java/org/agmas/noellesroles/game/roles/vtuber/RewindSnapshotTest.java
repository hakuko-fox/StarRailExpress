package org.agmas.noellesroles.game.roles.vtuber;

import java.util.ArrayDeque;
import net.minecraft.world.phys.Vec3;
import org.agmas.noellesroles.game.roles.vtuber.VtuberRoleRuntime.PlayerSnapshot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RewindSnapshotTest {
    @Test
    void spectatorsCanOnlyBeRevivedForADeathInTheRewindWindow() {
        var alive = new PlayerSnapshot(1380L, Vec3.ZERO, 0, 0, 20, true);
        assertFalse(alive.coversDeath(null, 1480L));
        assertFalse(alive.coversDeath(1000L, 1480L));
        assertTrue(alive.coversDeath(1380L, 1480L));
        assertTrue(alive.coversDeath(1480L, 1480L));
        assertFalse(alive.coversDeath(1481L, 1480L));
        assertFalse(new PlayerSnapshot(1380L, Vec3.ZERO, 0, 0, 0, false).coversDeath(1380L, 1480L));
    }

    @Test
    void offlineGapDoesNotRewindToTheLastLivingSnapshot() {
        var history = new ArrayDeque<PlayerSnapshot>();
        var alive = new PlayerSnapshot(1000L, Vec3.ZERO, 0, 0, 20, true);
        history.add(alive);
        for (long tick = 1400; tick <= 1480; tick++) {
            history.add(new PlayerSnapshot(tick, Vec3.ZERO, 0, 0, 0, false));
        }
        assertNull(VtuberRoleRuntime.snapshotAt(history, 1480L - 5L * 20L));
        assertNull(VtuberRoleRuntime.snapshotAt(history, 999L));
        assertNull(VtuberRoleRuntime.snapshotAt(null, 1000L));
        assertSame(alive, VtuberRoleRuntime.snapshotAt(history, 1000L));
        assertFalse(VtuberRoleRuntime.snapshotAt(history, 1401L).alive());
    }
}
