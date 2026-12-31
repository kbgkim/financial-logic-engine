package com.finlogic.engine.internal;

import com.finlogic.engine.api.TypedValue.Type;
import com.finlogic.engine.spi.FunctionOutcome;
import com.finlogic.engine.spi.FunctionRegistration;
import java.util.ArrayList;
import java.util.Optional;
import com.finlogic.engine.spi.InvocationContext;
import com.finlogic.engine.spi.ManagedFunction;
import com.finlogic.engine.api.TypedValue;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class FunctionRegistry {
    enum ExecutionTrait {
        STATELESS, IMMUTABLE, STATEFUL_THREAD_SAFE, STATEFUL_NOT_THREAD_SAFE
    }

    record Entry(String id, List<Type> inputs, Type output, ManagedFunction function, ExecutionTrait trait,
                 String version, long workUnits, FunctionRegistration.Determinism determinism) {
        Entry(String id, List<Type> inputs, Type output, ManagedFunction function, ExecutionTrait trait) {
            this(id, inputs, output, function, trait, FunctionRegistration.LEGACY_VERSION, 1,
                    FunctionRegistration.Determinism.BUSINESS_POLICY_UNRESOLVED);
        }

        Entry(FunctionRegistration registration) {
            this(registration.id(), registration.inputs(), registration.output(), registration.function(),
                    ExecutionTrait.valueOf(registration.trait().name()), registration.version(),
                    registration.workUnits(), registration.determinism());
            Lexer.requireFunctionId(id);
            if (id.equals(Kernel.BUILTIN.id())) throw new IllegalArgumentException("Reserved function ID");
        }

        FunctionRegistration registration() {
            return new FunctionRegistration(id, inputs, output, function,
                    FunctionRegistration.ExecutionTrait.valueOf(trait.name()), version, workUnits, determinism);
        }
        Entry(String id, List<Type> inputs, Type output, ManagedFunction function) {
            this(id, inputs, output, function, ExecutionTrait.STATEFUL_NOT_THREAD_SAFE);
        }

        Entry {
            Objects.requireNonNull(id);
            inputs = List.copyOf(inputs);
            Objects.requireNonNull(output);
            Objects.requireNonNull(function);
            Objects.requireNonNull(trait);
        }

        FunctionOutcome invoke(List<TypedValue> arguments, InvocationContext context) {
            if (trait == ExecutionTrait.STATEFUL_NOT_THREAD_SAFE) {
                // Use instance identity so separately registered references share the same lock.
                synchronized (function) {
                    return function.invoke(arguments, context);
                }
            }
            return function.invoke(arguments, context);
        }
    }

    private record Key(String id, String version) {}

    private final List<Entry> registrations;
    private final Map<Key, Entry> versions;
    private final Map<String, Entry> active;

    FunctionRegistry(Entry... registrations) {
        this(List.of(registrations));
    }

    private FunctionRegistry(List<Entry> registrations) {
        this.registrations = List.copyOf(registrations);
        var byVersion = new HashMap<Key, Entry>();
        var byId = new HashMap<String, Entry>();
        for (Entry entry : registrations) {
            if (byVersion.putIfAbsent(new Key(entry.id(), entry.version()), entry) != null) {
                throw new IllegalArgumentException("Duplicate function registration");
            }
            byId.put(entry.id(), entry);
        }
        versions = Map.copyOf(byVersion);
        active = Map.copyOf(byId);
    }

    FunctionRegistry with(FunctionRegistration registration) {
        var updated = new ArrayList<>(registrations);
        updated.add(new Entry(registration));
        return new FunctionRegistry(updated);
    }

    Entry resolve(String id) { return active.get(id); }

    Optional<FunctionRegistration> lookup(String id, String version) {
        return Optional.ofNullable(versions.get(new Key(id, version))).map(Entry::registration);
    }
}
