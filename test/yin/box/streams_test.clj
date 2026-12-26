(ns yin.box.streams-test
  "Acceptance for the virtual-device / stream allocator (spec §26). Every
  assertion runs against the real dao.stream ringbuffer transport."
  (:require
    [clojure.test :refer [deftest is testing]]
    [yin.box.streams :as streams]))

(deftest standard-devices-are-names
  (testing "the nine standard devices are recognized"
    (doseq [d [:stdin :stdout :stderr :display :clock :random :network :inference :events]]
      (is (streams/device-name? d))))
  (testing "an unknown keyword is not a device"
    (is (not (streams/device-name? :printer)))))

(deftest allocate-unknown-device-rejected
  (testing "allocating an unknown device throws and does not touch the registry"
    (let [reg (streams/empty-registry)]
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"unknown virtual device"
                            (streams/allocate reg :smoke-machine {})))
      (is (= {} reg)))))

(deftest allocate-stdout-registers-a-stream
  (testing "allocating stdout yields a plain allocation record in the registry"
    (let [reg (streams/empty-registry)
          [reg1 a] (streams/allocate reg :stdout {})]
      (is (streams/registry? reg1))
      (is (streams/allocation? a))
      (is (= :stdout (:device a)))
      (is (= :yin.box/stream-stdout-1 (:id a)))
      (is (true? (:interface a)))
      (is (some? (:stream a)))
      (is (= a (streams/lookup reg1 (:id a))))
      (is (= #{:stdout} (streams/allocated-devices reg1)))
      (testing "the original registry map was not mutated"
        (is (= {} reg))))))

(deftest stdout-put-and-read-back
  (testing "put! on a stdout allocation is readable back via next"
    (let [[_ a] (streams/allocate (streams/empty-registry) :stdout {})]
      (is (= :ok (:outcome (streams/put! a "hello"))))
      (is (= {:outcome :ok} (select-keys (streams/put! a "world") [:outcome])))
      (testing "first next reads the first value, non-destructively"
        (let [r (streams/next a {:position 0})]
          (is (= "hello" (:ok r)))
          (is (= {:position 1} (:cursor r)))))
      (testing "read-all returns every put value in order"
        (is (= ["hello" "world"] (streams/read-all a))))
      (testing "next past the end is :blocked on an open unbounded stream"
        (is (= :blocked (streams/next a {:position 2})))))))

(deftest bounded-channel-reports-full
  (testing "a small-capacity channel answers :full on overflow"
    (let [[_ a] (streams/allocate (streams/empty-registry) :clock {:capacity 1})]
      (is (= :ok (:outcome (streams/put! a "t1"))))
      (is (= {:outcome :full} (streams/put! a "t2"))))))

(deftest closed-channel-reports-closed
  (testing "after release, put! reports :closed and next reports :end"
    (let [reg (streams/empty-registry)
          [reg1 a] (streams/allocate reg :stderr {})
          _ (streams/put! a "buffered")
          reg2 (streams/release reg1 (:id a))]
      (is (= :closed (:outcome (streams/put! a "after"))))
      (is (= :end (streams/next a {:position 1})))
      (testing "released values remain readable by cursors"
        (is (= ["buffered"] (streams/read-all a))))
      (testing "the id is gone from the registry"
        (is (nil? (streams/lookup reg2 (:id a))))))))

(deftest multiple-allocations-get-unique-ids
  (testing "allocating stdout twice yields two distinct ids and channels"
    (let [reg (streams/empty-registry)
          [reg1 a1] (streams/allocate reg :stdout {})
          [reg2 a2] (streams/allocate reg1 :stdout {})
          _ (streams/put! a1 "one")
          _ (streams/put! a2 "two")]
      (is (not= (:id a1) (:id a2)))
      (is (= ["one"] (streams/read-all a1)))
      (is (= ["two"] (streams/read-all a2)))
      (is (= 2 (count (streams/allocations reg2)))))))

(deftest allocator-atom-lifecycle
  (testing "the atom-based allocator allocates, looks up and releases"
    (let [alloc (streams/new-allocator)
          a (streams/allocate! alloc :events {})]
      (is (= :events (:device a)))
      (is (= a (streams/lookup! alloc (:id a))))
      (is (= :ok (:outcome (streams/put! a {:tick 1}))))
      (is (= [{:tick 1}] (streams/read-all a)))
      (streams/release! alloc (:id a))
      (is (nil? (streams/lookup! alloc (:id a))))
      (testing "unknown device still rejected through the atom"
        (is (thrown-with-msg? clojure.lang.ExceptionInfo #"unknown virtual device"
                              (streams/allocate! alloc :gpu {})))))))

(deftest virtual-device-is-not-physical
  (testing "an allocation records itself as an interface, not a physical device"
    (let [[_ a] (streams/allocate (streams/empty-registry) :network {})]
      (is (true? (:interface a)))
      (is (not (contains? a :host)))
      (is (not (contains? a :device-file))))))
