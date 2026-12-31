package com.finlogic.engine.api;

import com.finlogic.engine.internal.ScalarComparison;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class RuleSet {
    public enum Selection { UNIQUE, FIRST }
    public record Slot(String name, TypedValue.Type type) {}
    public sealed interface Condition permits Any, Exact, DecimalRange {}
    public record Any() implements Condition {}
    public record Exact(TypedValue key) implements Condition {}
    public record DecimalRange(BigDecimal lowerInclusive, BigDecimal upperExclusive) implements Condition {}
    public record Row(String id, Map<String, Condition> conditions, TypedValue result) {
        public Row {
            if (conditions == null || conditions.size() > MAX_SLOTS
                    || conditions.entrySet().stream().anyMatch(e -> e.getKey() == null || e.getValue() == null)) {
                throw new IllegalArgumentException("INVALID_RULE_SET row=" + id);
            }
            conditions = Map.copyOf(conditions);
        }
    }

    public static final int MAX_SLOTS = 8;
    public static final int MAX_SETS = 32;
    public static final int MAX_TOTAL_ROWS = 256;
    private final String id;
    private final String revision;
    private final List<Slot> slots;
    private final TypedValue.Type resultType;
    private final Selection selection;
    private final List<Row> rows;
    private final String contentHash;
    private final long preparationChars;

    public static RuleSet of(String id, String revision, List<Slot> slots, TypedValue.Type resultType,
                             Selection selection, List<Row> rows) {
        return new RuleSet(id, revision, slots, resultType, selection, rows);
    }

    private RuleSet(String id, String revision, List<Slot> slots, TypedValue.Type resultType,
                    Selection selection, List<Row> rows) {
        this.id = id;
        if (!RuleTable.validId(id) || revision == null || revision.isBlank() || revision.length() > 128
                || !revision.equals(revision.strip()) || revision.chars().anyMatch(Character::isISOControl)
                || !utf8(revision) || slots == null || rows == null || resultType == null || selection == null) {
            throw failure("INVALID_RULE_SET", "");
        }
        if (slots.isEmpty() || slots.size() > MAX_SLOTS || rows.isEmpty() || rows.size() > 128) {
            throw failure("RULE_SET_LIMIT", "");
        }
        this.revision = revision;
        this.resultType = resultType;
        this.selection = selection;
        var slotNames = new HashSet<String>();
        long chars = id.length() + revision.length();
        for (var slot : slots) {
            if (slot == null || !RuleTable.validId(slot.name()) || slot.type() == null || !slotNames.add(slot.name())) {
                throw failure("INVALID_RULE_SET", "invalid or duplicate slot");
            }
            chars += slot.name().length();
        }
        this.slots = List.copyOf(slots);

        var owned = new ArrayList<Row>();
        var rowIds = new HashSet<String>();
        for (var row : rows) {
            if (row == null || !RuleTable.validId(row.id()) || !rowIds.add(row.id())
                    || !row.conditions().keySet().equals(slotNames) || !valid(row.result(), resultType)) {
                throw failure("INVALID_RULE_SET", "row=" + (row == null ? null : row.id()));
            }
            chars += row.id().length() + RuleTable.chars(row.result());
            var conditions = new LinkedHashMap<String, Condition>();
            for (var slot : this.slots) {
                var condition = normalize(row.conditions().get(slot.name()), slot, row.id());
                conditions.put(slot.name(), condition);
                chars += slot.name().length() + 1;
                if (condition instanceof Exact exact) chars += RuleTable.chars(exact.key());
                if (condition instanceof DecimalRange range) {
                    chars += RuleTable.chars(bound(range.lowerInclusive())) + RuleTable.chars(bound(range.upperExclusive()));
                }
            }
            owned.add(new Row(row.id(), conditions, row.result()));
        }
        for (int i = 0; i < owned.size(); i++) {
            var row = owned.get(i);
            if (selection == Selection.FIRST) {
                if (i + 1 < owned.size() && row.conditions().values().stream().allMatch(Any.class::isInstance)) {
                    throw failure("RULE_SET_SHADOWED", "row=" + row.id());
                }
            } else {
                for (int j = 0; j < i; j++) {
                    var previous = owned.get(j);
                    if (this.slots.stream().allMatch(slot -> intersects(
                            previous.conditions().get(slot.name()), row.conditions().get(slot.name())))) {
                        throw failure("RULE_SET_OVERLAP", "row=" + row.id() + " conflictsWith=" + previous.id());
                    }
                }
            }
        }
        this.rows = List.copyOf(owned);
        preparationChars = chars;
        contentHash = hash();
    }

    private Condition normalize(Condition condition, Slot slot, String row) {
        if (condition instanceof Any) return condition;
        if (condition instanceof Exact exact && valid(exact.key(), slot.type())) return condition;
        if (condition instanceof DecimalRange range && slot.type() == TypedValue.Type.DECIMAL) {
            var lo = bound(range.lowerInclusive());
            var hi = bound(range.upperExclusive());
            if ((lo == null || ScalarComparison.validValue(lo)) && (hi == null || ScalarComparison.validValue(hi))
                    && (lo == null || hi == null || ScalarComparison.order(lo, hi) < 0)) {
                return lo == null && hi == null ? new Any() : condition;
            }
        }
        throw failure("INVALID_RULE_SET", "row=" + row + " slot=" + slot.name());
    }

    private static boolean intersects(Condition left, Condition right) {
        if (left instanceof Any || right instanceof Any) return true;
        if (left instanceof Exact exact) {
            if (right instanceof Exact other) return ScalarComparison.order(exact.key(), other.key()) == 0;
            var range = (DecimalRange) right;
            var lo = bound(range.lowerInclusive());
            var hi = bound(range.upperExclusive());
            return (lo == null || ScalarComparison.order(exact.key(), lo) >= 0)
                    && (hi == null || ScalarComparison.order(exact.key(), hi) < 0);
        }
        if (right instanceof Exact) return intersects(right, left);
        var a = (DecimalRange) left;
        var b = (DecimalRange) right;
        return before(a.lowerInclusive(), b.upperExclusive()) && before(b.lowerInclusive(), a.upperExclusive());
    }

    private static boolean before(BigDecimal lo, BigDecimal hi) {
        return lo == null || hi == null || ScalarComparison.order(bound(lo), bound(hi)) < 0;
    }

    private static TypedValue.Decimal bound(BigDecimal value) {
        return value == null ? null : new TypedValue.Decimal(value);
    }

    private static boolean valid(TypedValue value, TypedValue.Type type) {
        return value != null && value.type() == type && ScalarComparison.validValue(value)
                && (!(value instanceof TypedValue.Text text) || utf8(text.value()));
    }

    private static boolean utf8(String value) {
        return StandardCharsets.UTF_8.newEncoder().canEncode(value);
    }

    private IllegalArgumentException failure(String code, String detail) {
        return new IllegalArgumentException(code + " set=" + id + " " + detail);
    }

    private String hash() {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
                string(out, "FLE_RULE_SET_V1");
                string(out, id);
                string(out, revision);
                string(out, selection.name());
                string(out, resultType.name());
                out.writeInt(slots.size());
                for (var slot : slots) {
                    string(out, slot.name());
                    string(out, slot.type().name());
                }
                out.writeInt(rows.size());
                for (var row : rows) {
                    string(out, row.id());
                    for (var slot : slots) {
                        var condition = row.conditions().get(slot.name());
                        if (condition instanceof Any) {
                            out.writeByte(0);
                        } else if (condition instanceof Exact exact) {
                            out.writeByte(1);
                            value(out, exact.key());
                        } else {
                            var range = (DecimalRange) condition;
                            out.writeByte(2);
                            boundary(out, range.lowerInclusive());
                            boundary(out, range.upperExclusive());
                        }
                    }
                    value(out, row.result());
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static void string(DataOutputStream out, String value) throws IOException {
        var bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static void boundary(DataOutputStream out, BigDecimal value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) value(out, bound(value));
    }

    private static void value(DataOutputStream out, TypedValue value) throws IOException {
        string(out, value.type().name());
        if (value instanceof TypedValue.Decimal decimal) {
            var bytes = decimal.value().unscaledValue().toByteArray();
            out.writeInt(decimal.value().scale());
            out.writeInt(bytes.length);
            out.write(bytes);
        } else if (value instanceof TypedValue.Text text) {
            string(out, text.value());
        } else {
            out.writeBoolean(((TypedValue.Bool) value).value());
        }
    }

    public String id() { return id; }
    public String revision() { return revision; }
    public List<Slot> slots() { return slots; }
    public TypedValue.Type resultType() { return resultType; }
    public Selection selection() { return selection; }
    public List<Row> rows() { return rows; }
    public int rowCount() { return rows.size(); }
    public String contentHash() { return contentHash; }
    public long preparationChars() { return preparationChars; }
}
