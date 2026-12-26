(ns yin.box.scheduler-test
  "Acceptance tests for the cooperative quantum scheduler (spec §11).

  Every assertion here reflects what actually runs on the datomworld engine
  checkout: `vm/eval` runs a program to completion, so a steppable box is
  built with `scheduler/steppable-vm` (eval then reset). We verify
  round-robin fairness and quantum exhaustion, plus the pure-data contract
  (no atoms, no threads — state is a plain map)."
  (:require [clojure.test :refer [deftest is testing]]
            [yang.python :as py]
            [yin.vm :as vm]
            [yin.box.scheduler :as sched]))


(defn- box-vm
  "A steppable VM for a simple arithmetic program: halts in a small, finite
  number of engine steps."
  [src]
  (sched/steppable-vm (py/compile src)))


;; =============================================================================
;; Pure-data state
;; =============================================================================

(deftest state-is-plain-data
  (testing "a fresh scheduler state is a plain map with the documented keys"
    (let [s (sched/state)]
      (is (map? s))
      (is (= [] (:runnable s)))
      (is (= :round-robin (:priority s)))
      (is (= 0 (:epoch s)))
      (is (sched/queue-empty? s))
      (is (= 0 (sched/count-runnable s)))))

  (testing "priority can be chosen at construction time"
    (is (= :priority (:priority (sched/state {:priority :priority}))))
    (is (= :fifo (:priority (sched/state {:priority :fifo})))))

  (testing "enqueue is pure: the input state is never mutated"
    (let [s0 (sched/state)
          s1 (sched/enqueue s0 "a" nil 4)]
      (is (sched/queue-empty? s0))
      (is (= 1 (sched/count-runnable s1)))
      (is (not (identical? s0 s1)))))

  (testing "enqueue appends in order, each entry carrying box, vm and fuel"
    (let [s (-> (sched/state)
                (sched/enqueue "a" :vm-a 3)
                (sched/enqueue "b" :vm-b 5))]
      (is (= ["a" "b"] (map :box (sched/runnable s))))
      (is (= [3 5] (map :fuel (sched/runnable s))))
      (is (= [:vm-a :vm-b] (map :vm (sched/runnable s)))))))


;; =============================================================================
;; Selection
;; =============================================================================

(deftest schedule-selects-without-running
  (testing "the front of the queue is selected first, FIFO"
    (let [s (-> (sched/state)
                (sched/enqueue "a" nil 4)
                (sched/enqueue "b" nil 4)
                (sched/enqueue "c" nil 4))
          {:keys [index entry]} (sched/schedule s)]
      (is (= 0 index))
      (is (= "a" (:box entry)))))

  (testing "schedule on an empty queue yields nil selection"
    (let [{:keys [index entry]} (sched/schedule (sched/state))]
      (is (nil? index))
      (is (nil? entry))))

  (testing ":priority selects the entry with the most remaining fuel"
    (let [s (-> (sched/state {:priority :priority})
                (sched/enqueue "low" nil 1)
                (sched/enqueue "high" nil 9)
                (sched/enqueue "mid" nil 5))
          {:keys [entry]} (sched/schedule s)]
      (is (= "high" (:box entry))))))


;; =============================================================================
;; Round-robin fairness
;; =============================================================================

(deftest round-robin-fairness
  (testing "with quantum 1 and two runnable boxes, turns alternate a,b,a,b,…"
    (let [s0 (-> (sched/state)
                 (sched/enqueue "a" (box-vm "1 + 2") 1)
                 (sched/enqueue "b" (box-vm "3 + 4") 1))
          ;; run six turns, recording which box each turn ran
          turn (fn [s] (let [r (sched/tick s 1 :t)] [(:state r) (:ran r)]))
          [s1 r1] (turn s0)
          [s2 r2] (turn s1)
          [s3 r3] (turn s2)
          [s4 r4] (turn s3)
          runs [r1 r2 r3 r4]]
      ;; turns 1..4 alternate a, b, a, b — neither box is starved
      (is (= ["a" "b" "a" "b"] runs))
      ;; both boxes are still alive after four single-step turns (neither
      ;; finished within its 1-step quantum)
      (is (= 2 (sched/count-runnable s4)))
      ;; epoch advanced once per completed turn
      (is (= 4 (sched/epoch s4)))))

  (testing "a box that finishes within its quantum is retired from the queue"
    (let [s0 (sched/enqueue (sched/state) "a" (box-vm "1 + 2") 100)]
      (loop [s s0 guard 0]
        (let [{:keys [state halted? ran]} (sched/tick s 100 :t)]
          (cond
            halted? (is (= 0 (sched/count-runnable state)))
            (> guard 50) (is false "box never halted within 50 turns")
            :else (recur state (inc guard))))))))


;; =============================================================================
;; Quantum exhaustion and pre-emption
;; =============================================================================

(defn- run-until-halt
  "Drive `sched` with `quantum` steps per turn until the box halts (or a
  guard trips). Returns {:state s :total-steps n}. Test helper."
  [sched quantum]
  (loop [s sched n 0 guard 0]
    (if (> guard 100)
      (throw (ex-info "box did not halt within guard" {:n n}))
      (let [r (sched/tick s quantum :t)
            n' (+ n (:steps r))]
        (if (:halted? r)
          {:state (:state r) :total-steps n'}
          (recur (:state r) n' (inc guard)))))))

(deftest quantum-exhaustion
  (testing "a tick with quantum 3 makes at most 3 engine steps"
    (let [s0 (sched/enqueue (sched/state) "a" (box-vm "1 + 2") 3)
          r (sched/tick s0 3 :t)]
      ;; the program takes 8 engine steps to halt, so 3 steps cannot finish it
      (is (= 3 (:steps r)))
      (is (true? (:quantum-exhausted? r)))))

  (testing "an exhausted box is pre-empted, refilled and rotated to the tail"
    (let [s0 (-> (sched/state)
                 (sched/enqueue "a" (box-vm "1 + 2") 3)
                 (sched/enqueue "b" (box-vm "3 + 4") 3))
          r (sched/tick s0 3 :t)
          rs (sched/runnable (:state r))]
      (is (true? (:quantum-exhausted? r)))
      ;; "a" ran and was rotated behind "b"
      (is (= ["b" "a"] (map :box rs)))
      ;; "a" got its fuel refilled back to the quantum
      (is (= 3 (:fuel (second rs))))))

  (testing "stepping the same box across turns accumulates real engine progress"
    (let [s0 (sched/enqueue (sched/state) "a" (box-vm "1 + 2") 3)
          result (run-until-halt s0 3)]
      ;; the box ran its 8-step program to completion and was retired
      (is (= 8 (:total-steps result)))
      (is (= 0 (sched/count-runnable (:state result)))))))

(deftest empty-queue-tick-is-noop
  (testing "ticking an empty scheduler changes nothing and runs nothing"
    (let [s0 (sched/state)
          r (sched/tick s0 5 :t)]
      (is (nil? (:ran r)))
      (is (= 0 (:steps r)))
      (is (= 0 (:epoch (:state r))))
      (is (= 0 (sched/count-runnable (:state r)))))))
