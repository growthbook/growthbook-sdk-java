package growthbook.sdk.java.multiusermode.configurations;

import com.google.gson.JsonObject;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.Feature;
import growthbook.sdk.java.model.InterleavingDefinition;
import growthbook.sdk.java.util.ForcedVariationsUtils;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Data
@Slf4j
public class GlobalContext {
    public GlobalContext(
            @Nullable Map<String, Feature<?>> features,
            @Nullable JsonObject savedGroups,
            @Nullable List<Experiment> experiments,
            @Nullable Boolean enabled,
            @Nullable Boolean qaMode,
            @Nullable Map<String, ?> forcedVariations,
            @Nullable Map<String, Object> forcedFeatureValues
    ) {
        this(features, savedGroups, experiments, enabled, qaMode, forcedVariations, forcedFeatureValues, null);
    }

    @Builder
    public GlobalContext(
            @Nullable Map<String, Feature<?>> features,
            @Nullable JsonObject savedGroups,
            @Nullable List<Experiment> experiments,
            @Nullable Boolean enabled,
            @Nullable Boolean qaMode,
            @Nullable Map<String, ?> forcedVariations,
            @Nullable Map<String, Object> forcedFeatureValues,
            @Nullable Map<String, InterleavingDefinition> interleavings
    ) {
        this.features = features;
        this.savedGroups = savedGroups;
        this.experiments = experiments;
        this.enabled = enabled;
        this.qaMode = qaMode;
        this.forcedVariations = ForcedVariationsUtils.normalize(forcedVariations);
        this.forcedFeatureValues = forcedFeatureValues;
        this.interleavings = interleavings;
    }

    /**
     * Keys are unique identifiers for the features and the values are Feature objects.
     * Feature definitions - To be pulled from API / Cache
     */
    @Getter
    @Nullable
    private Map<String, Feature<?>> features;

    @Nullable
    private JsonObject savedGroups;

    @Getter
    @Nullable
    private List<Experiment> experiments;

    @Getter
    @Nullable
    private Boolean enabled;

    @Getter
    @Nullable
    private Boolean qaMode;

    @Getter
    @Nullable
    private Map<String, Integer> forcedVariations;

    public void setForcedVariations(@Nullable Map<String, ?> forcedVariations) {
        this.forcedVariations = ForcedVariationsUtils.normalize(forcedVariations);
    }

    @Getter
    @Nullable
    private Map<String, Object> forcedFeatureValues;

    /**
     * Interleaving experiments by key, from the same payload as the features.
     */
    @Nullable
    private Map<String, InterleavingDefinition> interleavings;

    /**
     * Lazily derived sticky-bucket identifier attributes for this feature
     * snapshot (hashAttribute/fallbackAttribute across experiment rules).
     * Memoized here because a new GlobalContext is built on every feature
     * refresh, so invalidation is free. A cache, not state — excluded from
     * equals/hashCode/toString.
     */
    @Getter
    @Setter
    @Nullable
    @EqualsAndHashCode.Exclude
    @ToString.Exclude
    private volatile Set<String> derivedStickyIdentifierAttributes;
}
