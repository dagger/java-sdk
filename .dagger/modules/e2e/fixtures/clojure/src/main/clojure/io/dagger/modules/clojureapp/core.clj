(ns io.dagger.modules.clojureapp.core
  "A Clojure module for the e2e checks."
  (:require [clojure.string :as str])
  (:import (io.dagger.client.modules.core Directory)))

(defrecord ClojureApp [^String greeting ^{:dagger/type [String]} tags])

(defn new-clojure-app
  {:dagger/constructor ClojureApp}
  [^String ^{:dagger/default "Hello"} greeting]
  (->ClojureApp greeting nil))

(defn greet
  "A greeting for someone."
  {:dagger/function ClojureApp}
  ^String [_
           ^String ^{:doc "who to greet"} name
           ^String ^{:doc "the word to greet with, Hello when absent"
                     :dagger/optional true} greeting]
  (str (or greeting "Hello") ", " name "!"))

(defn repeat-word
  "Repeats a word."
  {:dagger/function ClojureApp}
  ^String [_
           ^String word
           ^Long ^{:dagger/default 2} times
           ^Double ^{:dagger/default 1.0} scale
           ^Boolean ^{:dagger/default false} shout]
  (let [s (str/join " " (repeat (long (* times scale)) word))]
    (if shout (str/upper-case s) s)))

(defn with-greeting
  {:dagger/function ClojureApp}
  ^ClojureApp [app ^String greeting]
  (assoc app :greeting greeting))

(defn greeting
  {:dagger/function ClojureApp}
  ^String [app]
  (:greeting app))

(defn entries
  {:dagger/function ClojureApp}
  ^String [_ ^Directory dir]
  (str/join "," (.entries dir)))

(defn all-entries
  {:dagger/function ClojureApp
   :dagger/type [String]}
  [_ ^{:dagger/type [Directory]} dirs]
  (mapcat #(.entries ^Directory %) dirs))

(defn with-tags
  {:dagger/function ClojureApp}
  ^ClojureApp [app ^{:dagger/type [String]} tags]
  (assoc app :tags tags))

(defn tags
  {:dagger/function ClojureApp
   :dagger/type [String]}
  [app]
  (:tags app))

(defn fail
  {:dagger/function ClojureApp}
  ^Void [_]
  (throw (ex-info "the fixture failed on purpose" {})))

(defn passes
  {:dagger/function ClojureApp
   :dagger/check true}
  ^Void [_]
  nil)
