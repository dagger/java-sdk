package io.dagger.clojure;

import clojure.java.api.Clojure;
import java.io.File;
import java.util.jar.JarFile;

/**
 * The main class of a Clojure module's jar: answers one call of the module's {@code main.dang} with
 * the namespace that the jar's manifest names in {@code Dagger-Clojure-Namespace}.
 */
public final class Entrypoint {

  private Entrypoint() {}

  public static void main(String[] args) throws Exception {
    if (args.length == 0 || !args[0].equals("engine-call")) {
      throw new IllegalArgumentException("usage: engine-call [--output PATH]");
    }
    File jar =
        new File(Entrypoint.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    String namespace;
    try (JarFile file = new JarFile(jar)) {
      namespace = file.getManifest().getMainAttributes().getValue("Dagger-Clojure-Namespace");
    }
    if (namespace == null) {
      throw new IllegalStateException(jar + " has no Dagger-Clojure-Namespace in its manifest");
    }
    Clojure.var("clojure.core", "require").invoke(Clojure.read("io.dagger.clojure.dispatch"));
    Object exitCode =
        Clojure.var("io.dagger.clojure.dispatch", "engine-call").invoke(args, namespace);
    System.exit(((Number) exitCode).intValue());
  }
}
