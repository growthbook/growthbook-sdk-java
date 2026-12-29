package growthbook.sdk.java.evaluators;

import growthbook.sdk.java.callback.ExperimentResultSink;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.FeatureResult;
import growthbook.sdk.java.model.FeatureResultSource;
import growthbook.sdk.java.model.StickyAssignmentsDocument;
import growthbook.sdk.java.multiusermode.configurations.EvaluationContext;
import growthbook.sdk.java.multiusermode.configurations.GlobalContext;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import growthbook.sdk.java.multiusermode.util.TransformationUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies how {@link FeatureEvaluator} reports experiments to an {@link ExperimentResultSink}: a
 * throwing sink never changes the evaluated value, and remote-evaluation {@code tracks} on a forced
 * rule are reported, skipping malformed entries.
 */
class FeatureEvaluatorExperimentResultSinkTest {

    private static final String EXPERIMENT_FEATURE =
            "{\"copy\":{\"defaultValue\":\"default\",\"rules\":[{\"key\":\"copy-exp\","
                    + "\"variations\":[\"a\",\"b\"],\"coverage\":1,\"hashAttribute\":\"id\"}]}}";
    private static final String TRACKED_FORCED_FEATURE =
            "{\"copy\":{\"defaultValue\":\"default\",\"rules\":[{\"force\":\"forced\",\"tracks\":["
                    + "{\"experiment\":{\"key\":\"track-exp\",\"variations\":[\"a\",\"forced\"]},"
                    + "\"result\":{\"variationId\":1,\"inExperiment\":true,\"value\":\"forced\"}},"
                    + "{\"experiment\":{\"variations\":[\"a\",\"b\"]},\"result\":{\"variationId\":0}},"
                    + "{\"experiment\":{\"key\":\"no-result-exp\",\"variations\":[\"a\",\"b\"]}},"
                    + "{}]}]}}";

    private final FeatureEvaluator featureEvaluator = new FeatureEvaluator();

    @Test
    @DisplayName("Verify: a throwing sink does not change the value of an experiment rule")
    void throwingSinkKeepsExperimentValue() {
        // Given
        EvaluationContext context = context(EXPERIMENT_FEATURE);
        context.setExperimentResultSink(new ThrowingSink());

        // When
        FeatureResult<String> result = featureEvaluator.evaluateFeature("copy", context, String.class);

        // Then
        assertEquals(FeatureResultSource.EXPERIMENT, result.getSource());
        assertTrue(Arrays.asList("a", "b").contains(result.getValue()));
    }

    @Test
    @DisplayName("Verify: a throwing sink does not change the value of a forced rule with tracks")
    void throwingSinkKeepsForcedValue() {
        // Given
        EvaluationContext context = context(TRACKED_FORCED_FEATURE);
        context.setExperimentResultSink(new ThrowingSink());

        // When
        FeatureResult<String> result = featureEvaluator.evaluateFeature("copy", context, String.class);

        // Then
        assertEquals(FeatureResultSource.FORCE, result.getSource());
        assertEquals("forced", result.getValue());
    }

    @Test
    @DisplayName("Verify: only well-formed tracks of a forced rule are reported to the sink")
    void forcedRuleReportsOnlyWellFormedTracks() {
        // Given
        EvaluationContext context = context(TRACKED_FORCED_FEATURE);
        RecordingSink sink = new RecordingSink();
        context.setExperimentResultSink(sink);

        // When
        featureEvaluator.evaluateFeature("copy", context, String.class);

        // Then
        assertEquals(Collections.singletonList("track-exp:1"), sink.recorded);
    }

    private static EvaluationContext context(String featuresJson) {
        GlobalContext global = GlobalContext.builder()
                .features(TransformationUtil.transformFeatures(featuresJson))
                .build();
        UserContext user = UserContext.builder().attributesJson("{\"id\":\"user-1\"}").build();
        user.setStickyBucketAssignmentDocs(Collections.<String, StickyAssignmentsDocument>emptyMap());
        return new EvaluationContext(global, user, new EvaluationContext.StackContext(), Options.builder().build());
    }

    private static final class ThrowingSink implements ExperimentResultSink {
        @Override
        public void record(Experiment<?> experiment, ExperimentResult<?> experimentResult) {
            throw new IllegalStateException("sink failure");
        }
    }

    private static final class RecordingSink implements ExperimentResultSink {
        private final List<String> recorded = new ArrayList<>();

        @Override
        public void record(Experiment<?> experiment, ExperimentResult<?> experimentResult) {
            recorded.add(experiment.getKey() + ":" + experimentResult.getVariationId());
        }
    }
}
