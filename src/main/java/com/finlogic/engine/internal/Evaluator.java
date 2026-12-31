package com.finlogic.engine.internal;

import com.finlogic.engine.api.RuleMatch;
import com.finlogic.engine.api.RuleSet;
import com.finlogic.engine.api.RuleSetMatch;
import com.finlogic.engine.api.NumericPolicy;
import com.finlogic.engine.api.TypedValue;
import com.finlogic.engine.spi.FunctionRegistration;
import com.finlogic.engine.spi.FunctionOutcome;
import com.finlogic.engine.spi.InvocationContext;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.finlogic.engine.api.TypedResult.ErrorCode.*;

final class Evaluator {
    TypedValue evaluate(CompiledPlan plan, Trace trace) {
        return evaluate(plan, trace, Map.of());
    }

    TypedValue evaluate(CompiledPlan plan, Trace trace, Map<String, TypedValue> binding) {
        return evaluate(plan, trace, binding, null, null);
    }

    TypedValue evaluate(CompiledPlan plan, Trace trace, Map<String, TypedValue> binding,
                        GeneralArithmetic arithmetic, NumericPolicy policy) {
        var ledger = arithmetic == null ? WorkLedger.general() : arithmetic.ledger();
        return evaluate(plan, trace, binding, arithmetic, policy, ledger);
    }

    TypedValue evaluate(CompiledPlan plan, Trace trace, Map<String, TypedValue> binding,
                        GeneralArithmetic arithmetic, NumericPolicy policy, WorkLedger ledger) {
        return evaluate(plan, trace, binding, arithmetic, policy, ledger, null, null);
    }

    TypedValue evaluate(CompiledPlan plan, Trace trace, Map<String, TypedValue> binding,
                        GeneralArithmetic arithmetic, NumericPolicy policy, WorkLedger ledger, List<RuleMatch> matches) {
        return evaluate(plan, trace, binding, arithmetic, policy, ledger, matches, null);
    }

    TypedValue evaluate(CompiledPlan plan, Trace trace, Map<String, TypedValue> binding,
                        GeneralArithmetic arithmetic, NumericPolicy policy, WorkLedger ledger, List<RuleMatch> matches,
                        List<RuleSetMatch> setMatches) {
        if (plan.v01Binding() != null) throw CompiledPlan.invalidPlan();
        return new Evaluation(trace, binding, arithmetic, policy, ledger, plan.schemaMetadata() != null,
                matches, setMatches).evaluate(plan.root());
    }

    private static final class Evaluation {
        private final Trace trace;
        private int remainingCalls = 64;

        private final Map<String, TypedValue> binding;

        private final GeneralArithmetic arithmetic;

        private final NumericPolicy policy;
        private final WorkLedger ledger;
        private final boolean schemaPlan;
        private final List<RuleMatch> matches;
        private final List<RuleSetMatch> setMatches;

        Evaluation(Trace trace, Map<String, TypedValue> binding, GeneralArithmetic arithmetic,
                   NumericPolicy policy, WorkLedger ledger, boolean schemaPlan, List<RuleMatch> matches,
                   List<RuleSetMatch> setMatches) {
            this.matches = matches;
            this.setMatches = setMatches;
            this.policy = policy;
            this.ledger = ledger;
            this.arithmetic = arithmetic;
            this.trace = trace;
            this.binding = binding;
            this.schemaPlan = schemaPlan;
        }

        private TypedValue evaluate(Ast node) {
            TypedValue value;
            if (node instanceof Ast.Literal literal) {
                value = literal.value();
            } else if (node instanceof Ast.BoundVariable variable) {
                value = binding.get(variable.name());
                if (value == null) return null;
            } else if (node instanceof Ast.BoundCall call) {
                value = invoke(call);
            } else if (node instanceof Ast.BoundIf conditional) {
                if (!schemaPlan) throw CompiledPlan.invalidPlan();
                var condition = evaluate(conditional.condition());
                if (!(condition instanceof TypedValue.Bool bool)) {
                    throw new ExpressionFailure(TYPE_ERROR, conditional.condition().span(), "IF condition requires BOOLEAN");
                }
                var selected = bool.value() ? conditional.whenTrue() : conditional.whenFalse();
                value = evaluateBranch(selected, conditional.resultType(), "Wrong IF branch result type");
                ledger.operation(conditional.nameSpan()).enter(WorkLedger.Stage.GENERAL, 1);
            } else if (node instanceof Ast.BoundRule rule) {
                value = rule(rule);
            } else if (node instanceof Ast.BoundLookup lookup) {
                value = lookup(lookup);
            } else if (node instanceof Ast.BoundCase searched) {
                if (!schemaPlan) throw CompiledPlan.invalidPlan();
                value = evaluateBranch(selectCaseResult(searched), searched.resultType(), "Wrong CASE result type");
            } else if (node instanceof Ast.Group group) {
                return evaluate(group.expression());
            } else if (node instanceof Ast.Unary unary) {
                var operator = unary.operator();
                TypedValue operand = evaluate(unary.operand());
                if (operator.kind() == Lexer.Kind.NOT) {
                    value = logicalResult(operator, !booleanOperand(operand, operator));
                } else {
                    var number = decimal(operand, operator);
                    value = new TypedValue.Decimal(arithmetic == null ? number.negate()
                            : arithmetic.unary(operator, number));
                }
            } else if (node instanceof Ast.Binary binary) {
                var operator = binary.operator();
                var kind = operator.kind();
                TypedValue leftValue = evaluate(binary.left());
                if (kind == Lexer.Kind.AND || kind == Lexer.Kind.OR) {
                    boolean left = booleanOperand(leftValue, operator);
                    boolean shortCircuits = kind == Lexer.Kind.OR ? left : !left;
                    boolean result = shortCircuits ? left : booleanOperand(evaluate(binary.right()), operator);
                    value = logicalResult(operator, result);
                } else {
                    value = evaluateEagerBinary(binary, leftValue, evaluate(binary.right()));
                }
            } else {
                throw new IllegalStateException("Unsupported AST node");
            }
            if (arithmetic != null && value instanceof TypedValue.Decimal decimal) {
                arithmetic.checkValue(node.span(), decimal.value());
            }
            if (node instanceof Ast.BoundCall call
                    && !FunctionRegistration.LEGACY_VERSION.equals(call.binding().version())) {
                trace.record(node.span(), value, call.binding());
            } else {
                trace.record(node.span(), value);
            }
            return value;
        }

        private TypedValue rule(Ast.BoundRule call) {
            var set = call.set();
            var values = new ArrayList<TypedValue>();
            for (var argument : call.inputs()) {
                var value = evaluate(argument);
                ScalarComparison.guard(value, argument.span());
                values.add(value);
            }
            for (var row : set.rows()) {
                ledger.operation(call.nameSpan()).enter(WorkLedger.Stage.GENERAL, 1);
                if (matchesRow(call, row, values)) {
                    if (setMatches != null) {
                        setMatches.add(new RuleSetMatch(call.span(), set.id(), set.revision(), set.contentHash(),
                                row.id(), set.selection(), values, row.result()));
                    }
                    return row.result();
                }
            }
            throw new ExpressionFailure(RULE_SET_NO_MATCH, call.span(), "No match in rule set: " + set.id());
        }

        private boolean matchesRow(Ast.BoundRule call, RuleSet.Row row, List<TypedValue> values) {
            for (int i = 0; i < values.size(); i++) {
                var condition = row.conditions().get(call.set().slots().get(i).name());
                if (condition instanceof RuleSet.Exact exact
                        && !ruleComparison(call, i, Lexer.Kind.EQ, values.get(i), exact.key())) return false;
                if (condition instanceof RuleSet.DecimalRange range) {
                    if (range.lowerInclusive() != null && !ruleComparison(call, i, Lexer.Kind.GE,
                            values.get(i), new TypedValue.Decimal(range.lowerInclusive()))) return false;
                    if (range.upperExclusive() != null && !ruleComparison(call, i, Lexer.Kind.LT,
                            values.get(i), new TypedValue.Decimal(range.upperExclusive()))) return false;
                }
            }
            return true;
        }

        private boolean ruleComparison(Ast.BoundRule call, int index, Lexer.Kind kind, TypedValue input, TypedValue key) {
            return ScalarComparison.compare(kind, call.nameSpan(), input, call.inputs().get(index).span(),
                    key, call.idSpan(), ledger).value();
        }

        private TypedValue lookup(Ast.BoundLookup lookup) {
            var input = evaluate(lookup.input());
            var table = lookup.table();
            if (input.type() != table.inputType()) {
                throw new ExpressionFailure(TYPE_ERROR, lookup.input().span(), "Wrong rule table input type");
            }
            ScalarComparison.guard(input, lookup.input().span());
            for (var row : table.rangeRows()) {
                chargeRow(lookup);
                if (row.lowerInclusive() != null && !matches(lookup, Lexer.Kind.GE, input,
                        new TypedValue.Decimal(row.lowerInclusive()))) continue;
                if (row.upperExclusive() != null && !matches(lookup, Lexer.Kind.LT, input,
                        new TypedValue.Decimal(row.upperExclusive()))) continue;
                return matched(lookup, row.id(), input, row.result());
            }
            for (var row : table.exactRows()) {
                chargeRow(lookup);
                if (matches(lookup, Lexer.Kind.EQ, input, row.key())) {
                    return matched(lookup, row.id(), input, row.result());
                }
            }
            throw new ExpressionFailure(RULE_TABLE_NO_MATCH, lookup.span(), "No match in rule table: " + table.id());
        }

        private void chargeRow(Ast.BoundLookup lookup) {
            ledger.operation(lookup.nameSpan()).enter(WorkLedger.Stage.GENERAL, 1);
        }

        private boolean matches(Ast.BoundLookup lookup, Lexer.Kind kind, TypedValue input, TypedValue key) {
            return ScalarComparison.compare(kind, lookup.nameSpan(), input, lookup.input().span(),
                    key, lookup.idSpan(), ledger).value();
        }

        private TypedValue matched(Ast.BoundLookup lookup, String row, TypedValue input, TypedValue result) {
            var table = lookup.table();
            if (matches != null) {
                matches.add(new RuleMatch(lookup.span(), table.id(), table.revision(), table.contentHash(),
                        row, input, result));
            }
            return result;
        }

        private Ast selectCaseResult(Ast.BoundCase searched) {
            for (var arm : searched.arms()) {
                if (!(evaluate(arm.condition()) instanceof TypedValue.Bool condition)) {
                    throw new ExpressionFailure(TYPE_ERROR, arm.condition().span(), "CASE WHEN requires BOOLEAN");
                }
                ledger.operation(arm.whenSpan()).enter(WorkLedger.Stage.GENERAL, 1);
                if (condition.value()) return arm.result();
            }
            return searched.fallback();
        }

        private TypedValue evaluateBranch(Ast selected, TypedValue.Type type, String message) {
            var value = evaluate(selected);
            if (value == null || value.type() != type) {
                throw new ExpressionFailure(TYPE_ERROR, selected.span(), message);
            }
            return value;
        }

        private TypedValue logicalResult(Lexer.Token operator, boolean result) {
            ledger.operation(operator.span()).enter(WorkLedger.Stage.GENERAL, 1);
            return new TypedValue.Bool(result);
        }

        private TypedValue evaluateEagerBinary(Ast.Binary binary, TypedValue leftValue, TypedValue rightValue) {
            var operator = binary.operator();
            if (ScalarComparison.isOperator(operator.kind())) {
                return ScalarComparison.evaluate(binary, leftValue, rightValue, ledger);
            }
            BigDecimal left = decimal(leftValue, operator);
            BigDecimal right = decimal(rightValue, operator);
            return new TypedValue.Decimal(arithmetic != null ? arithmetic.binary(operator, left, right)
                    : switch (operator.kind()) {
                case PLUS -> left.add(right);
                case MINUS -> left.subtract(right);
                case STAR -> left.multiply(right);
                default -> throw new IllegalStateException("Invalid binary operator");
            });
        }

        private TypedValue invoke(Ast.BoundCall call) {
            var entry = call.target();
            var bound = call.binding();
            if (entry == null || bound == null || !entry.id().equals(bound.id())
                    || !entry.version().equals(bound.version()) || !call.span().equals(bound.span())
                    || call.arguments().size() != entry.inputs().size()) {
                throw new ExpressionFailure(EVALUATION_ERROR, call.span(), "Invalid function binding");
            }
            var arguments = new ArrayList<TypedValue>();
            for (int i = 0; i < call.arguments().size(); i++) {
                var argument = call.arguments().get(i);
                var value = evaluate(argument);
                if (value == null || value.type() != entry.inputs().get(i)) {
                    throw new ExpressionFailure(TYPE_ERROR, argument.span(), "Wrong function argument type");
                }
                arguments.add(value);
            }
            if (remainingCalls == 0) {
                throw new ExpressionFailure(WORK_BUDGET_EXCEEDED, call.span(), "Function call limit exceeded");
            }
            remainingCalls--;

            var operation = ledger.operation(call.span());
            operation.enter(WorkLedger.Stage.FUNCTION, entry.workUnits());
            var context = new CallContext(call, arithmetic, policy, operation);
            FunctionOutcome outcome;
            try {
                outcome = entry.invoke(List.copyOf(arguments), context);
            } catch (RuntimeException failure) {
                if (context.failure != null) throw context.failure;
                throw new ExpressionFailure(EVALUATION_ERROR, call.span(), "Internal function evaluation failure");
            } finally {
                context.active = false;
            }
            if (context.failure != null) throw context.failure;
            if (outcome instanceof FunctionOutcome.Failure failure) {
                int index = failure.argumentIndex().orElse(-1);
                if (index >= arguments.size()) {
                    throw new ExpressionFailure(EVALUATION_ERROR, call.span(), "Invalid function failure index");
                }
                var code = switch (failure.kind()) {
                    case INVALID_ARGUMENT -> INVALID_ARGUMENT;
                    case ARITHMETIC_ERROR -> ARITHMETIC_ERROR;
                };
                var span = index < 0 ? call.span() : call.arguments().get(index).span();
                throw new ExpressionFailure(code, span, "Function rejected the calculation");
            }
            if (!(outcome instanceof FunctionOutcome.Success success) || success.value().type() != entry.output()) {
                throw new ExpressionFailure(TYPE_ERROR, call.span(), "Invalid function result type");
            }
            return success.value();
        }
    }

    private static final class CallContext implements InvocationContext {
        private final Thread owner = Thread.currentThread();
        private final Ast.BoundCall call;
        private boolean active = true;
        private ExpressionFailure failure;

        private final GeneralArithmetic arithmetic;
        private final NumericPolicy policy;
        private final WorkLedger.Operation operation;

        CallContext(Ast.BoundCall call, GeneralArithmetic arithmetic, NumericPolicy policy,
                    WorkLedger.Operation operation) {
            this.call = call;
            this.arithmetic = arithmetic;
            this.policy = policy;
            this.operation = operation;
        }

        private void requireActive() {
            if (Thread.currentThread() != owner || !active) {
                throw new IllegalStateException("Inactive function context");
            }
        }

        @Override
        public Optional<NumericPolicy> numericPolicy() {
            requireActive();
            return Optional.ofNullable(policy);
        }

        @Override
        public TypedValue.Decimal add(TypedValue.Decimal left, TypedValue.Decimal right) {
            requireActive();
            if (failure != null) throw failure;
            if (left == null || right == null) {
                failure = new ExpressionFailure(TYPE_ERROR, call.span(), "Addition requires DECIMAL operands");
                throw failure;
            }
            try {
                var result = arithmetic == null ? left.value().add(right.value())
                        : arithmetic.functionAdd(call.span(), operation, left.value(), right.value());
                return new TypedValue.Decimal(result);
            } catch (ExpressionFailure exception) {
                failure = exception;
                throw failure;
            } catch (ArithmeticException exception) {
                failure = new ExpressionFailure(ARITHMETIC_ERROR, call.span(), "Function addition failed");
                throw failure;
            }
        }
    }

    private static boolean booleanOperand(TypedValue value, Lexer.Token operator) {
        if (value instanceof TypedValue.Bool bool) return bool.value();
        throw new ExpressionFailure(TYPE_ERROR, operator.span(), "Operator requires BOOLEAN operands");
    }

    private static BigDecimal decimal(TypedValue value, Lexer.Token operator) {
        if (value instanceof TypedValue.Decimal decimal) return decimal.value();
        throw new ExpressionFailure(TYPE_ERROR, operator.span(), "Operator requires DECIMAL operands");
    }
}
