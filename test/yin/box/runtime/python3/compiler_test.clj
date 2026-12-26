(ns yin.box.runtime.python3.compiler-test
  "Tests for yin.box.runtime.python3.compiler (contract agent 11, §11).
  Run: cd ~/Documents/projects/yin-box && ~/.local/bin/clojure -M:test -n yin.box.runtime.python3.compiler-test"
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.adapter :as adapter]
            [yin.box.runtime.python3.compiler :as compiler]))

(deftest compile-supported-subset
  (testing "expression compiles to an AST"
    (let [result (compiler/compile "1 + 2")]
      (is (map? result))
      (is (contains? result :ast))
      (is (map? (:ast result)))
      (is (nil? (:error result)))
      (is (= :application (:type (:ast result))))))

  (testing "print call compiles"
    (let [result (compiler/compile "print(\"hi\")")]
      (is (map? (:ast result)))
      (is (nil? (:error result)))))

  (testing "single-line def + call compiles"
    (let [result (compiler/compile "def square(x): return x * x\nprint(square(6))")]
      (is (map? (:ast result)))
      (is (nil? (:error result)))))

  (testing "lambda expression compiles"
    (let [result (compiler/compile "lambda x: x * 2")]
      (is (map? (:ast result)))
      (is (nil? (:error result))))))

(deftest compile-errors-are-data-not-exceptions
  (testing "list literal returns :error map, does not throw"
    (let [result (try (compiler/compile "[1, 2]")
                      (catch Throwable t {:threw t}))]
      (is (map? result))
      (is (not (contains? result :threw)))
      (is (contains? result :error))
      (is (string? (:error result)))
      (is (= :unsupported (:kind result)))
      (is (= :lists-tuples (:unsupported result)))))

  (testing "assignment returns :error map, does not throw"
    (let [result (compiler/compile "x = 5")]
      (is (contains? result :error))
      (is (= :unsupported (:kind result)))
      (is (= :assignments (:unsupported result)))))

  (testing "syntax error returns :error :syntax-error, does not throw"
    (let [result (compiler/compile "1 +")]
      (is (contains? result :error))
      (is (string? (:error result)))
      (is (= :syntax-error (:kind result))))))

(deftest detect-unsupported-features
  (testing "each declared-but-not-real feature is detected"
    (is (= :lists-tuples (compiler/detect-unsupported "[1,2]")))
    (is (= :assignments  (compiler/detect-unsupported "x = 5")))
    (is (= :imports      (compiler/detect-unsupported "import math")))
    (is (= :imports      (compiler/detect-unsupported "from random import randint")))
    (is (= :conditionals (compiler/detect-unsupported "if True:\n    print(1)")))
    (is (= :for-loops    (compiler/detect-unsupported "for i in range(3):\n    print(i)")))
    (is (= :while-loops  (compiler/detect-unsupported "while False:\n    print(1)"))))

  (testing "supported subset yields nil"
    (is (nil? (compiler/detect-unsupported "1 + 2")))
    (is (nil? (compiler/detect-unsupported "print(\"hi\")")))
    (is (nil? (compiler/detect-unsupported "def square(x): return x * x\nprint(square(6))")))
    (is (nil? (compiler/detect-unsupported "x if x else 0"))))

  (testing "keywords inside string literals / comments are ignored"
    (is (nil? (compiler/detect-unsupported "print(\"if for import [x] = 1\")")))
    (is (nil? (compiler/detect-unsupported "1 + 2 # x = 5")))))

(deftest classify-error-kinds
  (testing "syntax error from the frontend"
    (let [t (try (adapter/compile-source "1 +")
                 (catch Throwable t t))
          c (compiler/classify-error t)]
      (is (= :syntax-error (:kind c)))
      (is (string? (:message c)))))

  (testing "unsupported marker exception"
    (let [c (compiler/classify-error
             (ex-info "not supported" {:yin.box/error :unsupported}))]
      (is (= :unsupported (:kind c)))
      (is (= "not supported" (:message c))))
    (let [c (compiler/classify-error
             (ex-info "nope" {:unsupported :lists-tuples}))]
      (is (= :unsupported (:kind c)))))

  (testing "other throwable is a runtime error"
    (let [c (compiler/classify-error (RuntimeException. "boom"))]
      (is (= :runtime-error (:kind c)))
      (is (= "boom" (:message c)))))
    (let [c (compiler/classify-error (Exception. "something broke"))]
      (is (= :runtime-error (:kind c)))))
