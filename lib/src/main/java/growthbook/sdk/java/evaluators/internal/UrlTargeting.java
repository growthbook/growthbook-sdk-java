package growthbook.sdk.java.evaluators.internal;

import growthbook.sdk.java.model.UrlTarget;
import growthbook.sdk.java.model.UrlTargetType;

import javax.annotation.Nullable;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * <b>INTERNAL</b>: not part of the supported API; may change without notice.
 *
 * <p>Experiment URL targeting ({@code urlPatterns}), ported from the JS SDK's {@code isURLTargeted}
 * in {@code util.ts}. URLs are parsed by {@link WhatwgUrl}, so rules see the same {@code href},
 * {@code host}, {@code pathname}, {@code hash} and search parameters as the browser {@code URL}
 * class the JS SDK uses. Stateless and thread-safe.
 */
public final class UrlTargeting {

    private static final String WILDCARD = "_____";
    private static final WhatwgUrl ACTUAL_BASE = WhatwgUrl.parse("https://_", null);
    private static final WhatwgUrl PATTERN_BASE = WhatwgUrl.parse("https://" + WILDCARD, null);
    private static final Pattern BARE_HOST_PREFIX = Pattern.compile("^([^:/?]*)\\.", Pattern.CASE_INSENSITIVE);
    private static final Pattern REGEX_SPECIALS = Pattern.compile("[*.+?^${}()|\\[\\]\\\\]");
    private static final Pattern UNESCAPED_SLASH = Pattern.compile("([^\\\\])/");

    private UrlTargeting() {
    }

    /**
     * Returns whether {@code url} is targeted by {@code targets}: no exclude rule matches, and
     * either an include rule matches or there are no include rules.
     *
     * @param url     the evaluation URL; null is treated as an empty URL
     * @param targets the experiment's URL patterns; null or empty targets nothing. Null entries
     *                are ignored.
     * @return true when the URL is targeted
     */
    public static boolean isUrlTargeted(@Nullable String url, @Nullable List<UrlTarget> targets) {
        if (targets == null || targets.isEmpty()) {
            return false;
        }
        String safeUrl = url == null ? "" : url;
        boolean hasIncludeRules = false;
        boolean isIncluded = false;
        for (UrlTarget target : targets) {
            if (target == null) {
                continue;
            }
            boolean match = matches(safeUrl, target.getType(), target.getPattern());
            if (Boolean.FALSE.equals(target.getInclude())) {
                if (match) {
                    return false;
                }
            } else {
                hasIncludeRules = true;
                if (match) {
                    isIncluded = true;
                }
            }
        }
        return isIncluded || !hasIncludeRules;
    }

    private static boolean matches(String url, @Nullable UrlTargetType type, @Nullable String pattern) {
        if (type == null || pattern == null) {
            return false;
        }
        WhatwgUrl actual = WhatwgUrl.parse(url, ACTUAL_BASE);
        if (actual == null) {
            return false;
        }
        if (type == UrlTargetType.REGEX) {
            Pattern regex = compileUrlRegex(pattern);
            if (regex == null) {
                return false;
            }
            String href = actual.href();
            String withoutOrigin = href.substring(Math.min(actual.origin().length(), href.length()));
            return regex.matcher(href).find() || regex.matcher(withoutOrigin).find();
        }
        return matchesSimple(actual, pattern);
    }

    @Nullable
    private static Pattern compileUrlRegex(String pattern) {
        try {
            return Pattern.compile(UNESCAPED_SLASH.matcher(pattern).replaceAll("$1\\\\/"));
        } catch (PatternSyntaxException e) {
            return null;
        }
    }

    private static boolean matchesSimple(WhatwgUrl actual, String pattern) {
        String normalized = BARE_HOST_PREFIX.matcher(pattern).replaceFirst("https://$1.").replace("*", WILDCARD);
        WhatwgUrl expected = WhatwgUrl.parse(normalized, PATTERN_BASE);
        if (expected == null) {
            return false;
        }
        if (!matchesPart(actual.host(), expected.host(), false)
                || !matchesPart(actual.pathname(), expected.pathname(), true)) {
            return false;
        }
        if (!expected.hash().isEmpty() && !matchesPart(actual.hash(), expected.hash(), false)) {
            return false;
        }
        for (String[] param : expected.searchParams()) {
            String actualValue = actual.firstSearchParam(param[0]);
            if (!matchesPart(actualValue == null ? "" : actualValue, param[1], false)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesPart(String actual, String pattern, boolean isPath) {
        String escaped = REGEX_SPECIALS.matcher(pattern).replaceAll("\\\\$0").replace(WILDCARD, ".*");
        if (isPath) {
            escaped = "\\/?" + escaped.replaceAll("(^/|/$)", "") + "\\/?";
        }
        try {
            return Pattern.compile(escaped, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                    .matcher(actual)
                    .matches();
        } catch (PatternSyntaxException e) {
            return false;
        }
    }
}
