package growthbook.sdk.java.repository.internal;

import growthbook.sdk.java.callback.FeatureRefreshCallback;
import growthbook.sdk.java.exception.FeatureFetchException;
import growthbook.sdk.java.listener.FeatureRefreshListener;
import growthbook.sdk.java.model.FeatureRefreshEvent;
import growthbook.sdk.java.model.FeatureRefreshSource;
import growthbook.sdk.java.repository.FeatureRefreshStrategy;
import growthbook.sdk.java.repository.FeatureSnapshot;
import growthbook.sdk.java.repository.RefreshMode;
import growthbook.sdk.java.retry.FeatureFetchRetryPolicy;
import growthbook.sdk.java.sandbox.GbCacheManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.annotation.Nullable;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeatureRefreshEngineOnReadTest {

    private static final int TTL_SECONDS = 60;
    private static final FeatureEndpoints ENDPOINTS = FeatureEndpoints.of("http://localhost", "sdk-test");
    private static final String FEATURES_JSON = "{\"flag-a\":{\"defaultValue\":true}}";
    private static final String SAVED_GROUPS_JSON = "{\"group-1\":[\"user-1\"]}";
    private static final String BODY = "{\"features\":" + FEATURES_JSON + ",\"savedGroups\":" + SAVED_GROUPS_JSON + "}";

    private static final String NEWER_FEATURES_JSON = "{\"flag-b\":{\"defaultValue\":false}}";
    private static final String NEWER_BODY = "{\"features\":" + NEWER_FEATURES_JSON + "}";

    private final FakeTransport transport = new FakeTransport();
    private final FakeCacheManager cacheManager = new FakeCacheManager();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final RecordingListener listener = new RecordingListener();

    @Test
    @DisplayName("Does not refresh on read before the TTL expired")
    void doesNotRefreshOnReadBeforeTtlExpired() {
        // Given
        FeatureRefreshEngine engine = engine();
        transport.respond(ok(BODY, null));
        clock.advance(Duration.ofSeconds(TTL_SECONDS - 1));

        // When
        engine.refreshIfExpiredOnRead();

        // Then
        assertTrue(transport.requestUrls.isEmpty());
        assertFalse(engine.hasFeatureData());
    }

    @Test
    @DisplayName("Refreshes on read once the TTL expired")
    void refreshesOnReadOnceTtlExpired() {
        // Given
        FeatureRefreshEngine engine = engine();
        transport.respond(ok(BODY, null));
        clock.advance(Duration.ofSeconds(TTL_SECONDS));

        // When
        engine.refreshIfExpiredOnRead();
        engine.refreshIfExpiredOnRead();

        // Then
        assertEquals(1, transport.requestUrls.size());
        assertTrue(engine.hasFeatureData());
        assertEquals(clock.instant().getEpochSecond() + TTL_SECONDS, engine.expiresAt().get());
        assertEquals(FeatureRefreshSource.POLLING, listener.events.get(0).getSource());
    }

    @Test
    @DisplayName("Keeps held features when a refresh on read fails")
    void keepsHeldFeaturesWhenRefreshOnReadFails() throws Exception {
        // Given
        FeatureRefreshEngine engine = engine();
        transport.respond(ok(BODY, null));
        engine.refresh(RefreshMode.DEFAULT, FeatureRefreshSource.MANUAL);
        FeatureSnapshot before = engine.snapshot();
        transport.fail(new IOException("connection refused"));
        clock.advance(Duration.ofSeconds(TTL_SECONDS));

        // When
        engine.refreshIfExpiredOnRead();

        // Then
        assertSame(before, engine.snapshot());
        assertEquals(1, engine.metrics().failureCount());
        assertEquals(clock.instant().getEpochSecond() + TTL_SECONDS, engine.expiresAt().get());
    }

    @Test
    @DisplayName("Does not throw when a refresh on read fails without features")
    void doesNotThrowWhenRefreshOnReadFailsWithoutFeatures() {
        // Given
        FeatureRefreshEngine engine = engine();
        transport.fail(new IOException("connection refused"));
        clock.advance(Duration.ofSeconds(TTL_SECONDS));

        // When
        engine.refreshIfExpiredOnRead();

        // Then
        assertFalse(engine.hasFeatureData());
        assertInstanceOf(FeatureFetchException.class, engine.metrics().lastError());
    }

    @Test
    @DisplayName("Does not refresh on read under a strategy other than stale-while-revalidate")
    void doesNotRefreshOnReadUnderOtherStrategy() {
        // Given
        FeatureRefreshEngine engine = wire(builder().strategy(FeatureRefreshStrategy.SERVER_SENT_EVENTS).build());
        transport.respond(ok(BODY, null));
        clock.advance(Duration.ofSeconds(TTL_SECONDS));

        // When
        engine.refreshIfExpiredOnRead();

        // Then
        assertTrue(transport.requestUrls.isEmpty());
    }

    @Test
    @DisplayName("Does not refresh on read when the engine refreshes by polling")
    void doesNotRefreshOnReadWhenPolling() {
        // Given
        FeatureRefreshEngine engine = wire(builder().swrRefresh(FeatureRefreshEngine.SwrRefresh.POLLING).build());
        transport.respond(ok(BODY, null));
        clock.advance(Duration.ofSeconds(TTL_SECONDS));

        // When
        engine.refreshIfExpiredOnRead();

        // Then
        assertTrue(transport.requestUrls.isEmpty());
    }

    @Test
    @DisplayName("Fetches once when a refresh callback reads features")
    void fetchesOnceWhenRefreshCallbackReads() {
        // Given
        FeatureRefreshEngine engine = engine();
        engine.addCallback(new ReadingCallback(engine));
        transport.respond(ok(BODY, null));
        clock.advance(Duration.ofSeconds(TTL_SECONDS));

        // When
        engine.refreshIfExpiredOnRead();

        // Then
        assertEquals(1, transport.requestUrls.size());
    }

    @Test
    @DisplayName("Makes one round of attempts when an error callback reads features")
    void makesOneRoundOfAttemptsWhenErrorCallbackReads() {
        // Given
        FeatureRefreshEngine engine = wire(builder()
                .retryPolicy(new FeatureFetchRetryPolicy(1, Duration.ZERO, Duration.ZERO))
                .build());
        engine.addCallback(new ReadingCallback(engine));
        transport.fail(new IOException("connection refused"));
        clock.advance(Duration.ofSeconds(TTL_SECONDS));

        // When
        engine.refreshIfExpiredOnRead();

        // Then
        assertEquals(1, transport.requestUrls.size());
    }

    @Test
    @DisplayName("Keeps the ETag of a newer forced refresh when the response to an older refresh on read arrives after it")
    void keepsNewerETagWhenOlderReadResponseArrivesLater() throws Exception {
        // Given
        FeatureRefreshEngine engine = engine();
        clock.advance(Duration.ofSeconds(TTL_SECONDS));
        transport.respond(ok(NEWER_BODY, "newer-etag"));
        transport.respond(ok(BODY, "older-etag"));
        transport.whileFirstRequestIsInFlight = () -> forceRefresh(engine);

        // When
        engine.refreshIfExpiredOnRead();
        engine.refresh(RefreshMode.DEFAULT, FeatureRefreshSource.MANUAL);

        // Then
        assertEquals("newer-etag", transport.requestHeaders.get(2).get("If-None-Match"));
    }

    @Test
    @DisplayName("Keeps the snapshot, cached payload and callbacks on the newer features when an older response is dropped")
    void keepsSnapshotCacheAndCallbacksOnNewerFeatures() {
        // Given
        FeatureRefreshEngine engine = engine();
        List<String> callbackFeatures = new ArrayList<>();
        engine.addCallback(new RecordingCallback(callbackFeatures));
        clock.advance(Duration.ofSeconds(TTL_SECONDS));
        transport.respond(ok(NEWER_BODY, null));
        transport.respond(ok(BODY, null));
        transport.whileFirstRequestIsInFlight = () -> forceRefresh(engine);

        // When
        engine.refreshIfExpiredOnRead();

        // Then
        assertEquals(2, transport.requestUrls.size());
        assertEquals(NEWER_FEATURES_JSON, engine.snapshot().getFeaturesJson());
        assertEquals(NEWER_BODY, cacheManager.store.get(ENDPOINTS.cacheKey()));
        assertEquals(Arrays.asList(NEWER_FEATURES_JSON, NEWER_FEATURES_JSON), callbackFeatures);
        assertTrue(listener.events.get(0).isFeaturesChanged());
        assertTrue(listener.events.get(1).isSuccessful());
        assertFalse(listener.events.get(1).isFeaturesChanged());
    }

    private static void forceRefresh(FeatureRefreshEngine engine) {
        try {
            engine.refresh(RefreshMode.FORCE, FeatureRefreshSource.MANUAL);
        } catch (FeatureFetchException e) {
            throw new IllegalStateException(e);
        }
    }

    private FeatureRefreshEngine engine() {
        return wire(builder().build());
    }

    private FeatureRefreshEngine wire(FeatureRefreshEngine engine) {
        engine.addListener(listener);
        return engine;
    }

    private FeatureRefreshEngine.FeatureRefreshEngineBuilder builder() {
        return FeatureRefreshEngine.builder()
                .endpoints(ENDPOINTS)
                .transport(transport)
                .cache(new FeatureCacheStore(ENDPOINTS.cacheKey(), false, cacheManager))
                .swrTtlSeconds(() -> TTL_SECONDS)
                .retryPolicy(new FeatureFetchRetryPolicy(3, Duration.ZERO, Duration.ZERO))
                .swrRefresh(FeatureRefreshEngine.SwrRefresh.ON_READ)
                .clock(clock);
    }

    private static TransportResponse ok(@Nullable String body, @Nullable String eTag) {
        Map<String, String> headers = new HashMap<>();
        if (eTag != null) {
            headers.put("ETag", eTag);
        }
        return TransportResponse.of(200, "OK", body, headers);
    }

    private static final class FakeTransport implements FeatureTransport {
        private final Deque<Object> script = new ArrayDeque<>();
        @Nullable
        private Object current;
        private final List<String> requestUrls = new ArrayList<>();
        private final List<Map<String, String>> requestHeaders = new ArrayList<>();
        @Nullable
        private Runnable whileFirstRequestIsInFlight;

        void respond(TransportResponse response) {
            script.add(response);
        }

        void fail(IOException error) {
            script.add(error);
        }

        @Override
        public TransportResponse get(String url, Map<String, String> headers) throws IOException {
            requestUrls.add(url);
            requestHeaders.add(new HashMap<>(headers));
            if (whileFirstRequestIsInFlight != null) {
                Runnable action = whileFirstRequestIsInFlight;
                whileFirstRequestIsInFlight = null;
                action.run();
            }
            if (!script.isEmpty()) {
                current = script.poll();
            }
            if (current instanceof IOException) {
                throw (IOException) current;
            }
            return (TransportResponse) current;
        }

        @Override
        public TransportResponse postJson(String url, String json) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SseConnection openEvents(String url, SseListener listener) {
            return () -> { };
        }

        @Override
        public void closeEvents() {
        }
    }

    private static final class FakeCacheManager implements GbCacheManager {
        private final Map<String, String> store = new HashMap<>();
        private int saveCount;

        @Override
        public void saveContent(String key, String data) {
            saveCount++;
            store.put(key, data);
        }

        @Override
        public String loadCache(String key) {
            return store.get(key);
        }

        @Override
        public void clearCache() {
            store.clear();
        }
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /**
     * Reads features whenever it is called, a bounded number of times so a regression fails the
     * test instead of overflowing the stack.
     */
    private static final class ReadingCallback implements FeatureRefreshCallback {
        private static final int MAX_READS = 10;
        private final FeatureRefreshEngine engine;
        private int reads;

        ReadingCallback(FeatureRefreshEngine engine) {
            this.engine = engine;
        }

        @Override
        public void onRefresh(String featuresJson) {
            read();
        }

        @Override
        public void onError(Throwable throwable) {
            read();
        }

        private void read() {
            if (reads++ < MAX_READS) {
                engine.refreshIfExpiredOnRead();
            }
        }
    }

    private static final class RecordingCallback implements FeatureRefreshCallback {
        private final List<String> features;

        RecordingCallback(List<String> features) {
            this.features = features;
        }

        @Override
        public void onRefresh(String featuresJson) {
            features.add(featuresJson);
        }

        @Override
        public void onError(Throwable throwable) {
            throw new AssertionError(throwable);
        }
    }

    private static final class RecordingListener implements FeatureRefreshListener {
        private final List<FeatureRefreshEvent> events = new ArrayList<>();

        @Override
        public void onRefresh(FeatureRefreshEvent event) {
            events.add(event);
        }
    }
}
