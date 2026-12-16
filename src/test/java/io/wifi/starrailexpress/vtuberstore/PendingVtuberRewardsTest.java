package io.wifi.starrailexpress.vtuberstore;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PendingVtuberRewardsTest {
    @Test
    void journalFailureDoesNotSkipTheThirdPlayerAndRetriesStayInOrder() {
        var pending = new PendingVtuberRewards();
        var first = UUID.randomUUID();
        var failed = UUID.randomUUID();
        var third = UUID.randomUUID();
        var round = UUID.randomUUID();
        var issued = new ArrayList<UUID>();
        for (UUID id : List.of(first, failed, third)) {
            pending.add(new PendingVtuberRewards.Reward(id, round, 6, true, true));
            pending.deliverNext(id, 100L, reward -> {
                if (id.equals(failed)) throw new UncheckedIOException(new IOException("journal unavailable"));
                return issued.add(id);
            });
        }
        assertEquals(List.of(first, third), issued);
        assertFalse(pending.hasPending(first));
        assertTrue(pending.hasPending(failed));
        assertFalse(pending.hasPending(third));
        UUID next = UUID.randomUUID();
        pending.add(new PendingVtuberRewards.Reward(failed, next, 2, false, true));
        for (int tick = 1; tick <= 50; tick++) {
            pending.deliverNext(failed, 100L + tick * 50L, reward -> issued.add(reward.roundId()));
        }
        assertEquals(List.of(first, third), issued);
        pending.deliverNext(failed, 5_100L, reward -> issued.add(reward.roundId()));
        var restored = PendingVtuberRewards.load(pending.save(new CompoundTag(), null), null);
        restored.deliverNext(failed, 5_150L, reward -> issued.add(reward.roundId()));
        restored.deliverNext(failed, 5_200L, reward -> issued.add(reward.roundId()));
        assertEquals(List.of(first, third, round, next), issued);
        assertFalse(restored.hasPending(failed));
    }

    @Test
    void rejectionAndRetryAfterRestartPreserveTheOriginalAmountAndWinner() {
        var pending = new PendingVtuberRewards();
        UUID id = UUID.randomUUID();
        var original = new PendingVtuberRewards.Reward(id, UUID.randomUUID(), 6, true, true);
        pending.add(original);
        pending.deliverNext(id, 1L, reward -> false);
        var restored = PendingVtuberRewards.load(pending.save(new CompoundTag(), null), null);
        restored.add(new PendingVtuberRewards.Reward(id, original.roundId(), 1, false, false));
        assertEquals(List.of(original), restored.forPlayer(id));
        restored.deliverNext(id, 2L, reward -> reward.equals(original));
        assertFalse(restored.hasPending(id));
    }

    @Test
    void reloadKeepsUnacknowledgedRewardsInRoundOrder() {
        var pending = new PendingVtuberRewards();
        UUID player = UUID.randomUUID();
        var first = new PendingVtuberRewards.Reward(player, UUID.randomUUID(), 6, true, true);
        var second = new PendingVtuberRewards.Reward(player, UUID.randomUUID(), 1, false, false);
        pending.add(first);
        pending.add(second);
        pending.add(first);

        var reloaded = PendingVtuberRewards.load(pending.save(new CompoundTag(), null), null);
        assertEquals(List.of(first, second), reloaded.forPlayer(player));
        reloaded.acknowledge(first);

        var afterAcknowledgment = PendingVtuberRewards.load(reloaded.save(new CompoundTag(), null), null);
        assertEquals(List.of(second), afterAcknowledgment.forPlayer(player));
        afterAcknowledgment.acknowledge(second);
        assertFalse(afterAcknowledgment.hasPending(player));
    }

    @Test
    void restartingDoesNotTurnTheOriginalRoundTimeIntoTheRetryTime() {
        var pending = new PendingVtuberRewards();
        UUID player = UUID.randomUUID();
        pending.add(new PendingVtuberRewards.Reward(player, UUID.randomUUID(), 6, true, true, 1_000L));
        var restored = PendingVtuberRewards.load(pending.save(new CompoundTag(), null), null);
        assertEquals(1_000L, restored.forPlayer(player).getFirst().endedAt());
    }
}
