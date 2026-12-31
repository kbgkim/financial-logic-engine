package com.finlogic.engine.api;

import com.finlogic.engine.spi.FunctionRegistration;
import com.finlogic.engine.spi.ScalarRound;
import com.finlogic.engine.spi.ScalarSign;
import java.util.List;

/** Additional registrations. The engine always supplies its built-in functions. */
public record EngineConfig(List<FunctionRegistration> functions) {
    public EngineConfig {
        functions = List.copyOf(functions);
    }

    /** Opts into the kernel's scalar SIGN@1 and ROUND@1 registrations. */
    public static EngineConfig withScalarFunctions() {
        return new EngineConfig(List.of(ScalarSign.registration(), ScalarRound.registration()));
    }
}
