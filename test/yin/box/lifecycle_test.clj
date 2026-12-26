(ns yin.box.lifecycle-test
  "Acceptance tests for the pure box lifecycle state machine (spec §18):
  valid transitions advance state, invalid ones are rejected with structured
  errors, epoch never rewinds, and provider authority is checked."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.lifecycle :as lc]))

(defn- declared
  "A freshly declared box bound to provider :p1."
  []
  (lc/declare {:provider :p1}))

(deftest declare-basics
  (testing "a box starts :declared at epoch 0 with its provider"
    (let [box (declared)]
      (is (= :declared (lc/current box)))
      (is (= 0 (lc/epoch box)))
      (is (= :p1 (lc/provider box)))
      (is (lc/valid-box? box))
      (is (not (lc/terminal? box)))))
  (testing "declare rejects a malformed epoch"
    (is (= :lifecycle (:yin.box/error (lc/declare {:provider :p1 :epoch -1}))))
    (is (lc/error? (lc/declare {:provider :p1 :epoch "x"})))))

(deftest happy-path-runs-to-terminated
  (testing "declared -> reserved -> running -> stopped -> terminated"
    (let [b0 (declared)
          b1 (lc/declare->reserved b0 {:epoch 1})
          b2 (lc/reserve->running b1 {:epoch 2})
          b3 (lc/running->stopped b2)
          b4 (lc/->terminated b3)]
      (is (= :reserved (lc/current b1)))
      (is (= 1 (lc/epoch b1)))
      (is (= :running (lc/current b2)))
      (is (= :stopped (lc/current b3)))
      (is (= :terminated (lc/current b4)))
      (is (lc/terminal? b4))
      (is (= :lifecycle (:yin.box/error (lc/transition b4 :running {})))))))

(deftest suspend-and-resume
  (testing "running -> suspended -> running requires a strictly newer epoch"
    (let [running (lc/reserve->running (lc/declare->reserved (declared) {:epoch 1}) {:epoch 2})
          suspended (lc/running->suspended running {})]
      (is (= :suspended (lc/current suspended)))
      (is (= :lifecycle (:yin.box/error (lc/suspended->running suspended {}))))
      (is (= :lifecycle (:yin.box/error (lc/suspended->running suspended {:epoch 2}))))
      (let [resumed (lc/suspended->running suspended {:epoch 3})]
        (is (= :running (lc/current resumed)))
        (is (= 3 (lc/epoch resumed)))
        (is (= :p1 (lc/provider resumed)))))))

(deftest failure-and-revocation
  (testing "any live state may fail or be revoked, but only with a reason"
    (let [running (lc/reserve->running (lc/declare->reserved (declared) {:epoch 1}) {:epoch 2})]
      (let [failed (lc/->failed running :crash)]
        (is (= :failed (lc/current failed)))
        (is (= :crash (:box/reason failed)))
        (is (lc/terminal? failed)))
      (let [revoked (lc/->revoked running :policy)]
        (is (= :revoked (lc/current revoked)))
        (is (= :policy (:box/reason revoked)))
        (is (lc/terminal? revoked)))
      (is (= :missing-reason (:reason (lc/->failed running nil))))
      (is (= :missing-reason (:reason (lc/->revoked running nil)))))))

(deftest invalid-transitions-rejected
  (testing "out-of-order / illegal state pairs are rejected"
    (let [box (declared)]
      (is (= :lifecycle (:yin.box/error (lc/transition box :running {}))))
      (is (= :lifecycle (:yin.box/error (lc/transition box :stopped {}))))
      (is (= :lifecycle (:yin.box/error (lc/transition box :suspended {}))))
      (is (= :invalid-transition (:reason (lc/transition box :running {}))))))
  (testing "a terminal state has no outgoing transition"
    (let [stopped (lc/running->stopped (lc/reserve->running (lc/declare->reserved (declared) {:epoch 1}) {:epoch 2}))
          failed (lc/->failed stopped :x)]
      (is (= :invalid-box (:reason (lc/transition failed :running {})))))))

(deftest epoch-not-rewound
  (testing "epoch may not decrease"
    (let [running (lc/reserve->running (lc/declare->reserved (declared) {:epoch 5}) {:epoch 6})]
      (is (= :stale-epoch (:reason (lc/transition running :stopped {:epoch 1}))))
      (is (= :stale-epoch (:reason (lc/transition running :suspended {:epoch 4}))))
      (is (= :lifecycle (:yin.box/error (lc/transition running :stopped {:epoch 1}))))))
  (testing "stopped -> terminated keeps the same epoch"
    (let [stopped (lc/running->stopped (lc/reserve->running (lc/declare->reserved (declared) {:epoch 1}) {:epoch 2}))]
      (is (= :stale-epoch (:reason (lc/transition stopped :terminated {:epoch 3})))))))

(deftest provider-authority-checked
  (testing "authority may not change hands on a transition"
    (let [running (lc/reserve->running (lc/declare->reserved (declared) {:epoch 1}) {:epoch 2})]
      (is (= :provider-mismatch (:reason (lc/transition running :stopped {:provider :p2}))))
      (is (= :p1 (:provider (lc/transition running :stopped {:provider :p1}))))))
  (testing "declaring without a provider then reserving rejects the launch"
    (let [box (lc/declare {})]
      (is (= :declared (lc/current box)))
      (is (= :provider-missing (:reason (lc/transition box :reserved {:epoch 1})))))))

(deftest step-dispatcher
  (testing "step drives the same machine by event name"
    (let [b0 (declared)
          b1 (lc/step b0 :reserve {:epoch 1})
          b2 (lc/step b1 :run {:epoch 2})
          b3 (lc/step b2 :suspend {})
          b4 (lc/step b3 :resume {:epoch 3})]
      (is (= :reserved (lc/current b1)))
      (is (= :running (lc/current b2)))
      (is (= :suspended (lc/current b3)))
      (is (= :running (lc/current b4)))
      (is (= :invalid-transition (:reason (lc/step b4 :no-such-event {})))))))
