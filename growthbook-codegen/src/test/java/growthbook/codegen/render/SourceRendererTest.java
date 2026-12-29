package growthbook.codegen.render;

import growthbook.codegen.exception.CodegenException;
import growthbook.codegen.TestResources;
import growthbook.codegen.model.FeatureDefinition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceRendererTest {

    private final SourceRenderer renderer = new SourceRenderer();

    private RenderResult render(FeatureDefinition... features) {
        return renderer.render("com.example", "Features", Arrays.asList(features));
    }

    @Test
    @DisplayName("Verify: a mixed feature set renders exactly the golden file")
    void rendersGoldenFile() throws IOException {
        // Given
        List<FeatureDefinition> features = Arrays.asList(
                new FeatureDefinition("theme", "string", false, "Active color theme."),
                new FeatureDefinition("max-qty", "number", false),
                new FeatureDefinition("cfg", "json", false),
                new FeatureDefinition("new-home", "boolean", false),
                new FeatureDefinition("old-banner", "string", true),
                new FeatureDefinition("weird", "uuid", false));

        // When
        RenderResult result = renderer.render("com.example.flags", "Features", features);

        // Then
        assertEquals(TestResources.read("/expected/Features.java"), result.getSource());
        assertEquals(5, result.getConstantCount());
        assertEquals(Collections.singletonList(new FeatureDefinition("weird", "uuid", false)),
                result.getSkippedFeatures());
    }

    @Test
    @DisplayName("Verify: constants are sorted alphabetically by feature key for deterministic output")
    void sortsConstantsAlphabeticallyByFeatureKey() {
        // When
        String source = render(
                new FeatureDefinition("zeta", "string", false),
                new FeatureDefinition("alpha", "string", false),
                new FeatureDefinition("midway", "string", false)).getSource();

        // Then
        assertTrue(source.indexOf("ALPHA") < source.indexOf("MIDWAY"));
        assertTrue(source.indexOf("MIDWAY") < source.indexOf("ZETA"));
    }

    @Test
    @DisplayName("Verify: archived features are annotated @Deprecated instead of being dropped")
    void annotatesArchivedFeaturesAsDeprecated() {
        // When
        String source = render(new FeatureDefinition("old-banner", "string", true)).getSource();

        // Then
        assertTrue(source.contains("    @Deprecated\n    public static final TypedKey<String> OLD_BANNER"));
    }

    @Test
    @DisplayName("Verify: the JsonElement import is omitted when no json feature is present")
    void omitsJsonElementImportWithoutJsonFeatures() {
        // When
        String source = render(new FeatureDefinition("theme", "string", false)).getSource();

        // Then
        assertFalse(source.contains("import com.google.gson.JsonElement;"));
    }

    @Test
    @DisplayName("Verify: features with unsupported valueTypes are reported as skipped, not rendered")
    void reportsSkippedFeaturesInsteadOfRenderingThem() {
        // When
        RenderResult result = render(
                new FeatureDefinition("theme", "string", false),
                new FeatureDefinition("weird", "uuid", false));

        // Then
        assertFalse(result.getSource().contains("weird"));
        assertEquals(1, result.getSkippedFeatures().size());
        assertEquals("weird", result.getSkippedFeatures().get(0).getKey());
    }

    @Test
    @DisplayName("Verify: the configured package and class name appear in the generated source")
    void usesGivenPackageAndClassName() {
        // When
        String source = renderer.render("org.acme.flags", "MyFlags", Collections.emptyList()).getSource();

        // Then
        assertTrue(source.contains("package org.acme.flags;"));
        assertTrue(source.contains("public final class MyFlags {"));
        assertTrue(source.contains("private MyFlags() {}"));
    }

    @Test
    @DisplayName("Verify: the generated source carries no timestamp, so regeneration stays diff-clean")
    void containsNoTimestamp() {
        // When
        String source = render(new FeatureDefinition("theme", "string", false)).getSource();

        // Then
        assertFalse(source.matches("(?s).*\\d{4}-\\d{2}-\\d{2}.*"));
    }

    @Test
    @DisplayName("Verify: feature descriptions become Javadoc with HTML and comment terminators sanitized")
    void rendersSanitizedDescriptionAsJavadoc() {
        // When
        String source = render(new FeatureDefinition("theme", "string", false,
                "Uses  <b>bold</b> & a */ marker\nacross lines")).getSource();

        // Then
        assertTrue(source.contains(
                "    /** Uses &lt;b&gt;bold&lt;/b&gt; &amp; a *&#47; marker across lines */\n"
                        + "    public static final TypedKey<String> THEME"));
    }

    @Test
    @DisplayName("Verify: backslashes in descriptions are neutralized so javac never sees a broken unicode escape")
    void escapesBackslashesInDescriptions() {
        // When
        String source = render(new FeatureDefinition("theme", "string", false,
                "Config stored in C:\\users\\shared")).getSource();

        // Then
        assertTrue(source.contains("/** Config stored in C:&#92;users&#92;shared */"));
        assertFalse(source.contains("C:\\users"), "a raw backslash before 'u' is an illegal unicode escape for javac");
    }

    @Test
    @DisplayName("Verify: @ in descriptions is escaped so it cannot start a Javadoc block or inline tag")
    void escapesJavadocTagsInDescriptions() {
        // When
        String source = render(new FeatureDefinition("theme", "string", false, "@owner see {@link")).getSource();

        // Then
        assertTrue(source.contains("/** &#64;owner see {&#64;link */"));
    }

    @Test
    @DisplayName("Verify: a null package name, class name or feature list is rejected")
    void rejectsNullArguments() {
        // When & Then
        assertThrows(NullPointerException.class,
                () -> renderer.render(null, "Features", Collections.emptyList()));
        assertThrows(NullPointerException.class,
                () -> renderer.render("com.example", null, Collections.emptyList()));
        assertThrows(NullPointerException.class,
                () -> renderer.render("com.example", "Features", null));
    }

    @Test
    @DisplayName("Verify: a whitespace-only description renders no Javadoc at all")
    void rendersNoJavadocForBlankDescription() {
        // When
        String source = render(new FeatureDefinition("theme", "string", false, "   \n  ")).getSource();

        // Then
        assertTrue(source.contains("\n\n    public static final TypedKey<String> THEME"),
                "blank description must not produce an empty Javadoc above the constant");
    }

    @Test
    @DisplayName("Verify: an archived feature with a description gets both the description and @deprecated Javadoc")
    void combinesDescriptionWithDeprecationJavadocForArchivedFeatures() {
        // When
        String source = render(new FeatureDefinition("old-banner", "string", true, "Old banner.")).getSource();

        // Then
        assertTrue(source.contains("     * Old banner.\n"));
        assertTrue(source.contains("     * @deprecated archived in GrowthBook.\n"));
        assertTrue(source.contains("    @Deprecated\n    public static final TypedKey<String> OLD_BANNER"));
    }

    @Test
    @DisplayName("Verify: the ALL list enumerates every generated constant with the required imports")
    void listsEveryConstantInAll() {
        // When
        String source = render(
                new FeatureDefinition("beta", "string", false),
                new FeatureDefinition("alpha", "boolean", false)).getSource();

        // Then
        assertTrue(source.contains("public static final List<TypedKey<?>> ALL = Collections.unmodifiableList(Arrays.<TypedKey<?>>asList(\n"
                + "            ALPHA,\n"
                + "            BETA));"));
        assertTrue(source.contains("import java.util.Arrays;"));
        assertTrue(source.contains("import java.util.Collections;"));
        assertTrue(source.contains("import java.util.List;"));
    }

    @Test
    @DisplayName("Verify: with no renderable features the ALL list is empty and Arrays is not imported")
    void rendersEmptyAllListWithoutConstants() {
        // When
        String source = renderer.render("com.example", "Features", Collections.emptyList()).getSource();

        // Then
        assertTrue(source.contains("public static final List<TypedKey<?>> ALL = Collections.emptyList();"));
        assertFalse(source.contains("import java.util.Arrays;"));
    }

    @Test
    @DisplayName("Verify: more features than one class can hold fail instead of producing source that cannot compile")
    void rejectsMoreFeaturesThanOneClassCanHold() {
        // Given
        List<FeatureDefinition> features = new ArrayList<>();
        for (int i = 0; i <= 5_000; i++) {
            features.add(new FeatureDefinition("feature-" + i, "string", false));
        }

        // When & Then
        CodegenException e = assertThrows(CodegenException.class,
                () -> renderer.render("com.example", "Features", features));
        assertTrue(e.getMessage().contains("5001"));
        assertTrue(e.getMessage().contains("5000"));
    }

    @Test
    @DisplayName("Verify: a feature key mapping to the reserved constant name ALL fails generation")
    void rejectsFeatureKeyMappingToReservedAllConstant() {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class,
                () -> render(new FeatureDefinition("all", "string", false)));
        assertTrue(e.getMessage().contains("reserved"));
        assertTrue(e.getMessage().contains("all"));
    }

    @Test
    @DisplayName("Verify: two keys mapping to the same constant name fail, naming both keys")
    void failsOnConstantNameCollision() {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class, () -> render(
                new FeatureDefinition("my-feature", "string", false),
                new FeatureDefinition("my.feature", "boolean", false)));
        assertTrue(e.getMessage().contains("my-feature"));
        assertTrue(e.getMessage().contains("my.feature"));
    }

    @Test
    @DisplayName("Verify: the same feature key given twice fails generation instead of producing a duplicate field")
    void failsOnRepeatedFeatureKey() {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class, () -> render(
                new FeatureDefinition("theme", "string", false),
                new FeatureDefinition("theme", "boolean", false)));
        assertTrue(e.getMessage().contains("theme"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"TypedKey", "List", "ArrayList", "Collections", "Arrays", "JsonElement",
            "String", "Boolean", "Double", "Deprecated"})
    @DisplayName("Verify: a class name that clashes with a type used in the generated source is rejected, whatever the features")
    void rejectsClassNameClashingWithUsedType(String className) {
        // When & Then
        CodegenException e = assertThrows(CodegenException.class,
                () -> renderer.render("com.example", className, Collections.emptyList()));
        assertTrue(e.getMessage().contains(className));
    }
}
