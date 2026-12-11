(ns build
  (:refer-clojure :exclude [test])
  (:require [clojure.tools.build.api :as b]
            [org.corfield.build :as bb]))

(def lib 'org.clojars.roklenarcic/equibytes)
(def version "0.1.0-SNAPSHOT")
(def class-dir "target/classes")

(defn javac "Compile Java sources." [opts]
  (b/delete {:path class-dir})
  (b/javac {:src-dirs ["java"]
            :class-dir class-dir
            :basis (b/create-basis {:project "deps.edn"})
            :javac-opts ["--release" "11"]})
  opts)

(defn test "Compile Java sources and run the tests." [opts]
  (-> opts
      javac
      bb/run-tests))

(defn ci "Run the tests and build the JAR." [opts]
  (-> opts
      (assoc :lib lib :version version :src-dirs ["src"])
      bb/clean
      test
      bb/jar))
