package growthbook.codegen.source;

import growthbook.codegen.exception.CodegenException;
import growthbook.codegen.model.FeatureDefinition;

import java.util.List;

/**
 * Supplies the feature definitions to generate constants for.
 * The rest of the pipeline depends on this abstraction, not on HTTP. The generator calls it from a
 * single thread; an implementation states itself whether it can be shared.
 */
public interface FeatureDefinitionSource {

    /**
     * @return all feature definitions, in source order; never null and without null elements
     * @throws CodegenException when the definitions cannot be retrieved
     */
    List<FeatureDefinition> fetchFeatures();
}
