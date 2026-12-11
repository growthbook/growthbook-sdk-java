package growthbook.codegen.output;

import growthbook.codegen.constants.ExitCodes;
import growthbook.codegen.render.RenderResult;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Consumes the rendered source: either writes it to disk or verifies it
 * against the file already there ({@code --check}).
 */
public interface OutputHandler {

    /**
     * @param outputFile target file the generated class belongs to
     * @param result     rendered source plus generation statistics
     * @return the process exit code, see {@link ExitCodes}
     */
    int handle(Path outputFile, RenderResult result) throws IOException;
}
