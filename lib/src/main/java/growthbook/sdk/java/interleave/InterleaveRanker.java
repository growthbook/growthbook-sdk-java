package growthbook.sdk.java.interleave;

import lombok.Value;

/**
 * One ranker of an interleaving experiment, with its config decoded.
 *
 * @param <C> ranker config type
 */
@Value
public class InterleaveRanker<C> {
    /**
     * The variation reported on exposures
     */
    String key;

    C config;
}
