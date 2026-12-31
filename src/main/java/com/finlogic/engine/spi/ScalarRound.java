package com.finlogic.engine.spi;

import com.finlogic.engine.api.TypedValue;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.OptionalInt;

import static com.finlogic.engine.api.TypedValue.Type.DECIMAL;
import static com.finlogic.engine.api.NumericPolicy.MAX_ABSOLUTE_SCALE;
import static com.finlogic.engine.api.NumericPolicy.MAX_PRECISION;
import static com.finlogic.engine.spi.FunctionOutcome.FailureKind.ARITHMETIC_ERROR;
import static com.finlogic.engine.spi.FunctionRegistration.Determinism.PURE_DETERMINISTIC;
import static com.finlogic.engine.spi.FunctionRegistration.ExecutionTrait.STATELESS;

/** Scalar DECIMAL ROUND with an explicit, integer-valued scale. */
public final class ScalarRound {
    public static final String ID = "ROUND";
    public static final String VERSION = "1";
    private static final int MAX_SCALE = 18;
    private static final BigDecimal MIN_SCALE_VALUE = BigDecimal.valueOf(-MAX_SCALE);
    private static final BigDecimal MAX_SCALE_VALUE = BigDecimal.valueOf(MAX_SCALE);
    // General numeric bounds: 512 digits + scale delta at most 2018.
    // Two passes at the WorkLedger rate for 2530 digits (40 groups of 64).
    private static final long WORK_UNITS = 3202;

    private ScalarRound() {}

    public static FunctionRegistration registration() {
        return new FunctionRegistration(ID, List.of(DECIMAL, DECIMAL), DECIMAL,
                (arguments, context) -> {
                    var value = ((TypedValue.Decimal) arguments.get(0)).value();
                    var requested = ((TypedValue.Decimal) arguments.get(1)).value();
                    boolean hasNumericPolicy = context.numericPolicy().isPresent();
                    if (!hasNumericPolicy && (outsideNumericBounds(value) || outsideNumericBounds(requested))) {
                        return new FunctionOutcome.Failure(ARITHMETIC_ERROR, OptionalInt.empty());
                    }
                    if (requested.scale() > 0 || requested.compareTo(MIN_SCALE_VALUE) < 0
                            || requested.compareTo(MAX_SCALE_VALUE) > 0) {
                        return invalidScale();
                    }
                    int scale = requested.intValueExact();
                    var result = value.setScale(scale, RoundingMode.HALF_UP);
                    if (!hasNumericPolicy && outsideNumericBounds(result)) {
                        return new FunctionOutcome.Failure(ARITHMETIC_ERROR, OptionalInt.empty());
                    }
                    return new FunctionOutcome.Success(new TypedValue.Decimal(result));
                }, STATELESS, VERSION, WORK_UNITS, PURE_DETERMINISTIC);
    }

    private static boolean outsideNumericBounds(BigDecimal value) {
        return Math.abs((long) value.scale()) > MAX_ABSOLUTE_SCALE
                || value.unscaledValue().bitLength() > 1701 || value.precision() > MAX_PRECISION;
    }

    private static FunctionOutcome.Failure invalidScale() {
        return new FunctionOutcome.Failure(FunctionOutcome.FailureKind.INVALID_ARGUMENT, OptionalInt.of(1));
    }
}
