(ns yin.box.runtime.python3.compatibility
  "Python 3 compatibility matrix for the `python3:core` runtime (contract §12,
  spec §12).

  Self-contained data module over plain maps. The matrix reports honestly what
  the Yin.VM engine can run TODAY versus what is only planned:

    :supported    runnable in the engine (verified in docs/CONTRACT-v0.2.md:
                  arithmetic expressions, `print`, single-line `def` + call)
    :planned      declared for the roadmap, NOT runnable yet
    :unsupported  out of scope for this runtime

  and which release tier the feature targets:

    :core :standard :advanced :external

  Shape of `matrix`:

      {feature-keyword {:status :supported | :planned | :unsupported
                        :target :core | :standard | :advanced | :external}}

  Scope note: the matrix contains exactly the features named by the v0.2
  contract (21 entries). The spec §12 roadmap row `String methods` is not part
  of the contract's matrix and is intentionally NOT listed here until the
  contract assigns it a status; do not infer a status for it.

  Lookups against unknown features are nil-safe: `status-of` and `target-of`
  return nil and `supported?` returns false — an unknown feature is never
  reported as supported."

  (:require [clojure.set :as set]))

(def matrix
  "The compatibility matrix: feature keyword -> {:status ... :target ...}.

  :supported  :arithmetic :comparisons :lambda :simple-functions :boolean
              :ternary
  :planned    :assignments :conditionals :for-loops :while-loops :lists-tuples
              :dicts-sets :imports                     (target :core)
              :exceptions :classes :comprehensions :generators :decorators
                                                       (target :standard)
  :unsupported :async-await :metaclasses              (target :advanced)
               :native-c-extensions                   (target :external)"
  {:arithmetic          {:status :supported   :target :core}
   :comparisons         {:status :supported   :target :core}
   :lambda              {:status :supported   :target :core}
   :simple-functions    {:status :supported   :target :core}
   :boolean             {:status :supported   :target :core}
   :ternary             {:status :supported   :target :core}

   :assignments         {:status :planned     :target :core}
   :conditionals        {:status :planned     :target :core}
   :for-loops           {:status :planned     :target :core}
   :while-loops         {:status :planned     :target :core}
   :lists-tuples        {:status :planned     :target :core}
   :dicts-sets          {:status :planned     :target :core}
   :imports             {:status :planned     :target :core}

   :exceptions          {:status :planned     :target :standard}
   :classes             {:status :planned     :target :standard}
   :comprehensions      {:status :planned     :target :standard}
   :generators          {:status :planned     :target :standard}
   :decorators          {:status :planned     :target :standard}

   :async-await         {:status :unsupported :target :advanced}
   :metaclasses         {:status :unsupported :target :advanced}

   :native-c-extensions {:status :unsupported :target :external}})

(defn- entry
  "Matrix entry for `feature`, or nil when the feature is unknown."
  [feature]
  (get matrix feature))

(defn status-of
  "Compatibility status of `feature`: :supported, :planned or :unsupported.
  Returns nil for features not in `matrix` (never claims support for an
  unknown feature)."
  [feature]
  (:status (entry feature)))

(defn target-of
  "Target release tier of `feature`: :core, :standard, :advanced or :external.
  Returns nil for features not in `matrix`."
  [feature]
  (:target (entry feature)))

(defn supported?
  "True only when `feature` is in `matrix` with :status :supported. False for
  :planned, :unsupported and unknown features alike."
  [feature]
  (= :supported (status-of feature)))

(defn features
  "Set of every feature keyword declared in `matrix`."
  []
  (set (keys matrix)))

(defn supported-features
  "Set of feature keywords that are :supported today (the verified runnable
  subset)."
  []
  (set (filter supported? (keys matrix))))

(defn planned-features
  "Set of feature keywords that are :planned (declared, not yet runnable)."
  []
  (set (filter #(= :planned (status-of %)) (keys matrix))))

(defn unsupported-features
  "Set of feature keywords that are :unsupported."
  []
  (set (filter #(= :unsupported (status-of %)) (keys matrix))))

(defn statuses
  "Set of status keywords used in `matrix`."
  []
  (set (map :status (vals matrix))))

(defn targets
  "Set of target keywords used in `matrix`."
  []
  (set (map :target (vals matrix))))
