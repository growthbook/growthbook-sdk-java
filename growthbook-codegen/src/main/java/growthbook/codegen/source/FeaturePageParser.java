package growthbook.codegen.source;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import growthbook.codegen.constants.Messages;
import growthbook.codegen.exception.CodegenException;
import growthbook.codegen.model.FeatureDefinition;

import java.util.ArrayList;
import java.util.List;

/**
 * Parses one JSON page of the GrowthBook {@code GET /api/v1/features} response
 * into {@link FeaturePage}. Pure string-to-model transformation — no I/O.
 * Entries without an id are dropped and absent or null fields take their defaults; a field of the
 * wrong JSON type is never converted. Every schema violation surfaces as a {@link CodegenException}
 * with a user-facing message.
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
            return new FeaturePage(features, booleanMember(root, "hasMore"), offsetMemberOrNull(root, "nextOffset"));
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
        JsonPrimitive value = primitiveMemberOrNull(object, member, "a string");
        if (value == null) {
            return null;
        }
        if (!value.isString()) {
            throw new CodegenException(Messages.unexpectedFieldType(member, "a string"));
        }
        return value.getAsString();
    }

    private static Integer offsetMemberOrNull(JsonObject object, String member) {
        String expected = "a non-negative whole number";
        JsonPrimitive value = primitiveMemberOrNull(object, member, expected);
        if (value == null) {
            return null;
        }
        if (!value.isNumber()) {
            throw new CodegenException(Messages.unexpectedFieldType(member, expected));
        }
        try {
            int offset = value.getAsBigDecimal().intValueExact();
            if (offset >= 0) {
                return offset;
            }
        } catch (ArithmeticException e) {
            // a fraction or a value outside the int range: reported below like a negative one
        }
        throw new CodegenException(Messages.unexpectedFieldType(member, expected));
    }

    private static boolean booleanMember(JsonObject object, String member) {
        JsonPrimitive value = primitiveMemberOrNull(object, member, "a boolean");
        if (value == null) {
            return false;
        }
        if (!value.isBoolean()) {
            throw new CodegenException(Messages.unexpectedFieldType(member, "a boolean"));
        }
        return value.getAsBoolean();
    }

    private static JsonPrimitive primitiveMemberOrNull(JsonObject object, String member, String expected) {
        JsonElement value = object.get(member);
        if (value == null || value.isJsonNull()) {
            return null;
        }
        if (!value.isJsonPrimitive()) {
            throw new CodegenException(Messages.unexpectedFieldType(member, expected));
        }
        return value.getAsJsonPrimitive();
    }
}
