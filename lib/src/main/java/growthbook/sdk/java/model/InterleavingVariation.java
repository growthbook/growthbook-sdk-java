package growthbook.sdk.java.model;

import com.google.gson.JsonElement;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import javax.annotation.Nullable;

/**
 * One ranker of an interleaving experiment, as the SDK payload carries it.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InterleavingVariation {
    /**
     * The variation reported on exposures
     */
    @Nullable
    private String key;

    /**
     * The ranker's config as authored in GrowthBook. The SDK doesn't interpret it.
     */
    @Nullable
    private JsonElement config;
}
