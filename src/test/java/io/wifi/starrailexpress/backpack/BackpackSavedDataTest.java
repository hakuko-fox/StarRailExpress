package io.wifi.starrailexpress.backpack;

import com.google.gson.Gson;
import io.wifi.starrailexpress.progression.ProgressionState.FactionCardType;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackpackSavedDataTest {
    @TempDir
    Path tempDir;

    @Test
    void localFallbackSurvivesSaveAndReload() {
        UUID playerUuid = UUID.randomUUID();
        BackpackSavedData original = new BackpackSavedData();
        original.put(playerUuid,
                "{\"vtuberCoins\":88,\"cards\":{\"KILLER\":2},\"migrated\":true}");

        CompoundTag tag = original.save(new CompoundTag(), null);
        BackpackSavedData reloaded = BackpackSavedData.load(tag, null);

        BackpackState state = new Gson().fromJson(reloaded.get(playerUuid), BackpackState.class).normalized();
        assertEquals(88, state.vtuberCoins);
        assertEquals(2, state.cards.get(FactionCardType.KILLER));
    }

    @Test
    void legacyPayloadHasNoPendingWriteOrInventedBaseline() {
        UUID player = UUID.randomUUID();
        String cached = "{\"vtuberCoins\":88}";
        CompoundTag legacy = new CompoundTag();
        CompoundTag players = new CompoundTag();
        players.putString(player.toString(), cached);
        legacy.put("Players", players);

        Path journal = tempDir.resolve("first-world");
        BackpackSavedData data = open(legacy, journal);
        assertEquals(cached, data.get(player));
        assertNull(data.replicaMetadata(player));
        assertTrue(data.pendingPlayers().isEmpty());
        assertEquals(data.acknowledgementKey(), open(legacy, journal).acknowledgementKey());
        BackpackSavedData otherWorld = open(new CompoundTag(), tempDir.resolve("other-world"));
        assertNotEquals(data.acknowledgementKey(), otherWorld.acknowledgementKey());
        assertTrue(data.acknowledgementKey().length() <= 64);
    }

    @Test
    void purchaseAndFrozenAttemptSurviveRestartBeforeWorldAutosave() {
        UUID buyer = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        BackpackSavedData data = open(new CompoundTag(), tempDir);
        data.putReplica(buyer, "{\"vtuberCoins\":10}", "before purchase", false);
        CompoundTag oldWorldSave = data.save(new CompoundTag(), null);
        data.putReplica(buyer, "{\"vtuberCoins\":2}", "purchase waiting to upload", true);
        assertEquals("{\"vtuberCoins\":2}", open(oldWorldSave, tempDir).get(buyer));
        data.putReplica(buyer, "{\"vtuberCoins\":2}", "attempt A", true);
        data.putReplica(other, "{\"roleChoiceCards\":3}", "attempt B", true);

        BackpackSavedData pending = open(oldWorldSave, tempDir);
        assertEquals(Set.of(buyer, other), pending.pendingPlayers());
        assertEquals("{\"vtuberCoins\":2}", pending.get(buyer));
        assertEquals("attempt A", pending.replicaMetadata(buyer));
        Set<UUID> previous = pending.pendingPlayers();
        pending.putReplica(buyer, "{\"vtuberCoins\":5}", "acknowledged A", false);

        BackpackSavedData acknowledged = open(oldWorldSave, tempDir);
        assertEquals(Set.of(buyer, other), previous);
        assertEquals(Set.of(other), acknowledged.pendingPlayers());
        assertEquals("{\"vtuberCoins\":5}", acknowledged.get(buyer));
        assertEquals("acknowledged A", acknowledged.replicaMetadata(buyer));
        assertEquals("attempt B", acknowledged.replicaMetadata(other));
    }

    @Test
    void localChangeKeepsTheLastKnownRemoteBaseline() {
        UUID player = UUID.randomUUID();
        BackpackSavedData data = open(new CompoundTag(), tempDir);
        data.putReplica(player, "{\"vtuberCoins\":12}", "version 3", false);
        data.put(player, "{\"vtuberCoins\":6}");
        BackpackSavedData reloaded = open(new CompoundTag(), tempDir);
        assertEquals(Set.of(player), reloaded.pendingPlayers());
        assertEquals("version 3", reloaded.replicaMetadata(player));
        assertEquals("{\"vtuberCoins\":6}", reloaded.get(player));
    }

    @Test
    void failedJournalWritePreservesStateAndPendingAttempt() throws IOException {
        UUID player = UUID.randomUUID();
        Path journal = tempDir.resolve("journal");
        BackpackSavedData data = open(new CompoundTag(), journal);
        data.putReplica(player, "{\"vtuberCoins\":2}", "attempt A", true);
        Path savedJournal = tempDir.resolve("journal-backup");
        Files.move(journal, savedJournal);
        Files.writeString(journal, "block writes");

        assertThrows(UncheckedIOException.class,
                () -> data.putReplica(player, "{\"vtuberCoins\":5}", "acknowledged A", false));
        assertEquals("{\"vtuberCoins\":2}", data.get(player));
        assertEquals("attempt A", data.replicaMetadata(player));
        assertEquals(Set.of(player), data.pendingPlayers());

        Files.delete(journal);
        Files.move(savedJournal, journal);
        BackpackSavedData reloaded = open(new CompoundTag(), journal);
        assertEquals("{\"vtuberCoins\":2}", reloaded.get(player));
        assertEquals("attempt A", reloaded.replicaMetadata(player));
        assertEquals(Set.of(player), reloaded.pendingPlayers());
    }

    @Test
    void unreadableJournalCannotBeReplacedUsingAnOlderWorldSave() throws IOException {
        UUID damaged = UUID.randomUUID();
        UUID healthy = UUID.randomUUID();
        BackpackSavedData data = open(new CompoundTag(), tempDir);
        data.putReplica(damaged, "{\"vtuberCoins\":20}", "baseline", true);
        data.putReplica(healthy, "{\"vtuberCoins\":10}", "another baseline", true);
        CompoundTag oldWorld = data.save(new CompoundTag(), null);
        Path damagedFile = tempDir.resolve(damaged + ".json");
        Files.writeString(damagedFile, "truncated");

        BackpackSavedData reopened = open(oldWorld, tempDir);
        assertTrue(reopened.isUnreadable(damaged));
        assertNull(reopened.get(damaged));
        assertEquals(Set.of(healthy), reopened.pendingPlayers());
        assertThrows(UncheckedIOException.class, () -> reopened.putReplica(damaged, "{}", "replacement", false));
        assertEquals("truncated", Files.readString(damagedFile));
    }

    @Test
    void invalidWorldIdBlocksSyncAndPreservesTheIdentityFile() throws IOException {
        UUID player = UUID.randomUUID();
        for (String invalidId : new String[]{"invalid-uuid", "0-0-0-0-1"}) {
            Path journal = Files.createDirectory(tempDir.resolve(invalidId));
            Path identity = Files.writeString(journal.resolve("world-id"), invalidId);
            assertJournalUnavailable(player, journal);
            assertEquals(invalidId, Files.readString(identity));
        }
    }

    @Test
    void regularFileAtJournalDirectoryBlocksSyncAndIsPreserved() throws IOException {
        Path journal = Files.writeString(tempDir.resolve("journal"), "original file");
        assertJournalUnavailable(UUID.randomUUID(), journal);
        assertEquals("original file", Files.readString(journal));
    }

    @Test
    void missingWorldIdBlocksSyncAndPreservesAnExistingPurchase() throws IOException {
        UUID player = UUID.randomUUID();
        BackpackSavedData data = open(new CompoundTag(), tempDir);
        data.putReplica(player, "{\"vtuberCoins\":2}", "purchase to sync", true);
        Path entry = tempDir.resolve(player + ".json");
        String previousEntry = Files.readString(entry);
        Path identity = tempDir.resolve("world-id");
        Files.delete(identity);

        assertJournalUnavailable(player, tempDir);
        assertTrue(Files.notExists(identity));
        assertEquals(previousEntry, Files.readString(entry));
    }

    private static void assertJournalUnavailable(UUID player, Path journal) {
        String oldBalance = "{\"vtuberCoins\":20}";
        BackpackSavedData original = new BackpackSavedData();
        original.put(player, oldBalance);
        CompoundTag worldSave = original.save(new CompoundTag(), null);
        BackpackSavedData data = open(worldSave, journal);

        assertTrue(data.isJournalUnavailable());
        assertTrue(data.isUnreadable(player));
        assertTrue(data.pendingPlayers().isEmpty());
        assertNull(data.get(player));
        assertThrows(UncheckedIOException.class, () -> data.put(player, "{}"));
        assertThrows(UncheckedIOException.class, () -> data.putReplica(player, "{}", "next", true));
        assertThrows(UncheckedIOException.class, data::acknowledgementKey);
        assertEquals(oldBalance, data.save(new CompoundTag(), null).getCompound("Players").getString(player.toString()));
    }

    private static BackpackSavedData open(CompoundTag worldSave, Path journal) {
        BackpackSavedData data = BackpackSavedData.load(worldSave, null);
        data.attach(journal);
        return data;
    }
}
