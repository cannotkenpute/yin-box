(ns yin.box.authority-test
  "Spec §21: effective authority is the intersection of requested, consumer,
  provider and lease grants. Deny-by-default; identity is not trust."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.authority :as auth]))


(deftest effective-is-componentwise-intersection
  (testing "only capabilities present in all four layers survive"
    (is (= #{:stream/read}
           (auth/effective #{:stream/read :stream/write}
                           #{:stream/read :stream/write :space/read}
                           #{:stream/read :space/read}
                           #{:stream/read :space/write})))
    (is (= #{:space/read}
           (auth/effective #{:stream/read :space/read}
                           #{:stream/read :space/read}
                           #{:space/read}
                           #{:space/read :stream/write})))
    (is (= #{:stream/read :stream/write}
           (auth/effective #{:stream/read :stream/write}
                           #{:stream/read :stream/write}
                           #{:stream/read :stream/write}
                           #{:stream/read :stream/write})))))

(deftest deny-by-default
  (testing "disjoint grants yield the empty set"
    (is (= #{}
           (auth/effective #{:stream/read} #{:stream/write} #{:stream/read} #{:stream/read})))
    (is (= #{} (auth/effective #{:stream/read} #{} #{:stream/read} #{:stream/read})))
    (is (= #{} (auth/effective #{} #{:stream/read} #{:stream/read} #{:stream/read})))
    (is (= #{} (auth/effective #{:stream/read} #{:stream/read} #{} #{:stream/read})))
    (is (= #{} (auth/effective #{:stream/read} #{:stream/read} #{:stream/read} #{}))))

  (testing "unknown capability keywords are dropped, never granted"
    (is (= #{:stream/read}
           (auth/effective #{:stream/read :net/admin}
                           #{:stream/read :net/admin}
                           #{:stream/read :net/admin}
                           #{:stream/read :net/admin})))
    (is (= #{} (auth/effective #{:net/admin} #{:net/admin} #{:net/admin} #{:net/admin}))))

  (testing "malformed layers deny rather than throw"
    (is (= #{} (auth/effective "stream/read" #{:stream/read} #{:stream/read} #{:stream/read})))
    (is (= #{} (auth/effective :stream/read #{:stream/read} #{:stream/read} #{:stream/read})))
    (is (= #{} (auth/effective #{"stream/read"} #{"stream/read"} #{"stream/read"} #{"stream/read"})))))


(deftest lease-viability-is-gated
  (let [req #{:stream/read :stream/write}
        con #{:stream/read :stream/write}
        pro #{:stream/read :stream/write}
        lease {:subject "box-7" :capabilities #{:stream/read :stream/write}}]
    (testing "an expired (non-viable) lease empties the result"
      (is (= #{} (auth/effective req con pro lease (fn [_] false))))
      (is (= #{} (auth/effective req con pro #{:stream/read :stream/write} (fn [_] false)))))

    (testing "a viable lease that authorises a subset narrows to that subset"
      (is (= #{:stream/read}
             (auth/effective req con pro {:capabilities #{:stream/read}}
                             (fn [_] true)))))

    (testing "lease viability is the caller's predicate over the full lease map"
      (is (= #{:stream/read :stream/write}
             (auth/effective req con pro lease
                             (fn [l] (= "box-7" (:subject l))))))
      (is (= #{}
             (auth/effective req con pro lease
                             (fn [l] (= "someone-else" (:subject l)))))))))


(deftest lease-shapes
  (let [req #{:stream/read :space/read}
        con #{:stream/read :space/read}
        pro #{:stream/read :space/read}]
    (testing "a set lease contributes directly"
      (is (= #{:stream/read :space/read}
             (auth/effective req con pro #{:stream/read :space/read} (fn [_] true)))))
    (testing "a lease map with nested :authority/:requested contributes"
      (is (= #{:stream/read}
             (auth/effective req con pro
                             {:authority {:requested #{:stream/read}}}
                             (fn [_] true)))))
    (testing "a lease map with :capabilities contributes"
      (is (= #{:space/read}
             (auth/effective req con pro
                             {:capabilities #{:space/read}}
                             (fn [_] true)))))
    (testing "a lease authorising nothing inside the layers denies"
      (is (= #{}
             (auth/effective req con pro
                             {:capabilities #{:stream/write}}
                             (fn [_] true)))))))


(deftest authorized?-single-operation
  (let [req #{:stream/read :stream/write}
        con #{:stream/read :stream/write}
        pro #{:stream/read}
        lease {:capabilities #{:stream/read :stream/write}}]
    (testing "a capability in every layer is authorized"
      (is (true? (auth/authorized? :stream/read req con pro lease))))
    (testing "a requested capability the provider does not allow is denied"
      (is (false? (auth/authorized? :stream/write req con pro lease))))
    (testing "a capability the lease does not authorise is denied"
      (is (false? (auth/authorized? :stream/write req con
                                    {:capabilities #{:stream/read}}
                                    (fn [_] true)))))
    (testing "an unknown operation is never authorized"
      (is (false? (auth/authorized? :net/admin req con pro lease))))
    (testing "a non-keyword operation is never authorized"
      (is (false? (auth/authorized? "stream/read" req con pro lease)))
      (is (false? (auth/authorized? nil req con pro lease))))
    (testing "a non-viable lease denies even a fully granted capability"
      (is (false? (auth/authorized? :stream/read req con pro lease (fn [_] false)))))))


(deftest authorize-decision-value
  (let [req #{:stream/read}
        con #{:stream/read}
        pro #{:stream/read}
        lease #{:stream/read}]
    (testing "returns :ok when allowed, :denied otherwise"
      (is (= :ok (auth/authorize :stream/read req con pro lease)))
      (is (= :denied (auth/authorize :stream/write req con pro lease)))
      (is (= :denied (auth/authorize :stream/read req con pro lease (fn [_] false)))))))


(deftest identity-is-not-trust
  (testing "a lease subject name or identity does not confer capability"
    (is (= #{}
           (auth/effective #{:stream/read} #{:stream/read} #{:stream/read}
                           {:subject "trusted-service" :name "root"}
                           (fn [_] true))))))
