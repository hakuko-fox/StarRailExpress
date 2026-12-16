/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package io.wifi.starrailexpress.backpack;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 背包的世界存档，以及断线期间可独立落盘的逐玩家同步记录。 */
public final class BackpackSavedData extends SavedData {
    private static final Logger LOGGER = LoggerFactory.getLogger(BackpackSavedData.class);
    private static final Gson GSON = new Gson();
    private static final String DATA_NAME = "starrailexpress_backpacks";
    private Path directory;
    private UUID replicaId;
    private IOException journalOpenFailure;
    private final Map<UUID, String> payloads = new LinkedHashMap<>();
    private final Map<UUID, String> replicaMetadata = new LinkedHashMap<>();
    private final Set<UUID> pending = new LinkedHashSet<>();
    private final Set<UUID> unreadable = new LinkedHashSet<>();
    private final Map<UUID, Tag> damagedPayloads = new LinkedHashMap<>();

    public String acknowledgementKey() {
        return "backpack_ack_" + ensureReplicaId();
    }

    public String replicaMetadata(UUID playerUuid) {
        return isUnreadable(playerUuid) ? null : replicaMetadata.get(playerUuid);
    }

    public Set<UUID> pendingPlayers() {
        return isJournalUnavailable() || pending.isEmpty() ? Set.of() : Collections.unmodifiableSet(new LinkedHashSet<>(pending));
    }

    public boolean isUnreadable(UUID playerUuid) {
        return isJournalUnavailable() || unreadable.contains(playerUuid);
    }

    public boolean isJournalUnavailable() {
        return journalOpenFailure != null;
    }

    public static BackpackSavedData get(MinecraftServer server) {
        ServerLevel level = server.getLevel(Level.OVERWORLD);
        DimensionDataStorage storage = level.getDataStorage();
        BackpackSavedData data = storage.computeIfAbsent(
                new SavedData.Factory<>(BackpackSavedData::new, BackpackSavedData::load, null), DATA_NAME);
        if (data.directory == null) {
            data.attach(server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(DATA_NAME));
        }
        return data;
    }

    public String get(UUID playerUuid) {
        return isUnreadable(playerUuid) ? null : payloads.get(playerUuid);
    }

    public void put(UUID playerUuid, String json) {
        if (playerUuid == null || json == null || json.isBlank()) {
            return;
        }
        requireReadable(playerUuid);
        if (replicaMetadata.containsKey(playerUuid)) {
            // Changes made in local mode can be reconciled if database sync is re-enabled.
            if (!json.equals(payloads.get(playerUuid))) {
                putReplica(playerUuid, json, replicaMetadata.get(playerUuid), true);
            }
        } else if (!json.equals(payloads.put(playerUuid, json))) {
            setDirty();
        }
    }

    /** 将背包和同步基线一起持久化，成功后调用方才能确认购买或提交数据库。 */
    public void putReplica(UUID playerUuid, String stateJson, String metaJson, boolean needsSync) {
        if (playerUuid == null || stateJson == null || stateJson.isBlank() || metaJson == null || metaJson.isBlank()) {
            throw new IllegalArgumentException("A backpack replica requires a player, payload and metadata");
        }
        requireReadable(playerUuid);
        if (stateJson.equals(payloads.get(playerUuid)) && metaJson.equals(replicaMetadata.get(playerUuid))
                && needsSync == pending.contains(playerUuid)) {
            return;
        }
        UUID world = ensureReplicaId();
        writeAtomically(directory.resolve(playerUuid + ".json"),
                GSON.toJson(new JournalRecord(world, stateJson, metaJson, needsSync)));
        payloads.put(playerUuid, stateJson);
        replicaMetadata.put(playerUuid, metaJson);
        if (needsSync) {
            pending.add(playerUuid);
        } else {
            pending.remove(playerUuid);
        }
        setDirty();
    }

    private void requireReadable(UUID playerUuid) {
        if (isJournalUnavailable()) {
            throw new UncheckedIOException(journalOpenFailure);
        }
        if (unreadable.contains(playerUuid)) {
            throw new UncheckedIOException(new IOException("Cannot overwrite unreadable backpack journal for " + playerUuid));
        }
    }

    public static BackpackSavedData load(CompoundTag tag, HolderLookup.Provider provider) {
        BackpackSavedData data = new BackpackSavedData();
        CompoundTag players = tag.getCompound("Players");
        for (String key : players.getAllKeys()) {
            try {
                UUID id = UUID.fromString(key);
                String json = players.contains(key, Tag.TAG_BYTE_ARRAY)
                        ? new String(players.getByteArray(key), StandardCharsets.UTF_8) : players.getString(key);
                if (json.isBlank()) {
                    data.unreadable.add(id);
                    data.damagedPayloads.put(id, players.get(key).copy());
                    LOGGER.error("Empty backpack for {}; waiting for a valid journal or backup", id);
                } else {
                    data.payloads.put(id, json);
                }
            } catch (IllegalArgumentException ignored) {
                // Ignore invalid legacy/corrupt keys without discarding other players.
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        CompoundTag players = new CompoundTag();
        damagedPayloads.forEach((id, raw) -> players.put(id.toString(), raw.copy()));
        payloads.forEach((uuid, json) -> {
            String key = uuid.toString();
            if (fitsNbtString(json)) players.putString(key, json);
            else players.putByteArray(key, json.getBytes(StandardCharsets.UTF_8));
        });
        tag.put("Players", players);
        return tag;
    }

    /** NBT 字符串使用 writeUTF，长度是修订版 UTF-8 的字节数，超过上限会被存为空串。 */
    static boolean fitsNbtString(String text) {
        if (text.length() <= 65535 / 3) return true;
        if (text.length() > 65535) return false;
        int bytes = 0;
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            bytes += c >= 1 && c <= 127 ? 1 : c <= 2047 ? 2 : 3;
            if (bytes > 65535) return false;
        }
        return true;
    }

    /** 启动时用最近一次已落盘的交易覆盖可能较旧的世界自动存档。 */
    void attach(Path journalDirectory) {
        directory = journalDirectory;
        Map<UUID, String> legacyPayloads = new LinkedHashMap<>(payloads);
        try {
            if (!Files.notExists(journalDirectory)) {
                Path idFile = journalDirectory.resolve("world-id");
                if (!Files.notExists(idFile)) {
                    String id = Files.readString(idFile, StandardCharsets.UTF_8).trim();
                    replicaId = UUID.fromString(id);
                    if (!replicaId.toString().equalsIgnoreCase(id)) {
                        throw new IOException("Invalid backpack world-id: " + idFile);
                    }
                }
                try (DirectoryStream<Path> files = Files.newDirectoryStream(journalDirectory, "*.json")) {
                    for (Path file : files) {
                        if (replicaId == null) {
                            throw new IOException("Missing world-id for existing backpack journal: " + file);
                        }
                        readJournal(file);
                    }
                }
            }
        } catch (IOException | DirectoryIteratorException | IllegalArgumentException | SecurityException e) {
            payloads.clear();
            payloads.putAll(legacyPayloads);
            journalOpenFailure = new IOException("Could not open backpack journal " + directory, e);
            LOGGER.error("Backpack transactions are disabled for this world. Restore access to {} and restart the server.",
                    directory, e);
        }
    }

    private void readJournal(Path file) {
        String name = file.getFileName().toString();
        UUID player;
        try {
            player = UUID.fromString(name.substring(0, name.length() - ".json".length()));
        } catch (IllegalArgumentException e) {
            LOGGER.warn("Ignoring unexpected filename in backpack journal: {}", file);
            return;
        }
        try {
            JournalRecord record = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), JournalRecord.class);
            if (record == null || !replicaId.equals(record.world) || record.state == null || record.state.isBlank()
                    || record.metadata == null || record.metadata.isBlank()) {
                throw new IOException("Incomplete backpack journal or mismatched world ID");
            }
            payloads.put(player, record.state);
            if (damagedPayloads.remove(player) != null) {
                unreadable.remove(player);
                setDirty();
            }
            replicaMetadata.put(player, record.metadata);
            if (record.pending) {
                pending.add(player);
            }
        } catch (IOException | JsonParseException | SecurityException e) {
            unreadable.add(player);
            LOGGER.error("Could not read backpack journal {}; preserving the file for recovery", file, e);
        }
    }

    private UUID ensureReplicaId() {
        if (isJournalUnavailable()) {
            throw new UncheckedIOException(journalOpenFailure);
        }
        if (directory == null) {
            throw new IllegalStateException("Backpack journal directory has not been set");
        }
        if (replicaId == null) {
            UUID newId = UUID.randomUUID();
            try {
                Files.createDirectories(directory);
            } catch (IOException | SecurityException e) {
                throw new UncheckedIOException(new IOException("Could not create backpack journal " + directory, e));
            }
            writeAtomically(directory.resolve("world-id"), newId.toString());
            replicaId = newId;
        }
        return replicaId;
    }

    private static void writeAtomically(Path target, String value) {
        try {
            Path tmp = Files.createTempFile(target.getParent(), "backpack-", ".tmp");
            try {
                try (FileChannel channel = FileChannel.open(tmp, StandardOpenOption.WRITE)) {
                    ByteBuffer bytes = StandardCharsets.UTF_8.encode(value);
                    while (bytes.hasRemaining()) {
                        channel.write(bytes);
                    }
                    channel.force(true);
                }
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException | SecurityException e) {
            throw new UncheckedIOException(new IOException("Could not persist backpack journal " + target, e));
        }
    }

    private record JournalRecord(UUID world, String state, String metadata, boolean pending) {}
}
