package com.finlogic.engine.internal;

import com.finlogic.engine.api.TypedValue;
import com.finlogic.engine.spi.FunctionOutcome;
import com.finlogic.engine.spi.InvocationContext;
import com.finlogic.engine.spi.ManagedFunction;
import java.util.List;
import java.util.OptionalInt;

final class AddNonnegative implements ManagedFunction {
    @Override
    public FunctionOutcome invoke(List<TypedValue> arguments, InvocationContext context) {
        var left = (TypedValue.Decimal) arguments.get(0);
        var right = (TypedValue.Decimal) arguments.get(1);
        if (left.value().signum() < 0) return invalid(0);
        if (right.value().signum() < 0) return invalid(1);
        return new FunctionOutcome.Success(context.add(left, right));
    }

    private static FunctionOutcome invalid(int index) {
        return new FunctionOutcome.Failure(FunctionOutcome.FailureKind.INVALID_ARGUMENT, OptionalInt.of(index));
    }
}
