package growthbook.codegen.render;

import growthbook.codegen.exception.CodegenException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConstantNameMapperTest {

    @Test
    @DisplayName("Verify: kebab-case keys become SCREAMING_SNAKE_CASE constant names")
    void convertsKebabCase() {
        // When & Then
        assertEquals("NEW_HOME", ConstantNameMapper.toConstantName("new-home"));
    }

    @Test
    @DisplayName("Verify: dot-separated keys become SCREAMING_SNAKE_CASE constant names")
    void convertsDotCase() {
        // When & Then
        assertEquals("APP_CHECKOUT_ENABLED", ConstantNameMapper.toConstantName("app.checkout.enabled"));
    }

    @Test
    @DisplayName("Verify: slash-separated keys become SCREAMING_SNAKE_CASE constant names")
    void convertsSlashCase() {
        // When & Then
        assertEquals("TEAM_FEATURE", ConstantNameMapper.toConstantName("team/feature"));
    }

    @Test
    @DisplayName("Verify: mixed-case keys are uppercased without inserting separators")
    void uppercasesMixedCase() {
        // When & Then
        assertEquals("MYFEATURE", ConstantNameMapper.toConstantName("myFeature"));
    }

    @Test
    @DisplayName("Verify: characters invalid in Java identifiers become underscores")
    void replacesInvalidCharactersWithUnderscore() {
        // When & Then
        assertEquals("WEIRD_KEY_NAME", ConstantNameMapper.toConstantName("weird!key@@name"));
    }

    @Test
    @DisplayName("Verify: runs of consecutive separators collapse into a single underscore")
    void collapsesConsecutiveSeparators() {
        // When & Then
        assertEquals("A_B", ConstantNameMapper.toConstantName("a--b"));
    }

    @Test
    @DisplayName("Verify: leading and trailing separators are stripped")
    void stripsLeadingAndTrailingSeparators() {
        // When & Then
        assertEquals("MID_DLE", ConstantNameMapper.toConstantName("-mid.dle-"));
    }

    @Test
    @DisplayName("Verify: names starting with a digit get an F_ prefix to stay valid Java identifiers")
    void prefixesNamesStartingWithDigit() {
        // When & Then
        assertEquals("F_123_FLAG", ConstantNameMapper.toConstantName("123-flag"));
    }

    @Test
    @DisplayName("Verify: a key with no usable characters fails with the offending key in the message")
    void failsOnKeyWithNoUsableCharacters() {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class,
                () -> ConstantNameMapper.toConstantName("---"));
        assertTrue(e.getMessage().contains("---"));
    }

    @Test
    @DisplayName("Verify: a key mapping to the reserved constant name ALL is rejected")
    void rejectsKeyMappingToReservedName() {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class,
                () -> ConstantNameMapper.toConstantName("all"));
        assertTrue(e.getMessage().contains("reserved"));
        assertTrue(e.getMessage().contains("all"));
    }

    @Test
    @DisplayName("Verify: distinct keys map to their own constant names, preserving input order")
    void buildsUniqueNames() {
        // When
        Map<String, String> names = ConstantNameMapper.buildConstantNames(Arrays.asList("new-home", "theme"));

        // Then
        assertEquals("NEW_HOME", names.get("new-home"));
        assertEquals("THEME", names.get("theme"));
    }

    @Test
    @DisplayName("Verify: a constant-name collision fails and lists every colliding source key")
    void failsOnCollisionListingAllCollidingSourceKeys() {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class,
                () -> ConstantNameMapper.buildConstantNames(Arrays.asList("my-feature", "my.feature", "other")));
        assertTrue(e.getMessage().contains("my-feature"));
        assertTrue(e.getMessage().contains("my.feature"));
        assertTrue(e.getMessage().contains("MY_FEATURE"));
    }

    @Test
    @DisplayName("Verify: a repeated key fails, naming the key once")
    void failsOnRepeatedKey() {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class,
                () -> ConstantNameMapper.buildConstantNames(Arrays.asList("theme", "other", "theme", "theme")));
        assertEquals("Feature keys defined more than once: [theme]", e.getMessage());
    }
}
