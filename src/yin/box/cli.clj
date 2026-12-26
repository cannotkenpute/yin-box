(ns yin.box.cli
  "`yin.box` command-line interface (spec §39, v0.1 slice).

  The v0.1 CLI implements the local, Docker-independent surface only:

    yin.box run <file.py>          execute a Python program on the Yin.VM engine
    yin.box eval \"<expr>\"          evaluate a single expression
    yin.box version                print the yin.box version

  `build`, `verify`, `ps`, `inspect`, `suspend`, `checkpoint`, `migrate` etc.
  from §39 are later milestones and are reported as such, not silently ignored."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [yin.box.core :as core]))

(defn- usage []
  (str/join "\n"
            ["yin.box — Docker-independent execution on the Yin.VM engine"
             ""
             "usage:"
             "  yin.box run <file.py>    execute a Python program (Yang subset)"
             "  yin.box eval \"<expr>\"    evaluate a single expression"
             "  yin.box version          print the version"
             ""
             "later milestones (not yet implemented):"
             "  build verify ps inspect suspend/checkpoint restore migrate"]))

(defn- print-result [box]
  (let [status (:box/status box)]
    (case status
      :empty (println "(no evaluation)")
      :ok    (do (doseq [l (:box/output box)] (println l))
                 (when (some? (:box/value box))
                   (println "=>" (pr-str (:box/value box))))
                 (println (str "; [" status "] in " (:box/ms box) "ms")))
      :error (println "; error:" (:box/error box))
      (println "; status:" status)))
  (if (= :error (:box/status box))
    (System/exit 1)
    (System/exit 0)))

(defn -main [& args]
  (let [[cmd & rest] args]
    (case cmd
      "version" (println "yin.box" core/version)

      "run" (if-let [path (first rest)]
              (let [f (io/file path)]
                (if (.isFile f)
                  (print-result (core/run-source (slurp f)))
                  (do (println "yin.box: no such file:" path) (System/exit 2))))
              (do (println (usage)) (System/exit 2)))

      "eval" (if-let [expr (first rest)]
               (print-result (core/run-source expr))
               (do (println (usage)) (System/exit 2)))

      ;; §39 names these; not yet reachable in v0.1.
      ("build" "verify" "ps" "inspect" "logs" "suspend" "resume"
       "checkpoint" "restore" "migrate" "stop" "remove")
      (do (println (str "yin.box: '" cmd "' is a later milestone (spec §39, v0.4+)"))
          (System/exit 2))

      (do (println (usage)) (System/exit 2)))))
