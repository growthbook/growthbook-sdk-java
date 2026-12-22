package growthbook.sdk.java.evaluators.internal.condition;

import com.google.gson.JsonElement;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/**
 * Nodes parsed when evaluation first reaches them, and only once. A condition is parsed for each
 * evaluation, and most are decided by an early entry, so work such as compiling a regular
 * expression must not be spent on entries nobody evaluates. Safe for concurrent use: threads that
 * race on the first evaluation may each parse the node, with the same result.
 */
final class Deferred {

    private Deferred() {
    }

    static Cond cond(Supplier<Cond> parser) {
        return new DeferredCond(parser);
    }

    static ValueTest value(Supplier<ValueTest> parser) {
        return new DeferredValueTest(parser);
    }

    private static final class DeferredCond implements Cond {
        private final Supplier<Cond> parser;
        private volatile Cond parsed;

        DeferredCond(Supplier<Cond> parser) {
            this.parser = parser;
        }

        @Nullable
        @Override
        public Boolean eval(@Nullable JsonElement attributes, CondScope scope) {
            return parsed().eval(attributes, scope);
        }

        @Override
        public String toString() {
            return parsed().toString();
        }

        private Cond parsed() {
            Cond result = parsed;
            if (result == null) {
                result = parser.get();
                parsed = result;
            }
            return result;
        }
    }

    private static final class DeferredValueTest implements ValueTest {
        private final Supplier<ValueTest> parser;
        private volatile ValueTest parsed;

        DeferredValueTest(Supplier<ValueTest> parser) {
            this.parser = parser;
        }

        @Nullable
        @Override
        public Boolean test(@Nullable JsonElement actual, CondScope scope) {
            return parsed().test(actual, scope);
        }

        @Override
        public String toString() {
            return parsed().toString();
        }

        private ValueTest parsed() {
            ValueTest result = parsed;
            if (result == null) {
                result = parser.get();
                parsed = result;
            }
            return result;
        }
    }
}
