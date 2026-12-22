package growthbook.sdk.java.multiusermode.util;

import com.google.common.reflect.TypeToken;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import growthbook.sdk.java.model.Feature;
import growthbook.sdk.java.model.InterleavingDefinition;
import growthbook.sdk.java.util.DecryptionUtils;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import lombok.experimental.UtilityClass;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.lang.reflect.Type;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@UtilityClass
public class TransformationUtil {
    private static final Gson GSON = GrowthBookJsonUtils.getInstance().gson;


    public static Map<String, Feature<?>> transformFeatures(String featuresJsonString) {
        if (featuresJsonString == null || featuresJsonString.isEmpty()) {
            return Collections.emptyMap();
        }

        try {
            Type featureMapType = new TypeToken<Map<String, Feature<?>>>() {
            }.getType();
            return GSON.fromJson(featuresJsonString, featureMapType);
        } catch (JsonSyntaxException e) {
            log.error("Invalid JSON format: {}", e.getMessage(), e);
        } catch (Exception e) {
            log.error("Error parsing features JSON: {}", e.getMessage(), e);
        }
        return Collections.emptyMap();
    }

    public static JsonObject transformSavedGroups(String savedGroupsJsonString) {
        if (savedGroupsJsonString == null || savedGroupsJsonString.isEmpty()) {
            return new JsonObject();
        }

        try {
            return GSON.fromJson(savedGroupsJsonString, JsonObject.class);
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            return new JsonObject();
        }
    }

    /**
     * Parses the payload's interleaving experiments. Lenient, so that a bad section can't block the
     * features it arrived with: a definition that doesn't parse is logged and left out.
     *
     * @param interleavingsJsonString decrypted {@code interleavings} JSON object, or null for none
     * @return unmodifiable map from experiment key to definition
     */
    public static Map<String, InterleavingDefinition> transformInterleavings(@Nullable String interleavingsJsonString) {
        if (interleavingsJsonString == null || interleavingsJsonString.isEmpty()) {
            return Collections.emptyMap();
        }

        JsonObject interleavings;
        try {
            interleavings = GSON.fromJson(interleavingsJsonString, JsonObject.class);
        } catch (Exception e) {
            log.error("Error parsing interleavings JSON: {}", e.getMessage(), e);
            return Collections.emptyMap();
        }
        if (interleavings == null) {
            return Collections.emptyMap();
        }

        Map<String, InterleavingDefinition> definitions = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : interleavings.entrySet()) {
            try {
                InterleavingDefinition definition = GSON.fromJson(entry.getValue(), InterleavingDefinition.class);
                if (definition != null
                        && (definition.getVariations() == null || !definition.getVariations().contains(null))) {
                    definitions.put(entry.getKey(), definition);
                } else {
                    log.warn("Ignoring invalid interleaving '{}': it or one of its variations is null", entry.getKey());
                }
            } catch (Exception e) {
                log.warn("Ignoring invalid interleaving '{}': {}", entry.getKey(), e.getMessage());
            }
        }
        return Collections.unmodifiableMap(definitions);
    }

    public static Map<String, Feature<?>> transformEncryptedFeatures(
            @Nullable String featuresJson,
            @Nullable String encryptionKey
    ) {
        if (encryptionKey != null && featuresJson != null) {
            // Attempt to decrypt payload
            try {
                String decrypted = DecryptionUtils.decrypt(featuresJson, encryptionKey);
                String featuresJsonDecrypted = decrypted.trim();
                return transformFeatures(featuresJsonDecrypted);
            } catch (DecryptionUtils.DecryptionException e) {
                log.error(e.getMessage(), e);
            }
        } else if (featuresJson != null) {
            return transformFeatures(featuresJson);
        }

        return Collections.emptyMap();
    }

    public static JsonObject transformAttributes(@Nullable String attributesJsonString) {
        try {
            if (attributesJsonString == null) {
                return new JsonObject();
            }

            JsonElement element = GSON.fromJson(attributesJsonString, JsonElement.class);
            return (element != null && element.isJsonObject()) ? element.getAsJsonObject() : new JsonObject();
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            return new JsonObject();
        }
    }
}
