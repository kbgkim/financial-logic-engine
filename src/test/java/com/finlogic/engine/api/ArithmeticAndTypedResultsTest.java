package com.finlogic.engine.api;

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

class ArithmeticAndTypedResultsTest {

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
    void simpleArithmetic() {
        CompileResult compiled = KERNEL.compileArithmeticWithPolicy("2 + 3 * 4", POLICY);
        assertInstanceOf(CompileResult.Success.class, compiled);
        TypedResult evaluated = KERNEL.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Success.class, evaluated);
        assertEquals("14", ((TypedResult.Success) evaluated).value().asDecimal().stripTrailingZeros().toPlainString());
    }

    @Test
    void parenthesizedArithmetic() {
        CompileResult compiled = KERNEL.compileArithmeticWithPolicy("(2 + 3) * 4", POLICY);
        assertInstanceOf(CompileResult.Success.class, compiled);
        TypedResult evaluated = KERNEL.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Success.class, evaluated);
        assertEquals("20", ((TypedResult.Success) evaluated).value().asDecimal().stripTrailingZeros().toPlainString());
    }

    @Test
    void divisionWithPolicy() {
        NumericPolicy policy = NumericPolicy.exactIntermediate(
            DivisionPolicy.roundNonTerminating(10, java.math.RoundingMode.HALF_EVEN)
        );
        CompileResult compiled = KERNEL.compileArithmeticWithPolicy("10 / 3", policy);
        assertInstanceOf(CompileResult.Success.class, compiled);
        TypedResult evaluated = KERNEL.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Success.class, evaluated);
        // 10/3 with precision 10 = 3.333333333 (10 digits total, 9 after decimal)
        assertEquals("3.333333333", ((TypedResult.Success) evaluated).value().asDecimal().stripTrailingZeros().toPlainString());
    }

    @Test
    void invalidSyntax() {
        CompileResult compiled = KERNEL.compileArithmeticWithPolicy("2 +", POLICY);
        assertInstanceOf(CompileResult.Failure.class, compiled);
        CompileResult.Failure failure = (CompileResult.Failure) compiled;
        assertNotNull(failure.error().message());
    }

    @Test
    void divisionByZero() {
        CompileResult compiled = KERNEL.compileArithmeticWithPolicy("1 / 0", POLICY);
        assertInstanceOf(CompileResult.Success.class, compiled);
        TypedResult evaluated = KERNEL.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Failure.class, evaluated);
        TypedResult.Failure failure = (TypedResult.Failure) evaluated;
        assertNotNull(failure.message());
    }
}