package com.finlogic.engine.api;

import java.util.List;

/** Evaluation and its successful selections in evaluation order. */
public record RuleEvaluation(TypedResult result, List<RuleMatch> matches, List<RuleSetMatch> ruleSetMatches) {
    public RuleEvaluation(TypedResult result, List<RuleMatch> matches) {
        this(result, matches, List.of());
    }
    public RuleEvaluation {
        ruleSetMatches = result instanceof TypedResult.Success ? List.copyOf(ruleSetMatches) : List.of();
        matches = result instanceof TypedResult.Success ? List.copyOf(matches) : List.of();
    }
}
