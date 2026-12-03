package growthbook.sdk.java;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import growthbook.sdk.java.repository.FeatureRefreshStrategy;
import growthbook.sdk.java.repository.NativeJavaGbFeatureRepository;
import growthbook.sdk.java.retry.FeatureFetchRetryPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Duration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SSE reconnect decisions of {@link NativeJavaGbFeatureRepository}. The private steps of the SSE
 * thread are driven synchronously so no test depends on background threads or wall-clock time.
 */
class NativeJavaGbFeatureRepositorySseReconnectTest {
    private static final String CLIENT_KEY = "sdk-test123";
    private static final String STREAM_PATH = "/sub/.*";
    private static final String RESULT_CLASS =
            "growthbook.sdk.java.repository.NativeJavaGbFeatureRepository$SseStreamResult";

    private WireMockServer wireMock;

    @BeforeEach
    void setUp() {
        wireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wireMock.start();
    }

    @AfterEach
    void tearDown() {
        wireMock.stop();
    }

    @Test
    @DisplayName("Verify: an SSE stream that delivered data and then ended is a normal close")
    void streamThatDeliveredDataAndEndedIsNormalClose() throws Exception {
        // Given
        stubStream(eventStream(": heartbeat\n\n"));

        // When
        Object result = consumeSseStream(repository(3));

        // Then
        assertEquals("CLOSED_NORMALLY", outcomeOf(result));
    }

    @Test
    @DisplayName("Verify: an SSE stream that ended before any data is a failed attempt")
    void streamThatEndedBeforeAnyDataIsFailure() throws Exception {
        // Given
        stubStream(eventStream(""));

        // When
        Object result = consumeSseStream(repository(3));

        // Then
        assertEquals("FAILED", outcomeOf(result));
        assertEquals("stream closed before any data was received", causeOf(result));
    }

    @Test
    @DisplayName("Verify: a successful response that is not an event stream is a failed attempt")
    void successfulResponseThatIsNotEventStreamIsFailure() throws Exception {
        // Given
        stubStream(aResponse().withStatus(200).withHeader("Content-Type", "text/html").withBody("<html></html>"));

        // When
        Object result = consumeSseStream(repository(3));

        // Then
        assertEquals("FAILED", outcomeOf(result));
        assertEquals("HTTP 200, Content-Type text/html", causeOf(result));
    }

    @Test
    @DisplayName("Verify: a 204 response is a failed attempt")
    void noContentResponseIsFailure() throws Exception {
        // Given
        stubStream(aResponse().withStatus(204).withHeader("Content-Type", "text/event-stream"));

        // When
        Object result = consumeSseStream(repository(3));

        // Then
        assertEquals("FAILED", outcomeOf(result));
        assertEquals("HTTP 204, Content-Type text/event-stream", causeOf(result));
    }

    @Test
    @DisplayName("Verify: an error status is a failed attempt whose cause names the status")
    void errorStatusIsFailureWithStatusInCause() throws Exception {
        // Given
        stubStream(aResponse().withStatus(503));

        // When
        Object result = consumeSseStream(repository(3));

        // Then
        assertEquals("FAILED", outcomeOf(result));
        assertTrue(causeOf(result).startsWith("HTTP 503"), causeOf(result));
    }

    @Test
    @DisplayName("Verify: an unreachable server is a failed attempt")
    void unreachableServerIsFailure() throws Exception {
        // Given
        NativeJavaGbFeatureRepository repository = repository(3);
        wireMock.stop();

        // When
        Object result = consumeSseStream(repository);

        // Then
        assertEquals("FAILED", outcomeOf(result));
    }

    @Test
    @DisplayName("Verify: failed attempts back off and stop once the retry policy is exhausted")
    void failedAttemptsBackOffUntilRetriesAreExhausted() throws Exception {
        // Given
        NativeJavaGbFeatureRepository repository = repository(3);
        Object failure = result("failed", "HTTP 503");

        // When / Then
        assertEquals(1000L, nextSseReconnectDelayMillis(repository, failure));
        assertEquals(2000L, nextSseReconnectDelayMillis(repository, failure));
        assertEquals(-1L, nextSseReconnectDelayMillis(repository, failure));
    }

    @Test
    @DisplayName("Verify: an opened stream that ends, cleanly or not, resets the failed attempt count")
    void openedStreamEndingResetsFailedAttempts() throws Exception {
        // Given
        NativeJavaGbFeatureRepository repository = repository(2);
        Object failure = result("failed", "HTTP 503");
        nextSseReconnectDelayMillis(repository, failure);

        // When
        long afterNormalClose = nextSseReconnectDelayMillis(repository, result("closedNormally"));
        nextSseReconnectDelayMillis(repository, failure);
        long afterInterruption = nextSseReconnectDelayMillis(repository, result("interrupted", "connection reset"));

        // Then
        assertEquals(1000L, afterNormalClose);
        assertEquals(1000L, afterInterruption);
        assertEquals(1000L, nextSseReconnectDelayMillis(repository, failure));
    }

    @Test
    @DisplayName("Verify: the reconnect delay after an opened stream ends is capped by maxDelay")
    void reconnectDelayAfterOpenedStreamIsCappedByMaxDelay() throws Exception {
        // Given
        NativeJavaGbFeatureRepository repository = repository(3, Duration.ofMinutes(1), Duration.ofSeconds(1));

        // When
        long afterNormalClose = nextSseReconnectDelayMillis(repository, result("closedNormally"));
        long afterInterruption = nextSseReconnectDelayMillis(repository, result("interrupted", "connection reset"));

        // Then
        assertEquals(1000L, afterNormalClose);
        assertEquals(1000L, afterInterruption);
    }

    @Test
    @DisplayName("Verify: without reconnect-on-failure the SSE loop stops after the first failed attempt")
    void sseLoopWithoutRetryStopsAfterFirstFailure() throws Exception {
        // Given
        stubStream(aResponse().withStatus(503));
        NativeJavaGbFeatureRepository repository = repository(3, Duration.ZERO);

        // When
        runSseLoop(repository, false);

        // Then
        wireMock.verify(1, getRequestedFor(urlPathMatching(STREAM_PATH)));
    }

    @Test
    @DisplayName("Verify: the SSE loop stops after the retry policy's attempts when every attempt fails")
    void sseLoopStopsAfterMaxAttempts() throws Exception {
        // Given
        stubStream(aResponse().withStatus(503));
        NativeJavaGbFeatureRepository repository = repository(2, Duration.ZERO);

        // When
        runSseLoop(repository, true);

        // Then
        wireMock.verify(2, getRequestedFor(urlPathMatching(STREAM_PATH)));
    }

    @Test
    @DisplayName("Verify: without reconnect-on-failure the SSE loop ends with the first stream")
    void sseLoopWithoutRetryEndsWithFirstStream() throws Exception {
        // Given
        stubStream(eventStream(": heartbeat\n\n"));
        NativeJavaGbFeatureRepository repository = repository(3, Duration.ZERO);

        // When
        runSseLoop(repository, false);

        // Then
        wireMock.verify(1, getRequestedFor(urlPathMatching(STREAM_PATH)));
    }

    @Test
    @DisplayName("Verify: the SSE loop does not connect after shutdown")
    void sseLoopDoesNotConnectAfterShutdown() throws Exception {
        // Given
        stubStream(eventStream(": heartbeat\n\n"));
        NativeJavaGbFeatureRepository repository = repository(3, Duration.ZERO);
        repository.shutdown();

        // When
        runSseLoop(repository, true);

        // Then
        wireMock.verify(0, getRequestedFor(urlPathMatching(STREAM_PATH)));
    }

    private NativeJavaGbFeatureRepository repository(int maxAttempts) {
        return repository(maxAttempts, Duration.ofSeconds(1));
    }

    private NativeJavaGbFeatureRepository repository(int maxAttempts, Duration initialDelay) {
        return repository(maxAttempts, initialDelay, Duration.ofSeconds(16));
    }

    private NativeJavaGbFeatureRepository repository(int maxAttempts, Duration initialDelay, Duration maxDelay) {
        return NativeJavaGbFeatureRepository.builder()
                .apiHost("http://localhost:" + wireMock.port())
                .clientKey(CLIENT_KEY)
                .refreshStrategy(FeatureRefreshStrategy.SERVER_SENT_EVENTS)
                .isCacheDisabled(true)
                .retryPolicy(new FeatureFetchRetryPolicy(maxAttempts, initialDelay, maxDelay))
                .build();
    }

    private void stubStream(ResponseDefinitionBuilder response) {
        wireMock.stubFor(get(urlPathMatching(STREAM_PATH)).willReturn(response));
    }

    private static ResponseDefinitionBuilder eventStream(String body) {
        return aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "text/event-stream")
                .withBody(body);
    }

    private static Object consumeSseStream(NativeJavaGbFeatureRepository repository) throws Exception {
        Method method = NativeJavaGbFeatureRepository.class.getDeclaredMethod("consumeSseStream");
        method.setAccessible(true);
        return method.invoke(repository);
    }

    private static long nextSseReconnectDelayMillis(NativeJavaGbFeatureRepository repository, Object result) throws Exception {
        Method method = NativeJavaGbFeatureRepository.class.getDeclaredMethod(
                "nextSseReconnectDelayMillis", Class.forName(RESULT_CLASS));
        method.setAccessible(true);
        return (long) method.invoke(repository, result);
    }

    private static void runSseLoop(NativeJavaGbFeatureRepository repository, boolean retryOnFailure) throws Exception {
        Method method = NativeJavaGbFeatureRepository.class.getDeclaredMethod("runSseLoop", Boolean.class);
        method.setAccessible(true);
        method.invoke(repository, retryOnFailure);
    }

    private static Object result(String factory, String... cause) throws Exception {
        Class<?> resultClass = Class.forName(RESULT_CLASS);
        Method method = cause.length == 0
                ? resultClass.getDeclaredMethod(factory)
                : resultClass.getDeclaredMethod(factory, String.class);
        method.setAccessible(true);
        return cause.length == 0 ? method.invoke(null) : method.invoke(null, cause[0]);
    }

    private static String outcomeOf(Object result) throws Exception {
        Method method = result.getClass().getDeclaredMethod("getOutcome");
        method.setAccessible(true);
        return ((Enum<?>) method.invoke(result)).name();
    }

    private static String causeOf(Object result) throws Exception {
        Method method = result.getClass().getDeclaredMethod("getCause");
        method.setAccessible(true);
        return (String) method.invoke(result);
    }
}
