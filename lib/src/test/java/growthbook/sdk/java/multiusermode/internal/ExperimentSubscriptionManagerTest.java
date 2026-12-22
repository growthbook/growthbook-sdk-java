package growthbook.sdk.java.multiusermode.internal;

import growthbook.sdk.java.callback.ExperimentRunCallback;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExperimentSubscriptionManagerTest {

    @Test
    @DisplayName("Notifies subscribers only when an experiment's assignment changes")
    void notifiesOnlyOnAssignmentChange() {
        // Given
        ExperimentSubscriptionManager manager = new ExperimentSubscriptionManager();
        RecordingCallback callback = new RecordingCallback();
        manager.subscribe(callback);
        Experiment<String> experiment = experiment("exp-1");

        // When
        manager.publishIfChanged(experiment, result(1));
        manager.publishIfChanged(experiment, result(1));
        manager.publishIfChanged(experiment, result(0));

        // Then
        assertEquals(Arrays.asList(1, 0), callback.runs);
    }

    @Test
    @DisplayName("Keeps an experiment without a key apart from one whose key is empty")
    void keepsKeylessExperimentApartFromEmptyKey() {
        // Given
        ExperimentSubscriptionManager manager = new ExperimentSubscriptionManager();
        RecordingCallback callback = new RecordingCallback();
        manager.subscribe(callback);

        // When
        manager.publishIfChanged(experiment(null), result(1));
        manager.publishIfChanged(experiment(""), result(1));

        // Then
        assertEquals(Arrays.asList(1, 1), callback.runs);
    }

    @Test
    @DisplayName("Stops notifying after clear but keeps the remembered assignments")
    void clearRemovesCallbacksButKeepsAssignments() {
        // Given
        ExperimentSubscriptionManager manager = new ExperimentSubscriptionManager();
        RecordingCallback cleared = new RecordingCallback();
        manager.subscribe(cleared);
        manager.publishIfChanged(experiment("exp-1"), result(1));
        manager.clear();
        RecordingCallback later = new RecordingCallback();
        manager.subscribe(later);

        // When
        manager.publishIfChanged(experiment("exp-1"), result(1));

        // Then
        assertEquals(Collections.singletonList(1), cleared.runs);
        assertEquals(Collections.<Integer>emptyList(), later.runs);
    }

    @Test
    @DisplayName("Keeps notifying the other subscribers when one throws")
    void isolatesThrowingSubscriber() {
        // Given
        ExperimentSubscriptionManager manager = new ExperimentSubscriptionManager();
        manager.subscribe(new ThrowingCallback());
        RecordingCallback callback = new RecordingCallback();
        manager.subscribe(callback);

        // When
        manager.publishIfChanged(experiment("exp-1"), result(1));

        // Then
        assertEquals(Collections.singletonList(1), callback.runs);
    }

    @Test
    @DisplayName("Keeps notifying the other subscribers when one throws an undeclared checked exception")
    void isolatesSubscriberThrowingCheckedException() {
        // Given
        ExperimentSubscriptionManager manager = new ExperimentSubscriptionManager();
        manager.subscribe(new CheckedThrowingCallback());
        RecordingCallback callback = new RecordingCallback();
        manager.subscribe(callback);

        // When
        manager.publishIfChanged(experiment("exp-1"), result(1));

        // Then
        assertEquals(1, callback.runs.size());
    }

    private static Experiment<String> experiment(String key) {
        return Experiment.<String>builder().key(key).build();
    }

    private static ExperimentResult<String> result(int variationId) {
        return ExperimentResult.<String>builder().inExperiment(true).variationId(variationId).build();
    }

    private static final class RecordingCallback implements ExperimentRunCallback {
        private final List<Integer> runs = new ArrayList<>();

        @Override
        public <T> void onRun(Experiment<T> experiment, ExperimentResult<T> result) {
            runs.add(result.getVariationId());
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void throwUndeclared(Throwable error) throws E {
        throw (E) error;
    }

    /**
     * Throws a checked exception without declaring it, as a Kotlin callback can.
     */
    private static final class CheckedThrowingCallback implements ExperimentRunCallback {
        @Override
        public <T> void onRun(Experiment<T> experiment, ExperimentResult<T> result) {
            ExperimentSubscriptionManagerTest.<RuntimeException>throwUndeclared(new IOException("subscriber failed"));
        }
    }

    private static final class ThrowingCallback implements ExperimentRunCallback {
        @Override
        public <T> void onRun(Experiment<T> experiment, ExperimentResult<T> result) {
            throw new IllegalStateException("subscriber failed");
        }
    }
}
