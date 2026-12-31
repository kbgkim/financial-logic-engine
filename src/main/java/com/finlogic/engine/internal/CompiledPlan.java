package com.finlogic.engine.internal;

import com.finlogic.engine.api.RuleTable;
import com.finlogic.engine.api.RuleSet;
import com.finlogic.engine.api.Plan.FunctionBinding;
import com.finlogic.engine.api.SourceSpan;
import com.finlogic.engine.api.TypedValue.Type;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.finlogic.engine.api.TypedResult.ErrorCode.EVALUATION_ERROR;
import static com.finlogic.engine.api.TypedResult.ErrorCode.RESOURCE_LIMIT_EXCEEDED;

/** Internal execution tree containing resolved targets and optional Schema metadata. */
final class CompiledPlan {
    private final Ast root;
    private final SchemaMetadata schemaMetadata;
    private final V01Issuance.Binding v01Binding;

    CompiledPlan(Ast root) { this(root, null); }

    CompiledPlan(Ast root, SchemaMetadata schemaMetadata) { this(root, schemaMetadata, null); }

    private CompiledPlan(Ast root, SchemaMetadata schemaMetadata, V01Issuance.Binding v01Binding) {
        this.root = root;
        this.schemaMetadata = schemaMetadata;
        this.v01Binding = v01Binding;
    }

    static CompiledPlan bindExactOnlyV01(V01Issuance issuance, Object owner, V01Issuance.Provenance provenance,
                                         V01PolicySnapshot snapshot) {
        var binding = issuance.claim(owner, provenance, snapshot);
        return new CompiledPlan(binding.provenance().division(), null, binding);
    }

    Ast root() { return root; }

    List<FunctionBinding> functionBindings() {
        var bindings = new ArrayList<FunctionBinding>();
        var pending = new ArrayDeque<Ast>();
        pending.push(root);
        while (!pending.isEmpty()) {
            var node = pending.pop();
            if (node instanceof Ast.BoundCall call) {
                bindings.add(call.binding());
                var arguments = call.arguments();
                for (int i = arguments.size() - 1; i >= 0; i--) pending.push(arguments.get(i));
            } else if (node instanceof Ast.BoundIf conditional) {
                pending.push(conditional.whenFalse());
                pending.push(conditional.whenTrue());
                pending.push(conditional.condition());
            } else if (node instanceof Ast.BoundRule rule) {
                for (int i = rule.inputs().size() - 1; i >= 0; i--) pending.push(rule.inputs().get(i));
            } else if (node instanceof Ast.BoundLookup lookup) {
                pending.push(lookup.input());
            } else if (node instanceof Ast.BoundCase searched) {
                pending.push(searched.fallback());
                for (int i = searched.arms().size() - 1; i >= 0; i--) {
                    var arm = searched.arms().get(i);
                    pending.push(arm.result());
                    pending.push(arm.condition());
                }
            } else if (node instanceof Ast.Binary binary) {
                pending.push(binary.right());
                pending.push(binary.left());
            } else if (node instanceof Ast.Unary unary) {
                pending.push(unary.operand());
            } else if (node instanceof Ast.Group group) {
                pending.push(group.expression());
            }
        }
        return List.copyOf(bindings);
    }
    SchemaMetadata schemaMetadata() { return schemaMetadata; }
    V01Issuance.Binding v01Binding() { return v01Binding; }

    record Reference(String name, Type type, SourceSpan span) {}

    private static final Comparator<Reference> REFERENCE_ORDER = Comparator
            .comparingInt((Reference ref) -> ref.span().start())
            .thenComparingInt(ref -> ref.span().end())
            .thenComparing(Reference::name);

    private record Visit(Ast node, int depth, int groupCallDepth, int functionDepth) {}

    void checkIntegrity(boolean schemaPlan) {
        checkIntegrity(schemaPlan, false);
    }

    void checkIntegrity(boolean schemaPlan, boolean generalArithmetic) {
        checkIntegrity(schemaPlan, generalArithmetic, Map.of(), Map.of());
    }

    void checkIntegrity(boolean schemaPlan, boolean generalArithmetic, Map<String, RuleTable> tables, Map<String, RuleSet> sets) {
        if (v01Binding != null) throw invalidPlan();
        if (!schemaPlan) {
            if (root == null || root instanceof Ast.BoundIf || root instanceof Ast.BoundCase || root instanceof Ast.BoundLookup || root instanceof Ast.BoundRule || schemaMetadata != null) throw invalidPlan();
            return;
        }
        if (schemaMetadata == null || schemaMetadata.structure() == null) throw invalidPlan();
        var declared = schemaMetadata.structure();
        declared.checkLimits();

        int nodes = 0;
        int depth = 0;
        int groupCallDepth = 0;
        int functionDepth = 0;
        var pending = new ArrayDeque<Visit>();
        pending.push(new Visit(root, 1, 0, 0));
        var references = new ArrayList<Reference>();
        var conditionals = new ArrayList<Ast.BoundIf>();
        var cases = new ArrayList<Ast.BoundCase>();
        boolean invalid = false;
        while (!pending.isEmpty()) {
            var visit = pending.pop();
            var node = visit.node();
            boolean call = node instanceof Ast.BoundCall || node instanceof Ast.Call || node instanceof Ast.BoundIf;
            int groups = visit.groupCallDepth() + (call || node instanceof Ast.Group || node instanceof Ast.BoundCase || node instanceof Ast.BoundLookup || node instanceof Ast.BoundRule ? 1 : 0);
            int functions = visit.functionDepth() + (call ? 1 : 0);
            nodes++;
            depth = Math.max(depth, visit.depth());
            groupCallDepth = Math.max(groupCallDepth, groups);
            functionDepth = Math.max(functionDepth, functions);
            if (depth > StructureLimits.AST_DEPTH || groups > StructureLimits.GROUP_CALL_DEPTH
                    || functions > StructureLimits.FUNCTION_DEPTH) {
                throw structureLimit();
            }

            if (node == null) {
                invalid = true;
                continue;
            }
            var span = node.span();
            invalid |= span == null || span.start() >= span.end() || span.end() > StructureLimits.SOURCE_LENGTH;
            if (node instanceof Ast.BoundVariable variable) {
                if (variable.name() == null || variable.type() == null || span == null) {
                    invalid = true;
                } else {
                    invalid |= span.end() - span.start() != variable.name().length();
                    references.add(new Reference(variable.name(), variable.type(), span));
                }
            } else if (node instanceof Ast.Literal literal) {
                invalid |= literal.value() == null;
            } else if (node instanceof Ast.Group group) {
                pending.push(new Visit(group.expression(), visit.depth() + 1, groups, functions));
            } else if (node instanceof Ast.Unary unary) {
                invalid |= unary.operator() == null || (unary.operator().kind() != Lexer.Kind.MINUS
                        && unary.operator().kind() != Lexer.Kind.NOT
                        && !(generalArithmetic && unary.operator().kind() == Lexer.Kind.PLUS));
                pending.push(new Visit(unary.operand(), visit.depth() + 1, groups, functions));
            } else if (node instanceof Ast.Binary binary) {
                invalid |= binary.operator() == null || (binary.operator().kind() != Lexer.Kind.PLUS
                        && binary.operator().kind() != Lexer.Kind.MINUS && binary.operator().kind() != Lexer.Kind.STAR
                        && binary.operator().kind() != Lexer.Kind.AND && binary.operator().kind() != Lexer.Kind.OR
                        && !(generalArithmetic && binary.operator().kind() == Lexer.Kind.SLASH)
                        && !ScalarComparison.isOperator(binary.operator().kind()));
                pending.push(new Visit(binary.right(), visit.depth() + 1, groups, functions));
                pending.push(new Visit(binary.left(), visit.depth() + 1, groups, functions));
            } else if (node instanceof Ast.BoundIf conditional) {
                conditionals.add(conditional);
                invalid |= !validConditionalSpans(conditional);
                pending.push(new Visit(conditional.whenFalse(), visit.depth() + 1, groups, functions));
                pending.push(new Visit(conditional.whenTrue(), visit.depth() + 1, groups, functions));
                pending.push(new Visit(conditional.condition(), visit.depth() + 1, groups, functions));
            } else if (node instanceof Ast.BoundRule rule) {
                nodes++;
                var set = rule.set();
                if (!schemaPlan || set == null || sets.get(set.id()) != set
                        || rule.inputs().size() != set.slots().size()
                        || !validRuleSpans(rule)) throw invalidPlan();
                for (int i = 0; i < rule.inputs().size(); i++) {
                    var input = rule.inputs().get(i);
                    if (expressionType(input) != set.slots().get(i).type()) throw invalidPlan();
                    pending.push(new Visit(input, visit.depth() + 1, groups, functions));
                }
            } else if (node instanceof Ast.BoundLookup lookup) {
                nodes++;
                if (!validLookup(lookup, tables)) throw invalidPlan();
                pending.push(new Visit(lookup.input(), visit.depth() + 1, groups, functions));
            } else if (node instanceof Ast.BoundCase searched) {
                int arms = searched.arms().size();
                int available = StructureLimits.AST_NODES - nodes - pending.size();
                if (1 + 3L * arms > available) throw structureLimit();
                nodes += arms;
                if (!validCaseSpans(searched)) throw invalidPlan();
                cases.add(searched);
                pending.push(new Visit(searched.fallback(), visit.depth() + 1, groups, functions));
                for (int i = arms - 1; i >= 0; i--) {
                    var arm = searched.arms().get(i);
                    pending.push(new Visit(arm.result(), visit.depth() + 1, groups, functions));
                    pending.push(new Visit(arm.condition(), visit.depth() + 1, groups, functions));
                }
            } else if (call) {
                List<Ast> children;
                if (node instanceof Ast.BoundCall bound) {
                    children = bound.arguments();
                    invalid |= bound.target() == null || bound.target().inputs().size() != children.size();
                } else {
                    children = ((Ast.Call) node).arguments();
                    invalid = true;
                }
                if (children != null) {
                    if (children.size() > StructureLimits.AST_NODES - nodes - pending.size()) {
                        throw structureLimit();
                    }
                    for (var child : children) {
                        pending.push(new Visit(child, visit.depth() + 1, groups, functions));
                    }
                }
            } else {
                invalid = true;
            }
            if (pending.size() > StructureLimits.AST_NODES - nodes) throw structureLimit();
        }

        var actual = new StructureLimits.Summary(nodes, depth, groupCallDepth, functionDepth);
        if (invalid || !declared.equals(actual)) throw invalidPlan();
        for (var conditional : conditionals) {
            var result = conditional.resultType();
            if (result == null || expressionType(conditional.condition()) != Type.BOOLEAN
                    || expressionType(conditional.whenTrue()) != result
                    || expressionType(conditional.whenFalse()) != result) throw invalidPlan();
        }
        for (var searched : cases) {
            var result = searched.resultType();
            if (result == null || expressionType(searched.fallback()) != result) throw invalidPlan();
            for (var arm : searched.arms()) {
                if (expressionType(arm.condition()) != Type.BOOLEAN
                        || expressionType(arm.result()) != result) throw invalidPlan();
            }
        }
        checkReferences(references);
    }

    private static boolean validRuleSpans(Ast.BoundRule rule) {
        var whole = rule.span();
        var name = rule.nameSpan();
        var id = rule.idSpan();
        if (whole == null || name == null || id == null || whole.start() != name.start()
                || name.end() - name.start() != 4 || name.end() >= id.start()
                || id.end() - id.start() < 3) return false;
        int previousEnd = id.end();
        for (var argument : rule.inputs()) {
            var span = argument.span();
            if (span == null || span.start() <= previousEnd || span.end() <= span.start()) return false;
            previousEnd = span.end();
        }
        return previousEnd < whole.end();
    }

    private static boolean validLookup(Ast.BoundLookup lookup, Map<String, RuleTable> tables) {
        var table = lookup.table();
        var whole = lookup.span();
        var name = lookup.nameSpan();
        var id = lookup.idSpan();
        var input = lookup.input() == null ? null : lookup.input().span();
        return table != null && tables.get(table.id()) == table && whole != null && name != null
                && input != null && id != null && whole.start() == name.start()
                && name.end() - name.start() == 6 && name.end() < input.start()
                && input.end() < id.start() && id.end() - id.start() >= 3 && id.end() < whole.end()
                && expressionType(lookup.input()) == table.inputType();
    }

    private static boolean validCaseSpans(Ast.BoundCase searched) {
        var whole = searched.span();
        if (whole == null || searched.arms().isEmpty() || searched.fallback() == null) return false;
        int previousEnd = whole.start() + 5; // CASE followed by a token boundary.
        for (var arm : searched.arms()) {
            var when = arm.whenSpan();
            var condition = arm.condition() == null ? null : arm.condition().span();
            var result = arm.result() == null ? null : arm.result().span();
            if (when == null || condition == null || result == null
                    || when.end() - when.start() != 4 || when.start() < previousEnd
                    || when.end() > condition.start() || condition.start() >= condition.end()
                    || condition.end() >= result.start() || result.start() >= result.end()) return false;
            previousEnd = result.end();
        }
        var fallback = searched.fallback().span();
        return fallback != null && previousEnd < fallback.start() && fallback.start() < fallback.end()
                && fallback.end() <= whole.end() - 3;
    }

    private static boolean validConditionalSpans(Ast.BoundIf node) {
        var whole = node.span();
        var name = node.nameSpan();
        if (whole == null || name == null || node.condition() == null || node.whenTrue() == null
                || node.whenFalse() == null) return false;
        var condition = node.condition().span();
        var whenTrue = node.whenTrue().span();
        var whenFalse = node.whenFalse().span();
        return condition != null && whenTrue != null && whenFalse != null
                && name.start() == whole.start() && name.end() - name.start() == 2
                && name.end() < condition.start() && condition.start() < condition.end()
                && condition.end() <= whenTrue.start() && whenTrue.start() < whenTrue.end()
                && whenTrue.end() <= whenFalse.start() && whenFalse.start() < whenFalse.end()
                && whenFalse.end() < whole.end();
    }

    private static Type expressionType(Ast node) {
        while (node instanceof Ast.Group group) node = group.expression();
        if (node instanceof Ast.Literal literal) return literal.value() == null ? null : literal.value().type();
        if (node instanceof Ast.BoundVariable variable) return variable.type();
        if (node instanceof Ast.BoundCall call) return call.target() == null ? null : call.target().output();
        if (node instanceof Ast.BoundIf conditional) return conditional.resultType();
        if (node instanceof Ast.BoundCase searched) return searched.resultType();
        if (node instanceof Ast.BoundRule rule) return rule.set() == null ? null : rule.set().resultType();
        if (node instanceof Ast.BoundLookup lookup) return lookup.table() == null ? null : lookup.table().resultType();
        if (node instanceof Ast.Unary unary) {
            if (unary.operator() == null) return null;
            return unary.operator().kind() == Lexer.Kind.NOT ? Type.BOOLEAN : Type.DECIMAL;
        }
        if (node instanceof Ast.Binary binary) {
            if (binary.operator() == null) return null;
            var kind = binary.operator().kind();
            return kind == Lexer.Kind.AND || kind == Lexer.Kind.OR || ScalarComparison.isOperator(kind)
                    ? Type.BOOLEAN : Type.DECIMAL;
        }
        return null;
    }

    private void checkReferences(List<Reference> references) {
        if (schemaMetadata.schema() == null) throw invalidPlan();
        Map<?, ?> types = schemaMetadata.schema().types();
        if (types == null || types.size() > StructureLimits.SCHEMA_ENTRIES) throw invalidPlan();
        for (var entry : types.entrySet()) {
            if (!(entry.getKey() instanceof String name) || name.length() > StructureLimits.NAME_LENGTH
                    || !InputValidation.isIdentifier(name) || !(entry.getValue() instanceof Type)) {
                throw invalidPlan();
            }
        }
        references.sort(REFERENCE_ORDER);
        var firstByName = new LinkedHashMap<String, Reference>();
        int previousEnd = root.span().start();
        for (var reference : references) {
            if (types.get(reference.name()) != reference.type() || reference.span().start() < previousEnd
                    || reference.span().end() > root.span().end()) {
                throw invalidPlan();
            }
            firstByName.putIfAbsent(reference.name(), reference);
            previousEnd = reference.span().end();
        }
        if (!references.equals(schemaMetadata.references())
                || !List.copyOf(firstByName.values()).equals(schemaMetadata.firstReferences())) {
            throw invalidPlan();
        }
    }

    static ExpressionFailure invalidPlan() {
        return new ExpressionFailure(EVALUATION_ERROR, null, "Plan integrity check failed");
    }

    private static ExpressionFailure structureLimit() {
        return new ExpressionFailure(RESOURCE_LIMIT_EXCEEDED, null, "AST structure limit exceeded");
    }

    static final class SchemaMetadata {
        private final InputValidation.Schema schema;
        private final List<Reference> references;
        private final List<Reference> firstReferences;
        private final StructureLimits.Summary structure;

        SchemaMetadata(InputValidation.Schema schema, List<Reference> references, StructureLimits.Summary structure) {
            this.schema = schema;
            this.structure = structure;
            this.references = references.stream().sorted(REFERENCE_ORDER).toList();
            var firstByName = new LinkedHashMap<String, Reference>();
            for (var reference : this.references) firstByName.putIfAbsent(reference.name(), reference);
            firstReferences = List.copyOf(firstByName.values());
        }

        InputValidation.Schema schema() { return schema; }
        List<Reference> references() { return references; }
        List<Reference> firstReferences() { return firstReferences; }
        StructureLimits.Summary structure() { return structure; }
    }
}
