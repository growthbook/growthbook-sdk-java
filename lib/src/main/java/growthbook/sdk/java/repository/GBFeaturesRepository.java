package growthbook.sdk.java.repository;

import static growthbook.sdk.java.constants.SDKConstants.Endpoints.DEFAULT_API_HOST;
import static growthbook.sdk.java.constants.SDKConstants.Endpoints.FEATURES_ENDPOINT_PATH;
import static growthbook.sdk.java.constants.SDKConstants.Endpoints.FEATURES_ENDPOINT_PATTERN;
import static growthbook.sdk.java.constants.SDKConstants.Endpoints.STREAMING_ENDPOINT_PATH;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import growthbook.sdk.java.callback.FeatureRefreshCallback;
import growthbook.sdk.java.constants.SDKConstants;
import growthbook.sdk.java.exception.FeatureFetchException;
import growthbook.sdk.java.exception.RetryableFeatureFetchException;
import growthbook.sdk.java.featurefetch.FeatureFetchFailureHandler;
import growthbook.sdk.java.featurefetch.FeatureFetchHttpStatus;
import growthbook.sdk.java.featurefetch.FeatureRefreshCacheFreshness;
import growthbook.sdk.java.featurefetch.FeatureRefreshScheduler;
import growthbook.sdk.java.listener.FeatureRefreshListener;
import growthbook.sdk.java.model.Feature;
import growthbook.sdk.java.model.FeatureRefreshSource;
import growthbook.sdk.java.model.FeatureResponseKey;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.model.HttpHeaders;
import growthbook.sdk.java.model.RequestBodyForRemoteEval;
import growthbook.sdk.java.multiusermode.util.TransformationUtil;
import growthbook.sdk.java.remoteeval.RemoteEvalEndpoints;
import growthbook.sdk.java.repository.internal.FeatureRefreshNotifier;
import growthbook.sdk.java.retry.FeatureFetchRetryExecutor;
import growthbook.sdk.java.retry.FeatureFetchRetryPolicy;
import growthbook.sdk.java.sandbox.CacheManagerFactory;
import growthbook.sdk.java.sandbox.CacheMode;
import growthbook.sdk.java.sandbox.GbCacheManager;
import growthbook.sdk.java.util.DecryptionUtils;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import growthbook.sdk.java.sse.SseEventPayloadValidator;
import lombok.Builder;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.sse.EventSource;
import okhttp3.sse.EventSourceListener;
import okhttp3.sse.EventSources;
import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * This class can be created with its `builder()` or constructor.
 * It will fetch the features from the endpoint provided.
 * Initialize with {@link GBFeaturesRepository#initialize()}
 * Get the features JSON with {@link GBFeaturesRepository#getFeaturesJson()}.
 * You would provide the features JSON when creating the {@link GBContext}
 */
@Slf4j
public class GBFeaturesRepository implements IGBFeaturesRepository {
    private static final String ENABLED = "enabled";
    private static final String FILE_NAME = "FEATURE_CACHE.json";
    private static final String CACHE_KEY_PREFIX = "FEATURE_CACHE_";
    public static final String FILE_PATH_FOR_CACHE = "src/main/resources";
    public static final String EMPTY_JSON_OBJECT_STRING = "{}";

    /**
     * Process-shared cache coordinator (payload store + single-flight de-duplication + settings) for
     * repositories that opt in via {@code sharedCacheEnabled}. The singleton lets instances configured
     * with the same key share one cached entry and collapse concurrent cold starts to a single fetch.
     */
    private static final SharedFeatureCache SHARED_CACHE = SharedFeatureCache.SHARED;
    private static final ThreadFactory SSE_RETRY_THREAD_FACTORY = runnable -> {
        Thread thread = new Thread(runnable, "growthbook-sse-retry");
        thread.setDaemon(true);
        return thread;
    };
    private static final ThreadFactory POLL_THREAD_FACTORY = runnable -> {
        Thread thread = new Thread(runnable, "growthbook-feature-poll");
        thread.setDaemon(true);
        return thread;
    };

    /**
     * Thread-safe LRU cache with max 100 entries to prevent unbounded growth
     */
    private final LruETagCache eTagCache = new LruETagCache(100);

    /**
     * The ETag last cached in {@link #eTagCache} together with the raw body it was issued for: the payload
     * a 304 for that ETag confirms. Replaced as one pair, and only after the body has been read and applied,
     * so the ETag never runs ahead of its payload. Kept only while the shared cache applies; null until a
     * response with an ETag has been applied.
     */
    @Nullable
    private volatile ETaggedPayload eTagConfirmedPayload;

    /**
     * Endpoint for GET request
     */
    @Getter
    private final String featuresEndpoint;

    private final String cacheKey;

    /**
     * Endpoint for SSE request
     */
    @Getter
    private final String eventsEndpoint;

    /**
     * Strategy for building url
     */
    @Getter
    private volatile FeatureRefreshStrategy refreshStrategy;

    /**
     * @deprecated Use decryptionKey instead.
     */
    @Nullable
    @Deprecated
    private final String encryptionKey;

    /**
     * The key used to decrypt encrypted features from the API
     */
    @Nullable
    @Getter
    private final String decryptionKey;

    /**
     * The standard cache TTL to use (60 seconds)
     */
    @Getter
    private final Integer swrTtlSeconds;

    /**
     * Optional minimum interval between non-forced feature refreshes.
     */
    @Nullable
    @Getter
    private final Duration backgroundFetchInterval;

    /**
     * Bounded retry policy for feature fetch requests.
     */
    @Getter
    private final FeatureFetchRetryPolicy retryPolicy;

    private final FeatureFetchRetryExecutor featureFetchRetryExecutor;
    private final FeatureRefreshScheduler featureRefreshScheduler;

    private final AtomicLong lastSuccessfulFetchAtMillis = new AtomicLong(0);

    private final AtomicReference<Throwable> lastRefreshError = new AtomicReference<>();

    private final AtomicLong lastRefreshErrorAtMillis = new AtomicLong(0);

    private final AtomicLong refreshSuccessCount = new AtomicLong(0);

    private final AtomicLong refreshFailureCount = new AtomicLong(0);

    private final AtomicLong refreshConsecutiveFailures = new AtomicLong(0);

    private final AtomicLong lastRefreshFailureAtMillis = new AtomicLong(0);

    private final AtomicReference<Boolean> lastRefreshLoadedFromCache = new AtomicReference<>();

    private final AtomicBoolean hasFeatureData = new AtomicBoolean(false);

    /**
     * Seconds after that cache is expired.
     *
     * <p>Kept private and read through {@link #getExpiresAt()}: a Lombok getter here would expose
     * the {@code AtomicLong} itself and change the public return type, which is a compatibility
     * break the atomic was never meant to cause.
     */
    private final AtomicLong expiresAt = new AtomicLong(0);

    /**
     * @return the epoch second at which the cached payload expires, or {@code null} before the
     * first successful refresh has set it
     */
    @Nullable
    public Long getExpiresAt() {
        long value = this.expiresAt.get();
        return value == 0 ? null : value;
    }

    /**
     * Http request client for send GET request
     */
    private final OkHttpClient okHttpClient;

    /**
     * Whether {@link #okHttpClient} was created by this repository (and may therefore be fully released
     * on {@link #shutdown()}). A caller-supplied client — even after {@code newBuilder()} reconfiguration,
     * which shares the original's dispatcher and connection pool — is never shut down here, as the caller
     * owns its lifecycle.
     */
    private final boolean ownsHttpClient;

    /**
     * Http request client for establish SSE connection
     */
    private final AtomicReference<OkHttpClient> sseHttpClient = new AtomicReference<>(null);

    /**
     * Legacy callbacks for getting updates when features are refreshed.
     * CopyOnWriteArrayList: registration/clearing happens on caller threads while
     * the poll/SSE/retry background threads iterate the list during dispatch.
     *
     * @deprecated Use {@link #addFeatureRefreshListener(FeatureRefreshListener)}.
     */
    @Deprecated
    private final CopyOnWriteArrayList<FeatureRefreshCallback> refreshCallbacks = new CopyOnWriteArrayList<>();

    /**
     * Metadata-only listeners used by the feature refresh listener API.
     */
    private final FeatureRefreshNotifier featureRefreshNotifier = new FeatureRefreshNotifier(this::getActiveFeatureCount, () -> this.refreshStrategy);

    /**
     * Flag to know whether GBFeatureRepository is initialized
     */
    private AtomicBoolean initialized = new AtomicBoolean(false);

    /**
     * Flag to know whether sse connection is allowed
     */
    private AtomicBoolean sseAllowed = new AtomicBoolean(false);

    @Nullable
    private volatile Request sseRequest = null;

    private final AtomicReference<EventSource> sseEventSource = new AtomicReference<>(null);

    /**
     * The current features payload — raw JSON and parsed forms captured together
     * from one successful refresh and swapped atomically, so readers can never
     * observe features from one payload paired with saved groups from another.
     */
    private final AtomicReference<FeatureSnapshot> snapshot = new AtomicReference<>(FeatureSnapshot.EMPTY);

    /**
     * The current features payload as one immutable snapshot. Prefer this over the
     * individual getters when consuming more than one part of the payload.
     *
     * @return the snapshot from the most recent successful refresh
     */
    public FeatureSnapshot getFeatureSnapshot() {
        return this.snapshot.get();
    }

    /**
     * Allows you to get the saved groups JSON from the provided {@link GBFeaturesRepository#getFeaturesEndpoint()}.
     * You must call {@link GBFeaturesRepository#initialize()} before calling this method
     * or your saved groups would not have loaded.
     *
     * @return saved groups JSON string
     */
    @Nullable
    public String getSavedGroupsJson() {
        return this.snapshot.get().getSavedGroupsJson();
    }

    /**
     * Allows you to get the features JSON from the provided {@link GBFeaturesRepository#getFeaturesEndpoint()}.
     * You must call {@link GBFeaturesRepository#initialize()} before calling this method
     * or your features would not have loaded.
     *
     * @return feature data JSON in a type of String. Handle refresh strategy
     */
    public String getFeaturesJson() {
        return this.snapshot.get().getFeaturesJson();
    }

    /**
     * Keys are unique identifiers for the features and the values are Feature objects.
     * Feature definitions - To be pulled from API / Cache
     *
     * @return parsed feature definitions
     */
    public Map<String, Feature<?>> getParsedFeatures() {
        return this.snapshot.get().getParsedFeatures();
    }

    public JsonObject getParsedSavedGroups() {
        return this.snapshot.get().getParsedSavedGroups();
    }

    /**
     * CachingManger allows to cache features data to file
     */
    private final AtomicReference<GbCacheManager> cacheManager = new AtomicReference<>(null);

    /**
     * Flag that enable CachingManager
     */
    private final boolean isCacheDisabled;

    /**
     * When true, this repository participates in the process-shared payload cache (see
     * {@link SharedPayloadCache}). Opt-in; defaults to false so the per-instance caching behavior is
     * unchanged. Honored only on the {@link FeatureRefreshStrategy#STALE_WHILE_REVALIDATE} features-GET path.
     *
     * <p>The shared cache serves and de-duplicates the initial load in {@code initialize()} and the
     * background revalidation of a stale entry. Later refreshes (polling, the refresh after the TTL, manual
     * {@code refreshFeatures}) still fetch per instance and publish their result to the shared entry.
     *
     * <p>Set it on a {@code GBFeaturesRepository} built by the caller, for example for {@code GrowthBook}
     * instances created per request. {@code GrowthBookClient} builds its own repository and does not
     * enable it.
     *
     * <p>The shared entry is keyed by {@code (apiHost, clientKey)} together with a fingerprint of the
     * {@code decryptionKey} (see {@link SharedFeatureCache#deriveKey}), so instances that would receive a
     * different payload never share; only instances that agree on all of these reuse one entry.
     *
     * <p>When a stale entry is served, its background revalidation runs through the normal refresh path
     * and is therefore subject to {@link #backgroundFetchInterval}: if that throttle is set and still
     * active, the immediate revalidation is skipped and the entry refreshes on the next poll instead.
     */
    private final boolean sharedCacheEnabled;

    /**
     * Key for the shared payload cache: the features endpoint (which encodes {@code (apiHost, clientKey)})
     * plus a fingerprint of the {@code decryptionKey}. See {@link SharedFeatureCache#deriveKey}.
     */
    private final String sharedCacheKey;

    /**
     * Request body for that be sent with POST request for remote eval feature
     */
    @Nullable
    @Getter
    private final RequestBodyForRemoteEval requestBodyForRemoteEval;

    /**
     * Endpoint for POST request
     */
    @Getter
    private final String remoteEvalEndPoint;

    // Getter for deprecated encryptionKey
    @Deprecated
    @Nullable
    public String getEncryptionKey() {
        return encryptionKey;
    }

    /**
     * Create a new GBFeaturesRepository
     *
     * @param apiHost       The GrowthBook API host (default: <a href="https://cdn.growthbook.io">...</a>)
     * @param clientKey     Your client ID, e.g. sdk-abc123
     * @param encryptionKey optional key for decrypting encrypted payload
     * @param swrTtlSeconds How often the cache should be invalidated when using {@link FeatureRefreshStrategy#STALE_WHILE_REVALIDATE} (default: 60)
     */
    //@Builder
    @Deprecated
    public GBFeaturesRepository(
            @Nullable String apiHost,
            String clientKey,
            @Deprecated @Nullable String encryptionKey,
            @Nullable FeatureRefreshStrategy refreshStrategy,
            @Nullable Integer swrTtlSeconds
    ) {
        this(apiHost, clientKey, encryptionKey, refreshStrategy, swrTtlSeconds, null, null, null, null);
    }

    /**
     * New constructor that support payload for remote eval
     *
     * @param apiHost                  The GrowthBook API host (default: <a href="https://cdn.growthbook.io">...</a>)
     * @param clientKey                Your client ID, e.g. sdk-abc123
     * @param encryptionKey            optional key for decrypting encrypted payload
     * @param refreshStrategy          Strategy for building url
     * @param swrTtlSeconds            How often the cache should be invalidated when using {@link FeatureRefreshStrategy#STALE_WHILE_REVALIDATE} (default: 60)
     * @param requestBodyForRemoteEval Payload that would be sent with POST request when repository configure with Remote evalStrategy  {@link FeatureRefreshStrategy#REMOTE_EVAL_STRATEGY} (default: 60)
     */
    public GBFeaturesRepository(
            @Nullable String apiHost,
            String clientKey,
            @Deprecated @Nullable String encryptionKey,
            @Nullable FeatureRefreshStrategy refreshStrategy,
            @Nullable Integer swrTtlSeconds,
            @Nullable RequestBodyForRemoteEval requestBodyForRemoteEval
    ) {
        this(apiHost, clientKey, encryptionKey, refreshStrategy, swrTtlSeconds, null, null, requestBodyForRemoteEval, null);
    }

    public GBFeaturesRepository(
            @Nullable String apiHost,
            String clientKey,
            @Deprecated @Nullable String encryptionKey,
            @Nullable FeatureRefreshStrategy refreshStrategy,
            @Nullable Integer swrTtlSeconds,
            @Nullable Boolean isCacheDisabled
    ) {
        this(apiHost, clientKey, encryptionKey, refreshStrategy, swrTtlSeconds, null, null, isCacheDisabled, null, null);
    }

    /**
     * New constructor that explicitly supports decryptionKey.
     */
    public GBFeaturesRepository(
            @Nullable String apiHost,
            String clientKey,
            @Deprecated @Nullable String encryptionKey,
            @Nullable FeatureRefreshStrategy refreshStrategy,
            @Nullable Integer swrTtlSeconds,
            @Nullable OkHttpClient okHttpClient,
            @Nullable String decryptionKey,
            @Nullable Boolean isCacheDisabled,
            @Nullable RequestBodyForRemoteEval requestBodyForRemoteEval,
            @Nullable GbCacheManager cacheManager
    ) {
        this(
                apiHost,
                clientKey,
                encryptionKey,
                refreshStrategy,
                swrTtlSeconds,
                okHttpClient,
                decryptionKey,
                isCacheDisabled,
                requestBodyForRemoteEval,
                cacheManager,
                null,
                null,
                null
        );
    }

    public GBFeaturesRepository(
            @Nullable String apiHost,
            String clientKey,
            @Deprecated @Nullable String encryptionKey,
            @Nullable FeatureRefreshStrategy refreshStrategy,
            @Nullable Integer swrTtlSeconds,
            @Nullable OkHttpClient okHttpClient,
            @Nullable String decryptionKey,
            @Nullable Boolean isCacheDisabled,
            @Nullable RequestBodyForRemoteEval requestBodyForRemoteEval,
            @Nullable GbCacheManager cacheManager,
            @Nullable Duration backgroundFetchInterval,
            @Nullable FeatureFetchRetryPolicy retryPolicy
    ) {
        this(apiHost, clientKey, (decryptionKey != null) ? decryptionKey : encryptionKey,
                refreshStrategy,
                swrTtlSeconds,
                okHttpClient,
                isCacheDisabled,
                (requestBodyForRemoteEval != null) ? requestBodyForRemoteEval : new RequestBodyForRemoteEval(),
                cacheManager,
                backgroundFetchInterval,
                retryPolicy
        );
    }

    /**
     * Builder-backed constructor. Adds the opt-in {@code sharedCacheEnabled} flag on top of the
     * positional constructor above; {@code GBFeaturesRepository.builder()} is generated from here.
     */
    @Builder
    public GBFeaturesRepository(
            @Nullable String apiHost,
            String clientKey,
            @Deprecated @Nullable String encryptionKey,
            @Nullable FeatureRefreshStrategy refreshStrategy,
            @Nullable Integer swrTtlSeconds,
            @Nullable OkHttpClient okHttpClient,
            @Nullable String decryptionKey,
            @Nullable Boolean isCacheDisabled,
            @Nullable RequestBodyForRemoteEval requestBodyForRemoteEval,
            @Nullable GbCacheManager cacheManager,
            @Nullable Duration backgroundFetchInterval,
            @Nullable FeatureFetchRetryPolicy retryPolicy,
            @Nullable Boolean sharedCacheEnabled
    ) {
        this(apiHost, clientKey, (decryptionKey != null) ? decryptionKey : encryptionKey,
                refreshStrategy,
                swrTtlSeconds,
                okHttpClient,
                isCacheDisabled,
                (requestBodyForRemoteEval != null) ? requestBodyForRemoteEval : new RequestBodyForRemoteEval(),
                cacheManager,
                backgroundFetchInterval,
                retryPolicy,
                sharedCacheEnabled != null && sharedCacheEnabled
        );
    }

    /**
     * Create a new GBFeaturesRepository
     *
     * @param apiHost                  The GrowthBook API host (default: <a href="https://cdn.growthbook.io">...</a>)
     * @param clientKey                Your client ID, e.g. sdk-abc123
     * @param decryptionKey            optional key for decrypting encrypted payload
     * @param swrTtlSeconds            How often the cache should be invalidated when using {@link FeatureRefreshStrategy#STALE_WHILE_REVALIDATE} (default: 60)
     * @param okHttpClient             HTTP client (optional)
     * @param isCacheDisabled          Parameter to disable or enable caching in project
     * @param requestBodyForRemoteEval Payload that would be sent with POST request when repository configure with Remote evalStrategy {@link FeatureRefreshStrategy#REMOTE_EVAL_STRATEGY}
     */
    public GBFeaturesRepository(
            @Nullable String apiHost,
            String clientKey,
            @Nullable String decryptionKey,
            @Nullable FeatureRefreshStrategy refreshStrategy,
            @Nullable Integer swrTtlSeconds,
            @Nullable OkHttpClient okHttpClient,
            @Nullable Boolean isCacheDisabled,
            @Nullable RequestBodyForRemoteEval requestBodyForRemoteEval,
            @Nullable GbCacheManager cacheManager
    ) {
        this(
                apiHost,
                clientKey,
                decryptionKey,
                refreshStrategy,
                swrTtlSeconds,
                okHttpClient,
                isCacheDisabled,
                requestBodyForRemoteEval,
                cacheManager,
                null,
                null
        );
    }

    public GBFeaturesRepository(
            @Nullable String apiHost,
            String clientKey,
            @Nullable String decryptionKey,
            @Nullable FeatureRefreshStrategy refreshStrategy,
            @Nullable Integer swrTtlSeconds,
            @Nullable OkHttpClient okHttpClient,
            @Nullable Boolean isCacheDisabled,
            @Nullable RequestBodyForRemoteEval requestBodyForRemoteEval,
            @Nullable GbCacheManager cacheManager,
            @Nullable Duration backgroundFetchInterval,
            @Nullable FeatureFetchRetryPolicy retryPolicy
    ) {
        this(apiHost, clientKey, decryptionKey, refreshStrategy, swrTtlSeconds, okHttpClient,
                isCacheDisabled, requestBodyForRemoteEval, cacheManager, backgroundFetchInterval,
                retryPolicy, false);
    }

    /**
     * Terminal constructor. All public constructors and the builder funnel here; it is the single
     * place that assigns final fields, including the opt-in {@code sharedCacheEnabled} flag.
     */
    private GBFeaturesRepository(
            @Nullable String apiHost,
            String clientKey,
            @Nullable String decryptionKey,
            @Nullable FeatureRefreshStrategy refreshStrategy,
            @Nullable Integer swrTtlSeconds,
            @Nullable OkHttpClient okHttpClient,
            @Nullable Boolean isCacheDisabled,
            @Nullable RequestBodyForRemoteEval requestBodyForRemoteEval,
            @Nullable GbCacheManager cacheManager,
            @Nullable Duration backgroundFetchInterval,
            @Nullable FeatureFetchRetryPolicy retryPolicy,
            boolean sharedCacheEnabled
    ) {
        this.isCacheDisabled = isCacheDisabled != null && isCacheDisabled; // cache enable by default
        if (clientKey == null) throw new IllegalArgumentException("clientKey cannot be null");
        if (backgroundFetchInterval != null && backgroundFetchInterval.isNegative()) {
            throw new IllegalArgumentException("backgroundFetchInterval must not be negative");
        }

        // Set the defaults when the user does not provide them
        if (apiHost == null) {
            apiHost = DEFAULT_API_HOST;
        }
        this.refreshStrategy = refreshStrategy == null ? FeatureRefreshStrategy.STALE_WHILE_REVALIDATE : refreshStrategy;

        // Build the endpoints from the apiHost and clientKey
        this.featuresEndpoint = apiHost + FEATURES_ENDPOINT_PATH + clientKey;
        this.eventsEndpoint = apiHost + STREAMING_ENDPOINT_PATH + clientKey;
        this.remoteEvalEndPoint = RemoteEvalEndpoints.evalEndpoint(apiHost, clientKey);
        this.cacheKey = buildCacheKey(this.featuresEndpoint);

        this.encryptionKey = decryptionKey;
        this.decryptionKey = decryptionKey;

        this.swrTtlSeconds = swrTtlSeconds == null ? SDKConstants.DEFAULT_SWR_TTL_SECONDS : swrTtlSeconds;
        this.backgroundFetchInterval = backgroundFetchInterval;
        this.retryPolicy = retryPolicy == null ? new FeatureFetchRetryPolicy() : retryPolicy;
        this.featureFetchRetryExecutor = new FeatureFetchRetryExecutor(this.retryPolicy);
        this.featureRefreshScheduler = new FeatureRefreshScheduler();
        this.requestBodyForRemoteEval = requestBodyForRemoteEval != null ? requestBodyForRemoteEval : new RequestBodyForRemoteEval();
        this.refreshExpiresAt();

        // Use provided OkHttpClient or create a new one
        if (okHttpClient == null) {
            this.okHttpClient = this.initializeHttpClient();
            this.ownsHttpClient = true;
        } else {
            this.okHttpClient = okHttpClient;
            this.ownsHttpClient = false;
        }
        if (!this.isCacheDisabled) {
            this.cacheManager.set(cacheManager != null ? cacheManager : createCacheManager());
        }
        this.sharedCacheEnabled = sharedCacheEnabled;
        this.sharedCacheKey = SharedFeatureCache.deriveKey(this.featuresEndpoint, this.decryptionKey, Collections.emptyMap());
    }

    private static String buildCacheKey(String featuresEndpoint) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(featuresEndpoint.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                hex.append(Character.forDigit((hash[i] >> 4) & 0xF, 16));
                hex.append(Character.forDigit(hash[i] & 0xF, 16));
            }
            return CACHE_KEY_PREFIX + hex + ".json";
        } catch (NoSuchAlgorithmException e) {
            return FILE_NAME;
        }
    }

    public void setCacheManager(GbCacheManager cacheManager) {
        if (!isCacheDisabled) {
            this.cacheManager.set(cacheManager);
        } else {
            log.warn("Cache is disabled. Please enable it and set the CacheManager");
        }
    }

    public long getLastSuccessfulFetchAtMillis() {
        return this.lastSuccessfulFetchAtMillis.get();
    }

    @Override
    @Nullable
    public Throwable getLastRefreshError() {
        return this.lastRefreshError.get();
    }

    @Override
    public long getLastRefreshErrorAtMillis() {
        return this.lastRefreshErrorAtMillis.get();
    }

    public boolean hasFeatureData() {
        return this.hasFeatureData.get();
    }

    public boolean isCacheDisabled() {
        return this.isCacheDisabled;
    }

    @Nullable
    public Long getCacheLastUpdatedMillis() {
        return readCacheLastUpdatedMillis();
    }

    public boolean isSseAllowed() {
        return this.sseAllowed.get();
    }

    public boolean isSseConnected() {
        return this.sseConnected.get() && !this.shuttingDown.get();
    }

    public int getSseRetryAttempts() {
        return this.sseRetryAttempts.get();
    }

    @Override
    public long getRefreshSuccessCount() {
        return this.refreshSuccessCount.get();
    }

    @Override
    public long getRefreshFailureCount() {
        return this.refreshFailureCount.get();
    }

    @Override
    public long getRefreshConsecutiveFailureCount() {
        return this.refreshConsecutiveFailures.get();
    }

    @Override
    public long getLastRefreshFailureAtMillis() {
        return this.lastRefreshFailureAtMillis.get();
    }

    @Override
    @Nullable
    public Boolean getLastRefreshLoadedFromCache() {
        return this.lastRefreshLoadedFromCache.get();
    }

    /**
     * Subscribe to feature refresh events
     * This callback is called when the features are successfully refreshed or there is an error when refreshing.
     * This is called even if the features have not changed.
     *
     * @param callback This callback will be called when features are refreshed
     * @deprecated Use {@link #addFeatureRefreshListener(FeatureRefreshListener)}.
     */
    @Deprecated
    @Override
    public void onFeaturesRefresh(FeatureRefreshCallback callback) {
        if (callback == null) {
            return;
        }
        this.refreshCallbacks.addIfAbsent(callback);
    }

    /**
     * Registers a listener notified after every refresh attempt, successful or failed.
     *
     * <p><b>Threading:</b> repository-level listeners run <em>synchronously on the thread that
     * performed the refresh</em> — the polling scheduler, the SSE event thread, or whichever thread
     * called {@link #refreshFeatures()}. A slow listener therefore delays the next refresh, and a
     * listener that blocks stalls feature updates entirely. Keep the callback short, or hand the
     * event off to your own executor.
     *
     * <p>Listeners registered through
     * {@code GrowthBookClient.addFeatureRefreshListener(FeatureRefreshListener)} do not have this
     * constraint: the client dispatches them on a dedicated daemon thread (or on the executor
     * supplied via {@code Options.featureRefreshListenerExecutor}).
     *
     * <p>A listener that throws is logged and skipped; the remaining listeners still run.
     *
     * @param listener listener to register; {@code null} is ignored
     */
    public void addFeatureRefreshListener(FeatureRefreshListener listener) {
        if (listener != null) {
            this.featureRefreshNotifier.add(listener);
        }
    }

    public void removeFeatureRefreshListener(FeatureRefreshListener listener) {
        if (listener != null) {
            this.featureRefreshNotifier.remove(listener);
        }
    }

    /**
     * @deprecated Use listener-specific unsubscription with
     * {@link #removeFeatureRefreshListener(FeatureRefreshListener)} where available.
     */
    @Deprecated
    @Override
    public void clearCallbacks() {
        this.refreshCallbacks.clear();
    }

    private GbCacheManager createCacheManager() {
        try {
            return CacheManagerFactory.create(CacheMode.AUTO, null);
        } catch (Exception e) {
            log.warn("Cache Manager creation failed", e);
            return null;
        }
    }

    // Scheduled polling (non-SSE) drives refresh for STALE_WHILE_REVALIDATE strategy
    private final AtomicReference<ScheduledExecutorService> pollScheduler = new AtomicReference<>(null);
    private Supplier<ScheduledExecutorService> pollSchedulerFactory =
            () -> Executors.newSingleThreadScheduledExecutor(POLL_THREAD_FACTORY);
    private final AtomicBoolean polling = new AtomicBoolean(false);
    private volatile ScheduledExecutorService sseRetryScheduler;
    private final AtomicBoolean sseReconnectScheduled = new AtomicBoolean(false);
    private final AtomicBoolean sseConnected = new AtomicBoolean(false);
    private final AtomicInteger sseRetryAttempts = new AtomicInteger(0);
    /** Attempt number whose delay applies when reconnecting after an opened stream ends. */
    private static final int FIRST_RETRY_ATTEMPT = 2;
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);
    private final Object initLock = new Object();

    /**
     * Overrides the scheduler backing {@link FeatureRefreshStrategy#STALE_WHILE_REVALIDATE} polling.
     * Package-private seam for deterministic tests; invoke before {@link #initialize()} so the
     * supplied scheduler is in place when polling is scheduled. The default factory produces a named
     * daemon thread via {@code POLL_THREAD_FACTORY}.
     */
    void setPollSchedulerFactory(Supplier<ScheduledExecutorService> pollSchedulerFactory) {
        this.pollSchedulerFactory = Objects.requireNonNull(pollSchedulerFactory, "pollSchedulerFactory");
    }

    private void schedulePolling() {
        if (this.refreshStrategy == FeatureRefreshStrategy.SERVER_SENT_EVENTS) {
            return;
        }

        ScheduledExecutorService newScheduler = this.pollSchedulerFactory.get();
        if (!pollScheduler.compareAndSet(null, newScheduler)) {
            newScheduler.shutdown();
            return;
        }
        newScheduler.scheduleWithFixedDelay(this::pollOnceSafe, this.swrTtlSeconds, this.swrTtlSeconds, TimeUnit.SECONDS);
    }

    private void pollOnceSafe() {
        if (!polling.compareAndSet(false, true)) return;

        // call the features API.
        long started = System.currentTimeMillis();
        try {
            log.debug("GrowthBook Features Refresh polling starts");
            refreshFeatures(RefreshMode.DEFAULT, FeatureRefreshSource.POLLING);
        } catch (Exception e) {
            log.error("Features Refresh polling failed.", e);
        } finally {
            log.debug("GrowthBook Features Refresh polling ends in ({} ms)", System.currentTimeMillis() - started);
            polling.set(false);
        }
    }

    @Override
    public void initialize() throws FeatureFetchException {
        initialize(false);
    }

    @Override
    public void initialize(Boolean retryOnFailure) throws FeatureFetchException {
        if (this.initialized.get()) return;

        // Serialize initialization and only mark the repository initialized AFTER the first
        // successful fetch completes, so getInitialized() never reports "ready" while features are
        // still being loaded. On failure the flag stays false and a later call can retry.
        synchronized (this.initLock) {
            if (this.initialized.get()) return;

            switch (this.refreshStrategy) {
                case STALE_WHILE_REVALIDATE:
                    initialRefresh(FeatureRefreshSource.INITIALIZATION);
                    schedulePolling();
                    break;

                case SERVER_SENT_EVENTS:
                    refreshFeatures(RefreshMode.DEFAULT, FeatureRefreshSource.INITIALIZATION);
                    initializeSSE(retryOnFailure);
                    break;

                case REMOTE_EVAL_STRATEGY:
                    fetchForRemoteEval(this.requestBodyForRemoteEval, FeatureRefreshSource.REMOTE_EVALUATION);
                    break;
            }

            this.initialized.set(true);
        }
    }

    /**
     * @return whether the repository has been initialized
     */
    public Boolean getInitialized() {
        return this.initialized.get();
    }

    /**
     * @return the cache manager, or {@code null} when caching is disabled
     */
    @Nullable
    public GbCacheManager getCacheManager() {
        return this.cacheManager.get();
    }

    private void initializeSSE(Boolean retryOnFailure) {
        if (!this.sseAllowed.get()) {
            log.info("\nFalling back to stale-while-revalidate refresh strategy. 'X-Sse-Support: enabled' not present on resource returned at {}", this.featuresEndpoint);
            this.refreshStrategy = FeatureRefreshStrategy.STALE_WHILE_REVALIDATE;
        }

        createEventSourceListenerAndStartListening(retryOnFailure);
    }

    /**
     * Creates an SSE HTTP client if null.
     * Creates and enqueues a new asynchronous request to the events' endpoint.
     * Assigns a close listener to recreate the connection.
     */
    private void createEventSourceListenerAndStartListening(Boolean retryOnFailure) {
        this.sseConnected.set(false);
        this.sseEventSource.set(null);
        this.sseRequest = null;

        if (this.sseHttpClient.get() == null) {

            OkHttpClient newHttpClient = new OkHttpClient.Builder()
                    .addInterceptor(new GBFeaturesRepositoryRequestInterceptor())
                    .retryOnConnectionFailure(false)
                    .connectTimeout(0, TimeUnit.SECONDS)
                    .readTimeout(0, TimeUnit.SECONDS)
                    .writeTimeout(0, TimeUnit.SECONDS)
                    .build();

            if (!this.sseHttpClient.compareAndSet(null, newHttpClient)) {
                newHttpClient.dispatcher().executorService().shutdown();
            }
        }

        this.sseRequest = new Request.Builder()
                .url(this.eventsEndpoint)
                .header(HttpHeaders.ACCEPT.getHeader(), HttpHeaders.APPLICATION_JSON.getHeader())
                .addHeader(HttpHeaders.ACCEPT.getHeader(), HttpHeaders.SSE_HEADER.getHeader())
                .build();

        AtomicBoolean streamOpened = new AtomicBoolean(false);
        GBEventSourceListener gbEventSourceListener =
                new GBEventSourceListener(
                        new GBEventSourceHandler() {
                            @Override
                            public void onClose(EventSource eventSource) {
                                sseConnected.set(false);
                                eventSource.cancel();
                                onSseStreamClosed(retryOnFailure, streamOpened.get());
                            }

                            @Override
                            public void onFeaturesResponse(String featuresJsonResponse) throws FeatureFetchException {
                                refreshFromJson(featuresJsonResponse, FeatureRefreshSource.SSE);
                                sseRetryAttempts.set(0);
                                sseReconnectScheduled.set(false);
                            }

                            @Override
                            public void onFeaturesUpdated() {
                                onFeaturesUpdatedSignal();
                            }
                        }
                ) {
                    @Override
                    public void onFailure(@NotNull EventSource eventSource, @Nullable Throwable t, @Nullable Response response) {
                        super.onFailure(eventSource, t, response);
                        sseConnected.set(false);
                        eventSource.cancel();
                        onSseStreamFailed(retryOnFailure, streamOpened.get(), t, response);
                    }

                    @Override
                    public void onOpen(@NotNull EventSource eventSource, @NotNull Response response) {
                        super.onOpen(eventSource, response);
                        streamOpened.set(true);
                        sseConnected.set(true);
                        sseRetryAttempts.set(0);
                        sseReconnectScheduled.set(false);
                    }
                };

        this.sseEventSource.set(EventSources
                .createFactory(this.sseHttpClient.get())
                .newEventSource(sseRequest, gbEventSourceListener));
    }

    private void onSseStreamClosed(Boolean retryOnFailure, boolean streamOpened) {
        if (streamOpened) {
            scheduleSseReconnectAfterClose(retryOnFailure, null);
        } else {
            scheduleSseReconnectAfterFailure(retryOnFailure, "stream closed before it was opened");
        }
    }

    /**
     * An I/O error on a stream that had opened is how load balancers and proxies usually end long
     * streams (idle timeout, connection reset), so it is handled like a close. Errors before the
     * stream opened, and non-I/O errors, are failed attempts.
     */
    private void onSseStreamFailed(
            Boolean retryOnFailure,
            boolean streamOpened,
            @Nullable Throwable throwable,
            @Nullable Response response
    ) {
        String cause = describeSseFailure(throwable, response);
        if (streamOpened && throwable instanceof IOException) {
            scheduleSseReconnectAfterClose(retryOnFailure, cause);
        } else {
            scheduleSseReconnectAfterFailure(retryOnFailure, cause);
        }
    }

    /**
     * Reconnects after an opened stream ended, e.g. a proxy enforcing a maximum stream duration.
     * This is routine, so it is not counted as a failed attempt: a clean close is logged at DEBUG,
     * an interruption at INFO with its cause. The reconnect still waits the policy's first retry
     * delay (initial delay capped by max delay) so a server that ends every stream immediately
     * cannot drive a tight reconnect loop.
     *
     * @param interruptionCause cause when the stream was cut by an I/O error, {@code null} for a clean close
     */
    private synchronized void scheduleSseReconnectAfterClose(Boolean retryOnFailure, @Nullable String interruptionCause) {
        String endReason = interruptionCause == null
                ? "stream closed by the server"
                : "stream interrupted (" + interruptionCause + ")";
        if (!tryReserveSseReconnect(retryOnFailure, endReason)) {
            return;
        }

        this.sseRetryAttempts.set(0);
        long delayMillis = reconnectDelayAfterOpenedStreamMillis();
        if (interruptionCause == null) {
            log.debug("SSE stream closed by the server. Reconnecting in {}ms.", delayMillis);
        } else {
            log.info("SSE stream interrupted ({}). Reconnecting in {}ms.", interruptionCause, delayMillis);
        }
        submitSseReconnect(retryOnFailure, delayMillis);
    }

    private long reconnectDelayAfterOpenedStreamMillis() {
        return this.retryPolicy.getDelayMillisBeforeAttempt(FIRST_RETRY_ATTEMPT);
    }

    /**
     * Reconnects after a failed connection attempt, counting it against the retry policy.
     *
     * @param failureCause human-readable cause (HTTP status and/or exception) included in the log
     */
    private synchronized void scheduleSseReconnectAfterFailure(Boolean retryOnFailure, String failureCause) {
        if (!tryReserveSseReconnect(retryOnFailure, "connection failed (" + failureCause + ")")) {
            return;
        }

        int failedConnectionAttempts = this.sseRetryAttempts.incrementAndGet();
        int nextConnectionAttempt = failedConnectionAttempts + 1;
        int maxAttempts = this.retryPolicy.getMaxAttempts();
        if (nextConnectionAttempt > maxAttempts) {
            this.sseRetryAttempts.set(maxAttempts);
            this.sseReconnectScheduled.set(false);
            log.error("SSE connection failed ({}). Retries exhausted after {} attempts.", failureCause, maxAttempts);
            return;
        }

        long delayMillis = this.retryPolicy.getDelayMillisBeforeAttempt(nextConnectionAttempt);
        log.warn(
                "SSE connection failed ({}). Retry attempt {}/{} in {}ms.",
                failureCause,
                nextConnectionAttempt,
                maxAttempts,
                delayMillis
        );
        submitSseReconnect(retryOnFailure, delayMillis);
    }

    /**
     * @param endReason how the stream ended, logged when SSE stops because reconnects are disabled
     * @return whether the caller now owns the single pending reconnect
     */
    private boolean tryReserveSseReconnect(Boolean retryOnFailure, String endReason) {
        if (this.shuttingDown.get()) {
            return false;
        }
        if (!Boolean.TRUE.equals(retryOnFailure)) {
            log.warn("SSE {}. Reconnect on failure is disabled, so SSE updates have stopped.", endReason);
            return false;
        }
        return this.sseReconnectScheduled.compareAndSet(false, true);
    }

    private static String describeSseFailure(@Nullable Throwable throwable, @Nullable Response response) {
        StringBuilder cause = new StringBuilder();
        if (response != null) {
            cause.append("HTTP ").append(response.code());
        }
        if (throwable != null) {
            if (cause.length() > 0) {
                cause.append(", ");
            }
            cause.append(throwable.getClass().getSimpleName());
            if (throwable.getMessage() != null) {
                cause.append(": ").append(throwable.getMessage());
            }
        }
        return cause.length() == 0 ? "unknown cause" : cause.toString();
    }

    /**
     * Caller must hold this instance's monitor, which {@link #shutdown()} also takes before tearing
     * down {@code sseRetryScheduler}.
     */
    private void submitSseReconnect(Boolean retryOnFailure, long delayMillis) {
        if (this.sseRetryScheduler == null || this.sseRetryScheduler.isShutdown()) {
            this.sseRetryScheduler = Executors.newSingleThreadScheduledExecutor(SSE_RETRY_THREAD_FACTORY);
        }
        this.sseRetryScheduler.schedule(() -> {
            this.sseReconnectScheduled.set(false);
            if (this.shuttingDown.get()) {
                return;
            }

            try {
                refreshFeatures(RefreshMode.FORCE);
            } catch (FeatureFetchException e) {
                log.error("Failed to fetch features while reconnecting SSE.", e);
            }
            createEventSourceListenerAndStartListening(retryOnFailure);
        }, delayMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * @return A new {@link OkHttpClient} with an interceptor {@link GBFeaturesRepositoryRequestInterceptor}
     */
    private OkHttpClient initializeHttpClient() {

        return new OkHttpClient.Builder()
                .addInterceptor(new GBFeaturesRepositoryRequestInterceptor())
                .retryOnConnectionFailure(true)
                .build();
    }

    private void refreshExpiresAt() {
        this.expiresAt.set(Instant.now().getEpochSecond() + this.swrTtlSeconds);
    }

    private Boolean isCacheExpired() {
        long now = Instant.now().getEpochSecond();
        return now >= this.expiresAt.get();
    }

    private boolean shouldSkipRefresh(RefreshMode refreshMode) {
        return FeatureRefreshCacheFreshness.shouldSkipRefresh(
                refreshMode == RefreshMode.FORCE,
                this.backgroundFetchInterval,
                this.lastSuccessfulFetchAtMillis::get,
                () -> FeatureRefreshCacheFreshness.timestampMillisOrUnknown(readCacheLastUpdatedMillis()),
                this.hasFeatureData::get,
                this::loadCachedFeaturesIfAvailable
        );
    }

    /**
     * Performs a network request to fetch the features from the GrowthBook API
     * with the provided endpoint.
     * If an encryptionKey is provided, it is assumed the features endpoint is using encrypted features.
     * This method will attempt to decrypt the encrypted features with the provided encryptionKey.
     */
    public void fetchFeatures() throws FeatureFetchException {
        refreshFeatures(RefreshMode.DEFAULT, FeatureRefreshSource.MANUAL);
    }

    public void refreshFeatures() throws FeatureFetchException {
        refreshFeatures(RefreshMode.DEFAULT, FeatureRefreshSource.MANUAL);
    }

    public void refreshFeatures(RefreshMode refreshMode) throws FeatureFetchException {
        refreshFeatures(refreshMode, FeatureRefreshSource.MANUAL);
    }

    private void refreshFeatures(RefreshMode refreshMode, FeatureRefreshSource source) throws FeatureFetchException {
        RefreshMode resolvedRefreshMode = refreshMode == null ? RefreshMode.DEFAULT : refreshMode;
        if (shouldSkipRefresh(resolvedRefreshMode)) {
            log.debug("Skipping feature refresh because cached features are newer than the background fetch interval.");
            return;
        }
        fetchFeaturesWithRetries(resolvedRefreshMode, source);
    }

    public void requestFeatureRefresh(RefreshMode refreshMode) {
        RefreshMode mode = refreshMode == null ? RefreshMode.DEFAULT : refreshMode;
        if (mode == RefreshMode.FORCE) {
            this.featureRefreshScheduler.runInBackground(mode, this::refreshFeatures);
        } else {
            this.featureRefreshScheduler.runNow(mode, this::refreshFeatures);
        }
    }

    /**
     * Fetches a feature payload once into the process-shared cache keyed by {@code (apiHost, clientKey)},
     * so a later {@link GBFeaturesRepository} configured with the same key and
     * {@code sharedCacheEnabled(true)} serves the first request from cache without a network round trip.
     * Concurrent prefetch/initialize calls for the same key collapse to a single fetch.
     *
     * <p>Uses a throwaway {@link FeatureRefreshStrategy#STALE_WHILE_REVALIDATE} repository that is shut
     * down before returning; no polling or streaming is started. The shared cache survives the throwaway.
     * A fresh shared entry is reused unless {@link PrefetchOptions#isSkipCache()} forces a network fetch.
     *
     * @param options identifies the payload to warm; {@code clientKey} is required
     * @throws FeatureFetchException when the warm-up fetch fails
     */
    public static void prefetchPayload(PrefetchOptions options) throws FeatureFetchException {
        if (options == null || options.getClientKey() == null) {
            throw new IllegalArgumentException("clientKey cannot be null");
        }
        GBFeaturesRepository repository = GBFeaturesRepository.builder()
                .apiHost(options.getApiHost())
                .clientKey(options.getClientKey())
                .decryptionKey(options.getDecryptionKey())
                .refreshStrategy(FeatureRefreshStrategy.STALE_WHILE_REVALIDATE)
                .isCacheDisabled(true)
                .sharedCacheEnabled(true)
                .build();
        try {
            repository.loadFromSharedCache(FeatureRefreshSource.INITIALIZATION, false, options.isSkipCache());
        } finally {
            repository.shutdown();
        }
    }

    /**
     * Configures the process-shared payload cache (stale TTL, hard max age, and max entries) for all
     * opted-in repositories, mirroring the JS SDK's {@code configureCache}. Applies to entries evaluated
     * after the call.
     *
     * @param staleTtl   age after which a cached payload is served but revalidated in the background
     * @param maxAge     age after which a cached payload is discarded
     * @param maxEntries maximum number of distinct keys retained (least-recently-stored evicted)
     * @throws NullPointerException     if {@code staleTtl} or {@code maxAge} is null
     * @throws IllegalArgumentException for negative durations or {@code maxEntries < 1}
     */
    public static void configureSharedCache(Duration staleTtl, Duration maxAge, int maxEntries) {
        Objects.requireNonNull(staleTtl, "staleTtl");
        Objects.requireNonNull(maxAge, "maxAge");
        SHARED_CACHE.configure(new SharedPayloadCache.Settings(staleTtl.toMillis(), maxAge.toMillis(), maxEntries));
    }

    private boolean sharedCacheApplicable() {
        return this.sharedCacheEnabled
                && this.sharedCacheKey != null
                && this.refreshStrategy == FeatureRefreshStrategy.STALE_WHILE_REVALIDATE;
    }

    private void initialRefresh(FeatureRefreshSource source) throws FeatureFetchException {
        loadFromSharedCache(source, true, false);
    }

    /**
     * Loads features through the process-shared cache when {@link #sharedCacheApplicable()}, following the
     * JS SDK's stale-while-revalidate read path:
     * <ul>
     *   <li>a {@link SharedPayloadCache.State#FRESH} entry is served with no network call;</li>
     *   <li>a {@link SharedPayloadCache.State#STALE} entry is served immediately when {@code allowStale}
     *       and revalidated in the background;</li>
     *   <li>otherwise a single de-duplicated network fetch runs across concurrent cold starts, and its
     *       payload is shared with the followers.</li>
     * </ul>
     * Falls back to a plain refresh when sharing is off or the shared fetch yields no payload.
     *
     * @param allowStale serve a stale-but-not-expired entry immediately (init) rather than blocking on a
     *                   fresh fetch (prefetch warm-up)
     * @param skipCache  bypass the cache read entirely and force a fetch
     */
    private void loadFromSharedCache(FeatureRefreshSource source, boolean allowStale, boolean skipCache)
            throws FeatureFetchException {
        if (!sharedCacheApplicable()) {
            refreshFeatures(RefreshMode.DEFAULT, source);
            return;
        }

        SharedFeatureCache.Read read = SHARED_CACHE.read(this.sharedCacheKey, allowStale, skipCache);
        if (!read.shouldFetch()) {
            seedFromSharedPayload(read.payload(), source);
            if (read.isStale()) {
                triggerBackgroundSharedReload(source);
            }
            return;
        }

        AtomicBoolean appliedLocally = new AtomicBoolean(false);
        String payload = SHARED_CACHE.runDeduped(
                this.sharedCacheKey, () -> fetchIntoSharedCache(source, skipCache, appliedLocally));

        // The instance that performed the network refresh has already applied the payload to itself.
        // Everyone else — followers that received the leader's payload, and a leader that reused a
        // concurrently-published fresh entry — must apply it now. This is deliberately independent of
        // hasFeatureData, which says only that some features are loaded, not that they are this payload.
        if (!appliedLocally.get()) {
            if (payload != null) {
                seedFromSharedPayload(payload, source);
            } else {
                refreshFeatures(RefreshMode.DEFAULT, source);
            }
        }
    }

    /**
     * Single-flight leader step. Unless {@code skipCache}, re-checks the shared cache — a concurrent
     * leader may have just published a fresh entry, closing the gap between the caller's miss and
     * acquiring the in-flight slot — and reuses it. Otherwise performs the network refresh, which
     * publishes the payload via {@link #onResponseJson} and applies it to this instance; in that case
     * {@code appliedLocally} is set so the caller does not re-seed.
     *
     * <p>Returns a shared payload still within its max age for waiting followers to adopt, or
     * {@code null} when none is — e.g. the network fetch failed and this instance fell back to its own
     * disk cache, leaving the shared entry expired. Returning {@code null} there keeps followers from
     * adopting an expired payload past its max age; each uses its own fallback instead. A successful
     * refresh (re)publishes the entry, so it is within max age and is returned.
     */
    @Nullable
    private String fetchIntoSharedCache(
            FeatureRefreshSource source, boolean skipCache, AtomicBoolean appliedLocally)
            throws FeatureFetchException {
        if (!skipCache && SHARED_CACHE.isFresh(this.sharedCacheKey)) {
            return SHARED_CACHE.peek(this.sharedCacheKey);
        }
        refreshFeatures(RefreshMode.DEFAULT, source);
        appliedLocally.set(true);
        SharedFeatureCache.Read reread = SHARED_CACHE.read(this.sharedCacheKey, true, false);
        return reread.shouldFetch() ? null : reread.payload();
    }

    /**
     * Revalidates a stale shared entry off the caller's thread, mirroring the JS SDK's background reload
     * when serving stale data. Runs on the refresh scheduler's background executor with normal
     * (ETag-aware) refresh semantics; the action is a de-duplicated shared fetch so concurrent stale
     * instances trigger a single network reload.
     *
     * <p>The instance that performs the reload applies the fresh payload to itself via the refresh path.
     * An instance whose reload was de-duplicated onto another leader must adopt the leader's payload
     * here; otherwise it would keep serving the stale flags until its next poll even after the shared
     * entry was refreshed.
     */
    private void triggerBackgroundSharedReload(FeatureRefreshSource source) {
        this.featureRefreshScheduler.runInBackground(mode -> {
            AtomicBoolean appliedLocally = new AtomicBoolean(false);
            String payload = SHARED_CACHE.runDeduped(
                    this.sharedCacheKey,
                    () -> fetchIntoSharedCache(source, false, appliedLocally));
            if (!appliedLocally.get() && payload != null) {
                seedFromSharedPayload(payload, source);
            }
        });
    }

    /**
     * Test hook: clears the process-shared payload cache, resets its settings to defaults, and drops any
     * in-flight fetch state so cases start from a cold, default-configured shared cache.
     */
    static void clearSharedPayloadState() {
        SHARED_CACHE.reset();
    }

    /**
     * Applies a payload obtained from the shared cache to this instance's state without re-fetching.
     * Reuses the cache-load path ({@code isFromCache=true}) so it neither re-publishes to the shared
     * cache nor writes the per-instance file cache; success is reported with {@code loadedFromCache=true}.
     * Notifies both the legacy {@link FeatureRefreshCallback} channel and the modern listener channel so
     * callers that copy flags from the legacy callback receive the shared payload on a cache hit too.
     */
    private void seedFromSharedPayload(String payload, FeatureRefreshSource source) throws FeatureFetchException {
        long startedAtNanos = System.nanoTime();
        boolean featuresChanged = onResponseJson(payload, true);
        this.lastSuccessfulFetchAtMillis.set(System.currentTimeMillis());
        recordRefreshSuccess(true);
        this.onRefreshSuccess(getFeaturesJson());
        this.featureRefreshNotifier.notifySuccess(
                source,
                featuresChanged,
                true,
                FeatureRefreshNotifier.elapsedMillis(startedAtNanos)
        );
    }

    private void fetchFeaturesWithRetries(RefreshMode refreshMode, FeatureRefreshSource source) throws FeatureFetchException {
        long startedAtNanos = System.nanoTime();
        Optional<FeatureFetchException> failure = this.featureFetchRetryExecutor.execute(() ->
                fetchFeaturesOnce(refreshMode, source, startedAtNanos)
        );

        if (failure.isPresent()) {
            handleFetchFailure(failure.get(), source, startedAtNanos);
        }
    }

    private void fetchFeaturesOnce(
            RefreshMode refreshMode,
            FeatureRefreshSource source,
            long startedAtNanos
    ) throws FeatureFetchException {
        if (this.featuresEndpoint == null) {
            throw new IllegalArgumentException("features endpoint cannot be null");
        }

        Request.Builder requestBuilder = new Request.Builder()
                .url(this.featuresEndpoint);

        if (this.featuresEndpoint.matches(FEATURES_ENDPOINT_PATTERN)) {
            if (refreshMode == RefreshMode.FORCE) {
                requestBuilder.header(HttpHeaders.CACHE_CONTROL.getHeader(), "no-cache");
            } else {
                String cacheETag = eTagCache.get(this.featuresEndpoint);
                if (cacheETag != null) {
                    requestBuilder.addHeader(HttpHeaders.IF_NONE_MATCH.getHeader(), cacheETag);
                }
                requestBuilder.header(HttpHeaders.CACHE_CONTROL.getHeader(), "max-age=" + this.swrTtlSeconds);
            }
        }
        Request request = requestBuilder.build();

        try (Response response = this.okHttpClient.newCall(request).execute()) {
            String sseSupportHeader = response.header(HttpHeaders.X_SSE_SUPPORT.getHeader());
            this.sseAllowed.set(Objects.equals(sseSupportHeader, ENABLED));

            this.onSuccess(response, source, startedAtNanos);
        } catch (IOException e) {
            log.error(e.getMessage(), e);
            throw new RetryableFeatureFetchException(
                    FeatureFetchException.FeatureFetchErrorCode.NO_RESPONSE_ERROR,
                    e.getMessage(),
                    e
            );
        }
    }

    private void handleFetchFailure(
            FeatureFetchException failure,
            FeatureRefreshSource source,
            long startedAtNanos
    ) throws FeatureFetchException {
        boolean hadFeatureData = this.hasFeatureData.get();
        Throwable eventError = failure.getCause() == null ? failure : failure.getCause();
        recordRefreshError(failure);
        // Whether the cached payload actually changed the held snapshot, which is not the same
        // question as whether a payload was loaded: a cache holding the same definitions as the
        // starting snapshot loads successfully while changing nothing.
        AtomicBoolean cachedFeaturesChanged = new AtomicBoolean(false);
        FeatureFetchFailureHandler.handle(
                failure,
                this::onRefreshFailed,
                this.hasFeatureData::get,
                () -> loadCachedFeaturesIfAvailable(cachedFeaturesChanged)
        );
        boolean loadedFromCache = !hadFeatureData && this.hasFeatureData.get();
        recordRefreshFailure(loadedFromCache);
        this.featureRefreshNotifier.notifyFailure(
                eventError,
                source,
                loadedFromCache && cachedFeaturesChanged.get(),
                loadedFromCache,
                FeatureRefreshNotifier.elapsedMillis(startedAtNanos)
        );
    }

    @Nullable
    private Long readCacheLastUpdatedMillis() {
        GbCacheManager manager = this.cacheManager.get();
        if (this.isCacheDisabled || manager == null) {
            return null;
        }

        try {
            return manager.getLastUpdatedMillis(this.cacheKey);
        } catch (RuntimeException cacheException) {
            log.warn("Failed to read the feature cache timestamp.", cacheException);
            return null;

        }
    }

    @Nullable
    private String loadCachedPayload(GbCacheManager manager) {
        return manager.loadCache(this.cacheKey);
    }

    private boolean loadCachedFeaturesIfAvailable() {
        return loadCachedFeaturesIfAvailable(new AtomicBoolean());
    }

    /**
     * Loads the cached payload when one is available.
     *
     * @param featuresChangedOut set to whether the cached payload differs from the snapshot already
     *                           held. {@code onResponseJson} computes this, and discarding it would
     *                           force callers to infer "changed" from "loaded" — which is wrong for
     *                           a cache whose definitions match the current snapshot.
     * @return whether feature data is available after the attempt
     */
    private boolean loadCachedFeaturesIfAvailable(AtomicBoolean featuresChangedOut) {
        GbCacheManager manager = this.cacheManager.get();
        if (this.isCacheDisabled || manager == null) {
            return false;
        }

        try {
            String cachedData = loadCachedPayload(manager);
            if (cachedData == null || cachedData.trim().isEmpty()) {
                return false;
            }
            featuresChangedOut.set(onResponseJson(cachedData, true));
            return this.hasFeatureData.get();
        } catch (Exception cacheException) {
            log.warn("Failed to load cached features.", cacheException);
            return false;
        }
    }

    private void recordRefreshError(Throwable throwable) {
        Throwable error = throwable == null
                ? new FeatureFetchException(FeatureFetchException.FeatureFetchErrorCode.UNKNOWN)
                : throwable;
        this.lastRefreshError.set(error);
        this.lastRefreshErrorAtMillis.set(System.currentTimeMillis());
    }

    private void recordRefreshSuccess(boolean loadedFromCache) {
        this.refreshSuccessCount.incrementAndGet();
        this.refreshConsecutiveFailures.set(0);
        this.lastRefreshLoadedFromCache.set(loadedFromCache);
    }

    private void recordRefreshFailure(boolean loadedFromCache) {
        this.refreshFailureCount.incrementAndGet();
        this.refreshConsecutiveFailures.incrementAndGet();
        this.lastRefreshFailureAtMillis.set(System.currentTimeMillis());
        this.lastRefreshLoadedFromCache.set(loadedFromCache);
    }

    /**
     * Reads the response JSON properties `features` or `encryptedFeatures`, and decrypts if necessary
     *
     * @param responseJsonString JSON response object
     */
    private boolean onResponseJson(String responseJsonString, boolean isFromCache) throws FeatureFetchException {
        try {
            JsonObject jsonObject = parseResponse(responseJsonString);

            RefreshedPayload payload = this.decryptionKey != null
                    ? extractEncryptedPayload(jsonObject)
                    : extractUnencryptedPayload(jsonObject);

            // Cache only a response we successfully parsed and extracted, so a bad body
            // (empty, "null", malformed, or missing features) can't overwrite a good
            // cached payload that the startup fallback relies on.
            if (!isFromCache) {
                saveToCacheQuietly(responseJsonString);
            }

            // Publish before applyPayload runs user callbacks: a callback that initializes another
            // repository for the same key must find this entry rather than wait on our in-flight fetch.
            if (!isFromCache && sharedCacheApplicable()) {
                SHARED_CACHE.publish(this.sharedCacheKey, responseJsonString);
            }
            return applyPayload(payload, isFromCache);
        } catch (DecryptionUtils.DecryptionException e) {
            log.error("FeatureFetchException: UNKNOWN feature fetch error code {}",
                    e.getMessage(), e);

            throw new FeatureFetchException(
                    FeatureFetchException.FeatureFetchErrorCode.UNKNOWN,
                    e.getMessage()
            );
        }
    }

    private void refreshFromJson(String responseJsonString, FeatureRefreshSource source) throws FeatureFetchException {
        long startedAtNanos = System.nanoTime();
        try {
            boolean featuresChanged = onResponseJson(responseJsonString, false);
            recordRefreshSuccess(false);
            this.featureRefreshNotifier.notifySuccess(
                    source,
                    featuresChanged,
                    false,
                    FeatureRefreshNotifier.elapsedMillis(startedAtNanos)
            );
        } catch (FeatureFetchException e) {
            recordRefreshError(e);
            recordRefreshFailure(false);
            this.featureRefreshNotifier.notifyFailure(
                    e,
                    source,
                    false,
                    false,
                    FeatureRefreshNotifier.elapsedMillis(startedAtNanos)
            );
            throw e;
        }
    }

    /**
     * Handles an SSE event that signals features changed server-side but carries no payload
     * (empty {@code data}). Notifies both the legacy {@link FeatureRefreshCallback} channel and
     * the modern {@link FeatureRefreshListener} channel, so subscribers that only observe
     * listeners — in particular the remote-eval cache invalidation — are triggered. Routing this
     * solely through {@link #onRefreshSuccess} would leave such listeners unnotified.
     */
    private void onFeaturesUpdatedSignal() {
        onRefreshSuccess(getFeaturesJson());
        recordRefreshSuccess(false);
        this.featureRefreshNotifier.notifySuccess(FeatureRefreshSource.SSE, false, false, 0L);
    }

    /**
     * Persist the raw response to the cache, swallowing any cache errors so they never
     * disrupt feature processing. No-op when caching is disabled or unconfigured.
     */
    private void saveToCacheQuietly(String responseJsonString) {
        if (isCacheDisabled || cacheManager.get() == null) {
            return;
        }
        try {
            cacheManager.get().saveContent(this.cacheKey, responseJsonString);
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * Parse the response body into a {@link JsonObject}, surfacing the SDK's declared
     * {@link FeatureFetchException} instead of an unchecked exception when the body is not
     * a JSON object. Gson returns {@code null} for an empty or whitespace-only body, and
     * throws {@link JsonSyntaxException} for the literal {@code "null"}, a JSON array, an
     * HTML error page, or truncated/malformed JSON.
     */
    private JsonObject parseResponse(String responseJsonString) throws FeatureFetchException {
        JsonObject jsonObject;
        try {
            jsonObject = GrowthBookJsonUtils.getInstance()
                    .gson.fromJson(responseJsonString, JsonObject.class);
        } catch (JsonSyntaxException e) {
            throw configurationError("features response is not a JSON object: " + e.getMessage());
        }

        if (jsonObject == null) {
            throw configurationError("empty or invalid features response");
        }

        return jsonObject;
    }

    /**
     * Extract and decrypt the encrypted features/saved-groups payload.
     */
    private RefreshedPayload extractEncryptedPayload(JsonObject jsonObject) throws FeatureFetchException,
            DecryptionUtils.DecryptionException {
        JsonElement encryptedFeaturesJsonElement = jsonObject.get(FeatureResponseKey.ENCRYPTED_FEATURES_KEY.getKey());
        JsonElement encryptedSavedGroupsJsonElement = jsonObject.get(FeatureResponseKey.ENCRYPTED_SAVED_GROUPS_KEY.getKey());

        // A missing, null, or non-string encryptedFeatures value means the endpoint isn't
        // encrypted as configured. Guard before getAsString(), which would otherwise throw
        // an unchecked UnsupportedOperationException on a JsonNull.
        if (!isJsonString(encryptedFeaturesJsonElement)) {
            throw configurationError("encryptionKey provided but endpoint not encrypted");
        }

        String refreshedSavedGroups = "";
        if (isJsonString(encryptedSavedGroupsJsonElement)) {
            refreshedSavedGroups = DecryptionUtils
                    .decrypt(encryptedSavedGroupsJsonElement.getAsString(), this.decryptionKey).trim();
        }

        String refreshedFeatures = DecryptionUtils
                .decrypt(encryptedFeaturesJsonElement.getAsString(), this.decryptionKey).trim();

        // The decrypted payload must itself be a features JSON object.
        if (!isJsonObjectString(refreshedFeatures)) {
            throw configurationError("decrypted features payload is not a JSON object");
        }

        return new RefreshedPayload(refreshedFeatures, refreshedSavedGroups);
    }

    /**
     * Extract the unencrypted features/saved-groups payload.
     */
    private RefreshedPayload extractUnencryptedPayload(JsonObject jsonObject) throws FeatureFetchException {
        JsonElement featuresJsonElement = jsonObject.get(FeatureResponseKey.FEATURE_KEY.getKey());
        JsonElement savedGroupsJsonElement = jsonObject.get(FeatureResponseKey.SAVED_GROUP_KEY.getKey());

        // A missing key, an explicit JSON null (e.g. {"features":null}), or any non-object
        // value all mean there are no usable features. Treat them alike so a null-features
        // response isn't silently counted as a successful refresh that wipes all flags.
        if (featuresJsonElement == null || !featuresJsonElement.isJsonObject()) {
            throw configurationError("No features found");
        }

        String refreshedSavedGroups = (savedGroupsJsonElement != null && savedGroupsJsonElement.isJsonObject())
                ? savedGroupsJsonElement.toString().trim()
                : "";

        return new RefreshedPayload(featuresJsonElement.toString().trim(), refreshedSavedGroups);
    }

    /**
     * Store the refreshed payload, transform it, and notify refresh listeners.
     *
     * @return {@code true} when the payload differs from the previously held snapshot
     */
    private boolean applyPayload(RefreshedPayload payload, boolean isFromCache) {
        FeatureSnapshot previous = this.snapshot.get();
        boolean featuresChanged = !Objects.equals(previous.getFeaturesJson(), payload.features)
                || !Objects.equals(previous.getSavedGroupsJson(), payload.savedGroups);

        Map<String, Feature<?>> newParsed = TransformationUtil.transformFeatures(payload.features);
        JsonObject newSaved = TransformationUtil.transformSavedGroups(payload.savedGroups);
        // One atomic swap: readers never see this payload's features paired
        // with a previous payload's saved groups (or vice versa).
        this.snapshot.set(new FeatureSnapshot(
                payload.features,
                payload.savedGroups,
                newParsed == null ? Collections.emptyMap() : newParsed,
                newSaved == null ? new JsonObject() : newSaved
        ));
        this.hasFeatureData.set(true);

        if (!isFromCache) {
            this.lastSuccessfulFetchAtMillis.set(System.currentTimeMillis());
            this.onRefreshSuccess(payload.features);
        }
        // bump TTL only after successful processing
        this.refreshExpiresAt();
        return featuresChanged;
    }

    /**
     * @return {@code true} if the element is present and a JSON string primitive.
     */
    private static boolean isJsonString(@Nullable JsonElement element) {
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString();
    }

    /**
     * @return {@code true} if the given text parses to a JSON object.
     */
    private boolean isJsonObjectString(@Nullable String json) {
        if (json == null) {
            return false;
        }
        try {
            JsonElement parsed = GrowthBookJsonUtils.getInstance().gson.fromJson(json, JsonElement.class);
            return parsed != null && parsed.isJsonObject();
        } catch (JsonSyntaxException e) {
            return false;
        }
    }

    /**
     * Build a logged {@link FeatureFetchException} with the CONFIGURATION_ERROR code.
     */
    private FeatureFetchException configurationError(String message) {
        log.error("FeatureFetchException: CONFIGURATION_ERROR feature fetch error code: {}", message);
        return new FeatureFetchException(
                FeatureFetchException.FeatureFetchErrorCode.CONFIGURATION_ERROR,
                message
        );
    }

    /**
     * Immutable holder for the features and saved-groups JSON extracted from a response.
     */
    private static final class RefreshedPayload {
        private final String features;
        private final String savedGroups;

        private RefreshedPayload(String features, String savedGroups) {
            this.features = features;
            this.savedGroups = savedGroups;
        }
    }

    private void onRefreshSuccess(String featuresJson) {
        for (FeatureRefreshCallback callback : this.refreshCallbacks) {
            if (callback != null) {
                try {
                    callback.onRefresh(featuresJson);
                } catch (Exception e) {
                    log.warn("Feature refresh callback failed", e);
                }
            }
        }
    }

    private void onRefreshFailed(Throwable throwable) {
        for (FeatureRefreshCallback callback : this.refreshCallbacks) {
            if (callback != null) {
                try {
                    callback.onError(throwable);
                } catch (Exception e) {
                    log.warn("Feature refresh error callback failed", e);
                }
            }
        }
    }

    public int getActiveFeatureCount() {
        return this.snapshot.get().getParsedFeatures().size();
    }

    /**
     * Handles the successful features fetching response
     *
     * @param response Successful response
     */
    private void onSuccess(
            Response response,
            FeatureRefreshSource source,
            long startedAtNanos
    ) throws FeatureFetchException {
        try {
            ResponseBody responseBody = response.body();

            if (response.code() == HttpURLConnection.HTTP_NOT_MODIFIED) {
                log.info("Features not modified (304). Using existing data.");
                this.refreshExpiresAt();
                // A 304 confirms the payload the request's ETag belongs to. Renew the shared entry only if it
                // still holds that payload, so a 304 never keeps an older payload another repository stored alive.
                if (sharedCacheApplicable()) {
                    SHARED_CACHE.touch(this.sharedCacheKey,
                            confirmedPayloadFor(response.request().header(HttpHeaders.IF_NONE_MATCH.getHeader())));
                }
                this.onRefreshSuccess(getFeaturesJson());
                recordRefreshSuccess(false);
                this.featureRefreshNotifier.notifySuccess(
                        source,
                        false,
                        false,
                        FeatureRefreshNotifier.elapsedMillis(startedAtNanos)
                );
                return;
            }

            if (response.code() != HttpURLConnection.HTTP_OK) {
                String responseText = responseBody != null ? responseBody.string() : "null";
                log.error(
                        "FeatureFetchException: HTTP_RESPONSE_ERROR with status {}, response: {}",
                        response.code(),
                        responseText
                );

                if (FeatureFetchHttpStatus.isRetryable(response.code())) {
                    throw new RetryableFeatureFetchException(
                            FeatureFetchException.FeatureFetchErrorCode.HTTP_RESPONSE_ERROR,
                            "responded with status " + response.code()
                    );
                }
                throw new FeatureFetchException(
                        FeatureFetchException.FeatureFetchErrorCode.HTTP_RESPONSE_ERROR,
                        "responded with status " + response.code()
                );
            }

            if (responseBody == null) {
                throw new RetryableFeatureFetchException(
                        FeatureFetchException.FeatureFetchErrorCode.NO_RESPONSE_ERROR,
                        "Feature response body was null"
                );
            }

            String responseJson = responseBody.string();
            boolean featuresChanged = onResponseJson(responseJson, false);

            // Cache the ETag only once its body has been read and applied, and together with that body, so a
            // failed read cannot leave a new ETag paired with an older payload.
            if (this.featuresEndpoint.matches(FEATURES_ENDPOINT_PATTERN)) {
                String newETag = response.header("ETag");
                if (newETag != null) {
                    if (sharedCacheApplicable()) {
                        this.eTagConfirmedPayload = new ETaggedPayload(newETag, responseJson);
                    }
                    eTagCache.put(this.featuresEndpoint, newETag);
                }
            }
            recordRefreshSuccess(false);
            this.featureRefreshNotifier.notifySuccess(
                    source,
                    featuresChanged,
                    false,
                    FeatureRefreshNotifier.elapsedMillis(startedAtNanos)
            );

        } catch (IOException e) {
            log.error("FeatureFetchException: UNKNOWN feature fetch error code {}", e.getMessage(), e);
            throw new RetryableFeatureFetchException(
                    FeatureFetchException.FeatureFetchErrorCode.UNKNOWN,
                    e.getMessage(),
                    e
            );
        }
    }

    private interface GBEventSourceHandler {
        void onClose(EventSource eventSource);

        void onFeaturesResponse(String featuresJsonResponse) throws FeatureFetchException;

        void onFeaturesUpdated() throws FeatureFetchException;
    }

    private static class GBEventSourceListener extends EventSourceListener {
        private final GBEventSourceHandler handler;

        public GBEventSourceListener(GBEventSourceHandler handler) {
            this.handler = handler;
        }

        @Override
        public void onClosed(@NotNull EventSource eventSource) {
            super.onClosed(eventSource);
            handler.onClose(eventSource);
        }

        @Override
        public void onEvent(@NotNull EventSource eventSource, @Nullable String id, @Nullable String type, @NotNull String data) {
            super.onEvent(eventSource, id, type, data);
            if (SseEventPayloadValidator.isHeartbeatEvent(type)) {
                return;
            }

            try {
                if (SseEventPayloadValidator.isValidFeaturePayload(type, data)) {
                    handler.onFeaturesResponse(data);
                } else {
                    handler.onFeaturesUpdated();
                }
            } catch (FeatureFetchException e) {
                log.error("Failed to process SSE feature payload: {}", e.getMessage(), e);
            } catch (RuntimeException e) {
                log.error("Unexpected error while processing SSE feature payload.", e);
            }
        }

        @Override
        public void onFailure(@NotNull EventSource eventSource, @Nullable Throwable t, @Nullable Response response) {
            super.onFailure(eventSource, t, response);
        }

        @Override
        public void onOpen(@NotNull EventSource eventSource, @NotNull Response response) {
            super.onOpen(eventSource, response);
        }
    }

    public void shutdown() {
        this.shuttingDown.set(true);
        this.sseConnected.set(false);
        this.refreshCallbacks.clear();
        this.featureRefreshNotifier.clear();
        this.featureRefreshScheduler.shutdown();
        // stop polling
        ScheduledExecutorService executorService = this.pollScheduler.getAndSet(null);

        if (executorService != null) {
            executorService.shutdown();
            log.info("Polling scheduler shut down");
        }
        // Synchronize on the same monitor as the scheduleSseReconnect* methods so a reconnect that passed the
        // shuttingDown check cannot create a new scheduler after we have torn it down (which would
        // leak an executor). shuttingDown is set above, so once we hold the lock no new scheduler
        // will be created.
        synchronized (this) {
            if (this.sseRetryScheduler != null) {
                this.sseRetryScheduler.shutdownNow();
                this.sseRetryScheduler = null;
                log.info("SSE retry scheduler shut down");
            }
        }

        EventSource eventSource = this.sseEventSource.getAndSet(null);
        if (eventSource != null) {
            eventSource.cancel();
            log.info("SseEventSource cancel");
        }

        OkHttpClient nullSseHttpClient = this.sseHttpClient.getAndSet(null);
        if (nullSseHttpClient != null) {
            releaseHttpClient(nullSseHttpClient);
            log.info("SseHttpClient shutdown");
        }
        // Release the cache manager reference without clearing the underlying store:
        // persisted features are meant to survive restarts, and with shared stores
        // (e.g. a Redis-backed GbCacheManager) clearing here would wipe the cache for
        // every other SDK instance using the same namespace.
        GbCacheManager releasedCacheManager = this.cacheManager.getAndSet(null);
        if (releasedCacheManager != null) {
            log.info("CacheManager released");
        }

        // The main client is released only when we created it; a caller-supplied client is left alone.
        if (this.ownsHttpClient) {
            releaseHttpClient(this.okHttpClient);
            log.info("OkHttpClient shutdown");
        }
    }

    /**
     * Returns the payload a 304 for {@code sentETag} confirms, or {@code null} when that ETag is not the
     * one paired with the last applied payload (for example a concurrent refresh has replaced it).
     */
    @Nullable
    private String confirmedPayloadFor(@Nullable String sentETag) {
        ETaggedPayload confirmed = this.eTagConfirmedPayload;
        return confirmed != null && confirmed.eTag.equals(sentETag) ? confirmed.payload : null;
    }

    /** An ETag and the raw response body it was issued for. */
    private static final class ETaggedPayload {
        private final String eTag;
        private final String payload;

        private ETaggedPayload(String eTag, String payload) {
            this.eTag = eTag;
            this.payload = payload;
        }
    }

    /**
     * Releases an OkHttp client owned by this repository: cancels in-flight calls, shuts down the
     * dispatcher's executor (so its worker threads can exit), evicts pooled connections, and closes any
     * response cache. Never call this on a caller-supplied client.
     */
    private static void releaseHttpClient(OkHttpClient client) {
        client.dispatcher().cancelAll();
        client.dispatcher().executorService().shutdown();
        client.connectionPool().evictAll();
        if (client.cache() != null) {
            try {
                client.cache().close();
            } catch (IOException e) {
                log.error(e.getMessage(), e);
            }
        }
    }

    public void fetchForRemoteEval(RequestBodyForRemoteEval requestBodyForRemoteEval) throws FeatureFetchException {
        fetchForRemoteEval(requestBodyForRemoteEval, FeatureRefreshSource.REMOTE_EVALUATION);
    }

    private void fetchForRemoteEval(
            RequestBodyForRemoteEval requestBodyForRemoteEval,
            FeatureRefreshSource source
    ) throws FeatureFetchException {
        if (this.remoteEvalEndPoint == null) {
            throw new IllegalArgumentException("remote eval features endpoint cannot be null");
        }
        RequestBodyForRemoteEval payload = requestBodyForRemoteEval == null
                ? new RequestBodyForRemoteEval()
                : requestBodyForRemoteEval;
        long startedAtNanos = System.nanoTime();
        String jsonBody = GrowthBookJsonUtils.getInstance().gson.toJson(payload);
        RequestBody requestBody = RequestBody.create(
                jsonBody,
                MediaType.parse("application/json")
        );
        Request request = new Request.Builder()
                .url(this.remoteEvalEndPoint)
                .post(requestBody)
                .build();

        try (Response response = this.okHttpClient.newCall(request).execute()) {
            if (response.isSuccessful() && response.code() == 200) {
                onSuccess(response, source, startedAtNanos);
            } else {
                Throwable error = new Throwable("Response is not success, response code is:" + response.code() + ". And message is: " + response.message());
                recordRefreshError(error);
                recordRefreshFailure(false);
                onRefreshFailed(error);
                featureRefreshNotifier.notifyFailure(
                        error,
                        source,
                        false,
                        false,
                        FeatureRefreshNotifier.elapsedMillis(startedAtNanos)
                );
            }
        } catch (IOException e) {
            log.error(e.getMessage(), e);
            FeatureFetchException fetchException = new FeatureFetchException(FeatureFetchException.FeatureFetchErrorCode.NO_RESPONSE_ERROR, e.getMessage());
            recordRefreshError(fetchException);
            recordRefreshFailure(false);
            featureRefreshNotifier.notifyFailure(
                    fetchException,
                    source,
                    false,
                    false,
                    FeatureRefreshNotifier.elapsedMillis(startedAtNanos)
            );
            throw fetchException;
        }
    }


    private String getCachedFeatures() throws FeatureFetchException {
        GbCacheManager gbCacheManager = this.cacheManager.get();

        if (gbCacheManager == null) {
            throw new FeatureFetchException(FeatureFetchException.FeatureFetchErrorCode.NO_RESPONSE_ERROR);
        }
        String cachedData = loadCachedPayload(gbCacheManager);
        if (cachedData == null) {
            log.error("FeatureFetchException: No Features from Cache");
            throw new FeatureFetchException(FeatureFetchException.FeatureFetchErrorCode.NO_RESPONSE_ERROR);
        }
        return cachedData;
    }
}
