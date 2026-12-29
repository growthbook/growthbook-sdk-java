package growthbook.codegen.source;

/**
 * Abstraction over {@link Thread#sleep(long)} so retry backoff can be tested
 * deterministically without real time passing. An implementation must be thread-safe if the
 * {@link GrowthBookApiSource} using it is shared between threads; {@link #SYSTEM} is.
 */
public interface Sleeper {

    /** Production implementation backed by {@link Thread#sleep(long)}. */
    Sleeper SYSTEM = Thread::sleep;

    /**
     * Blocks the calling thread for the given time.
     *
     * @param millis time to wait, zero or more
     * @throws InterruptedException when the thread is interrupted while waiting
     */
    void sleep(long millis) throws InterruptedException;
}
