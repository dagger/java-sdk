package io.dagger.annotation.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The processor over the Java stubs kapt writes for Kotlin sources, and over Java alike. */
class KotlinProcessingTest {

  private static final String METADATA =
      """
      package kotlin;

      public @interface Metadata {
        int k() default 1;
        int[] mv() default {};
        String[] d1() default {};
        String[] d2() default {};
        String xs() default "";
        String pn() default "";
        int xi() default 0;
      }
      """;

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

  /** What the entrypoint of a suspend function calls in the Kotlin standard library. */
  private static final Map<String, String> STDLIB =
      Map.of(
          "Continuation",
          """
          package kotlin.coroutines;
          public interface Continuation<T> {
            CoroutineContext getContext();
            void resumeWith(Object result);
          }
          """,
          "CoroutineContext",
          "package kotlin.coroutines; public interface CoroutineContext {}",
          "EmptyCoroutineContext",
          """
          package kotlin.coroutines;
          public final class EmptyCoroutineContext implements CoroutineContext {
            public static final EmptyCoroutineContext INSTANCE = null;
          }
          """,
          "ResultKt",
          "package kotlin; public final class ResultKt { public static void throwOnFailure(Object r) {} }",
          "IntrinsicsKt",
          """
          package kotlin.coroutines.intrinsics;
          public final class IntrinsicsKt {
            public static Object getCOROUTINE_SUSPENDED() { return null; }
          }
          """);

  /**
   * kapt 2.5.0's stub of a class whose functions declare default values, with its real metadata:
   * copied from target/kaptStubs of a kotlin template module built with -Ddagger.proc=full.
   */
  private static final String DEMO =
      """
      package demo;

      @kotlin.Metadata(mv = {2, 5, 0}, k = 1, xi = 48, d1 = {"\\u0000\\u001c\\n\\u0002\\u0018\\u0002\\n\\u0002\\u0010\\u0000\\n\\u0002\\b\\u0003\\n\\u0002\\u0010\\u000e\\n\\u0002\\b\\u0002\\n\\u0002\\u0010\\b\\n\\u0002\\b\\u0006\\u0018\\u00002\\u00020\\u0001B\\u0007\\u00a2\\u0006\\u0004\\b\\u0002\\u0010\\u0003J$\\u0010\\u0004\\u001a\\u00020\\u00052\\u0006\\u0010\\u0006\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u0007\\u001a\\u00020\\b2\\n\\b\\u0002\\u0010\\t\\u001a\\u0004\\u0018\\u00010\\u0005J\\u0010\\u0010\\n\\u001a\\u00020\\b2\\b\\b\\u0002\\u0010\\u0007\\u001a\\u00020\\bJ\\u0018\\u0010\\u000b\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\f\\u001a\\u00020\\u0005H\\u0086@\\u00a2\\u0006\\u0002\\u0010\\r\\u00a8\\u0006\\u000e"}, d2 = {"Ldemo/Demo;", "", "<init>", "()V", "repeat", "", "word", "times", "", "separator", "choose", "later", "name", "(Ljava/lang/String;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;", "kotlin-app"})
      @io.dagger.module.annotation.Object()
      public final class Demo {

          public Demo() {
              super();
          }

          @io.dagger.module.annotation.Function()
          @org.jetbrains.annotations.NotNull()
          public final java.lang.String repeat(@org.jetbrains.annotations.NotNull()
          java.lang.String word, int times, @org.jetbrains.annotations.Nullable()
          java.lang.String separator) {
              return null;
          }

          @io.dagger.module.annotation.Function()
          public final int choose(@io.dagger.module.annotation.Default(value = "3")
          int times) {
              return 0;
          }

          @io.dagger.module.annotation.Function()
          @org.jetbrains.annotations.Nullable()
          public final java.lang.Object later(@org.jetbrains.annotations.NotNull()
          java.lang.String name, @org.jetbrains.annotations.NotNull()
          kotlin.coroutines.Continuation<? super java.lang.String> $completion) {
              return null;
          }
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

  /** kapt's stub of {@code suspend fun later(name: String): String}. */
  @Test
  void aSuspendFunctionIsCalledWithAContinuationAndAwaited() throws Exception {
    String main =
        """
        package demo;

        @io.dagger.module.annotation.Object()
        public final class Main {
          @io.dagger.module.annotation.Function()
          public final java.lang.Object later(
              java.lang.String name,
              kotlin.coroutines.Continuation<? super java.lang.String> $completion) {
            return null;
          }

          @io.dagger.module.annotation.Function()
          public final java.lang.Object count(
              kotlin.coroutines.Continuation<? super java.lang.Long> $completion) {
            return null;
          }

          @io.dagger.module.annotation.Function()
          public final java.lang.Object ratio(
              kotlin.coroutines.Continuation<? super java.lang.Double> $completion) {
            return null;
          }

          @io.dagger.module.annotation.Function()
          public final java.lang.Object ready(
              kotlin.coroutines.Continuation<? super java.lang.Boolean> $completion) {
            return null;
          }
        }
        """;

    Map<String, String> sources = new HashMap<>(STDLIB);
    sources.put("Main", main);

    assertThat(process(sources))
        .contains("function(\"later\", typeDef.withKind(TypeDefKind.STRING_KIND))")
        .contains(".withArg(\"name\", typeDef.withKind(TypeDefKind.STRING_KIND))")
        .contains("function(\"count\", typeDef.withKind(TypeDefKind.INTEGER_KIND))")
        .contains("function(\"ratio\", typeDef.withKind(TypeDefKind.FLOAT_KIND))")
        .contains("function(\"ready\", typeDef.withKind(TypeDefKind.BOOLEAN_KIND))")
        .doesNotContain("completion");
    assertThat(entrypoint())
        .contains("Object res_value = obj.later(name, new Continuation<Object>() {")
        .doesNotContain("import io.dagger.module.annotation.Object;")
        .contains("ResultKt.throwOnFailure(result);")
        .contains("if (res_value != IntrinsicsKt.getCOROUTINE_SUSPENDED()) {")
        .contains("String res = (String) ModuleDispatcher.await(res_future);")
        .contains("Object res = (Object) ModuleDispatcher.await(res_future);")
        .doesNotContain("int res = (int)")
        .doesNotContain("float res = (float)");
  }

  /** kapt drops a default value, which Kotlin's metadata says the parameter has. */
  @Test
  void aKotlinParameterWithADefaultValueIsOptionalAndLeftToTheDefaultsMethod() throws Exception {
    Map<String, String> sources = new HashMap<>(STDLIB);
    sources.put("Metadata", METADATA);
    sources.put("Demo", DEMO);
    sources.put("NotNull", "package org.jetbrains.annotations; public @interface NotNull {}");
    sources.put("Nullable", "package org.jetbrains.annotations; public @interface Nullable {}");

    assertThat(process(sources))
        .contains(".withArg(\"word\", typeDef.withKind(TypeDefKind.STRING_KIND))")
        .contains(
            ".withArg(\"times\", typeDef.withKind(TypeDefKind.INTEGER_KIND).withOptional(true))")
        .contains(
            ".withArg(\"times\", typeDef.withKind(TypeDefKind.INTEGER_KIND), defaultValue: (\"3\"");
    assertThat(entrypoint())
        .contains(
            "if (inputArgs.get(\"times\") == null || ModuleDispatcher.isNull(inputArgs.get(\"times\"))) {")
        .contains("res_defaults |= 1 << 1;")
        .contains(
            "if (inputArgs.get(\"times\") != null && !ModuleDispatcher.isNull(inputArgs.get(\"times\"))) {")
        .contains("res_defaults |= 1 << 2;")
        .contains(
            "String res = (String) ModuleDispatcher.callWithDefaults(obj, \"repeat\", res_defaults, new Object[] {word, times, separator});")
        .contains("int res = obj.choose(times);")
        .contains(
            "Object res_value = ModuleDispatcher.callWithDefaults(obj, \"later\", res_defaults, new Object[] {name, new Continuation<Object>() {");
  }

  /** One int carries the defaults of 32 parameters. */
  @Test
  void aKotlinFunctionWithDefaultsAndMoreThan32ParametersIsRefused() {
    // Real kapt 2.5.0 output, regenerated as DEMO is.
    String many =
        """
        package demo;

        @kotlin.Metadata(mv = {2, 5, 0}, k = 1, xi = 48, d1 = {"\\u0000\\u0014\\n\\u0002\\u0018\\u0002\\n\\u0002\\u0010\\u0000\\n\\u0002\\b\\u0003\\n\\u0002\\u0010\\b\\n\\u0002\\b\\"\\u0018\\u00002\\u00020\\u0001B\\u0007\\u00a2\\u0006\\u0004\\b\\u0002\\u0010\\u0003J\\u00d0\\u0002\\u0010\\u0004\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u0006\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u0007\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\b\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\t\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\n\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u000b\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\f\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\r\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u000e\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u000f\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u0010\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u0011\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u0012\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u0013\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u0014\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u0015\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u0016\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u0017\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u0018\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u0019\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u001a\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u001b\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u001c\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u001d\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u001e\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\u001f\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010 \\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010!\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010\\"\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010#\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010$\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010%\\u001a\\u00020\\u00052\\b\\b\\u0002\\u0010&\\u001a\\u00020\\u0005\\u00a8\\u0006\\'"}, d2 = {"Ldemo/Many;", "", "<init>", "()V", "many", "", "a0", "a1", "a2", "a3", "a4", "a5", "a6", "a7", "a8", "a9", "a10", "a11", "a12", "a13", "a14", "a15", "a16", "a17", "a18", "a19", "a20", "a21", "a22", "a23", "a24", "a25", "a26", "a27", "a28", "a29", "a30", "a31", "a32", "kotlin-app"})
        @io.dagger.module.annotation.Object()
        public final class Many {

            public Many() {
                super();
            }

            @io.dagger.module.annotation.Function()
            public final int many(int a0, int a1, int a2, int a3, int a4, int a5, int a6, int a7, int a8, int a9, int a10, int a11, int a12, int a13, int a14, int a15, int a16, int a17, int a18, int a19, int a20, int a21, int a22, int a23, int a24, int a25, int a26, int a27, int a28, int a29, int a30, int a31, int a32) {
                return 0;
            }
        }
        """;

    assertThatThrownBy(() -> process(Map.of("Metadata", METADATA, "Many", many)))
        .rootCause()
        .hasMessage(
            "The method demo.Many#many has default values and more than 32 parameters, which the"
                + " Java SDK does not support.");
  }

  /** Only the last parameter of a suspend function is its Continuation. */
  @Test
  void aContinuationThatIsNotTheLastParameterStaysAParameter() {
    String continuation = "package kotlin.coroutines; public interface Continuation<T> {}";
    String main =
        """
        package demo;

        @io.dagger.module.annotation.Object()
        public final class Main {
          @io.dagger.module.annotation.Function()
          public final java.lang.String hold(
              kotlin.coroutines.Continuation<java.lang.String> callback, java.lang.String name) {
            return null;
          }
        }
        """;

    assertThatThrownBy(() -> process(Map.of("Continuation", continuation, "Main", main)))
        .rootCause()
        .hasMessageContaining("Continuation<java");
  }

  private String process(Map<String, String> sources) throws IOException, URISyntaxException {
    return JavacProcessing.process(out, sources);
  }

  private String entrypoint() throws IOException {
    return JavacProcessing.entrypoint(out);
  }
}
