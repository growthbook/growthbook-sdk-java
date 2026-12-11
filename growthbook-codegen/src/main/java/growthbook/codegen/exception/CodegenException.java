package growthbook.codegen.exception;

/**
 * Signals a user-facing error (bad arguments, API failure, name collision).
 * The message is printed to stderr without a stack trace.
 */
public class CodegenException extends RuntimeException {

    public CodegenException(String message) {
        super(message);
    }
}
