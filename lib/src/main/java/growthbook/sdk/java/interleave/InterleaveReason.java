package growthbook.sdk.java.interleave;

/**
 * Why {@code interleave} served one ranker's list instead of interleaving.
 */
public enum InterleaveReason {
    /**
     * The call set {@code enabled} to false, or the SDK is disabled or in QA mode.
     */
    DISABLED,
    /**
     * The experiment is not in the payload, or doesn't have exactly two rankers. Check the key,
     * that the payload has loaded, and that the SDK connection supports interleaving.
     */
    NO_EXPERIMENT,
    /**
     * The experiment's targeting or coverage excludes the user, or its feature is missing or names
     * one ranker to serve.
     */
    NOT_TARGETED,
    /**
     * The user has no usable value for the experiment's hash attribute.
     */
    NO_HASH_ATTRIBUTE,
    /**
     * A ranker's config doesn't decode into the config class.
     */
    INVALID_CONFIG,
    /**
     * The second ranker failed.
     */
    RANKER_FAILED,
    /**
     * An item has no id.
     */
    NO_ITEM_ID
}
