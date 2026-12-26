package io.wifi.starrailexpress.backpack;

import com.google.gson.Gson;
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

/** 固定本局最终派角。背包日志无法写入时，下一次重试仍以该结果结算。 */
final class PendingCardSettlements extends SavedData {
    private static final Logger LOGGER = LoggerFactory.getLogger(PendingCardSettlements.class);
    private static final Gson GSON = new Gson();
    private final Map<UUID, Decision> decisions = new LinkedHashMap<>();
    private long nextRetry;

    private record Decision(CardSettlement.Reservation reservation, String actualRole, int actualType, long assignedAt) {}

    static PendingCardSettlements get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new Factory<>(PendingCardSettlements::new, PendingCardSettlements::load, null),
                "sre_pending_card_settlements");
    }

    void add(UUID id, CardSettlement.Reservation reservation, String actualRole, int actualType) {
        add(id, reservation, actualRole, actualType, System.currentTimeMillis());
    }

    void add(UUID id, CardSettlement.Reservation reservation, String actualRole, int actualType, long assignedAt) {
        if (decisions.putIfAbsent(id, new Decision(reservation, actualRole, actualType, assignedAt)) == null) setDirty();
    }

    List<UUID> players() {
        return List.copyOf(decisions.keySet());
    }

    boolean due(long now) {
        if (decisions.isEmpty() || now < nextRetry) return false;
        nextRetry = now + 5000L;
        return true;
    }

    CardSettlement.Reservation reservation(UUID id) {
        var decision = decisions.get(id);
        return decision == null ? null : decision.reservation;
    }

    CardSettlement.Result settle(UUID id, BackpackState state, Runnable persist) {
        Decision decision = decisions.get(id);
        if (decision == null) return CardSettlement.Result.NONE;
        var original = BackpackState.createDefault();
        original.copyFrom(state);
        try {
            // 断线或重启后重试时，职业冷却仍从原派角时间开始。
            var result = decision.reservation.settleIfCurrent(state, decision.actualRole, decision.actualType,
                    decision.assignedAt);
            if (result != CardSettlement.Result.NONE) persist.run();
            decisions.remove(id);
            setDirty();
            return result;
        } catch (RuntimeException failure) {
            state.copyFrom(original);
            LOGGER.error("玩家 {} 的卡片结算未写入，将按原派角重试", id, failure);
            return CardSettlement.Result.NONE;
        }
    }

    static PendingCardSettlements load(CompoundTag tag, HolderLookup.Provider registries) {
        PendingCardSettlements pending = new PendingCardSettlements();
        for (Tag item : tag.getList("Decisions", Tag.TAG_COMPOUND)) {
            if (!(item instanceof CompoundTag row) || !row.hasUUID("Player")) continue;
            try {
                Decision decision = GSON.fromJson(row.getString("Result"), Decision.class);
                if (decision != null && decision.reservation != null) {
                    pending.decisions.put(row.getUUID("Player"), decision);
                }
            } catch (com.google.gson.JsonParseException error) {
                LOGGER.error("无法读取玩家 {} 的待结算卡片", row.getUUID("Player"), error);
            }
        }
        return pending;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag entries = new ListTag();
        decisions.forEach((id, decision) -> {
            CompoundTag row = new CompoundTag();
            row.putUUID("Player", id);
            row.putString("Result", GSON.toJson(decision));
            entries.add(row);
        });
        tag.put("Decisions", entries);
        return tag;
    }
}
