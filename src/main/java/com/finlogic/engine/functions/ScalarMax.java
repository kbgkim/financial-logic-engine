package com.finlogic.engine.functions;

import com.finlogic.engine.spi.FunctionOutcome;
import com.finlogic.engine.spi.FunctionRegistration;
import com.finlogic.engine.api.TypedValue;
import java.util.List;

import static com.finlogic.engine.api.TypedValue.Type.DECIMAL;
import static com.finlogic.engine.spi.FunctionRegistration.Determinism.PURE_DETERMINISTIC;
import static com.finlogic.engine.spi.FunctionRegistration.ExecutionTrait.STATELESS;

/** MAX@1 for exact DECIMAL values. */
public final class ScalarMax {
    private ScalarMax() {}

    public static FunctionRegistration registration() {
        return new FunctionRegistration("MAX", List.of(DECIMAL, DECIMAL), DECIMAL, (arguments, context) -> {
            var left = (TypedValue.Decimal) arguments.get(0);
            boolean checkBounds = context.numericPolicy().isEmpty();
            if (checkBounds && DecimalFunctionSupport.outsideBounds(left.value())) {
                return DecimalFunctionSupport.rangeFailure(0);
            }
            var right = (TypedValue.Decimal) arguments.get(1);
            if (checkBounds && DecimalFunctionSupport.outsideBounds(right.value())) {
                return DecimalFunctionSupport.rangeFailure(1);
            }
            int order = DecimalFunctionSupport.compare(left.value(), right.value());
            return new FunctionOutcome.Success(order >= 0 ? left : right);
        }, STATELESS, "1", 326, PURE_DETERMINISTIC);
    }
}
