package growthbook.sdk.java.repository;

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
import okio.Timeout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Checks that a features response's ETag is cached only together with the body it was issued for.
 * Responses come from an interceptor, so no network and no timing are involved.
 */
class GBFeaturesRepositoryETagTest {

    private static final String CLIENT_KEY = "sdk-etag";
    private static final String ETAG = "\"v1\"";
    private static final String FEATURES = "{\"features\":{\"flag\":{\"defaultValue\":true}}}";
    private static final FeatureFetchRetryPolicy SINGLE_ATTEMPT =
            new FeatureFetchRetryPolicy(1, Duration.ZERO, Duration.ZERO);

    private final List<String> sentETags = new ArrayList<>();
    private GBFeaturesRepository repository;

    @BeforeEach
    void setUp() {
        GBFeaturesRepository.clearSharedPayloadState();
    }

    @AfterEach
    void tearDown() {
        if (repository != null) {
            repository.shutdown();
        }
        GBFeaturesRepository.clearSharedPayloadState();
    }

    @Test
    @DisplayName("Verify: a features body that fails to read does not cache its ETag")
    void failedBodyReadDoesNotCacheETag() throws FeatureFetchException {
        // Given a first response that carries an ETag and a body that fails mid-read
        repository = sharedRepository(client(new FailingBody()));
        assertThrows(FeatureFetchException.class, repository::fetchFeatures);

        // When the repository fetches again
        repository.fetchFeatures();

        // Then the second request presented no ETag, so it could not be answered with a 304
        assertEquals(2, sentETags.size());
        assertNull(sentETags.get(1));
    }

    @Test
    @DisplayName("Verify: an applied features body caches its ETag for the next request")
    void appliedBodyCachesETag() throws FeatureFetchException {
        // Given a first response that carries an ETag and a readable body
        repository = sharedRepository(client(null));
        repository.fetchFeatures();

        // When the repository fetches again
        repository.fetchFeatures();

        // Then the second request presented that ETag
        assertEquals(ETAG, sentETags.get(1));
    }

    private OkHttpClient client(ResponseBody firstBody) {
        return new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    sentETags.add(request.header("If-None-Match"));
                    ResponseBody body = sentETags.size() == 1 && firstBody != null
                            ? firstBody
                            : ResponseBody.create(FEATURES, MediaType.get("application/json"));
                    return new Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("ETag", ETAG)
                            .body(body)
                            .build();
                })
                .build();
    }

    private static GBFeaturesRepository sharedRepository(OkHttpClient client) {
        return GBFeaturesRepository.builder()
                .apiHost("http://localhost")
                .clientKey(CLIENT_KEY)
                .isCacheDisabled(true)
                .retryPolicy(SINGLE_ATTEMPT)
                .sharedCacheEnabled(true)
                .okHttpClient(client)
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
                public Timeout timeout() {
                    return Timeout.NONE;
                }

                @Override
                public void close() {
                }
            });
        }
    }
}
