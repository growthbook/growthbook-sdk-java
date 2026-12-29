package growthbook.codegen.source;

import growthbook.codegen.exception.CodegenException;
import growthbook.codegen.model.FeatureDefinition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the pure JSON-to-model page parser; no HTTP involved.
 */
class FeaturePageParserTest {

    @Test
    @DisplayName("Verify: a feature entry is parsed with id, valueType, archived and description")
    void parsesAllFeatureFields() {
        // Given
        String json = "{\"features\":["
                + "{\"id\":\"theme\",\"valueType\":\"string\",\"archived\":true,\"description\":\"Active theme.\"}"
                + "],\"hasMore\":false}";

        // When
        FeaturePage page = FeaturePageParser.parse(json);

        // Then
        assertEquals(new FeatureDefinition("theme", "string", true, "Active theme."), page.features.get(0));
    }

    @Test
    @DisplayName("Verify: optional fields default to null valueType, not archived, null description")
    void defaultsOptionalFieldsWhenAbsent() {
        // Given
        String json = "{\"features\":[{\"id\":\"minimal\"}],\"hasMore\":false}";

        // When
        FeatureDefinition feature = FeaturePageParser.parse(json).features.get(0);

        // Then
        assertNull(feature.getValueType());
        assertFalse(feature.isArchived());
        assertNull(feature.getDescription());
    }

    @Test
    @DisplayName("Verify: entries with a missing or empty id are dropped")
    void dropsEntriesWithoutId() {
        // Given
        String json = "{\"features\":["
                + "{\"valueType\":\"string\"},"
                + "{\"id\":\"\",\"valueType\":\"string\"},"
                + "{\"id\":\"kept\",\"valueType\":\"string\"}"
                + "],\"hasMore\":false}";

        // When
        FeaturePage page = FeaturePageParser.parse(json);

        // Then
        assertEquals(1, page.features.size());
        assertEquals("kept", page.features.get(0).getKey());
    }

    @Test
    @DisplayName("Verify: pagination markers are parsed when present and default when absent or null")
    void parsesPaginationMarkers() {
        // When
        FeaturePage withMarkers = FeaturePageParser.parse("{\"features\":[],\"hasMore\":true,\"nextOffset\":42}");
        FeaturePage withoutMarkers = FeaturePageParser.parse("{\"features\":[]}");
        FeaturePage nullMarkers = FeaturePageParser.parse("{\"features\":[],\"hasMore\":null,\"nextOffset\":null}");

        // Then
        assertTrue(withMarkers.hasMore);
        assertEquals(Integer.valueOf(42), withMarkers.nextOffset);
        assertFalse(withoutMarkers.hasMore);
        assertNull(withoutMarkers.nextOffset);
        assertFalse(nullMarkers.hasMore);
        assertNull(nullMarkers.nextOffset);
    }

    @Test
    @DisplayName("Verify: a response without the features array fails with a clear message")
    void rejectsResponseWithoutFeaturesArray() {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class,
                () -> FeaturePageParser.parse("{\"unexpected\":true}"));
        assertTrue(e.getMessage().contains("features"));
    }

    @Test
    @DisplayName("Verify: a body that is not JSON fails with a parse error, not a raw exception")
    void rejectsNonJsonBody() {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class,
                () -> FeaturePageParser.parse("<html>gateway error</html>"));
        assertTrue(e.getMessage().contains("Failed to parse"));
    }

    @Test
    @DisplayName("Verify: a JSON root that is not an object fails with a parse error")
    void rejectsNonObjectRoot() {
        // When & Then
        assertThrows(CodegenException.class, () -> FeaturePageParser.parse("[1,2,3]"));
    }

    @Test
    @DisplayName("Verify: a 'features' member that is an object instead of an array fails with a parse error")
    void rejectsFeaturesMemberThatIsNotAnArray() {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class,
                () -> FeaturePageParser.parse("{\"features\":{\"id\":\"x\"},\"hasMore\":false}"));
        assertTrue(e.getMessage().contains("Failed to parse"));
    }

    @Test
    @DisplayName("Verify: a features element that is not an object fails with a parse error")
    void rejectsNonObjectFeatureElement() {
        // When & Then
        assertThrows(CodegenException.class,
                () -> FeaturePageParser.parse("{\"features\":[\"just-a-string\"],\"hasMore\":false}"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"1", "\"true\"", "\"yes\"", "[true]", "{}"})
    @DisplayName("Verify: a hasMore that is not a boolean fails instead of ending the pagination early")
    void rejectsNonBooleanHasMore(String hasMore) {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class,
                () -> FeaturePageParser.parse("{\"features\":[],\"hasMore\":" + hasMore + "}"));
        assertTrue(e.getMessage().contains("hasMore"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"2.9", "1e10", "4294967298", "2147483648", "-1", "\"7\"", "true", "[7]", "{}"})
    @DisplayName("Verify: a nextOffset that is not a non-negative whole number in the int range fails")
    void rejectsInvalidNextOffset(String nextOffset) {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class,
                () -> FeaturePageParser.parse("{\"features\":[],\"hasMore\":true,\"nextOffset\":" + nextOffset + "}"));
        assertTrue(e.getMessage().contains("nextOffset"));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "id          | {\"id\":7}",
            "id          | {\"id\":[\"theme\"]}",
            "valueType   | {\"id\":\"theme\",\"valueType\":true}",
            "description | {\"id\":\"theme\",\"description\":{}}",
            "archived    | {\"id\":\"theme\",\"archived\":\"yes\"}",
            "archived    | {\"id\":\"theme\",\"archived\":0}"})
    @DisplayName("Verify: a feature field of the wrong JSON type fails, naming the field")
    void rejectsFeatureFieldOfWrongType(String field, String feature) {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class,
                () -> FeaturePageParser.parse("{\"features\":[" + feature + "],\"hasMore\":false}"));
        assertTrue(e.getMessage().contains("'" + field + "'"));
    }

    @Test
    @DisplayName("Verify: the largest int is accepted as nextOffset")
    void acceptsLargestNextOffset() {
        // When
        FeaturePage page = FeaturePageParser.parse("{\"features\":[],\"hasMore\":true,\"nextOffset\":2147483647}");

        // Then
        assertEquals(Integer.valueOf(Integer.MAX_VALUE), page.nextOffset);
    }
}
