package growthbook.codegen.render;

import java.util.Locale;
import java.util.Optional;

/**
 * Maps a GrowthBook {@code valueType} to the Java type and {@code TypedKey}
 * factory invocation used in the generated source. Supporting a new value type
 * only requires a new enum constant — no other collaborator needs to change.
 *
 * <p>{@code json} maps to {@code JsonElement} because a JSON feature may hold an array as well as an
 * object. Immutable, so safe to use from several threads.
 */
public enum TypeMapping {

    BOOLEAN("boolean", "Boolean", "TypedKey.ofBoolean(%s)", null),
    STRING("string", "String", "TypedKey.ofString(%s)", null),
    NUMBER("number", "Double", "TypedKey.ofDouble(%s)", null),
    JSON("json", "JsonElement", "TypedKey.of(%s, JsonElement.class)", "com.google.gson.JsonElement");

    private final String valueType;
    private final String javaType;
    private final String factoryTemplate;
    private final String requiredImport;

    TypeMapping(String valueType, String javaType, String factoryTemplate, String requiredImport) {
        this.valueType = valueType;
        this.javaType = javaType;
        this.factoryTemplate = factoryTemplate;
        this.requiredImport = requiredImport;
    }

    /**
     * @param valueType GrowthBook value type, matched ignoring case and surrounding whitespace; may be null
     * @return the mapping for the given GrowthBook value type, or empty when null or unsupported
     */
    public static Optional<TypeMapping> forValueType(String valueType) {
        if (valueType == null) {
            return Optional.empty();
        }
        String normalized = valueType.trim().toLowerCase(Locale.ROOT);
        for (TypeMapping mapping : values()) {
            if (mapping.valueType.equals(normalized)) {
                return Optional.of(mapping);
            }
        }
        return Optional.empty();
    }

    /**
     * @return the generic type argument of the generated {@code TypedKey}, e.g. {@code Boolean}
     */
    public String getJavaType() {
        return javaType;
    }

    /**
     * Renders the {@code TypedKey} factory call for the given feature key.
     *
     * @param featureKey must not be null
     */
    public String factoryInvocation(String featureKey) {
        return String.format(factoryTemplate, quote(featureKey));
    }

    /**
     * @return an import required by the generated code beyond {@code TypedKey} itself
     */
    public Optional<String> getRequiredImport() {
        return Optional.ofNullable(requiredImport);
    }

    /**
     * Renders the key as a valid Java string literal: quotes and backslashes are
     * escaped, control characters become escape sequences, so a hostile or
     * accidental key can never break out of the literal or split it across lines.
     */
    private static String quote(String featureKey) {
        StringBuilder literal = new StringBuilder(featureKey.length() + 2);
        literal.append('"');
        for (int i = 0; i < featureKey.length(); i++) {
            char c = featureKey.charAt(i);
            switch (c) {
                case '\\':
                    literal.append("\\\\");
                    break;
                case '"':
                    literal.append("\\\"");
                    break;
                case '\n':
                    literal.append("\\n");
                    break;
                case '\r':
                    literal.append("\\r");
                    break;
                case '\t':
                    literal.append("\\t");
                    break;
                default:
                    if (Character.isISOControl(c)) {
                        literal.append(String.format("\\u%04x", (int) c));
                    } else {
                        literal.append(c);
                    }
            }
        }
        literal.append('"');
        return literal.toString();
    }
}
