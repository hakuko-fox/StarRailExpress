package io.wifi.starrailexpress.backpack;

import org.junit.jupiter.api.Test;

import static io.wifi.starrailexpress.progression.ProgressionState.FactionCardType.*;
import static org.junit.jupiter.api.Assertions.*;

class StoreCardPurchaseTest {
    private final BackpackState state = BackpackState.createDefault();

    @Test
    void bothTypesRepayExactlyOneDebtBeforeIncreasingAvailableCards() {
        state.vtuberCoins = 100;
        state.factionCardDebts.put(CIVILIAN, 1L);
        state.roleChoiceCardDebt = 2L;
        assertTrue(state.previewFactionCard(CIVILIAN).repaysDebt());
        assertEquals(0, state.previewFactionCard(CIVILIAN).after());
        assertEquals(0, state.previewRoleChoiceCard().after());
        assertTrue(state.buyFactionCard(CIVILIAN, 6));
        assertTrue(state.buyRoleChoiceCard(40));
        assertEquals(54, state.vtuberCoins);
        assertEquals(0, state.cards.getOrDefault(CIVILIAN, 0));
        assertEquals(0, state.roleChoiceCards);
        assertEquals(1L, state.roleChoiceCardDebt);
        assertFalse(state.factionCardDebts.containsKey(CIVILIAN));
        assertEquals(1, state.previewFactionCard(CIVILIAN).after());
        assertTrue(state.buyFactionCard(CIVILIAN, 6));
        assertEquals(1, state.cards.get(CIVILIAN));
        assertTrue(state.buyRoleChoiceCard(40));
        assertEquals(0L, state.roleChoiceCardDebt);
        assertEquals(1, state.previewRoleChoiceCard().after());
        assertFalse(state.buyRoleChoiceCard(40));
        assertEquals(8, state.vtuberCoins);
    }

    @Test
    void limitsRejectEvenFreeCardsWithoutWrappingOrSpending() {
        state.vtuberCoins = 100;
        state.cards.put(KILLER, Integer.MAX_VALUE);
        state.roleChoiceCards = Integer.MAX_VALUE;
        assertTrue(state.previewFactionCard(KILLER).atLimit());
        assertTrue(state.previewRoleChoiceCard().atLimit());
        assertEquals(Integer.MAX_VALUE, state.previewFactionCard(KILLER).after());
        assertEquals(Integer.MAX_VALUE, state.previewRoleChoiceCard().after());
        assertFalse(state.buyFactionCard(KILLER, 16));
        assertFalse(state.buyRoleChoiceCard(0));
        assertFalse(state.buyFactionCard(NONE, 0));
        assertFalse(state.buyFactionCard(NEUTRAL, -1));
        assertFalse(state.buyRoleChoiceCard(-1));
        assertEquals(100, state.vtuberCoins);
    }

    @Test
    void cardSpendRefillsFromReservedCoins() {
        state.setCoinBalance(Integer.MAX_VALUE + 50L);
        assertTrue(state.buyFactionCard(NEUTRAL, 9));
        assertTrue(state.buyRoleChoiceCard(40));
        assertEquals(Integer.MAX_VALUE, state.vtuberCoins);
        assertEquals(1L, state.vtuberCoinReserve);
        assertEquals(1, state.cards.get(NEUTRAL));
        assertEquals(1, state.roleChoiceCards);
    }

    @Test
    void pendingCardsKeepTheirRefundSpace() {
        state.vtuberCoins = 100;
        state.cards.put(KILLER, Integer.MAX_VALUE);
        assertTrue(state.reserveFactionCard(KILLER, 200));
        assertTrue(state.previewFactionCard(KILLER).atLimit());
        assertFalse(state.buyFactionCard(KILLER, 16));
        assertTrue(state.refundFactionCard(KILLER));
        state.roleChoiceCards = Integer.MAX_VALUE - 1;
        state.pendingRoleId = "noellesroles:kana";
        assertTrue(state.previewRoleChoiceCard().atLimit());
        assertFalse(state.buyRoleChoiceCard(40));
        CardSettlement.settle(state, null, -1);
        assertEquals(Integer.MAX_VALUE, state.roleChoiceCards);
        assertEquals(100, state.coinBalance());
    }

    @Test
    void simultaneousLastSlotPurchasesSurviveStorageAndReplenishAfterUse() {
        state.vtuberCoins = 200;
        state.cards.put(KILLER, Integer.MAX_VALUE - 1);
        state.roleChoiceCards = Integer.MAX_VALUE - 1;
        var replica = new BackpackReplica(state);
        var remote = replica.baseline();
        for (var side : java.util.List.of(state, remote)) {
            assertTrue(side.buyFactionCard(KILLER, 16));
            assertTrue(side.buyRoleChoiceCard(40));
        }
        var gson = new com.google.gson.Gson();
        var merged = gson.fromJson(gson.toJson(replica.receive(remote, null, state)), BackpackState.class).normalized();
        assertEquals(88, merged.coinBalance());
        assertTrue(merged.reserveFactionCard(KILLER, 100));
        merged.consumeFactionCard();
        merged.roleChoiceCards--;
        merged.normalized();
        assertEquals(Integer.MAX_VALUE, merged.cards.get(KILLER));
        assertEquals(Integer.MAX_VALUE, merged.roleChoiceCards);
        merged.roleChoiceCards--;
        assertEquals(Integer.MAX_VALUE - 1, merged.normalized().roleChoiceCards);
    }
}
