package io.dagger.module.info;

import java.util.Optional;

/**
 * @param optional the parameter is an {@code Optional<T>}, and {@link #type} is its {@code T}
 * @param nullable the parameter is annotated {@code @Nullable}, and takes {@code null} when the
 *     argument is absent
 * @param defaulted the parameter is a Kotlin one with a default value, which the function's
 *     {@code $default} method gives it when the argument is absent
 */
public record ParameterInfo(
    String name,
    String description,
    TypeInfo type,
    boolean optional,
    boolean nullable,
    boolean defaulted,
    Optional<String> defaultValue,
    Optional<String> defaultPath,
    Optional<String[]> ignore) {}
