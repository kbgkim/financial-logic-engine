package com.finlogic.engine.api;

import java.math.BigDecimal;
import java.util.Objects;

public sealed interface TypedValue permits TypedValue.Decimal, TypedValue.Bool, TypedValue.Text {
    enum Type { DECIMAL, BOOLEAN, STRING }

    Type type();

    default BigDecimal asDecimal() {
        if (this instanceof Decimal decimal) {
            return decimal.value();
        }
        throw new IllegalStateException("DECIMAL value required");
    }

    /** Decimal payload with representation-sensitive equality, including scale. */
    record Decimal(BigDecimal value) implements TypedValue {
        public Decimal {
            Objects.requireNonNull(value);
            if (value.getClass() != BigDecimal.class) {
                throw new IllegalArgumentException("DECIMAL requires a standard BigDecimal instance");
            }
        }
        @Override public Type type() { return Type.DECIMAL; }
    }

    record Bool(boolean value) implements TypedValue {
        @Override public Type type() { return Type.BOOLEAN; }
    }

    record Text(String value) implements TypedValue {
        public Text { Objects.requireNonNull(value); }
        @Override public Type type() { return Type.STRING; }
    }
}
