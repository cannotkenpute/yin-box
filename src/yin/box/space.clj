(ns yin.box.space
  "Yin.Box scoped tuple space — a prototype of `dao.space` (spec §25).

  A scoped space is a bounded, isolated data environment: a root hash, a
  storage quota and a visibility mode. It is the tuple space of
  `dao.sandbox.space` — generative writes into a writer's own log, associative
  reads, nothing ever removed — LIFTED into a scope, so several boxes can share
  one space without seeing each other's data.

  Two things are new relative to `dao.sandbox.space`:

  1. SCOPED KEYS, never host paths. The logical namespaces a box sees
     (`/workspace`, `/dependencies`, `/tmp`, `/dev`) are represented as logical
     keys (see `logical-keys`), and each stored tuple is
     `[key writer payload]`. A key is a *logical name*, not a filesystem path:
     it is never resolved, joined or opened, and no directory traversal is
     implied. `scope-path-of` reads the namespace a key names purely for
     grouping — it does not touch a disk.
  2. SCOPE ISOLATION. Every entry records the scope it was written in (see
     `scope-id`). `read`, `all` and `match` only see entries visible to the
     caller: entries whose scope id equals the space's, plus — when the space
     is `:shared` — entries written by any other space with the same root.
     `:private` means one scope only.

  Quota is enforced on write: `:quota-bytes` budgets the stored tuples in a
  space's scope, measured as UTF-8 bytes of the printed tuple (see
  `tuple-bytes`). A write that would exceed the quota returns the space
  unchanged rather than throwing — refusal, not failure.

  The space is plain data: a map with a `:space/entries` vector of
  `{:scope … :writer … :tuple …}`. Every operation is pure. This is
  prototype-grade and subordinate to the eventual `dao.space`: no persistence,
  no content hashing (the root hash is supplied by the caller), no compaction,
  no cross-process sharing, and no authority enforcement (`space/read` /
  `space/write` caps are the caller's job)."
  (:refer-clojure :exclude [read])
  (:require [clojure.string :as str]))

(def space-type
  "Tag value identifying a scoped space map."
  :yin.box/space)

(def logical-keys
  "The logical namespaces a box can name inside a scoped space (spec §25).
  These are logical keys, NOT host paths: they are compared as names, never
  opened or resolved."
  [:workspace :dependencies :tmp :dev])

(def default-quota-bytes
  "Default `:quota-bytes` for a space whose opts omit one: 1 MiB."
  (* 1024 1024))

;; =============================================================================
;; Shape / validation
;; =============================================================================

(defn- as-tuple
  "Coerce a sequential tuple to a vector. Rejects strings, maps and other
  seqables that are not meant to be tuples."
  [x]
  (when-not (or (vector? x) (list? x) (seq? x))
    (throw (IllegalArgumentException.
            (str "tuple must be a vector (or list/seq), got " (pr-str x)))))
  (vec x))

(defn- check-space
  "Throw unless `space` is a scoped space map with a entries vector."
  [space]
  (when-not (and (map? space) (= space-type (:space/type space)))
    (throw (IllegalArgumentException.
            (str "not a yin.box space: " (pr-str space)))))
  (when-not (vector? (:space/entries space))
    (throw (IllegalArgumentException. "space has no :space/entries vector")))
  space)

;; =============================================================================
;; Scoped keys (logical names, never host paths)
;; =============================================================================

(defn logical-key
  "Normalise a logical key to a keyword naming one of `logical-keys`, else
  throw.

  Accepts a keyword (`:workspace`), a symbol, or a string (`\"/workspace\"`,
  `\"workspace\"`). Leading `/` and `:` are stripped and the name is
  lower-cased, so `/workspace` and `:workspace` are the same logical key.

  This does NOT touch the host filesystem and does NOT interpret `.` or `..`:
  a scoped key is a logical name. A string that names none of the four logical
  namespaces is rejected, not resolved to a path."
  [k]
  (let [s (cond
            (keyword? k) (name k)
            (string? k) k
            (symbol? k) (name k)
            :else (throw (IllegalArgumentException.
                          (str "logical key must be a keyword or string, got " (pr-str k)))))
        norm (-> s
                 (str/replace-first #"^[/:]+" "")
                 str/lower-case
                 keyword)]
    (when-not (contains? (set logical-keys) norm)
      (throw (IllegalArgumentException.
              (str "unknown logical key: " (pr-str k)
                   " (expected one of " (pr-str logical-keys) ")"))))
    norm))

(defn scoped-key?
  "True when `k` is an accepted logical key (a keyword or string naming one of
  the logical namespaces)."
  [k]
  (try (logical-key k) true (catch IllegalArgumentException _ false)))

(defn scope-path-of
  "The logical namespace (`:workspace` `:dependencies` `:tmp` `:dev`) a key
  names — the path component of a scoped key. Pure string inspection of the
  logical key; it does not resolve a host path and does not verify any
  directory exists."
  [k]
  (logical-key k))

;; =============================================================================
;; Construction
;; =============================================================================

(defn create
  "Create a fresh, empty scoped space.

  `opts` may carry:
  - `:root` — the space's root hash (any string; nothing is hashed here)
  - `:quota-bytes` — storage quota, positive integer, default 1 MiB
  - `:visibility` — `:private` (default) or `:shared`
  - `:space-id` — a name for this scope, default `:default`

  Two spaces that agree on `:root` and are both `:shared` are the same shared
  namespace: each can read the other's tuples. Plain data; no atoms, no
  mutation. Throws ex-info on a bad visibility or quota."
  ([] (create {}))
  ([opts]
   (let [visibility (or (:visibility opts) :private)
         quota (or (:quota-bytes opts) default-quota-bytes)]
     (when-not (#{:private :shared} visibility)
       (throw (ex-info (str "visibility must be :private or :shared, got " (pr-str visibility))
                       {:yin.box/error :space/visibility})))
     (when-not (and (integer? quota) (pos? quota))
       (throw (ex-info (str "quota-bytes must be a positive integer, got " (pr-str quota))
                       {:yin.box/error :space/quota})))
     {:space/type space-type
      :space/root (:root opts)
      :space/visibility visibility
      :space/space-id (or (:space-id opts) :default)
      :space/quota-bytes quota
      :space/entries []})))

;; =============================================================================
;; Ownership / visibility
;; =============================================================================

(defn scope-id
  "The scope identity `space` contributes to tuple ownership: `[:shared root]`
  when visibility is `:shared`, else `[:private space-id]`."
  [space]
  (check-space space)
  (if (= :shared (:space/visibility space))
    [:shared (:space/root space)]
    [:private (:space/space-id space)]))

(defn- visible?
  "True when entry `e` was written in a scope that `space` may read: exactly
  its own scope, or — when shared — any scope with the same root."
  [space e]
  (let [s-scope (scope-id space)]
    (or (= s-scope (:scope e))
        (and (= :shared (:space/visibility space))
             (= :shared (first (:scope e)))
             (= (:root space) (second (:scope e)))))))

;; =============================================================================
;; Reading
;; =============================================================================

(defn read
  "All tuples in `writer`'s own log within `space`'s visible scope, in the
  order that writer wrote them. Unknown writers have an empty log."
  [space writer]
  (check-space space)
  (into [] (comp (filter (fn [e] (and (visible? space e) (= writer (:writer e)))))
                 (map :tuple))
        (:space/entries space)))

(defn all
  "Every tuple visible to `space`, across all writers' logs, in global write
  order."
  [space]
  (check-space space)
  (into [] (comp (filter #(visible? space %)) (map :tuple))
        (:space/entries space)))

;; =============================================================================
;; Quota
;; =============================================================================

(defn tuple-bytes
  "The quota cost of a tuple: the UTF-8 byte length of its printed form. A
  deterministic measure so a pure function can enforce a storage quota without
  touching a disk."
  [tuple]
  (alength (.getBytes (pr-str tuple) "UTF-8")))

(defn used-bytes
  "Bytes currently charged against `space`'s quota for the scope `space` can
  see: the sum of `tuple-bytes` over its visible entries."
  [space]
  (check-space space)
  (reduce + 0 (map (comp tuple-bytes :tuple) (filter #(visible? space %) (:space/entries space)))))

(defn remaining-bytes
  "Bytes still available under `space`'s quota (never negative)."
  [space]
  (check-space space)
  (max 0 (- (:space/quota-bytes space) (used-bytes space))))

;; =============================================================================
;; Writing
;; =============================================================================

(defn write!
  "Generatively write `payload` into `writer`'s own log in `space`'s scope,
  under the scoped key `key`.

  `key` must be a logical key (see `logical-key`): `/workspace` is accepted as
  a logical name and stored as `:workspace`, never as a host path. The stored
  tuple is `[key writer payload]`.

  Quota is enforced: if the new tuple would push the scope's `used-bytes` over
  `:quota-bytes`, the space is returned UNCHANGED (refusal, not a throw).
  Returns a new space; the input is untouched. Validates space and key before
  the quota check so a bad key throws even on a full space."
  [space key writer payload]
  (check-space space)
  (let [k (logical-key key)
        tuple [k writer payload]
        cost (tuple-bytes tuple)]
    (if (> (+ (used-bytes space) cost) (:space/quota-bytes space))
      space
      (assoc space :space/entries
             (conj (:space/entries space)
                   {:scope (scope-id space)
                    :writer writer
                    :tuple tuple})))))

;; =============================================================================
;; Pattern matching / query
;; =============================================================================

(defn- wildcard?
  "True for the positional wildcard symbol `_` (no namespace)."
  [x]
  (and (symbol? x) (nil? (namespace x)) (= "_" (name x))))

(defn- position-match?
  "True when a template position matches a tuple position: `_` matches any
  single value, otherwise values must be equal."
  [template-value tuple-value]
  (or (wildcard? template-value)
      (= template-value tuple-value)))

(defn- tuple-match?
  "True when `template` and `tuple` have equal width and agree position by
  position under `position-match?`."
  [template tuple]
  (and (= (count template) (count tuple))
       (every? true? (map position-match? template tuple))))

(defn- normalize-template
  "Coerce a match template to a vector. A trailing `&` symbol (no namespace)
  is left in place for `template-match?` to treat as 'any remaining width'."
  [template]
  (as-tuple template))

(defn- template-match?
  "Like `tuple-match?`, but a trailing `&` symbol matches any remaining width.
  Also accepts a single map wildcard: when the template is a map, every
  key/value pair must equal the corresponding key/value of a tuple position
  that is a map (subset match). Plain positional templates are the common
  case."
  [template tuple]
  (let [t (vec template)
        tup (vec tuple)]
    (cond
      ;; map template: subset match on a tuple whose elements are maps
      (and (= 1 (count t)) (map? (first t)))
      (some (fn [v] (and (map? v)
                         (every? (fn [[k want]] (= want (get v k))) (first t))))
            tup)

      ;; empty template: every visible tuple fits
      (zero? (count t))
      true

      :else
      (let [amp? (and (pos? (count t))
                      (let [last-t (peek t)]
                        (and (symbol? last-t) (nil? (namespace last-t)) (= "&" (name last-t)))))]
        (if amp?
          (let [prefix (subvec t 0 (dec (count t)))]
            (and (>= (count tup) (count prefix))
                 (every? true? (map position-match? prefix tup))))
          (tuple-match? t tup))))))

(defn match
  "Associatively find tuples visible to `space` whose shape fits `template`.

  Positional template matching, as in `dao.sandbox.space`:
  - the symbol `_` matches any single value at that position;
  - a trailing `&` matches any remaining width (prefix match);
  - a single-map template `[  {:key val} ]` matches any tuple containing a map
    that has at least those key/value pairs.
  Tuples are returned in global write order. Flat one-level matching: `_` is
  not interpreted inside nested collections, and a literal `_` in a tuple
  cannot be escaped — use a different tag.

  `match` is the query: pass a template (or a `[ `?var …]`-style template, the
  same shape) and get back every tuple that fits. Passing the empty vector
  returns every visible tuple."
  [space template]
  (check-space space)
  (let [tpl (normalize-template template)]
    (filterv (fn [tuple] (template-match? tpl tuple)) (all space))))

(defn query
  "Alias for `match`: a named entry point so callers can read as a query.
  Same semantics — a pattern (template) over the visible tuples."
  [space template]
  (match space template))
