package growthbook.sdk.java.remoteeval;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import growthbook.sdk.java.GrowthBook;
import growthbook.sdk.java.model.GBContext;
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
 * forced rule, are recorded by {@link GrowthBook#getAllResults()} with no tracking callback
 * configured. {@code GrowthBookClient} has no {@code getAllResults()}: it serves every user.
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
    @DisplayName("Verify: GrowthBook records remote-eval tracks in getAllResults without a tracking callback")
    void growthBookRecordsRemoteEvalTracks() {
        // Given
        stubRemoteEval(TRACK_RESPONSE);
        GrowthBook growthBook = remoteEvalGrowthBook();

        // When
        boolean on = growthBook.isOn("remote-feature");

        // Then
        assertTrue(on);
        assertEquals(1, growthBook.getAllResults().get("track-exp").getVariationId());
        growthBook.destroy();
    }

    @Test
    @DisplayName("Verify: GrowthBook does not record malformed remote-eval tracks")
    void growthBookSkipsMalformedRemoteEvalTracks() {
        // Given
        stubRemoteEval(MALFORMED_TRACK_RESPONSE);
        GrowthBook growthBook = remoteEvalGrowthBook();

        // When
        boolean on = growthBook.isOn("remote-feature");

        // Then
        assertTrue(on);
        assertTrue(growthBook.getAllResults().isEmpty());
        growthBook.destroy();
    }

    private void stubRemoteEval(String body) {
        wireMock.stubFor(post(urlPathEqualTo("/api/eval/" + CLIENT_KEY))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)));
    }

    private GrowthBook remoteEvalGrowthBook() {
        return new GrowthBook(GBContext.builder()
                .apiHost(wireMock.baseUrl())
                .clientKey(CLIENT_KEY)
                .remoteEval(true)
                .attributesJson("{\"id\":\"user-1\"}")
                .build());
    }
}
