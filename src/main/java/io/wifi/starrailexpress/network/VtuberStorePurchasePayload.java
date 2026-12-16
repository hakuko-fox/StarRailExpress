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

public record VtuberStorePurchasePayload(String productId, long requestId, int quotedPrice,
        boolean repaysDebt) implements CustomPacketPayload {
    public static final Type<VtuberStorePurchasePayload> ID =
            new Type<>(ResourceLocation.fromNamespaceAndPath(SRE.MOD_ID, "vtuber_store_purchase"));
    public static final StreamCodec<FriendlyByteBuf, VtuberStorePurchasePayload> CODEC =
            CustomPacketPayload.codec(VtuberStorePurchasePayload::write, VtuberStorePurchasePayload::read);

    // 旧版目录没有报价协议标记，仍发送原始商品 ID，避免旧服务端读取多余字节。
    public VtuberStorePurchasePayload(String productId) {
        this(productId, 0L, -1, false);
    }

    public boolean matchesQuote(int price, boolean repaying) {
        return requestId == 0L || (requestId > 0L && quotedPrice == price && repaysDebt == repaying);
    }

    private static VtuberStorePurchasePayload read(FriendlyByteBuf buffer) {
        String id = buffer.readUtf(192);
        if (!buffer.isReadable()) return new VtuberStorePurchasePayload(id);
        return new VtuberStorePurchasePayload(id, buffer.readVarLong(), buffer.readVarInt(), buffer.readBoolean());
    }

    private void write(FriendlyByteBuf buffer) {
        buffer.writeUtf(productId, 192);
        if (requestId != 0) {
            buffer.writeVarLong(requestId);
            buffer.writeVarInt(quotedPrice);
            buffer.writeBoolean(repaysDebt);
        }
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return ID;
    }
}
