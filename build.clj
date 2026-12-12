(ns build
  (:refer-clojure :exclude [test])
  (:require [clojure.java.shell :as shell]
            [clojure.string :as str]
            [clojure.tools.build.api :as b]))

(def lib 'org.clojars.roklenarcic/equibytes)
(def target-dir "target")
(def class-dir (str target-dir "/classes"))
(def coverage-dir (str target-dir "/coverage"))
(def repo-url "https://github.com/RokLenarcic/equibytes")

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

(defn- git-sha []
  (let [{:keys [exit out err]} (shell/sh "git" "rev-parse" "HEAD")
        sha (str/trim out)]
    (when-not (zero? exit)
      (throw (ex-info "Unable to determine the Git commit SHA for SCM metadata."
                      {:exit exit :stderr err})))
    sha))

(defn clean
  "Remove the target directory."
  [opts]
  (b/delete {:path target-dir})
  opts)

(defn javac
  "Compile Java sources."
  [opts]
  (b/delete {:path class-dir})
  (b/javac {:src-dirs ["java"]
            :class-dir class-dir
            :basis (b/create-basis {:project "deps.edn"})
            :javac-opts ["--release" "11"]})
  opts)

(defn test
  "Compile Java sources and run the tests."
  [opts]
  (javac opts)
  (let [basis (b/create-basis {:aliases [:test]})
        cmds (b/java-command {:basis basis
                              :main 'clojure.main
                              :main-args ["-m" "cognitect.test-runner"]})
        {:keys [exit]} (b/process cmds)]
    (when-not (zero? exit)
      (throw (ex-info "Tests failed" {:exit exit}))))
  opts)

(defn- lib-jar-path [basis lib-sym]
  (or (first (get-in basis [:libs lib-sym :paths]))
      (throw (ex-info (str "Unable to locate JAR for " lib-sym) {:lib lib-sym}))))

(defn- pct [covered missed]
  (let [total (+ covered missed)]
    (if (zero? total)
      "   n/a"
      (String/format java.util.Locale/ROOT "%5.1f%%" (object-array [(* 100.0 (/ (double covered) total))])))))

(defn- print-coverage-summary [csv-file]
  (let [lines (str/split-lines (slurp csv-file))
        rows (->> (rest lines)
                  (remove str/blank?)
                  (map (fn [line]
                         (let [[_ _ cls im ic bm bc lm lc _ _ mm mc] (str/split line #",")]
                           {:class cls
                            :im (parse-long im) :ic (parse-long ic)
                            :bm (parse-long bm) :bc (parse-long bc)
                            :lm (parse-long lm) :lc (parse-long lc)
                            :mm (parse-long mm) :mc (parse-long mc)})))
                  (sort-by :class))
        tot (reduce (fn [acc r]
                      (merge-with + acc (dissoc r :class)))
                    {:im 0 :ic 0 :bm 0 :bc 0 :lm 0 :lc 0 :mm 0 :mc 0}
                    rows)
        width (max 20 (reduce max 0 (map (comp count :class) rows)))
        fmt (str "%-" width "s  %6s  %6s  %6s  %6s%n")]
    (println "\nJava coverage summary:")
    (printf fmt "Class" "Lines" "Branch" "Instr" "Method")
    (println (apply str (repeat (+ width 32) "-")))
    (doseq [{:keys [class ic im bc bm lc lm mc mm]} rows]
      (printf fmt class (pct lc lm) (pct bc bm) (pct ic im) (pct mc mm)))
    (println (apply str (repeat (+ width 32) "-")))
    (printf fmt "TOTAL"
            (pct (:lc tot) (:lm tot))
            (pct (:bc tot) (:bm tot))
            (pct (:ic tot) (:im tot))
            (pct (:mc tot) (:mm tot)))
    (flush)))

(defn coverage
  "Run tests with JaCoCo instrumentation and generate HTML/XML/CSV reports for Java sources."
  [opts]
  (javac opts)
  (b/delete {:path coverage-dir})
  (let [cov-basis (b/create-basis {:aliases [:coverage]})
        agent-jar (lib-jar-path cov-basis 'org.jacoco/org.jacoco.agent$runtime)
        cli-jar (lib-jar-path cov-basis 'org.jacoco/org.jacoco.cli$nodeps)
        exec-file (str coverage-dir "/jacoco.exec")
        html-dir (str coverage-dir "/html")
        xml-file (str coverage-dir "/jacoco.xml")
        csv-file (str coverage-dir "/jacoco.csv")
        test-cmds (b/java-command
                    {:basis (b/create-basis {:aliases [:test]})
                     :java-opts [(str "-javaagent:" agent-jar
                                      "=destfile=" exec-file
                                      ",includes=equibytes.*")]
                     :main 'clojure.main
                     :main-args ["-m" "cognitect.test-runner"]})
        {:keys [exit]} (b/process test-cmds)]
    (when-not (zero? exit)
      (throw (ex-info "Tests failed during coverage run" {:exit exit})))
    (let [report-cmds (b/java-command
                        {:cp [cli-jar]
                         :main 'org.jacoco.cli.internal.Main
                         :main-args ["report" exec-file
                                     "--classfiles" class-dir
                                     "--sourcefiles" "java"
                                     "--name" "equibytes"
                                     "--html" html-dir
                                     "--xml" xml-file
                                     "--csv" csv-file]})
          {:keys [exit]} (b/process report-cmds)]
      (when-not (zero? exit)
        (throw (ex-info "JaCoCo report generation failed" {:exit exit}))))
    (print-coverage-summary csv-file)
    (println (str "\nReports written to " coverage-dir " (HTML: " html-dir "/index.html)"))
    opts))

(defn jar
  "Compile Java sources and build the library JAR with POM metadata."
  [opts]
  (javac opts)
  (let [ver (or (:version opts) (version))
        basis (b/create-basis {:project "deps.edn"})
        jar-class-dir (str target-dir "/jar-classes")
        jar-file (format "%s/%s-%s.jar" target-dir (name lib) ver)
        pom-file (str jar-class-dir "/META-INF/maven/" lib "/pom.xml")]
    (b/delete {:path jar-class-dir})
    (b/copy-dir {:src-dirs [class-dir "src"]
                 :target-dir jar-class-dir})
    (b/write-pom {:class-dir jar-class-dir
                  :lib lib
                  :version ver
                  :basis basis
                  :src-pom :none
                  :src-dirs ["src"]
                  :scm {:url repo-url
                        :connection "scm:git:git://github.com/RokLenarcic/equibytes.git"
                        :developerConnection "scm:git:ssh://git@github.com/RokLenarcic/equibytes.git"
                        :tag (git-sha)}
                  :pom-data [[:description "Canonical byte serialization of Clojure values for deterministic hashing and comparison."]
                             [:url repo-url]
                             [:licenses
                              [:license
                               [:name "MIT License"]
                               [:url "https://opensource.org/license/mit"]]]]})
    (b/jar {:class-dir jar-class-dir
            :jar-file jar-file})
    (println "Built JAR:" jar-file)
    (assoc opts :version ver :jar-file jar-file :pom-file pom-file)))

(defn ci
  "Run the tests and build the JAR."
  [opts]
  (-> opts
      clean
      test
      jar))

(defn deploy
  "Build the library JAR and publish it to Clojars."
  [opts]
  (let [{:keys [jar-file pom-file]} (jar opts)]
    ((requiring-resolve 'deps-deploy.deps-deploy/deploy)
     {:installer :remote :artifact jar-file :pom-file pom-file})))
