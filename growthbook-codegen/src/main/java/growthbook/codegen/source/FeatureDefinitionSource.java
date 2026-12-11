package growthbook.codegen.source;

import growthbook.codegen.exception.CodegenException;
import growthbook.codegen.model.FeatureDefinition;

import java.util.List;

/**
 * Supplies the feature definitions to generate constants for.
 * The rest of the pipeline depends on this abstraction, not on HTTP.
 */
public interface FeatureDefinitionSource {

    /**
     * @return all feature definitions, in source order
     * @throws CodegenException when the definitions cannot be retrieved
     */
    List<FeatureDefinition> fetchFeatures();
}
