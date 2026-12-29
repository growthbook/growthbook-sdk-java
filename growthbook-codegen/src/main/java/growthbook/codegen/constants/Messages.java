package growthbook.codegen.constants;

import growthbook.codegen.CliOptions;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;

/**
 * Every user-facing message of the tool in one place, so wording stays
 * consistent and can be reviewed without hunting through the pipeline.
 * Messages must never contain the API token.
 */
public final class Messages {

    private Messages() {
    }

    public static String error(String reason) {
        return "Error: " + reason;
    }

    public static String usage() {
        return "Usage: growthbook-codegen " + CliOptions.OPTION_PACKAGE + " <name> "
                + CliOptions.OPTION_OUTPUT + " <src-dir> [options]\n"
                + "\n"
                + "Options:\n"
                + "  " + CliOptions.OPTION_API_HOST + " <url>     GrowthBook API host (default: " + CliOptions.DEFAULT_API_HOST + ")\n"
                + "  " + CliOptions.OPTION_PROJECT + " <id>       Restrict to a GrowthBook project\n"
                + "  " + CliOptions.OPTION_PACKAGE + " <name>     Package of the generated class (required)\n"
                + "  " + CliOptions.OPTION_CLASS_NAME + " <name>  Name of the generated class (default: " + CliOptions.DEFAULT_CLASS_NAME + ")\n"
                + "  " + CliOptions.OPTION_OUTPUT + " <dir>       Source directory to write into, e.g. src/main/java (required)\n"
                + "  " + CliOptions.OPTION_CHECK + "              Compare the generated content with the existing file instead of\n"
                + "                       writing; exits with code 1 and prints a diff if they differ\n"
                + "  " + CliOptions.OPTION_FAIL_ON_SKIPPED + "    Exit with an error when any feature is skipped due to an\n"
                + "                       unsupported valueType\n"
                + "  " + CliOptions.OPTION_HELP + "               Print this help and exit\n"
                + "  " + CliOptions.OPTION_VERSION + "            Print the version and exit\n"
                + "\n"
                + "Option values may be given as '--option value' or '--option=value'.\n"
                + "The API token is read from the " + EnvVars.API_KEY + " environment variable.";
    }

    public static String version(String version) {
        return "growthbook-codegen " + version;
    }

    public static String insecureApiHost(String apiHost) {
        return "Warning: " + apiHost + " uses plain HTTP; the API token would be sent unencrypted. Use HTTPS.";
    }

    public static String envVarNotSet(String envVar) {
        return "the " + envVar + " environment variable is not set.";
    }

    public static String unknownArgument(String argument) {
        return "Unknown argument: " + argument;
    }

    public static String missingValueForArgument(String argument) {
        return "Missing value for " + argument;
    }

    public static String requiredOptionMissing(String option) {
        return option + " is required";
    }

    public static String invalidPackageName(String packageName) {
        return "Invalid package name: " + packageName;
    }

    public static String invalidClassName(String className) {
        return "Invalid class name: " + className;
    }

    public static String invalidOutputDirectory(String output) {
        return "Invalid output directory: " + output;
    }

    public static String fileAccessFailed(Path file, IOException cause) {
        return "Cannot read or write " + file + ": " + cause;
    }

    public static String invalidApiHost(String apiHost) {
        return "Invalid API host URL: " + apiHost;
    }

    public static String invalidApiKey() {
        return "The value of " + EnvVars.API_KEY + " contains characters that cannot be sent in an HTTP header.";
    }

    public static String authenticationFailed(int httpCode) {
        return "Authentication failed (HTTP " + httpCode
                + "). Check that " + EnvVars.API_KEY + " is valid and has read access to features.";
    }

    public static String apiRequestFailed(int httpCode, String path) {
        return "GrowthBook API request failed with HTTP " + httpCode + " for " + path;
    }

    public static String unexpectedRedirect(int httpCode) {
        return "GrowthBook API responded with a redirect (HTTP " + httpCode
                + "). Redirects are not followed to protect the API token - check --api-host.";
    }

    public static String interruptedWhileRetrying() {
        return "Interrupted while waiting to retry a GrowthBook API request";
    }

    public static String emptyApiResponse(String path) {
        return "GrowthBook API returned an empty response for " + path;
    }

    public static String apiUnreachable(String apiHost, String reason) {
        return "Failed to reach GrowthBook API at " + apiHost + ": " + reason;
    }

    public static String apiResponseNotParsable(String reason) {
        return "Failed to parse GrowthBook API response: " + reason;
    }

    public static String unexpectedFieldType(String field, String expected) {
        return "Unexpected GrowthBook API response: '" + field + "' must be " + expected;
    }

    public static String missingFeaturesArray() {
        return "Unexpected GrowthBook API response: missing 'features' array";
    }

    public static String paginationStuck(int offset) {
        return "GrowthBook API pagination did not advance past offset " + offset;
    }

    // --- rendering ---

    public static String skippingUnsupportedFeature(String featureKey, String valueType) {
        return "Warning: skipping feature '" + featureKey + "' with unsupported valueType '" + valueType + "'";
    }

    public static String skippedFeaturesNotAllowed(int skippedCount) {
        return skippedCount + " feature(s) were skipped and " + CliOptions.OPTION_FAIL_ON_SKIPPED + " is set";
    }

    public static String reservedConstantName(String featureKey) {
        return "Feature key '" + featureKey + "' maps to the reserved constant name ALL";
    }

    public static String emptyConstantName(String featureKey) {
        return "Feature key '" + featureKey + "' produces an empty constant name";
    }

    public static String repeatedFeatureKeys(Collection<String> featureKeys) {
        return "Feature keys defined more than once: " + featureKeys;
    }

    public static String tooManyFeatures(int count, int maximum) {
        return "Cannot generate " + count + " constants: a Java class can hold at most " + maximum
                + " of them. Generate a class per project instead.";
    }

    public static String conflictingClassName(String className) {
        return "Class name " + className + " conflicts with a type used in the generated source; choose another name";
    }

    public static String constantNameCollisions(String collisions) {
        return "Constant name collisions after transformation: " + collisions;
    }

    public static String generated(Path outputFile, int constantCount, int skippedCount) {
        return "Generated " + outputFile + ": " + constantCount + " constants, " + skippedCount + " features skipped.";
    }

    public static String upToDate(Path outputFile) {
        return outputFile + " is up to date.";
    }

    public static String checkFailedFileMissing(Path outputFile) {
        return "Check failed: " + outputFile + " does not exist."
                + " Run growthbook-codegen without --check to generate it.";
    }

    public static String checkFailedOutOfDate(Path outputFile) {
        return "Check failed: " + outputFile + " is out of date."
                + " Re-run growthbook-codegen to regenerate it.";
    }

    public static String diffCurrentLabel(Path outputFile) {
        return outputFile + " (current)";
    }

    public static String diffGeneratedLabel() {
        return "generated";
    }
}
