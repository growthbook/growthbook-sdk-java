package growthbook.codegen.model;

import java.util.Objects;

/**
 * A single feature as reported by GrowthBook: the domain model of the generator.
 * Immutable, so safe to share between threads; carries no transport-layer types.
 */
public final class FeatureDefinition {

    private final String key;
    private final String valueType;
    private final boolean archived;
    private final String description;

    public FeatureDefinition(String key, String valueType, boolean archived) {
        this(key, valueType, archived, null);
    }

    /**
     * @param key         feature key; must not be null
     * @param valueType   value type as reported by GrowthBook; null when unknown
     * @param archived    whether the feature is archived
     * @param description free text; null when there is none
     */
    public FeatureDefinition(String key, String valueType, boolean archived, String description) {
        this.key = Objects.requireNonNull(key, "feature key must not be null");
        this.valueType = valueType;
        this.archived = archived;
        this.description = description;
    }

    public String getKey() {
        return key;
    }

    /**
     * @return the value type, or null when unknown
     */
    public String getValueType() {
        return valueType;
    }

    public boolean isArchived() {
        return archived;
    }

    /**
     * @return the description, or null when there is none
     */
    public String getDescription() {
        return description;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof FeatureDefinition)) {
            return false;
        }
        FeatureDefinition other = (FeatureDefinition) o;
        return archived == other.archived
                && key.equals(other.key)
                && Objects.equals(valueType, other.valueType)
                && Objects.equals(description, other.description);
    }

    @Override
    public int hashCode() {
        return Objects.hash(key, valueType, archived, description);
    }

    @Override
    public String toString() {
        return "FeatureDefinition{key='" +
            key + "', valueType='" +
            valueType + "', archived=" +
            archived + "}";
    }
}
