package com.finlogic.engine.internal;

import com.finlogic.engine.api.SourceSpan;
import com.finlogic.engine.api.TypedResult.ErrorCode;

final class ExpressionFailure extends RuntimeException {
    final ErrorCode code;
    final SourceSpan span;

    ExpressionFailure(ErrorCode code, SourceSpan span, String message) {
        super(message);
        this.code = code;
        this.span = span;
    }
}
