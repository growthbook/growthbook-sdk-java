package growthbook.sdk.java.multiusermode.util;

import com.google.common.reflect.TypeToken;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import growthbook.sdk.java.model.Feature;
import growthbook.sdk.java.util.DecryptionUtils;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import lombok.experimental.UtilityClass;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;
import java.lang.reflect.Type;
import java.util.Collections;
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

    /**
     * <b>INTERNAL:</b> shallow-merges {@code changes} into a copy of {@code current}: new keys are
     * added, existing keys are overwritten, other keys are kept, and a key whose value is JSON
     * {@code null} is removed. Nested objects are replaced as a whole. Neither argument is modified.
     *
     * @param current the attributes to start from
     * @param changes the attributes to apply
     * @return a new object holding the merged attributes
     */
    public static JsonObject mergeAttributes(JsonObject current, JsonObject changes) {
        JsonObject merged = current.deepCopy();
        for (Map.Entry<String, JsonElement> entry : changes.deepCopy().entrySet()) {
            if (entry.getValue().isJsonNull()) {
                merged.remove(entry.getKey());
            } else {
                merged.add(entry.getKey(), entry.getValue());
            }
        }
        return merged;
    }
}
