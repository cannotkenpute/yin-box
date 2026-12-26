(ns yin.box.runtime.python3.prelude-test
  "Tests for the python3 semantic prelude (contract v0.2, agent 15)."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.adapter :as adapter]
            [yin.box.runtime.python3.prelude :as prelude]))

(deftest prelude-mirrors-builtin-table
  (testing "print is :available, all other builtins are :planned"
    (is (= {:status :available} (get prelude/prelude "print")))
    (is (every? #(= {:status :planned} (get prelude/prelude %))
                ["len" "range" "int" "str" "abs" "min" "max" "sum" "pow"
                 "list" "dict" "set" "tuple" "bool" "float" "round"
                 "sorted" "reversed" "enumerate" "zip" "map" "filter"
                 "all" "any" "type" "isinstance" "repr"]))
    (is (= 28 (count prelude/prelude)))
    (is (= #{"print"} (set (for [[k v] prelude/prelude
                                 :when (= :available (:status v))] k))))))

(deftest install-print-wires-stdout
  (testing "install-print! returns a VM where installed? is true"
    (let [vm (prelude/install-print! nil)]
      (is (some? vm))
      (is (true? (prelude/installed? vm)))
      (is (some? (get-in vm [:store adapter/stdout-stream-key]))))))

(deftest installed-false-on-fresh-non-wired-vm
  (testing "installed? is false when the stdout stream key is absent"
    (is (false? (prelude/installed? {:store {}})))
    (is (false? (prelude/installed? nil)))))

(deftest print-flows-through-installed-vm
  (testing "the installed print primitive actually appends to box stdout"
    (let [vm (prelude/install-print! nil)
          ast (adapter/compile-source "print(\"hi\")")
          vm' (adapter/eval-ast vm ast)]
      (is (= ["hi"] (adapter/output vm'))))))
