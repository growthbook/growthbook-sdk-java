package growthbook.codegen.constants;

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

    public static String constantNameCollisions(String collisions) {
        return "Constant name collisions after transformation: " + collisions;
    }
}
