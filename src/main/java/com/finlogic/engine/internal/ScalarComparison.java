package com.finlogic.engine.internal;

import com.finlogic.engine.api.SourceSpan;
import com.finlogic.engine.api.TypedValue;
import com.finlogic.engine.api.TypedValue.Type;

import java.math.BigDecimal;
import java.math.BigInteger;

import static com.finlogic.engine.api.NumericPolicy.MAX_ABSOLUTE_SCALE;
import static com.finlogic.engine.api.NumericPolicy.MAX_PRECISION;
import static com.finlogic.engine.api.TypedResult.ErrorCode.TYPE_ERROR;

public final class ScalarComparison {
    private static final BigInteger MAX = BigInteger.ONE.shiftLeft(1701).subtract(BigInteger.ONE);
    private static final BigInteger MIN = MAX.negate();

    private ScalarComparison() {}

    static boolean isOperator(Lexer.Kind kind) {
        return switch (kind) {
            case EQ, NE, LT, LE, GT, GE -> true;
            default -> false;
        };
    }

    static void requireTypes(Lexer.Token operator, Type left, Type right) {
        requireTypes(operator.kind(), operator.span(), left, right);
    }

    private static void requireTypes(Lexer.Kind kind, SourceSpan span, Type left, Type right) {
        if (left != right || (left != Type.DECIMAL && kind != Lexer.Kind.EQ && kind != Lexer.Kind.NE)) {
            throw new ExpressionFailure(TYPE_ERROR, span, "Incompatible comparison operands");
        }
    }

    static boolean exceedsMagnitude(BigInteger coefficient) {
        return coefficient.compareTo(MIN) < 0 || coefficient.compareTo(MAX) > 0;
    }

    static TypedValue.Bool evaluate(Ast.Binary binary, TypedValue left, TypedValue right, WorkLedger ledger) {
        Lexer.Token operator = binary.operator();
        return compare(operator.kind(), operator.span(), left, binary.left().span(),
                right, binary.right().span(), ledger);
    }

    static TypedValue.Bool compare(Lexer.Kind kind, SourceSpan operator, TypedValue left, SourceSpan leftSpan,
                                   TypedValue right, SourceSpan rightSpan, WorkLedger ledger) {
        requireTypes(kind, operator, left.type(), right.type());
        int leftSize = guard(left, leftSpan);
        int rightSize = guard(right, rightSpan);
        long blocks = (Math.max(leftSize, rightSize) + 63L) / 64;
        long units = switch (left.type()) {
            case DECIMAL -> 1 + 3 * blocks * blocks;
            case STRING -> 1 + blocks;
            case BOOLEAN -> 1;
        };
        ledger.operation(operator).enter(WorkLedger.Stage.GENERAL, units);

        int order = order(left, right, leftSize, rightSize);
        return new TypedValue.Bool(switch (kind) {
            case EQ -> order == 0;
            case NE -> order != 0;
            case LT -> order < 0;
            case LE -> order <= 0;
            case GT -> order > 0;
            case GE -> order >= 0;
            default -> throw new IllegalStateException("Invalid comparison operator");
        });
    }

    public static boolean validValue(TypedValue value) {
        try {
            guard(value, null);
            return true;
        } catch (ExpressionFailure failure) {
            return false;
        }
    }

    /** Compares previously validated values of the same type. */
    public static int order(TypedValue left, TypedValue right) {
        if (left instanceof TypedValue.Decimal a && right instanceof TypedValue.Decimal b) {
            return compareDecimals(a.value(), b.value(), a.value().precision(), b.value().precision());
        }
        return left.equals(right) ? 0 : 1;
    }

    private static int order(TypedValue left, TypedValue right, int leftSize, int rightSize) {
        if (left instanceof TypedValue.Decimal a && right instanceof TypedValue.Decimal b) {
            return compareDecimals(a.value(), b.value(), leftSize, rightSize);
        }
        return left.equals(right) ? 0 : 1;
    }

    static int guard(TypedValue value, SourceSpan span) {
        if (value instanceof TypedValue.Decimal decimal) {
            BigDecimal number = decimal.value();
            int scale = number.scale();
            if (scale < -MAX_ABSOLUTE_SCALE || scale > MAX_ABSOLUTE_SCALE) {
                throw WorkLedger.limit(span, "Decimal scale limit exceeded");
            }
            if (exceedsMagnitude(number.unscaledValue())) {
                throw WorkLedger.limit(span, "Decimal magnitude limit exceeded");
            }
            int precision = number.precision();
            if (precision > MAX_PRECISION) throw WorkLedger.limit(span, "Decimal precision limit exceeded");
            return precision;
        }
        if (value instanceof TypedValue.Text text) {
            int length = text.value().length();
            if (length > 4096) throw WorkLedger.limit(span, "String comparison length limit exceeded");
            return length;
        }
        return 0;
    }

    private static int compareDecimals(BigDecimal left, BigDecimal right, int leftPrecision, int rightPrecision) {
        int sign = left.signum();
        if (sign != right.signum()) return Integer.compare(sign, right.signum());
        if (sign == 0) return 0;
        int magnitude = Long.compare(leftPrecision - (long) left.scale(), rightPrecision - (long) right.scale());
        // Equal adjusted exponents imply that the scale gap equals the precision gap (at most 511).
        return magnitude == 0 ? left.compareTo(right) : sign * magnitude;
    }
}
