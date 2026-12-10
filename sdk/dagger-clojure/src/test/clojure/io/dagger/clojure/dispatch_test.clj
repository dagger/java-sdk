(ns io.dagger.clojure.dispatch-test
  (:require [clojure.test :refer [deftest is]]
            [io.dagger.clojure.dispatch :as dispatch])
  (:import (io.dagger.client ModuleDispatcher$Dispatch Scalar)))

(def ^:private json @#'dispatch/json)

(defn- call [parent fn-name args]
  (.convert ^Scalar (.call ^ModuleDispatcher$Dispatch (dispatch/dispatcher "io.dagger.modules.sample.core")
                           (.apply json parent) "Sample" fn-name
                           (update-vals args #(.apply json %)))))

(deftest calls-the-sample-module
  (is (= "{\"source\":null,\"greeting\":\"Hello\",\"tags\":null}" (call "null" "" {"greeting" "\"Hello\""})))
  (is (= "\"Hi, Ann!\"" (call "{\"greeting\":\"Hi\"}" "greet" {"name" "\"Ann\""})))
  (is (= "\"Hi, Ann?\"" (call "{\"greeting\":\"Hi\"}" "greet" {"name" "\"Ann\"" "punctuation" "\"?\""})))
  (is (= "\"HA HA HA x0.25\"" (call "{}" "repeatWord" {"word" "\"ha\"" "times" "3" "ratio" "0.25" "shout" "true"})))
  (is (= "{\"source\":null,\"greeting\":\"Hey\",\"tags\":null}" (call "{\"greeting\":\"Hi\"}" "withGreeting" {"greeting" "\"Hey\""})))
  (is (= "{\"source\":null,\"greeting\":null,\"tags\":null}" (call "{\"greeting\":\"Hi\"}" "withoutGreeting" {})))
  (is (= "{\"source\":null,\"greeting\":null,\"tags\":[\"a\",\"b\"]}" (call "{}" "withTags" {"tags" "[\"a\",\"b\"]"})))
  (is (= "{\"source\":null,\"greeting\":null,\"tags\":null}" (call "{}" "withTags" {})))
  (is (= "[\"A\",\"B\"]" (call "{\"tags\":[\"a\",\"b\"]}" "loudTags" {})))
  (is (thrown-with-msg? clojure.lang.ExceptionInfo #"^it failed$" (call "{}" "fail" {})))
  (is (thrown-with-msg? clojure.lang.ExceptionInfo #"unknown function Sample.nope" (call "{}" "nope" {}))))
