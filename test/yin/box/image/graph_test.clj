(ns yin.box.image.graph-test
  "Content-addressed image DAG acceptance (v0.2 contract §9)."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.image.graph :as graph]))

(defn- r
  "Deterministic 64-hex content ref for integer n."
  [n]
  (str "sha256:" (format "%064x" (long n))))

(defn- manifest
  [deps-extra]
  (merge {:yin.box/image-version 1
          :image/type :application
          :image/name "demo"
          :image/tag "v1"
          :image/version "0.1.0"}
         deps-extra))

;; --- dependencies ---------------------------------------------------------

(deftest dependencies-reads-extends-modules-runtime
  (testing "extends order, module map values, runtime ref string"
    (let [m (manifest {:image/extends [(r 1) (r 2)]
                       :image/modules {"a" (r 3) "b" (r 4)}
                       :image/runtime (r 5)})]
      (is (= [(r 1) (r 2) (r 3) (r 4) (r 5)] (graph/dependencies m)))))
  (testing "modules as a vec keeps its order"
    (let [m (manifest {:image/modules [(r 9) (r 8)]})]
      (is (= [(r 9) (r 8)] (graph/dependencies m)))))
  (testing "runtime map is not a ref and is ignored; empty manifest has no deps"
    (is (= [] (graph/dependencies (manifest {:image/runtime {:engine :yin.vm}}))))
    (is (= [] (graph/dependencies (manifest {}))))
    (is (= [] (graph/dependencies {}))))
  (testing "duplicate refs collapse"
    (let [m (manifest {:image/extends [(r 1) (r 1)]
                       :image/modules [(r 1)]})]
      (is (= [(r 1)] (graph/dependencies m))))))

;; --- diamond topo order ---------------------------------------------------

(def ^:private a (r 100))
(def ^:private b (r 101))
(def ^:private c (r 102))
(def ^:private d (r 103))

(def ^:private diamond
  {a (manifest {:image/extends [b c]})
   b (manifest {:image/extends [d]})
   c (manifest {:image/modules {"d" d}})
   d (manifest {})})

(def ^:private module-root (r 200))
(def ^:private module-dep (r 201))
(def ^:private runtime-ref (r 202))

(def ^:private module-graph
  {module-root (manifest {:image/modules [(r 203) module-dep]
                          :image/runtime runtime-ref})
   module-dep (manifest {})
   runtime-ref (manifest {})
   (r 203) (manifest {})})

(deftest diamond-topo-orders-deps-before-dependents
  (let [order (graph/topo-order diamond)
        idx (into {} (map-indexed (fn [i ref] [ref i]) order))]
    (testing "every node appears exactly once"
      (is (= [a b c d] (sort order)))
      (is (= 4 (count order))))
    (testing "dependency edges point forward in the order"
      (is (< (idx d) (idx b)))
      (is (< (idx d) (idx c)))
      (is (< (idx b) (idx a)))
      (is (< (idx c) (idx a))))
    (testing "order is deterministic"
      (is (= order (graph/topo-order diamond))))))

(deftest topo-order-covers-modules-and-runtime-refs
  (let [order (graph/topo-order module-graph)
        idx (into {} (map-indexed (fn [i ref] [ref i]) order))]
    (is (= 4 (count order)))
    (is (< (idx module-dep) (idx module-root)))
    (is (< (idx runtime-ref) (idx module-root)))
    (is (< (idx (r 203)) (idx module-root)))
    (is (= (last order) module-root))))

(deftest validate-graph-passes-valid-graphs
  (is (= diamond (graph/validate-graph diamond)))
  (is (= {} (graph/validate-graph {})))
  (testing "dependencies missing from the map are treated as leaves"
    (is (= {a (manifest {:image/extends [(r 999)]})}
           (graph/validate-graph {a (manifest {:image/extends [(r 999)]})})))))

;; --- cycles ---------------------------------------------------------------

(deftest cycle-throws
  (testing "two-node cycle"
    (let [g {(r 1) (manifest {:image/extends [(r 2)]})
             (r 2) (manifest {:image/extends [(r 1)]})}
          ex (try (graph/validate-graph g) nil
                  (catch clojure.lang.ExceptionInfo e e))]
      (is (some? ex))
      (is (= :image-graph (:yin.box/error (ex-data ex))))
      (is (= :cycle (:reason (ex-data ex))))))
  (testing "self cycle"
    (let [g {(r 1) (manifest {:image/extends [(r 1)]})}
          ex (try (graph/validate-graph g) nil
                  (catch clojure.lang.ExceptionInfo e e))]
      (is (= :cycle (:reason (ex-data ex))))))
  (testing "cycle through a module ref"
    (let [g {(r 1) (manifest {:image/modules [(r 2)]})
             (r 2) (manifest {:image/runtime (r 1)})}
          ex (try (graph/validate-graph g) nil
                  (catch clojure.lang.ExceptionInfo e e))]
      (is (= :cycle (:reason (ex-data ex))))))
  (testing "topo-order propagates the cycle throw"
    (let [g {(r 1) (manifest {:image/extends [(r 2)]})
             (r 2) (manifest {:image/extends [(r 1)]})}]
      (is (thrown? clojure.lang.ExceptionInfo (graph/topo-order g))))))

;; --- depth ----------------------------------------------------------------

(defn- chain
  "n manifests: (r 1) -> (r 2) -> ... -> (r n)."
  [n]
  (into {}
        (for [i (range 1 (inc n))]
          [(r i) (manifest (if (< i n)
                             {:image/extends [(r (inc i))]}
                             {}))])))

(deftest depth-limit
  (testing "a chain at exactly max-depth (32) is valid"
    (let [g (chain graph/max-depth)]
      (is (= graph/max-depth (count g)))
      (is (= graph/max-depth (count (graph/topo-order g))))
      (is (= (r 1) (last (graph/topo-order g))))))
  (testing "a chain over max-depth throws :depth"
    (let [g (chain (inc graph/max-depth))
          ex (try (graph/validate-graph g) nil
                  (catch clojure.lang.ExceptionInfo e e))]
      (is (some? ex))
      (is (= :image-graph (:yin.box/error (ex-data ex))))
      (is (= :depth (:reason (ex-data ex))))
      (is (> (:depth (ex-data ex)) graph/max-depth))))
  (testing "topo-order refuses an over-deep chain too"
    (is (thrown? clojure.lang.ExceptionInfo
                 (graph/topo-order (chain (inc graph/max-depth)))))))

;; --- node count -----------------------------------------------------------

(deftest node-count-limit
  (testing "max-nodes flat manifests are valid"
    (let [g (into {} (for [i (range graph/max-nodes)] [(r i) (manifest {})]))]
      (is (= graph/max-nodes (count (graph/validate-graph g))))))
  (testing "one over max-nodes throws :nodes"
    (let [g (into {} (for [i (range (inc graph/max-nodes))] [(r i) (manifest {})]))
          ex (try (graph/validate-graph g) nil
                  (catch clojure.lang.ExceptionInfo e e))]
      (is (some? ex))
      (is (= :image-graph (:yin.box/error (ex-data ex))))
      (is (= :nodes (:reason (ex-data ex)))))))

;; --- reachable ------------------------------------------------------------

(deftest reachable-set
  (testing "diamond from root reaches all four, includes root"
    (is (= #{a b c d} (graph/reachable diamond a))))
  (testing "from a branch only that branch and its deps"
    (is (= #{b d} (graph/reachable diamond b)))
    (is (= #{c d} (graph/reachable diamond c))))
  (testing "leaf reaches only itself"
    (is (= #{d} (graph/reachable diamond d))))
  (testing "dep through modules map and runtime ref"
    (is (= #{module-root module-dep runtime-ref (r 203)}
           (graph/reachable module-graph module-root))))
  (testing "unknown root is a singleton; refs missing from map appear but do not expand"
    (is (= #{(r 555)} (graph/reachable diamond (r 555))))
    (let [g {a (manifest {:image/extends [b (r 777)]})}]
      (is (= #{a b (r 777)} (graph/reachable g a)))))
  (testing "reachable terminates on a cyclic map"
    (let [g {(r 1) (manifest {:image/extends [(r 2)]})
             (r 2) (manifest {:image/extends [(r 1)]})}]
      (is (= #{(r 1) (r 2)} (graph/reachable g (r 1)))))))

(deftest constants-match-contract
  (is (= 32 graph/max-depth))
  (is (= 1000 graph/max-nodes)))
