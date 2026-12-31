import com.finlogic.engine.api.CompileResult;
import com.finlogic.engine.api.Engine;
import com.finlogic.engine.api.EngineConfig;
import com.finlogic.engine.api.NumericPolicy;
import com.finlogic.engine.api.TypedResult;

public class QuickStart {
    public static void main(String[] args) {
        Engine kernel = Engine.initialize(EngineConfig.withScalarFunctions());
        CompileResult compiled = kernel.compileArithmeticWithPolicy(
            "2 + 3 * 4", NumericPolicy.defaults()
        );
        if (!(compiled instanceof CompileResult.Success success)) {
            throw new IllegalStateException("Compilation failed: " + compiled);
        }

        TypedResult evaluated = kernel.evaluate(success.plan());
        if (!(evaluated instanceof TypedResult.Success result)) {
            throw new IllegalStateException("Evaluation failed: " + evaluated);
        }

        System.out.println(result.value().asDecimal().stripTrailingZeros().toPlainString());
    }
}