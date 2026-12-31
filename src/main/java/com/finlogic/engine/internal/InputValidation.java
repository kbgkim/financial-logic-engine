package com.finlogic.engine.internal;

import com.finlogic.engine.api.BindingEntry;
import com.finlogic.engine.api.SchemaEntry;
import com.finlogic.engine.api.TypedResult;
import com.finlogic.engine.api.TypedResult.ErrorCode;
import com.finlogic.engine.api.TypedValue;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

import static com.finlogic.engine.api.TypedResult.ErrorCode.INVALID_ARGUMENT;
import static com.finlogic.engine.api.TypedResult.ErrorCode.RESOURCE_LIMIT_EXCEEDED;

final class InputValidation {
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private InputValidation() {}

    static final class Schema {
        private final Map<String, TypedValue.Type> types;

        private Schema(Map<String, TypedValue.Type> types) {
            this.types = types;
        }

        Map<String, TypedValue.Type> types() {
            return types;
        }
    }

    static Schema schema(List<SchemaEntry> entries) {
        return new Schema(Map.copyOf(validate(entries, StructureLimits.SCHEMA_ENTRIES,
                SchemaEntry.class, SchemaEntry::name, SchemaEntry::type, "Schema", "type")));
    }

    static Map<String, TypedValue> binding(List<BindingEntry> entries) {
        return Map.copyOf(bindingSnapshot(entries));
    }

    static Map<String, TypedValue> bindingSnapshot(List<BindingEntry> entries) {
        return validate(entries, StructureLimits.BINDING_ENTRIES,
                BindingEntry.class, BindingEntry::name, BindingEntry::value, "Binding", "value");
    }

    private static <E, V> Map<String, V> validate(
            List<?> entries, int entryLimit, Class<E> entryClass, Function<E, String> name,
            Function<E, V> payload, String input, String payloadLabel) {
        if (entries == null) {
            throw new Failure(INVALID_ARGUMENT, input + " is required", null);
        }
        int size = entries.size();
        if (size > entryLimit) {
            throw new Failure(RESOURCE_LIMIT_EXCEEDED, input + " entry limit exceeded", null);
        }
        var submitted = new ArrayList<>(size);
        for (Object entry : entries) {
            if (submitted.size() == entryLimit) {
                throw new Failure(RESOURCE_LIMIT_EXCEEDED, input + " entry limit exceeded", null);
            }
            submitted.add(entry);
        }
        var snapshot = new ArrayList<E>(submitted.size());
        for (Object entry : submitted) {
            if (!entryClass.isInstance(entry)) {
                throw new Failure(INVALID_ARGUMENT, input + " entry is invalid", null);
            }
            snapshot.add(entryClass.cast(entry));
        }

        // Each pass covers the entire submission before the next error category.
        for (E entry : snapshot) {
            if (name.apply(entry) == null) {
                throw new Failure(INVALID_ARGUMENT, input + " name is required", null);
            }
        }
        for (E entry : snapshot) {
            if (name.apply(entry).length() > StructureLimits.NAME_LENGTH) {
                throw new Failure(RESOURCE_LIMIT_EXCEEDED, input + " name limit exceeded", null);
            }
        }
        for (E entry : snapshot) {
            String key = name.apply(entry);
            if (!isIdentifier(key)) {
                throw new Failure(INVALID_ARGUMENT, input + " name is invalid", null);
            }
        }

        snapshot.sort(Comparator.comparing(name));
        String previous = null;
        for (E entry : snapshot) {
            String key = name.apply(entry);
            if (key.equals(previous)) {
                throw new Failure(INVALID_ARGUMENT, input + " name is duplicated", key);
            }
            previous = key;
        }
        for (E entry : snapshot) {
            if (payload.apply(entry) == null) {
                throw new Failure(INVALID_ARGUMENT, input + " " + payloadLabel + " is required", name.apply(entry));
            }
        }
        for (E entry : snapshot) {
            if (payload.apply(entry) instanceof TypedValue.Text text
                    && text.value().length() > StructureLimits.BINDING_TEXT_LENGTH) {
                throw new Failure(RESOURCE_LIMIT_EXCEEDED, "Binding string limit exceeded", name.apply(entry));
            }
        }

        var validated = new HashMap<String, V>();
        for (E entry : snapshot) {
            validated.put(name.apply(entry), payload.apply(entry));
        }
        return validated;
    }

    static boolean isIdentifier(String key) {
        return NAME.matcher(key).matches() && !key.equals("TRUE") && !key.equals("FALSE");
    }

    static final class Failure extends RuntimeException {
        private final ErrorCode code;
        final String key;

        Failure(ErrorCode code, String message, String key) {
            super(message);
            this.code = code;
            this.key = key;
        }

        TypedResult.Failure result() {
            return new TypedResult.Failure(code, Optional.empty(), getMessage());
        }
    }
}
