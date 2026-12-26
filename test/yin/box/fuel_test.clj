(ns yin.box.fuel-test
  "Ground-truth probes for the instruction fuel cost model (spec §12). Every
  assertion runs against the real `yin.box.fuel` namespace; no mocks. Costs
  are asserted against the PLACEHOLDER table values — when the model becomes
  benchmark-derived (spec §12), these exact numbers change with it."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.fuel :as fuel]))


;; =============================================================================
;; Cost table shape (spec §12)
;; =============================================================================

(deftest base-costs-are-the-specified-shape
  (testing "scalar arithmetic costs 1, symbol lookup 1, function invocation 3"
    (is (= 1 (fuel/op-cost :scalar-arithmetic)))
    (is (= 1 (fuel/op-cost :symbol-lookup)))
    (is (= 3 (fuel/op-cost :function-invocation))))

  (testing "cost-model resolves keyword shorthand to a map and passes maps through"
    (is (map? (fuel/cost-model :placeholder)))
    (is (= fuel/default-model (fuel/cost-model :placeholder)))
    (is (= fuel/default-model (fuel/cost-model nil)))
    (is (= 1 (:scalar-arithmetic (fuel/cost-model :placeholder)))))

  (testing "unknown cost model fails closed"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"unknown cost model"
                          (fuel/cost-model :benchmark-not-yet-derived)))))


(deftest size-proportional-costs
  (testing "allocation is base + per-byte: 4 + 1*size"
    (is (= 4 (fuel/allocation-cost 0)))
    (is (= 14 (fuel/allocation-cost 10)))
    (is (= 104 (fuel/allocation-cost 100)))
    (is (= 4 (fuel/allocation-cost nil))))

  (testing "collection traversal is base + per-element: 2 + 1*n"
    (is (= 2 (fuel/traversal-cost 0)))
    (is (= 7 (fuel/traversal-cost 5)))
    (is (= 102 (fuel/traversal-cost 100))))

  (testing "string processing is base + per-character: 2 + 1*n"
    (is (= 2 (fuel/string-cost 0)))
    (is (= 12 (fuel/string-cost 10)))
    (is (= 1002 (fuel/string-cost 1000))))

  (testing "op-cost routes sized ops through their size terms, with map or bare detail"
    (is (= 14 (fuel/op-cost :allocation 10)))
    (is (= 14 (fuel/op-cost :allocation {:size 10})))
    (is (= 7 (fuel/op-cost :collection-traversal {:size 5})))
    (is (= 12 (fuel/op-cost :string-processing 10)))))


(deftest crypto-host-bounded-charge
  (testing "crypto/host cost is base + min(per-byte * size, cap)"
    (let [m (fuel/cost-model :placeholder)
          base (:crypto-host-base m)
          per (:crypto-per-byte m)
          cap (:crypto-host-cap m)]
      (is (= base (fuel/crypto-host-cost 0)))
      (is (= (+ base (* per 10)) (fuel/crypto-host-cost 10)))
      ;; 2 per byte * 600 bytes = 1200, capped at 1000
      (is (= (+ base cap) (fuel/crypto-host-cost 600)))
      ;; an enormous payload still cannot exceed base + cap
      (is (= (+ base cap) (fuel/crypto-host-cost 100000000))))
    (is (= 1008 (fuel/crypto-host-cost 600)))
    (is (= 8 (fuel/crypto-host-cost 0)))))


(deftest unknown-op-fails-closed
  (testing "charging an operation the table does not know is an error, not a free pass"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"unknown fuel operation"
                          (fuel/op-cost :mystery-op)))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"unknown fuel operation"
                          (fuel/charge (fuel/budget {:remaining 100}) :mystery-op)))))


;; =============================================================================
;; Budgets and charging
;; =============================================================================

(deftest budget-construction
  (testing "budget resolves the cost model and carries remaining/quantum"
    (let [b (fuel/budget {:remaining 100 :quantum 50 :cost-model :placeholder})]
      (is (= 100 (fuel/remaining b)))
      (is (= 50 (fuel/quantum b)))
      (is (= fuel/default-model (:cost-model b)))
      (is (false? (fuel/exhausted? b)))))
  (testing "defaults are placeholder, not infinite"
    (let [b (fuel/budget)]
      (is (= fuel/default-quantum (:remaining b)))
      (is (= fuel/default-quantum (:quantum b)))))
  (testing "invalid budgets fail closed"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #":remaining"
                          (fuel/budget {:remaining -1})))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #":quantum"
                          (fuel/budget {:quantum 0})))))


(deftest charge-debits-and-fails-closed
  (testing "an affordable charge reduces remaining by the op cost"
    (let [b (fuel/budget {:remaining 100})]
      (is (= 99 (fuel/remaining (fuel/charge b :scalar-arithmetic))))
      (is (= 97 (fuel/remaining (fuel/charge b :function-invocation))))
      (is (= 90 (fuel/remaining (fuel/charge b :allocation {:size 6})))))) ; 4+6=10

  (testing "an unaffordable charge leaves the budget unchanged (no partial debit)"
    (let [b (fuel/budget {:remaining 2})
          after (fuel/charge b :function-invocation)] ; costs 3 > 2
      (is (= 2 (fuel/remaining after)))
      (is (= b after))))

  (testing "spend reports status alongside the new budget"
    (let [b (fuel/budget {:remaining 5})
          ok (fuel/spend b :function-invocation)
          exhausted (fuel/spend (fuel/budget {:remaining 2}) :function-invocation)]
      (is (= :ok (:status ok)))
      (is (= 2 (fuel/remaining (:budget ok))))
      (is (= :exhausted (:status exhausted)))
      (is (= 2 (fuel/remaining (:budget exhausted))))
      (is (false? (fuel/can-afford? (fuel/budget {:remaining 2}) :function-invocation)))
      (is (true? (fuel/can-afford? (fuel/budget {:remaining 3}) :function-invocation)))))

  (testing "spending down to exactly zero marks the budget exhausted"
    (let [b (fuel/budget {:remaining 3})
          after (fuel/charge b :function-invocation)]
      (is (zero? (fuel/remaining after)))
      (is (true? (fuel/exhausted? after)))))

  (testing "charge-all stops at the first unaffordable op and keeps prior debits"
    (let [b (fuel/budget {:remaining 10})
          ops [:scalar-arithmetic              ; 1 -> 9
               [:function-invocation]          ; 3 -> 6
               {:op :allocation :detail 4}]    ; 4+4=8 > 6, refused
          res (fuel/charge-all b ops)]
      (is (= :exhausted (:status res)))
      (is (= 6 (fuel/remaining (:budget res)))) ; only the first two debits applied
      (is (= 8 (:cost res)))
      (is (= :scalar-arithmetic (first (:charged res)))))
    (let [res (fuel/charge-all (fuel/budget {:remaining 100})
                               [:symbol-lookup [:scalar-arithmetic]])]
      (is (= :ok (:status res)))
      (is (= 98 (fuel/remaining (:budget res)))))))


(deftest summary-is-plain-data
  (testing "summary names the built-in cost model"
    (let [s (fuel/summary (fuel/budget {:remaining 10 :quantum 5}))]
      (is (= 10 (:remaining s)))
      (is (= 5 (:quantum s)))
      (is (false? (:exhausted? s)))
      (is (= :placeholder (:cost-model-name s)))))
  (testing "a custom model is reported as :custom"
    (let [b (fuel/budget {:remaining 10
                          :cost-model (assoc fuel/default-model :scalar-arithmetic 7)})]
      (is (= :custom (:cost-model-name (fuel/summary b))))
      (is (= 3 (fuel/remaining (fuel/charge b :scalar-arithmetic)))))))
