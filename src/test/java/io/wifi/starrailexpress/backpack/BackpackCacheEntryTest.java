package io.wifi.starrailexpress.backpack;

import com.google.gson.Gson;
import net.exmo.sre.sync.MysqlPlayerDataStore.SyncRecord;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static io.wifi.starrailexpress.progression.ProgressionState.FactionCardType.KILLER;
import static io.wifi.starrailexpress.progression.ProgressionState.FactionCardType.CUSTOM;
import static org.junit.jupiter.api.Assertions.*;

class BackpackCacheEntryTest {
    private static final String BACKPACK = "backpack";
    private static final Gson GSON = new Gson();

    @TempDir
    Path journal;
    private final UUID player = UUID.randomUUID();

    @Test
    void sameSkinAcrossTwoOfflineServersSurvivesRestartAndLostAcknowledgement() {
        String skin = "skin:knife:vtuber";
        var store = open(new CompoundTag());
        var entry = restore(store);
        entry.receive(store, player, Map.of(BACKPACK, record(backpack(100, 0), 1)));
        assertTrue(entry.state.buyStoreSkin(skin, 30));
        entry.changed(store, player);
        entry.prepareWrite(store, player);
        buyCard(entry, store, 8);

        var other = backpack(100, 0);
        assertTrue(other.buyStoreSkin(skin, 25));
        store = open(new CompoundTag());
        entry = restore(store);
        entry.receive(store, player, Map.of(BACKPACK, record(other, 2)));
        assertEquals(67, entry.state.vtuberCoins);
        assertEquals(1, entry.state.cards.get(KILLER));
        var submitted = entry.prepareWrite(store, player);
        String ack = store.acknowledgementKey();
        var remote = Map.of(BACKPACK, new SyncRecord(submitted.get(BACKPACK), 300L, 3, "server"),
                ack, new SyncRecord(submitted.get(ack), 300L, 1, "server"));
        store = open(new CompoundTag());
        entry = restore(store);
        entry.receive(store, player, remote);
        entry.receive(store, player, remote);
        assertEquals(67, entry.state.vtuberCoins);
        assertEquals(0, entry.state.vtuberCoinDebt);
        assertEquals(25, entry.state.skinPurchasePrices.get(skin));
        assertFalse(entry.dirty);
    }

    @Test
    void exactTargetSurvivesRestartAndDatabaseRefreshThenRefundsOnceWhileOffline() {
        BackpackSavedData store = open(new CompoundTag());
        BackpackCacheEntry entry = restore(store);
        BackpackState remote = backpack(20, 0);
        remote.cards.put(CUSTOM, 1);
        remote.markUsed(CUSTOM, 100L);
        entry.receive(store, player, Map.of(BACKPACK, record(remote, 1)));
        assertTrue(entry.state.reserveCustomRole("test:doctor", 1, 500L));
        entry.changed(store, player);

        store = open(new CompoundTag());
        entry = restore(store);
        assertEquals(0, entry.state.cards.get(CUSTOM));
        assertEquals("test:doctor", entry.state.pendingCustomRoleId);
        assertEquals(CUSTOM, entry.state.pendingFactionCard);
        remote.vtuberCoins += 12;
        entry.receive(store, player, Map.of(BACKPACK, record(remote, 2)));
        assertEquals(32, entry.state.vtuberCoins);
        assertEquals("test:doctor", entry.state.pendingCustomRoleId);
        assertEquals(500L, entry.state.lastUsedAt(CUSTOM));
        assertEquals(0, entry.state.cards.get(CUSTOM));

        var reserved = CardSettlement.Reservation.capture(entry.state);
        assertNotNull(reserved);
        assertEquals(CardSettlement.Result.FACTION_REFUNDED, reserved.settleIfCurrent(entry.state, null, -1));
        entry.changed(store, player);
        entry = restore(open(new CompoundTag()));
        assertEquals(CardSettlement.Result.NONE, reserved.settleIfCurrent(entry.state, null, -1));
        assertEquals(1, entry.state.cards.get(CUSTOM));
        assertEquals(100L, entry.state.lastUsedAt(CUSTOM));
        assertNull(CardSettlement.Reservation.capture(entry.state));
        assertTrue(entry.state.pendingCustomRoleId.isEmpty());
    }

    @Test
    void reconcilesTwoOfflinePurchasesAndAWebsiteGrantAfterLostCommitReplyAndRestart() {
        BackpackSavedData store = open(new CompoundTag());
        BackpackCacheEntry entry = restore(store);
        String acknowledgement = store.acknowledgementKey();
        entry.receive(store, player, Map.of(BACKPACK, record(backpack(40, 0), 7)));
        assertEquals(Map.of(BACKPACK, 7L, acknowledgement, 0L), entry.expectedRevisions);

        // The database is offline. The live inventory and journal reflect the first purchase immediately.
        buyCard(entry, store, 8);
        assertEquals(32, entry.state.vtuberCoins);
        assertEquals(1, entry.state.cards.get(KILLER));
        assertTrue(store.pendingPlayers().contains(player));

        store = open(new CompoundTag());
        entry = restore(store);
        assertTrue(entry.loaded);
        assertTrue(entry.dirty);
        assertEquals(32, entry.state.vtuberCoins);
        entry.receive(store, player, Map.of(BACKPACK, record(backpack(40, 0), 7)));
        Map<String, String> submitted = entry.prepareWrite(store, player);
        assertTrue(entry.dirty);
        String tokenJson = submitted.get(acknowledgement);
        assertNotNull(UUID.fromString(GSON.fromJson(tokenJson, String.class)));
        BackpackState committed = GSON.fromJson(submitted.get(BACKPACK), BackpackState.class);
        assertEquals(32, committed.vtuberCoins);
        assertEquals(1, committed.cards.get(KILLER));

        // MySQL committed both keys, but the reply was lost. Another purchase and a website grant follow.
        buyCard(entry, store, 6);
        committed.vtuberCoins += 10;
        Map<String, SyncRecord> afterGrant = Map.of(
                BACKPACK, record(committed, 9),
                acknowledgement, new SyncRecord(tokenJson, 800L, 1, "game"));

        store = open(new CompoundTag());
        entry = restore(store);
        assertTrue(entry.dirty);
        assertEquals(26, entry.state.vtuberCoins);
        entry.receive(store, player, afterGrant);
        entry.receive(store, player, afterGrant);
        assertEquals(36, entry.state.vtuberCoins);
        assertEquals(2, entry.state.cards.get(KILLER));
        assertEquals(Map.of(BACKPACK, 9L, acknowledgement, 1L), entry.expectedRevisions);

        Map<String, String> second = entry.prepareWrite(store, player);
        assertNotEquals(tokenJson, second.get(acknowledgement));
        entry.written(store, player);
        assertEquals(Map.of(BACKPACK, 10L, acknowledgement, 2L), entry.expectedRevisions);
        assertFalse(entry.dirty);
        assertFalse(store.pendingPlayers().contains(player));
        BackpackCacheEntry clean = restore(open(new CompoundTag()));
        assertTrue(clean.loaded);
        assertFalse(clean.dirty);
        assertEquals(36, clean.state.vtuberCoins);
        assertEquals(2, clean.state.cards.get(KILLER));
    }

    @Test
    void missingRemoteBackpackIsSeededFromLegacyWorldSave() {
        BackpackSavedData store = open(legacy(20, 2));
        BackpackCacheEntry entry = restore(store);

        entry.receive(store, player, Map.of());
        assertTrue(entry.loaded);
        assertTrue(entry.dirty);
        assertEquals(20, entry.state.vtuberCoins);
        assertEquals(2, entry.state.cards.get(KILLER));
        assertEquals(Map.of(BACKPACK, 0L, store.acknowledgementKey(), 0L), entry.expectedRevisions);
        BackpackState seed = GSON.fromJson(entry.prepareWrite(store, player).get(BACKPACK), BackpackState.class);
        assertEquals(20, seed.vtuberCoins);
        assertEquals(2, seed.cards.get(KILLER));
    }

    @Test
    void existingRemoteBackpackSupersedesLegacySnapshotAndPreservesNewLocalPurchase() {
        BackpackSavedData store = open(legacy(20, 2));
        BackpackCacheEntry entry = restore(store);
        assertTrue(entry.loaded);
        buyCard(entry, store, 5);

        entry.receive(store, player, Map.of(BACKPACK, record(backpack(33, 6), 4)));
        assertEquals(28, entry.state.vtuberCoins);
        assertEquals(7, entry.state.cards.get(KILLER));
        assertTrue(entry.dirty);
    }

    @Test
    void firstLoginCanKeepAPendingGrantWithoutReportingAnInventedBalance() {
        BackpackSavedData store = open(new CompoundTag());
        BackpackCacheEntry entry = restore(store);
        assertFalse(entry.loaded);
        entry.state.cards.merge(KILLER, 1, Integer::sum);
        entry.changed(store, player);

        store = open(new CompoundTag());
        entry = restore(store);
        assertFalse(entry.loaded);
        entry.receive(store, player, Map.of(BACKPACK, record(backpack(20, 4), 2)));
        assertTrue(entry.loaded);
        assertEquals(20, entry.state.vtuberCoins);
        assertEquals(5, entry.state.cards.get(KILLER));
        assertTrue(entry.dirty);
    }

    @Test
    void failedLocalPurchaseRestoresPreviouslyCommittedInventoryAndDirtyFlag() throws IOException {
        Path dir = journal.resolve("world");
        BackpackSavedData store = new BackpackSavedData();
        store.attach(dir);
        BackpackCacheEntry entry = restore(store);
        entry.receive(store, player, Map.of(BACKPACK, record(backpack(12, 1), 5)));
        Path original = journal.resolve("saved-world");
        Files.move(dir, original);
        Files.writeString(dir, "prevent journal writes");

        assertThrows(UncheckedIOException.class, () -> buyCard(entry, store, 5));
        assertFalse(entry.dirty);
        assertEquals(12, entry.state.vtuberCoins);
        assertEquals(1, entry.state.cards.get(KILLER));
        assertFalse(store.pendingPlayers().contains(player));
    }

    @Test
    void failedPayoutRollsBackItsReceiptAndStreakBeforeDurableRetry() throws IOException {
        var store = open(new CompoundTag());
        var entry = restore(store);
        var saved = backpack(20, 1);
        saved.vtuberWinStreak = 3;
        entry.receive(store, player, Map.of(BACKPACK, record(saved, 1)));
        UUID round = UUID.randomUUID();

        Path file = journal.resolve(player + ".json");
        Path backup = journal.resolve("before-reward");
        Files.move(file, backup);
        Files.createDirectory(file);
        Files.writeString(file.resolve("blocked"), "simulate an unavailable journal");
        assertEquals(8, entry.state.applyRoundReward(round, 6, true, false));
        assertThrows(UncheckedIOException.class, () -> entry.changed(store, player));
        assertEquals(20, entry.state.vtuberCoins);
        assertEquals(3, entry.state.vtuberWinStreak);
        assertFalse(entry.state.hasRoundReward(round));
        assertFalse(entry.dirty);

        Files.move(file, journal.resolve("unavailable"));
        Files.move(backup, file);
        assertEquals(8, entry.state.applyRoundReward(round, 6, true, true));
        entry.changed(store, player);
        var restart = restore(open(new CompoundTag()));
        assertEquals(-1, restart.state.applyRoundReward(round, 6, true, true));
        assertEquals(28, restart.state.vtuberCoins);
        assertEquals(4, restart.state.vtuberWinStreak);
        assertTrue(restart.state.hasRoundReward(round));
    }

    private void buyCard(BackpackCacheEntry entry, BackpackSavedData store, int price) {
        entry.state.vtuberCoins -= price;
        entry.state.cards.merge(KILLER, 1, Integer::sum);
        entry.changed(store, player);
    }

    private BackpackSavedData open(CompoundTag world) {
        BackpackSavedData store = BackpackSavedData.load(world, null);
        store.attach(journal);
        return store;
    }

    private BackpackCacheEntry restore(BackpackSavedData store) {
        BackpackCacheEntry entry = new BackpackCacheEntry();
        entry.restore(store, player);
        return entry;
    }

    private CompoundTag legacy(int coins, int cards) {
        CompoundTag players = new CompoundTag();
        players.putString(player.toString(), "{\"vtuberCoins\":" + coins + ",\"cards\":{\"KILLER\":" + cards + "}}");
        CompoundTag world = new CompoundTag();
        world.put("Players", players);
        return world;
    }

    private static SyncRecord record(BackpackState state, long revision) {
        return new SyncRecord(GSON.toJson(state), revision * 100, revision, "website");
    }

    private static BackpackState backpack(int coins, int cards) {
        BackpackState state = BackpackState.createDefault();
        state.vtuberCoins = coins;
        state.cards.put(KILLER, cards);
        return state;
    }

    @Test
    void twoLongOfflineHistoriesKeepTheOriginalWinOrderAfterJournalRestartAndLostReply() {
        var base = backpack(20, 0);
        base.vtuberWinStreak = 2;
        var expected = backpack(20, 0);
        expected.vtuberWinStreak = 2;
        var store = open(new CompoundTag());
        var local = restore(store);
        local.receive(store, player, Map.of(BACKPACK, record(base, 1)));
        var remote = backpack(20, 0);
        remote.vtuberWinStreak = 2;
        for (int i = 1; i <= 640; ++i) {
            var round = new UUID(0L, i);
            boolean won = i % 7 < 4;
            int coins = i % 13 + 1;
            expected.applyRoundReward(round, coins, won, false, 1000 + i);
            var branch = i % 2 == 0 ? local.state : remote;
            branch.applyRoundReward(round, coins, won, false, 1000 + i);
        }
        local.changed(store, player);
        remote.rewardHistory.compact();
        store = open(new CompoundTag());
        local = restore(store);
        local.receive(store, player, Map.of(BACKPACK, record(remote, 2)));
        assertEquals(expected.coinBalance(), local.state.coinBalance());
        assertEquals(expected.vtuberWinStreak, local.state.vtuberWinStreak);
        assertEquals(expected.vtuberLossStreak, local.state.vtuberLossStreak);
        var write = local.prepareWrite(store, player);
        String ack = store.acknowledgementKey();
        store = open(new CompoundTag());
        local = restore(store);
        local.receive(store, player, Map.of(BACKPACK, new SyncRecord(write.get(BACKPACK), 300L, 3, "server"),
                ack, new SyncRecord(write.get(ack), 300L, 1, "server")));
        assertFalse(local.dirty);
        assertEquals(-1, local.state.applyRoundReward(new UUID(0L, 2L), 3, true, true, 1002));
        assertEquals(expected.coinBalance(), local.state.coinBalance());
    }

    @Test
    void replacementClearsTheForceOnlyAfterSavingAndBeforeSendingAnyNotification() throws IOException {
        var store = open(new CompoundTag());
        var entry = restore(store);
        var wallet = backpack(15, 1);
        wallet.roleChoiceCards = 1;
        entry.receive(store, player, Map.of(BACKPACK, record(wallet, 1)));
        var forces = org.agmas.harpymodloader.modded_murder.PlayerRoleWeightManager.ForcePlayerTeam;
        try {
            assertTrue(FactionCardForcing.activate(player, entry.state, KILLER, 4, 190L,
                    () -> entry.changed(store, player)));
            var original = entry.state.pendingReservationId;
            var file = journal.resolve(player + ".json");
            var backup = journal.resolve("before-selection");
            Files.move(file, backup);
            Files.createDirectory(file);
            Files.writeString(file.resolve("blocked"), "prevent journal writes");

            assertTrue(entry.state.reserveRoleChoice("mod:chosen"));
            assertFalse(BackpackManager.persistSelection(player, true, () -> entry.changed(store, player)));
            assertEquals(original, entry.state.pendingReservationId);
            assertEquals(KILLER, entry.state.pendingFactionCard);
            assertEquals(1, entry.state.roleChoiceCards);
            assertEquals(190L, entry.state.lastUsedAt(KILLER));
            assertTrue(forces.containsKey(player));

            Files.move(file, journal.resolve("unavailable"));
            Files.move(backup, file);
            assertTrue(entry.state.reserveRoleChoice("mod:chosen"));
            assertTrue(BackpackManager.persistSelection(player, true, () -> {
                assertTrue(forces.containsKey(player));
                entry.changed(store, player);
            }));
            assertFalse(forces.containsKey(player));
            var saved = restore(open(new CompoundTag())).state;
            assertEquals("mod:chosen", saved.pendingRoleId);
            assertEquals(0, saved.roleChoiceCards);
            assertEquals(1, saved.cards.get(KILLER));
            assertEquals(0L, saved.lastUsedAt(KILLER));
        } finally {
            forces.remove(player);
            FactionCardForcing.unregister(player);
        }
    }
}
