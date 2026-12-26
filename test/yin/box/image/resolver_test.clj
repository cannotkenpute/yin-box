(ns yin.box.image.resolver-test
  "Tests for yin.box.image.resolver — image resolution algorithm
  (contract agent 3, spec §13). Run with:
    ~/.local/bin/clojure -M:test -n yin.box.image.resolver-test"
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.image.resolver :as resolver]))


;; ===... fixtures

(defn ref-for
  "A syntactically valid content ref (sha256:<64 lowercase hex>) derived from n."
  [n]
  (format "sha256:%064x" n))

(defn manifest
  "Minimal image manifest for resolver tests."
  [nm type & {:keys [extends modules hash extends?]}]
  (cond-> {:yin.box/image-version 1
           :image/type type
           :image/name nm
           :image/tag "core"
           :image/version "0.2.0"
           :image/hash hash}
    (or extends? (seq extends)) (assoc :image/extends (vec extends))
    modules (assoc :image/modules modules)))

(defn ex-data-of
  "Run thunk; return the ex-data of the ExceptionInfo it throws, or nil."
  [thunk]
  (try
    (thunk)
    nil
    (catch clojure.lang.ExceptionInfo e
      (ex-data e))))

;; A small inherited image graph:
;;   base (runtime)  <- std (runtime, extends base)
;;   base            <- mod (module, extends base)
;;   app (application, extends std, module "json" -> mod)
(def r-base (ref-for 1))
(def r-std (ref-for 2))
(def r-mod (ref-for 3))
(def r-app (ref-for 4))

(def base-img (manifest "python3" :runtime :hash r-base :extends [] :modules {}))
(def std-img (manifest "python3-std" :runtime :hash r-std :extends [r-base]))
(def mod-img (manifest "json" :module :hash r-mod :extends []))
(def app-img (manifest "myapp" :application :hash r-app
                       :extends [r-std]
                       :modules {"json" r-mod}))

(def graph
  {r-base base-img
   r-std std-img
   r-mod mod-img
   r-app app-img})


;; ===... resolve-graph happy path

(deftest resolve-graph-returns-order-and-manifests
  (let [g (resolver/resolve-graph graph r-app)]
    (testing "root, manifests and order are the contracted keys"
      (is (= #{:root :manifests :order} (set (keys g))))
      (is (= r-app (:root g))))
    (testing "every reachable manifest is returned, keyed by ref"
      (is (= {r-base base-img r-std std-img r-mod mod-img r-app app-img}
             (:manifests g))))
    (testing "order is dependencies before dependents"
      (is (= [r-base r-std r-mod r-app] (:order g)))
      (is (vector? (:order g)))
      (is (= 4 (count (:order g))))
      (doseq [[before after] [[r-base r-std]
                              [r-base r-mod]
                              [r-std r-app]
                              [r-mod r-app]]]
        (is (< (.indexOf ^java.util.List (:order g) before)
               (.indexOf ^java.util.List (:order g) after)))))))

(deftest resolve-returns-root-manifest
  (testing "resolve returns the root manifest map itself"
    (is (= app-img (resolver/resolve graph r-app)))
    (is (= base-img (resolver/resolve graph r-base))))
  (testing "transitive validation still happens even though only the root is returned"
    (is (= :unresolved
           (:yin.box/error
            (ex-data-of #(resolver/resolve (dissoc graph r-base) r-app))))))
  (testing "an alias key in a lookup map resolves to its manifest"
    (let [with-alias (assoc graph "myapp:latest" app-img)]
      (is (= app-img (resolver/resolve with-alias "myapp:latest")))
      (is (= "myapp:latest" (:root (resolver/resolve-graph with-alias "myapp:latest"))))
      (is (= app-img (get-in (resolver/resolve-graph with-alias "myapp:latest")
                             [:manifests "myapp:latest"]))))))

(deftest lookup-may-be-a-function
  (let [lookup (fn [ref] (get graph ref))]
    (testing "resolve-graph works with a lookup fn"
      (is (= (resolver/resolve-graph graph r-app)
             (resolver/resolve-graph lookup r-app))))
    (testing "resolve works with a lookup fn"
      (is (= app-img (resolver/resolve lookup r-app))))))

(deftest unused-lookup-entries-are-not-included
  (let [stray (ref-for 999)
        g (resolver/resolve-graph (assoc graph stray {:image/name "stray"}) r-app)]
    (is (= [r-base r-std r-mod r-app] (:order g)))
    (is (not (contains? (:manifests g) stray)))))


;; ===... module forms and determinism

(deftest modules-vec-form-is-supported
  (let [r-a (ref-for 10)
        r-b (ref-for 11)
        r-root (ref-for 12)
        a (manifest "a" :module :hash r-a)
        b (manifest "b" :module :hash r-b)
        root (manifest "root" :application :hash r-root
                       :extends []
                       :modules [r-b r-a])]
    (let [g (resolver/resolve-graph {r-a a r-b b r-root root} r-root)]
      (testing "vector modules are visited in declared order"
        (is (= [r-b r-a r-root] (:order g))))
      (testing "all module manifests land in :manifests"
        (is (= #{r-a r-b r-root} (set (keys (:manifests g)))))))))

(deftest map-modules-order-is-deterministic
  (let [r-alpha (ref-for 101)
        r-mid (ref-for 102)
        r-zeta (ref-for 103)
        r-root (ref-for 200)
        lookup {r-alpha (manifest "alpha" :module :hash r-alpha)
                r-mid (manifest "mid" :module :hash r-mid)
                r-zeta (manifest "zeta" :module :hash r-zeta)
                r-root (manifest "root" :application :hash r-root
                                 :modules {"zeta" r-zeta "alpha" r-alpha "mid" r-mid})}
        g (resolver/resolve-graph lookup r-root)]
    (testing "map modules are visited sorted by module name, not map order"
      (is (= [r-alpha r-mid r-zeta r-root] (:order g))))
    (testing "repeated calls agree"
      (is (= g (resolver/resolve-graph lookup r-root))))))

(deftest shared-dependency-appears-once
  (let [r-shared (ref-for 20)
        r-left (ref-for 21)
        r-right (ref-for 22)
        r-root (ref-for 23)
        shared (manifest "shared" :runtime :hash r-shared)
        left (manifest "left" :runtime :hash r-left :extends [r-shared])
        right (manifest "right" :runtime :hash r-right :extends [r-shared])
        root (manifest "root" :application :hash r-root :extends [r-left r-right])
        lookup {r-shared shared r-left left r-right right r-root root}
        g (resolver/resolve-graph lookup r-root)]
    (testing "diamond graph visits the shared dependency once, before both parents"
      (is (= [r-shared r-left r-right r-root] (:order g)))
      (is (= 4 (count (:order g))))
      (is (= 4 (count (distinct (:order g))))))
    (testing "manifest map has each node once"
      (is (= #{r-shared r-left r-right r-root} (set (keys (:manifests g))))))))


;; ===... missing refs

(deftest missing-root-throws-unresolved
  (let [missing (ref-for 404)
        thrown (try (resolver/resolve graph missing) nil
                    (catch clojure.lang.ExceptionInfo e e))
        d (ex-data thrown)]
    (is (instance? clojure.lang.ExceptionInfo thrown))
    (is (= :unresolved (:yin.box/error d)))
    (is (= missing (:ref d)))
    (is (re-find #"Unresolved" (.getMessage thrown))))
  (testing "resolve-graph on a missing root also throws :unresolved"
    (let [missing (ref-for 404)]
      (is (= :unresolved
             (:yin.box/error (ex-data-of #(resolver/resolve-graph graph missing))))))))

(deftest missing-transitive-ref-throws-unresolved
  (testing "an extends ref absent from the lookup throws :unresolved naming that ref"
    (let [r-orphan (ref-for 30)
          orphan (manifest "orphan" :application :hash r-orphan
                           :extends [(ref-for 31)])
          d (ex-data-of #(resolver/resolve {r-orphan orphan} r-orphan))]
      (is (= :unresolved (:yin.box/error d)))
      (is (= (ref-for 31) (:ref d)))))
  (testing "a module ref absent from the lookup throws :unresolved"
    (let [r-root (ref-for 32)
          root (manifest "root" :application :hash r-root
                         :modules {"ghost" (ref-for 33)})
          d (ex-data-of #(resolver/resolve-graph {r-root root} r-root))]
      (is (= :unresolved (:yin.box/error d)))
      (is (= (ref-for 33) (:ref d)))))
  (testing "an empty lookup cannot resolve anything"
    (is (= :unresolved (:yin.box/error (ex-data-of #(resolver/resolve {} r-app))))))
  (testing "a lookup fn returning nil is unresolved, not a nil manifest"
    (is (= :unresolved
           (:yin.box/error (ex-data-of #(resolver/resolve (fn [_] nil) r-app))))))
  (testing "a lookup returning a non-map is unresolved, never silently accepted"
    (let [d (ex-data-of #(resolver/resolve {r-base "not a manifest"} r-base))]
      (is (= :unresolved (:yin.box/error d)))
      (is (= :not-a-manifest (:reason d))))))


;; ===... cycles

(deftest cycles-are-rejected
  (testing "a two-node inheritance cycle throws :cycle with the path"
    (let [r-a (ref-for 50)
          r-b (ref-for 51)
          a (manifest "a" :runtime :hash r-a :extends [r-b])
          b (manifest "b" :runtime :hash r-b :extends [r-a])
          d (ex-data-of #(resolver/resolve {r-a a r-b b} r-a))]
      (is (= :cycle (:yin.box/error d)))
      (is (= r-a (:ref d)))
      (is (= [r-a r-b r-a] (:path d)))))
  (testing "a self-extending image is a cycle"
    (let [r-self (ref-for 52)
          self (manifest "self" :runtime :hash r-self :extends [r-self])
          d (ex-data-of #(resolver/resolve {r-self self} r-self))]
      (is (= :cycle (:yin.box/error d)))
      (is (= r-self (:ref d)))))
  (testing "a cycle reachable through modules is rejected"
    (let [r-root (ref-for 60)
          r-m (ref-for 61)
          root (manifest "root" :application :hash r-root :modules {"loop" r-m})
          m (manifest "loop" :module :hash r-m :extends [r-root])
          d (ex-data-of #(resolver/resolve-graph {r-root root r-m m} r-root))]
      (is (= :cycle (:yin.box/error d)))
      (is (= r-root (:ref d)))
      (is (= [r-root r-m r-root] (:path d)))))
  (testing "cycles in an acyclic-looking sibling branch are still caught"
    (let [r-root (ref-for 70)
          r-good (ref-for 71)
          r-x (ref-for 72)
          r-y (ref-for 73)
          root (manifest "root" :application :hash r-root :extends [r-good r-x])
          good (manifest "good" :runtime :hash r-good)
          x (manifest "x" :runtime :hash r-x :extends [r-y])
          y (manifest "y" :runtime :hash r-y :extends [r-x])
          d (ex-data-of #(resolver/resolve {r-root root r-good good r-x x r-y y} r-root))]
      (is (= :cycle (:yin.box/error d))))))


;; ===... shapes and purity

(deftest minimal-manifests-without-optional-keys-resolve
  (testing "a manifest with no :image/extends and no :image/modules resolves alone"
    (let [r (ref-for 80)]
      (is (= {:image/name "solo"} (resolver/resolve {r {:image/name "solo"}} r)))
      (is (= [r] (:order (resolver/resolve-graph {r {:image/name "solo"}} r))))))
  (testing "a single-ref :image/extends (not wrapped in a vector) is accepted"
    (let [r-a (ref-for 81) r-b (ref-for 82)]
      (is (= [r-b r-a]
             (:order (resolver/resolve-graph
                      {r-a {:image/extends r-b} r-b {}} r-a)))))))

(deftest resolution-is-pure
  (let [before graph
        order-before (resolver/resolve-graph graph r-app)]
    (resolver/resolve graph r-app)
    (resolver/resolve-graph graph r-app)
    (testing "the lookup map is not mutated"
      (is (= before graph)))
    (testing "repeated resolution yields equal results"
      (is (= order-before (resolver/resolve-graph graph r-app))))
    (testing "a bad lookup type is rejected loudly, not silently treated as empty"
      (is (= :invalid-lookup
             (:yin.box/error (ex-data-of #(resolver/resolve 42 r-app))))))))
