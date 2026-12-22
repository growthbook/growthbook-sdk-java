package growthbook.sdk.java.callback;

import growthbook.sdk.java.interleave.InterleaveExposure;

/**
 * Receives every interleaved impression, e.g. to send it to your own warehouse.
 */
public interface InterleaveExposureCallback {
    /**
     * Called once per interleaved list, with no de-duplication, on the thread that called
     * {@code interleave}. It should return quickly. An exception it throws is logged and doesn't
     * affect the list being served. With {@code GrowthBookClient} it must be thread-safe.
     *
     * @param exposure the impression
     */
    void onExposure(InterleaveExposure exposure);
}
