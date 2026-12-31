package com.finlogic.engine.internal;

import com.finlogic.engine.api.SourceSpan;
import com.finlogic.engine.api.TypedValue;
import java.math.BigDecimal;
import java.math.BigInteger;

import static com.finlogic.engine.api.TypedResult.ErrorCode.ARITHMETIC_ERROR;
import static com.finlogic.engine.internal.WorkLedger.Stage.*;

/** The compact Division path covered by estimator EXACT_ONLY_V01 version 1. */
final class V01Division {
    private static final int COMPACT_PRODUCT_DIGITS = 18;
    private static final BigInteger FIVE = BigInteger.valueOf(5);

    record Operand(BigDecimal value, int width, int scale, int literalLength) {
        private Operand(BigDecimal value, V01Issuance.Evidence evidence) {
            this(value, evidence.width(), evidence.scale(), evidence.token().text().length());
        }
    }

    private V01Division() {}

    static TypedValue evaluate(V01Issuance.Binding binding, WorkLedger ledger, Trace trace) {
        var provenance = binding.provenance();
        var leftLiteral = provenance.literals().left();
        var rightLiteral = provenance.literals().right();
        var left = ((TypedValue.Decimal) leftLiteral.value()).value();
        var right = ((TypedValue.Decimal) rightLiteral.value()).value();
        var operator = provenance.division().operator().span();
        var result = new TypedValue.Decimal(divide(new Operand(left, provenance.evidence().left()),
                new Operand(right, provenance.evidence().right()),
                binding.snapshot().limits(), ledger, operator));
        trace.record(leftLiteral.span(), leftLiteral.value());
        trace.record(rightLiteral.span(), rightLiteral.value());
        trace.record(provenance.division().span(), result);
        return result;
    }

    // The public path supplies only validated V01 operands. Internal arithmetic fixtures
    // supply known metadata to exercise additional compact values and error boundaries.
    static BigDecimal divide(Operand left, Operand right, V01PolicySnapshot.Limits limits,
                             WorkLedger ledger, SourceSpan operator) {
        // D0. A zero divisor is diagnosed before any Division reservation.
        if (right.value().signum() == 0) throw new ExpressionFailure(ARITHMETIC_ERROR, operator, "Division by zero");
        int width = Math.max(left.width(), right.width());
        var work = ledger.operation(operator);
        try {
            long unit = WorkLedger.cost(width);
            work.enter(D1, unit);
            checkInput(left, limits, operator);
            checkInput(right, limits, operator);
            int preferredScale = Math.subtractExact(left.scale(), right.scale());
            int sign = left.value().signum() * right.value().signum();
            if (sign == 0) {
                checkResultBounds(1, preferredScale, limits, operator);
                work.enter(D5, WorkLedger.cost(1));
                return createResult(0L, preferredScale, limits, operator);
            }

            int bits = Math.floorDiv(Math.addExact(Math.multiplyExact(10, width), 2), 3);
            int maxRemainders = Math.multiplyExact(2, bits);
            work.enter(D2, Math.multiplyExact(Math.addExact(maxRemainders, 2), unit));
            var numerator = left.value().unscaledValue().abs();
            var denominator = right.value().unscaledValue().abs();
            var divisor = gcd(numerator, denominator, maxRemainders, operator);
            numerator = numerator.divide(divisor);
            denominator = denominator.divide(divisor);

            work.enter(D3, unit);
            int twos = denominator.getLowestSetBit();
            var odd = denominator.shiftRight(twos);
            int fives = removeFives(odd, right.width(), work, operator);

            work.enter(D4, unit);
            int k = Math.max(twos, fives);
            int twoExponent = Math.subtractExact(k, twos);
            int fiveExponent = Math.subtractExact(k, fives);
            int scale = Math.addExact(preferredScale, k);
            int exponent = Math.max(twoExponent, fiveExponent);
            int productDigits = Math.addExact(left.width(), exponent);
            int powerDigits = Math.incrementExact(exponent);
            checkResultBounds(productDigits, scale, limits, operator);
            if (productDigits > COMPACT_PRODUCT_DIGITS) {
                throw WorkLedger.limit(operator, "Unsupported V01 compact result bound");
            }

            long constructCost = WorkLedger.cost(productDigits);
            long d5Cost = constructCost;
            if (exponent > 0) {
                // Starting at base needs exponent-1 multiplies, including one square for V01.
                long powerCost = Math.multiplyExact(exponent - 1L, WorkLedger.cost(powerDigits));
                long multiplyCost = WorkLedger.cost(Math.max(productDigits, powerDigits));
                d5Cost = Math.addExact(Math.addExact(powerCost, multiplyCost), constructCost);
            }
            work.enter(D5, d5Cost);
            long power = 1;
            if (exponent > 0) {
                long base = twoExponent > 0 ? 2 : 5;
                power = base;
                for (int i = 1; i < exponent; i++) power = Math.multiplyExact(power, base);
            }
            long coefficient = numerator.longValueExact();
            if (exponent > 0) coefficient = Math.multiplyExact(coefficient, power);
            return createResult(sign < 0 ? Math.negateExact(coefficient) : coefficient, scale, limits, operator);
        } catch (ArithmeticException failure) {
            throw WorkLedger.limit(operator, "V01 Division bound exceeded");
        }
    }

    private static BigDecimal createResult(long coefficient, int scale, V01PolicySnapshot.Limits limits,
                                           SourceSpan operator) {
        BigDecimal result = BigDecimal.valueOf(coefficient, scale);
        checkResultBounds(result.precision(), result.scale(), limits, operator);
        return result;
    }

    private static int removeFives(BigInteger odd, int width, WorkLedger.Operation work, SourceSpan operator) {
        if (BigInteger.ONE.equals(odd)) return 0;
        int bits = odd.bitLength();
        int digits = Math.min(width, Math.floorDiv(Math.addExact(bits, 2), 3));
        int slots = Math.min(Math.floorDiv(Math.incrementExact(bits), 2),
                Math.floorDiv(Math.incrementExact(Math.multiplyExact(3, digits)), 2));
        work.enter(D3, Math.multiplyExact(slots, WorkLedger.cost(digits)));
        for (int fives = 0; fives < slots; fives++) {
            var pair = odd.divideAndRemainder(FIVE);
            if (pair[1].signum() != 0) {
                throw new ExpressionFailure(ARITHMETIC_ERROR, operator, "Non-terminating exact division");
            }
            odd = pair[0];
            if (BigInteger.ONE.equals(odd)) return fives + 1;
        }
        throw WorkLedger.limit(operator, "V01 factor removal bound exceeded");
    }

    private static BigInteger gcd(BigInteger left, BigInteger right, int maximum, SourceSpan operator) {
        if (left.compareTo(right) < 0) {
            var smaller = left;
            left = right;
            right = smaller;
        }
        for (int step = 0; step < maximum; step++) {
            var remainder = left.remainder(right);
            if (remainder.signum() == 0) return right;
            left = right;
            right = remainder;
        }
        throw WorkLedger.limit(operator, "V01 Euclidean step bound exceeded");
    }

    private static void checkInput(Operand evidence, V01PolicySnapshot.Limits limits,
                                   SourceSpan operator) {
        if (evidence.literalLength() > limits.maxLiteralLength()
                || evidence.width() <= 0 || evidence.width() > limits.maxInputPrecision()
                || evidence.width() > limits.maxIntermediateDigits()
                || Math.abs((long) evidence.scale()) > limits.maxInputAbsScale()) {
            throw WorkLedger.limit(operator, "V01 input size limit exceeded");
        }
    }

    static void checkResultBounds(int digits, int scale, V01PolicySnapshot.Limits limits, SourceSpan operator) {
        if (digits > limits.maxIntermediateDigits() || digits > limits.maxResultPrecision()
                || Math.abs((long) scale) > limits.maxResultAbsScale()) {
            throw WorkLedger.limit(operator, "V01 result size limit exceeded");
        }
    }
}
