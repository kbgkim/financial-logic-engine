package com.finlogic.engine.spi;

import com.finlogic.engine.api.TypedValue;
import java.util.Objects;
import java.util.OptionalInt;

public sealed interface FunctionOutcome permits FunctionOutcome.Success, FunctionOutcome.Failure {
    record Success(TypedValue value) implements FunctionOutcome {
        public Success { Objects.requireNonNull(value); }
    }

    record Failure(FailureKind kind, OptionalInt argumentIndex) implements FunctionOutcome {
        public Failure {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(argumentIndex);
            if (argumentIndex.orElse(0) < 0) throw new IllegalArgumentException("Negative argument index");
        }
    }

    enum FailureKind { INVALID_ARGUMENT, ARITHMETIC_ERROR }
}
