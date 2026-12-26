(ns yin.box.verifier-test
  "Tests for yin.box.verifier — content verification before execution
  (spec §15, §24, §44). Every assertion is exercised by the read-only runner:
    ~/.local/bin/clojure -M:test -n yin.box.verifier-test"
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [yin.box.verifier :as v]))


;; ===... fixtures

(def source-text
  "1 + 2")

(def dep-text
  "def helper(x): x * 2")

(def image-text
  "semantic-image-v1")

(def src-hash (v/content-hash source-text))
(def dep-hash (v/content-hash dep-text))
(def img-hash (v/content-hash image-text))


(defn base-manifest
  "A structurally valid manifest naming a source, one dep and a semantic image."
  []
  {:yin.box/version 1
   :box/name "probe"
   :runtime {:engine :yin.vm
             :abi "yin-semantic-v1"
             :frontend :yang.python}
   :program {:source {:content src-hash}
             :source-hash src-hash
             :deps {"main" dep-hash}
             :entrypoint "main"
             :image {"semantic" img-hash}}
   :resources {:memory-bytes 67108864}
   :authority {:requested #{:stream/read}}})


(defn good-lookup
  "Map of hash -> content for the base manifest's three content refs."
  []
  {src-hash source-text
   dep-hash dep-text
   img-hash image-text})


;; ===... hashing

(deftest content-hash-is-sha256-hex
  (testing "content-hash returns sha256:<64 lowercase hex> and is deterministic"
    (is (re-matches #"sha256:[0-9a-f]{64}" src-hash))
    (is (= src-hash (v/content-hash source-text)))
    (is (= src-hash (v/content-hash (.getBytes ^String source-text "UTF-8"))))
    (is (not= src-hash (v/content-hash "1 + 3"))))
  (testing "known SHA-256 vector: sha256(\"abc\")"
    (is (= "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
           (v/content-hash "abc"))))
  (testing "non-content values hash to nil (never a valid ref)"
    (is (nil? (v/content-hash nil)))
    (is (nil? (v/content-hash 42)))
    (is (nil? (v/content-hash :keyword)))))


(deftest ref-syntax
  (testing "valid-ref? accepts sha256:<hex> and bare hex only"
    (is (v/valid-ref? src-hash))
    (is (v/valid-ref? (subs src-hash 7)))
    (is (not (v/valid-ref? "md5:deadbeef")))
    (is (not (v/valid-ref? (str/upper-case src-hash))))
    (is (not (v/valid-ref? "not-a-hash")))
    (is (not (v/valid-ref? nil))))
  (testing "normalize-ref canonicalises the prefix"
    (is (= src-hash (v/normalize-ref (subs src-hash 7))))
    (is (nil? (v/normalize-ref "bogus")))))


;; ===... the happy path

(deftest valid-manifest-verifies
  (testing "a manifest whose content matches its hashes verifies :ok"
    (let [r (v/verify (base-manifest) (good-lookup))]
      (is (true? (:ok r)))
      (is (nil? (:error r)))
      (is (= 3 (count (:verified r))))
      (is (= {"main" dep-hash
              "semantic" img-hash
              :source src-hash}
             (:content-hashes r)))))

  (testing "verified? is true for the matching manifest"
    (is (true? (v/verified? (base-manifest) (good-lookup)))))

  (testing "a lookup fn (not just a map) resolves the same content"
    (let [lookup (fn [hash] (get (good-lookup) hash))]
      (is (true? (:ok (v/verify (base-manifest) lookup))))))

  (testing "bare-hex keys in the lookup map work too"
    (let [m (into {} (map (fn [[h c]] [(subs h 7) c])) (good-lookup))]
      (is (true? (:ok (v/verify (base-manifest) m))))))

  (testing "inline-string source needs no lookup and verifies"
    (let [m (-> (base-manifest)
                (assoc-in [:program :source] "1 + 2")
                (update :program dissoc :source-hash))]
      (is (true? (:ok (v/verify m (good-lookup)))))))

  (testing "verify-map is a thin alias of verify"
    (is (= (v/verify (base-manifest) (good-lookup))
           (v/verify-map (base-manifest) (good-lookup))))))


;; ===... missing content

(deftest missing-content-is-rejected
  (testing "a dependency missing from the content store is :missing"
    (let [r (v/verify (base-manifest) (dissoc (good-lookup) dep-hash))]
      (is (false? (:ok r)))
      (is (= :missing (:error r)))
      (is (= :entry (get-in r [:detail :kind])))
      (is (= dep-hash (get-in r [:detail :ref])))))
  (testing "a source missing from the content store is :missing"
    (let [r (v/verify (base-manifest) (dissoc (good-lookup) src-hash))]
      (is (= :missing (:error r)))
      (is (= :source (get-in r [:detail :kind])))))
  (testing "a semantic image missing from the content store is :missing"
    (let [r (v/verify (base-manifest) (dissoc (good-lookup) img-hash))]
      (is (= :missing (:error r)))
      (is (= :image (get-in r [:detail :kind])))))
  (testing "an empty lookup rejects everything with :missing"
    (let [r (v/verify (base-manifest) {})]
      (is (= :missing (:error r))))))


;; ===... tamper (modified content is rejected — spec §44)

(deftest tampered-content-is-rejected
  (testing "modified source is rejected as :tampered"
    (let [lookup (assoc (good-lookup) src-hash "1 + 999")
          r (v/verify (base-manifest) lookup)]
      (is (false? (:ok r)))
      (is (= :tampered (:error r)))
      (is (= :source (get-in r [:detail :kind])))
      (is (= src-hash (get-in r [:detail :ref])))))
  (testing "modified dependency is rejected as :tampered"
    (let [lookup (assoc (good-lookup) dep-hash "def helper(x): x * 3")
          r (v/verify (base-manifest) lookup)]
      (is (= :tampered (:error r)))
      (is (= :entry (get-in r [:detail :kind])))))
  (testing "modified semantic image is rejected as :tampered"
    (let [lookup (assoc (good-lookup) img-hash "semantic-image-v2")
          r (v/verify (base-manifest) lookup)]
      (is (= :tampered (:error r)))
      (is (= :image (get-in r [:detail :kind])))))
  (testing "a manifest that rewrites a content ref to a different hash rejects the old content"
    (let [m (assoc-in (base-manifest)
                      [:program :deps "main"]
                      (v/content-hash "def helper(x): x * 3"))]
      ;; lookup still holds the ORIGINAL dep content under the old hash,
      ;; and nothing under the new hash -> :missing (cannot resolve), never :ok
      (is (false? (:ok (v/verify m (good-lookup)))))))
  (testing "tampered content never verifies even as a single check"
    (is (false? (v/verify-content src-hash "1 + 999")))
    (is (true? (v/verify-content src-hash source-text)))))


;; ===... structural integrity

(deftest structural-defects-are-rejected
  (testing "a non-map manifest is invalid"
    (let [r (v/verify "not a manifest" (good-lookup))]
      (is (= :invalid-manifest (:error r)))
      (is (seq (:reasons r)))))

  (testing "a program with no content root is invalid"
    (let [m (-> (base-manifest)
                (update :program dissoc :source :source-hash :deps :entrypoint))]
      (is (= :invalid-manifest (:error (v/verify m (good-lookup)))))))

  (testing "an unknown :program key is invalid"
    (let [m (assoc-in (base-manifest) [:program :bogus] true)]
      (is (= :invalid-manifest (:error (v/verify m (good-lookup)))))))

  (testing "an entrypoint not present in :deps is invalid"
    (let [m (assoc-in (base-manifest) [:program :entrypoint] "nope")]
      (is (= :invalid-manifest (:error (v/verify m (good-lookup)))))))

  (testing ":source-hash that does not name the :source ref is invalid"
    (let [m (assoc-in (base-manifest) [:program :source-hash] dep-hash)]
      (is (= :invalid-manifest (:error (v/verify m (good-lookup)))))))

  (testing "a malformed dep hash literal is rejected (never :ok)"
    (let [m (assoc-in (base-manifest) [:program :deps "main"] "sha256:not-hex")
          r (v/verify m (good-lookup))]
      (is (false? (:ok r)))
      (is (= :malformed (:error r)))))
  (testing "a malformed :source-hash literal is a structural defect"
    (let [m (assoc-in (base-manifest) [:program :source-hash] "sha256:not-hex")]
      (is (= :invalid-manifest (:error (v/verify m (good-lookup)))))))

  (testing "validate returns nil for a sound manifest and reasons for a broken one"
    (is (nil? (v/validate (base-manifest))))
    (is (vector? (v/validate {:program 42})))))


;; ===... top-level :dependencies map

(deftest top-level-dependencies-are-verified
  (testing "a dependency under the manifest-level :dependencies map is verified"
    (let [extra "extra-dep-content"
          extra-hash (v/content-hash extra)
          m (assoc (base-manifest) :dependencies {"extra" extra-hash})]
      (is (true? (:ok (v/verify m (assoc (good-lookup) extra-hash extra)))))
      (is (= :missing (:error (v/verify m (good-lookup)))))
      (is (= :tampered (:error (v/verify m (assoc (good-lookup) extra-hash "forged"))))))))


;; ===... verifier is pure

(deftest verification-is-pure-and-total
  (testing "verify does not mutate the manifest or the lookup"
    (let [m (base-manifest)
          l (good-lookup)
          m-copy m
          l-copy l]
      (v/verify m l)
      (is (= m m-copy))
      (is (= l l-copy))))
  (testing "verify never throws on hostile input"
    (is (false? (:ok (v/verify nil nil))))
    (is (false? (:ok (v/verify (base-manifest) 12345))))
    (is (false? (:ok (v/verify (base-manifest) (fn [_] (throw (RuntimeException. "boom")))))))))
