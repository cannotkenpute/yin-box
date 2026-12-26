(ns yin.box.runtime.python3.builtins-test
  "Tests for yin.box.runtime.python3.builtins (contract §16)."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.runtime.python3.builtins :as b]))

(def planned-names
  ["len" "range" "int" "str" "abs" "min" "max" "sum" "pow" "list" "dict"
   "set" "tuple" "bool" "float" "round" "sorted" "reversed" "enumerate"
   "zip" "map" "filter" "all" "any" "type" "isinstance" "repr"])

(def expected-policies
  {"open"       "scoped-vfs"
   "__import__" "semantic-resolver"
   "eval"       "disabled"
   "exec"       "disabled"
   "compile"    "disabled-or-cap"
   "globals"    "guest-only"
   "getattr"    "guest-only"
   "setattr"    "guest-only"})

(deftest print-is-available-and-allowed
  (testing "print is the only wired builtin"
    (is (= {:arity :variadic :policy :allowed :status :available}
           (get b/builtins "print")))
    (is (true? (b/available? "print")))
    (is (= :allowed (b/policy-of "print")))))

(deftest planned-builtins-declared-not-wired
  (testing "each planned builtin is present with a well-formed entry"
    (doseq [n planned-names]
      (let [entry (get b/builtins n)]
        (is (some? entry) (str "missing builtin " n))
        (is (or (= :variadic (:arity entry))
                (integer? (:arity entry)))
            (str "bad arity for " n))
        (is (= :allowed (:policy entry)) (str "bad policy for " n))
        (is (= :planned (:status entry)) (str "bad status for " n))
        (is (false? (b/available? n)) (str "must not be available: " n))))))

(deftest restricted-policies
  (testing "every dangerous builtin carries its policy string"
    (is (= expected-policies b/restricted))
    (doseq [[n pol] expected-policies]
      (is (= pol (b/policy-of n)) (str "policy-of " n))
      (is (= :restricted (:policy (get b/builtins n)))
          (str "table policy for " n))
      (is (= :planned (:status (get b/builtins n)))
          (str "restricted must not be :available: " n))
      (is (false? (b/available? n)) (str "not available: " n)))))

(deftest named-examples
  (is (true? (b/available? "print")))
  (is (= "scoped-vfs" (b/policy-of "open")))
  (is (= "semantic-resolver" (b/policy-of "__import__")))
  (is (= "disabled" (b/policy-of "eval")))
  (is (= "disabled" (b/policy-of "exec")))
  (is (= "disabled-or-cap" (b/policy-of "compile")))
  (is (= "guest-only" (b/policy-of "globals")))
  (is (= "guest-only" (b/policy-of "getattr")))
  (is (= "guest-only" (b/policy-of "setattr"))))

(deftest unknown-names
  (is (false? (b/available? "nope")))
  (is (nil? (b/policy-of "nope")))
  (is (nil? (get b/builtins "nope"))))

(deftest table-shape
  (is (map? b/builtins))
  (is (every? string? (keys b/builtins)))
  (is (every? (fn [[_ v]]
                (and (contains? v :arity)
                     (contains? #{:allowed :restricted} (:policy v))
                     (contains? #{:available :planned} (:status v))))
              b/builtins))
  (is (= 36 (count b/builtins)))
  (is (= 1 (count (filter b/available? (keys b/builtins))))))
