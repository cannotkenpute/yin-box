(ns yin.box.image.builder
  "Yinfile and lockfile build (spec §26–28).

  `read-yinfile` parses a declarative Yinfile EDN string and validates the
  required keys (`:name :version :runtime :source`). `build` turns a Yinfile
  plus a map of source path -> source text into an image manifest map, hashing
  every source via `yin.box.verifier/content-hash` and setting
  `:image/program` and `:image/modules`. `lock` pins a Yinfile + manifest into a
  lockfile map (`:lock/version 1`, `:runtime`, `:modules`, `:program`,
  `:semantic-abi`).

  Honesty: `lock` pins hashes that exist — source module hashes from the
  manifest. It never invents a dependency hash; declared `:dependencies` with
  no built content are not claimed as pinned. The runtime entry pins the
  runtime declaration by content hash when no resolved runtime ref is present
  in the manifest (documented below), never a fabricated resolved-image hash.

  Requires only Clojure core and `yin.box.verifier`."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [yin.box.verifier :as verifier]))

(def yinfile-version 1)

(def required-yinfile-keys
  "Keys every Yinfile must declare (spec §26)."
  [:name :version :runtime :source])

(def default-semantic-abi "yin-semantic-v1")

(def default-uast-version 1)


;; ===... canonical form (self-contained, deterministic)

(defn- canonical-str
  "Deterministic String for `x`: maps recursively sorted by key, sets sorted,
  vectors kept in order."
  [x]
  (cond
    (map? x)
    (str "{"
         (str/join ", "
                   (map (fn [[k v]] (str (canonical-str k) " " (canonical-str v)))
                        (sort-by (comp pr-str key) x)))
         "}")

    (set? x)
    (str "#{" (str/join " " (sort (map canonical-str x))) "}")

    (vector? x)
    (str "[" (str/join " " (map canonical-str x)) "]")

    :else
    (pr-str x)))

(defn- canonical-hash
  "Content ref of the canonical form of `x`."
  [x]
  (verifier/content-hash (canonical-str x)))


;; ===... Yinfile

(defn- yinfile-error
  [reason detail]
  (ex-info (str "invalid Yinfile: " (name reason) (when detail (str " — " detail)))
           {:yin.box/error :yinfile
            :reason reason
            :detail detail}))

(defn- source-path
  "The source path declared by a Yinfile: `(:path (:source y))` for the map
  form, or the string itself for the shorthand string form."
  [y]
  (let [s (:source y)]
    (cond
      (string? s) s
      (map? s) (:path s)
      :else nil)))

(defn- validate-yinfile
  "Validate a parsed Yinfile map. Returns the map or throws ex-info
  `{:yin.box/error :yinfile}`."
  [y]
  (when-not (map? y)
    (throw (yinfile-error :not-a-map "Yinfile must be a map")))
  (let [missing (vec (filter (fn [k] (or (not (contains? y k))
                                        (nil? (get y k))))
                             required-yinfile-keys))]
    (when (seq missing)
      (throw (yinfile-error :missing-keys
                            (str "missing required keys: " (pr-str missing))))))
  (when-not (and (string? (:name y)) (not (str/blank? (:name y))))
    (throw (yinfile-error :invalid-name ":name must be a non-blank string")))
  (when-not (and (string? (:version y)) (not (str/blank? (:version y))))
    (throw (yinfile-error :invalid-version ":version must be a non-blank string")))
  (when-not (or (and (string? (:runtime y)) (not (str/blank? (:runtime y))))
                (keyword? (:runtime y)))
    (throw (yinfile-error :invalid-runtime ":runtime must be a non-blank string or keyword")))
  (let [sp (source-path y)]
    (when-not (and (string? sp) (not (str/blank? sp)))
      (throw (yinfile-error :invalid-source
                            ":source must be a map with a non-blank string :path, or a string path"))))
  y)

(defn read-yinfile
  "Parse `edn-string` as a Yinfile and validate its required keys
  (`:name :version :runtime :source`). Returns the Yinfile map or throws
  ex-info `{:yin.box/error :yinfile}` on malformed EDN or a missing/invalid
  key."
  [edn-string]
  (when-not (string? edn-string)
    (throw (yinfile-error :not-a-string "Yinfile input must be an EDN string")))
  (let [parsed (try
                 (edn/read-string {:default (fn [_ v] v)} edn-string)
                 (catch Throwable t
                   (throw (yinfile-error :parse-error
                                         (or (.getMessage t) "could not read EDN")))))]
    (validate-yinfile parsed)))


;; ===... build

(defn- require-sources
  "Validate the sources map: path -> source String."
  [sources]
  (when-not (map? sources)
    (throw (ex-info "sources must be a map of path -> source string"
                    {:yin.box/error :build
                     :reason :bad-sources})))
  (doseq [[path content] sources]
    (when-not (string? path)
      (throw (ex-info "source path must be a string"
                      {:yin.box/error :build
                       :reason :bad-source-path
                       :path path})))
    (when-not (string? content)
      (throw (ex-info (str "source text for " (pr-str path) " must be a string")
                      {:yin.box/error :build
                       :reason :bad-source-content
                       :path path}))))
  sources)

(defn- hash-sources
  "Deterministic map of source path -> content ref, over sources in sorted
  path order."
  [sources]
  (into (sorted-map)
        (for [path (sort (keys sources))]
          (let [ref (verifier/content-hash (get sources path))]
            [path ref]))))

(defn- manifest-hash
  "Identity ref of a manifest: content hash of its canonical form without
  `:image/hash`."
  [manifest]
  (canonical-hash (dissoc manifest :image/hash)))

(defn build
  "Build an image manifest from `yinfile` (a parsed Yinfile map) and `sources`
  (map of source path -> source text). Every source string is hashed via
  `yin.box.verifier/content-hash`; `:image/modules` maps each source path to
  its content ref; `:image/program` names the entry source and all modules.
  Returns the manifest map with `:image/hash`. Throws ex-info on an invalid
  Yinfile or a missing entry source."
  [yinfile sources]
  (validate-yinfile yinfile)
  (require-sources sources)
  (let [entry-path (source-path yinfile)
        module-refs (hash-sources sources)]
    (when-not (contains? module-refs entry-path)
      (throw (ex-info (str "entry source " (pr-str entry-path) " not found in sources")
                      {:yin.box/error :build
                       :reason :missing-source
                       :path entry-path})))
    (let [entry-ref (get module-refs entry-path)
          semantic-abi (or (:semantic-abi yinfile) default-semantic-abi)
          uast-version (or (:uast-version yinfile) default-uast-version)
          runtime-value (:runtime yinfile)
          program {:source entry-ref
                   :source-hash entry-ref
                   :entrypoint entry-path
                   :deps module-refs}
          base {:yin.box/image-version 1
                :image/type :application
                :image/name (:name yinfile)
                :image/tag (if (string? (:tag yinfile)) (:tag yinfile) "latest")
                :image/version (:version yinfile)
                :image/extends (if (vector? (:extends yinfile)) (:extends yinfile) [])
                :image/modules module-refs
                :image/resources []
                :image/effects (set (filter keyword? (:effects yinfile)))
                :image/compatibility {:uast-version uast-version
                                      :semantic-abi semantic-abi}
                :image/program program
                :image/runtime (if (map? runtime-value)
                                 runtime-value
                                 {:name runtime-value})}]
      (assoc base :image/hash (manifest-hash base)))))


;; ===... lockfile

(defn- module-entries
  "Normalise `:image/modules` of `manifest` to a sorted map name -> entry map
  carrying `:hash` (and `:version` when the manifest entry declares one).
  Accepts a map name -> ref / {:hash ref} or a vector of refs."
  [modules]
  (let [entries
        (cond
          (map? modules)
          (for [[k v] modules
                :let [nm (if (keyword? k) (name k) k)
                      ref (cond
                            (verifier/valid-ref? v) (verifier/normalize-ref v)
                            (and (map? v) (verifier/valid-ref? (:hash v)))
                            (verifier/normalize-ref (:hash v))
                            :else nil)]]
            [nm (cond-> {:hash ref}
                  (and (map? v) (:version v)) (assoc :version (:version v)))])

          (vector? modules)
          (map-indexed (fn [idx v]
                         (let [ref (when (verifier/valid-ref? v)
                                     (verifier/normalize-ref v))]
                           [(str idx) {:hash ref}]))
                       modules)

          :else [])]
    (into (sorted-map) entries)))

(defn- runtime-lock
  "Pin the runtime declaration. Prefers an explicit resolved ref in the
  manifest's `:image/runtime` (a ref string, or a map carrying `:hash`); when
  the manifest only carries a declaration (e.g. `{:name \"python:core-0.2\"}`),
  pins that declaration by canonical content hash — never a fabricated
  resolved-image hash."
  [yinfile manifest]
  (let [r (:image/runtime manifest)
        declared-name (cond
                        (and (map? r) (some? (:name r))) (:name r)
                        (string? r) r
                        :else (:runtime yinfile))
        hash (cond
               (verifier/valid-ref? r) (verifier/normalize-ref r)
               (and (map? r) (verifier/valid-ref? (:hash r)))
               (verifier/normalize-ref (:hash r))
               (some? r) (canonical-hash (dissoc r :hash))
               :else (canonical-hash (:runtime yinfile)))]
    (cond-> {:hash hash}
      (some? declared-name) (assoc :name declared-name))))

(defn lock
  "Produce a lockfile map pinning `manifest` for `yinfile`:

    {:lock/version 1
     :runtime {:name ... :hash <ref>}
     :modules {name {:hash <ref>} ...}
     :program {:uast <ref>}
     :semantic-abi \"...\"}

  Module hashes are the content refs of the manifest's modules. `:program/:uast`
  is the content hash of the canonical `:image/program` map. `:semantic-abi`
  comes from the manifest compatibility block (default \"yin-semantic-v1\")."
  [yinfile manifest]
  (validate-yinfile yinfile)
  (when-not (map? manifest)
    (throw (ex-info "manifest must be a map"
                    {:yin.box/error :lock
                     :reason :invalid-manifest})))
  (let [semantic-abi (or (get-in manifest [:image/compatibility :semantic-abi])
                         (get-in manifest [:image/runtime :semantic-abi])
                         default-semantic-abi)
        uast-hash (cond
                    (map? (:image/program manifest))
                    (canonical-hash (:image/program manifest))
                    (verifier/valid-ref? (:image/hash manifest))
                    (verifier/normalize-ref (:image/hash manifest))
                    :else (canonical-hash (:image/program manifest)))]
    {:lock/version 1
     :runtime (runtime-lock yinfile manifest)
     :modules (module-entries (:image/modules manifest))
     :program {:uast uast-hash}
     :semantic-abi semantic-abi}))
