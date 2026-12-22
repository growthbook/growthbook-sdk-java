package growthbook.sdk.java.interleave;

import lombok.Value;

/**
 * One item of an interleaved list, as reported on an {@link InterleaveExposure}.
 */
@Value
public class InterleavedItem {
    String itemId;

    /**
     * The key of the ranker that drafted the item. Arbitrary for a tie, since both rankers picked it.
     */
    String variation;

    /**
     * The item's 0-based index in the list
     */
    int position;

    /**
     * False for ties, for items left after one ranker ran out and for {@code maxItems} fills. The
     * analysis only counts competitive items.
     */
    boolean competitive;
}
