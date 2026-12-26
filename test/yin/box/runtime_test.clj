(ns yin.box.runtime-test
  "v0.1 acceptance: a manifest-driven Python program executes on the real
  Yin.VM engine, Docker-independent (spec §46). These are the ground-truth
  probes — every assertion reflects what actually runs here."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.core :as core]
            [yin.box.manifest :as manifest]))


(def base-manifest
  {:yin.box/version 1
   :box/name "probe"
   :runtime {:engine :yin.vm
             :abi "yin-semantic-v1"
             :frontend :yang.python}
   :program {:source "1 + 2"}
   :resources {:memory-bytes 67108864
               :fuel 10000000
               :wall-time-ms 30000}
   :authority {:requested #{:stream/read :stream/write}}})


(deftest arithmetic-through-manifest
  (testing "a manifest-driven program evaluates to its value on Yin.VM"
    (let [box (core/run-manifest (assoc-in base-manifest [:program :source] "1 + 2"))]
      (is (= :ok (:box/status box)))
      (is (= 3 (:box/value box))))))

(deftest print-routes-to-box-stdout
  (testing "print(...) appends lines to the box output stream"
    (let [box (core/run-manifest (assoc-in base-manifest [:program :source]
                                           "print(\"hello\")"))]
      (is (= :ok (:box/status box)))
      (is (= ["hello"] (:box/output box))))))

(deftest multi-def-program-via-manifest
  (testing "a multi-def program evaluates through the engine composition path"
    (let [box (core/run-manifest
               (assoc-in base-manifest [:program :source]
                         "(lambda f: (lambda g: g(3) + f(4))(lambda y: y * 5))(lambda x: x + 100)"))]
      (is (= :ok (:box/status box)))
      (is (= 119 (:box/value box))))))

(deftest unsupported-subset-fails-as-error
  (testing "a program outside the Yang subset (assignment) becomes :error, not a throw"
    (let [box (core/run-manifest (assoc-in base-manifest [:program :source] "x = 1"))]
      (is (= :error (:box/status box)))
      (is (string? (:box/error box))))))

(deftest manifest-validation
  (testing "unknown requested capability is rejected (deny-by-default)"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"unknown requested capability"
                          (manifest/validate (assoc-in base-manifest [:authority :requested]
                                                       #{:net/admin})))))

  (testing "unknown frontend is rejected"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"unsupported :runtime/:frontend"
                          (manifest/validate (assoc-in base-manifest [:runtime :frontend]
                                                       :python3.12)))))

  (testing "bad resource value is rejected"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"resource value"
                          (manifest/validate (assoc base-manifest :resources {:memory-bytes -1})))))

  (testing "a valid manifest passes through unchanged"
    (is (= base-manifest (manifest/validate base-manifest)))))
