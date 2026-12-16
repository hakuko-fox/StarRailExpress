package io.wifi.starrailexpress.game.modes;

import io.wifi.starrailexpress.game.data.ModifierRotationSavedData;
import net.minecraft.resources.ResourceLocation;
import org.agmas.harpymodloader.modifiers.SREModifier;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ModifierAssignmentsTest {
    private static SREModifier modifier(String id) {
        return new SREModifier(ResourceLocation.fromNamespaceAndPath("test", id), 0, null, null, false, false);
    }

    @Test
    void classChangeReservesAllRetainedSlotsWithoutLimitingUnlimitedModifiers() {
        var unstable = modifier("unstable_person");
        var virus = modifier("fake_steve_virus");
        var retained = ModifierAssignments.retainedCounts(List.of(Set.of(unstable, virus), Set.of(virus)));
        assertEquals(0, ModifierAssignments.drawLimit(4, 1, retained.get(unstable)));
        assertEquals(0, ModifierAssignments.drawLimit(4, 1, retained.get(virus)));
        assertEquals(1, ModifierAssignments.drawLimit(4, 3, retained.get(virus)));
        assertEquals(4, ModifierAssignments.drawLimit(4, -2, retained.get(virus)));
        assertEquals(2, ModifierAssignments.drawLimit(2, 8, retained.get(virus)));
        assertEquals(0, ModifierAssignments.drawLimit(4, 0, 0));
        assertEquals(0, ModifierAssignments.drawLimit(4, -1, 0));
    }

    @Test
    void aVolunteerReservationIsConsumedOnceAndRedrawsLeaveNextRoundsRequestsAlone() {
        var player = UUID.randomUUID();
        var unstable = modifier("unstable_person");
        var pending = new HashMap<UUID, List<SREModifier>>();
        pending.put(player, List.of(unstable, unstable));
        assertEquals(Map.of(unstable, Set.of(player)), ModifierAssignments.takeForced(pending, true));
        assertTrue(ModifierAssignments.takeForced(pending, true).isEmpty());

        pending.put(player, List.of(unstable));
        assertTrue(ModifierAssignments.takeForced(pending, false).isEmpty());
        assertEquals(Map.of(unstable, Set.of(player)), ModifierAssignments.takeForced(pending, true));
        assertTrue(pending.isEmpty());
    }

    @Test
    void rotationRecordsOnlyFinalHoldersAfterModeAdjustments() {
        var rotation = new ModifierRotationSavedData();
        rotation.advanceRound();
        var removed = modifier("unyielding");
        var refugee = modifier("refugee");
        var lovers = modifier("lovers");
        var expedition = modifier("expedition");
        var disabled = modifier("disabled");
        var players = List.of(UUID.randomUUID(), UUID.randomUUID());
        var assigned = new HashMap<UUID, Set<SREModifier>>();
        assigned.put(players.getFirst(), Set.of(removed));
        assigned.put(UUID.randomUUID(), Set.of(removed));
        ModifierAssignments.finish(() -> {
            assigned.put(players.getFirst(), Set.of(lovers, refugee));
            assigned.put(players.getLast(), Set.of(lovers, expedition, disabled));
        }, rotation, assigned, players, mod -> mod != disabled);

        assertNull(rotation.getTrackOrNull("test:unyielding"));
        assertNull(rotation.getTrackOrNull("test:disabled"));
        assertEquals(1, rotation.getTrackOrNull("test:refugee").playedCount);
        assertEquals(1, rotation.getTrackOrNull("test:lovers").playedCount);
        assertEquals(1, rotation.getTrackOrNull("test:expedition").playedCount);
    }

    @Test
    void disablingRotationDoesNotDisableModeAdjustments() {
        var rotation = new ModifierRotationSavedData();
        rotation.setEnabled(false);
        rotation.advanceRound();
        var player = UUID.randomUUID();
        var assigned = new HashMap<UUID, Set<SREModifier>>();
        assigned.put(player, Set.of(modifier("unyielding")));
        ModifierAssignments.finish(() -> assigned.remove(player), rotation, assigned, List.of(player), mod -> true);
        assertTrue(assigned.isEmpty());
        assertEquals(0, rotation.getCurrentRound());
    }
}
