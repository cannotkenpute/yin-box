(ns yin.box.runtime.profile-test
  "Acceptance tests for the semantic runtime profile table and compatibility
  check (contract agent 5, spec §18/§20)."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.runtime.profile :as p]))

(deftest profiles-table
  (testing "all seven contract profiles are present"
    (is (= #{:yin/core :python/core :clojure/core :php/core
             :python/standard :python/graphics :agent/core}
           (set (keys p/profiles)))))
  (testing "each profile is exactly the contract shape"
    (doseq [[k m] p/profiles]
      (is (= #{:frontend :profile :semantic-abi} (set (keys m))) (str k))
      (is (contains? #{:yin :yang.python :yang.clojure :yang.php} (:frontend m)) (str k))
      (is (contains? #{:core :standard :graphics} (:profile m)) (str k))
      (is (string? (:semantic-abi m)) (str k))))
  (testing "the spec §18 frontend assignments"
    (is (= {:frontend :yin :profile :core :semantic-abi "yin-semantic-v1"}
           (p/profile-for :yin/core)))
    (is (= {:frontend :yang.python :profile :core :semantic-abi "yin-python3-v1"}
           (p/profile-for :python/core)))
    (is (= {:frontend :yang.clojure :profile :core :semantic-abi "yin-semantic-v1"}
           (p/profile-for :clojure/core)))
    (is (= {:frontend :yang.php :profile :core :semantic-abi "yin-semantic-v1"}
           (p/profile-for :php/core)))
    (is (= {:frontend :yang.python :profile :standard :semantic-abi "yin-python3-v1"}
           (p/profile-for :python/standard)))
    (is (= {:frontend :yang.python :profile :graphics :semantic-abi "yin-python3-v1"}
           (p/profile-for :python/graphics)))
    (is (= :yin (:frontend (p/profile-for :agent/core))))))

(deftest profile-for-lookup
  (testing "unknown profile names are nil"
    (is (nil? (p/profile-for :python/compute)))
    (is (nil? (p/profile-for :no/such)))
    (is (nil? (p/profile-for nil)))
    (is (nil? (p/profile-for "python/core")))))

(deftest compatible-matching-manifest
  (let [manifest {:semantic-abi "yin-python3-v1" :uast-version 1}]
    (testing ":python/core is compatible with a matching manifest"
      (is (true? (p/compatible? :python/core manifest))))
    (testing "the other python profiles share the same ABI and match too"
      (is (true? (p/compatible? :python/standard manifest)))
      (is (true? (p/compatible? :python/graphics manifest))))
    (testing "a yin-semantic-v1 manifest matches the universal frontends, not python"
      (let [m {:semantic-abi "yin-semantic-v1" :uast-version 1}]
        (is (false? (p/compatible? :python/core m)))
        (is (true? (p/compatible? :yin/core m)))
        (is (true? (p/compatible? :clojure/core m)))
        (is (true? (p/compatible? :php/core m)))
        (is (true? (p/compatible? :agent/core m)))))))

(deftest compatible-rejects-mismatch
  (testing "a mismatched semantic ABI is not compatible"
    (is (false? (p/compatible? :python/core
                               {:semantic-abi "yin-semantic-v1" :uast-version 1})))
    (is (false? (p/compatible? :python/core
                               {:semantic-abi "yin-python3-v2" :uast-version 1})))
    (is (false? (p/compatible? :yin/core
                               {:semantic-abi "yin-python3-v1" :uast-version 1}))))
  (testing "a mismatched UAST version is not compatible"
    (is (false? (p/compatible? :python/core
                               {:semantic-abi "yin-python3-v1" :uast-version 2}))))
  (testing "missing fields, unknown profiles and non-maps are not compatible"
    (is (false? (p/compatible? :python/core {:semantic-abi "yin-python3-v1"})))
    (is (false? (p/compatible? :python/core {:uast-version 1})))
    (is (false? (p/compatible? :python/core {})))
    (is (false? (p/compatible? :python/core nil)))
    (is (false? (p/compatible? :no/such {:semantic-abi "yin-python3-v1" :uast-version 1})))))

(deftest compatible-reads-nested-manifest-shapes
  (testing "runtime image manifest shape (§19): fields under :runtime"
    (is (true? (p/compatible? :python/core
                              {:image/type :runtime
                               :runtime {:engine :yin.vm
                                         :semantic-abi "yin-python3-v1"
                                         :uast-version 1}}))))
  (testing "image manifest compatibility shape: fields under :image/compatibility"
    (is (true? (p/compatible? :clojure/core
                              {:image/compatibility {:semantic-abi "yin-semantic-v1"
                                                     :uast-version 1}}))))
  (testing "nested mismatch still rejects"
    (is (false? (p/compatible? :python/core
                               {:runtime {:semantic-abi "yin-semantic-v1"
                                          :uast-version 1}})))))
