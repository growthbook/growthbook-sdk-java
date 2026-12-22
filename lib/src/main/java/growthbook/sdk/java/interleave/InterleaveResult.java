package growthbook.sdk.java.interleave;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Value;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The outcome of an {@code interleave} call.
 *
 * @param <T> item type
 */
@Value
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class InterleaveResult<T> {
    /**
     * The list to show, in order. Don't re-sort or filter it: the analysis relies on the order.
     */
    List<T> result;

    /**
     * True when {@link #getResult()} was interleaved from both rankers
     */
    boolean inExperiment;

    /**
     * The key of the ranker whose list was served when it was not interleaved. Null when
     * interleaved, or when the fallback config was used.
     */
    @Nullable
    String variation;

    /**
     * Why the list was not interleaved. Null when it was.
     */
    @Nullable
    InterleaveReason reason;

    String rankingId;

    /**
     * The {@code experiment_id} and {@code ranking_id} to send with engagement events on the list,
     * next to the item's {@code item_id}. Empty when the list was not interleaved. Unmodifiable.
     */
    Map<String, String> trackingProps;

    static <T> InterleaveResult<T> interleaved(List<T> items, String experimentId, String rankingId) {
        Map<String, String> props = new LinkedHashMap<>();
        props.put("experiment_id", experimentId);
        props.put("ranking_id", rankingId);
        return new InterleaveResult<>(items, true, null, null, rankingId, Collections.unmodifiableMap(props));
    }

    static <T> InterleaveResult<T> notInterleaved(List<T> items,
                                                  @Nullable String variation,
                                                  InterleaveReason reason,
                                                  String rankingId) {
        return new InterleaveResult<>(items, false, variation, reason, rankingId, Collections.emptyMap());
    }

    /**
     * The properties to log with an engagement event on one item of the list, e.g. a click:
     * {@code item_id} plus {@link #getTrackingProps()}.
     *
     * @param itemId the item's id, as {@code getItemId} gives it
     * @return a new map
     */
    public Map<String, String> eventProperties(String itemId) {
        Map<String, String> props = new LinkedHashMap<>();
        props.put("item_id", itemId);
        props.putAll(trackingProps);
        return props;
    }
}
