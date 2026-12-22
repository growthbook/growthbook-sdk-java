package growthbook.sdk.java.interleave;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import growthbook.sdk.java.GrowthBook;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.multiusermode.GrowthBookClient;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import growthbook.sdk.java.testhelpers.TestCasesJsonHelper;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the {@code teamDraft} and {@code interleave} cases, whose expectations come from the JS SDK,
 * the latter through both entry points.
 */
class InterleaveConformanceTest {

    private enum EntryPoint { GROWTH_BOOK, GROWTH_BOOK_CLIENT }

    private static WireMockServer server;

    @BeforeAll
    static void startServer() {
        server = new WireMockServer(options().dynamicPort());
        server.start();
    }

    @AfterAll
    static void stopServer() {
        server.stop();
    }

    static Stream<Arguments> teamDraftCases() {
        return cases("teamDraft").stream().map(c -> Arguments.of(c.get(0).getAsString(), c));
    }

    static Stream<Arguments> interleaveCases() {
        return cases("interleave").stream().flatMap(c -> Stream.of(EntryPoint.values())
                .map(entryPoint -> Arguments.of(c.get(0).getAsString(), entryPoint, c)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("teamDraftCases")
    @DisplayName("Verify: team draft matches the shared cases")
    void teamDraftMatchesSharedCase(String name, JsonArray testCase) {
        // Given
        JsonArray[] lists = {testCase.get(1).getAsJsonArray(), testCase.get(2).getAsJsonArray()};
        JsonArray firstPickers = testCase.get(3).getAsJsonArray();
        int maxItems = testCase.get(4).isJsonNull() ? Integer.MAX_VALUE : testCase.get(4).getAsInt();

        // When
        List<TeamDraft.Pick> picks = TeamDraft.draft(ids(lists[0]), ids(lists[1]),
                round -> firstPickers.get(round % firstPickers.size()).getAsInt(), maxItems);

        // Then
        JsonArray items = new JsonArray();
        List<InterleavedItem> meta = new ArrayList<>();
        for (TeamDraft.Pick pick : picks) {
            JsonElement item = lists[pick.getRanker()].get(pick.getIndex());
            meta.add(new InterleavedItem(itemId(item), pick.getRanker() == 0 ? "A" : "B", items.size(), pick.isCompetitive()));
            items.add(item);
        }
        JsonObject expected = testCase.get(5).getAsJsonObject();
        assertEquals(expected.get("items"), items);
        assertEquals(expected.get("meta"), json(meta));
    }

    @ParameterizedTest(name = "{0} [{1}]")
    @MethodSource("interleaveCases")
    @DisplayName("Verify: interleave matches the shared cases")
    void interleaveMatchesSharedCase(String name, EntryPoint entryPoint, JsonArray testCase) {
        // Given
        JsonObject env = testCase.get(1).getAsJsonObject();
        JsonObject input = testCase.get(2).getAsJsonObject();
        JsonObject expected = testCase.get(3).getAsJsonObject();
        List<InterleaveExposure> exposures = new ArrayList<>();
        InterleaveOptions<JsonElement, Config> interleaveOptions = interleaveOptions(input);

        // When / Then
        if (expected.has("error")) {
            assertThrows(RankerFailure.class, () -> interleave(entryPoint, env, interleaveOptions, exposures));
            assertTrue(exposures.isEmpty());
            return;
        }
        InterleaveResult<JsonElement> result = interleave(entryPoint, env, interleaveOptions, exposures);

        assertEquals(expected.get("result"), json(result.getResult()));
        assertEquals(expected.get("inExperiment").getAsBoolean(), result.isInExperiment());
        assertEquals(expected.has("variation") ? expected.get("variation").getAsString() : null, result.getVariation());
        assertEquals(expected.get("trackingProps"), json(result.getTrackingProps()));
        assertEquals(result.isInExperiment(), result.getReason() == null);
        if (expected.get("exposure").isJsonNull()) {
            assertTrue(exposures.isEmpty());
        } else {
            assertEquals(1, exposures.size());
            JsonObject exposure = json(exposures.get(0)).getAsJsonObject();
            exposure.remove("timestamp");
            assertEquals(expected.get("exposure"), exposure);
        }
    }

    private static InterleaveResult<JsonElement> interleave(EntryPoint entryPoint,
                                                            JsonObject env,
                                                            InterleaveOptions<JsonElement, Config> interleaveOptions,
                                                            List<InterleaveExposure> exposures) {
        JsonObject payload = env.getAsJsonObject("payload");
        Boolean enabled = env.has("enabled") ? env.get("enabled").getAsBoolean() : null;
        Boolean qaMode = env.has("qaMode") ? env.get("qaMode").getAsBoolean() : null;
        if (entryPoint == EntryPoint.GROWTH_BOOK) {
            GBContext context = GBContext.builder()
                    .attributesJson(env.get("attributes").toString())
                    .featuresJson(payload.has("features") ? payload.get("features").toString() : "{}")
                    .interleavingsJson(payload.has("interleavings") ? payload.get("interleavings").toString() : null)
                    .enabled(enabled)
                    .isQaMode(qaMode)
                    .interleaveExposureCallback(exposures::add)
                    .build();
            return new GrowthBook(context).interleave(interleaveOptions);
        }

        JsonObject body = payload.deepCopy();
        if (!body.has("features")) {
            body.add("features", new JsonObject());
        }
        server.stubFor(get(urlPathEqualTo("/api/features/sdk-test")).willReturn(okJson(body.toString())));
        GrowthBookClient client = new GrowthBookClient(Options.builder()
                .apiHost(server.baseUrl())
                .clientKey("sdk-test")
                .isCacheDisabled(true)
                .enabled(enabled)
                .isQaMode(qaMode)
                .interleaveExposureCallback(exposures::add)
                .build());
        try {
            assertTrue(client.initialize());
            return client.interleave(interleaveOptions,
                    UserContext.builder().attributes(env.getAsJsonObject("attributes")).build());
        } finally {
            client.shutdown();
        }
    }

    private static InterleaveOptions<JsonElement, Config> interleaveOptions(JsonObject input) {
        JsonObject lists = input.getAsJsonObject("lists");
        return InterleaveOptions.<JsonElement, Config>builder()
                .key(input.get("key").getAsString())
                .configClass(Config.class)
                .getList(config -> {
                    if (!lists.has(config.list)) {
                        throw new RankerFailure();
                    }
                    return elements(lists.getAsJsonArray(config.list));
                })
                .fallbackConfig(GrowthBookJsonUtils.getInstance().gson.fromJson(input.get("fallbackConfig"), Config.class))
                .rankingId(input.get("rankingId").getAsString())
                .enabled(input.has("enabled") ? input.get("enabled").getAsBoolean() : null)
                .getItemId(InterleaveConformanceTest::itemId)
                .maxItems(input.has("maxItems") ? input.get("maxItems").getAsInt() : null)
                .build();
    }

    private static List<JsonArray> cases(String suite) {
        List<JsonArray> cases = new ArrayList<>();
        for (JsonElement testCase : TestCasesJsonHelper.getInstance().getTestCases().getAsJsonArray(suite)) {
            cases.add(testCase.getAsJsonArray());
        }
        return cases;
    }

    private static List<String> ids(JsonArray items) {
        List<String> ids = new ArrayList<>();
        items.forEach(item -> ids.add(itemId(item)));
        return ids;
    }

    private static List<JsonElement> elements(JsonArray items) {
        List<JsonElement> elements = new ArrayList<>();
        items.forEach(elements::add);
        return elements;
    }

    @Nullable
    private static String itemId(JsonElement item) {
        JsonElement id = item.isJsonObject() ? item.getAsJsonObject().get("id") : item;
        return id == null || id.isJsonNull() ? null : id.getAsString();
    }

    private static JsonElement json(Object value) {
        return GrowthBookJsonUtils.getInstance().gson.toJsonTree(value);
    }

    private static final class Config {
        private String list;
    }

    private static final class RankerFailure extends RuntimeException {
    }
}
