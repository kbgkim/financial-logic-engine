package com.finlogic.engine.api;

import java.util.Objects;

public sealed interface CompileResult permits CompileResult.Success, CompileResult.Failure {
    record Success(Plan plan) implements CompileResult {
        public Success { Objects.requireNonNull(plan); }
    }

    record Failure(TypedResult.Failure error) implements CompileResult {
        public Failure { Objects.requireNonNull(error); }
    }
}
