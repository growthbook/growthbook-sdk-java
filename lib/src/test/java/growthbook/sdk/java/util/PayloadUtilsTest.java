package growthbook.sdk.java.util;

import com.google.gson.JsonObject;
import growthbook.sdk.java.GrowthBook;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.Feature;
import growthbook.sdk.java.model.FeatureResult;
import growthbook.sdk.java.model.FeatureRule;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.model.OptionalField;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PayloadUtilsTest {

    private static final String ENCRYPTED_FEATURES =
            "7rvPA94JEsqRo9yPZsdsXg==.bJ8vtYvX+ur3cEUFVkYo1OyWb98oLnMlpeoO0Hs4YPc0EVb7oKX4KNz+Yt6GUMBsieXqtL7oaYzX+kMayZEtV+3bhyDYnS9QBrvalnfxbLExjtnsy8g0pPQHU/P/DPIzO0F+pphcahRfi+3AMTnIreqvkqrcX+MyOwHN56lqEs23Vp4Rsq2qDow/LZmn5kpwMNhMY0DBq7jC+lh2Oyly0g==";
    private static final String DECRYPTION_KEY = "BhB1wORFmZLTDjbvstvS8w==";

    @Test
    @DisplayName("Verify: a null or blank raw response parses to an empty payload")
    void parsePayloadReturnsEmptyForNullOrBlank() {
        // When & Then
        assertEquals(new JsonObject(), PayloadUtils.parsePayload(null));
        assertEquals(new JsonObject(), PayloadUtils.parsePayload("   "));
    }

    @Test
    @DisplayName("Verify: a raw response that is not a JSON object parses to an empty payload")
    void parsePayloadReturnsEmptyForNonObject() {
        // When & Then
        assertEquals(new JsonObject(), PayloadUtils.parsePayload("[1,2,3]"));
        assertEquals(new JsonObject(), PayloadUtils.parsePayload("42"));
        assertEquals(new JsonObject(), PayloadUtils.parsePayload("{not valid json"));
    }

    @Test
    @DisplayName("Verify: a valid raw response parses to the same JSON object")
    void parsePayloadReturnsParsedObject() {
        // Given
        String raw = "{\"features\":{\"a\":{\"defaultValue\":true}},\"savedGroups\":{\"g\":[1]}}";

        // When
        JsonObject payload = PayloadUtils.parsePayload(raw);

        // Then
        assertTrue(payload.has("features"));
        assertTrue(payload.getAsJsonObject("features").has("a"));
        assertTrue(payload.has("savedGroups"));
    }

    @Test
    @DisplayName("Verify: reconstruct emits an empty features object when features are null")
    void reconstructPayloadEmitsEmptyFeaturesForNull() {
        // When
        JsonObject payload = PayloadUtils.reconstructPayload(null, null, null);

        // Then
        assertTrue(payload.has("features"));
        assertEquals(0, payload.getAsJsonObject("features").size());
        assertFalse(payload.has("savedGroups"));
        assertFalse(payload.has("contextualBandits"));
    }

    @Test
    @DisplayName("Verify: reconstruct includes features and non-empty saved groups and bandits")
    void reconstructPayloadIncludesNonEmptySections() {
        // Given
        Map<String, Feature<?>> features = new HashMap<>();
        features.put("a", new Feature<>());
        JsonObject savedGroups = new JsonObject();
        savedGroups.addProperty("g", "v");
        JsonObject bandits = new JsonObject();
        bandits.addProperty("b", "v");

        // When
        JsonObject payload = PayloadUtils.reconstructPayload(features, savedGroups, bandits);

        // Then
        assertTrue(payload.getAsJsonObject("features").has("a"));
        assertTrue(payload.has("savedGroups"));
        assertTrue(payload.has("contextualBandits"));
    }

    @Test
    @DisplayName("Verify: reconstruct omits empty saved groups and bandits")
    void reconstructPayloadOmitsEmptySections() {
        // When
        JsonObject payload = PayloadUtils.reconstructPayload(new HashMap<>(), new JsonObject(), new JsonObject());

        // Then
        assertFalse(payload.has("savedGroups"));
        assertFalse(payload.has("contextualBandits"));
    }

    @Test
    @DisplayName("Verify: decrypt returns an equal copy when there is no decryption key")
    void decryptPayloadIsIdentityWithoutKey() {
        // Given
        JsonObject raw = PayloadUtils.parsePayload("{\"features\":{\"a\":{\"defaultValue\":true}}}");

        // When
        JsonObject decrypted = PayloadUtils.decryptPayload(raw, null);

        // Then
        assertEquals(raw, decrypted);
    }

    @Test
    @DisplayName("Verify: decrypt returns an equal copy for an unencrypted payload even when a key is present")
    void decryptPayloadIsIdentityForUnencryptedPayload() {
        // Given
        JsonObject raw = PayloadUtils.parsePayload("{\"features\":{\"a\":{\"defaultValue\":true}},\"savedGroups\":{}}");

        // When
        JsonObject decrypted = PayloadUtils.decryptPayload(raw, DECRYPTION_KEY);

        // Then
        assertEquals(raw, decrypted);
    }

    @Test
    @DisplayName("Verify: decrypt replaces encryptedFeatures with plaintext features")
    void decryptPayloadResolvesEncryptedFeatures() {
        // Given
        JsonObject raw = new JsonObject();
        raw.addProperty("encryptedFeatures", ENCRYPTED_FEATURES);

        // When
        JsonObject decrypted = PayloadUtils.decryptPayload(raw, DECRYPTION_KEY);

        // Then
        assertFalse(decrypted.has("encryptedFeatures"));
        assertTrue(decrypted.getAsJsonObject("features").has("greeting"));
    }

    @Test
    @DisplayName("Verify: decrypt leaves an undecryptable encrypted field intact")
    void decryptPayloadLeavesUndecryptableFieldIntact() {
        // Given
        JsonObject raw = new JsonObject();
        raw.addProperty("encryptedFeatures", ENCRYPTED_FEATURES);

        // When
        JsonObject decrypted = PayloadUtils.decryptPayload(raw, "wrong-key");

        // Then
        assertTrue(decrypted.has("encryptedFeatures"));
        assertFalse(decrypted.has("features"));
    }

    @Test
    @DisplayName("Verify: extractExperiments returns empty for null or an absent experiments array")
    void extractExperimentsReturnsEmptyWhenAbsent() {
        // When & Then
        assertTrue(PayloadUtils.extractExperiments(null).isEmpty());
        assertTrue(PayloadUtils.extractExperiments(new JsonObject()).isEmpty());
        assertTrue(PayloadUtils.extractExperiments(
                PayloadUtils.parsePayload("{\"experiments\":\"notAnArray\"}")).isEmpty());
    }

    @Test
    @DisplayName("Verify: extractExperiments parses the experiments array into Experiment objects")
    void extractExperimentsParsesArray() {
        // Given
        JsonObject payload = PayloadUtils.parsePayload(
                "{\"experiments\":[{\"key\":\"exp1\",\"variations\":[0,1]},{\"key\":\"exp2\",\"variations\":[0,1]}]}");

        // When
        List<Experiment<?>> experiments = PayloadUtils.extractExperiments(payload);

        // Then
        assertEquals(2, experiments.size());
        assertEquals("exp1", experiments.get(0).getKey());
        assertEquals("exp2", experiments.get(1).getKey());
    }

    @Test
    @DisplayName("Verify: extractExperiments keeps the endpoint condition as the experiment's conditionJson")
    void extractExperimentsKeepsCondition() {
        // Given
        JsonObject payload = PayloadUtils.parsePayload(
                "{\"experiments\":[{\"key\":\"exp1\",\"variations\":[0,1],\"condition\":{\"country\":\"US\"}},"
                        + "{\"key\":\"exp2\",\"variations\":[0,1]}]}");
        JsonObject payloadBefore = payload.deepCopy();

        // When
        List<Experiment<?>> experiments = PayloadUtils.extractExperiments(payload);

        // Then
        assertEquals(PayloadUtils.parsePayload("{\"country\":\"US\"}"), experiments.get(0).getConditionJson());
        assertNull(experiments.get(1).getConditionJson());
        assertEquals(payloadBefore, payload);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "\"ranges\":[{}]",
            "\"ranges\":[[0]]",
            "\"ranges\":[[null,1]]",
            "\"ranges\":[[\"a\",\"b\"]]",
            "\"ranges\":{}",
            "\"namespace\":{}",
            "\"namespace\":[\"ns\"]"
    })
    @DisplayName("Verify: extractExperiments skips a malformed experiment and keeps the valid ones around it")
    void extractExperimentsSkipsMalformedExperiment(String malformedField) {
        // Given
        JsonObject payload = PayloadUtils.parsePayload(
                "{\"experiments\":[{\"key\":\"before\",\"variations\":[0,1],\"ranges\":[[0,0.5],[0.5,1]]},"
                        + "{\"key\":\"malformed\",\"variations\":[0,1]," + malformedField + "},"
                        + "{\"key\":\"after\",\"variations\":[0,1]}]}");

        // When
        List<Experiment<?>> experiments = PayloadUtils.extractExperiments(payload);

        // Then
        assertEquals(2, experiments.size());
        assertEquals("before", experiments.get(0).getKey());
        assertEquals("after", experiments.get(1).getKey());
    }

    @Test
    @DisplayName("Verify: the list returned by extractExperiments is unmodifiable")
    void extractExperimentsReturnsUnmodifiableList() {
        // Given
        List<Experiment<?>> experiments = PayloadUtils.extractExperiments(
                PayloadUtils.parsePayload("{\"experiments\":[{\"key\":\"exp1\"}]}"));

        // When & Then
        assertThrows(UnsupportedOperationException.class, () -> experiments.add(null));
    }

    @Test
    @DisplayName("Verify: reconstruct writes a rule's force as the raw endpoint value, not the OptionalField wrapper")
    void reconstructPayloadWritesForceInEndpointFormat() {
        // Given features parsed from the endpoint shape: one rule forces true, one has no force
        Map<String, Feature<?>> features = GBContext.builder()
                .featuresJson("{\"flag\":{\"defaultValue\":false,"
                        + "\"rules\":[{\"force\":true},{\"condition\":{\"id\":\"1\"}}]}}")
                .build()
                .getFeatures();

        // When
        JsonObject payload = PayloadUtils.reconstructPayload(features, null, null);

        // Then the forced rule keeps force as a primitive true (not {"isPresent":...})
        JsonObject flag = payload.getAsJsonObject("features").getAsJsonObject("flag");
        JsonObject forcedRule = flag.getAsJsonArray("rules").get(0).getAsJsonObject();
        assertTrue(forcedRule.get("force").isJsonPrimitive());
        assertTrue(forcedRule.get("force").getAsBoolean());
        // A rule without force must not gain a wrapper
        JsonObject conditionRule = flag.getAsJsonArray("rules").get(1).getAsJsonObject();
        assertFalse(conditionRule.has("force"));
        // And the exported features re-parse to the same rule shape (round-trips)
        Map<String, Feature<?>> reloaded = GBContext.builder()
                .featuresJson(payload.getAsJsonObject("features").toString())
                .build()
                .getFeatures();
        assertEquals(2, reloaded.get("flag").getRules().size());
        assertTrue(reloaded.get("flag").getRules().get(0).getForce().isPresent());
        assertEquals(Boolean.TRUE, reloaded.get("flag").getRules().get(0).getForce().getValue());
    }

    @Test
    @DisplayName("Verify: reconstruct keeps an explicit null force so the exported payload evaluates the same")
    void reconstructPayloadKeepsExplicitNullForce() {
        // Given a feature whose only rule explicitly forces null over a true default
        String featuresJson = "{\"flag\":{\"defaultValue\":true,\"rules\":[{\"force\":null}]}}";
        Map<String, Feature<?>> features = GBContext.builder().featuresJson(featuresJson).build().getFeatures();

        // When the features are exported
        JsonObject payload = PayloadUtils.reconstructPayload(features, null, null);

        // Then the rule still carries "force": null rather than dropping the field
        JsonObject rule = payload.getAsJsonObject("features").getAsJsonObject("flag")
                .getAsJsonArray("rules").get(0).getAsJsonObject();
        assertTrue(rule.has("force"));
        assertTrue(rule.get("force").isJsonNull());
        // And reloading the export evaluates to null, exactly like the original payload
        FeatureResult<Boolean> original = new GrowthBook(GBContext.builder().featuresJson(featuresJson).build())
                .evalFeature("flag", Boolean.class);
        FeatureResult<Boolean> reloaded = new GrowthBook(GBContext.builder()
                .featuresJson(payload.getAsJsonObject("features").toString())
                .build())
                .evalFeature("flag", Boolean.class);
        assertNull(original.getValue());
        assertNull(reloaded.getValue());
    }

    @Test
    @DisplayName("Verify: decrypt leaves a malformed encrypted field intact instead of throwing")
    void decryptPayloadLeavesMalformedFieldIntact() {
        // Given a payload with valid encryptedFeatures and a malformed encryptedExperiments
        JsonObject raw = new JsonObject();
        raw.addProperty("encryptedFeatures", ENCRYPTED_FEATURES);
        raw.addProperty("encryptedExperiments", ".");

        // When — must not throw despite the malformed field
        JsonObject decrypted = PayloadUtils.decryptPayload(raw, DECRYPTION_KEY);

        // Then the good field decrypts and the bad one is left intact
        assertTrue(decrypted.getAsJsonObject("features").has("greeting"));
        assertTrue(decrypted.has("encryptedExperiments"));
        assertFalse(decrypted.has("experiments"));
    }

    @Test
    @DisplayName("Verify: copyResult returns an independent ExperimentResult")
    void copyResultReturnsIndependentObject() {
        // Given
        ExperimentResult<String> original = ExperimentResult.<String>builder()
                .variationId(1)
                .key("control")
                .value("v-1")
                .build();

        // When
        ExperimentResult<?> copy = PayloadUtils.copyResult(original);
        original.setVariationId(99);

        // Then
        assertEquals(1, copy.getVariationId());
        assertNull(PayloadUtils.copyResult(null));
    }

    @Test
    @DisplayName("Verify: copyResult copies NaN and infinite values instead of throwing")
    void copyResultCopiesNonFiniteValues() {
        // Given results whose values the SDK's Gson cannot serialize
        ExperimentResult<Double> nan = ExperimentResult.<Double>builder().variationId(0).value(Double.NaN).build();
        ExperimentResult<Double> infinite = ExperimentResult.<Double>builder()
                .variationId(1).value(Double.POSITIVE_INFINITY).build();

        // When
        ExperimentResult<?> nanCopy = PayloadUtils.copyResult(nan);
        ExperimentResult<?> infiniteCopy = PayloadUtils.copyResult(infinite);

        // Then the values are carried over unchanged
        assertTrue(Double.isNaN((Double) nanCopy.getValue()));
        assertEquals(Double.POSITIVE_INFINITY, infiniteCopy.getValue());
    }

    @Test
    @DisplayName("Verify: copyResult copies every ExperimentResult field exactly and isolates variationWeights")
    void copyResultCopiesEveryField() throws IllegalAccessException {
        // Given a result with a distinct non-default value in every instance field
        ExperimentResult<Object> original = ExperimentResult.builder().build();
        List<Field> fields = new ArrayList<>();
        for (Field field : ExperimentResult.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                continue;
            }
            field.setAccessible(true);
            field.set(original, sampleValueFor(field));
            fields.add(field);
        }

        // When
        ExperimentResult<?> copy = PayloadUtils.copyResult(original);

        // Then every field matches, so a newly added field cannot be silently left out of the copy
        for (Field field : fields) {
            assertEquals(field.get(original), field.get(copy), "field not copied: " + field.getName());
        }
        assertNotSame(original.getVariationWeights(), copy.getVariationWeights());
    }

    private static Object sampleValueFor(Field field) {
        Class<?> type = field.getType();
        if (type == Object.class) {
            return "sample-value";
        }
        if (type == String.class) {
            return "sample-" + field.getName();
        }
        if (type == Integer.class) {
            return 7;
        }
        if (type == Boolean.class) {
            return Boolean.TRUE;
        }
        if (type == Double.class) {
            return 0.25;
        }
        if (type == ArrayList.class) {
            return new ArrayList<>(Arrays.asList(0.3, 0.7));
        }
        throw new AssertionError("Add a sample value for ExperimentResult field type " + type.getName()
                + " (" + field.getName() + ") and make sure copyResult copies it");
    }

    @Test
    @DisplayName("Verify: copyResult preserves a numeric value's runtime type (Integer stays Integer)")
    void copyResultPreservesNumericValueType() {
        // Given an Experiment<Integer>-style result whose value is an Integer
        ExperimentResult<Integer> original = ExperimentResult.<Integer>builder()
                .variationId(1)
                .key("1")
                .value(42)
                .build();

        // When
        ExperimentResult<?> copy = PayloadUtils.copyResult(original);

        // Then the copied value is still an Integer, not a Long
        assertInstanceOf(Integer.class, copy.getValue());
        assertEquals(42, copy.getValue());
    }

    @Test
    @DisplayName("Verify: copyResult preserves an object value by its original reference")
    void copyResultPreservesObjectValue() {
        // Given a result whose value is an application object
        Map<String, Object> value = new HashMap<>();
        value.put("k", "v");
        ExperimentResult<Object> original = ExperimentResult.builder()
                .variationId(0)
                .key("0")
                .value(value)
                .build();

        // When
        ExperimentResult<?> copy = PayloadUtils.copyResult(original);

        // Then the value keeps its type (same object), not a parsed map
        assertSame(value, copy.getValue());
    }

    @Test
    @DisplayName("Verify: copyFeatures preserves a rule's forced value type and isolates the rule list")
    void copyFeaturesPreservesRuleValueTypeAndIsolatesList() {
        // Given a feature whose rule forces a numeric (Integer) value
        Feature<Object> feature = new Feature<>();
        feature.getRules().add(FeatureRule.builder().force(new OptionalField<>(true, 42)).build());
        Map<String, Feature<?>> features = new HashMap<>();
        features.put("flag", feature);

        // When
        Map<String, Feature<?>> copy = PayloadUtils.copyFeatures(features);

        // Then the forced value keeps its Integer type
        Object forcedValue = copy.get("flag").getRules().get(0).getForce().getValue();
        assertInstanceOf(Integer.class, forcedValue);
        assertEquals(42, forcedValue);

        // And clearing the copy's rule list does not affect the original
        copy.get("flag").getRules().clear();
        assertEquals(1, feature.getRules().size());
    }

    @Test
    @DisplayName("Verify: copyFeatures copies rules holding NaN and infinite values instead of throwing")
    void copyFeaturesCopiesNonFiniteRuleValues() {
        // Given a feature whose rules force NaN and offer infinite variations, which Gson cannot serialize
        Feature<Object> feature = new Feature<>();
        feature.getRules().add(FeatureRule.builder().force(new OptionalField<>(true, Double.NaN)).build());
        feature.getRules().add(FeatureRule.builder()
                .variations(new ArrayList<>(Arrays.asList(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)))
                .build());
        Map<String, Feature<?>> features = new HashMap<>();
        features.put("flag", feature);

        // When
        Map<String, Feature<?>> copy = PayloadUtils.copyFeatures(features);

        // Then both rules are copied with their values intact
        List<? extends FeatureRule<?>> rules = copy.get("flag").getRules();
        assertTrue(Double.isNaN((Double) rules.get(0).getForce().getValue()));
        assertEquals(Arrays.asList(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY), rules.get(1).getVariations());
    }

    @Test
    @DisplayName("Verify: a feature with a non-finite rule value does not prevent copying the other features")
    void copyFeaturesKeepsOtherFeaturesWithNonFiniteRuleValue() {
        // Given one feature with a NaN forced value next to an ordinary feature
        Feature<Object> nonFinite = new Feature<>();
        nonFinite.getRules().add(FeatureRule.builder().force(new OptionalField<>(true, Double.NaN)).build());
        Feature<Object> ordinary = new Feature<>();
        ordinary.getRules().add(FeatureRule.builder().force(new OptionalField<>(true, "on")).build());
        Map<String, Feature<?>> features = new HashMap<>();
        features.put("non-finite", nonFinite);
        features.put("ordinary", ordinary);

        // When
        Map<String, Feature<?>> copy = PayloadUtils.copyFeatures(features);

        // Then both features are present
        assertEquals(2, copy.size());
        assertEquals("on", copy.get("ordinary").getRules().get(0).getForce().getValue());
    }
}
