package com.finlogic.engine.functions;

import com.finlogic.engine.spi.FunctionOutcome;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.OptionalInt;

import static com.finlogic.engine.api.NumericPolicy.MAX_ABSOLUTE_SCALE;
import static com.finlogic.engine.api.NumericPolicy.MAX_PRECISION;
import static com.finlogic.engine.spi.FunctionOutcome.FailureKind.ARITHMETIC_ERROR;

final class DecimalFunctionSupport {
    private static final BigInteger MAX_COEFFICIENT = BigInteger.ONE.shiftLeft(1701).subtract(BigInteger.ONE);
    private static final BigInteger MIN_COEFFICIENT = MAX_COEFFICIENT.negate();

    private DecimalFunctionSupport() {}

    static boolean outsideBounds(BigDecimal value) {
        int scale = value.scale();
        if (scale < -MAX_ABSOLUTE_SCALE || scale > MAX_ABSOLUTE_SCALE) return true;
        var coefficient = value.unscaledValue();
        return coefficient.compareTo(MIN_COEFFICIENT) < 0
                || coefficient.compareTo(MAX_COEFFICIENT) > 0
                || value.precision() > MAX_PRECISION;
    }

    static FunctionOutcome.Failure rangeFailure(int argument) {
        return new FunctionOutcome.Failure(ARITHMETIC_ERROR, OptionalInt.of(argument));
    }

    static int compare(BigDecimal left, BigDecimal right) {
        int sign = left.signum();
        int rightSign = right.signum();
        if (sign != rightSign) return Integer.compare(sign, rightSign);
        if (sign == 0) return 0;
        int magnitude = Long.compare(left.precision() - (long) left.scale(),
                right.precision() - (long) right.scale());
        // Equal adjusted exponents bound the scale gap by the precision gap (511).
        return magnitude == 0 ? left.compareTo(right) : sign * magnitude;
    }
}
