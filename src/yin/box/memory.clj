(ns yin.box.memory
  "Memory accounting — the per-box memory budget book (spec §13).

  A budget book is a plain map: a cap plus an itemised ledger of what a box
  currently holds. Everything a running box can keep alive is accounted as a
  named category, each paid for at a caller-supplied size in bytes:

      :objects        live values the program holds
      :env            the environment / bindings
      :closures       closure records (captured env chains)
      :continuations  parked or live continuations
      :collections    collection allocations (lists, maps, buffers)
      :stream-buffers stream backing buffers
      :host-calls     bytes held by in-flight host calls
      :other          anything else the caller needs to charge

  Pure data in, pure data out. No atoms, no clock, no hidden state: a charge
  returns either `{:status :ok :book <new book>}` or a structured refusal
  `{:status :denied :book <unchanged book> :error {...} :remaining n
  :requested n}`. The caller threads the returned book; nothing is mutated in
  place.

  HONEST LIMITATION (spec §13): a memory book is an ACCOUNTING discipline, not
  an isolation boundary. Shared persistent structures must not let tenants
  evade limits: a value that is shared between boxes (a shared env, a
  structural-sharing list, a central map) may be counted once by the box that
  created it while other boxes hold references to the same bytes for free, and
  conversely a release by one holder must not shrink another holder's ledger.
  This book counts the bytes a box CHARGES, so the runtime must charge every
  holder (or use a shared, refcounted account) rather than trusting one box's
  ledger to describe the heap. It also does not measure the JVM heap and cannot
  prevent an allocation that happens before a charge is made — enforcement is
  only as good as the call sites that charge before allocating.

  Prototype-grade: the category layout and charge/release protocol are v0.1."

  (:require [clojure.string :as str]))


;; =============================================================================
;; accounting categories
;; =============================================================================

(def categories
  "The memory categories a box's book accounts, in the order they are reported.
  Each is a keyword naming what the bytes are held by."
  [:objects :env :closures :continuations :collections :stream-buffers :host-calls :other])

(defn category?
  "True when `k` is a category this book accounts."
  [k]
  (and (keyword? k) (contains? (set categories) k)))


;; =============================================================================
;; book construction and accessors
;; =============================================================================

(defn- bad-book!
  "Throw a structured memory-book error when a book or cap is malformed."
  [msg data]
  (throw (ex-info msg (merge {:yin.box/error :memory} data))))

(defn- non-negative-int?
  "True when `n` is an integer and not negative."
  [n]
  (and (integer? n) (not (neg? n))))

(defn empty-usage
  "The zero ledger — every accounting category at 0 bytes."
  []
  (zipmap categories (repeat 0)))

(defn book
  "Build a memory budget book with the given byte `cap` and an optional
  `:id` for the box it belongs to. `cap` must be a positive integer or nil
  (nil means 'unbounded'; charging against an unbounded cap always fits). The
  ledger starts empty. The book is plain data:
  {:id :cap :usage :entries}."
  ([cap] (book cap nil))
  ([cap id]
   (when-not (or (nil? cap) (and (integer? cap) (pos? cap)))
     (bad-book! "memory budget cap must be a positive integer or nil"
                {:cap cap}))
   {:id id
    :cap cap
    :usage (empty-usage)
    :entries []}))

(defn ledger
  "Normalise a book's ledger. A book is the source of truth; if a caller hands
  in a malformed ledger the missing categories are treated as 0."
  [b]
  (let [u (or (:usage b) {})]
    (into (empty-usage)
          (for [c categories]
            [c (let [v (get u c 0)]
                 (if (non-negative-int? v) v 0))]))))

(defn usage
  "The current ledger of a book: a map of category -> bytes currently charged."
  [b]
  (ledger b))

(defn total
  "Total bytes currently charged across every category of `b`."
  [b]
  (reduce + 0 (vals (ledger b))))

(defn cap
  "The byte cap of `b`, or nil when the book is unbounded."
  [b]
  (:cap b))

(defn current
  "Bytes currently charged in category `c` of `b` (0 when unknown)."
  [b c]
  (get (ledger b) c 0))

(defn remaining
  "Bytes still available under `b`'s cap, or nil when the book is unbounded."
  [b]
  (when-let [c (cap b)]
    (max 0 (- c (total b)))))

(defn within?
  "True when `b`'s total charge is within its cap (always true when unbounded)."
  [b]
  (let [c (cap b)]
    (or (nil? c) (<= (total b) c))))


;; =============================================================================
;; charge / release
;; =============================================================================

(defn- fail
  "A structured refusal: the book is unchanged and the reason is plain data."
  [b reason requested msg]
  {:status :denied
   :book b
   :requested requested
   :remaining (remaining b)
   :error {:yin.box/error :memory
           :reason reason
           :requested requested
           :cap (cap b)
           :used (total b)
           :remaining (remaining b)
           :message msg}})

(defn resolve-category
  "Resolve a category keyword or a `[category key]` descriptor to
  `{:category c :key k}`. A bare category has a nil key; a descriptor whose
  first element is a known category and whose optional second element is a key
  is accepted. Unknown categories are rejected with a structured error."
  [category-or-descriptor]
  (let [c (cond
            (category? category-or-descriptor) category-or-descriptor
            (vector? category-or-descriptor) (first category-or-descriptor)
            :else nil)]
    (when-not (category? c)
      (throw (ex-info (str "unknown memory category: " (pr-str category-or-descriptor))
                      {:yin.box/error :memory
                       :reason :unknown-category
                       :category category-or-descriptor})))
    (let [k (when (vector? category-or-descriptor)
              (second category-or-descriptor))]
      {:category c :key k})))

(defn- add-entry
  "Append a ledger entry for a charge when a key was supplied. A book without
  keys keeps only aggregate usage."
  [entries {:keys [category key] :as _desc} bytes]
  (if (some? key)
    (conj entries {:category category :key key :bytes bytes})
    entries))

(defn charge
  "Charge `bytes` in `category` against book `b`.

  `category` is a keyword in `categories`, or a `[category key]` descriptor
  (the key lets a caller itemise a specific allocation, e.g.
  `[:stream-buffers :stdout]`). `bytes` must be a non-negative integer.

  Returns `{:status :ok :book <new book>}` on success, or a structured refusal
  `{:status :denied :book b :error {...}}` when the charge would push the book
  past its cap. On refusal the book is returned unchanged. `nil` cap means
  unbounded and always succeeds. This fn never throws for a cap overflow; it
  throws only for a malformed category or a negative/non-integer byte count."
  [b category bytes]
  (let [{:keys [category key] :as desc} (resolve-category category)]
    (when-not (non-negative-int? bytes)
      (throw (ex-info (str "charge bytes must be a non-negative integer, got: " (pr-str bytes))
                      {:yin.box/error :memory
                       :reason :bad-bytes
                       :category category
                       :bytes bytes})))
    (let [used (total b)
          c (cap b)]
      (if (and (some? c) (> (+ used bytes) c))
        (fail b :over-cap bytes
              (str "charge of " bytes " bytes in " category
                   " would exceed the memory cap of " c " (used " used ")"))
        (let [u (update (ledger b) category + bytes)]
          {:status :ok
           :book (assoc b
                        :usage u
                        :entries (add-entry (:entries b) desc bytes))})))))

(defn- release-entry
  "Remove up to `bytes` from the itemised `entries` for the given charge
  descriptor `desc`. The aggregate usage ledger is authoritative; entries are
  itemisation only, so a missing entry is tolerated and leaves the entries
  untouched. Removing bytes shrinks the matching entry (or drops it at zero)."
  [entries {:keys [category key]} bytes]
  (if (nil? key)
    entries
    (let [match? (fn [e] (and (= (:category e) category) (= (:key e) key)))]
      (reverse
       (loop [remaining bytes
              rev (reverse entries)
              out []]
         (if (empty? rev)
           out
           (let [e (first rev)
                 rest-rev (rest rev)]
             (if (and (pos? remaining) (match? e))
               (let [take-bytes (min remaining (:bytes e))
                     left (- (:bytes e) take-bytes)
                     remaining' (- remaining take-bytes)]
                 (if (zero? left)
                   (recur remaining' rest-rev out)
                   (recur remaining' rest-rev (conj out (assoc e :bytes left)))))
               (recur remaining rest-rev (conj out e))))))))))

(defn release
  "Release `bytes` previously charged in `category` from book `b`.

  `category` is a keyword in `categories` or a `[category key]` descriptor.
  `bytes` is a positive integer. Returns `{:status :ok :book <new book>}` when
  the category holds at least that many bytes, otherwise a structured refusal
  `{:status :denied :error {...}}` and the book unchanged. Releasing more than
  was charged is an error, never a negative ledger — a book must not be able
  to go into debt to free accounting space."
  [b category bytes]
  (let [{:keys [category key] :as desc} (resolve-category category)]
    (when-not (and (integer? bytes) (pos? bytes))
      (throw (ex-info (str "release bytes must be a positive integer, got: " (pr-str bytes))
                      {:yin.box/error :memory
                       :reason :bad-bytes
                       :category category
                       :bytes bytes})))
    (let [held (current b category)]
      (if (< held bytes)
        (fail b :over-release bytes
              (str "release of " bytes " bytes in " category
                   " exceeds the " held " bytes currently charged"))
        (let [u (update (ledger b) category - bytes)]
          {:status :ok
           :book (assoc b
                        :usage u
                        :entries (release-entry (:entries b) desc bytes))})))))

(defn charged?
  "True when book `b` currently holds at least `bytes` in `category`."
  [b category bytes]
  (>= (current b category) bytes))

(defn reset-book
  "Return a fresh book with the same `:id` and `:cap` as `b` and an empty
  ledger — the state a box starts from when its held memory is reclaimed."
  [b]
  (book (cap b) (:id b)))


;; =============================================================================
;; history (optional itemisation, no hidden state)
;; =============================================================================

(defn entries
  "The itemised charge entries recorded so far in `b`'s book: a vector of
  {:category c :key k :bytes n} in charge order. Empty when no keyed charges
  were made. This is an audit trail, not a store — the usage ledger is what
  enforcement reads."
  [b]
  (:entries b []))

(defn summary
  "A plain-data snapshot of the book: cap, total used, remaining, and the
  per-category usage. Mirrors what the runtime reports for a box."
  [b]
  {:id (:id b)
   :cap (cap b)
   :used (total b)
   :remaining (remaining b)
   :within? (within? b)
   :usage (ledger b)})


;; =============================================================================
;; the honest §13 note, as data
;; =============================================================================

(def §13-note
  "Static note carried in code so the honest limitation is machine-readable:
  shared persistent structures must not let tenants evade limits."
  "Shared persistent structures must not let tenants evade limits: an accounting book counts the bytes a box charges, not the heap it shares. A value shared between boxes (persistent map/list/env, structural sharing) must be charged to every holder or tracked by a shared account; otherwise one tenant's ledger under-reports the memory another tenant can reach. This book is an accounting discipline only, not an isolation boundary (spec §13).")