package com.finlogic.engine.api;

/**
 * Zero-based, half-open UTF-16 offsets in the original expression.
 * Empty ranges are allowed. The caller supplying the source verifies the upper bound.
 */
public record SourceSpan(int start, int end) {
    public SourceSpan {
        if (start < 0 || end < start) {
            throw new IllegalArgumentException("Invalid source span");
        }
    }
}
