package growthbook.codegen.render;

import growthbook.codegen.exception.CodegenException;
import growthbook.codegen.constants.Messages;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Maps feature keys (kebab/dot/slash-case) to SCREAMING_SNAKE_CASE Java constant names.
 * Pure string transformation — no I/O and no state, so safe to call from several threads.
 */
public final class ConstantNameMapper {

    private ConstantNameMapper() {
    }

    /** The name of the generated list of all keys; no feature constant may claim it. */
    private static final String RESERVED_NAME = "ALL";

    /**
     * Transforms a single feature key into a Java constant name.
     * Non-alphanumeric characters become underscores, runs of underscores collapse,
     * and names starting with a digit get an {@code F_} prefix.
     *
     * @param featureKey must not be null
     * @throws CodegenException when the key produces an empty name or the reserved name {@code ALL}
     */
    public static String toConstantName(String featureKey) {
        StringBuilder name = new StringBuilder(featureKey.length());
        for (int i = 0; i < featureKey.length(); i++) {
            char c = featureKey.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
                name.append(c);
            } else if (c >= 'a' && c <= 'z') {
                name.append((char) (c - ('a' - 'A')));
            } else if (name.length() > 0 && name.charAt(name.length() - 1) != '_') {
                name.append('_');
            }
        }
        while (name.length() > 0 && name.charAt(name.length() - 1) == '_') {
            name.setLength(name.length() - 1);
        }
        if (name.length() == 0) {
            throw new CodegenException(Messages.emptyConstantName(featureKey));
        }
        if (Character.isDigit(name.charAt(0))) {
            name.insert(0, "F_");
        }
        if (RESERVED_NAME.contentEquals(name)) {
            throw new CodegenException(Messages.reservedConstantName(featureKey));
        }
        return name.toString();
    }

    /**
     * Maps each feature key to its constant name, failing if a key is repeated or two keys map to
     * the same name.
     *
     * @param featureKeys neither the list nor its elements may be null
     * @return map from feature key to constant name, in input order
     * @throws CodegenException listing the repeated keys, or all colliding source keys if names are
     *                          not unique
     */
    public static Map<String, String> buildConstantNames(List<String> featureKeys) {
        Map<String, String> keyToName = new LinkedHashMap<>();
        Set<String> repeatedKeys = new TreeSet<>();
        for (String key : featureKeys) {
            if (keyToName.put(key, toConstantName(key)) != null) {
                repeatedKeys.add(key);
            }
        }
        if (!repeatedKeys.isEmpty()) {
            throw new CodegenException(Messages.repeatedFeatureKeys(repeatedKeys));
        }
        failOnCollisions(keyToName);
        return keyToName;
    }

    /**
     * Fails when two feature keys map to the same constant name.
     *
     * @param keyToName feature key → constant name
     * @throws CodegenException listing all colliding source keys grouped by constant name
     */
    private static void failOnCollisions(Map<String, String> keyToName) {
        Map<String, List<String>> nameToKeys = new TreeMap<>();
        for (Map.Entry<String, String> entry : keyToName.entrySet()) {
            nameToKeys.computeIfAbsent(entry.getValue(), n -> new ArrayList<>()).add(entry.getKey());
        }
        StringBuilder collisions = new StringBuilder();
        for (Map.Entry<String, List<String>> entry : nameToKeys.entrySet()) {
            if (entry.getValue().size() > 1) {
                if (collisions.length() > 0) {
                    collisions.append("; ");
                }
                collisions.append(entry.getKey()).append(" <- ").append(entry.getValue());
            }
        }
        if (collisions.length() > 0) {
            throw new CodegenException(Messages.constantNameCollisions(collisions.toString()));
        }
    }
}
