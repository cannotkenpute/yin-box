(ns yin.box.runtime.python3.adapter-test
  "Tests for the Python3Runtime protocol and the real Yin provider. The
  evaluate! test runs a real def + print program through the engine and
  asserts the actual output — no mocks."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [yin.box.runtime.python3.adapter :as adapter]))


(defn- ready-context []
  (adapter/create-context! adapter/yin-provider nil nil))


(deftest provider-instance
  (testing "yin-provider is a YinProvider implementing Python3Runtime"
    (is (instance? yin.box.runtime.python3.adapter.YinProvider adapter/yin-provider))
    (is (satisfies? adapter/Python3Runtime adapter/yin-provider))))


(deftest create-context-is-ready
  (testing "create-context! builds a fresh VM, :ready status and empty output"
    (let [ctx (ready-context)]
      (is (some? (:vm ctx)))
      (is (= :ready (:status ctx)))
      (is (= [] (:output ctx))))))


(deftest compile-source-wraps-adapter
  (testing "compile-source! compiles supported source to an AST"
    (is (some? (adapter/compile-source! adapter/yin-provider "1 + 2" {}))))
  (testing "compile-source! still throws on unsupported syntax"
    (is (thrown? Throwable
                 (adapter/compile-source! adapter/yin-provider "[1, 2, 3]" {})))))


(deftest evaluate-runs-def-and-print
  (testing "a def + print program actually runs on the engine and prints 36"
    (let [src (str "def square(x): return x * x\n"
                   "print(square(6))")
          r (adapter/evaluate! adapter/yin-provider (ready-context) src {})]
      (is (= :ok (:status r)))
      (is (= ["36"] (:output r)))
      (is (some #(str/includes? % "36") (:output r)))
      (is (some? (:vm r)))
      (is (integer? (:ms r)))
      (is (>= (:ms r) 0)))))


(deftest evaluate-arithmetic
  (testing "an arithmetic expression yields its value"
    (let [r (adapter/evaluate! adapter/yin-provider (ready-context) "1 + 2" {})]
      (is (= :ok (:status r)))
      (is (= 3 (:value r)))
      (is (= [] (:output r))))))


(deftest evaluate-error-is-caught
  (testing "unsupported source becomes :status :error, not a throw"
    (let [r (adapter/evaluate! adapter/yin-provider (ready-context) "[1, 2, 3]" {})]
      (is (= :error (:status r)))
      (is (nil? (:value r)))
      (is (string? (:error r)))
      (is (vector? (:output r)))
      (is (some? (:vm r)))
      (is (integer? (:ms r))))))


(deftest inspect-context-summarizes
  (testing "inspect-context reports status, output and VM presence"
    (let [ctx (ready-context)
          seen (adapter/inspect-context adapter/yin-provider ctx)]
      (is (= :ready (:status seen)))
      (is (= [] (:output seen)))
      (is (true? (:has-vm seen))))))


(deftest unsupported-operations-are-honest
  (testing "module loading, input, suspension and continuation mobility return markers"
    (let [ctx (ready-context)
          markers [(adapter/load-module! adapter/yin-provider ctx "math")
                   (adapter/deliver-input! adapter/yin-provider ctx {:input "hi"})
                   (adapter/suspend! adapter/yin-provider ctx)
                   (adapter/export-continuation! adapter/yin-provider ctx)
                   (adapter/restore-continuation! adapter/yin-provider {:continuation "x"})
                   (adapter/load-image! adapter/yin-provider "sha256:deadbeef")]]
      (doseq [m markers]
        (is (map? m))
        (is (keyword? (:unsupported m)))
        (is (string? (:reason m))))
      (is (= [:load-module :deliver-input :suspend :export-continuation
              :restore-continuation :load-image]
             (mapv :unsupported markers))))))


(deftest destroy-reports-destroyed
  (testing "destroy! returns {:status :destroyed}"
    (is (= {:status :destroyed}
           (adapter/destroy! adapter/yin-provider (ready-context))))))
