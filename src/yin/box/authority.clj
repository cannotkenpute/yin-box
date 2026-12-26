(ns yin.box.authority
  "Effective authority — the intersection of every party's grant (spec §21).

  A requested capability is only an ASK (spec §14). What a box may actually do
  is the set of capabilities that ALL four layers independently allow:

      A_effective = A_requested ∩ A_consumer ∩ A_provider ∩ A_lease

  Deny-by-default: the empty set is the answer whenever any layer is empty, and
  unknown or malformed input yields `#{}` rather than a silent grant. Identity
  is not trust (datom.world axiom): holding a token, a name, or a lease subject
  confers nothing here — only an explicit capability keyword appearing in every
  layer does.

  Pure over plain data. Capability sets are plain sets of keywords using the
  shibi/manifest vocabulary (`:stream/read`, `:stream/write`, `:space/read`,
  `:space/write`, …) — this namespace requires no other yin.box module and never
  reads a clock. Lease viability is supplied by the caller as a predicate over
  the lease map; no time is consulted here.

  v0.1 prototype: capability keywords outside `known-capabilities` are dropped,
  not honoured (forward-compat vocabulary lives in the caller's sets)."
  (:require [clojure.set :as set]))


;; ===... capability vocabulary

(def known-capabilities
  "The capability keywords defined so far by the shibi/manifest vocabulary
  (spec §14, §21). Plain keyword set — no namespace is required to read it."
  #{:stream/read :stream/write :space/read :space/write})

(def known-operation?
  "True when `op` is a capability keyword this build understands."
  known-capabilities)


;; ===... input normalisation

(defn- grant-set
  "Coerce a layer's grant to a set of known capability keywords. Accepts a set,
  vector, list or nil; anything else (or any non-keyword element) yields the
  empty set — deny-by-default on malformed input."
  [x]
  (if (or (nil? x) (set? x) (sequential? x))
    (into #{}
          (filter (fn [c] (and (keyword? c) (contains? known-capabilities c))))
          (or x #{}))
    #{}))

(defn- authorized-set
  "The set of capabilities a lease actually authorises. A lease may be a plain
  capability set/seq directly, or a lease map carrying the capability set under
  `:capabilities` or nested `:authority`/`:requested`; anything else authorises
  nothing."
  [lease]
  (cond
    (or (set? lease) (sequential? lease)) (grant-set lease)
    (not (map? lease)) #{}
    (contains? lease :capabilities) (grant-set (:capabilities lease))
    (map? (:authority lease)) (grant-set (get-in lease [:authority :requested]))
    :else #{}))


;; ===... effective authority

(defn effective
  "Compute effective authority: the intersection of what is requested and what
  the consumer, provider and lease each allow, i.e.

      effective = requested ∩ consumer ∩ provider ∩ lease-authorized

  `requested`, `consumer` and `provider` are plain sets (or seqs) of capability
  keywords. `lease` is either a capability set/seq, a lease map with
  `:capabilities` (a set of keywords) or a nested `:authority`/`:requested`
  set, or nil for 'no lease'. `lease-viable?` is a caller-supplied predicate
  over the lease map (e.g. `(fn [l] (not (expired? l now)))`); it must return
  truthy for the lease to contribute. When omitted it defaults to a predicate
  that allows any non-nil lease — callers that care MUST pass it. When
  `lease-viable?` returns falsey the lease layer is empty and the result is
  `#{}`.

  Returns a set of capability keywords. Total and deny-by-default: any
  malformed layer (non-collection, non-keyword members) contributes nothing,
  unknown capability keywords are dropped, and any empty layer yields `#{}`."
  ([requested consumer provider lease]
   (effective requested consumer provider lease (fn [l] (some? l))))
  ([requested consumer provider lease lease-viable?]
   (let [viable? (if (and (some? lease-viable?)
                          (not (coll? lease-viable?))
                          (ifn? lease-viable?))
                   lease-viable?
                   (fn [_] false))
         lease-caps (if (viable? lease) (authorized-set lease) #{})]
     ;; Intersect the four grant sets. clojure.set/intersection is variadic, but
     ;; we fold explicitly so the four-layer formula is literal and total even
     ;; when any layer is empty (an empty layer yields #{}).
     (reduce set/intersection
             [(grant-set requested)
              (grant-set consumer)
              (grant-set provider)
              lease-caps]))))


(defn authorized?
  "True when single operation/capability `op` is in the effective authority.
  `op` must be a known capability keyword; unknown or malformed `op` is never
  authorized (deny-by-default). Accepts the same arguments as `effective`,
  including an optional `lease-viable?` predicate."
  ([op requested consumer provider lease]
   (authorized? op requested consumer provider lease (fn [l] (some? l))))
  ([op requested consumer provider lease lease-viable?]
   (and (keyword? op)
        (contains? known-capabilities op)
        (contains? (effective requested consumer provider lease lease-viable?) op))))

(defn authorize
  "Return `:ok` when `op` is authorized, else `:denied` — a plain-data decision
  for callers that prefer a value over a boolean. Never throws."
  ([op requested consumer provider lease]
   (authorize op requested consumer provider lease (fn [l] (some? l))))
  ([op requested consumer provider lease lease-viable?]
   (if (authorized? op requested consumer provider lease lease-viable?)
     :ok
     :denied)))
