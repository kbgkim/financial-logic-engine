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

import java.math.BigDecimal;
import java.util.List;

class SchemaAndBindingsTest {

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
    void compileWithSchemaAndEvaluateWithBindings() {
        // Compile with declared decimal inputs using compileArithmeticWithSchemaAndPolicy
        CompileResult compiled = KERNEL.compileArithmeticWithSchemaAndPolicy(
            "amount * rate / 100",
            List.of(
                new SchemaEntry("amount", TypedValue.Type.DECIMAL),
                new SchemaEntry("rate", TypedValue.Type.DECIMAL)
            ),
            POLICY
        );
        if (compiled instanceof CompileResult.Failure failure) {
            System.out.println("Compilation failed: " + failure.error().message());
            fail("Compilation failed: " + failure.error().message());
        }
        assertInstanceOf(CompileResult.Success.class, compiled);
        
        // First binding: amount=1000, rate=5
        TypedResult result1 = KERNEL.evaluate(
            ((CompileResult.Success) compiled).plan(),
            List.of(
                new BindingEntry("amount", new TypedValue.Decimal(new BigDecimal("1000"))),
                new BindingEntry("rate", new TypedValue.Decimal(new BigDecimal("5")))
            )
        );
        assertInstanceOf(TypedResult.Success.class, result1);
        assertEquals("50", ((TypedResult.Success) result1).value().asDecimal().stripTrailingZeros().toPlainString());
        
        // Second binding: amount=2500, rate=3.5
        TypedResult result2 = KERNEL.evaluate(
            ((CompileResult.Success) compiled).plan(),
            List.of(
                new BindingEntry("amount", new TypedValue.Decimal(new BigDecimal("2500"))),
                new BindingEntry("rate", new TypedValue.Decimal(new BigDecimal("3.5")))
            )
        );
        assertInstanceOf(TypedResult.Success.class, result2);
        assertEquals("87.5", ((TypedResult.Success) result2).value().asDecimal().stripTrailingZeros().toPlainString());
    }

    @Test
    void missingInput() {
        CompileResult compiled = KERNEL.compileArithmeticWithSchemaAndPolicy(
            "amount * rate",
            List.of(
                new SchemaEntry("amount", TypedValue.Type.DECIMAL),
                new SchemaEntry("rate", TypedValue.Type.DECIMAL)
            ),
            POLICY
        );
        assertInstanceOf(CompileResult.Success.class, compiled);
        
        // Missing rate binding
        TypedResult result = KERNEL.evaluate(
            ((CompileResult.Success) compiled).plan(),
            List.of(
                new BindingEntry("amount", new TypedValue.Decimal(new BigDecimal("100")))
            )
        );
        assertInstanceOf(TypedResult.Failure.class, result);
    }

    @Test
    void typeMismatch() {
        CompileResult compiled = KERNEL.compileArithmeticWithSchemaAndPolicy(
            "amount * 2",
            List.of(
                new SchemaEntry("amount", TypedValue.Type.DECIMAL)
            ),
            POLICY
        );
        assertInstanceOf(CompileResult.Success.class, compiled);
        
        // Provide string instead of decimal
        TypedResult result = KERNEL.evaluate(
            ((CompileResult.Success) compiled).plan(),
            List.of(
                new BindingEntry("amount", new TypedValue.Text("not-a-number"))
            )
        );
        assertInstanceOf(TypedResult.Failure.class, result);
    }
}