package growthbook.codegen.output;

import growthbook.codegen.constants.ExitCodes;
import growthbook.codegen.constants.Messages;
import growthbook.codegen.render.RenderResult;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * {@link OutputHandler} that writes the generated source to the target file,
 * creating the package directories as needed. Writes via a temp file in the
 * same directory so a failure mid-write never leaves a truncated class behind.
 */
public final class WriteToFile implements OutputHandler {

    private final PrintStream out;

    public WriteToFile(PrintStream out) {
        this.out = out;
    }

    @Override
    public int handle(Path outputFile, RenderResult result) throws IOException {
        if (outputFile.getParent() != null) {
            Files.createDirectories(outputFile.getParent());
        }
        Path directory = outputFile.getParent() != null
                ? outputFile.getParent()
                : outputFile.toAbsolutePath().getParent();
        Path temp = Files.createTempFile(directory, outputFile.getFileName().toString(), ".tmp");
        try {
            Files.write(temp, result.getSource().getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(temp, outputFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, outputFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
        out.println(Messages.generated(outputFile, result.getConstantCount(), result.getSkippedFeatures().size()));
        return ExitCodes.OK;
    }
}
