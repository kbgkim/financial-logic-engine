package com.finlogic.engine.api;

import java.math.RoundingMode;
import java.util.Optional;

/** Immutable policy for general arithmetic. The intermediate profile uses exact operations. */
public record NumericPolicy(DivisionPolicy division, Optional<Quantization> finalQuantization) {
    public static final int MAX_PRECISION = 512;
    public static final int MAX_ABSOLUTE_SCALE = 2000;
    public static final int MAX_INTERMEDIATE_DIGITS = 4096;

    public NumericPolicy {
        if (division == null || finalQuantization == null) {
            throw new IllegalArgumentException("Division and final quantization selection are required");
        }
    }

    public static NumericPolicy defaults() {
        return exactIntermediate(DivisionPolicy.exactOnly());
    }

    public static NumericPolicy exactIntermediate(DivisionPolicy division) {
        return new NumericPolicy(division, Optional.empty());
    }

    public static NumericPolicy withQuantization(DivisionPolicy division, int scale, RoundingMode mode) {
        return new NumericPolicy(division, Optional.of(new Quantization(scale, mode)));
    }

    /** Stable identifier for the technical profile and its selected parameters. */
    public String id() {
        var fallback = division.fallback();
        String quotient = fallback == null ? "EXACT_ONLY"
                : "ROUND_NON_TERMINATING:" + fallback.getPrecision() + ":" + fallback.getRoundingMode().name();
        String publication = finalQuantization.map(q -> q.scale() + ":" + q.mode().name()).orElse("NONE");
        return "GENERAL_NUMERIC_V1/EXACT_INTERMEDIATE/" + quotient + "/" + publication;
    }

    /** The quantization unit is 10 to the power of minus scale. */
    public record Quantization(int scale, RoundingMode mode) {
        public Quantization {
            if (scale < -MAX_ABSOLUTE_SCALE || scale > MAX_ABSOLUTE_SCALE || mode == null) {
                throw new IllegalArgumentException("Quantization requires a supported scale and a rounding mode");
            }
        }
    }
}
