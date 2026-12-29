package growthbook.sdk.java.cache.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import growthbook.sdk.java.exception.FeatureCacheException;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

class JdbcGbCacheManagerTest {

    private static final AtomicInteger DB_SEQ = new AtomicInteger();
    private static final String KEY = "features";
    private static final String PAYLOAD = "{\"features\":{\"flag\":{\"defaultValue\":true}}}";

    @Test
    @DisplayName("Verify: a missing key is a miss (null content and null timestamp)")
    void returnsNullForMissingEntry() {
        // Given a freshly created (empty) cache table
        JdbcGbCacheManager manager = manager(freshDataSource(), new MutableClock(1_000L));

        // When & Then
        assertNull(manager.loadCache(KEY));
        assertNull(manager.getLastUpdatedMillis(KEY));
    }

    @Test
    @DisplayName("Verify: saved content is read back with its updated-at timestamp")
    void storesAndReadsBackContentWithTimestamp() {
        // Given
        MutableClock clock = new MutableClock(1_000L);
        JdbcGbCacheManager manager = manager(freshDataSource(), clock);

        // When
        manager.saveContent(KEY, PAYLOAD);

        // Then
        assertEquals(PAYLOAD, manager.loadCache(KEY));
        assertEquals(Long.valueOf(1_000L), manager.getLastUpdatedMillis(KEY));
    }

    @Test
    @DisplayName("Verify: overwriting a key replaces content and advances the timestamp")
    void overwriteReplacesContentAndAdvancesTimestamp() {
        // Given a stored entry at t=1000
        MutableClock clock = new MutableClock(1_000L);
        JdbcGbCacheManager manager = manager(freshDataSource(), clock);
        manager.saveContent(KEY, PAYLOAD);

        // When the same key is written again at t=5000
        clock.set(5_000L);
        String updated = "{\"features\":{\"flag\":{\"defaultValue\":false}}}";
        manager.saveContent(KEY, updated);

        // Then the latest content and timestamp win
        assertEquals(updated, manager.loadCache(KEY));
        assertEquals(Long.valueOf(5_000L), manager.getLastUpdatedMillis(KEY));
    }

    @Test
    @DisplayName("Verify: clearCache removes all entries written by the adapter")
    void clearCacheRemovesEntries() {
        // Given two stored entries
        JdbcGbCacheManager manager = manager(freshDataSource(), new MutableClock(1_000L));
        manager.saveContent(KEY, PAYLOAD);
        manager.saveContent("other", PAYLOAD);

        // When
        manager.clearCache();

        // Then
        assertNull(manager.loadCache(KEY));
        assertNull(manager.loadCache("other"));
    }

    @Test
    @DisplayName("Verify: builder rejects a null DataSource")
    void builderRejectsNullDataSource() {
        // When & Then
        assertThrows(NullPointerException.class, () -> JdbcCacheOptions.builder(null));
    }

    @Test
    @DisplayName("Verify: builder rejects an unsafe (non-identifier) table name")
    void builderRejectsUnsafeTableName() {
        // When & Then
        assertThrows(IllegalArgumentException.class,
                () -> JdbcCacheOptions.builder(freshDataSource()).tableName("gb_cache; DROP TABLE users"));
    }

    @Test
    @DisplayName("Verify: builder rejects a null clock")
    void builderRejectsNullClock() {
        // When & Then
        assertThrows(NullPointerException.class,
                () -> JdbcCacheOptions.builder(freshDataSource()).clock(null));
    }

    @Test
    @DisplayName("Verify: a cache-access failure (missing table) surfaces as FeatureCacheException")
    void missingTableSurfacesAsFeatureCacheException() {
        // Given a manager pointed at a table that was never created
        JdbcGbCacheManager manager = JdbcGbCacheManager.builder(freshDataSource())
                .autoCreateTable(false)
                .clock(new MutableClock(1_000L))
                .buildManager();

        // When & Then
        assertThrows(FeatureCacheException.class, () -> manager.loadCache(KEY));
    }

    @Test
    @DisplayName("Verify: losing the insert race to a concurrent writer updates its row, even when a failed statement aborts the transaction")
    void saveSucceedsWhenAConcurrentWriterInsertsFirst() {
        // Given another writer that stores the key between this manager's UPDATE and INSERT
        JdbcDataSource dataSource = freshDataSource();
        JdbcGbCacheManager otherWriter = manager(dataSource, new MutableClock(1_000L));
        JdbcGbCacheManager manager = manager(
                new AbortingDataSource(dataSource, () -> otherWriter.saveContent(KEY, "{}")).proxy(),
                new MutableClock(5_000L));

        // When
        manager.saveContent(KEY, PAYLOAD);

        // Then
        assertEquals(PAYLOAD, manager.loadCache(KEY));
        assertEquals(Long.valueOf(5_000L), manager.getLastUpdatedMillis(KEY));
    }

    @Test
    @DisplayName("Verify: an insert that fails without a concurrent writer surfaces as FeatureCacheException and stores nothing")
    void failedInsertSurfacesAsFeatureCacheException() {
        // Given a key longer than the cache_key column
        JdbcGbCacheManager manager = manager(freshDataSource(), new MutableClock(1_000L));
        char[] chars = new char[256];
        Arrays.fill(chars, 'k');
        String tooLongKey = new String(chars);

        // When & Then
        assertThrows(FeatureCacheException.class, () -> manager.saveContent(tooLongKey, PAYLOAD));
        assertNull(manager.loadCache(tooLongKey));
    }

    @Test
    @DisplayName("Verify: with a pool that disables auto-commit and rolls back on return, clearCache still removes the entries")
    void clearCacheIsCommittedWhenThePoolDisablesAutoCommit() {
        // Given
        JdbcDataSource dataSource = freshDataSource();
        JdbcGbCacheManager manager =
                manager(new ManualCommitPool(dataSource).proxy(), new MutableClock(1_000L));
        manager.saveContent(KEY, PAYLOAD);
        assertEquals(PAYLOAD, manager.loadCache(KEY));

        // When
        manager.clearCache();

        // Then
        assertNull(manager.loadCache(KEY));
    }

    @Test
    @DisplayName("Verify: with a pool that disables auto-commit, table creation is committed before the connection is returned")
    void tableCreationIsCommittedWhenThePoolDisablesAutoCommit() {
        // Given
        ManualCommitPool pool = new ManualCommitPool(freshDataSource());

        // When
        manager(pool.proxy(), new MutableClock(1_000L));

        // Then
        assertEquals(0, pool.discardedUpdates, "H2 commits DDL implicitly, so the double counts lost updates");
    }

    private JdbcGbCacheManager manager(DataSource dataSource, Clock clock) {
        return JdbcGbCacheManager.builder(dataSource).clock(clock).buildManager();
    }

    private static JdbcDataSource freshDataSource() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:gb_" + DB_SEQ.incrementAndGet() + ";DB_CLOSE_DELAY=-1");
        return dataSource;
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static <T> T newProxy(Class<T> type, Call call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> call.invoke(method, args)));
    }

    private interface Call {
        Object invoke(Method method, Object[] args) throws Throwable;
    }

    /**
     * Wraps a {@link DataSource} so its transactions behave like PostgreSQL's: after a statement
     * fails, every further statement is rejected until the transaction is rolled back. Runs {@code
     * beforeInsert} right before each {@code INSERT} to simulate a concurrent writer.
     */
    private static final class AbortingDataSource {
        private final DataSource delegate;
        private final Runnable beforeInsert;
        private boolean aborted;

        AbortingDataSource(DataSource delegate, Runnable beforeInsert) {
            this.delegate = delegate;
            this.beforeInsert = beforeInsert;
        }

        DataSource proxy() {
            return newProxy(DataSource.class, (method, args) -> {
                Object result = invoke(delegate, method, args);
                return result instanceof Connection ? connection((Connection) result) : result;
            });
        }

        private Connection connection(Connection connection) {
            return newProxy(Connection.class, (method, args) -> {
                Object result = invoke(connection, method, args);
                if ("rollback".equals(method.getName())) {
                    aborted = false;
                }
                return result instanceof PreparedStatement
                        ? statement((PreparedStatement) result, ((String) args[0]).startsWith("INSERT"))
                        : result;
            });
        }

        private PreparedStatement statement(PreparedStatement statement, boolean insert) {
            return newProxy(PreparedStatement.class, (method, args) -> {
                if (!method.getName().startsWith("execute")) {
                    return invoke(statement, method, args);
                }
                if (aborted) {
                    throw new SQLException("current transaction is aborted", "25P02");
                }
                if (insert) {
                    beforeInsert.run();
                }
                try {
                    return invoke(statement, method, args);
                } catch (SQLException e) {
                    aborted = true;
                    throw e;
                }
            });
        }
    }

    /**
     * Wraps a {@link DataSource} to behave like a pool configured with {@code autoCommit=false}:
     * connections are handed out without auto-commit, and work left uncommitted is rolled back and
     * counted when the connection is returned.
     */
    private static final class ManualCommitPool {
        private final DataSource delegate;
        private int pendingUpdates;
        private int discardedUpdates;

        ManualCommitPool(DataSource delegate) {
            this.delegate = delegate;
        }

        DataSource proxy() {
            return newProxy(DataSource.class, (method, args) -> {
                Object result = invoke(delegate, method, args);
                return result instanceof Connection ? connection((Connection) result) : result;
            });
        }

        private Connection connection(Connection connection) throws SQLException {
            connection.setAutoCommit(false);
            return newProxy(Connection.class, (method, args) -> {
                if ("close".equals(method.getName())) {
                    discardedUpdates += pendingUpdates;
                    pendingUpdates = 0;
                    connection.rollback();
                }
                Object result = invoke(connection, method, args);
                if ("commit".equals(method.getName()) || "rollback".equals(method.getName())) {
                    pendingUpdates = 0;
                }
                return result instanceof Statement ? statement(method.getReturnType(), result) : result;
            });
        }

        private <T> T statement(Class<T> type, Object statement) {
            return newProxy(type, (method, args) -> {
                Object result = invoke(statement, method, args);
                if ("executeUpdate".equals(method.getName())) {
                    pendingUpdates++;
                }
                return result;
            });
        }
    }

    /** Deterministic, advanceable clock so tests assert exact {@code updated_at} values. */
    private static final class MutableClock extends Clock {
        private long millis;

        MutableClock(long millis) {
            this.millis = millis;
        }

        void set(long millis) {
            this.millis = millis;
        }

        @Override
        public long millis() {
            return millis;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
