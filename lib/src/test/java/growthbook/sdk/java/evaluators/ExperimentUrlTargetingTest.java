package growthbook.sdk.java.evaluators;

import growthbook.sdk.java.GrowthBook;
import growthbook.sdk.java.callback.TrackingCallback;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.model.StickyAssignmentsDocument;
import growthbook.sdk.java.model.UrlTarget;
import growthbook.sdk.java.model.UrlTargetType;
import growthbook.sdk.java.multiusermode.configurations.EvaluationContext;
import growthbook.sdk.java.multiusermode.configurations.GlobalContext;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that {@link ExperimentEvaluator} applies an experiment's {@code urlPatterns} to the
 * evaluation URL, and resolves that URL from the user context before the client options.
 */
class ExperimentUrlTargetingTest {

    private static final String CHECKOUT_URL = "https://shop.example.com/checkout";
    private static final String HOME_URL = "https://shop.example.com/";

    private final ExperimentEvaluator evaluator = new ExperimentEvaluator();

    @Test
    @DisplayName("Verify: a targeted URL lets the user into the experiment")
    void targetedUrlEntersExperiment() {
        // Given
        Experiment<String> experiment = experiment(checkoutOnly());

        // When
        ExperimentResult<String> result = evaluator.evaluateExperiment(experiment, context(CHECKOUT_URL, null), null);

        // Then
        assertTrue(result.getInExperiment());
    }

    @Test
    @DisplayName("Verify: an untargeted URL skips the experiment and fires no exposure")
    void untargetedUrlSkipsExperiment() {
        // Given
        AtomicInteger exposures = new AtomicInteger();
        GrowthBook growthBook = new GrowthBook(GBContext.builder()
                .attributesJson("{\"id\":\"user-1\"}")
                .url(HOME_URL)
                .trackingCallback(new CountingTrackingCallback(exposures))
                .build());

        // When
        ExperimentResult<String> result = growthBook.run(experiment(checkoutOnly()));

        // Then
        assertFalse(result.getInExperiment());
        assertEquals("a", result.getValue());
        assertEquals(0, exposures.get());
    }

    @Test
    @DisplayName("Verify: an empty urlPatterns list targets no URL")
    void emptyUrlPatternsTargetNothing() {
        // Given
        Experiment<String> experiment = experiment(new ArrayList<UrlTarget>());

        // When
        ExperimentResult<String> result = evaluator.evaluateExperiment(experiment, context(CHECKOUT_URL, null), null);

        // Then
        assertFalse(result.getInExperiment());
    }

    @Test
    @DisplayName("Verify: without urlPatterns the URL is not checked")
    void nullUrlPatternsSkipUrlCheck() {
        // Given
        Experiment<String> experiment = experiment(null);

        // When
        ExperimentResult<String> result = evaluator.evaluateExperiment(experiment, context(null, null), null);

        // Then
        assertTrue(result.getInExperiment());
    }

    @Test
    @DisplayName("Verify: a URL-targeted experiment is skipped when no URL is known")
    void missingUrlSkipsTargetedExperiment() {
        // When
        ExperimentResult<String> result = evaluator.evaluateExperiment(experiment(checkoutOnly()), context(null, null), null);

        // Then
        assertFalse(result.getInExperiment());
    }

    @Test
    @DisplayName("Verify: the user context URL takes precedence over the options URL")
    void userUrlTakesPrecedence() {
        // When
        ExperimentResult<String> targeted = evaluator.evaluateExperiment(
                experiment(checkoutOnly()), context(CHECKOUT_URL, HOME_URL), null);
        ExperimentResult<String> untargeted = evaluator.evaluateExperiment(
                experiment(checkoutOnly()), context(HOME_URL, CHECKOUT_URL), null);

        // Then
        assertTrue(targeted.getInExperiment());
        assertFalse(untargeted.getInExperiment());
    }

    @Test
    @DisplayName("Verify: the options URL is used when the user context has no URL")
    void optionsUrlIsFallback() {
        // When
        ExperimentResult<String> result = evaluator.evaluateExperiment(
                experiment(checkoutOnly()), context(null, CHECKOUT_URL), null);

        // Then
        assertTrue(result.getInExperiment());
    }

    @Test
    @DisplayName("Verify: a query-string override is read from the user context URL")
    void queryStringOverrideReadsUserUrl() {
        // Given
        Experiment<String> experiment = experiment(null);

        // When
        ExperimentResult<String> result = evaluator.evaluateExperiment(
                experiment, context(HOME_URL + "?url-exp=1", HOME_URL), null);

        // Then
        assertEquals(1, result.getVariationId());
        assertFalse(result.getHashUsed());
    }

    @Test
    @DisplayName("Verify: urlPatterns are read from experiment JSON, and an unknown type becomes null")
    void urlPatternsDeserialize() {
        // Given
        String json = "{\"key\":\"url-exp\",\"variations\":[\"a\",\"b\"],\"urlPatterns\":["
                + "{\"type\":\"regex\",\"include\":true,\"pattern\":\"^/checkout\"},"
                + "{\"type\":\"glob\",\"include\":false,\"pattern\":\"/admin\"}]}";

        // When
        Experiment<?> experiment = GrowthBookJsonUtils.getInstance().gson.fromJson(json, Experiment.class);

        // Then
        assertEquals(UrlTargetType.REGEX, experiment.getUrlPatterns().get(0).getType());
        assertEquals("^/checkout", experiment.getUrlPatterns().get(0).getPattern());
        assertNull(experiment.getUrlPatterns().get(1).getType());
        assertEquals(Boolean.FALSE, experiment.getUrlPatterns().get(1).getInclude());
    }

    @Test
    @DisplayName("Verify: the constructor without urlPatterns still exists and leaves them null")
    void legacyConstructorLeavesUrlPatternsNull() {
        // When
        Experiment<String> experiment = new Experiment<>("url-exp", new ArrayList<>(Arrays.asList("a", "b")),
                null, null, null, null, null, null, null, "id", null, null, null, null, null, null, null,
                null, null, null, null, new HashMap<String, Object>());

        // Then
        assertNull(experiment.getUrlPatterns());
    }

    private static ArrayList<UrlTarget> checkoutOnly() {
        return new ArrayList<>(Collections.singletonList(UrlTarget.builder()
                .type(UrlTargetType.SIMPLE)
                .include(true)
                .pattern("shop.example.com/checkout")
                .build()));
    }

    private static Experiment<String> experiment(ArrayList<UrlTarget> urlPatterns) {
        return Experiment.<String>builder()
                .key("url-exp")
                .variations(new ArrayList<>(Arrays.asList("a", "b")))
                .coverage(1.0)
                .urlPatterns(urlPatterns)
                .build();
    }

    private static EvaluationContext context(String userUrl, String optionsUrl) {
        UserContext user = UserContext.builder().attributesJson("{\"id\":\"user-1\"}").url(userUrl).build();
        user.setStickyBucketAssignmentDocs(Collections.<String, StickyAssignmentsDocument>emptyMap());
        Options options = Options.builder().url(optionsUrl).build();
        return new EvaluationContext(GlobalContext.builder().build(), user, new EvaluationContext.StackContext(), options);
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
