/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package io.wifi.starrailexpress.network;

import io.wifi.starrailexpress.SRE;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record VtuberStorePurchaseResultPayload(boolean success, String productId,
        String messageKey, int balance, int cardCount, long requestId) implements CustomPacketPayload {
    public static final Type<VtuberStorePurchaseResultPayload> ID =
            new Type<>(ResourceLocation.fromNamespaceAndPath(SRE.MOD_ID, "vtuber_store_purchase_result"));
    public static final StreamCodec<FriendlyByteBuf, VtuberStorePurchaseResultPayload> CODEC =
            CustomPacketPayload.codec(VtuberStorePurchaseResultPayload::write,
                    VtuberStorePurchaseResultPayload::new);

    public VtuberStorePurchaseResultPayload(boolean success, String productId, String messageKey,
            int balance, int cardCount) {
        this(success, productId, messageKey, balance, cardCount, 0L);
    }

    private VtuberStorePurchaseResultPayload(FriendlyByteBuf buffer) {
        this(buffer.readBoolean(), buffer.readUtf(192), buffer.readUtf(192),
                buffer.readVarInt(), buffer.readVarInt(), buffer.isReadable() ? buffer.readVarLong() : 0L);
    }

    private void write(FriendlyByteBuf buffer) {
        buffer.writeBoolean(success);
        buffer.writeUtf(productId, 192);
        buffer.writeUtf(messageKey, 192);
        buffer.writeVarInt(balance);
        buffer.writeVarInt(cardCount);
        if (requestId != 0) buffer.writeVarLong(requestId);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return ID;
    }
}
