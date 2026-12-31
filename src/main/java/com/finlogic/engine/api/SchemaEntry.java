package com.finlogic.engine.api;

/** A submitted variable declaration, validated by the engine. */
public record SchemaEntry(String name, TypedValue.Type type) {}
