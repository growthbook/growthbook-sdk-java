package growthbook.codegen.output;

import growthbook.codegen.constants.ExitCodes;
import growthbook.codegen.constants.Messages;
import growthbook.codegen.render.RenderResult;
import growthbook.codegen.util.UnifiedDiff;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * {@link OutputHandler} for {@code --check}: verifies the file on disk matches
 * the freshly generated source and reports drift as a unified diff on stderr.
 * Never writes anything. The comparison is CRLF-tolerant so autocrlf checkouts
 * do not report false drift.
 *
 * <p>Keeps no state of its own; when shared between threads, their reports may interleave.
 */
public final class CheckAgainstFile implements OutputHandler {

    private static final String NO_FINAL_NEWLINE = "\n\\ No newline at end of file";

    private final PrintStream out;
    private final PrintStream err;

    /**
     * @param out receives the confirmation that the file is up to date; must not be null
     * @param err receives the drift report; must not be null
     */
    public CheckAgainstFile(PrintStream out, PrintStream err) {
        this.out = Objects.requireNonNull(out, "out must not be null");
        this.err = Objects.requireNonNull(err, "err must not be null");
    }

    @Override
    public int handle(Path outputFile, RenderResult result) throws IOException {
        byte[] content;
        try {
            content = Files.readAllBytes(outputFile);
        } catch (NoSuchFileException e) {
            err.println(Messages.checkFailedFileMissing(outputFile));
            return ExitCodes.DRIFT;
        }
        String current = new String(content, StandardCharsets.UTF_8).replace("\r\n", "\n");
        if (current.equals(result.getSource())) {
            out.println(Messages.upToDate(outputFile));
            return ExitCodes.OK;
        }
        err.println(Messages.checkFailedOutOfDate(outputFile));
        for (String line : UnifiedDiff.generate(Messages.diffCurrentLabel(outputFile), Messages.diffGeneratedLabel(),
                splitLines(current), splitLines(result.getSource()))) {
            err.println(line);
        }
        return ExitCodes.DRIFT;
    }

    /**
     * Splits into lines the way diff tools count them: a final newline ends the last line and does not
     * start another one. When it is missing, the last line carries the marker that {@code diff} and
     * {@code git} print below it, so it also differs from the same line with a newline.
     */
    private static List<String> splitLines(String content) {
        if (content.isEmpty()) {
            return Collections.emptyList();
        }
        String[] lines = content.split("\n", -1);
        int last = lines.length - 1;
        if (lines[last].isEmpty()) {
            return Arrays.asList(lines).subList(0, last);
        }
        lines[last] += NO_FINAL_NEWLINE;
        return Arrays.asList(lines);
    }
}
