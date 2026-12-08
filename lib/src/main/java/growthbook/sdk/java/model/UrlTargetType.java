package growthbook.sdk.java.model;

import com.google.gson.annotations.SerializedName;

/**
 * How a {@link UrlTarget#getPattern()} is matched against the evaluation URL.
 */
public enum UrlTargetType {
    /**
     * A URL-like pattern compared part by part (host, path, explicitly targeted hash and query
     * parameters), case-insensitively, with {@code *} as a wildcard.
     */
    @SerializedName("simple")
    SIMPLE,

    /**
     * A regular expression tested against the full URL and against the URL without its origin.
     */
    @SerializedName("regex")
    REGEX
}
