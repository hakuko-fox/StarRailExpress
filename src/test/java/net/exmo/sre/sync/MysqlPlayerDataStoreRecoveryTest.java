package net.exmo.sre.sync;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import net.fabricmc.loader.api.FabricLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLTransientConnectionException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class MysqlPlayerDataStoreRecoveryTest {
    private static final String ACK = "backpack_ack_test";
    private static final String BACKPACK = "backpack";
    private final UUID player = UUID.randomUUID();
    private final Map<String, String> writes = new LinkedHashMap<>();
    private final Map<String, Row> committed = new HashMap<>();
    @TempDir Path config;
    private Field configDir;
    private Object oldDir;
    private Object oldSource;
    private long oldBackoff;
    private Map<Object, Long> oldRevisions;
    private HikariDataSource pool;
    private boolean loseCommitReply;
    private int rollbacks;
    private int commits;

    @BeforeEach
    void installPool() throws Exception {
        configDir = field(FabricLoader.getInstance().getClass(), "configDir");
        oldDir = configDir.get(FabricLoader.getInstance());
        configDir.set(FabricLoader.getInstance(), config);
        oldSource = field(MysqlPlayerDataStore.class, "dataSource").get(null);
        oldBackoff = field(MysqlPlayerDataStore.class, "fastFailUntil").getLong(null);
        oldRevisions = new HashMap<>(knownRevisions());
        expireBackoff();
        pool = new HikariDataSource() {
            @Override public Connection getConnection() {
                return newTransaction();
            }
        };
        field(MysqlPlayerDataStore.class, "dataSource").set(null, pool);
        committed.put(BACKPACK, new Row("{\"vtuberCoins\":15}", 7L));
        writes.put(ACK, "\"token\"");
        writes.put(BACKPACK, "{\"vtuberCoins\":7}");
    }

    @AfterEach
    void restorePool() throws Exception {
        field(MysqlPlayerDataStore.class, "dataSource").set(null, oldSource);
        field(MysqlPlayerDataStore.class, "fastFailUntil").setLong(null, oldBackoff);
        knownRevisions().clear();
        knownRevisions().putAll(oldRevisions);
        configDir.set(FabricLoader.getInstance(), oldDir);
        pool.close();
    }

    @Test
    void conflictOnSecondKeyRollsBackAcknowledgement() {
        // These Connector/J settings preserve the insert / update / no-op counts in the fixture.
        var properties = MysqlPlayerDataStore.createPoolConfig().getDataSourceProperties();
        assertEquals("true", properties.getProperty("useAffectedRows"));
        assertEquals("false", properties.getProperty("compensateOnDuplicateKeyUpdateCounts"));
        assertFalse(write(6L));
        assertEquals(new Row("{\"vtuberCoins\":15}", 7L), committed.get(BACKPACK));
        assertFalse(committed.containsKey(ACK));
        assertEquals(1, rollbacks);
        assertEquals(0, commits);
    }

    @Test
    void previouslyReadButDeletedRowCannotBeRecreatedByStaleWrite() {
        committed.remove(BACKPACK);
        assertFalse(write(7L));
        assertTrue(committed.isEmpty());
        assertEquals(1, rollbacks);
        assertEquals(0, commits);
    }

    @Test
    void commitReplyLossKeepsBothChangesAndReturnsAnException() throws Exception {
        loseCommitReply = true;
        CompletionException failure = assertThrows(CompletionException.class, () -> write(7L));
        assertTrue(MysqlPlayerDataStore.isConnectionFailure(failure));
        assertTrue(MysqlPlayerDataStore.isConnectionBackoffActive());
        assertEquals(1, commits);
        assertEquals(new Row(writes.get(ACK), 1L), committed.get(ACK));
        assertEquals(new Row(writes.get(BACKPACK), 8L), committed.get(BACKPACK));

        CompletionException paused = assertThrows(CompletionException.class, () ->
                MysqlPlayerDataStore.saveBatchAsyncWithConflictResult(player, writes, 100L).join());
        assertTrue(MysqlPlayerDataStore.isConnectionFailure(paused));
        expireBackoff();
        loseCommitReply = false;
        assertFalse(write(7L));
        assertEquals(1, commits);
        assertEquals(8L, committed.get(BACKPACK).revision());
    }

    private boolean write(long expectedBackpack) {
        return MysqlPlayerDataStore.saveBatchAsyncWithConflictResult(player, writes, 100L,
                Map.of(ACK, 0L, BACKPACK, expectedBackpack)).join();
    }

    @Test
    void shutdownDiscardsAPoolWhoseSchemaCheckIsStillInFlight() throws Exception {
        CountDownLatch checkingSchema = new CountDownLatch(1);
        CountDownLatch finishSchema = new CountDownLatch(1);
        CountDownLatch schemaReady = new CountDownLatch(1);
        CountDownLatch physicalClosed = new CountDownLatch(1);
        PreparedStatement schema = proxy(PreparedStatement.class, (o, method, args) -> switch (method.getName()) {
            case "execute" -> {
                checkingSchema.countDown();
                assertTrue(finishSchema.await(10, TimeUnit.SECONDS));
                yield false;
            }
            case "executeUpdate" -> {
                if (((String) args[0]).contains("SET created_at")) schemaReady.countDown();
                yield 0;
            }
            case "executeQuery" -> proxy(ResultSet.class, (row, operation, values) ->
                    operation.getName().equals("next") ? Boolean.TRUE : null);
            case "setQueryTimeout", "setString", "close" -> null;
            default -> throw new AssertionError(method.toString());
        });
        HikariConfig settings = new HikariConfig();
        settings.setMaximumPoolSize(1);
        settings.setMinimumIdle(0);
        settings.setInitializationFailTimeout(-1);
        settings.setDataSource(new HikariDataSource() {
            @Override public Connection getConnection() {
                return proxy(Connection.class, (o, method, args) -> switch (method.getName()) {
                    case "createStatement", "prepareStatement" -> schema;
                    case "isReadOnly", "isClosed" -> false;
                    case "isValid", "getAutoCommit" -> true;
                    case "getNetworkTimeout" -> 0;
                    case "getTransactionIsolation" -> Connection.TRANSACTION_READ_COMMITTED;
                    case "setNetworkTimeout", "clearWarnings" -> null;
                    case "close" -> { physicalClosed.countDown(); yield null; }
                    case "toString" -> "backpack schema test";
                    default -> throw new AssertionError(method.toString());
                });
            }
        });
        Field target = field(MysqlPlayerDataStore.class, "reconnectTarget");
        Field opening = field(MysqlPlayerDataStore.class, "openingPool");
        Object oldTarget = target.get(null);
        boolean oldOpening = opening.getBoolean(null);
        var constructor = target.getType().getDeclaredConstructor(HikariConfig.class, String.class);
        constructor.setAccessible(true);
        field(MysqlPlayerDataStore.class, "dataSource").set(null, null);
        opening.setBoolean(null, false);
        target.set(null, constructor.newInstance(settings, "backpack_test"));
        try {
            MysqlPlayerDataStore.tryReconnect();
            assertTrue(checkingSchema.await(5, TimeUnit.SECONDS));
            MysqlPlayerDataStore.shutdown();
            finishSchema.countDown();
            assertTrue(schemaReady.await(5, TimeUnit.SECONDS));
            assertTrue(physicalClosed.await(5, TimeUnit.SECONDS));
            assertFalse(MysqlPlayerDataStore.isAvailable());
            assertNull(target.get(null));
        } finally {
            finishSchema.countDown();
            target.set(null, oldTarget);
            opening.setBoolean(null, oldOpening);
        }
    }

    private record Row(String payload, long revision) {}

    private Connection newTransaction() {
        Map<String, Row> changes = new HashMap<>(committed);
        return proxy(Connection.class, (object, method, args) -> switch (method.getName()) {
            case "prepareStatement" -> statement((String) args[0], changes);
            case "setAutoCommit" -> { assertEquals(false, args[0]); yield null; }
            case "commit" -> {
                committed.clear();
                committed.putAll(changes);
                commits++;
                if (loseCommitReply) throw new SQLTransientConnectionException("lost commit reply", "08S01");
                yield null;
            }
            case "rollback" -> { rollbacks++; changes.clear(); changes.putAll(committed); yield null; }
            case "close" -> null;
            default -> throw new AssertionError(method.toString());
        });
    }

    private PreparedStatement statement(String sql, Map<String, Row> changes) {
        Map<Integer, Object> params = new HashMap<>();
        return proxy(PreparedStatement.class, (o, method, args) -> switch (method.getName()) {
            case "setString", "setLong" -> { params.put((int) args[0], args[1]); yield null; }
            case "executeUpdate" -> {
                String key = (String) params.get(2);
                long expected = (long) params.get(7);
                Row previous = changes.get(key);
                if (previous != null && previous.revision() != expected) yield 0;
                long revision = previous == null ? 1 : previous.revision() + 1;
                changes.put(key, new Row((String) params.get(3), revision));
                yield previous == null ? 1 : 2;
            }
            case "executeQuery" -> {
                List<String> keys = params.entrySet().stream().filter(p -> p.getKey() >= 2)
                        .map(p -> (String) p.getValue()).filter(changes::containsKey).toList();
                assertTrue(sql.startsWith("SELECT"));
                int[] index = {-1};
                yield proxy(ResultSet.class, (r, m, a) -> switch (m.getName()) {
                    case "next" -> ++index[0] < keys.size();
                    case "getString" -> keys.get(index[0]);
                    case "getLong" -> changes.get(keys.get(index[0])).revision();
                    case "close" -> null;
                    default -> throw new AssertionError(m.toString());
                });
            }
            case "setQueryTimeout", "close" -> null;
            default -> throw new AssertionError(method.toString());
        });
    }

    private static void expireBackoff() throws ReflectiveOperationException {
        field(MysqlPlayerDataStore.class, "fastFailUntil").setLong(null, 0);
    }

    @SuppressWarnings("unchecked")
    private static Map<Object, Long> knownRevisions() throws ReflectiveOperationException {
        return (Map<Object, Long>) field(MysqlPlayerDataStore.class, "KNOWN_REVISIONS").get(null);
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
