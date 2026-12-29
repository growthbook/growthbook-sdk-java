package growthbook.codegen.render;

import growthbook.codegen.model.FeatureDefinition;

import java.util.Collections;
import java.util.List;

/**
 * The outcome of rendering: the generated source plus the features that were
 * skipped because their value type has no {@link TypeMapping}. No getter returns null, and the list of
 * skipped features is unmodifiable.
 */
public final class RenderResult {

    private final String source;
    private final int constantCount;
    private final List<FeatureDefinition> skippedFeatures;

    public RenderResult(String source, int constantCount, List<FeatureDefinition> skippedFeatures) {
        this.source = source;
        this.constantCount = constantCount;
        this.skippedFeatures = Collections.unmodifiableList(skippedFeatures);
    }

    public String getSource() {
        return source;
    }

    public int getConstantCount() {
        return constantCount;
    }

    public List<FeatureDefinition> getSkippedFeatures() {
        return skippedFeatures;
    }
}
