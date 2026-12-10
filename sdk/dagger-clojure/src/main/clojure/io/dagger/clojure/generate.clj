(ns io.dagger.clojure.generate
  "Writes the main.dang of a Clojure module with the annotation processor's
  renderer, at dagger generate and at build."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [io.dagger.clojure.module :as module])
  (:import (io.dagger.annotation.processor DangEntrypointRenderer)
           (io.dagger.module.info FieldInfo FunctionInfo ModuleInfo ObjectInfo ParameterInfo TypeInfo)
           (java.util Optional)))

;; DaggerType names java.lang.Long and java.lang.Double as objects, and
;; java.lang.Void as a required Void: a function that returns nothing returns
;; an optional one, as a Java void method does.
(def ^:private type-names {Long "long" Double "double" Void "void"})

(defn- type-name [type]
  (if (vector? type)
    (str "java.util.List<" (type-name (first type)) ">")
    (get type-names type (.getName ^Class type))))

(defn- type-info [type]
  (TypeInfo. (type-name type) "DECLARED"))

;; No JSON provider is on the compile classpath the generator runs on.
(defn- json-text [x]
  (if (string? x)
    (str "\"" (str/escape x #(cond (#{\" \\} %) (str "\\" %)
                                   (< (int %) 0x20) (format "\\u%04x" (int %))))
         "\"")
    (pr-str x)))

(defn- parameter-info [{:keys [name doc type optional] :as p}]
  (ParameterInfo. name doc (type-info type) false optional false
                  (if (contains? p :default) (Optional/of (json-text (:default p))) (Optional/empty))
                  (Optional/empty) (Optional/empty)))

(defn- function-info [{:keys [var name doc check returns params]}]
  (FunctionInfo. (if (= "" name) "<init>" name) (str (:name (meta var))) doc "" (type-info returns)
                 (into-array ParameterInfo (map parameter-info params))
                 check false false false false))

(defn module-info
  "The ModuleInfo of the loaded module namespace ns."
  [ns]
  (let [{:keys [doc ^Class record constructor functions]} (module/module ns)]
    (ModuleInfo.
     doc
     (into-array ObjectInfo
                 [(ObjectInfo. (.getSimpleName record) (.getName record) nil (into-array FieldInfo [])
                               (into-array FunctionInfo (map function-info functions))
                               (Optional/ofNullable (some-> constructor function-info))
                               (Optional/empty) false)])
     {})))

(defn -main
  "Write the main.dang of the module namespace ns-name to out."
  [ns-name out]
  (let [ns (symbol ns-name)]
    (require ns)
    (module/refuse-outside ns)
    (io/make-parents out)
    (spit out (DangEntrypointRenderer/render (module-info ns)
                                             (System/getenv "_DAGGER_JAVA_SDK_MODULE_NAME")
                                             (or (System/getenv "_DAGGER_JAVA_SDK_CLIENT_VERSION") "")))))
