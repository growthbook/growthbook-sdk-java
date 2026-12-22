package growthbook.sdk.java.interleave;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.google.gson.JsonObject;
import growthbook.sdk.java.exception.FeatureFetchException;
import growthbook.sdk.java.model.InterleavingDefinition;
import growthbook.sdk.java.multiusermode.GrowthBookClient;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import growthbook.sdk.java.remoteeval.RemoteEvalResponseParser;
import growthbook.sdk.java.repository.FeatureSnapshot;
import growthbook.sdk.java.repository.GBFeaturesRepository;
import growthbook.sdk.java.repository.NativeJavaGbFeatureRepository;
import growthbook.sdk.java.repository.RefreshMode;
import growthbook.sdk.java.stickyBucketing.StickyBucketService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Map;
import java.util.Set;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * How interleaving experiments get from the API response to {@code interleave}.
 */
class InterleavingsPayloadTest {

    private static final byte[] KEY_BYTES = new byte[16];
    private static final String KEY = Base64.getEncoder().encodeToString(KEY_BYTES);
    private static final String FEATURES =
            "{\"$interleave:search\": {\"defaultValue\": \"control\", \"rules\": [{\"force\": {\"interleave\": true}}]}}";
    private static final String INTERLEAVINGS =
            "{\"search\": {\"trackingKey\": \"tk\", \"hashAttribute\": \"id\", \"seed\": \"s\", \"variations\": ["
                    + "{\"key\": \"control\", \"config\": {\"v\": 1}}, {\"key\": \"treatment\", \"config\": {\"v\": 2}}]}}";
    private static final Set<String> SEARCH = Collections.singleton("search");

    private WireMockServer server;

    @BeforeEach
    void startServer() {
        server = new WireMockServer(options().dynamicPort());
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop();
    }

    @Test
    @DisplayName("Verify: both repositories read plain and encrypted interleavings")
    void repositoriesReadInterleavings() throws Exception {
        // Given
        String plain = "{\"features\": " + FEATURES + ", \"interleavings\": " + INTERLEAVINGS + "}";
        String encrypted = "{\"encryptedFeatures\": \"" + encrypt(FEATURES)
                + "\", \"encryptedInterleavings\": \"" + encrypt(INTERLEAVINGS) + "\"}";

        // When / Then
        assertEquals(SEARCH, fetchParsed(plain, null).keySet());
        assertEquals(SEARCH, fetchParsed(encrypted, KEY).keySet());
        assertEquals(SEARCH, fetchNative(plain, null).getParsedInterleavings().keySet());
        assertEquals(SEARCH, fetchNative(encrypted, KEY).getParsedInterleavings().keySet());
    }

    @Test
    @DisplayName("Verify: interleavings that can't be decrypted don't block the features")
    void undecryptableInterleavingsKeepFeatures() throws Exception {
        for (String bad : Arrays.asList("garbage", ".", encrypt("[]"), encrypt("null"))) {
            // Given
            String body = "{\"encryptedFeatures\": \"" + encrypt(FEATURES)
                    + "\", \"encryptedInterleavings\": \"" + bad + "\"}";

            // When / Then
            assertTrue(fetchParsed(body, KEY).isEmpty(), "encryptedInterleavings: " + bad);
            assertEquals("", fetchNative(body, KEY).getInterleavingsJson(), "encryptedInterleavings: " + bad);
        }
    }

    @Test
    @DisplayName("Verify: a refresh that only changes interleavings reaches the client, and one without them clears them")
    void clientFollowsRefreshes() {
        // Given
        stubFeatures("{\"features\": " + FEATURES + "}");
        GrowthBookClient client = new GrowthBookClient(clientOptions().build());
        try {
            assertTrue(client.initialize());
            assertEquals(InterleaveReason.NO_EXPERIMENT, interleave(client).getReason());

            // When
            stubFeatures("{\"features\": " + FEATURES + ", \"interleavings\": " + INTERLEAVINGS + "}");
            client.refreshFeatures(RefreshMode.FORCE);

            // Then
            assertTrue(interleave(client).isInExperiment());
            assertEquals(SEARCH, client.getInterleaveRankers(JsonObject.class).keySet());
            assertEquals(2, client.getInterleaveRankersForKey("search", JsonObject.class).size());
            assertEquals(SEARCH, client.reducePayload(null).getAsJsonObject("interleavings").keySet());

            // When
            stubFeatures("{\"features\": " + FEATURES + "}");
            client.refreshFeatures(RefreshMode.FORCE);

            // Then
            assertEquals(InterleaveReason.NO_EXPERIMENT, interleave(client).getReason());
            assertFalse(client.reducePayload(null).has("interleavings"));
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: a native repository's snapshot is empty before the first fetch")
    void nativeSnapshotStartsEmpty() {
        // Given
        NativeJavaGbFeatureRepository repository = NativeJavaGbFeatureRepository.builder()
                .apiHost(server.baseUrl()).clientKey("sdk-test").isCacheDisabled(true).build();

        // When / Then
        assertTrue(repository.getFeatureSnapshot().getParsedFeatures().isEmpty());
        assertTrue(repository.getFeatureSnapshot().getParsedInterleavings().isEmpty());
        repository.shutdown();
    }

    @Test
    @DisplayName("Verify: a disabled call serves the first ranker without reading sticky buckets")
    void disabledCallSkipsStickyBuckets() {
        // Given
        stubFeatures("{\"features\": " + FEATURES + ", \"interleavings\": " + INTERLEAVINGS + "}");
        StickyBucketService stickyBuckets = mock(StickyBucketService.class);
        GrowthBookClient client = new GrowthBookClient(clientOptions()
                .stickyBucketService(stickyBuckets)
                .stickyBucketIdentifierAttributes(Collections.singletonList("id"))
                .build());
        try {
            assertTrue(client.initialize());

            // When
            InterleaveResult<String> result = interleave(client, false);

            // Then
            assertEquals(InterleaveReason.DISABLED, result.getReason());
            assertEquals("control", result.getVariation());
            verifyNoInteractions(stickyBuckets);
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: a client that hasn't loaded a payload serves the fallback config")
    void clientServesFallbackBeforeInitialization() {
        // Given
        GrowthBookClient client = new GrowthBookClient(clientOptions().build());

        // When / Then
        assertEquals(InterleaveReason.NO_EXPERIMENT, interleave(client).getReason());
        assertTrue(client.getInterleaveRankers(JsonObject.class).isEmpty());
        client.shutdown();
    }

    @Test
    @DisplayName("Verify: remote evaluation interleaves when the response carries the experiment")
    void remoteEvalInterleaves() {
        // Given
        server.stubFor(post(urlPathMatching("/api/eval/.*")).willReturn(okJson(
                "{\"features\": {\"$interleave:search\": {\"defaultValue\": {\"interleave\": true}}},"
                        + " \"interleavings\": " + INTERLEAVINGS + "}")));
        GrowthBookClient client = new GrowthBookClient(clientOptions().remoteEval(true).build());
        try {
            assertTrue(client.initialize());

            // When / Then
            assertTrue(interleave(client).isInExperiment());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: a remote response without interleavings has none")
    void remoteResponseWithoutInterleavings() throws FeatureFetchException {
        assertTrue(new RemoteEvalResponseParser().parse("{\"features\": {}}").getInterleavings().isEmpty());
        assertTrue(new RemoteEvalResponseParser().parse("{\"features\": {}, \"interleavings\": 1}").getInterleavings().isEmpty());
    }

    private Options.OptionsBuilder clientOptions() {
        return Options.builder().apiHost(server.baseUrl()).clientKey("sdk-test").isCacheDisabled(true)
                .interleaveExposureCallback(exposure -> { });
    }

    private static InterleaveResult<String> interleave(GrowthBookClient client) {
        return interleave(client, true);
    }

    private static InterleaveResult<String> interleave(GrowthBookClient client, boolean enabled) {
        JsonObject attributes = new JsonObject();
        attributes.addProperty("id", "u1");
        return client.interleave(InterleaveOptions.<String, JsonObject>builder()
                .key("search")
                .configClass(JsonObject.class)
                .getList(config -> Arrays.asList("a", "b"))
                .fallbackConfig(new JsonObject())
                .enabled(enabled)
                .build(), UserContext.builder().attributes(attributes).build());
    }

    private void stubFeatures(String body) {
        server.stubFor(get(urlPathEqualTo("/api/features/sdk-test")).willReturn(okJson(body)));
    }

    private Map<String, InterleavingDefinition> fetchParsed(String body, String key) throws FeatureFetchException {
        stubFeatures(body);
        GBFeaturesRepository repository = GBFeaturesRepository.builder()
                .apiHost(server.baseUrl()).clientKey("sdk-test").decryptionKey(key).isCacheDisabled(true).build();
        try {
            repository.initialize();
            assertEquals(Collections.singleton("$interleave:search"),
                    repository.getFeatureSnapshot().getParsedFeatures().keySet());
            return repository.getFeatureSnapshot().getParsedInterleavings();
        } finally {
            repository.shutdown();
        }
    }

    private FeatureSnapshot fetchNative(String body, String key) throws FeatureFetchException {
        stubFeatures(body);
        NativeJavaGbFeatureRepository repository = NativeJavaGbFeatureRepository.builder()
                .apiHost(server.baseUrl()).clientKey("sdk-test").encryptionKey(key).isCacheDisabled(true).build();
        try {
            repository.initialize();
            FeatureSnapshot snapshot = repository.getFeatureSnapshot();
            assertEquals(Collections.singleton("$interleave:search"), snapshot.getParsedFeatures().keySet());
            assertEquals(repository.getFeaturesJson(), snapshot.getFeaturesJson());
            assertEquals(repository.getSavedGroupsJson(), snapshot.getSavedGroupsJson());
            return snapshot;
        } finally {
            repository.shutdown();
        }
    }

    private static String encrypt(String json) throws Exception {
        byte[] iv = new byte[16];
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(KEY_BYTES, "AES"), new IvParameterSpec(iv));
        return Base64.getEncoder().encodeToString(iv) + "."
                + Base64.getEncoder().encodeToString(cipher.doFinal(json.getBytes(StandardCharsets.UTF_8)));
    }
}
