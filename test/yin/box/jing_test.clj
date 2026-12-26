(ns yin.box.jing-test
  "Acceptance for yin.box.jing: a DaoJing mirror — content-addressed, immutable,
  deduping blob store with sha256 hex refs. Every assertion here was verified by
  running this namespace against the real filesystem (no mocks)."
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [yin.box.jing :as jing])
  (:import (java.nio.charset StandardCharsets)
           (java.nio.file Files Path Paths)
           (java.nio.file.attribute FileAttribute)
           (java.util Arrays)))

(def ^:dynamic *dir* nil)
(def ^:dynamic *store* nil)

(defn- delete-tree
  "Recursively delete a path, tolerating absence."
  [^Path p]
  (when (Files/exists p (make-array java.nio.file.LinkOption 0))
    (if (Files/isDirectory p (make-array java.nio.file.LinkOption 0))
      (do
        (with-open [s (Files/list p)]
          (doseq [^Path c (.toList s)]
            (delete-tree c)))
        (Files/delete p))
      (Files/delete p))))

(use-fixtures :each
  (fn [f]
    (let [dir (Files/createTempDirectory "yin-box-jing-test-" (make-array FileAttribute 0))]
      (try
        (binding [*dir* (str dir)
                  *store* (jing/create (str dir))]
          (f))
        (finally
          (delete-tree dir))))))

(defn- seg-path
  "Path of the segment file for a ref inside the store under test."
  [store ref]
  (Paths/get (:dir store) (into-array String ["segments" (subs ref 7)])))

;; =============================================================================
;; Store lifecycle
;; =============================================================================

(deftest create-makes-dirs
  (let [nested (str *dir* "/a/b/c")
        store (jing/create nested)
        seg (Paths/get (:dir store) (into-array String ["segments"]))]
    (is (= (str (.normalize (.toAbsolutePath (Paths/get nested (make-array String 0)))))
           (:dir store)))
    (is (Files/isDirectory seg (make-array java.nio.file.LinkOption 0)))
    (is (= #{:dir} (set (keys store))))
    (testing "opening an existing store is idempotent"
      (is (= store (jing/create nested))))))

;; =============================================================================
;; Writing / reading
;; =============================================================================

(deftest put-string-roundtrip
  (let [{:keys [hash size]} (jing/put! *store* "hello, 世界\n")]
    (testing "hash format and shape"
      (is (re-matches #"sha256:[0-9a-f]{64}" hash))
      (is (= 14 size))
      (is (= (alength (.getBytes "hello, 世界\n" StandardCharsets/UTF_8)) size)))
    (testing "stored at <dir>/segments/<hex>"
      (is (Files/isRegularFile (seg-path *store* hash)
                               (make-array java.nio.file.LinkOption 0))))
    (testing "roundtrip"
      (is (jing/exists? *store* hash))
      (is (= "hello, 世界\n" (jing/get-string *store* hash)))
      (is (Arrays/equals (.getBytes "hello, 世界\n" StandardCharsets/UTF_8)
                         (jing/get-bytes *store* hash))))))

(deftest known-sha256-vector
  (testing "content addressing is real SHA-256, lowercase hex"
    (is (= "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
           (:hash (jing/put! *store* "abc"))))
    (is (= 3 (:size (jing/put! *store* "abc"))))
    (is (= "sha256:e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
           (jing/content-hash (byte-array 0))))))

(deftest content-hash-is-pure-and-deterministic
  (is (= (jing/content-hash "deterministic") (jing/content-hash "deterministic")))
  (is (not= (jing/content-hash "a") (jing/content-hash "b")))
  (is (re-matches #"sha256:[0-9a-f]{64}" (jing/content-hash "deterministic")))
  (testing "content-hash stores nothing"
    (is (= [] (jing/list-hashes *store*))))
  (testing "String and byte[] of the same UTF-8 bytes hash alike"
    (is (= (jing/content-hash "same")
           (jing/content-hash (.getBytes "same" StandardCharsets/UTF_8)))))
  (testing "a String value is content, not a ref, unless it is literally a ref"
    (is (= (jing/content-hash "print(1)")
           (get (:entries (jing/dir-manifest *store* {"main.py" "print(1)"})) "main.py")))
    (is (= (let [h (:hash (jing/put! *store* "abc"))]
             {"a" h})
           (:entries (jing/dir-manifest *store* {"a" "abc"})))))
  (testing "rejects types that are not bytes or string"
    (is (thrown? IllegalArgumentException (jing/content-hash 42)))
    (is (thrown? IllegalArgumentException (jing/put! *store* 42)))))

(deftest put-bytes-and-empty
  (let [all (byte-array (map unchecked-byte (range 256)))
        {:keys [hash size]} (jing/put! *store* all)]
    (is (= 256 size))
    (is (re-matches #"sha256:[0-9a-f]{64}" hash))
    (is (Arrays/equals all (jing/get-bytes *store* hash))))
  (let [{:keys [hash size]} (jing/put! *store* (byte-array 0))]
    (is (= 0 size))
    (is (= 0 (alength (jing/get-bytes *store* hash))))
    (is (= "" (jing/get-string *store* hash)))))

(deftest string-and-bytes-give-same-hash
  (is (= (:hash (jing/put! *store* "same"))
         (:hash (jing/put! *store* (.getBytes "same" StandardCharsets/UTF_8))))))

(deftest put-is-idempotent-written-once
  (let [a (jing/put! *store* "idempotent payload")
        seg (seg-path *store* (:hash a))
        ino-before (Files/getAttribute seg "unix:ino" (make-array java.nio.file.LinkOption 0))
        mtime-before (Files/getLastModifiedTime seg (make-array java.nio.file.LinkOption 0))]
    (Thread/sleep 20)
    (let [b (jing/put! *store* "idempotent payload")
          c (jing/put! *store* (byte-array (.getBytes "idempotent payload" StandardCharsets/UTF_8)))]
      (is (= a b c))
      (is (= 1 (count (jing/list-hashes *store*))))
      (is (= ino-before (Files/getAttribute seg "unix:ino" (make-array java.nio.file.LinkOption 0))))
      (is (= mtime-before (Files/getLastModifiedTime seg (make-array java.nio.file.LinkOption 0))))
      (is (= "idempotent payload" (jing/get-string *store* (:hash a)))))))

(deftest dedupe-across-distinct-inputs
  (let [h1 (:hash (jing/put! *store* "dup"))
        h2 (:hash (jing/put! *store* "dup"))
        h3 (:hash (jing/put! *store* "other"))]
    (is (= h1 h2))
    (is (not= h1 h3))
    (is (= 2 (count (jing/list-hashes *store*))))
    (is (= (sort [h1 h3]) (jing/list-hashes *store*)) "list-hashes is sorted")))

;; =============================================================================
;; Missing / invalid refs
;; =============================================================================

(deftest missing-lookups
  (let [missing "sha256:0000000000000000000000000000000000000000000000000000000000000000"]
    (is (false? (jing/exists? *store* missing)))
    (is (nil? (jing/get-bytes *store* missing)))
    (is (nil? (jing/get-string *store* missing)))
    (is (false? (jing/exists? *store* "a-string-that-is-not-a-ref")))
    (is (nil? (jing/get-bytes *store* "not-a-hash")))
    (is (nil? (jing/get-string *store* "sha256:short")))
    (is (false? (jing/exists? *store* "not-a-hash")))
    (is (false? (jing/exists? *store* nil)))
    (is (false? (jing/exists? *store* "../segments")) "no path escape through a ref")
    (is (false? (jing/verify *store* missing)))
    (is (false? (jing/verify *store* "not-a-hash")))))

(deftest prefix-tolerance-on-reads
  (let [h (:hash (jing/put! *store* "tolerant"))
        hex (subs h 7)]
    (is (= "tolerant" (jing/get-string *store* hex)))
    (is (true? (jing/exists? *store* hex)))
    (is (Arrays/equals (.getBytes "tolerant" StandardCharsets/UTF_8)
                       (jing/get-bytes *store* hex)))
    (is (true? (jing/verify *store* hex)))
    (is (true? (jing/verify *store* h)))))

(deftest corrupted-segment-is-detected
  (let [h (:hash (jing/put! *store* "original bytes"))
        seg (seg-path *store* h)]
    (is (jing/verify *store* h))
    (testing "tampering with the stored bytes makes verify false but parsing still reads"
      (Files/write seg (.getBytes "tampered bytes" StandardCharsets/UTF_8)
                   (make-array java.nio.file.OpenOption 0))
      (is (= "tampered bytes" (jing/get-string *store* h)))
      (is (false? (jing/verify *store* h)))
      (is (true? (jing/exists? *store* h))))))

;; =============================================================================
;; Manifests
;; =============================================================================

(deftest empty-store-shape
  (is (= [] (jing/list-hashes *store*)))
  (is (= {:version 1 :segments {}} (jing/manifest *store*))))

(deftest store-manifest-shape
  (let [m1 (jing/put! *store* "alpha")
        m2 (jing/put! *store* "beta beta beta")
        m3 (jing/put! *store* "alpha")
        man (jing/manifest *store*)]
    (is (= 1 (:version man)))
    (is (= #{(:hash m1) (:hash m2)} (set (keys (:segments man)))))
    (is (= 2 (count (:segments man))))
    (is (= {:size 5} (get (:segments man) (:hash m1))))
    (is (= {:size 14} (get (:segments man) (:hash m2))))
    (is (= (:hash m1) (:hash m3)))
    (is (= (sorted-map (:hash m1) {:size 5} (:hash m2) {:size 14})
           (:segments man)))
    (is (= (jing/list-hashes *store*) (vec (keys (:segments man)))))))

(deftest dir-manifest-hashes-a-named-blob-set
  (let [m (jing/dir-manifest *store* {"main.py" "print(1)"
                                      "lib.py" "def f(x): return x + 1"})]
    (is (re-matches #"sha256:[0-9a-f]{64}" (:manifest-hash m)))
    (is (= #{"main.py" "lib.py"} (set (keys (:entries m)))))
    (is (= (jing/content-hash "print(1)") (get (:entries m) "main.py")))
    (is (= (jing/content-hash "def f(x): return x + 1") (get (:entries m) "lib.py")))
    (testing "bytes are stored, refs round-trip"
      (is (every? #(jing/exists? *store* %) (vals (:entries m))))
      (is (= "print(1)" (jing/get-string *store* (get (:entries m) "main.py")))))
    (testing "name order is canonical: same set in different map order hashes alike"
      (is (= m (jing/dir-manifest *store* {"lib.py" "def f(x): return x + 1"
                                           "main.py" "print(1)"}))))
    (testing "a renamed entry changes the manifest hash"
      (is (not= (:manifest-hash m)
                (:manifest-hash (jing/dir-manifest *store* {"main.py" "print(1)"
                                                            "other.py" "def f(x): return x + 1"})))))
    (testing "a changed blob changes the manifest hash"
      (is (not= (:manifest-hash m)
                (:manifest-hash (jing/dir-manifest *store* {"main.py" "print(2)"
                                                            "lib.py" "def f(x): return x + 1"})))))
    (testing "an existing ref may be named without rewriting it"
      (let [h (:hash (jing/put! *store* "reuse me"))]
        (is (= (jing/dir-manifest *store* {"a" "reuse me"})
               (jing/dir-manifest *store* {"a" h})))))))

(deftest dir-manifest-empty-and-bad-input
  (let [m (jing/dir-manifest *store* {})]
    (is (re-matches #"sha256:[0-9a-f]{64}" (:manifest-hash m)))
    (is (= {} (:entries m))))
  (is (thrown? IllegalArgumentException (jing/dir-manifest *store* "not-a-map")))
  (is (thrown? IllegalArgumentException (jing/dir-manifest *store* {42 "x"})))
  (is (thrown? IllegalArgumentException (jing/dir-manifest *store* {"a" 42}))))
