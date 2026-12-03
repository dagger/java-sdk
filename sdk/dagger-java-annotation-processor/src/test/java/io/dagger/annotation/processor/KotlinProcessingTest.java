package io.dagger.annotation.processor;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The processor over the Java stubs kapt writes for Kotlin sources, and over Java alike. */
class KotlinProcessingTest {

  @TempDir Path out;

  @Test
  void aNullableKotlinParameterIsAnOptionalArgumentThatTakesNull() throws Exception {
    String nullable = "package org.jetbrains.annotations; public @interface Nullable {}";
    String main =
        """
        package demo;

        @io.dagger.module.annotation.Object()
        public final class Main {
          @io.dagger.module.annotation.Function()
          public final java.lang.String nick(
              @org.jetbrains.annotations.Nullable() java.lang.String nickname) {
            return null;
          }
        }
        """;

    assertThat(process(Map.of("Nullable", nullable, "Main", main)))
        .contains(
            ".withArg(\"nickname\", typeDef.withKind(TypeDefKind.STRING_KIND).withOptional(true))");
    assertThat(entrypoint())
        .contains("String res = obj.nick(nickname);")
        .doesNotContain("requireNonNull(nickname");
  }

  @Test
  void aJavaParameterAnnotatedNullableIsOptionalToo() throws Exception {
    String nullable = "package demo; public @interface Nullable {}";
    String main =
        """
        package demo;

        @io.dagger.module.annotation.Object
        public class Main {
          @io.dagger.module.annotation.Function
          public String nick(@Nullable String nickname, String name) {
            return name;
          }
        }
        """;

    assertThat(process(Map.of("Nullable", nullable, "Main", main)))
        .contains(
            ".withArg(\"nickname\", typeDef.withKind(TypeDefKind.STRING_KIND).withOptional(true))")
        .contains(".withArg(\"name\", typeDef.withKind(TypeDefKind.STRING_KIND))");
    assertThat(entrypoint())
        .contains("String res = obj.nick(nickname, name);")
        .contains("requireNonNull(name")
        .doesNotContain("requireNonNull(nickname");
  }

  private String process(Map<String, String> sources) throws IOException, URISyntaxException {
    return JavacProcessing.process(out, sources);
  }

  private String entrypoint() throws IOException {
    return JavacProcessing.entrypoint(out);
  }
}
