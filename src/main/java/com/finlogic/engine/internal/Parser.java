package com.finlogic.engine.internal;

import com.finlogic.engine.api.SourceSpan;
import com.finlogic.engine.api.TypedValue;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static com.finlogic.engine.api.TypedResult.ErrorCode.RESOURCE_LIMIT_EXCEEDED;
import static com.finlogic.engine.api.TypedResult.ErrorCode.SYNTAX_ERROR;
import static com.finlogic.engine.api.TypedResult.ErrorCode.WORK_BUDGET_EXCEEDED;
import static com.finlogic.engine.internal.Lexer.Kind.*;

final class Parser {
    enum Mode {
        LEGACY, SCHEMA, EXACT_ONLY_V01, ARITHMETIC, ARITHMETIC_SCHEMA;

        boolean hasSchema() {
            return this == SCHEMA || this == ARITHMETIC_SCHEMA;
        }

        boolean allowsDivision() {
            return this == EXACT_ONLY_V01 || allowsGeneralArithmetic();
        }

        boolean allowsGeneralArithmetic() {
            return this == ARITHMETIC || this == ARITHMETIC_SCHEMA;
        }
    }

    private record Node(Ast ast, int depth) {}
    record Parsed(Ast root, StructureLimits.Summary structure) {}

    private final List<Lexer.Token> tokens;
    private final Mode mode;
    private final Consumer<Ast.Variable> variables;
    private final boolean ruleTablesEnabled;
    private final boolean ruleSetsEnabled;
    private int offset;
    private int callDepth;
    private int groupCallDepth;
    private int openParents;
    private int nodes;
    private int peakGroupCallDepth;
    private int peakFunctionDepth;

    Parser(List<Lexer.Token> tokens) { this(tokens, Mode.LEGACY); }

    Parser(List<Lexer.Token> tokens, Mode mode) {
        this(tokens, mode, null);
    }

    Parser(List<Lexer.Token> tokens, Mode mode, Consumer<Ast.Variable> variables) {
        this(tokens, mode, variables, false);
    }

    Parser(List<Lexer.Token> tokens, Mode mode, Consumer<Ast.Variable> variables, boolean ruleTablesEnabled) {
        this(tokens, mode, variables, ruleTablesEnabled, false);
    }

    Parser(List<Lexer.Token> tokens, Mode mode, Consumer<Ast.Variable> variables,
           boolean ruleTablesEnabled, boolean ruleSetsEnabled) {
        this.ruleSetsEnabled = ruleSetsEnabled && mode.hasSchema();
        this.ruleTablesEnabled = ruleTablesEnabled && mode.hasSchema();
        this.tokens = tokens;
        this.mode = mode;
        this.variables = variables;
    }

    Ast parse() {
        return parseTree().ast();
    }

    Parsed parseSchema() {
        if (!mode.hasSchema()) throw new IllegalStateException("Schema parser mode required");
        Node expression = parseTree();
        return new Parsed(expression.ast(),
                new StructureLimits.Summary(nodes, expression.depth(), peakGroupCallDepth, peakFunctionDepth));
    }

    private Node parseTree() {
        Node expression = mode.hasSchema() ? or() : comparison();
        expect(END);
        return expression;
    }

    private Node or() {
        Node left = and();
        while (peek().kind() == OR) {
            Lexer.Token operator = tokens.get(offset++);
            left = binary(left, operator, and());
        }
        return left;
    }

    private Node and() {
        Node left = comparison();
        while (peek().kind() == AND) {
            Lexer.Token operator = tokens.get(offset++);
            left = binary(left, operator, comparison());
        }
        return left;
    }

    private Node comparison() {
        Node left = sum();
        if (!mode.hasSchema() || !ScalarComparison.isOperator(peek().kind())) return left;
        Lexer.Token operator = tokens.get(offset++);
        Node right = sum();
        if (ScalarComparison.isOperator(peek().kind())) {
            throw new ExpressionFailure(SYNTAX_ERROR, peek().span(), "Chained comparison");
        }
        return binary(left, operator, right);
    }

    private Node sum() {
        Node left = product();
        while (peek().kind() == PLUS || peek().kind() == MINUS) {
            Lexer.Token operator = tokens.get(offset++);
            left = binary(left, operator, product());
        }
        return left;
    }

    private Node product() {
        Node left = unary();
        while (peek().kind() == STAR || (mode.allowsDivision() && peek().kind() == SLASH)) {
            Lexer.Token operator = tokens.get(offset++);
            left = binary(left, operator, unary());
        }
        return left;
    }

    private Node unary() {
        if (!mode.hasSchema()) {
            if (!isPrefix(peek().kind())) return primary();
            Lexer.Token operator = tokens.get(offset++);
            enterParent(true);
            return finishUnary(operator, unary());
        }

        int firstPrefix = offset;
        while (isPrefix(peek().kind())) {
            offset++;
            enterParent(true);
        }
        int lastPrefix = offset - 1;
        Node child = primary();
        for (int i = lastPrefix; i >= firstPrefix; i--) {
            child = finishUnary(tokens.get(i), child);
        }
        return child;
    }

    private boolean isPrefix(Lexer.Kind kind) {
        return kind == MINUS || (mode.allowsGeneralArithmetic() && kind == PLUS)
                || (mode.hasSchema() && kind == NOT);
    }

    private Node finishUnary(Lexer.Token operator, Node child) {
        int depth = finishParent(child.depth());
        return new Node(new Ast.Unary(operator, child.ast(), cover(operator.span(), child.ast().span())), depth);
    }

    private Node primary() {
        Lexer.Token token = tokens.get(offset++);
        return switch (token.kind()) {
            case DECIMAL, TRUE, FALSE, STRING -> literal(token);
            case IDENTIFIER -> {
                if (mode.hasSchema() && token.text().equals("CASE") && keyword("WHEN")) {
                    yield searchedCase(token);
                }
                if (ruleSetsEnabled && token.text().equals("RULE") && peek().kind() == LEFT) {
                    yield rule(token);
                }
                if (ruleTablesEnabled && token.text().equals("LOOKUP") && peek().kind() == LEFT) {
                    yield lookup(token);
                }
                if (!mode.hasSchema() || peek().kind() == LEFT) yield call(token);
                reserveNodes(1);
                var variable = new Ast.Variable(token.text(), token.span());
                if (variables != null) variables.accept(variable);
                yield new Node(variable, 1);
            }
            case LEFT -> group(token);
            default -> throw new ExpressionFailure(SYNTAX_ERROR, token.span(), "Expected an expression");
        };
    }

    private Node lookup(Lexer.Token name) {
        expect(LEFT);
        enterGroupOrCall();
        checkNodes(3);
        enterParent(true);
        reserveNodes(1);
        var input = or();
        expect(COMMA);
        var id = expect(STRING);
        var end = expect(RIGHT);
        int depth = finishParent(input.depth());
        groupCallDepth--;
        return new Node(new Ast.Lookup(input.ast(), id, name.span(), cover(name.span(), end.span())), depth);
    }

    private Node rule(Lexer.Token name) {
        expect(LEFT);
        enterGroupOrCall();
        checkNodes(3);
        enterParent(true);
        reserveNodes(1);
        var id = expect(STRING);
        var inputs = new ArrayList<Ast>();
        int depth = 0;
        do {
            expect(COMMA);
            var input = or();
            inputs.add(input.ast());
            depth = Math.max(depth, input.depth());
        } while (peek().kind() == COMMA);
        var end = expect(RIGHT);
        depth = finishParent(depth);
        groupCallDepth--;
        return new Node(new Ast.Rule(List.copyOf(inputs), id, name.span(), cover(name.span(), end.span())), depth);
    }

    private Node searchedCase(Lexer.Token start) {
        enterGroupOrCall();
        checkNodes(5);
        enterParent(true);
        var arms = new ArrayList<Ast.CaseArm>();
        int childDepth = 0;
        do {
            var when = expectKeyword("WHEN");
            // One clause record, two child expressions, and the still-required fallback.
            checkNodes(4);
            reserveNodes(1);
            var condition = or();
            expectKeyword("THEN");
            checkNodes(2);
            var result = or();
            childDepth = Math.max(childDepth, Math.max(condition.depth(), result.depth()));
            arms.add(new Ast.CaseArm(when.span(), condition.ast(), result.ast()));
        } while (keyword("WHEN"));
        expectKeyword("ELSE");
        checkNodes(1);
        var fallback = or();
        var end = expectKeyword("END");
        int depth = finishParent(Math.max(childDepth, fallback.depth()));
        groupCallDepth--;
        return new Node(new Ast.Case(arms, fallback.ast(), cover(start.span(), end.span())), depth);
    }

    private boolean keyword(String text) {
        return peek().kind() == IDENTIFIER && peek().text().equals(text);
    }

    private Lexer.Token expectKeyword(String text) {
        if (!keyword(text)) throw new ExpressionFailure(SYNTAX_ERROR, peek().span(), "Expected " + text);
        return tokens.get(offset++);
    }

    private Node literal(Lexer.Token token) {
        reserveNodes(1);
        if (mode == Mode.EXACT_ONLY_V01 && token.kind() == DECIMAL) {
            return new Node(new Ast.DecimalToken(token), 1);
        }
        TypedValue value = switch (token.kind()) {
            case DECIMAL -> new TypedValue.Decimal(new BigDecimal(token.text()));
            case TRUE, FALSE -> new TypedValue.Bool(token.kind() == TRUE);
            case STRING -> new TypedValue.Text(token.text());
            default -> throw new IllegalStateException("Expected a literal token");
        };
        return new Node(new Ast.Literal(value, token.span()), 1);
    }

    private Node group(Lexer.Token open) {
        enterGroupOrCall();
        enterParent(true);
        Node child = mode.hasSchema() ? or() : comparison();
        Lexer.Token close = expect(RIGHT);
        int depth = finishParent(child.depth());
        if (mode.hasSchema()) groupCallDepth--;
        return new Node(new Ast.Group(child.ast(), cover(open.span(), close.span())), depth);
    }

    private Node call(Lexer.Token name) {
        if (mode.hasSchema()) expect(LEFT);
        if (callDepth == StructureLimits.FUNCTION_DEPTH) {
            throw new ExpressionFailure(WORK_BUDGET_EXCEEDED,
                    name.span(), "Function nesting limit exceeded");
        }
        callDepth++;
        if (mode.hasSchema()) peakFunctionDepth = Math.max(peakFunctionDepth, callDepth);
        try {
            if (!mode.hasSchema()) expect(LEFT);
            enterGroupOrCall();
            enterParent(peek().kind() != RIGHT);
            var arguments = new ArrayList<Ast>();
            int childDepth = 0;
            if (peek().kind() != RIGHT) {
                while (true) {
                    // Each comma introduces another required child.
                    checkNodes(1);
                    Node argument = mode.hasSchema() ? or() : comparison();
                    arguments.add(argument.ast());
                    childDepth = Math.max(childDepth, argument.depth());
                    if (peek().kind() != COMMA) break;
                    expect(COMMA);
                }
            }
            Lexer.Token close = expect(RIGHT);
            int depth = finishParent(childDepth);
            if (mode.hasSchema()) groupCallDepth--;
            return new Node(new Ast.Call(name.text(), List.copyOf(arguments), cover(name.span(), close.span())), depth);
        } finally {
            callDepth--;
        }
    }

    private Lexer.Token peek() { return tokens.get(offset); }

    private Lexer.Token expect(Lexer.Kind kind) {
        Lexer.Token token = peek();
        if (token.kind() != kind) {
            throw new ExpressionFailure(SYNTAX_ERROR, token.span(), "Expected " + kind);
        }
        offset++;
        return token;
    }

    private Node binary(Node left, Lexer.Token operator, Node right) {
        reserveNodes(1);
        int depth = 1 + Math.max(left.depth(), right.depth());
        checkDepth(depth);
        return new Node(new Ast.Binary(left.ast(), operator, right.ast(),
                cover(left.ast().span(), right.ast().span())), depth);
    }

    private void enterGroupOrCall() {
        if (!mode.hasSchema()) return;
        if (groupCallDepth == StructureLimits.GROUP_CALL_DEPTH) {
            throw new ExpressionFailure(RESOURCE_LIMIT_EXCEEDED, null, "Group and call nesting limit exceeded");
        }
        peakGroupCallDepth = Math.max(peakGroupCallDepth, ++groupCallDepth);
    }

    private void enterParent(boolean needsChild) {
        int minimum = needsChild ? 2 : 1;
        checkNodes(minimum);
        checkDepth(openParents + minimum);
        nodes++;
        openParents++;
    }

    private int finishParent(int childDepth) {
        int depth = childDepth + 1;
        checkDepth(depth);
        openParents--;
        return depth;
    }

    private void reserveNodes(int count) {
        checkNodes(count);
        nodes += count;
    }

    private void checkNodes(int count) {
        if (mode != Mode.LEGACY && nodes + count > StructureLimits.AST_NODES) {
            throw new ExpressionFailure(RESOURCE_LIMIT_EXCEEDED, null, "AST node limit exceeded");
        }
    }

    private void checkDepth(int depth) {
        if (mode != Mode.LEGACY && depth > StructureLimits.AST_DEPTH) {
            throw new ExpressionFailure(RESOURCE_LIMIT_EXCEEDED, null, "AST depth limit exceeded");
        }
    }

    private static SourceSpan cover(SourceSpan first, SourceSpan last) {
        return new SourceSpan(first.start(), last.end());
    }
}
