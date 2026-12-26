(ns yin.box.image.graph
  "Content-addressed image DAG (v0.2 contract §9).

  Pure functions over plain maps: a \"manifest map\" is a map of content ref
  -> image manifest. Dependency edges are read from :image/extends,
  :image/modules (map of name -> ref, or vec of refs) and :image/runtime
  (only when that value is itself a ref string, not a map)."
  (:require [clojure.string :as str]))

(def max-depth
  "Maximum allowed dependency chain length, in nodes (a single manifest is
  depth 1)."
  32)

(def max-nodes
  "Maximum allowed number of manifests in one graph."
  1000)

(def ^:private ref-prefix "sha256:")

(defn ref?
  "True when x is a content ref string (\"sha256:...\")."
  [x]
  (and (string? x) (str/starts-with? x ref-prefix)))

(defn- graph-error
  [reason msg data]
  (ex-info msg (merge {:yin.box/error :image-graph :reason reason} data)))

(defn- module-refs
  [modules]
  (cond
    (map? modules) (->> (vals modules) (filter ref?) (sort) vec)
    (sequential? modules) (filterv ref? modules)
    :else []))

(defn dependencies
  "Vec of content refs manifest m depends on: :image/extends (in order), then
  :image/modules (map values sorted, or vec order), then :image/runtime when
  it is a ref. Non-ref entries (e.g. a runtime description map) are ignored;
  duplicate refs are collapsed. Does not include refs not listed in m."
  [m]
  (let [extends (if (sequential? (:image/extends m))
                  (filterv ref? (:image/extends m))
                  [])
        modules (module-refs (:image/modules m))
        runtime (if (ref? (:image/runtime m)) [(:image/runtime m)] [])]
    (vec (distinct (concat extends modules runtime)))))

(defn- adjacency
  [manifests]
  (into {} (map (fn [[r m]] [r (dependencies m)]) manifests)))

(defn validate-graph
  "Validate a manifest map (ref -> manifest). Throws ex-info
  {:yin.box/error :image-graph :reason ...} on:
    - :cycle  (a ref transitively depends on itself)
    - :depth  (a dependency chain longer than max-depth nodes)
    - :nodes  (more than max-nodes manifests)
  Returns the manifest map unchanged when valid. Dependencies that are not
  keys of the map are treated as leaves (unresolved refs are the resolver's
  concern)."
  [manifest-map]
  (let [manifests (or manifest-map {})
        n (count manifests)]
    (when (> n max-nodes)
      (throw (graph-error :nodes
                          (str "image graph has " n " nodes, over max-nodes " max-nodes)
                          {:count n :max max-nodes})))
    (let [adj (adjacency manifests)
          color (atom {})   ;; ref -> :gray (on stack) | :black (done)
          depths (atom {})] ;; ref -> longest chain length in nodes from ref
      (letfn [(visit [node level]
                (let [c (get @color node)]
                  (cond
                    (= :black c) (get @depths node)
                    (= :gray c) (throw (graph-error :cycle
                                                    (str "cycle in image graph at " node)
                                                    {:ref node}))
                    :else
                    (do
                      (when (> level max-depth)
                        (throw (graph-error :depth
                                            (str "image graph depth " level
                                                 " exceeds max-depth " max-depth)
                                            {:ref node :depth level :max max-depth})))
                      (swap! color assoc node :gray)
                      (let [present (filter #(contains? manifests %) (get adj node))
                            d (if (seq present)
                                (inc (apply max (map #(visit % (inc level)) present)))
                                1)]
                        (when (> d max-depth)
                          (throw (graph-error :depth
                                              (str "image graph depth " d
                                                   " exceeds max-depth " max-depth)
                                              {:ref node :depth d :max max-depth})))
                        (swap! color assoc node :black)
                        (swap! depths assoc node d)
                        d)))))]
        (doseq [node (sort (keys manifests))]
          (visit node 1)))
      manifests)))

(defn topo-order
  "Validate and return a vector of refs with every dependency before its
  dependents. Deterministic: nodes are visited in sorted-ref order and each
  node's dependencies in sorted order. Only refs present in manifest-map are
  emitted. Throws the same errors as validate-graph."
  [manifest-map]
  (let [manifests (validate-graph manifest-map)
        adj (adjacency manifests)
        visited (atom #{})
        order (atom [])]
    (letfn [(visit [node]
              (when-not (contains? @visited node)
                (swap! visited conj node)
                (doseq [d (sort (get adj node))]
                  (when (contains? manifests d)
                    (visit d)))
                (swap! order conj node)))]
      (doseq [node (sort (keys manifests))]
        (visit node)))
    @order))

(defn reachable
  "Set of refs reachable from root-ref, following dependency edges through
  manifest-map. Always includes root-ref; refs referenced as dependencies but
  absent from manifest-map are included in the set (they are reachable refs)
  but not expanded. Safe on cyclic input."
  [manifest-map root-ref]
  (let [manifests (or manifest-map {})
        seen (atom #{})]
    (letfn [(walk [r]
              (when-not (contains? @seen r)
                (swap! seen conj r)
                (when (contains? manifests r)
                  (doseq [d (dependencies (get manifests r))]
                    (walk d)))))]
      (walk root-ref))
    @seen))
