package growthbook.sdk.java.model;

import lombok.Getter;

@Getter
public enum FeatureResponseKey {
    ENCRYPTED_FEATURES_KEY("encryptedFeatures"),
    ENCRYPTED_SAVED_GROUPS_KEY("encryptedSavedGroups"),
    FEATURE_KEY("features"),
    SAVED_GROUP_KEY("savedGroups"),
    ENCRYPTED_INTERLEAVINGS_KEY("encryptedInterleavings"),
    INTERLEAVINGS_KEY("interleavings");

    private final String key;

    FeatureResponseKey(String key) {
        this.key = key;
    }
}
