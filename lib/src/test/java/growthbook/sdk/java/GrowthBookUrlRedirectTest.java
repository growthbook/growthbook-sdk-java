package growthbook.sdk.java;

import com.google.gson.JsonObject;
import growthbook.sdk.java.callback.TrackingCallback;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.GBContext;
import growthbook.sdk.java.model.UrlTarget;
import growthbook.sdk.java.model.UrlTargetType;
import growthbook.sdk.java.multiusermode.GrowthBookClient;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies {@code getRedirectUrl} on {@link GrowthBook} and {@link GrowthBookClient}: which URL each
 * entry point redirects from, that the experiment is tracked like any other, and how
 * {@code persistQueryString} reaches the model.
 */
class GrowthBookUrlRedirectTest {

    private static final String HOME = "https://www.example.com/home";
    private static final String NEW_HOME = "https://www.example.com/home-new";
    private static final String ABOUT = "https://www.example.com/about";

    @Test
    @DisplayName("Verify: GrowthBook redirects from the context URL and tracks the experiment")
    void growthBookUsesContextUrl() {
        // Given
        AtomicInteger exposures = new AtomicInteger();
        GrowthBook growthBook = new GrowthBook(GBContext.builder()
                .attributesJson("{\"id\":\"user-1\"}")
                .url(HOME + "?ref=ad")
                .trackingCallback(new CountingTrackingCallback(exposures))
                .build());

        // When
        String url = growthBook.getRedirectUrl(experiments());

        // Then
        assertEquals(NEW_HOME, url);
        assertEquals(1, exposures.get());
    }

    @Test
    @DisplayName("Verify: GrowthBook without a context URL never redirects or tracks")
    void growthBookWithoutUrl() {
        // Given
        AtomicInteger exposures = new AtomicInteger();
        GrowthBook growthBook = new GrowthBook(GBContext.builder()
                .attributesJson("{\"id\":\"user-1\"}")
                .trackingCallback(new CountingTrackingCallback(exposures))
                .build());

        // When
        String url = growthBook.getRedirectUrl(experiments());

        // Then
        assertEquals("", url);
        assertEquals(0, exposures.get());
    }

    @Test
    @DisplayName("Verify: GrowthBook carries over the query of the URL it targets, not a later GBContext URL")
    void growthBookPersistsQueryOfTargetedUrl() {
        // Given a GrowthBook built for the home page, whose GBContext URL is then changed directly
        GBContext context = GBContext.builder()
                .attributesJson("{\"id\":\"user-1\"}")
                .url(HOME + "?ref=ad")
                .build();
        GrowthBook growthBook = new GrowthBook(context);
        context.setUrl(ABOUT + "?utm=mail");
        Experiment<JsonObject> experiment = experiments().get(0);
        experiment.setPersistQueryString(true);

        // When
        String url = growthBook.getRedirectUrl(Collections.singletonList(experiment));

        // Then the redirect keeps the query of the URL the experiment was targeted against
        assertEquals(NEW_HOME + "?ref=ad", url);
    }

    @Test
    @DisplayName("Verify: GrowthBookClient redirects from the user URL before the options URL")
    void clientPrefersUserUrl() {
        // Given
        GrowthBookClient client = new GrowthBookClient(Options.builder().url(ABOUT).build());

        // When
        String fromUser = client.getRedirectUrl(experiments(), user(HOME));
        String fromOptions = client.getRedirectUrl(experiments(), user(null));

        // Then
        assertEquals(NEW_HOME, fromUser);
        assertEquals("", fromOptions);
    }

    @Test
    @DisplayName("Verify: GrowthBookClient falls back to the options URL")
    void clientFallsBackToOptionsUrl() {
        // Given
        GrowthBookClient client = new GrowthBookClient(Options.builder().url(HOME).build());

        // When
        String url = client.getRedirectUrl(experiments(), user(null));

        // Then
        assertEquals(NEW_HOME, url);
    }

    @Test
    @DisplayName("Verify: persistQueryString is read from experiment JSON")
    void persistQueryStringDeserializes() {
        // Given
        String json = "{\"key\":\"redirect\",\"variations\":[{},{\"urlRedirect\":\"" + NEW_HOME + "\"}],"
                + "\"urlPatterns\":[{\"type\":\"simple\",\"include\":true,\"pattern\":\"" + HOME + "\"}],"
                + "\"persistQueryString\":true}";

        // When
        Experiment<?> experiment = GrowthBookJsonUtils.getInstance().gson.fromJson(json, Experiment.class);

        // Then
        assertTrue(experiment.getPersistQueryString());
    }

    @Test
    @DisplayName("Verify: the constructor without persistQueryString still exists and leaves it null")
    void legacyConstructorLeavesPersistQueryStringNull() {
        // When
        Experiment<String> experiment = new Experiment<>("redirect", new ArrayList<>(Arrays.asList("a", "b")),
                null, null, null, null, null, null, null, "id", null, null, null, null, null, null, null,
                null, null, null, null, new HashMap<String, Object>(), new ArrayList<UrlTarget>());

        // Then
        assertNull(experiment.getPersistQueryString());
        assertEquals(Collections.emptyList(), experiment.getUrlPatterns());
    }

    private static List<Experiment<JsonObject>> experiments() {
        JsonObject redirect = new JsonObject();
        redirect.addProperty("urlRedirect", NEW_HOME);
        return Collections.singletonList(Experiment.<JsonObject>builder()
                .key("home-redirect")
                .variations(new ArrayList<>(Arrays.asList(new JsonObject(), redirect)))
                .weights(new ArrayList<>(Arrays.asList(0.0, 1.0)))
                .urlPatterns(new ArrayList<>(Collections.singletonList(UrlTarget.builder()
                        .type(UrlTargetType.SIMPLE)
                        .include(true)
                        .pattern(HOME)
                        .build())))
                .build());
    }

    private static UserContext user(String url) {
        return UserContext.builder().attributesJson("{\"id\":\"user-1\"}").url(url).build();
    }

    private static final class CountingTrackingCallback implements TrackingCallback {
        private final AtomicInteger count;

        CountingTrackingCallback(AtomicInteger count) {
            this.count = count;
        }

        @Override
        public <T> void onTrack(Experiment<T> experiment, ExperimentResult<T> experimentResult) {
            count.incrementAndGet();
        }
    }
}
