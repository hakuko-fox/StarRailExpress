package io.wifi.starrailexpress.backpack;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.exmo.sre.sync.MysqlPlayerDataStore.SyncRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.UUID;

/** One player's local backpack and its last confirmed database snapshot. Accessed on the server thread. */
class BackpackCacheEntry {
    private static final Gson GSON = new Gson();
    private static final Logger LOGGER = LoggerFactory.getLogger(BackpackCacheEntry.class);
    private static final String PART = "backpack";

    BackpackState state = BackpackState.createDefault();
    boolean loaded;
    boolean dirty;
    boolean blocked;
    long updatedAt;
    Map<String, Long> expectedRevisions;

    private BackpackReplica replica = new BackpackReplica(state);
    private boolean seedMissingRemote;

    void restore(BackpackSavedData store, UUID playerId) {
        expectedRevisions = null;
        if (store.isUnreadable(playerId)) {
            blocked = true;
            loaded = false;
            return;
        }
        String payload = store.get(playerId);
        String metadata = store.replicaMetadata(playerId);
        if (payload == null && metadata == null) return;
        try {
            BackpackState cached = decodeState(payload);
            if (metadata == null) {
                // Old world saves have a usable balance but no record of a pending database write.
                replica = new BackpackReplica(cached);
                loaded = true;
                seedMissingRemote = true;
            } else {
                Metadata saved = GSON.fromJson(metadata, Metadata.class);
                if (saved == null || saved.format != 1 || saved.replica == null || !saved.replica.isValid()
                        || saved.loaded == null || saved.seedMissingRemote == null
                        || (!saved.loaded && (saved.seedMissingRemote || saved.replica.hasAttempt()))) {
                    throw new IllegalArgumentException("Invalid backpack replica metadata");
                }
                replica = saved.replica;
                loaded = saved.loaded;
                seedMissingRemote = saved.seedMissingRemote;
            }
            state = cached;
            updatedAt = cached.version;
            dirty = replica.hasAttempt() || replica.hasChanges(cached);
        } catch (RuntimeException failure) {
            blocked = true;
            loaded = false;
            LOGGER.error("Could not restore backpack for {}; preserving its journal", playerId, failure);
        }
    }

    void receive(BackpackSavedData store, UUID playerId, Map<String, SyncRecord> records) {
        requireUsableJournal();
        expectedRevisions = null;
        String ackKey = store.acknowledgementKey();
        SyncRecord remote = records.get(PART);
        SyncRecord ack = records.get(ackKey);
        BackpackState remoteState = remote == null ? BackpackState.createDefault() : decodeState(remote.payload());
        if (remote != null) remoteState.version = Math.max(remoteState.version, remote.updatedAt());
        // For a legacy world with no database row, seed its entire inventory once.
        BackpackReplica next = remote == null && seedMissingRemote
                ? new BackpackReplica(BackpackState.createDefault()) : copyReplica();
        BackpackState merged = next.receive(remoteState, ack == null ? null : decodeToken(ack.payload()), state);
        boolean pending = next.hasChanges(merged);
        persist(store, playerId, merged, next, true, false, pending);
        replica = next;
        state = merged;
        updatedAt = merged.version;
        dirty = pending;
        loaded = true;
        seedMissingRemote = false;
        expectedRevisions = Map.of(PART, remote == null ? 0L : remote.recordVersion(),
                ackKey, ack == null ? 0L : ack.recordVersion());
    }

    void changed(BackpackSavedData store, UUID playerId) {
        String previous = store.get(playerId);
        try {
            requireUsableJournal();
            state.normalized();
            state.version = Math.max(System.currentTimeMillis(), Math.addExact(updatedAt, 1));
            boolean pending = replica.hasAttempt() || replica.hasChanges(state);
            persist(store, playerId, state, replica, loaded, seedMissingRemote, pending);
            updatedAt = state.version;
            dirty = pending;
        } catch (RuntimeException failure) {
            // The caller already mutated state. Restore the last durable wallet before returning the failure.
            state = previous == null || blocked ? BackpackState.createDefault() : decodeState(previous);
            throw failure;
        }
    }

    Map<String, String> prepareWrite(BackpackSavedData store, UUID playerId) {
        requireUsableJournal();
        if (!loaded || !dirty || expectedRevisions == null) {
            throw new IllegalStateException("Backpack write requires changes and a known remote revision");
        }
        String ackKey = store.acknowledgementKey();
        BackpackReplica next = copyReplica();
        BackpackReplica.Attempt attempt = next.beginAttempt(state);
        persist(store, playerId, state, next, true, false, true);
        replica = next;
        BackpackState outgoing = attempt.sent();
        outgoing.rewardHistory.compact();
        return Map.of(PART, GSON.toJson(outgoing), ackKey, GSON.toJson(attempt.token()));
    }

    void written(BackpackSavedData store, UUID playerId) {
        requireUsableJournal();
        if (expectedRevisions == null || !replica.hasAttempt()) {
            throw new IllegalStateException("No backpack write is awaiting acknowledgement");
        }
        String ackKey = store.acknowledgementKey();
        Map<String, Long> committed = Map.of(PART, Math.addExact(expectedRevisions.get(PART), 1),
                ackKey, Math.addExact(expectedRevisions.get(ackKey), 1));
        // If recording the acknowledgement fails, retain the frozen attempt and read its token before retrying.
        expectedRevisions = null;
        BackpackReplica next = copyReplica();
        next.acknowledge();
        boolean pending = next.hasChanges(state);
        persist(store, playerId, state, next, true, false, pending);
        replica = next;
        dirty = pending;
        expectedRevisions = committed;
    }

    private void requireUsableJournal() {
        if (blocked) throw new IllegalStateException("The player's backpack journal is unreadable");
    }

    private BackpackReplica copyReplica() {
        return GSON.fromJson(GSON.toJson(replica), BackpackReplica.class);
    }

    private static BackpackState decodeState(String json) {
        BackpackState value = GSON.fromJson(json, BackpackState.class);
        if (value == null) throw new IllegalArgumentException("Missing backpack payload");
        return value.normalized();
    }

    private static String decodeToken(String json) {
        JsonElement value = JsonParser.parseString(json);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Invalid backpack acknowledgement");
        }
        String token = value.getAsString();
        if (!UUID.fromString(token).toString().equals(token)) {
            throw new IllegalArgumentException("Invalid backpack acknowledgement token");
        }
        return token;
    }

    private static void persist(BackpackSavedData store, UUID playerId, BackpackState value,
            BackpackReplica next, boolean usable, boolean seed, boolean pending) {
        store.putReplica(playerId, GSON.toJson(value), GSON.toJson(new Metadata(1, next, usable, seed)), pending);
    }

    private record Metadata(int format, BackpackReplica replica, Boolean loaded, Boolean seedMissingRemote) {}
}
