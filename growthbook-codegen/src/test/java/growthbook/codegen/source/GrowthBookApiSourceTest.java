package growthbook.codegen.source;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import growthbook.codegen.exception.CodegenException;
import growthbook.codegen.model.FeatureDefinition;
import okhttp3.HttpUrl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests against a WireMock server standing in for the GrowthBook REST API.
 * No real network endpoint is contacted.
 */
class GrowthBookApiSourceTest {

    private static final String API_KEY = "test-token-123";
    private static final String FEATURES_PATH = "/api/v1/features";

    private WireMockServer server;
    private RecordingSleeper sleeper;

    @BeforeEach
    void setUp() {
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        server.start();
        sleeper = new RecordingSleeper();
    }

    @AfterEach
    void tearDown() {
        server.stop();
    }

    private GrowthBookApiSource source(String project) {
        return new GrowthBookApiSource(apiHost(), API_KEY, project, sleeper);
    }

    private HttpUrl apiHost() {
        return HttpUrl.get(server.baseUrl() + "/");
    }

    /**
     * Answers successive requests to the features endpoint with {@code responses}, in order.
     */
    private void respondInSequence(ResponseDefinitionBuilder... responses) {
        for (int i = 0; i < responses.length; i++) {
            server.stubFor(get(urlPathEqualTo(FEATURES_PATH))
                    .inScenario("responses")
                    .whenScenarioStateIs(i == 0 ? Scenario.STARTED : "response-" + i)
                    .willSetStateTo("response-" + (i + 1))
                    .willReturn(responses[i]));
        }
    }

    private int requestCount() {
        return server.getAllServeEvents().size();
    }

    private static ResponseDefinitionBuilder status(int code) {
        return aResponse().withStatus(code);
    }

    @Test
    @DisplayName("Verify: pagination is followed across pages and the token is sent as a Bearer header")
    void followsPaginationAcrossPagesAndSendsBearerToken() {
        // Given
        respondInSequence(
                okJson("{\"features\":["
                        + "{\"id\":\"theme\",\"valueType\":\"string\",\"archived\":false},"
                        + "{\"id\":\"cfg\",\"valueType\":\"json\",\"archived\":false}"
                        + "],\"limit\":100,\"offset\":0,\"count\":2,\"total\":3,\"hasMore\":true,\"nextOffset\":2}"),
                okJson("{\"features\":["
                        + "{\"id\":\"old-banner\",\"valueType\":\"string\",\"archived\":true}"
                        + "],\"limit\":100,\"offset\":2,\"count\":1,\"total\":3,\"hasMore\":false,\"nextOffset\":null}"));

        // When
        List<FeatureDefinition> features = source(null).fetchFeatures();

        // Then
        assertEquals(Arrays.asList(
                new FeatureDefinition("theme", "string", false),
                new FeatureDefinition("cfg", "json", false),
                new FeatureDefinition("old-banner", "string", true)), features);
        server.verify(1, getRequestedFor(urlPathEqualTo(FEATURES_PATH))
                .withHeader("Authorization", equalTo("Bearer " + API_KEY))
                .withQueryParam("limit", equalTo("100"))
                .withQueryParam("offset", equalTo("0")));
        server.verify(1, getRequestedFor(urlPathEqualTo(FEATURES_PATH))
                .withHeader("Authorization", equalTo("Bearer " + API_KEY))
                .withQueryParam("offset", equalTo("2")));
    }

    @Test
    @DisplayName("Verify: the --project filter is passed as the projectId query parameter")
    void passesProjectFilterAsQueryParameter() {
        // Given
        respondInSequence(okJson("{\"features\":[],\"hasMore\":false}"));

        // When
        source("proj_123").fetchFeatures();

        // Then
        server.verify(1, getRequestedFor(urlPathEqualTo(FEATURES_PATH))
                .withQueryParam("projectId", equalTo("proj_123")));
    }

    @Test
    @DisplayName("Verify: HTTP 401 fails with a clear message that never contains the token")
    void failsClearlyOnAuthenticationErrorWithoutLeakingToken() {
        // Given
        respondInSequence(status(401).withBody("{\"message\":\"invalid token\"}"));

        // When & Then
        CodegenException e = assertThrows(CodegenException.class, () -> source(null).fetchFeatures());
        assertTrue(e.getMessage().contains("Authentication failed"));
        assertTrue(e.getMessage().contains("401"));
        assertFalse(e.getMessage().contains(API_KEY), "token must never appear in error messages");
    }

    @Test
    @DisplayName("Verify: whitespace around the token, such as a trailing newline from a secret, is ignored")
    void ignoresWhitespaceAroundToken() {
        // Given
        respondInSequence(okJson("{\"features\":[],\"hasMore\":false}"));

        // When
        new GrowthBookApiSource(apiHost(), " " + API_KEY + "\n", null, sleeper).fetchFeatures();

        // Then
        server.verify(1, getRequestedFor(urlPathEqualTo(FEATURES_PATH))
                .withHeader("Authorization", equalTo("Bearer " + API_KEY)));
    }

    @Test
    @DisplayName("Verify: a token that cannot be sent as a header fails clearly, without a request or the token in the message")
    void rejectsTokenWithInvalidCharacters() {
        // Given
        String invalidToken = "test-token\n-123";
        GrowthBookApiSource source = new GrowthBookApiSource(apiHost(), invalidToken, null, sleeper);

        // When & Then
        CodegenException e = assertThrows(CodegenException.class, source::fetchFeatures);
        assertTrue(e.getMessage().contains("GROWTHBOOK_API_KEY"));
        assertFalse(e.getMessage().contains("test-token"), "token must never appear in error messages");
        assertEquals(0, requestCount());
    }

    @Test
    @DisplayName("Verify: persistent HTTP 500 fails clearly after exhausting all retry attempts")
    void failsClearlyOnServerErrorAfterExhaustingRetries() {
        // Given
        respondInSequence(
                status(500).withBody("boom"),
                status(500).withBody("boom"),
                status(500).withBody("boom"));

        // When & Then
        CodegenException e = assertThrows(CodegenException.class, () -> source(null).fetchFeatures());
        assertTrue(e.getMessage().contains("500"));
        assertEquals(3, requestCount(), "expected the request to be retried");
        assertEquals(Arrays.asList(250L, 500L), sleeper.delays, "expected exponential backoff between attempts");
    }

    @Test
    @DisplayName("Verify: transient 429/503 responses are retried, honoring a numeric Retry-After")
    void retriesTransientErrorsAndHonorsRetryAfter() {
        // Given
        respondInSequence(
                status(429).withHeader("Retry-After", "0"),
                status(503),
                okJson("{\"features\":[{\"id\":\"theme\",\"valueType\":\"string\"}],\"hasMore\":false}"));

        // When
        List<FeatureDefinition> features = source(null).fetchFeatures();

        // Then
        assertEquals(1, features.size());
        assertEquals("theme", features.get(0).getKey());
        assertEquals(3, requestCount());
        assertEquals(Arrays.asList(0L, 500L), sleeper.delays,
                "expected the numeric Retry-After first, then exponential backoff");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Fault.class, names = {"CONNECTION_RESET_BY_PEER", "MALFORMED_RESPONSE_CHUNK"})
    @DisplayName("Verify: a connection reset or a truncated body is retried and the fetch recovers")
    void recoversFromIoErrors(Fault fault) {
        // Given
        respondInSequence(
                aResponse().withFault(fault),
                aResponse().withFault(fault),
                okJson("{\"features\":[{\"id\":\"theme\",\"valueType\":\"string\"}],\"hasMore\":false}"));

        // When
        List<FeatureDefinition> features = source(null).fetchFeatures();

        // Then
        assertEquals(Collections.singletonList(new FeatureDefinition("theme", "string", false)), features);
        assertEquals(3, requestCount());
        assertEquals(Arrays.asList(250L, 500L), sleeper.delays);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Fault.class, names = {"CONNECTION_RESET_BY_PEER", "MALFORMED_RESPONSE_CHUNK"})
    @DisplayName("Verify: persistent I/O errors fail clearly after exhausting all retry attempts")
    void failsClearlyOnIoErrorAfterExhaustingRetries(Fault fault) {
        // Given
        server.stubFor(get(urlPathEqualTo(FEATURES_PATH)).willReturn(aResponse().withFault(fault)));

        // When & Then
        CodegenException e = assertThrows(CodegenException.class, () -> source(null).fetchFeatures());
        assertTrue(e.getMessage().contains(apiHost().toString()));
        assertFalse(e.getMessage().contains(API_KEY), "token must never appear in error messages");
        assertEquals(3, requestCount());
        assertEquals(Arrays.asList(250L, 500L), sleeper.delays);
    }

    @Test
    @DisplayName("Verify: a null host, token or sleeper is rejected on construction")
    void rejectsNullConstructorArguments() {
        // When & Then
        assertThrows(NullPointerException.class, () -> new GrowthBookApiSource(null, API_KEY, null, sleeper));
        assertThrows(NullPointerException.class, () -> new GrowthBookApiSource(apiHost(), null, null, sleeper));
        assertThrows(NullPointerException.class, () -> new GrowthBookApiSource(apiHost(), API_KEY, null, null));
    }

    @Test
    @DisplayName("Verify: a non-numeric Retry-After (HTTP date) falls back to exponential backoff")
    void fallsBackToBackoffForNonNumericRetryAfter() {
        // Given
        respondInSequence(
                status(429).withHeader("Retry-After", "Wed, 21 Oct 2015 07:28:00 GMT"),
                okJson("{\"features\":[{\"id\":\"theme\",\"valueType\":\"string\"}],\"hasMore\":false}"));

        // When
        List<FeatureDefinition> features = source(null).fetchFeatures();

        // Then
        assertEquals(1, features.size());
        assertEquals(2, requestCount());
        assertEquals(Arrays.asList(250L), sleeper.delays);
    }

    @Test
    @DisplayName("Verify: an excessive numeric Retry-After is capped at the maximum delay")
    void capsExcessiveRetryAfterAtMaximumDelay() {
        // Given
        respondInSequence(
                status(429).withHeader("Retry-After", "9999"),
                okJson("{\"features\":[{\"id\":\"theme\",\"valueType\":\"string\"}],\"hasMore\":false}"));

        // When
        source(null).fetchFeatures();

        // Then
        assertEquals(Arrays.asList(30_000L), sleeper.delays);
    }

    @Test
    @DisplayName("Verify: a Retry-After large enough to overflow the millisecond conversion is still capped, never negative")
    void capsOverflowingRetryAfterInsteadOfGoingNegative() {
        // Given
        respondInSequence(
                status(429).withHeader("Retry-After", "9223372036854775807"),
                okJson("{\"features\":[{\"id\":\"theme\",\"valueType\":\"string\"}],\"hasMore\":false}"));

        // When
        source(null).fetchFeatures();

        // Then
        assertEquals(Arrays.asList(30_000L), sleeper.delays,
                "seconds * 1000 must not overflow into a negative sleep");
    }

    @Test
    @DisplayName("Verify: an interrupt while waiting to retry fails fast and restores the interrupt flag")
    void failsFastAndRestoresInterruptFlagWhenInterrupted() {
        // Given
        respondInSequence(status(500).withBody("boom"));
        GrowthBookApiSource interruptedSource = new GrowthBookApiSource(
                apiHost(), API_KEY, null, new InterruptingSleeper());

        // When & Then
        CodegenException e = assertThrows(CodegenException.class, interruptedSource::fetchFeatures);
        assertTrue(e.getMessage().contains("Interrupted"));
        assertTrue(Thread.interrupted(), "the interrupt flag must be restored (and is cleared here for later tests)");
    }

    @Test
    @DisplayName("Verify: client errors like 404 are not retried")
    void doesNotRetryClientErrors() {
        // Given
        respondInSequence(status(404).withBody("nope"));

        // When & Then
        CodegenException e = assertThrows(CodegenException.class, () -> source(null).fetchFeatures());
        assertTrue(e.getMessage().contains("404"));
        assertEquals(1, requestCount());
    }

    @Test
    @DisplayName("Verify: redirects are reported as errors and never followed, protecting the token")
    void refusesToFollowRedirects() {
        // Given
        respondInSequence(status(302).withHeader("Location", "https://evil.example.com/api/v1/features"));

        // When & Then
        CodegenException e = assertThrows(CodegenException.class, () -> source(null).fetchFeatures());
        assertTrue(e.getMessage().contains("redirect"));
        assertEquals(1, requestCount(), "the redirect must not be followed");
    }

    @Test
    @DisplayName("Verify: a feature repeated across pages appears once in the result")
    void deduplicatesFeaturesRepeatedAcrossPages() {
        // Given
        respondInSequence(
                okJson("{\"features\":["
                        + "{\"id\":\"a\",\"valueType\":\"string\"},"
                        + "{\"id\":\"b\",\"valueType\":\"string\"}"
                        + "],\"hasMore\":true,\"nextOffset\":2}"),
                okJson("{\"features\":["
                        + "{\"id\":\"b\",\"valueType\":\"string\"},"
                        + "{\"id\":\"c\",\"valueType\":\"string\"}"
                        + "],\"hasMore\":false}"));

        // When
        List<FeatureDefinition> features = source(null).fetchFeatures();

        // Then
        assertEquals(Arrays.asList("a", "b", "c"),
                Arrays.asList(features.get(0).getKey(), features.get(1).getKey(), features.get(2).getKey()));
        assertEquals(3, features.size());
    }

    @Test
    @DisplayName("Verify: the feature description field is parsed when present")
    void parsesFeatureDescription() {
        // Given
        respondInSequence(okJson("{\"features\":["
                + "{\"id\":\"theme\",\"valueType\":\"string\",\"description\":\"Active color theme.\"}"
                + "],\"hasMore\":false}"));

        // When
        List<FeatureDefinition> features = source(null).fetchFeatures();

        // Then
        assertEquals("Active color theme.", features.get(0).getDescription());
    }

    @Test
    @DisplayName("Verify: a response without the features array fails with a clear message")
    void failsClearlyOnMalformedResponse() {
        // Given
        respondInSequence(okJson("{\"unexpected\":true}"));

        // When & Then
        CodegenException e = assertThrows(CodegenException.class, () -> source(null).fetchFeatures());
        assertTrue(e.getMessage().contains("features"));
    }

    @Test
    @DisplayName("Verify: pagination that does not advance fails instead of looping forever")
    void failsInsteadOfLoopingWhenPaginationDoesNotAdvance() {
        // Given
        respondInSequence(okJson("{\"features\":[{\"id\":\"a\",\"valueType\":\"string\"}],\"hasMore\":true,\"nextOffset\":0}"));

        // When & Then
        CodegenException e = assertThrows(CodegenException.class, () -> source(null).fetchFeatures());
        assertTrue(e.getMessage().contains("did not advance"));
    }

    private static final class RecordingSleeper implements Sleeper {
        final List<Long> delays = new ArrayList<>();

        @Override
        public void sleep(long millis) {
            delays.add(millis);
        }
    }

    private static final class InterruptingSleeper implements Sleeper {
        @Override
        public void sleep(long millis) throws InterruptedException {
            throw new InterruptedException("test interrupt");
        }
    }
}
