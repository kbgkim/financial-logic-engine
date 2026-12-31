# Quick Start

This example is a draft for the v0.1.0 Kernel. Verify it against the approved release JAR before publication.

## Build the Kernel

In a completed checkout, run Gradle 8.14.4 with JDK 17.

```sh
gradle --no-daemon build
```

Save this example as `QuickStart.java` in the checkout root.

```java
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
```

## Run the example

### Linux or macOS

```sh
javac --release 17 -cp build/libs/engine-kernel-0.1.0.jar -d build/quickstart QuickStart.java
java -cp "build/quickstart:build/libs/engine-kernel-0.1.0.jar" QuickStart
```

### Windows PowerShell

```powershell
javac --release 17 -cp build/libs/engine-kernel-0.1.0.jar -d build/quickstart QuickStart.java
java -cp "build/quickstart;build/libs/engine-kernel-0.1.0.jar" QuickStart
```

The expected output is `14`.
