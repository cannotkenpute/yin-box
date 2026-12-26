(ns yin.box.image.builder-test
  "Tests for yin.box.image.builder — Yinfile and lockfile build (spec §26–28).
  Run with:
    ~/.local/bin/clojure -M:test -n yin.box.image.builder-test"
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [yin.box.verifier :as v]
            [yin.box.image.builder :as b]))

(def yinfile-edn
  "{:name \"hello-world\"
    :version \"1.0.0\"
    :runtime \"python:core-0.2\"
    :source {:path \"src/main.py\" :frontend :yang.python}
    :entrypoint :main
    :effects #{:stream/append}}")

(def sources
  {"src/main.py" "def square(x): return x * x\nprint(square(6))"
   "src/util.py" "def double(x): x * 2"})

(def yinfile (b/read-yinfile yinfile-edn))

(defn ref? [s]
  (and (string? s) (v/valid-ref? s)))

;; ===... read-yinfile

(deftest read-yinfile-parses-and-validates
  (testing "parses a valid EDN Yinfile into a map with the required keys"
    (is (map? yinfile))
    (is (= "hello-world" (:name yinfile)))
    (is (= "1.0.0" (:version yinfile)))
    (is (= "python:core-0.2" (:runtime yinfile)))
    (is (= {:path "src/main.py" :frontend :yang.python} (:source yinfile)))
    (is (= :main (:entrypoint yinfile)))
    (is (= #{:stream/append} (:effects yinfile))))

  (testing "throws on each missing required key"
    (doseq [k [:name :version :runtime :source]]
      (let [m (dissoc yinfile k)]
        (is (thrown? clojure.lang.ExceptionInfo
                     (b/read-yinfile (pr-str m)))
            (str "missing " k " must throw")))))

  (testing "throws on a nil required value"
    (is (thrown? clojure.lang.ExceptionInfo
                 (b/read-yinfile "{:name nil :version \"1\" :runtime \"r\" :source \"a.py\"}"))))

  (testing "throws on malformed EDN"
    (is (thrown? clojure.lang.ExceptionInfo (b/read-yinfile "{:name "))))

  (testing "throws on non-map EDN"
    (is (thrown? clojure.lang.ExceptionInfo (b/read-yinfile "[1 2 3]")))))

;; ===... build

(deftest build-hashes-sources-deterministically
  (let [m1 (b/build yinfile sources)
        m2 (b/build yinfile sources)
        m-shuffled (b/build yinfile {"src/util.py" (get sources "src/util.py")
                                     "src/main.py" (get sources "src/main.py")})]

    (testing "modules map each source path to its content hash"
      (is (= {"src/main.py" (v/content-hash (get sources "src/main.py"))
              "src/util.py" (v/content-hash (get sources "src/util.py"))}
             (:image/modules m1)))
      (is (every? ref? (vals (:image/modules m1)))))

    (testing "program names the entry source and its hash"
      (let [p (:image/program m1)]
        (is (= (v/content-hash (get sources "src/main.py")) (:source p)))
        (is (= (:source p) (:source-hash p)))
        (is (= "src/main.py" (:entrypoint p)))
        (is (= (:image/modules m1) (:deps p)))))

    (testing "manifest identity fields"
      (is (= 1 (:yin.box/image-version m1)))
      (is (= :application (:image/type m1)))
      (is (= "hello-world" (:image/name m1)))
      (is (= "1.0.0" (:image/version m1)))
      (is (= "python:core-0.2" (get-in m1 [:image/runtime :name])))
      (is (ref? (:image/hash m1))))

    (testing "deterministic: same inputs, same manifest; key order irrelevant"
      (is (= m1 m2))
      (is (= m1 m-shuffled))
      (is (= (:image/hash m1) (:image/hash m2)))
      (is (= (:image/hash m1) (:image/hash m-shuffled))))

    (testing "hash stays stable across calls"
      (is (= (v/content-hash (get sources "src/main.py"))
             (v/content-hash (get sources "src/main.py")))))

    (testing "content hashes verify against source text"
      (is (v/verify-content (get-in m1 [:image/modules "src/main.py"])
                            (get sources "src/main.py")))
      (is (v/verify-content (get-in m1 [:image/modules "src/util.py"])
                            (get sources "src/util.py"))))))

(deftest build-rejects-missing-entry-source
  (is (thrown? clojure.lang.ExceptionInfo
               (b/build yinfile {"src/util.py" "x = 1"})))
  (is (thrown? clojure.lang.ExceptionInfo
               (b/build (dissoc yinfile :name) sources))))

;; ===... lock

(deftest lock-pins-hashes
  (let [manifest (b/build yinfile sources)
        l1 (b/lock yinfile manifest)
        l2 (b/lock yinfile manifest)]

    (testing "lockfile top-level shape"
      (is (= 1 (:lock/version l1)))
      (is (ref? (get-in l1 [:runtime :hash])))
      (is (= "python:core-0.2" (get-in l1 [:runtime :name])))
      (is (= "yin-semantic-v1" (:semantic-abi l1)))
      (is (ref? (get-in l1 [:program :uast]))))

    (testing "modules pin the build's source hashes"
      (is (= {"src/main.py" {:hash (v/content-hash (get sources "src/main.py"))}
              "src/util.py" {:hash (v/content-hash (get sources "src/util.py"))}}
             (:modules l1)))
      (is (= (:image/modules manifest)
             (into {} (map (fn [[k e]] [k (:hash e)])) (:modules l1)))))

    (testing "lock is deterministic"
      (is (= l1 l2))))

  (testing "a changed source changes the pinned hash"
    (let [changed {"src/main.py" "print(1 + 2)"
                   "src/util.py" (get sources "src/util.py")}
          manifest-orig (b/build yinfile sources)
          manifest-changed (b/build yinfile changed)
          lock-orig (b/lock yinfile manifest-orig)
          lock-changed (b/lock yinfile manifest-changed)]
      (is (not= (get-in lock-orig [:modules "src/main.py" :hash])
                (get-in lock-changed [:modules "src/main.py" :hash])))
      (is (= (get-in lock-changed [:modules "src/main.py" :hash])
             (v/content-hash "print(1 + 2)")))
      ;; untouched module stays pinned to the same hash
      (is (= (get-in lock-orig [:modules "src/util.py" :hash])
             (get-in lock-changed [:modules "src/util.py" :hash])))))

  (testing "lock rejects a non-map manifest"
    (is (thrown? clojure.lang.ExceptionInfo (b/lock yinfile nil)))))
