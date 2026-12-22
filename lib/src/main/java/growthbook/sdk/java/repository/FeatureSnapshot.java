package growthbook.sdk.java.repository;

import com.google.gson.JsonObject;
import growthbook.sdk.java.model.Feature;
import growthbook.sdk.java.model.InterleavingDefinition;
import growthbook.sdk.java.multiusermode.util.TransformationUtil;

import java.util.Collections;
import java.util.Map;

/**
 * Immutable view of one successfully processed features payload: the raw JSON
 * strings and their parsed forms, captured together.
 *
 * <p>The repository swaps a single {@code AtomicReference<FeatureSnapshot>} on
 * refresh, so a reader always observes features, saved groups and interleavings from the SAME
 * payload. Reading the parts through separate getters across a concurrent
 * refresh could otherwise pair new features with old saved groups.
 */
public final class FeatureSnapshot {
    public static final FeatureSnapshot EMPTY = new FeatureSnapshot(
            GBFeaturesRepository.EMPTY_JSON_OBJECT_STRING,
            GBFeaturesRepository.EMPTY_JSON_OBJECT_STRING,
            Collections.emptyMap(),
            new JsonObject(),
            "",
            Collections.emptyMap()
    );

    private final String featuresJson;
    private final String savedGroupsJson;
    private final Map<String, Feature<?>> parsedFeatures;
    private final JsonObject parsedSavedGroups;
    private final String interleavingsJson;
    private final Map<String, InterleavingDefinition> parsedInterleavings;

    FeatureSnapshot(String featuresJson,
                    String savedGroupsJson,
                    Map<String, Feature<?>> parsedFeatures,
                    JsonObject parsedSavedGroups,
                    String interleavingsJson,
                    Map<String, InterleavingDefinition> parsedInterleavings) {
        this.featuresJson = featuresJson;
        this.savedGroupsJson = savedGroupsJson;
        this.parsedFeatures = parsedFeatures;
        this.parsedSavedGroups = parsedSavedGroups;
        this.interleavingsJson = interleavingsJson;
        this.parsedInterleavings = parsedInterleavings;
    }

    /**
     * Builds a snapshot from pre-parsed parts. Intended for tests and callers
     * constructing synthetic payloads; the repository builds its own snapshots
     * from fetched responses.
     *
     * @param featuresJson      raw features JSON
     * @param savedGroupsJson   raw saved groups JSON
     * @param parsedFeatures    parsed feature definitions
     * @param parsedSavedGroups parsed saved groups
     * @return an immutable snapshot of the supplied parts
     */
    public static FeatureSnapshot of(String featuresJson,
                                     String savedGroupsJson,
                                     Map<String, Feature<?>> parsedFeatures,
                                     JsonObject parsedSavedGroups) {
        return new FeatureSnapshot(featuresJson, savedGroupsJson, parsedFeatures, parsedSavedGroups,
                "", Collections.emptyMap());
    }

    /**
     * Parses one payload. A part that can't be parsed is empty.
     */
    static FeatureSnapshot parse(String featuresJson, String savedGroupsJson, String interleavingsJson) {
        Map<String, Feature<?>> features = TransformationUtil.transformFeatures(featuresJson);
        JsonObject savedGroups = TransformationUtil.transformSavedGroups(savedGroupsJson);
        return new FeatureSnapshot(
                featuresJson,
                savedGroupsJson,
                features == null ? Collections.emptyMap() : features,
                savedGroups == null ? new JsonObject() : savedGroups,
                interleavingsJson,
                TransformationUtil.transformInterleavings(interleavingsJson));
    }

    public String getFeaturesJson() {
        return featuresJson;
    }

    public String getSavedGroupsJson() {
        return savedGroupsJson;
    }

    public Map<String, Feature<?>> getParsedFeatures() {
        return parsedFeatures;
    }

    public JsonObject getParsedSavedGroups() {
        return parsedSavedGroups;
    }

    /**
     * @return the payload's decrypted {@code interleavings} JSON, or an empty string when it had none
     */
    public String getInterleavingsJson() {
        return interleavingsJson;
    }

    /**
     * @return the payload's interleaving experiments by key; empty when it had none
     */
    public Map<String, InterleavingDefinition> getParsedInterleavings() {
        return parsedInterleavings;
    }
}
