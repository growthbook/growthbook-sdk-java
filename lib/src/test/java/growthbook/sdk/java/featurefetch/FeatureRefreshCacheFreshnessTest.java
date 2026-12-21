package growthbook.sdk.java.featurefetch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeatureRefreshCacheFreshnessTest {

    private static final long NOW_MILLIS = 1_700_000_000_000L;
    private static final Duration INTERVAL = Duration.ofMinutes(10);

    @Test
    @DisplayName("Verify: cache written within the interval before the supplied time skips the refresh")
    void freshCacheSkipsRefresh() {
        // When
        boolean skip = shouldSkip(false, INTERVAL, 0L, NOW_MILLIS - INTERVAL.toMillis() + 1, true);

        // Then
        assertTrue(skip);
    }

    @Test
    @DisplayName("Verify: cache exactly one interval old is stale and does not skip the refresh")
    void cacheAtIntervalBoundaryIsStale() {
        // When
        boolean skip = shouldSkip(false, INTERVAL, 0L, NOW_MILLIS - INTERVAL.toMillis(), true);

        // Then
        assertFalse(skip);
    }

    @Test
    @DisplayName("Verify: the newer of the last fetch and the cache write decides freshness")
    void lastSuccessfulFetchAlsoCountsAsFresh() {
        // When
        boolean skip = shouldSkip(false, INTERVAL, NOW_MILLIS - 1, 0L, true);

        // Then
        assertTrue(skip);
    }

    @Test
    @DisplayName("Verify: a forced refresh, a missing or non-positive interval, or unknown timestamps never skip")
    void forcedMissingIntervalAndUnknownTimestampsNeverSkip() {
        // When / Then
        assertFalse(shouldSkip(true, INTERVAL, 0L, NOW_MILLIS, true));
        assertFalse(shouldSkip(false, null, 0L, NOW_MILLIS, true));
        assertFalse(shouldSkip(false, Duration.ZERO, 0L, NOW_MILLIS, true));
        assertFalse(shouldSkip(false, INTERVAL, 0L, 0L, true));
    }

    @Test
    @DisplayName("Verify: fresh timestamps without feature data or a loadable cache do not skip")
    void freshTimestampWithoutDataDoesNotSkip() {
        // When
        boolean skip = shouldSkip(false, INTERVAL, 0L, NOW_MILLIS, false);

        // Then
        assertFalse(skip);
    }

    private static boolean shouldSkip(
            boolean force,
            Duration interval,
            long lastFetchMillis,
            long cachedAtMillis,
            boolean dataAvailable
    ) {
        return FeatureRefreshCacheFreshness.shouldSkipRefresh(
                force,
                interval,
                () -> lastFetchMillis,
                () -> cachedAtMillis,
                () -> dataAvailable,
                () -> dataAvailable,
                () -> NOW_MILLIS
        );
    }
}
