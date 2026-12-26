(ns yin.box.fuel
  "Instruction fuel — the cost model a yin.box charges against a program's
  fuel budget (spec §12).

  A box carries a fuel budget: a plain map `{:remaining n :quantum q
  :cost-model m}`. `charge` subtracts the cost of an operation from
  `:remaining` and returns the new budget untouched except for that counter;
  everything here is pure data in / plain data out, with no clock and no
  atoms.

  HONEST LIMITATION (spec §12): every constant in the cost table is a
  PLACEHOLDER, chosen to make the table total and the tests meaningful, NOT
  measured. They are marked benchmark-derived-later and must be replaced with
  figures derived from real Yin.VM runs before any budget is enforced as a
  resource limit. The table's SHAPE — per-operation base costs, allocation
  base+size, per-element traversal, per-character string work, a separate
  bounded charge for crypto/host calls — is the part this module commits to.

  The cost model is either `:cost-model` keyword shorthand or an explicit
  model map. Charging an operation the table does not know is an error, not a
  silent zero: unknown ops fail closed (spec §12, deny-by-default)."
  (:require [clojure.string :as str]))


;; =============================================================================
;; Cost table (spec §12) — PLACEHOLDER constants, benchmark-derived-later
;; =============================================================================

(def fuel-error-key
  "Ex-data key carrying the stable fuel error tag (`:yin.box/error`)."
  :yin.box/error)

(defn- bad!
  "Throw a fuel error with a stable shape."
  [msg data]
  (throw (ex-info msg (merge {:yin.box/error :fuel} data))))

(def base-costs
  "Per-operation BASE costs in the cost model (spec §12). PLACEHOLDER values,
  benchmark-derived-later — see the namespace docstring.

  Scalar arithmetic and symbol lookup are the cheapest operations; invoking a
  function costs more because it builds a frame and transfers control."
  {;; scalar arithmetic (and scalar comparison): one unit per operator
   :scalar-arithmetic 1
   ;; symbol lookup: one unit to resolve a variable in the environment
   :symbol-lookup 1
   ;; function invocation: frame setup, argument binding, control transfer
   :function-invocation 3
   ;; allocation: base cost paid once, plus a per-byte term (see :allocation)
   :allocation-base 4
   ;; collection traversal: base paid once, plus a per-element term
   :collection-traversal-base 2
   ;; string processing: base paid once, plus a per-character term
   :string-processing-base 2
   ;; crypto / host boundary: base paid once, plus a separate bounded charge
   :crypto-host-base 8})

(def size-terms
  "Size- and length-proportional terms (spec §12). PLACEHOLDER values,
  benchmark-derived-later. Each is a per-unit cost multiplied by a count."
  {;; allocation: cost per byte of the allocated size
   :allocation-per-byte 1
   ;; collection traversal: cost per element visited
   :traversal-per-element 1
   ;; string processing: cost per character of the processed string
   :string-per-char 1
   ;; crypto / host calls: the separate bounded charge is min(divisible, cap)
   :crypto-per-byte 2})

(def crypto-host-cap
  "Upper bound on the separate crypto/host charge — a single host call can
  never cost more than this no matter how much data it touches. PLACEHOLDER,
  benchmark-derived-later."
  1000)

(def default-quantum
  "Default fuel quantum: the most fuel a single charge may consume before the
  scheduler (spec §11) is expected to reconsider the run. The charge function
  itself does not enforce a quantum — it reports `:ok`/`:exhausted` against
  `:remaining` and exposes the quantum for the scheduler. PLACEHOLDER,
  benchmark-derived-later."
  1000)

(def default-model
  "The default :cost-model map (the named table above, gathered into one
  map so a budget can carry its own copy). PLACEHOLDER, benchmark-derived-later."
  (merge base-costs size-terms {:crypto-host-cap crypto-host-cap}))

(def cost-models
  "Named cost models a budget may name in `:cost-model`. Only `:placeholder`
  exists today; benchmark-derived models are added later (spec §12)."
  {:placeholder default-model})

(defn cost-model
  "Resolve a cost model designator to an explicit model map.

  `designator` is a keyword naming an entry in `cost-models`, a model map
  (returned as-is, merged over `default-model` so partial maps are total), or
  nil (meaning `default-model`). Unknown keywords and non-maps fail closed."
  [designator]
  (cond
    (nil? designator) default-model
    (keyword? designator)
    (or (get cost-models designator)
        (bad! (str "unknown cost model: " (pr-str designator)) {:cost-model designator}))
    (map? designator) (merge default-model designator)
    :else (bad! (str "cost model must be a keyword or map, got: " (pr-str designator))
                {:cost-model designator})))


;; =============================================================================
;; Budgets
;; =============================================================================

(defn budget
  "Create a fuel budget map.

  `opts` carries `:remaining` (integer, default `default-quantum`),
  `:quantum` (positive integer, default `default-quantum`) and `:cost-model`
  (designator, default `:placeholder`). Returns plain data with the model
  resolved to a map. Throws if `:remaining` is not a non-negative integer or
  `:quantum` is not positive."
  ([] (budget {}))
  ([opts]
   (let [remaining (or (:remaining opts) default-quantum)
         quantum (or (:quantum opts) default-quantum)
         model (cost-model (:cost-model opts))]
     (when-not (and (integer? remaining) (not (neg? remaining)))
       (bad! (str ":remaining must be a non-negative integer, got: " (pr-str remaining))
             {:remaining remaining}))
     (when-not (and (integer? quantum) (pos? quantum))
       (bad! (str ":quantum must be a positive integer, got: " (pr-str quantum))
             {:quantum quantum}))
     {:remaining remaining
      :quantum quantum
      :cost-model model})))

(defn remaining
  "Fuel remaining on a budget, or nil if the budget is not a map."
  [b]
  (:remaining b))

(defn quantum
  "Quantum of a budget, or nil if the budget is not a map."
  [b]
  (:quantum b))

(defn exhausted?
  "True when the budget has no fuel left to spend (remaining is zero)."
  [b]
  (let [r (remaining b)]
    (and (integer? r) (<= r 0))))


;; =============================================================================
;; Costing operations (spec §12)
;; =============================================================================

(defn size-cost
  "Cost of an operation proportional to a `size` in `unit-key`, computed as a
  base cost plus a per-unit term: `base + per-unit * size`.

  `base-key` and `unit-key` name the base and per-unit entries in `model`
  (default resolution via `cost-model`). `size` is a non-negative integer;
  a nil size is treated as zero. Fails closed on a negative or non-integer
  size."
  [model base-key unit-key size]
  (let [m (cost-model model)
        base (get m base-key)
        per (get m unit-key)
        n (or size 0)]
    (when-not (and (integer? n) (not (neg? n)))
      (bad! (str "size for " unit-key " must be a non-negative integer, got: " (pr-str n))
            {:size n :unit-key unit-key}))
    (when-not (and (integer? base) (integer? per))
      (bad! (str "cost model missing " base-key " or " unit-key)
            {:base-key base-key :unit-key unit-key}))
    (+ base (* per n))))

(defn allocation-cost
  "Cost of allocating `size-bytes`: allocation base plus the per-byte term
  (spec §12). `model` defaults to the placeholder model; `size-bytes` is a
  non-negative integer (nil treated as zero)."
  ([size-bytes] (allocation-cost nil size-bytes))
  ([model size-bytes]
   (size-cost model :allocation-base :allocation-per-byte size-bytes)))

(defn traversal-cost
  "Cost of traversing a collection of `n-elements`: traversal base plus the
  per-element term (spec §12). `model` defaults to the placeholder model;
  `n-elements` is a non-negative integer (nil treated as zero)."
  ([n-elements] (traversal-cost nil n-elements))
  ([model n-elements]
   (size-cost model :collection-traversal-base :traversal-per-element n-elements)))

(defn string-cost
  "Cost of processing a string of `n-chars` characters: string base plus the
  per-character term (spec §12). `model` defaults to the placeholder model;
  `n-chars` is a non-negative integer (nil treated as zero)."
  ([n-chars] (string-cost nil n-chars))
  ([model n-chars]
   (size-cost model :string-processing-base :string-per-char n-chars)))

(defn crypto-host-cost
  "Cost of a crypto or host call touching `size-bytes`: the crypto/host base
  plus a SEPARATE BOUNDED charge `min(crypto-per-byte * size-bytes,
  crypto-host-cap)`. The bound keeps a single host call from draining an
  arbitrary budget regardless of input size (spec §12)."
  ([size-bytes] (crypto-host-cost nil size-bytes))
  ([model size-bytes]
   (let [m (cost-model model)
         base (:crypto-host-base m)
         per (:crypto-per-byte m)
         cap (:crypto-host-cap m)
         n (or size-bytes 0)]
     (when-not (and (integer? n) (not (neg? n)))
       (bad! (str "size for crypto/host must be a non-negative integer, got: " (pr-str n))
             {:size n}))
     (when-not (and (integer? base) (integer? per) (integer? cap) (not (neg? cap)))
       (bad! "cost model missing or invalid crypto/host terms"
             {:base base :per per :cap cap}))
     (+ base (min (* per n) cap)))))

(def known-ops
  "Operation keywords `charge` understands (spec §12). Anything outside this
  set fails closed — an unknown operation is an error, never a free ride."
  #{:scalar-arithmetic :symbol-lookup :function-invocation
    :allocation :collection-traversal :string-processing :crypto-host})

(defn op-cost
  "Cost of a single operation `op` under `model`, using `detail` where the
  cost depends on a size or length.

  - `:scalar-arithmetic` / `:symbol-lookup` / `:function-invocation` — fixed
    base cost, `detail` ignored.
  - `:allocation` — `detail` is a byte count (`{:size n}` or a bare integer).
  - `:collection-traversal` — `detail` is an element count (`{:size n}` or a
    bare integer).
  - `:string-processing` — `detail` is a character count (`{:size n}` or a
    bare integer).
  - `:crypto-host` — `detail` is a byte count (`{:size n}` or a bare integer).

  Unknown ops throw (deny-by-default).

  Two-argument calls are read as `(op-cost op detail)` when the second
  argument is a size (keyword/integer/map detail), or `(op-cost model op)`
  when it is an op keyword."
  ([op] (op-cost nil op nil))
  ([a b]
   (if (and (keyword? b) (contains? known-ops b))
     (op-cost a b nil)   ; (op-cost model op)
     (op-cost nil a b))) ; (op-cost op detail)
  ([model op detail]
   (let [m (cost-model model)
         n (cond
             (map? detail) (:size detail)
             (nil? detail) nil
             :else detail)]
     (case op
       :scalar-arithmetic (:scalar-arithmetic m)
       :symbol-lookup (:symbol-lookup m)
       :function-invocation (:function-invocation m)
       :allocation (allocation-cost m n)
       :collection-traversal (traversal-cost m n)
       :string-processing (string-cost m n)
       :crypto-host (crypto-host-cost m n)
       (bad! (str "unknown fuel operation: " (pr-str op)) {:op op})))))


;; =============================================================================
;; Charging against a budget
;; =============================================================================

(defn- charged-budget
  "Internal: compute cost, debit if affordable, return {:status :ok|:exhausted
  :budget new-budget :cost cost}."
  [b op detail]
  (when-not (map? b)
    (bad! (str "budget must be a map, got: " (pr-str (type b))) {:budget b}))
  (let [model (:cost-model b)
        cost (op-cost model op detail)
        rem (:remaining b)]
    (when-not (and (integer? rem) (not (neg? rem)))
      (bad! (str "budget :remaining must be a non-negative integer, got: " (pr-str rem))
            {:remaining rem}))
    (if (<= cost rem)
      {:status :ok :budget (assoc b :remaining (- rem cost)) :cost cost}
      {:status :exhausted :budget b :cost cost})))

(defn charge
  "Charge the cost of operation `op` (with optional `detail`) against budget
  `b`, returning the new budget.

  If the operation's cost fits in `:remaining` the returned budget has that
  cost debited; if it does not fit, charging fails closed and `b` is returned
  unchanged (no debit, no throw). Use `spend` to learn whether the charge
  succeeded. The cost is computed from `b`'s own `:cost-model`."
  ([b op] (charge b op nil))
  ([b op detail]
   (:budget (charged-budget b op detail))))

(defn spend
  "Charge `op` (with optional `detail`) against budget `b` and report the
  outcome as plain data:

  `{:status :ok :budget new-budget :cost cost}` when the cost fit in
  `:remaining`, or `{:status :exhausted :budget b :cost cost}` when it did not
  (the budget is returned unchanged — no partial debit).

  This is the status-carrying counterpart to `charge`: `charge` mutates the
  counter and returns a budget, `spend` tells you whether it did."
  ([b op] (spend b op nil))
  ([b op detail]
   (charged-budget b op detail)))

(defn can-afford?
  "True if budget `b` has enough `:remaining` to pay for `op` (with optional
  `detail`). Does not debit the budget."
  ([b op] (can-afford? b op nil))
  ([b op detail]
   (let [cost (op-cost (:cost-model b) op detail)
         rem (:remaining b)]
     (and (integer? rem) (<= cost rem)))))

(defn charge-all
  "Charge a sequence of operations against `b`, in order, stopping at the
  first operation that does not fit.

  Each element of `ops` is either an op keyword, `[op detail]`, or
  `{:op op :detail detail}`. Returns
  `{:status :ok :budget final-budget :charged [ops...]}` when every op was
  charged, or `{:status :exhausted :budget budget-before-failing-op :cost cost
  :charged [ops-before-the-failure...]}` at the first refusal. Charges already
  applied are kept on the returned budget; the failing op itself is not
  debited."
  [b ops]
  (loop [budget b
         remaining-ops (seq ops)
         charged []]
    (if-not remaining-ops
      {:status :ok :budget budget :charged charged}
      (let [entry (first remaining-ops)
            [op detail] (cond
                          (keyword? entry) [entry nil]
                          (vector? entry) [(first entry) (second entry)]
                          (map? entry) [(:op entry) (:detail entry)]
                          :else (bad! (str "bad op entry: " (pr-str entry)) {:entry entry}))
            res (charged-budget budget op detail)]
        (if (= :ok (:status res))
          (recur (:budget res) (next remaining-ops) (conj charged op))
          {:status :exhausted
           :budget budget
           :cost (:cost res)
           :charged charged
           :failed-op op})))))

(defn summary
  "Plain-data summary of a budget for reporting: `{:remaining n :quantum q
  :exhausted? bool :cost-model-name kw-or-:custom}`."
  [b]
  (let [m (:cost-model b)
        name (some (fn [[k v]] (when (= v m) k)) cost-models)]
    {:remaining (:remaining b)
     :quantum (:quantum b)
     :exhausted? (exhausted? b)
     :cost-model-name (or name :custom)}))
