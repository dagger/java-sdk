(ns io.dagger.clojure.module
  "The Dagger functions of a module namespace, read from the :dagger/... metadata
  of its vars. Whatever the Clojure front end does not support is refused, with
  the name of the var that uses it."
  (:require [clojure.string :as str])
  (:import (clojure.lang IRecord Reflector)
           (io.dagger.client IDAble)))

(def ^:private var-keys #{:dagger/function :dagger/constructor :dagger/check :dagger/type})

(def ^:private param-keys #{:dagger/optional :dagger/default :dagger/type})

;; Matched by symbol: ns-resolve resolves 'long to the var clojure.core/long.
(def ^:private primitives '#{long double int boolean float short byte char})

(def ^:private scalars #{String Long Double Boolean})

(def ^:private defaults
  {String string?
   Long int?
   Double #(or (int? %) (and (double? %) (Double/isFinite %)))
   Boolean boolean?})

(defn- camel
  "The kebab-case name s in camel case, as Dagger names it."
  [s]
  (let [[head & tail] (str/split (str s) #"-")]
    (apply str head (map str/capitalize tail))))

(defn- refuse [where message]
  (throw (ex-info (str where ": " message) {})))

(defn- dagger-keys [m]
  (filter #(and (keyword? %) (= "dagger" (namespace %))) (keys m)))

(defn- refuse-keys [v m allowed what]
  (when-let [k (first (remove allowed (dagger-keys m)))]
    (refuse v (str what " has " k ", which the Clojure front end does not support"))))

(defn- value-type
  "The class of the type hint tag. Void is accepted only when void? is true."
  [where ns record tag what void?]
  (when (nil? tag)
    (refuse where (str what " has no type hint" (when void? ": write ^Void"))))
  (when (primitives tag)
    (refuse where (str what " has the primitive hint ^" tag ": use ^Long, ^Double or ^Boolean")))
  (let [c (if (class? tag) tag (when (symbol? tag) (ns-resolve ns tag)))]
    (cond
      (not (class? c)) (refuse where (str what " has the hint ^" tag ", which names no class"))
      (or (scalars c) (= c record) (and void? (= c Void))) c
      (= c Integer) (refuse where (str what " has the hint ^Integer: use ^Long"))
      (and (isa? c IDAble) (not (.isInterface ^Class c))) c
      :else (refuse where (str what " has the type " (.getName ^Class c)
                               ", which the Clojure front end does not support")))))

(defn- type-of
  "The type of what, whose metadata is m: the list its :dagger/type names, as a
  vector of the element's class, or else the class of its type hint tag."
  [where ns record m tag what void?]
  (if-not (contains? m :dagger/type)
    (value-type where ns record tag what void?)
    (let [t (:dagger/type m)
          element (when (and (vector? t) (= 1 (count t))) (first t))]
      (when (or (nil? element) (vector? element))
        (refuse where (str what " has the :dagger/type " (pr-str t)
                           ", which is not a list of one element type, such as [String]")))
      (let [c (value-type where ns record element (str "the elements of " what) false)]
        (when (= c record)
          (refuse where (str what " is a list of the module record, which the Clojure front end does not support")))
        [c]))))

(defn- param [v ns record p]
  (when-not (symbol? p)
    (refuse v "only the receiver may be destructured"))
  (let [m (meta p)
        what (str "parameter " p)
        type (type-of v ns record m (:tag m) what false)]
    (refuse-keys v m param-keys what)
    (when (and (vector? type) (contains? m :dagger/default))
      (refuse v (str what " is a list, which takes no :dagger/default")))
    (when (and (contains? m :dagger/default) (not ((defaults type (constantly false)) (:dagger/default m))))
      (refuse v (str what " has the default " (pr-str (:dagger/default m))
                     ", which is not a " (.getSimpleName ^Class type) " literal")))
    (cond-> {:name (camel p)
             :doc (:doc m)
             :type type
             :optional (boolean (:dagger/optional m))}
      (contains? m :dagger/default) (assoc :default (:dagger/default m)))))

(defn- arglist [v]
  (let [arglists (:arglists (meta v))]
    (when (not= 1 (count arglists))
      (refuse v "has more than one arity"))
    (when (some #{'&} (first arglists))
      (refuse v "is variadic"))
    (first arglists)))

(defn- function [ns record v]
  (let [m (meta v)
        args (arglist v)
        constructor? (contains? m :dagger/constructor)]
    (when (and (not constructor?) (empty? args))
      (refuse v "has no receiver: its first parameter is the record it is called on"))
    {:var v
     :name (if constructor? "" (camel (:name m)))
     :doc (:doc m)
     :check (boolean (:dagger/check m))
     :returns (if constructor? record (type-of v ns record m (:tag (meta args)) "the return value" true))
     :params (mapv #(param v ns record %) (if constructor? args (rest args)))}))

(defn- record-fields [ns ^Class record]
  (for [f (Reflector/invokeStaticMethod record "getBasis" (object-array 0))]
    {:key (keyword f)
     :name (camel f)
     :type (type-of (.getName record) ns record (meta f) (:tag (meta f)) (str "field " f) false)}))

(defn- dagger-vars [ns]
  (filter #(seq (dagger-keys (meta %))) (vals (ns-interns ns))))

(defn module
  "The Dagger functions of the loaded namespace ns: {:doc, :record, :fields,
  :constructor, :functions}, with the functions in source order."
  [ns]
  (let [ns (the-ns ns)
        vars (sort-by (juxt #(:line (meta %) 0) #(str (:name (meta %)))) (dagger-vars ns))]
    (doseq [v vars
            :let [m (meta v)
                  record (or (:dagger/function m) (:dagger/constructor m))]]
      (refuse-keys v m var-keys "its metadata")
      (when (and (contains? m :dagger/function) (contains? m :dagger/constructor))
        (refuse v "has both :dagger/function and :dagger/constructor"))
      (when-not (and (class? record) (isa? record IRecord))
        (refuse v "has neither :dagger/function nor :dagger/constructor naming a record")))
    (let [records (distinct (map #(or (:dagger/function (meta %)) (:dagger/constructor (meta %))) vars))
          record (first records)
          constructors (filter #(contains? (meta %) :dagger/constructor) vars)]
      (when (empty? records)
        (refuse ns "no var has :dagger/function or :dagger/constructor"))
      (when (next records)
        (refuse ns (str "the Dagger functions name the records " (str/join ", " (map #(.getName ^Class %) records))
                        ": the Clojure front end supports one, the module's")))
      (when (next constructors)
        (refuse (second constructors) "is a second constructor"))
      {:doc (:doc (meta ns))
       :record record
       :fields (vec (record-fields ns record))
       :constructor (some->> (first constructors) (function ns record))
       :functions (mapv #(function ns record %) (remove (set constructors) vars))})))

(defn refuse-outside
  "Refuse a var with :dagger/... metadata in a loaded namespace other than ns."
  [ns]
  (doseq [other (all-ns)
          :when (not= other (the-ns ns))
          v (dagger-vars other)]
    (refuse v (str "has :dagger/... metadata outside the module namespace " ns))))
