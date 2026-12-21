package growthbook.sdk.java.util;

import growthbook.sdk.java.constants.SDKConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestHeaderUtilsTest {

    @Test
    @DisplayName("Verify: null and empty header maps sanitize to an empty map")
    void nullAndEmptyMapsSanitizeToEmpty() {
        // When / Then
        assertTrue(RequestHeaderUtils.sanitize("apiHostRequestHeaders", null,
                SDKConstants.RESERVED_REQUEST_HEADERS).isEmpty());
        assertTrue(RequestHeaderUtils.sanitize("apiHostRequestHeaders", Collections.<String, String>emptyMap(),
                SDKConstants.RESERVED_REQUEST_HEADERS).isEmpty());
    }

    @Test
    @DisplayName("Verify: valid headers are kept in the caller's order")
    void validHeadersAreKeptInOrder() {
        // Given
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Second", "b");
        headers.put("Authorization", "Bearer token");
        headers.put("X-Tabbed", "a\tb");

        // When
        Map<String, String> sanitized = RequestHeaderUtils.sanitize("apiHostRequestHeaders", headers,
                SDKConstants.RESERVED_REQUEST_HEADERS);

        // Then
        assertEquals(headers, sanitized);
        assertEquals("[X-Second, Authorization, X-Tabbed]", sanitized.keySet().toString());
    }

    @Test
    @DisplayName("Verify: blank, null and syntactically invalid header names are dropped")
    void invalidNamesAreDropped() {
        // Given
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(null, "value");
        headers.put("", "value");
        headers.put("  ", "value");
        headers.put("Bad Name", "value");
        headers.put("X-Caf\u00e9", "value");
        headers.put("X-Kept", "value");

        // When
        Map<String, String> sanitized = RequestHeaderUtils.sanitize("apiHostRequestHeaders", headers,
                SDKConstants.RESERVED_REQUEST_HEADERS);

        // Then
        assertEquals(Collections.singletonMap("X-Kept", "value"), sanitized);
    }

    @Test
    @DisplayName("Verify: null values and values with control or non-ASCII characters are dropped")
    void invalidValuesAreDropped() {
        // Given
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Null", null);
        headers.put("X-Crlf", "secret\r\nInjected: yes");
        headers.put("X-Non-Ascii", "caf\u00e9");
        headers.put("X-Del", "a\u007fb");
        headers.put("X-Empty", "");

        // When
        Map<String, String> sanitized = RequestHeaderUtils.sanitize("apiHostRequestHeaders", headers,
                SDKConstants.RESERVED_REQUEST_HEADERS);

        // Then
        assertEquals(Collections.singletonMap("X-Empty", ""), sanitized);
    }

    @Test
    @DisplayName("Verify: reserved headers are dropped case-insensitively for the given request path")
    void reservedHeadersAreDroppedCaseInsensitively() {
        // Given
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("USER-AGENT", "custom/1.0");
        headers.put("Cache-Control", "no-store");
        headers.put("if-none-match", "etag");
        headers.put("Accept", "application/json");

        // When
        Map<String, String> apiHost = RequestHeaderUtils.sanitize("apiHostRequestHeaders", headers,
                SDKConstants.RESERVED_REQUEST_HEADERS);
        Map<String, String> streaming = RequestHeaderUtils.sanitize("streamingHostRequestHeaders", headers,
                SDKConstants.RESERVED_STREAMING_REQUEST_HEADERS);

        // Then
        assertEquals(Collections.singletonMap("Accept", "application/json"), apiHost);
        assertEquals("[Cache-Control, if-none-match]", streaming.keySet().toString());
    }

    @Test
    @DisplayName("Verify: the sanitized map is an unmodifiable copy of the input")
    void sanitizedMapIsUnmodifiableCopy() {
        // Given
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer token");

        // When
        Map<String, String> sanitized = RequestHeaderUtils.sanitize("apiHostRequestHeaders", headers,
                SDKConstants.RESERVED_REQUEST_HEADERS);
        headers.put("X-Added-Later", "value");

        // Then
        assertEquals(Collections.singletonMap("Authorization", "Bearer token"), sanitized);
        assertThrows(UnsupportedOperationException.class, () -> sanitized.put("X-Other", "value"));
    }

    @Test
    @DisplayName("Verify: header name and value syntax checks reject null and boundary characters")
    void syntaxChecksRejectNullAndBoundaryCharacters() {
        // When / Then
        assertFalse(RequestHeaderUtils.isValidHeaderName(null));
        assertFalse(RequestHeaderUtils.isValidHeaderName(""));
        assertFalse(RequestHeaderUtils.isValidHeaderName("a b"));
        assertFalse(RequestHeaderUtils.isValidHeaderName("a\u007f"));
        assertTrue(RequestHeaderUtils.isValidHeaderName("!~"));

        assertFalse(RequestHeaderUtils.isValidHeaderValue(null));
        assertFalse(RequestHeaderUtils.isValidHeaderValue("a\u001fb"));
        assertFalse(RequestHeaderUtils.isValidHeaderValue("a\u007fb"));
        assertTrue(RequestHeaderUtils.isValidHeaderValue(""));
        assertTrue(RequestHeaderUtils.isValidHeaderValue(" a\tb~"));
    }
}
