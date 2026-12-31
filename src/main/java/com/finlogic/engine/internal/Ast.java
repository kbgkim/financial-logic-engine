package com.finlogic.engine.internal;

import com.finlogic.engine.api.RuleTable;
import com.finlogic.engine.api.RuleSet;
import com.finlogic.engine.api.Plan.FunctionBinding;
import com.finlogic.engine.api.SourceSpan;
import com.finlogic.engine.api.TypedValue;

import java.util.List;

sealed interface Ast {
    SourceSpan span();

    record Literal(TypedValue value, SourceSpan span) implements Ast {}
    record DecimalToken(Lexer.Token token) implements Ast {
        @Override
        public SourceSpan span() { return token.span(); }
    }
    record Variable(String name, SourceSpan span) implements Ast {}
    record BoundVariable(String name, TypedValue.Type type, SourceSpan span) implements Ast {}
    record Unary(Lexer.Token operator, Ast operand, SourceSpan span) implements Ast {}
    record Binary(Ast left, Lexer.Token operator, Ast right, SourceSpan span) implements Ast {}
    record Call(String id, List<Ast> arguments, SourceSpan span) implements Ast {}
    record BoundIf(Ast condition, Ast whenTrue, Ast whenFalse, TypedValue.Type resultType,
                   SourceSpan span, SourceSpan nameSpan) implements Ast {}
    record Lookup(Ast input, Lexer.Token tableId, SourceSpan nameSpan, SourceSpan span) implements Ast {}
    record BoundLookup(Ast input, RuleTable table, SourceSpan idSpan, SourceSpan nameSpan,
                       SourceSpan span) implements Ast {}
    record Rule(List<Ast> inputs, Lexer.Token id, SourceSpan nameSpan, SourceSpan span) implements Ast {}
    record BoundRule(List<Ast> inputs, RuleSet set, SourceSpan idSpan, SourceSpan nameSpan,
                     SourceSpan span) implements Ast {
        public BoundRule { inputs = List.copyOf(inputs); }
    }
    record CaseArm(SourceSpan whenSpan, Ast condition, Ast result) {}
    record Case(List<CaseArm> arms, Ast fallback, SourceSpan span) implements Ast {
        public Case { arms = List.copyOf(arms); }
    }
    record BoundCase(List<CaseArm> arms, Ast fallback, TypedValue.Type resultType, SourceSpan span) implements Ast {
        public BoundCase { arms = List.copyOf(arms); }
    }
    record BoundCall(FunctionRegistry.Entry target, List<Ast> arguments, SourceSpan span,
                     FunctionBinding binding) implements Ast {
        BoundCall(FunctionRegistry.Entry target, List<Ast> arguments, SourceSpan span) {
            this(target, arguments, span,
                    new FunctionBinding(target.id(), target.version(), span));
        }

        public BoundCall { arguments = List.copyOf(arguments); }
    }
    record Group(Ast expression, SourceSpan span) implements Ast {}
}
