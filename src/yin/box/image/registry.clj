(ns yin.box.image.registry
  "Image alias registry and registration (spec §10, §11, §14).

  Human-readable names are aliases; content hashes are authoritative
  identities. A registry is a plain map:

    {:aliases       {\"python:core\" \"sha256:<64hex>\"}
     :registrations [{:ref \"sha256:<64hex>\" :publisher <id> :at 1} ...]}

  `register` appends a registration event and points the manifest's alias at
  the newly registered (immutable) ref, so the alias always names the latest
  registration while the `:registrations` vector keeps the full ordered
  history (an alias update never mutates content — spec §10/§11). Nothing here
  reads a clock: `:at` is a deterministic logical sequence number derived from
  the registration log, not wall time. Everything is pure over plain data.

  `registration-facts` projects an image manifest onto the d5 fact tuples of
  spec §11: `[e a v t m]` where entities are keywords (this module's own
  projection), attributes keywords, `t` the long 1 and `m` 0. Only §11's
  fields are emitted: :image/type, :image/name, :image/tag, :image/hash,
  :image/publisher (when the manifest carries one), :image/semantic-abi (from
  `:image/compatibility`), plus :image/module links and per-module
  :module/name / :module/hash facts. Nil-valued facts are omitted.

  Requires only Clojure core."
  (:require [clojure.string :as str]))

(def empty-registry
  "An empty alias registry."
  {:aliases {} :registrations []})

(defn registry?
  "True when x has the registry map shape (or is a bare alias map)."
  [x]
  (and (map? x)
       (or (map? (:aliases x)) (empty? x))))

(defn- register-error
  [reason detail]
  (ex-info (str "image registration failed: " detail)
           {:yin.box/error :image-registration :reason reason :detail detail}))

(defn- image-error
  [reason detail]
  (ex-info (str "invalid image manifest: " detail)
           {:yin.box/error :image-manifest :reason reason :detail detail}))

(defn alias-of
  "The alias string a manifest registers under: `\"<name>:<tag>\"` when a tag
  is present, else `:image/name` as-is. BOTH `:image/name` and `:image/tag`
  may already carry colon-qualified forms (e.g. name \"python:core\"); those
  pass through unchanged."
  [manifest]
  (when-not (map? manifest)
    (throw (image-error :not-a-map "manifest must be a map")))
  (let [n (:image/name manifest)
        t (:image/tag manifest)]
    (when-not (and (string? n) (not (str/blank? n)))
      (throw (image-error :missing-name ":image/name must be a non-blank string")))
    (if (and (string? t) (not (str/blank? t)))
      (str n ":" t)
      n)))

(defn- manifest-ref
  "The immutable content ref of `manifest` — `:image/hash` (the identity)."
  [manifest]
  (let [r (:image/hash manifest)]
    (when-not (and (string? r) (not (str/blank? r)))
      (throw (image-error :missing-hash ":image/hash must be a non-blank content ref")))
    r))

(defn- as-registry
  "Coerce `registry` to the canonical shape (nil / {} -> empty-registry)."
  [registry]
  (cond
    (nil? registry) empty-registry
    (not (map? registry))
    (throw (register-error :bad-registry "registry must be a map"))
    (contains? registry :aliases)
    {:aliases (or (:aliases registry) {})
     :registrations (vec (or (:registrations registry) []))}
    ;; a bare alias -> ref map is accepted as the aliases table
    (every? #(and (string? (key %)) (string? (val %))) registry)
    {:aliases registry :registrations []}
    :else
    (throw (register-error :bad-registry
                           "registry must be a map with :aliases and :registrations"))))

(defn register
  "Register `manifest` under `publisher` in `registry`.

  Returns the updated registry: the manifest's alias (see `alias-of`) points at
  the manifest's immutable `:image/hash` ref (latest registration wins), and
  `:registrations` has `{:ref <ref> :publisher <publisher> :at <seq>}` appended
  (`:at` is the deterministic logical sequence number, 1-based, never a
  clock read). Existing registrations and aliases are preserved. Throws
  ex-info `{:yin.box/error :image-registration}` for a missing publisher or a
  malformed registry, and `{:yin.box/error :image-manifest}` for a manifest
  without a name or `:image/hash`."
  [registry publisher manifest]
  (let [{:keys [aliases registrations]} (as-registry registry)]
    (when (nil? publisher)
      (throw (register-error :missing-publisher "publisher is required")))
    (let [a (alias-of manifest)
          ref (manifest-ref manifest)
          at (inc (long (count registrations)))
          entry {:ref ref :publisher publisher :at at}]
      {:aliases (assoc aliases a ref)
       :registrations (conj (vec registrations) entry)})))

(defn resolve-alias
  "Resolve `alias` (a string, or a keyword whose name matches) in `registry`
  to its immutable content ref. Throws ex-info `{:yin.box/error
  :unknown-alias :alias alias}` when the alias is unknown."
  [registry alias]
  (let [{:keys [aliases]} (as-registry registry)
        key (if (keyword? alias) (name alias) alias)
        ref (when (string? key) (get aliases key))]
    (if (some? ref)
      ref
      (throw (ex-info (str "unknown image alias: " (pr-str alias))
                      {:yin.box/error :unknown-alias :alias alias})))))

(defn resolve-alias?
  "Permissive form of `resolve-alias`: the ref, or nil when the alias is
  unknown. Never throws on an unknown alias; a non-map registry still throws
  via `as-registry`."
  [registry alias]
  (try (resolve-alias registry alias)
       (catch clojure.lang.ExceptionInfo _ nil)))

;; ===... §11 datom projection

(def ^:private fact-t 1)
(def ^:private fact-m 0)

(defn- module-entries
  "Normalise `:image/modules` to a deterministic vector of [name ref] pairs.
  A map is name -> ref (sorted by name); a vector of refs is indexed as
  \"module-0\", \"module-1\", ...; a map value may be a ref string or
  {:hash ref}."
  [manifest]
  (let [mods (:image/modules manifest)
        ref-of (fn [v] (cond (string? v) v
                             (and (map? v) (string? (:hash v))) (:hash v)
                             (and (map? v) (string? (:image/hash v))) (:image/hash v)
                             :else v))]
    (cond
      (map? mods)
      (->> mods
           (map (fn [[k v]] [(if (keyword? k) (name k) (str k)) (ref-of v)]))
           (sort-by first)
           vec)

      (sequential? mods)
      (vec (map-indexed (fn [i v] [(str "module-" i) (ref-of v)]) mods))

      (nil? mods) []

      :else
      (throw (image-error :bad-modules ":image/modules must be a map or a vector")))))

(defn- semantic-abi
  "Semantic ABI string declared by the manifest: `:image/compatibility`'s
  `:semantic-abi`, or a direct `:image/semantic-abi` if present."
  [manifest]
  (or (get-in manifest [:image/compatibility :semantic-abi])
      (:image/semantic-abi manifest)))

(defn registration-facts
  "Project an image manifest onto the spec §11 d5 fact tuples: a vector of
  `[e a v t m]` where entities are keywords, `t` is the long 1 and `m` is 0.

  Image entity is `:image`; module entities are `:module/<name>` (for a map
  `:image/modules`) or `:module/module-<i>` (for a vector). Facts emitted:
  :image/type, :image/name, :image/tag, :image/hash, :image/publisher (only
  when present on the manifest), :image/semantic-abi (when declared), then
  per module :image/module link plus the module's :module/name and
  :module/hash. Nil values are omitted. Throws `{:yin.box/error
  :image-manifest}` when `manifest` is not a map or lacks `:image/name` /
  `:image/hash`."
  [manifest]
  (when-not (map? manifest)
    (throw (image-error :not-a-map "manifest must be a map")))
  (alias-of manifest)
  (manifest-ref manifest)
  (let [img :image
        base (keep identity
                   (map (fn [[a v]]
                          (when (some? v) [img a v (long fact-t) (long fact-m)]))
                        [[:image/type (:image/type manifest)]
                         [:image/name (:image/name manifest)]
                         [:image/tag (:image/tag manifest)]
                         [:image/hash (:image/hash manifest)]
                         [:image/publisher (:image/publisher manifest)]
                         [:image/semantic-abi (semantic-abi manifest)]]))
        mods (module-entries manifest)
        mod-facts
        (mapcat (fn [[nm ref]]
                  (let [ent (keyword "module" nm)]
                    (cond-> [[img :image/module ent (long fact-t) (long fact-m)]]
                      (some? nm)
                      (conj [ent :module/name nm (long fact-t) (long fact-m)])
                      (some? ref)
                      (conj [ent :module/hash ref (long fact-t) (long fact-m)]))))
                mods)]
    (vec (concat base mod-facts))))
