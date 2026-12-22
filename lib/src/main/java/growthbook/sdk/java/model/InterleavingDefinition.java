package growthbook.sdk.java.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import javax.annotation.Nullable;
import java.util.List;

/**
 * An interleaving experiment, as the SDK payload carries it. Its targeting lives in a separate
 * {@code $interleave:<key>} feature.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InterleavingDefinition {
    /**
     * The experiment id reported on exposures
     */
    @Nullable
    private String trackingKey;

    /**
     * The user attribute that identifies the user on exposures
     */
    @Nullable
    private String hashAttribute;

    /**
     * Seeds the coin flips of the draft, together with the ranking id
     */
    @Nullable
    private String seed;

    /**
     * The rankers, control first. A list is interleaved only when there are exactly two.
     */
    @Nullable
    private List<InterleavingVariation> variations;
}
