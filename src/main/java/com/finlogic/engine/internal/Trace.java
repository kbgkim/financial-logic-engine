package com.finlogic.engine.internal;

import com.finlogic.engine.api.Plan.FunctionBinding;
import com.finlogic.engine.api.SourceSpan;
import com.finlogic.engine.api.TypedValue;
import java.util.ArrayList;
import java.util.List;

final class Trace {
    enum Status { OFF, COMPLETE, TRUNCATED, FAILED }
    record Event(SourceSpan span, TypedValue value, FunctionBinding function) {
        Event(SourceSpan span, TypedValue value) { this(span, value, null); }
    }

    private final int capacity;
    private final List<Event> events;
    private Status status;

    Trace(boolean enabled, int capacity) {
        if (capacity < 0) throw new IllegalArgumentException("Negative trace capacity");
        this.capacity = capacity;
        events = enabled ? new ArrayList<>() : null;
        status = enabled ? Status.COMPLETE : Status.OFF;
    }

    void record(SourceSpan span, TypedValue value) {
        record(span, value, null);
    }

    void record(SourceSpan span, TypedValue value, FunctionBinding function) {
        if (status != Status.COMPLETE) return;
        try {
            if (events.size() >= capacity) {
                status = Status.TRUNCATED;
            } else {
                events.add(new Event(span, value, function));
            }
        } catch (RuntimeException ignored) {
            status = Status.FAILED;
        }
    }

    Status status() { return status; }
    List<Event> events() { return events == null ? List.of() : List.copyOf(events); }
}
