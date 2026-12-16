/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package io.wifi.starrailexpress.vtuberstore;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import io.wifi.starrailexpress.SRE;
import io.wifi.starrailexpress.backpack.BackpackManager;
import io.wifi.starrailexpress.backpack.BackpackState.CardPurchase;
import io.wifi.starrailexpress.cca.SREGameRoundEndComponent;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.game.GameUtils;
import io.wifi.starrailexpress.network.VtuberStoreCatalogPayload;
import io.wifi.starrailexpress.network.VtuberStorePurchasePayload;
import io.wifi.starrailexpress.network.VtuberStorePurchaseResultPayload;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import io.wifi.starrailexpress.util.ItemSkinManager;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.Level;

import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;

public final class VtuberStoreManager {
    private static final Gson GSON = new GsonBuilder().create();
    private static final Map<ResourceKey<Level>, RewardRound> ACTIVE_ROUNDS = new HashMap<>();
    // 每个连接只保留最后一次确认。客户端串行购买，重发相同请求只重放回执。
    private static final Map<ServerGamePacketListenerImpl, PurchaseSession> PURCHASES = new HashMap<>();
    private static volatile VtuberStoreConfig config = new VtuberStoreConfig();

    private VtuberStoreManager() {
    }

    public static void registerEvents() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            config = VtuberStoreConfig.loadAndMergeDefaults();
            warnUnknownConfigProducts();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            ACTIVE_ROUNDS.clear();
            PURCHASES.clear();
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> PURCHASES.remove(handler));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> sendCatalog(handler.getPlayer()));
        ServerTickEvents.END_SERVER_TICK.register(VtuberStoreManager::processPendingRewards);
    }

    public static List<CatalogProduct> registeredProducts() {
        List<CatalogProduct> products = new ArrayList<>();
        for (VtuberStoreRegistry.SkinProduct skin : VtuberStoreRegistry.getInstance().getRegisteredSkins()) {
            products.add(CatalogProduct.skin(skin));
        }
        products.add(CatalogProduct.card("card:civilian", FactionCardType.CIVILIAN, 6));
        products.add(CatalogProduct.card("card:neutral", FactionCardType.NEUTRAL, 9));
        products.add(CatalogProduct.card("card:neutral_for_killer", FactionCardType.NEUTRAL_FOR_KILLER, 12));
        products.add(CatalogProduct.card("card:killer", FactionCardType.KILLER, 16));
        products.add(CatalogProduct.roleChoiceCard("card:role_choice", 40));
        return List.copyOf(products);
    }

    public static void sendCatalog(ServerPlayer player) {
        ServerPlayNetworking.send(player, new VtuberStoreCatalogPayload(GSON.toJson(snapshot())));
    }

    static final class PurchaseSession {
        private VtuberStorePurchaseResultPayload last;

        VtuberStorePurchaseResultPayload process(VtuberStorePurchasePayload request,
                Function<VtuberStorePurchasePayload, VtuberStorePurchaseResultPayload> purchase) {
            if (request.requestId() < 0) return null;
            if (request.requestId() == 0) return purchase.apply(request);
            if (last != null && request.requestId() <= last.requestId()) {
                return last.requestId() == request.requestId() && last.productId().equals(request.productId())
                        ? last : null;
            }
            last = purchase.apply(request);
            return last;
        }

        /** 必须先记录回执，再发送可能失败的网络通知。重发只补发数据和原回执。 */
        void dispatch(VtuberStorePurchasePayload request,
                Function<VtuberStorePurchasePayload, VtuberStorePurchaseResultPayload> purchase,
                BiConsumer<VtuberStorePurchaseResultPayload, Boolean> reply) {
            var previous = last;
            var result = process(request, purchase);
            if (result != null) reply.accept(result, result == previous);
        }
    }

    public static void handlePurchase(ServerPlayer player, VtuberStorePurchasePayload request) {
        if (player.hasDisconnected()) return;
        var session = PURCHASES.computeIfAbsent(player.connection, ignored -> new PurchaseSession());
        session.dispatch(request, order -> purchase(player, order), (result, replay) -> {
            try {
                if (result.success()) BackpackManager.resendBackpack(player);
                if ("message.sre.vtuber_store.offer_changed".equals(result.messageKey())) sendCatalog(player);
                ServerPlayNetworking.send(player, result);
                if (!replay) notifyPurchase(player, result);
            } catch (RuntimeException failure) {
                SRE.LOGGER.warn("商店订单 {} 的通知未完成，玩家 {}", request.requestId(), player.getUUID(), failure);
            }
        });
    }

    private static void notifyPurchase(ServerPlayer player, VtuberStorePurchaseResultPayload result) {
        if (!result.success()) {
            player.displayClientMessage(Component.translatable(result.messageKey()), true);
            return;
        }
        var product = findProduct(result.productId());
        var setting = config.setting(result.productId());
        if (product == null || setting == null) return;
        Component message = Component.translatable(result.messageKey(),
                Component.translatable(product.translationKey()), setting.price);
        player.sendSystemMessage(message);
        player.displayClientMessage(message, true);
    }

    private static VtuberStorePurchaseResultPayload purchase(ServerPlayer player, VtuberStorePurchasePayload request) {
        String productId = request.productId();
        if (SREGameWorldComponent.KEY.get(player.serverLevel()).isRunning()) {
            return fail(player, request, "message.sre.vtuber_store.game_running");
        }
        if (!BackpackManager.isLoaded(player.getUUID())) {
            return fail(player, request, "message.sre.vtuber_store.not_loaded");
        }
        CatalogProduct product = findProduct(productId);
        VtuberStoreConfig.ProductSetting setting = config.setting(productId);
        if (product == null || setting == null || !Boolean.TRUE.equals(setting.enabled)) {
            return fail(player, request, "message.sre.vtuber_store.unavailable");
        }
        CardPurchase card = switch (product.kind()) {
            case CARD -> BackpackManager.previewFactionCard(player, product.cardType());
            case ROLE_CHOICE_CARD -> BackpackManager.previewRoleChoiceCard(player);
            case SKIN -> null;
        };
        if (card != null && card.atLimit()) {
            return fail(player, request, "message.sre.vtuber_store.card_limit");
        }
        boolean repaysDebt = card != null && card.repaysDebt();
        if (!request.matchesQuote(setting.price, repaysDebt)) {
            return fail(player, request, "message.sre.vtuber_store.offer_changed");
        }
        if (product.kind() == CatalogProduct.Kind.SKIN) {
            if (!ItemSkinManager.getSkins(product.subtype()).containsKey(product.value())) {
                return fail(player, request, "message.sre.vtuber_store.unavailable");
            }
            if (ownsSkin(player, product.subtype(), product.value())) {
                return fail(player, request, "message.sre.vtuber_store.already_owned");
            }
        }
        boolean purchased;
        try {
            purchased = switch (product.kind()) {
                case SKIN -> BackpackManager.tryBuyStoreSkin(player, product.subtype(), product.value(), setting.price);
                case CARD -> BackpackManager.tryBuyFactionCard(player, product.cardType(), setting.price);
                case ROLE_CHOICE_CARD -> BackpackManager.tryBuyRoleChoiceCard(player, setting.price);
            };
        } catch (UncheckedIOException error) {
            SRE.LOGGER.error("Could not save VTuber Store purchase {} for player {}", productId, player.getUUID(), error);
            return fail(player, request, "message.sre.vtuber_store.not_saved");
        }
        if (!purchased) {
            return fail(player, request, "message.sre.vtuber_store.insufficient");
        }
        String messageKey = repaysDebt ? "message.sre.vtuber_store.repaid" : "message.sre.vtuber_store.purchased";
        int cardCount = switch (product.kind()) {
            case CARD -> BackpackManager.getCardCount(player, product.cardType());
            case ROLE_CHOICE_CARD -> BackpackManager.getRoleChoiceCards(player);
            case SKIN -> -1;
        };
        return new VtuberStorePurchaseResultPayload(true, productId, messageKey,
                BackpackManager.getVtuberCoins(player), cardCount, request.requestId());
    }

    public static boolean ownsSkin(ServerPlayer player, String skinType, String skinId) {
        return ItemSkinManager.isSkinUnlockedForItemType(player, skinType, skinId);
    }

    public static void beginRound(ServerLevel world, List<ServerPlayer> players) {
        var participants = new HashSet<UUID>();
        players.forEach(player -> participants.add(player.getUUID()));
        ACTIVE_ROUNDS.put(world.dimension(), new RewardRound(UUID.randomUUID(), Set.copyOf(participants)));
    }

    public static void rewardRound(ServerLevel world, SREGameRoundEndComponent roundEnd) {
        RewardRound round = ACTIVE_ROUNDS.remove(world.dimension());
        if (round == null || roundEnd.isVoided()) return;
        PendingVtuberRewards pending = PendingVtuberRewards.get(world.getServer());
        long endedAt = System.currentTimeMillis();
        Set<UUID> seen = new HashSet<>();
        for (var result : roundEnd.players) {
            UUID playerId = result.player.getId();
            if (!seen.add(playerId) || !round.canReward(playerId, roundEnd.getWinStatus())) continue;
            boolean winner = result.hasWin();
            boolean alive = !result.wasDead();
            int amount = config.rewards.amountForRound(winner, alive);
            boolean previousPending = pending.hasPending(playerId);
            pending.add(new PendingVtuberRewards.Reward(playerId, round.id(), amount, winner, alive, endedAt));
            ServerPlayer player = world.getServer().getPlayerList().getPlayer(playerId);
            if (!previousPending && player != null && BackpackManager.isLoaded(playerId)) {
                pending.deliverNext(playerId, net.minecraft.Util.getMillis(), reward -> deliverReward(player, reward, false));
            }
        }
    }

    record RewardRound(UUID id, Set<UUID> participants) {
        boolean canReward(UUID playerId, GameUtils.WinStatus status) {
            return status != GameUtils.WinStatus.NONE && participants.contains(playerId);
        }
    }

    private static void processPendingRewards(MinecraftServer server) {
        PendingVtuberRewards pending = PendingVtuberRewards.get(server);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID playerId = player.getUUID();
            if (!BackpackManager.isLoaded(playerId) || !pending.hasPending(playerId)) {
                continue;
            }
            pending.deliverNext(playerId, net.minecraft.Util.getMillis(), reward -> deliverReward(player, reward, true));
        }
    }

    private static boolean deliverReward(ServerPlayer player, PendingVtuberRewards.Reward reward, boolean queued) {
        if (BackpackManager.isQueuedVtuberRewardSaved(player.getUUID(), reward.roundId())) return true;
        long amount = BackpackManager.awardRoundReward(player, reward.roundId(), reward.baseAmount(),
                reward.winner(), queued, reward.endedAt());
        if (amount < 0) return false;
        notifyRoundReward(player, amount, reward.winner(), reward.alive());
        return true;
    }

    private static void notifyRoundReward(ServerPlayer player, long amount, boolean winner, boolean alive) {
        if (amount >= 0) {
            String messageKey = winner
                    ? (alive ? "message.sre.vtuber_store.round_reward.winner_alive"
                            : "message.sre.vtuber_store.round_reward.winner_dead")
                    : (alive ? "message.sre.vtuber_store.round_reward.loser_alive"
                            : "message.sre.vtuber_store.round_reward.loser_dead");
            Component message = Component.translatable(messageKey, amount);
            player.sendSystemMessage(message);
            player.displayClientMessage(message, true);
        }
    }

    private static CatalogSnapshot snapshot() {
        List<CatalogEntry> entries = new ArrayList<>();
        for (CatalogProduct product : registeredProducts()) {
            VtuberStoreConfig.ProductSetting setting = config.setting(product.id());
            if (setting == null) {
                continue;
            }
            entries.add(new CatalogEntry(product.id(), product.kind().name(), product.subtype(), product.value(),
                    product.translationKey(), product.rarity() == null ? "" : product.rarity().name(),
                    Boolean.TRUE.equals(setting.enabled), setting.price));
        }
        return new CatalogSnapshot(entries,
                new RewardSummary(config.rewards.winnerAlive, config.rewards.winnerDead,
                        config.rewards.loserAlive, config.rewards.loserDead), true);
    }

    private static CatalogProduct findProduct(String id) {
        if (id == null || id.length() > 192) {
            return null;
        }
        for (CatalogProduct product : registeredProducts()) {
            if (product.id().equals(id)) {
                return product;
            }
        }
        return null;
    }

    private static void warnUnknownConfigProducts() {
        Map<String, Boolean> known = new LinkedHashMap<>();
        registeredProducts().forEach(product -> known.put(product.id(), Boolean.TRUE));
        for (String id : config.products.keySet()) {
            if (!known.containsKey(id)) {
                SRE.LOGGER.warn("Ignoring unregistered Vtuber Store product {}", id);
            }
        }
    }

    private static VtuberStorePurchaseResultPayload fail(ServerPlayer player, VtuberStorePurchasePayload request,
            String translationKey) {
        return new VtuberStorePurchaseResultPayload(false, request.productId(), translationKey,
                BackpackManager.isLoaded(player.getUUID()) ? BackpackManager.getVtuberCoins(player) : 0, -1,
                request.requestId());
    }

    public record CatalogSnapshot(List<CatalogEntry> products, RewardSummary rewards, boolean quotedPurchases) {
    }

    public record RewardSummary(int winnerAlive, int winnerDead, int loserAlive, int loserDead) {
    }

    public record CatalogEntry(String id, String kind, String subtype, String value, String translationKey,
            String rarity, boolean enabled, int price) {
    }

}
