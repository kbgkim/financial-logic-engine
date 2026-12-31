package com.finlogic.engine.api;

import java.util.Objects;
import java.util.Optional;

public sealed interface TypedResult permits TypedResult.Success, TypedResult.Failure {
    enum Classification { INPUT, INTERNAL, FUNCTION, ARITHMETIC, RESOURCE }

    enum ErrorCode {
        SYNTAX_ERROR(Classification.INPUT),
        TYPE_ERROR(Classification.INPUT),
        INTERNAL_ERROR(Classification.INTERNAL),
        INVALID_ARGUMENT(Classification.INPUT),
        FUNCTION_NOT_FOUND(Classification.FUNCTION),
        ARITHMETIC_ERROR(Classification.ARITHMETIC),
        WORK_BUDGET_EXCEEDED(Classification.RESOURCE),
        EVALUATION_ERROR(Classification.INTERNAL),
        MISSING_INPUT(Classification.INPUT),
        RESOURCE_LIMIT_EXCEEDED(Classification.RESOURCE),
        RULE_TABLE_NOT_FOUND(Classification.INPUT),
        RULE_TABLE_NO_MATCH(Classification.INPUT),
        UNKNOWN_RULE_SET(Classification.INPUT), RULE_SET_NO_MATCH(Classification.INPUT);

        private final Classification classification;

        ErrorCode(Classification classification) {
            this.classification = classification;
        }

        public Classification classification() { return classification; }
    }

    record Success(TypedValue value, Optional<QuantizationEvidence> quantization) implements TypedResult {
        public Success(TypedValue value) {
            this(value, Optional.empty());
        }

        public Success {
            Objects.requireNonNull(value);
            Objects.requireNonNull(quantization);
        }

        @Override
        public String toString() {
            return quantization.isEmpty() ? "Success[value=" + value + "]"
                    : "Success[value=" + value + ", quantization=" + quantization + "]";
        }
    }

    /** The root decimal before final quantization and the policy that produced it. */
    record QuantizationEvidence(java.math.BigDecimal rawValue, String policyId) {
        public QuantizationEvidence {
            Objects.requireNonNull(rawValue);
            Objects.requireNonNull(policyId);
        }
    }

    record Failure(ErrorCode code, Optional<SourceSpan> location, String message) implements TypedResult {
        public Failure {
            Objects.requireNonNull(code);
            Objects.requireNonNull(location);
            Objects.requireNonNull(message);
        }

        public Classification classification() { return code.classification(); }
    }
}
