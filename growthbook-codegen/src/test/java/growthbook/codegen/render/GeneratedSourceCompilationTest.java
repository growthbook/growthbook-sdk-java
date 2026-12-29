package growthbook.codegen.render;

import growthbook.codegen.model.FeatureDefinition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import java.io.StringWriter;
import java.net.URI;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Compiles rendered classes against the SDK, so a change in {@code TypedKey} or in the emitted
 * imports, factory calls or types that breaks the generated code fails here. The SDK is only on the
 * compiler's classpath, passed by the build in the {@code generatedSourceClasspath} system property;
 * the tests themselves cannot use it.
 */
class GeneratedSourceCompilationTest {

    @TempDir
    Path classesDir;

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

    private void assertCompiles(String className, List<FeatureDefinition> features) {
        String source = new SourceRenderer().render("com.example.flags", className, features).getSource();
        String classpath = System.getProperty("generatedSourceClasspath");
        assertNotNull(classpath, "run through Gradle: the build passes the SDK classpath to this test");
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "a JDK is required, not a JRE");

        StringWriter output = new StringWriter();
        boolean compiled = compiler.getTask(output, null, null,
                Arrays.asList("-proc:none", "-d", classesDir.toString(), "-classpath", classpath), null,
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
