package growthbook.sdk.java.util;

import com.google.gson.ExclusionStrategy;
import com.google.gson.FieldAttributes;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.Feature;
import growthbook.sdk.java.model.FeatureRule;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * <b>INTERNAL:</b> shapes the feature-endpoint payload for the read-only accessors on the SDK
 * facades ({@code getPayload}, {@code getDecryptedPayload}, {@code getExperiments}).
 *
 * <p>The "payload" is a JSON object in the same shape as the features endpoint response
 * ({@code {"features": {...}, "savedGroups": {...}, "contextualBandits": {...}, "experiments": [...]}},
 * or the {@code encrypted*} variants when the endpoint is encrypted).
 *
 * <p>All methods are stateless and return freshly allocated objects, so callers may mutate the
 * result without affecting SDK state.
 */
@Slf4j
public final class PayloadUtils {

    /**
     * Encrypted payload keys paired with the plaintext key each decrypts into. Mirrors the fields
     * the features endpoint may deliver encrypted.
     */
    private static final String[][] ENCRYPTED_TO_PLAIN = {
            {"encryptedFeatures", "features"},
            {"encryptedSavedGroups", "savedGroups"},
            {"encryptedContextualBandits", "contextualBandits"},
            {"encryptedExperiments", "experiments"},
    };

    /**
     * Rule fields that hold caller-typed values. {@link #copyFeatures} restores them from the original
     * rule, so they are left out of the structural copy: such a value may be one the SDK's Gson cannot
     * serialize, such as {@code Double.NaN}.
     */
    private static final Set<String> CALLER_TYPED_RULE_FIELDS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("force", "variations", "contextualVariations", "tracks")));

    /**
     * The SDK's Gson, configured to skip {@link #CALLER_TYPED_RULE_FIELDS} when serializing a
     * {@link FeatureRule}. Used only to copy the structure of a feature.
     */
    private static final Gson STRUCTURE_GSON = GrowthBookJsonUtils.getInstance().gson.newBuilder()
            .setExclusionStrategies(new ExclusionStrategy() {
                @Override
                public boolean shouldSkipField(FieldAttributes field) {
                    return field.getDeclaringClass() == FeatureRule.class
                            && CALLER_TYPED_RULE_FIELDS.contains(field.getName());
                }

                @Override
                public boolean shouldSkipClass(Class<?> clazz) {
                    return false;
                }
            })
            .create();

    private PayloadUtils() {
    }

    /**
     * Parses a raw features-endpoint response string into a payload object.
     *
     * @param rawResponseJson the raw response, exactly as received; may be {@code null} or blank
     * @return the parsed payload, or an empty object when the input is {@code null}, blank, or not a
     * JSON object
     */
    public static JsonObject parsePayload(@Nullable String rawResponseJson) {
        if (rawResponseJson == null || rawResponseJson.trim().isEmpty()) {
            return new JsonObject();
        }
        try {
            JsonElement parsed = GrowthBookJsonUtils.getInstance().gson.fromJson(rawResponseJson, JsonElement.class);
            if (parsed != null && parsed.isJsonObject()) {
                return parsed.getAsJsonObject();
            }
        } catch (JsonSyntaxException e) {
            log.warn("Unable to parse the current feature payload for a read-only accessor.", e);
        }
        return new JsonObject();
    }

    /**
     * Rebuilds a payload object from already-decrypted, in-memory state. Used on paths that do not
     * retain the raw response (remote evaluation, and single-context evaluation without a repository),
     * where the loaded state is always plaintext.
     *
     * @param features         the loaded feature definitions; {@code null} yields an empty features object
     * @param savedGroups      the loaded saved groups; omitted when {@code null} or empty
     * @param contextualBandits the loaded contextual bandit definitions; omitted when {@code null} or empty
     * @return a payload object holding the supplied state
     */
    public static JsonObject reconstructPayload(
            @Nullable Map<String, Feature<?>> features,
            @Nullable JsonObject savedGroups,
            @Nullable JsonObject contextualBandits
    ) {
        Gson gson = GrowthBookJsonUtils.getInstance().gson;
        JsonObject payload = new JsonObject();
        payload.add("features", features == null ? new JsonObject() : gson.toJsonTree(features));
        if (savedGroups != null && !savedGroups.isEmpty()) {
            payload.add("savedGroups", savedGroups.deepCopy());
        }
        if (contextualBandits != null && !contextualBandits.isEmpty()) {
            payload.add("contextualBandits", contextualBandits.deepCopy());
        }
        return payload;
    }

    /**
     * Returns a copy of {@code rawPayload} with any encrypted fields decrypted into their plaintext
     * counterparts and the encrypted fields removed. When there is nothing to decrypt (no encrypted
     * fields, or no key) the returned copy is structurally equal to {@code rawPayload}.
     *
     * <p>Decryption delegates to {@link DecryptionUtils}. A field that fails to decrypt is left as-is
     * and a warning is logged; the decryption key is never logged.
     *
     * @param rawPayload    the raw payload, as received
     * @param decryptionKey the decryption key, or {@code null}/blank when the payload is not encrypted
     * @return a new payload object with encrypted fields resolved to plaintext
     */
    public static JsonObject decryptPayload(JsonObject rawPayload, @Nullable String decryptionKey) {
        JsonObject decrypted = rawPayload == null ? new JsonObject() : rawPayload.deepCopy();
        if (decryptionKey == null || decryptionKey.trim().isEmpty()) {
            return decrypted;
        }

        Gson gson = GrowthBookJsonUtils.getInstance().gson;
        for (String[] pair : ENCRYPTED_TO_PLAIN) {
            String encryptedKey = pair[0];
            String plainKey = pair[1];
            JsonElement encryptedElement = decrypted.get(encryptedKey);
            if (encryptedElement == null || !encryptedElement.isJsonPrimitive()) {
                continue;
            }
            try {
                String plaintext = DecryptionUtils.decrypt(encryptedElement.getAsString(), decryptionKey);
                decrypted.add(plainKey, gson.fromJson(plaintext, JsonElement.class));
                decrypted.remove(encryptedKey);
            } catch (DecryptionUtils.DecryptionException | RuntimeException e) {
                log.warn("Unable to decrypt payload field '{}' for a read-only accessor; leaving it intact.",
                        encryptedKey, e);
            }
        }
        return decrypted;
    }

    /**
     * Deep-copies a feature map so a caller of a read-only accessor cannot mutate the SDK's live
     * feature definitions (e.g. by clearing a rule list) and change later evaluations. Each
     * {@link Feature}'s structure is round-tripped through the SDK's Gson for isolation, leaving out
     * each rule's caller-typed values ({@code force}, {@code variations}, {@code contextualVariations},
     * {@code tracks}); those are then restored from the original. So the copy does not renumber an
     * {@code Integer} to a {@code Long} or turn an object into a map, and a value Gson cannot
     * serialize, such as {@code Double.NaN}, does not make the copy fail. (A feature's {@code defaultValue}
     * is final and only ever set by Gson, so it is already normalized and round-trips unchanged.)
     *
     * @param features the live feature map; may be {@code null}
     * @return a new map of independent, type-preserving feature copies, empty when the input is
     * {@code null} or empty
     */
    public static Map<String, Feature<?>> copyFeatures(@Nullable Map<String, Feature<?>> features) {
        if (features == null || features.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Gson gson = GrowthBookJsonUtils.getInstance().gson;
        Map<String, Feature<?>> copy = new LinkedHashMap<>(features.size());
        for (Map.Entry<String, Feature<?>> entry : features.entrySet()) {
            Feature<?> original = entry.getValue();
            if (original == null) {
                copy.put(entry.getKey(), null);
                continue;
            }
            Feature<?> featureCopy = gson.fromJson(STRUCTURE_GSON.toJsonTree(original), Feature.class);
            restoreRuleValueTypes(original.getRules(), featureCopy.getRules());
            copy.put(entry.getKey(), featureCopy);
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static void restoreRuleValueTypes(@Nullable List<? extends FeatureRule<?>> original,
                                              @Nullable List<? extends FeatureRule<?>> copy) {
        if (original == null || copy == null) {
            return;
        }
        int shared = Math.min(original.size(), copy.size());
        for (int i = 0; i < shared; i++) {
            FeatureRule<Object> src = (FeatureRule<Object>) original.get(i);
            FeatureRule<Object> dst = (FeatureRule<Object>) copy.get(i);
            dst.setForce(src.getForce());
            dst.setVariations(copyList(src.getVariations()));
            dst.setContextualVariations(copyList(src.getContextualVariations()));
            dst.setTracks(copyList(src.getTracks()));
        }
    }

    @Nullable
    private static <T> ArrayList<T> copyList(@Nullable ArrayList<T> list) {
        return list == null ? null : new ArrayList<>(list);
    }

    /**
     * Deep-copies an {@link ExperimentResult} so the mutable result recorded for {@code getAllResults()}
     * is independent of the object returned to the caller of {@code run(...)} and of later snapshots.
     *
     * <p>Fields are copied directly rather than through JSON, so any value the caller's experiment can
     * return — including {@code Double.NaN} or infinities, which the SDK's Gson rejects — copies without
     * throwing. The variation {@code value} is caller-typed and kept by reference, so an {@code Integer}
     * stays an {@code Integer} and an application object stays the same object; the mutable
     * {@code variationWeights} list is copied. Every other field is immutable. Fields are assigned via
     * setters, not the builder, so the builder's defaults (e.g. {@code hashAttribute = "id"}) cannot make
     * the copy differ from the original.
     *
     * @param result the result to copy; may be {@code null}
     * @return an independent, type-preserving copy, or {@code null} when the input is {@code null}
     */
    @Nullable
    public static ExperimentResult<?> copyResult(@Nullable ExperimentResult<?> result) {
        if (result == null) {
            return null;
        }
        ExperimentResult<Object> copy = ExperimentResult.builder().build();
        copy.setValue(result.getValue());
        copy.setVariationId(result.getVariationId());
        copy.setInExperiment(result.getInExperiment());
        copy.setHashAttribute(result.getHashAttribute());
        copy.setHashValue(result.getHashValue());
        copy.setFeatureId(result.getFeatureId());
        copy.setHashUsed(result.getHashUsed());
        copy.setKey(result.getKey());
        copy.setName(result.getName());
        copy.setBucket(result.getBucket());
        copy.setPassThrough(result.getPassThrough());
        copy.setStickyBucketUsed(result.getStickyBucketUsed());
        copy.setLeafId(result.getLeafId());
        copy.setVariationWeights(copyList(result.getVariationWeights()));
        copy.setBanditVersion(result.getBanditVersion());
        return copy;
    }

    /**
     * Extracts the auto-experiment definitions from a (decrypted) payload.
     *
     * <p>The endpoint's {@code condition} field is read into {@link Experiment#getConditionJson()},
     * so a returned experiment keeps its targeting and {@code run(...)} still checks it. The payload
     * itself is not modified.
     *
     * <p>An experiment that cannot be parsed is logged and left out. Any {@link RuntimeException} counts
     * as a parse failure, because the deserializers of nested types such as {@code BucketRange} throw
     * more than {@link JsonSyntaxException} on malformed input.
     *
     * @param payload a decrypted payload; may be {@code null}
     * @return an unmodifiable list of the experiments that could be parsed, empty when there are none
     */
    public static List<Experiment<?>> extractExperiments(@Nullable JsonObject payload) {
        if (payload == null) {
            return Collections.emptyList();
        }
        JsonElement experimentsElement = payload.get("experiments");
        if (experimentsElement == null || !experimentsElement.isJsonArray()) {
            return Collections.emptyList();
        }

        Gson gson = GrowthBookJsonUtils.getInstance().gson;
        List<Experiment<?>> experiments = new ArrayList<>();
        for (JsonElement element : experimentsElement.getAsJsonArray()) {
            try {
                Experiment<?> experiment = gson.fromJson(withConditionJson(element), Experiment.class);
                if (experiment != null) {
                    experiments.add(experiment);
                }
            } catch (RuntimeException e) {
                log.warn("Skipping an experiment that could not be parsed for a read-only accessor.", e);
            }
        }
        return Collections.unmodifiableList(experiments);
    }

    /**
     * {@link Experiment} names its targeting field {@code conditionJson}, while the endpoint sends
     * {@code condition}; returns a copy of the element with the endpoint field renamed, or the
     * element itself when there is nothing to rename.
     */
    private static JsonElement withConditionJson(JsonElement element) {
        if (!element.isJsonObject()) {
            return element;
        }
        JsonObject source = element.getAsJsonObject();
        if (!source.has("condition") || source.has("conditionJson")) {
            return element;
        }
        JsonObject mapped = source.deepCopy();
        mapped.add("conditionJson", mapped.remove("condition"));
        return mapped;
    }
}
