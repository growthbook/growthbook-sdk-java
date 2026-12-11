package growthbook.codegen;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Reads golden files from the test classpath. Line endings are normalized to
 * LF so comparisons with generated output do not depend on how git checked
 * the resource out (Windows autocrlf produces CRLF working trees).
 */
public final class TestResources {

    private TestResources() {
    }

    public static String read(String name) throws IOException {
        try (InputStream in = TestResources.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IOException("Missing test resource: " + name);
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }
}
