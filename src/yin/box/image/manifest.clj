(ns yin.box.image.manifest
  "Yin.Box v0.2 image manifest schema (spec §8, §10) — the contract surface
  every other image namespace builds on.

  An image manifest is a plain EDN map carrying `:yin.box/image-version` 1 and
  `:image/*` keys from the shared vocabulary:

    :image/type           one of #{:runtime :application :module :continuation}
    :image/name           string (required)
    :image/version        string (required)
    :image/tag            string (optional)
    :image/extends        vector of content refs
    :image/modules        map name -> ref, OR vector of refs
    :image/resources      vector of content refs
    :image/effects        set of keywords
    :image/compatibility  map (e.g. {:uast-version 1 :semantic-abi \"yin-semantic-v1\"})
    :image/program        map
    :image/runtime        content ref or map
    :image/hash           content ref (the identity)

  `validate` is strict and fails closed: unknown `:image/*` keys and wrongly
  typed values throw an ex-info carrying `{:yin.box/error :image-manifest}`.
  Non-`:image/*` top-level keys (e.g. `:language`, `:runtime`, `:compiler` that
  a runtime-image manifest may carry alongside the image schema) are tolerated
  — only the `:image/*` namespace is closed here, per the contract.

  `canonical` renders any EDN value as a deterministic string: map keys and set
  elements are sorted recursively, vectors keep their order, then `pr-str`.
  Equivalent manifests always produce identical canonical strings, regardless
  of how their maps or sets were built. `content-hash` is the authoritative
  identity — `\"sha256:<64hex>\"` via `yin.box.verifier/content-hash` over the
  UTF-8 bytes of `(canonical m)` — and `ref` is an alias of it.

  Purity: no I/O, no clock, no atoms. Requires only Clojure core and
  yin.box.verifier."
  (:refer-clojure :exclude [ref])
  (:require [clojure.string :as str]
            [yin.box.verifier :as verifier]))

;; ===... schema vocabulary

(def current-image-version
  "The only `:yin.box/image-version` this schema accepts."
  1)

(def image-types
  "The four image categories (spec §7). Anything else is not an image."
  #{:runtime :application :module :continuation})

(def image-keys
  "Every `:image/*` key the schema recognises. Any other key in the `:image`
  namespace is rejected by `validate`."
  #{:image/type :image/name :image/tag :image/version :image/extends
    :image/modules :image/resources :image/effects :image/compatibility
    :image/program :image/runtime :image/hash})

(def required-image-keys
  "Keys every manifest must carry: the version, the category, and a name and
  version for the image itself."
  #{:image/type :image/name :image/version})


;; ===... validation helpers

(defn- bad!
  "Throw an image-manifest validation error with the stable error shape.
  `data` (optional) is merged into the ex-data for callers that want detail."
  ([msg] (bad! msg nil))
  ([msg data]
   (throw (ex-info msg (merge {:yin.box/error :image-manifest} data)))))

(defn- non-blank-string? [x]
  (and (string? x) (not (str/blank? x))))

(defn- ref-string?
  "True when `x` is a syntactically valid content reference (as understood by
  yin.box.verifier: `\"sha256:<64hex>\"` or bare 64-char lowercase hex)."
  [x]
  (and (string? x) (verifier/valid-ref? x)))

(defn- check-unknown-image-keys!
  "Reject any key in the `:image` namespace that is not in `image-keys`.
  Strict per contract: a forward-compatible key must be added here
  deliberately, never silently carried."
  [m]
  (doseq [k (keys m)
          :when (and (keyword? k)
                     (= "image" (namespace k))
                     (not (contains? image-keys k)))]
    (bad! (str "unknown :image/* key: " (pr-str k)) {:key k})))

(defn- check-ref-vector!
  "`:image/extends` / `:image/resources`: a vector of content refs."
  [m k]
  (when (contains? m k)
    (let [v (get m k)]
      (when-not (vector? v)
        (bad! (str k " must be a vector of content refs, got: " (pr-str v))
              {:key k :value v}))
      (doseq [r v]
        (when-not (ref-string? r)
          (bad! (str k " entries must be content refs (\"sha256:<64hex>\"), got: "
                      (pr-str r))
                {:key k :value r}))))))

(defn- check-modules!
  "`:image/modules`: map name -> ref, OR vector of refs. Module names in the
  map form are non-blank strings or keywords."
  [m]
  (when (contains? m :image/modules)
    (let [mods (:image/modules m)]
      (cond
        (vector? mods)
        (doseq [r mods]
          (when-not (ref-string? r)
            (bad! (str ":image/modules entries must be content refs, got: " (pr-str r))
                  {:key :image/modules :value r})))

        (map? mods)
        (doseq [[k v] mods]
          (when-not (or (non-blank-string? k) (keyword? k))
            (bad! (str ":image/modules names must be strings or keywords, got: " (pr-str k))
                  {:key :image/modules :name k}))
          (when-not (ref-string? v)
            (bad! (str ":image/modules value for " (pr-str k)
                       " must be a content ref, got: " (pr-str v))
                  {:key :image/modules :name k :value v})))

        :else
        (bad! (str ":image/modules must be a map of name -> ref or a vector of refs, got: "
                   (pr-str mods))
              {:key :image/modules :value mods})))))

(defn- check-effects!
  "`:image/effects`: a set of keywords (the effects the image may use)."
  [m]
  (when (contains? m :image/effects)
    (let [fx (:image/effects m)]
      (when-not (set? fx)
        (bad! (str ":image/effects must be a set of keywords, got: " (pr-str fx))
              {:key :image/effects :value fx}))
      (doseq [e fx]
        (when-not (keyword? e)
          (bad! (str ":image/effects entries must be keywords, got: " (pr-str e))
                {:key :image/effects :value e}))))))

(defn- check-compatibility!
  "`:image/compatibility`: a map; `:uast-version` (when present) a positive
  integer, `:semantic-abi` (when present) a non-blank string."
  [m]
  (when (contains? m :image/compatibility)
    (let [c (:image/compatibility m)]
      (when-not (map? c)
        (bad! (str ":image/compatibility must be a map, got: " (pr-str c))
              {:key :image/compatibility :value c}))
      (when (and (contains? c :uast-version)
                 (not (and (integer? (:uast-version c))
                           (pos? (:uast-version c)))))
        (bad! (str ":image/compatibility/:uast-version must be a positive integer, got: "
                   (pr-str (:uast-version c)))
              {:key :image/compatibility :value (:uast-version c)}))
      (when (and (contains? c :semantic-abi)
                 (not (non-blank-string? (:semantic-abi c))))
        (bad! (str ":image/compatibility/:semantic-abi must be a non-blank string, got: "
                   (pr-str (:semantic-abi c)))
              {:key :image/compatibility :value (:semantic-abi c)})))))

(defn- check-runtime!
  "`:image/runtime`: a content ref string or a map (e.g. {:engine ...})."
  [m]
  (when (contains? m :image/runtime)
    (let [rt (:image/runtime m)]
      (when-not (or (ref-string? rt) (map? rt))
        (bad! (str ":image/runtime must be a content ref or a map, got: " (pr-str rt))
              {:key :image/runtime :value rt})))))

(defn- check-hash!
  "`:image/hash`: when present, a valid content ref."
  [m]
  (when (contains? m :image/hash)
    (when-not (ref-string? (:image/hash m))
      (bad! (str ":image/hash must be a content ref, got: " (pr-str (:image/hash m)))
            {:key :image/hash :value (:image/hash m)}))))


;; ===... validate

(defn validate
  "Validate an image manifest; returns `m` unchanged on success, throws an
  ex-info with `{:yin.box/error :image-manifest}` on any defect.

  Checks: `m` is a map; `:yin.box/image-version` is 1; no unknown `:image/*`
  key; `:image/type` is one of `image-types`; `:image/name` and
  `:image/version` are non-blank strings; every other recognised `:image/*`
  key has the right type (refs are checked with `yin.box.verifier/valid-ref?`).
  Non-`:image/*` top-level keys are tolerated (the `:image` namespace is the
  closed one)."
  [m]
  (when-not (map? m)
    (bad! (str "image manifest must be a map, got: " (pr-str (type m)))))
  (when-not (= current-image-version (:yin.box/image-version m))
    (bad! (str "unsupported :yin.box/image-version " (pr-str (:yin.box/image-version m))
               " (expected " current-image-version ")")))
  (check-unknown-image-keys! m)
  (when-not (contains? image-types (:image/type m))
    (bad! (str "unsupported :image/type " (pr-str (:image/type m))
               " (expected one of " (pr-str (sort image-types)) ")")))
  (when-not (non-blank-string? (:image/name m))
    (bad! (str ":image/name must be a non-blank string, got: " (pr-str (:image/name m)))))
  (when-not (non-blank-string? (:image/version m))
    (bad! (str ":image/version must be a non-blank string, got: " (pr-str (:image/version m)))))
  (when (contains? m :image/tag)
    (when-not (non-blank-string? (:image/tag m))
      (bad! (str ":image/tag must be a non-blank string, got: " (pr-str (:image/tag m))))))
  (check-ref-vector! m :image/extends)
  (check-modules! m)
  (check-ref-vector! m :image/resources)
  (check-effects! m)
  (check-compatibility! m)
  (when (contains? m :image/program)
    (when-not (map? (:image/program m))
      (bad! (str ":image/program must be a map, got: " (pr-str (:image/program m))))))
  (check-runtime! m)
  (check-hash! m)
  m)


;; ===... canonical encoding

(defn- order-key
  "Tiebreaker for values whose `pr-str` forms are identical (e.g. numeric
  types that print the same): compare class names so distinct values never
  collapse under the sorted collection comparator."
  [x]
  (if (nil? x) "nil" (.getName (class x))))

(defn- canonical-compare
  "Total order over EDN values: by `pr-str` form, then by class name. Gives a
  deterministic ordering that works across mixed key/element types (keywords,
  strings, numbers, collections)."
  [a b]
  (let [c (compare (pr-str a) (pr-str b))]
    (if (zero? c)
      (compare (order-key a) (order-key b))
      c)))

(defn- canon
  "Recursively normalise `x`: maps become key-sorted maps, sets become
  element-sorted sets, vectors/sequences keep their order (as vectors),
  everything else is unchanged."
  [x]
  (cond
    (map? x) (into (sorted-map-by canonical-compare)
                   (map (fn [[k v]] [(canon k) (canon v)]))
                   x)
    (set? x) (into (sorted-set-by canonical-compare) (map canon) x)
    (vector? x) (mapv canon x)
    (sequential? x) (mapv canon x)
    :else x))

(defn canonical
  "Deterministic String encoding of `m` (a manifest or any EDN value): map
  keys and set elements are sorted recursively, vectors keep their order and
  all nested collections are normalised the same way, rendered with `pr-str`.
  Equal values always yield the same string however their maps or sets were
  built; `pr-str` is EDN, so the encoding is readable and lossless."
  [m]
  (pr-str (canon m)))


;; ===... identity

(defn content-hash
  "The authoritative identity (spec §10) of `m`: `\"sha256:<64hex>\"` over the
  UTF-8 bytes of `(canonical m)`, computed by
  `yin.box.verifier/content-hash`. Equal manifests hash identically. Any
  `:image/hash` already present inside `m` is part of what is hashed — hash a
  manifest without it to obtain its identity."
  [m]
  (verifier/content-hash (canonical m)))

(def ref
  "Alias of `content-hash`: the content-addressed reference (identity) of a
  manifest."
  content-hash)
