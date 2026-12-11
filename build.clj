(ns build
  (:refer-clojure :exclude [test])
  (:require [clojure.tools.build.api :as b]
            [clojure.java.shell :as shell]
            [clojure.string :as str]
            [org.corfield.build :as bb]))

(def lib 'org.clojars.roklenarcic/equibytes)
(def class-dir "target/classes")

(defn version
  "Build a version from the number of commits reachable from HEAD."
  []
  (let [{:keys [exit out err]} (shell/sh "git" "rev-list" "--count" "HEAD")
        commit-count (str/trim out)]
    (when-not (zero? exit)
      (throw (ex-info "Unable to determine the Git commit count for the build version."
                      {:exit exit :stderr err})))
    (when-not (re-matches #"[0-9]+" commit-count)
      (throw (ex-info "Git returned an invalid commit count for the build version."
                      {:commit-count commit-count})))
    (str "0.1." commit-count)))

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
      (assoc :lib lib :version (version) :src-dirs ["src"])
      bb/clean
      test
      bb/jar))
