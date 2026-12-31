package com.finlogic.engine.api;

import java.math.MathContext;
import java.math.RoundingMode;

/** Exact division with an optional caller-selected fallback for nonterminating quotients. */
public final class DivisionPolicy {
    private final MathContext fallback;

    private DivisionPolicy(MathContext fallback) {
        this.fallback = fallback;
    }

    public static DivisionPolicy exactOnly() {
        return new DivisionPolicy(null);
    }

    public static DivisionPolicy roundNonTerminating(int precision, RoundingMode mode) {
        if (precision < 1 || precision > 34 || mode == null) {
            throw new IllegalArgumentException("Fallback requires precision 1 through 34 and a rounding mode");
        }
        return new DivisionPolicy(new MathContext(precision, mode));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof DivisionPolicy policy && java.util.Objects.equals(fallback, policy.fallback);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hashCode(fallback);
    }

    /** Returns the fallback context, or null for exact-only division. */
    public MathContext fallback() {
        return fallback;
    }
}
