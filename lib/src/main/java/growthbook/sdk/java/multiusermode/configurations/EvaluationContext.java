package growthbook.sdk.java.multiusermode.configurations;

import growthbook.sdk.java.model.FeatureResult;
import growthbook.sdk.java.multiusermode.ExperimentTracker;
import growthbook.sdk.java.plugin.PluginRegistry;
import growthbook.sdk.java.stickyBucketing.StickyBucketDocWriter;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

@Data
@Slf4j
public class EvaluationContext {

    private GlobalContext global;
    private UserContext user;
    private StackContext stack;
    private Options options;

    /**
     * Plugins registered with the owning GrowthBook instance. Carried per
     * evaluation context (not on the shared {@link Options}) so that separate
     * SDK instances built from the same {@code Options} stay isolated.
     * Excluded from equals/hashCode/toString: identity-equality object, and its
     * toString is noise in debug logs.
     */
    @Nullable
    @EqualsAndHashCode.Exclude
    @ToString.Exclude
    private PluginRegistry pluginRegistry;

    /**
     * Persistence seam for newly assigned sticky bucket documents, set by the
     * owning multi-user client. When null the evaluator calls the configured
     * synchronous service directly (legacy path, unchanged). Excluded from
     * equals/hashCode/toString: lambdas have identity equality.
     */
    @Nullable
    @EqualsAndHashCode.Exclude
    @ToString.Exclude
    private StickyBucketDocWriter stickyBucketDocWriter;

    /**
     * Exposure-dedup tracker shared by the owning multi-user client across all
     * of its evaluations (including prerequisite evaluations, which allocate
     * fresh evaluator instances). Null → the evaluator's own local tracker
     * (legacy single-user path).
     */
    @Nullable
    @EqualsAndHashCode.Exclude
    @ToString.Exclude
    private ExperimentTracker sharedExperimentTracker;

    /**
     * Exposure-dedup tracker for the user's own tracking callback
     * ({@link UserContext#getTrackingCallback()}), set by the multi-user client. Dedup for that
     * callback is scoped to the callback, not shared client-wide, so each per-request callback
     * receives its own exposures. Null → the per-user callback is deduplicated with
     * {@link #sharedExperimentTracker}.
     */
    @Nullable
    @EqualsAndHashCode.Exclude
    @ToString.Exclude
    private ExperimentTracker userCallbackExperimentTracker;

    /**
     * When true (set by the multi-user client), a throwing tracking callback is
     * logged and its exposure retried instead of propagating out of evaluation —
     * an analytics failure must not fail the assignment (JS/Python parity).
     * False keeps the single-user {@code GrowthBook} behavior: the exception
     * propagates and the exposure is not retried.
     */
    private boolean suppressTrackingErrors;

    public EvaluationContext(GlobalContext global, UserContext user, StackContext stack, Options options) {
        this.global = global;
        this.user = user;
        this.stack = stack;
        this.options = options;
    }

    /**
     * Resolves the URL used for URL-based targeting and query-string overrides, preferring the
     * per-user {@link UserContext#getUrl()} (e.g. set through a user-scoped instance) over the
     * shared client-level {@link Options#getUrl()}. Returns {@code null} when neither is set.
     *
     * @return the per-user URL when present, otherwise the client-level URL, or {@code null}
     */
    @Nullable
    public String resolveUrl() {
        String userUrl = this.user != null ? this.user.getUrl() : null;
        if (userUrl != null) {
            return userUrl;
        }
        return this.options != null ? this.options.getUrl() : null;
    }

    @Data
    public static class StackContext { // FeatureEvalContext
        @Nullable
        private String id;
        private Set<String> evaluatedFeatures;
        private Map<String, FeatureResult<?>> memoizedResults;

        public StackContext() {
            this.id = null;
            this.evaluatedFeatures = new HashSet<>();
            this.memoizedResults = new HashMap<>();
        }
    }
}
