package io.dagger.clojure;

import static org.junit.jupiter.api.Assertions.assertEquals;

import clojure.java.api.Clojure;
import clojure.lang.Keyword;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ClojureTest {

  @Test
  void clojureTests() {
    Object generate = Clojure.read("io.dagger.clojure.generate-test");
    Object dispatch = Clojure.read("io.dagger.clojure.dispatch-test");
    Clojure.var("clojure.core", "require").invoke(generate, dispatch);
    Map<?, ?> summary =
        (Map<?, ?>) Clojure.var("clojure.test", "run-tests").invoke(generate, dispatch);
    assertEquals(0L, summary.get(Keyword.intern("fail")));
    assertEquals(0L, summary.get(Keyword.intern("error")));
  }
}
