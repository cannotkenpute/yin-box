(ns yin.box.schema
  "Box datom schema — attribute keywords and five-field fact templates for
  box declarations (spec §16).

  The fact shape is the one the engine already speaks: `[e a v t m]` —
  entity, attribute, value, transaction, metadata. Entities here are strings
  (e.g. \"box:abc\") and `t` is a long transaction id; `m` is always 0 in this
  prototype. Nothing in this namespace holds state: every function is pure
  and returns plain data. A 'plan' is just `{:facts [...] :next-t n}` — the
  caller threads `:next-t` through, or derives it from `:facts` with `next-t`.

  HONEST: the attribute keywords and their value domains are prototype
  templates (§16). The exact attribute definitions — cardinality, value types,
  uniqueness, history — must conform to the real Datom.world schema, which does
  not exist in this checkout yet (see CONTRACT.md: dao.lease, dao.shibi,
  dao.jing, dao.space are modelled here as yin.box.* modules). Treat this as
  the agreed vocabulary for box facts, not as an installed schema: there is no
  validation, no retraction, no uniqueness enforcement, and no metadata (`m`)
  beyond 0. Everything returns new values; nothing mutates."
  (:require [clojure.string :as str]))


;; =============================================================================
;; attributes
;; =============================================================================

(def attributes
  "The box attribute keywords (spec §16). Keys are the short names, values the
  attribute keywords used in fact position `a`. Prototype vocabulary — see the
  namespace docstring for the conformance caveat."
  {:id :box/id
   :type :box/type
   :manifest :box/manifest
   :runtime :box/runtime
   :space :box/space
   :lease :box/lease
   :provider :box/provider
   :epoch :box/epoch
   :state :box/state
   :continuation :box/continuation
   :event-cursor :box/event-cursor})

(def attribute-names
  "Set of all box attribute keywords."
  (set (vals attributes)))

(def value-domain
  "Declared value domain for each attribute — prototype only, documented, not
  enforced by any function here. `:*` means 'any'."
  {:box/id :string
   :box/type :keyword
   :box/manifest :content-ref-or-map
   :box/runtime :keyword
   :box/space ::*         ; space id / ref (string in this prototype)
   :box/lease :*          ; lease book id (string in this prototype)
   :box/provider :keyword
   :box/epoch :integer
   :box/state :keyword
   :box/continuation :*   ; continuation ref / export blob
   :box/event-cursor :integer})

(def valid-box-types
  "Prototype box kinds. §16 leaves the taxonomy to the real schema; these are
  the shapes the yin.box runtime can describe today."
  #{:sandbox :service})

(def valid-states
  "Prototype box states (the §18 lifecycle vocabulary as this v0.1 uses it)."
  #{:declared :running :parked :suspended :halted :error})


;; =============================================================================
;; fact shape
;; =============================================================================

(defn fact
  "Construct a five-field fact `[e a v t m]`. `t` defaults to 1 and `m` to 0
  when omitted; pass `:t`/`:m` in the trailing map to override."
  ([e a v] (fact e a v {}))
  ([e a v {:keys [t m]}] [e a v (or t 1) (or m 0)]))

(defn tx-of
  "Transaction id of a fact, or nil when x is not a fact vector."
  [f]
  (when (and (vector? f) (= 5 (count f)))
    (nth f 3)))

(defn next-t
  "Next transaction id: `(max t) + 1` over `facts`, or 1 when empty. Never
  reads a clock — the caller owns time."
  [facts]
  (if (seq facts)
    (inc (long (reduce max (map tx-of facts))))
    1))


;; =============================================================================
;; box entity ids
;; =============================================================================

(defn box-entity
  "Canonical entity id for a box: `\"box:<id>\"` when the id is a string,
  keyword or number, else `\"box:nanoid\"`."
  [id]
  (str "box:" (if (or (string? id) (keyword? id) (number? id)) (name id) "nanoid")))

(defn entity-box-id
  "Inverse of `box-entity`: the box id encoded in an entity string, or nil
  when the entity is not a box entity."
  [e]
  (when (and (string? e) (str/starts-with? e "box:"))
    (subs e 4)))


;; =============================================================================
;; template -> facts
;; =============================================================================

(defn- attr-fact
  "A single attribute fact at a shared transaction `t`, or nil when the
  template does not carry that attribute."
  [e a v t]
  (when (some? v) [e a v t 0]))

(defn declaration-facts
  "Build the fact templates for one box declaration at transaction `t`
  (default 1). `decl` is a plain map with any of:
    :box/id        required — box id (the entity is `(box-entity id)`)
    :box/type      keyword, e.g. :sandbox
    :box/manifest  content ref string or manifest map
    :box/runtime   keyword, e.g. :yin.vm
    :box/space     space id
    :box/lease     lease id
    :box/provider  keyword
    :box/epoch     integer
    :box/state     keyword, e.g. :declared
  Only attributes present in `decl` become facts; nil values are skipped.
  Returns a vector of `[e a v t m]` in a stable order (the order of
  `attribute-names`'s definition below). Pure; no state."
  ([decl] (declaration-facts decl 1))
  ([decl t]
   (when-not (map? decl)
     (throw (ex-info "declaration must be a map" {:yin.box/error :schema})))
   (when-not (some? (:box/id decl))
     (throw (ex-info "declaration requires :box/id" {:yin.box/error :schema})))
   (let [e (box-entity (:box/id decl))]
     (vec
      (keep identity
            [(attr-fact e :box/id (:box/id decl) t)
             (attr-fact e :box/type (:box/type decl) t)
             (attr-fact e :box/manifest (:box/manifest decl) t)
             (attr-fact e :box/runtime (:box/runtime decl) t)
             (attr-fact e :box/space (:box/space decl) t)
             (attr-fact e :box/lease (:box/lease decl) t)
             (attr-fact e :box/provider (:box/provider decl) t)
             (attr-fact e :box/epoch (:box/epoch decl) t)
             (attr-fact e :box/state (:box/state decl) t)
             (attr-fact e :box/continuation (:box/continuation decl) t)
             (attr-fact e :box/event-cursor (:box/event-cursor decl) t)])))))

(defn facts-of
  "Build a full plan from several declarations. `decls` is a seq of
  declaration maps (each gets its own entity). Facts are emitted in order with
  monotonic transaction ids starting at `start-t` (default `(next-t after)`).
  `after` is an optional seq of existing facts whose max tx seeds the
  counter. Returns `{:facts [...] :next-t n}` where `:next-t` is the next
  unused transaction id."
  ([decls] (facts-of decls []))
  ([decls after]
   (let [start (next-t after)
         acc (reduce
              (fn [{:keys [facts t]} decl]
                (let [new (declaration-facts decl t)]
                  {:facts (into facts new)
                   :t (if (seq new) (inc t) t)}))
              {:facts [] :t start} decls)]
     {:facts (:facts acc) :next-t (:t acc)})))


;; =============================================================================
;; reading the fact vector back
;; =============================================================================

(defn entity-facts
  "All facts for entity `e` in `facts`, in original order."
  [facts e]
  (filterv (fn [f] (= e (nth f 0))) facts))

(defn attrs-of
  "Map of `a -> v` for entity `e` at the latest transaction present in
  `facts` (latest value wins, cardinality-one view). Returns {} when absent."
  [facts e]
  (let [fs (entity-facts facts e)]
    (into {}
          (map (fn [[k {:keys [v]}]] [k v]))
          (reduce (fn [m f]
                    (let [a (nth f 1) v (nth f 2) t (nth f 3)]
                      (if (or (not (contains? m a))
                              (> t (:t (get m a))))
                        (assoc m a {:v v :t t})
                        m)))
                  {}
                  fs))))

(defn as-of
  "Facts for entity `e` as they stood at transaction `t` (facts with
  `<= t`), plus `attrs-of`-style latest view when `:view? true` is passed."
  ([facts e t] (filterv (fn [f] (and (= e (nth f 0)) (<= (nth f 3) t))) facts))
  ([facts e t opts]
   (let [fs (as-of facts e t)]
     (if (:view? opts) (attrs-of fs e) fs))))

(defn declaration?
  "True when `facts` contains at least a :box/id fact for `e` (the minimum a
  declaration must carry)."
  [facts e]
  (boolean (some (fn [f] (and (= e (nth f 0)) (= :box/id (nth f 1)))) facts)))
