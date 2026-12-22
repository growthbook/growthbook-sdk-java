package growthbook.sdk.java.interleave;

import lombok.Builder;
import lombok.Getter;

import javax.annotation.Nullable;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Function;

/**
 * Configures one {@code interleave} call. {@code key}, {@code configClass}, {@code getList} and
 * {@code fallbackConfig} are required.
 *
 * @param <T> item type
 * @param <C> ranker config type
 */
@Getter
public final class InterleaveOptions<T, C> {
    /**
     * The interleaving experiment's key
     */
    private final String key;

    /**
     * The class each ranker's JSON config is decoded into, with Gson
     */
    private final Class<C> configClass;

    /**
     * Returns the ranked list for a ranker's config. Must not return null. Called once per ranker,
     * and at the same time for both when an {@code executor} is set.
     */
    private final Function<C, List<T>> getList;

    /**
     * The config {@code getList} gets when no ranker's config can be used, e.g. before the
     * experiment starts or after it stops
     */
    private final C fallbackConfig;

    /**
     * Identifies one query or impression. It seeds the draft, so reusing it, e.g. across pages,
     * replays the same order. Defaults to a random UUID.
     */
    @Nullable
    private final String rankingId;

    /**
     * False skips interleaving for this call, e.g. for a sort order the user picked, and serves
     * the first ranker's list. Defaults to true.
     */
    private final boolean enabled;

    /**
     * Returns an item's id. Can be left out when the items are strings or integers, which are
     * their own ids. An item with a null or empty id stops the list from being interleaved.
     */
    @Nullable
    private final Function<T, String> getItemId;

    /**
     * Caps the returned list, interleaved or not. Null means no cap.
     */
    @Nullable
    private final Integer maxItems;

    /**
     * Runs the second ranker while the calling thread runs the first, so whatever {@code getList}
     * shares between the two calls must be safe for concurrent use. When null, the calling thread
     * runs one after the other, so thread-bound state such as a transaction, a security context or
     * the MDC is there for both.
     *
     * <p>With sticky bucketing, don't evaluate experiments through the same {@code GrowthBook} inside
     * {@code getList}: two evaluations at once can overwrite each other's stored assignment. Evaluate
     * them before the call, or use {@code GrowthBookClient}.
     */
    @Nullable
    private final Executor executor;

    /**
     * @throws IllegalArgumentException when a required option is missing, or {@code maxItems} is not positive
     */
    @Builder
    private InterleaveOptions(String key,
                              Class<C> configClass,
                              Function<C, List<T>> getList,
                              C fallbackConfig,
                              @Nullable String rankingId,
                              @Nullable Boolean enabled,
                              @Nullable Function<T, String> getItemId,
                              @Nullable Integer maxItems,
                              @Nullable Executor executor) {
        require(key != null && !key.isEmpty(), "key is required");
        require(configClass != null, "configClass is required");
        require(getList != null, "getList is required");
        require(fallbackConfig != null, "fallbackConfig is required");
        require(maxItems == null || maxItems > 0, "maxItems must be positive");
        this.key = key;
        this.configClass = configClass;
        this.getList = getList;
        this.fallbackConfig = fallbackConfig;
        this.rankingId = rankingId;
        this.enabled = enabled == null || enabled;
        this.getItemId = getItemId;
        this.maxItems = maxItems;
        this.executor = executor;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException("InterleaveOptions: " + message);
        }
    }
}
