package growthbook.sdk.java.evaluators.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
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
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Verifies {@link WhatwgUrl} against {@code whatwg-url-cases.json}, whose expected values were
 * produced by parsing the same inputs with the browser {@code URL} class in Node.
 */
class WhatwgUrlTest {

    private static final WhatwgUrl BASE = WhatwgUrl.parse("https://_", null);

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("browserCases")
    @DisplayName("Verify: parsing matches the browser URL class")
    void matchesBrowserUrl(String input, JsonArray expected) {
        // When
        WhatwgUrl url = WhatwgUrl.parse(input, BASE);

        // Then
        if (expected.get(1).isJsonNull()) {
            assertNull(url, "expected an invalid URL");
            return;
        }
        assertNotNull(url, "expected a valid URL");
        assertAll(
                () -> assertEquals(expected.get(1).getAsString(), url.href(), "href"),
                () -> assertEquals(expected.get(2).getAsString(), url.origin(), "origin"),
                () -> assertEquals(expected.get(3).getAsString(), url.host(), "host"),
                () -> assertEquals(expected.get(4).getAsString(), url.pathname(), "pathname"),
                () -> assertEquals(expected.get(5).getAsString(), url.hash(), "hash"),
                () -> assertEquals(expected.get(6).toString(), searchParamsJson(url), "searchParams"));
    }

    @Test
    @DisplayName("Verify: a relative reference without a base is invalid")
    void relativeWithoutBaseIsInvalid() {
        // When / Then
        assertNull(WhatwgUrl.parse("/checkout", null));
    }

    @Test
    @DisplayName("Verify: an absent search parameter has no first value")
    void absentSearchParamHasNoValue() {
        // Given
        WhatwgUrl url = WhatwgUrl.parse("https://example.com/a?x=1&x=2", null);

        // When / Then
        assertNotNull(url);
        assertEquals("1", url.firstSearchParam("x"));
        assertNull(url.firstSearchParam("y"));
    }

    static Stream<Arguments> browserCases() throws Exception {
        List<Arguments> arguments = new ArrayList<>();
        for (JsonElement element : readFixture().getAsJsonArray("cases")) {
            JsonArray testCase = element.getAsJsonArray();
            arguments.add(Arguments.of(testCase.get(0).getAsString(), testCase));
        }
        return arguments.stream();
    }

    private static String searchParamsJson(WhatwgUrl url) {
        JsonArray params = new JsonArray();
        for (String[] param : url.searchParams()) {
            JsonArray pair = new JsonArray();
            pair.add(param[0]);
            pair.add(param[1]);
            params.add(pair);
        }
        return params.toString();
    }

    private static JsonObject readFixture() throws Exception {
        try (InputStream stream = WhatwgUrlTest.class.getClassLoader().getResourceAsStream("whatwg-url-cases.json");
             Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return GrowthBookJsonUtils.getInstance().gson.fromJson(reader, JsonObject.class);
        }
    }
}
