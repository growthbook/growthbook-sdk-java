package growthbook.codegen.output;

import growthbook.codegen.constants.ExitCodes;
import growthbook.codegen.model.FeatureDefinition;
import growthbook.codegen.render.RenderResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckAgainstFileTest {

    private static final String SOURCE = "package com.example.flags;\n\npublic final class Features {\n}\n";
    private static final RenderResult RESULT =
            new RenderResult(SOURCE, 0, Collections.<FeatureDefinition>emptyList());

    @TempDir
    Path outputDir;

    private Path outputFile;
    private ByteArrayOutputStream out;
    private ByteArrayOutputStream err;
    private CheckAgainstFile check;

    @BeforeEach
    void setUp() throws IOException {
        outputFile = outputDir.resolve("Features.java");
        out = new ByteArrayOutputStream();
        err = new ByteArrayOutputStream();
        check = new CheckAgainstFile(new PrintStream(out, true, "UTF-8"), new PrintStream(err, true, "UTF-8"));
    }

    @Test
    @DisplayName("Verify: a file identical to the generated source passes with exit 0")
    void passesWhenFileMatches() throws IOException {
        // Given
        write(SOURCE);

        // When
        int exitCode = check.handle(outputFile, RESULT);

        // Then
        assertEquals(ExitCodes.OK, exitCode);
        assertTrue(text(out).contains("up to date"), text(out));
        assertEquals("", text(err));
    }

    @Test
    @DisplayName("Verify: CRLF line endings from an autocrlf checkout are not reported as drift")
    void toleratesCrlfLineEndings() throws IOException {
        // Given
        write(SOURCE.replace("\n", "\r\n"));

        // When
        int exitCode = check.handle(outputFile, RESULT);

        // Then
        assertEquals(ExitCodes.OK, exitCode);
    }

    @Test
    @DisplayName("Verify: an out-of-date file fails with the drift exit code, a unified diff, and is left unchanged")
    void reportsDriftAsUnifiedDiffWithoutModifyingTheFile() throws IOException {
        // Given
        String stale = SOURCE.replace("Features", "OldFeatures");
        write(stale);

        // When
        int exitCode = check.handle(outputFile, RESULT);

        // Then
        assertEquals(ExitCodes.DRIFT, exitCode);
        String errText = text(err);
        assertTrue(errText.contains("out of date"), errText);
        assertTrue(errText.contains("--- " + outputFile + " (current)"), errText);
        assertTrue(errText.contains("+++ generated"), errText);
        assertTrue(errText.contains("-public final class OldFeatures {"), errText);
        assertTrue(errText.contains("+public final class Features {"), errText);
        assertEquals(stale, new String(Files.readAllBytes(outputFile), StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("Verify: a missing file fails with the drift exit code and is not created")
    void reportsMissingFileAsDriftWithoutCreatingIt() throws IOException {
        // When
        int exitCode = check.handle(outputFile, RESULT);

        // Then
        assertEquals(ExitCodes.DRIFT, exitCode);
        assertTrue(text(err).contains("does not exist"), text(err));
        assertFalse(Files.exists(outputFile));
    }

    @Test
    @DisplayName("Verify: a target that exists but cannot be read is an error, not drift")
    void failsWhenTargetCannotBeRead() throws IOException {
        // Given: a directory in place of the target file
        Files.createDirectory(outputFile);

        // When & Then
        assertThrows(IOException.class, () -> check.handle(outputFile, RESULT));
    }

    @Test
    @DisplayName("Verify: null streams are rejected on construction")
    void rejectsNullStreams() {
        // Given
        PrintStream stream = new PrintStream(new ByteArrayOutputStream());

        // When & Then
        assertThrows(NullPointerException.class, () -> new CheckAgainstFile(null, stream));
        assertThrows(NullPointerException.class, () -> new CheckAgainstFile(stream, null));
    }

    private void write(String content) throws IOException {
        Files.write(outputFile, content.getBytes(StandardCharsets.UTF_8));
    }

    private static String text(ByteArrayOutputStream bytes) {
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }
}
