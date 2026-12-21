package growthbook.sdk.java.evaluators.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.UrlTarget;
import growthbook.sdk.java.model.UrlTargetType;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies {@link UrlRedirects}. The cases in {@code merge-query-strings-cases.json} carry expected
 * values produced by running the JS SDK's {@code mergeQueryStrings} on the same inputs.
 */
class UrlRedirectsTest {

    private static final String HOME = "https://www.example.com/home";
    private static final String NEW_HOME = "https://www.example.com/home-new";

    @ParameterizedTest(name = "{0}")
    @MethodSource("jsSdkMergeCases")
    @DisplayName("Verify: merging query strings matches the JS SDK")
    void mergeMatchesJsSdk(String name, String currentUrl, String redirectUrl, String expected) {
        // When / Then
        assertEquals(expected, UrlRedirects.mergeQueryStrings(currentUrl, redirectUrl));
    }

    @Test
    @DisplayName("Verify: merging with no current URL returns the redirect URL")
    void mergeWithoutCurrentUrl() {
        // When / Then
        assertEquals(NEW_HOME, UrlRedirects.mergeQueryStrings(null, NEW_HOME));
    }

    @Test
    @DisplayName("Verify: the assigned variation's redirect URL is returned")
    void returnsAssignedRedirect() {
        // Given
        Runner runner = new Runner().assign("redirect", 1);

        // When
        String url = UrlRedirects.findRedirectUrl(Collections.singletonList(redirect("redirect", NEW_HOME)), HOME, runner);

        // Then
        assertEquals(NEW_HOME, url);
        assertEquals(Collections.singletonList("redirect"), runner.ran);
    }

    @Test
    @DisplayName("Verify: null or empty experiment lists and null entries give no redirect")
    void nullAndEmptyInputs() {
        // Given
        Runner runner = new Runner().assign("redirect", 1);

        // When / Then
        assertEquals("", UrlRedirects.findRedirectUrl(null, HOME, runner));
        assertEquals("", UrlRedirects.findRedirectUrl(new ArrayList<Experiment<?>>(), HOME, runner));
        assertEquals(NEW_HOME, UrlRedirects.findRedirectUrl(Arrays.asList(null, redirect("redirect", NEW_HOME)), HOME, runner));
    }

    @Test
    @DisplayName("Verify: experiments that are not redirect experiments are not run")
    void nonRedirectExperimentsAreNotRun() {
        // Given
        Experiment<JsonObject> noPatterns = redirect("no-patterns", NEW_HOME);
        noPatterns.setUrlPatterns(null);
        Experiment<String> plain = Experiment.<String>builder()
                .key("plain")
                .variations(new ArrayList<>(Arrays.asList("a", "b")))
                .urlPatterns(homeOnly())
                .build();
        Runner runner = new Runner().assign("no-patterns", 1).assign("plain", 1);

        // When
        String url = UrlRedirects.findRedirectUrl(Arrays.asList(noPatterns, plain), HOME, runner);

        // Then
        assertEquals("", url);
        assertEquals(Collections.emptyList(), runner.ran);
    }

    @Test
    @DisplayName("Verify: a missing, relative or invalid current URL blocks redirect experiments")
    void invalidCurrentUrlBlocks() {
        // Given
        Runner runner = new Runner().assign("redirect", 1);
        List<Experiment<?>> experiments = Collections.<Experiment<?>>singletonList(redirect("redirect", NEW_HOME));

        // When / Then
        assertEquals("", UrlRedirects.findRedirectUrl(experiments, null, runner));
        assertEquals("", UrlRedirects.findRedirectUrl(experiments, "/home", runner));
        assertEquals("", UrlRedirects.findRedirectUrl(experiments, "https://exa mple.com/home", runner));
        assertEquals(Collections.emptyList(), runner.ran);
    }

    @Test
    @DisplayName("Verify: a relative redirect URL in any variation blocks the experiment")
    void relativeRedirectBlocks() {
        // Given
        Runner runner = new Runner().assign("relative", 1).assign("next", 1);

        // When
        String url = UrlRedirects.findRedirectUrl(
                Arrays.asList(redirect("relative", "/home-new"), redirect("next", NEW_HOME)), HOME, runner);

        // Then
        assertEquals(NEW_HOME, url);
        assertEquals(Collections.singletonList("next"), runner.ran);
    }

    @Test
    @DisplayName("Verify: an experiment the user is not in is skipped for the next one")
    void notInExperimentMovesOn() {
        // Given
        Runner runner = new Runner().assign("first", -1).assign("second", 1);

        // When
        String url = UrlRedirects.findRedirectUrl(
                Arrays.asList(redirect("first", "https://www.example.com/first"), redirect("second", NEW_HOME)), HOME, runner);

        // Then
        assertEquals(NEW_HOME, url);
        assertEquals(Arrays.asList("first", "second"), runner.ran);
    }

    @Test
    @DisplayName("Verify: the first experiment the user is in decides, even without a redirect")
    void firstEnrolledExperimentDecides() {
        // Given
        Runner runner = new Runner().assign("first", 0).assign("second", 1);

        // When
        String url = UrlRedirects.findRedirectUrl(
                Arrays.asList(redirect("first", "https://www.example.com/first"), redirect("second", NEW_HOME)), HOME, runner);

        // Then
        assertEquals("", url);
        assertEquals(Collections.singletonList("first"), runner.ran);
    }

    @Test
    @DisplayName("Verify: no redirect when the redirect URL is already targeted")
    void alreadyOnDestination() {
        // Given
        Runner runner = new Runner().assign("redirect", 1);

        // When
        String url = UrlRedirects.findRedirectUrl(
                Collections.singletonList(redirect("redirect", HOME + "?from=test")), HOME, runner);

        // Then
        assertEquals("", url);
    }

    @Test
    @DisplayName("Verify: persistQueryString carries the current query over")
    void persistQueryString() {
        // Given
        Experiment<JsonObject> experiment = redirect("redirect", NEW_HOME + "?color=red");
        experiment.setPersistQueryString(true);
        Runner runner = new Runner().assign("redirect", 1);

        // When
        String url = UrlRedirects.findRedirectUrl(Collections.singletonList(experiment), HOME + "?color=blue&size=m", runner);

        // Then
        assertEquals(NEW_HOME + "?color=red&size=m", url);
    }

    @Test
    @DisplayName("Verify: without persistQueryString the current query is dropped")
    void noPersistQueryString() {
        // Given
        Runner runner = new Runner().assign("redirect", 1);

        // When
        String url = UrlRedirects.findRedirectUrl(
                Collections.singletonList(redirect("redirect", NEW_HOME)), HOME + "?color=blue", runner);

        // Then
        assertEquals(NEW_HOME, url);
    }

    @Test
    @DisplayName("Verify: variation values that are maps are read like JSON objects")
    void mapVariations() {
        // Given
        Map<String, Object> redirectVariation = new HashMap<>();
        redirectVariation.put("urlRedirect", NEW_HOME);
        Experiment<Map<String, Object>> experiment = Experiment.<Map<String, Object>>builder()
                .key("map")
                .variations(new ArrayList<>(Arrays.asList(new HashMap<String, Object>(), redirectVariation)))
                .urlPatterns(homeOnly())
                .build();
        Runner runner = new Runner().assign("map", 1);

        // When
        String url = UrlRedirects.findRedirectUrl(Collections.singletonList(experiment), HOME, runner);

        // Then
        assertEquals(NEW_HOME, url);
    }

    @Test
    @DisplayName("Verify: a non-string urlRedirect is not a redirect")
    void nonStringRedirectIsIgnored() {
        // Given
        JsonObject numeric = new JsonObject();
        numeric.addProperty("urlRedirect", 42);
        Experiment<JsonObject> experiment = Experiment.<JsonObject>builder()
                .key("numeric")
                .variations(new ArrayList<>(Arrays.asList(new JsonObject(), numeric)))
                .urlPatterns(homeOnly())
                .build();
        Runner runner = new Runner().assign("numeric", 1);

        // When
        String url = UrlRedirects.findRedirectUrl(Collections.singletonList(experiment), HOME, runner);

        // Then
        assertEquals("", url);
        assertEquals(Collections.singletonList("numeric"), runner.ran);
    }

    static Stream<Arguments> jsSdkMergeCases() throws Exception {
        List<Arguments> arguments = new ArrayList<>();
        for (JsonElement element : readFixture().getAsJsonArray("cases")) {
            JsonArray testCase = element.getAsJsonArray();
            arguments.add(Arguments.of(testCase.get(0).getAsString(), testCase.get(1).getAsString(),
                    testCase.get(2).getAsString(), testCase.get(3).getAsString()));
        }
        return arguments.stream();
    }

    private static JsonObject readFixture() throws Exception {
        try (InputStream stream = UrlRedirectsTest.class.getClassLoader().getResourceAsStream("merge-query-strings-cases.json");
             Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return GrowthBookJsonUtils.getInstance().gson.fromJson(reader, JsonObject.class);
        }
    }

    private static Experiment<JsonObject> redirect(String key, String target) {
        JsonObject redirectVariation = new JsonObject();
        redirectVariation.addProperty("urlRedirect", target);
        return Experiment.<JsonObject>builder()
                .key(key)
                .variations(new ArrayList<>(Arrays.asList(new JsonObject(), redirectVariation)))
                .urlPatterns(homeOnly())
                .build();
    }

    private static ArrayList<UrlTarget> homeOnly() {
        return new ArrayList<>(Collections.singletonList(UrlTarget.builder()
                .type(UrlTargetType.SIMPLE)
                .include(true)
                .pattern("https://www.example.com/home")
                .build()));
    }

    /** Assigns a fixed variation per experiment key (-1 = not in the experiment) and records each run. */
    private static final class Runner implements Function<Experiment<?>, ExperimentResult<?>> {
        private final Map<String, Integer> assignments = new HashMap<>();
        private final List<String> ran = new ArrayList<>();

        Runner assign(String key, int variation) {
            assignments.put(key, variation);
            return this;
        }

        @Override
        public ExperimentResult<?> apply(Experiment<?> experiment) {
            ran.add(experiment.getKey());
            int variation = assignments.get(experiment.getKey());
            Object value = experiment.getVariations().get(Math.max(variation, 0));
            return ExperimentResult.builder()
                    .value(value)
                    .variationId(variation)
                    .inExperiment(variation >= 0)
                    .build();
        }
    }
}
