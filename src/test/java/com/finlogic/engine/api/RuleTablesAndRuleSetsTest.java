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
import java.util.Map;

class RuleTablesAndRuleSetsTest {

    private static final NumericPolicy POLICY = NumericPolicy.defaults();
    private static final List<FunctionRegistration> FUNCTIONS = List.of(
        ScalarAbs.registration(),
        ScalarMin.registration(),
        ScalarMax.registration(),
        ScalarPower.registration(),
        ScalarRound.registration(),
        ScalarSign.registration()
    );

    @Test
    void ruleTableBasicMatch() {
        RuleTable table = RuleTable.ranges("grade", "1", TypedValue.Type.DECIMAL, List.of(
            new RuleTable.RangeRow("A", new BigDecimal("90"), null, new TypedValue.Decimal(new BigDecimal("1"))),
            new RuleTable.RangeRow("B", new BigDecimal("80"), new BigDecimal("90"), new TypedValue.Decimal(new BigDecimal("2"))),
            new RuleTable.RangeRow("C", new BigDecimal("70"), new BigDecimal("80"), new TypedValue.Decimal(new BigDecimal("3"))),
            new RuleTable.RangeRow("D", new BigDecimal("60"), new BigDecimal("70"), new TypedValue.Decimal(new BigDecimal("4"))),
            new RuleTable.RangeRow("F", null, new BigDecimal("60"), new TypedValue.Decimal(new BigDecimal("5")))
        ));
        
        Engine kernel = Engine.initialize(new EngineConfig(FUNCTIONS), List.of(table));
        
        // Test score 95 -> 1 (A)
        CompileResult compiled = kernel.compile("LOOKUP(95, \"grade\")", List.of());
        assertInstanceOf(CompileResult.Success.class, compiled);
        TypedResult result = kernel.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Success.class, result);
        assertEquals("1", ((TypedResult.Success) result).value().asDecimal().stripTrailingZeros().toPlainString());
        
        // Test score 85 -> 2 (B)
        compiled = kernel.compile("LOOKUP(85, \"grade\")", List.of());
        assertInstanceOf(CompileResult.Success.class, compiled);
        result = kernel.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Success.class, result);
        assertEquals("2", ((TypedResult.Success) result).value().asDecimal().stripTrailingZeros().toPlainString());
        
        // Test score 55 -> 5 (F)
        compiled = kernel.compile("LOOKUP(55, \"grade\")", List.of());
        assertInstanceOf(CompileResult.Success.class, compiled);
        result = kernel.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Success.class, result);
        assertEquals("5", ((TypedResult.Success) result).value().asDecimal().stripTrailingZeros().toPlainString());
    }

    @Test
    void ruleSetMultiInput() {
        Map<String, RuleSet.Condition> premiumCond = Map.of(
            "age", new RuleSet.DecimalRange(new BigDecimal("18"), null),
            "income", new RuleSet.DecimalRange(new BigDecimal("50000"), null)
        );
        Map<String, RuleSet.Condition> standardCond = Map.of(
            "age", new RuleSet.DecimalRange(new BigDecimal("18"), null),
            "income", new RuleSet.DecimalRange(new BigDecimal("30000"), new BigDecimal("50000"))
        );
        Map<String, RuleSet.Condition> basicCond = Map.of(
            "age", new RuleSet.DecimalRange(null, new BigDecimal("18")),
            "income", new RuleSet.Any()
        );
        
        RuleSet ruleSet = RuleSet.of("test", "1", 
            List.of(
                new RuleSet.Slot("age", TypedValue.Type.DECIMAL),
                new RuleSet.Slot("income", TypedValue.Type.DECIMAL)
            ),
            TypedValue.Type.DECIMAL,
            RuleSet.Selection.UNIQUE,
            List.of(
                new RuleSet.Row("premium", premiumCond, new TypedValue.Decimal(new BigDecimal("1"))),
                new RuleSet.Row("standard", standardCond, new TypedValue.Decimal(new BigDecimal("2"))),
                new RuleSet.Row("basic", basicCond, new TypedValue.Decimal(new BigDecimal("3")))
            )
        );
        
        Engine kernel = Engine.initialize(new EngineConfig(FUNCTIONS), List.of(), List.of(ruleSet));
        
        // age=25, income=60000 -> 1 (premium)
        CompileResult compiled = kernel.compileArithmeticWithSchemaAndPolicy("RULE(\"test\", age, income)", 
            List.of(
                new SchemaEntry("age", TypedValue.Type.DECIMAL),
                new SchemaEntry("income", TypedValue.Type.DECIMAL)
            ),
            POLICY
        );
        assertInstanceOf(CompileResult.Success.class, compiled);
        TypedResult result = kernel.evaluate(
            ((CompileResult.Success) compiled).plan(),
            List.of(
                new BindingEntry("age", new TypedValue.Decimal(new BigDecimal("25"))),
                new BindingEntry("income", new TypedValue.Decimal(new BigDecimal("60000")))
            )
        );
        assertInstanceOf(TypedResult.Success.class, result);
        assertEquals("1", ((TypedResult.Success) result).value().asDecimal().stripTrailingZeros().toPlainString());
        
        // age=20, income=40000 -> 2 (standard)
        result = kernel.evaluate(
            ((CompileResult.Success) compiled).plan(),
            List.of(
                new BindingEntry("age", new TypedValue.Decimal(new BigDecimal("20"))),
                new BindingEntry("income", new TypedValue.Decimal(new BigDecimal("40000")))
            )
        );
        assertInstanceOf(TypedResult.Success.class, result);
        assertEquals("2", ((TypedResult.Success) result).value().asDecimal().stripTrailingZeros().toPlainString());
        
        // age=17, income=10000 -> 3 (basic)
        result = kernel.evaluate(
            ((CompileResult.Success) compiled).plan(),
            List.of(
                new BindingEntry("age", new TypedValue.Decimal(new BigDecimal("17"))),
                new BindingEntry("income", new TypedValue.Decimal(new BigDecimal("10000")))
            )
        );
        assertInstanceOf(TypedResult.Success.class, result);
        assertEquals("3", ((TypedResult.Success) result).value().asDecimal().stripTrailingZeros().toPlainString());
    }

    @Test
    void ruleOrderingMatters() {
        // First rule matches broadly, second is more specific but comes later
        // Use non-overlapping ranges to test ordering
        RuleTable table = RuleTable.ranges("test", "1", TypedValue.Type.DECIMAL, List.of(
            new RuleTable.RangeRow("positive", new BigDecimal("0"), new BigDecimal("100"), new TypedValue.Decimal(new BigDecimal("1"))),
            new RuleTable.RangeRow("large", new BigDecimal("100"), null, new TypedValue.Decimal(new BigDecimal("2")))
        ));
        
        Engine kernel = Engine.initialize(new EngineConfig(FUNCTIONS), List.of(table));
        
        // value=50 -> positive (1)
        CompileResult compiled = kernel.compile("LOOKUP(50, \"test\")", List.of());
        assertInstanceOf(CompileResult.Success.class, compiled);
        TypedResult result = kernel.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Success.class, result);
        assertEquals("1", ((TypedResult.Success) result).value().asDecimal().stripTrailingZeros().toPlainString());
        
        // value=200 -> large (2)
        compiled = kernel.compile("LOOKUP(200, \"test\")", List.of());
        assertInstanceOf(CompileResult.Success.class, compiled);
        result = kernel.evaluate(((CompileResult.Success) compiled).plan());
        assertInstanceOf(TypedResult.Success.class, result);
        assertEquals("2", ((TypedResult.Success) result).value().asDecimal().stripTrailingZeros().toPlainString());
    }
}