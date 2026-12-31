package com.finlogic.engine.api;

import java.util.List;

/** Opaque handle. Only handles issued by the evaluating engine are accepted. */
public interface Plan {
    /** Bound versions in source order, including each nested occurrence. */
    default List<FunctionBinding> functionBindings() { return List.of(); }

    record FunctionBinding(String id, String version, SourceSpan span) {}
}
