package growthbook.sdk.java.multiusermode;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import growthbook.sdk.java.callback.ExperimentRunCallback;
import growthbook.sdk.java.callback.FeatureRefreshCallback;
import growthbook.sdk.java.listener.FeatureRefreshListener;
import growthbook.sdk.java.listener.FeatureRefreshSubscription;
import growthbook.sdk.java.exception.FeatureFetchException;
import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.Feature;
import growthbook.sdk.java.model.FeatureKey;
import growthbook.sdk.java.model.FeatureRefreshEvent;
import growthbook.sdk.java.model.FeatureRefreshSource;
import growthbook.sdk.java.model.FeatureResult;
import growthbook.sdk.java.model.FeatureResultSource;
import growthbook.sdk.java.model.HttpHeaders;
import growthbook.sdk.java.model.TypedKey;
import growthbook.sdk.java.multiusermode.configurations.Options;
import growthbook.sdk.java.multiusermode.configurations.UserContext;
import growthbook.sdk.java.multiusermode.util.TransformationUtil;
import growthbook.sdk.java.repository.FeatureRefreshStrategy;
import growthbook.sdk.java.repository.FeatureSnapshot;
import growthbook.sdk.java.repository.GBFeaturesRepository;
import growthbook.sdk.java.repository.RefreshMode;
import growthbook.sdk.java.stickyBucketing.StickyBucketService;
import growthbook.sdk.java.testhelpers.TestCasesJsonHelper;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static growthbook.sdk.java.multiusermode.GrowthBookClientTestFixtures.createDefaultOptions;
import static growthbook.sdk.java.multiusermode.GrowthBookClientTestFixtures.createMockBuilder;
import static growthbook.sdk.java.multiusermode.GrowthBookClientTestFixtures.createMockRepository;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;


class GrowthBookClientTest {

    private final TestCasesJsonHelper helper = TestCasesJsonHelper.getInstance();
    private final GrowthBookJsonUtils jsonUtils = GrowthBookJsonUtils.getInstance();

    private GBFeaturesRepository mockRepository;
    private GBFeaturesRepository.GBFeaturesRepositoryBuilder mockBuilder;

    @Test
    void test_initialization_withValidConfiguration() throws FeatureFetchException {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        FeatureRefreshCallback mockCallback = mock(FeatureRefreshCallback.class);


        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            Options options = createDefaultOptions(mockCallback);

            GrowthBookClient client = new GrowthBookClient(options);
            assertTrue(client.initialize());

            verify(mockRepository).initialize(true);
            verify(mockRepository).onFeaturesRefresh(mockCallback);
            verify(mockRepository).addFeatureRefreshListener(any());
        }
    }

    @Test
    void initialize_sseReconnectDisabled_passesReconnectFlagFalseToRepository() throws FeatureFetchException {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            Options options = Options.builder()
                    .apiHost("https://custom.growthbook.io")
                    .clientKey("custom_key")
                    .decryptionKey("test_key")
                    .refreshStrategy(FeatureRefreshStrategy.STALE_WHILE_REVALIDATE)
                    .sseReconnectOnFailure(false)
                    .build();

            GrowthBookClient client = new GrowthBookClient(options);
            assertTrue(client.initialize());

            verify(mockRepository).initialize(false);
            verify(mockRepository, never()).initialize(true);
        }
    }

    @Test
    void evaluation_beforeInitialize_fallsBackToAnEmptyGlobalContext() {
        // With no global context the evaluators see null: globally forced values are ignored and
        // an experiment with a condition throws when it reads saved groups. The client must behave
        // as if it holds an empty feature set instead.
        Map<String, Object> globalForcedFeatures = new HashMap<>();
        globalForcedFeatures.put("forced-feature", true);
        Options options = Options.builder()
                .apiHost("https://custom.growthbook.io")
                .clientKey("custom_key")
                .globalForcedFeatureValues(globalForcedFeatures)
                .build();

        GrowthBookClient client = new GrowthBookClient(options);
        UserContext userContext = UserContext.builder().attributesJson("{\"id\":\"user-1\"}").build();

        assertTrue(client.isOn("forced-feature", userContext));
        assertEquals(FeatureResultSource.OVERRIDE,
                client.evalFeature("forced-feature", Object.class, userContext).getSource());
        assertEquals(FeatureResultSource.UNKNOWN_FEATURE,
                client.evalFeature("not-forced", Object.class, userContext).getSource());
    }

    @Test
    void run_beforeInitialize_withConditionDoesNotThrow() {
        GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
        UserContext userContext = UserContext.builder().attributesJson("{\"id\":\"user-1\"}").build();

        Experiment<String> experiment = Experiment.<String>builder()
                .key("exp-1")
                .variations(new ArrayList<>(Arrays.asList("a", "b")))
                .conditionJson(GrowthBookJsonUtils.getInstance().gson
                        .fromJson("{\"id\":\"user-1\"}", JsonObject.class))
                .build();

        assertDoesNotThrow(() -> client.run(experiment, userContext));
    }

    @Test
    void evaluation_afterFailedInitialize_stillUsesGlobalForcedValues() {
        Map<String, Object> globalForcedFeatures = new HashMap<>();
        globalForcedFeatures.put("forced-feature", true);
        Options options = Options.builder()
                .apiHost("https://custom.growthbook.io")
                .clientKey("custom_key")
                .globalForcedFeatureValues(globalForcedFeatures)
                .build();

        mockRepository = mock(GBFeaturesRepository.class);
        mockBuilder = createMockBuilder(mockRepository);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(options);
            assertFalse(client.initialize());

            UserContext userContext = UserContext.builder().attributesJson("{\"id\":\"user-1\"}").build();
            assertTrue(client.isOn("forced-feature", userContext));
        }
    }

    @Test
    void refreshFeatures_forceRefreshBlocksOnRepositoryRefresh() throws Exception {
        // Callers force a refresh so they can evaluate fresh values on the next line, so the
        // client must take the repository's blocking path. requestFeatureRefresh() returns
        // before the fetch completes and would hand them stale values.
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(mock(FeatureRefreshCallback.class)));
            client.initialize();

            client.refreshFeatures(RefreshMode.FORCE);

            verify(mockRepository).refreshFeatures(RefreshMode.FORCE);
            verify(mockRepository, never()).requestFeatureRefresh(RefreshMode.FORCE);
        }
    }

    @Test
    void refreshFeatures_defaultModeAlsoBlocksOnRepositoryRefresh() throws Exception {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(mock(FeatureRefreshCallback.class)));
            client.initialize();

            client.refreshFeatures();

            verify(mockRepository).refreshFeatures(RefreshMode.DEFAULT);
            verify(mockRepository, never()).requestFeatureRefresh(any());
        }
    }

    @Test
    void refreshFeatures_repositoryFailureIsLoggedNotPropagated() throws Exception {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        doThrow(new FeatureFetchException(FeatureFetchException.FeatureFetchErrorCode.NO_RESPONSE_ERROR))
                .when(mockRepository).refreshFeatures(RefreshMode.FORCE);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            client.initialize();

            assertDoesNotThrow(() -> client.refreshFeatures(RefreshMode.FORCE));
        }
    }

    @Test
    void test_featureRefreshListener_receivesSuccessEvent() {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        FeatureRefreshListener listener = mock(FeatureRefreshListener.class);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            client.addFeatureRefreshListener(listener);

            assertTrue(client.initialize());

            ArgumentCaptor<FeatureRefreshListener> repositoryListenerCaptor =
                    ArgumentCaptor.forClass(FeatureRefreshListener.class);
            verify(mockRepository).addFeatureRefreshListener(repositoryListenerCaptor.capture());

            FeatureRefreshEvent repositoryEvent = FeatureRefreshEvent.success(
                    true,
                    false,
                    1,
                    FeatureRefreshSource.INITIALIZATION,
                    FeatureRefreshStrategy.STALE_WHILE_REVALIDATE,
                    12
            );
            repositoryListenerCaptor.getValue().onRefresh(repositoryEvent);

            ArgumentCaptor<FeatureRefreshEvent> eventCaptor =
                    ArgumentCaptor.forClass(FeatureRefreshEvent.class);
            verify(listener).onRefresh(eventCaptor.capture());

            FeatureRefreshEvent event = eventCaptor.getValue();
            assertTrue(event.isSuccessful());
            assertTrue(event.isFeaturesChanged());
            assertFalse(event.isLoadedFromCache());
            assertNull(event.getError());
            assertEquals(1, event.getActiveFeatureCount());
            assertEquals(FeatureRefreshSource.INITIALIZATION, event.getSource());
            assertEquals(FeatureRefreshStrategy.STALE_WHILE_REVALIDATE, event.getRefreshStrategy());
            assertEquals(12, event.getDurationMillis());
            assertNotNull(event.getTimestamp());
        }
    }

    @Test
    void test_featureRefreshListener_receivesFailureEvent() {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        FeatureRefreshListener listener = mock(FeatureRefreshListener.class);
        RuntimeException error = new RuntimeException("refresh failed");

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            client.addFeatureRefreshListener(listener);

            assertTrue(client.initialize());

            ArgumentCaptor<FeatureRefreshListener> repositoryListenerCaptor =
                    ArgumentCaptor.forClass(FeatureRefreshListener.class);
            verify(mockRepository).addFeatureRefreshListener(repositoryListenerCaptor.capture());

            FeatureRefreshEvent repositoryEvent = FeatureRefreshEvent.failure(
                    error,
                    false,
                    true,
                    1,
                    FeatureRefreshSource.SSE,
                    FeatureRefreshStrategy.STALE_WHILE_REVALIDATE,
                    8
            );
            repositoryListenerCaptor.getValue().onRefresh(repositoryEvent);

            ArgumentCaptor<FeatureRefreshEvent> eventCaptor =
                    ArgumentCaptor.forClass(FeatureRefreshEvent.class);
            verify(listener).onRefresh(eventCaptor.capture());

            FeatureRefreshEvent event = eventCaptor.getValue();
            assertFalse(event.isSuccessful());
            assertFalse(event.isFeaturesChanged());
            assertTrue(event.isLoadedFromCache());
            assertSame(error, event.getError());
            assertEquals(1, event.getActiveFeatureCount());
            assertEquals(FeatureRefreshSource.SSE, event.getSource());
            assertEquals(FeatureRefreshStrategy.STALE_WHILE_REVALIDATE, event.getRefreshStrategy());
            assertEquals(8, event.getDurationMillis());
            assertNotNull(event.getTimestamp());
        }
    }

    @Test
    void test_featureRefreshListener_receivesEventWhenGlobalContextRefreshFails() {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        FeatureRefreshListener listener = mock(FeatureRefreshListener.class);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            client.addFeatureRefreshListener(listener);

            assertTrue(client.initialize());

            ArgumentCaptor<FeatureRefreshListener> repositoryListenerCaptor =
                    ArgumentCaptor.forClass(FeatureRefreshListener.class);
            verify(mockRepository).addFeatureRefreshListener(repositoryListenerCaptor.capture());

            FeatureRefreshEvent repositoryEvent = successEvent();
            when(mockRepository.getFeatureSnapshot()).thenThrow(new IllegalStateException("feature state unavailable"));
            repositoryListenerCaptor.getValue().onRefresh(repositoryEvent);

            verify(listener).onRefresh(repositoryEvent);
        }
    }

    @Test
    void test_featureRefreshListener_skipsGlobalContextRefreshWhenFeaturesUnchanged() {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        FeatureRefreshListener listener = mock(FeatureRefreshListener.class);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            client.addFeatureRefreshListener(listener);

            assertTrue(client.initialize());

            ArgumentCaptor<FeatureRefreshListener> repositoryListenerCaptor =
                    ArgumentCaptor.forClass(FeatureRefreshListener.class);
            verify(mockRepository).addFeatureRefreshListener(repositoryListenerCaptor.capture());

            // Ignore feature reads performed during initialization; assert only on the unchanged event below.
            clearInvocations(mockRepository);

            FeatureRefreshEvent unchangedEvent = FeatureRefreshEvent.success(
                    false,
                    false,
                    1,
                    FeatureRefreshSource.POLLING,
                    FeatureRefreshStrategy.STALE_WHILE_REVALIDATE,
                    1
            );
            repositoryListenerCaptor.getValue().onRefresh(unchangedEvent);

            // Listener is always notified, but the global context is not rebuilt when nothing changed.
            verify(listener).onRefresh(unchangedEvent);
            verify(mockRepository, never()).getFeatureSnapshot();
        }
    }

    @Test
    void test_removeFeatureRefreshListener_stopsNotifications() {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        FeatureRefreshListener listener = mock(FeatureRefreshListener.class);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            client.addFeatureRefreshListener(listener);
            client.removeFeatureRefreshListener(listener);

            assertTrue(client.initialize());

            ArgumentCaptor<FeatureRefreshListener> repositoryListenerCaptor =
                    ArgumentCaptor.forClass(FeatureRefreshListener.class);
            verify(mockRepository).addFeatureRefreshListener(repositoryListenerCaptor.capture());
            repositoryListenerCaptor.getValue().onRefresh(successEvent());

            verify(listener, never()).onRefresh(any());
        }
    }

    @Test
    void test_featureRefreshSubscription_stopsNotificationsWhenClosed() {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        FeatureRefreshListener listener = mock(FeatureRefreshListener.class);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            FeatureRefreshSubscription subscription = client.subscribeFeatureRefreshListener(listener);
            subscription.close();
            subscription.close();
            assertTrue(client.initialize());

            ArgumentCaptor<FeatureRefreshListener> repositoryListenerCaptor =
                    ArgumentCaptor.forClass(FeatureRefreshListener.class);
            verify(mockRepository).addFeatureRefreshListener(repositoryListenerCaptor.capture());
            repositoryListenerCaptor.getValue().onRefresh(successEvent());

            verify(listener, never()).onRefresh(any());
        }
    }

    @Test
    void test_featureRefreshListener_usesConfiguredExecutor() {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        FeatureRefreshListener listener = mock(FeatureRefreshListener.class);
        Executor executor = mock(Executor.class);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            Options options = Options.builder()
                    .apiHost("https://custom.growthbook.io")
                    .clientKey("custom_key")
                    .decryptionKey("test_key")
                    .refreshStrategy(FeatureRefreshStrategy.STALE_WHILE_REVALIDATE)
                    .featureRefreshListenerExecutor(executor)
                    .build();
            GrowthBookClient client = new GrowthBookClient(options);
            client.addFeatureRefreshListener(listener);
            assertTrue(client.initialize());

            ArgumentCaptor<FeatureRefreshListener> repositoryListenerCaptor =
                    ArgumentCaptor.forClass(FeatureRefreshListener.class);
            verify(mockRepository).addFeatureRefreshListener(repositoryListenerCaptor.capture());
            FeatureRefreshEvent event = successEvent();
            repositoryListenerCaptor.getValue().onRefresh(event);

            ArgumentCaptor<Runnable> runnableCaptor = ArgumentCaptor.forClass(Runnable.class);
            verify(executor).execute(runnableCaptor.capture());
            verify(listener, never()).onRefresh(any());

            runnableCaptor.getValue().run();
            verify(listener).onRefresh(event);
        }
    }

    @Test
    void test_featureRefreshListener_rejectedByExecutor_isDroppedNotRunOnRefreshThread() {
        // The listener executor exists so listeners never block polling or SSE updates. Falling
        // back to running the listener inline would do exactly that, on the thread that performed
        // the refresh, and it would override the back-pressure a rejecting executor asks for.
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        FeatureRefreshListener listener = mock(FeatureRefreshListener.class);
        Executor rejectingExecutor = command -> {
            throw new RejectedExecutionException("queue full");
        };

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            Options options = Options.builder()
                    .apiHost("https://custom.growthbook.io")
                    .clientKey("custom_key")
                    .decryptionKey("test_key")
                    .refreshStrategy(FeatureRefreshStrategy.STALE_WHILE_REVALIDATE)
                    .featureRefreshListenerExecutor(rejectingExecutor)
                    .build();
            GrowthBookClient client = new GrowthBookClient(options);
            client.addFeatureRefreshListener(listener);
            assertTrue(client.initialize());

            ArgumentCaptor<FeatureRefreshListener> repositoryListenerCaptor =
                    ArgumentCaptor.forClass(FeatureRefreshListener.class);
            verify(mockRepository).addFeatureRefreshListener(repositoryListenerCaptor.capture());

            // Publishing must not propagate the rejection to the refresh caller either.
            assertDoesNotThrow(() -> repositoryListenerCaptor.getValue().onRefresh(successEvent()));

            verify(listener, never()).onRefresh(any());
        }
    }

    @Test
    void test_shutdown_doesNotStopCallerSuppliedExecutor() {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        ExecutorService suppliedExecutor = mock(ExecutorService.class);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            Options options = Options.builder()
                    .apiHost("https://custom.growthbook.io")
                    .clientKey("custom_key")
                    .decryptionKey("test_key")
                    .refreshStrategy(FeatureRefreshStrategy.STALE_WHILE_REVALIDATE)
                    .featureRefreshListenerExecutor(suppliedExecutor)
                    .build();
            GrowthBookClient client = new GrowthBookClient(options);
            assertTrue(client.initialize());

            client.shutdown();

            verify(mockRepository).shutdown();
            verify(suppliedExecutor, never()).shutdown();
        }
    }

    @Test
    void test_initialization_withFailedFeatureFetch() throws FeatureFetchException {
        // Configures a mock repository that simulates initialization failure
        mockRepository = mock(GBFeaturesRepository.class);
        when(mockRepository.getInitialized()).thenReturn(false);
        doThrow(new FeatureFetchException(FeatureFetchException
                .FeatureFetchErrorCode.NO_RESPONSE_ERROR)).when(mockRepository).initialize(anyBoolean());

        // create the mock builder instance
        mockBuilder = createMockBuilder(mockRepository);

        FeatureRefreshCallback mockCallback = mock(FeatureRefreshCallback.class);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            // Initialize client
            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(mockCallback));

            // 5. Test initialization fails
            boolean result = client.initialize();
            assertFalse(result);

            // 6. Verify initialize was called and threw exception
            verify(mockRepository).initialize(anyBoolean());
        }
    }

    @Test
    void test_initializeCanRetryAfterRepositoryInitializationFails() throws FeatureFetchException {
        GBFeaturesRepository failedRepository = mock(GBFeaturesRepository.class);
        when(failedRepository.getInitialized()).thenReturn(false);
        doThrow(new FeatureFetchException(FeatureFetchException.FeatureFetchErrorCode.NO_RESPONSE_ERROR))
                .when(failedRepository).initialize(anyBoolean());

        GBFeaturesRepository successfulRepository = createMockRepository();
        GBFeaturesRepository.GBFeaturesRepositoryBuilder failedBuilder = createMockBuilder(failedRepository);
        GBFeaturesRepository.GBFeaturesRepositoryBuilder successfulBuilder = createMockBuilder(successfulRepository);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(failedBuilder, successfulBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(mock(FeatureRefreshCallback.class)));

            assertFalse(client.initialize());
            assertTrue(client.initialize());

            verify(failedRepository).initialize(anyBoolean());
            verify(failedRepository).shutdown();
            verify(successfulRepository).initialize(anyBoolean());
        }
    }

    @Test
    void test_refreshFeature_beforeInitializeDoesNotThrow() {
        GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));

        assertDoesNotThrow(client::refreshFeature);
    }

    @Test
    void test_refreshForRemoteEval_beforeInitializeDoesNotThrow() {
        GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));

        assertDoesNotThrow(() -> client.refreshForRemoteEval(null));
    }

    @Test
    void setGlobalAttributes_validJson_parsesJsonObject() {
        Options options = Options.builder().build();
        GrowthBookClient client = new GrowthBookClient(options);

        client.setGlobalAttributes("{\"id\":\"user-1\",\"plan\":\"pro\"}");

        assertNotNull(options.getGlobalAttributes());
        assertEquals("user-1", options.getGlobalAttributes().get("id").getAsString());
        assertEquals("pro", options.getGlobalAttributes().get("plan").getAsString());
    }

    @Test
    void setGlobalAttributes_validJson_storesAttributesJson() {
        Options options = Options.builder().build();
        GrowthBookClient client = new GrowthBookClient(options);

        client.setGlobalAttributes("{\"id\":\"user-1\"}");

        assertEquals("{\"id\":\"user-1\"}", options.getAttributesJson());
    }

    @Test
    void setGlobalAttributes_null_setsEmptyJsonObject() {
        Options options = Options.builder().build();
        GrowthBookClient client = new GrowthBookClient(options);

        client.setGlobalAttributes(null);

        assertNull(options.getAttributesJson());
        assertNotNull(options.getGlobalAttributes());
        assertEquals(0, options.getGlobalAttributes().size());
    }

    @Test
    void setGlobalAttributes_calledTwice_overwritesPreviousValue() {
        Options options = Options.builder().build();
        GrowthBookClient client = new GrowthBookClient(options);

        client.setGlobalAttributes("{\"id\":\"first\"}");
        client.setGlobalAttributes("{\"id\":\"second\"}");

        assertEquals("{\"id\":\"second\"}", options.getAttributesJson());
        assertEquals("second", options.getGlobalAttributes().get("id").getAsString());
    }

    @Test
    void setGlobalForceFeatures_validMap_storesMapOnOptions() {
        Options options = Options.builder().build();
        GrowthBookClient client = new GrowthBookClient(options);

        Map<String, Object> forcedFeatures = new HashMap<>();
        forcedFeatures.put("dark-mode", true);
        forcedFeatures.put("max-items", 10);

        client.setGlobalForceFeatures(forcedFeatures);

        assertEquals(forcedFeatures, options.getGlobalForcedFeatureValues());
    }

    @Test
    void setGlobalForceFeatures_null_clearsMap() {
        Options options = Options.builder()
                .globalForcedFeatureValues(new HashMap<>())
                .build();
        GrowthBookClient client = new GrowthBookClient(options);

        client.setGlobalForceFeatures(null);

        assertNull(options.getGlobalForcedFeatureValues());
    }

    @Test
    void setGlobalForceFeatures_calledTwice_overwritesPreviousMap() {
        Options options = Options.builder().build();
        GrowthBookClient client = new GrowthBookClient(options);

        Map<String, Object> first = new HashMap<>();
        first.put("feature-a", true);
        client.setGlobalForceFeatures(first);

        Map<String, Object> second = new HashMap<>();
        second.put("feature-b", false);
        client.setGlobalForceFeatures(second);

        assertFalse(options.getGlobalForcedFeatureValues().containsKey("feature-a"));
        assertTrue(options.getGlobalForcedFeatureValues().containsKey("feature-b"));
    }

    @Test
    void setGlobalForceVariations_validMap_storesMapOnOptions() {
        Options options = Options.builder().build();
        GrowthBookClient client = new GrowthBookClient(options);

        Map<String, Integer> forcedVariations = new HashMap<>();
        forcedVariations.put("experiment-1", 1);
        forcedVariations.put("experiment-2", 0);

        client.setGlobalForceVariations(forcedVariations);

        assertEquals(forcedVariations, options.getGlobalForcedVariationsMap());
    }

    @Test
    void setGlobalForceVariations_null_clearsMap() {
        Options options = Options.builder()
                .globalForcedVariationsMap(new HashMap<>())
                .build();
        GrowthBookClient client = new GrowthBookClient(options);

        client.setGlobalForceVariations(null);

        assertNotNull(options.getGlobalForcedVariationsMap());
        assertTrue(options.getGlobalForcedVariationsMap().isEmpty());
    }

    @Test
    void setGlobalForceVariations_calledTwice_overwritesPreviousMap() {
        Options options = Options.builder().build();
        GrowthBookClient client = new GrowthBookClient(options);

        Map<String, Integer> first = new HashMap<>();
        first.put("exp-a", 1);
        client.setGlobalForceVariations(first);

        Map<String, Integer> second = new HashMap<>();
        second.put("exp-b", 0);
        client.setGlobalForceVariations(second);

        assertFalse(options.getGlobalForcedVariationsMap().containsKey("exp-a"));
        assertTrue(options.getGlobalForcedVariationsMap().containsKey("exp-b"));
    }

    @Test
    void test_clientsUseIndependentRepositories() throws FeatureFetchException {
        GBFeaturesRepository firstRepository = createMockRepository();
        GBFeaturesRepository secondRepository = createMockRepository();
        GBFeaturesRepository.GBFeaturesRepositoryBuilder firstBuilder = createMockBuilder(firstRepository);
        GBFeaturesRepository.GBFeaturesRepositoryBuilder secondBuilder = createMockBuilder(secondRepository);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(firstBuilder, secondBuilder);

            GrowthBookClient firstClient = new GrowthBookClient(createDefaultOptions(null));
            GrowthBookClient secondClient = new GrowthBookClient(createDefaultOptions(null));

            assertTrue(firstClient.initialize());
            assertTrue(secondClient.initialize());

            verify(firstRepository).initialize(anyBoolean());
            verify(secondRepository).initialize(anyBoolean());

            firstClient.shutdown();
            verify(firstRepository).shutdown();
            verify(secondRepository, never()).shutdown();
        }
    }

    @Test
    void test_shutdownDuringInitializationClosesRepositoryAfterInitializationExits() throws FeatureFetchException {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        GrowthBookClient[] clientHolder = new GrowthBookClient[1];

        doAnswer(invocation -> {
            clientHolder[0].shutdown();
            return null;
        }).when(mockRepository).initialize(anyBoolean());

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            clientHolder[0] = client;

            assertFalse(client.initialize());

            verify(mockRepository).initialize(anyBoolean());
            verify(mockRepository).shutdown();
        }
    }

    @Test
    void test_shutdownBeforeRepositoryInitializationSkipsRepositoryInitialization() throws FeatureFetchException {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        GrowthBookClient[] clientHolder = new GrowthBookClient[1];

        when(mockBuilder.build()).thenAnswer(invocation -> {
            clientHolder[0].shutdown();
            return mockRepository;
        });

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            clientHolder[0] = client;

            assertFalse(client.initialize());

            verify(mockRepository, never()).onFeaturesRefresh(any());
            verify(mockRepository, never()).addFeatureRefreshListener(any());
            verify(mockRepository, never()).initialize(anyBoolean());
            verify(mockRepository).shutdown();
        }
    }

    @Test
    void run_sameResultMultipleTimes_firesCallbackOnce() {
        GrowthBookClient subject = new GrowthBookClient();
        ExperimentRunCallback mockCallback = mock(ExperimentRunCallback.class);
        Experiment<String> mockExperiment = Experiment.<String>builder().key("my-experiment").build();

        subject.subscribe(mockCallback);
        subject.run(mockExperiment, UserContext.builder().build());
        subject.run(mockExperiment, UserContext.builder().build());
        subject.run(mockExperiment, UserContext.builder().build());

        verify(mockCallback, times(1)).onRun(any(), any());
    }

    @Test
    void isOn_enabledFeature_returnsTrueAndIsOffReturnsFalse() {
        String featureKey = "price";
        String attributes = "{ \"user\": \"standard\" }";
        String demoFeaturesJson = TestCasesJsonHelper.getInstance().getDemoFeaturesJson();

        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);

        Map<String, Feature<?>> parsedFeatures = TransformationUtil.transformFeatures(demoFeaturesJson);
        when(mockRepository.getParsedFeatures()).thenReturn(parsedFeatures);
        when(mockRepository.getFeatureSnapshot()).thenReturn(FeatureSnapshot.of("{}", "{}", parsedFeatures, new JsonObject()));

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            client.initialize();

            UserContext userContext = UserContext.builder().attributesJson(attributes).build();

            FeatureResult<Float> floatFeatureResult = client.evalFeature(featureKey, Float.class, userContext);

            Boolean on = client.isOn(featureKey, userContext);
            Boolean off = client.isOff(featureKey, userContext);

            assertTrue(on);
            assertFalse(off);
            assertTrue(floatFeatureResult.isOn());
        }
    }

    @Test
    void test_shutdown_withANonInitializedClient() {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        FeatureRefreshCallback mockCallback = mock(FeatureRefreshCallback.class);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            Options options = createDefaultOptions(mockCallback);

            GrowthBookClient client = new GrowthBookClient(options);

            client.shutdown();

            verify(mockRepository, never()).shutdown();
        }
    }

    @Test
    void test_shutdown_withAnInitializedClient() {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        FeatureRefreshCallback mockCallback = mock(FeatureRefreshCallback.class);

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            Options options = createDefaultOptions(mockCallback);

            GrowthBookClient client = new GrowthBookClient(options);
            client.initialize();

            client.shutdown();

            verify(mockRepository).shutdown();
        }
    }

    //@Test
    void test_evalFeature_withUserContext() {
        String attributes = "{ \"user_group\": \"subscriber\", \"beta_users\": true }";

        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        FeatureRefreshCallback mockCallback = mock(FeatureRefreshCallback.class);

        UserContext userContext = new UserContext.UserContextBuilder()
                .attributes(jsonUtils.gson.fromJson(attributes, JsonObject.class))
                .build();

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            // Initialize client with appropriate features.
            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(mockCallback));

            FeatureResult<Boolean> result = client.evalFeature("new-feature", Boolean.class, userContext);

            assertNotNull(result);
            assertTrue(result.isOn());
            assertFalse(result.isOff());
        }
    }

    @Test
    void test_endToEnd_realRepositoryRefreshNotifiesListenerAndUpdatesContext() throws Exception {
        HttpServer server = startFeatureServer(
                HttpURLConnection.HTTP_OK,
                "{\"features\":{\"test-feature\":{\"defaultValue\":true}}}"
        );
        GrowthBookClient client = null;
        try {
            Options options = Options.builder()
                    .apiHost(apiHost(server))
                    .clientKey(TEST_CLIENT_KEY)
                    .isCacheDisabled(true)
                    .build();
            client = new GrowthBookClient(options);

            CountDownLatch notified = new CountDownLatch(1);
            AtomicReference<FeatureRefreshEvent> received = new AtomicReference<>();
            client.addFeatureRefreshListener(event -> {
                received.set(event);
                notified.countDown();
            });

            assertTrue(client.initialize());

            // Listener is dispatched off the refresh thread, so wait for the owned executor to deliver it.
            assertTrue(notified.await(5, TimeUnit.SECONDS), "listener was not notified after refresh");
            FeatureRefreshEvent event = received.get();
            assertTrue(event.isSuccessful());
            assertEquals(FeatureRefreshSource.INITIALIZATION, event.getSource());
            assertTrue(event.isFeaturesChanged());

            // Proves the whole chain wired through: repository -> notifier -> bridge -> global context.
            UserContext userContext = UserContext.builder().attributesJson("{\"id\":\"1\"}").build();
            assertTrue(client.isOn("test-feature", userContext));
        } finally {
            if (client != null) {
                client.shutdown();
            }
            server.stop(0);
        }
    }

    @Test
    void evalFeature_withStickyBucketService_preloadsAssignmentsForMergedAttributes() {
        // Regression: local evaluation through GrowthBookClient must still preload sticky-bucket
        // assignments before evaluating, as the pre-refactor toUserContextWithMergedAttributes path
        // did. Without it, multi-user clients configured with a StickyBucketService would evaluate
        // experiments without their persisted assignments, diverging from the cross-SDK contract.
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);

        StickyBucketService stickyBucketService = mock(StickyBucketService.class);
        when(stickyBucketService.getAllAssignments(any())).thenReturn(new HashMap<>());

        JsonObject globalAttributes = new JsonObject();
        globalAttributes.addProperty("country", "US");

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            Options options = Options.builder()
                    .apiHost("https://custom.growthbook.io")
                    .clientKey("custom_key")
                    .decryptionKey("test_key")
                    .refreshStrategy(FeatureRefreshStrategy.STALE_WHILE_REVALIDATE)
                    .featureRefreshListenerExecutor(Runnable::run)
                    .stickyBucketService(stickyBucketService)
                    .stickyBucketIdentifierAttributes(Arrays.asList("country", "id"))
                    .globalAttributes(globalAttributes)
                    .build();

            GrowthBookClient client = new GrowthBookClient(options);
            assertTrue(client.initialize());

            UserContext userContext = UserContext.builder().attributesJson("{\"id\":\"1\"}").build();
            client.evalFeature("test-feature", Boolean.class, userContext);

            // The sticky assignments are loaded once for the merged (global + per-user) attributes.
            @SuppressWarnings("unchecked")
            ArgumentCaptor<Map<String, String>> attributesCaptor = ArgumentCaptor.forClass(Map.class);
            verify(stickyBucketService).getAllAssignments(attributesCaptor.capture());
            Map<String, String> capturedAttributes = attributesCaptor.getValue();
            assertEquals("US", capturedAttributes.get("country"));
            assertEquals("1", capturedAttributes.get("id"));
        }
    }

    @Test
    void evalFeature_withStickyBucketService_preloadsAssignmentsUnderHashValueFormat() {
        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);

        StickyBucketService stickyBucketService = mock(StickyBucketService.class);
        when(stickyBucketService.getAllAssignments(any())).thenReturn(new HashMap<>());

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            Options options = Options.builder()
                    .apiHost("https://custom.growthbook.io")
                    .clientKey("custom_key")
                    .decryptionKey("test_key")
                    .refreshStrategy(FeatureRefreshStrategy.STALE_WHILE_REVALIDATE)
                    .featureRefreshListenerExecutor(Runnable::run)
                    .stickyBucketService(stickyBucketService)
                    .stickyBucketIdentifierAttributes(Arrays.asList("id", "deviceId", "loggedIn", "company"))
                    .build();

            GrowthBookClient client = new GrowthBookClient(options);
            assertTrue(client.initialize());

            UserContext userContext = UserContext.builder()
                    .attributesJson("{\"id\":1.0,\"deviceId\":1.5,\"loggedIn\":true,\"company\":\"\"}")
                    .build();
            client.evalFeature("test-feature", Boolean.class, userContext);

            @SuppressWarnings("unchecked")
            ArgumentCaptor<Map<String, String>> attributesCaptor = ArgumentCaptor.forClass(Map.class);
            verify(stickyBucketService).getAllAssignments(attributesCaptor.capture());
            Map<String, String> capturedAttributes = attributesCaptor.getValue();
            assertEquals("1", capturedAttributes.get("id"));
            assertEquals("1.5", capturedAttributes.get("deviceId"));
            assertFalse(capturedAttributes.containsKey("loggedIn"));
            assertFalse(capturedAttributes.containsKey("company"));
        }
    }

    private static final String TEST_CLIENT_KEY = "sdk-test";

    private static HttpServer startFeatureServer(int statusCode, String body) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/features/" + TEST_CLIENT_KEY, exchange -> {
            byte[] responseBytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add(HttpHeaders.X_SSE_SUPPORT.getHeader(), "enabled");
            if (statusCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
                exchange.sendResponseHeaders(statusCode, -1);
            } else {
                exchange.sendResponseHeaders(statusCode, responseBytes.length);
                try (OutputStream responseBody = exchange.getResponseBody()) {
                    responseBody.write(responseBytes);
                }
            }
            exchange.close();
        });
        server.start();
        return server;
    }

    private static String apiHost(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private GBFeaturesRepository createMockRepository() {
        GBFeaturesRepository repository = mock(GBFeaturesRepository.class);
        HashMap<String, Feature<?>> features = new HashMap<>();
        features.put("test-feature", new Feature<>());
        when(repository.getInitialized()).thenReturn(true);
        when(repository.getFeaturesJson()).thenReturn("{}");
        when(repository.getSavedGroupsJson()).thenReturn("{}");
        when(repository.getParsedFeatures()).thenReturn(features);
        when(repository.getFeatureSnapshot()).thenReturn(FeatureSnapshot.of("{}", "{}", features, new JsonObject()));
        when(repository.getParsedSavedGroups()).thenReturn(new JsonObject());
        when(repository.getRefreshStrategy()).thenReturn(FeatureRefreshStrategy.STALE_WHILE_REVALIDATE);
        return repository;
    }

    @Test
    void test_typedFeatureAccess_evaluatesWithTypedKeys() throws Exception {
        HttpServer server = startFeatureServer(
                HttpURLConnection.HTTP_OK,
                "{\"features\":{"
                        + "\"new-home\":{\"defaultValue\":true},"
                        + "\"theme\":{\"defaultValue\":\"dark\"},"
                        + "\"max-items\":{\"defaultValue\":25},"
                        + "\"ratio\":{\"defaultValue\":1.5},"
                        // whole-number JSON: exercises the numeric coercion path for float/double
                        + "\"weight\":{\"defaultValue\":2}"
                        + "}}"
        );
        GrowthBookClient client = null;
        try {
            Options options = Options.builder()
                    .apiHost(apiHost(server))
                    .clientKey(TEST_CLIENT_KEY)
                    .isCacheDisabled(true)
                    .build();
            client = new GrowthBookClient(options);
            assertTrue(client.initialize());

            UserContext userContext = UserContext.builder().attributesJson("{\"id\":\"1\"}").build();

            FeatureKey<Boolean> newHome = TypedKey.ofBoolean("new-home");
            FeatureKey<String> theme = TypedKey.ofString("theme");
            FeatureKey<Integer> maxItems = TypedKey.ofInteger("max-items");
            FeatureKey<Double> ratio = TypedKey.ofDouble("ratio");
            FeatureKey<Float> weight = TypedKey.ofFloat("weight");

            FeatureResult<Boolean> result = client.getFeature(newHome, userContext);
            assertNotNull(result);
            assertTrue(result.isOn());

            assertTrue(client.isOn(newHome, userContext));
            assertFalse(client.isOff(newHome, userContext));
            assertTrue(client.getBooleanFeature(newHome, userContext));
            assertEquals("dark", client.getStringFeature(theme, "light", userContext));
            assertEquals(Integer.valueOf(25), client.getIntegerFeature(maxItems, 10, userContext));
            assertEquals(Integer.valueOf(25), client.getFeatureValue(maxItems, 0, userContext));
            assertEquals(Double.valueOf(1.5), client.getDoubleFeature(ratio, 0.0, userContext));
            assertEquals(Float.valueOf(2.0f), client.getFloatFeature(weight, 0.0f, userContext));

            // Unknown key falls back to the supplied default.
            assertFalse(client.getBooleanFeature(TypedKey.ofBoolean("missing"), userContext));
            assertEquals("light", client.getStringFeature(TypedKey.ofString("missing"), "light", userContext));
        } finally {
            if (client != null) {
                client.shutdown();
            }
            server.stop(0);
        }
    }

    @Test
    void reducePayload_reducesTheSnapshotForGlobalAndUserAttributes() {
        String featuresJson = "{\"f\": {\"defaultValue\": 0, \"rules\": ["
                + "{\"condition\": {\"env\": \"dev\"}, \"force\": 1},"
                + "{\"condition\": {\"country\": \"US\", \"plan\": \"pro\"}, \"force\": 2},"
                + "{\"condition\": {\"id\": {\"$inGroup\": \"grp\"}}, \"force\": 3}]}}";
        JsonObject savedGroups = jsonUtils.gson.fromJson("{\"grp\": [\"a\"], \"unused\": [\"b\"]}", JsonObject.class);

        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        when(mockRepository.getFeatureSnapshot()).thenReturn(
                FeatureSnapshot.of(featuresJson, savedGroups.toString(), new HashMap<>(), savedGroups));

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            Options options = createDefaultOptions(null);
            options.setGlobalAttributes("{\"env\": \"dev\", \"country\": \"US\"}");
            GrowthBookClient client = new GrowthBookClient(options);
            client.initialize();

            UserContext userContext = UserContext.builder().attributesJson("{\"env\": \"prod\"}").build();
            JsonObject reduced = client.reducePayload(userContext);

            JsonObject expected = jsonUtils.gson.fromJson("{\"features\": {\"f\": {\"defaultValue\": 0, \"rules\": ["
                    + "{\"condition\": {\"$not\": {}}, \"force\": null},"
                    + "{\"condition\": {\"plan\": \"pro\"}, \"force\": 2},"
                    + "{\"condition\": {\"id\": {\"$inGroup\": \"grp\"}}, \"force\": 3}]}},"
                    + "\"experiments\": [], \"savedGroups\": {\"grp\": [\"a\"]}}", JsonObject.class);
            assertEquals(expected, reduced);
        }
    }

    @Test
    void reducePayload_keepsTheContextualBanditsReferencedByKeptRules() {
        String featuresJson = "{\"banner\": {\"defaultValue\": \"control\", \"rules\": ["
                + "{\"key\": \"banner-exp\", \"contextualBanditRef\": \"cb-used\","
                + "\"contextualVariations\": [\"control\", \"treatment\"]}]}}";
        JsonObject usedBandit = jsonUtils.gson.fromJson("{\"version\": 3, \"contexts\": ["
                + "{\"leafId\": 1, \"condition\": {}, \"weights\": [0.2, 0.8]}]}", JsonObject.class);
        JsonObject bandits = new JsonObject();
        bandits.add("cb-used", usedBandit);
        bandits.add("cb-unused", jsonUtils.gson.fromJson("{\"version\": 1, \"contexts\": []}", JsonObject.class));
        JsonObject banditsBefore = bandits.deepCopy();

        mockRepository = createMockRepository();
        mockBuilder = createMockBuilder(mockRepository);
        when(mockRepository.getFeatureSnapshot()).thenReturn(
                FeatureSnapshot.of(featuresJson, "{}", new HashMap<>(), new JsonObject(), bandits));

        try (MockedStatic<GBFeaturesRepository> mockedStatic = mockStatic(GBFeaturesRepository.class)) {
            mockedStatic.when(GBFeaturesRepository::builder).thenReturn(mockBuilder);

            GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));
            client.initialize();

            JsonObject reduced = client.reducePayload(UserContext.builder().attributesJson("{\"id\": \"user-1\"}").build());

            JsonObject reducedBandits = reduced.getAsJsonObject("contextualBandits");
            assertNotNull(reducedBandits);
            assertEquals(1, reducedBandits.size());
            assertEquals(usedBandit, reducedBandits.get("cb-used"));

            reducedBandits.getAsJsonObject("cb-used").addProperty("version", 99);
            assertEquals(banditsBefore, bandits);
        }
    }

    @Test
    void reducePayload_beforeInitialize_returnsAnEmptyPayload() {
        GrowthBookClient client = new GrowthBookClient(createDefaultOptions(null));

        JsonObject reduced = client.reducePayload(null, null);

        assertEquals(jsonUtils.gson.fromJson("{\"features\": {}, \"experiments\": [], \"savedGroups\": {}}", JsonObject.class), reduced);
    }

    private Options createDefaultOptions(FeatureRefreshCallback callback) {
        return Options.builder()
                .apiHost("https://custom.growthbook.io")
                .clientKey("custom_key")
                .decryptionKey("test_key")
                .refreshStrategy(FeatureRefreshStrategy.STALE_WHILE_REVALIDATE)
                .featureRefreshCallback(callback)
                // Same-thread dispatch keeps listener-routing assertions deterministic; the real
                // off-thread default executor is exercised by the end-to-end integration test.
                .featureRefreshListenerExecutor(Runnable::run)
                .build();
    }

    private FeatureRefreshEvent successEvent() {
        return FeatureRefreshEvent.success(
                true,
                false,
                1,
                FeatureRefreshSource.MANUAL,
                FeatureRefreshStrategy.STALE_WHILE_REVALIDATE,
                1
        );
    }

  public TestCasesJsonHelper getHelper() {
    return helper;
  }
}
