package growthbook.sdk.java;

import growthbook.sdk.java.evaluators.ConditionEvaluator;
import growthbook.sdk.java.evaluators.ExperimentEvaluator;
import growthbook.sdk.java.evaluators.FeatureEvaluator;
import growthbook.sdk.java.model.FeatureResult;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.model.StickyAssignmentsDocument;
import growthbook.sdk.java.multiusermode.ExperimentTracker;
import growthbook.sdk.java.multiusermode.configurations.EvaluationContext;
import growthbook.sdk.java.stickyBucketing.InMemoryStickyBucketServiceImpl;
import growthbook.sdk.java.stickyBucketing.StickyBucketService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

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

    @Test
    @DisplayName("Verify: overlapping evaluations for one user keep both sticky bucket assignments")
    void overlappingEvaluationsKeepBothStickyAssignments() throws InterruptedException {
        // Given: while the first assignment is being stored, another thread evaluates a second experiment
        AtomicReference<GrowthBook> subject = new AtomicReference<>();
        Thread second = new Thread(() -> subject.get().getFeatureValue("b", 0));
        PausingDocs docs = new PausingDocs(() -> {
            second.start();
            // It either waits for this evaluation or, without a lock, runs to its end
            while (second.getState() != Thread.State.BLOCKED && second.getState() != Thread.State.TERMINATED) {
                Thread.yield();
            }
        });
        Map<String, StickyAssignmentsDocument> store = new ConcurrentHashMap<>();
        StickyBucketService service = new InMemoryStickyBucketServiceImpl(store) {
            @Override
            public Map<String, StickyAssignmentsDocument> getAllAssignments(Map<String, String> attributes) {
                return docs;
            }
        };
        subject.set(new GrowthBook(GBContext.builder()
                .attributesJson("{\"id\": \"u1\"}")
                .featuresJson("{\"a\": " + experiment("exp-a") + ", \"b\": " + experiment("exp-b") + "}")
                .stickyBucketService(service)
                .build()));

        // When
        subject.get().getFeatureValue("a", 0);
        second.join();

        // Then
        assertEquals(new HashSet<>(Arrays.asList("exp-a__0", "exp-b__0")),
                store.get("id||u1").getAssignments().keySet());
    }

    private static String experiment(String key) {
        return "{\"defaultValue\": 0, \"rules\": [{\"key\": \"" + key + "\", \"variations\": [1, 2],"
                + " \"hashAttribute\": \"id\", \"meta\": [{\"key\": \"0\"}, {\"key\": \"1\"}]}]}";
    }

    /**
     * Runs a task once, right before the first document is stored.
     */
    private static final class PausingDocs extends HashMap<String, StickyAssignmentsDocument> {
        private final transient Runnable beforeFirstPut;
        private boolean paused;

        private PausingDocs(Runnable beforeFirstPut) {
            this.beforeFirstPut = beforeFirstPut;
        }

        @Override
        public StickyAssignmentsDocument put(String key, StickyAssignmentsDocument document) {
            if (!paused) {
                paused = true;
                beforeFirstPut.run();
            }
            return super.put(key, document);
        }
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
