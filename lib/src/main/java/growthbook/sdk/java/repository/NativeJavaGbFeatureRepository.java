package growthbook.sdk.java.repository;

import static growthbook.sdk.java.constants.SDKConstants.Endpoints.DEFAULT_API_HOST;
import static growthbook.sdk.java.constants.SDKConstants.Endpoints.FEATURES_ENDPOINT_PATH;
import static growthbook.sdk.java.constants.SDKConstants.Endpoints.FEATURES_ENDPOINT_PATTERN;
import static growthbook.sdk.java.constants.SDKConstants.Endpoints.STREAMING_ENDPOINT_PATH;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import growthbook.sdk.java.constants.SDKConstants;
import growthbook.sdk.java.exception.RetryableFeatureFetchException;
import growthbook.sdk.java.featurefetch.FeatureFetchFailureHandler;
import growthbook.sdk.java.featurefetch.FeatureFetchHttpStatus;
import growthbook.sdk.java.featurefetch.FeatureRefreshCacheFreshness;
import growthbook.sdk.java.featurefetch.FeatureRefreshScheduler;
import growthbook.sdk.java.listener.FeatureRefreshListener;
import growthbook.sdk.java.model.Feature;
import growthbook.sdk.java.model.FeatureRefreshSource;
import growthbook.sdk.java.multiusermode.util.TransformationUtil;
import growthbook.sdk.java.repository.internal.FeatureRefreshNotifier;
import growthbook.sdk.java.retry.FeatureFetchRetryExecutor;
import growthbook.sdk.java.retry.FeatureFetchRetryPolicy;
import growthbook.sdk.java.sandbox.GbCacheManager;
import growthbook.sdk.java.util.DecryptionUtils;
import growthbook.sdk.java.exception.FeatureFetchException;
import growthbook.sdk.java.callback.FeatureRefreshCallback;
import growthbook.sdk.java.model.FeatureResponseKey;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import growthbook.sdk.java.model.HttpHeaders;
import growthbook.sdk.java.model.HttpMethods;
import growthbook.sdk.java.model.RequestBodyForRemoteEval;
import growthbook.sdk.java.model.SseKey;
import growthbook.sdk.java.sse.SseEventPayloadValidator;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.remoteeval.RemoteEvalEndpoints;
import lombok.Builder;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/**
 * This class can be created with its `builder()` or constructor.
 * It will fetch the features from the endpoint provided.
 * Initialize with {@link NativeJavaGbFeatureRepository#initialize()}
 * Get the features JSON with {@link NativeJavaGbFeatureRepository#getFeaturesJson()}.
 * Get the savedGroups JSON with {@link NativeJavaGbFeatureRepository#getSavedGroupsJson()}.
 * You would provide the features JSON when creating the {@link GBContext}
 */
@Slf4j
public class NativeJavaGbFeatureRepository implements IGBFeaturesRepository {
    private static final String ENABLED = "enabled";
    private static final int QUANTITY_TO_CUT_SSE = 5;
    /** Attempt number whose delay applies when reconnecting after an opened stream ends. */
    private static final int FIRST_RETRY_ATTEMPT = 2;
    private static final String FILE_NAME_FOR_CACHE = "FEATURE_CACHE.json";
    private static final String CACHE_KEY_PREFIX = "FEATURE_CACHE_";
    public static final String FILE_PATH_FOR_CACHE = "src/main/resources";
    public static final String EMPTY_JSON_OBJECT_STRING = "{}";

    /**
     * Thread-safe LRU cache with max 100 entries to prevent unbounded growth
     */
    private final LruETagCache eTagCache = new LruETagCache(100);

    /**
     * Endpoint for GET request
     */
    @Getter
    private final String featuresEndpoint;

    /**
     * Per-client cache key derived from {@link #featuresEndpoint}, so two SDK instances pointed at
     * different endpoints never read or overwrite each other's cached payload in a shared cache store.
     */
    private final String cacheKey;

    /**
     * Endpoint for POST request
     */
    @Getter
    private final String remoteEvalEndPoint;

    /**
     * Endpoint for SSE request
     */
    @Getter
    private final String eventsEndpoint;

    /**
     * Strategy for building url
     */
    @Getter
    private FeatureRefreshStrategy refreshStrategy;

    /**
     * The key used to decrypt encrypted features from the API
     */
    @Nullable
    @Getter
    private final String encryptionKey;

    /**
     * Flag to know whether sse connection is allowed
     */
    private final AtomicBoolean sseAllowed = new AtomicBoolean(false);
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);
    private final AtomicInteger sseFailedAttempts = new AtomicInteger(0);

    /**
     * The standard cache TTL to use (60 seconds)
     */
    @Getter
    private final AtomicInteger swrTtlSeconds;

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
    private final AtomicBoolean hasFeatureData = new AtomicBoolean(false);

    /**
     * Seconds after that cache is expired
     */
    @Getter
    private final AtomicLong expiresAt = new AtomicLong(0);

    /**
     * Flag to know whether GBFeatureRepository is initialized
     */
    @Getter
    private final AtomicBoolean initialized = new AtomicBoolean(false);

    /**
     * Allows you to get the saved groups JSON from the provided {@link NativeJavaGbFeatureRepository#getSavedGroupsJson()} ()}.
     * You must call {@link NativeJavaGbFeatureRepository#initialize()} before calling this method
     * or your saved groups would not have loaded.
     */
    private final AtomicReference<String> savedGroupsJson = new AtomicReference<>(EMPTY_JSON_OBJECT_STRING);

    /**
     * Raw {@code contextualBandits} JSON (decrypted if the endpoint is encrypted) from the last
     * successful fetch. Exposed via {@link NativeJavaGbFeatureRepository#getContextualBanditsJson()}.
     */
    private final AtomicReference<String> contextualBanditsJson = new AtomicReference<>(EMPTY_JSON_OBJECT_STRING);

    /**
     * Allows you to get the features JSON from the provided {@link NativeJavaGbFeatureRepository#getFeaturesEndpoint()}.
     * You must call {@link NativeJavaGbFeatureRepository#initialize()} before calling this method
     * or your features would not have loaded.
     */
    private final AtomicReference<String> featuresJson = new AtomicReference<>(EMPTY_JSON_OBJECT_STRING);
    /**
     * Legacy callbacks for getting updates when features are refreshed.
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
     * Lock for synchronize code and avoid race condition
     */
    private final ReentrantLock lock = new ReentrantLock(true);
    /**
     * CachingManger allows to cache features data to file
     */
    private final AtomicReference<GbCacheManager> cacheManager;
    /**
     * Flag that enable CachingManager
     */
    private final AtomicBoolean isCacheDisabled;

    /**
     * Request body that be sent with POST request for remote eval feature
     */
    @Nullable
    @Getter
    private final RequestBodyForRemoteEval requestBodyForRemoteEval;

    /**
     * Create a new GBFeaturesRepository
     *
     * @param apiHost       The GrowthBook API host (default: <a href="https://cdn.growthbook.io">...</a>)
     * @param clientKey     Your client ID, e.g. sdk-abc123
     * @param encryptionKey optional key for decrypting encrypted payload
     * @param swrTtlSeconds How often the cache should be invalidated when using {@link FeatureRefreshStrategy#STALE_WHILE_REVALIDATE} (default: 60)
     * @param requestBodyForRemoteEval       Payload that would be sent with POST request when repository configure with Remote evalStrategy {@link FeatureRefreshStrategy#REMOTE_EVAL_STRATEGY}
     */
    public NativeJavaGbFeatureRepository(@Nullable String apiHost,
                                         String clientKey,
                                         @Nullable String encryptionKey,
                                         @Nullable FeatureRefreshStrategy refreshStrategy,
                                         @Nullable Integer swrTtlSeconds,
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
                isCacheDisabled,
                requestBodyForRemoteEval,
                cacheManager,
                null,
                null
        );
    }

    @Builder
    public NativeJavaGbFeatureRepository(@Nullable String apiHost,
                                         String clientKey,
                                         @Nullable String encryptionKey,
                                         @Nullable FeatureRefreshStrategy refreshStrategy,
                                         @Nullable Integer swrTtlSeconds,
                                         @Nullable Boolean isCacheDisabled,
                                         @Nullable RequestBodyForRemoteEval requestBodyForRemoteEval,
                                         @Nullable GbCacheManager cacheManager,
                                         @Nullable Duration backgroundFetchInterval,
                                         @Nullable FeatureFetchRetryPolicy retryPolicy
    ) {
        this.isCacheDisabled = new AtomicBoolean(Boolean.TRUE.equals(isCacheDisabled));
        if (clientKey == null) {
            throw new IllegalArgumentException("clientKey cannot be null");
        }
        if (backgroundFetchInterval != null && backgroundFetchInterval.isNegative()) {
            throw new IllegalArgumentException("backgroundFetchInterval must not be negative");
        }
        if (apiHost == null) {
            apiHost = DEFAULT_API_HOST;
        }
        this.refreshStrategy = refreshStrategy == null ? FeatureRefreshStrategy.STALE_WHILE_REVALIDATE : refreshStrategy;
        this.featuresEndpoint = apiHost + FEATURES_ENDPOINT_PATH + clientKey;
        this.eventsEndpoint = apiHost + STREAMING_ENDPOINT_PATH + clientKey;
        this.remoteEvalEndPoint = RemoteEvalEndpoints.evalEndpoint(apiHost, clientKey);
        this.cacheKey = buildCacheKey(this.featuresEndpoint);
        this.requestBodyForRemoteEval = requestBodyForRemoteEval;

        this.encryptionKey = encryptionKey;
        this.swrTtlSeconds = swrTtlSeconds == null
                ? new AtomicInteger(SDKConstants.DEFAULT_SWR_TTL_SECONDS)
                : new AtomicInteger(swrTtlSeconds);
        this.backgroundFetchInterval = backgroundFetchInterval;
        this.retryPolicy = retryPolicy == null ? new FeatureFetchRetryPolicy() : retryPolicy;
        this.featureFetchRetryExecutor = new FeatureFetchRetryExecutor(this.retryPolicy);
        this.featureRefreshScheduler = new FeatureRefreshScheduler();
        this.refreshExpiresAt();
        GbCacheManager resolvedManager = this.isCacheDisabled.get() ? null :
                (cacheManager != null ? cacheManager : determineCacheManager());
        this.cacheManager = new AtomicReference<>(resolvedManager);
    }

    /**
     * Method for initialize {@link NativeJavaGbFeatureRepository}. Depends on {@link FeatureRefreshStrategy}
     * connection would be established for SSE or for just GET request
     *
     * @throws FeatureFetchException while initialize function
     */
    @Override
    public void initialize() throws FeatureFetchException {
        initialize(false);

    }

    /**
     * Get method for saved Group json
     * @return saved Group Json in format of String type
     */
    @Nullable
    public String getSavedGroupsJson() {
        return savedGroupsJson.get();
    }

    /**
     * Get method for contextual bandits json
     * @return contextual bandits Json in format of String type
     */
    @Nullable
    public String getContextualBanditsJson() {
        return contextualBanditsJson.get();
    }

    /**
     * Method for initialize {@link NativeJavaGbFeatureRepository}. Depends on {@link FeatureRefreshStrategy}
     * connection would be established for SSE or for just GET request
     * @param retryOnFailure:  Boolean argument that responsible whether SSE connection need to be reconnected
     * @throws FeatureFetchException during fetchFeatures function
     */
    @Override
    public void initialize(Boolean retryOnFailure) throws FeatureFetchException {
        try {
            lock.lock();

            if (this.initialized.get()) return;

            switch (this.refreshStrategy) {
                case STALE_WHILE_REVALIDATE:
                    refreshFeatures(RefreshMode.DEFAULT, FeatureRefreshSource.INITIALIZATION);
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
        } finally {
            lock.unlock();
        }
    }

    /**
     * Method for getting Feature from API call once if it STALE_WHILE_REVALIDATE or be updated if SERVER_SENT_EVENTS strategy
     *
     * @return Feature Json in format of String
     */
    @Override
    public String getFeaturesJson() {
        try {
            lock.lock();
            if (this.refreshStrategy == FeatureRefreshStrategy.STALE_WHILE_REVALIDATE && isCacheExpired()) {
                this.enqueueFeatureRefreshRequest();
                this.refreshExpiresAt();
            }
            return this.featuresJson.get();
        } finally {
            lock.unlock();
        }
    }

    private void enqueueFeatureRefreshRequest() {
        try {
            refreshFeatures(RefreshMode.DEFAULT, FeatureRefreshSource.POLLING);
        } catch (FeatureFetchException e) {
            log.error("FeatureFetchException occur with message - {}, Code is - {}", e.getMessage(), e.getErrorCode(), e);
        }
    }

    public Map<String, Feature<?>> getFeaturesMap() {
        try {
            lock.lock();
            if (this.refreshStrategy == FeatureRefreshStrategy.STALE_WHILE_REVALIDATE && isCacheExpired()) {
                this.enqueueFeatureRefreshRequest();
                this.refreshExpiresAt();
            }
            return Optional.ofNullable(this.featuresJson.get())
                    .map(TransformationUtil::transformFeatures)
                    .orElse(Collections.emptyMap());
        } finally {
            lock.unlock();
        }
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
        if (callback != null) {
            this.refreshCallbacks.addIfAbsent(callback);
        }
    }

    @Override
    public void addFeatureRefreshListener(FeatureRefreshListener listener) {
        if (listener != null) {
            this.featureRefreshNotifier.add(listener);
        }
    }

    @Override
    public void removeFeatureRefreshListener(FeatureRefreshListener listener) {
        if (listener != null) {
            this.featureRefreshNotifier.remove(listener);
        }
    }

    /**
     * Clears the feature refresh callbacks
     *
     * @deprecated Use listener-specific unsubscription with
     * {@link #removeFeatureRefreshListener(FeatureRefreshListener)} where available.
     */
    @Deprecated
    @Override
    public void clearCallbacks() {
        this.refreshCallbacks.clear();
    }

    private void refreshExpiresAt() {
        this.expiresAt.set(
                Instant.now().getEpochSecond() + this.swrTtlSeconds.get()
        );
    }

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
        this.featureRefreshScheduler.requestRefresh(refreshMode, this::refreshFeatures);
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

    private boolean shouldSkipRefresh(RefreshMode refreshMode) {
        return FeatureRefreshCacheFreshness.shouldSkipRefresh(
                refreshMode == RefreshMode.FORCE,
                this.backgroundFetchInterval,
                this.lastSuccessfulFetchAtMillis::get,
                () -> FeatureRefreshCacheFreshness.timestampMillisOrUnknown(getCacheLastUpdatedMillis()),
                this.hasFeatureData::get,
                this::loadCachedFeaturesIfAvailable
        );
    }

    private void fetchFeaturesOnce(
            RefreshMode refreshMode,
            FeatureRefreshSource source,
            long startedAtNanos
    ) throws FeatureFetchException {
        if (this.featuresEndpoint == null) {
            throw new IllegalArgumentException("features endpoint cannot be null");
        }

        HttpURLConnection connection = null;
        BufferedReader reader = null;

        try {
            URL url = new URL(this.featuresEndpoint);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod(HttpMethods.GET.getMethod());
            if (this.featuresEndpoint.matches(FEATURES_ENDPOINT_PATTERN)) {
                if (refreshMode == RefreshMode.FORCE) {
                    connection.setRequestProperty(HttpHeaders.CACHE_CONTROL.getHeader(), "no-cache");
                } else {
                    String cachedEtag = eTagCache.get(this.featuresEndpoint);
                    if (cachedEtag != null) {
                        connection.setRequestProperty(HttpHeaders.IF_NONE_MATCH.getHeader(), cachedEtag);
                    }
                    connection.setRequestProperty(HttpHeaders.CACHE_CONTROL.getHeader(), "max-age=" + this.swrTtlSeconds.get());
                }
            }

            int responseCode = connection.getResponseCode();

            if (responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) { // 304
                log.info("Features not modified (304). Using existing data.");
                this.refreshExpiresAt();
                this.onRefreshSuccess(this.featuresJson.get());
                this.featureRefreshNotifier.notifySuccess(
                        source,
                        false,
                        false,
                        FeatureRefreshNotifier.elapsedMillis(startedAtNanos)
                );
                return;
            }

            if (responseCode == HttpURLConnection.HTTP_OK) {
                reader = new BufferedReader(new InputStreamReader(connection.getInputStream()));
                StringBuilder responseBuilder = new StringBuilder();
                String lines;
                while ((lines = reader.readLine()) != null) {
                    responseBuilder.append(lines);
                }
                reader.close();
                String responseBody = responseBuilder.toString();
                String sseSupportHeader = connection.getHeaderField(HttpHeaders.X_SSE_SUPPORT.getHeader());
                this.sseAllowed.set(ENABLED.equals(sseSupportHeader));
                this.onSuccess(responseBody, false, source, startedAtNanos);
                if (this.featuresEndpoint.matches(FEATURES_ENDPOINT_PATTERN)) {
                    String newEtag = connection.getHeaderField("ETag");
                    if (newEtag != null) {
                        eTagCache.put(this.featuresEndpoint, newEtag);
                    }
                }
                return;
            }

            if (FeatureFetchHttpStatus.isRetryable(responseCode)) {
                throw new RetryableFeatureFetchException(
                        FeatureFetchException.FeatureFetchErrorCode.HTTP_RESPONSE_ERROR,
                        "responded with status " + responseCode
                );
            }
            throw new FeatureFetchException(
                    FeatureFetchException.FeatureFetchErrorCode.HTTP_RESPONSE_ERROR,
                    "responded with status " + responseCode
            );
        } catch (IOException e) {
            log.error(e.getMessage(), e);
            throw new RetryableFeatureFetchException(
                    FeatureFetchException.FeatureFetchErrorCode.NO_RESPONSE_ERROR,
                    e.getMessage(),
                    e
            );
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException e) {
                    log.error(e.getMessage(), e);
                }
            }
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private void handleFetchFailure(
            FeatureFetchException failure,
            FeatureRefreshSource source,
            long startedAtNanos
    ) throws FeatureFetchException {
        boolean hadFeatureData = this.hasFeatureData.get();
        Throwable eventError = failure.getCause() == null ? failure : failure.getCause();
        FeatureFetchFailureHandler.handle(
                failure,
                this::onRefreshFailed,
                this.hasFeatureData::get,
                this::loadCachedFeaturesIfAvailable
        );
        boolean loadedFromCache = !hadFeatureData && this.hasFeatureData.get();
        this.featureRefreshNotifier.notifyFailure(
                eventError,
                source,
                loadedFromCache,
                loadedFromCache,
                FeatureRefreshNotifier.elapsedMillis(startedAtNanos)
        );
    }

    /**
     * Derives a stable, per-endpoint cache key: a short SHA-256 prefix of the features endpoint. This
     * scopes the cached payload to one client so a shared cache store (e.g. Redis) cannot serve one
     * SDK instance another instance's features. Falls back to the legacy shared
     * {@link #FILE_NAME_FOR_CACHE} only if SHA-256 is somehow unavailable.
     */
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
            return FILE_NAME_FOR_CACHE;
        }
    }

    @Nullable
    private Long getCacheLastUpdatedMillis() {
        GbCacheManager resolvedCacheManager = this.cacheManager == null ? null : this.cacheManager.get();
        if (this.isCacheDisabled.get() || resolvedCacheManager == null) {
            return null;
        }

        try {
            return resolvedCacheManager.getLastUpdatedMillis(this.cacheKey);
        } catch (RuntimeException cacheException) {
            log.warn("Failed to read the feature cache timestamp.", cacheException);
            return null;
        }
    }

    private boolean loadCachedFeaturesIfAvailable() {
        GbCacheManager resolvedCacheManager = this.cacheManager == null ? null : this.cacheManager.get();
        if (this.isCacheDisabled.get() || resolvedCacheManager == null) {
            return false;
        }

        try {
            String cachedData = resolvedCacheManager.loadCache(this.cacheKey);
            if (cachedData == null || cachedData.trim().isEmpty()) {
                return false;
            }
            onResponseJson(cachedData, true);
            return this.hasFeatureData.get();
        } catch (Exception cacheException) {
            log.warn("Failed to load cached features.", cacheException);
            return false;
        }
    }


    private void onSuccess(
            String response,
            boolean isFromCache,
            FeatureRefreshSource source,
            long startedAtNanos
    ) throws FeatureFetchException {
        String responseJsonString;
        if (response != null) {
            responseJsonString = response;
        } else {
            log.error("FeatureFetchException: FeatureFetchErrorCode.NO_RESPONSE_ERROR");
            log.info("Fetching data from cache...");
            responseJsonString = getCachedFeatures();
            isFromCache = true;
        }
        boolean featuresChanged = onResponseJson(responseJsonString, isFromCache);
        this.featureRefreshNotifier.notifySuccess(
                source,
                featuresChanged,
                isFromCache,
                FeatureRefreshNotifier.elapsedMillis(startedAtNanos)
        );
    }

    private boolean onResponseJson(String responseJsonString, boolean isFromCache) throws FeatureFetchException {
        try {
            lock.lock();
            if (responseJsonString == null || responseJsonString.trim().isEmpty()) {
                return false;
            }

            if (!isFromCache && !isCacheDisabled.get() && cacheManager.get() != null) {
                try { cacheManager.get().saveContent(this.cacheKey, responseJsonString); } catch (RuntimeException ignored) {}
            }

            try {
                JsonObject jsonObject = GrowthBookJsonUtils.getInstance()
                        .gson.fromJson(responseJsonString, JsonObject.class);

                if (jsonObject == null) {
                    log.error("JSON response is null or invalid");
                    throw new FeatureFetchException(
                            FeatureFetchException.FeatureFetchErrorCode.UNKNOWN,
                            "JSON response is null or invalid"
                    );
                }

                String refreshedFeatures;
                String refreshedSavedGroups = "";
                String refreshedContextualBandits = "";

                if (this.encryptionKey != null) {
                    JsonElement encryptedFeaturesJsonElement = jsonObject.get(FeatureResponseKey.ENCRYPTED_FEATURES_KEY.getKey());
                    JsonElement encryptedSavedGroupsJsonElement = jsonObject.get(FeatureResponseKey.ENCRYPTED_SAVED_GROUPS_KEY.getKey());
                    JsonElement encryptedContextualBanditsJsonElement =
                            jsonObject.get(FeatureResponseKey.ENCRYPTED_CONTEXTUAL_BANDITS_KEY.getKey());
                    if (encryptedFeaturesJsonElement == null) {
                        log.error("encryptionKey provided but endpoint not encrypted");

                        throw new FeatureFetchException(
                                FeatureFetchException.FeatureFetchErrorCode.CONFIGURATION_ERROR,
                                "encryptionKey provided but endpoint not encrypted"
                        );
                    }
                    if (encryptedSavedGroupsJsonElement != null) {
                        String encryptedSavedGroupsJson = encryptedSavedGroupsJsonElement.getAsString();
                        refreshedSavedGroups = DecryptionUtils.decrypt(encryptedSavedGroupsJson, this.encryptionKey).trim();
                    }

                    if (encryptedContextualBanditsJsonElement != null
                            && encryptedContextualBanditsJsonElement.isJsonPrimitive()
                            && encryptedContextualBanditsJsonElement.getAsJsonPrimitive().isString()) {
                        String encryptedContextualBanditsJson = encryptedContextualBanditsJsonElement.getAsString();
                        refreshedContextualBandits =
                                DecryptionUtils.decrypt(encryptedContextualBanditsJson, this.encryptionKey).trim();
                    }

                    String encryptedFeaturesJson = encryptedFeaturesJsonElement.getAsString();
                    refreshedFeatures = DecryptionUtils.decrypt(encryptedFeaturesJson, this.encryptionKey).trim();
                } else {
                    JsonElement featuresJsonElement = jsonObject.get(FeatureResponseKey.FEATURE_KEY.getKey());
                    JsonElement savedGroupJsonElement = jsonObject.get(FeatureResponseKey.SAVED_GROUP_KEY.getKey());
                    JsonElement contextualBanditsJsonElement = jsonObject.get(FeatureResponseKey.CONTEXTUAL_BANDITS_KEY.getKey());

                    if (featuresJsonElement == null) {
                        log.error("No features found");
                        throw new FeatureFetchException(
                                FeatureFetchException.FeatureFetchErrorCode.CONFIGURATION_ERROR,
                                "No features found"
                        );
                    }

                    refreshedFeatures = featuresJsonElement.toString().trim();
                    if (savedGroupJsonElement != null) {
                        refreshedSavedGroups = savedGroupJsonElement.toString().trim();
                    }
                    if (contextualBanditsJsonElement != null) {
                        refreshedContextualBandits = contextualBanditsJsonElement.toString().trim();
                    }
                }

                boolean featuresChanged = !Objects.equals(this.featuresJson.get(), refreshedFeatures)
                        || !Objects.equals(this.savedGroupsJson.get(), refreshedSavedGroups)
                        || !Objects.equals(this.contextualBanditsJson.get(), refreshedContextualBandits);

                this.featuresJson.set(refreshedFeatures);
                this.savedGroupsJson.set(refreshedSavedGroups);
                this.contextualBanditsJson.set(refreshedContextualBandits);
                this.hasFeatureData.set(true);
                if (!isFromCache) {
                    this.lastSuccessfulFetchAtMillis.set(System.currentTimeMillis());
                    this.onRefreshSuccess(this.featuresJson.get());
                }
                this.refreshExpiresAt();
                return featuresChanged;
            } catch (DecryptionUtils.DecryptionException e) {
                log.error("DecryptionException exception occur, when try to parse: {}. {}",
                        responseJsonString, e.getMessage(), e);

                throw new FeatureFetchException(
                        FeatureFetchException.FeatureFetchErrorCode.UNKNOWN,
                        e.getMessage()
                );
            }
        } finally {
            lock.unlock();
        }
    }

    private void refreshFromJson(String responseJsonString, FeatureRefreshSource source) throws FeatureFetchException {
        long startedAtNanos = System.nanoTime();
        try {
            boolean featuresChanged = onResponseJson(responseJsonString, false);
            this.featureRefreshNotifier.notifySuccess(source, featuresChanged, false, FeatureRefreshNotifier.elapsedMillis(startedAtNanos));
        } catch (FeatureFetchException e) {
            this.featureRefreshNotifier.notifyFailure(e, source, false, false, FeatureRefreshNotifier.elapsedMillis(startedAtNanos));
            throw e;
        }
    }

    public void onRefreshSuccess(String featuresJson) {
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

    public void onRefreshFailed(Throwable throwable) {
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

    private int getActiveFeatureCount() {
        return Optional.ofNullable(this.featuresJson.get())
                .map(TransformationUtil::transformFeatures)
                .map(Map::size)
                .orElse(0);
    }

    private Boolean isCacheExpired() {
        long now = Instant.now().getEpochSecond();
        return now >= this.expiresAt.get();
    }


    private void initializeSSE(Boolean retryOnFailure) {
        if (!this.sseAllowed.get()) {
            log.info("\nFalling back to stale-while-revalidate refresh strategy. 'X-Sse-Support: enabled' not present on resource returned at {}", this.featuresEndpoint);
            this.refreshStrategy = FeatureRefreshStrategy.STALE_WHILE_REVALIDATE;
        }

        Runnable sseTask = () -> runSseLoop(retryOnFailure);
        Thread sseThread = new Thread(sseTask, "growthbook-sse");
        sseThread.setDaemon(true);
        sseThread.start();
    }

    /**
     * Keeps an SSE stream open until shutdown, retries are exhausted, or (with
     * {@code retryOnFailure} off) the first stream ends. Runs on the dedicated SSE thread.
     */
    private void runSseLoop(Boolean retryOnFailure) {
        while (!shuttingDown.get()) {
            SseStreamResult result = consumeSseStream();
            if (shuttingDown.get()) {
                return;
            }
            if (!Boolean.TRUE.equals(retryOnFailure)) {
                log.warn("SSE {}. Reconnect on failure is disabled, so SSE updates have stopped.", describeStreamEnd(result));
                return;
            }

            long delayMillis = nextSseReconnectDelayMillis(result);
            if (delayMillis < 0 || !sleepBeforeSseReconnect(delayMillis)) {
                return;
            }
        }
    }

    /**
     * Opens one SSE connection and reads it until it ends.
     *
     * <p>A stream counts as opened only once a {@code 200 text/event-stream} response has delivered
     * at least one line; anything else (error status, wrong content type, empty body, connect
     * failure) is a failed attempt.
     */
    private SseStreamResult consumeSseStream() {
        HttpURLConnection connection = null;
        boolean receivedData = false;
        try {
            connection = establishSseConnection(eventsEndpoint);
            int status = connection.getResponseCode();
            String contentType = connection.getContentType();
            if (status != HttpURLConnection.HTTP_OK || !isEventStream(contentType)) {
                return SseStreamResult.failed("HTTP " + status + ", Content-Type " + contentType);
            }

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream()))) {
                String line;
                StringBuilder dataBuffer = new StringBuilder();
                String eventType = null;

                while ((line = reader.readLine()) != null) {
                    receivedData = true;
                    if (line.startsWith(SseKey.DATA.getKey())) {
                        dataBuffer.append(line.substring(QUANTITY_TO_CUT_SSE).trim()).append("\n");
                    } else if (line.startsWith(SseKey.EVENT.getKey())) {
                        eventType = line.substring(SseKey.EVENT.getKey().length()).trim();
                    } else if (line.isEmpty()) {
                        processSseEvent(eventType, dataBuffer.toString());
                        dataBuffer.setLength(0);
                        eventType = null;
                    }
                }
            }
            return receivedData
                    ? SseStreamResult.closedNormally()
                    : SseStreamResult.failed("stream closed before any data was received");
        } catch (Exception e) {
            log.debug("SSE connection error details", e);
            String cause = describeSseFailure(e);
            return receivedData ? SseStreamResult.interrupted(cause) : SseStreamResult.failed(cause);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private void processSseEvent(@Nullable String eventType, String data) {
        if (!SseEventPayloadValidator.isValidFeaturePayload(eventType, data)) {
            return;
        }
        try {
            refreshFromJson(data, FeatureRefreshSource.SSE);
        } catch (FeatureFetchException | RuntimeException e) {
            log.error("Failed to process SSE feature payload: {}", e.getMessage(), e);
        }
    }

    /**
     * Decides how long to wait before the next connection and logs why.
     *
     * <p>A stream that opened and then ended, cleanly or not, is routine (e.g. a proxy's maximum
     * stream duration or a load balancer's idle timeout): it resets the failure count and waits the
     * policy's first retry delay (initial delay capped by max delay), which also prevents a tight
     * loop. Only failed attempts count against the retry policy.
     *
     * @return delay in milliseconds, or {@code -1} when retries are exhausted
     */
    private long nextSseReconnectDelayMillis(SseStreamResult result) {
        if (result.getOutcome() != SseStreamOutcome.FAILED) {
            sseFailedAttempts.set(0);
            long delayMillis = retryPolicy.getDelayMillisBeforeAttempt(FIRST_RETRY_ATTEMPT);
            if (result.getOutcome() == SseStreamOutcome.CLOSED_NORMALLY) {
                log.debug("SSE stream closed by the server. Reconnecting in {}ms.", delayMillis);
            } else {
                log.info("SSE stream interrupted ({}). Reconnecting in {}ms.", result.getCause(), delayMillis);
            }
            return delayMillis;
        }

        int maxAttempts = retryPolicy.getMaxAttempts();
        int nextAttempt = sseFailedAttempts.incrementAndGet() + 1;
        if (nextAttempt > maxAttempts) {
            sseFailedAttempts.set(maxAttempts);
            log.error("SSE connection failed ({}). Retries exhausted after {} attempts.", result.getCause(), maxAttempts);
            return -1;
        }

        long delayMillis = retryPolicy.getDelayMillisBeforeAttempt(nextAttempt);
        log.warn(
                "SSE connection failed ({}). Retry attempt {}/{} in {}ms.",
                result.getCause(),
                nextAttempt,
                maxAttempts,
                delayMillis
        );
        return delayMillis;
    }

    private static String describeStreamEnd(SseStreamResult result) {
        switch (result.getOutcome()) {
            case CLOSED_NORMALLY:
                return "stream closed by the server";
            case INTERRUPTED:
                return "stream interrupted (" + result.getCause() + ")";
            default:
                return "connection failed (" + result.getCause() + ")";
        }
    }

    private static boolean isEventStream(@Nullable String contentType) {
        return contentType != null
                && contentType.trim().toLowerCase(Locale.ROOT).startsWith(HttpHeaders.SSE_HEADER.getHeader());
    }

    private static String describeSseFailure(Exception e) {
        Throwable cause = e instanceof FeatureFetchException && e.getCause() != null ? e.getCause() : e;
        return cause.getMessage() == null
                ? cause.getClass().getSimpleName()
                : cause.getClass().getSimpleName() + ": " + cause.getMessage();
    }

    private enum SseStreamOutcome {
        CLOSED_NORMALLY,
        INTERRUPTED,
        FAILED
    }

    private static final class SseStreamResult {
        private final SseStreamOutcome outcome;
        @Nullable
        private final String cause;

        private SseStreamResult(SseStreamOutcome outcome, @Nullable String cause) {
            this.outcome = outcome;
            this.cause = cause;
        }

        static SseStreamResult closedNormally() {
            return new SseStreamResult(SseStreamOutcome.CLOSED_NORMALLY, null);
        }

        static SseStreamResult interrupted(String cause) {
            return new SseStreamResult(SseStreamOutcome.INTERRUPTED, cause);
        }

        static SseStreamResult failed(String cause) {
            return new SseStreamResult(SseStreamOutcome.FAILED, cause);
        }

        SseStreamOutcome getOutcome() {
            return outcome;
        }

        @Nullable
        String getCause() {
            return cause;
        }
    }

    public void fetchForRemoteEval(RequestBodyForRemoteEval requestBodyForRemoteEval) throws FeatureFetchException {
        fetchForRemoteEval(requestBodyForRemoteEval, FeatureRefreshSource.REMOTE_EVALUATION);
    }

    private void fetchForRemoteEval(
            RequestBodyForRemoteEval requestBodyForRemoteEval,
            FeatureRefreshSource source
    ) throws FeatureFetchException {
        HttpURLConnection urlConnection = null;
        long startedAtNanos = System.nanoTime();
        try {
            RequestBodyForRemoteEval payload = requestBodyForRemoteEval == null
                    ? new RequestBodyForRemoteEval()
                    : requestBodyForRemoteEval;
            String body = GrowthBookJsonUtils.getInstance().gson.toJson(payload);

            URL url = new URL(this.remoteEvalEndPoint);
            urlConnection = (HttpURLConnection) url.openConnection();
            urlConnection.setRequestMethod("POST");
            urlConnection.setDoOutput(true);
            urlConnection.setRequestProperty("Content-Type", "application/json");
            urlConnection.setRequestProperty("Accept", "application/json");

            try (OutputStream os = urlConnection.getOutputStream()) {
                byte[] input = body.getBytes(StandardCharsets.UTF_8);
                os.write(input, 0, input.length);
            }

            if (urlConnection.getResponseCode() == HttpURLConnection.HTTP_OK) {
                BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(urlConnection.getInputStream()));
                String inputLine;
                StringBuilder builder = new StringBuilder();

                while ((inputLine = bufferedReader.readLine()) != null) {
                    builder.append(inputLine);
                }
                bufferedReader.close();
                String jsonResponse = builder.toString();
                onSuccess(jsonResponse, false, source, startedAtNanos);
            } else {
                Throwable error = new Throwable(
                        "Response is not success. Response code: " + urlConnection.getResponseCode() + ". Message: " + urlConnection.getResponseMessage()
                );
                onRefreshFailed(error);
                featureRefreshNotifier.notifyFailure(error, source, false, false, FeatureRefreshNotifier.elapsedMillis(startedAtNanos));
            }
        } catch (IOException e) {
            log.error("Exception occur with message: {}", e.getMessage(), e);
            // Both channels, like the non-2xx branch above: the listener channel is additional to
            // the legacy FeatureRefreshCallback, not a replacement for it.
            onRefreshFailed(e);
            featureRefreshNotifier.notifyFailure(e, source, false, false, FeatureRefreshNotifier.elapsedMillis(startedAtNanos));
            throw new FeatureFetchException(FeatureFetchException.FeatureFetchErrorCode.NO_RESPONSE_ERROR, e.getMessage());
        } finally {
            if (urlConnection != null) {
                urlConnection.disconnect();
            }
        }
    }


    private HttpURLConnection establishSseConnection(String sseEndPoint) throws FeatureFetchException {
        HttpURLConnection connection;
        URL url;
        try {
            url = new URL(sseEndPoint);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod(HttpMethods.GET.getMethod());
            connection.setRequestProperty(HttpHeaders.ACCEPT.getHeader(), HttpHeaders.SSE_HEADER.getHeader());
            connection.setDoInput(true);
            connection.connect();

        } catch (IOException e) {
            throw new FeatureFetchException(
                    FeatureFetchException.FeatureFetchErrorCode.SSE_CONNECTION_ERROR,
                    e.getMessage());
        }
        return connection;
    }

    private static boolean sleepBeforeSseReconnect(long delayMillis) {
        try {
            Thread.sleep(delayMillis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * Stops background refresh scheduling and listener notification. An SSE stream that is
     * currently open is not interrupted, but the SSE thread will not reconnect once it ends.
     */
    public void shutdown() {
        this.shuttingDown.set(true);
        this.refreshCallbacks.clear();
        this.featureRefreshNotifier.clear();
        this.featureRefreshScheduler.shutdown();
    }

    private String getCachedFeatures() throws FeatureFetchException {
        String cachedData = cacheManager == null || cacheManager.get() == null
                ? null
                : cacheManager.get().loadCache(this.cacheKey);
        if (cachedData == null) {
            log.error("FeatureFetchException: No Features from Cache");
            throw new FeatureFetchException(FeatureFetchException.FeatureFetchErrorCode.NO_RESPONSE_ERROR);
        }
        return cachedData;
    }

    private growthbook.sdk.java.sandbox.GbCacheManager determineCacheManager() {
        try {
            return growthbook.sdk.java.sandbox.CacheManagerFactory.create(
                    growthbook.sdk.java.sandbox.CacheMode.AUTO,
                    null
            );
        } catch (Exception e) {
            return null;
        }
    }
}
