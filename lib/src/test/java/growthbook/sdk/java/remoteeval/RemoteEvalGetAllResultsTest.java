package growthbook.sdk.java.remoteeval;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.google.gson.JsonObject;
import growthbook.sdk.java.GrowthBook;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.multiusermode.GrowthBookClient;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that experiments assigned by remote evaluation, which arrive as {@code tracks} on a
 * forced rule, are recorded by {@code getAllResults()} on both facades, with no tracking callback
 * configured.
 */
class RemoteEvalGetAllResultsTest {

    private static final String CLIENT_KEY = "sdk-test";
    private static final String TRACK_RESPONSE =
            "{\"features\":{\"remote-feature\":{\"defaultValue\":false,\"rules\":[{\"force\":true,\"tracks\":[{"
                    + "\"experiment\":{\"key\":\"track-exp\",\"variations\":[false,true]},"
                    + "\"result\":{\"variationId\":1,\"inExperiment\":true,\"value\":true,\"hashUsed\":true,"
                    + "\"hashAttribute\":\"id\",\"hashValue\":\"user-1\",\"featureId\":\"remote-feature\",\"key\":\"1\"}"
                    + "}]}]}},\"savedGroups\":{}}";
    private static final String MALFORMED_TRACK_RESPONSE =
            "{\"features\":{\"remote-feature\":{\"rules\":[{\"force\":true,\"tracks\":[{}]}]}},\"savedGroups\":{}}";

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
    @DisplayName("Verify: GrowthBookClient records remote-eval tracks in getAllResults without a tracking callback")
    void clientRecordsRemoteEvalTracks() {
        // Given
        stubRemoteEval(TRACK_RESPONSE);
        GrowthBookClient client = new GrowthBookClient(remoteEvalOptions());
        assertTrue(client.initialize());

        // When
        boolean on = client.isOn("remote-feature", user("user-1"));

        // Then
        assertTrue(on);
        ExperimentResult<?> recorded = client.getAllResults().get("track-exp");
        assertEquals(1, recorded.getVariationId());
        assertTrue(recorded.getInExperiment());
        client.shutdown();
    }

    @Test
    @DisplayName("Verify: GrowthBookClient does not record malformed remote-eval tracks")
    void clientSkipsMalformedRemoteEvalTracks() {
        // Given
        stubRemoteEval(MALFORMED_TRACK_RESPONSE);
        GrowthBookClient client = new GrowthBookClient(remoteEvalOptions());
        assertTrue(client.initialize());

        // When
        boolean on = client.isOn("remote-feature", user("user-1"));

        // Then
        assertTrue(on);
        assertTrue(client.getAllResults().isEmpty());
        client.shutdown();
    }

    @Test
    @DisplayName("Verify: GrowthBook records remote-eval tracks in getAllResults without a tracking callback")
    void growthBookRecordsRemoteEvalTracks() {
        // Given
        stubRemoteEval(TRACK_RESPONSE);
        GrowthBook growthBook = new GrowthBook(GBContext.builder()
                .apiHost(wireMock.baseUrl())
                .clientKey(CLIENT_KEY)
                .remoteEval(true)
                .attributesJson("{\"id\":\"user-1\"}")
                .build());

        // When
        boolean on = growthBook.isOn("remote-feature");

        // Then
        assertTrue(on);
        assertEquals(1, growthBook.getAllResults().get("track-exp").getVariationId());
        growthBook.destroy();
    }

    private void stubRemoteEval(String body) {
        wireMock.stubFor(post(urlPathEqualTo("/api/eval/" + CLIENT_KEY))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)));
    }

    private Options remoteEvalOptions() {
        return Options.builder()
                .apiHost(wireMock.baseUrl())
                .clientKey(CLIENT_KEY)
                .remoteEval(true)
                .build();
    }

    private static UserContext user(String id) {
        JsonObject attributes = new JsonObject();
        attributes.addProperty("id", id);
        return UserContext.builder().attributes(attributes).build();
    }
}
