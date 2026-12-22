package growthbook.sdk.java.interleave;

import com.google.gson.JsonObject;
import growthbook.sdk.java.GrowthBook;
import growthbook.sdk.java.evaluators.FeatureEvaluator;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.multiusermode.GrowthBookClient;
import growthbook.sdk.java.multiusermode.configurations.EvaluationContext;
import growthbook.sdk.java.multiusermode.configurations.GlobalContext;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import growthbook.sdk.java.multiusermode.util.TransformationUtil;
import growthbook.sdk.java.plugin.GrowthBookPlugin;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InterleaverTest {

    private static final String FEATURES =
            "{\"$interleave:search\": {\"defaultValue\": \"control\", \"rules\": [{\"force\": {\"interleave\": true}}]}}";
    private static final List<String> CONTROL_LIST = Arrays.asList("a", "b", "c");
    private static final List<String> TREATMENT_LIST = Arrays.asList("x", "y", "z");
    private static final List<String> FALLBACK_LIST = Collections.singletonList("fallback");

    // region Rankers and threads

    @Test
    @DisplayName("Verify: without an executor both rankers run on the calling thread")
    void runsBothRankersOnCallingThreadByDefault() {
        // Given
        List<Thread> threads = new ArrayList<>();

        // When
        InterleaveResult<String> result = growthBook().interleave(search(config -> {
            threads.add(Thread.currentThread());
            return listOf(config);
        }).build());

        // Then
        assertTrue(result.isInExperiment());
        assertEquals(Arrays.asList(Thread.currentThread(), Thread.currentThread()), threads);
    }

    @Test
    @DisplayName("Verify: an executor runs the second ranker")
    void runsSecondRankerOnExecutor() {
        // Given
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Map<String, Thread> threads = Collections.synchronizedMap(new LinkedHashMap<>());
        List<Runnable> submitted = new ArrayList<>();
        try {
            // When: the task has finished before the calling thread goes on, so who ran it is fixed
            InterleaveResult<String> result = growthBook().interleave(search(config -> {
                threads.put(config.list, Thread.currentThread());
                return listOf(config);
            }).executor(task -> {
                submitted.add(task);
                try {
                    executor.submit(task).get();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).build());

            // Then
            assertTrue(result.isInExperiment());
            assertEquals(1, submitted.size());
            assertSame(Thread.currentThread(), threads.get("control"));
            assertNotEquals(Thread.currentThread(), threads.get("treatment"));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("Verify: an executor that rejects, fails or never runs the task still interleaves")
    void runsSecondRankerItselfWhenExecutorDoesNot() {
        // When
        InterleaveResult<String> rejected = growthBook().interleave(search(InterleaverTest::listOf).rankingId("r1")
                .executor(task -> {
                    throw new RejectedExecutionException("full");
                }).build());
        InterleaveResult<String> failed = growthBook().interleave(search(InterleaverTest::listOf).rankingId("r1")
                .executor(task -> {
                    throw new IllegalStateException("no request scope");
                }).build());
        InterleaveResult<String> neverRun = growthBook().interleave(search(InterleaverTest::listOf).rankingId("r1")
                .executor(task -> { }).build());

        // Then
        assertTrue(rejected.isInExperiment());
        assertEquals(rejected.getResult(), failed.getResult());
        assertEquals(rejected.getResult(), neverRun.getResult());
    }

    @Test
    @DisplayName("Verify: a failing second ranker serves the first ranker's list and reports nothing")
    void servesControlWhenTreatmentFails() {
        // Given
        List<InterleaveExposure> exposures = new ArrayList<>();
        GrowthBook subject = new GrowthBook(context(interleavings()).interleaveExposureCallback(exposures::add).build());

        // When
        InterleaveResult<String> result = subject.interleave(search(config -> {
            if ("treatment".equals(config.list)) {
                throw new IllegalStateException("down");
            }
            return listOf(config);
        }).build());

        // Then
        assertNotInterleaved(result, CONTROL_LIST, "control", InterleaveReason.RANKER_FAILED);
        assertTrue(exposures.isEmpty());
    }

    @Test
    @DisplayName("Verify: a second ranker that returns null counts as failed")
    void treatsNullListFromTreatmentAsFailure() {
        // When
        InterleaveResult<String> result = growthBook().interleave(
                search(config -> "treatment".equals(config.list) ? null : listOf(config)).build());

        // Then
        assertNotInterleaved(result, CONTROL_LIST, "control", InterleaveReason.RANKER_FAILED);
    }

    @Test
    @DisplayName("Verify: a failure of the ranker being served reaches the caller")
    void throwsWhenServedRankerFails() {
        // Given
        IllegalStateException failure = new IllegalStateException("down");
        InterleaveOptions<String, Config> failing = search(config -> {
            throw failure;
        }).build();
        InterleaveOptions<String, Config> returnsNull = search(config -> null).build();

        // When / Then
        assertSame(failure, assertThrows(IllegalStateException.class, () -> growthBook().interleave(failing)));
        assertThrows(NullPointerException.class, () -> growthBook().interleave(returnsNull));
    }

    @Test
    @DisplayName("Verify: when both rankers fail the caller gets the first one's exception")
    void throwsControlFailureWhenBothFail() {
        // Given
        InterleaveOptions<String, Config> options = search(config -> {
            throw new IllegalStateException(config.list);
        }).executor(Runnable::run).build();

        // When / Then
        assertEquals("control",
                assertThrows(IllegalStateException.class, () -> growthBook().interleave(options)).getMessage());
    }

    @Test
    @DisplayName("Verify: null options are rejected with a message")
    void rejectsNullOptions() {
        assertEquals("interleave: options are required",
                assertThrows(NullPointerException.class, () -> growthBook().interleave(null)).getMessage());
        GrowthBookClient client = new GrowthBookClient(Options.builder().build());
        assertEquals("interleave: options are required",
                assertThrows(NullPointerException.class, () -> client.interleave(null, null)).getMessage());
        client.shutdown();
    }

    @Test
    @DisplayName("Verify: an Error in the second ranker is not swallowed")
    void propagatesErrorFromTreatment() {
        // Given
        InterleaveOptions<String, Config> options = search(config -> {
            if ("treatment".equals(config.list)) {
                throw new StackOverflowError();
            }
            return listOf(config);
        }).build();

        // When / Then
        assertThrows(StackOverflowError.class, () -> growthBook().interleave(options));
    }

    // endregion

    // region Reasons

    @Test
    @DisplayName("Verify: an unknown experiment serves the fallback config")
    void servesFallbackForUnknownExperiment() {
        // When
        InterleaveResult<String> result = growthBook().interleave(search(InterleaverTest::listOf).key("typo").build());

        // Then
        assertNotInterleaved(result, FALLBACK_LIST, null, InterleaveReason.NO_EXPERIMENT);
    }

    @Test
    @DisplayName("Verify: a disabled call and a user without the hash attribute each give their reason")
    void reportsDisabledAndMissingHashAttribute() {
        // Given
        GrowthBook anonymous = new GrowthBook(context(interleavings()).attributesJson("{}").build());

        // When
        InterleaveResult<String> disabled = growthBook().interleave(search(InterleaverTest::listOf).enabled(false).build());
        InterleaveResult<String> noAttribute = anonymous.interleave(search(InterleaverTest::listOf).build());

        // Then
        assertNotInterleaved(disabled, CONTROL_LIST, "control", InterleaveReason.DISABLED);
        assertNotInterleaved(noAttribute, CONTROL_LIST, "control", InterleaveReason.NO_HASH_ATTRIBUTE);
    }

    @Test
    @DisplayName("Verify: an experiment without its feature is not targeted")
    void reportsNotTargetedWithoutFeature() {
        // Given
        GrowthBook subject = new GrowthBook(context(interleavings()).featuresJson("{}").build());

        // When
        InterleaveResult<String> result = subject.interleave(search(InterleaverTest::listOf).build());

        // Then
        assertNotInterleaved(result, CONTROL_LIST, "control", InterleaveReason.NOT_TARGETED);
    }

    @Test
    @DisplayName("Verify: a config that doesn't fit the config class falls back")
    void reportsInvalidConfig() {
        // Given
        GrowthBook badControl = new GrowthBook(context(interleavings("[1]", "{\"list\": \"treatment\"}")).build());
        GrowthBook badTreatment = new GrowthBook(context(interleavings("{\"list\": \"control\"}", "null")).build());

        // When
        InterleaveResult<String> withoutControl = badControl.interleave(search(InterleaverTest::listOf).build());
        InterleaveResult<String> withoutTreatment = badTreatment.interleave(search(InterleaverTest::listOf).build());

        // Then
        assertNotInterleaved(withoutControl, FALLBACK_LIST, null, InterleaveReason.INVALID_CONFIG);
        assertNotInterleaved(withoutTreatment, CONTROL_LIST, "control", InterleaveReason.INVALID_CONFIG);
    }

    // endregion

    // region Items, ids and configs

    @Test
    @DisplayName("Verify: integers are their own ids and other types need getItemId")
    void usesDefaultItemIds() {
        // Given
        InterleaveOptions.InterleaveOptionsBuilder<Integer, Config> integers = InterleaveOptions.<Integer, Config>builder()
                .key("search").configClass(Config.class).fallbackConfig(new Config("fallback"))
                .getList(config -> Arrays.asList(1, 2));
        InterleaveOptions.InterleaveOptionsBuilder<Object, Config> objects = InterleaveOptions.<Object, Config>builder()
                .key("search").configClass(Config.class).fallbackConfig(new Config("fallback"))
                .getList(config -> Collections.singletonList(new Object()));

        // When / Then
        assertEquals(Arrays.asList(1, 2), growthBook().interleave(integers.build()).getResult());
        assertEquals(InterleaveReason.NO_ITEM_ID, growthBook().interleave(objects.build()).getReason());
        assertTrue(growthBook().interleave(objects.getItemId(item -> "same").build()).isInExperiment());
    }

    @Test
    @DisplayName("Verify: a call can't change the payload's config or the ranker's list")
    void doesNotShareConfigsOrLists() {
        // Given
        GrowthBook subject = growthBook();
        List<String> cached = new ArrayList<>(CONTROL_LIST);
        InterleaveOptions<String, JsonObject> options = InterleaveOptions.<String, JsonObject>builder()
                .key("search").configClass(JsonObject.class).fallbackConfig(new JsonObject()).enabled(false)
                .getList(config -> {
                    assertEquals("control", config.get("list").getAsString());
                    config.addProperty("list", "changed");
                    return cached;
                }).build();

        // When
        subject.interleave(options).getResult().clear();
        InterleaveResult<String> second = subject.interleave(options);

        // Then
        assertEquals(CONTROL_LIST, second.getResult());
    }

    @Test
    @DisplayName("Verify: the ranking id replays the order, and is random by default")
    void rankingIdSeedsTheDraft() {
        // When
        InterleaveResult<String> first = growthBook().interleave(search(InterleaverTest::listOf).rankingId("r1").build());
        InterleaveResult<String> replay = growthBook().interleave(search(InterleaverTest::listOf).rankingId("r1").build());
        String random = growthBook().interleave(search(InterleaverTest::listOf).build()).getRankingId();
        String empty = growthBook().interleave(search(InterleaverTest::listOf).rankingId("").build()).getRankingId();

        // Then
        assertEquals(first, replay);
        assertFalse(random.isEmpty());
        assertFalse(empty.isEmpty());
        assertNotEquals(random, empty);
    }

    @Test
    @DisplayName("Verify: over many rankings each ranker leads about half the time")
    void coinIsFair() {
        // Given
        GrowthBook subject = growthBook();
        int rankings = 2_000;
        int controlFirst = 0;

        // When
        for (int i = 0; i < rankings; i++) {
            InterleaveResult<String> result = subject.interleave(search(InterleaverTest::listOf).rankingId("r" + i).build());
            assertEquals(6, new HashSet<>(result.getResult()).size());
            controlFirst += "a".equals(result.getResult().get(0)) ? 1 : 0;
        }

        // Then
        assertEquals(0.5, controlFirst / (double) rankings, 0.05);
    }

    // endregion

    // region Reporting

    @Test
    @DisplayName("Verify: plugins and the callback get the same exposure, and neither can break serving")
    void reportsToPluginsAndCallback() {
        // Given
        List<InterleaveExposure> toCallback = new ArrayList<>();
        List<InterleaveExposure> toPlugin = new ArrayList<>();
        List<JsonObject> attributes = new ArrayList<>();
        GrowthBookPlugin failing = new GrowthBookPlugin() {
            @Override
            public void onInterleaveExposure(InterleaveExposure exposure, JsonObject userAttributes) {
                throw new IllegalStateException("plugin");
            }
        };
        GrowthBookPlugin recording = new GrowthBookPlugin() {
            @Override
            public void onInterleaveExposure(InterleaveExposure exposure, JsonObject userAttributes) {
                toPlugin.add(exposure);
                attributes.add(userAttributes);
            }
        };
        GrowthBook subject = new GrowthBook(context(interleavings())
                .plugins(Arrays.asList(failing, recording))
                .interleaveExposureCallback(exposure -> {
                    toCallback.add(exposure);
                    throw new IllegalStateException("callback");
                }).build());

        // When
        InterleaveResult<String> result = subject.interleave(search(InterleaverTest::listOf).build());

        // Then
        assertTrue(result.isInExperiment());
        assertEquals(1, toCallback.size());
        assertEquals(toCallback, toPlugin);
        assertEquals("u1", attributes.get(0).get("id").getAsString());
        assertThrows(UnsupportedOperationException.class, () -> toCallback.get(0).getItems().clear());
    }

    @Test
    @DisplayName("Verify: the exposure carries the time and the numeric hash value as JavaScript prints it")
    void exposureCarriesTimeAndHashValue() {
        // Given
        List<InterleaveExposure> exposures = new ArrayList<>();
        JsonObject attributes = new JsonObject();
        attributes.addProperty("id", 42.0);
        EvaluationContext context = new EvaluationContext(
                GlobalContext.builder()
                        .features(TransformationUtil.transformFeatures(FEATURES))
                        .interleavings(TransformationUtil.transformInterleavings(interleavings()))
                        .build(),
                UserContext.builder().attributes(attributes).build(),
                new EvaluationContext.StackContext(),
                Options.builder().interleaveExposureCallback(exposures::add).build());

        // When
        new Interleaver(new FeatureEvaluator(), () -> 1_700_000_000_000L)
                .interleave(context, search(InterleaverTest::listOf).build());

        // Then
        assertEquals(1_700_000_000_000L, exposures.get(0).getTimestamp());
        assertEquals("42", exposures.get(0).getHashValue());
        assertEquals("search-tk", exposures.get(0).getExperimentId());
    }

    @Test
    @DisplayName("Verify: event properties carry the item id, and the tracking ids only when interleaved")
    void buildsEventProperties() {
        // When
        InterleaveResult<String> interleaved = growthBook().interleave(search(InterleaverTest::listOf).rankingId("r1").build());
        InterleaveResult<String> disabled = growthBook().interleave(search(InterleaverTest::listOf).enabled(false).build());

        // Then
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("item_id", "a");
        expected.put("experiment_id", "search-tk");
        expected.put("ranking_id", "r1");
        assertEquals(expected, interleaved.eventProperties("a"));
        assertEquals(Collections.singletonMap("item_id", "a"), disabled.eventProperties("a"));
    }

    // endregion

    // region Options

    @Test
    @DisplayName("Verify: missing required options and a non-positive maxItems are rejected")
    void rejectsInvalidOptions() {
        assertThrows(IllegalArgumentException.class, () -> search(InterleaverTest::listOf).key(null).build());
        assertThrows(IllegalArgumentException.class, () -> search(InterleaverTest::listOf).key("").build());
        assertThrows(IllegalArgumentException.class, () -> search(InterleaverTest::listOf).configClass(null).build());
        assertThrows(IllegalArgumentException.class, () -> search(null).build());
        assertThrows(IllegalArgumentException.class, () -> search(InterleaverTest::listOf).fallbackConfig(null).build());
        assertThrows(IllegalArgumentException.class, () -> search(InterleaverTest::listOf).maxItems(0).build());
        assertThrows(IllegalArgumentException.class, () -> search(InterleaverTest::listOf).maxItems(-1).build());
    }

    // endregion

    // region Ranker accessors

    @Test
    @DisplayName("Verify: rankers are returned control first with decoded configs")
    void returnsRankers() {
        // When
        List<InterleaveRanker<Config>> rankers = growthBook().getInterleaveRankersForKey("search", Config.class);

        // Then
        assertEquals(2, rankers.size());
        assertEquals("control", rankers.get(0).getKey());
        assertEquals("treatment", rankers.get(1).getConfig().list);
        assertEquals(Collections.singleton("search"), growthBook().getInterleaveRankers(Config.class).keySet());
    }

    @Test
    @DisplayName("Verify: experiments that can't be interleaved have no rankers")
    void returnsNoRankersForInactiveExperiments() {
        // Given
        GrowthBook withoutFeature = new GrowthBook(context(interleavings()).featuresJson("{}").build());
        GrowthBook withoutPayload = new GrowthBook();

        // When / Then
        assertTrue(growthBook().getInterleaveRankersForKey("typo", Config.class).isEmpty());
        assertTrue(withoutFeature.getInterleaveRankersForKey("search", Config.class).isEmpty());
        assertTrue(withoutFeature.getInterleaveRankers(Config.class).isEmpty());
        assertTrue(withoutPayload.getInterleaveRankers(Config.class).isEmpty());
    }

    @Test
    @DisplayName("Verify: a config that doesn't decode throws for one key and is left out of the whole map")
    void handlesUndecodableRankerConfig() {
        // Given
        GrowthBook subject = new GrowthBook(context(interleavings("[1]", "{}")).build());

        // When / Then
        assertThrows(IllegalArgumentException.class, () -> subject.getInterleaveRankersForKey("search", Config.class));
        assertTrue(subject.getInterleaveRankers(Config.class).isEmpty());
    }

    // endregion

    @Test
    @DisplayName("Verify: a bad interleaving is left out and the valid ones are kept")
    void parsesInterleavingsLeniently() {
        // Given
        String valid = interleavings();
        String mixed = valid.substring(0, valid.length() - 1)
                + ", \"text\": \"x\", \"nothing\": null, \"wrongType\": {\"variations\": 1}, \"nullRanker\": {\"variations\": [null, {}]}}";

        // When / Then
        assertEquals(Collections.singleton("search"), TransformationUtil.transformInterleavings(mixed).keySet());
        for (String invalid : Arrays.asList(null, "", "null", "[]", "{", "\"x\"")) {
            assertTrue(TransformationUtil.transformInterleavings(invalid).isEmpty(), "input: " + invalid);
        }
    }

    private static void assertNotInterleaved(InterleaveResult<String> result, List<String> items,
                                             String variation, InterleaveReason reason) {
        assertFalse(result.isInExperiment());
        assertEquals(items, result.getResult());
        assertEquals(variation, result.getVariation());
        assertEquals(reason, result.getReason());
        assertTrue(result.getTrackingProps().isEmpty());
        if (variation == null) {
            assertNull(result.getVariation());
        }
    }

    private static GrowthBook growthBook() {
        return new GrowthBook(context(interleavings()).build());
    }

    private static GBContext.GBContextBuilder context(String interleavingsJson) {
        return GBContext.builder()
                .attributesJson("{\"id\": \"u1\"}")
                .featuresJson(FEATURES)
                .interleavingsJson(interleavingsJson);
    }

    private static String interleavings() {
        return interleavings("{\"list\": \"control\"}", "{\"list\": \"treatment\"}");
    }

    private static String interleavings(String controlConfig, String treatmentConfig) {
        return "{\"search\": {\"trackingKey\": \"search-tk\", \"hashAttribute\": \"id\", \"seed\": \"s\", \"variations\": ["
                + "{\"key\": \"control\", \"config\": " + controlConfig + "},"
                + "{\"key\": \"treatment\", \"config\": " + treatmentConfig + "}]}}";
    }

    private static InterleaveOptions.InterleaveOptionsBuilder<String, Config> search(Function<Config, List<String>> getList) {
        return InterleaveOptions.<String, Config>builder()
                .key("search")
                .configClass(Config.class)
                .getList(getList)
                .fallbackConfig(new Config("fallback"));
    }

    private static List<String> listOf(Config config) {
        switch (config.list) {
            case "control":
                return CONTROL_LIST;
            case "treatment":
                return TREATMENT_LIST;
            default:
                return FALLBACK_LIST;
        }
    }

    private static final class Config {
        private final String list;

        private Config(String list) {
            this.list = list;
        }
    }
}
