(ns yin.box.events-test
  "Execution-event stream over real dao.stream ringbuffer transports."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.events :as ev]))

(defn- ident [prefix]
  (str prefix "-" (gensym)))

(deftest append-and-read
  (let [h (ev/create! {:capacity nil :identity (ident "append")})]
    (is (= {:outcome :ok :position 0} (ev/append! h {:event :run/started})))
    (is (= {:outcome :ok :position 1} (ev/append! h {:event :run/halted})))
    (is (= [{:event :run/started} {:event :run/halted}] (ev/to-vector h)))
    (testing "next! walks values without consuming"
      (let [c0 (ev/cursor h)
            r1 (ev/next! h c0)
            r2 (ev/next! h (:cursor r1))]
        (is (= {:outcome :ok :value {:event :run/started} :cursor {:position 1}} r1))
        (is (= {:outcome :ok :value {:event :run/halted} :cursor {:position 2}} r2))
        (is (= {:outcome :blocked} (ev/next! h (:cursor r2))))
        (is (= [{:event :run/started} {:event :run/halted}] (ev/to-vector h))
            "reading never consumes")))))

(deftest multiple-cursors-advance-independently
  (let [h (ev/create! {:capacity nil :identity (ident "cursors")})]
    (doseq [v [10 20 30]] (ev/append! h v))
    (let [c1 (ev/cursor h)
          c2 (ev/cursor h)
          a1 (ev/next! h c1)
          a2 (ev/next! h (:cursor a1))
          b1 (ev/next! h c2)]
      (is (= 10 (:value a1)))
      (is (= 20 (:value a2)))
      (is (= 10 (:value b1)) "second cursor still sees the first value")
      (is (= 30 (:value (ev/next! h (:cursor a2)))))
      (is (= 20 (:value (ev/next! h (:cursor b1)))))
      (is (= [10 20 30] (ev/to-vector h))))))

(deftest capacity-overflow-is-full-and-never-throws
  (testing "default (reject) policy: append answers :full"
    (let [h (ev/create! {:capacity 2 :identity (ident "cap-full")})]
      (is (= {:outcome :ok :position 0} (ev/append! h :x)))
      (is (= {:outcome :ok :position 1} (ev/append! h :y)))
      (is (= {:outcome :full} (ev/append! h :z)))
      (is (= [:x :y] (ev/to-vector h)))
      (is (= :ok (:outcome (ev/next! h (ev/cursor h)))))))

  (testing "evict-oldest policy: overflow evicts and old cursor yields :gap"
    (let [h (ev/create! {:capacity 2
                         :identity (ident "cap-gap")
                         :eviction-policy :evict-oldest})]
      (is (= :ok (:outcome (ev/append! h :x))))
      (is (= :ok (:outcome (ev/append! h :y))))
      (is (= {:outcome :ok :position 2} (ev/append! h :z)))
      (is (= {:outcome :gap} (ev/next! h {:position 0})) "cursor 0 was evicted")
      (is (= {:outcome :ok :value :z :cursor {:position 3}}
             (ev/next! h {:position 2})))
      (is (= [:y :z] (ev/to-vector h))))))

(deftest closed-stream-yields-ended
  (let [h (ev/create! {:capacity nil :identity (ident "closed")})]
    (ev/append! h :a)
    (is (= {:outcome :ok} (ev/close! h)))
    (let [r1 (ev/next! h (ev/cursor h))]
      (is (= {:outcome :ok :value :a :cursor {:position 1}} r1))
      (is (= {:outcome :ended} (ev/next! h (:cursor r1)))))
    (is (= [:a] (ev/to-vector h)) "closed stream keeps its data")
    (testing "append after close never throws"
      (is (= {:outcome :ended} (ev/append! h :b))))))

(deftest closed-empty-stream-yields-ended
  (let [h (ev/create! {:capacity nil :identity (ident "closed-empty")})]
    (ev/close! h)
    (is (= {:outcome :ended} (ev/next! h (ev/cursor h))))
    (is (= [] (ev/to-vector h)))))

(deftest descriptor-is-portable-data-and-attach-resolves
  (let [id (ident "desc")
        h (ev/create! {:capacity nil :identity id})
        d (ev/descriptor h)]
    (is (= {:dao.stream/type :box.event :dao.stream/identity id} d))
    (is (not (record? d)) "descriptor is plain data, no live objects")
    (testing "pr-str / read-string round trip"
      (let [d2 (read-string (pr-str d))
            h2 (ev/attach! d2)]
        (is (= d d2))
        (is (= d (ev/descriptor h2)))
        (is (= {:outcome :ok :position 0} (ev/append! h2 :via-attach))
            "attached handle shares the same live stream")
        (is (= [:via-attach] (ev/to-vector h)))))))

(deftest attach-rejects-unknown-and-foreign-descriptors
  (is (thrown? clojure.lang.ExceptionInfo
               (ev/attach! {:dao.stream/type :box.event
                            :dao.stream/identity (ident "never-registered")})))
  (is (thrown? clojure.lang.ExceptionInfo
               (ev/attach! {:type :ringbuffer :capacity nil})))
  (is (thrown? clojure.lang.ExceptionInfo
               (ev/attach! {:dao.stream/type :ringbuffer
                            :dao.stream/identity "x"}))))

(deftest default-handle-registers-an-identity
  (let [h (ev/create! {:capacity nil})
        d (ev/descriptor h)]
    (is (string? (:dao.stream/identity d)))
    (is (= d (ev/descriptor (ev/attach! d))))
    (is (= {:outcome :ok :position 0} (ev/append! h :ok)))
    (is (= [:ok] (ev/to-vector h)))))
