package com.finlogic.engine.spi;

import com.finlogic.engine.api.TypedValue;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.OptionalInt;

import static com.finlogic.engine.api.NumericPolicy.MAX_ABSOLUTE_SCALE;
import static com.finlogic.engine.api.NumericPolicy.MAX_PRECISION;
import static com.finlogic.engine.api.TypedValue.Type.DECIMAL;
import static com.finlogic.engine.spi.FunctionOutcome.FailureKind.ARITHMETIC_ERROR;
import static com.finlogic.engine.spi.FunctionOutcome.FailureKind.INVALID_ARGUMENT;
import static com.finlogic.engine.spi.FunctionRegistration.Determinism.PURE_DETERMINISTIC;
import static com.finlogic.engine.spi.FunctionRegistration.ExecutionTrait.STATELESS;

/** Exact DECIMAL power with a bounded nonnegative integer exponent. */
public final class ScalarPower {
    private static final int MAX_EXPONENT = MAX_PRECISION;
    private static final BigInteger MAX_EXPONENT_VALUE = BigInteger.valueOf(MAX_EXPONENT);
    private static final int MAX_EXPONENT_DIGITS = 3;
    // At most 18 multiplications for each power, plus four passes for checks and normalization.
    private static final long WORK_UNITS = 40L * 65;

    private ScalarPower() {}

    public static FunctionRegistration registration() {
        return new FunctionRegistration("POWER", List.of(DECIMAL, DECIMAL), DECIMAL,
                (arguments, context) -> evaluate(
                        ((TypedValue.Decimal) arguments.get(0)).value(),
                        ((TypedValue.Decimal) arguments.get(1)).value()),
                STATELESS, "1", WORK_UNITS, PURE_DETERMINISTIC);
    }

    private static FunctionOutcome evaluate(BigDecimal base, BigDecimal exponent) {
        if (outsideNumericBounds(base) || outsideNumericBounds(exponent)) {
            return arithmeticFailure();
        }
        int n = exponentValue(exponent);
        if (n < 0) {
            return new FunctionOutcome.Failure(INVALID_ARGUMENT, OptionalInt.of(1));
        }
        if (n == 0) return success(BigDecimal.ONE);

        long scale = (long) base.scale() * n;
        long digits = base.signum() == 0 ? 1 : (long) base.precision() * n;
        if (Math.abs(scale) > MAX_ABSOLUTE_SCALE || digits > MAX_PRECISION) {
            return arithmeticFailure();
        }
        if (n == 1) return success(base);
        if (base.signum() == 0) return success(new BigDecimal(BigInteger.ZERO, (int) scale));
        return success(new BigDecimal(exactPower(base.unscaledValue(), n), (int) scale));
    }

    private static boolean outsideNumericBounds(BigDecimal value) {
        return Math.abs((long) value.scale()) > MAX_ABSOLUTE_SCALE
                || value.unscaledValue().bitLength() > 1701 || value.precision() > MAX_PRECISION;
    }

    private static int exponentValue(BigDecimal exponent) {
        if (exponent.signum() < 0) return -1;
        if (exponent.signum() == 0) return 0;
        int scale = exponent.scale();
        long integerDigits = (long) exponent.precision() - scale;
        if (integerDigits <= 0 || integerDigits > MAX_EXPONENT_DIGITS) return -1;

        BigInteger integer = exponent.unscaledValue();
        if (scale > 0) {
            // integerDigits >= 1 puts scale at most at 511. The divisor fits in 512 digits.
            var quotient = integer.divideAndRemainder(exactPower(BigInteger.TEN, scale));
            if (quotient[1].signum() != 0) return -1;
            integer = quotient[0];
        } else if (scale < 0) {
            // integerDigits <= 3 puts the adjustment at most at two decimal places.
            integer = integer.multiply(exactPower(BigInteger.TEN, -scale));
        }
        return integer.compareTo(MAX_EXPONENT_VALUE) <= 0 ? integer.intValueExact() : -1;
    }

    private static BigInteger exactPower(BigInteger factor, int exponent) {
        BigInteger product = null;
        for (int remaining = exponent; remaining != 0; ) {
            if ((remaining & 1) != 0) {
                product = product == null ? factor : product.multiply(factor);
            }
            remaining >>>= 1;
            // Every factor and accumulated product corresponds to a power <= exponent.
            if (remaining != 0) factor = factor.multiply(factor);
        }
        return product;
    }

    private static FunctionOutcome.Success success(BigDecimal value) {
        return new FunctionOutcome.Success(new TypedValue.Decimal(value));
    }

    private static FunctionOutcome.Failure arithmeticFailure() {
        return new FunctionOutcome.Failure(ARITHMETIC_ERROR, OptionalInt.empty());
    }
}
