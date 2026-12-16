package io.wifi.starrailexpress.vtuberstore;

import io.wifi.starrailexpress.network.VtuberStorePurchasePayload;
import io.wifi.starrailexpress.network.VtuberStorePurchaseResultPayload;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VtuberStorePurchaseSessionTest {
    private int coins = 100;

    private VtuberStorePurchaseResultPayload charge(VtuberStorePurchasePayload order) {
        boolean accepted = order.matchesQuote(40, false) && coins >= 40;
        if (accepted) coins -= 40;
        return new VtuberStorePurchaseResultPayload(accepted, order.productId(), "result", coins, 0, order.requestId());
    }

    @Test
    void replayCannotChargeAgainOrReplaceANewerFailure() {
        var session = new VtuberStoreManager.PurchaseSession();
        var first = new VtuberStorePurchasePayload("card:role_choice", 1L, 40, false);
        var receipt = session.process(first, this::charge);
        assertTrue(receipt.success());
        assertSame(receipt, session.process(first, this::charge));
        assertNull(session.process(new VtuberStorePurchasePayload("other", 1L, 40, false), this::charge));
        assertEquals(60, coins);

        var changed = new VtuberStorePurchasePayload(first.productId(), 2L, 35, false);
        var failure = session.process(changed, this::charge);
        assertFalse(failure.success());
        assertNull(session.process(first, this::charge));
        assertSame(failure, session.process(changed, this::charge));
        assertEquals(60, coins);
        assertTrue(session.process(new VtuberStorePurchasePayload(first.productId(), 3L, 40, false), this::charge).success());
        assertEquals(20, coins);
    }

    @Test
    void reconnectStartsANewSessionAndLegacyOrdersRemainIndependent() {
        var request = new VtuberStorePurchasePayload("card:role_choice", 1L, 40, false);
        assertTrue(new VtuberStoreManager.PurchaseSession().process(request, this::charge).success());
        assertTrue(new VtuberStoreManager.PurchaseSession().process(request, this::charge).success());
        assertEquals(20, coins);
        coins = 100;
        var legacy = new VtuberStorePurchasePayload(request.productId());
        var session = new VtuberStoreManager.PurchaseSession();
        assertTrue(session.process(legacy, this::charge).success());
        assertTrue(session.process(legacy, this::charge).success());
        assertEquals(20, coins);
    }

    @Test
    void replyFailureAfterPaymentStillReplaysTheOriginalReceipt() {
        var session = new VtuberStoreManager.PurchaseSession();
        var order = new VtuberStorePurchasePayload("card:role_choice", 17L, 40, false);
        assertThrows(IllegalStateException.class, () -> session.dispatch(order, this::charge, (receipt, replay) -> {
            assertFalse(replay);
            assertTrue(receipt.success());
            throw new IllegalStateException("backpack sync interrupted");
        }));
        assertEquals(60, coins);
        var receipts = new java.util.ArrayList<VtuberStorePurchaseResultPayload>();
        session.dispatch(order, this::charge, (receipt, replay) -> {
            assertTrue(replay);
            receipts.add(receipt);
        });
        assertEquals(1, receipts.size());
        assertEquals(60, receipts.getFirst().balance());
        assertEquals(60, coins);
    }
}
