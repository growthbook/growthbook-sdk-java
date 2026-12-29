package growthbook.codegen.output;

import growthbook.codegen.constants.ExitCodes;
import growthbook.codegen.model.FeatureDefinition;
import growthbook.codegen.render.RenderResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.Collections;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class WriteToFileTest {

    private static final String SOURCE = "package com.example.flags;\n\npublic final class Features {\n}\n";

    @TempDir
    Path outputDir;

    @Test
    @DisplayName("Verify: the source is written into newly created package directories and the counts are reported")
    void writesIntoNewPackageDirectoriesAndReportsCounts() throws IOException {
        // Given
        Path outputFile = outputDir.resolve("com/example/flags/Features.java");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        RenderResult result = new RenderResult(SOURCE, 4,
                Collections.singletonList(new FeatureDefinition("weird", "uuid", false)));

        // When
        int exitCode = new WriteToFile(printStream(out)).handle(outputFile, result);

        // Then
        assertEquals(ExitCodes.OK, exitCode);
        assertEquals(SOURCE, read(outputFile));
        assertTrue(text(out).contains("4 constants, 1 features skipped"), text(out));
    }

    @Test
    @DisplayName("Verify: an existing file is replaced and no temporary file is left behind")
    void replacesExistingFileWithoutLeavingTempFiles() throws IOException {
        // Given
        Path outputFile = outputDir.resolve("Features.java");
        Files.write(outputFile, "stale content".getBytes(StandardCharsets.UTF_8));

        // When
        int exitCode = new WriteToFile(printStream(new ByteArrayOutputStream()))
                .handle(outputFile, new RenderResult(SOURCE, 0, Collections.<FeatureDefinition>emptyList()));

        // Then
        assertEquals(ExitCodes.OK, exitCode);
        assertEquals(SOURCE, read(outputFile));
        try (Stream<Path> files = Files.list(outputDir)) {
            assertEquals(1, files.count(), "only the generated file may remain in the directory");
        }
    }

    @Test
    @DisplayName("Verify: the generated file gets the same default permissions as any other new file")
    void writesFileWithDefaultPermissions() throws IOException {
        // Given
        assumeTrue(Files.getFileStore(outputDir).supportsFileAttributeView(PosixFileAttributeView.class));
        Path ordinaryFile = Files.write(outputDir.resolve("Ordinary.java"), new byte[0]);
        Path outputFile = outputDir.resolve("Features.java");

        // When
        new WriteToFile(printStream(new ByteArrayOutputStream()))
                .handle(outputFile, new RenderResult(SOURCE, 0, Collections.<FeatureDefinition>emptyList()));

        // Then
        assertEquals(Files.getPosixFilePermissions(ordinaryFile), Files.getPosixFilePermissions(outputFile));
    }

    @Test
    @DisplayName("Verify: when the target cannot be replaced, it stays intact and no temporary file is left behind")
    void leavesTargetIntactWhenItCannotBeReplaced() throws IOException {
        // Given: a non-empty directory in place of the target file
        Path outputFile = Files.createDirectory(outputDir.resolve("Features.java"));
        Path existing = Files.write(outputFile.resolve("kept.txt"), "kept".getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        // When & Then
        assertThrows(IOException.class, () -> new WriteToFile(printStream(out))
                .handle(outputFile, new RenderResult(SOURCE, 0, Collections.<FeatureDefinition>emptyList())));
        assertEquals("kept", read(existing));
        assertEquals("", text(out), "nothing may be reported as generated");
        try (Stream<Path> files = Files.list(outputDir)) {
            assertEquals(1, files.count(), "the temporary file must be removed");
        }
    }

    @Test
    @DisplayName("Verify: a null output stream is rejected on construction")
    void rejectsNullStream() {
        // When & Then
        assertThrows(NullPointerException.class, () -> new WriteToFile(null));
    }

    private static PrintStream printStream(ByteArrayOutputStream bytes) throws IOException {
        return new PrintStream(bytes, true, "UTF-8");
    }

    private static String text(ByteArrayOutputStream bytes) {
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }
}
