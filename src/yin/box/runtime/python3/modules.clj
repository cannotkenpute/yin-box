(ns yin.box.runtime.python3.modules
  "Semantic module system for the python3:core runtime (contract §17).

  IMPORTANT / HONESTY: the refs in `module-table` are PLACEHOLDERS. They are
  sha256 refs of the literal string
    \"yin.box.python3.module-placeholder:<name>\"
  not content addresses of real module sources — no python module sources
  exist in this image yet. `resolve-module` therefore only resolves to a
  placeholder ref with `:status :resolved`; it does not claim the module is
  loadable or executable. Import statements are not runnable in the current
  engine subset; `import-name` is pure source parsing only."
  (:require [clojure.string :as str]))

(def ^:private placeholder-prefix "yin.box.python3.module-placeholder:")

(def module-table
  "Map of module name -> PLACEHOLDER content ref (\"sha256:<64 hex>\", the hash
  of `placeholder-prefix` + name). Documented as placeholder, not a real
  module image."
  {"math"   "sha256:81991142d8e712615e03e6b027748178c4be0b0524fc47d1f1b3122b489de315"
   "json"   "sha256:0c2fd4206639a701a331291ab1760cffde4227e49cba3953333e5425afc7f86e"
   "random" "sha256:71a8b39749777d63418172202f3d49902233b58b98699782487bd4c9b897b77b"})

(defn available-modules
  "Set of module names present in `table`."
  [table]
  (set (keys table)))

(defn resolve-module
  "Resolve `name` in `table`.
  Known name -> {:name name :ref ref :status :resolved}
  Unknown    -> {:name name :status :unavailable}"
  [table name]
  (if (contains? table name)
    {:name name :ref (get table name) :status :resolved}
    {:name name :status :unavailable}))

(def ^:private dotted-name "[A-Za-z_][A-Za-z0-9_.]*")

(defn import-name
  "Parse a single Python source line for its imported module name.
  Handles `import math`, `import math as m`, `import math, json` (first name),
  and `from random import randint`. Returns the module name string, or nil when
  the line is not an import form or the name is not a valid dotted identifier."
  [source-line]
  (when (string? source-line)
    (let [line (-> source-line
                   (str/split #"#" 2)
                   first
                   str/trim)]
      (or (when-let [[_ m] (re-matches (re-pattern (str "^import\\s+(" dotted-name ")(?:\\s|,|$).*$")) line)]
            m)
          (when-let [[_ m] (re-matches (re-pattern (str "^from\\s+(" dotted-name ")\\s+import\\s+.*$")) line)]
            m)))))
