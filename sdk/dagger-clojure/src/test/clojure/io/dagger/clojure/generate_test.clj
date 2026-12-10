(ns io.dagger.clojure.generate-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [io.dagger.clojure.generate :as generate]
            [io.dagger.clojure.module :as module]
            [io.dagger.modules.sample.core])
  (:import (io.dagger.annotation.processor DangEntrypointRenderer)))

(deftest renders-the-sample-module
  (let [dang (DangEntrypointRenderer/render (generate/module-info 'io.dagger.modules.sample.core) "sample" "v1.0.0")]
    (doseq [want ["typeDef.withObject(\"Sample\")"
                  "function(\"greet\", typeDef.withKind(TypeDefKind.STRING_KIND))"
                  ".withDescription(\"A greeting for someone.\")"
                  ".withArg(\"name\", typeDef.withKind(TypeDefKind.STRING_KIND), description: \"who to greet\")"
                  ".withArg(\"punctuation\", typeDef.withKind(TypeDefKind.STRING_KIND).withOptional(true))"
                  "function(\"repeatWord\""
                  ".withArg(\"times\", typeDef.withKind(TypeDefKind.INTEGER_KIND), defaultValue: (\"2\" :: Dagger.JSON!))"
                  ".withArg(\"ratio\", typeDef.withKind(TypeDefKind.FLOAT_KIND), defaultValue: (\"0.5\" :: Dagger.JSON!))"
                  ".withArg(\"shout\", typeDef.withKind(TypeDefKind.BOOLEAN_KIND), defaultValue: (\"false\" :: Dagger.JSON!))"
                  "function(\"withGreeting\", typeDef.withObject(\"Sample\"))"
                  "function(\"fail\", typeDef.withKind(TypeDefKind.VOID_KIND).withOptional(true))"
                  ".withCheck"
                  "function(\"\", typeDef.withObject(\"Sample\"))"
                  ".withArg(\"greeting\", typeDef.withKind(TypeDefKind.STRING_KIND), defaultValue: (\"\\\"Hello\\\"\" :: Dagger.JSON!))"
                  ".withArg(\"tags\", typeDef.withListOf(typeDef.withKind(TypeDefKind.STRING_KIND)).withOptional(true))"
                  "function(\"loudTags\", typeDef.withListOf(typeDef.withKind(TypeDefKind.STRING_KIND)))"
                  "\"A module for the tests.\""]]
      (is (str/includes? dang want) want))))

(deftest writes-a-string-default-as-json
  (is (= "\"a\\u0001\\\"b\\\\\"" (#'generate/json-text "a\u0001\"b\\"))))

(defn- refusal [source]
  (let [ns (gensym "io.dagger.modules.refused")]
    (try
      (load-string (str "(ns " ns " (:import (io.dagger.client.modules.core Platform)))\n"
                        "(defrecord R [])\n"
                        source))
      (module/module ns)
      nil
      (catch clojure.lang.ExceptionInfo e (ex-message e))
      (finally (remove-ns ns)))))

(deftest refuses-what-it-does-not-support
  (doseq [[source want] [["(defn f {:dagger/function R} ^String [_ ^long n] \"\")" "parameter n has the primitive hint ^long"]
                         ["(defn f {:dagger/function R} ^String [_ ^Integer n] \"\")" "parameter n has the hint ^Integer: use ^Long"]
                         ["(defn f {:dagger/function R} [_] nil)" "the return value has no type hint: write ^Void"]
                         ["(defn f {:dagger/function R} ^String [_ ^String ^{:dagger/default (str \"a\")} s] s)" "parameter s has the default (str \"a\"), which is not a String literal"]
                         ["(defn f {:dagger/function R} ^String [_ ^Long ^{:dagger/default \"two\"} n] \"\")" "parameter n has the default \"two\", which is not a Long literal"]
                         ["(defn f {:dagger/function R} ^String [_ ^Double ^{:dagger/default ##NaN} x] \"\")" "parameter x has the default ##NaN, which is not a Double literal"]
                         ["(defn f {:dagger/function R :dagger/cache \"never\"} ^String [_] \"\")" "its metadata has :dagger/cache"]
                         ["(defn f {:dagger/function R} ^String [_ ^Platform p] \"\")" "parameter p has the type io.dagger.client.modules.core.Platform"]
                         ["(defn f {:dagger/function R} ^String [_ {:keys [a]}] \"\")" "only the receiver may be destructured"]
                         ["(defn f {:dagger/function R} ^String [_ & more] \"\")" "is variadic"]
                         ["(defn f {:dagger/function R} ^String [_ ^{:dagger/type String} s] \"\")" "parameter s has the :dagger/type String, which is not a list"]
                         ["(defn f {:dagger/function R} ^String [_ ^{:dagger/type [[String]]} s] \"\")" "parameter s has the :dagger/type [[String]], which is not a list"]
                         ["(defn f {:dagger/function R} ^String [_ ^{:dagger/type [String] :dagger/default [\"a\"]} s] \"\")" "parameter s is a list, which takes no :dagger/default"]
                         ["(defn f {:dagger/function R :dagger/type [R]} [_] [])" "the return value is a list of the module record"]]]
    (let [got (refusal source)]
      (is (and got (str/includes? got "/f: ") (str/includes? got want)) (str want " <- " got)))))
