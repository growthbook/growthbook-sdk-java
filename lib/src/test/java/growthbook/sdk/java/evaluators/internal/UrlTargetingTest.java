package growthbook.sdk.java.evaluators.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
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
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies {@link UrlTargeting#isUrlTargeted}. The cases in {@code url-targeting-cases.json} carry
 * expected values produced by running the JS SDK's {@code isURLTargeted} on the same inputs.
 */
class UrlTargetingTest {

    private static final Type URL_TARGET_LIST = new TypeToken<List<UrlTarget>>() {
    }.getType();

    @ParameterizedTest(name = "{0}")
    @MethodSource("jsSdkCases")
    @DisplayName("Verify: URL targeting matches the JS SDK")
    void matchesJsSdk(String name, String url, List<UrlTarget> targets, boolean expected) {
        // When
        boolean targeted = UrlTargeting.isUrlTargeted(url, targets);

        // Then
        assertEquals(expected, targeted);
    }

    @Test
    @DisplayName("Verify: null targets target nothing")
    void nullTargetsTargetNothing() {
        // When / Then
        assertFalse(UrlTargeting.isUrlTargeted("https://example.com/", null));
    }

    @Test
    @DisplayName("Verify: a null URL is treated as an empty URL")
    void nullUrlIsEmptyUrl() {
        // Given
        List<UrlTarget> rootOnly = Collections.singletonList(simple("/", null));

        // When / Then
        assertTrue(UrlTargeting.isUrlTargeted(null, rootOnly));
        assertFalse(UrlTargeting.isUrlTargeted(null, Collections.singletonList(simple("example.com", null))));
    }

    @Test
    @DisplayName("Verify: null entries are ignored")
    void nullEntriesAreIgnored() {
        // Given
        List<UrlTarget> targets = new ArrayList<>(Arrays.asList(null, simple("example.com/a", true)));

        // When / Then
        assertTrue(UrlTargeting.isUrlTargeted("https://example.com/a", targets));
        assertFalse(UrlTargeting.isUrlTargeted("https://example.com/b", targets));
    }

    @Test
    @DisplayName("Verify: a rule without a pattern or type never matches")
    void ruleWithoutPatternOrTypeNeverMatches() {
        // Given
        UrlTarget noPattern = UrlTarget.builder().type(UrlTargetType.SIMPLE).include(true).build();
        UrlTarget noType = UrlTarget.builder().pattern("example.com/a").include(true).build();

        // When / Then
        assertFalse(UrlTargeting.isUrlTargeted("https://example.com/a", Collections.singletonList(noPattern)));
        assertFalse(UrlTargeting.isUrlTargeted("https://example.com/a", Collections.singletonList(noType)));
    }

    static Stream<Arguments> jsSdkCases() throws Exception {
        JsonArray cases = readFixture().getAsJsonArray("cases");
        List<Arguments> arguments = new ArrayList<>();
        for (JsonElement element : cases) {
            JsonArray testCase = element.getAsJsonArray();
            List<UrlTarget> targets = GrowthBookJsonUtils.getInstance().gson.fromJson(testCase.get(2), URL_TARGET_LIST);
            arguments.add(Arguments.of(
                    testCase.get(0).getAsString(),
                    testCase.get(1).getAsString(),
                    targets,
                    testCase.get(3).getAsBoolean()));
        }
        return arguments.stream();
    }

    private static JsonObject readFixture() throws Exception {
        try (InputStream stream = UrlTargetingTest.class.getClassLoader().getResourceAsStream("url-targeting-cases.json");
             Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return GrowthBookJsonUtils.getInstance().gson.fromJson(reader, JsonObject.class);
        }
    }

    private static UrlTarget simple(String pattern, Boolean include) {
        return UrlTarget.builder().type(UrlTargetType.SIMPLE).include(include).pattern(pattern).build();
    }

    @Test
    @DisplayName("Verify: an include rule that throws while being evaluated does not match")
    void throwingIncludeRuleDoesNotMatch() {
        // Given
        List<UrlTarget> targets = Collections.singletonList(new ThrowingUrlTarget(null));

        // When / Then
        assertFalse(UrlTargeting.isUrlTargeted("https://example.com/", targets));
    }

    @Test
    @DisplayName("Verify: an exclude rule that throws while being evaluated does not exclude")
    void throwingExcludeRuleDoesNotExclude() {
        // Given
        List<UrlTarget> targets = Arrays.asList(
                new ThrowingUrlTarget(false),
                new UrlTarget(UrlTargetType.SIMPLE, true, "example.com"));

        // When / Then
        assertTrue(UrlTargeting.isUrlTargeted("https://example.com/", targets));
    }

    /** A rule whose pattern cannot be read, standing in for any unexpected failure while matching. */
    private static final class ThrowingUrlTarget extends UrlTarget {
        ThrowingUrlTarget(Boolean include) {
            super(UrlTargetType.SIMPLE, include, "unused");
        }

        @Override
        public String getPattern() {
            throw new IllegalStateException("pattern unavailable");
        }
    }
}
