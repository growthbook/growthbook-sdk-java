package growthbook.codegen.source;

import growthbook.codegen.model.FeatureDefinition;

import java.util.List;

/**
 * One page of the features listing: the parsed definitions plus the
 * pagination markers needed to decide whether and where to fetch next.
 */
final class FeaturePage {

    final List<FeatureDefinition> features;
    final boolean hasMore;
    final Integer nextOffset;

    FeaturePage(List<FeatureDefinition> features, boolean hasMore, Integer nextOffset) {
        this.features = features;
        this.hasMore = hasMore;
        this.nextOffset = nextOffset;
    }
}
