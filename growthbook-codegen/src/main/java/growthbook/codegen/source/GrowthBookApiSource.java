package growthbook.codegen.source;

import growthbook.codegen.constants.Messages;
import growthbook.codegen.exception.CodegenException;
import growthbook.codegen.model.FeatureDefinition;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * {@link FeatureDefinitionSource} backed by the GrowthBook REST API
 * ({@code GET /api/v1/features}), following limit/offset pagination until
 * the response reports {@code hasMore=false}. Transient failures (HTTP 429,
 * 5xx, I/O errors) are retried with exponential backoff. Features repeated
 * across pages (the list can shift mid-fetch) are de-duplicated by id.
 *
 * <p>The API key is only ever sent as the {@code Authorization} header;
 * it must never appear in error messages or logs. Redirects are not followed
 * so the token cannot leak to a host other than the configured API host.
 *
 * <p>An instance keeps no state between fetches and can be shared between threads, provided the
 * {@link Sleeper} passed to it is thread-safe; the default one is.
 */
public final class GrowthBookApiSource implements FeatureDefinitionSource {

    private static final int PAGE_SIZE = 100;
    private static final int TIMEOUT_SECONDS = 30;
    private static final int CALL_TIMEOUT_SECONDS = 60;
    private static final int MAX_ATTEMPTS = 3;
    private static final long RETRY_BASE_DELAY_MS = 250;
    private static final long RETRY_MAX_DELAY_MS = 30_000;

    private final HttpUrl apiHost;
    private final String apiKey;
    private final String project;
    private final Sleeper sleeper;
    private final OkHttpClient client;

    /**
     * @param apiHost base URL of the GrowthBook API, e.g. {@code https://api.growthbook.io};
     *                already parsed and validated by the caller; must not be null
     * @param apiKey  secret API token, sent as a Bearer token; surrounding whitespace is ignored;
     *                must not be null
     * @param project optional GrowthBook project id filter, may be null
     */
    public GrowthBookApiSource(HttpUrl apiHost, String apiKey, String project) {
        this(apiHost, apiKey, project, Sleeper.SYSTEM);
    }

    /**
     * Wiring constructor that also takes the {@link Sleeper} used between retry
     * attempts, so backoff behavior can be tested without real time passing.
     *
     * @param sleeper called on the fetching thread; must not be null, and must be thread-safe if this
     *                instance is shared between threads
     */
    public GrowthBookApiSource(HttpUrl apiHost, String apiKey, String project, Sleeper sleeper) {
        this.apiHost = Objects.requireNonNull(apiHost, "apiHost must not be null");
        this.apiKey = Objects.requireNonNull(apiKey, "apiKey must not be null").trim();
        this.project = project;
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper must not be null");
        this.client = new OkHttpClient.Builder()
                .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                // fetchPage owns the retries: OkHttp would otherwise repeat a failed request on the
                // host's other addresses, beyond MAX_ATTEMPTS and without a delay
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .followSslRedirects(false)
                .build();
    }

    @Override
    public List<FeatureDefinition> fetchFeatures() {
        Map<String, FeatureDefinition> byKey = new LinkedHashMap<>();
        int offset = 0;
        while (true) {
            FeaturePage page = fetchPage(offset);
            for (FeatureDefinition feature : page.features) {
                byKey.put(feature.getKey(), feature);
            }
            if (!page.hasMore) {
                return new ArrayList<>(byKey.values());
            }
            int next = page.nextOffset != null ? page.nextOffset : offset + PAGE_SIZE;
            if (next <= offset) {
                throw new CodegenException(Messages.paginationStuck(offset));
            }
            offset = next;
        }
    }

    private FeaturePage fetchPage(int offset) {
        HttpUrl url = buildPageUrl(offset);
        Request request = authorizedRequest(url);
        for (int attempt = 1; ; attempt++) {
            long retryDelayMs;
            try (Response response = client.newCall(request).execute()) {
                int code = response.code();
                if (code == HttpURLConnection.HTTP_UNAUTHORIZED || code == HttpURLConnection.HTTP_FORBIDDEN) {
                    throw new CodegenException(Messages.authenticationFailed(code));
                }
                if (code >= 300 && code < 400) {
                    throw new CodegenException(Messages.unexpectedRedirect(code));
                }
                if (response.isSuccessful()) {
                    ResponseBody body = response.body();
                    if (body == null) {
                        throw new CodegenException(Messages.emptyApiResponse(url.encodedPath()));
                    }
                    return FeaturePageParser.parse(body.string());
                }
                if (!isRetryable(code) || attempt == MAX_ATTEMPTS) {
                    throw new CodegenException(Messages.apiRequestFailed(code, url.encodedPath()));
                }
                retryDelayMs = retryDelayMs(attempt, response.header("Retry-After"));
            } catch (IOException e) {
                if (attempt == MAX_ATTEMPTS) {
                    throw new CodegenException(Messages.apiUnreachable(apiHost.toString(), e.getMessage()));
                }
                retryDelayMs = retryDelayMs(attempt, null);
            }
            sleep(retryDelayMs);
        }
    }

    private Request authorizedRequest(HttpUrl url) {
        try {
            return new Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer " + apiKey)
                    .build();
        } catch (IllegalArgumentException e) {
            throw new CodegenException(Messages.invalidApiKey());
        }
    }

    private static boolean isRetryable(int code) {
        return code == 429 || code >= 500;
    }

    private static long retryDelayMs(int attempt, String retryAfterHeader) {
        if (retryAfterHeader != null) {
            try {
                long seconds = Long.parseLong(retryAfterHeader.trim());
                if (seconds >= 0) {
                    return Math.min(seconds, RETRY_MAX_DELAY_MS / 1000) * 1000;
                }
            } catch (NumberFormatException e) {
                // Retry-After may be an HTTP date; fall back to exponential backoff
            }
        }
        return RETRY_BASE_DELAY_MS << (attempt - 1);
    }

    private void sleep(long millis) {
        try {
            sleeper.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CodegenException(Messages.interruptedWhileRetrying());
        }
    }

    private HttpUrl buildPageUrl(int offset) {
        HttpUrl.Builder urlBuilder = apiHost.newBuilder()
                .addPathSegments("api/v1/features")
                .addQueryParameter("limit", String.valueOf(PAGE_SIZE))
                .addQueryParameter("offset", String.valueOf(offset));
        if (project != null) {
            urlBuilder.addQueryParameter("projectId", project);
        }
        return urlBuilder.build();
    }
}
