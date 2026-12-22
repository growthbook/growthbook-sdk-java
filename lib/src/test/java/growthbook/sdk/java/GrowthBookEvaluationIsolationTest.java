package growthbook.sdk.java;

import growthbook.sdk.java.evaluators.ConditionEvaluator;
import growthbook.sdk.java.evaluators.ExperimentEvaluator;
import growthbook.sdk.java.evaluators.FeatureEvaluator;
import growthbook.sdk.java.model.FeatureResult;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.multiusermode.ExperimentTracker;
import growthbook.sdk.java.multiusermode.configurations.EvaluationContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GrowthBookEvaluationIsolationTest {

    @Test
    @DisplayName("Verify: a later evaluation doesn't replace the stack of an earlier one")
    void evaluationsDoNotShareAStack() {
        // Given
        RecordingFeatureEvaluator evaluator = new RecordingFeatureEvaluator();
        GrowthBook subject = new GrowthBook(
                GBContext.builder().featuresJson("{\"flag\": {\"defaultValue\": true}}").build(),
                evaluator, new ConditionEvaluator(), new ExperimentEvaluator());

        // When
        assertEquals(true, subject.isOn("flag"));
        assertEquals(true, subject.isOn("flag"));

        // Then
        assertEquals(2, evaluator.contexts.size());
        assertNotSame(evaluator.contexts.get(0), evaluator.contexts.get(1));
        assertSame(evaluator.stacks.get(0), evaluator.contexts.get(0).getStack());
        assertNotSame(evaluator.stacks.get(0), evaluator.stacks.get(1));
    }

    @Test
    @DisplayName("Verify: settings made on the public evaluation context reach every evaluation")
    void keepsEvaluationContextSettings() {
        // Given
        RecordingFeatureEvaluator evaluator = new RecordingFeatureEvaluator();
        GrowthBook subject = new GrowthBook(GBContext.builder().build(),
                evaluator, new ConditionEvaluator(), new ExperimentEvaluator());
        ExperimentTracker tracker = new ExperimentTracker();
        subject.evaluationContext.setSuppressTrackingErrors(true);
        subject.evaluationContext.setSharedExperimentTracker(tracker);

        // When
        subject.isOn("flag");

        // Then
        assertTrue(evaluator.contexts.get(0).isSuppressTrackingErrors());
        assertSame(tracker, evaluator.contexts.get(0).getSharedExperimentTracker());
    }

    private static final class RecordingFeatureEvaluator extends FeatureEvaluator {
        private final List<EvaluationContext> contexts = new ArrayList<>();
        private final List<EvaluationContext.StackContext> stacks = new ArrayList<>();

        @Override
        public <T> FeatureResult<T> evaluateFeature(String key, EvaluationContext context, Class<T> valueTypeClass) {
            contexts.add(context);
            stacks.add(context.getStack());
            return super.evaluateFeature(key, context, valueTypeClass);
        }
    }
}
