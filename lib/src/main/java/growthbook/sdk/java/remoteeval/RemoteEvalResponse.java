package growthbook.sdk.java.remoteeval;

import com.google.gson.JsonObject;
import growthbook.sdk.java.model.Feature;
import growthbook.sdk.java.model.InterleavingDefinition;
import lombok.Getter;

import java.util.Collections;
import java.util.Map;

/**
 * Parsed response returned by the GrowthBook remote evaluation endpoint.
 */
@Getter
public class RemoteEvalResponse {
    private final Map<String, Feature<?>> features;
    private final JsonObject savedGroups;
    private final Map<String, InterleavingDefinition> interleavings;

    public RemoteEvalResponse(Map<String, Feature<?>> features, JsonObject savedGroups) {
        this(features, savedGroups, null);
    }

    public RemoteEvalResponse(Map<String, Feature<?>> features,
                              JsonObject savedGroups,
                              Map<String, InterleavingDefinition> interleavings) {
        this.features = features == null ? Collections.emptyMap() : features;
        this.savedGroups = savedGroups == null ? new JsonObject() : savedGroups;
        this.interleavings = interleavings == null ? Collections.emptyMap() : interleavings;
    }
}
