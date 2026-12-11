package growthbook.codegen.model;

import java.util.Objects;

/**
 * A single feature as reported by GrowthBook: the domain model of the generator.
 * Immutable; carries no transport-layer types.
 */
public final class FeatureDefinition {

    private final String key;
    private final String valueType;
    private final boolean archived;
    private final String description;

    public FeatureDefinition(String key, String valueType, boolean archived) {
        this(key, valueType, archived, null);
    }

    public FeatureDefinition(String key, String valueType, boolean archived, String description) {
        this.key = Objects.requireNonNull(key, "feature key must not be null");
        this.valueType = valueType;
        this.archived = archived;
        this.description = description;
    }

    public String getKey() {
        return key;
    }

    public String getValueType() {
        return valueType;
    }

    public boolean isArchived() {
        return archived;
    }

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
