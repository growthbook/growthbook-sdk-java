package growthbook.sdk.java;

import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.GBContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that {@link GrowthBook#getAllResults()} accumulates every experiment evaluated by the
 * single-context facade — both direct {@link GrowthBook#run(Experiment)} calls and experiments
 * triggered by feature rules.
 */
class GrowthBookGetAllResultsTest {

    private static final String EXPERIMENT_FEATURE_JSON =
            "{\"signup-copy\":{\"defaultValue\":false,\"rules\":[{\"key\":\"signup-copy-exp\","
                    + "\"variations\":[false,true],\"coverage\":1,\"hashAttribute\":\"id\"}]}}";
    private static final String ZERO_COVERAGE_FEATURE_JSON =
            "{\"signup-copy\":{\"defaultValue\":false,\"rules\":[{\"key\":\"signup-copy-exp\","
                    + "\"variations\":[false,true],\"coverage\":0,\"hashAttribute\":\"id\"}]}}";
    private static final String UNKEYED_RULE_FEATURE_JSON =
            "{\"signup-copy\":{\"defaultValue\":false,\"rules\":[{"
                    + "\"variations\":[false,true],\"coverage\":1,\"hashAttribute\":\"id\"}]}}";
    private static final String PLAIN_FEATURE_JSON = "{\"plain\":{\"defaultValue\":true}}";
    private static final String ATTRIBUTES_JSON = "{\"id\":\"user-1\"}";

    @Test
    @DisplayName("Verify: a feature-triggered experiment is present in getAllResults")
    void featureTriggeredExperimentIsRecorded() {
        // Given
        GrowthBook subject = growthBookWith(EXPERIMENT_FEATURE_JSON);

        // When
        subject.evalFeature("signup-copy", Object.class);

        // Then
        Map<String, ExperimentResult<?>> results = subject.getAllResults();
        assertEquals(1, results.size());
        assertTrue(results.get("signup-copy-exp").getInExperiment());
    }

    @Test
    @DisplayName("Verify: a feature-triggered experiment the user is not bucketed into is still recorded")
    void featureTriggeredExperimentOutsideCoverageIsRecorded() {
        // Given
        GrowthBook subject = growthBookWith(ZERO_COVERAGE_FEATURE_JSON);

        // When
        subject.evalFeature("signup-copy", Object.class);

        // Then
        Map<String, ExperimentResult<?>> results = subject.getAllResults();
        assertTrue(results.containsKey("signup-copy-exp"));
        assertFalse(results.get("signup-copy-exp").getInExperiment());
    }

    @Test
    @DisplayName("Verify: an experiment rule without a key is recorded under the feature key")
    void unkeyedExperimentRuleIsRecordedUnderFeatureKey() {
        // Given
        GrowthBook subject = growthBookWith(UNKEYED_RULE_FEATURE_JSON);

        // When
        subject.evalFeature("signup-copy", Object.class);

        // Then
        assertTrue(subject.getAllResults().containsKey("signup-copy"));
    }

    @Test
    @DisplayName("Verify: direct run and feature-triggered results coexist in getAllResults")
    void directRunAndFeatureTriggeredResultsCoexist() {
        // Given
        GrowthBook subject = growthBookWith(EXPERIMENT_FEATURE_JSON);

        // When
        subject.run(directExperiment("direct-exp"));
        subject.evalFeature("signup-copy", Object.class);

        // Then
        Map<String, ExperimentResult<?>> results = subject.getAllResults();
        assertEquals(2, results.size());
        assertTrue(results.containsKey("direct-exp"));
        assertTrue(results.containsKey("signup-copy-exp"));
    }

    @Test
    @DisplayName("Verify: an experiment with a null key is not tracked")
    void nullExperimentKeyIsNotTracked() {
        // Given
        GrowthBook subject = growthBookWith(PLAIN_FEATURE_JSON);

        // When
        subject.run(directExperiment(null));

        // Then
        assertTrue(subject.getAllResults().isEmpty());
    }

    @Test
    @DisplayName("Verify: evaluating a feature without an experiment rule records nothing")
    void featureWithoutExperimentRuleRecordsNothing() {
        // Given
        GrowthBook subject = growthBookWith(PLAIN_FEATURE_JSON);

        // When
        subject.evalFeature("plain", Object.class);

        // Then
        assertTrue(subject.getAllResults().isEmpty());
    }

    @Test
    @DisplayName("Verify: destroy clears feature-triggered results")
    void destroyClearsFeatureTriggeredResults() {
        // Given
        GrowthBook subject = growthBookWith(EXPERIMENT_FEATURE_JSON);
        subject.evalFeature("signup-copy", Object.class);
        assertFalse(subject.getAllResults().isEmpty());

        // When
        subject.destroy();

        // Then
        assertTrue(subject.getAllResults().isEmpty());
    }

    @Test
    @DisplayName("Verify: the getAllResults snapshot of a feature-triggered result is unmodifiable")
    void getAllResultsSnapshotIsUnmodifiable() {
        // Given
        GrowthBook subject = growthBookWith(EXPERIMENT_FEATURE_JSON);
        subject.evalFeature("signup-copy", Object.class);

        // When
        Map<String, ExperimentResult<?>> results = subject.getAllResults();

        // Then
        assertThrows(UnsupportedOperationException.class, () -> results.remove("signup-copy-exp"));
    }

    private static GrowthBook growthBookWith(String featuresJson) {
        GBContext context = GBContext.builder()
                .featuresJson(featuresJson)
                .attributesJson(ATTRIBUTES_JSON)
                .build();
        return new GrowthBook(context);
    }

    private static Experiment<Object> directExperiment(String key) {
        return Experiment.builder()
                .key(key)
                .variations(new ArrayList<Object>(Arrays.asList("control", "variant")))
                .coverage(1.0)
                .hashAttribute("id")
                .build();
    }
}
