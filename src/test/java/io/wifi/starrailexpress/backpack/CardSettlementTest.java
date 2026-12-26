package io.wifi.starrailexpress.backpack;

import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CardSettlementTest {
    @Test
    void customTargetChecksExactRoleEvenInSameFactionAndRestoresCooldownOnFailure() {
        for (String actual : new String[] {"test:target", "test:other", null}) {
            BackpackState state = BackpackState.createDefault();
            var custom = FactionCardType.CUSTOM;
            state.cards.put(custom, 1);
            assertTrue(state.reserveCustomRole("test:target", 4, 200L));
            assertEquals(0L, state.customCardRoleLastUsedAt("test:target"));
            var reservation = CardSettlement.Reservation.capture(state);
            boolean delivered = "test:target".equals(actual);
            assertEquals(delivered ? CardSettlement.Result.SUCCESS : CardSettlement.Result.FACTION_REFUNDED,
                    reservation.settleIfCurrent(state, actual, 4));
            assertEquals("", state.pendingCustomRoleId);
            assertEquals(delivered ? 0 : 1, state.cards.get(custom));
            assertEquals(delivered ? 200L : 0L, state.lastUsedAt(custom));
            assertEquals(0, state.roleChoiceCards);
            long successTime = state.customCardRoleLastUsedAt("test:target");
            assertEquals(delivered, successTime > 0L);
            assertEquals(0L, state.customCardRoleLastUsedAt("test:other"));
            assertEquals(CardSettlement.Result.NONE, reservation.settleIfCurrent(state, actual, 4));
            assertEquals(successTime, state.customCardRoleLastUsedAt("test:target"));
        }
    }

    @Test
    void customRoleCooldownRetriesFromOriginalAssignmentTimeAfterRestart() {
        var queue = new PendingCardSettlements();
        var player = java.util.UUID.randomUUID();
        var state = BackpackState.createDefault();
        state.cards.put(FactionCardType.CUSTOM, 1);
        assertTrue(state.reserveCustomRole("test:target", 4, 200L));
        queue.add(player, CardSettlement.Reservation.capture(state), "test:target", 4, 500L);
        assertEquals(CardSettlement.Result.NONE, queue.settle(player, state, () -> {
            throw new java.io.UncheckedIOException(new java.io.IOException("disk full"));
        }));
        assertEquals(0L, state.customCardRoleLastUsedAt("test:target"));
        assertEquals("test:target", state.pendingCustomRoleId);

        var restored = PendingCardSettlements.load(queue.save(new net.minecraft.nbt.CompoundTag(), null), null);
        assertEquals(CardSettlement.Result.SUCCESS, restored.settle(player, state, () -> {}));
        assertEquals(500L, state.customCardRoleLastUsedAt("test:target"));
        assertEquals(FactionCardType.NONE, state.pendingFactionCard);
    }

    @Test
    void storedReservationsAreExclusiveWithoutAnInMemoryForceMap() {
        for (var card : FactionCardType.values()) {
            if (!card.isSelectableTarget()) continue;
            BackpackState state = BackpackState.createDefault();
            state.cards.put(card, 1);
            state.cards.put(FactionCardType.CUSTOM, 1);
            assertTrue(state.reserveFactionCard(card, 200L));
            assertFalse(state.reserveCustomRole("test:role", 4, 300L));
            assertEquals(card, state.pendingFactionCard);
            assertEquals(1, state.cards.get(FactionCardType.CUSTOM));
            assertEquals(0L, state.lastUsedAt(FactionCardType.CUSTOM));
        }
    }

    @Test
    void canceledOrReplacedTargetsDoNotGetSettledByAnEarlierRound() {
        BackpackState state = BackpackState.createDefault();
        state.cards.put(FactionCardType.CUSTOM, 1);
        assertTrue(state.reserveCustomRole("test:old", 1, 100L));
        var old = CardSettlement.Reservation.capture(state);
        assertTrue(state.refundFactionCard(FactionCardType.CUSTOM));
        assertTrue(state.reserveCustomRole("test:new", 1, 200L));
        assertEquals(CardSettlement.Result.NONE, old.settleIfCurrent(state, "test:old", 1));
        assertEquals("test:new", state.pendingCustomRoleId);
        assertEquals(200L, state.lastUsedAt(FactionCardType.CUSTOM));
        assertEquals(0, state.cards.get(FactionCardType.CUSTOM));
    }

    @Test
    void everyFactionOnlyConsumesMatchingRolesAndRefundsOthersOnce() {
        for (FactionCardType card : FactionCardType.values()) {
            if (card == FactionCardType.NONE) continue;
            for (int actualType = -1; actualType <= 5; actualType++) {
                BackpackState state = BackpackState.createDefault();
                state.cards.put(card, 1);
                state.markUsed(card, 100L);
                int targetRoleType = card == FactionCardType.CUSTOM
                        ? FactionCardType.CIVILIAN.getTypeRoleId() : card.getTypeRoleId();
                assertTrue(state.reserveFactionCard(card, targetRoleType, 200L));
                boolean matches = actualType == targetRoleType || targetRoleType == 1 && actualType == 5;
                assertEquals(matches ? CardSettlement.Result.SUCCESS : CardSettlement.Result.FACTION_REFUNDED,
                        CardSettlement.settle(state, actualType < 0 ? null : "test:role", actualType));
                assertEquals(matches ? 0 : 1, state.cards.get(card));
                assertEquals(matches ? 200L : 100L, state.lastUsedAt(card));
                assertEquals(CardSettlement.Result.NONE, CardSettlement.settle(state, "test:role", actualType));
                assertEquals(matches ? 0 : 1, state.cards.get(card));
            }
        }
    }

    @Test
    void roleChoiceRequiresExactIdEvenWithinSameFaction() {
        for (String actual : new String[] {"test:chosen", "test:other", null}) {
            BackpackState state = BackpackState.createDefault();
            state.roleChoiceCards = 0;
            state.pendingRoleId = "test:chosen";
            boolean matches = "test:chosen".equals(actual);
            assertEquals(matches ? CardSettlement.Result.SUCCESS : CardSettlement.Result.ROLE_REFUNDED,
                    CardSettlement.settle(state, actual, 4));
            assertEquals(matches ? 0 : 1, state.roleChoiceCards);
            assertEquals("", state.pendingRoleId);
            assertEquals(CardSettlement.Result.NONE, CardSettlement.settle(state, actual, 4));
            assertEquals(matches ? 0 : 1, state.roleChoiceCards);
        }
    }

    @Test
    void absentRoleNeverConsumesCardEvenIfTypeMatches() {
        BackpackState state = BackpackState.createDefault();
        state.cards.put(FactionCardType.KILLER, 1);
        state.reserveFactionCard(FactionCardType.KILLER, 200L);
        assertEquals(CardSettlement.Result.FACTION_REFUNDED, CardSettlement.settle(state, null, 4));
        assertEquals(1, state.cards.get(FactionCardType.KILLER));
        assertEquals(0L, state.lastUsedAt(FactionCardType.KILLER));
    }

    @Test
    void failedMiddlePlayerRetriesAfterRestartAgainstTheOriginalFinalRoleOnly() {
        var queue = new PendingCardSettlements();
        var states = new java.util.LinkedHashMap<java.util.UUID, BackpackState>();
        for (String role : new String[]{"kana", "amimi", "xiaoye"}) {
            var state = BackpackState.createDefault();
            state.roleChoiceCards = 1;
            assertTrue(state.reserveRoleChoice(role));
            var player = java.util.UUID.randomUUID();
            states.put(player, state);
            queue.add(player, CardSettlement.Reservation.capture(state), role, 1);
        }
        var middle = states.keySet().stream().skip(1).findFirst().orElseThrow();
        for (var player : queue.players()) {
            queue.settle(player, states.get(player), () -> {
                if (player.equals(middle)) throw new java.io.UncheckedIOException(new java.io.IOException("disk full"));
            });
        }
        assertEquals(java.util.List.of(middle), queue.players());
        assertTrue(states.firstEntry().getValue().pendingRoleId.isBlank());
        assertTrue(states.lastEntry().getValue().pendingRoleId.isBlank());
        var state = states.get(middle);
        assertEquals("amimi", state.pendingRoleId);
        var restored = PendingCardSettlements.load(queue.save(new net.minecraft.nbt.CompoundTag(), null), null);
        assertEquals(CardSettlement.Result.SUCCESS, restored.settle(middle, state, () -> {}));
        assertTrue(restored.players().isEmpty());
        assertEquals(0, state.roleChoiceCards);
        assertTrue(state.pendingRoleId.isBlank());
        assertEquals(CardSettlement.Result.NONE, restored.settle(middle, state, () -> fail("already saved")));
    }

    @Test
    void aDelayedRefundCannotClearANewBookingOfTheSameRole() {
        var state = BackpackState.createDefault();
        state.roleChoiceCards = 1;
        assertTrue(state.reserveRoleChoice("noellesroles:kana"));
        var original = CardSettlement.Reservation.capture(state);
        assertEquals(CardSettlement.Result.ROLE_REFUNDED, original.settleIfCurrent(state, null, -1));
        assertTrue(state.reserveRoleChoice("noellesroles:kana"));
        assertEquals(CardSettlement.Result.NONE, original.settleIfCurrent(state, null, -1));
        assertEquals("noellesroles:kana", state.pendingRoleId);
        assertEquals(0, state.roleChoiceCards);
    }
}
