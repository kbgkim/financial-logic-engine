package com.finlogic.engine.internal;

import static com.finlogic.engine.api.TypedResult.ErrorCode.RESOURCE_LIMIT_EXCEEDED;

/** Fixed, inclusive limits for the engine. */
final class StructureLimits {
    static final int SOURCE_LENGTH = 16_384;
    static final int SCHEMA_ENTRIES = 1_024;
    static final int BINDING_ENTRIES = 1_024;
    static final int NAME_LENGTH = 128;
    static final int BINDING_TEXT_LENGTH = 4_096;
    static final int AST_NODES = 2_048;
    static final int AST_DEPTH = 128;
    static final int GROUP_CALL_DEPTH = 64;
    static final int FUNCTION_DEPTH = 64;
    static final int FUNCTION_CALLS = 64;

    record Summary(int nodes, int depth, int groupCallDepth, int functionDepth) {
        void checkLimits() {
            if (nodes > AST_NODES || depth > AST_DEPTH || groupCallDepth > GROUP_CALL_DEPTH
                    || functionDepth > FUNCTION_DEPTH) {
                throw new ExpressionFailure(RESOURCE_LIMIT_EXCEEDED, null, "AST structure limit exceeded");
            }
        }
    }

    private StructureLimits() {}
}
