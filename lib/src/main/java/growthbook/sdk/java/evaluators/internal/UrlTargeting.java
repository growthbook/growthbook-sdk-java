package growthbook.sdk.java.evaluators.internal;

import growthbook.sdk.java.model.UrlTarget;
import growthbook.sdk.java.model.UrlTargetType;

import javax.annotation.Nullable;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * <b>INTERNAL</b>: not part of the supported API; may change without notice.
 *
 * <p>Experiment URL targeting ({@code urlPatterns}), ported from the JS SDK's {@code isURLTargeted}
 * in {@code util.ts}. URLs are normalised the way a browser {@code URL} object would expose them:
 * lowercase host without a default port, {@code /} for an empty path, hash including {@code #},
 * and decoded query parameters. Stateless and thread-safe.
 */
public final class UrlTargeting {

    private static final String WILDCARD = "_____";
    private static final URI ACTUAL_BASE = URI.create("https://_/");
    private static final URI PATTERN_BASE = URI.create("https://" + WILDCARD + "/");
    private static final Pattern BARE_HOST_PREFIX = Pattern.compile("^([^:/?]*)\\.", Pattern.CASE_INSENSITIVE);
    private static final Pattern REGEX_SPECIALS = Pattern.compile("[*.+?^${}()|\\[\\]\\\\]");
    private static final Pattern UNESCAPED_SLASH = Pattern.compile("([^\\\\])/");
    private static final Pattern AUTHORITY = Pattern.compile("^(?:[a-zA-Z][a-zA-Z0-9+.\\-]*:)?//([^/?#]*)");
    private static final Pattern PORT = Pattern.compile("\\d*");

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
        ParsedUrl actual = ParsedUrl.parse(url, ACTUAL_BASE);
        if (actual == null) {
            return false;
        }
        if (type == UrlTargetType.REGEX) {
            Pattern regex = compileUrlRegex(pattern);
            if (regex == null) {
                return false;
            }
            String href = actual.href();
            return regex.matcher(href).find() || regex.matcher(href.substring(actual.origin().length())).find();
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

    private static boolean matchesSimple(ParsedUrl actual, String pattern) {
        String normalized = BARE_HOST_PREFIX.matcher(pattern).replaceFirst("https://$1.").replace("*", WILDCARD);
        ParsedUrl expected = ParsedUrl.parse(normalized, PATTERN_BASE);
        if (expected == null) {
            return false;
        }
        if (!matchesPart(actual.host, expected.host, false)
                || !matchesPart(actual.path, expected.path, true)) {
            return false;
        }
        if (!expected.hash.isEmpty() && !matchesPart(actual.hash, expected.hash, false)) {
            return false;
        }
        for (String[] param : expected.params) {
            String actualValue = actual.firstParam(param[0]);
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

    /** The parts of a URL that targeting compares, normalised like a browser {@code URL} object. */
    private static final class ParsedUrl {
        private final String scheme;
        private final String host;
        private final String path;
        @Nullable
        private final String rawQuery;
        private final String hash;
        private final List<String[]> params;

        private ParsedUrl(String scheme, String host, String path, @Nullable String rawQuery, String hash) {
            this.scheme = scheme;
            this.host = host;
            this.path = path;
            this.rawQuery = rawQuery;
            this.hash = hash;
            this.params = parseQuery(rawQuery);
        }

        @Nullable
        static ParsedUrl parse(String url, URI base) {
            String trimmed = url.trim();
            Matcher authority = AUTHORITY.matcher(trimmed);
            if (authority.find() && authority.group(1).indexOf(' ') >= 0) {
                return null;
            }
            URI uri;
            try {
                uri = base.resolve(new URI(trimmed.replace(" ", "%20")));
            } catch (URISyntaxException | IllegalArgumentException e) {
                return null;
            }
            if (uri.getScheme() == null) {
                return null;
            }
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            String host = hostOf(uri, scheme);
            if (host == null) {
                return null;
            }
            String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
            String fragment = uri.getRawFragment();
            String hash = fragment == null || fragment.isEmpty() ? "" : "#" + fragment;
            return new ParsedUrl(scheme, host, path, uri.getRawQuery(), hash);
        }

        String origin() {
            return scheme + "://" + host;
        }

        String href() {
            StringBuilder href = new StringBuilder(origin()).append(path);
            if (rawQuery != null && !rawQuery.isEmpty()) {
                href.append('?').append(rawQuery);
            }
            return href.append(hash).toString();
        }

        @Nullable
        String firstParam(String name) {
            for (String[] param : params) {
                if (param[0].equals(name)) {
                    return param[1];
                }
            }
            return null;
        }

        /**
         * Host and non-default port without user info, lowercase; null when the port is not
         * numeric. {@link URI} falls back to a lenient registry authority where a browser
         * {@code URL} would reject the URL, so the port is checked here.
         */
        @Nullable
        private static String hostOf(URI uri, String scheme) {
            String authority = uri.getRawAuthority();
            if (authority == null) {
                return "";
            }
            int at = authority.lastIndexOf('@');
            String host = (at >= 0 ? authority.substring(at + 1) : authority).toLowerCase(Locale.ROOT);
            int colon = host.lastIndexOf(':');
            if (colon >= 0 && colon > host.lastIndexOf(']')) {
                String port = host.substring(colon + 1);
                if (!PORT.matcher(port).matches()) {
                    return null;
                }
                boolean defaultPort = port.isEmpty()
                        || ("https".equals(scheme) && "443".equals(port))
                        || ("http".equals(scheme) && "80".equals(port));
                if (defaultPort) {
                    host = host.substring(0, colon);
                }
            }
            return host;
        }

        private static List<String[]> parseQuery(@Nullable String rawQuery) {
            List<String[]> params = new ArrayList<>();
            if (rawQuery == null || rawQuery.isEmpty()) {
                return params;
            }
            for (String pair : rawQuery.split("&")) {
                if (pair.isEmpty()) {
                    continue;
                }
                int eq = pair.indexOf('=');
                String name = eq >= 0 ? pair.substring(0, eq) : pair;
                String value = eq >= 0 ? pair.substring(eq + 1) : "";
                params.add(new String[]{decode(name), decode(value)});
            }
            return params;
        }

        private static String decode(String component) {
            try {
                return URLDecoder.decode(component, "UTF-8");
            } catch (UnsupportedEncodingException | IllegalArgumentException e) {
                return component;
            }
        }
    }
}
