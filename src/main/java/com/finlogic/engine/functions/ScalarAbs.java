package com.finlogic.engine.functions;

import com.finlogic.engine.spi.FunctionOutcome;
import com.finlogic.engine.spi.FunctionRegistration;
import com.finlogic.engine.api.TypedValue;
import java.util.List;

import static com.finlogic.engine.api.TypedValue.Type.DECIMAL;
import static com.finlogic.engine.spi.FunctionRegistration.Determinism.PURE_DETERMINISTIC;
import static com.finlogic.engine.spi.FunctionRegistration.ExecutionTrait.STATELESS;

/** ABS@1 for exact DECIMAL values. */
public final class ScalarAbs {
    private ScalarAbs() {}

    public static FunctionRegistration registration() {
        return new FunctionRegistration("ABS", List.of(DECIMAL), DECIMAL, (arguments, context) -> {
            var left = (TypedValue.Decimal) arguments.get(0);
            boolean checkBounds = context.numericPolicy().isEmpty();
            if (checkBounds && DecimalFunctionSupport.outsideBounds(left.value())) {
                return DecimalFunctionSupport.rangeFailure(0);
            }
            return new FunctionOutcome.Success(left.value().signum() < 0
                    ? new TypedValue.Decimal(left.value().abs()) : left);
        }, STATELESS, "1", 131, PURE_DETERMINISTIC);
    }
}
