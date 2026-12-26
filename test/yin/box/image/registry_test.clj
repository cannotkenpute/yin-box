(ns yin.box.image.registry-test
  "Spec §10/§11/§14: alias registry + signed registration + d5 fact projection."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [yin.box.image.registry :as reg]))

(def ref-a (str "sha256:" (apply str (repeat 64 "a"))))
(def ref-b (str "sha256:" (apply str (repeat 64 "b"))))

(defn- manifest
  ([] (manifest {}))
  ([over]
   (merge {:image/type :runtime
           :image/name "python"
           :image/tag "core"
           :image/version "0.2.1"
           :image/hash ref-a
           :image/publisher "publisher-key"
           :image/compatibility {:uast-version 1 :semantic-abi "yin-semantic-v1"}
           :image/modules {"math" ref-b}
           :image/extends []}
          over)))

(deftest register-then-resolve-alias
  (testing "register points the manifest alias at its immutable ref"
    (let [r (reg/register reg/empty-registry "pub-1" (manifest))]
      (is (= ref-a (reg/resolve-alias r "python:core")))
      (is (= ref-a (get-in r [:aliases "python:core"])))
      (is (= [{:ref ref-a :publisher "pub-1" :at 1}]
             (:registrations r)))))

  (testing "register accepts a nil initial registry"
    (let [r (reg/register nil "pub-1" (manifest))]
      (is (= ref-a (reg/resolve-alias r "python:core")))))

  (testing "name with colon and no tag passes through as the alias"
    (let [m (manifest {:image/name "python:core" :image/tag nil})
          r (reg/register reg/empty-registry "pub-1" m)]
      (is (= "python:core" (reg/alias-of m)))
      (is (= ref-a (reg/resolve-alias r "python:core")))))

  (testing "re-registering an alias updates latest ref and keeps history"
    (let [r1 (reg/register reg/empty-registry "pub-1" (manifest))
          r2 (reg/register r1 "pub-2" (manifest {:image/hash ref-b}))
          r3 (reg/register r2 "pub-3" (manifest {:image/hash ref-a}))]
      (is (= ref-a (reg/resolve-alias r1 "python:core")))
      (is (= ref-b (reg/resolve-alias r2 "python:core")))
      (is (= ref-a (reg/resolve-alias r3 "python:core")))
      (is (= [{:ref ref-a :publisher "pub-1" :at 1}
              {:ref ref-b :publisher "pub-2" :at 2}
              {:ref ref-a :publisher "pub-3" :at 3}]
             (:registrations r3)))
      (is (= 3 (count (:registrations r3))))))

  (testing "distinct aliases coexist"
    (let [r (-> reg/empty-registry
                (reg/register "pub-1" (manifest))
                (reg/register "pub-2" (manifest {:image/name "python"
                                                 :image/tag "stable"
                                                 :image/hash ref-b})))]
      (is (= ref-a (reg/resolve-alias r "python:core")))
      (is (= ref-b (reg/resolve-alias r "python:stable")))
      (is (= 2 (count (:registrations r))))))

  (testing "original registry is not mutated"
    (let [r1 (reg/register reg/empty-registry "pub-1" (manifest))]
      (reg/register r1 "pub-2" (manifest {:image/hash ref-b}))
      (is (= ref-a (reg/resolve-alias r1 "python:core")))
      (is (= 1 (count (:registrations r1)))))))

(deftest resolve-unknown-alias-throws
  (testing "unknown alias throws ex-info with :unknown-alias"
    (let [r (reg/register reg/empty-registry "pub-1" (manifest))
          e (try (reg/resolve-alias r "python:nope")
                 (catch clojure.lang.ExceptionInfo ex ex))]
      (is (instance? clojure.lang.ExceptionInfo e))
      (is (= :unknown-alias (:yin.box/error (ex-data e))))
      (is (= "python:nope" (:alias (ex-data e))))))

  (testing "empty registry throws for any alias"
    (is (thrown? clojure.lang.ExceptionInfo
                 (reg/resolve-alias reg/empty-registry "python:core"))))

  (testing "nil alias throws"
    (is (thrown? clojure.lang.ExceptionInfo
                 (reg/resolve-alias (reg/register nil "p" (manifest)) nil)))))

(deftest registration-facts-shape
  (let [m (manifest)
        facts (reg/registration-facts m)]
    (testing "returns a vector of d5 5-tuples"
      (is (vector? facts))
      (is (seq facts))
      (is (every? #(and (vector? %) (= 5 (count %))) facts))
      (is (every? #(keyword? (nth % 0)) facts))
      (is (every? #(keyword? (nth % 1)) facts))
      (is (every? #(instance? Long (nth % 3)) facts))
      (is (every? #(instance? Long (nth % 4)) facts))
      (is (every? #(zero? (nth % 4)) facts)))

    (testing "section 11 image facts are present"
      (is (some #{[:image :image/type :runtime 1 0]} facts))
      (is (some #{[:image :image/name "python" 1 0]} facts))
      (is (some #{[:image :image/tag "core" 1 0]} facts))
      (is (some #{[:image :image/hash ref-a 1 0]} facts))
      (is (some #{[:image :image/publisher "publisher-key" 1 0]} facts))
      (is (some #{[:image :image/semantic-abi "yin-semantic-v1" 1 0]} facts)))

    (testing "module link and module facts"
      (is (some #{[:image :image/module :module/math 1 0]} facts))
      (is (some #{[:module/math :module/name "math" 1 0]} facts))
      (is (some #{[:module/math :module/hash ref-b 1 0]} facts)))

    (testing "nil-valued facts are omitted (publisher absent)"
      (let [facts2 (reg/registration-facts
                    (manifest {:image/publisher nil :image/tag nil :image/modules nil}))]
        (is (not-any? #(= :image/publisher (nth % 1)) facts2))
        (is (not-any? #(= :image/tag (nth % 1)) facts2))
        (is (not-any? #(= :image/module (nth % 1)) facts2))
        (is (some #{[:image :image/hash ref-a 1 0]} facts2))))

    (testing "modules as a vector of refs also project deterministically"
      (let [facts3 (reg/registration-facts
                    (manifest {:image/modules [ref-a ref-b]}))]
        (is (= [[:image :image/module :module/module-0 1 0]
                [:module/module-0 :module/name "module-0" 1 0]
                [:module/module-0 :module/hash ref-a 1 0]
                [:image :image/module :module/module-1 1 0]
                [:module/module-1 :module/name "module-1" 1 0]
                [:module/module-1 :module/hash ref-b 1 0]]
               (filterv #(#{:image/module :module/name :module/hash} (nth % 1))
                        facts3)))))

    (testing "deterministic across calls"
      (is (= facts (reg/registration-facts m)))))

  (testing "semantic-abi falls back to a direct :image/semantic-abi key"
    (let [facts (reg/registration-facts
                 (manifest {:image/compatibility {}
                            :image/semantic-abi "yin-python3-v1"}))]
      (is (some #{[:image :image/semantic-abi "yin-python3-v1" 1 0]} facts)))))

(deftest bad-input-throws
  (testing "manifest without :image/hash cannot be registered"
    (is (thrown? clojure.lang.ExceptionInfo
                 (reg/register nil "pub" (manifest {:image/hash nil}))))
    (is (thrown? clojure.lang.ExceptionInfo
                 (reg/registration-facts (manifest {:image/hash nil})))))

  (testing "manifest without :image/name cannot be registered"
    (is (thrown? clojure.lang.ExceptionInfo
                 (reg/register nil "pub" (manifest {:image/name nil})))))

  (testing "missing publisher throws"
    (is (thrown? clojure.lang.ExceptionInfo
                 (reg/register nil nil (manifest)))))

  (testing "non-map manifest throws"
    (is (thrown? clojure.lang.ExceptionInfo
                 (reg/registration-facts "not a manifest")))))
