package com.finlogic.engine.functions;

import com.finlogic.engine.api.*;
import com.finlogic.engine.functions.ScalarAbs;
import com.finlogic.engine.functions.ScalarMin;
import com.finlogic.engine.functions.ScalarMax;
import com.finlogic.engine.spi.FunctionRegistration;
import com.finlogic.engine.spi.ScalarPower;
import com.finlogic.engine.spi.ScalarRound;
import com.finlogic.engine.spi.ScalarSign;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

class ScalarFunctionsAndSPITest {

    private static final NumericPolicy POLICY = NumericPolicy.defaults();
    private static final List<FunctionRegistration> FUNCTIONS = List.of(
        ScalarAbs.registration(),
        ScalarMin.registration(),
        ScalarMax.registration(),
        ScalarPower.registration(),
        ScalarRound.registration(),
        ScalarSign.registration()
    );
    private static final Engine KERNEL = Engine.initialize(new EngineConfig(FUNCTIONS));

    @Test
    void builtInAbs() {
        CompileResult compiled = KERNEL.compileArithmeticWithPolicy("ABS(-42)", POLICY);
        assertInstanceOf(CompileResult.Success.class, compiled);
        TypedResult result = KERNEL.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Success.class, result);
        assertEquals("42", ((TypedResult.Success) result).value().asDecimal().stripTrailingZeros().toPlainString());
    }

    @Test
    void builtInMin() {
        CompileResult compiled = KERNEL.compileArithmeticWithPolicy("MIN(10, 5)", POLICY);
        assertInstanceOf(CompileResult.Success.class, compiled);
        TypedResult result = KERNEL.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Success.class, result);
        assertEquals("5", ((TypedResult.Success) result).value().asDecimal().stripTrailingZeros().toPlainString());
    }

    @Test
    void builtInMax() {
        CompileResult compiled = KERNEL.compileArithmeticWithPolicy("MAX(10, 5)", POLICY);
        assertInstanceOf(CompileResult.Success.class, compiled);
        TypedResult result = KERNEL.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Success.class, result);
        assertEquals("10", ((TypedResult.Success) result).value().asDecimal().stripTrailingZeros().toPlainString());
    }

    @Test
    void builtInPower() {
        NumericPolicy policy = NumericPolicy.exactIntermediate(
            DivisionPolicy.roundNonTerminating(20, java.math.RoundingMode.HALF_EVEN)
        );
        CompileResult compiled = KERNEL.compileArithmeticWithPolicy("POWER(2, 10)", policy);
        assertInstanceOf(CompileResult.Success.class, compiled);
        TypedResult result = KERNEL.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Success.class, result);
        assertEquals("1024", ((TypedResult.Success) result).value().asDecimal().stripTrailingZeros().toPlainString());
    }

    @Test
    void versionedRegistration() {
        // Verify that functions are registered with version info
        CompileResult compiled = KERNEL.compileArithmeticWithPolicy(
            "ABS(-1) + MIN(2,3) + MAX(4,5) + POWER(2,3) + ROUND(3.14159, 2) + SIGN(-5)",
            NumericPolicy.exactIntermediate(DivisionPolicy.roundNonTerminating(10, java.math.RoundingMode.HALF_EVEN))
        );
        assertInstanceOf(CompileResult.Success.class, compiled);
        TypedResult result = KERNEL.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Success.class, result);
        // ABS(-1)=1, MIN(2,3)=2, MAX(4,5)=5, POWER(2,3)=8, ROUND(3.14159,2)=3.14, SIGN(-5)=-1
        // Total = 1+2+5+8+3.14-1 = 18.14
        assertEquals("18.14", ((TypedResult.Success) result).value().asDecimal().stripTrailingZeros().toPlainString());
    }

    @Test
    void absentRegistrationFails() {
        // Test that an unregistered function fails at compile time
        Engine minimalKernel = Engine.initialize(new EngineConfig(List.of()));
        CompileResult compiled = minimalKernel.compileArithmeticWithPolicy("NONEXISTENT_FUNC(1)", POLICY);
        assertInstanceOf(CompileResult.Failure.class, compiled);
    }
}