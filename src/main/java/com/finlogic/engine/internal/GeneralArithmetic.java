package com.finlogic.engine.internal;

import java.math.BigDecimal;
import java.math.BigInteger;

import com.finlogic.engine.api.DivisionPolicy;
import com.finlogic.engine.api.NumericPolicy;
import com.finlogic.engine.api.SourceSpan;

import static com.finlogic.engine.api.NumericPolicy.MAX_ABSOLUTE_SCALE;
import static com.finlogic.engine.api.NumericPolicy.MAX_INTERMEDIATE_DIGITS;
import static com.finlogic.engine.api.NumericPolicy.MAX_PRECISION;
import com.finlogic.engine.api.TypedResult.ErrorCode;

/** Managed arithmetic state for a single general evaluation. */
final class GeneralArithmetic {
    private static final BigInteger FIVE = BigInteger.valueOf(5);

    private final DivisionPolicy policy;
    private final WorkLedger ledger;

    WorkLedger ledger() { return ledger; }

    BigDecimal functionAdd(SourceSpan span, WorkLedger.Operation operation, BigDecimal left, BigDecimal right) {
        checkValue(span, left);
        checkValue(span, right);
        long scale = Math.max(left.scale(), right.scale());
        long digits = 1 + Math.max(left.precision() + scale - left.scale(),
                right.precision() + scale - right.scale());
        reserve(span, operation, digits, 1);
        var result = left.add(right);
        checkValue(span, result);
        return result;
    }

    GeneralArithmetic(DivisionPolicy policy) {
        this(NumericPolicy.exactIntermediate(policy));
    }

    GeneralArithmetic(NumericPolicy policy) {
        this(policy.division(), WorkLedger.general());
    }

    GeneralArithmetic(DivisionPolicy policy, WorkLedger ledger) {
        this.policy = policy;
        this.ledger = ledger;
    }

    BigDecimal unary(Lexer.Token operator, BigDecimal operand) {
        checkValue(operator.span(), operand);
        reserve(operator.span(), ledger.operation(operator.span()), operand.precision(), 1);
        return checked(operator, operator.kind() == Lexer.Kind.MINUS ? operand.negate() : operand);
    }

    BigDecimal binary(Lexer.Token operator, BigDecimal left, BigDecimal right) {
        checkValue(operator.span(), left);
        checkValue(operator.span(), right);
        var operation = ledger.operation(operator.span());
        if (operator.kind() == Lexer.Kind.SLASH) {
            return checked(operator, divide(operator, operation, left, right));
        }
        long difference = (long) left.scale() - right.scale();
        long digits = (long) left.precision() + right.precision();
        if (operator.kind() == Lexer.Kind.STAR) {
            checkScale(operator.span(), (long) left.scale() + right.scale());
        } else {
            digits = 1 + Math.max(left.precision() + Math.max(0, -difference),
                    right.precision() + Math.max(0, difference));
        }
        reserve(operator.span(), operation, digits, 1);
        return checked(operator, switch (operator.kind()) {
            case PLUS -> left.add(right);
            case MINUS -> left.subtract(right);
            case STAR -> left.multiply(right);
            default -> throw new IllegalStateException("Invalid arithmetic operator");
        });
    }

    private BigDecimal divide(Lexer.Token operator, WorkLedger.Operation operation,
                              BigDecimal left, BigDecimal right) {
        if (right.signum() == 0) throw arithmetic(operator, "Division by zero");
        long digits = Math.max(left.precision(), right.precision());
        // Bound reduction work using coefficient width before computing the gcd.
        reserve(operator.span(), operation, digits, 8 * digits);
        var numerator = left.unscaledValue();
        var denominator = right.unscaledValue().abs();
        var gcd = numerator.abs().gcd(denominator);
        var reduced = denominator.divide(gcd);
        int twos = reduced.getLowestSetBit();
        reduced = reduced.shiftRight(twos);
        int fives = 0;
        while (!reduced.equals(BigInteger.ONE)) {
            var pair = reduced.divideAndRemainder(FIVE);
            if (pair[1].signum() != 0) {
                var fallback = policy.fallback();
                if (fallback == null) throw arithmetic(operator, "Nonterminating decimal quotient");
                reserve(operator.span(), operation, 2 * digits + fallback.getPrecision() + 2, 1);
                try {
                    return left.divide(right, fallback);
                } catch (ArithmeticException failure) {
                    throw arithmetic(operator, "Division requires rounding");
                }
            }
            reduced = pair[0];
            fives++;
        }
        long scale = (long) left.scale() - right.scale() + Math.max(twos, fives);
        checkScale(operator.span(), scale);
        int power = Math.max(twos, fives);
        reserve(operator.span(), operation, left.precision() + (long) power + 1, 3);
        var coefficient = numerator.divide(gcd).shiftLeft(power - twos)
                .multiply(FIVE.pow(power - fives));
        if (right.signum() < 0) coefficient = coefficient.negate();
        return new BigDecimal(coefficient, (int) scale);
    }

    BigDecimal quantize(SourceSpan span, BigDecimal raw, NumericPolicy.Quantization policy) {
        checkValue(span, raw);
        long delta = (long) policy.scale() - raw.scale();
        long digits = delta >= 0 ? raw.precision() + delta : Math.max(raw.precision(), 1 - delta);
        reserve(span, ledger.operation(span), digits, 1);
        BigDecimal result;
        try {
            result = raw.setScale(policy.scale(), policy.mode());
        } catch (ArithmeticException failure) {
            throw new ExpressionFailure(ErrorCode.ARITHMETIC_ERROR, span, "Final quantization requires rounding");
        }
        checkValue(span, result);
        return result;
    }

    private static void reserve(SourceSpan span, WorkLedger.Operation operation,
                                long digits, long passes) {
        if (digits > MAX_INTERMEDIATE_DIGITS) {
            throw WorkLedger.limit(span, "Intermediate digit limit exceeded");
        }
        long units;
        try {
            units = Math.multiplyExact(WorkLedger.cost(digits), passes);
        } catch (ArithmeticException failure) {
            throw WorkLedger.limit(span, "Arithmetic work estimate overflow");
        }
        operation.enter(WorkLedger.Stage.GENERAL, units);
    }

    private static BigDecimal checked(Lexer.Token operator, BigDecimal value) {
        checkValue(operator.span(), value);
        return value;
    }

    static void checkValue(SourceSpan span, BigDecimal value) {
        checkScale(span, value.scale());
        // A coefficient wider than this cannot fit 512 decimal digits.
        if (ScalarComparison.exceedsMagnitude(value.unscaledValue()) || value.precision() > MAX_PRECISION) {
            throw WorkLedger.limit(span, "Decimal precision limit exceeded");
        }
    }

    private static void checkScale(SourceSpan span, long scale) {
        if (scale < -MAX_ABSOLUTE_SCALE || scale > MAX_ABSOLUTE_SCALE) {
            throw WorkLedger.limit(span, "Decimal scale limit exceeded");
        }
    }

    private static ExpressionFailure arithmetic(Lexer.Token operator, String message) {
        return new ExpressionFailure(ErrorCode.ARITHMETIC_ERROR, operator.span(), message);
    }
}
