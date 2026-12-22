package growthbook.sdk.java.plugin;

import com.google.gson.JsonObject;
import growthbook.sdk.java.interleave.InterleaveExposure;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.FeatureResult;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Holds a set of {@link GrowthBookPlugin}s registered with a GrowthBook
 * instance and dispatches lifecycle/event callbacks to each one.
 *
 * <p>Dispatch is best-effort: a plugin that throws is isolated so the failure
 * never propagates to the evaluator or other plugins. A plugin whose
 * {@link GrowthBookPlugin#init()} throws is dropped and receives no further
 * events. {@link Error}s are not swallowed — only {@link Exception}s are.
 */
@Slf4j
public final class PluginRegistry {

    private final List<GrowthBookPlugin> plugins;

    /**
     * The answer of {@link #handlesInterleaveExposures()}, or null before it was first needed
     */
    @Nullable
    private volatile Boolean handlesInterleaveExposures;

    public PluginRegistry(@Nullable List<GrowthBookPlugin> plugins) {
        if (plugins == null || plugins.isEmpty()) {
            this.plugins = Collections.emptyList();
        } else {
            List<GrowthBookPlugin> nonNull = new ArrayList<>(plugins.size());
            for (GrowthBookPlugin plugin : plugins) {
                if (plugin != null) {
                    nonNull.add(plugin);
                }
            }
            this.plugins = nonNull;
        }
    }

    public boolean isEmpty() {
        return plugins.isEmpty();
    }

    /**
     * Whether any plugin overrides {@link GrowthBookPlugin#onInterleaveExposure}, whose default
     * drops the exposure.
     */
    public boolean handlesInterleaveExposures() {
        Boolean known = this.handlesInterleaveExposures;
        if (known == null) {
            known = anyPluginHandlesInterleaveExposures();
            this.handlesInterleaveExposures = known;
        }
        return known;
    }

    private boolean anyPluginHandlesInterleaveExposures() {
        for (GrowthBookPlugin plugin : plugins) {
            try {
                if (plugin.getClass().getMethod("onInterleaveExposure", InterleaveExposure.class, JsonObject.class)
                        .getDeclaringClass() != GrowthBookPlugin.class) {
                    return true;
                }
            } catch (NoSuchMethodException e) {
                log.debug("Plugin {} has no onInterleaveExposure", plugin.getClass().getName(), e);
            }
        }
        return false;
    }

    public void initAll() {
        if (plugins.isEmpty()) {
            return;
        }
        // Drop any plugin whose init() fails so it never receives later events.
        plugins.removeIf(plugin -> {
            try {
                plugin.init();
                return false;
            } catch (Exception e) {
                log.warn("Plugin {} init failed; it will not receive events",
                        plugin.getClass().getName(), e);
                return true;
            }
        });
        this.handlesInterleaveExposures = null;
    }

    public <V> void fireExperimentViewed(Experiment<V> experiment, ExperimentResult<V> result) {
        fireExperimentViewed(experiment, result, null);
    }

    public <V> void fireExperimentViewed(Experiment<V> experiment,
                                         ExperimentResult<V> result,
                                         @Nullable JsonObject userAttributes) {
        if (plugins.isEmpty()) {
            return;
        }
        for (GrowthBookPlugin plugin : plugins) {
            try {
                plugin.onExperimentViewed(experiment, result, userAttributes);
            } catch (Exception e) {
                log.warn("Plugin {} onExperimentViewed failed",
                        plugin.getClass().getName(), e);
            }
        }
    }

    public <V> void fireFeatureEvaluated(String featureKey, FeatureResult<V> result) {
        fireFeatureEvaluated(featureKey, result, null);
    }

    public <V> void fireFeatureEvaluated(String featureKey,
                                         FeatureResult<V> result,
                                         @Nullable JsonObject userAttributes) {
        if (plugins.isEmpty()) {
            return;
        }
        for (GrowthBookPlugin plugin : plugins) {
            try {
                plugin.onFeatureEvaluated(featureKey, result, userAttributes);
            } catch (Exception e) {
                log.warn("Plugin {} onFeatureEvaluated failed",
                        plugin.getClass().getName(), e);
            }
        }
    }

    public void fireInterleaveExposure(InterleaveExposure exposure, @Nullable JsonObject userAttributes) {
        for (GrowthBookPlugin plugin : plugins) {
            try {
                plugin.onInterleaveExposure(exposure, userAttributes);
            } catch (Exception e) {
                log.warn("Plugin {} onInterleaveExposure failed",
                        plugin.getClass().getName(), e);
            }
        }
    }

    public void closeAll() {
        if (plugins.isEmpty()) {
            return;
        }
        for (GrowthBookPlugin plugin : plugins) {
            try {
                plugin.close();
            } catch (Exception e) {
                log.warn("Plugin {} close failed",
                        plugin.getClass().getName(), e);
            }
        }
    }
}
