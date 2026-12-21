package growthbook.sdk.java.evaluators;

import com.google.gson.JsonObject;
import growthbook.sdk.java.model.GeneratedStickyBucketAssignmentDocModel;
import growthbook.sdk.java.multiusermode.ExperimentTracker;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import growthbook.sdk.java.util.GrowthBookUtils;
import growthbook.sdk.java.model.HashAttributeAndHashValue;
import growthbook.sdk.java.model.Namespace;
import growthbook.sdk.java.model.ParentCondition;
import growthbook.sdk.java.model.BucketRange;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.FeatureResult;
import growthbook.sdk.java.model.FeatureResultSource;
import growthbook.sdk.java.model.Filter;
import growthbook.sdk.java.model.StickyBucketVariation;
import growthbook.sdk.java.model.TrackData;
import growthbook.sdk.java.model.VariationMeta;
import growthbook.sdk.java.multiusermode.DeferredTrackingBuffer;
import growthbook.sdk.java.multiusermode.configurations.EvaluationContext;
import growthbook.sdk.java.multiusermode.usage.EventLoggerDispatch;
import growthbook.sdk.java.multiusermode.usage.TrackingCallbackWithUser;
import growthbook.sdk.java.plugin.PluginRegistry;
import growthbook.sdk.java.stickyBucketing.StickyBucketDocWriter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.*;

/**
 * <b>INTERNAL</b>: Implementation of experiment evaluation
 */
@Slf4j
public class ExperimentEvaluator implements IExperimentEvaluator {

    private final ConditionEvaluator conditionEvaluator = new ConditionEvaluator();
    private final GrowthBookJsonUtils jsonUtils = GrowthBookJsonUtils.getInstance();
    private final ExperimentTracker experimentTracker = new ExperimentTracker();


    /**
     * Takes Context, Experiment and returns Experiment Result
     *
     * @param experiment Experiment
     * @param context    EvaluationContext
     * @param featureId  String(can be null)
     * @return ExperimentResult
     */
    @Override
    public <ValueType> ExperimentResult<ValueType> evaluateExperiment(Experiment<ValueType> experiment,
                                                                      EvaluationContext context,
                                                                      @Nullable String featureId) {

        // If less than 2 variations, return immediately (not in experiment, variation 0)
        ArrayList<ValueType> experimentVariations = experiment.getVariations();
        if (experimentVariations == null) {
            experimentVariations = new ArrayList<>();
        }

        // If not enabled, return immediately (not in experiment, variation 0)
        Boolean isEnabled = Optional.ofNullable(context.getOptions().getEnabled()).orElse(Boolean.FALSE);
        if (!isEnabled || experimentVariations.size() < 2) {
            return getExperimentResult(context, experiment, -1, false, featureId, null, null);
        }

        // Query string overrides
        Integer override = GrowthBookUtils.getQueryStringOverride(experiment.getKey(), context.getOptions().getUrl(), experimentVariations.size());
        if (override != null) {
            return getExperimentResult(context, experiment, override, false, featureId, null, null);
        }

        // If no forced variation, not in experiment, variation 0
        // If context.forcedVariations[experiment.trackingKey] is defined,
        // return immediately (not in experiment, forced variation)
        Integer forcedVariation = getForcedVariation(experiment.getKey(), context);
        if (forcedVariation != null) {
            return getExperimentResult(context, experiment, forcedVariation, false, featureId, null, null);
        }

        // If experiment is not active, not in experiment, variation 0
        if (experiment.getIsActive() != null && !experiment.getIsActive()) {
            return getExperimentResult(context, experiment, -1, false, featureId, null, null);
        }

        String fallBack = null;
        if (isStickyBucketingEnabledForExperiment(context, experiment)) {
            fallBack = experiment.getFallbackAttribute();
        }

        // Get the user hash attribute and value
        // (context.attributes[experiment.hashAttribute || "id"])
        // and if empty, return immediately (not in experiment, variationId 0)
        HashAttributeAndHashValue hashAttribute = GrowthBookUtils.getHashAttribute(
                experiment.getHashAttribute(),
                fallBack,
                context.getUser().getAttributes()
        );

        // Skip because missing hashAttribute
        if (hashAttribute.getHashValue().isEmpty() || hashAttribute.getHashValue().equals("null")) {
            return getExperimentResult(context, experiment, -1, false, featureId, null, null);
        }

        int assigned = -1;
        boolean foundStickyBucket = false;
        boolean stickyBucketVersionIsBlocked = false;

        if (isStickyBucketingEnabledForExperiment(context, experiment)) {
            int bucketVersion = experiment.getBucketVersion() != null ? experiment.getBucketVersion() : 0;
            int minBucketVersion = experiment.getMinBucketVersion() != null ? experiment.getMinBucketVersion() : 0;
            List<VariationMeta> meta = experiment.getMeta() != null ? experiment.getMeta() : new ArrayList<>();
            StickyBucketVariation stickyBucketVariation = GrowthBookUtils.getStickyBucketVariation(
                    context,
                    experiment.getKey(),
                    experiment.getHashAttribute(),
                    experiment.getFallbackAttribute(),
                    bucketVersion,
                    minBucketVersion,
                    meta
            );

            foundStickyBucket = stickyBucketVariation.getVariation() >= 0;
            assigned = stickyBucketVariation.getVariation();
            stickyBucketVersionIsBlocked = Boolean.TRUE.equals(stickyBucketVariation.getVersionIsBlocked());
        }

        // Some checks are not needed if we already have a sticky bucket
        if (!foundStickyBucket) {

            List<Filter> filters = experiment.getFilters();
            @Deprecated
            Namespace namespace = experiment.getNamespace();

            if (filters != null) {

                // Exclude if user is filtered out (used to be called "namespace")
                if (GrowthBookUtils.isFilteredOut(filters, context.getUser().getAttributes())) {
                    return getExperimentResult(context, experiment, -1, false, featureId, null, null);
                }
            } else if (namespace != null) {

                // If experiment namespace is set, check if the hash value is included in the range, and if not
                // user is not in the experiment, variation 0.
                Boolean isInNamespace = GrowthBookUtils.inNameSpace(hashAttribute.getHashValue(), namespace);
                if (!isInNamespace) {
                    return getExperimentResult(context, experiment, -1, false, featureId, null, null);
                }
            }

            // Evaluate the condition JSON
            // can it be instead JsonObject
            JsonObject conditionJson = experiment.getConditionJson();
            if (conditionJson != null) {
                Boolean shouldEvaluate = conditionEvaluator.evaluateCondition(context.getUser().getAttributes(), conditionJson, context.getGlobal().getSavedGroups());

                // If experiment.condition is set and the condition evaluates to false,
                // return immediately (not in experiment, variationId 0)
                if (!shouldEvaluate) {
                    return getExperimentResult(context, experiment, -1, false, featureId, null, null);
                }
            }

            // 10. Exclude if prerequisites are not met
            List<ParentCondition> parenConditions = experiment.getParentConditions();
            if (parenConditions != null) {
                final Set<String> evaluatedFeatures = new HashSet<>(context.getStack().getEvaluatedFeatures());

                for (ParentCondition parentCondition : parenConditions) {
                    context.getStack().setEvaluatedFeatures(new HashSet<>(evaluatedFeatures));

                    FeatureResult<ValueType> parentResult = new FeatureEvaluator().evaluateFeature(
                            parentCondition.getId(),
                            context,
                            null
                    );

                    if (parentResult.getSource() != null) {
                        if (parentResult.getSource().equals(FeatureResultSource.CYCLIC_PREREQUISITE)) {
                            return getExperimentResult(context, experiment, -1, false, featureId, null, null);
                        }
                    }

                    Map<String, Object> evalObj = new HashMap<>();
                    if (parentResult.getValue() != null) {
                        evalObj.put("value", parentResult.getValue());
                    }
                    JsonObject attributesJson = GrowthBookJsonUtils.getInstance().gson.toJsonTree(evalObj).getAsJsonObject();

                    boolean evalCondition = conditionEvaluator.evaluateCondition(
                            attributesJson,
                            parentCondition.getCondition(),
                            context.getGlobal().getSavedGroups()
                    );

                    // blocking prerequisite eval failed: feature evaluation fails
                    if (!evalCondition) {
                        log.info("Feature blocked by prerequisite");
                        return getExperimentResult(context, experiment, -1, false, featureId, null, null);
                    }
                }
            }
        }


        String seed = experiment.getSeed();
        if (seed == null) {
            seed = experiment.getKey();
        }
        Integer hashVersion = experiment.getHashVersion();
        if (hashVersion == null) {
            hashVersion = 1;
        }
        Double hash = GrowthBookUtils.hash(hashAttribute.getHashValue(), hashVersion, seed);

        // Get the variation from the sticky bucket or get bucket ranges and choose variation
        if (hash == null) {
            return getExperimentResult(context, experiment, -1, false, featureId, null, null);
        }

        if (!foundStickyBucket) {
            // Set default variation weights and coverage if not set
            // Weights
            ArrayList<Double> weights = experiment.getWeights();
            if (weights == null) {
                weights = GrowthBookUtils.getEqualWeights(experiment.getVariations().size());
            }

            // Coverage
            Double coverage = experiment.getCoverage();
            if (coverage == null) {
                coverage = 1.0;
            }

            // Bucket ranges
            ArrayList<BucketRange> bucketRanges = experiment.getRanges();
            if (bucketRanges == null) {
                bucketRanges = GrowthBookUtils.getBucketRanges(
                        experiment.getVariations().size(),
                        coverage,
                        weights
                );
            }

            assigned = GrowthBookUtils.chooseVariation(hash, bucketRanges);

        }

        // Unenroll if any prior sticky buckets are blocked by version
        if (stickyBucketVersionIsBlocked) {
            return getExperimentResult(context, experiment, -1, false, featureId, null, true);
        }

        // Assigned variations
        // If not assigned a variation (-1), not in experiment, variation 0
        if (assigned < 0) {
            // NOTE: While a hash is used to determine if the user is assigned a variation, since they aren't, hash passed is null
            return getExperimentResult(context, experiment, -1, false, featureId, null, null);
        }

        // If experiment has a forced index, not in experiment, variation is the forced experiment
        Integer force = experiment.getForce();
        if (force != null) {
            return getExperimentResult(context, experiment, force, false, featureId, null, null);
        }

        // If QA mode is enabled, not in experiment, variation 0
        if (Boolean.TRUE.equals(context.getOptions().getIsQaMode())) {
            return getExperimentResult(context, experiment, -1, false, featureId, null, null);
        }

        // User is in an experiment.
        // Call the tracking callback with the result.
        ExperimentResult<ValueType> result = getExperimentResult(context, experiment, assigned, true, featureId, hash, foundStickyBucket);

        // Persist sticky bucket
        if (isStickyBucketingEnabledForExperiment(context, experiment)) {

            Map<String, String> assignments = new HashMap<>();
            assignments.put(
                    GrowthBookUtils.getStickyBucketExperimentKey(
                            experiment.getKey(),
                            experiment.getBucketVersion()),
                    result.getKey()
            );

            GeneratedStickyBucketAssignmentDocModel docModel = GrowthBookUtils.generateStickyBucketAssignmentDoc(
                    context.getUser().getStickyBucketAssignmentDocs(),
                    hashAttribute.getHashAttribute(),
                    hashAttribute.getHashValue(),
                    assignments);

            if (docModel.isChanged()) {

                // update local docs
                if (context.getUser().getStickyBucketAssignmentDocs() == null) {
                    context.getUser().setStickyBucketAssignmentDocs(new HashMap<>());
                }

                context.getUser().getStickyBucketAssignmentDocs().put(
                        docModel.getKey(),
                        docModel.getStickyAssignmentsDocument()
                );

                StickyBucketDocWriter docWriter = context.getStickyBucketDocWriter();
                if (docWriter != null) {
                    docWriter.write(docModel.getStickyAssignmentsDocument());
                } else if (context.getOptions().getStickyBucketService() != null) {
                    try {
                        context.getOptions().getStickyBucketService().saveAssignments(docModel.getStickyAssignmentsDocument());
                    } catch (RuntimeException e) {
                        log.warn("Sticky bucket service failed to save assignments; continuing without persisting them.", e);
                    }
                }
            }
        }

        DeferredTrackingBuffer deferredTracking = context.getDeferredTracking();
        if (deferredTracking != null) {
            deferredTracking.add(experiment, result, context.getUser());
        } else {
            // Fire once per unique (hashAttribute, hashValue, experiment.key, variationId).
            trackExposure(context, experiment, result, context.isSuppressTrackingErrors());
        }

        return result;
    }

    private <ValueType> ExperimentResult<ValueType> getExperimentResult(
            EvaluationContext context,
            Experiment<ValueType> experiment,
            Integer variationIndex,
            Boolean hashUsed,
            String featureId,
            @Nullable Double hashBucket,
            @Nullable Boolean stickyBucketUsed
    ) {
        boolean inExperiment = true;
        Integer targetVariationIndex = variationIndex;

        ArrayList<ValueType> experimentVariations = experiment.getVariations();
        if (experimentVariations == null) {
            experimentVariations = new ArrayList<>();
        }

        // If assigned variation is not valid, use the baseline
        // and mark the user as not in the experiment
        if (targetVariationIndex < 0 || targetVariationIndex >= experimentVariations.size()) {
            // Set to 0
            targetVariationIndex = 0;
            inExperiment = false;
        }

        String fallBack = null;
        if (isStickyBucketingEnabledForExperiment(context, experiment)) {
            fallBack = experiment.getFallbackAttribute();
        }
        HashAttributeAndHashValue hashAttribute = GrowthBookUtils.getHashAttribute(
                experiment.getHashAttribute(),
                fallBack,
                context.getUser().getAttributes());

        List<VariationMeta> experimentMeta = new ArrayList<>();

        if (experiment.getMeta() != null) {
            experimentMeta = experiment.getMeta();
        }

        VariationMeta meta = null;
        if (experimentMeta.size() > targetVariationIndex) {
            meta = experimentMeta.get(targetVariationIndex);
        }

        String key = meta != null ? meta.getKey() : targetVariationIndex + "";
        String name = meta != null ? meta.getName() : null;
        Boolean passThrough = meta != null ? meta.getPassThrough() : null;

        ValueType targetValue = null;
        if (experiment.getVariations().size() > targetVariationIndex) {
            targetValue = experiment.getVariations().get(targetVariationIndex);
        }

        return ExperimentResult
                .<ValueType>builder()
                .inExperiment(inExperiment)
                .variationId(variationIndex)
                .value(targetValue)
                .hashAttribute(hashAttribute.getHashAttribute())
                .hashValue(hashAttribute.getHashValue())
                .key(key)
                .featureId(featureId)
                .hashUsed(hashUsed)
                .stickyBucketUsed(stickyBucketUsed != null ? stickyBucketUsed : false)
                .name(name)
                .bucket(hashBucket)
                .passThrough(passThrough)
                .build();
    }

    /**
     * Fires tracking callbacks for experiments that were evaluated remotely (a feature rule's
     * {@code tracks}). De-duplicates per {@code (hashAttribute, hashValue, experimentKey, variationId)}
     * using the same {@link ExperimentTracker} as local evaluation, so reusing a cached remote-eval
     * response does not re-fire exposure events.
     */
    public <ValueType> void fireRemoteEvaluationTracks(
            @Nullable List<TrackData<ValueType>> tracks,
            EvaluationContext context
    ) {
        if (tracks == null) {
            return;
        }

        DeferredTrackingBuffer deferredTracking = context.getDeferredTracking();
        if (deferredTracking == null
                && context.getOptions().getTrackingCallBackWithUser() == null
                && context.getOptions().getEventLogger() == null
                && context.getPluginRegistry() == null) {
            return;
        }
        for (TrackData<ValueType> track : tracks) {
            if (track == null
                    || track.getExperiment() == null
                    || track.getResult() == null
                    || track.getExperiment().getKey() == null
                    || track.getExperiment().getVariations() == null) {
                log.debug("Skipping malformed remote evaluation tracking payload.");
                continue;
            }
            if (deferredTracking != null) {
                deferredTracking.add(track.getExperiment(), track.getResult(), context.getUser());
            } else {
                // Remote-eval track payloads never propagate a callback failure.
                trackExposure(context, track.getExperiment(), track.getResult(), true);
            }
        }
    }

    /**
     * Prefix for the dedup key of the event sinks (event logger and plugins). The user's
     * {@code trackingKey} never starts with a NUL character, so the two keys cannot collide.
     */
    private static final String EVENT_SINKS_KEY_PREFIX = "\u0000event-sinks:";

    /**
     * Fires the user tracking callback for a single exposure. A throwing callback propagates to
     * {@code trackExposure}, which decides whether to retry, log or rethrow.
     */
    private <ValueType> void fireTrackingCallback(
            EvaluationContext context,
            Experiment<ValueType> experiment,
            ExperimentResult<ValueType> result
    ) {
        TrackingCallbackWithUser callback = context.getOptions().getTrackingCallBackWithUser();
        if (callback != null) {
            callback.onTrack(experiment, result, context.getUser());
        }
    }

    /**
     * Fires the structured {@link EventLoggerDispatch event logger} and any registered plugins for a
     * single exposure. Both isolate their own failures, so neither can affect evaluation.
     */
    private <ValueType> void fireEventSinks(
            EvaluationContext context,
            Experiment<ValueType> experiment,
            ExperimentResult<ValueType> result
    ) {
        EventLoggerDispatch.fireExperimentViewedEvent(context.getOptions(), experiment, result, context.getUser());
        PluginRegistry pluginRegistry = context.getPluginRegistry();
        if (pluginRegistry != null) {
            pluginRegistry.fireExperimentViewed(experiment, result,
                    context.getUser() != null ? context.getUser().getAttributes() : null);
        }
    }

    /**
     * Deduped exposure delivery to the tracking callback, the event logger and plugins.
     *
     * <p>Each consumer runs independently, as in the TypeScript SDK: a throwing callback cannot stop
     * the {@code Experiment Viewed} event or the plugins. On the multi-user client a throwing callback
     * un-marks the exposure's dedup key, so the callback is retried on a later evaluation instead of
     * being lost. For such an exposure the event logger and plugins are recorded under a separate key
     * that is never un-marked, so the retry re-runs only the callback and they receive the exposure
     * once; exposures whose callback succeeds add no second tracker entry. The single-user
     * {@code GrowthBook} class keeps its existing behavior: the key stays marked, the exposure is not
     * retried, and the callback failure is rethrown after the event logger and plugins have run.
     *
     * @param suppressErrors log the callback failure instead of rethrowing it
     */
    private <ValueType> void trackExposure(EvaluationContext context,
                                           Experiment<ValueType> experiment,
                                           ExperimentResult<ValueType> result,
                                           boolean suppressErrors) {
        ExperimentTracker tracker = trackerFor(context);
        String key = trackingKey(experiment, result);
        Object claim = tracker.markIfFirst(key);
        if (claim == null) {
            return;
        }

        RuntimeException callbackFailure = null;
        try {
            fireTrackingCallback(context, experiment, result);
        } catch (RuntimeException e) {
            callbackFailure = e;
        }

        boolean retry = callbackFailure != null && context.isSuppressTrackingErrors();
        String sinksKey = EVENT_SINKS_KEY_PREFIX + key;
        if (retry) {
            // Remember that the sinks fired, so the retry re-runs only the callback. Marked before the
            // exposure key is released below, so a concurrent retry always sees it.
            if (tracker.markIfFirst(sinksKey) != null) {
                fireEventSinks(context, experiment, result);
            }
        } else if (!tracker.isExperimentTracked(sinksKey)) {
            // Delivered sinks are only recorded for exposures whose callback failed, so a successful
            // exposure takes one tracker entry, not two.
            fireEventSinks(context, experiment, result);
        }

        if (callbackFailure != null) {
            if (retry) {
                tracker.untrack(key, claim);
            }
            if (!suppressErrors) {
                throw callbackFailure;
            }
            log.error(retry
                    ? "Tracking callback failed; the exposure will be retried on the next evaluation."
                    : "Tracking callback failed.", callbackFailure);
        }
    }

    /**
     * The multi-user client shares one right-sized tracker across evaluations
     * (carried on the context); without it, each evaluator instance — including
     * the fresh one allocated per prerequisite evaluation — dedupes against its
     * own small local cache.
     */
    private ExperimentTracker trackerFor(EvaluationContext context) {
        ExperimentTracker shared = context.getSharedExperimentTracker();
        return shared != null ? shared : this.experimentTracker;
    }

    private <ValueType> String trackingKey(Experiment<ValueType> experiment, ExperimentResult<ValueType> result) {
        return (result.getHashAttribute() != null ? result.getHashAttribute() : "")
                + (result.getHashValue() != null ? result.getHashValue() : "")
                + experiment.getKey() + result.getVariationId();
    }

    private <ValueType> boolean isStickyBucketingEnabledForExperiment(EvaluationContext context,
                                                                      Experiment<ValueType> experiment) {
        return context.getOptions().isStickyBucketingConfigured()
                && !Boolean.TRUE.equals(experiment.getDisableStickyBucketing());
    }

    private Integer getForcedVariation(String key, EvaluationContext evaluationContext) {
        Map<String, Integer> userForcedVariations = evaluationContext.getUser() != null
                ? evaluationContext.getUser().getForcedVariationsMap()
                : null;
        if (userForcedVariations != null && userForcedVariations.containsKey(key)) {
            return userForcedVariations.get(key);
        }

        Map<String, Integer> globalForcedVariations = evaluationContext.getGlobal() != null
                ? evaluationContext.getGlobal().getForcedVariations()
                : null;
        if (globalForcedVariations != null && globalForcedVariations.containsKey(key)) {
            return globalForcedVariations.get(key);
        }

        return null;
    }
}
