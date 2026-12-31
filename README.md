# Financial Logic Engine Kernel

Financial Logic Engine Kernel is a standalone Java 17 library for compiling and evaluating typed financial expressions. It provides arithmetic with configurable decimal policies, reusable compiled plans, typed bindings and structured results, rule tables and rule sets, and a versioned scalar function SPI.

## Features

- **Expression compilation and evaluation** — Compile arithmetic and logical expressions into reusable plans with typed inputs and results.
- **Decimal arithmetic** — Configurable division and rounding policies with `BigDecimal` precision.
- **Typed bindings and results** — Declare input schemas, bind values, and receive structured `TypedResult` outcomes.
- **Rule tables and rule sets** — Evaluate tabular decision logic with ordered rule matching and metadata.
- **Scalar function SPI** — Extend the kernel with versioned scalar functions (ABS, MIN, MAX, POWER, ROUND, SIGN, actual-days).
- **Zero runtime dependencies** — The kernel JAR has no external dependencies.

## Requirements

- Java 17 or later
- Gradle 8.14.4 (wrapper provided)

## Build

```sh
gradle --no-daemon build
```

A successful build produces `build/libs/engine-kernel-0.1.0.jar`.

## Quick Start

Save the following as `QuickStart.java`:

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

Compile and run:

```sh
# Linux / macOS
javac --release 17 -cp build/libs/engine-kernel-0.1.0.jar -d build/quickstart QuickStart.java
java -cp "build/quickstart:build/libs/engine-kernel-0.1.0.jar" QuickStart

# Windows PowerShell
javac --release 17 -cp build/libs/engine-kernel-0.1.0.jar -d build/quickstart QuickStart.java
java -cp "build/quickstart;build/libs/engine-kernel-0.1.0.jar" QuickStart
```

Expected output: `14`

## Project Structure

```
src/main/java/com/finlogic/engine/
├── api/           # Public API: Engine, policies, results, rules
├── functions/     # Built-in scalar function implementations
├── internal/      # Compiler, evaluator, parser, lexer (internal)
└── spi/           # Service Provider Interface for scalar functions
```

## Testing

Run the synthetic test suite:

```sh
gradle --no-daemon test
```

The tests cover arithmetic, schema binding, rule tables, scalar functions, and standalone consumption.

## License

Apache-2.0 — see [LICENSE](LICENSE) for details.

Copyright 2026 kbgkim