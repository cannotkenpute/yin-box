(ns yin.box.snapshot-test
  "Acceptance for yin.box.snapshot: deterministic hashing over ordered paths and
  exact sources, tamper detection, workspace restore vs expression replay."
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [yin.box.adapter :as ad]
            [yin.box.snapshot :as snap])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(defn- temp-store
  "A fresh snapshot store rooted in a temp dir."
  []
  (snap/create (str (Files/createTempDirectory
                     "yin-box-snapshot-test-"
                     (make-array FileAttribute 0)))))

(defn- segment-file
  "The `<dir>/segments/<hex>` file for a hash."
  [store h]
  (io/file (:dir store) "segments" (subs h (count snap/hash-prefix))))

(def workspace
  "Two files + an order list + defs, i.e. a full workspace capture."
  {:files {"b.py" "def double(x): return x * 2\ndouble(21)"
           "a.py" "def add(x): return x + 1\nadd(41)"}
   :order ["b.py" "a.py"]
   :defs ["def double(x): return x * 2" "def add(x): return x + 1"]
   :expr "double(21)"
   :value 42
   :created-at 1700000000000})

;; =============================================================================
;; hashing: same content -> same hash
;; =============================================================================

(deftest same-content-same-hash
  (testing "hashing the same manifest twice yields the same sha256 id"
    (is (= (snap/hash-of workspace) (snap/hash-of workspace)))
    (is (re-matches #"sha256:[0-9a-f]{64}" (snap/hash-of workspace))))
  (testing "map insertion order does not change the hash"
    (let [reordered (into {} (reverse (seq workspace)))]
      (is (= (snap/hash-of workspace) (snap/hash-of reordered)))))
  (testing "file order is part of the hashed manifest"
    (is (not= (snap/hash-of workspace)
              (snap/hash-of (assoc workspace :order ["a.py" "b.py"])))))
  (testing "changing a source byte changes the hash"
    (is (not= (snap/hash-of workspace)
              (snap/hash-of (assoc-in workspace [:files "a.py"]
                                       "def add(x): return x + 2\nadd(41)")))))
  (testing "an extra non-manifest key is not hashed"
    (is (= (snap/hash-of workspace) (snap/hash-of (assoc workspace :noise :ignored))))))

(deftest sha256-hex-is-standard
  (testing "sha256-hex matches the well-known digest of the empty string"
    (is (= "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
           (snap/sha256-hex ""))))
  (testing "byte[] and String agree"
    (is (= (snap/sha256-hex "abc")
           (snap/sha256-hex (.getBytes "abc" "UTF-8"))))))

;; =============================================================================
;; snapshot! / verify / manifest / restore
;; =============================================================================

(deftest snapshot-stores-and-verifies
  (let [store (temp-store)
        res (snap/snapshot! store workspace)
        h (:snapshot/hash res)]
    (testing "snapshot! returns the canonical hash and the workspace labels"
      (is (= (str "sha256:" (snap/sha256-hex (snap/serialize (snap/normalize-manifest workspace))))
             h))
      (is (pos? (:snapshot/size res)))
      (is (true? (:snapshot/files res)))
      (is (= 2 (:snapshot/order res))))
    (testing "the hash is a function of content, not of the store"
      (is (= h (snap/hash-of workspace))))
    (testing "verify passes on the stored bytes"
      (is (true? (snap/verify store h)))
      (is (true? (snap/exists? store h)))
      (is (= [h] (snap/list-hashes store))))
    (testing "manifest returns the normalised manifest"
      (let [m (snap/manifest store h)]
        (is (= (snap/normalize-manifest workspace) m))
        (is (= ["b.py" "a.py"] (:order m)))
        (is (= "def add(x): return x + 1\nadd(41)" (get-in m [:files "a.py"])))))
    (testing "snapshot! is idempotent: same hash, one segment"
      (is (= h (:snapshot/hash (snap/snapshot! store workspace))))
      (is (= 1 (count (snap/list-hashes store)))))))

(deftest restore-reproduces-the-file-map
  (let [store (temp-store)
        h (:snapshot/hash (snap/snapshot! store workspace))
        r (snap/restore store h)]
    (testing "restore returns the ordered file map and the program"
      (is (true? (:snapshot/verified r)))
      (is (= h (:snapshot/hash r)))
      (is (= (:files workspace) (into {} (:snapshot/files r))))
      (is (= ["b.py" "a.py"] (:snapshot/order r)))
      (is (= ["b.py" "a.py"] (vec (keys (:snapshot/files r)))))
      (is (= [["b.py" (get-in workspace [:files "b.py"])]
              ["a.py" (get-in workspace [:files "a.py"])]]
             (:snapshot/program r)))
      (is (= (:defs workspace) (:snapshot/defs r)))
      (is (= "double(21)" (:snapshot/expr r)))
      (is (= 42 (:snapshot/value r)))
      (is (= 1700000000000 (:snapshot/created-at r)))))
  (testing "a second store holding the same manifest restores identically"
    (let [store (temp-store)
          h (:snapshot/hash (snap/snapshot! store workspace))]
      (is (= (:files workspace) (into {} (:snapshot/files (snap/restore store h))))))))

(deftest replay-snapshot-has-no-files
  (let [store (temp-store)
        replay-only {:defs ["def f(x): return x + 1"] :expr "f(1)" :value 2 :created-at 7}
        res (snap/snapshot! store replay-only)
        h (:snapshot/hash res)
        r (snap/restore store h)]
    (testing "a manifest with no :files is a replay snapshot, honestly labelled"
      (is (false? (:snapshot/files res)))
      (is (= 0 (:snapshot/order res)))
      (is (true? (snap/verify store h))))
    (testing "restore answers nil files (not an empty map) and keeps the defs"
      (is (nil? (:snapshot/files r)))
      (is (= ["def f(x): return x + 1"] (:snapshot/defs r)))
      (is (= "f(1)" (:snapshot/expr r)))
      (is (= 2 (:snapshot/value r))))
    (testing "the program falls back to the defs when no files were captured"
      (is (= [["def-1.py" "def f(x): return x + 1"]] (:snapshot/program r))))))

;; =============================================================================
;; tampering
;; =============================================================================

(deftest tampered-store-bytes-fail-verification
  (let [store (temp-store)
        h (:snapshot/hash (snap/snapshot! store workspace))
        seg (segment-file store h)
        original (slurp seg)]
    (testing "a rewritten segment no longer verifies, restores or replays"
      (spit seg (str original " "))
      (is (false? (snap/verify store h)))
      (is (nil? (snap/manifest store h)))
      (is (nil? (snap/restore store h)))
      (is (nil? (snap/replay store h))))
    (testing "putting the original bytes back verifies again"
      (spit seg original)
      (is (true? (snap/verify store h)))
      (is (some? (snap/restore store h))))
    (testing "someone else's valid manifest under this hash fails verification"
      (let [other (snap/snapshot! store (assoc workspace :expr "1 + 1"))]
        (is (not= h (:snapshot/hash other)))
        (spit seg (slurp (segment-file store (:snapshot/hash other))))
        (is (false? (snap/verify store h)))
        (is (nil? (snap/restore store h)))))))

(deftest missing-and-malformed-hashes-fail-closed
  (let [store (temp-store)
        absent (str "sha256:" (apply str (repeat 64 "0")))]
    (testing "an absent hash verifies false and restores nil"
      (is (false? (snap/verify store absent)))
      (is (nil? (snap/manifest store absent)))
      (is (nil? (snap/restore store absent))))
    (testing "malformed hashes answer false, never throw"
      (is (false? (snap/verify store nil)))
      (is (false? (snap/verify store :nope)))
      (is (false? (snap/verify store "sha256:short")))
      (is (false? (snap/verify store "../../etc/passwd")))
      (is (nil? (snap/restore store "not-a-hash"))))
    (testing "a non-store value answers empty, never throws"
      (is (= [] (snap/list-hashes nil)))
      (is (false? (snap/exists? nil "sha256:abc")))
      (is (nil? (snap/get-string nil "sha256:abc"))))))

;; =============================================================================
;; workspace input validation + box-shaped input
;; =============================================================================

(deftest order-must-name-real-files
  (let [store (temp-store)]
    (testing ":order naming a missing path is rejected, not silently hashed"
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"absent from :files"
                            (snap/snapshot! store (assoc workspace :order ["b.py" "ghost.py"])))))))

(deftest box-shaped-snapshot-input
  (testing "a :box/* box map is read into the same manifest as a plain map"
    (let [store (temp-store)
          box {:box/files (:files workspace)
               :box/file-order (:order workspace)
               :box/defs (:defs workspace)
               :box/last {:expr (:expr workspace) :value (:value workspace)}
               :box/ms (:created-at workspace)}
          h (:snapshot/hash (snap/snapshot! store box))]
      (is (= (snap/hash-of workspace) h))
      (is (= (:files workspace) (into {} (:snapshot/files (snap/restore store h))))))))

;; =============================================================================
;; deterministic expression replay (spec §44) vs workspace recovery
;; =============================================================================

(deftest replay-reevaluates-the-expression
  (let [store (temp-store)
        h (:snapshot/hash (snap/snapshot! store workspace))
        r (snap/replay store h)]
    (testing "replay re-runs defs + expr on a fresh VM and reproduces the value"
      (is (= h (:snapshot/hash r)))
      (is (= :ok (:snapshot/status r)))
      (is (= 42 (:snapshot/value r)))
      (is (= 2 (:snapshot/defs r)))
      (is (= "double(21)" (:snapshot/expr r)))
      (is (= [] (:snapshot/output r)))
      (is (nil? (:snapshot/error r))))
    (testing "replay hands back the value, not the file map"
      (is (nil? (:snapshot/files r))))))

(deftest replay-matches-a-direct-engine-run
  (testing "the snapshot's defs are installed before the expression runs"
    (let [store (temp-store)
          src "def double(x): return x * 2\ndouble(21)"
          vm (ad/eval-ast (ad/create-vm {}) (ad/compile-source src))
          man {:files {"main.py" src}
               :order ["main.py"]
               :defs ["def double(x): return x * 2"]
               :expr "double(21)"
               :value (ad/value vm)
               :created-at nil}
          h (:snapshot/hash (snap/snapshot! store man))
          r (snap/replay store h)]
      (is (= 42 (:snapshot/value r)))
      (is (= (ad/value vm) (:snapshot/value r))))))

(deftest replay-error-is-a-value-not-a-throw
  (testing "a snapshot whose expression does not compile replays as :error"
    (let [store (temp-store)
          bad {:defs ["def f(x): return x + 1"]
               :expr "this is not python"
               :value :stale
               :created-at 1}
          h (:snapshot/hash (snap/snapshot! store bad))
          r (snap/replay store h)]
      (is (= h (:snapshot/hash r)))
      (is (= :error (:snapshot/status r)))
      (is (nil? (:snapshot/value r)))
      (is (string? (:snapshot/error r)))
      (is (= [] (:snapshot/output r))))))
