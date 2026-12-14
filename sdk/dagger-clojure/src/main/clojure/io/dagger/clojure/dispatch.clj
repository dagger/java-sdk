(ns io.dagger.clojure.dispatch
  "Answers one call of a Clojure module's main.dang through ModuleDispatcher."
  (:require [clojure.main :as main]
            [clojure.string :as str]
            [io.dagger.clojure.module :as module])
  (:import (clojure.lang Reflector)
           (io.dagger.client GraphQLType ModuleDispatcher ModuleDispatcher$Dispatch Scalar)
           (io.dagger.client.modules.core JsonConverter)
           (java.util.function Function)))

;; The core client names the JSON scalar Json or JSON after the schema it was
;; generated from, as DaggerType's coreClass finds it.
(def ^:private ^Class json-class
  (let [c (try (Class/forName "io.dagger.client.modules.core.Json")
               (catch ClassNotFoundException _ nil))]
    (if (= "JSON" (some-> c ^GraphQLType (.getAnnotation GraphQLType) .value))
      c
      (Class/forName "io.dagger.client.modules.core.JSON"))))

(def ^:private ^Function json
  (reify Function
    (apply [_ text] (Reflector/invokeStaticMethod json-class "from" (object-array [text])))))

(declare decode)

(defn- rebuild [{:keys [record fields] :as m} state]
  (let [values (ModuleDispatcher/fields state json)]
    (Reflector/invokeStaticMethod
     ^Class record "create"
     (object-array [(into {} (for [{:keys [key name type]} fields]
                               [key (decode m (get values name) type)]))]))))

(defn- decode [m ^Scalar value type]
  (cond
    (or (nil? value) (ModuleDispatcher/isNull value)) nil
    (vector? type) (mapv #(decode m % (first type)) (ModuleDispatcher/elements value json))
    (= type (:record m)) (rebuild m value)
    :else (JsonConverter/fromJSON (.convert value) type)))

(defn- unexpected [var value what]
  (throw (ex-info (str var " returned a " (.getName (class value)) ", not " what) {})))

(defn- json-text [{:keys [record fields] :as m} var type value]
  (cond
    (nil? value) "null"
    (vector? type) (if (or (sequential? value) (instance? java.util.List value))
                     (str "[" (str/join "," (map #(json-text m var (first type) %) value)) "]")
                     (unexpected var value "a sequence"))
    (not= type record) (.convert ^Scalar (JsonConverter/toJSON value))
    (map? value) (str "{"
                      (str/join "," (for [{:keys [key name type]} fields]
                                      (str (pr-str name) ":" (json-text m var type (get value key)))))
                      "}")
    :else (unexpected var value (str "a map of the fields of " (.getSimpleName ^Class record)))))

(defn- encode [m {:keys [var returns]} value]
  (.apply json (if (= returns Void) "null" (json-text m var returns value))))

(defn- load-module
  "Load the namespace, with the cause's message in a load error: Clojure's
  names only the file and line."
  [ns]
  (try
    (require ns)
    (catch Throwable e
      (throw (ex-info (str/trim (main/ex-str (main/ex-triage (Throwable->map e)))) {} e)))))

(defn dispatcher
  "The Dispatch of the module namespace named ns-name, which it loads on the call."
  [ns-name]
  (reify ModuleDispatcher$Dispatch
    (call [_ parent parent-name fn-name args]
      (let [ns (symbol ns-name)
            _ (load-module ns)
            {:keys [^Class record constructor functions] :as m} (module/module ns)
            constructor? (= "" fn-name)
            f (if constructor? constructor (some #(when (= fn-name (:name %)) %) functions))]
        (when (or (not= parent-name (.getSimpleName record)) (and (nil? f) (not constructor?)))
          (throw (ex-info (str "unknown function " parent-name "." fn-name) {})))
        (if (nil? f)
          (encode m {:returns record} {})
          (let [values (mapv #(decode m (get args (:name %)) (:type %)) (:params f))
                receiver (when-not constructor? (decode m parent record))]
            (encode m f (apply (:var f) (if constructor? values (cons receiver values))))))))))

(defn engine-call
  "Answer one engine-call of the module namespace named ns-name. Returns the
  exit code."
  [args ns-name]
  (ModuleDispatcher/engineCall args json (dispatcher ns-name)))
