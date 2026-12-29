package growthbook.codegen.constants;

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
