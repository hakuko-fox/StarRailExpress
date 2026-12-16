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
}
