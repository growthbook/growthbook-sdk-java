package growthbook.sdk.java.util;

import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * INTERNAL: Validates and sanitizes caller-supplied custom HTTP request headers
 * ({@code apiHostRequestHeaders}, {@code streamingHostRequestHeaders}).
 *
 * <p>Header values may contain secrets: nothing here ever logs or returns a header value, only names.
 * All methods are stateless and safe for concurrent use.
 */
@Slf4j
public final class RequestHeaderUtils {

    private RequestHeaderUtils() {
    }

    /**
     * @return {@code true} if {@code name} is non-empty and every character is allowed in an HTTP
     *         header name (printable ASCII, excluding spaces and control characters), matching what
     *         OkHttp accepts when the request is built
     */
    public static boolean isValidHeaderName(@Nullable String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c <= '\u0020' || c >= '\u007f') {
                return false;
            }
        }
        return true;
    }

    /**
     * @return {@code true} if {@code value} is non-null and every character is allowed in an HTTP
     *         header value (a horizontal tab or printable ASCII), matching what OkHttp accepts when
     *         the request is built
     */
    public static boolean isValidHeaderValue(@Nullable String value) {
        if (value == null) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\t' && (c <= '\u001f' || c >= '\u007f')) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns the entries of {@code headers} that can be sent as-is: drops blank or syntactically
     * invalid names, null or syntactically invalid values, and names in {@code reservedHeaders}
     * (compared case-insensitively; the set holds lowercase names). Each dropped entry is logged as a
     * warning naming the option and, where it is valid, the header name — never the value.
     *
     * @param optionName      option the headers came from, used in log messages
     * @param headers         caller-supplied headers; may be null
     * @param reservedHeaders lowercase names the SDK manages on this request path
     * @return an unmodifiable copy in the caller's iteration order; empty when {@code headers} is
     *         null or empty
     */
    public static Map<String, String> sanitize(
            String optionName,
            @Nullable Map<String, String> headers,
            Set<String> reservedHeaders
    ) {
        if (headers == null || headers.isEmpty()) {
            return Collections.emptyMap();
        }

        Map<String, String> sanitized = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            String name = entry.getKey();
            if (!isValidHeaderName(name)) {
                log.warn("Ignoring {} entry with a blank or invalid header name.", optionName);
            } else if (reservedHeaders.contains(name.toLowerCase(Locale.ROOT))) {
                log.warn("Ignoring reserved header '{}' in {}; it is managed by the SDK.", name, optionName);
            } else if (!isValidHeaderValue(entry.getValue())) {
                log.warn("Ignoring header '{}' in {}: its value is null or invalid.", name, optionName);
            } else {
                sanitized.put(name, entry.getValue());
            }
        }
        return Collections.unmodifiableMap(sanitized);
    }
}
