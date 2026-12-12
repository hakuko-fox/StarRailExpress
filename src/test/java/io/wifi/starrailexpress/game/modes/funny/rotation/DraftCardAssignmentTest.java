package io.wifi.starrailexpress.game.modes.funny.rotation;

import io.wifi.starrailexpress.api.NormalRole;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.game.modes.funny.SREHideAndSeekGameMode;
import io.wifi.starrailexpress.game.utils.RoleInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import org.agmas.harpymodloader.modded_murder.ForceTeamInfo;
import org.agmas.harpymodloader.modded_murder.ForceTeamInfo.ForceTeamType;
import org.agmas.harpymodloader.modded_murder.PlayerRoleWeightManager;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DraftCardAssignmentTest {
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    private static SRERole role(String id) {
        return new NormalRole(ResourceLocation.fromNamespaceAndPath("test", id), 0xffffff, true, false,
                SRERole.MoodType.REAL, 200, false);
    }

    @Test
    void eachCustomCardOfferTakesADistinctInstanceFromTheDrawOrReserve() {
        SRERole target = role("target");
        var firstCopy = new RoleInstance(UUID.randomUUID(), target);
        var secondCopy = new RoleInstance(UUID.randomUUID(), target);
        var other = new RoleInstance(UUID.randomUUID(), role("other"));
        var drawn = new ArrayList<>(List.of(other, firstCopy));
        var undrawn = new ArrayList<>(List.of(secondCopy));

        assertSame(firstCopy, LightningDraftState.takeTargetCandidate(drawn, undrawn, target));
        assertSame(secondCopy, LightningDraftState.takeTargetCandidate(drawn, undrawn, target));
        assertNull(LightningDraftState.takeTargetCandidate(drawn, undrawn, target));
        assertEquals(List.of(other), drawn);
        assertTrue(undrawn.isEmpty());
    }

    @Test
    void aStaleOfferCannotAssignAPreviouslyTakenRoleAgain() {
        var slot = new RoleInstance(UUID.randomUUID(), role("taken"));
        var state = new LightningDraftState(List.of());
        state.isSelecting = true;
        state.remainingPlayerCount = 1;
        state.selectedRoles.put(first, slot.role());
        state.roundCandidates.put(second, List.of(slot));

        assertFalse(state.processSelection(null, second, 0));
        assertEquals(Map.of(first, slot.role()), state.selectedRoles);
        assertEquals(1, state.remainingPlayerCount);
        assertEquals(List.of(slot), state.roundCandidates.get(second));
    }

    @Test
    void commandAndStreakForcesDoNotUseUpFactionCardAllowances() {
        UUID command = UUID.randomUUID();
        UUID streak = UUID.randomUUID();
        UUID neutral = UUID.randomUUID();
        UUID spectator = UUID.randomUUID();
        var requests = Map.of(command, new ForceTeamInfo(4, ForceTeamType.COMMAND),
                streak, new ForceTeamInfo(4, ForceTeamType.ROLE_WEIGHTS),
                first, new ForceTeamInfo(4, ForceTeamType.CARD),
                second, new ForceTeamInfo(4, ForceTeamType.CARD),
                neutral, new ForceTeamInfo(2, ForceTeamType.CARD),
                spectator, new ForceTeamInfo(4, ForceTeamType.CARD));

        assertEquals(List.of(second), SingleSelectDraftState.excessFactionCards(
                List.of(command, streak, first, neutral, second), requests, 1));
    }

    @Test
    void singleSelectSkipsAnAlreadyReservedFirstPlayer() {
        var state = new SingleSelectDraftState();
        state.totalPlayers = 2;
        state.playerOrder.put(first, 1);
        state.playerOrder.put(second, 2);
        state.selectedRoles.put(first, role("reserved"));

        assertEquals(second, state.nextUnassignedPlayer());
        assertEquals(2, state.currentRotationIndex);
    }

    @Test
    void overflowCardHoldersStillReceiveAPlayableTurn() {
        var state = new SingleSelectDraftState();
        state.playerOrder.put(first, 0);
        state.playerOrder.put(second, 0);
        PlayerRoleWeightManager.ForcePlayerTeam.put(first, new ForceTeamInfo(4, ForceTeamType.CARD));
        PlayerRoleWeightManager.ForcePlayerTeam.put(second, new ForceTeamInfo(4, ForceTeamType.COMMAND));
        try {
            state.assignRotationOrder();
            assertEquals(Set.of(1, 2), Set.copyOf(state.playerOrder.values()));
        } finally {
            PlayerRoleWeightManager.ForcePlayerTeam.remove(first);
            PlayerRoleWeightManager.ForcePlayerTeam.remove(second);
        }
    }

    @Test
    void singleSelectMovesStraightToConfirmationWhenEveryoneIsReserved() {
        var state = new SingleSelectDraftState() {
            @Override public void adjustRemainingRoles(ServerLevel world) {}
        };
        SRERole reserved = role("reserved");
        state.totalPlayers = 1;
        state.playerOrder.put(first, 1);
        state.selectedRoles.put(first, reserved);

        state.startNextRound(null);
        assertFalse(state.isSelecting);
        assertTrue(state.confirmCountdown > 0);
        assertEquals(Map.of(first, reserved), state.selectedRoles);
    }

    @Test
    void multiSlotVigilanteReservationConsumesBothHideAndSeekSlots() {
        SRERole reserved = role("two_slot_vigilante").setVigilanteTeam(true).setOccupiedRoleCount(2);
        assertEquals(0, SREHideAndSeekGameMode.remainingFactionSlots(2, List.of(reserved), 5));
        assertEquals(1, SREHideAndSeekGameMode.remainingFactionSlots(1, List.of(reserved), 4));
    }
}
