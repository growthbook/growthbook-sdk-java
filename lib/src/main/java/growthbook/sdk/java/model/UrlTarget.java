package growthbook.sdk.java.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import javax.annotation.Nullable;

/**
 * One URL targeting rule in {@link Experiment#getUrlPatterns()}.
 *
 * <p>An experiment is URL-targeted when no exclude rule matches and either some include rule
 * matches or there are no include rules at all.
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UrlTarget {

    /**
     * How {@link #pattern} is matched. When null, including when the payload carries a type this
     * SDK does not recognise, the rule never matches.
     */
    @Nullable
    UrlTargetType type;

    /**
     * Whether a match includes the user. Only an explicit {@code false} makes this an exclude rule;
     * null or {@code true} make it an include rule.
     */
    @Nullable
    Boolean include;

    /**
     * The pattern, interpreted according to {@link #type}. A null pattern never matches.
     */
    @Nullable
    String pattern;
}
