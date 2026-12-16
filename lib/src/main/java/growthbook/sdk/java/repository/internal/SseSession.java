package growthbook.sdk.java.repository.internal;

import growthbook.sdk.java.exception.FeatureFetchException;
import growthbook.sdk.java.retry.FeatureFetchRetryPolicy;
import growthbook.sdk.java.sse.SseEventPayloadValidator;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The server-sent events connection of one repository: opens it, hands feature payloads to the
 * {@link Handler}, and reconnects when it ends, on a daemon scheduler. Heartbeats are ignored; an
 * event without a usable payload signals that features changed. Thread-safe.
 *
 * <p>How a stream ended decides the reconnect:
 * <ul>
 *   <li>A stream the transport reported open that then closes, or is cut by an I/O error, ended
 *       routinely (e.g. a proxy's maximum stream duration or a load balancer's idle timeout). It is
 *       not counted as a failed attempt and resets the count; the reconnect waits the retry
 *       policy's first retry delay (initial delay capped by max delay), so a server that ends every
 *       stream at once cannot drive a tight loop. A clean close logs at DEBUG, an interruption at
 *       INFO.</li>
 *   <li>Anything else (an error status, another content type, a connect failure, a stream that
 *       ends before it opens, or a non-I/O error) is a failed attempt: it counts against the retry
 *       policy and logs at WARN with its cause, and at ERROR once the attempts are used up.</li>
 * </ul>
 * The retry count is also reset whenever a stream delivers an event, heartbeats included. With
 * reconnecting off, the first stream to end logs once at WARN that SSE updates have stopped.
 */
@Slf4j
public final class SseSession {

    /**
     * Attempt number whose delay applies when reconnecting after an opened stream ends.
     */
    private static final int FIRST_RETRY_ATTEMPT = 2;

    private static final ThreadFactory RETRY_THREADS = runnable -> {
        Thread thread = new Thread(runnable, "growthbook-sse-retry");
        thread.setDaemon(true);
        return thread;
    };

    /**
     * What the session reports to its repository.
     */
    public interface Handler {
        void onFeatures(String featuresJson) throws FeatureFetchException;

        void onFeaturesChanged();

        /**
         * Runs before each reconnect, to catch up on what was missed while disconnected.
         */
        void beforeReconnect();
    }

    private final FeatureTransport transport;
    private final String eventsUrl;
    private final FeatureFetchRetryPolicy retryPolicy;
    private final Handler handler;
    private final AtomicBoolean connected = new AtomicBoolean();
    private final AtomicInteger retryAttempts = new AtomicInteger();
    private final AtomicBoolean reconnectScheduled = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicReference<FeatureTransport.SseConnection> connection = new AtomicReference<>();
    private volatile boolean retryOnFailure;
    @Nullable
    private ScheduledExecutorService retryScheduler;

    public SseSession(FeatureTransport transport, String eventsUrl, FeatureFetchRetryPolicy retryPolicy, Handler handler) {
        this.transport = transport;
        this.eventsUrl = eventsUrl;
        this.retryPolicy = retryPolicy;
        this.handler = handler;
    }

    /**
     * @param retryOnFailure whether to reconnect when the connection ends
     */
    public void start(boolean retryOnFailure) {
        this.retryOnFailure = retryOnFailure;
        connect();
    }

    public boolean isConnected() {
        return connected.get() && !closed.get();
    }

    public int retryAttempts() {
        return retryAttempts.get();
    }

    /**
     * Closes the connection and stops reconnecting; the session can't be started again.
     */
    public synchronized void close() {
        closed.set(true);
        connected.set(false);
        if (retryScheduler != null) {
            retryScheduler.shutdownNow();
            retryScheduler = null;
            log.info("SSE retry scheduler shut down");
        }
        FeatureTransport.SseConnection current = connection.getAndSet(null);
        if (current != null) {
            current.cancel();
            log.info("SseEventSource cancel");
        }
        transport.closeEvents();
    }

    /**
     * Opens a connection unless the session is closed. Holds the same monitor as {@link #close()},
     * so a connection is either opened before close, and cancelled by it, or not opened at all.
     * Opening does not block: both transports read on their own threads.
     */
    private synchronized void connect() {
        if (closed.get()) {
            return;
        }
        connected.set(false);
        connection.set(transport.openEvents(eventsUrl, new Listener()));
    }

    /**
     * Reconnects after an opened stream ended; not counted as a failed attempt.
     *
     * @param interruptionCause the I/O error that cut the stream, or {@code null} for a clean close
     */
    synchronized void reconnectAfterOpenedStream(@Nullable String interruptionCause) {
        String endReason = interruptionCause == null
                ? "stream closed by the server"
                : "stream interrupted (" + interruptionCause + ")";
        if (!tryReserveReconnect(endReason)) {
            return;
        }

        retryAttempts.set(0);
        long delayMillis = reconnectDelayAfterOpenedStreamMillis();
        if (interruptionCause == null) {
            log.debug("SSE stream closed by the server. Reconnecting in {}ms.", delayMillis);
        } else {
            log.info("SSE stream interrupted ({}). Reconnecting in {}ms.", interruptionCause, delayMillis);
        }
        submitReconnect(delayMillis);
    }

    /**
     * @return the retry policy's first retry delay: its initial delay, capped by its max delay
     */
    long reconnectDelayAfterOpenedStreamMillis() {
        return retryPolicy.getDelayMillisBeforeAttempt(FIRST_RETRY_ATTEMPT);
    }

    /**
     * Reconnects after a failed attempt, counting it against the retry policy.
     *
     * @param failureCause human-readable cause, included in the log
     */
    synchronized void reconnectAfterFailure(String failureCause) {
        if (!tryReserveReconnect("connection failed (" + failureCause + ")")) {
            return;
        }

        int nextAttempt = retryAttempts.incrementAndGet() + 1;
        int maxAttempts = retryPolicy.getMaxAttempts();
        if (nextAttempt > maxAttempts) {
            retryAttempts.set(maxAttempts);
            reconnectScheduled.set(false);
            log.error("SSE connection failed ({}). Retries exhausted after {} attempts.", failureCause, maxAttempts);
            return;
        }

        long delayMillis = retryPolicy.getDelayMillisBeforeAttempt(nextAttempt);
        log.warn("SSE connection failed ({}). Retry attempt {}/{} in {}ms.", failureCause, nextAttempt, maxAttempts, delayMillis);
        submitReconnect(delayMillis);
    }

    /**
     * @param endReason how the stream ended, logged when SSE stops because reconnecting is off
     * @return whether the caller now owns the single pending reconnect
     */
    private boolean tryReserveReconnect(String endReason) {
        if (closed.get()) {
            return false;
        }
        if (!retryOnFailure) {
            log.warn("SSE {}. Reconnect on failure is disabled, so SSE updates have stopped.", endReason);
            return false;
        }
        return reconnectScheduled.compareAndSet(false, true);
    }

    /**
     * Caller holds this instance's monitor, which {@link #close()} also takes before shutting the
     * scheduler down, so no scheduler is created after close.
     */
    private void submitReconnect(long delayMillis) {
        if (retryScheduler == null || retryScheduler.isShutdown()) {
            retryScheduler = Executors.newSingleThreadScheduledExecutor(RETRY_THREADS);
        }
        retryScheduler.schedule(this::reconnect, delayMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * @return e.g. {@code "HTTP 503"}, {@code "IOException: connection reset"},
     * {@code "HTTP 200, IllegalStateException: Invalid content-type: text/html"}, or
     * {@code "unknown cause"} when neither is known
     */
    static String describeFailure(@Nullable Throwable error, @Nullable Integer httpStatus) {
        StringBuilder cause = new StringBuilder();
        if (httpStatus != null) {
            cause.append("HTTP ").append(httpStatus);
        }
        if (error != null) {
            if (cause.length() > 0) {
                cause.append(", ");
            }
            cause.append(error.getClass().getSimpleName());
            if (error.getMessage() != null) {
                cause.append(": ").append(error.getMessage());
            }
        }
        return cause.length() == 0 ? "unknown cause" : cause.toString();
    }

    /**
     * Runs on the retry scheduler. {@link Handler#beforeReconnect()} may take a while (it fetches
     * features), and the session can be closed meanwhile; {@link #connect()} checks again.
     */
    void reconnect() {
        reconnectScheduled.set(false);
        if (closed.get()) {
            return;
        }
        handler.beforeReconnect();
        connect();
    }

    private void dropConnection() {
        connected.set(false);
        FeatureTransport.SseConnection current = connection.getAndSet(null);
        if (current != null) {
            current.cancel();
        }
    }

    /**
     * Listens to one connection; only the first of its end callbacks is acted on.
     */
    private final class Listener implements FeatureTransport.SseListener {
        private volatile boolean opened;
        private final AtomicBoolean ended = new AtomicBoolean();

        @Override
        public void onOpen() {
            opened = true;
            connected.set(true);
            reconnectScheduled.set(false);
        }

        @Override
        public void onEvent(@Nullable String type, String data) {
            retryAttempts.set(0);
            if (SseEventPayloadValidator.isHeartbeatEvent(type)) {
                return;
            }
            try {
                if (SseEventPayloadValidator.isValidFeaturePayload(type, data)) {
                    handler.onFeatures(data);
                } else {
                    handler.onFeaturesChanged();
                }
            } catch (FeatureFetchException e) {
                log.error("Failed to process SSE feature payload: {}", e.getMessage(), e);
            } catch (RuntimeException e) {
                log.error("Unexpected error while processing SSE feature payload.", e);
            }
        }

        @Override
        public void onClosed() {
            if (!ended.compareAndSet(false, true)) {
                return;
            }
            dropConnection();
            if (opened) {
                reconnectAfterOpenedStream(null);
            } else {
                reconnectAfterFailure("stream closed before it was opened");
            }
        }

        /**
         * An I/O error on an opened stream is how proxies and load balancers usually end long
         * streams, so it is handled like a close; other errors are failed attempts.
         */
        @Override
        public void onFailure(@Nullable Throwable error, @Nullable Integer httpStatus) {
            if (!ended.compareAndSet(false, true)) {
                return;
            }
            dropConnection();
            if (error != null) {
                log.debug("SSE connection error details", error);
            }
            String cause = describeFailure(error, httpStatus);
            if (opened && error instanceof IOException) {
                reconnectAfterOpenedStream(cause);
            } else {
                reconnectAfterFailure(cause);
            }
        }
    }
}
