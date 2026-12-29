package growthbook.codegen.constants;

/**
 * Environment variables read by the CLI. The API token is only ever passed
 * this way — never as a CLI argument, so it cannot leak into shell history.
 */
public final class EnvVars {

    /** Secret GrowthBook API token, sent as a Bearer token. */
    public static final String API_KEY = "GROWTHBOOK_API_KEY";

    private EnvVars() {
    }
}
