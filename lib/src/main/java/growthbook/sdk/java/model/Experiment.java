package growthbook.sdk.java.model;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import com.google.gson.annotations.SerializedName;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Map;

/**
 * Defines a single Experiment
 */
@Data
@Builder
@AllArgsConstructor
public class Experiment<ValueType> {
    /**
     * The globally unique identifier for the experiment
     */
    String key;

    /**
     * The different variations to choose between
     */
    @Builder.Default
    ArrayList<ValueType> variations = new ArrayList<>();

    /**
     * How to weight traffic between variations. Must add to 1.
     */
    @Nullable
    ArrayList<Double> weights;

    /**
     * If set to false, always return the control (first variation)
     */
    @Nullable
    @SerializedName("active")
    Boolean isActive;

    /**
     * What percent of users should be included in the experiment (between 0 and 1, inclusive)
     */
    @Nullable
    Double coverage;

    /**
     * Optional targeting condition
     */
    @Nullable
    JsonObject conditionJson;

    /**
     * Each item defines a prerequisite where a `condition` must evaluate against
     * a parent feature's value (identified by `id`). If `gate` is true, then this is a blocking
     * feature-level prerequisite; otherwise it applies to the current rule only.
     */
    @Nullable
    ArrayList<ParentCondition> parentConditions;

    /**
     * A tuple that contains the namespace identifier, plus a range of coverage for the experiment
     */
    @Nullable
    @Deprecated
    Namespace namespace;

    /**
     * All users included in the experiment will be forced into the specific variation index
     */
    @Nullable
    Integer force;

    /**
     * What user attribute should be used to assign variations (defaults to `id`)
     * All users included in the experiment will be forced into the specific variation index
     */
    @Builder.Default
    String hashAttribute = "id";

    //new properties v0.4.0
    /**
     * The hash version to use (default to 1)
     */
    @Nullable
    Integer hashVersion;

    /**
     * Array of ranges, one per variation
     */
    @Nullable
    ArrayList<BucketRange> ranges;

    /**
     * Meta info about the variations
     */
    @Nullable
    @SerializedName("meta")
    ArrayList<VariationMeta> meta;

    /**
     * Array of filters to apply
     */
    @Nullable
    ArrayList<Filter> filters;

    /**
     * The hash seed to use
     */
    @Nullable
    String seed;

    /**
     * Human-readable name for the experiment
     */
    @Nullable
    String name;

    /**
     * Identifier of the current experiment phase
     */
    @Nullable
    String phase;

    /**
     * When using sticky bucketing, can be used as a fallback to assign variations
     */
    @Nullable
    String fallbackAttribute;

    /**
     * If true, sticky bucketing will be disabled for this experiment.
     * (Note: sticky bucketing is only available
     * if a StickyBucketingService is provided in the Context)
     */
    @Nullable
    Boolean disableStickyBucketing;

    /**
     * The sticky bucket version number that can be used to force a re-bucketing
     * of users (default to 0)
     */
    @Nullable
    Integer bucketVersion;

    /**
     * Any users with a sticky bucket version less than this will be excluded from the experiment
     */
    @Nullable
    Integer minBucketVersion;

    @Nullable
    Map<String, Object> customFields;

    /**
     * URL targeting rules. When non-null, the experiment applies only if the evaluation URL is
     * targeted by these rules; an empty list targets no URL. When null, the URL is not checked.
     */
    @Nullable
    ArrayList<UrlTarget> urlPatterns;

    /**
     * For a URL-redirect experiment: when true, the query parameters of the current URL are carried
     * over to the redirect URL, unless the redirect URL already sets a parameter of the same name.
     */
    @Nullable
    Boolean persistQueryString;

    /**
     * Same as the all-arguments constructor, without {@code persistQueryString}. Kept for binary
     * compatibility with callers compiled against earlier versions.
     */
    public Experiment(
            String key,
            ArrayList<ValueType> variations,
            @Nullable ArrayList<Double> weights,
            @Nullable Boolean isActive,
            @Nullable Double coverage,
            @Nullable JsonObject conditionJson,
            @Nullable ArrayList<ParentCondition> parentConditions,
            @Nullable Namespace namespace,
            @Nullable Integer force,
            String hashAttribute,
            @Nullable Integer hashVersion,
            @Nullable ArrayList<BucketRange> ranges,
            @Nullable ArrayList<VariationMeta> meta,
            @Nullable ArrayList<Filter> filters,
            @Nullable String seed,
            @Nullable String name,
            @Nullable String phase,
            @Nullable String fallbackAttribute,
            @Nullable Boolean disableStickyBucketing,
            @Nullable Integer bucketVersion,
            @Nullable Integer minBucketVersion,
            @Nullable Map<String, Object> customFields,
            @Nullable ArrayList<UrlTarget> urlPatterns
    ) {
        this(
                key,
                variations,
                weights,
                isActive,
                coverage,
                conditionJson,
                parentConditions,
                namespace,
                force,
                hashAttribute,
                hashVersion,
                ranges,
                meta,
                filters,
                seed,
                name,
                phase,
                fallbackAttribute,
                disableStickyBucketing,
                bucketVersion,
                minBucketVersion,
                customFields,
                urlPatterns,
                null
        );
    }

    /**
     * Same as the all-arguments constructor, without {@code urlPatterns}. Kept for binary
     * compatibility with callers compiled against earlier versions.
     */
    public Experiment(
            String key,
            ArrayList<ValueType> variations,
            @Nullable ArrayList<Double> weights,
            @Nullable Boolean isActive,
            @Nullable Double coverage,
            @Nullable JsonObject conditionJson,
            @Nullable ArrayList<ParentCondition> parentConditions,
            @Nullable Namespace namespace,
            @Nullable Integer force,
            String hashAttribute,
            @Nullable Integer hashVersion,
            @Nullable ArrayList<BucketRange> ranges,
            @Nullable ArrayList<VariationMeta> meta,
            @Nullable ArrayList<Filter> filters,
            @Nullable String seed,
            @Nullable String name,
            @Nullable String phase,
            @Nullable String fallbackAttribute,
            @Nullable Boolean disableStickyBucketing,
            @Nullable Integer bucketVersion,
            @Nullable Integer minBucketVersion,
            @Nullable Map<String, Object> customFields
    ) {
        this(
                key,
                variations,
                weights,
                isActive,
                coverage,
                conditionJson,
                parentConditions,
                namespace,
                force,
                hashAttribute,
                hashVersion,
                ranges,
                meta,
                filters,
                seed,
                name,
                phase,
                fallbackAttribute,
                disableStickyBucketing,
                bucketVersion,
                minBucketVersion,
                customFields,
                null,
                null
        );
    }

    public Experiment(
            String key,
            ArrayList<ValueType> variations,
            @Nullable ArrayList<Double> weights,
            @Nullable Boolean isActive,
            @Nullable Double coverage,
            @Nullable JsonObject conditionJson,
            @Nullable ArrayList<ParentCondition> parentConditions,
            @Nullable Namespace namespace,
            @Nullable Integer force,
            String hashAttribute,
            @Nullable Integer hashVersion,
            @Nullable ArrayList<BucketRange> ranges,
            @Nullable ArrayList<VariationMeta> meta,
            @Nullable ArrayList<Filter> filters,
            @Nullable String seed,
            @Nullable String name,
            @Nullable String phase,
            @Nullable String fallbackAttribute,
            @Nullable Boolean disableStickyBucketing,
            @Nullable Integer bucketVersion,
            @Nullable Integer minBucketVersion
    ) {
        this(
                key,
                variations,
                weights,
                isActive,
                coverage,
                conditionJson,
                parentConditions,
                namespace,
                force,
                hashAttribute,
                hashVersion,
                ranges,
                meta,
                filters,
                seed,
                name,
                phase,
                fallbackAttribute,
                disableStickyBucketing,
                bucketVersion,
                minBucketVersion,
                null,
                null,
                null
        );
    }

    @Nullable
    public Object getCustomField(String fieldId) {
        if (customFields == null || fieldId == null) {
            return null;
        }
        return customFields.get(fieldId);
    }

    public boolean hasCustomField(String fieldId) {
        return customFields != null && customFields.containsKey(fieldId);
    }

    @Nullable
    public <FieldType> FieldType getCustomField(String fieldId, Class<FieldType> fieldType) {
        Object value = getCustomField(fieldId);
        if (value == null || fieldType == null) {
            return null;
        }
        if (fieldType.isInstance(value)) {
            return fieldType.cast(value);
        }
        try {
            JsonElement element = GrowthBookJsonUtils.getInstance().gson.toJsonTree(value);
            return GrowthBookJsonUtils.getInstance().gson.fromJson(element, fieldType);
        } catch (JsonSyntaxException | NumberFormatException e) {
            return null;
        }
    }

    /**
     * Get a Gson JsonElement of the experiment
     *
     * @return JsonElement
     */
    public String toJson() {
        return Experiment.getJson(this).toString();
    }

    @Override
    public String toString() {
        return this.toJson();
    }


    // region Serialization

    /**
     * Get a Gson JsonElement of the experiment
     *
     * @param object      experiment
     * @param <ValueType> value type for the experiment
     * @return JsonElement
     */
    public static <ValueType> JsonElement getJson(Experiment<ValueType> object) {
        return GrowthBookJsonUtils.getJsonElementForObject(object);
    }

    // endregion Serialization
}
