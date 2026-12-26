package io.wifi.starrailexpress.backpack;

import com.google.gson.JsonParser;
import io.wifi.starrailexpress.client.data.ClientPlayerDataCache;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BackpackConnectionRecoveryTest {
    @Test
    void sendsRealZeroBalanceOnlyAfterTheFirstLoadCompletes() {
        BackpackState empty = BackpackState.createDefault();
        assertNull(BackpackManager.snapshotIfLoaded(empty, 0, false));

        String snapshot = BackpackManager.snapshotIfLoaded(empty, 0, true);
        assertNotNull(snapshot);
        assertEquals(0, JsonParser.parseString(snapshot).getAsJsonObject().get("vtuberCoins").getAsInt());
    }

    @Test
    void simultaneousColdJoinsUseIdleReadersWithoutFloodingTheDatabase() {
        var waiting = new java.util.LinkedHashSet<Integer>();
        for (int i = 0; i < 40; ++i) waiting.add(i);
        var launched = new java.util.ArrayList<Integer>();
        BackpackManager.dispatchInitialReads(waiting, 2, launched::add);
        assertEquals(0, launched.size());
        BackpackManager.dispatchInitialReads(waiting, 1, launched::add);
        assertEquals(java.util.List.of(0), launched);
        for (int tick = 0; tick < 20; ++tick) {
            int before = launched.size();
            BackpackManager.dispatchInitialReads(waiting, 0, launched::add);
            assertTrue(launched.size() - before <= 2);
        }
        assertEquals(java.util.stream.IntStream.range(0, 40).boxed().toList(), launched);
        assertTrue(waiting.isEmpty());
    }

    @Test
    void cooldownUsesServerWindowAndMonotonicTimeEvenWhenTheClientClockIsYearsAhead() {
        var state = BackpackState.createDefault();
        var type = io.wifi.starrailexpress.progression.ProgressionState.FactionCardType.CIVILIAN;
        var id = java.util.UUID.randomUUID();
        long used = 1_000_000L;
        state.markUsed(type, used);
        state.markCustomCardRoleUsed("test:doctor", used);
        var json = BackpackManager.snapshotIfLoaded(state, 7L, true, used + 40 * 60_000L, 45 * 60_000L, 50);
        assertNull(state.customCardCooldownMinutes);
        try {
            ClientPlayerDataCache.update(id, BackpackManager.PART, json, 7L);
            var view = ClientPlayerDataCache.backpackIfLoaded(id);
            assertNotNull(view);
            var clock = view.cooldownClock;
            assertNotNull(clock);
            assertTrue(FactionCardCooldown.remainingMs(view, type) > 0);
            assertEquals(50, view.customCardCooldownMinutes);
            assertTrue(FactionCardCooldown.remainingCustomRoleMs(view, "test:doctor") > 300_000L);
            assertEquals(300_000L, clock.remaining(used, clock.receivedAt()));
            assertEquals(1L, clock.remaining(used, clock.receivedAt() + 299_999L));
            assertEquals(0L, clock.remaining(used, clock.receivedAt() + 300_000L));
            assertEquals(0L, clock.remaining(0L, clock.receivedAt()));
            view.markUsed(type, used + 123L);
            var next = ClientPlayerDataCache.backpackIfLoaded(id);
            assertEquals(clock, next.cooldownClock);
            assertEquals(used, next.lastUsedAt(type));
            state.customCardCooldownMinutes = 0;
            var refreshed = BackpackManager.snapshotIfLoaded(state, 7L, true, used + 40 * 60_000L, 0L);
            ClientPlayerDataCache.update(id, BackpackManager.PART, refreshed, 7L);
            assertFalse(FactionCardCooldown.isOnCooldown(ClientPlayerDataCache.backpackIfLoaded(id), type));
            assertEquals(0L, FactionCardCooldown.remainingCustomRoleMs(
                    ClientPlayerDataCache.backpackIfLoaded(id), "test:doctor"));
            assertFalse(new com.google.gson.Gson().toJson(view).contains("cooldownClock"));
        } finally {
            ClientPlayerDataCache.clear();
        }
    }
}
