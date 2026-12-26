(ns yin.box.runtime.python3.compiler
  "Compilation pipeline for the python3 runtime (contract §11).

  Thin wrapper over `yin.box.adapter/compile-source` that never throws: the
  supported subset returns `{:ast <ast>}`, anything the engine rejects returns
  `{:error <msg> :kind <kw>}` (with the detected unsupported feature attached
  when known). `detect-unsupported` reports which declared-but-not-yet-real
  language feature a source text uses, based on the verified v0.2 subset.

  Honesty: the Yang/Python frontend currently compiles expressions, `print`,
  single-line `def` + call (and simple `if` AST nodes that are NOT audited as
  runnable). Lists, assignment, imports, loops, etc. throw in the engine; this
  namespace surfaces that as data rather than silently succeeding."
  (:refer-clojure :exclude [compile])
  (:require [clojure.string :as str]
            [yin.box.adapter :as adapter]))

(defn- strip-literals
  "Remove Python string literals and `#` comments so feature detection does not
  trip on keywords that merely appear inside quoted text."
  [source]
  (-> (str source)
      (str/replace #"(?s)\"\"\".*?\"\"\"|'''.*?'''" " ")
      (str/replace #"(?s)\"(?:\\.|[^\"\\])*\"|'(?:\\.|[^'\\])*'" " ")
      (str/replace #"(?m)#.*$" "")))

(defn detect-unsupported
  "Return the unsupported feature keyword used by `source`, or nil when no
  known-unsupported construct is detected. Detection runs on a copy with
  string literals and comments stripped.

  Order: `:lists-tuples` ('['), `:assignments` (`x =`), `:imports`
  (`import `), `:conditionals` (statement `if `/`elif `), `:for-loops`
  (`for `), `:while-loops` (`while `)."
  [source]
  (let [text (strip-literals source)]
    (cond
      (re-find #"\[" text)                                 :lists-tuples
      (re-find #"(?m)^[ \t]*[A-Za-z_][A-Za-z0-9_]*[ \t]*(?:[+\-*/%&|^]=|=(?!=))"
                 text)                                     :assignments
      (re-find #"(?:^|\s)import\s" text)                   :imports
      (re-find #"(?m)^[ \t]*(?:if|elif)\s" text)           :conditionals
      (re-find #"(?m)^[ \t]*for\s" text)                   :for-loops
      (re-find #"(?m)^[ \t]*while\s" text)                 :while-loops
      :else                                                nil)))

(defn classify-error
  "Classify a Throwable into `{:kind <kw> :message <string>}` where `:kind` is
  one of `:syntax-error`, `:unsupported`, or `:runtime-error`.

  - `:unsupported` when the throwable is an unsupported marker (ex-info data
    `{:yin.box/error :unsupported}` / `{:unsupported ...}`) or says so.
  - `:syntax-error` for frontend parse/tokenization failures.
  - `:runtime-error` for everything else."
  [throwable]
  (let [message (or (ex-message throwable)
                    (when throwable (str throwable))
                    "")
        data    (ex-data throwable)
        kind    (cond
                  (or (= :unsupported (:yin.box/error data))
                      (contains? data :unsupported)
                      (= :unsupported (:kind data))
                      (re-find #"(?i)unsupported|not supported|not implemented"
                               message))
                  :unsupported

                  (or (= :syntax (:yin.box/error data))
                      (= :syntax-error (:kind data))
                      (re-find #"(?i)tokenization|expected|unexpected|syntax|parse"
                               message))
                  :syntax-error

                  :else :runtime-error)]
    {:kind kind :message message}))

(defn compile
  "Compile Python `source` into the supported-subset AST via
  `yin.box.adapter/compile-source`. Never throws.

  Returns `{:ast <ast>}` on success. On failure returns
  `{:error <message> :kind <:unsupported|:syntax-error|:runtime-error>}`,
  adding `:unsupported <feature-kw>` when `detect-unsupported` recognizes the
  construct (and in that case `:kind` is `:unsupported`)."
  [source]
  (try
    {:ast (adapter/compile-source source)}
    (catch Throwable t
      (let [{:keys [kind message]} (classify-error t)
            feature                (detect-unsupported source)]
        (cond-> {:error message
                 :kind  (if feature :unsupported kind)}
          feature (assoc :unsupported feature))))))
