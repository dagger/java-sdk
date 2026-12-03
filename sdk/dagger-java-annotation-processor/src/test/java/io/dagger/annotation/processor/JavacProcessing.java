package io.dagger.annotation.processor;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/** Runs the processor in javac over module sources, as generation does. */
final class JavacProcessing {
  private JavacProcessing() {}

  /**
   * Process the sources, keyed by class name, into {@code out}, and return the Dang entrypoint the
   * processor wrote.
   */
  static String process(Path out, Map<String, String> sources)
      throws IOException, URISyntaxException {
    JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
    DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
    Path classes = Files.createDirectories(out.resolve("classes"));
    Path generated = Files.createDirectories(out.resolve("generated"));
    List<JavaFileObject> units = new ArrayList<>();
    sources.forEach((name, source) -> units.add(new Source(name, source)));
    try (StandardJavaFileManager files = javac.getStandardFileManager(diagnostics, null, null)) {
      JavaCompiler.CompilationTask task =
          javac.getTask(
              null,
              files,
              diagnostics,
              List.of(
                  "-proc:only",
                  "-d",
                  classes.toString(),
                  "-s",
                  generated.toString(),
                  "-classpath",
                  sdkClasspath()),
              null,
              units);
      task.setProcessors(List.of(new DaggerModuleAnnotationProcessor()));
      assertThat(task.call()).as(diagnostics.getDiagnostics().toString()).isTrue();
    }
    return Files.readString(classes.resolve("dagger/entrypoint/main.dang"));
  }

  /** The Java entrypoint the last {@link #process} into {@code out} generated. */
  static String entrypoint(Path out) throws IOException {
    return Files.readString(out.resolve("generated/io/dagger/gen/entrypoint/Entrypoint.java"));
  }

  /** The SDK library, which holds the annotations and the core client the sources import. */
  private static String sdkClasspath() throws URISyntaxException {
    return Path.of(
            io.dagger.module.annotation.Object.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI())
        .toString();
  }

  private static final class Source extends SimpleJavaFileObject {
    private final String source;

    Source(String name, String source) {
      super(java.net.URI.create("string:///" + name + Kind.SOURCE.extension), Kind.SOURCE);
      this.source = source;
    }

    @Override
    public CharSequence getCharContent(boolean ignoreEncodingErrors) {
      return source;
    }
  }
}
