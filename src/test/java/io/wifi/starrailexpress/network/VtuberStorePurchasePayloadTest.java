package io.wifi.starrailexpress.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VtuberStorePurchasePayloadTest {
    private static final String PRODUCT = "card:role_choice";
    private static final String MESSAGE = "message.sre.vtuber_store.repaid";

    @Test
    void oldClientsAndServersSeeTheOriginalPayloadsWithoutTrailingBytes() {
        var data = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var request = new VtuberStorePurchasePayload(PRODUCT);
            VtuberStorePurchasePayload.CODEC.encode(data, request);
            assertEquals(PRODUCT, data.readUtf(192));
            assertFalse(data.isReadable());
            data.readerIndex(0);
            assertEquals(request, VtuberStorePurchasePayload.CODEC.decode(data));
            assertTrue(request.matchesQuote(40, false));

            data.clear();
            var response = new VtuberStorePurchaseResultPayload(false, PRODUCT, MESSAGE, 100, -1);
            VtuberStorePurchaseResultPayload.CODEC.encode(data, response);
            assertFalse(data.readBoolean());
            assertEquals(PRODUCT, data.readUtf(192));
            assertEquals(MESSAGE, data.readUtf(192));
            assertEquals(100, data.readVarInt());
            assertEquals(-1, data.readVarInt());
            assertFalse(data.isReadable());
            data.readerIndex(0);
            assertEquals(response, VtuberStorePurchaseResultPayload.CODEC.decode(data));
        } finally {
            data.release();
        }
    }

    @Test
    void taggedRequestAndReceiptPreserveIdPriceAndCardDebt() {
        var data = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var request = new VtuberStorePurchasePayload(PRODUCT, Long.MAX_VALUE, 40, true);
            VtuberStorePurchasePayload.CODEC.encode(data, request);
            var received = VtuberStorePurchasePayload.CODEC.decode(data);
            assertEquals(request, received);
            assertFalse(data.isReadable());
            assertTrue(received.matchesQuote(40, true));
            assertFalse(received.matchesQuote(41, true));
            assertFalse(received.matchesQuote(40, false));

            data.clear();
            var response = new VtuberStorePurchaseResultPayload(true, PRODUCT, MESSAGE, 60, 0, received.requestId());
            VtuberStorePurchaseResultPayload.CODEC.encode(data, response);
            assertEquals(response, VtuberStorePurchaseResultPayload.CODEC.decode(data));
            assertFalse(data.isReadable());
        } finally {
            data.release();
        }
    }
}
