(ns yin.box.image.manifest-test
  "Spec §8/§10: the v0.2 image manifest schema — validation is strict,
  canonical encoding is deterministic, and the identity is a sha256 ref."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.image.manifest :as m]
            [yin.box.verifier :as verifier]))

(defn- ref-of
  "A syntactically valid content ref filled with `ch`."
  [ch]
  (str "sha256:" (apply str (repeat 64 ch))))

(def ref-a (ref-of "a"))
(def ref-b (ref-of "b"))
(def ref-c (ref-of "c"))

(def runtime-manifest
  "A realistic `python3:core`-shaped runtime image manifest (spec §8)."
  {:yin.box/image-version 1
   :image/type :runtime
   :image/name "python3"
   :image/tag "core"
   :image/version "0.2.1"
   :image/extends []
   :image/modules {"prelude" ref-a}
   :image/resources [ref-b]
   :image/effects #{:stream/append}
   :image/compatibility {:uast-version 1
                         :semantic-abi "yin-python3-v1"}
   :image/program {:uast ref-c
                   :entrypoint :main}
   :image/runtime {:engine :yin.vm
                   :semantic-abi "yin-python3-v1"
                   :uast-version 1}})

(defn- image-error
  "The ex-info `validate` throws for `man`, or nil when it returned normally."
  [man]
  (try
    (m/validate man)
    nil
    (catch clojure.lang.ExceptionInfo e
      (when (= :image-manifest (:yin.box/error (ex-data e)))
        e))))


(deftest image-types-are-the-four-categories
  (is (= #{:runtime :application :module :continuation} m/image-types))
  (is (every? keyword? m/image-types)))


(deftest runtime-image-manifest-validates
  (testing "validate returns the manifest unchanged"
    (is (= runtime-manifest (m/validate runtime-manifest))))

  (testing "every category validates with its own type"
    (doseq [t [:runtime :application :module :continuation]]
      (let [man (assoc runtime-manifest :image/type t)]
        (is (= man (m/validate man))))))

  (testing "optional keys may be absent"
    (let [minimal {:yin.box/image-version 1
                   :image/type :module
                   :image/name "math"
                   :image/version "0.1.0"}]
      (is (= minimal (m/validate minimal)))))

  (testing "vec-of-refs and map name->ref are both accepted for :image/modules"
    (let [vec-man (assoc runtime-manifest :image/modules [ref-a ref-b])
          map-man (assoc runtime-manifest :image/modules {:prelude ref-a})]
      (is (= vec-man (m/validate vec-man)))
      (is (= map-man (m/validate map-man)))))

  (testing ":image/runtime may be a ref string as well as a map"
    (let [man (assoc runtime-manifest :image/runtime ref-a)]
      (is (= man (m/validate man)))))

  (testing "non-:image/* top-level keys (runtime-image vocabulary) are tolerated"
    (let [man (assoc runtime-manifest
                     :language {:name :python :major 3}
                     :compiler {:frontend :yang.python}
                     :native-extensions false)]
      (is (= man (m/validate man)))))

  (testing ":image/hash is accepted when it is a valid ref"
    (let [man (assoc runtime-manifest :image/hash ref-a)]
      (is (= man (m/validate man))))))


(deftest bad-manifests-throw-image-manifest-error
  (let [cases
        [[": not a map" :not-a-manifest]
         [": an empty map" {}]
         [": missing version" (dissoc runtime-manifest :yin.box/image-version)]
         [": wrong version" (assoc runtime-manifest :yin.box/image-version 2)]
         [": unknown :image/* key" (assoc runtime-manifest :image/bogus 1)]
         [": missing :image/type" (dissoc runtime-manifest :image/type)]
         [": bad :image/type" (assoc runtime-manifest :image/type :picture)]
         [": :image/type is a string" (assoc runtime-manifest :image/type "runtime")]
         [": :image/name not a string" (assoc runtime-manifest :image/name 42)]
         [": :image/name blank" (assoc runtime-manifest :image/name "  ")]
         [": :image/name missing" (dissoc runtime-manifest :image/name)]
         [": :image/version not a string" (assoc runtime-manifest :image/version :v1)]
         [": :image/version missing" (dissoc runtime-manifest :image/version)]
         [": :image/tag not a string" (assoc runtime-manifest :image/tag :core)]
         [": :image/tag nil" (assoc runtime-manifest :image/tag nil)]
         [": :image/extends not a vector" (assoc runtime-manifest :image/extends #{ref-a})]
         [": :image/extends entry not a ref"
          (assoc runtime-manifest :image/extends ["sha256:xyz"])]
         [": :image/resources not a vector"
          (assoc runtime-manifest :image/resources ref-a)]
         [": :image/resources entry not a ref"
          (assoc runtime-manifest :image/resources ["not-a-ref"])]
         [": :image/modules wrong type"
          (assoc runtime-manifest :image/modules "modules")]
         [": :image/modules map value not a ref"
          (assoc runtime-manifest :image/modules {"prelude" "sha256:bad"})]
         [": :image/modules map key not a name"
          (assoc runtime-manifest :image/modules {42 ref-a})]
         [": :image/modules vector entry not a ref"
          (assoc runtime-manifest :image/modules [ref-a 7])]
         [": :image/effects not a set"
          (assoc runtime-manifest :image/effects [:stream/append])]
         [": :image/effects entry not a keyword"
          (assoc runtime-manifest :image/effects #{"stream/append"})]
         [": :image/compatibility not a map"
          (assoc runtime-manifest :image/compatibility [1 "yin-semantic-v1"])]
         [": :image/compatibility/:uast-version not an integer"
          (assoc runtime-manifest :image/compatibility {:uast-version "1"})]
         [": :image/compatibility/:semantic-abi not a string"
          (assoc runtime-manifest
                 :image/compatibility {:semantic-abi :yin-semantic-v1})]
         [": :image/program not a map"
          (assoc runtime-manifest :image/program "main")]
         [": :image/runtime bad type"
          (assoc runtime-manifest :image/runtime 42)]
         [": :image/runtime bad ref string"
          (assoc runtime-manifest :image/runtime "sha256:short")]
         [": :image/hash bad ref"
          (assoc runtime-manifest :image/hash "sha256:not-a-hash")]]]
    (doseq [[label man] cases]
      (testing label
        (let [e (image-error man)]
          (is (some? e) (str "expected :image-manifest throw for " label))
          (when e
            (is (instance? clojure.lang.ExceptionInfo e))
            (is (= :image-manifest (:yin.box/error (ex-data e))))
            (is (string? (ex-message e)))))))))


(deftest canonical-is-deterministic
  (testing "it returns a String and sorts map keys"
    (is (string? (m/canonical {:b 1 :a 2})))
    (is (= "{:a 2, :b 1}" (m/canonical {:b 1 :a 2})))
    (is (= "{:a 2, :b 1}" (m/canonical {:a 2 :b 1}))))

  (testing "nested maps and sets sort recursively; vectors keep order"
    (is (= "{:m {:y [3 1 2], :z #{:a :b}}}"
           (m/canonical {:m {:z (conj #{} :b :a) :y [3 1 2]}})))
    (is (= "{:m {:y [3 1 2], :z #{:a :b}}}"
           (m/canonical {:m {:y [3 1 2] :z (into (sorted-set) [:a :b])}})))
    (is (not= (m/canonical {:v [1 2 3]}) (m/canonical {:v [3 2 1]})))
    (is (= "[1 2 3]" (m/canonical [1 2 3])))
    (is (= "nil" (m/canonical nil))))

  (testing "mixed-type keys/elements still have a total, repeatable order"
    (let [v {:b 1 "a" 2 3 :c}]
      (is (= (m/canonical v) (m/canonical v)))
      (is (= (m/canonical {:b 1 "a" 2 3 :c})
             (m/canonical (into (array-map) (reverse (seq {:b 1 "a" 2 3 :c}))))))))

  (testing "equal manifests built with different insertion orders are equal"
    (let [shuffled (apply array-map
                          (apply concat (reverse (seq runtime-manifest))))]
      (is (= runtime-manifest shuffled))
      (is (= (m/canonical runtime-manifest) (m/canonical shuffled)))))

  (testing "sets built differently encode identically"
    (is (= (m/canonical {:fx (conj #{} :stream/read :stream/append)})
           (m/canonical {:fx #{:stream/append :stream/read}}))))

  (testing "canonical output is EDN-readable back into an equal value"
    (is (= (m/canonical runtime-manifest)
           (m/canonical (read-string (m/canonical runtime-manifest)))))
    (is (= (m/canonical {:a [1 2] :b #{:x}})
           (m/canonical (read-string (m/canonical {:a [1 2] :b #{:x}})))))
    (is (= {:a [1 2] :b #{:x}} (read-string (m/canonical {:a [1 2] :b #{:x}}))))))


(deftest content-hash-is-a-sha256-ref
  (let [h (m/content-hash runtime-manifest)]
    (testing "shape: sha256: followed by 64 lowercase hex digits"
      (is (string? h))
      (is (re-matches #"sha256:[0-9a-f]{64}" h))
      (is (verifier/valid-ref? h)))

    (testing "it is the verifier hash of the canonical UTF-8 encoding"
      (is (= (verifier/content-hash (m/canonical runtime-manifest)) h)))

    (testing "ref is an alias of content-hash"
      (is (= h (m/ref runtime-manifest)))
      (is (= (m/content-hash {:a 1}) (m/ref {:a 1}))))

    (testing "validated manifests hash to the same ref"
      (is (= h (m/content-hash (m/validate runtime-manifest)))))

    (testing "equal manifests hash identically regardless of insertion order"
      (let [shuffled (apply array-map
                            (apply concat (reverse (seq runtime-manifest))))]
        (is (= h (m/content-hash shuffled)))
        (is (= h (m/ref shuffled)))))

    (testing "set construction order does not change the hash"
      (is (= (m/content-hash (assoc runtime-manifest
                                    :image/effects (conj #{} :stream/append :stream/read)))
             (m/content-hash (assoc runtime-manifest
                                    :image/effects #{:stream/read :stream/append})))))

    (testing "different content hashes differently"
      (is (not= h (m/content-hash (assoc runtime-manifest :image/version "0.2.2"))))
      (is (not= h (m/content-hash (assoc runtime-manifest :image/tag "standard"))))
      (is (not= h (m/content-hash (assoc runtime-manifest
                                         :image/extends [ref-a ref-b]))))
      (is (not= (m/content-hash (assoc runtime-manifest :image/extends [ref-a ref-b]))
                (m/content-hash (assoc runtime-manifest :image/extends [ref-b ref-a])))))))
