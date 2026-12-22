package growthbook.sdk.java.interleave;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import growthbook.sdk.java.callback.InterleaveExposureCallback;
import growthbook.sdk.java.evaluators.FeatureEvaluator;
import growthbook.sdk.java.model.InterleavingDefinition;
import growthbook.sdk.java.model.InterleavingVariation;
import growthbook.sdk.java.multiusermode.configurations.EvaluationContext;
import growthbook.sdk.java.multiusermode.configurations.GlobalContext;
import growthbook.sdk.java.plugin.PluginRegistry;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import growthbook.sdk.java.util.GrowthBookUtils;
import growthbook.sdk.java.util.StringUtils;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * <b>INTERNAL</b>: not part of the supported API. Use {@code GrowthBookClient.interleave} or
 * {@code GrowthBook.interleave}.
 *
 * <p>Runs interleaving experiments for both entry points. Safe for concurrent use as long as each
 * call gets its own {@link EvaluationContext}.
 */
@Slf4j
public final class Interleaver {

    /**
     * Prefix of the generated feature that carries an interleaving experiment's targeting
     */
    public static final String FEATURE_PREFIX = "$interleave:";

    private static final int RANKER_COUNT = 2;
    private static final int CONTROL = 0;
    private static final int TREATMENT = 1;
    private static final int FALLBACK = -1;

    /**
     * Per process rather than per instance: a {@code GrowthBook} is typically created per request,
     * so a per-instance flag would log on every request.
     */
    private static final AtomicBoolean WARNED_NO_CONSUMER = new AtomicBoolean();

    private final FeatureEvaluator featureEvaluator;
    private final LongSupplier clock;

    public Interleaver(FeatureEvaluator featureEvaluator) {
        this(featureEvaluator, System::currentTimeMillis);
    }

    /**
     * Test seam.
     *
     * @param clock gives the exposure timestamp in epoch milliseconds
     */
    Interleaver(FeatureEvaluator featureEvaluator, LongSupplier clock) {
        this.featureEvaluator = featureEvaluator;
        this.clock = clock;
    }

    /**
     * See {@code GrowthBookClient.interleave} for the contract. The definition and its feature are
     * both read from {@code context}, so a refresh during the call can't mix two payloads.
     */
    public <T, C> InterleaveResult<T> interleave(EvaluationContext context, InterleaveOptions<T, C> options) {
        InterleavingDefinition definition = definitionOf(context.getGlobal(), options.getKey());
        Call<T, C> call = new Call<>(options, definition);

        if (!options.isEnabled()
                || !Boolean.TRUE.equals(context.getOptions().getEnabled())
                || Boolean.TRUE.equals(context.getOptions().getIsQaMode())) {
            return call.serve(call.variations.isEmpty() ? FALLBACK : CONTROL, InterleaveReason.DISABLED);
        }
        if (definition == null || call.variations.size() != RANKER_COUNT) {
            return call.serve(FALLBACK, InterleaveReason.NO_EXPERIMENT);
        }

        JsonObject attributes = context.getUser().getAttributes();
        String hashValue = hashValueOf(attributes, definition.getHashAttribute());
        JsonElement flag = GrowthBookJsonUtils.getInstance().gson.toJsonTree(
                featureEvaluator.evaluateFeature(FEATURE_PREFIX + options.getKey(), context, Object.class).getValue());
        if (!flag.isJsonObject() || !GrowthBookJsonUtils.isTruthy(flag.getAsJsonObject().get("interleave"))) {
            // Without the hash attribute the feature's rule is skipped too, and the missing
            // attribute is the cause worth reporting
            InterleaveReason reason = hashValue == null
                    ? InterleaveReason.NO_HASH_ATTRIBUTE : InterleaveReason.NOT_TARGETED;
            return call.serve(rankerNamedBy(flag, call.variations), reason);
        }
        if (hashValue == null) {
            return call.serve(CONTROL, InterleaveReason.NO_HASH_ATTRIBUTE);
        }
        return draft(context, call, definition, hashValue, attributes);
    }

    private <T, C> InterleaveResult<T> draft(EvaluationContext context,
                                             Call<T, C> call,
                                             InterleavingDefinition definition,
                                             String hashValue,
                                             JsonObject attributes) {
        C controlConfig = call.configOf(CONTROL);
        if (controlConfig == null) {
            return call.serve(FALLBACK, InterleaveReason.INVALID_CONFIG);
        }
        C treatmentConfig = call.configOf(TREATMENT);
        if (treatmentConfig == null) {
            return call.notInterleaved(call.fetch(controlConfig), CONTROL, InterleaveReason.INVALID_CONFIG);
        }

        // An executor that takes the task runs it while this thread runs the first ranker.
        // Otherwise the run() below does, which is a no-op for a task that has already started: a
        // rejected task, or one queued behind this very call, can't leave the call waiting.
        FutureTask<List<T>> treatment = new FutureTask<>(() -> call.fetch(treatmentConfig));
        if (call.options.getExecutor() != null) {
            try {
                call.options.getExecutor().execute(treatment);
            } catch (RejectedExecutionException e) {
                log.debug("interleave: executor rejected the second ranker, running it on the calling thread", e);
            } catch (RuntimeException e) {
                log.warn("interleave: executor failed, running the second ranker on the calling thread", e);
            }
        }
        List<T> controlItems;
        try {
            controlItems = call.fetch(controlConfig);
        } catch (RuntimeException | Error e) {
            if (!treatment.cancel(true)) {
                logFailure(treatment, call);
            }
            throw e;
        }
        treatment.run();

        List<T> treatmentItems;
        try {
            treatmentItems = treatment.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Error) {
                throw (Error) e.getCause();
            }
            return call.withoutTreatment(controlItems, e.getCause());
        } catch (InterruptedException e) {
            treatment.cancel(true);
            Thread.currentThread().interrupt();
            return call.withoutTreatment(controlItems, e);
        }

        List<List<T>> lists = Arrays.asList(controlItems, treatmentItems);
        List<List<String>> ids = Arrays.asList(call.idsOf(controlItems), call.idsOf(treatmentItems));
        if (ids.contains(null)) {
            log.error("interleave: every item in '{}' needs an id, set getItemId", call.options.getKey());
            return call.notInterleaved(controlItems, CONTROL, InterleaveReason.NO_ITEM_ID);
        }

        String seed = nullToEmpty(definition.getSeed());
        List<TeamDraft.Pick> picks = TeamDraft.draft(
                ids.get(CONTROL), ids.get(TREATMENT),
                round -> firstPicker(seed, call.rankingId, round),
                call.maxItems());

        List<T> items = new ArrayList<>(picks.size());
        List<InterleavedItem> meta = new ArrayList<>(picks.size());
        for (TeamDraft.Pick pick : picks) {
            meta.add(new InterleavedItem(
                    ids.get(pick.getRanker()).get(pick.getIndex()),
                    call.variations.get(pick.getRanker()).getKey(),
                    items.size(),
                    pick.isCompetitive()));
            items.add(lists.get(pick.getRanker()).get(pick.getIndex()));
        }

        String experimentId = nullToEmpty(definition.getTrackingKey());
        report(context, attributes, new InterleaveExposure(clock.getAsLong(), experimentId, call.rankingId,
                definition.getHashAttribute(), hashValue, Collections.unmodifiableList(meta)));
        return InterleaveResult.interleaved(items, experimentId, call.rankingId);
    }

    /**
     * Logs why the second ranker failed when the first one's failure is what the caller gets.
     */
    private static void logFailure(FutureTask<?> finishedTreatment, Call<?, ?> call) {
        try {
            finishedTreatment.get();
        } catch (ExecutionException e) {
            log.error("interleave: ranker '{}' of '{}' failed too",
                    call.variations.get(TREATMENT).getKey(), call.options.getKey(), e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Returns the rankers of every experiment that can be interleaved, keyed by experiment key. One
     * whose config doesn't decode is logged and left out.
     */
    public static <C> Map<String, List<InterleaveRanker<C>>> rankers(@Nullable GlobalContext global, Class<C> configClass) {
        Map<String, List<InterleaveRanker<C>>> rankers = new LinkedHashMap<>();
        if (global == null || global.getInterleavings() == null) {
            return rankers;
        }
        for (String key : global.getInterleavings().keySet()) {
            try {
                List<InterleaveRanker<C>> decoded = rankersForKey(global, key, configClass);
                if (!decoded.isEmpty()) {
                    rankers.put(key, decoded);
                }
            } catch (IllegalArgumentException e) {
                log.error("Leaving out the rankers of interleaving '{}'", key, e);
            }
        }
        return rankers;
    }

    /**
     * Returns one experiment's rankers, control first, or an empty list when it can't be interleaved.
     *
     * @throws IllegalArgumentException when a config doesn't decode into {@code configClass}
     */
    public static <C> List<InterleaveRanker<C>> rankersForKey(@Nullable GlobalContext global, String key, Class<C> configClass) {
        InterleavingDefinition definition = definitionOf(global, key);
        // Without its feature an experiment only ever serves the first ranker
        if (definition == null || variationsOf(definition).size() != RANKER_COUNT
                || global.getFeatures() == null || !global.getFeatures().containsKey(FEATURE_PREFIX + key)) {
            return Collections.emptyList();
        }
        List<InterleaveRanker<C>> rankers = new ArrayList<>(RANKER_COUNT);
        for (InterleavingVariation variation : definition.getVariations()) {
            try {
                rankers.add(new InterleaveRanker<>(variation.getKey(), decodeConfig(variation, configClass)));
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("Config of ranker '" + variation.getKey() + "' of interleaving '"
                        + key + "' doesn't fit " + configClass.getName(), e);
            }
        }
        return rankers;
    }

    private void report(EvaluationContext context, JsonObject attributes, InterleaveExposure exposure) {
        InterleaveExposureCallback callback = context.getOptions().getInterleaveExposureCallback();
        PluginRegistry plugins = context.getPluginRegistry();
        if (callback == null && !WARNED_NO_CONSUMER.get()
                && (plugins == null || !plugins.handlesInterleaveExposures())
                && WARNED_NO_CONSUMER.compareAndSet(false, true)) {
            log.warn("Interleave exposures are not being recorded: set interleaveExposureCallback or a tracking plugin");
        }
        if (callback != null) {
            try {
                callback.onExposure(exposure);
            } catch (Exception e) {
                log.error("Interleave exposure callback failed", e);
            }
        }
        if (plugins != null) {
            plugins.fireInterleaveExposure(exposure, attributes);
        }
    }

    @Nullable
    private static InterleavingDefinition definitionOf(@Nullable GlobalContext global, String key) {
        return global == null || global.getInterleavings() == null ? null : global.getInterleavings().get(key);
    }

    private static List<InterleavingVariation> variationsOf(@Nullable InterleavingDefinition definition) {
        return definition == null || definition.getVariations() == null
                ? Collections.emptyList() : definition.getVariations();
    }

    /**
     * The ranker to serve when the feature isn't interleaving: the one a string value names, the
     * fallback when no ranker has that key, and the first ranker for any other value.
     */
    private static int rankerNamedBy(JsonElement flag, List<InterleavingVariation> variations) {
        if (!flag.isJsonPrimitive() || !flag.getAsJsonPrimitive().isString()) {
            return CONTROL;
        }
        for (int i = 0; i < variations.size(); i++) {
            if (flag.getAsString().equals(variations.get(i).getKey())) {
                return i;
            }
        }
        return FALLBACK;
    }

    /**
     * One hash per round, split at the midpoint: an even coin flip that a ranking id replays.
     */
    private static int firstPicker(String seed, String rankingId, int round) {
        Double hash = GrowthBookUtils.hash(rankingId + ":" + round, 2, seed);
        return hash == null || hash < 0.5 ? CONTROL : TREATMENT;
    }

    /**
     * The hash attribute's value as the exposure records it, or null when it is missing, falsy as
     * in JavaScript, or an array or object, which can't identify a user.
     */
    @Nullable
    private static String hashValueOf(@Nullable JsonObject attributes, @Nullable String hashAttribute) {
        JsonElement value = attributes == null || hashAttribute == null ? null : attributes.get(hashAttribute);
        if (value == null || !value.isJsonPrimitive() || !GrowthBookJsonUtils.isTruthy(value)) {
            return null;
        }
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        return primitive.isNumber()
                ? StringUtils.jsNumberToString(primitive.getAsDouble()) : primitive.getAsString();
    }

    /**
     * Decodes a new config on every call, so callers never share one. Without the copy, Gson hands
     * out the payload's own instance when {@code configClass} is a {@link JsonElement} type.
     */
    private static <C> C decodeConfig(InterleavingVariation variation, Class<C> configClass) {
        JsonElement json = variation.getConfig() == null ? new JsonObject() : variation.getConfig().deepCopy();
        C config = GrowthBookJsonUtils.getInstance().gson.fromJson(json, configClass);
        if (config == null) {
            throw new JsonParseException("ranker config is null");
        }
        return config;
    }

    private static String nullToEmpty(@Nullable String value) {
        return value == null ? "" : value;
    }

    /**
     * The state of one {@code interleave} call.
     */
    private static final class Call<T, C> {
        private final InterleaveOptions<T, C> options;
        private final List<InterleavingVariation> variations;
        private final String rankingId;

        Call(InterleaveOptions<T, C> options, @Nullable InterleavingDefinition definition) {
            this.options = options;
            this.variations = variationsOf(definition);
            this.rankingId = options.getRankingId() == null || options.getRankingId().isEmpty()
                    ? UUID.randomUUID().toString() : options.getRankingId();
        }

        /**
         * Fetches and serves one ranker's list, or the fallback config's for {@link #FALLBACK} and
         * for a ranker whose config doesn't decode.
         */
        InterleaveResult<T> serve(int ranker, InterleaveReason reason) {
            if (ranker == FALLBACK) {
                return notInterleaved(fetch(options.getFallbackConfig()), FALLBACK, reason);
            }
            C config = configOf(ranker);
            return config == null
                    ? serve(FALLBACK, InterleaveReason.INVALID_CONFIG)
                    : notInterleaved(fetch(config), ranker, reason);
        }

        /**
         * The ranker's decoded config, or null when it doesn't fit the config class.
         */
        @Nullable
        C configOf(int ranker) {
            try {
                return decodeConfig(variations.get(ranker), options.getConfigClass());
            } catch (RuntimeException e) {
                log.error("interleave: config of ranker '{}' of '{}' doesn't fit {}",
                        variations.get(ranker).getKey(), options.getKey(), options.getConfigClass().getName(), e);
                return null;
            }
        }

        InterleaveResult<T> withoutTreatment(List<T> controlItems, Throwable cause) {
            log.error("interleave: ranker '{}' of '{}' failed, serving '{}'",
                    variations.get(TREATMENT).getKey(), options.getKey(), variations.get(CONTROL).getKey(), cause);
            return notInterleaved(controlItems, CONTROL, InterleaveReason.RANKER_FAILED);
        }

        InterleaveResult<T> notInterleaved(List<T> items, int ranker, InterleaveReason reason) {
            List<T> capped = items.size() > maxItems() ? new ArrayList<>(items.subList(0, maxItems())) : items;
            String variation = ranker == FALLBACK ? null : variations.get(ranker).getKey();
            return InterleaveResult.notInterleaved(capped, variation, reason, rankingId);
        }

        List<T> fetch(C config) {
            List<T> items = options.getGetList().apply(config);
            return new ArrayList<>(Objects.requireNonNull(items, "interleave: getList returned null"));
        }

        /**
         * The items' ids, or null when an item has none.
         */
        @Nullable
        List<String> idsOf(List<T> items) {
            Function<T, String> getItemId = options.getGetItemId();
            List<String> ids = new ArrayList<>(items.size());
            for (T item : items) {
                String id = getItemId == null ? defaultItemId(item) : getItemId.apply(item);
                if (id == null || id.isEmpty()) {
                    return null;
                }
                ids.add(id);
            }
            return ids;
        }

        int maxItems() {
            return options.getMaxItems() == null ? Integer.MAX_VALUE : options.getMaxItems();
        }

        @Nullable
        private static String defaultItemId(@Nullable Object item) {
            boolean isOwnId = item instanceof String || item instanceof Integer || item instanceof Long
                    || item instanceof Short || item instanceof Byte || item instanceof BigInteger;
            return isOwnId ? item.toString() : null;
        }
    }
}
