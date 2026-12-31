# Financial Logic Engine Kernel

> **Language:** [English](README.md) | [한국어](README.ko.md)

Financial Logic Engine Kernel is a standalone Java 17 library for compiling and evaluating typed financial expressions. It provides arithmetic with configurable decimal policies, reusable compiled plans, typed bindings and structured results, rule tables and rule sets, and a versioned scalar function SPI.

## Project purpose

Financial Logic Engine Kernel separates financial calculation logic from business systems so that monetary computations can be expressed, compiled, and evaluated independently of the surrounding application. The kernel is designed for:

- **Precise, deterministic, and reproducible financial calculations** using `BigDecimal` decimal arithmetic with configurable division and rounding policies.
- **Independent and reusable Java library** with zero runtime dependencies.
- **Expression and business rule processing** through compilation into reusable plans, typed bindings, and structured results.
- **Long-term evolution** toward financial mathematics, financial product evaluation, and risk analysis.

The Kernel focuses strictly on calculation correctness and determinism. Runtime orchestration, adapter integration, and deployment concerns are kept outside its scope.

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
./gradlew --no-daemon build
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
./gradlew --no-daemon test
```

The tests cover arithmetic, schema binding, rule tables, scalar functions, and standalone consumption. See [TEST_PLAN.md](TEST_PLAN.md) for the synthetic test plan.

## Release notes

See [CHANGELOG.md](CHANGELOG.md) for the v0.1.0 release notes.

## Roadmap

See [ROADMAP.md](ROADMAP.md) for the project's long-term development direction.

## License

Apache-2.0 — see [LICENSE](LICENSE) for details.

Copyright 2026 kbgkim
