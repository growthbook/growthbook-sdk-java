package growthbook.codegen.source;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import growthbook.codegen.constants.Messages;
import growthbook.codegen.exception.CodegenException;
import growthbook.codegen.model.FeatureDefinition;

import java.util.ArrayList;
import java.util.List;

/**
 * Parses one JSON page of the GrowthBook {@code GET /api/v1/features} response
 * into {@link FeaturePage}. Pure string-to-model transformation — no I/O.
 * Entries without an id are dropped; every schema violation surfaces as a
 * {@link CodegenException} with a user-facing message.
 */
final class FeaturePageParser {

    private FeaturePageParser() {
    }

    static FeaturePage parse(String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonArray featuresArray = root.getAsJsonArray("features");
            if (featuresArray == null) {
                throw new CodegenException(Messages.missingFeaturesArray());
            }
            List<FeatureDefinition> features = new ArrayList<>();
            for (JsonElement element : featuresArray) {
                FeatureDefinition feature = parseFeature(element.getAsJsonObject());
                if (feature != null) {
                    features.add(feature);
                }
            }
            return new FeaturePage(features, booleanMember(root, "hasMore"), integerMemberOrNull(root, "nextOffset"));
        } catch (JsonParseException | IllegalStateException | UnsupportedOperationException | NumberFormatException
                | ClassCastException e) {
            throw new CodegenException(Messages.apiResponseNotParsable(e.getMessage()));
        }
    }

    private static FeatureDefinition parseFeature(JsonObject feature) {
        String id = stringMemberOrNull(feature, "id");
        if (id == null || id.isEmpty()) {
            return null;
        }
        return new FeatureDefinition(id, stringMemberOrNull(feature, "valueType"), booleanMember(feature, "archived"),
                stringMemberOrNull(feature, "description"));
    }

    private static String stringMemberOrNull(JsonObject object, String member) {
        return object.has(member) && !object.get(member).isJsonNull()
                ? object.get(member).getAsString()
                : null;
    }

    private static Integer integerMemberOrNull(JsonObject object, String member) {
        return object.has(member) && !object.get(member).isJsonNull()
                ? object.get(member).getAsInt()
                : null;
    }

    private static boolean booleanMember(JsonObject object, String member) {
        return object.has(member)
                && !object.get(member).isJsonNull()
                && object.get(member).getAsBoolean();
    }
}
