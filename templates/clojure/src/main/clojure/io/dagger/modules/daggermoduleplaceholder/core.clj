(ns io.dagger.modules.daggermoduleplaceholder.core
  (:import (io.dagger.client.modules.core Container Directory Workspace)))

(defrecord DaggerModule [^Directory source ^String base-image-address])

(defn new-module
  {:dagger/constructor DaggerModule}
  [^Workspace ws
   ^String ^{:dagger/default "alpine:3.24"} base-image-address]
  (->DaggerModule (.directory ws "/") base-image-address))

(defn container
  "A container with the workspace source, ready to build."
  {:dagger/function DaggerModule}
  ^Container [{:keys [source base-image-address]}]
  (-> (io.dagger.client.modules.core.Core/core)
      (.container)
      (.from base-image-address)
      (.withDirectory "/src" source)
      (.withWorkdir "/src")))
