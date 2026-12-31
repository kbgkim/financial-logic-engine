package com.finlogic.engine.api;

import com.finlogic.engine.internal.EngineImplementation;
import com.finlogic.engine.spi.FunctionRegistration;
import java.util.List;
import java.util.Optional;

import static com.finlogic.engine.api.TypedResult.ErrorCode.INVALID_ARGUMENT;

/** An initialized engine that binds each plan to an immutable registry snapshot. */
public interface Engine {
    /**
     * Validates the built-in and supplied registrations before issuing an engine.
     *
     * @throws NullPointerException if the configuration is null
     * @throws IllegalArgumentException if a function ID is invalid or duplicated
     */
    static Engine initialize(EngineConfig config) {
        return EngineImplementation.initialize(config);
    }

    static Engine initialize(EngineConfig config, List<RuleTable> tables) {
        return EngineImplementation.initialize(config, tables);
    }

    static Engine initialize(EngineConfig config, List<RuleTable> tables, List<RuleSet> ruleSets) {
        return EngineImplementation.initialize(config, tables, ruleSets);
    }

    default RuleEvaluation evaluateWithRuleMatches(Plan plan, List<BindingEntry> binding) {
        return new RuleEvaluation(evaluate(plan, binding), List.of());
    }

    /** Registers a new version for future compiles. Activation follows registration order. */
    default void registerFunction(FunctionRegistration registration) {
        throw new UnsupportedOperationException("Function registration is unsupported");
    }

    default Optional<FunctionRegistration> lookupFunction(String id, String version) {
        return Optional.empty();
    }

    /** Compiles an expression without invoking functions. */
    CompileResult compile(String source);

    /** Compiles general arithmetic using the specified division policy. */
    default CompileResult compileArithmetic(String source, DivisionPolicy policy) {
        return new CompileResult.Failure(new TypedResult.Failure(
                INVALID_ARGUMENT, Optional.empty(), "General arithmetic compilation is unsupported"));
    }

    /** Compiles general arithmetic with an immutable numeric policy. */
    default CompileResult compileArithmeticWithPolicy(String source, NumericPolicy policy) {
        return new CompileResult.Failure(new TypedResult.Failure(
                INVALID_ARGUMENT, Optional.empty(), "Numeric policy compilation is unsupported"));
    }

    /** Requests compilation under the EXACT_ONLY V01 input contract. */
    default CompileResult compileExactOnlyV01(String source) {
        return new CompileResult.Failure(new TypedResult.Failure(
                INVALID_ARGUMENT, Optional.empty(), "EXACT_ONLY V01 compilation is unsupported"));
    }

    /**
     * Evaluates an issued plan with a fresh execution scope and tracing OFF.
     * A missing or foreign handle returns INVALID_ARGUMENT with no source location.
     */
    TypedResult evaluate(Plan plan);

    /** Compiles against the supplied declarations when supported by this engine. */
    default CompileResult compile(String source, List<SchemaEntry> schema) {
        return new CompileResult.Failure(new TypedResult.Failure(
                INVALID_ARGUMENT, Optional.empty(), "Compilation with a schema is unsupported"));
    }

    /** Compiles with schema syntax and binds the numeric policy for subsequent evaluation. */
    default CompileResult compileWithSchemaAndPolicy(String source, List<SchemaEntry> schema, NumericPolicy policy) {
        return new CompileResult.Failure(new TypedResult.Failure(
                INVALID_ARGUMENT, Optional.empty(), "Compilation with schema and numeric policy is unsupported"));
    }

    /** Compiles general arithmetic against declared variables with an explicit numeric policy. */
    default CompileResult compileArithmeticWithSchemaAndPolicy(
            String source, List<SchemaEntry> schema, NumericPolicy policy) {
        return new CompileResult.Failure(new TypedResult.Failure(
                INVALID_ARGUMENT, Optional.empty(), "Arithmetic compilation with schema and numeric policy is unsupported"));
    }

    /** Evaluates with supplied values when supported by this engine. */
    default TypedResult evaluate(Plan plan, List<BindingEntry> binding) {
        return new TypedResult.Failure(
                INVALID_ARGUMENT, Optional.empty(), "Evaluation with a binding is unsupported");
    }
}
