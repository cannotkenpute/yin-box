(ns yin.box.runtime.python3.modules-test
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [yin.box.runtime.python3.modules :as modules]))

(defn- ref-shape? [s]
  (boolean (and (string? s)
                (re-matches #"sha256:[0-9a-f]{64}" s))))

(deftest module-table-test
  (testing "table has placeholder sha256 refs for math, json, random"
    (is (= #{"math" "json" "random"} (set (keys modules/module-table))))
    (doseq [[n r] modules/module-table]
      (is (ref-shape? r) (str n " ref must be sha256:<64 hex>"))
      (is (str/starts-with? r "sha256:")))))

(deftest available-modules-test
  (is (= #{"math" "json" "random"} (modules/available-modules modules/module-table)))
  (is (= #{} (modules/available-modules {}))))

(deftest resolve-module-test
  (testing "known module resolves with ref"
    (let [r (modules/resolve-module modules/module-table "math")]
      (is (= :resolved (:status r)))
      (is (= "math" (:name r)))
      (is (ref-shape? (:ref r)))
      (is (= (get modules/module-table "math") (:ref r)))
      (is (= #{:name :ref :status} (set (keys r))))))
  (testing "unknown module is unavailable"
    (let [r (modules/resolve-module modules/module-table "os")]
      (is (= :unavailable (:status r)))
      (is (= "os" (:name r)))
      (is (= #{:name :status} (set (keys r))))
      (is (not (contains? r :ref))))))

(deftest import-name-test
  (testing "import form"
    (is (= "math" (modules/import-name "import math")))
    (is (= "math" (modules/import-name "  import math  ")))
    (is (= "math" (modules/import-name "import math as m")))
    (is (= "math" (modules/import-name "import math, json"))))
  (testing "from ... import form"
    (is (= "random" (modules/import-name "from random import randint")))
    (is (= "random" (modules/import-name "  from random import randint  ")))
    (is (= "random" (modules/import-name "from random import randint, choice"))))
  (testing "non-import lines return nil"
    (is (nil? (modules/import-name "print(1)")))
    (is (nil? (modules/import-name "x = 5")))
    (is (nil? (modules/import-name "")))
    (is (nil? (modules/import-name nil)))
    (is (nil? (modules/import-name "important = 3")))))
