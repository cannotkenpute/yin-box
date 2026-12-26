(ns yin.box.facts
  "Module 1 — the append-only fact log for yin.box.

  A fact is the canonical d5 5-tuple [e a v t m]: entity (long), attribute
  (keyword), value (any), transaction (long, monotonic), metadata (long, 0 in
  this prototype). A `facts` value is a plain vector of such tuples; every
  operation returns a new vector and nothing mutates in place.

  Mirrors the surface of dao.sandbox.facts so the two prototype modules can be
  read side by side. `to-db` bridges the log into a dao.db in-memory database.
  dao.db only accepts numeric (non-negative) entity ids — strings throw
  \"String cannot be cast to Number\" inside the engine — so entities here are
  longs (allocate them with `next-eid`). The db is built with an empty schema,
  so dao.db treats every attribute as cardinality-one: re-asserting [e a]
  implicitly retracts the previous value. That matches `lookup` (latest value
  wins). Full history stays in the facts vector; use `as-of` on the facts
  vector for time travel rather than db/as-of.

  This is a prototype: one in-process log, no persistence, no retractions, no
  schema, no concurrency control. Transaction ids are supplied explicitly or
  derived from the log (never from a clock, never from an atom).

  Axioms honored here: the log is append-only history and no operation ever
  removes or rewrites a fact (2); reads return new values and never consume or
  mutate the log (3); a `facts` value is nothing but a vector of plain 5-tuple
  vectors (5 — no atoms, closures, records or side effects in the state), so it
  can be serialized/moved; the module performs no I/O at all, so there is no
  ambient authority and no store semantics (4, 6). `to-db` is a derived dao.db
  index over the log, not a replacement for it: dao.db's cardinality-one
  default hides older [e a] values from the *current* db view, while the log
  keeps every t. dao.stream transport is out of scope for this module (1); the
  log is plain data that any stream can carry."
  (:require [dao.db :as db]
            [dao.db.in-memory :as im]))

;; ===... constructors and validators

(defn fact
  "Construct a fact tuple [e a v t] with metadata 0, or [e a v t m] when the
   optional metadata argument is supplied."
  ([e a v t] [e a v t 0])
  ([e a v t m] [e a v t m]))

(defn fact?
  "True when x has the fact 5-tuple shape: [long keyword any long long]."
  [x]
  (and (vector? x)
       (= 5 (count x))
       (integer? (nth x 0))
       (keyword? (nth x 1))
       (integer? (nth x 3))
       (integer? (nth x 4))))

(defn valid-fact?
  "True when x is a fact tuple with a non-negative entity id, so it can be
   handed to dao.db. Throws nothing; use `validate` to get the reasons."
  [x]
  (and (fact? x)
       (not (neg? (long (nth x 0))))))

(defn valid-facts?
  "True when xs is a collection of facts that all pass `valid-fact?`."
  [xs]
  (and (sequential? xs)
       (every? valid-fact? xs)))

(defn validate
  "Return a vector of human-readable problems with xs (empty when every
   element is a valid fact). Never throws: bad input yields reasons."
  [xs]
  (let [items (if (sequential? xs) xs [::not-a-collection])]
    (->> items
         (keep-indexed
          (fn [i x]
            (cond
              (not (vector? x)) (str i ": not a vector")
              (not (= 5 (count x))) (str i ": expected 5 elements, got " (count x))
              (not (integer? (nth x 0))) (str i ": entity must be an integer")
              (not (keyword? (nth x 1))) (str i ": attribute must be a keyword")
              (not (integer? (nth x 3))) (str i ": transaction must be an integer")
              (not (integer? (nth x 4))) (str i ": metadata must be an integer")
              (neg? (long (nth x 0))) (str i ": entity must be non-negative")
              :else nil)))
         vec)))

;; ===... accessors

(defn e
  "Entity id of a fact."
  [f]
  (nth f 0))

(defn a
  "Attribute keyword of a fact."
  [f]
  (nth f 1))

(defn v
  "Value of a fact."
  [f]
  (nth f 2))

(defn t
  "Transaction id of a fact."
  [f]
  (nth f 3))

(defn m
  "Metadata field of a fact (0 in this prototype)."
  [f]
  (nth f 4))

;; ===... id allocation

(defn next-t
  "Next transaction id: (max t) + 1, or 1 when there are no facts."
  [facts]
  (if (seq facts)
    (inc (long (reduce max (map #(nth % 3) facts))))
    1))

(defn next-eid
  "Next entity id: (max e) + 1, or 1000 when there are no facts."
  [facts]
  (if (seq facts)
    (inc (long (reduce max (map #(nth % 0) facts))))
    1000))

;; ===... writing

(defn append
  "Append one fact with t = (next-t facts). Returns a new facts vector."
  [facts e a v]
  (conj (vec facts) (fact e a v (next-t facts))))

(defn tx
  "Append triples [[e a v] …]; each triple gets its own t (sequential, in
   order). Existing facts are never rewritten."
  [facts triples]
  (reduce (fn [acc [e a v]]
            (append acc e a v))
          (vec facts)
          triples))

;; ===... reading

(defn lookup
  "Latest value for entity e / attribute a, or nil when absent."
  [facts e a]
  (let [best (reduce (fn [best f]
                       (if (and (= e (nth f 0)) (= a (nth f 1)))
                         (let [ft (nth f 3)]
                           (if (or (nil? best) (<= (long (first best)) (long ft)))
                             [ft (nth f 2)]
                             best))
                         best))
                     nil
                     facts)]
    (second best)))

(defn lookup-all
  "All values asserted for entity e / attribute a, in t order (duplicates kept)."
  [facts e a]
  (->> facts
       (filter (fn [f] (and (= e (nth f 0)) (= a (nth f 1)))))
       (sort-by #(nth % 3))
       (mapv #(nth % 2))))

(defn entity
  "Map of {:attr value} for entity e, latest value per attribute.
   Returns {} when the entity has no facts."
  [facts e]
  (reduce (fn [acc f]
            (assoc acc (nth f 1) (nth f 2)))
          {}
          (->> facts
               (filter #(= e (nth % 0)))
               (sort-by #(nth % 3)))))

(defn by-attr
  "All facts for attribute a as [{:e :a :v :t} …], in t order."
  [facts a]
  (->> facts
       (filter #(= a (nth % 1)))
       (sort-by #(nth % 3))
       (mapv (fn [f] {:e (nth f 0) :a (nth f 1) :v (nth f 2) :t (nth f 3)}))))

(defn as-of
  "Facts with t' <= t, preserving log order. Returns a vector."
  [facts t]
  (filterv #(<= (nth % 3) (long t)) facts))

;; ===... dao.db bridge

(defn- check-eid!
  "dao.db requires non-negative numeric entity ids (negatives are tempids and
   would be silently rewritten to fresh ids)."
  [eid]
  (when-not (and (integer? eid) (not (neg? (long eid))))
    (throw (ex-info "yin.box.facts/to-db: dao.db requires non-negative numeric entity ids"
                    {:e eid})))
  (long eid))

(defn- tx-data
  "Convert facts to dao.db :db/add ops (5-element form carries m)."
  [facts]
  (mapv (fn [f]
          [:db/add
           (check-eid! (nth f 0))
           (nth f 1)
           (nth f 2)
           (let [mm (nth f 4)] (if (nil? mm) 0 mm))])
        facts))

(defn to-db
  "Build a dao.db in-memory database from the facts (empty schema, numeric
   entity ids). One transaction: dao.db's cardinality-one default makes the
   latest value per [e a] win, matching `lookup`."
  [facts]
  (let [base (im/create {})]
    (if (empty? facts)
      base
      (:db-after (im/run-tx base (tx-data facts))))))

(defn query
  "Datomic-style query over (to-db facts). Returns a set of tuples.
   Extra inputs are passed through, e.g.
     (query facts '[:find ?p :in $ ?k :where [?e :yin.box/key ?k] [?e :file/path ?p]] \"alpha\")"
  [facts q & inputs]
  (apply db/q q (to-db facts) inputs))
