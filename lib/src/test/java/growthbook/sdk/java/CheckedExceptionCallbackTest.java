package growthbook.sdk.java;

import growthbook.sdk.java.callback.TrackingCallback;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.FeatureResult;
import growthbook.sdk.java.model.FeatureResultSource;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.multiusermode.GrowthBookClient;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import growthbook.sdk.java.multiusermode.usage.FeatureUsageCallbackWithUser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Kotlin code can throw a checked exception without declaring it, so a callback may throw one where
 * Java would not allow it. Feature evaluation must survive it like any other callback failure.
 */
class CheckedExceptionCallbackTest {

    private static final String FEATURES = "{\"flag\":{\"defaultValue\":\"off\",\"rules\":[{\"key\":\"exp\",\"variations\":[\"a\",\"b\"]}]}}";

    @Test
    @DisplayName("Verify: GrowthBook falls back when a tracking callback throws an undeclared checked exception")
    void growthBookSurvivesCheckedException() {
        // Given separate instances, since each reports the exposure to the callback only once
        GrowthBook evaluating = growthBookWithThrowingCallback();
        GrowthBook readingValue = growthBookWithThrowingCallback();

        // When
        FeatureResult<String> result = evaluating.evalFeature("flag", String.class);
        String value = readingValue.getFeatureValue("flag", "fallback");

        // Then
        assertEquals(FeatureResultSource.UNKNOWN_FEATURE, result.getSource());
        assertEquals("fallback", value);
    }

    @Test
    @DisplayName("Verify: GrowthBookClient falls back when a usage callback throws an undeclared checked exception")
    void clientSurvivesCheckedException() throws Exception {
        // Given
        GrowthBookClient client = new GrowthBookClient(Options.builder()
                .featureUsageCallbackWithUser(new CheckedThrowingUsageCallback())
                .build());
        UserContext user = UserContext.builder().attributesJson("{\"id\":\"user-1\"}").build();

        // When
        boolean on = client.isOn("flag", user);
        String value = client.getFeatureValue("flag", "fallback", String.class, user);
        String asyncValue = client.getFeatureValueAsync("flag", "fallback", String.class, user).get();

        // Then
        assertFalse(on);
        assertEquals("fallback", value);
        assertEquals("fallback", asyncValue);
        client.shutdown();
    }

    private static GrowthBook growthBookWithThrowingCallback() {
        return new GrowthBook(GBContext.builder()
                .attributesJson("{\"id\":\"user-1\"}")
                .featuresJson(FEATURES)
                .trackingCallback(new CheckedThrowingTrackingCallback())
                .build());
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void throwUndeclared(Throwable error) throws E {
        throw (E) error;
    }

    private static final class CheckedThrowingTrackingCallback implements TrackingCallback {
        @Override
        public <T> void onTrack(Experiment<T> experiment, ExperimentResult<T> experimentResult) {
            CheckedExceptionCallbackTest.<RuntimeException>throwUndeclared(new IOException("tracking failed"));
        }
    }

    private static final class CheckedThrowingUsageCallback implements FeatureUsageCallbackWithUser {
        @Override
        public <T> void onFeatureUsage(String featureKey, FeatureResult<T> result, UserContext userContext) {
            CheckedExceptionCallbackTest.<RuntimeException>throwUndeclared(new IOException("usage failed"));
        }
    }
}
