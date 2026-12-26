(ns yin.box.lease-test
  "Tests for the prototype lease book. `now` is always passed explicitly; no
  test reads a clock. Durations are {unit -> positive-int} facts."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.lease :as lease]))

(def t0 1000000)

(def alice
  "Plain lease: 1s silence window, 10s max tenure."
  {:lease/id "l1" :lease/holder "alice" :lease/resource :res/a
   :lease/duration {:s 1} :lease/max-tenure {:s 10}})

(def cap-spec
  "5s silence window but only 1s max tenure, so the cap always comes first."
  {:lease/id "cap" :lease/holder "alice" :lease/resource :res/cap
   :lease/duration {:s 5} :lease/max-tenure {:s 1}})

(defn- reclaimed-ids [{:keys [reclaimed]}]
  (mapv #(vector (:lease/id %) (:lease/cause %)) reclaimed))

;; ===durations================================================================

(deftest duration-test
  (testing "a duration is a map of unit -> positive int"
    (is (true? (lease/valid-duration? {:s 5})))
    (is (true? (lease/valid-duration? {:s 1 :ms 500})))
    (is (false? (lease/valid-duration? {})))
    (is (false? (lease/valid-duration? {:s 0})))
    (is (false? (lease/valid-duration? {:s -1})))
    (is (false? (lease/valid-duration? {:fortnight 1})))
    (is (false? (lease/valid-duration? 1000))))
  (testing "duration-ms resolves a duration map for arithmetic only"
    (is (= 1000 (lease/duration-ms {:s 1})))
    (is (= 1500 (lease/duration-ms {:s 1 :ms 500})))
    (is (nil? (lease/duration-ms nil)))
    (is (nil? (lease/duration-ms {:s 0}))))
  (testing "duration facts are stored as written, never as resolved ms"
    (let [b (lease/grant {} alice t0)
          l (lease/lease b "l1")]
      (is (= {:s 1} (:lease/duration l)))
      (is (= {:s 10} (:lease/max-tenure l))))))

;; ===grant====================================================================

(deftest grant-test
  (let [b (lease/grant {} alice t0)
        l (lease/lease b "l1")]
    (testing "grant stores the lease under its id with a fresh granted state"
      (is (= "granted" (lease/state b "l1")))
      (is (= "alice" (:lease/holder l)))
      (is (= :res/a (:lease/resource l)))
      (is (= t0 (:lease/granted-at l)))
      (is (= t0 (:lease/renewed-at l)))
      (is (= {:s 1} (:lease/duration l)))
      (is (= {:s 10} (:lease/max-tenure l)))
      (is (nil? (:lease/cause l)))
      (is (nil? (:lease/reclaimed-at l)))
      (is (= ["l1"] (keys (:leases b)))))
    (testing "unknown ids read as nil"
      (is (nil? (lease/lease b "nope")))
      (is (nil? (lease/state b "nope"))))
    (testing "grant is pure: the input book is not mutated"
      (let [base {:leases {}}
            out (lease/grant base alice t0)]
        (is (= {} (:leases base)))
        (is (= ["l1"] (keys (:leases out))))))
    (testing "re-granting an id starts a fresh tenure"
      (let [b2 (-> b
                   (lease/release "l1" "alice" (+ t0 10))
                   (lease/judge (+ t0 20))
                   :book
                   (lease/grant alice (+ t0 30)))
            l2 (lease/lease b2 "l1")]
        (is (= "granted" (lease/state b2 "l1")))
        (is (= (+ t0 30) (:lease/granted-at l2)))
        (is (= (+ t0 30) (:lease/renewed-at l2)))
        (is (nil? (:lease/cause l2)))
        (is (nil? (:lease/reclaimed-at l2)))))))

;; ===renew====================================================================

(deftest renew-conditions-test
  (let [b (lease/grant {} alice t0)]
    (testing "wrong holder cannot renew"
      (is (= b (lease/renew b "l1" "mallory" (+ t0 100)))))
    (testing "unknown id cannot renew"
      (is (= b (lease/renew b "nope" "alice" (+ t0 100)))))
    (testing "the holder renews and only renewed-at moves"
      (let [b' (lease/renew b "l1" "alice" (+ t0 400))]
        (is (= t0 (:lease/granted-at (lease/lease b' "l1"))))
        (is (= (+ t0 400) (:lease/renewed-at (lease/lease b' "l1"))))
        (is (= "granted" (lease/state b' "l1")))))
    (testing "released and reclaimed leases cannot be renewed"
      (let [released (lease/release b "l1" "alice" (+ t0 100))]
        (is (= released (lease/renew released "l1" "alice" (+ t0 200)))))
      (let [dead (:book (lease/judge b (+ t0 2000)))]
        (is (= "reclaimed" (lease/state dead "l1")))
        (is (= dead (lease/renew dead "l1" "alice" (+ t0 2100))))))))

(deftest renewal-resets-silence-window
  (let [b (lease/grant {} alice t0)
        renewed (lease/renew b "l1" "alice" (+ t0 900))]
    (testing "the lease would have gone silent at t0+1001 without renewal"
      (is (= [["l1" :silence]] (reclaimed-ids (lease/judge b (+ t0 1001))))))
    (testing "after renewal at t0+900 the window restarts at t0+900"
      (let [r (lease/judge renewed (+ t0 1500))]
        (is (= [] (:reclaimed r)))
        (is (= renewed (:book r))))
      ;; exactly duration after renewal is not yet silent (> is strict)
      (is (= [] (:reclaimed (lease/judge renewed (+ t0 1900)))))
      ;; one ms later it is
      (let [{:keys [book]} (lease/judge renewed (+ t0 1901))]
        (is (= "reclaimed" (lease/state book "l1")))
        (is (= :silence (:lease/cause (lease/lease book "l1"))))
        (is (= (+ t0 1901) (:lease/reclaimed-at (lease/lease book "l1"))))))
    (testing "repeated renewals keep pushing the deadline out"
      (let [b' (-> renewed
                   (lease/renew "l1" "alice" (+ t0 1800))
                   (lease/renew "l1" "alice" (+ t0 2700)))]
        (is (= [] (:reclaimed (lease/judge b' (+ t0 3700)))))
        (is (= [["l1" :silence]] (reclaimed-ids (lease/judge b' (+ t0 3701)))))))))

(deftest silence-after-duration-test
  (let [b (lease/grant {} alice t0)]
    (testing "at exactly duration the lease is still granted (strict >)"
      (is (= [] (:reclaimed (lease/judge b (+ t0 1000)))))
      (is (= "granted" (lease/state b "l1"))))
    (testing "one millisecond past the window -> :silence"
      (let [{:keys [book reclaimed]} (lease/judge b (+ t0 1001))]
        (is (= [{:lease/id "l1" :lease/cause :silence}] reclaimed))
        (is (= "reclaimed" (lease/state book "l1")))
        (is (= :silence (:lease/cause (lease/lease book "l1"))))
        (is (= (+ t0 1001) (:lease/reclaimed-at (lease/lease book "l1"))))))
    (testing "far past the window it is still just :silence"
      (is (= [["l1" :silence]] (reclaimed-ids (lease/judge b (+ t0 5000))))))
    (testing "a lease with no duration never goes silent (only cap can kill it)"
      (let [b' (lease/grant {} {:lease/id "n" :lease/holder "alice"
                                :lease/resource :res/n
                                :lease/max-tenure {:s 10}} t0)]
        (is (= [] (:reclaimed (lease/judge b' (+ t0 9000)))))))))

;; ===cap======================================================================

(deftest cap-beats-renewal-test
  (let [b (lease/grant {} cap-spec t0)]
    (testing "renewal at the cap boundary (now - granted-at == max-tenure) is refused"
      (let [b1 (lease/renew b "cap" "alice" (+ t0 1000))]
        (is (= b b1))
        (is (= t0 (:lease/renewed-at (lease/lease b1 "cap"))))))
    (testing "a renewal before the cap still cannot save the lease past the cap"
      (let [b2 (lease/renew b "cap" "alice" (+ t0 999))
            {:keys [book reclaimed]} (lease/judge b2 (+ t0 1000))]
        (is (= (+ t0 999) (:lease/renewed-at (lease/lease b2 "cap"))))
        ;; silence window (5s) has not elapsed; cap has
        (is (= [{:lease/id "cap" :lease/cause :cap}] reclaimed))
        (is (= "reclaimed" (lease/state book "cap")))
        (is (= :cap (:lease/cause (lease/lease book "cap"))))))
    (testing "many renewals do not extend max tenure"
      (let [b' (reduce (fn [bk t] (lease/renew bk "cap" "alice" (+ t0 t)))
                       b [100 500 900 999])]
        (is (= (+ t0 999) (:lease/renewed-at (lease/lease b' "cap"))))
        (is (= [["cap" :cap]] (reclaimed-ids (lease/judge b' (+ t0 1000)))))))
    (testing "before the cap, with silence still inside its window, nothing happens"
      (is (= [] (:reclaimed (lease/judge b (+ t0 999))))))
    (testing "renewal after the cap is refused even if the lease was silent first"
      (is (= b (lease/renew b "cap" "alice" (+ t0 1001)))))))

;; ===release and reclaim-the-record===========================================

(deftest release-test
  (let [b (lease/grant {} alice t0)]
    (testing "wrong holder cannot release"
      (is (= b (lease/release b "l1" "mallory" (+ t0 100)))))
    (testing "release moves the lease to pending reclaim with cause :release"
      (let [b' (lease/release b "l1" "alice" (+ t0 300))
            l (lease/lease b' "l1")]
        (is (= "released" (lease/state b' "l1")))
        (is (= :release (:lease/cause l)))
        (is (= (+ t0 300) (:lease/released-at l)))
        (testing "a pending-reclaim lease keeps its cause"
          (is (= :release (:lease/cause (lease/lease b' "l1")))
              "no operation recomputes the cause while pending")
          (let [{:keys [book reclaimed]} (lease/judge b' (+ t0 500))]
            (is (= [{:lease/id "l1" :lease/cause :release}] reclaimed))
            (is (= "reclaimed" (lease/state book "l1")))
            (is (= :release (:lease/cause (lease/lease book "l1"))))
            (is (= (+ t0 500) (:lease/reclaimed-at (lease/lease book "l1"))))))))
    (testing "releasing twice is a no-op"
      (let [b' (lease/release b "l1" "alice" (+ t0 300))]
        (is (= b' (lease/release b' "l1" "alice" (+ t0 400))))))
    (testing "a reclaimed lease cannot be released again"
      (let [dead (:book (lease/judge b (+ t0 2000)))]
        (is (= dead (lease/release dead "l1" "alice" (+ t0 2100))))))))

(deftest reclaim-frees-resource-never-record
  (testing "reclaim marks the record and leaves the record and resource in the book"
    (let [b (lease/grant {} alice t0)
          {:keys [book reclaimed]} (lease/judge b (+ t0 2000))
          l (lease/lease book "l1")]
      (is (= [{:lease/id "l1" :lease/cause :silence}] reclaimed))
      (is (some? l) "the lease record is not deleted")
      (is (= :res/a (:lease/resource l)) "the resource key is retained")
      (is (= "reclaimed" (:lease/state l)))
      (is (= (count (:leases b)) (count (:leases book)))
          "the book keeps the same number of records"))))

(deftest release-beats-cap-test
  (let [b (lease/grant {} cap-spec t0)]
    (testing "released exactly at the cap is reclaimed as :release, not :cap"
      (let [b' (lease/release b "cap" "alice" (+ t0 1000))
            {:keys [book reclaimed]} (lease/judge b' (+ t0 1000))]
        (is (= [{:lease/id "cap" :lease/cause :release}] reclaimed))
        (is (= :release (:lease/cause (lease/lease book "cap"))))))
    (testing "released after the cap was already exceeded: still :release"
      (let [b' (lease/release b "cap" "alice" (+ t0 5000))]
        (is (= [["cap" :release]] (reclaimed-ids (lease/judge b' (+ t0 5000)))))))
    (testing "release also outranks a policy that would fire"
      (let [b' (lease/grant {} (assoc cap-spec :lease/policy (fn [_ _] true)) t0)
            b' (lease/release b' "cap" "alice" (+ t0 100))
            {:keys [book reclaimed]} (lease/judge b' (+ t0 1000))]
        (is (= [{:lease/id "cap" :lease/cause :release}] reclaimed))
        (is (= :release (:lease/cause (lease/lease book "cap"))))))))

;; ===policy===================================================================

(deftest policy-test
  (let [policy (fn [_l now] (>= now (+ t0 300)))
        b (lease/grant {} (assoc alice :lease/policy policy) t0)]
    (testing "nothing happens before the policy fires"
      (is (= [] (:reclaimed (lease/judge b (+ t0 299))))))
    (testing "the policy fn gets (lease, now) and reclaims with :policy"
      (let [{:keys [book reclaimed]} (lease/judge b (+ t0 300))]
        (is (= [{:lease/id "l1" :lease/cause :policy}] reclaimed))
        (is (= "reclaimed" (lease/state book "l1")))
        (is (= :policy (:lease/cause (lease/lease book "l1"))))))
    (testing "policy beats silence (a silent lease with a true policy is :policy)"
      (let [b' (lease/grant {} (assoc alice :lease/duration {:ms 100}
                                       :lease/policy policy) t0)]
        ;; at t0+150 the lease is silent but the policy is still false -> :silence
        (is (= [["l1" :silence]] (reclaimed-ids (lease/judge b' (+ t0 150)))))
        ;; at t0+300 both hold -> :policy wins
        (is (= [["l1" :policy]] (reclaimed-ids (lease/judge b' (+ t0 300)))))))
    (testing "policy is checked with the lease map so it can inspect fields"
      (let [b' (lease/grant {} (assoc alice
                                       :lease/policy (fn [l _] (= "x" (:lease/holder l))))
                              t0)]
        (is (= [] (:reclaimed (lease/judge b' (+ t0 500)))))))
    (testing "the policy fn is kept across renew"
      (let [b' (lease/renew b "l1" "alice" (+ t0 100))]
        (is (fn? (:lease/policy (lease/lease b' "l1"))))))))

(deftest cap-beats-policy-test
  (let [b (lease/grant {} (assoc cap-spec :lease/policy (fn [_ _] true)) t0)
        {:keys [book reclaimed]} (lease/judge b (+ t0 1000))]
    (is (= [{:lease/id "cap" :lease/cause :cap}] reclaimed))
    (is (= :cap (:lease/cause (lease/lease book "cap"))))))

;; ===idempotence==============================================================

(deftest never-reclaimed-twice-test
  (let [b (lease/grant {} alice t0)
        r1 (lease/judge b (+ t0 2000))
        r2 (lease/judge (:book r1) (+ t0 3000))
        r3 (lease/judge (:book r2) (+ t0 999999))]
    (testing "the first judge reclaims once"
      (is (= [{:lease/id "l1" :lease/cause :silence}] (:reclaimed r1)))
      (is (= "reclaimed" (lease/state (:book r1) "l1")))
      (is (= (+ t0 2000) (:lease/reclaimed-at (lease/lease (:book r1) "l1")))))
    (testing "later judges reclaim nothing and leave the book alone"
      (is (= [] (:reclaimed r2)))
      (is (= (:book r1) (:book r2)))
      (is (= [] (:reclaimed r3)))
      (is (= (:book r1) (:book r3)))
      (is (= (+ t0 2000) (:lease/reclaimed-at (lease/lease (:book r3) "l1")))))))

(deftest already-reclaimed-keeps-cause-test
  (testing "a :cap-reclaimed lease stays :cap even when silence/policy follow"
    (let [b (lease/grant {} (assoc cap-spec :lease/policy (fn [_ _] true)) t0)
          r1 (lease/judge b (+ t0 1000))
          l1 (lease/lease (:book r1) "cap")
          r2 (lease/judge (:book r1) (+ t0 6000))]
      (is (= :cap (:lease/cause l1)))
      (is (= [] (:reclaimed r2)))
      (is (= l1 (lease/lease (:book r2) "cap")))
      (is (= (+ t0 1000) (:lease/reclaimed-at (lease/lease (:book r2) "cap"))))))
  (testing "a :policy-reclaimed lease stays :policy after the policy stops firing"
    (let [flag (atom true)
          b (lease/grant {} (assoc alice :lease/policy (fn [_ _] @flag)) t0)
          r1 (lease/judge b (+ t0 100))
          _ (reset! flag false)
          r2 (lease/judge (:book r1) (+ t0 5000))]
      (is (= [{:lease/id "l1" :lease/cause :policy}] (:reclaimed r1)))
      (is (= [] (:reclaimed r2)))
      (is (= :policy (:lease/cause (lease/lease (:book r2) "l1"))))
      (is (= (+ t0 100) (:lease/reclaimed-at (lease/lease (:book r2) "l1"))))))
  (testing "a :release-reclaimed lease stays :release"
    (let [b (-> (lease/grant {} cap-spec t0)
                (lease/release "cap" "alice" (+ t0 100)))
          r1 (lease/judge b (+ t0 100))
          r2 (lease/judge (:book r1) (+ t0 9000))]
      (is (= [{:lease/id "cap" :lease/cause :release}] (:reclaimed r1)))
      (is (= [] (:reclaimed r2)))
      (is (= :release (:lease/cause (lease/lease (:book r2) "cap")))))))

;; ===multi-lease and no-clock=================================================

(deftest judge-multiple-leases-test
  (let [b (-> {}
              (lease/grant {:lease/id "silent" :lease/holder "a" :lease/resource :r1
                            :lease/duration {:ms 100} :lease/max-tenure {:s 10}} t0)
              (lease/grant {:lease/id "capped" :lease/holder "a" :lease/resource :r2
                            :lease/duration {:s 10} :lease/max-tenure {:ms 100}} t0)
              (lease/grant {:lease/id "alive" :lease/holder "a" :lease/resource :r3
                            :lease/duration {:s 10} :lease/max-tenure {:s 10}} t0)
              (lease/grant {:lease/id "gone" :lease/holder "a" :lease/resource :r4
                            :lease/duration {:s 10} :lease/max-tenure {:s 10}} t0)
              (lease/release "gone" "a" (+ t0 50)))
        before b
        {:keys [book reclaimed]} (lease/judge b (+ t0 500))]
    (testing "every dead lease is reclaimed with its own cause, sorted by id"
      (is (= [{:lease/id "capped" :lease/cause :cap}
              {:lease/id "gone" :lease/cause :release}
              {:lease/id "silent" :lease/cause :silence}]
             reclaimed)))
    (testing "the live lease is untouched"
      (is (= "granted" (lease/state book "alive")))
      (is (= (lease/lease b "alive") (lease/lease book "alive"))))
    (testing "only dead leases change; the input book is not mutated"
      (is (= "granted" (lease/state before "silent")))
      (is (= 4 (count (:leases before))))
      (is (= 4 (count (:leases book)))))
    (testing "judge is deterministic: same book, same now, same answer"
      (is (= {:book book :reclaimed reclaimed} (lease/judge b (+ t0 500)))))
    (testing "a second judge reclaims nothing"
      (is (= [] (:reclaimed (lease/judge book (+ t0 5000))))))))

(deftest no-clock-test
  (testing "judge depends only on the `now` argument, not on wall-clock time"
    (let [b (lease/grant {} alice t0)]
      ;; t0 is far in the past relative to the real clock; if judge read a clock
      ;; the lease would already be silent. It must stay granted at t0.
      (is (= [] (:reclaimed (lease/judge b t0))))
      (is (= [] (:reclaimed (lease/judge b (+ t0 500)))))
      (is (= [["l1" :silence]] (reclaimed-ids (lease/judge b (+ t0 5000)))))))
  (testing "a lease granted at any far-future now is judged relative to that now"
    (let [far 99999999999
          b (lease/grant {} alice far)]
      (is (= [] (:reclaimed (lease/judge b far))))
      (is (= [["l1" :silence]] (reclaimed-ids (lease/judge b (+ far 1001))))))))
