package growthbook.sdk.java.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import growthbook.sdk.java.exception.FeatureFetchException;
import growthbook.sdk.java.listener.FeatureRefreshListener;
import growthbook.sdk.java.model.FeatureRefreshEvent;
import growthbook.sdk.java.model.FeatureRefreshSource;
import growthbook.sdk.java.retry.FeatureFetchRetryPolicy;
import growthbook.sdk.java.sandbox.GbCacheManager;
import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Bootstrapping the repository from an inline payload (offline cold start), mirroring the TS
 * {@code init({payload})} / {@code initSync()} behaviour.
 */
class GBFeaturesRepositoryInitialPayloadTest {

    private static final long NOW_MILLIS = 1_700_000_000_000L;

    private static final FeatureFetchRetryPolicy NO_DELAY_RETRY_POLICY =
            new FeatureFetchRetryPolicy(1, Duration.ZERO, Duration.ZERO);

    private static final String PAYLOAD_FLAG_ON =
            "{\"features\":{\"my-flag\":{\"defaultValue\":true}},\"savedGroups\":{}}";

    private static final String PAYLOAD_FLAG_OFF =
            "{\"features\":{\"my-flag\":{\"defaultValue\":false}},\"savedGroups\":{}}";

    private static final String PAYLOAD_LIVE =
            "{\"features\":{\"live-flag\":{\"defaultValue\":true}},\"savedGroups\":{}}";

    @Test
    @DisplayName("Offline start: seeds features from the inline payload without a network call")
    void offlineStart_seedsFeaturesFromInitialPayload() throws FeatureFetchException {
        GBFeaturesRepository subject = GBFeaturesRepository.builder()
                .apiHost("http://localhost:80")
                .clientKey("sdk-abc123")
                .okHttpClient(failingHttpClient())
                .retryPolicy(NO_DELAY_RETRY_POLICY)
                .isCacheDisabled(true)
                .initialPayload(PAYLOAD_FLAG_ON)
                .build();

        subject.initialize();

        assertTrue(subject.getInitialized());
        assertTrue(subject.hasFeatureData());
        assertEquals("{\"my-flag\":{\"defaultValue\":true}}", subject.getFeaturesJson());
        assertEquals(0L, subject.getLastSuccessfulFetchAtMillis());

        subject.shutdown();
    }

    @Test
    @DisplayName("Live server wins: the first (background) refresh replaces the seeded payload")
    void liveServer_overridesInitialPayload() throws Exception {
        String serverResponse = "{\"status\":200,\"features\":{\"my-flag\":{\"defaultValue\":false}}}";

        GBFeaturesRepository subject = GBFeaturesRepository.builder()
                .apiHost("http://localhost:80")
                .clientKey("sdk-abc123")
                .okHttpClient(mockHttpClient(serverResponse))
                .isCacheDisabled(true)
                .initialPayload(PAYLOAD_FLAG_ON)
                .build();

        CountDownLatch refreshed = new CountDownLatch(1);
        subject.addFeatureRefreshListener(event -> {
            if (event.getSource() == FeatureRefreshSource.INITIALIZATION && event.isSuccessful()) {
                refreshed.countDown();
            }
        });

        subject.initialize();

        assertTrue(refreshed.await(5, TimeUnit.SECONDS), "background refresh did not complete");
        assertEquals("{\"my-flag\":{\"defaultValue\":false}}", subject.getFeaturesJson());

        subject.shutdown();
    }

    @Test
    @DisplayName("Malformed payload fails fast at construction (no silent fallback)")
    void malformedInitialPayload_failsFastAtConstruction() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                GBFeaturesRepository.builder()
                        .apiHost("http://localhost:80")
                        .clientKey("sdk-abc123")
                        .isCacheDisabled(true)
                        .initialPayload("{ this is not json")
                        .build());

        assertTrue(ex.getMessage().contains("initialPayload"));
    }

    @Test
    @DisplayName("Encrypted payload is decrypted when a decryptionKey is set")
    void encryptedInitialPayload_isDecrypted() throws FeatureFetchException {
        String encryptedPayload = "{\n" +
                "  \"features\": {},\n" +
                "  \"encryptedFeatures\": \"jfLnSxjChWcbyHaIF30RNw==.iz8DywkSk4+WhNqnIwvr/PdvAwaRNjN3RE30JeOezGAQ/zZ2yoVyVo4w0nLHYqOje5MbhmL0ssvlH0ojk/BxqdSzXD4Wzo3DXfKV81Nzi1aSdiCMnVAIYEzjPl1IKZC3fl88YDBNV3F6YnR9Lemy9yzT03cvMZ0NZ9t5LZO2xS2MhpPYNcAfAlfxXhBGXj6UFDoNKGAtGKdc/zmJsUVQGLtHmqLspVynnJlPPo9nXG+87bt6SjSfQfySUgHm28hb4VmDhVmCx0N37buolVr3pzjZ1QK+tyMKIV7x4/Gu06k8sm0eU4HjG5DFsPgTR7qDu/N5Nk5UTRpG7aSXTUErxhHSJ7MQaxH/Dp/71zVEicaJ0qZE3oPRnU187QVBfdVLLRbqq2QU7Yu0GyJ1jjuf6TA+759OgifHdm17SX43L94Qe62CMU7JQyAqt7h7XmTTQBG664HYwgHJ0ju/9jySC4KUlRxNsixH1tJfznnEXqxgSozn4J61UprTqcmlxLZ1hZPCcRew3mm9DMAG9+YEiL8MhaIwsw8oVq9GirN1S8G3m/6UxQHxZVraPvMRXpGt5VpzEDJ0Po+phrIAhPuIbNpgb08b6Ej4Xh9XXeOLtIcpuj+gNpc4pR4tqF2IOwET\"\n" +
                "}";
        String decryptionKey = "o0maZL/O7AphxcbRvaJIzw==";

        GBFeaturesRepository subject = GBFeaturesRepository.builder()
                .apiHost("http://localhost:80")
                .clientKey("sdk-abc123")
                .decryptionKey(decryptionKey)
                .okHttpClient(failingHttpClient())
                .retryPolicy(NO_DELAY_RETRY_POLICY)
                .isCacheDisabled(true)
                .initialPayload(encryptedPayload)
                .build();

        subject.initialize();

        assertTrue(subject.hasFeatureData());
        assertTrue(subject.getFeaturesJson().contains("string_feature"));

        subject.shutdown();
    }

    @Test
    @DisplayName("Encrypted payload with the wrong key produces a clear startup error")
    void encryptedInitialPayload_decryptFailure_failsAtStartup() {
        String encryptedPayload = "{\"encryptedFeatures\":\"jfLnSxjChWcbyHaIF30RNw==.iz8DywkSk4+WhNqnIwvr/PdvAwaRNjN3RE30JeOezGAQ\"}";

        GBFeaturesRepository subject = GBFeaturesRepository.builder()
                .apiHost("http://localhost:80")
                .clientKey("sdk-abc123")
                .decryptionKey("aW52YWxpZC1rZXktMTIzNDU2Nzg5MA==")
                .okHttpClient(failingHttpClient())
                .retryPolicy(NO_DELAY_RETRY_POLICY)
                .isCacheDisabled(true)
                .initialPayload(encryptedPayload)
                .build();

        assertThrows(FeatureFetchException.class, subject::initialize);

        subject.shutdown();
    }

    @Test
    @DisplayName("Seed is reported with INITIAL_PAYLOAD source and loadedFromCache=true, and the "
            + "offline fetch failure is still visible in metrics while evaluation keeps working")
    void seedAndOfflineFailure_areReportedToListeners() throws Exception {
        FeatureRefreshListener listener = mock(FeatureRefreshListener.class);
        GBFeaturesRepository subject = GBFeaturesRepository.builder()
                .apiHost("http://localhost:80")
                .clientKey("sdk-abc123")
                .okHttpClient(failingHttpClient())
                .retryPolicy(NO_DELAY_RETRY_POLICY)
                .isCacheDisabled(true)
                .initialPayload(PAYLOAD_FLAG_ON)
                .build();
        subject.addFeatureRefreshListener(listener);
        // The post-seed refresh now runs in the background; await the reported failure deterministically.
        CountDownLatch failureLatch = new CountDownLatch(1);
        subject.addFeatureRefreshListener(event -> {
            if (!event.isSuccessful()) {
                failureLatch.countDown();
            }
        });

        subject.initialize();
        assertTrue(failureLatch.await(5, TimeUnit.SECONDS), "offline fetch failure was not reported");

        ArgumentCaptor<FeatureRefreshEvent> captor = ArgumentCaptor.forClass(FeatureRefreshEvent.class);
        verify(listener, org.mockito.Mockito.atLeast(2)).onRefresh(captor.capture());
        List<FeatureRefreshEvent> events = captor.getAllValues();

        FeatureRefreshEvent seedEvent = events.stream()
                .filter(e -> e.getSource() == FeatureRefreshSource.INITIAL_PAYLOAD)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no INITIAL_PAYLOAD event emitted"));
        assertTrue(seedEvent.isSuccessful());
        assertTrue(seedEvent.isLoadedFromCache());
        assertEquals(1, seedEvent.getActiveFeatureCount());

        boolean failureReported = events.stream().anyMatch(e -> !e.isSuccessful());
        assertTrue(failureReported, "offline fetch failure must be reported to listeners");

        assertTrue(subject.hasFeatureData());
        assertEquals("{\"my-flag\":{\"defaultValue\":true}}", subject.getFeaturesJson());

        subject.shutdown();
    }

    @Test
    @DisplayName("A failed seeded start falls back to the persisted cache: the cached payload replaces "
            + "the seed and the failure event reports the change as loaded from cache")
    void failedInitialFetch_loadsCachedPayloadOverSeed() throws Exception {
        // Given
        OkHttpClient httpClient = failingHttpClient();
        GBFeaturesRepository subject = GBFeaturesRepository.builder()
                .apiHost("http://localhost:80")
                .clientKey("sdk-abc123")
                .okHttpClient(httpClient)
                .retryPolicy(NO_DELAY_RETRY_POLICY)
                .cacheManager(new FreshTimestampCacheManager(PAYLOAD_FLAG_OFF, NOW_MILLIS))
                .initialPayload(PAYLOAD_FLAG_ON)
                .build();
        AtomicReference<FeatureRefreshEvent> failure = new AtomicReference<>();
        CountDownLatch initialFetchFailed = new CountDownLatch(1);
        subject.addFeatureRefreshListener(event -> {
            if (event.getSource() == FeatureRefreshSource.INITIALIZATION && !event.isSuccessful()) {
                failure.set(event);
                initialFetchFailed.countDown();
            }
        });

        // When
        subject.initialize();
        assertTrue(initialFetchFailed.await(5, TimeUnit.SECONDS), "forced initial fetch did not fail");

        // Then
        assertEquals("{\"my-flag\":{\"defaultValue\":false}}", subject.getFeaturesJson());
        assertTrue(failure.get().isLoadedFromCache());
        assertTrue(failure.get().isFeaturesChanged());
        assertEquals(0L, subject.getLastSuccessfulFetchAtMillis());
        verify(httpClient, times(1)).newCall(any());

        subject.shutdown();
    }

    @Test
    @DisplayName("A cache fallback that finishes after a concurrent live refresh does not overwrite the live features")
    void cacheFallbackSupersededByLiveRefresh_keepsLiveFeatures() throws Exception {
        // Given: the first fetch fails, the second returns live features; the startup task is held.
        OkHttpClient httpClient = mock(OkHttpClient.class);
        Call call = mock(Call.class);
        when(call.execute())
                .thenThrow(new IOException("simulated offline"))
                .thenReturn(jsonResponse(PAYLOAD_LIVE));
        when(httpClient.newCall(any())).thenReturn(call);
        LiveRefreshDuringReadCacheManager cache = new LiveRefreshDuringReadCacheManager(PAYLOAD_FLAG_OFF);
        GBFeaturesRepository subject = GBFeaturesRepository.builder()
                .apiHost("http://localhost:80")
                .clientKey("sdk-abc123")
                .okHttpClient(httpClient)
                .retryPolicy(NO_DELAY_RETRY_POLICY)
                .cacheManager(cache)
                .initialPayload(PAYLOAD_FLAG_ON)
                .build();
        cache.repository = subject;
        installScheduler(subject, mock(ScheduledExecutorService.class));
        subject.initialize();

        // When: the fetch fails and, while the fallback reads the cache, a live refresh succeeds.
        subject.refreshFeatures(RefreshMode.FORCE);

        // Then
        assertEquals("{\"live-flag\":{\"defaultValue\":true}}", subject.getFeaturesJson());
        verify(httpClient, times(2)).newCall(any());

        subject.shutdown();
    }

    @Test
    @DisplayName("Seed never borrows cache freshness: while only the seed is held, a default refresh "
            + "loads the fresh cached payload without a network call")
    void seedOnly_defaultRefreshLoadsFreshCachedPayloadWithoutNetwork() throws Exception {
        // Given: the startup refresh is held on a scheduler that never runs it.
        OkHttpClient httpClient = failingHttpClient();
        GBFeaturesRepository subject = seededRepositoryWithFreshCache(httpClient, PAYLOAD_FLAG_OFF);
        installScheduler(subject, mock(ScheduledExecutorService.class));
        subject.initialize();
        assertEquals("{\"my-flag\":{\"defaultValue\":true}}", subject.getFeaturesJson());

        // When
        subject.refreshFeatures(RefreshMode.DEFAULT);

        // Then
        assertEquals("{\"my-flag\":{\"defaultValue\":false}}", subject.getFeaturesJson());
        verify(httpClient, never()).newCall(any());

        subject.shutdown();
    }

    @Test
    @DisplayName("Seed never borrows cache freshness: with a fresh cache timestamp but no cached payload, "
            + "a default refresh after the failed initial fetch retries the network")
    void failedInitialFetch_freshTimestampWithoutCachedPayload_defaultRefreshRetriesNetwork() throws Exception {
        // Given
        OkHttpClient httpClient = failingHttpClient();
        GBFeaturesRepository subject = seededRepositoryWithFreshCache(httpClient, null);
        awaitFailedInitialFetch(subject);

        // When
        subject.refreshFeatures(RefreshMode.DEFAULT);

        // Then
        verify(httpClient, times(2)).newCall(any());
        assertEquals("{\"my-flag\":{\"defaultValue\":true}}", subject.getFeaturesJson());

        subject.shutdown();
    }

    @Test
    @DisplayName("Seeded startup refresh queued before shutdown makes no network request once it runs")
    void queuedSeededStartupRefresh_skipsNetworkAfterShutdown() throws Exception {
        // Given
        OkHttpClient httpClient = failingHttpClient();
        GBFeaturesRepository subject = GBFeaturesRepository.builder()
                .apiHost("http://localhost:80")
                .clientKey("sdk-abc123")
                .okHttpClient(httpClient)
                .retryPolicy(NO_DELAY_RETRY_POLICY)
                .isCacheDisabled(true)
                .initialPayload(PAYLOAD_FLAG_ON)
                .build();
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        installScheduler(subject, scheduler);
        subject.initialize();
        ArgumentCaptor<Runnable> startupTask = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(startupTask.capture(), eq(0L), eq(TimeUnit.MILLISECONDS));

        // When
        subject.shutdown();
        startupTask.getValue().run();

        // Then
        verify(httpClient, never()).newCall(any());
    }

    @Test
    @DisplayName("The public 12-argument constructor stays callable with nulls (no ambiguous overload)")
    void positionalConstructorWithNullsStaysUnambiguous() {
        // Compiling this call is the check: a second public 12-argument constructor whose parameter
        // types accept the same nulls would make it ambiguous, as it was for the initialPayload overload.
        GBFeaturesRepository subject = new GBFeaturesRepository(
                null, "sdk-abc123", null, null, null, null, null, null, null, null, null, null);
        assertNull(subject.getInitialPayload());
        subject.shutdown();
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = FeatureRefreshStrategy.class, names = {"STALE_WHILE_REVALIDATE", "SERVER_SENT_EVENTS"})
    @DisplayName("A seeded start that runs after shutdown has begun leaves no scheduler behind")
    void seededStartAfterShutdown_leavesNoScheduler(FeatureRefreshStrategy strategy) throws Exception {
        // Given: shutdown has already run, as when it wins the race against a seeded initialize().
        OkHttpClient httpClient = failingHttpClient();
        GBFeaturesRepository subject = GBFeaturesRepository.builder()
                .apiHost("http://localhost:80")
                .clientKey("sdk-abc123")
                .okHttpClient(httpClient)
                .retryPolicy(NO_DELAY_RETRY_POLICY)
                .isCacheDisabled(true)
                .refreshStrategy(strategy)
                .initialPayload(PAYLOAD_FLAG_ON)
                .build();
        subject.shutdown();

        // When
        subject.initialize();

        // Then: no scheduler was installed for shutdown to miss, and no request was made.
        assertNull(installedScheduler(subject), "a scheduler created after shutdown would leak its thread");
        verify(httpClient, never()).newCall(any());
    }

    private static ScheduledExecutorService installedScheduler(GBFeaturesRepository repository)
            throws ReflectiveOperationException {
        Field field = GBFeaturesRepository.class.getDeclaredField("pollScheduler");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<ScheduledExecutorService> schedulerRef =
                (AtomicReference<ScheduledExecutorService>) field.get(repository);
        return schedulerRef.get();
    }

    private static GBFeaturesRepository seededRepositoryWithFreshCache(OkHttpClient httpClient, String cachedPayload) {
        GBFeaturesRepository repository = GBFeaturesRepository.builder()
                .apiHost("http://localhost:80")
                .clientKey("sdk-abc123")
                .okHttpClient(httpClient)
                .retryPolicy(NO_DELAY_RETRY_POLICY)
                .cacheManager(new FreshTimestampCacheManager(cachedPayload, NOW_MILLIS))
                .backgroundFetchInterval(Duration.ofHours(1))
                .initialPayload(PAYLOAD_FLAG_ON)
                .build();
        repository.setClock(Clock.fixed(Instant.ofEpochMilli(NOW_MILLIS), ZoneOffset.UTC));
        return repository;
    }

    private static void installScheduler(GBFeaturesRepository repository, ScheduledExecutorService scheduler)
            throws ReflectiveOperationException {
        Field field = GBFeaturesRepository.class.getDeclaredField("pollScheduler");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<ScheduledExecutorService> schedulerRef =
                (AtomicReference<ScheduledExecutorService>) field.get(repository);
        schedulerRef.set(scheduler);
    }

    private static void awaitFailedInitialFetch(GBFeaturesRepository subject) throws Exception {
        CountDownLatch initialFetchFailed = new CountDownLatch(1);
        subject.addFeatureRefreshListener(event -> {
            if (event.getSource() == FeatureRefreshSource.INITIALIZATION && !event.isSuccessful()) {
                initialFetchFailed.countDown();
            }
        });
        subject.initialize();
        assertTrue(initialFetchFailed.await(5, TimeUnit.SECONDS), "forced initial fetch did not fail");
    }

    /**
     * Mock client that always fails the network call, simulating an unreachable API.
     */
    private static OkHttpClient failingHttpClient() {
        try {
            OkHttpClient okHttpClient = mock(OkHttpClient.class);
            Call call = mock(Call.class);
            when(call.execute()).thenThrow(new IOException("simulated offline"));
            when(okHttpClient.newCall(any())).thenReturn(call);
            return okHttpClient;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static OkHttpClient mockHttpClient(final String serializedBody) throws IOException {
        OkHttpClient okHttpClient = mock(OkHttpClient.class);
        Call remoteCall = mock(Call.class);
        when(remoteCall.execute()).thenReturn(jsonResponse(serializedBody));
        when(okHttpClient.newCall(any())).thenReturn(remoteCall);
        return okHttpClient;
    }

    /**
     * Cache written at a fixed instant; with the repository clock fixed at that instant, the cache
     * reads as just written, so freshness alone would suppress a refresh.
     */
    private static final class FreshTimestampCacheManager implements GbCacheManager {
        private final String payload;
        private final long writtenAtMillis;

        FreshTimestampCacheManager(String payload, long writtenAtMillis) {
            this.payload = payload;
            this.writtenAtMillis = writtenAtMillis;
        }

        @Override
        public void saveContent(String key, String data) {
        }

        @Override
        public String loadCache(String key) {
            return payload;
        }

        @Override
        public void clearCache() {
        }

        @Override
        public Long getLastUpdatedMillis(String key) {
            return writtenAtMillis;
        }
    }

    private static Response jsonResponse(String serializedBody) {
        return new Response.Builder()
                .request(new Request.Builder().url("http://url.com").build())
                .protocol(Protocol.HTTP_1_1)
                .code(200).message("").body(
                        ResponseBody.create(serializedBody, MediaType.parse("application/json")))
                .build();
    }

    /**
     * Cache whose read lets a live refresh complete before it returns, reproducing a successful
     * refresh that lands while a fallback is reading the cache.
     */
    private static final class LiveRefreshDuringReadCacheManager implements GbCacheManager {
        private final String payload;
        private GBFeaturesRepository repository;
        private boolean liveRefreshDone;

        LiveRefreshDuringReadCacheManager(String payload) {
            this.payload = payload;
        }

        @Override
        public void saveContent(String key, String data) {
        }

        @Override
        public String loadCache(String key) {
            if (!liveRefreshDone) {
                liveRefreshDone = true;
                try {
                    repository.refreshFeatures(RefreshMode.FORCE);
                } catch (FeatureFetchException e) {
                    throw new IllegalStateException(e);
                }
            }
            return payload;
        }

        @Override
        public void clearCache() {
        }

        @Override
        public Long getLastUpdatedMillis(String key) {
            return null;
        }
    }
}
