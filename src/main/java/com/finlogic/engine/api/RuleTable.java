package com.finlogic.engine.api;

import com.finlogic.engine.internal.ScalarComparison;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/** Immutable, validated single-input UNIQUE decision table. */
public final class RuleTable {
    public record RangeRow(String id, BigDecimal lowerInclusive, BigDecimal upperExclusive, TypedValue result) {}
    public record ExactRow(String id, TypedValue key, TypedValue result) {}

    public static final int MAX_TABLES = 32;
    public static final int MAX_TOTAL_ROWS = 256;
    private static final Pattern ID = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]{0,63}");

    private final String id;
    private final String revision;
    private final TypedValue.Type inputType;
    private final TypedValue.Type resultType;
    private final List<RangeRow> ranges;
    private final List<ExactRow> exact;
    private final String contentHash;
    private final long preparationChars;

    public static RuleTable ranges(String id, String revision, TypedValue.Type resultType, List<RangeRow> rows) {
        return new RuleTable(id, revision, TypedValue.Type.DECIMAL, resultType, rows, null, true);
    }

    public static RuleTable exact(String id, String revision, TypedValue.Type keyType,
                                  TypedValue.Type resultType, List<ExactRow> rows) {
        return new RuleTable(id, revision, keyType, resultType, null, rows, false);
    }

    private RuleTable(String id, String revision, TypedValue.Type inputType, TypedValue.Type resultType,
                      List<RangeRow> ranges, List<ExactRow> exact, boolean range) {
        this.id = id;
        this.revision = revision;
        this.inputType = inputType;
        this.resultType = resultType;
        List<?> rows = range ? ranges : exact;
        if (!validId(id) || revision == null || revision.isBlank() || revision.length() > 128
                || !revision.equals(revision.strip()) || revision.chars().anyMatch(Character::isISOControl)
                || inputType == null || resultType == null || rows == null) {
            throw failure("INVALID_TABLE", null, null);
        }
        if (rows.isEmpty() || rows.size() > 128) throw failure("TABLE_LIMIT", null, null);
        var ids = new HashSet<String>();
        long chars = id.length() + revision.length() + 64L;
        for (Object row : rows) {
            if (row == null) throw failure("INVALID_ROW", null, null);
            if (row instanceof RangeRow r) {
                requireRow(r.id(), r.result(), resultType, ids);
                var lo = bound(r.lowerInclusive());
                var hi = bound(r.upperExclusive());
                if (!validBound(lo) || !validBound(hi) || (lo != null && hi != null
                        && ScalarComparison.order(lo, hi) >= 0)) throw failure("INVALID_ROW", r.id(), null);
                chars += r.id().length() + chars(lo) + chars(hi) + chars(r.result());
            } else {
                var r = (ExactRow) row;
                requireRow(r.id(), r.result(), resultType, ids);
                if (!validValue(r.key(), inputType)) throw failure("INVALID_ROW", r.id(), null);
                chars += r.id().length() + chars(r.key()) + chars(r.result());
            }
        }
        this.ranges = range ? List.copyOf(ranges) : List.of();
        this.exact = range ? List.of() : List.copyOf(exact);
        for (int i = 1; i < rows.size(); i++) {
            for (int j = 0; j < i; j++) {
                if (range) {
                    var a = this.ranges.get(j);
                    var b = this.ranges.get(i);
                    if (before(a.lowerInclusive(), b.upperExclusive())
                            && before(b.lowerInclusive(), a.upperExclusive())) {
                        throw failure("OVERLAPPING_RANGE", b.id(), a.id());
                    }
                } else {
                    var a = this.exact.get(j);
                    var b = this.exact.get(i);
                    if (ScalarComparison.order(a.key(), b.key()) == 0) {
                        throw failure("DUPLICATE_KEY", b.id(), a.id());
                    }
                }
            }
        }
        preparationChars = chars;
        contentHash = hash(range);
    }

    private void requireRow(String row, TypedValue value, TypedValue.Type type, HashSet<String> ids) {
        if (!validId(row) || !validValue(value, type)) throw failure("INVALID_ROW", row, null);
        if (!ids.add(row)) throw failure("DUPLICATE_ROW_ID", row, row);
    }

    private static boolean validValue(TypedValue value, TypedValue.Type type) {
        return value != null && value.type() == type && ScalarComparison.validValue(value);
    }

    private static boolean validBound(TypedValue value) {
        return value == null || ScalarComparison.validValue(value);
    }

    private static TypedValue.Decimal bound(BigDecimal value) {
        return value == null ? null : new TypedValue.Decimal(value);
    }

    private static boolean before(BigDecimal lower, BigDecimal upper) {
        return lower == null || upper == null || ScalarComparison.order(bound(lower), bound(upper)) < 0;
    }

    private IllegalArgumentException failure(String code, String row, String other) {
        return new IllegalArgumentException(code + (validId(id) ? " table=" + id : "")
                + (validId(row) ? " row=" + row : "") + (other == null ? "" : " conflictsWith=" + other));
    }

    public static boolean validId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    static long chars(TypedValue value) {
        if (value instanceof TypedValue.Decimal decimal) {
            return decimal.value().precision() + Math.abs((long) decimal.value().scale()) + 2;
        }
        if (value instanceof TypedValue.Text text) return text.value().length();
        return value == null ? 0 : 1;
    }

    private String hash(boolean range) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
                out.writeBytes("FLE_RULE_TABLE_V1");
                string(out, range ? "RANGE" : "EXACT");
                string(out, id);
                string(out, inputType.name());
                string(out, resultType.name());
                out.writeInt(rowCount());
                for (var row : ranges) {
                    string(out, row.id());
                    boundary(out, row.lowerInclusive());
                    boundary(out, row.upperExclusive());
                    value(out, row.result());
                }
                for (var row : exact) {
                    string(out, row.id());
                    value(out, row.key());
                    value(out, row.result());
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static void string(DataOutputStream out, String text) throws IOException {
        out.writeInt(text.length());
        out.writeChars(text);
    }

    private static void boundary(DataOutputStream out, BigDecimal boundary) throws IOException {
        out.writeBoolean(boundary != null);
        if (boundary != null) value(out, bound(boundary));
    }

    private static void value(DataOutputStream out, TypedValue value) throws IOException {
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
    public String contentHash() { return contentHash; }
    public TypedValue.Type inputType() { return inputType; }
    public TypedValue.Type resultType() { return resultType; }
    public List<RangeRow> rangeRows() { return ranges; }
    public List<ExactRow> exactRows() { return exact; }
    public int rowCount() { return ranges.size() + exact.size(); }
    public long preparationChars() { return preparationChars; }
}
