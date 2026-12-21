package growthbook.sdk.java.multiusermode.configurations;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import growthbook.sdk.java.callback.FeatureRefreshCallback;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.FeatureResult;
import growthbook.sdk.java.multiusermode.usage.FeatureUsageCallbackWithUser;
import growthbook.sdk.java.multiusermode.usage.TrackingCallbackWithUser;
import growthbook.sdk.java.multiusermode.util.TransformationUtil;
import growthbook.sdk.java.plugin.GrowthBookPlugin;
import growthbook.sdk.java.plugin.PluginRegistry;
import growthbook.sdk.java.remoteeval.RemoteEvalRequestBuilder;
import growthbook.sdk.java.repository.FeatureRefreshStrategy;
import growthbook.sdk.java.retry.FeatureFetchRetryPolicy;
import growthbook.sdk.java.sandbox.GbCacheManager;
import growthbook.sdk.java.sandbox.CacheMode;
import growthbook.sdk.java.stickyBucketing.AsyncStickyBucketService;
import growthbook.sdk.java.stickyBucketing.InMemoryStickyBucketServiceImpl;
import growthbook.sdk.java.stickyBucketing.StickyBucketService;
import growthbook.sdk.java.util.ForcedVariationsUtils;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

@Data
@Slf4j
public class Options {

    /** Default for {@link #stickyBucketTimeout}. */
    public static final Duration DEFAULT_STICKY_BUCKET_TIMEOUT = Duration.ofSeconds(5);

    public Options(@Nullable Boolean enabled,
                   Boolean isQaMode,
                   @Nullable Boolean isCacheDisabled,
                   Boolean allowUrlOverrides,
                   @Nullable String url,
                   @Nullable String apiHost,
                   @Nullable String clientKey,
                   @Nullable String decryptionKey,
                   @Nullable List<String> stickyBucketIdentifierAttributes,
                   @Nullable StickyBucketService stickyBucketService,
                   @Nullable TrackingCallbackWithUser trackingCallBackWithUser,
                   @Nullable FeatureUsageCallbackWithUser featureUsageCallbackWithUser,
                   @Nullable FeatureRefreshStrategy refreshStrategy,
                   @Nullable Integer swrTtlSeconds,
                   @Deprecated @Nullable FeatureRefreshCallback featureRefreshCallback,
                   @Nullable JsonObject globalAttributes,
                   @Nullable Map<String, Object> globalForcedFeatureValues,
                   @Nullable Map<String, Integer> globalForcedVariationsMap,
                   @Nullable GbCacheManager cacheManager,
                   @Nullable CacheMode cacheMode,
                   @Nullable String cacheDirectory) {
        this(
                enabled,
                isQaMode,
                isCacheDisabled,
                allowUrlOverrides,
                url,
                apiHost,
                clientKey,
                decryptionKey,
                stickyBucketIdentifierAttributes,
                stickyBucketService,
                trackingCallBackWithUser,
                featureUsageCallbackWithUser,
                refreshStrategy,
                swrTtlSeconds,
                featureRefreshCallback,
                globalAttributes,
                globalForcedFeatureValues,
                globalForcedVariationsMap,
                cacheManager,
                cacheMode,
                cacheDirectory,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
    }

    /**
     * Backward-compatible constructor matching the 0.11.0 positional signature, before
     * {@link #featureRefreshListenerExecutor} and {@link #sseReconnectOnFailure} were introduced.
     */
    public Options(@Nullable Boolean enabled,
                   Boolean isQaMode,
                   @Nullable Boolean isCacheDisabled,
                   Boolean allowUrlOverrides,
                   @Nullable String url,
                   @Nullable String apiHost,
                   @Nullable String clientKey,
                   @Nullable String decryptionKey,
                   @Nullable List<String> stickyBucketIdentifierAttributes,
                   @Nullable StickyBucketService stickyBucketService,
                   @Nullable TrackingCallbackWithUser trackingCallBackWithUser,
                   @Nullable FeatureUsageCallbackWithUser featureUsageCallbackWithUser,
                   @Nullable FeatureRefreshStrategy refreshStrategy,
                   @Nullable Integer swrTtlSeconds,
                   @Nullable FeatureRefreshCallback featureRefreshCallback,
                   @Nullable JsonObject globalAttributes,
                   @Nullable Map<String, Object> globalForcedFeatureValues,
                   @Nullable Map<String, ?> globalForcedVariationsMap,
                   @Nullable GbCacheManager cacheManager,
                   @Nullable CacheMode cacheMode,
                   @Nullable String cacheDirectory,
                   @Nullable Boolean remoteEval,
                   @Nullable List<String> cacheKeyAttributes,
                   @Nullable Integer remoteEvalCacheSize,
                   @Nullable Integer remoteEvalCacheTtlSeconds,
                   @Nullable Duration backgroundFetchInterval,
                   @Nullable FeatureFetchRetryPolicy retryPolicy,
                   @Nullable List<GrowthBookPlugin> plugins,
                   @Nullable AsyncStickyBucketService asyncStickyBucketService,
                   @Nullable Executor asyncExecutor,
                   @Nullable Long stickyBucketCacheTtlSeconds,
                   @Nullable Integer stickyBucketCacheSize
    ) {
        this(
                enabled,
                isQaMode,
                isCacheDisabled,
                allowUrlOverrides,
                url,
                apiHost,
                clientKey,
                decryptionKey,
                stickyBucketIdentifierAttributes,
                stickyBucketService,
                trackingCallBackWithUser,
                featureUsageCallbackWithUser,
                refreshStrategy,
                swrTtlSeconds,
                featureRefreshCallback,
                globalAttributes,
                globalForcedFeatureValues,
                globalForcedVariationsMap,
                cacheManager,
                cacheMode,
                cacheDirectory,
                remoteEval,
                cacheKeyAttributes,
                remoteEvalCacheSize,
                remoteEvalCacheTtlSeconds,
                backgroundFetchInterval,
                retryPolicy,
                null,
                null,
                plugins,
                asyncStickyBucketService,
                asyncExecutor,
                stickyBucketCacheTtlSeconds,
                stickyBucketCacheSize,
                null
        );
    }

    /**
     * Backward-compatible constructor matching the positional signature on {@code main} before
     * {@link #featureRefreshListenerExecutor} was introduced.
     *
     * <p>That signature was added after the 0.11.0 release and never shipped, so this overload
     * exists only so the branch does not narrow {@code main}'s surface for callers built against
     * an unreleased snapshot. The released signatures are the 23- and 30-argument ones above.
     */
    public Options(@Nullable Boolean enabled,
                   Boolean isQaMode,
                   @Nullable Boolean isCacheDisabled,
                   Boolean allowUrlOverrides,
                   @Nullable String url,
                   @Nullable String apiHost,
                   @Nullable String clientKey,
                   @Nullable String decryptionKey,
                   @Nullable List<String> stickyBucketIdentifierAttributes,
                   @Nullable StickyBucketService stickyBucketService,
                   @Nullable TrackingCallbackWithUser trackingCallBackWithUser,
                   @Nullable FeatureUsageCallbackWithUser featureUsageCallbackWithUser,
                   @Nullable FeatureRefreshStrategy refreshStrategy,
                   @Nullable Integer swrTtlSeconds,
                   @Deprecated @Nullable FeatureRefreshCallback featureRefreshCallback,
                   @Nullable JsonObject globalAttributes,
                   @Nullable Map<String, Object> globalForcedFeatureValues,
                   @Nullable Map<String, ?> globalForcedVariationsMap,
                   @Nullable GbCacheManager cacheManager,
                   @Nullable CacheMode cacheMode,
                   @Nullable String cacheDirectory,
                   @Nullable Boolean remoteEval,
                   @Nullable List<String> cacheKeyAttributes,
                   @Nullable Integer remoteEvalCacheSize,
                   @Nullable Integer remoteEvalCacheTtlSeconds,
                   @Nullable Duration backgroundFetchInterval,
                   @Nullable FeatureFetchRetryPolicy retryPolicy,
                   @Nullable Boolean sseReconnectOnFailure,
                   @Nullable List<GrowthBookPlugin> plugins
    ) {
        this(
                enabled,
                isQaMode,
                isCacheDisabled,
                allowUrlOverrides,
                url,
                apiHost,
                clientKey,
                decryptionKey,
                stickyBucketIdentifierAttributes,
                stickyBucketService,
                trackingCallBackWithUser,
                featureUsageCallbackWithUser,
                refreshStrategy,
                swrTtlSeconds,
                featureRefreshCallback,
                globalAttributes,
                globalForcedFeatureValues,
                globalForcedVariationsMap,
                cacheManager,
                cacheMode,
                cacheDirectory,
                remoteEval,
                cacheKeyAttributes,
                remoteEvalCacheSize,
                remoteEvalCacheTtlSeconds,
                backgroundFetchInterval,
                retryPolicy,
                null,
                sseReconnectOnFailure,
                plugins,
                null,
                null,
                null,
                null,
                null
        );
    }

    /**
     * Backward-compatible constructor matching {@code main}'s 0.11.x positional signature, before
     * {@link #featureRefreshListenerExecutor} and {@link #sseReconnectOnFailure} were introduced.
     */
    public Options(@Nullable Boolean enabled,
                   Boolean isQaMode,
                   @Nullable Boolean isCacheDisabled,
                   Boolean allowUrlOverrides,
                   @Nullable String url,
                   @Nullable String apiHost,
                   @Nullable String clientKey,
                   @Nullable String decryptionKey,
                   @Nullable List<String> stickyBucketIdentifierAttributes,
                   @Nullable StickyBucketService stickyBucketService,
                   @Nullable TrackingCallbackWithUser trackingCallBackWithUser,
                   @Nullable FeatureUsageCallbackWithUser featureUsageCallbackWithUser,
                   @Nullable FeatureRefreshStrategy refreshStrategy,
                   @Nullable Integer swrTtlSeconds,
                   @Nullable FeatureRefreshCallback featureRefreshCallback,
                   @Nullable JsonObject globalAttributes,
                   @Nullable Map<String, Object> globalForcedFeatureValues,
                   @Nullable Map<String, ?> globalForcedVariationsMap,
                   @Nullable GbCacheManager cacheManager,
                   @Nullable CacheMode cacheMode,
                   @Nullable String cacheDirectory,
                   @Nullable Boolean remoteEval,
                   @Nullable List<String> cacheKeyAttributes,
                   @Nullable Integer remoteEvalCacheSize,
                   @Nullable Integer remoteEvalCacheTtlSeconds,
                   @Nullable Duration backgroundFetchInterval,
                   @Nullable FeatureFetchRetryPolicy retryPolicy,
                   @Nullable List<GrowthBookPlugin> plugins
    ) {
        this(
                enabled, isQaMode, isCacheDisabled, allowUrlOverrides, url, apiHost, clientKey,
                decryptionKey, stickyBucketIdentifierAttributes, stickyBucketService,
                trackingCallBackWithUser, featureUsageCallbackWithUser, refreshStrategy, swrTtlSeconds,
                featureRefreshCallback, globalAttributes, globalForcedFeatureValues,
                globalForcedVariationsMap, cacheManager, cacheMode, cacheDirectory, remoteEval,
                cacheKeyAttributes, remoteEvalCacheSize, remoteEvalCacheTtlSeconds,
                backgroundFetchInterval, retryPolicy, null, null, plugins, null, null, null, null, null
        );
    }

    /**
     * Full positional signature on {@code main} before the async sticky-bucket options were
     * introduced. Kept as a delegating overload so the published 30-argument arity is preserved.
     */
    public Options(@Nullable Boolean enabled,
                   Boolean isQaMode,
                   @Nullable Boolean isCacheDisabled,
                   Boolean allowUrlOverrides,
                   @Nullable String url,
                   @Nullable String apiHost,
                   @Nullable String clientKey,
                   @Nullable String decryptionKey,
                   @Nullable List<String> stickyBucketIdentifierAttributes,
                   @Nullable StickyBucketService stickyBucketService,
                   @Nullable TrackingCallbackWithUser trackingCallBackWithUser,
                   @Nullable FeatureUsageCallbackWithUser featureUsageCallbackWithUser,
                   @Nullable FeatureRefreshStrategy refreshStrategy,
                   @Nullable Integer swrTtlSeconds,
                   @Nullable FeatureRefreshCallback featureRefreshCallback,
                   @Nullable JsonObject globalAttributes,
                   @Nullable Map<String, Object> globalForcedFeatureValues,
                   @Nullable Map<String, ?> globalForcedVariationsMap,
                   @Nullable GbCacheManager cacheManager,
                   @Nullable CacheMode cacheMode,
                   @Nullable String cacheDirectory,
                   @Nullable Boolean remoteEval,
                   @Nullable List<String> cacheKeyAttributes,
                   @Nullable Integer remoteEvalCacheSize,
                   @Nullable Integer remoteEvalCacheTtlSeconds,
                   @Nullable Duration backgroundFetchInterval,
                   @Nullable FeatureFetchRetryPolicy retryPolicy,
                   @Nullable Executor featureRefreshListenerExecutor,
                   @Nullable Boolean sseReconnectOnFailure,
                   @Nullable List<GrowthBookPlugin> plugins
    ) {
        this(
                enabled, isQaMode, isCacheDisabled, allowUrlOverrides, url, apiHost, clientKey,
                decryptionKey, stickyBucketIdentifierAttributes, stickyBucketService,
                trackingCallBackWithUser, featureUsageCallbackWithUser, refreshStrategy, swrTtlSeconds,
                featureRefreshCallback, globalAttributes, globalForcedFeatureValues,
                globalForcedVariationsMap, cacheManager, cacheMode, cacheDirectory, remoteEval,
                cacheKeyAttributes, remoteEvalCacheSize, remoteEvalCacheTtlSeconds,
                backgroundFetchInterval, retryPolicy, featureRefreshListenerExecutor,
                sseReconnectOnFailure, plugins, null, null, null, null, null
        );
    }

    @Builder
    public Options(@Nullable Boolean enabled,
                   Boolean isQaMode,
                   @Nullable Boolean isCacheDisabled,
                   Boolean allowUrlOverrides,
                   @Nullable String url,
                   @Nullable String apiHost,
                   @Nullable String clientKey,
                   @Nullable String decryptionKey,
                   @Nullable List<String> stickyBucketIdentifierAttributes,
                   @Nullable StickyBucketService stickyBucketService,
                   @Nullable TrackingCallbackWithUser trackingCallBackWithUser,
                   @Nullable FeatureUsageCallbackWithUser featureUsageCallbackWithUser,
                   @Nullable FeatureRefreshStrategy refreshStrategy,
                   @Nullable Integer swrTtlSeconds,
                   @Deprecated @Nullable FeatureRefreshCallback featureRefreshCallback,
                   @Nullable JsonObject globalAttributes,
                   @Nullable Map<String, Object> globalForcedFeatureValues,
                   @Nullable Map<String, ?> globalForcedVariationsMap,
                   @Nullable GbCacheManager cacheManager,
                   @Nullable CacheMode cacheMode,
                   @Nullable String cacheDirectory,
                   @Nullable Boolean remoteEval,
                   @Nullable List<String> cacheKeyAttributes,
                   @Nullable Integer remoteEvalCacheSize,
                   @Nullable Integer remoteEvalCacheTtlSeconds,
                   @Nullable Duration backgroundFetchInterval,
                   @Nullable FeatureFetchRetryPolicy retryPolicy,
                   @Nullable Executor featureRefreshListenerExecutor,
                   @Nullable Boolean sseReconnectOnFailure,
                   @Nullable List<GrowthBookPlugin> plugins,
                   @Nullable AsyncStickyBucketService asyncStickyBucketService,
                   @Nullable Executor asyncExecutor,
                   @Nullable Long stickyBucketCacheTtlSeconds,
                   @Nullable Integer stickyBucketCacheSize,
                   @Nullable Duration stickyBucketTimeout
    ) {
        this.enabled = enabled == null || enabled;
        this.isQaMode = isQaMode != null && isQaMode;
        this.isCacheDisabled = isCacheDisabled != null && isCacheDisabled;
        this.allowUrlOverrides = allowUrlOverrides != null && allowUrlOverrides;
        this.url = url;
        this.apiHost = apiHost;
        this.clientKey = clientKey;
        this.decryptionKey = decryptionKey;
        this.stickyBucketIdentifierAttributes = stickyBucketIdentifierAttributes;
        this.stickyBucketService = stickyBucketService;
        this.trackingCallBackWithUser = trackingCallBackWithUser;
        this.featureUsageCallbackWithUser = featureUsageCallbackWithUser;
        this.refreshStrategy = refreshStrategy;
        this.swrTtlSeconds = swrTtlSeconds;
        this.featureRefreshCallback = featureRefreshCallback;
        // Copy so later changes to the caller's object do not leak into the SDK's state.
        this.attributes.set(globalAttributes == null
                ? AttributesSnapshot.EMPTY : AttributesSnapshot.of(globalAttributes.deepCopy()));
        this.globalForcedFeatureValues = globalForcedFeatureValues;
        this.globalForcedVariationsMap = ForcedVariationsUtils.normalize(globalForcedVariationsMap);
        this.cacheManager = cacheManager;
        this.cacheMode = cacheMode == null ? CacheMode.AUTO : cacheMode;
        this.cacheDirectory = cacheDirectory;
        this.remoteEval = remoteEval != null && remoteEval;
        this.cacheKeyAttributes = cacheKeyAttributes;
        this.remoteEvalCacheSize = RemoteEvalRequestBuilder.normalizeCacheSize(remoteEvalCacheSize);
        this.remoteEvalCacheTtlSeconds = remoteEvalCacheTtlSeconds;
        this.backgroundFetchInterval = backgroundFetchInterval;
        this.retryPolicy = retryPolicy;
        this.featureRefreshListenerExecutor = featureRefreshListenerExecutor;
        this.sseReconnectOnFailure = sseReconnectOnFailure;
        this.plugins = plugins;
        this.asyncStickyBucketService = asyncStickyBucketService;
        this.asyncExecutor = asyncExecutor;
        this.stickyBucketCacheTtlSeconds = stickyBucketCacheTtlSeconds;
        this.stickyBucketCacheSize = stickyBucketCacheSize == null ? 1000 : stickyBucketCacheSize;
        this.stickyBucketTimeout = stickyBucketTimeout;
    }

    /**
     * Whether globally all experiments are enabled (default: true)
     * Switch to globally disable all experiments.
     */
    @Nullable
    private Boolean enabled;

    /**
     * If true, random assignment is disabled and only explicitly forced variations are used.
     */
    private Boolean isQaMode;

    // Default - true. NEIJ
    private Boolean isCacheDisabled;

    /**
     * Boolean flag to allow URL overrides (default: false)
     */
    private Boolean allowUrlOverrides;

    @Nullable
    private String url;

    @Nullable
    private String apiHost;

    @Nullable
    private String clientKey;

    /*streamingHost?: string;
    apiHostRequestHeaders?: Record<string, string>;
    streamingHostRequestHeaders?: Record<string, string>;*/

    // Why do you need attributes here?
    //attributes?: Attributes;

    // debug?: boolean; // NEIJ

    /**
     * Optional decryption Key. If this is not null, featuresJson should be an encrypted payload.
     */
    @Nullable
    private String decryptionKey;

    /**
     * Attribute keys whose sticky bucket documents are read for every user, in addition to the
     * attributes the loaded features' experiments hash on (those are always read). An inline
     * experiment's own attributes are read when it is evaluated; list them here so that
     * {@code GrowthBookClient.prefetchStickyBuckets} covers them too.
     */
    @Nullable
    private List<String> stickyBucketIdentifierAttributes;

    /**
     * Service that provide functionality of Sticky Bucketing
     */
    @Nullable
    private StickyBucketService stickyBucketService;

    /**
     * A function that takes {@link Experiment} and {@link ExperimentResult} as arguments.
     */
    @Nullable
    private TrackingCallbackWithUser trackingCallBackWithUser;

    /**
     * A function that takes {@link String} and {@link FeatureResult} as arguments.
     * A callback that will be invoked every time a feature is viewed. Listen for feature usage events
     */
    @Nullable
    private FeatureUsageCallbackWithUser featureUsageCallbackWithUser;

    /**
     * Strategy for building url
     */
    @Nullable
    private FeatureRefreshStrategy refreshStrategy;

    /**
     * The standard cache TTL to use.
     */
    @Nullable
    private Integer swrTtlSeconds;

    /**
     * Single source of truth for the global user attributes: an immutable snapshot (canonical JSON
     * string plus the parsed object) inside a thread-safe reference.
     *
     * <p>Writers swap the whole snapshot atomically (via {@link AtomicReference#updateAndGet}), so a
     * reader never sees a half-applied change and concurrent merges never lose an update. The parsed
     * object inside a snapshot is never handed out or mutated: {@link #getGlobalAttributes()} returns
     * a deep copy, which avoids re-parsing the JSON on every evaluation. A bare
     * {@code volatile JsonObject} would only publish the reference safely while still handing out a
     * shared mutable object.
     */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private final AtomicReference<AttributesSnapshot> attributes =
            new AtomicReference<>(AttributesSnapshot.EMPTY);

    /**
     * Manual force feature values
     */
    @Nullable
    private Map<String, Object> globalForcedFeatureValues;

    /**
     * Force specific experiments to always assign a specific variation (used for QA)
     */
    @Nullable
    private Map<String, Integer> globalForcedVariationsMap;

    public void setGlobalForcedVariationsMap(@Nullable Map<String, ?> globalForcedVariationsMap) {
        this.globalForcedVariationsMap = ForcedVariationsUtils.normalize(globalForcedVariationsMap);
    }

    public FeatureRefreshStrategy getRefreshingStrategy() {
        if (this.refreshStrategy == null) {
            return FeatureRefreshStrategy.STALE_WHILE_REVALIDATE;
        }
        return this.refreshStrategy;
    }

    /**
     * Legacy feature refresh callback.
     *
     * @deprecated Use {@code GrowthBookClient.addFeatureRefreshListener(...)} or
     * {@code GrowthBookClient.subscribeFeatureRefreshListener(...)} after constructing the client.
     */
    @Deprecated
    @Nullable
    private FeatureRefreshCallback featureRefreshCallback;

    @Nullable
    private GbCacheManager cacheManager;

    private CacheMode cacheMode;

    @Nullable
    private String cacheDirectory;

    /**
     * Optional executor for client-level feature refresh listeners. When not supplied, the client
     * dispatches listener callbacks on a dedicated daemon thread it owns and shuts down.
     */
    @Nullable
    private Executor featureRefreshListenerExecutor;

    /**
     * Plugins registered with the GrowthBook client. See
     * {@link GrowthBookPlugin} and
     * {@link growthbook.sdk.java.plugin.tracking.GrowthBookTrackingPlugin}.
     * The owning client builds a per-instance {@link PluginRegistry} from this
     * list; the registry itself is carried on {@code EvaluationContext}, not
     * here, so reusing one {@code Options} across clients stays isolated.
     */
    @Nullable
    private List<GrowthBookPlugin> plugins;

    /**
     * Optional minimum interval between non-forced background feature refreshes.
     */
    @Nullable
    private Duration backgroundFetchInterval;

    /**
     * Optional bounded retry policy. Repositories use the default policy when null.
     */
    @Nullable
    private FeatureFetchRetryPolicy retryPolicy;

    private Boolean remoteEval;

    @Nullable
    private List<String> cacheKeyAttributes;

    private Integer remoteEvalCacheSize;

    /**
     * Hard expiry (seconds) for cached remote-eval responses; {@code null} disables time-based expiry.
     */
    @Nullable
    private Integer remoteEvalCacheTtlSeconds;

    public CacheMode getCacheMode() { return cacheMode == null ? CacheMode.AUTO : cacheMode; }
    public String getCacheDirectory() { return cacheDirectory; }

    /**
     * Whether the multi-user client reconnects the SSE stream after an abnormal failure or a
     * server close. Reconnect attempts are bounded by {@link #retryPolicy}. Defaults to {@code true}.
     */
    @Nullable
    private Boolean sseReconnectOnFailure;

    /**
     * Non-blocking sticky bucket service for the multi-user client. Mutually
     * exclusive with {@link #stickyBucketService} — configure exactly one.
     * See {@link AsyncStickyBucketService} for the contract.
     *
     * <p>A failed read from either kind of service is logged and that evaluation
     * continues with normal bucketing, but none of its assignments are saved: a
     * variation bucketed without the stored assignment must not replace it.
     */
    @Nullable
    private AsyncStickyBucketService asyncStickyBucketService;

    /**
     * Executor for the client's asynchronous entry points: offloading blocking
     * {@link StickyBucketService} calls and composing async evaluations. The
     * synchronous evaluation API never uses it; it calls a blocking service on
     * the calling thread. When null, the client creates its own bounded daemon
     * pool and shuts it down in {@code shutdown()}; a caller-supplied executor
     * is never shut down by the SDK. On JDK 21+, pass
     * {@code Executors.newVirtualThreadPerTaskExecutor()} so blocking offloads
     * scale with the store instead of a fixed pool.
     */
    @Nullable
    private Executor asyncExecutor;

    /**
     * Opt-in TTL, in seconds, for caching sticky bucket reads per user
     * attributes. Null or non-positive (the default) disables caching:
     * assignments are fetched per evaluation, so assignment changes made by
     * other processes are picked up promptly. Enabling trades that freshness
     * for fewer store lookups on hot users.
     */
    @Nullable
    private Long stickyBucketCacheTtlSeconds;

    /**
     * Maximum entries in the opt-in sticky bucket read cache (default 1000).
     * Non-positive disables caching. Only meaningful when
     * {@link #stickyBucketCacheTtlSeconds} is set.
     */
    private Integer stickyBucketCacheSize;

    /**
     * How long the multi-user client waits for one sticky bucket store call, read or save
     * (default {@link #DEFAULT_STICKY_BUCKET_TIMEOUT}, 5 seconds). A read that takes longer is handled
     * like any failed read: that evaluation continues with normal bucketing and saves
     * nothing. A save that takes longer is handled like any failed save. {@link Duration#ZERO}
     * disables the timeout.
     *
     * <p>The store call itself is not cancelled. A blocking {@link StickyBucketService} called
     * by the synchronous evaluation API runs on the calling thread and is bounded by its own
     * client's timeout, not by this one.
     */
    @Nullable
    private Duration stickyBucketTimeout;

    public Duration getStickyBucketTimeout() {
        return stickyBucketTimeout == null ? DEFAULT_STICKY_BUCKET_TIMEOUT : stickyBucketTimeout;
    }

    public boolean isSseReconnectOnFailure() {
        return sseReconnectOnFailure == null || sseReconnectOnFailure;
    }

    @Nullable
    public StickyBucketService getStickyBucketService() {
        return stickyBucketService;
    }

    public void setInMemoryStickyBucketService() {
        // Thread-safe backing map: this Options instance configures the multi-user
        // GrowthBookClient, which evaluates (and therefore saves assignments) concurrently.
        this.setStickyBucketService(new InMemoryStickyBucketServiceImpl());
    }

    /**
     * Whether either flavor of sticky bucket service is configured.
     *
     * @return true when a sync or async sticky bucket service is set
     */
    public boolean isStickyBucketingConfigured() {
        return this.stickyBucketService != null || this.asyncStickyBucketService != null;
    }

    /**
     * The global attributes as a canonical JSON string (defaults to {@code "{}"} when unset).
     * Kept consistent with {@link #getGlobalAttributes()} on every mutation.
     *
     * @return the JSON string form of the global attributes; never {@code null}
     */
    public String getAttributesJson() {
        return this.attributes.get().json;
    }

    /**
     * Sets the raw global attributes JSON string.
     *
     * @param attributesJson JSON object string of global attributes, or {@code null} to clear
     * @deprecated retained for binary/source compatibility with the Lombok-generated setter this
     * method replaced; it now writes through the thread-safe attribute store. Prefer
     * {@link #setGlobalAttributes(String)} (replace) or {@link #updateGlobalAttributes(String)} (merge).
     */
    @Deprecated
    public void setAttributesJson(@Nullable String attributesJson) {
        setGlobalAttributes(attributesJson);
    }

    /**
     * Returns a fresh, caller-owned copy of the global attributes. Never returns {@code null} (an
     * empty object is returned when unset).
     *
     * <p><b>Changing the returned object has no effect on the SDK.</b> To change the attributes used
     * for evaluation, call {@link #setGlobalAttributes(String)} (replace) or
     * {@link #updateGlobalAttributes(String)} (merge). The same applies to the {@link JsonObject}
     * passed to the builder: it is copied on build, so later changes to it are ignored.
     *
     * @return a private copy of the current global attributes
     */
    public JsonObject getGlobalAttributes() {
        return this.attributes.get().parsed.deepCopy();
    }

    /**
     * Replaces all global attributes (replace semantics).
     *
     * <p>The previous attributes are discarded entirely; only the keys present in
     * {@code attributesJson} remain afterwards. A {@code null} or malformed JSON string clears the
     * attributes (they become an empty object), matching the historical behavior.
     *
     * <p>For additive updates that preserve existing keys, use
     * {@link #updateGlobalAttributes(String)} instead.
     *
     * @param attributesJson JSON object string of global attributes, or {@code null} to clear
     */
    public void setGlobalAttributes(@Nullable String attributesJson) {
        this.attributes.set(AttributesSnapshot.of(TransformationUtil.transformAttributes(attributesJson)));
    }

    /**
     * Shallow-merges the supplied attributes into the current global attributes (merge semantics),
     * mirroring the TypeScript SDK's {@code updateAttributes()}.
     *
     * <p>Merge rules:
     * <ul>
     *   <li>new keys are added;</li>
     *   <li>existing keys are overwritten with the supplied values;</li>
     *   <li>keys not mentioned in {@code attributesJson} are preserved;</li>
     *   <li>a key whose value is JSON {@code null} (e.g. {@code {"plan":null}}) is removed.</li>
     * </ul>
     *
     * <p>A {@code null} or malformed JSON string is a no-op: the existing attributes are left
     * unchanged. Only the top level is merged (shallow); nested objects are replaced wholesale.
     *
     * @param attributesJson JSON object string of attributes to merge in
     * @return {@code true} if a merge was applied, {@code false} if the input was a no-op
     *         ({@code null}, malformed, or empty)
     */
    public boolean updateGlobalAttributes(@Nullable String attributesJson) {
        return updateGlobalAttributes(TransformationUtil.transformAttributes(attributesJson));
    }

    /**
     * {@link JsonObject} overload of {@link #updateGlobalAttributes(String)}; see that method for
     * the full merge semantics (add / overwrite / preserve, and JSON {@code null} removes a key).
     *
     * <p>A {@code null} or empty argument is a no-op.
     *
     * @param attributes attributes to merge into the current global attributes
     * @return {@code true} if a merge was applied, {@code false} if the argument was {@code null} or empty
     */
    public boolean updateGlobalAttributes(@Nullable JsonObject attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return false;
        }
        // Copy the input once so the merge never reads a caller-owned object that may change
        // while updateAndGet retries.
        JsonObject changes = attributes.deepCopy();
        this.attributes.updateAndGet(current -> {
            JsonObject merged = current.parsed.deepCopy();
            for (Map.Entry<String, JsonElement> entry : changes.entrySet()) {
                JsonElement value = entry.getValue();
                if (value == null || value.isJsonNull()) {
                    merged.remove(entry.getKey());
                } else {
                    merged.add(entry.getKey(), value);
                }
            }
            return AttributesSnapshot.of(merged);
        });
        return true;
    }

    public boolean isRemoteEvalEnabled() {
        return Boolean.TRUE.equals(this.remoteEval);
    }

    /**
     * Immutable pair of the attributes' canonical JSON and its parsed form. {@code parsed} is owned
     * by the snapshot and must never be exposed or mutated; readers get a deep copy.
     */
    private static final class AttributesSnapshot {
        private static final AttributesSnapshot EMPTY = new AttributesSnapshot("{}", new JsonObject());

        private final String json;
        private final JsonObject parsed;

        private AttributesSnapshot(String json, JsonObject parsed) {
            this.json = json;
            this.parsed = parsed;
        }

        /** Takes ownership of {@code parsed}: the caller must not keep or mutate it. */
        private static AttributesSnapshot of(JsonObject parsed) {
            return new AttributesSnapshot(parsed.toString(), parsed);
        }
    }
}
