package io.wifi.starrailexpress.client.data;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClientVtuberStoreCacheTest {
    private static final String CATALOG = """
            {"quotedPurchases":true,"products":[{"id":"card:killer","kind":"CARD","value":"killer",
            "subtype":"card","price":16,"enabled":true,"translationKey":"killer","rarity":""}]}
            """;

    @AfterEach
    void clear() {
        ClientPlayerDataCache.clear();
    }

    @Test
    void pendingPurchaseSurvivesReopeningAndIgnoresOldOrMismatchedReplies() {
        ClientVtuberStoreCache.update(CATALOG);
        var card = ClientVtuberStoreCache.products().getFirst();
        var first = ClientVtuberStoreCache.beginPurchase(card, false);
        assertNotNull(first);
        assertTrue(first.requestId() > 0);
        ClientVtuberStoreCache.update(CATALOG);
        assertSame(first, ClientVtuberStoreCache.pendingPurchase());
        assertNull(ClientVtuberStoreCache.beginPurchase(card, false));
        assertNull(ClientVtuberStoreCache.finishPurchase("other", first.requestId()));
        assertSame(first, ClientVtuberStoreCache.finishPurchase(card.id(), first.requestId()));
        var next = ClientVtuberStoreCache.beginPurchase(card, true);
        assertTrue(next.requestId() > first.requestId());
        assertTrue(next.repaysDebt());
        assertNull(ClientVtuberStoreCache.finishPurchase(card.id(), first.requestId()));
        assertSame(next, ClientVtuberStoreCache.finishPurchase(card.id(), next.requestId()));
        assertNull(ClientVtuberStoreCache.pendingPurchase());
    }

    @Test
    void anOldSessionCannotCompleteANewPurchaseOrUseAnOutdatedOffer() {
        ClientVtuberStoreCache.update(CATALOG);
        var card = ClientVtuberStoreCache.products().getFirst();
        var old = ClientVtuberStoreCache.beginPurchase(card, false);
        ClientPlayerDataCache.clear();
        assertNull(ClientVtuberStoreCache.pendingPurchase());
        assertNull(ClientVtuberStoreCache.beginPurchase(card, false));
        ClientVtuberStoreCache.update(CATALOG);
        var current = ClientVtuberStoreCache.beginPurchase(card, false);
        assertNull(ClientVtuberStoreCache.finishPurchase(card.id(), old.requestId()));
        assertSame(current, ClientVtuberStoreCache.pendingPurchase());
    }

    @Test
    void oldServersStillPermitOnlyOneOutstandingRequest() {
        ClientVtuberStoreCache.update(CATALOG.replace("\"quotedPurchases\":true,", ""));
        var card = ClientVtuberStoreCache.products().getFirst();
        var request = ClientVtuberStoreCache.beginPurchase(card, false);
        assertEquals(0, request.requestId());
        assertNull(ClientVtuberStoreCache.beginPurchase(card, false));
        assertSame(request, ClientVtuberStoreCache.finishPurchase(card.id(), 0));
    }
}
