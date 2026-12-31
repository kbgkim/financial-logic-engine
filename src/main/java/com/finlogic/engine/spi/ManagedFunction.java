package com.finlogic.engine.spi;

import com.finlogic.engine.api.TypedValue;
import java.util.List;

/** Implementations declare their determinism and a work bound in their registration.
 * Pure implementations must avoid mutable state, external I/O, and the system clock.
 * A registered implementation must retain the semantics of its version for its lifetime.
 */
public interface ManagedFunction {
    FunctionOutcome invoke(List<TypedValue> arguments, InvocationContext context);
}
