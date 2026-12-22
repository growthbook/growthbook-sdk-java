package growthbook.sdk.java.plugin;

import com.google.gson.JsonObject;
import growthbook.sdk.java.interleave.InterleaveExposure;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.FeatureResult;
import growthbook.sdk.java.model.FeatureResultSource;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PluginRegistryTest {

    @Test
    void dispatchesToEachPlugin() {
        AtomicInteger exp = new AtomicInteger();
        AtomicInteger feat = new AtomicInteger();
        AtomicInteger inits = new AtomicInteger();
        AtomicInteger closes = new AtomicInteger();

        GrowthBookPlugin a = new GrowthBookPlugin() {
            @Override public void init() { inits.incrementAndGet(); }
            @Override public <V> void onExperimentViewed(Experiment<V> e, ExperimentResult<V> r) { exp.incrementAndGet(); }
            @Override public <V> void onFeatureEvaluated(String k, FeatureResult<V> r) { feat.incrementAndGet(); }
            @Override public void close() { closes.incrementAndGet(); }
        };
        GrowthBookPlugin b = new GrowthBookPlugin() {
            @Override public void init() { inits.incrementAndGet(); }
            @Override public <V> void onExperimentViewed(Experiment<V> e, ExperimentResult<V> r) { exp.incrementAndGet(); }
            @Override public <V> void onFeatureEvaluated(String k, FeatureResult<V> r) { feat.incrementAndGet(); }
            @Override public void close() { closes.incrementAndGet(); }
        };

        PluginRegistry registry = new PluginRegistry(Arrays.asList(a, b));
        registry.initAll();
        registry.fireExperimentViewed(Experiment.<String>builder().key("e").build(), ExperimentResult.<String>builder().build());
        registry.fireFeatureEvaluated("f", FeatureResult.<String>builder().source(FeatureResultSource.DEFAULT_VALUE).build());
        registry.closeAll();

        assertEquals(2, inits.get());
        assertEquals(2, exp.get());
        assertEquals(2, feat.get());
        assertEquals(2, closes.get());
    }

    @Test
    void onePluginThrowingDoesNotStopOthers() {
        AtomicInteger calls = new AtomicInteger();
        GrowthBookPlugin bad = new GrowthBookPlugin() {
            @Override public void init() { throw new RuntimeException("boom"); }
            @Override public <V> void onExperimentViewed(Experiment<V> e, ExperimentResult<V> r) { throw new RuntimeException("boom"); }
            @Override public <V> void onFeatureEvaluated(String k, FeatureResult<V> r) { throw new RuntimeException("boom"); }
            @Override public void close() { throw new RuntimeException("boom"); }
        };
        GrowthBookPlugin good = new GrowthBookPlugin() {
            @Override public void init() { calls.incrementAndGet(); }
            @Override public <V> void onExperimentViewed(Experiment<V> e, ExperimentResult<V> r) { calls.incrementAndGet(); }
            @Override public <V> void onFeatureEvaluated(String k, FeatureResult<V> r) { calls.incrementAndGet(); }
            @Override public void close() { calls.incrementAndGet(); }
        };

        PluginRegistry registry = new PluginRegistry(Arrays.asList(bad, good));
        registry.initAll();
        registry.fireExperimentViewed(Experiment.<String>builder().key("e").build(), ExperimentResult.<String>builder().build());
        registry.fireFeatureEvaluated("f", FeatureResult.<String>builder().build());
        registry.closeAll();

        assertEquals(4, calls.get(), "good plugin should have received all 4 lifecycle events");
    }

    @Test
    void emptyRegistryIsNoOp() {
        PluginRegistry registry = new PluginRegistry(Collections.emptyList());
        registry.initAll();
        registry.fireExperimentViewed(Experiment.<String>builder().key("e").build(), ExperimentResult.<String>builder().build());
        registry.fireFeatureEvaluated("f", FeatureResult.<String>builder().build());
        registry.closeAll();
    }

    @Test
    void pluginWhoseInitFailsReceivesNoFurtherEvents() {
        AtomicInteger events = new AtomicInteger();
        GrowthBookPlugin failsInit = new GrowthBookPlugin() {
            @Override public void init() { throw new RuntimeException("boom"); }
            @Override public <V> void onExperimentViewed(Experiment<V> e, ExperimentResult<V> r) { events.incrementAndGet(); }
            @Override public <V> void onFeatureEvaluated(String k, FeatureResult<V> r) { events.incrementAndGet(); }
            @Override public void close() { events.incrementAndGet(); }
        };

        PluginRegistry registry = new PluginRegistry(Collections.singletonList(failsInit));
        registry.initAll();
        registry.fireExperimentViewed(Experiment.<String>builder().key("e").build(), ExperimentResult.<String>builder().build());
        registry.fireFeatureEvaluated("f", FeatureResult.<String>builder().build());
        registry.closeAll();

        assertEquals(0, events.get(), "a plugin whose init() failed must be dropped and receive no events");
    }

    @Test
    void nullPluginEntriesAreFilteredOut() {
        AtomicInteger events = new AtomicInteger();
        GrowthBookPlugin good = new GrowthBookPlugin() {
            @Override public <V> void onFeatureEvaluated(String k, FeatureResult<V> r) { events.incrementAndGet(); }
        };

        PluginRegistry registry = new PluginRegistry(Arrays.asList(null, good, null));
        registry.initAll();
        registry.fireFeatureEvaluated("f", FeatureResult.<String>builder().build());
        registry.closeAll();

        assertEquals(1, events.get(), "null entries must be ignored, good plugin still dispatched to");
    }

    @Test
    void handlesInterleaveExposuresOnlyWhenAPluginOverridesTheHook() {
        GrowthBookPlugin withoutHook = new GrowthBookPlugin() { };
        GrowthBookPlugin withHook = new GrowthBookPlugin() {
            @Override
            public void onInterleaveExposure(InterleaveExposure exposure, JsonObject userAttributes) {
            }
        };

        assertFalse(new PluginRegistry(null).handlesInterleaveExposures());
        assertFalse(new PluginRegistry(Collections.singletonList(withoutHook)).handlesInterleaveExposures());
        assertTrue(new PluginRegistry(Arrays.asList(withoutHook, withHook)).handlesInterleaveExposures());
    }

    @Test
    void droppedPluginNoLongerHandlesInterleaveExposures() {
        PluginRegistry registry = new PluginRegistry(Collections.singletonList(new GrowthBookPlugin() {
            @Override
            public void init() {
                throw new IllegalStateException("init");
            }

            @Override
            public void onInterleaveExposure(InterleaveExposure exposure, JsonObject userAttributes) {
            }
        }));
        assertTrue(registry.handlesInterleaveExposures());

        registry.initAll();

        assertFalse(registry.handlesInterleaveExposures());
    }
}
