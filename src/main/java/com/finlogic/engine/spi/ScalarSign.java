package com.finlogic.engine.spi;

import com.finlogic.engine.api.TypedValue;
import java.math.BigDecimal;
import java.util.List;

import static com.finlogic.engine.api.TypedValue.Type.DECIMAL;
import static com.finlogic.engine.spi.FunctionRegistration.Determinism.PURE_DETERMINISTIC;
import static com.finlogic.engine.spi.FunctionRegistration.ExecutionTrait.STATELESS;

/** Scalar DECIMAL SIGN version 1. */
public final class ScalarSign {
    public static final String ID = "SIGN";
    public static final String VERSION = "1";

    private ScalarSign() {}

    public static FunctionRegistration registration() {
        return new FunctionRegistration(ID, List.of(DECIMAL), DECIMAL,
                (arguments, context) -> {
                    var decimal = (TypedValue.Decimal) arguments.get(0);
                    var sign = BigDecimal.valueOf(decimal.value().signum());
                    return new FunctionOutcome.Success(new TypedValue.Decimal(sign));
                }, STATELESS, VERSION, 2, PURE_DETERMINISTIC);
    }
}
