(ns yin.box.runtime.python3.objects-test
  "Tests for yin.box.runtime.python3.objects — the Python object model
  (spec §13, contract agent 13). Run with:
    ~/.local/bin/clojure -M:test -n yin.box.runtime.python3.objects-test"
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.runtime.python3.objects :as obj]))

(deftest types-test
  (testing "the known python type set matches the contract exactly"
    (is (= #{:python/none :python/bool :python/int :python/float :python/str
             :python/bytes :python/tuple :python/list :python/dict :python/set
             :python/function :python/class :python/instance :python/generator}
           obj/types))
    (is (= 14 (count obj/types)))))

(deftest type-of-test
  (testing "Clojure values map to python type keywords"
    (is (= :python/none (obj/type-of nil)))
    (is (= :python/bool (obj/type-of true)))
    (is (= :python/bool (obj/type-of false)))
    (is (= :python/int (obj/type-of 42)))
    (is (= :python/float (obj/type-of 3.14)))
    (is (= :python/str (obj/type-of "hi")))
    (is (= :python/bytes (obj/type-of (byte-array [1 2 3]))))
    (is (= :python/list (obj/type-of [1 2 3])))
    (is (= :python/dict (obj/type-of {:a 1})))
    (is (= :python/set (obj/type-of #{1 2 3})))
    (is (= :python/function (obj/type-of (fn [x] x)))))
  (testing "unmapped values (keywords) yield nil"
    (is (nil? (obj/type-of :some/keyword)))))

(deftest make-object-test
  (testing "make-object returns a valid object map"
    (let [o (obj/make-object :python/list [1 2 3])]
      (is (map? o))
      (is (integer? (:object/id o)))
      (is (= :python/list (:object/type o)))
      (is (= [1 2 3] (:object/value o)))
      (is (obj/object? o))
      (is (= #{:object/id :object/type :object/value} (set (keys o))))))
  (testing "each make-object allocates a fresh, distinct id"
    (let [a (obj/make-object :python/int 1)
          b (obj/make-object :python/int 1)]
      (is (not= (:object/id a) (:object/id b)))
      (is (< (:object/id a) (:object/id b)))))
  (testing "make-object rejects unknown types loudly"
    (is (thrown? clojure.lang.ExceptionInfo
                 (obj/make-object :python/bogus 1))))
  (testing "object? rejects non-objects and malformed maps"
    (is (not (obj/object? nil)))
    (is (not (obj/object? 42)))
    (is (not (obj/object? {:object/id 1 :object/type :python/int})))
    (is (not (obj/object? {:object/id "x" :object/type :python/int :object/value 1})))
    (is (not (obj/object? {:object/id 1 :object/type :python/bogus :object/value 1})))))
