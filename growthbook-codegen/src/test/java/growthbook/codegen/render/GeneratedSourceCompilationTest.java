package growthbook.codegen.render;

import growthbook.codegen.model.FeatureDefinition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.tools.DocumentationTool;
import javax.tools.JavaCompiler;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.StringWriter;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Compiles rendered classes, and builds their Javadoc, against the SDK, so a change in {@code TypedKey} or in the emitted
 * imports, factory calls or types that breaks the generated code fails here. The SDK is only on the
 * compiler's classpath, passed by the build in the {@code generatedSourceClasspath} system property;
 * the tests themselves cannot use it.
 */
class GeneratedSourceCompilationTest {

    @TempDir
    Path outputDir;

    @Test
    @DisplayName("Verify: a class with every supported valueType, archived features and descriptions compiles")
    void compilesEverySupportedFeatureShape() {
        assertCompiles("Features", Arrays.asList(
                new FeatureDefinition("new-home", "boolean", false),
                new FeatureDefinition("theme", "string", false, "Active color theme."),
                new FeatureDefinition("max-qty", "number", false),
                new FeatureDefinition("cfg", "json", false),
                new FeatureDefinition("old-banner", "string", true),
                new FeatureDefinition("old-cfg", "json", true, "Old config.")));
    }

    @Test
    @DisplayName("Verify: a class without any feature compiles")
    void compilesWithoutFeatures() {
        assertCompiles("Features", Collections.<FeatureDefinition>emptyList());
    }

    @Test
    @DisplayName("Verify: a class compiles when keys and descriptions contain characters that are special in Java source")
    void compilesWithSpecialCharactersInKeysAndDescriptions() {
        assertCompiles("Features", Arrays.asList(
                new FeatureDefinition("quote\"key", "string", false, "Ends */ early, <b>bold</b> & \"quoted\""),
                new FeatureDefinition("path\\users", "string", false, "Stored in C:\\users\\shared"),
                new FeatureDefinition("line\nbreak\ttab\u0001ctrl", "string", false, "Two\nlines")));
    }

    @ParameterizedTest(name = "{0} features")
    @ValueSource(ints = {1_000, 1_001, 5_000})
    @DisplayName("Verify: a large class compiles, and ALL holds every constant once it is loaded")
    void compilesAndLoadsLargeFeatureSets(int count) throws Exception {
        // Given: json constants need the most bytecode each, so they reach the method size limit first
        List<FeatureDefinition> features = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            features.add(new FeatureDefinition("feature-" + i, "json", false));
        }

        // When
        assertCompiles("Features", features);

        // Then
        try (URLClassLoader loader = new URLClassLoader(classpathUrls(), null)) {
            List<?> all = (List<?>) loader.loadClass("com.example.flags.Features").getField("ALL").get(null);
            assertEquals(count, all.size());
            assertEquals(count, new HashSet<>(all).size());
            assertFalse(all.contains(null));
        }
    }

    @Test
    @DisplayName("Verify: Javadoc builds when descriptions contain text that looks like Javadoc tags or HTML")
    void buildsJavadocWithTagLikeDescriptions() throws ClassNotFoundException {
        // Given
        String source = render("Features", Arrays.asList(
                new FeatureDefinition("block-tag", "string", false, "@owner checkout"),
                new FeatureDefinition("inline-tag", "json", false, "Unfinished {@link"),
                new FeatureDefinition("html", "number", false, "a < b && <unknown> */"),
                new FeatureDefinition("archived", "boolean", true, "@deprecated")));
        DocumentationTool javadoc = ToolProvider.getSystemDocumentationTool();
        assertNotNull(javadoc, "a JDK is required, not a JRE");
        StringWriter output = new StringWriter();

        // When
        boolean built = javadoc.getTask(output, null, null, standardDoclet(javadoc),
                Arrays.asList("-quiet", "-d", outputDir.toString(), "-classpath", sdkClasspath()),
                Collections.singletonList(new SourceFile("com/example/flags/Features.java", source)))
                .call();

        // Then
        assertTrue(built, () -> output + "\n" + source);
    }

    /**
     * The JDK 8 tool looks its default doclet up on the application classpath, where {@code tools.jar}
     * is missing, so there the doclet is taken from the tool's own class loader.
     *
     * @return the doclet to run, or null to use the tool's default
     */
    private static Class<?> standardDoclet(DocumentationTool javadoc) throws ClassNotFoundException {
        if (!"1.8".equals(System.getProperty("java.specification.version"))) {
            return null;
        }
        return Class.forName("com.sun.tools.doclets.standard.Standard", true, javadoc.getClass().getClassLoader());
    }

    private URL[] classpathUrls() throws MalformedURLException {
        List<URL> urls = new ArrayList<>();
        urls.add(outputDir.toUri().toURL());
        for (String entry : sdkClasspath().split(File.pathSeparator)) {
            urls.add(new File(entry).toURI().toURL());
        }
        return urls.toArray(new URL[0]);
    }

    private static String render(String className, List<FeatureDefinition> features) {
        return new SourceRenderer().render("com.example.flags", className, features).getSource();
    }

    private static String sdkClasspath() {
        String classpath = System.getProperty("generatedSourceClasspath");
        assertNotNull(classpath, "run through Gradle: the build passes the SDK classpath to this test");
        return classpath;
    }

    private void assertCompiles(String className, List<FeatureDefinition> features) {
        String source = render(className, features);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "a JDK is required, not a JRE");

        StringWriter output = new StringWriter();
        boolean compiled = compiler.getTask(output, null, null,
                Arrays.asList("-proc:none", "-d", outputDir.toString(), "-classpath", sdkClasspath()), null,
                Collections.singletonList(new SourceFile("com/example/flags/" + className + ".java", source)))
                .call();

        assertTrue(compiled, () -> output + "\n" + source);
    }

    private static final class SourceFile extends SimpleJavaFileObject {
        private final String source;

        SourceFile(String path, String source) {
            super(URI.create("string:///" + path), Kind.SOURCE);
            this.source = source;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return source;
        }
    }
}
