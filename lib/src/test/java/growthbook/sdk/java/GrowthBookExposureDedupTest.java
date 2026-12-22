package growthbook.sdk.java;

import growthbook.sdk.java.callback.TrackingCallback;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.GBContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies that one {@link GrowthBook} reports each exposure once, whichever entry point produced it.
 */
class GrowthBookExposureDedupTest {

    private static final int EXPERIMENTS_PER_ENTRY_POINT = 20;

    @Test
    @DisplayName("Verify: repeated evaluation of many feature and inline experiments reports each exposure once")
    void reportsEachOfManyExposuresOnce() {
        // Given more experiments than the tracker's legacy 30-entry bound, across both entry points
        AtomicInteger exposures = new AtomicInteger();
        GrowthBook growthBook = growthBook(exposures);

        // When
        for (int pass = 0; pass < 3; pass++) {
            for (int i = 0; i < EXPERIMENTS_PER_ENTRY_POINT; i++) {
                growthBook.evalFeature("feature-" + i, Object.class);
                growthBook.run(experiment("inline-" + i));
            }
        }

        // Then
        assertEquals(2 * EXPERIMENTS_PER_ENTRY_POINT, exposures.get());
    }

    @Test
    @DisplayName("Verify: an experiment reached through a feature and through run is reported once")
    void reportsExposureOnceAcrossEntryPoints() {
        // Given
        AtomicInteger exposures = new AtomicInteger();
        GrowthBook growthBook = growthBook(exposures);

        // When
        growthBook.evalFeature("feature-0", Object.class);
        growthBook.run(experiment("rule-0"));

        // Then
        assertEquals(1, exposures.get());
    }

    private static GrowthBook growthBook(AtomicInteger exposures) {
        StringBuilder features = new StringBuilder("{");
        for (int i = 0; i < EXPERIMENTS_PER_ENTRY_POINT; i++) {
            features.append(i > 0 ? "," : "")
                    .append("\"feature-").append(i).append("\":{\"defaultValue\":0,\"rules\":[{\"key\":\"rule-")
                    .append(i).append("\",\"variations\":[1,2]}]}");
        }
        return new GrowthBook(GBContext.builder()
                .attributesJson("{\"id\":\"user-1\"}")
                .featuresJson(features.append("}").toString())
                .trackingCallback(new CountingTrackingCallback(exposures))
                .build());
    }

    private static Experiment<Integer> experiment(String key) {
        return Experiment.<Integer>builder().key(key).variations(new ArrayList<>(Arrays.asList(1, 2))).build();
    }

    private static final class CountingTrackingCallback implements TrackingCallback {
        private final AtomicInteger count;

        CountingTrackingCallback(AtomicInteger count) {
            this.count = count;
        }

        @Override
        public <T> void onTrack(Experiment<T> experiment, ExperimentResult<T> experimentResult) {
            count.incrementAndGet();
        }
    }
}
