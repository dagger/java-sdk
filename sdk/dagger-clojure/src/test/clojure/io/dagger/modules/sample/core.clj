(ns io.dagger.modules.sample.core
  "A module for the tests."
  (:import (io.dagger.client.modules.core Directory)))

(defrecord Sample [^Directory source ^String greeting ^{:dagger/type [String]} tags])

(defn new-sample
  {:dagger/constructor Sample}
  [^String ^{:dagger/default "Hello"} greeting]
  (->Sample nil greeting nil))

(defn greet
  "A greeting for someone."
  {:dagger/function Sample}
  ^String [{:keys [greeting]}
           ^String ^{:doc "who to greet"} name
           ^String ^{:dagger/optional true} punctuation]
  (str greeting ", " name (or punctuation "!")))

(defn repeat-word
  {:dagger/function Sample}
  ^String [_
           ^String word
           ^Long ^{:dagger/default 2} times
           ^Double ^{:dagger/default 0.5} ratio
           ^Boolean ^{:dagger/default false} shout]
  (let [s (apply str (interpose " " (repeat times word)))]
    (str (if shout (.toUpperCase s) s) " x" ratio)))

(defn with-greeting
  {:dagger/function Sample}
  ^Sample [sample ^String greeting]
  (assoc sample :greeting greeting))

(defn without-greeting
  {:dagger/function Sample}
  ^Sample [sample]
  (dissoc sample :greeting))

(defn with-tags
  {:dagger/function Sample}
  ^Sample [sample ^{:dagger/type [String] :dagger/optional true} tags]
  (assoc sample :tags tags))

(defn loud-tags
  {:dagger/function Sample
   :dagger/type [String]}
  [{:keys [tags]}]
  (map #(.toUpperCase ^String %) tags))

(defn fail
  {:dagger/function Sample
   :dagger/check true}
  ^Void [_]
  (throw (ex-info "it failed" {})))
