package growthbook.sdk.java.interleave;

import lombok.Value;

import java.util.List;

/**
 * One interleaved impression. Immutable.
 */
@Value
public class InterleaveExposure {
    /**
     * Milliseconds since the Unix epoch
     */
    long timestamp;

    /**
     * The interleaving experiment's tracking key
     */
    String experimentId;

    String rankingId;

    String hashAttribute;

    String hashValue;

    /**
     * The items in the order shown. Unmodifiable.
     */
    List<InterleavedItem> items;
}
