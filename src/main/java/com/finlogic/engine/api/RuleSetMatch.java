package com.finlogic.engine.api;

import java.util.List;

/** Selected row and the evaluated inputs in slot declaration order. */
public record RuleSetMatch(SourceSpan location, String setId, String setRevision, String contentHash,
                           String rowId, RuleSet.Selection selection, List<TypedValue> inputs, TypedValue result) {
    public RuleSetMatch { inputs = List.copyOf(inputs); }
}
