(ns yin.box.runtime.python3.compatibility-test
  "Tests for yin.box.runtime.python3.compatibility (contract §12)."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.runtime.python3.compatibility :as c]))

(def expected-supported
  #{:arithmetic :comparisons :lambda :simple-functions :boolean :ternary})

(def expected-planned-core
  #{:assignments :conditionals :for-loops :while-loops :lists-tuples
    :dicts-sets :imports})

(def expected-planned-standard
  #{:exceptions :classes :comprehensions :generators :decorators})

(def expected-unsupported-advanced
  #{:async-await :metaclasses})

(def expected-unsupported-external
  #{:native-c-extensions})

(def expected-matrix
  "The exact contract matrix: feature -> {:status ... :target ...}."
  (merge
   (into {} (map (fn [f] [f {:status :supported :target :core}]) expected-supported))
   (into {} (map (fn [f] [f {:status :planned :target :core}]) expected-planned-core))
   (into {} (map (fn [f] [f {:status :planned :target :standard}]) expected-planned-standard))
   (into {} (map (fn [f] [f {:status :unsupported :target :advanced}]) expected-unsupported-advanced))
   (into {} (map (fn [f] [f {:status :unsupported :target :external}]) expected-unsupported-external))))

(deftest matrix-is-exact
  (testing "the whole matrix equals the contract matrix, no extras, no gaps"
    (is (= expected-matrix c/matrix))
    (is (= 21 (count c/matrix)))))

(deftest status-of-matches-matrix
  (testing "status-of returns the exact status for every contract feature"
    (doseq [[feature {:keys [status target]}] expected-matrix]
      (is (= status (c/status-of feature)) (str "status-of " feature))
      (is (= target (c/target-of feature)) (str "target-of " feature))
      (is (= (= :supported status) (c/supported? feature))
          (str "supported? " feature " must mirror :status :supported")))))

(deftest supported?-true-only-for-verified-subset
  (testing "exactly the six :supported features answer true"
    (doseq [f expected-supported]
      (is (true? (c/supported? f)) (str "supported? " f)))
    (doseq [f (concat expected-planned-core
                      expected-planned-standard
                      expected-unsupported-advanced
                      expected-unsupported-external)]
      (is (false? (c/supported? f)) (str "not supported: " f)))))

(deftest supported?-is-false-for-planned-and-unsupported
  (testing "planned features are never reported runnable"
    (is (false? (c/supported? :assignments)))
    (is (= :planned (c/status-of :assignments)))
    (is (= :core (c/target-of :assignments)))
    (is (false? (c/supported? :for-loops)))
    (is (false? (c/supported? :conditionals)))
    (is (false? (c/supported? :imports)))
    (is (false? (c/supported? :lists-tuples))))
  (testing "standard-tier features are planned, not supported"
    (is (false? (c/supported? :exceptions)))
    (is (= :planned (c/status-of :exceptions)))
    (is (= :standard (c/target-of :exceptions)))
    (is (= :planned (c/status-of :classes)))
    (is (= :standard (c/target-of :classes))))
  (testing "unsupported features"
    (is (false? (c/supported? :async-await)))
    (is (= :unsupported (c/status-of :async-await)))
    (is (= :advanced (c/target-of :async-await)))
    (is (= :unsupported (c/status-of :metaclasses)))
    (is (= :advanced (c/target-of :metaclasses)))
    (is (= :unsupported (c/status-of :native-c-extensions)))
    (is (= :external (c/target-of :native-c-extensions)))))

(deftest verified-subset-entries
  (testing "each verified feature is :supported :core"
    (doseq [f [:arithmetic :comparisons :lambda :simple-functions :boolean :ternary]]
      (is (= {:status :supported :target :core} (get c/matrix f)) (str f)))))

(deftest planned-core-entries
  (doseq [f [:assignments :conditionals :for-loops :while-loops :lists-tuples
             :dicts-sets :imports]]
    (is (= {:status :planned :target :core} (get c/matrix f)) (str f))))

(deftest planned-standard-entries
  (doseq [f [:exceptions :classes :comprehensions :generators :decorators]]
    (is (= {:status :planned :target :standard} (get c/matrix f)) (str f))))

(deftest unsupported-entries
  (testing "advanced tier is unsupported"
    (doseq [f [:async-await :metaclasses]]
      (is (= {:status :unsupported :target :advanced} (get c/matrix f)) (str f))))
  (testing "external tier is unsupported"
    (is (= {:status :unsupported :target :external} (get c/matrix :native-c-extensions)))))

(deftest features-and-supported-features
  (is (set? (c/features)))
  (is (= 21 (count (c/features))))
  (is (= (set (keys expected-matrix)) (c/features)))
  (is (= expected-supported (c/supported-features)))
  (is (set? (c/supported-features)))
  (is (= 6 (count (c/supported-features))))
  (is (= (into expected-planned-core expected-planned-standard)
         (c/planned-features)))
  (is (= 12 (count (c/planned-features))))
  (is (= (into expected-unsupported-advanced expected-unsupported-external)
         (c/unsupported-features)))
  (is (= 3 (count (c/unsupported-features)))))

(deftest vocabulary-constraints
  (is (= #{:supported :planned :unsupported} (c/statuses)))
  (is (= #{:core :standard :advanced :external} (c/targets)))
  (doseq [[f {:keys [status target]}] c/matrix]
    (is (contains? #{:supported :planned :unsupported} status) (str "bad status " f))
    (is (contains? #{:core :standard :advanced :external} target) (str "bad target " f)))
  (testing "every matrix entry has exactly :status and :target keys"
    (doseq [[f e] c/matrix]
      (is (= #{:status :target} (set (keys e))) (str "shape " f)))))

(deftest unknown-features-are-nil-safe
  (is (false? (c/supported? :nope)))
  (is (false? (c/supported? "arithmetic")))
  (is (nil? (c/status-of :nope)))
  (is (nil? (c/target-of :nope)))
  (is (nil? (get c/matrix :nope)))
  (is (not (contains? (c/features) :nope)))
  (is (not (contains? (c/supported-features) :nope))))

(deftest string-methods-not-claimed
  (testing "spec §12 'String methods' is not in the contract matrix; honesty"
    (is (nil? (c/status-of :string-methods)))
    (is (false? (c/supported? :string-methods)))))
