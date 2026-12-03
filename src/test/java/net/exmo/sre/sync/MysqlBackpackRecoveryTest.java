package net.exmo.sre.sync;

import com.zaxxer.hikari.HikariDataSource;
import net.fabricmc.loader.api.FabricLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Isolated
class MysqlBackpackRecoveryTest {
    private static final String BACKPACK = "backpack";
    private static final String STORED_PAYLOAD = "{\"vtuberCoins\":15}";

    @Test
    void poolFailurePausesReadsAndWritesUntilBackpackCanBeLoadedAgain(@TempDir Path tempConfig)
            throws Exception {
        var loader = FabricLoader.getInstance();
        Field configDir = field(loader.getClass(), "configDir");
        Field dataSource = field(MysqlPlayerDataStore.class, "dataSource");
        Field backoff = field(MysqlPlayerDataStore.class, "fastFailUntil");
        var revisions = (Map<?, ?>) field(MysqlPlayerDataStore.class, "KNOWN_REVISIONS").get(null);
        var originalKeys = Set.copyOf(revisions.keySet());
        Object originalConfig = configDir.get(loader);
        Object originalSource = dataSource.get(null);
        long originalDeadline = backoff.getLong(null);
        UUID player = UUID.randomUUID();
        AtomicInteger connectionAttempts = new AtomicInteger();
        AtomicBoolean offline = new AtomicBoolean(true);
        var unavailable = new SQLTransientConnectionException("Pool acquisition timed out", "08S01",
                new SocketTimeoutException("Read timed out"));

        try (var database = new HikariDataSource() {
            @Override
            public Connection getConnection() throws SQLException {
                connectionAttempts.incrementAndGet();
                if (offline.get()) {
                    throw unavailable;
                }
                return connectionFor(player);
            }
        }) {
            configDir.set(loader, tempConfig);
            dataSource.set(null, database);
            backoff.setLong(null, 0L);

            long started = System.currentTimeMillis();
            assertSame(unavailable, failure(MysqlPlayerDataStore.loadBatchAsync(player, List.of(BACKPACK))));
            long deadline = backoff.getLong(null);
            assertTrue(deadline >= started + 15_000L && deadline <= System.currentTimeMillis() + 15_000L);
            assertTrue(MysqlPlayerDataStore.isConnectionBackoffActive());

            offline.set(false);
            assertInstanceOf(SQLException.class,
                    failure(MysqlPlayerDataStore.loadBatchAsync(player, List.of(BACKPACK))));
            assertInstanceOf(SQLException.class, failure(MysqlPlayerDataStore.saveBatchAsyncWithConflictResult(
                    player, Map.of(BACKPACK, "{\"vtuberCoins\":0}"), 200L, Map.of(BACKPACK, 6L))));
            assertEquals(1, connectionAttempts.get());

            // Advance past the recorded deadline without sleeping or bypassing the recovery read.
            backoff.setLong(null, System.currentTimeMillis() - 1L);
            var records = MysqlPlayerDataStore.loadBatchAsync(player, List.of(BACKPACK)).get(5, TimeUnit.SECONDS);
            var storedRecord = new MysqlPlayerDataStore.SyncRecord(STORED_PAYLOAD, 100L, 7L, "website");
            assertEquals(Map.of(BACKPACK, storedRecord), records);
            assertFalse(MysqlPlayerDataStore.isConnectionBackoffActive());
            assertEquals(2, connectionAttempts.get());
        } finally {
            dataSource.set(null, originalSource);
            backoff.setLong(null, originalDeadline);
            revisions.keySet().retainAll(originalKeys);
            configDir.set(loader, originalConfig);
        }
    }

    private static Throwable failure(CompletableFuture<?> future) {
        return assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS)).getCause();
    }

    private static Connection connectionFor(UUID player) {
        return proxy(Connection.class, (connection, method, args) -> switch (method.getName()) {
            case "close" -> null;
            case "prepareStatement" -> {
                assertTrue(((String) args[0]).startsWith("SELECT data_key, payload_json"));
                String[] parameters = new String[2];
                yield proxy(PreparedStatement.class, (statement, operation, values) -> switch (operation.getName()) {
                    case "close", "setQueryTimeout" -> null;
                    case "setString" -> {
                        parameters[(Integer) values[0] - 1] = (String) values[1];
                        yield null;
                    }
                    case "executeQuery" -> {
                        assertArrayEquals(new String[]{player.toString(), BACKPACK}, parameters);
                        yield backpackRow();
                    }
                    default -> throw new UnsupportedOperationException(operation.getName());
                });
            }
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private static ResultSet backpackRow() {
        var unread = new AtomicBoolean(true);
        Map<String, String> text = Map.of("data_key", BACKPACK, "payload_json", STORED_PAYLOAD, "updated_by", "website");
        Map<String, Long> numbers = Map.of("updated_at", 100L, "record_version", 7L);
        return proxy(ResultSet.class, (row, method, args) -> switch (method.getName()) {
            case "next" -> unread.getAndSet(false);
            case "getString" -> text.get(args[0]);
            case "getLong" -> numbers.get(args[0]);
            case "close" -> null;
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
