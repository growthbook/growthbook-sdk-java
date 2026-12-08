package growthbook.sdk.java.multiusermode;

import com.google.gson.JsonObject;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;
import growthbook.sdk.java.model.Feature;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import growthbook.sdk.java.multiusermode.util.TransformationUtil;
import growthbook.sdk.java.repository.FeatureSnapshot;
import growthbook.sdk.java.repository.GBFeaturesRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;

import static growthbook.sdk.java.multiusermode.GrowthBookClientTestFixtures.createDefaultOptions;
import static growthbook.sdk.java.multiusermode.GrowthBookClientTestFixtures.createMockBuilder;
import static growthbook.sdk.java.multiusermode.GrowthBookClientTestFixtures.createMockRepository;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Verifies that {@link GrowthBookClient#getAllResults()} accumulates experiments client-wide across
 * users — from direct {@link GrowthBookClient#run} calls and experiments triggered by feature rules —
 * and that shutdown clears them.
 */
class GrowthBookClientGetAllResultsTest {

    private static final String EXPERIMENT_FEATURES_JSON =
            "{\"signup-copy\":{\"defaultValue\":false,\"rules\":[{\"key\":\"signup-copy-exp\","
                    + "\"variations\":[false,true],\"coverage\":1,\"hashAttribute\":\"id\"}]},"
                    + "\"pricing\":{\"defaultValue\":false,\"rules\":[{\"key\":\"pricing-exp\","
                    + "\"variations\":[false,true],\"coverage\":0,\"hashAttribute\":\"id\"}]}}";

    @Test
    @DisplayName("Verify: feature-triggered experiments of different users are visible client-wide")
    void featureTriggeredExperimentsVisibleClientWide() {
        // Given
        GBFeaturesRepository.GBFeaturesRepositoryBuilder builder = builderWithExperimentFeatures();
        try (MockedStatic<GBFeaturesRepository> mocked = mockStatic(GBFeaturesRepository.class)) {
            mocked.when(GBFeaturesRepository::builder).thenReturn(builder);
            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            assertTrue(client.initialize());

            // When
            client.evalFeature("signup-copy", Object.class, userContext("user-1"));
            client.evalFeature("pricing", Object.class, userContext("user-2"));

            // Then
            Map<String, ExperimentResult<?>> results = client.getAllResults();
            assertEquals(2, results.size());
            assertTrue(results.get("signup-copy-exp").getInExperiment());
            assertFalse(results.get("pricing-exp").getInExperiment());
        }
    }

    @Test
    @DisplayName("Verify: an asynchronously evaluated feature-triggered experiment is recorded")
    void asyncFeatureTriggeredExperimentIsRecorded() throws Exception {
        // Given
        GBFeaturesRepository.GBFeaturesRepositoryBuilder builder = builderWithExperimentFeatures();
        try (MockedStatic<GBFeaturesRepository> mocked = mockStatic(GBFeaturesRepository.class)) {
            mocked.when(GBFeaturesRepository::builder).thenReturn(builder);
            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            assertTrue(client.initialize());

            // When
            client.evalFeatureAsync("signup-copy", Object.class, userContext("user-1")).get();

            // Then
            assertTrue(client.getAllResults().containsKey("signup-copy-exp"));
        }
    }

    @Test
    @DisplayName("Verify: direct run and feature-triggered results coexist in getAllResults")
    void directRunAndFeatureTriggeredResultsCoexist() {
        // Given
        GBFeaturesRepository.GBFeaturesRepositoryBuilder builder = builderWithExperimentFeatures();
        try (MockedStatic<GBFeaturesRepository> mocked = mockStatic(GBFeaturesRepository.class)) {
            mocked.when(GBFeaturesRepository::builder).thenReturn(builder);
            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            assertTrue(client.initialize());

            // When
            client.run(directExperiment("direct-exp"), userContext("user-1"));
            client.evalFeature("signup-copy", Object.class, userContext("user-1"));

            // Then
            Map<String, ExperimentResult<?>> results = client.getAllResults();
            assertTrue(results.containsKey("direct-exp"));
            assertTrue(results.containsKey("signup-copy-exp"));
        }
    }

    @Test
    @DisplayName("Verify: an experiment with a null key is not tracked")
    void nullExperimentKeyIsNotTracked() {
        // Given
        GBFeaturesRepository.GBFeaturesRepositoryBuilder builder = builderWithExperimentFeatures();
        try (MockedStatic<GBFeaturesRepository> mocked = mockStatic(GBFeaturesRepository.class)) {
            mocked.when(GBFeaturesRepository::builder).thenReturn(builder);
            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            assertTrue(client.initialize());

            // When
            client.run(directExperiment(null), userContext("user-1"));

            // Then
            assertTrue(client.getAllResults().isEmpty());
        }
    }

    @Test
    @DisplayName("Verify: shutdown clears feature-triggered results and later evaluations are not recorded")
    void shutdownClearsAndStopsRecordingFeatureTriggeredResults() {
        // Given
        GBFeaturesRepository.GBFeaturesRepositoryBuilder builder = builderWithExperimentFeatures();
        try (MockedStatic<GBFeaturesRepository> mocked = mockStatic(GBFeaturesRepository.class)) {
            mocked.when(GBFeaturesRepository::builder).thenReturn(builder);
            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            assertTrue(client.initialize());
            client.evalFeature("signup-copy", Object.class, userContext("user-1"));
            assertFalse(client.getAllResults().isEmpty());

            // When
            client.shutdown();
            client.evalFeature("signup-copy", Object.class, userContext("user-1"));

            // Then
            assertTrue(client.getAllResults().isEmpty());
        }
    }

    @Test
    @DisplayName("Verify: the getAllResults snapshot of feature-triggered results is unmodifiable")
    void getAllResultsSnapshotIsUnmodifiable() {
        // Given
        GBFeaturesRepository.GBFeaturesRepositoryBuilder builder = builderWithExperimentFeatures();
        try (MockedStatic<GBFeaturesRepository> mocked = mockStatic(GBFeaturesRepository.class)) {
            mocked.when(GBFeaturesRepository::builder).thenReturn(builder);
            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            assertTrue(client.initialize());
            client.evalFeature("signup-copy", Object.class, userContext("user-1"));

            // When
            Map<String, ExperimentResult<?>> results = client.getAllResults();

            // Then
            assertThrows(UnsupportedOperationException.class, results::clear);
        }
    }

    private static GBFeaturesRepository.GBFeaturesRepositoryBuilder builderWithExperimentFeatures() {
        GBFeaturesRepository repository = createMockRepository();
        Map<String, Feature<?>> features = TransformationUtil.transformFeatures(EXPERIMENT_FEATURES_JSON);
        when(repository.getParsedFeatures()).thenReturn(features);
        when(repository.getFeaturesJson()).thenReturn(EXPERIMENT_FEATURES_JSON);
        when(repository.getFeatureSnapshot())
                .thenReturn(FeatureSnapshot.of(EXPERIMENT_FEATURES_JSON, "{}", features, new JsonObject()));
        return createMockBuilder(repository);
    }

    private static UserContext userContext(String id) {
        JsonObject attributes = new JsonObject();
        attributes.addProperty("id", id);
        return UserContext.builder().attributes(attributes).build();
    }

    private static Experiment<Object> directExperiment(String key) {
        return Experiment.builder()
                .key(key)
                .variations(new ArrayList<Object>(Arrays.asList("control", "variant")))
                .coverage(1.0)
                .hashAttribute("id")
                .build();
    }
}
