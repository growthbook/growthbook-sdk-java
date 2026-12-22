package growthbook.sdk.java.evaluators.internal.condition;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/**
 * Gives parsed nodes a {@code toString} of the condition JSON they were parsed from, so a tree
 * reads like its source in a debugger or a log.
 */
final class Described {

    private Described() {
    }

    static Cond cond(Cond cond, JsonElement source) {
        return describedCond(cond, source::toString);
    }

    static ValueTest value(ValueTest test, JsonElement source) {
        return describedValue(test, source::toString);
    }

    /** Describes one {@code key: value} entry; the entry object is built only when printed. */
    static Cond entryCond(Cond cond, String key, JsonElement value) {
        return describedCond(cond, () -> entry(key, value).toString());
    }

    /** Describes one {@code key: value} entry; the entry object is built only when printed. */
    static ValueTest entryValue(ValueTest test, String key, JsonElement value) {
        return describedValue(test, () -> entry(key, value).toString());
    }

    private static Cond describedCond(Cond cond, Supplier<String> description) {
        return new Cond() {
            @Nullable
            @Override
            public Boolean eval(@Nullable JsonElement attributes, CondScope scope) {
                return cond.eval(attributes, scope);
            }

            @Override
            public String toString() {
                return description.get();
            }
        };
    }

    private static ValueTest describedValue(ValueTest test, Supplier<String> description) {
        return new ValueTest() {
            @Nullable
            @Override
            public Boolean test(@Nullable JsonElement actual, CondScope scope) {
                return test.test(actual, scope);
            }

            @Override
            public String toString() {
                return description.get();
            }
        };
    }

    static JsonObject entry(String key, JsonElement value) {
        JsonObject entry = new JsonObject();
        entry.add(key, value);
        return entry;
    }
}
