package growthbook.sdk.java.callback;

import growthbook.sdk.java.model.Experiment;
import growthbook.sdk.java.model.ExperimentResult;

/**
 * Receives every experiment evaluated during feature and experiment evaluation so a facade can
 * accumulate them for {@code getAllResults()}.
 *
 * <p>Distinct from {@link ExperimentRunCallback}: that fires only when an assignment changes,
 * whereas a sink records every evaluation (last write wins per experiment key). Implementations
 * are invoked from evaluation threads, possibly concurrently, and must be thread-safe.
 */
@FunctionalInterface
public interface ExperimentResultSink {

    /**
     * Records the result of an evaluated experiment.
     *
     * @param experiment       the evaluated experiment; never null, but its key may be null and
     *                         implementations must ignore such experiments
     * @param experimentResult the evaluation result; never null
     */
    void record(Experiment<?> experiment, ExperimentResult<?> experimentResult);
}
