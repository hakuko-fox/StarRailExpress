/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package io.wifi.starrailexpress.client.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import io.wifi.starrailexpress.vtuberstore.VtuberStoreManager;
import io.wifi.starrailexpress.vtuberstore.VtuberStoreManager.CatalogEntry;

import java.util.List;

public final class ClientVtuberStoreCache {
    private static final Gson GSON = new GsonBuilder().create();
    private static final VtuberStoreManager.RewardSummary DEFAULT_REWARDS =
            new VtuberStoreManager.RewardSummary(6, 3, 2, 1);
    private static volatile List<VtuberStoreManager.CatalogEntry> products = List.of();
    private static volatile VtuberStoreManager.RewardSummary rewards = DEFAULT_REWARDS;
    private static boolean quotedPurchases;
    private static long nextRequestId;
    private static volatile PendingPurchase pending;
    private static final int TIMEOUT_TICKS = 200;
    private static long sentAt;
    private static int waitingTicks;

    public record PendingPurchase(CatalogEntry product, long requestId, boolean repaysDebt) {
    }

    private ClientVtuberStoreCache() {
    }

    public static synchronized void update(String json) {
        try {
            VtuberStoreManager.CatalogSnapshot snapshot = GSON.fromJson(json,
                    VtuberStoreManager.CatalogSnapshot.class);
            products = snapshot == null || snapshot.products() == null ? List.of() : List.copyOf(snapshot.products());
            rewards = snapshot == null || snapshot.rewards() == null ? DEFAULT_REWARDS : snapshot.rewards();
            quotedPurchases = snapshot != null && snapshot.quotedPurchases();
        } catch (RuntimeException ignored) {
            products = List.of();
            rewards = DEFAULT_REWARDS;
            quotedPurchases = false;
        }
    }

    public static List<VtuberStoreManager.CatalogEntry> products() {
        return products;
    }

    public static VtuberStoreManager.RewardSummary rewards() {
        return rewards;
    }

    public static PendingPurchase pendingPurchase() {
        return pending;
    }

    /** 关闭商店不会取消已经发出的购买。旧版服务端没有请求编号，也只允许同时等待一笔。 */
    public static synchronized PendingPurchase beginPurchase(CatalogEntry product, boolean repaysDebt) {
        if (pending != null || product == null || !product.enabled() || !products.contains(product)) return null;
        pending = new PendingPurchase(product, quotedPurchases ? ++nextRequestId : 0L, repaysDebt);
        startWait();
        return pending;
    }

    private static void startWait() {
        sentAt = net.minecraft.Util.getMillis();
        waitingTicks = 0;
    }

    public static synchronized void tickPurchase(PendingPurchase order) {
        if (order == pending && waitingTicks < TIMEOUT_TICKS) waitingTicks++;
    }

    public static synchronized boolean timedOut(PendingPurchase order) {
        return order != null && order == pending
                && (waitingTicks >= TIMEOUT_TICKS || net.minecraft.Util.getMillis() - sentAt >= TIMEOUT_TICKS * 50L);
    }

    /** 同一连接只重发原订单。无编号的旧版协议不能安全重试。 */
    public static synchronized boolean beginRetry(PendingPurchase order) {
        if (!timedOut(order) || order.requestId() <= 0) return false;
        startWait();
        return true;
    }

    public static synchronized PendingPurchase finishPurchase(String productId, long requestId) {
        PendingPurchase current = pending;
        if (current == null || current.requestId() != requestId || !current.product().id().equals(productId)) {
            return null;
        }
        pending = null;
        return current;
    }

    public static synchronized void clear() {
        pending = null;
        quotedPurchases = false;
        products = List.of();
        rewards = DEFAULT_REWARDS;
    }
}
