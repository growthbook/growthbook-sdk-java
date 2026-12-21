package growthbook.sdk.java.multiusermode;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.google.gson.JsonObject;
import growthbook.sdk.java.callback.ExperimentRunCallback;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.FeatureKey;
import growthbook.sdk.java.model.StickyAssignmentsDocument;
import growthbook.sdk.java.model.TypedKey;
import growthbook.sdk.java.model.VariationMeta;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import growthbook.sdk.java.multiusermode.usage.TrackingCallbackWithUser;
import growthbook.sdk.java.plugin.GrowthBookPlugin;
import growthbook.sdk.java.stickyBucketing.InMemoryStickyBucketServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserScopedGrowthBookTest {

    private static final String TEST_CLIENT_KEY = "sdk-test";
    private static final String CLIENT_URL = "https://client.example.test/page";
    private static final String USER_URL = "https://user.example.test/page";
    private static final String FEATURES =
            "{\"features\":{"
                    + "\"flag-on\":{\"defaultValue\":true},"
                    + "\"count\":{\"defaultValue\":7}"
                    + "}}";

    private WireMockServer wireMock;

    @BeforeEach
    void startWireMock() {
        wireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wireMock.start();
        wireMock.stubFor(get(urlPathMatching("/api/features/.*"))
                .willReturn(aResponse().withStatus(200).withBody(FEATURES)));
    }

    @AfterEach
    void stopWireMock() {
        if (wireMock != null) {
            wireMock.stop();
        }
    }

    @Test
    @DisplayName("Verify: a scoped instance evaluates features against its bound user context without an explicit context argument")
    void delegatesFeatureEvaluationToBoundContext() throws IOException {
        // Given
        GrowthBookClient client = initializedClient();
        try {
            UserContext user = UserContext.builder().attributesJson("{\"id\":\"1\"}").build();
            UserScopedGrowthBook scoped = client.createScopedInstance(user);

            // When & Then
            assertTrue(scoped.isOn("flag-on"));
            assertFalse(scoped.isOff("flag-on"));
            assertEquals(Integer.valueOf(7), scoped.getFeatureValue("count", 0, Integer.class));
            assertTrue(scoped.evalFeature("flag-on", Boolean.class).isOn());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: forced feature values on the scoped instance override the evaluated value")
    void forcedFeatureValuesOverrideEvaluatedValue() throws IOException {
        // Given
        GrowthBookClient client = initializedClient();
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());

            // When
            Map<String, Object> forced = new HashMap<>();
            forced.put("flag-on", false);
            scoped.setForcedFeatures(forced);

            // Then
            assertFalse(scoped.isOn("flag-on"));
            assertTrue(scoped.isOff("flag-on"));
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: forced variations on the scoped instance select the variation for an inline experiment")
    void forcedVariationsSelectVariationForInlineExperiment() throws IOException {
        // Given
        GrowthBookClient client = initializedClient();
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());
            Map<String, Integer> forced = new HashMap<>();
            forced.put("checkout-exp", 1);
            scoped.setForcedVariations(forced);

            // When
            ExperimentResult<String> result = scoped.run(inlineExperiment());

            // Then
            assertEquals("treatment", result.getValue());
            assertEquals(Integer.valueOf(1), result.getVariationId());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: a per-user tracking callback takes precedence over the client-level callback")
    void perUserTrackingCallbackTakesPrecedenceOverClientCallback() throws IOException {
        // Given
        CountingTrackingCallback clientCallback = new CountingTrackingCallback();
        CountingTrackingCallback userCallback = new CountingTrackingCallback();

        GrowthBookClient client = initializedClient(clientCallback);
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());
            scoped.setTrackingCallback(userCallback);

            // When
            scoped.run(inlineExperiment());

            // Then
            assertEquals(1, userCallback.calls.get());
            assertEquals(0, clientCallback.calls.get());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("A throwing per-user tracking callback does not break the experiment run and is retried")
    void throwingPerUserTrackingCallbackDoesNotBreakRun() throws IOException {
        // Given
        ThrowingTrackingCallback userCallback = new ThrowingTrackingCallback();

        GrowthBookClient client = initializedClient();
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());
            scoped.setTrackingCallback(userCallback);

            // When
            ExperimentResult<String> first = scoped.run(inlineExperiment());
            ExperimentResult<String> second = scoped.run(inlineExperiment());

            // Then
            assertTrue(first.getInExperiment());
            assertEquals(first.getValue(), second.getValue());
            assertEquals(2, userCallback.calls.get());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: each scoped instance's own callback receives an exposure already tracked for the same user by another instance")
    void perUserCallbacksOfSeparateInstancesEachReceiveExposure() throws IOException {
        // Given
        CountingTrackingCallback firstRequestCallback = new CountingTrackingCallback();
        CountingTrackingCallback secondRequestCallback = new CountingTrackingCallback();

        GrowthBookClient client = initializedClient();
        try {
            UserScopedGrowthBook firstRequest = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build())
                    .setTrackingCallback(firstRequestCallback);
            UserScopedGrowthBook secondRequest = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build())
                    .setTrackingCallback(secondRequestCallback);

            // When
            firstRequest.run(inlineExperiment());
            secondRequest.run(inlineExperiment());
            firstRequest.run(inlineExperiment());

            // Then
            assertEquals(1, firstRequestCallback.calls.get());
            assertEquals(1, secondRequestCallback.calls.get());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: one callback shared by several scoped instances receives each exposure once")
    void sharedPerUserCallbackIsDeduplicatedAcrossInstances() throws IOException {
        // Given
        CountingTrackingCallback sharedCallback = new CountingTrackingCallback();

        GrowthBookClient client = initializedClient();
        try {
            UserContext user = UserContext.builder().attributesJson("{\"id\":\"1\"}").build();

            // When
            client.createScopedInstance(user).setTrackingCallback(sharedCallback).run(inlineExperiment());
            client.createScopedInstance(user).setTrackingCallback(sharedCallback).run(inlineExperiment());

            // Then
            assertEquals(1, sharedCallback.calls.get());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: the client-level callback receives an exposure after the per-user callback is removed")
    void clientCallbackReceivesExposureAfterPerUserCallbackIsRemoved() throws IOException {
        // Given
        CountingTrackingCallback clientCallback = new CountingTrackingCallback();
        CountingTrackingCallback userCallback = new CountingTrackingCallback();

        GrowthBookClient client = initializedClient(clientCallback);
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build())
                    .setTrackingCallback(userCallback);
            scoped.run(inlineExperiment());

            // When
            scoped.setTrackingCallback(null);
            scoped.run(inlineExperiment());
            scoped.run(inlineExperiment());

            // Then
            assertEquals(1, userCallback.calls.get());
            assertEquals(1, clientCallback.calls.get());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: a later request without a per-user callback still reaches the client-level callback")
    void laterRequestWithoutPerUserCallbackReachesClientCallback() throws IOException {
        // Given
        CountingTrackingCallback clientCallback = new CountingTrackingCallback();
        CountingTrackingCallback userCallback = new CountingTrackingCallback();
        UserContext user = UserContext.builder().attributesJson("{\"id\":\"1\"}").build();

        GrowthBookClient client = initializedClient(clientCallback);
        try {
            client.createScopedInstance(user).setTrackingCallback(userCallback).run(inlineExperiment());

            // When
            client.createScopedInstance(user).run(inlineExperiment());

            // Then
            assertEquals(1, userCallback.calls.get());
            assertEquals(1, clientCallback.calls.get());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: plugins receive an exposure once whether it is tracked through a per-user or the client-level callback")
    void pluginsReceiveExposureOnceAcrossCallbackPaths() throws IOException {
        // Given
        CountingPlugin plugin = new CountingPlugin();
        UserContext user = UserContext.builder().attributesJson("{\"id\":\"1\"}").build();

        GrowthBookClient client = initializedClientFrom(Options.builder()
                .trackingCallBackWithUser(new CountingTrackingCallback())
                .plugins(Collections.singletonList(plugin)));
        try {
            // When
            client.createScopedInstance(user)
                    .setTrackingCallback(new CountingTrackingCallback())
                    .run(inlineExperiment());
            client.createScopedInstance(user).run(inlineExperiment());

            // Then
            assertEquals(1, plugin.experimentViews.get());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: evaluations fall back to the client-level tracking callback when no per-user callback is set")
    void fallsBackToClientTrackingCallbackWhenNoPerUserCallback() throws IOException {
        // Given
        CountingTrackingCallback clientCallback = new CountingTrackingCallback();

        GrowthBookClient client = initializedClient(clientCallback);
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());

            // When
            scoped.run(inlineExperiment());

            // Then
            assertEquals(1, clientCallback.calls.get());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: updateAttributes merges into the bound context, preserving existing attributes")
    void updateAttributesMergesIntoBoundContext() throws IOException {
        // Given
        GrowthBookClient client = initializedClient();
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());

            // When
            JsonObject extra = new JsonObject();
            extra.addProperty("country", "UA");
            scoped.updateAttributes(extra);

            // Then
            JsonObject merged = scoped.getUserContext().getAttributes();
            assertEquals("1", merged.get("id").getAsString());
            assertEquals("UA", merged.get("country").getAsString());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: mutating one scoped instance does not affect another created from the same client")
    void scopedInstancesAreIndependent() throws IOException {
        // Given
        GrowthBookClient client = initializedClient();
        try {
            UserScopedGrowthBook first = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());
            UserScopedGrowthBook second = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"2\"}").build());

            // When
            first.setForcedFeatures(Collections.singletonMap("flag-on", (Object) false));

            // Then
            assertFalse(first.isOn("flag-on"));
            assertTrue(second.isOn("flag-on"));
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: a scoped instance created from a null context binds an empty context and evaluates against defaults")
    void nullContextBindsEmptyContext() throws IOException {
        // Given
        GrowthBookClient client = initializedClient();
        try {
            // When
            UserScopedGrowthBook scoped = client.createScopedInstance(null);

            // Then
            assertNotNull(scoped.getUserContext());
            assertTrue(scoped.isOn("flag-on"));
            assertFalse(scoped.isOn("missing-flag"));
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: updateAttributes with a null argument is a no-op and keeps the same bound context")
    void updateAttributesWithNullIsNoOp() throws IOException {
        // Given
        GrowthBookClient client = initializedClient();
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());
            UserContext before = scoped.getUserContext();

            // When
            scoped.updateAttributes(null);

            // Then
            assertEquals("1", scoped.getUserContext().getAttributes().get("id").getAsString());
            assertNotNull(before);
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: attributesJson follows the attributes after updateAttributes and setAttributes")
    void attributesJsonFollowsAttributeMutators() throws IOException {
        // Given
        GrowthBookClient client = initializedClient();
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());
            JsonObject extra = new JsonObject();
            extra.addProperty("plan", "pro");
            JsonObject replacement = new JsonObject();
            replacement.addProperty("id", "2");

            // When / Then
            scoped.updateAttributes(extra);
            assertEquals("{\"id\":\"1\",\"plan\":\"pro\"}", scoped.getUserContext().getAttributesJson());

            scoped.setAttributes(replacement);
            assertEquals("{\"id\":\"2\"}", scoped.getUserContext().getAttributesJson());

            scoped.setAttributes(null);
            assertEquals("{}", scoped.getUserContext().getAttributesJson());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: later changes to JsonObjects passed to the attribute mutators do not reach the bound context")
    void attributeMutatorsCopyCallerObjects() throws IOException {
        // Given
        GrowthBookClient client = initializedClient();
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(UserContext.builder().build());
            JsonObject replaced = new JsonObject();
            replaced.addProperty("id", "1");
            JsonObject nested = new JsonObject();
            nested.addProperty("tier", "gold");
            JsonObject merged = new JsonObject();
            merged.add("account", nested);

            // When
            scoped.setAttributes(replaced);
            scoped.updateAttributes(merged);
            replaced.addProperty("id", "other");
            nested.addProperty("tier", "changed");

            // Then
            JsonObject bound = scoped.getUserContext().getAttributes();
            assertEquals("1", bound.get("id").getAsString());
            assertEquals("gold", bound.getAsJsonObject("account").get("tier").getAsString());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: setting attributes replaces the bound context rather than mutating the supplied one")
    void mutatorsRebuildBoundContext() throws IOException {
        // Given
        GrowthBookClient client = initializedClient();
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());
            UserContext before = scoped.getUserContext();

            // When
            scoped.setURL("https://example.test/checkout");

            // Then
            UserContext after = scoped.getUserContext();
            assertNotSame(before, after);
            assertEquals("https://example.test/checkout", after.getUrl());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: typed feature keys resolve against the bound context through the scoped instance")
    void typedFeatureKeysDelegateToBoundContext() throws IOException {
        // Given
        GrowthBookClient client = initializedClient();
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());
            FeatureKey<Boolean> flagOn = TypedKey.ofBoolean("flag-on");
            FeatureKey<Integer> count = TypedKey.ofInteger("count");

            // When & Then
            assertTrue(scoped.getFeature(flagOn).isOn());
            assertTrue(scoped.isOn(flagOn));
            assertFalse(scoped.isOff(flagOn));
            assertTrue(scoped.getBooleanFeature(flagOn));
            assertEquals(Integer.valueOf(7), scoped.getIntegerFeature(count, 0));
            assertEquals(Integer.valueOf(7), scoped.getFeatureValue(count, 0));
            // Unknown key falls back to the supplied default.
            assertFalse(scoped.getBooleanFeature(TypedKey.ofBoolean("missing"), false));
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: setAttributes replaces the bound attributes rather than merging them")
    void setAttributesReplacesBoundAttributes() throws IOException {
        // Given
        GrowthBookClient client = initializedClient();
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\",\"country\":\"UA\"}").build());

            // When
            JsonObject replacement = new JsonObject();
            replacement.addProperty("id", "2");
            scoped.setAttributes(replacement);

            // Then
            JsonObject attributes = scoped.getUserContext().getAttributes();
            assertEquals("2", attributes.get("id").getAsString());
            assertFalse(attributes.has("country"));
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: running an experiment through the scoped instance notifies the client's experiment subscribers")
    void runNotifiesClientExperimentSubscribers() throws IOException {
        // Given
        GrowthBookClient client = initializedClient();
        try {
            CountingRunCallback callback = new CountingRunCallback();
            client.subscribe(callback);
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());

            // When
            scoped.run(inlineExperiment());

            // Then
            assertEquals(1, callback.calls.get());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: a per-user URL feature override takes precedence over the client-level URL")
    void perUserUrlFeatureOverrideTakesPrecedenceOverClientUrl() throws IOException {
        // Given
        GrowthBookClient client = initializedClientWithUrl(CLIENT_URL + "?gb~count=1");
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());
            scoped.setURL(USER_URL + "?gb~count=2");

            // When
            Integer value = scoped.getFeatureValue("count", 0, Integer.class);

            // Then
            assertEquals(Integer.valueOf(2), value);
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: a feature URL override falls back to the client-level URL when no per-user URL is set")
    void featureUrlOverrideFallsBackToClientUrl() throws IOException {
        // Given
        GrowthBookClient client = initializedClientWithUrl(CLIENT_URL + "?gb~count=1");
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());

            // When
            Integer value = scoped.getFeatureValue("count", 0, Integer.class);

            // Then
            assertEquals(Integer.valueOf(1), value);
        } finally {
            client.shutdown();
        }
    }

    @ParameterizedTest(name = "per-user url = \"{0}\"")
    @ValueSource(strings = {"", "not a url", "://missing-scheme?gb~count=2"})
    @DisplayName("Verify: an empty or malformed per-user URL applies no feature override and does not fall back to the client URL")
    void emptyOrMalformedPerUserUrlAppliesNoFeatureOverride(String userUrl) throws IOException {
        // Given
        GrowthBookClient client = initializedClientWithUrl(CLIENT_URL + "?gb~count=1");
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());
            scoped.setURL(userUrl);

            // When
            Integer value = scoped.getFeatureValue("count", 0, Integer.class);

            // Then
            assertEquals(Integer.valueOf(7), value);
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: a per-user URL query-string variation takes precedence over the client-level URL")
    void perUserUrlVariationTakesPrecedenceOverClientUrl() throws IOException {
        // Given
        GrowthBookClient client = initializedClientWithUrl(CLIENT_URL + "?checkout-exp=0");
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());
            scoped.setURL(USER_URL + "?checkout-exp=1");

            // When
            ExperimentResult<String> result = scoped.run(inlineExperiment());

            // Then
            assertEquals(Integer.valueOf(1), result.getVariationId());
            assertFalse(result.getHashUsed());
        } finally {
            client.shutdown();
        }
    }

    @Test
    @DisplayName("Verify: a query-string variation falls back to the client-level URL when no per-user URL is set")
    void urlVariationFallsBackToClientUrl() throws IOException {
        // Given
        GrowthBookClient client = initializedClientWithUrl(CLIENT_URL + "?checkout-exp=1");
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());

            // When
            ExperimentResult<String> result = scoped.run(inlineExperiment());

            // Then
            assertEquals(Integer.valueOf(1), result.getVariationId());
            assertFalse(result.getHashUsed());
        } finally {
            client.shutdown();
        }
    }

    @ParameterizedTest(name = "per-user url = \"{0}\"")
    @ValueSource(strings = {"", "not a url", "://missing-scheme?checkout-exp=1"})
    @DisplayName("Verify: an empty or malformed per-user URL forces no variation and does not fall back to the client URL")
    void emptyOrMalformedPerUserUrlForcesNoVariation(String userUrl) throws IOException {
        // Given
        GrowthBookClient client = initializedClientWithUrl(CLIENT_URL + "?checkout-exp=1");
        try {
            UserScopedGrowthBook scoped = client.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"1\"}").build());
            scoped.setURL(userUrl);

            // When
            ExperimentResult<String> result = scoped.run(inlineExperiment());

            // Then
            assertTrue(result.getHashUsed());
        } finally {
            client.shutdown();
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"setAttributes", "updateAttributes"})
    @DisplayName("Changing attributes drops sticky assignments loaded for the old attributes, so the new user's saved assignment is used")
    void changingAttributesReloadsStickyAssignments(String mutator) throws Exception {
        // Given: the variation user-42 gets without sticky bucketing, and a saved assignment to the other one.
        GrowthBookClient plainClient = initializedClient();
        int naturalVariation;
        try {
            naturalVariation = plainClient.createScopedInstance(
                    UserContext.builder().attributesJson("{\"id\":\"user-42\"}").build())
                    .run(stickyExperiment()).getVariationId();
        } finally {
            plainClient.shutdown();
        }
        int savedVariation = 1 - naturalVariation;
        Map<String, StickyAssignmentsDocument> store = new HashMap<>();
        store.put("id||user-42", new StickyAssignmentsDocument("id", "user-42",
                Collections.singletonMap("checkout-exp__0", VARIATION_KEYS[savedVariation])));
        GrowthBookClient client = initializedClientFrom(Options.builder()
                .stickyBucketService(new InMemoryStickyBucketServiceImpl(store))
                .stickyBucketIdentifierAttributes(Collections.singletonList("id")));
        try {
            // An anonymous request whose sticky assignments were prefetched, then the user logs in.
            UserContext anonymous = client.prefetchStickyBuckets(
                    UserContext.builder().attributesJson("{\"id\":\"anon-1\"}").build()).get();
            UserScopedGrowthBook scoped = client.createScopedInstance(anonymous);
            JsonObject loggedIn = new JsonObject();
            loggedIn.addProperty("id", "user-42");

            // When
            if ("setAttributes".equals(mutator)) {
                scoped.setAttributes(loggedIn);
            } else {
                scoped.updateAttributes(loggedIn);
            }
            ExperimentResult<String> result = scoped.run(stickyExperiment());

            // Then: user-42's saved assignment is read and kept, not replaced by a fresh bucketing.
            assertEquals(savedVariation, result.getVariationId());
            assertTrue(result.getStickyBucketUsed());
            client.flushStickyBucketSaves().get();
            assertEquals(VARIATION_KEYS[savedVariation],
                    store.get("id||user-42").getAssignments().get("checkout-exp__0"));
        } finally {
            client.shutdown();
        }
    }

    private static final String[] VARIATION_KEYS = {"control", "treatment"};

    /** Like {@link #inlineExperiment()}, with variation keys: sticky bucketing stores and matches by key. */
    private static Experiment<String> stickyExperiment() {
        return Experiment.<String>builder()
                .key("checkout-exp")
                .variations(new ArrayList<>(Arrays.asList("control", "treatment")))
                .meta(new ArrayList<>(Arrays.asList(
                        VariationMeta.builder().key(VARIATION_KEYS[0]).build(),
                        VariationMeta.builder().key(VARIATION_KEYS[1]).build())))
                .build();
    }

    private static Experiment<String> inlineExperiment() {
        return Experiment.<String>builder()
                .key("checkout-exp")
                .variations(new ArrayList<>(Arrays.asList("control", "treatment")))
                .build();
    }

    private GrowthBookClient initializedClient() {
        return initializedClient(null);
    }

    private GrowthBookClient initializedClient(TrackingCallbackWithUser trackingCallback) {
        return initializedClientFrom(Options.builder().trackingCallBackWithUser(trackingCallback));
    }

    private GrowthBookClient initializedClientWithUrl(String clientUrl) {
        return initializedClientFrom(Options.builder().allowUrlOverrides(true).url(clientUrl));
    }

    private GrowthBookClient initializedClientFrom(Options.OptionsBuilder builder) {
        Options options = builder
                .apiHost("http://localhost:" + wireMock.port())
                .clientKey(TEST_CLIENT_KEY)
                .isCacheDisabled(true)
                .featureRefreshListenerExecutor(Runnable::run)
                .build();
        GrowthBookClient client = new GrowthBookClient(options);
        assertTrue(client.initialize());
        return client;
    }

    private static final class CountingTrackingCallback implements TrackingCallbackWithUser {
        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public <ValueType> void onTrack(Experiment<ValueType> experiment,
                                        ExperimentResult<ValueType> experimentResult,
                                        UserContext userContext) {
            calls.incrementAndGet();
        }
    }

    private static final class ThrowingTrackingCallback implements TrackingCallbackWithUser {
        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public <ValueType> void onTrack(Experiment<ValueType> experiment,
                                        ExperimentResult<ValueType> experimentResult,
                                        UserContext userContext) {
            calls.incrementAndGet();
            throw new IllegalStateException("tracking failed");
        }
    }

    private static final class CountingPlugin implements GrowthBookPlugin {
        private final AtomicInteger experimentViews = new AtomicInteger();

        @Override
        public <V> void onExperimentViewed(Experiment<V> experiment, ExperimentResult<V> result) {
            experimentViews.incrementAndGet();
        }
    }

    private static final class CountingRunCallback implements ExperimentRunCallback {
        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public <ValueType> void onRun(Experiment<ValueType> experiment,
                                      ExperimentResult<ValueType> experimentResult) {
            calls.incrementAndGet();
        }
    }
}
