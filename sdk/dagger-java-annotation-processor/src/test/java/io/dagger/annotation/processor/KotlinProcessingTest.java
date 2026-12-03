package io.dagger.annotation.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The processor over the Java stubs kapt writes for Kotlin sources, and over Java alike. */
class KotlinProcessingTest {

  private static final String METADATA = "package kotlin; public @interface Metadata {}";

  /** kapt's stub of a data class with a secondary constructor, trimmed to what the test reads. */
  private static final String GREETING =
      """
      package demo;

      @kotlin.Metadata()
      @io.dagger.module.annotation.Object()
      public final class Greeting {
        /** The greeting. */
        private final String text = null;
        private final int length = 0;
        private final boolean isLoud = false;
        private final String secret = null;
        private final transient String cache = null;
        private String note;
        private String tag;

        public Greeting(String text) {}

        public Greeting(String text, int length, boolean isLoud) {}

        public final String getText() { return null; }

        public final int getLength() { return 0; }

        public final boolean isLoud() { return false; }

        public final String getCache() { return null; }

        public final String getNote() { return null; }

        public final void setNote(String note) {}

        public final String getTag() { return null; }

        public final void setTag(int tag) {}

        public final void setLength(int length) {}

        public final String component1() { return null; }

        @io.dagger.module.annotation.Function()
        public final String shout() { return null; }
      }
      """;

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

  /** javac writes a type-use annotation into the type, where generation used to fail on it. */
  @Test
  void aJavaParameterAnnotatedOnItsTypeIsOptional() throws Exception {
    String nullable =
        """
        package org.jspecify.annotations;

        @java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE)
        public @interface Nullable {}
        """;
    String main =
        """
        package demo;

        import org.jspecify.annotations.Nullable;

        @io.dagger.module.annotation.Object
        public class Main {
          @io.dagger.module.annotation.Function
          public @Nullable String nick(@Nullable String nickname) {
            return nickname;
          }

          @io.dagger.module.annotation.Function
          public String first(String @Nullable [] names) {
            return null;
          }
        }
        """;

    assertThat(process(Map.of("Nullable", nullable, "Main", main)))
        .contains(
            ".withArg(\"nickname\", typeDef.withKind(TypeDefKind.STRING_KIND).withOptional(true))")
        .contains(
            ".withArg(\"names\","
                + " typeDef.withListOf(typeDef.withKind(TypeDefKind.STRING_KIND)).withOptional(true))");
    assertThat(entrypoint())
        .contains("String res = obj.nick(nickname);")
        .contains("String[] names = null;")
        .doesNotContain("requireNonNull(nickname")
        .doesNotContain("@Nullable");
  }

  @Test
  void aKotlinPropertyWithAPublicGetterIsAField() throws Exception {
    assertThat(process(Map.of("Metadata", METADATA, "Greeting", GREETING)))
        .contains(
            ".withField(\"text\", typeDef.withKind(TypeDefKind.STRING_KIND), description: \"The"
                + " greeting.\")")
        .contains(".withField(\"length\", typeDef.withKind(TypeDefKind.INTEGER_KIND))")
        .contains(".withField(\"isLoud\", typeDef.withKind(TypeDefKind.BOOLEAN_KIND))")
        .doesNotContain("\"secret\"")
        .doesNotContain("\"cache\"")
        .doesNotContain("component1");
  }

  /** JSON-B leaves the final fields of val properties unset, so the constructor sets them. */
  @Test
  void aKotlinObjectIsRebuiltThroughItsLargestConstructorOfProperties() throws Exception {
    process(Map.of("Metadata", METADATA, "Greeting", GREETING));

    assertThat(entrypoint())
        .contains("parentFields = ModuleDispatcher.fields(parentJson, ")
        .contains("text = JsonConverter.fromJSON(parentFields.get(\"text\"), String.class);")
        .contains("Greeting obj = new Greeting(text, length, isLoud);")
        .contains("Greeting obj = rebuildGreeting(parentJson);")
        .contains("String res = obj.shout();");
  }

  /** The constructor sets the properties it takes, and a setter each var of the class body. */
  @Test
  void aKotlinObjectGetsTheVarsOfItsBodyBackThroughTheirSetters() throws Exception {
    process(Map.of("Metadata", METADATA, "Greeting", GREETING));

    assertThat(entrypoint())
        .contains("Greeting obj = new Greeting(text, length, isLoud);")
        .contains("note = JsonConverter.fromJSON(parentFields.get(\"note\"), String.class);")
        .contains("obj.setNote(note);")
        .doesNotContain("obj.setLength(")
        .doesNotContain("obj.setTag(");
  }

  /**
   * JSON-B would leave their final fields unset too. A JSON null, such as an absent argument's, is
   * null.
   */
  @Test
  void aKotlinObjectInAnArgumentAListOrAPropertyIsRebuiltToo() throws Exception {
    String party =
        """
        package demo;

        @kotlin.Metadata()
        @io.dagger.module.annotation.Object()
        public final class Party {
          private final java.util.List<demo.Greeting> greetings = null;
          private final demo.Greeting host = null;

          public Party(java.util.List<demo.Greeting> greetings, demo.Greeting host) {}

          public final java.util.List<demo.Greeting> getGreetings() { return null; }

          public final demo.Greeting getHost() { return null; }

          @io.dagger.module.annotation.Function()
          public final demo.Party welcome(demo.Greeting guest) { return null; }
        }
        """;

    process(Map.of("Metadata", METADATA, "Greeting", GREETING, "Party", party));

    assertThat(entrypoint())
        .contains("greetings.add(rebuildGreeting(greetings_item));")
        .contains("host = rebuildGreeting(parentFields.get(\"host\"));")
        .contains("guest = rebuildGreeting(inputArgs.get(\"guest\"));")
        .contains("if (!ModuleDispatcher.isNull(parentFields.get(\"greetings\"))) {")
        .contains("if (ModuleDispatcher.isNull(parentJson)) {\n      return null;")
        .contains("Party obj = rebuildParty(parentJson);");
  }

  @Test
  void aKotlinObjectWithoutAConstructorOfPropertiesIsRefused() {
    String badge =
        """
        package demo;

        @kotlin.Metadata()
        @io.dagger.module.annotation.Object()
        public final class Badge {
          public Badge(String label) {}
        }
        """;

    assertThatThrownBy(() -> process(Map.of("Metadata", METADATA, "Badge", badge)))
        .rootCause()
        .hasMessage(
            "The class demo.Badge must have a public no-argument constructor, or a public"
                + " constructor whose parameters are all public val or var properties");
  }

  @Test
  void aJavaFieldBehindAGetterIsNoField() throws Exception {
    String main =
        """
        package demo;

        @io.dagger.module.annotation.Object
        public class Main {
          private String name;

          public String getName() {
            return name;
          }
        }
        """;

    assertThat(process(Map.of("Main", main))).doesNotContain("withField");
    assertThat(entrypoint()).doesNotContain("parentFields");
  }

  @Test
  void aSuspendFunctionIsRefusedByName() {
    String continuation = "package kotlin.coroutines; public interface Continuation<T> {}";
    String main =
        """
        package demo;

        @io.dagger.module.annotation.Object()
        public final class Main {
          @io.dagger.module.annotation.Function()
          public final Object release(kotlin.coroutines.Continuation<? super String> $completion) {
            return null;
          }
        }
        """;

    assertThatThrownBy(() -> process(Map.of("Continuation", continuation, "Main", main)))
        .rootCause()
        .hasMessage(
            "The method demo.Main#release is a Kotlin suspend function, which the Java SDK does"
                + " not support. Make it a regular function.");
  }

  private String process(Map<String, String> sources) throws IOException, URISyntaxException {
    return JavacProcessing.process(out, sources);
  }

  private String entrypoint() throws IOException {
    return JavacProcessing.entrypoint(out);
  }
}
