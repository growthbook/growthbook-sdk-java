package growthbook.sdk.java;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import growthbook.sdk.java.model.FeatureResult;
import growthbook.sdk.java.model.FeatureResultSource;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.multiusermode.util.TransformationUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that a {@link GrowthBook} evaluates the features and saved groups its {@link GBContext}
 * holds at evaluation time, not the ones it held when the instance was built.
 */
class GrowthBookContextFeatureUpdateTest {

    private static final String FLAG = "dynamic-flag";
    private static final String USER = "{\"id\":\"user-1\"}";

    private WireMockServer server;

    @BeforeEach
    void startServer() {
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop();
    }

    @Test
    @DisplayName("Verify: features set with setFeaturesJson after construction are evaluated")
    void setFeaturesJsonIsSeen() {
        // Given
        GBContext context = GBContext.builder().featuresJson(flag(false)).build();
        GrowthBook growthBook = new GrowthBook(context);
        assertFalse(growthBook.isOn(FLAG));

        // When
        context.setFeaturesJson(flag(true));

        // Then
        assertTrue(growthBook.isOn(FLAG));
    }

    @Test
    @DisplayName("Verify: features set with setFeatures after construction are evaluated")
    void setFeaturesIsSeen() {
        // Given
        GBContext context = GBContext.builder().featuresJson(flag(false)).build();
        GrowthBook growthBook = new GrowthBook(context);
        assertFalse(growthBook.isOn(FLAG));

        // When
        context.setFeatures(TransformationUtil.transformFeatures(flag(true)));

        // Then
        assertTrue(growthBook.isOn(FLAG));
    }

    @Test
    @DisplayName("Verify: a feature removed from the context becomes unknown")
    void removedFeatureBecomesUnknown() {
        // Given
        GBContext context = GBContext.builder().featuresJson(flag(true)).build();
        GrowthBook growthBook = new GrowthBook(context);
        assertTrue(growthBook.isOn(FLAG));

        // When
        context.setFeaturesJson("{}");
        FeatureResult<Object> result = growthBook.evalFeature(FLAG, Object.class);

        // Then
        assertEquals(FeatureResultSource.UNKNOWN_FEATURE, result.getSource());
    }

    @Test
    @DisplayName("Verify: saved groups set after construction are used by conditions")
    void setSavedGroupsIsSeen() {
        // Given
        String features = "{\"" + FLAG + "\":{\"defaultValue\":false,\"rules\":["
                + "{\"condition\":{\"id\":{\"$inGroup\":\"beta\"}},\"force\":true}]}}";
        GBContext context = GBContext.builder()
                .featuresJson(features)
                .attributesJson(USER)
                .savedGroups(json("{\"beta\":[\"user-2\"]}"))
                .build();
        GrowthBook growthBook = new GrowthBook(context);
        assertFalse(growthBook.isOn(FLAG));

        // When
        context.setSavedGroups(json("{\"beta\":[\"user-1\"]}"));

        // Then
        assertTrue(growthBook.isOn(FLAG));
    }

    @Test
    @DisplayName("Verify: with remote evaluation, context features do not replace the remote result")
    void remoteEvalKeepsRemoteFeatures() {
        // Given
        server.stubFor(post(urlPathEqualTo("/api/eval/sdk-test"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"features\":" + flag(true) + "}")));
        GBContext context = GBContext.builder()
                .apiHost(server.baseUrl())
                .clientKey("sdk-test")
                .remoteEval(true)
                .attributesJson(USER)
                .build();
        GrowthBook growthBook = new GrowthBook(context);
        try {
            assertTrue(growthBook.isOn(FLAG));

            // When
            context.setFeaturesJson(flag(false));

            // Then
            assertTrue(growthBook.isOn(FLAG));
        } finally {
            growthBook.destroy();
        }
    }

    private static String flag(boolean value) {
        return "{\"" + FLAG + "\":{\"defaultValue\":" + value + "}}";
    }

    private static JsonObject json(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }
}
