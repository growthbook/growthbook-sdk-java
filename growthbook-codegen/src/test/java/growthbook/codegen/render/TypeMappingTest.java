package growthbook.codegen.render;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TypeMappingTest {

    private static TypeMapping mappingFor(String valueType) {
        Optional<TypeMapping> mapping = TypeMapping.forValueType(valueType);
        assertTrue(mapping.isPresent(), "expected a mapping for valueType '" + valueType + "'");
        return mapping.get();
    }

    @Test
    @DisplayName("Verify: 'boolean' maps to TypedKey.ofBoolean with no extra import")
    void mapsBooleanToOfBooleanFactory() {
        // Given
        TypeMapping mapping = mappingFor("boolean");

        // Then
        assertEquals("Boolean", mapping.getJavaType());
        assertEquals("TypedKey.ofBoolean(\"new-home\")", mapping.factoryInvocation("new-home"));
        assertFalse(mapping.getRequiredImport().isPresent());
    }

    @Test
    @DisplayName("Verify: 'string' maps to TypedKey.ofString with no extra import")
    void mapsStringToOfStringFactory() {
        // Given
        TypeMapping mapping = mappingFor("string");

        // Then
        assertEquals("String", mapping.getJavaType());
        assertEquals("TypedKey.ofString(\"theme\")", mapping.factoryInvocation("theme"));
        assertFalse(mapping.getRequiredImport().isPresent());
    }

    @Test
    @DisplayName("Verify: 'number' maps to TypedKey.ofDouble with no extra import")
    void mapsNumberToOfDoubleFactory() {
        // Given
        TypeMapping mapping = mappingFor("number");

        // Then
        assertEquals("Double", mapping.getJavaType());
        assertEquals("TypedKey.ofDouble(\"max-qty\")", mapping.factoryInvocation("max-qty"));
        assertFalse(mapping.getRequiredImport().isPresent());
    }

    @Test
    @DisplayName("Verify: 'json' maps to TypedKey.of(key, JsonElement.class) and requires the Gson import")
    void mapsJsonToJsonElementFactoryWithImport() {
        // Given
        TypeMapping mapping = mappingFor("json");

        // Then
        assertEquals("JsonElement", mapping.getJavaType());
        assertEquals("TypedKey.of(\"cfg\", JsonElement.class)", mapping.factoryInvocation("cfg"));
        assertEquals(Optional.of("com.google.gson.JsonElement"), mapping.getRequiredImport());
    }

    @Test
    @DisplayName("Verify: an unknown valueType has no mapping, so the feature gets skipped")
    void hasNoMappingForUnknownValueType() {
        // When & Then
        assertFalse(TypeMapping.forValueType("uuid").isPresent());
    }

    @Test
    @DisplayName("Verify: a null valueType has no mapping instead of throwing")
    void hasNoMappingForNullValueType() {
        // When & Then
        assertFalse(TypeMapping.forValueType(null).isPresent());
    }

    @Test
    @DisplayName("Verify: valueType matching is case-insensitive and ignores surrounding whitespace")
    void matchesValueTypeCaseInsensitively() {
        // When & Then
        assertTrue(TypeMapping.forValueType("Boolean").isPresent());
        assertTrue(TypeMapping.forValueType(" json ").isPresent());
    }

    @Test
    @DisplayName("Verify: quotes and backslashes in feature keys are escaped in the generated factory call")
    void escapesQuotesAndBackslashesInFeatureKeys() {
        // When & Then
        assertEquals("TypedKey.ofString(\"a\\\"b\\\\c\")", mappingFor("string").factoryInvocation("a\"b\\c"));
    }

    @Test
    @DisplayName("Verify: newline, carriage return and tab in feature keys become escape sequences, not raw characters")
    void escapesLineBreaksAndTabsInFeatureKeys() {
        // When & Then
        assertEquals("TypedKey.ofString(\"a\\nb\\rc\\td\")", mappingFor("string").factoryInvocation("a\nb\rc\td"));
    }

    @Test
    @DisplayName("Verify: other control characters in feature keys are emitted as unicode escapes")
    void escapesOtherControlCharactersAsUnicodeEscapes() {
        // When & Then
        assertEquals("TypedKey.ofString(\"a\\u0000b\\u001bc\")", mappingFor("string").factoryInvocation("a\u0000b\u001Bc"));
    }
}
