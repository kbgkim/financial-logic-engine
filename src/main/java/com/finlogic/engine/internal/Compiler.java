package com.finlogic.engine.internal;

import com.finlogic.engine.api.RuleTable;
import com.finlogic.engine.api.RuleSet;
import com.finlogic.engine.api.TypedValue.Type;
import com.finlogic.engine.api.SourceSpan;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static com.finlogic.engine.api.TypedResult.ErrorCode.*;
import static com.finlogic.engine.api.TypedValue.Type.DECIMAL;

final class Compiler {
    private record Expression(Ast node, Type type) {}
    private record SchemaBinding(InputValidation.Schema schema, List<CompiledPlan.Reference> references) {}

    private final FunctionRegistry functions;

    private final Map<String, RuleTable> tables;
    private final Map<String, RuleSet> sets;

    Compiler(FunctionRegistry functions) { this(functions, Map.of(), Map.of()); }

    Compiler(FunctionRegistry functions, Map<String, RuleTable> tables, Map<String, RuleSet> sets) {
        this.functions = functions;
        this.tables = tables;
        this.sets = sets;
    }

    CompiledPlan compile(Ast root) {
        return new CompiledPlan(bind(root, false, null).node());
    }

    CompiledPlan compileExactOnlyV01(Ast root, List<Lexer.Token> tokens, V01Issuance issuance, Object owner) {
        return compileExactOnlyV01(root, tokens, issuance, owner, UnaryOperator.identity());
    }

    CompiledPlan compileExactOnlyV01(Ast root, List<Lexer.Token> tokens, V01Issuance issuance, Object owner,
                                     UnaryOperator<V01Issuance.EvidencePair> evidenceBoundary) {
        var leftToken = requireV01Token(tokens.get(0), Lexer.Kind.DECIMAL, V01Issuance.LEFT_SPELLING);
        var slash = requireV01Token(tokens.get(1), Lexer.Kind.SLASH, "/");
        var rightToken = requireV01Token(tokens.get(2), Lexer.Kind.DECIMAL, V01Issuance.RIGHT_SPELLING);
        requireV01Token(tokens.get(3), Lexer.Kind.END, "");
        if (!(root instanceof Ast.Binary division) || division.operator() != slash
                || !(division.left() instanceof Ast.DecimalToken left) || left.token() != leftToken
                || !(division.right() instanceof Ast.DecimalToken right) || right.token() != rightToken) {
            throw new ExpressionFailure(INVALID_ARGUMENT, null, "Expected a division of two direct DECIMAL literals");
        }
        var evidence = issuance.issueEvidence(leftToken, slash, rightToken);
        var literals = issuance.materialize(evidence);
        var expression = new Ast.Binary(literals.left(), slash, literals.right(), division.span());
        var bound = bind(expression, true, null).node();
        var finalEvidence = evidenceBoundary.apply(evidence);
        var provenance = issuance.verify(bound,
                finalEvidence == null ? null : finalEvidence.left(),
                finalEvidence == null ? null : finalEvidence.right());
        return CompiledPlan.bindExactOnlyV01(issuance, owner, provenance, issuance.snapshot());
    }

    private static Lexer.Token requireV01Token(Lexer.Token token, Lexer.Kind kind, String text) {
        if (token.kind() != kind || !token.text().equals(text)) {
            throw new ExpressionFailure(INVALID_ARGUMENT, token.span(), "Expected EXACT_ONLY V01 token " + kind);
        }
        return token;
    }

    CompiledPlan compile(Parser.Parsed parsed, InputValidation.Schema schema) {
        parsed.structure().checkLimits();
        var binding = new SchemaBinding(schema, new ArrayList<>());
        var root = bind(parsed.root(), true, binding).node();
        return new CompiledPlan(root, new CompiledPlan.SchemaMetadata(schema, binding.references(), parsed.structure()));
    }

    // Arithmetic outside function arguments retains its existing runtime error and trace behavior.
    private Expression bind(Ast node, boolean checkArithmetic, SchemaBinding binding) {
        if (node instanceof Ast.Literal literal) {
            return new Expression(node, literal.value().type());
        }
        if (node instanceof Ast.Variable variable && binding != null) {
            Type type = binding.schema().types().get(variable.name());
            if (type == null) {
                throw new ExpressionFailure(MISSING_INPUT, variable.span(), "Variable is not declared");
            }
            binding.references().add(new CompiledPlan.Reference(variable.name(), type, variable.span()));
            return new Expression(new Ast.BoundVariable(variable.name(), type, variable.span()), type);
        }
        if (node instanceof Ast.Group group) {
            var child = bind(group.expression(), checkArithmetic, binding);
            return new Expression(new Ast.Group(child.node(), group.span()), child.type());
        }
        if (node instanceof Ast.Unary unary) {
            var operand = bind(unary.operand(), checkArithmetic, binding);
            if (unary.operator().kind() == Lexer.Kind.NOT) {
                requireBoolean(operand, unary.operator());
                return new Expression(new Ast.Unary(unary.operator(), operand.node(), unary.span()), Type.BOOLEAN);
            }
            if (checkArithmetic) requireDecimal(operand, unary.operator());
            return new Expression(new Ast.Unary(unary.operator(), operand.node(), unary.span()), DECIMAL);
        }
        if (node instanceof Ast.Binary binary) {
            var left = bind(binary.left(), checkArithmetic, binding);
            var right = bind(binary.right(), checkArithmetic, binding);
            var kind = binary.operator().kind();
            if (kind == Lexer.Kind.AND || kind == Lexer.Kind.OR) {
                requireBoolean(left, binary.operator());
                requireBoolean(right, binary.operator());
                return new Expression(new Ast.Binary(left.node(), binary.operator(), right.node(), binary.span()),
                        Type.BOOLEAN);
            }
            if (ScalarComparison.isOperator(kind)) {
                ScalarComparison.requireTypes(binary.operator(), left.type(), right.type());
                return new Expression(new Ast.Binary(left.node(), binary.operator(), right.node(), binary.span()),
                        Type.BOOLEAN);
            }
            if (checkArithmetic) {
                requireDecimal(left, binary.operator());
                requireDecimal(right, binary.operator());
            }
            return new Expression(new Ast.Binary(left.node(), binary.operator(), right.node(), binary.span()), DECIMAL);
        }
        if (node instanceof Ast.Rule rule && binding != null) {
            var set = sets.get(rule.id().text());
            if (set == null) throw new ExpressionFailure(UNKNOWN_RULE_SET, rule.id().span(), "Unknown rule set");
            if (rule.inputs().size() != set.slots().size()) {
                throw new ExpressionFailure(TYPE_ERROR, rule.span(), "Wrong rule input count");
            }
            var args = new ArrayList<Ast>();
            for (int i = 0; i < rule.inputs().size(); i++) {
                var source = rule.inputs().get(i);
                var arg = bind(source, checkArithmetic, binding);
                if (arg.type() != set.slots().get(i).type()) {
                    throw new ExpressionFailure(TYPE_ERROR, source.span(), "Wrong rule input type");
                }
                args.add(arg.node());
            }
            return new Expression(new Ast.BoundRule(args, set, rule.id().span(), rule.nameSpan(),
                    rule.span()), set.resultType());
        }
        if (node instanceof Ast.Lookup lookup && binding != null) {
            var input = bind(lookup.input(), checkArithmetic, binding);
            var id = lookup.tableId();
            if (!RuleTable.validId(id.text())) {
                throw new ExpressionFailure(INVALID_ARGUMENT, id.span(), "Invalid rule table ID");
            }
            var table = tables.get(id.text());
            if (table == null) {
                throw new ExpressionFailure(RULE_TABLE_NOT_FOUND, id.span(), "Unknown rule table: " + id.text());
            }
            if (input.type() != table.inputType()) {
                throw new ExpressionFailure(TYPE_ERROR, input.node().span(), "Wrong rule table input type");
            }
            return new Expression(new Ast.BoundLookup(input.node(), table, id.span(), lookup.nameSpan(),
                    lookup.span()), table.resultType());
        }
        if (node instanceof Ast.Case searched && binding != null) return bindCase(searched, binding);
        if (node instanceof Ast.Call call) return bindCall(call, binding);
        throw new IllegalStateException("Expected parsed expression");
    }

    private Expression bindCase(Ast.Case searched, SchemaBinding binding) {
        var arms = new ArrayList<Ast.CaseArm>(searched.arms().size());
        Type resultType = null;
        for (var arm : searched.arms()) {
            var condition = bind(arm.condition(), true, binding);
            requireCondition(condition, "CASE WHEN requires BOOLEAN");
            var result = bind(arm.result(), true, binding);
            if (resultType == null) resultType = result.type();
            requireBranchType(result, resultType, "CASE results require matching types");
            arms.add(new Ast.CaseArm(arm.whenSpan(), condition.node(), result.node()));
        }
        var fallback = bind(searched.fallback(), true, binding);
        requireBranchType(fallback, resultType, "CASE results require matching types");
        return new Expression(new Ast.BoundCase(arms, fallback.node(), resultType, searched.span()), resultType);
    }

    private Expression bindCall(Ast.Call call, SchemaBinding binding) {
        var target = functions.resolve(call.id());
        if (target == null && binding != null && call.id().equals("IF")) {
            if (call.arguments().size() != 3) {
                throw new ExpressionFailure(INVALID_ARGUMENT, call.span(), "Wrong IF argument count");
            }
            var condition = bind(call.arguments().get(0), true, binding);
            requireCondition(condition, "IF condition requires BOOLEAN");
            var whenTrue = bind(call.arguments().get(1), true, binding);
            var whenFalse = bind(call.arguments().get(2), true, binding);
            requireBranchType(whenFalse, whenTrue.type(), "IF branches require matching types");
            var nameSpan = new SourceSpan(call.span().start(), call.span().start() + 2);
            return new Expression(new Ast.BoundIf(condition.node(), whenTrue.node(), whenFalse.node(),
                    whenTrue.type(), call.span(), nameSpan), whenTrue.type());
        }
        if (target == null) throw new ExpressionFailure(FUNCTION_NOT_FOUND, call.span(), "Function not registered");
        if (call.arguments().size() != target.inputs().size()) {
            throw new ExpressionFailure(INVALID_ARGUMENT, call.span(), "Wrong function argument count");
        }
        var arguments = new ArrayList<Ast>();
        for (int i = 0; i < call.arguments().size(); i++) {
            var argument = bind(call.arguments().get(i), true, binding);
            if (argument.type() != target.inputs().get(i)) {
                throw new ExpressionFailure(TYPE_ERROR, argument.node().span(), "Wrong function argument type");
            }
            arguments.add(argument.node());
        }
        return new Expression(new Ast.BoundCall(target, arguments, call.span()), target.output());
    }

    private static void requireCondition(Expression condition, String message) {
        if (condition.type() != Type.BOOLEAN) throw new ExpressionFailure(TYPE_ERROR, condition.node().span(), message);
    }

    private static void requireBranchType(Expression branch, Type type, String message) {
        if (branch.type() != type) throw new ExpressionFailure(TYPE_ERROR, branch.node().span(), message);
    }

    private static void requireBoolean(Expression operand, Lexer.Token operator) {
        if (operand.type() != Type.BOOLEAN) {
            throw new ExpressionFailure(TYPE_ERROR, operator.span(), "Operator requires BOOLEAN operands");
        }
    }

    private static void requireDecimal(Expression operand, Lexer.Token operator) {
        if (operand.type() != DECIMAL) {
            throw new ExpressionFailure(TYPE_ERROR, operator.span(), "Operator requires DECIMAL operands");
        }
    }
}
