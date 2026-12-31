package com.finlogic.engine.spi;

import com.finlogic.engine.api.TypedValue;

import com.finlogic.engine.api.NumericPolicy;
import java.util.Optional;

public interface InvocationContext {
    /** The immutable numeric policy selected at compile time, when explicitly supplied. */
    default Optional<NumericPolicy> numericPolicy() { return Optional.empty(); }

    TypedValue.Decimal add(TypedValue.Decimal left, TypedValue.Decimal right);
}
