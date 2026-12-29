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
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.UUID;

/**
 * {@link OutputHandler} that writes the generated source to the target file,
 * creating the package directories as needed. Writes via a temp file in the
 * same directory so a failure mid-write never leaves a truncated class behind.
 *
 * <p>Keeps no state of its own. Concurrent calls for the same target are safe: the last one to
 * finish wins.
 */
public final class WriteToFile implements OutputHandler {

    private final PrintStream out;

    /**
     * @param out receives the summary line; must not be null and is not closed
     */
    public WriteToFile(PrintStream out) {
        this.out = Objects.requireNonNull(out, "out must not be null");
    }

    @Override
    public int handle(Path outputFile, RenderResult result) throws IOException {
        if (outputFile.getParent() != null) {
            Files.createDirectories(outputFile.getParent());
        }
        Path directory = outputFile.getParent() != null
                ? outputFile.getParent()
                : outputFile.toAbsolutePath().getParent();
        // Not Files.createTempFile: it makes the file readable by its owner only, and the generated
        // class would keep those permissions after the move
        Path temp = directory.resolve(outputFile.getFileName() + "." + UUID.randomUUID() + ".tmp");
        try {
            Files.write(temp, result.getSource().getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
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
