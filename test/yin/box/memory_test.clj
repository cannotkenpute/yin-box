(ns yin.box.memory-test
  "Acceptance tests for the per-box memory budget book (spec §13). Every
  charge is a pure call over plain data: the book in, the new book (or a
  structured refusal) out; no atoms and no clock."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.memory :as mem]))


(defn- charged
  "Charge `bytes` into `category` and return the resulting book, always
  expecting success. `b` is the current book."
  [b category bytes]
  (let [r (mem/charge b category bytes)]
    (is (= :ok (:status r)))
    (:book r)))


(deftest book-starts-empty
  (testing "a fresh book has a cap, zero usage and full remaining"
    (let [b (mem/book 1024)]
      (is (= 1024 (mem/cap b)))
      (is (= 0 (mem/total b)))
      (is (= 1024 (mem/remaining b)))
      (is (mem/within? b))
      (is (= (mem/empty-usage) (mem/usage b)))))

  (testing "each accounting category starts at zero"
    (let [b (mem/book 1024)]
      (doseq [c mem/categories]
        (is (= 0 (mem/current b c))))))

  (testing "an unbounded book has nil cap and nil remaining"
    (let [b (mem/book nil)]
      (is (nil? (mem/cap b)))
      (is (nil? (mem/remaining b)))
      (is (mem/within? b)))))


(deftest charge-accounts-every-category
  (testing "each category is charged independently and summed into total"
    (let [b (reduce (fn [b [c n]] (charged b c n))
                    (mem/book 10000)
                    [[:objects 10]
                     [:env 20]
                     [:closures 30]
                     [:continuations 40]
                     [:collections 50]
                     [:stream-buffers 60]
                     [:host-calls 70]
                     [:other 80]])]
      (is (= 360 (mem/total b)))
      (is (= 10 (mem/current b :objects)))
      (is (= 80 (mem/current b :other)))
      (is (= 50 (mem/current b :collections)))
      (is (= 9640 (mem/remaining b)))
      (is (mem/charged? b :stream-buffers 60))
      (is (not (mem/charged? b :stream-buffers 61)))))

  (testing "a ledger entry is recorded for a keyed charge"
    (let [b (charged (mem/book 1024) [:stream-buffers :stdout] 128)]
      (is (= [{:category :stream-buffers :key :stdout :bytes 128}]
             (mem/entries b)))
      (is (= 128 (mem/current b :stream-buffers)))))

  (testing "a charge of zero bytes succeeds and leaves the ledger unchanged"
    (let [b (mem/book 10)
          r (mem/charge b :objects 0)]
      (is (= :ok (:status r)))
      (is (= 0 (mem/total (:book r)))))))


(deftest charge-over-cap-is-denied
  (testing "a charge that would exceed the cap returns a structured denial"
    (let [b (charged (mem/book 100) :objects 60)
          r (mem/charge b :objects 50)]
      (is (= :denied (:status r)))
      (is (= :over-cap (get-in r [:error :reason])))
      (is (= :memory (get-in r [:error :yin.box/error])))
      (is (= 50 (get-in r [:error :requested])))
      (is (= 100 (get-in r [:error :cap])))
      (is (= 60 (get-in r [:error :used])))
      (is (= 40 (get-in r [:error :remaining])))
      (is (= 40 (:remaining r)))
      ;; the original book is returned untouched — the cap is enforced via the
      ;; returned book, not by mutating state
      (is (identical? b (:book r)))
      (is (= 60 (mem/total (:book r))))))

  (testing "a charge exactly to the cap is allowed"
    (let [b (charged (mem/book 100) :objects 60)
          r (mem/charge b :objects 40)]
      (is (= :ok (:status r)))
      (is (= 100 (mem/total (:book r))))
      (is (= 0 (mem/remaining (:book r))))
      (is (mem/within? (:book r)))))

  (testing "the cap is shared across categories, not per category"
    (let [b (charged (mem/book 100) :objects 90)
          r (mem/charge b :collections 20)]
      (is (= :denied (:status r)))
      (is (= :over-cap (get-in r [:error :reason])))))

  (testing "an unbounded book never denies"
    (let [b (charged (mem/book nil) :objects 1000000)]
      (is (= :ok (:status (mem/charge b :objects 1000000)))))))


(deftest release-returns-bytes
  (testing "releasing frees bytes for a later charge"
    (let [b (charged (mem/book 100) :objects 60)
          b (charged b :collections 40)
          r (mem/release b :objects 50)]
      (is (= :ok (:status r)))
      (is (= 10 (mem/current (:book r) :objects)))
      (is (= 50 (mem/remaining (:book r))))
      (is (= :ok (:status (mem/charge (:book r) :objects 30))))))

  (testing "over-releasing is a structured denial and leaves the book intact"
    (let [b (charged (mem/book 100) :objects 30)
          r (mem/release b :objects 31)]
      (is (= :denied (:status r)))
      (is (= :over-release (get-in r [:error :reason])))
      (is (= 30 (mem/current (:book r) :objects)))
      (is (= 0 (mem/current (:book r) :other)))))

  (testing "releasing a keyed charge removes its ledger entry"
    (let [b (charged (mem/book 1024) [:stream-buffers :stdout] 128)
          r (mem/release b [:stream-buffers :stdout] 128)]
      (is (= :ok (:status r)))
      (is (= 0 (mem/current (:book r) :stream-buffers)))
      (is (= [] (mem/entries (:book r))))))

  (testing "partial release shrinks a keyed entry rather than dropping it"
    (let [b (charged (mem/book 1024) [:stream-buffers :stdout] 128)
          r (mem/release b [:stream-buffers :stdout] 28)]
      (is (= :ok (:status r)))
      (is (= 100 (mem/current (:book r) :stream-buffers)))
      (is (= [{:category :stream-buffers :key :stdout :bytes 100}]
             (mem/entries (:book r)))))))

(deftest reset-book-clears-ledger-keeps-cap
  (testing "reset-book returns an empty ledger with the same id and cap"
    (let [b (charged (mem/book 512 :box-1) :closures 256)
          r (mem/reset-book b)]
      (is (= :box-1 (:id r)))
      (is (= 512 (mem/cap r)))
      (is (= 0 (mem/total r)))
      (is (= (mem/empty-usage) (mem/usage r))))))


(deftest malformed-input-is-rejected
  (testing "an unknown category is a structured error (never silently charged)"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"unknown memory category"
                          (mem/charge (mem/book 100) :not-a-category 10))))

  (testing "a negative or non-integer byte count is rejected"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"non-negative integer"
                          (mem/charge (mem/book 100) :objects -1)))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"non-negative integer"
                          (mem/charge (mem/book 100) :objects 1.5))))

  (testing "a book cap must be a positive integer or nil"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"positive integer or nil"
                          (mem/book 0)))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"positive integer or nil"
                          (mem/book -5)))))


(deftest summary-reports-the-honest-account
  (testing "summary is plain data describing cap, used, remaining, usage"
    (let [b (-> (mem/book 1000 :box-7)
                (charged :objects 100)
                (charged :continuations 50))
          s (mem/summary b)]
      (is (= :box-7 (:id s)))
      (is (= 1000 (:cap s)))
      (is (= 150 (:used s)))
      (is (= 850 (:remaining s)))
      (is (true? (:within? s)))
      (is (= 100 (get-in s [:usage :objects])))
      (is (= 50 (get-in s [:usage :continuations])))))

  (testing "a book that would exceed its cap is refused, so within? stays true"
    (let [b (charged (mem/book 100) :objects 90)
          r (mem/charge b :host-calls 50)]
      (is (= :denied (:status r)))
      (is (true? (:within? (mem/summary (:book r)))))))

  (testing "the §13 honest note is present and mentions shared structures"
    (is (string? mem/§13-note))
    (is (re-find #"(?i)shared persistent structures" mem/§13-note))
    (is (re-find #"evade" mem/§13-note))))
