package io.wifi.starrailexpress.backpack;

import com.google.gson.Gson;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static io.wifi.starrailexpress.progression.ProgressionState.FactionCardType.KILLER;
import static org.junit.jupiter.api.Assertions.*;

class BackpackReplicaTest {
    private static final Gson GSON = new Gson();

    @Test
    void offlinePurchaseSurvivesAnIndependentWebsiteGrant() {
        BackpackState original = backpack(20, 2);
        BackpackReplica replica = new BackpackReplica(original);
        BackpackState local = backpack(12, 3);
        local.purchasedSkins.add("skin:knife:local");
        local.appliedQueuedVtuberRewards.add("local-round");
        BackpackState website = backpack(25, 5);
        website.purchasedSkins.add("skin:bat:remote");
        website.appliedQueuedVtuberRewards.add("remote-round");

        BackpackState merged = replica.receive(website, null, local);

        assertEquals(17, merged.vtuberCoins);
        assertEquals(6, merged.cards.get(KILLER));
        assertEquals(Set.of("skin:knife:local", "skin:bat:remote"), merged.purchasedSkins);
        assertEquals(Set.of("local-round", "remote-round"), merged.appliedQueuedVtuberRewards);
        assertTrue(replica.hasChanges(merged));
        replica.beginAttempt(merged);
        replica.acknowledge();
        assertFalse(replica.hasAttempt());
        assertFalse(replica.hasChanges(merged));
    }

    @Test
    void restartAfterLostCommitReplyReplaysOnlyTheSecondPurchase() {
        BackpackReplica replica = new BackpackReplica(backpack(30, 0));
        var first = replica.beginAttempt(backpack(22, 1));
        BackpackState afterSecond = backpack(16, 2);
        BackpackState remoteAfterGrant = backpack(32, 1);

        BackpackReplica restarted = GSON.fromJson(GSON.toJson(replica), BackpackReplica.class);
        assertTrue(restarted.isValid());
        assertTrue(restarted.hasAttempt());
        BackpackState merged = restarted.receive(remoteAfterGrant, first.token(), afterSecond);
        assertEquals(26, merged.vtuberCoins);
        assertEquals(2, merged.cards.get(KILLER));
        assertFalse(restarted.hasAttempt());

        // A second read may return the same acknowledgement before the new batch is sent.
        BackpackState repeated = restarted.receive(remoteAfterGrant, first.token(), merged);
        assertEquals(26, repeated.vtuberCoins);
        assertEquals(2, repeated.cards.get(KILLER));
        assertTrue(restarted.hasChanges(repeated));
    }

    @Test
    void missingAcknowledgementRetainsAllLocalPurchases() {
        BackpackReplica replica = new BackpackReplica(backpack(30, 0));
        var first = replica.beginAttempt(backpack(22, 1));
        BackpackState merged = replica.receive(backpack(40, 0), null, backpack(16, 2));

        assertEquals(26, merged.vtuberCoins);
        assertEquals(2, merged.cards.get(KILLER));
        assertFalse(replica.hasAttempt());
        var next = replica.beginAttempt(merged);
        assertNotEquals(first.token(), next.token());
    }

    @Test
    void baselineAndInFlightSnapshotAreIndependentOfTheMutableInventory() {
        BackpackState live = backpack(20, 1);
        BackpackReplica replica = new BackpackReplica(live);
        live.version++;
        assertFalse(replica.hasChanges(live));
        live.cards.put(KILLER, 2);
        live.vtuberCoins = 12;
        assertTrue(replica.hasChanges(live));
        var attempt = replica.beginAttempt(live);
        live.cards.put(KILLER, 3);
        live.vtuberCoins = 4;
        assertEquals(12, attempt.sent().vtuberCoins);
        assertEquals(2, attempt.sent().cards.get(KILLER));
        assertEquals(attempt.token(), replica.beginAttempt(live).token());
        replica.acknowledge();
        assertTrue(replica.hasChanges(live));
    }

    @Test
    void simultaneousOfflinePurchasesKeepBothItemsAndChargeAnyShortfallToFutureIncome() {
        BackpackReplica replica = new BackpackReplica(backpack(10, 0));
        BackpackState local = backpack(2, 1);
        BackpackState remote = backpack(3, 0);
        remote.roleChoiceCards = 1;

        BackpackState merged = replica.receive(remote, null, local);
        assertEquals(0, merged.vtuberCoins);
        assertEquals(5L, merged.vtuberCoinDebt);
        assertEquals(1, merged.cards.get(KILLER));
        assertEquals(1, merged.roleChoiceCards);

        merged.vtuberCoins += 3;
        merged.normalized();
        assertEquals(0, merged.vtuberCoins);
        assertEquals(2L, merged.vtuberCoinDebt);
        merged.vtuberCoins += 4;
        merged.normalized();
        assertEquals(2, merged.vtuberCoins);
        assertEquals(0L, merged.vtuberCoinDebt);
    }

    @Test
    void concurrentlyConsumedCardsAreChargedAgainstTheNextGrantOfEachType() {
        BackpackState original = backpack(0, 1);
        original.roleChoiceCards = 2;
        BackpackReplica replica = new BackpackReplica(original);
        BackpackState local = backpack(0, 0);
        BackpackState remote = backpack(0, 0);

        BackpackState merged = replica.receive(remote, null, local);
        assertEquals(0, merged.cards.get(KILLER));
        assertEquals(1L, merged.factionCardDebts.get(KILLER));
        assertEquals(0, merged.roleChoiceCards);
        assertEquals(2L, merged.roleChoiceCardDebt);

        merged.cards.put(KILLER, 3);
        merged.cards.put(FactionCardType.CIVILIAN, 2);
        merged.roleChoiceCards = 1;
        merged.normalized();
        assertEquals(2, merged.cards.get(KILLER));
        assertEquals(0L, merged.factionCardDebts.getOrDefault(KILLER, 0L));
        assertEquals(2, merged.cards.get(FactionCardType.CIVILIAN));
        assertEquals(0, merged.roleChoiceCards);
        assertEquals(1L, merged.roleChoiceCardDebt);
    }

    @Test
    void incompleteReplicaMetadataCannotBecomeAnAcknowledgedBaseline() {
        for (String json : new String[] {
                "{\"baseline\":{}}",
                "{\"format\":1}",
                "{\"format\":1,\"baseline\":{},\"attempt\":{\"token\":\"invalid\",\"sent\":{}}}"
        }) {
            try {
                assertFalse(GSON.fromJson(json, BackpackReplica.class).isValid(), json);
            } catch (com.google.gson.JsonParseException expected) {
                // Rejecting invalid metadata during decoding is also safe.
            }
        }
    }

    @Test
    void localFactionCardRefundRestoresCooldownAndKeepsRemoteGrant() {
        BackpackState original = backpack(0, 2);
        original.markUsed(KILLER, 50L);
        assertTrue(original.reserveFactionCard(KILLER, 100L));
        BackpackReplica replica = new BackpackReplica(original);
        BackpackState local = copy(original);
        assertTrue(local.refundFactionCard(KILLER));
        local.version = 2;
        BackpackState remote = copy(original);
        remote.cards.merge(KILLER, 4, Integer::sum);
        remote.version = 3;

        BackpackState merged = replica.receive(remote, null, local);
        assertEquals(FactionCardType.NONE, merged.pendingFactionCard);
        assertTrue(merged.pendingRoleId.isEmpty());
        assertEquals(6, merged.cards.get(KILLER));
        assertEquals(50L, merged.lastUsedAt(KILLER));
    }

    @Test
    void losingOfflineReservationRestoresItsOwnCooldownInEitherMergeDirection() {
        for (var other : FactionCardType.values()) {
            if (other == FactionCardType.NONE || other == KILLER) continue;
            BackpackState original = backpack(0, 1);
            original.cards.put(other, 1);
            original.markUsed(other, 12L);
            BackpackState earlier = copy(original);
            assertTrue(other == FactionCardType.CUSTOM
                    ? earlier.reserveCustomRole("test:doctor", 1, 100L)
                    : earlier.reserveFactionCard(other, 100L));
            earlier.version = 2;
            BackpackState later = copy(original);
            assertTrue(later.reserveFactionCard(KILLER, 200L));
            later.version = 3;

            for (boolean remoteWins : new boolean[]{true, false}) {
                BackpackReplica replica = new BackpackReplica(original);
                BackpackState remote = remoteWins ? later : earlier;
                BackpackState merged = replica.receive(remote, null, remoteWins ? earlier : later);
                merged = replica.receive(remote, null, merged);
                assertEquals(KILLER, merged.pendingFactionCard);
                assertEquals(200L, merged.lastUsedAt(KILLER));
                assertEquals(1, merged.cards.get(other));
                assertEquals(12L, merged.lastUsedAt(other));
                assertEquals(CardSettlement.Result.FACTION_REFUNDED, CardSettlement.settle(merged, null, -1));
                assertEquals(1, merged.cards.get(KILLER));
                assertEquals(0L, merged.lastUsedAt(KILLER));
            }
        }
    }

    @Test
    void consumingAnOlderOfflineReservationDoesNotMoveTheCooldownBackwards() {
        BackpackState original = backpack(0, 2);
        BackpackState spent = copy(original);
        assertTrue(spent.reserveFactionCard(KILLER, 300L));
        spent.consumeFactionCard();
        BackpackState reserved = copy(original);
        assertTrue(reserved.reserveFactionCard(KILLER, 100L));
        BackpackState merged = new BackpackReplica(original).receive(spent, null, reserved);
        merged.consumeFactionCard();
        assertEquals(0, merged.cards.get(KILLER));
        assertEquals(300L, merged.lastUsedAt(KILLER));
    }

    @Test
    void refundCannotEraseARealUseOnTheOtherServer() {
        BackpackState original = backpack(0, 2);
        BackpackState spent = copy(original);
        assertTrue(spent.reserveFactionCard(KILLER, 100L));
        spent.consumeFactionCard();
        BackpackState reserved = copy(original);
        assertTrue(reserved.reserveFactionCard(KILLER, 200L));
        BackpackState merged = new BackpackReplica(original).receive(spent, null, reserved);
        assertEquals(0, merged.cards.get(KILLER));
        assertTrue(merged.refundFactionCard(KILLER));
        assertEquals(1, merged.cards.get(KILLER));
        assertEquals(100L, merged.lastUsedAt(KILLER));
    }

    private static BackpackState backpack(int coins, int cards) {
        BackpackState state = BackpackState.createDefault();
        state.vtuberCoins = coins;
        state.cards.put(KILLER, cards);
        return state;
    }

    private static BackpackState copy(BackpackState original) {
        BackpackState state = BackpackState.createDefault();
        state.copyFrom(original);
        return state;
    }

    @Test
    void settingTheSameCoinBalanceOnTwoServersIsNotTwoGrants() {
        var replica = new BackpackReplica(backpack(30, 2));
        var a = replica.baseline();
        var b = replica.baseline();
        a.setCoinBalance(100);
        b.setCoinBalance(100);
        assertTrue(a.buyFactionCard(KILLER, 16));
        assertTrue(b.adjustCoins(2));
        var reboot = GSON.fromJson(GSON.toJson(a), BackpackState.class).normalized();
        var result = replica.receive(b, null, reboot);
        assertEquals(86, result.coinBalance());
        assertEquals(3, result.cards.get(KILLER));
        assertEquals(86, replica.receive(b, null, result).coinBalance());
        assertTrue(result.adjustCoins(5));
        assertTrue(b.adjustCoins(5));
        assertEquals(96, replica.receive(b, null, result).coinBalance());
    }

    @Test
    void absoluteCardAssignmentsDoNotStackAndOverdraftIsRejectedWithoutAnyChange() {
        for (var type : new FactionCardType[]{KILLER, FactionCardType.NONE}) {
            var base = backpack(0, 2);
            base.roleChoiceCards = 2;
            var replica = new BackpackReplica(base);
            var other = replica.baseline();
            assertFalse(base.adjustCardCount(type, -3));
            assertEquals(2, base.cardBalance(type));
            assertTrue(base.setCardCount(type, 5));
            assertTrue(other.setCardCount(type, 5));
            var merged = replica.receive(other, null, base);
            assertEquals(5, merged.cardBalance(type));
            assertTrue(merged.adjustCardCount(type, -5));
            assertFalse(merged.adjustCardCount(type, -1));
            assertEquals(0, merged.cardBalance(type));
            assertTrue(merged.adjustCardCount(type, 2));
            assertEquals(2, replica.receive(other, null, merged).cardBalance(type));
        }
    }
}
