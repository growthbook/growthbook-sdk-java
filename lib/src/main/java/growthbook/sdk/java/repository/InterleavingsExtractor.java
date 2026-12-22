package growthbook.sdk.java.repository;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import growthbook.sdk.java.model.FeatureResponseKey;
import growthbook.sdk.java.util.DecryptionUtils;
import growthbook.sdk.java.util.GrowthBookJsonUtils;
import lombok.experimental.UtilityClass;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

/**
 * Reads the interleaving experiments out of an SDK payload, encrypted or not.
 */
@Slf4j
@UtilityClass
class InterleavingsExtractor {

    /**
     * Never throws: interleavings that can't be read are logged and dropped, so they can't block
     * the features they arrived with.
     *
     * @param payload       the SDK payload
     * @param decryptionKey the key for an encrypted payload, or null
     * @return the {@code interleavings} JSON object as a string, or an empty string when there is none
     */
    static String extract(JsonObject payload, @Nullable String decryptionKey) {
        JsonElement encrypted = payload.get(FeatureResponseKey.ENCRYPTED_INTERLEAVINGS_KEY.getKey());
        if (decryptionKey != null && encrypted != null && encrypted.isJsonPrimitive()) {
            try {
                String decrypted = DecryptionUtils.decrypt(encrypted.getAsString(), decryptionKey).trim();
                return GrowthBookJsonUtils.getInstance().gson.fromJson(decrypted, JsonObject.class).toString();
            } catch (DecryptionUtils.DecryptionException | RuntimeException e) {
                log.warn("Ignoring encrypted interleavings that can't be read: {}", e.getMessage());
            }
        }
        JsonElement interleavings = payload.get(FeatureResponseKey.INTERLEAVINGS_KEY.getKey());
        return interleavings != null && interleavings.isJsonObject() ? interleavings.toString() : "";
    }
}
