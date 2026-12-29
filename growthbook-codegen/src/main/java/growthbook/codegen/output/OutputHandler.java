package growthbook.codegen.output;

import growthbook.codegen.constants.ExitCodes;
import growthbook.codegen.render.RenderResult;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Consumes the rendered source: either writes it to disk or verifies it
 * against the file already there ({@code --check}). The generator calls it from a single thread; an
 * implementation states itself whether it can be shared.
 */
public interface OutputHandler {

    /**
     * @param outputFile target file the generated class belongs to; must not be null
     * @param result     rendered source plus generation statistics; must not be null
     * @return the process exit code, see {@link ExitCodes}
     * @throws IOException when the target cannot be read or written; never used to report drift
     */
    int handle(Path outputFile, RenderResult result) throws IOException;
}
