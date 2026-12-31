package com.finlogic.engine.internal;

import com.finlogic.engine.api.SourceSpan;

import static com.finlogic.engine.api.TypedResult.ErrorCode.RESOURCE_LIMIT_EXCEEDED;
import static com.finlogic.engine.api.TypedResult.ErrorCode.WORK_BUDGET_EXCEEDED;

/** One evaluation's remaining work budget. Division also tracks its own cumulative cap. */
final class WorkLedger {
    interface Factory {
        WorkLedger create(V01PolicySnapshot snapshot, Trace trace);
    }

    enum Stage { D1, D2, D3, D4, D5, GENERAL, FUNCTION }

    static WorkLedger general() {
        return new WorkLedger(100_000, 1_000_000, Observer.NONE);
    }

    interface Observer {
        Observer NONE = new Observer() {};

        default void singleGuard(Stage stage, long units) {}
        default void evaluationGuard(Stage stage, long units) {}
        default void entering(Stage stage, long units) {}
    }

    private final long singleCap;
    private final long initial;
    private final Observer observer;
    private long remaining;

    WorkLedger(V01PolicySnapshot.Limits limits) {
        this(limits.singleCostCap(), limits.evaluationBudget(), Observer.NONE);
    }

    WorkLedger(long singleCap, long evaluationBudget, Observer observer) {
        if (singleCap < 0 || evaluationBudget < 0) throw new IllegalArgumentException("Negative work limit");
        this.singleCap = singleCap;
        initial = evaluationBudget;
        remaining = evaluationBudget;
        this.observer = java.util.Objects.requireNonNull(observer);
    }

    long remaining() { return remaining; }
    long consumed() { return initial - remaining; }

    Operation operation(SourceSpan operator) { return new Operation(operator); }

    static long cost(long digits) {
        if (digits <= 0) throw new ArithmeticException("Invalid work size");
        long groups = digits / 64;
        if (digits % 64 != 0) groups = Math.incrementExact(groups);
        return Math.incrementExact(Math.multiplyExact(groups, groups));
    }

    final class Operation {
        private final SourceSpan operator;
        private long consumed;

        private Operation(SourceSpan operator) { this.operator = operator; }

        void enter(Stage stage, long units) {
            if (units <= 0) throw limit(operator, "Invalid stage work estimate");
            observer.singleGuard(stage, units);
            if (units > singleCap - consumed) throw limit(operator, "Single operation work limit exceeded");
            observer.evaluationGuard(stage, units);
            if (units > remaining) {
                throw new ExpressionFailure(WORK_BUDGET_EXCEEDED, operator, "Evaluation work budget exceeded");
            }
            consumed = Math.addExact(consumed, units);
            remaining -= units;
            observer.entering(stage, units);
        }
    }

    static ExpressionFailure limit(SourceSpan operator, String message) {
        return new ExpressionFailure(RESOURCE_LIMIT_EXCEEDED, operator, message);
    }
}
