package growthbook.sdk.java.repository;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import growthbook.sdk.java.exception.FeatureFetchException;
import growthbook.sdk.java.retry.FeatureFetchRetryPolicy;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.Okio;
import okio.Source;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Exercises {@code requestTimeout} against a real HTTP server whose features body arrives slowly, in
 * chunks spaced closer than the read timeout, so only the whole-call timeout can cut it. These two
 * tests need real time by nature; the ETag guard is checked with a body that fails to read instead.
 */
class GBFeaturesRepositoryTimeoutBehaviourTest {

    private static final String CLIENT_KEY = "sdk-timeout-behaviour";
    private static final String FEATURES_PATH = "/api/features/" + CLIENT_KEY;
    private static final String FEATURES = "{\"features\":{\"flag\":{\"defaultValue\":true}}}";
    private static final String FEATURES_JSON = "{\"flag\":{\"defaultValue\":true}}";
    private static final FeatureFetchRetryPolicy SINGLE_ATTEMPT =
            new FeatureFetchRetryPolicy(1, Duration.ZERO, Duration.ZERO);

    /** Four chunks over 1.2 s: 400 ms apart, well under the 1 s read timeout below. */
    private static final int CHUNKS = 4;
    private static final int SLOW_BODY_MILLIS = 1_200;
    private static final Duration REQUEST_TIMEOUT = Duration.ofMillis(1_000);

    private WireMockServer wireMock;

    @BeforeEach
    void startServer() {
        wireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wireMock.start();
    }

    @AfterEach
    void stopServer() {
        wireMock.stop();
    }

    @Test
    @Timeout(10)
    @DisplayName("An explicit requestTimeout cuts a features body that keeps trickling in")
    void requestTimeoutCutsSlowBody() {
        // Given
        stubSlowBody();
        GBFeaturesRepository subject = repository(REQUEST_TIMEOUT);

        // When & Then
        assertThrows(FeatureFetchException.class, subject::fetchFeatures);
        subject.shutdown();
    }

    @Test
    @Timeout(10)
    @DisplayName("Without requestTimeout a slow but steady features body is read to the end, as before")
    void unsetRequestTimeoutWaitsForSlowBody() throws FeatureFetchException {
        // Given
        stubSlowBody();
        GBFeaturesRepository subject = repository(null);

        // When
        subject.fetchFeatures();

        // Then
        assertEquals(FEATURES_JSON, subject.getFeaturesJson());
        subject.shutdown();
    }

    @Test
    @DisplayName("A features body that fails to read does not cache its ETag, so the retry is not a 304 for unstored features")
    void failedBodyReadDoesNotCacheETag() throws FeatureFetchException {
        // Given: the first response carries an ETag and a body that fails mid-read; a later request
        // presenting that ETag would get a 304.
        AtomicInteger calls = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    Response.Builder response = new Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .message("OK")
                            .header("ETag", "\"v1\"");
                    if (calls.getAndIncrement() == 0) {
                        return response.code(200).body(new FailingBody()).build();
                    }
                    if ("\"v1\"".equals(request.header("If-None-Match"))) {
                        return response.code(304).body(ResponseBody.create("", null)).build();
                    }
                    return response.code(200)
                            .body(ResponseBody.create(FEATURES, MediaType.get("application/json")))
                            .build();
                })
                .build();
        GBFeaturesRepository subject = GBFeaturesRepository.builder()
                .apiHost("http://localhost")
                .clientKey(CLIENT_KEY)
                .isCacheDisabled(true)
                .retryPolicy(SINGLE_ATTEMPT)
                .okHttpClient(client)
                .build();
        assertThrows(FeatureFetchException.class, subject::fetchFeatures);

        // When
        subject.fetchFeatures();

        // Then: the features were fetched again rather than "not modified" into an empty state
        assertEquals(FEATURES_JSON, subject.getFeaturesJson());
        subject.shutdown();
    }

    private void stubSlowBody() {
        wireMock.stubFor(get(urlPathMatching(FEATURES_PATH))
                .willReturn(aResponse().withStatus(200).withBody(FEATURES)
                        .withChunkedDribbleDelay(CHUNKS, SLOW_BODY_MILLIS)));
    }

    private GBFeaturesRepository repository(Duration requestTimeout) {
        return GBFeaturesRepository.builder()
                .apiHost("http://localhost:" + wireMock.port())
                .clientKey(CLIENT_KEY)
                .isCacheDisabled(true)
                .retryPolicy(SINGLE_ATTEMPT)
                .requestTimeout(requestTimeout)
                .build();
    }

    /** A response body whose read fails, as when the connection drops mid-body. */
    private static final class FailingBody extends ResponseBody {
        @Override
        public MediaType contentType() {
            return MediaType.get("application/json");
        }

        @Override
        public long contentLength() {
            return -1;
        }

        @Override
        public BufferedSource source() {
            return Okio.buffer(new Source() {
                @Override
                public long read(Buffer sink, long byteCount) throws IOException {
                    throw new IOException("connection dropped mid-body");
                }

                @Override
                public okio.Timeout timeout() {
                    return okio.Timeout.NONE;
                }

                @Override
                public void close() {
                }
            });
        }
    }
}
