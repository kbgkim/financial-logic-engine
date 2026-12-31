package com.finlogic.engine.internal;

import com.finlogic.engine.api.RuleMatch;
import com.finlogic.engine.api.RuleEvaluation;
import com.finlogic.engine.api.RuleTable;
import com.finlogic.engine.api.RuleSet;
import com.finlogic.engine.api.RuleSetMatch;
import com.finlogic.engine.api.BindingEntry;
import com.finlogic.engine.api.CompileResult;
import com.finlogic.engine.api.Engine;
import com.finlogic.engine.api.DivisionPolicy;
import com.finlogic.engine.api.EngineConfig;
import com.finlogic.engine.api.ExpressionReferences;
import com.finlogic.engine.api.NumericPolicy;
import com.finlogic.engine.api.Plan;
import com.finlogic.engine.api.SchemaEntry;
import com.finlogic.engine.api.TypedResult;
import com.finlogic.engine.api.TypedValue;
import com.finlogic.engine.spi.FunctionRegistration;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Supplier;

import static com.finlogic.engine.api.TypedResult.ErrorCode.INVALID_ARGUMENT;
import static com.finlogic.engine.api.TypedResult.ErrorCode.MISSING_INPUT;
import static com.finlogic.engine.api.TypedResult.ErrorCode.RESOURCE_LIMIT_EXCEEDED;
import static com.finlogic.engine.api.TypedResult.ErrorCode.TYPE_ERROR;

/** Classpath implementation bridge. Consumers use the Engine interface. */
public final class EngineImplementation implements Engine {
    private final Object identity = new Object();
    private volatile FunctionRegistry registry;
    private final Map<String, RuleTable> tables;
    private final Map<String, RuleSet> sets;
    private final V01CompileObserver v01Observer;
    private final WorkLedger.Factory ledgerFactory;
    private final Supplier<V01PolicySnapshot> snapshotSource;

    private EngineImplementation(FunctionRegistry registry, V01CompileObserver v01Observer,
                                 WorkLedger.Factory ledgerFactory, Supplier<V01PolicySnapshot> snapshotSource,
                                 Map<String, RuleTable> tables, Map<String, RuleSet> sets) {
        this.tables = tables;
        this.sets = sets;
        this.registry = registry;
        this.v01Observer = Objects.requireNonNull(v01Observer);
        this.ledgerFactory = Objects.requireNonNull(ledgerFactory);
        this.snapshotSource = Objects.requireNonNull(snapshotSource);
    }

    public static Engine initialize(EngineConfig config) {
        return initialize(config, V01CompileObserver.NONE);
    }

    public static Engine initialize(EngineConfig config, List<RuleTable> tables) {
        return initialize(config, tables, List.of());
    }

    public static Engine initialize(EngineConfig config, List<RuleTable> tables, List<RuleSet> sets) {
        return initialize(config, V01CompileObserver.NONE, (snapshot, trace) -> new WorkLedger(snapshot.limits()),
                V01PolicySnapshot::reference, tables, sets);
    }

    static Engine initialize(EngineConfig config, V01CompileObserver v01Observer) {
        return initialize(config, v01Observer, (snapshot, trace) -> new WorkLedger(snapshot.limits()));
    }

    static Engine initialize(EngineConfig config, V01CompileObserver v01Observer,
                             WorkLedger.Factory ledgerFactory) {
        return initialize(config, v01Observer, ledgerFactory, V01PolicySnapshot::reference);
    }

    static Engine initialize(EngineConfig config, V01CompileObserver v01Observer, WorkLedger.Factory ledgerFactory,
                             Supplier<V01PolicySnapshot> snapshotSource) {
        return initialize(config, v01Observer, ledgerFactory, snapshotSource, List.of(), List.of());
    }

    private static Engine initialize(EngineConfig config, V01CompileObserver v01Observer,
                                     WorkLedger.Factory ledgerFactory, Supplier<V01PolicySnapshot> snapshotSource,
                                     List<RuleTable> tables, List<RuleSet> sets) {
        if (tables == null || tables.size() > RuleTable.MAX_TABLES) throw new IllegalArgumentException("TABLE_LIMIT");
        var owned = new LinkedHashMap<String, RuleTable>();
        int rows = 0;
        for (var table : tables) {
            if (table == null || owned.putIfAbsent(table.id(), table) != null) {
                throw new IllegalArgumentException("INVALID_TABLE: null or duplicate table");
            }
            rows += table.rowCount();
            if (rows > RuleTable.MAX_TOTAL_ROWS) throw new IllegalArgumentException("TABLE_LIMIT");
        }
        if (sets == null || sets.size() > RuleSet.MAX_SETS) throw new IllegalArgumentException("RULE_SET_LIMIT");
        var ownedSets = new LinkedHashMap<String, RuleSet>();
        rows = 0;
        for (var set : sets) {
            if (set == null || owned.containsKey(set.id()) || ownedSets.putIfAbsent(set.id(), set) != null) {
                throw new IllegalArgumentException("INVALID_RULE_SET: null or duplicate definition");
            }
            rows += set.rowCount();
            if (rows > RuleSet.MAX_TOTAL_ROWS) throw new IllegalArgumentException("RULE_SET_LIMIT");
        }
        var functions = Objects.requireNonNull(config).functions();
        var entries = new FunctionRegistry.Entry[functions.size() + 1];
        entries[0] = Kernel.BUILTIN;
        for (int i = 0; i < functions.size(); i++) {
            var registration = functions.get(i);
            checkReserved(registration, !owned.isEmpty(), !ownedSets.isEmpty());
            entries[i + 1] = new FunctionRegistry.Entry(registration);
        }
        return new EngineImplementation(new FunctionRegistry(entries), v01Observer, ledgerFactory, snapshotSource, Map.copyOf(owned), Map.copyOf(ownedSets));
    }

    @Override
    public synchronized void registerFunction(FunctionRegistration registration) {
        checkReserved(registration, !tables.isEmpty(), !sets.isEmpty());
        registry = registry.with(registration);
    }

    private static void checkReserved(FunctionRegistration registration, boolean enabled, boolean setsEnabled) {
        if (setsEnabled && registration != null && "RULE".equals(registration.id())) {
            throw new IllegalArgumentException("RULE is reserved with rule sets");
        }
        if (enabled && registration != null && "LOOKUP".equals(registration.id())) {
            throw new IllegalArgumentException("LOOKUP is reserved with rule tables");
        }
    }

    @Override
    public Optional<FunctionRegistration> lookupFunction(String id, String version) {
        return registry.lookup(id, version);
    }

    @Override
    public CompileResult compile(String source) {
        if (source == null) {
            return new CompileResult.Failure(new TypedResult.Failure(
                    INVALID_ARGUMENT, Optional.empty(), "Source is required"));
        }
        try {
            var compiled = Kernel.compile(source, registry);
            return new CompileResult.Success(new IssuedPlan(identity, compiled, Parser.Mode.LEGACY, null));
        } catch (ExpressionFailure failure) {
            return new CompileResult.Failure(Kernel.toFailure(failure));
        } catch (RuntimeException failure) {
            return new CompileResult.Failure(Kernel.internalFailure("Internal compilation failure"));
        }
    }

    @Override
    public CompileResult compileArithmetic(String source, DivisionPolicy policy) {
        return compileArithmeticWithPolicy(source, policy == null ? null : NumericPolicy.exactIntermediate(policy));
    }

    @Override
    public CompileResult compileArithmeticWithPolicy(String source, NumericPolicy policy) {
        var functions = registry;
        if (source == null || policy == null) {
            return new CompileResult.Failure(new TypedResult.Failure(
                    INVALID_ARGUMENT, Optional.empty(), "Source and division policy are required"));
        }
        if (source.length() > StructureLimits.SOURCE_LENGTH) {
            return new CompileResult.Failure(new TypedResult.Failure(
                    RESOURCE_LIMIT_EXCEEDED, Optional.empty(), "Source length limit exceeded"));
        }
        try {
            var mode = Parser.Mode.ARITHMETIC;
            var root = new Parser(new Lexer(source, mode).scan(), mode).parse();
            return new CompileResult.Success(new IssuedPlan(
                    identity, new Compiler(functions).compile(root), mode, policy));
        } catch (ExpressionFailure failure) {
            return new CompileResult.Failure(Kernel.toFailure(failure));
        } catch (RuntimeException failure) {
            return new CompileResult.Failure(Kernel.internalFailure("Internal compilation failure"));
        }
    }

    @Override
    public CompileResult compileExactOnlyV01(String source) {
        if (source == null) {
            return new CompileResult.Failure(new TypedResult.Failure(
                    INVALID_ARGUMENT, Optional.empty(), "Source is required"));
        }
        try {
            var compiled = compileExactOnlyV01Plan(source);
            v01Observer.beforePackaging(compiled);
            return packageExactOnlyV01(compiled);
        } catch (ExpressionFailure failure) {
            return new CompileResult.Failure(Kernel.toFailure(failure));
        } catch (RuntimeException failure) {
            return new CompileResult.Failure(Kernel.internalFailure("Internal compilation failure"));
        }
    }

    CompiledPlan compileExactOnlyV01Plan(String source) {
        var issuance = new V01Issuance(identity, source, snapshotSource.get());
        var mode = Parser.Mode.EXACT_ONLY_V01;
        var tokens = new Lexer(source, mode).scan();
        var root = new Parser(tokens, mode).parse();
        return new Compiler(registry).compileExactOnlyV01(root, tokens, issuance, identity, v01Observer::finalEvidence);
    }

    private CompileResult.Success packageExactOnlyV01(CompiledPlan compiled) {
        var success = new CompileResult.Success(new IssuedPlan(identity, compiled, Parser.Mode.EXACT_ONLY_V01, null));
        v01Observer.packaged(success);
        return success;
    }

    @Override
    public CompileResult compile(String source, List<SchemaEntry> schema) {
        return compileSchema(source, schema, null, Parser.Mode.SCHEMA);
    }

    @Override
    public CompileResult compileWithSchemaAndPolicy(String source, List<SchemaEntry> schema, NumericPolicy policy) {
        if (policy == null) {
            return new CompileResult.Failure(new TypedResult.Failure(
                    INVALID_ARGUMENT, Optional.empty(), "Numeric policy is required"));
        }
        return compileSchema(source, schema, policy, Parser.Mode.SCHEMA);
    }

    @Override
    public CompileResult compileArithmeticWithSchemaAndPolicy(
            String source, List<SchemaEntry> schema, NumericPolicy policy) {
        if (policy == null) {
            return new CompileResult.Failure(new TypedResult.Failure(
                    INVALID_ARGUMENT, Optional.empty(), "Numeric policy is required"));
        }
        return compileSchema(source, schema, policy, Parser.Mode.ARITHMETIC_SCHEMA);
    }

    public static ExpressionReferences.Result inspectReferences(String source, ExpressionReferences.Syntax syntax) {
        return inspectReferences(source, syntax, false);
    }

    public static ExpressionReferences.Result inspectReferences(String source, ExpressionReferences.Syntax syntax,
                                                                boolean ruleTablesEnabled) {
        return inspectReferences(source, syntax, ruleTablesEnabled, false);
    }

    public static ExpressionReferences.Result inspectReferences(String source, ExpressionReferences.Syntax syntax,
                                                                boolean ruleTablesEnabled, boolean ruleSetsEnabled) {
        if (source == null || syntax == null) {
            return new ExpressionReferences.Rejected(new TypedResult.Failure(
                    INVALID_ARGUMENT, Optional.empty(), "Source and syntax are required"));
        }
        if (source.length() > StructureLimits.SOURCE_LENGTH) {
            return new ExpressionReferences.Rejected(new TypedResult.Failure(
                    RESOURCE_LIMIT_EXCEEDED, Optional.empty(), "Source length limit exceeded"));
        }
        var mode = switch (syntax) {
            case SCALAR -> Parser.Mode.SCHEMA;
            case ARITHMETIC -> Parser.Mode.ARITHMETIC_SCHEMA;
        };
        try {
            var occurrences = new ArrayList<ExpressionReferences.Occurrence>();
            var parser = new Parser(new Lexer(source, mode).scan(), mode, variable ->
                    occurrences.add(new ExpressionReferences.Occurrence(variable.name(), variable.span())), ruleTablesEnabled, ruleSetsEnabled);
            parser.parseSchema().structure().checkLimits();
            return new ExpressionReferences.Found(occurrences);
        } catch (ExpressionFailure failure) {
            return new ExpressionReferences.Rejected(Kernel.toFailure(failure));
        } catch (RuntimeException failure) {
            return new ExpressionReferences.Rejected(Kernel.internalFailure("Internal reference inspection failure"));
        }
    }

    private CompileResult compileSchema(String source, List<SchemaEntry> schema, NumericPolicy policy,
                                        Parser.Mode mode) {
        var functions = registry;
        if (source == null || schema == null) {
            return new CompileResult.Failure(new TypedResult.Failure(
                    INVALID_ARGUMENT, Optional.empty(), "Source and schema are required"));
        }
        if (source.length() > StructureLimits.SOURCE_LENGTH) {
            return new CompileResult.Failure(new TypedResult.Failure(
                    RESOURCE_LIMIT_EXCEEDED, Optional.empty(), "Source length limit exceeded"));
        }
        try {
            var validated = InputValidation.schema(schema);
            var parsed = new Parser(new Lexer(source, mode).scan(), mode, null, !tables.isEmpty(), !sets.isEmpty()).parseSchema();
            var compiled = new Compiler(functions, tables, sets).compile(parsed, validated);
            return new CompileResult.Success(new IssuedPlan(identity, compiled, mode, policy));
        } catch (InputValidation.Failure failure) {
            return new CompileResult.Failure(failure.result());
        } catch (ExpressionFailure failure) {
            return new CompileResult.Failure(Kernel.toFailure(failure));
        } catch (RuntimeException failure) {
            return new CompileResult.Failure(Kernel.internalFailure("Internal compilation failure"));
        }
    }

    @Override
    public TypedResult evaluate(Plan plan, List<BindingEntry> binding) {
        return evaluate(plan, binding, true, null, null);
    }

    @Override
    public RuleEvaluation evaluateWithRuleMatches(Plan plan, List<BindingEntry> binding) {
        var matches = new ArrayList<RuleMatch>();
        var setMatches = new ArrayList<RuleSetMatch>();
        return new RuleEvaluation(evaluate(plan, binding, true, matches, setMatches), matches, setMatches);
    }

    private TypedResult evaluate(Plan plan, List<BindingEntry> binding, boolean explicitBinding,
                                 List<RuleMatch> matches, List<RuleSetMatch> setMatches) {
        try {
            var snapshot = InputValidation.bindingSnapshot(binding);
            if (!(plan instanceof IssuedPlan issued) || issued.owner != identity) {
                return new TypedResult.Failure(INVALID_ARGUMENT, Optional.empty(),
                        "Plan was not issued by this engine");
            }
            if (issued.compiled == null) throw CompiledPlan.invalidPlan();
            if (issued.compiled.v01Binding() != null) {
                if (issued.mode.hasSchema() || issued.compiled.schemaMetadata() != null
                        || !(issued.compiled.root() instanceof Ast.Binary)) throw CompiledPlan.invalidPlan();
                if (explicitBinding) {
                    return new TypedResult.Failure(INVALID_ARGUMENT, Optional.empty(),
                            "EXACT_ONLY V01 does not accept explicit bindings");
                }
                return Kernel.evaluateExactOnlyV01(issued.compiled, identity, new Trace(false, 0), ledgerFactory);
            }
            issued.compiled.checkIntegrity(issued.mode.hasSchema(), issued.mode.allowsGeneralArithmetic(), tables, sets);
            validateValues(issued.compiled.schemaMetadata(), snapshot);
            // The snapshot is owned by this call and has no mutable aliases outside it.
            return Kernel.evaluateCompiled(issued.compiled, new Trace(false, 0),
                    Collections.unmodifiableMap(snapshot), issued.policy, matches, setMatches);
        } catch (InputValidation.Failure failure) {
            return failure.result();
        } catch (ExpressionFailure failure) {
            return Kernel.toFailure(failure);
        } catch (RuntimeException failure) {
            return Kernel.internalFailure("Internal evaluation failure");
        }
    }

    @Override
    public TypedResult evaluate(Plan plan) {
        return evaluate(plan, List.of(), false, null, null);
    }

    private static void validateValues(CompiledPlan.SchemaMetadata metadata, Map<String, TypedValue> binding) {
        var remaining = new TreeSet<>(binding.keySet());
        Map<String, TypedValue.Type> schema = Map.of();
        if (metadata != null) {
            schema = metadata.schema().types();
            for (var reference : metadata.firstReferences()) {
                var value = binding.get(reference.name());
                if (value == null) {
                    throw new ExpressionFailure(MISSING_INPUT, reference.span(), "Binding value is missing");
                }
                if (value.type() != reference.type()) {
                    throw new ExpressionFailure(TYPE_ERROR, reference.span(), "Binding value has the wrong type");
                }
                remaining.remove(reference.name());
            }
        }
        for (String name : remaining) {
            var type = schema.get(name);
            if (type == null) {
                throw new ExpressionFailure(INVALID_ARGUMENT, null, "Binding name is not declared");
            }
            if (binding.get(name).type() != type) {
                throw new ExpressionFailure(TYPE_ERROR, null, "Binding value has the wrong type");
            }
        }
    }

    // Package-scoped hooks on an individual engine. The public factory supplies the no-op observer.
    interface V01CompileObserver {
        V01CompileObserver NONE = new V01CompileObserver() {};

        default V01Issuance.EvidencePair finalEvidence(V01Issuance.EvidencePair evidence) { return evidence; }
        default void beforePackaging(CompiledPlan compiled) {}
        default void packaged(CompileResult.Success result) {}
    }

    static final class IssuedPlan implements Plan {
        private final Object owner;
        private final CompiledPlan compiled;

        private final Parser.Mode mode;

        private final NumericPolicy policy;

        private IssuedPlan(Object owner, CompiledPlan compiled, Parser.Mode mode, NumericPolicy policy) {
            this.policy = policy;
            this.owner = owner;
            this.compiled = compiled;
            this.mode = mode;
        }

        @Override
        public List<FunctionBinding> functionBindings() { return compiled.functionBindings(); }

        CompiledPlan compiled() { return compiled; }
    }
}
