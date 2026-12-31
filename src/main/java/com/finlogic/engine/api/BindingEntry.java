package com.finlogic.engine.api;

/** A submitted variable value, validated by the engine. */
public record BindingEntry(String name, TypedValue value) {}
