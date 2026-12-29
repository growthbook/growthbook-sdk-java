package growthbook.codegen.constants;

import java.util.Collection;

/**
 * Every user-facing message of the tool in one place, so wording stays
 * consistent and can be reviewed without hunting through the pipeline.
 * Messages must never contain the API token.
 */
public final class Messages {

    private Messages() {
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

    public static String conflictingClassName(String className) {
        return "Class name " + className + " conflicts with a type used in the generated source; choose another name";
    }

    public static String constantNameCollisions(String collisions) {
        return "Constant name collisions after transformation: " + collisions;
    }
}
