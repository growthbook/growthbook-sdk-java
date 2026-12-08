package growthbook.sdk.java.repository.internal;

import growthbook.sdk.java.retry.FeatureFetchRetryPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import javax.annotation.Nullable;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SseSessionTest {

    private static final FeatureFetchRetryPolicy SLOW_RETRIES = new FeatureFetchRetryPolicy(3, Duration.ofHours(1), Duration.ofHours(1));
    private static final String EVENTS_URL = "http://localhost/sub/sdk-1";

    private static final Consumer<FeatureTransport.SseListener> OPEN_THEN_CLOSE = listener -> {
        listener.onOpen();
        listener.onClosed();
    };
    private static final Consumer<FeatureTransport.SseListener> FAIL_WITH_503 = listener -> listener.onFailure(null, 503);
    private static final Consumer<FeatureTransport.SseListener> STAY_OPEN = FeatureTransport.SseListener::onOpen;

    @Test
    @DisplayName("Does not reconnect when retrying on failure is off")
    void doesNotReconnectWhenRetryIsOff() {
        // Given
        FakeTransport transport = new FakeTransport();
        SseSession session = new SseSession(transport, EVENTS_URL, SLOW_RETRIES, new RecordingHandler());
        session.start(false);

        // When
        transport.lastListener().onFailure(new IllegalStateException("connection lost"), null);

        // Then
        assertEquals(0, session.retryAttempts());
        assertEquals(1, transport.openCount());
        session.close();
    }

    @Test
    @DisplayName("Does not reconnect after an opened stream closes when retrying on failure is off")
    void doesNotReconnectAfterOpenedStreamClosesWhenRetryIsOff() {
        // Given
        FakeTransport transport = new FakeTransport();
        SseSession session = new SseSession(transport, EVENTS_URL, SLOW_RETRIES, new RecordingHandler());
        session.start(false);
        transport.lastListener().onOpen();

        // When
        transport.lastListener().onClosed();

        // Then
        assertEquals(0, session.retryAttempts());
        assertEquals(1, transport.openCount());
        session.close();
    }

    @Test
    @DisplayName("Does not reconnect when an opened stream ends after the session is closed")
    void doesNotReconnectAfterClose() {
        // Given
        FakeTransport transport = new FakeTransport();
        SseSession session = new SseSession(transport, EVENTS_URL, SLOW_RETRIES, new RecordingHandler());
        session.start(true);
        FeatureTransport.SseListener listener = transport.lastListener();
        listener.onOpen();
        session.close();

        // When
        listener.onClosed();

        // Then
        assertEquals(0, session.retryAttempts());
        assertEquals(1, transport.openCount());
    }

    @Test
    @DisplayName("Does not open a stream when the session is closed while catching up before a reconnect")
    void doesNotReconnectWhenClosedDuringCatchUp() {
        // Given
        FakeTransport transport = new FakeTransport();
        RecordingHandler handler = new RecordingHandler();
        SseSession session = new SseSession(transport, EVENTS_URL, SLOW_RETRIES, handler);
        handler.onBeforeReconnect = session::close;
        session.start(true);

        // When
        session.reconnect();

        // Then
        assertEquals(1, handler.reconnects.get());
        assertEquals(1, transport.openCount());
        assertFalse(session.isConnected());
    }

    @Test
    @DisplayName("Does not open a stream when started after close")
    void doesNotStartAfterClose() {
        // Given
        FakeTransport transport = new FakeTransport();
        SseSession session = new SseSession(transport, EVENTS_URL, SLOW_RETRIES, new RecordingHandler());
        session.close();

        // When
        session.start(true);

        // Then
        assertEquals(0, transport.openCount());
    }

    @Test
    @DisplayName("Acts only on the first end of a connection while a reconnect is pending")
    void schedulesOneReconnectWhilePending() {
        // Given
        FakeTransport transport = new FakeTransport();
        SseSession session = new SseSession(transport, EVENTS_URL, SLOW_RETRIES, new RecordingHandler());
        session.start(true);

        // When
        transport.lastListener().onFailure(null, null);
        transport.lastListener().onClosed();

        // Then
        assertEquals(1, session.retryAttempts());
        session.close();
    }

    @Test
    @Timeout(10)
    @DisplayName("Stops reconnecting once the retry policy's attempts are used up")
    void stopsReconnectingAfterMaxAttempts() throws InterruptedException {
        // Given
        int maxAttempts = 3;
        FakeTransport transport = new FakeTransport(listener -> listener.onFailure(new IllegalStateException("refused"), null));
        RecordingHandler handler = new RecordingHandler();
        SseSession session = new SseSession(transport, EVENTS_URL, immediateRetries(maxAttempts), handler);

        // When
        session.start(true);
        assertTrue(transport.awaitOpens(maxAttempts));

        // Then
        assertEquals(maxAttempts, session.retryAttempts());
        assertEquals(maxAttempts - 1, handler.reconnects.get());
        session.close();
    }

    @Test
    @Timeout(10)
    @DisplayName("Counts a stream that closes before it opens as a failed attempt")
    void countsStreamClosedBeforeOpeningAsFailure() throws InterruptedException {
        // Given
        int maxAttempts = 3;
        FakeTransport transport = new FakeTransport(FeatureTransport.SseListener::onClosed);
        RecordingHandler handler = new RecordingHandler();
        SseSession session = new SseSession(transport, EVENTS_URL, immediateRetries(maxAttempts), handler);

        // When
        session.start(true);
        assertTrue(transport.awaitOpens(maxAttempts));

        // Then
        assertEquals(maxAttempts, session.retryAttempts());
        assertEquals(maxAttempts - 1, handler.reconnects.get());
        session.close();
    }

    @Test
    @Timeout(10)
    @DisplayName("Counts an I/O error before the stream opens as a failed attempt")
    void countsIoErrorBeforeOpeningAsFailure() throws InterruptedException {
        // Given
        int maxAttempts = 3;
        FakeTransport transport = new FakeTransport(listener -> listener.onFailure(new IOException("connection refused"), null));
        SseSession session = new SseSession(transport, EVENTS_URL, immediateRetries(maxAttempts), new RecordingHandler());

        // When
        session.start(true);
        assertTrue(transport.awaitOpens(maxAttempts));

        // Then
        assertEquals(maxAttempts, session.retryAttempts());
        session.close();
    }

    @Test
    @Timeout(10)
    @DisplayName("Counts a non-I/O error on an opened stream as a failed attempt")
    void countsNonIoErrorOnOpenedStreamAsFailure() throws InterruptedException {
        // Given
        int maxAttempts = 3;
        FakeTransport transport = new FakeTransport(listener -> {
            listener.onOpen();
            listener.onFailure(new IllegalStateException("Invalid content-type"), null);
        });
        SseSession session = new SseSession(transport, EVENTS_URL, immediateRetries(maxAttempts), new RecordingHandler());

        // When
        session.start(true);
        assertTrue(transport.awaitOpens(maxAttempts));

        // Then
        assertEquals(maxAttempts, session.retryAttempts());
        session.close();
    }

    @Test
    @Timeout(10)
    @DisplayName("Reconnects after an opened stream closes without counting an attempt, even when one attempt is allowed")
    void reconnectsAfterOpenedStreamClosesWithoutCountingAnAttempt() throws InterruptedException {
        // Given
        FakeTransport transport = new FakeTransport(OPEN_THEN_CLOSE, OPEN_THEN_CLOSE, STAY_OPEN);
        RecordingHandler handler = new RecordingHandler();
        SseSession session = new SseSession(transport, EVENTS_URL, immediateRetries(1), handler);

        // When
        session.start(true);
        assertTrue(transport.awaitOpens(3));

        // Then
        assertEquals(0, session.retryAttempts());
        assertEquals(2, handler.reconnects.get());
        session.close();
    }

    @Test
    @Timeout(10)
    @DisplayName("Reconnects after an I/O error on an opened stream without counting an attempt")
    void reconnectsAfterIoErrorOnOpenedStreamWithoutCountingAnAttempt() throws InterruptedException {
        // Given
        Consumer<FeatureTransport.SseListener> openThenCut = listener -> {
            listener.onOpen();
            listener.onFailure(new IOException("unexpected end of stream"), null);
        };
        FakeTransport transport = new FakeTransport(openThenCut, openThenCut, STAY_OPEN);
        SseSession session = new SseSession(transport, EVENTS_URL, immediateRetries(1), new RecordingHandler());

        // When
        session.start(true);
        assertTrue(transport.awaitOpens(3));

        // Then
        assertEquals(0, session.retryAttempts());
        session.close();
    }

    @Test
    @Timeout(10)
    @DisplayName("Resets the failed attempt count when an opened stream ends")
    void resetsFailedAttemptsWhenOpenedStreamEnds() throws InterruptedException {
        // Given
        FakeTransport transport = new FakeTransport(FAIL_WITH_503, FAIL_WITH_503, OPEN_THEN_CLOSE, FAIL_WITH_503, STAY_OPEN);
        SseSession session = new SseSession(transport, EVENTS_URL, immediateRetries(3), new RecordingHandler());

        // When
        session.start(true);
        assertTrue(transport.awaitOpens(5));

        // Then
        assertEquals(1, session.retryAttempts());
        session.close();
    }

    @Test
    @DisplayName("Waits the retry policy's first retry delay, capped by its max delay, after an opened stream ends")
    void reconnectDelayAfterOpenedStreamIsCappedByMaxDelay() {
        // Given
        FeatureFetchRetryPolicy policy = new FeatureFetchRetryPolicy(3, Duration.ofHours(1), Duration.ofSeconds(1));
        SseSession session = new SseSession(new FakeTransport(), EVENTS_URL, policy, new RecordingHandler());

        // When
        long delayMillis = session.reconnectDelayAfterOpenedStreamMillis();

        // Then
        assertEquals(1000L, delayMillis);
    }

    @Test
    @DisplayName("Describes a failure by its HTTP status and exception")
    void describesFailureByStatusAndException() {
        assertEquals("HTTP 503", SseSession.describeFailure(null, 503));
        assertEquals("IOException: connection reset", SseSession.describeFailure(new IOException("connection reset"), null));
        assertEquals("HTTP 200, IllegalStateException: Invalid content-type: text/html",
                SseSession.describeFailure(new IllegalStateException("Invalid content-type: text/html"), 200));
        assertEquals("IOException", SseSession.describeFailure(new IOException(), null));
        assertEquals("unknown cause", SseSession.describeFailure(null, null));
    }

    @Test
    @DisplayName("Keeps the retry count when a stream opens without delivering an event")
    void keepsRetryCountWhenStreamOpensWithoutEvents() {
        // Given
        FakeTransport transport = new FakeTransport();
        SseSession session = new SseSession(transport, EVENTS_URL, SLOW_RETRIES, new RecordingHandler());
        session.start(true);
        transport.lastListener().onFailure(null, null);

        // When
        transport.lastListener().onOpen();

        // Then
        assertEquals(1, session.retryAttempts());
        session.close();
    }

    @Test
    @DisplayName("Resets the retry count when a stream delivers a heartbeat")
    void resetsRetryCountOnHeartbeat() {
        // Given
        FakeTransport transport = new FakeTransport();
        SseSession session = new SseSession(transport, EVENTS_URL, SLOW_RETRIES, new RecordingHandler());
        session.start(true);
        transport.lastListener().onFailure(null, null);

        // When
        transport.lastListener().onEvent("heartbeat", "");

        // Then
        assertEquals(0, session.retryAttempts());
        session.close();
    }

    @Test
    @DisplayName("Hands a feature payload to the handler and resets the retry count")
    void handsPayloadToHandler() {
        // Given
        FakeTransport transport = new FakeTransport();
        RecordingHandler handler = new RecordingHandler();
        SseSession session = new SseSession(transport, EVENTS_URL, SLOW_RETRIES, handler);
        session.start(true);
        transport.lastListener().onFailure(null, null);

        // When
        transport.lastListener().onEvent("features", "{\"features\":{}}");

        // Then
        assertEquals(1, handler.payloads.size());
        assertEquals(0, session.retryAttempts());
        session.close();
    }

    @Test
    @DisplayName("Ignores heartbeats and reports an event without a payload as a change")
    void ignoresHeartbeatsAndReportsEmptyEventsAsChanges() {
        // Given
        FakeTransport transport = new FakeTransport();
        RecordingHandler handler = new RecordingHandler();
        SseSession session = new SseSession(transport, EVENTS_URL, SLOW_RETRIES, handler);
        session.start(true);

        // When
        transport.lastListener().onEvent("ping", "");
        transport.lastListener().onEvent("features-updated", "");

        // Then
        assertTrue(handler.payloads.isEmpty());
        assertEquals(1, handler.changes.get());
        session.close();
    }

    @Test
    @DisplayName("Is connected after the stream opens and not after close")
    void reportsConnectionState() {
        // Given
        FakeTransport transport = new FakeTransport();
        SseSession session = new SseSession(transport, EVENTS_URL, SLOW_RETRIES, new RecordingHandler());
        session.start(true);

        // When
        transport.lastListener().onOpen();
        boolean connectedWhileOpen = session.isConnected();
        session.close();

        // Then
        assertTrue(connectedWhileOpen);
        assertFalse(session.isConnected());
        assertTrue(transport.eventsClosed);
    }

    private static FeatureFetchRetryPolicy immediateRetries(int maxAttempts) {
        return new FeatureFetchRetryPolicy(maxAttempts, Duration.ZERO, Duration.ZERO);
    }

    /**
     * Runs one script per connection, in order, synchronously inside {@code openEvents}; once the
     * scripts run out, the last one repeats. Without scripts a connection gets no callbacks.
     */
    private static final class FakeTransport implements FeatureTransport {
        private final List<SseListener> listeners = new CopyOnWriteArrayList<>();
        private final AtomicInteger opens = new AtomicInteger();
        private final List<CountDownLatch> openWaiters = new ArrayList<>();
        private final Queue<Consumer<SseListener>> scripts = new ConcurrentLinkedQueue<>();
        @Nullable
        private volatile Consumer<SseListener> lastScript;
        private volatile boolean eventsClosed;

        @SafeVarargs
        FakeTransport(Consumer<SseListener>... scripts) {
            for (Consumer<SseListener> script : scripts) {
                this.scripts.add(script);
            }
        }

        SseListener lastListener() {
            return listeners.get(listeners.size() - 1);
        }

        int openCount() {
            return opens.get();
        }

        boolean awaitOpens(int count) throws InterruptedException {
            CountDownLatch latch;
            synchronized (openWaiters) {
                latch = new CountDownLatch(Math.max(0, count - opens.get()));
                openWaiters.add(latch);
            }
            return latch.await(5, TimeUnit.SECONDS);
        }

        @Override
        public TransportResponse get(String url, Map<String, String> headers) {
            throw new UnsupportedOperationException();
        }

        @Override
        public TransportResponse postJson(String url, String json) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SseConnection openEvents(String url, SseListener listener) {
            listeners.add(listener);
            Consumer<SseListener> script = scripts.poll();
            if (script != null) {
                lastScript = script;
            } else {
                script = lastScript;
            }
            if (script != null) {
                script.accept(listener);
            }
            synchronized (openWaiters) {
                opens.incrementAndGet();
                openWaiters.forEach(CountDownLatch::countDown);
            }
            return () -> {
            };
        }

        @Override
        public void closeEvents() {
            eventsClosed = true;
        }
    }

    private static final class RecordingHandler implements SseSession.Handler {
        private final List<String> payloads = new CopyOnWriteArrayList<>();
        private final AtomicInteger changes = new AtomicInteger();
        private final AtomicInteger reconnects = new AtomicInteger();
        private volatile Runnable onBeforeReconnect = () -> {
        };

        @Override
        public void onFeatures(@Nullable String featuresJson) {
            payloads.add(featuresJson);
        }

        @Override
        public void onFeaturesChanged() {
            changes.incrementAndGet();
        }

        @Override
        public void beforeReconnect() {
            reconnects.incrementAndGet();
            onBeforeReconnect.run();
        }
    }
}
