package growthbook.codegen.source;

/**
 * Abstraction over {@link Thread#sleep(long)} so retry backoff can be tested
 * deterministically without real time passing.
 */
public interface Sleeper {

    /** Production implementation backed by {@link Thread#sleep(long)}. */
    Sleeper SYSTEM = Thread::sleep;

    void sleep(long millis) throws InterruptedException;
}
