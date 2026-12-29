package growthbook.codegen.constants;

/**
 * Process exit codes. Drift ({@code --check} mismatch) is distinct from errors
 * so CI can tell "regenerate the constants" apart from "the tool failed".
 */
public final class ExitCodes {

    public static final int OK = 0;
    public static final int DRIFT = 1;
    public static final int ERROR = 2;

    private ExitCodes() {
    }
}
