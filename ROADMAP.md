# Roadmap

> **Language:** [English](ROADMAP.md) | [한국어](ROADMAP.ko.md)

This document describes the long-term development direction of Financial Logic Engine Kernel. Items listed here are exploratory and are **not** commitments to public release, scope, or schedule.

## Current state (v0.1.0)

The released Kernel provides:

- Java 17 library with expression compilation and evaluation
- Decimal arithmetic with configurable division and rounding policies
- Reusable compiled plans and typed bindings
- Structured `TypedResult` outcomes
- Rule table and rule set evaluation through the Kernel API
- Versioned scalar function SPI (ABS, MIN, MAX, POWER, ROUND, SIGN, actual-days)
- Zero runtime dependencies and a standalone Gradle build

See [README.md](README.md) for the full feature list and [CHANGELOG.md](CHANGELOG.md) for v0.1.0 release notes.

## Development direction

### 1. Kernel feature improvements

- Expansion of the scalar function SPI and built-in function set
- Enhanced decimal arithmetic policies and precision controls
- Stronger schema validation and binding diagnostics
- Performance and determinism improvements in compilation and evaluation
- Expanded rule table and rule set capabilities

### 2. Future Runtime and Adapter public review

Runtime orchestration and adapter integration are intentionally outside the Kernel scope. Their future public availability remains under review and is not confirmed.

### 3. Financial mathematics use cases

- Interest, discounting, and present/future value calculations
- Amortization and cash-flow scheduling
- Day-count conventions and business-day adjustments

### 4. Financial product evaluation and risk analysis

- Evaluation support for loans, deposits, and simple derivatives
- Risk metrics and sensitivity calculations
- Scenario and stress-test computation

### 5. Financial analysis framework and applications

- Reusable components for financial analysis applications
- Integration patterns with host business systems

### 6. Maven Central deployment review

Distribution to Maven Central is under review and is **not** planned or confirmed for v0.1.0.

## Out of scope for v0.1.0

- Production deployment or production invocation
- Runtime and Adapter integration
- Maven Central publication
- Scheduled or committed feature releases

The Kernel remains at v0.1.0. Future versions, tags, and releases require separate authorization.
