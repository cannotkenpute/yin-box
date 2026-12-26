(ns yin.box.runtime.protocol-test
  "Contract tests for the RuntimeProvider protocol (spec §23): the test double
  evaluates trivially and honestly marks suspend/resume/export unsupported."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.runtime.protocol :as protocol]))

(def provider (protocol/test-provider))

(deftest unsupported-helper-shape
  (testing "unsupported returns the standard marker map"
    (is (= {:unsupported :suspend :reason "not implemented"}
           (protocol/unsupported :suspend "not implemented")))
    (is (= {:unsupported :anything :reason "why"}
           (protocol/unsupported :anything "why")))))

(deftest test-provider-satisfies-protocol
  (testing "the test provider implements the RuntimeProvider protocol"
    (is (satisfies? protocol/RuntimeProvider provider))
    (is (instance? yin.box.runtime.protocol.TestProvider provider))))

(deftest evaluate-returns-ok
  (testing "test provider evaluate! returns :status :ok and echoes the program"
    (let [program {:source "1 + 2"}
          result (protocol/evaluate! provider {:status :ready} program {:fuel 1000})]
      (is (= :ok (:status result)))
      (is (= program (:value result)))
      (is (= {:fuel 1000} (:budget result))))))

(deftest suspend-is-unsupported
  (testing "suspend! returns the unsupported marker, never a silent no-op"
    (let [result (protocol/suspend! provider {:status :ready})]
      (is (= :suspend (:unsupported result)))
      (is (string? (:reason result)))
      (is (not (contains? result :status))))))

(deftest resume-and-export-are-unsupported
  (testing "resume! returns the unsupported marker"
    (let [result (protocol/resume! provider {:status :suspended} {})]
      (is (= :resume (:unsupported result)))
      (is (string? (:reason result)))))
  (testing "export-continuation! returns the unsupported marker"
    (let [result (protocol/export-continuation! provider {:status :ready})]
      (is (= :export-continuation (:unsupported result)))
      (is (string? (:reason result))))))

(deftest capabilities-are-honest
  (testing "capabilities match what the test provider implements"
    (let [caps (protocol/runtime-capabilities provider)]
      (is (true? (:evaluate caps)))
      (is (false? (:suspend caps)))
      (is (false? (:resume caps)))
      (is (false? (:export-continuation caps)))
      (is (true? (:destroy caps))))))

(deftest other-methods-basic-shapes
  (testing "compatible? returns a boolean keyed on :semantic-abi"
    (is (true? (protocol/compatible? provider {:semantic-abi "yin-semantic-v1"
                                               :uast-version 1})))
    (is (false? (protocol/compatible? provider {}))))
  (testing "resolve-runtime! and initialize! carry :status"
    (let [resolved (protocol/resolve-runtime! provider {:image/type :runtime})]
      (is (= :resolved (:status resolved)))
      (is (= {:image/type :runtime} (:runtime resolved))))
    (let [initialized (protocol/initialize! provider {:engine :yin.vm} {:status :empty})]
      (is (= :ready (:status initialized)))
      (is (= :ready (get-in initialized [:context :status])))))
  (testing "destroy! returns :destroyed"
    (is (= {:status :destroyed} (protocol/destroy! provider {:status :ready})))))
