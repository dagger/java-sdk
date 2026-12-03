package io.dagger.module.info;

/** @param settable the field is a Kotlin property with a public setter */
public record FieldInfo(
    String name,
    String description,
    TypeInfo type,
    boolean isKeys,
    boolean isDelta,
    boolean settable) {}
