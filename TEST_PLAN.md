# Synthetic test plan

Run this plan after the approved Kernel source and new synthetic tests are in the release tree. Write the JUnit tests under `src/test/java` using the public API and SPI. Use invented identifiers and values and record expected results independently of the implementation.

| Area | Cases and expected observations |
| --- | --- |
| Arithmetic and typed results | `2 + 3 * 4` yields decimal 14 and `(2 + 3) * 4` yields 20. Verify declared result types, explicit division and rounding policies, invalid syntax, and division by zero. Check structured error codes against the public contract. |
| Schema and bindings | Compile a synthetic amount-and-rate formula with declared decimal inputs. Evaluate the same plan with two bindings and compare against hand-calculated results. Check missing inputs and type mismatches. |
| Rule tables and rule sets | Use synthetic grade labels with lower- and upper-bound cases, a no-match case, and a case that exercises the documented rule ordering. Compare both the result and available match metadata against the selected rule. |
| Scalar functions and SPI | Explicitly register the planned functions. Check ABS, MIN, MAX and POWER on small decimal inputs with hand-calculated results. Verify versioned registration and the documented outcome when a registration is absent. |
| Standalone consumption | Build on a clean JDK 17 and Gradle 8.14.4 checkout. Run the Quick Start in a separate Java process using the generated Kernel JAR on its classpath and check for output `14`. |

Run `gradle --no-daemon clean build` and record the JDK and Gradle versions, test count, failures, Quick Start output and JAR SHA-256 for the exact release tree. Require a nonzero test count and a passing run before tagging.
