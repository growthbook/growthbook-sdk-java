package growthbook.sdk.java.cache.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import growthbook.sdk.java.exception.FeatureCacheException;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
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

    private JdbcGbCacheManager manager(DataSource dataSource, Clock clock) {
        return JdbcGbCacheManager.builder(dataSource).clock(clock).buildManager();
    }

    private static JdbcDataSource freshDataSource() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:gb_" + DB_SEQ.incrementAndGet() + ";DB_CLOSE_DELAY=-1");
        return dataSource;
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
