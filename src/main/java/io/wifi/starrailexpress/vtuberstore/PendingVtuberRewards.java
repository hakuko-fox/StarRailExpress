package io.wifi.starrailexpress.vtuberstore;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

final class PendingVtuberRewards extends SavedData {
    private static final Logger LOGGER = LoggerFactory.getLogger(PendingVtuberRewards.class);
    private static final long RETRY_DELAY_MS = 5_000L;
    private static final String DATA_NAME = "sre_pending_vtuber_rewards";
    private final Map<UUID, LinkedHashMap<UUID, Reward>> byPlayer = new LinkedHashMap<>();
    private final Map<UUID, Long> retryAfter = new LinkedHashMap<>();

    record Reward(UUID playerId, UUID roundId, int baseAmount, boolean winner, boolean alive, long endedAt) {
        Reward(UUID playerId, UUID roundId, int baseAmount, boolean winner, boolean alive) {
            this(playerId, roundId, baseAmount, winner, alive, System.currentTimeMillis());
        }
    }

    static PendingVtuberRewards get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new Factory<>(PendingVtuberRewards::new, PendingVtuberRewards::load, null), DATA_NAME);
    }

    static PendingVtuberRewards load(CompoundTag tag, HolderLookup.Provider registries) {
        PendingVtuberRewards data = new PendingVtuberRewards();
        for (Tag value : tag.getList("Rewards", Tag.TAG_COMPOUND)) {
            if (value instanceof CompoundTag reward && reward.hasUUID("Player") && reward.hasUUID("Round")) {
                data.add(new Reward(reward.getUUID("Player"), reward.getUUID("Round"),
                        Math.max(0, reward.getInt("Amount")), reward.getBoolean("Winner"), reward.getBoolean("Alive"),
                        reward.getLong("EndedAt")));
            }
        }
        data.setDirty(false);
        return data;
    }

    void add(Reward reward) {
        if (byPlayer.computeIfAbsent(reward.playerId(), ignored -> new LinkedHashMap<>())
                .putIfAbsent(reward.roundId(), reward) == null) {
            setDirty();
        }
    }

    boolean hasPending(UUID playerId) {
        return byPlayer.containsKey(playerId);
    }

    List<Reward> forPlayer(UUID playerId) {
        var rewards = byPlayer.get(playerId);
        return rewards == null ? List.of() : List.copyOf(rewards.values());
    }

    /** 只投递队首，防止故障期间后续胜负越过上一局，打乱连胜或连败。 */
    void deliverNext(UUID playerId, long now, Predicate<Reward> deliver) {
        var rewards = byPlayer.get(playerId);
        if (rewards == null || now < retryAfter.getOrDefault(playerId, Long.MIN_VALUE)) return;
        Reward reward = rewards.firstEntry().getValue();
        try {
            if (deliver.test(reward)) {
                acknowledge(reward);
                return;
            }
        } catch (RuntimeException failure) {
            LOGGER.error("VTuber reward for player {} round {} is pending. Will retry.", playerId, reward.roundId(), failure);
        }
        retryAfter.put(playerId, now + RETRY_DELAY_MS);
    }

    void acknowledge(Reward reward) {
        var rewards = byPlayer.get(reward.playerId());
        if (rewards != null && rewards.remove(reward.roundId()) != null) {
            retryAfter.remove(reward.playerId());
            if (rewards.isEmpty()) {
                byPlayer.remove(reward.playerId());
            }
            setDirty();
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag entries = new ListTag();
        for (var rewards : byPlayer.values()) {
            for (Reward reward : rewards.values()) {
                CompoundTag entry = new CompoundTag();
                entry.putUUID("Player", reward.playerId());
                entry.putUUID("Round", reward.roundId());
                entry.putInt("Amount", reward.baseAmount());
                entry.putBoolean("Winner", reward.winner());
                entry.putBoolean("Alive", reward.alive());
                entry.putLong("EndedAt", reward.endedAt());
                entries.add(entry);
            }
        }
        tag.put("Rewards", entries);
        return tag;
    }
}
