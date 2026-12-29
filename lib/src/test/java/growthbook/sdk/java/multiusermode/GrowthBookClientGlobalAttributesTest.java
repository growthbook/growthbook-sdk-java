package growthbook.sdk.java.multiusermode;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import growthbook.sdk.java.model.HttpHeaders;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GrowthBookClientGlobalAttributesTest {

    private static final String CLIENT_KEY = "sdk-test";
    private static final String FEATURES_PATH = "/api/features/" + CLIENT_KEY;
    private static final String EVAL_PATH = "/api/eval/" + CLIENT_KEY;

    private static final String COMBO_FEATURE =
            "{\"features\":{\"combo\":{\"defaultValue\":false,"
                    + "\"rules\":[{\"condition\":{\"id\":\"1\",\"plan\":\"pro\"},\"force\":true}]}}}";

    private static final String REMOTE_FEATURE =
            "{\"features\":{\"remote-feature\":{\"defaultValue\":true}},\"savedGroups\":{}}";

    private WireMockServer wireMock;
    private GrowthBookClient client;

    @BeforeEach
    void startServer() {
        wireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wireMock.start();
    }

    @AfterEach
    void stopServer() {
        if (client != null) {
            client.shutdown();
        }
        wireMock.stop();
    }

    @Test
    @DisplayName("setGlobalAttributes followed by updateGlobalAttributes exposes both attributes to evaluation")
    void setThenUpdateEvaluationSeesBothAttributes() {
        startLocalEvalClient();
        UserContext user = UserContext.builder().build();

        client.setGlobalAttributes("{\"id\":\"1\"}");
        assertFalse(client.isOn("combo", user));

        client.updateGlobalAttributes("{\"plan\":\"pro\"}");
        assertTrue(client.isOn("combo", user));
    }

    @Test
    @DisplayName("updateGlobalAttributes preserves previously set keys (no silent loss)")
    void updatePreservesPreviouslySetKeys() {
        startLocalEvalClient();

        client.setGlobalAttributes("{\"id\":\"1\",\"plan\":\"pro\"}");
        client.updateGlobalAttributes("{\"country\":\"UA\"}");

        assertTrue(client.isOn("combo", UserContext.builder().build()));
    }

    @Test
    @DisplayName("In remote-eval mode, updateGlobalAttributes invalidates the response cache so the next evaluation refetches")
    void remoteEvalUpdateInvalidatesCache() {
        startRemoteEvalClient();
        UserContext user = UserContext.builder().attributesJson("{\"id\":\"1\"}").build();

        assertTrue(client.isOn("remote-feature", user));
        client.isOn("remote-feature", user);
        wireMock.verify(1, postRequestedFor(urlPathEqualTo(EVAL_PATH)));

        client.updateGlobalAttributes("{\"plan\":\"pro\"}");
        client.isOn("remote-feature", user);

        wireMock.verify(2, postRequestedFor(urlPathEqualTo(EVAL_PATH)));
        wireMock.verify(1, postRequestedFor(urlPathEqualTo(EVAL_PATH))
                .withRequestBody(matchingJsonPath("$.attributes.id", equalTo("1")))
                .withRequestBody(matchingJsonPath("$.attributes.plan", equalTo("pro"))));
    }

    @Test
    @DisplayName("In remote-eval mode, an update with nothing to merge keeps the cached response")
    void remoteEvalNoOpUpdateKeepsCache() {
        startRemoteEvalClient();
        UserContext user = UserContext.builder().attributesJson("{\"id\":\"1\"}").build();
        client.isOn("remote-feature", user);

        client.updateGlobalAttributes((String) null);
        client.updateGlobalAttributes("not-json{");
        client.updateGlobalAttributes("{}");
        client.isOn("remote-feature", user);

        wireMock.verify(1, postRequestedFor(urlPathEqualTo(EVAL_PATH)));
    }

    private void startLocalEvalClient() {
        wireMock.stubFor(get(urlPathEqualTo(FEATURES_PATH)).willReturn(aResponse()
                .withStatus(200)
                .withHeader(HttpHeaders.X_SSE_SUPPORT.getHeader(), "enabled")
                .withBody(COMBO_FEATURE)));
        startClient(Options.builder().isCacheDisabled(true));
    }

    private void startRemoteEvalClient() {
        wireMock.stubFor(post(urlPathEqualTo(EVAL_PATH)).willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody(REMOTE_FEATURE)));
        startClient(Options.builder().remoteEval(true).cacheKeyAttributes(Collections.singletonList("id")));
    }

    private void startClient(Options.OptionsBuilder options) {
        client = new GrowthBookClient(options.apiHost(wireMock.baseUrl()).clientKey(CLIENT_KEY).build());
        assertTrue(client.initialize());
    }
}
