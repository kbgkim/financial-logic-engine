package com.finlogic.engine.internal;

import com.finlogic.engine.api.RuleMatch;
import com.finlogic.engine.api.RuleSetMatch;
import com.finlogic.engine.api.NumericPolicy;
import com.finlogic.engine.api.TypedResult;
import com.finlogic.engine.api.TypedValue;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static com.finlogic.engine.api.TypedValue.Type.DECIMAL;

final class Kernel {
    static final FunctionRegistry.Entry BUILTIN = new FunctionRegistry.Entry(
            "ADD_NONNEGATIVE", List.of(DECIMAL, DECIMAL), DECIMAL,
            new AddNonnegative(), FunctionRegistry.ExecutionTrait.STATELESS);
    private static final FunctionRegistry FUNCTIONS = new FunctionRegistry(BUILTIN);
    TypedResult evaluate(String source) {
        return evaluate(source, new Trace(false, 0));
    }

    TypedResult evaluate(String source, Trace trace) {
        try {
            return evaluateCompiled(compile(source, FUNCTIONS), trace);
        } catch (ExpressionFailure failure) {
            return toFailure(failure);
        } catch (RuntimeException failure) {
            return internalFailure("Internal evaluation failure");
        }
    }

    static CompiledPlan compile(String source, FunctionRegistry registry) {
        var expression = new Parser(new Lexer(source).scan()).parse();
        return new Compiler(registry).compile(expression);
    }

    static Parser.Parsed parseWithSchema(String source) {
        return parseWithSchema(source, Parser.Mode.SCHEMA);
    }

    static Parser.Parsed parseWithSchema(String source, Parser.Mode mode) {
        return new Parser(new Lexer(source, mode).scan(), mode).parseSchema();
    }

    static TypedResult evaluateCompiled(CompiledPlan plan, Trace trace) {
        return evaluateCompiled(plan, trace, Map.of());
    }

    static TypedResult evaluateCompiled(CompiledPlan plan, Trace trace, Map<String, TypedValue> binding) {
        return evaluate(() -> new Evaluator().evaluate(plan, trace, binding));
    }

    static TypedResult evaluateCompiled(CompiledPlan plan, Trace trace, Map<String, TypedValue> binding,
                                        NumericPolicy policy) {
        return evaluateCompiled(plan, trace, binding, policy, null, null);
    }

    static TypedResult evaluateCompiled(CompiledPlan plan, Trace trace, Map<String, TypedValue> binding,
                                        NumericPolicy policy, List<RuleMatch> matches, List<RuleSetMatch> setMatches) {
        var evaluator = new Evaluator();
        if (policy == null) return evaluate(() -> evaluator.evaluate(plan, trace, binding, null, null,
                WorkLedger.general(), matches, setMatches));
        try {
            var arithmetic = new GeneralArithmetic(policy);
            var raw = evaluator.evaluate(plan, trace, binding, arithmetic, policy, arithmetic.ledger(), matches, setMatches);
            if (policy.finalQuantization().isEmpty()) return new TypedResult.Success(raw);
            var span = plan.root().span();
            if (!(raw instanceof TypedValue.Decimal decimal)) {
                throw new ExpressionFailure(TypedResult.ErrorCode.TYPE_ERROR, span,
                        "Final quantization requires a DECIMAL result");
            }
            var value = arithmetic.quantize(span, decimal.value(), policy.finalQuantization().orElseThrow());
            var evidence = new TypedResult.QuantizationEvidence(decimal.value(), policy.id());
            return new TypedResult.Success(new TypedValue.Decimal(value), Optional.of(evidence));
        } catch (ExpressionFailure failure) {
            return toFailure(failure);
        } catch (RuntimeException failure) {
            return internalFailure("Internal evaluation failure");
        }
    }

    static TypedResult evaluateExactOnlyV01(CompiledPlan plan, Object owner, Trace trace,
                                           WorkLedger.Factory ledgerFactory) {
        return evaluate(() -> {
            var verified = V01Issuance.validateForEvaluation(plan, owner);
            var ledger = ledgerFactory.create(verified.snapshot(), trace);
            return V01Division.evaluate(verified, ledger, trace);
        });
    }

    private static TypedResult evaluate(Supplier<TypedValue> execution) {
        try {
            return new TypedResult.Success(execution.get());
        } catch (ExpressionFailure failure) {
            return toFailure(failure);
        } catch (RuntimeException failure) {
            return internalFailure("Internal evaluation failure");
        }
    }

    static TypedResult.Failure toFailure(ExpressionFailure failure) {
        return new TypedResult.Failure(failure.code, Optional.ofNullable(failure.span), failure.getMessage());
    }

    static TypedResult.Failure internalFailure(String message) {
        return new TypedResult.Failure(TypedResult.ErrorCode.INTERNAL_ERROR, Optional.empty(), message);
    }
}
