package com.finlogic.engine.spi;

import com.finlogic.engine.api.TypedValue.Type;
import java.util.List;
import java.util.Objects;

/** Signature and invocation policy for a supplied function instance. */
public record FunctionRegistration(String id, List<Type> inputs, Type output,
                                   ManagedFunction function, ExecutionTrait trait,
                                   String version, long workUnits, Determinism determinism) {
    public static final String LEGACY_VERSION = "legacy-v1";

    public enum Determinism {
        PURE_DETERMINISTIC, DETERMINISTIC_WITH_POLICY, STATEFUL, SIDE_EFFECTING, BUSINESS_POLICY_UNRESOLVED
    }

    public FunctionRegistration(String id, List<Type> inputs, Type output,
                                ManagedFunction function, ExecutionTrait trait) {
        this(id, inputs, output, function, trait, LEGACY_VERSION, 1, Determinism.BUSINESS_POLICY_UNRESOLVED);
    }
    public enum ExecutionTrait {
        STATELESS, IMMUTABLE, STATEFUL_THREAD_SAFE, STATEFUL_NOT_THREAD_SAFE
    }

    public FunctionRegistration(String id, List<Type> inputs, Type output, ManagedFunction function) {
        this(id, inputs, output, function, ExecutionTrait.STATEFUL_NOT_THREAD_SAFE);
    }

    public FunctionRegistration {
        Objects.requireNonNull(id);
        inputs = List.copyOf(inputs);
        Objects.requireNonNull(output);
        Objects.requireNonNull(function);
        Objects.requireNonNull(trait);
        Objects.requireNonNull(determinism);
        if (version == null || !version.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}") || workUnits <= 0) {
            throw new IllegalArgumentException("Invalid function version or work estimate");
        }
    }
}
