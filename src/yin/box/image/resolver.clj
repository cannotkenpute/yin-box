(ns yin.box.image.resolver
  "Image resolution algorithm (SPEC v0.2 §13; contract agent 3).

  Pure over plain maps. A manifest is any map carrying `:image/extends`
  (vector of refs) and/or `:image/modules` (map of name→ref, or a vector of
  refs). Nothing here reads or writes the content store, hashes anything, or
  verifies integrity/provenance — those belong to the manifest, verifier and
  registry layers. The resolver only walks the declared image graph.

  Public API:

    (resolve lookup alias-or-ref) -> manifest map
      Walk `:image/extends` and `:image/modules` transitively from the
      requested alias-or-ref; reject inheritance cycles; throw an ex-info
      tagged {:yin.box/error :unresolved} when any referenced image is absent
      from `lookup`. Returns the root manifest as supplied by `lookup`
      (resolution does not synthesize or merge a new manifest).

    (resolve-graph lookup root-ref) -> {:root ref
                                        :manifests {ref manifest ...}
                                        :order [refs ...]}
      Every reachable manifest keyed by the ref it was looked up under, and
      `:order` topologically sorted with dependencies before dependents.
      `:root` echoes `root-ref`.

  `lookup` is a map of ref (or alias) → manifest, or a function of
  ref → manifest. A ref supplied by neither is unresolved.

  Determinism: `:image/extends` keeps its declared order; map-form
  `:image/modules` entries are visited sorted by module name, so the output
  order never depends on map iteration order.

  Error tags in ex-data (`:yin.box/error`):
    :unresolved      - a referenced image (root or transitive) is missing, or
                       the lookup returned a non-map for it
    :cycle           - a ref reappears on the current DFS path
    :invalid-lookup  - `lookup` is neither a map nor a function"
  (:refer-clojure :exclude [resolve]))


(def ^:private unresolved :unresolved)


(defn- fail
  "Throw an ex-info carrying the stable error tag at `:yin.box/error`."
  [error-kind message data]
  (throw (ex-info message (merge {:yin.box/error error-kind} data))))


(defn- as-lookup-fn
  "Coerce `lookup` into a function of ref → manifest (may return nil)."
  [lookup]
  (cond
    (map? lookup)  (fn [ref] (get lookup ref))
    (fn? lookup)   lookup
    (nil? lookup)  (constantly nil)
    :else
    (fail :invalid-lookup
          "lookup must be a map of ref→manifest or a function of ref→manifest"
          {:lookup lookup})))


(defn- fetch
  "Look up `ref`; throw :unresolved when the lookup cannot supply a manifest."
  [get-manifest ref]
  (let [manifest (get-manifest ref)]
    (when (nil? manifest)
      (fail unresolved
            (str "Unresolved image ref: " (pr-str ref))
            {:ref ref}))
    (when-not (map? manifest)
      (fail unresolved
            (str "Lookup for image ref " (pr-str ref)
                 " did not return a manifest map")
            {:ref ref :reason :not-a-manifest}))
    manifest))


(defn- module-refs
  "Module refs of manifest `m`: map-form sorted by module name, vector/set
  form kept in declared order (sets sorted by their printed form)."
  [m]
  (let [mods (:image/modules m)]
    (cond
      (map? mods)        (mapv val (sort-by (comp str key) mods))
      (sequential? mods) (vec mods)
      (set? mods)        (vec (sort-by str mods))
      :else              [])))


(defn- dependency-refs
  "Direct dependency refs of manifest `m`: `:image/extends` in declared order,
  then `:image/modules`."
  [m]
  (let [ext (:image/extends m)
        ext (cond
              (nil? ext)         []
              (sequential? ext)  (vec ext)
              (set? ext)         (vec (sort-by str ext))
              :else              [ext])]
    (vec (concat ext (module-refs m)))))


(defn- walk-node
  "Depth-first walk from `ref`.

  `path`      - vector of refs on the current DFS stack (cycle detection)
  `manifests` - ref→manifest accumulator for fully expanded refs
  `order`     - refs appended after all their dependencies (deps-first)

  Returns [manifests order]. Throws :cycle when `ref` is already on `path`,
  :unresolved when the lookup cannot supply `ref`."
  [get-manifest ref path manifests order]
  (cond
    (contains? (set path) ref)
    (fail :cycle
          (str "Image cycle detected: " (pr-str (conj path ref)))
          {:ref ref :path (conj path ref)})

    (contains? manifests ref)
    [manifests order]

    :else
    (let [manifest (fetch get-manifest ref)
          path' (conj path ref)
          [manifests order]
          (reduce (fn [[manifests order] dep]
                    (walk-node get-manifest dep path' manifests order))
                  [manifests order]
                  (dependency-refs manifest))]
      [(assoc manifests ref manifest) (conj order ref)])))


(defn resolve-graph
  "Resolve `root-ref` and every image it transitively inherits or includes.

  Returns
    {:root root-ref
     :manifests {ref manifest ...}
     :order [refs ...]}   ; dependencies before dependents

  Throws ex-info {:yin.box/error :unresolved} if the root or any transitive
  ref is missing from `lookup`, and {:yin.box/error :cycle} if the graph
  contains an inheritance cycle."
  [lookup root-ref]
  (let [get-manifest (as-lookup-fn lookup)
        [manifests order] (walk-node get-manifest root-ref [] {} [])]
    {:root root-ref
     :manifests manifests
     :order order}))


(defn resolve
  "Resolve `alias-or-ref` to its manifest map.

  Walks `:image/extends` and `:image/modules` transitively to validate that
  the whole graph resolves and is acyclic, then returns the root manifest as
  supplied by `lookup`. Throws ex-info {:yin.box/error :unresolved} on a
  missing ref or {:yin.box/error :cycle} on a cycle."
  [lookup alias-or-ref]
  (get (:manifests (resolve-graph lookup alias-or-ref)) alias-or-ref))
