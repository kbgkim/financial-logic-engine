package com.finlogic.engine.api;

import com.finlogic.engine.internal.EngineImplementation;
import java.util.List;

/** Inspects variable occurrences using the Kernel's schema expression syntax. */
public final class ExpressionReferences {
    private ExpressionReferences() {}

    public enum Syntax { SCALAR, ARITHMETIC }

    /**
     * Parses without binding variables or functions. Occurrences are in source order,
     * including repeats. Syntax and structure failures use Kernel diagnostics.
     */
    public static Result inspect(String source, Syntax syntax) {
        return EngineImplementation.inspectReferences(source, syntax);
    }

    public static Result inspect(String source, Syntax syntax, boolean ruleTablesEnabled) {
        return EngineImplementation.inspectReferences(source, syntax, ruleTablesEnabled);
    }

    public static Result inspect(String source, Syntax syntax, boolean tables, boolean sets) {
        return EngineImplementation.inspectReferences(source, syntax, tables, sets);
    }

    public record Occurrence(String name, SourceSpan span) {}
    public sealed interface Result permits Found, Rejected {}
    public record Found(List<Occurrence> occurrences) implements Result {
        public Found { occurrences = List.copyOf(occurrences); }
    }
    public record Rejected(TypedResult.Failure error) implements Result {}
}
