package growthbook.sdk.java;

import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nullable;
import java.time.Duration;
import com.google.gson.JsonObject;
import growthbook.sdk.java.callback.ExperimentRunCallback;
import growthbook.sdk.java.evaluators.ConditionEvaluator;
import growthbook.sdk.java.evaluators.ExperimentEvaluator;
import growthbook.sdk.java.evaluators.FeatureEvaluator;
import growthbook.sdk.java.exception.FeatureFetchException;
import growthbook.sdk.java.model.AssignedExperiment;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.Feature;
import growthbook.sdk.java.model.FeatureKey;
import growthbook.sdk.java.model.FeatureResult;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.model.RequestBodyForRemoteEval;
import growthbook.sdk.java.remoteeval.RemoteEvalCache;
import growthbook.sdk.java.remoteeval.RemoteEvalCacheKey;
import growthbook.sdk.java.remoteeval.RemoteEvalOptionsValidator;
import growthbook.sdk.java.remoteeval.RemoteEvalRequestBuilder;
import growthbook.sdk.java.remoteeval.RemoteEvalResponse;
import growthbook.sdk.java.remoteeval.RemoteEvalService;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import growthbook.sdk.java.util.GrowthBookUtils;
import growthbook.sdk.java.util.PayloadUtils;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import growthbook.sdk.java.multiusermode.configurations.EvaluationContext;
import growthbook.sdk.java.multiusermode.configurations.GlobalContext;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import growthbook.sdk.java.multiusermode.usage.FeatureUsageCallbackAdapter;
import growthbook.sdk.java.multiusermode.usage.TrackingCallbackAdapter;
import growthbook.sdk.java.plugin.PluginRegistry;
import growthbook.sdk.java.stickyBucketing.InMemoryStickyBucketServiceImpl;
import growthbook.sdk.java.stickyBucketing.StickyBucketDocWriter;
import growthbook.sdk.java.stickyBucketing.StickyBucketService;

/**
 * GrowthBook SDK class.
 * Build a context with {@link GBContext#builder()} or the {@link GBContext} constructor
 * and pass it as an argument to the class constructor.
 *
 * <p><b>Threading:</b> this class is single-threaded by design — one instance serves one
 * user, typically created per request and discarded after it (matching the JavaScript
 * SDK's per-user {@code GrowthBook} class). Instances share one mutable evaluation
 * context internally and must not be used from multiple threads concurrently. For a
 * long-lived instance shared across requests and threads, use
 * {@link growthbook.sdk.java.multiusermode.GrowthBookClient} instead.
 */
@Slf4j
public class GrowthBook implements IGrowthBook {

    private final GBContext context;

    // dependencies
    private final FeatureEvaluator featureEvaluator;
    private final ConditionEvaluator conditionEvaluator;
    private final ExperimentEvaluator experimentEvaluatorEvaluator;

    private final GrowthBookJsonUtils jsonUtils = GrowthBookJsonUtils.getInstance();

    private List<ExperimentRunCallback> callbacks;
    @Getter @Setter private JsonObject attributeOverrides;

    public EvaluationContext evaluationContext = null;
    /** True while the last sticky bucket load failed; assignments made meanwhile are not saved. */
    private boolean stickyBucketReadFailed;
    private final Map<String, AssignedExperiment> assigned;
    private final Map<String, ExperimentResult<?>> lastResults = new ConcurrentHashMap<>();
    private final PluginRegistry pluginRegistry;
    private RemoteEvalService remoteEvalService;
    private RemoteEvalCache remoteEvalCache;

    @Getter private Map<String, Object> forcedFeatureValues;
    /**
     * Initialize the GrowthBook SDK with a provided {@link GBContext}
     *
     * @param context {@link GBContext}
     */
    public GrowthBook(GBContext context) {
        this.context = context;

        this.assigned = new HashMap<>();
        this.callbacks = new ArrayList<>();
        this.featureEvaluator = new FeatureEvaluator();
        this.conditionEvaluator = new ConditionEvaluator();
        this.experimentEvaluatorEvaluator = new ExperimentEvaluator();
        this.attributeOverrides = context.getAttributes() == null ? new JsonObject() : context.getAttributes();
        this.pluginRegistry = new PluginRegistry(context.getPlugins());

        // Load sticky bucket docs on construction if a service is configured,
        refreshStickyBucketService(null);
        this.initializeEvalContext();
        this.pluginRegistry.initAll();
    }

    /**
     * No-args constructor. A {@link GBContext} with default values is created.
     * It's recommended to create your own context with {@link GBContext#builder()} or the {@link GBContext} constructor
     */
    public GrowthBook() {
        this.context = GBContext.builder().build();

        // dependencies
        this.assigned = new HashMap<>();
        this.callbacks = new ArrayList<>();
        this.featureEvaluator = new FeatureEvaluator();
        this.conditionEvaluator = new ConditionEvaluator();
        this.experimentEvaluatorEvaluator = new ExperimentEvaluator();
        this.attributeOverrides = context.getAttributes() == null ? new JsonObject() : context.getAttributes();
        this.pluginRegistry = new PluginRegistry(context.getPlugins());


        this.initializeEvalContext();
        this.pluginRegistry.initAll();
    }

    /**
     * <b>INTERNAL:</b> Constructor with injected dependencies. Useful for testing but not intended to be used
     *
     * @param context             Context
     * @param featureEvaluator    FeatureEvaluator
     * @param conditionEvaluator  ConditionEvaluator
     * @param experimentEvaluator ExperimentEvaluator
     */
    GrowthBook(GBContext context, FeatureEvaluator featureEvaluator, ConditionEvaluator conditionEvaluator, ExperimentEvaluator experimentEvaluator) {
        this.featureEvaluator = featureEvaluator;
        this.conditionEvaluator = conditionEvaluator;
        this.experimentEvaluatorEvaluator = experimentEvaluator;
        this.context = context;
        this.assigned = new HashMap<>();
        this.callbacks = new ArrayList<>();
        this.attributeOverrides = context.getAttributes() == null ? new JsonObject() : context.getAttributes();
        //this.savedGroups = context.getSavedGroups() == null ? new JsonObject() : context.getSavedGroups();
        this.pluginRegistry = new PluginRegistry(context.getPlugins());

        this.initializeEvalContext();
        this.pluginRegistry.initAll();
    }

    private void initializeEvalContext() {
        if (this.context.isRemoteEvalEnabled()) {
            refreshRemoteEvalContext();
            return;
        }

        this.evaluationContext = buildEvaluationContext(this.context.getFeatures(), this.context.getSavedGroups());
    }

    private void refreshRemoteEvalContext() {
        RemoteEvalOptionsValidator.validate(this.context);
        try {
            RemoteEvalResponse response = getRemoteEvalResponse();
            this.context.setFeatures(response.getFeatures());
            this.context.setSavedGroups(response.getSavedGroups());
        } catch (FeatureFetchException e) {
            log.warn("Remote evaluation request failed. Falling back to current local feature context.", e);
        }
        this.evaluationContext = buildEvaluationContext(this.context.getFeatures(), this.context.getSavedGroups());
    }

    private EvaluationContext buildEvaluationContext(Map<String, growthbook.sdk.java.model.Feature<?>> features, JsonObject savedGroups) {
        Options options = Options.builder()
                .enabled(this.context.getEnabled())
                .isQaMode(this.context.getIsQaMode())
                .allowUrlOverrides(this.context.getAllowUrlOverride())
                .url(this.context.getUrl())
                .apiHost(this.context.getApiHost())
                .clientKey(this.context.getClientKey())
                .remoteEval(this.context.getRemoteEval())
                .cacheKeyAttributes(this.context.getCacheKeyAttributes())
                .remoteEvalCacheSize(this.context.getRemoteEvalCacheSize())
                .stickyBucketIdentifierAttributes(this.context.getStickyBucketIdentifierAttributes())
                .stickyBucketService(this.context.getStickyBucketService())
                .trackingCallBackWithUser(new TrackingCallbackAdapter(this.context.getTrackingCallback()))
                .featureUsageCallbackWithUser(new FeatureUsageCallbackAdapter(this.context.getFeatureUsageCallback()))
                .globalForcedFeatureValues(this.forcedFeatureValues)
                .build();

        GlobalContext globalContext = GlobalContext.builder()
                .features(features)
                .savedGroups(savedGroups)
                .contextualBandits(this.context.getContextualBandits())
                .forcedFeatureValues(this.forcedFeatureValues)
                .forcedVariations(this.context.getForcedVariationsMap())
                .enabled(this.context.getEnabled())
                .qaMode(this.context.getIsQaMode())
                .build();

        UserContext userContext = new UserContext.UserContextBuilder()
                .attributes(this.context.getAttributes())
                .stickyBucketAssignmentDocs(this.context.getStickyBucketAssignmentDocs())
                .forcedVariationsMap(this.context.getForcedVariationsMap())
                .forcedFeatureValues(this.forcedFeatureValues)
                .build();

        EvaluationContext evalContext = new EvaluationContext(globalContext, userContext,
                new EvaluationContext.StackContext(), options);
        evalContext.setPluginRegistry(this.pluginRegistry);
        evalContext.setExperimentResultSink(this::recordExperimentResult);
        return evalContext;
    }

    private RemoteEvalResponse getRemoteEvalResponse() throws FeatureFetchException {
        String url = RemoteEvalRequestBuilder.normalizeUrl(this.context.getUrl());
        String cacheKey = RemoteEvalCacheKey.fromContext(
                this.context.getApiHost(),
                this.context.getClientKey(),
                this.context.getAttributes(),
                this.context.getForcedVariationsMap(),
                this.forcedFeatureValues,
                url,
                this.context.getCacheKeyAttributes()
        );

        RequestBodyForRemoteEval requestBody = RemoteEvalRequestBuilder.build(
                this.context.getAttributes(),
                this.forcedFeatureValues,
                this.context.getForcedVariationsMap(),
                url
        );
        return getRemoteEvalCache().get(cacheKey, requestBody);
    }

    private synchronized RemoteEvalService getRemoteEvalService() {
        if (this.remoteEvalService == null) {
            this.remoteEvalService = new RemoteEvalService(this.context.getApiHost(), this.context.getClientKey());
        }
        return this.remoteEvalService;
    }

    private synchronized RemoteEvalCache getRemoteEvalCache() {
        if (this.remoteEvalCache == null) {
            Integer cacheTtlSeconds = this.context.getRemoteEvalCacheTtlSeconds();
            this.remoteEvalCache = new RemoteEvalCache(
                    getRemoteEvalService(),
                    RemoteEvalRequestBuilder.normalizeCacheSize(this.context.getRemoteEvalCacheSize()),
                    null,
                    cacheTtlSeconds == null ? null : Duration.ofSeconds(cacheTtlSeconds)
            );
        }
        return this.remoteEvalCache;
    }

    private void clearRemoteEvalCache() {
        if (this.remoteEvalCache != null) {
            this.remoteEvalCache.invalidateAll();
        }
    }

    /**
     * The evaluation context for the next evaluation. With local evaluation it carries the
     * features and saved groups the {@link GBContext} holds now, so a later
     * {@link GBContext#setFeaturesJson(String)}, {@link GBContext#setFeatures(Map)} or
     * {@link GBContext#setSavedGroups(JsonObject)} is seen. With remote evaluation they come from the
     * last remote response instead.
     */
    private EvaluationContext getEvaluationContext() {
        GlobalContext global = this.evaluationContext.getGlobal();
        if (!this.context.isRemoteEvalEnabled() && global != null) {
            if (global.getFeatures() != this.context.getFeatures()) {
                global.setFeatures(this.context.getFeatures());
                global.setDerivedStickyIdentifierAttributes(null);
            }
            global.setSavedGroups(this.context.getSavedGroups());
        }
        // Reset the stackContext for every evaluation.
        this.evaluationContext.setStack(new EvaluationContext.StackContext());
        this.evaluationContext.setStickyBucketDocWriter(
                this.stickyBucketReadFailed ? StickyBucketDocWriter.DISCARDING : null);
        return this.evaluationContext;
    }

    /**
     * The evalFeature method takes a single string argument, which is the unique identifier for the feature and returns
     * a FeatureResult object.
     * <p>
     * There are a few ordered steps to evaluate a feature
     * <p>
     * 1. If the key doesn't exist in context.getFeatures()
     *  1.1 Return getFeatureResult(null, "unknownFeature")
     * 2. Loop through the feature rules (if any)
     *  2.1 If the rule has parentConditions (prerequisites) defined, loop through each one:
     *      2.1.1 Call evalFeature on the parent condition
     *          2.1.1.1 If a cycle is detected, break out of feature evaluation and return getFeatureResult(null, "cyclicPrerequisite")
     *      2.1.2 Using the evaluated parent's result, create an object
     * @param key            name of the feature
     * @param valueTypeClass the class of the generic, e.g. MyFeature.class
     * @param <ValueType>    Gson deserializable type
     * @return ValueType instance
     */
    @Nullable
    @Override
    public <ValueType> FeatureResult<ValueType> evalFeature(String key, Class<ValueType> valueTypeClass) {
        return featureEvaluator.evaluateFeature(key, getEvaluationContext(), valueTypeClass);
    }

    /**
     * Evaluates a batch of features reusing a single {@link EvaluationContext}, so shared
     * setup (attribute state, global context references) is not repeated per feature.
     *
     * @param featureKeys    the feature keys to evaluate
     * @param valueTypeClass the expected value type (typically {@code Object.class} for mixed types)
     * @param <ValueType>    the result value type
     * @return a map from feature key to its {@link FeatureResult}
     */
    @Override
    public <ValueType> Map<String, FeatureResult<ValueType>> evalFeatures(
            List<String> featureKeys,
            Class<ValueType> valueTypeClass
    ) {
        return featureEvaluator.evaluateFeatures(featureKeys, getEvaluationContext(), valueTypeClass);
    }

    /**
     * Update the user's attributes
     *
     * @param attributesJsonString user attributes JSON
     */
    @Override
    public void setAttributes(String attributesJsonString) {
        this.context.setAttributesJson(attributesJsonString);
        // Keep attributeOverrides in sync with the new attributes so that
        // refreshStickyBucketService fetches docs for the *new* user, not the old one.
        this.attributeOverrides = this.context.getAttributes();
        refreshStickyBucketService(null);
        initializeEvalContext();
    }

    public void setUrl(String url) {
        this.context.setUrl(url);
        initializeEvalContext();
    }

    public void setForcedVariations(Map<String, Integer> forcedVariations) {
        this.context.setForcedVariationsMap(forcedVariations);
        initializeEvalContext();
    }

    public void setForcedFeatureValues(Map<String, Object> forcedFeatureValues) {
        this.forcedFeatureValues = forcedFeatureValues;
        clearRemoteEvalCache();
        initializeEvalContext();
    }

    /**
     * The run method takes an Experiment object and returns an ExperimentResult.
     * There are a bunch of ordered steps to run an experiment:
     * 1. If experiment.variations has fewer than 2 variations, return getExperimentResult(experiment)
     * 2. If context.enabled is false, return getExperimentResult(experiment)
     * 3. If context.url exists
     * 4. Return if forced via context
     * 5. If experiment.active is set to false, return getExperimentResult(experiment)
     * 6. Get the user hash value and return if empty
     *  6.1 If sticky bucketing is permitted, check to see if a sticky bucket value exists. If so, skip steps 7-8.
     * 7. Apply filters and namespace
     *  7.1 If experiment.filters is set
     *  7.2 Else if experiment.namespace is set, return if not in range
     * 8. Return if any conditions are not met, return
     *  8.1 If experiment.condition is set, return if it evaluates to false
     *  8.2 If experiment.parentConditions is set (prerequisites), return if any of them evaluate to false. See the corresponding logic in evalFeature for more details. (Note that the gate flag should not be set in an experiment)
     *  8.3 Apply any url targeting based on experiment.urlPatterns, return if no match
     * 9. Choose a variation
     *  9.1 If a sticky bucket value exists, use it.
     *      9.1.1 If the found sticky bucket version is blocked (doesn't exceed experiment.minBucketVersion), then skip enrollment
     *  9.2 Else, calculate bucket ranges for the variations and choose one
     * 10. If assigned == -1, return getExperimentResult(experiment)
     * 11. If experiment has a forced variation, return
     * 12. If context.qaMode, return getExperimentResult(experiment)
     * 13. Build the result object
     * 14. Fire context.trackingCallback if set and the combination of hashAttribute, hashValue, experiment.key, and variationId has not been tracked before
     * 15. Return result
     *
     * @param experiment Experiment object
     * @return ExperimentResult instance
     * @param <ValueType> Gson deserializable type
     */
    @Override
    public <ValueType> ExperimentResult<ValueType> run(Experiment<ValueType> experiment) {
        ExperimentResult<ValueType> result = experimentEvaluatorEvaluator
                .evaluateExperiment(experiment, getEvaluationContext(), null);

        recordExperimentResult(experiment, result);

        GrowthBookUtils.fireSubscriptions(this.assigned, this.callbacks, experiment, result);

        return result;
    }

    private void recordExperimentResult(Experiment<?> experiment, ExperimentResult<?> result) {
        if (experiment.getKey() != null) {
            this.lastResults.put(experiment.getKey(), PayloadUtils.copyResult(result));
        }
    }

    /**
     * Setting your own implementation of StickyBucketService interface
     *
     * @param stickyBucketService StickyBucketService
     */
    @Override
    public void setOwnStickyBucketService(@Nullable StickyBucketService stickyBucketService) {
        this.context.setStickyBucketService(stickyBucketService);
        refreshStickyBucketService(null);
        initializeEvalContext();
    }

    /**
     * Setting default in memory implementation of StickyBucketService interface
     */
    @Override
    public void setInMemoryStickyBucketService() {
        this.context.setStickyBucketService(new InMemoryStickyBucketServiceImpl(new HashMap<>()));
        refreshStickyBucketService(null);
        initializeEvalContext();
    }

    /**
     * Returns true if the value is a truthy value
     * Only the following values are considered to be "falsy":
     * 1) null
     * 2) false
     * 3) ""
     * 4) 0
     * Everything else is considered "truthy", including empty arrays and objects.
     * If the value is "truthy", then isOn() will return true and isOff() will return false.
     * If the value is "false", then the opposite values will be returned.
     *
     * @param featureKey name of the feature
     * @return true if the value is a truthy value
     */
    @Override
    public Boolean isOn(String featureKey) {
        return this.featureEvaluator.evaluateFeature(featureKey, getEvaluationContext(), Object.class).isOn();
    }

    /**
     * Returns true if the value is a falsy value
     * Only the following values are considered to be "falsy":
     * 1) null
     * 2) false
     * 3) ""
     * 4) 0
     * Everything else is considered "truthy", including empty arrays and objects.
     * If the value is "truthy", then isOn() will return true and isOff() will return false.
     * If the value is "false", then the opposite values will be returned.
     *
     * @param featureKey name of the feature
     * @return true if the value is a truthy value
     */
    @Override
    public Boolean isOff(String featureKey) {
        return this.featureEvaluator.evaluateFeature(featureKey, getEvaluationContext(), Object.class).isOff();
    }

    /**
     * Get the feature value as a boolean
     *
     * @param featureKey   name of the feature
     * @param defaultValue boolean value to return
     * @return the found value or defaultValue
     */
    @Override
    public Boolean getFeatureValue(String featureKey, Boolean defaultValue) {
        try {
            Boolean maybeValue = (Boolean) this.featureEvaluator
                    .evaluateFeature(featureKey, getEvaluationContext(), Boolean.class).getValue();
            return maybeValue == null ? defaultValue : maybeValue;
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            return defaultValue;
        }
    }

    /**
     * Get the feature value as a string
     *
     * @param featureKey   name of the feature
     * @param defaultValue string value to return
     * @return the found value or defaultValue
     */
    @Override
    public String getFeatureValue(String featureKey, String defaultValue) {
        try {
            String maybeValue = (String) this.featureEvaluator
                    .evaluateFeature(featureKey, getEvaluationContext(), String.class).getValue();
            return maybeValue == null ? defaultValue : maybeValue;
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            return defaultValue;
        }
    }

    /**
     * Get the feature value as a float
     *
     * @param featureKey   name of the feature
     * @param defaultValue float value to return
     * @return the found value or defaultValue
     */
    @Override
    public Float getFeatureValue(String featureKey, Float defaultValue) {
        try {
            // Type erasure occurs so a Double ends up being returned
            Object maybeValue = this.featureEvaluator
                    .evaluateFeature(featureKey, getEvaluationContext(), Object.class).getValue();

            if (maybeValue == null) {
                return defaultValue;
            }

            if (maybeValue instanceof Double) {
                return ((Double) maybeValue).floatValue();
            } else if (maybeValue instanceof Long) {
                return ((Long) maybeValue).floatValue();
            } else {
                return defaultValue;
            }
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            return defaultValue;
        }
    }

    /**
     * Get the feature value as an integer
     *
     * @param featureKey   name of the feature
     * @param defaultValue integer value to return
     * @return the found value or defaultValue
     */
    @Override
    public Integer getFeatureValue(String featureKey, Integer defaultValue) {
        try {
            Object maybeValue = this.featureEvaluator
                    .evaluateFeature(featureKey, getEvaluationContext(), Object.class).getValue();

            if (maybeValue == null) {
                return defaultValue;
            }

            if (maybeValue instanceof Double) {
                return ((Double) maybeValue).intValue();
            } else if (maybeValue instanceof Long) {
                return ((Long) maybeValue).intValue();
            } else {
                return defaultValue;
            }
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            return defaultValue;
        }
    }

    /**
     * Get the feature value as an Object. This may be useful for implementations that do not use Gson.
     *
     * @param featureKey   feature identifier
     * @param defaultValue default object value
     * @return Object
     */
    @Override
    public Object getFeatureValue(String featureKey, Object defaultValue) {
        try {
            Object maybeValue = this.featureEvaluator
                    .evaluateFeature(featureKey, getEvaluationContext(), defaultValue.getClass()).getValue();
            return maybeValue == null ? defaultValue : maybeValue;
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            return defaultValue;
        }
    }

    /**
     * Get the feature value as a Gson-deserializable.
     * If your class requires a custom deserializer, use {@link #getFeatureValue(String, Object)} instead and deserialize it with your own Gson instance.
     *
     * @param featureKey              feature identifier
     * @param defaultValue            default generic class
     * @param gsonDeserializableClass the class of the generic, e.g. MyFeature.class
     * @param <ValueType>             Gson deserializable type
     * @return ValueType instance
     */
    @Override
    public <ValueType> ValueType getFeatureValue(String featureKey, ValueType defaultValue, Class<ValueType> gsonDeserializableClass) {
        try {
            Object maybeValue = this.featureEvaluator
                    .evaluateFeature(featureKey, getEvaluationContext(), gsonDeserializableClass).getValue();
            if (maybeValue == null) {
                return defaultValue;
            }

            String stringValue = jsonUtils.gson.toJson(maybeValue);

            return jsonUtils.gson.fromJson(stringValue, gsonDeserializableClass);
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            return defaultValue;
        }
    }

    /**
     * Evaluate a condition for a set of user attributes based on the provided condition.
     * The condition syntax closely resembles MongoDB's syntax.
     * This is defined in the Feature's targeting conditions' Advanced settings
     * <p>
     * This is the main function used to evaluate a condition. It loops through the condition key/value pairs and checks each entry:
     * <p>
     * 1. If condition key is $or, check if evalOr(attributes, condition["$or"]) is false. If so, break out of the loop and return false
     * 2. If condition key is $nor, check if !evalOr(attributes, condition["$nor"]) is false. If so, break out of the loop and return false
     * 3. If condition key is $and, check if evalAnd(attributes, condition["$and"]) is false. If so, break out of the loop and return false
     * 4. If condition key is $not, check if !evalCondition(attributes, condition["$not"]) is false. If so, break out of the loop and return false
     * 5. Otherwise, check if evalConditionValue(value, getPath(attributes, key)) is false. If so, break out of the loop and return false
     * If none of the entries failed their checks, evalCondition returns true
     * @param attributesJsonString A JsonObject of the user attributes to evaluate
     * @param conditionJsonString A JsonObject of the condition
     * @return Whether the condition should be true for the user
     */
    @Override
    public Boolean evaluateCondition(String attributesJsonString, String conditionJsonString) {
        try {
            JsonObject attributesJson = jsonUtils.gson.fromJson(attributesJsonString, JsonObject.class);
            JsonObject conditionJson = jsonUtils.gson.fromJson(conditionJsonString, JsonObject.class);
            JsonObject savedGroupsJson = jsonUtils.gson.fromJson(this.context.getSavedGroups(), JsonObject.class);
            return conditionEvaluator.evaluateCondition(attributesJson, conditionJson, savedGroupsJson);
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            return false;
        }
    }

    /**
     * Get the feature value as a double
     *
     * @param featureKey   name of the feature
     * @param defaultValue integer value to return
     * @return the found value or defaultValue
     */
    @Override
    public Double getFeatureValue(String featureKey, Double defaultValue) {
        try {
            Object maybeValue = this.featureEvaluator
                    .evaluateFeature(featureKey, getEvaluationContext(), Object.class).getValue();

            if (maybeValue == null) {
                return defaultValue;
            }

            if (maybeValue instanceof Double) {
                return (Double) maybeValue;
            } else if (maybeValue instanceof Long) {
                return ((Long) maybeValue).doubleValue();
            } else {
                return defaultValue;
            }
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            return defaultValue;
        }
    }

    /**
     * Evaluate a feature using a type-safe {@link FeatureKey} instead of a raw string key.
     * The key carries both the feature identifier and its value type, so a mistyped key
     * becomes a compile-time error rather than a silent runtime miss.
     *
     * <p>As with {@link #evalFeature(String, Class)}, the returned result's
     * {@link FeatureResult#getValue()} is the raw evaluated value (a boxed primitive, or a
     * {@code Map}/{@code List} for object and array features); it is <em>not</em> deserialized
     * into the key's value type. To obtain a deserialized instance of a complex type, use
     * {@link #getFeatureValue(FeatureKey, Object)}.
     *
     * @param featureKey  typed feature key, e.g. {@code Features.NEW_HOME}
     * @param <T> feature value type carried by the key
     * @return the feature result
     */
    @Nullable
    @Override
    public <T> FeatureResult<T> getFeature(FeatureKey<T> featureKey) {
        return evalFeature(featureKey.getKey(), featureKey.getValueType());
    }

    @Override
    public Boolean isOn(FeatureKey<?> featureKey) {
        return isOn(featureKey.getKey());
    }

    @Override
    public Boolean isOff(FeatureKey<?> featureKey) {
        return isOff(featureKey.getKey());
    }

    @Override
    public <T> T getFeatureValue(FeatureKey<T> featureKey, T defaultValue) {
        return getFeatureValue(featureKey.getKey(), defaultValue, featureKey.getValueType());
    }

    @Override
    public Boolean getBooleanFeature(FeatureKey<Boolean> featureKey) {
        return getBooleanFeature(featureKey, false);
    }

    @Override
    public Boolean getBooleanFeature(FeatureKey<Boolean> featureKey, Boolean defaultValue) {
        return getFeatureValue(featureKey.getKey(), defaultValue);
    }

    @Override
    public String getStringFeature(FeatureKey<String> featureKey, String defaultValue) {
        return getFeatureValue(featureKey.getKey(), defaultValue);
    }

    @Override
    public Integer getIntegerFeature(FeatureKey<Integer> featureKey, Integer defaultValue) {
        return getFeatureValue(featureKey.getKey(), defaultValue);
    }

    @Override
    public Double getDoubleFeature(FeatureKey<Double> featureKey, Double defaultValue) {
        return getFeatureValue(featureKey.getKey(), defaultValue);
    }

    @Override
    public Float getFloatFeature(FeatureKey<Float> featureKey, Float defaultValue) {
        return getFeatureValue(featureKey.getKey(), defaultValue);
    }

    // endregion Typed feature access

    /**
     * Releases this instance's transient state: clears registered {@link ExperimentRunCallback}s, the
     * tracked experiment assignments, and the results exposed by {@link #getAllResults()}, then shuts
     * down any remote-eval resources. After this call {@link #getAllResults()} starts empty again.
     */
    @Override
    public void destroy() {
        this.callbacks = new ArrayList<>();
        this.assigned.clear();
        this.lastResults.clear();
        if (this.remoteEvalCache != null) {
            this.remoteEvalCache.shutdown();
        }
        if (this.remoteEvalService != null) {
            this.remoteEvalService.close();
        }
        // Flush registered plugins (including the built-in tracking plugin) so
        // any buffered events are sent before the instance is discarded.
        if (this.pluginRegistry != null) {
            this.pluginRegistry.closeAll();
        }
    }

    /**
     * The feature definitions the SDK has currently loaded, keyed by feature key. In the single-context
     * path these come from the {@link GBContext} — typically seeded at construction or pushed in by a
     * repository through {@link #featuresAPIModelSuccessfully(String)}.
     *
     * <p>Read-only: returns a defensive, unmodifiable snapshot. Returns an empty map — never
     * {@code null} — before any features are loaded.
     *
     * @return an unmodifiable snapshot of the loaded features
     */
    @Override
    public Map<String, Feature<?>> getFeatures() {
        Map<String, Feature<?>> source = this.context.getFeatures();
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        return Collections.unmodifiableMap(PayloadUtils.copyFeatures(source));
    }

    /**
     * The auto-experiment definitions carried by the current payload's {@code experiments} array.
     *
     * <p>Read-only. This array is only delivered by the features endpoint, which the single-context
     * {@code GrowthBook} does not retain — features reach it as already-parsed {@link GBContext} state
     * with no {@code experiments} source — so this always returns empty here. Returns an empty list,
     * never {@code null}.
     *
     * @return an unmodifiable snapshot of the loaded experiments
     */
    @Override
    public List<Experiment<?>> getExperiments() {
        return Collections.emptyList();
    }

    /**
     * The current feature payload, in the same shape as the features endpoint response, reconstructed
     * from the in-memory {@link GBContext} state. Because that state is always plaintext, this equals
     * {@link #getDecryptedPayload()}.
     *
     * <p>Read-only: returns a fresh object the caller may mutate freely. Returns an empty object —
     * never {@code null} — before load.
     *
     * @return the payload as a JSON object
     */
    @Override
    public JsonObject getPayload() {
        return PayloadUtils.reconstructPayload(
                this.context.getFeatures(),
                this.context.getSavedGroups(),
                this.context.getContextualBandits());
    }

    /**
     * The current payload with encrypted fields decrypted. In the single-context path the
     * {@link GBContext} state is already plaintext, so this is equal to {@link #getPayload()}.
     *
     * <p>Read-only: returns a fresh object the caller may mutate freely. Returns an empty object —
     * never {@code null} — before load.
     *
     * @return the decrypted payload as a JSON object
     */
    @Override
    public JsonObject getDecryptedPayload() {
        return getPayload();
    }

    /**
     * The last {@link ExperimentResult} observed for every experiment evaluated by this instance so
     * far, keyed by experiment key — from direct {@link #run(Experiment)} calls and from experiments
     * triggered by feature rules (including those assigned by remote evaluation), whether or not the
     * user was bucketed in. Last write wins per key.
     *
     * <p>Read-only: returns a defensive, unmodifiable snapshot. Returns an empty map — never
     * {@code null} — before any experiment has been run. Experiments with a {@code null} key are not
     * tracked.
     *
     * @return an unmodifiable snapshot of the most recent experiment results
     */
    @Override
    public Map<String, ExperimentResult<?>> getAllResults() {
        Map<String, ExperimentResult<?>> snapshot = new LinkedHashMap<>(this.lastResults.size());
        for (Map.Entry<String, ExperimentResult<?>> entry : this.lastResults.entrySet()) {
            snapshot.put(entry.getKey(), PayloadUtils.copyResult(entry.getValue()));
        }
        return Collections.unmodifiableMap(snapshot);
    }

    /**
     * This method add new callback to list of ExperimentRunCallback
     * @param callback ExperimentRunCallback interface
     */
    @Override
    public void subscribe(ExperimentRunCallback callback) {
        this.callbacks.add(callback);
    }

    /**
     * Call this whenever features are refreshed so that sticky bucket assignment docs are
     * reloaded for the current user.
     * <pre>
     *   repository.onFeaturesRefresh(gb::featuresAPIModelSuccessfully);
     * </pre>
     * Passing the new features JSON allows {@code deriveStickyBucketIdentifierAttributes} to
     * pick up any new {@code hashAttribute}/{@code fallbackAttribute} values introduced by the
     * updated feature definitions before re-fetching docs from the service.
     *
     * @param featuresDataModel JSON string returned by the GrowthBook SDK endpoint.
     *                          See <a href="https://docs.growthbook.io/app/api#sdk-connection-endpoints">SDK Connection Endpoints</a>
     */
    @Override
    public void featuresAPIModelSuccessfully(String featuresDataModel) {
        refreshStickyBucketService(featuresDataModel);
    }

    /**
     * This method return boolean result if feature enabled by environment it would be present in context
     * @param featureKey Feature name
     * @return Whether feature is present in GBContext
     */
    @Override
    public Boolean isFeatureEnabled(String featureKey) {
        return context.getFeatures() != null && context.getFeatures().containsKey(featureKey);
    }

    private void refreshStickyBucketService(@Nullable String featuresDataModel) {
        // The flag changes only when a load ran: a refresh that throws before reaching the store
        // must not re-enable saving after an earlier failed load.
        if (context.getStickyBucketService() != null) {
            this.stickyBucketReadFailed =
                    !GrowthBookUtils.loadStickyBuckets(context, featuresDataModel, attributeOverrides);
            // Sync updated docs into the evaluation context so the next evalFeature call sees them.
            if (evaluationContext != null && evaluationContext.getUser() != null) {
                evaluationContext.getUser().setStickyBucketAssignmentDocs(context.getStickyBucketAssignmentDocs());
            }
        }
    }
}
