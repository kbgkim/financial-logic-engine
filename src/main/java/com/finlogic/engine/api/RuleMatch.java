package com.finlogic.engine.api;

/** The row selected by one evaluated LOOKUP expression. */
public record RuleMatch(SourceSpan location, String tableId, String tableRevision, String contentHash,
                        String rowId, TypedValue input, TypedValue result) {}
