package growthbook.sdk.java.model;

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;
import growthbook.sdk.java.GrowthBook;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import lombok.Builder;
import lombok.Data;

import javax.annotation.Nullable;
import java.util.ArrayList;

/**
 * The result of an {@link GrowthBook#run(Experiment)} call
 *
 * @param <ValueType> generic type for the value type for this experiment's variations.
 */
@Data
public class ExperimentResult<ValueType> {
    /**
     * The array value of the assigned variation
     */
    @Nullable
    ValueType value;

    /**
     * The array index of the assigned variation
     */
    @Nullable
    Integer variationId;

    /**
     * Whether the user is part of the experiment
     */
    Boolean inExperiment;

    /**
     * The user attribute used to assign a variation
     */
    @Nullable
    String hashAttribute;

    /**
     * The value of that attribute
     */
    @Nullable
    String hashValue;

    /**
     * The id of the feature (if any) that the experiment came from
     */
    @Nullable
    String featureId;

    /**
     * If a hash was used to assign a variation
     */
    Boolean hashUsed;

    //new properties v0.4.0
    /**
     * The unique key for the assigned variation
     */
    @Nullable
    String key;

    /**
     * The human-readable name of the assigned variation
     */
    @Nullable
    String name;

    /**
     * The hash value used to assign a variation (double from 0 to 1)
     */
    @Nullable
    Double bucket;

    /**
     * Used for holdout groups
     */
    @Nullable
    @SerializedName("passthrough")
    Boolean passThrough;

    /**
     * If sticky bucketing was used to assign a variation
     */
    @Nullable
    Boolean stickyBucketUsed;

    /**
     * When the assignment came from a contextual bandit rule, the id of the matched leaf
     * ({@code -1} if none matched and fallback weights were used). {@code null} otherwise.
     */
    @Nullable
    Integer leafId;

    /**
     * When the assignment came from a contextual bandit rule, the weights that were applied.
     * {@code null} otherwise.
     */
    @Nullable
    ArrayList<Double> variationWeights;

    /**
     * When the assignment came from a contextual bandit rule, the version of the backend-computed
     * weights that produced this assignment. {@code null} otherwise.
     */
    @Nullable
    Integer banditVersion;

    /**
     * The result of running an {@link Experiment} given a specific {@link GBContext}
     *
     * @param value         The array value of the assigned variation
     * @param variationId   The array index of the assigned variation
     * @param inExperiment  Whether the user is part of the experiment or not
     * @param hashAttribute The user attribute used to assign a variation (default: "id")
     * @param hashValue     The value of that attribute
     * @param featureId     The id of the feature (if any) that the experiment came from
     * @param hashUsed      If a hash was used to assign a variation
     * @param key           The experiment key, if any
     * @param name          The human-readable name of the assigned variation
     * @param bucket        The hash value used to assign a variation (double from 0 to 1)
     * @param passThrough   Used for holdout groups
     * @param stickyBucketUsed If sticky bucketing was used to assign a variation
     */
    public ExperimentResult(
            @Nullable ValueType value,
            @Nullable Integer variationId,
            Boolean inExperiment,
            @Nullable String hashAttribute,
            @Nullable String hashValue,
            @Nullable String featureId,
            Boolean hashUsed,
            @Nullable String key,
            @Nullable String name,
            @Nullable Double bucket,
            @Nullable Boolean passThrough,
            @Nullable Boolean stickyBucketUsed
    ) {
        this(value, variationId, inExperiment, hashAttribute, hashValue, featureId, hashUsed,
                key, name, bucket, passThrough, stickyBucketUsed, null, null, null);
    }

    /**
     * Backs the builder, which is the way to create a result that carries contextual bandit data.
     */
    @Builder
    private ExperimentResult(
            @Nullable ValueType value,
            @Nullable Integer variationId,
            Boolean inExperiment,
            @Nullable String hashAttribute,
            @Nullable String hashValue,
            @Nullable String featureId,
            Boolean hashUsed,
            @Nullable String key,
            @Nullable String name,
            @Nullable Double bucket,
            @Nullable Boolean passThrough,
            @Nullable Boolean stickyBucketUsed,
            @Nullable Integer leafId,
            @Nullable ArrayList<Double> variationWeights,
            @Nullable Integer banditVersion
    ) {
        this.value = value;
        this.variationId = variationId;
        this.inExperiment = inExperiment != null && inExperiment;
        this.hashAttribute = hashAttribute == null ? "id" : hashAttribute;
        this.hashValue = hashValue;
        this.featureId = featureId;
        this.hashUsed = hashUsed != null && hashUsed;

        this.key = key;
        if (this.key == null && variationId != null) {
            this.key = variationId.toString();
        }

        this.name = name;
        this.bucket = bucket;
        this.passThrough = passThrough;
        this.stickyBucketUsed = stickyBucketUsed;
        this.leafId = leafId;
        this.variationWeights = variationWeights;
        this.banditVersion = banditVersion;
    }

    // region Serialization

    /**
     * Serialized JSON string of the {@link ExperimentResult}
     *
     * @return JSON string
     */
    public String toJson() {
        return ExperimentResult.getJson(this).toString();
    }

    static <ValueType> JsonElement getJson(ExperimentResult<ValueType> object) {
        return GrowthBookJsonUtils.getJsonElementForObject(object);
    }

    // endregion Serialization
}
