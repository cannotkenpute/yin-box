(ns yin.box.runtime.python3.image-test
  "Tests for yin.box.runtime.python3.image — the python3:core image manifest
  and profile declarations (SPEC-python3 §5/§6, v0.2 contract agent 8).

    cd ~/Documents/projects/yin-box && ~/.local/bin/clojure -M:test -n yin.box.runtime.python3.image-test"
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.runtime.python3.image :as img]))

(def expected-profile-keys
  #{:python3/core :python3/standard :python3/graphics
    :python3/compute :python3/agent :python3/education})

(deftest image-version-test
  (is (string? img/image-version))
  (is (= "0.2.1" img/image-version)))

(deftest profiles-test
  (testing "all six declared python3 profiles are present"
    (is (= expected-profile-keys (set (keys img/profiles)))))
  (testing "each profile has :extends, :language and :compatibility :subset"
    (doseq [[k p] img/profiles]
      (is (map? p) (str k " is a map"))
      (is (contains? p :extends) (str k " has :extends"))
      (is (vector? (:extends p)) (str k " :extends is a vector"))
      (is (= :python (:language p)) (str k " language is :python"))
      (is (= :subset (:compatibility p)) (str k " compatibility is :subset"))))
  (testing "core extends nothing; every other profile extends :python3/core"
    (is (= [] (:extends (:python3/core img/profiles))))
    (doseq [k (disj expected-profile-keys :python3/core)]
      (is (= [:python3/core] (:extends (get img/profiles k)))
          (str k " extends :python3/core")))))

(deftest core-image-identity-test
  (testing "core-image carries the contract manifest identity"
    (is (= 1 (:yin.box/image-version img/core-image)))
    (is (= :runtime (:image/type img/core-image)))
    (is (= "python3" (:image/name img/core-image)))
    (is (= "core" (:image/tag img/core-image)))
    (is (= "0.2.1" (:image/version img/core-image)))))
(deftest core-image-language-and-runtime-test
  (testing "language block is Python 3 subset referenced against 3.12"
    (is (= {:name :python
            :major 3
            :compatibility :subset
            :reference-version "3.12"}
           (:language img/core-image))))
  (testing "runtime block pins Yin.VM and the yin-python3-v1 semantic ABI"
    (is (= {:engine :yin.vm
            :semantic-abi "yin-python3-v1"
            :uast-version 1}
           (:runtime img/core-image))))
  (testing "compiler frontend is Yang.Python"
    (is (= :yang.python (:frontend (:compiler img/core-image)))))
  (testing "required effects include :stream/append and native extensions are off"
    (is (set? (get-in img/core-image [:effects :required])))
    (is (contains? (get-in img/core-image [:effects :required]) :stream/append))
    (is (false? (:native-extensions img/core-image)))))

(deftest validate-image-accepts-core-test
  (testing "core-image validates and is returned unchanged"
    (is (= img/core-image (img/validate-image img/core-image)))))

(deftest validate-image-rejects-bad-manifests-test
  (testing "non-map throws :python3-image"
    (is (thrown? clojure.lang.ExceptionInfo (img/validate-image :nope))))
  (testing "each violated field throws ex-info {:yin.box/error :python3-image}"
    (doseq [[label m] [[:bad-name (assoc img/core-image :image/name "cpython")]
                       [:blank-name (assoc img/core-image :image/name "")]
                       [:bad-tag (assoc img/core-image :image/tag "")]
                       [:bad-type (assoc img/core-image :image/type :application)]
                       [:bad-abi (assoc-in img/core-image [:runtime :semantic-abi] "yin-semantic-v1")]
                       [:bad-engine (assoc-in img/core-image [:runtime :engine] :cpython)]
                       [:bad-uast (assoc-in img/core-image [:runtime :uast-version] 2)]
                       [:bad-frontend (assoc-in img/core-image [:compiler :frontend] :yang.clojure)]
                       [:bad-compat (assoc-in img/core-image [:language :compatibility] :full)]
                       [:bad-major (assoc-in img/core-image [:language :major] 2)]
                       [:missing-effect (assoc img/core-image :effects {:required #{}})]
                       [:native-extensions (assoc img/core-image :native-extensions true)]
                       [:missing-version (dissoc img/core-image :yin.box/image-version)]]]
      (let [e (try (img/validate-image m) nil (catch clojure.lang.ExceptionInfo ex ex))]
        (is (some? e) (str label " should throw"))
        (is (= :python3-image (:yin.box/error (ex-data e))) (str label " error shape"))))))
