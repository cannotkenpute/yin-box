(ns yin.box.schema-test
  "Schema + fact-template acceptance for box declarations (spec §16)."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.schema :as schema]))


(def decl
  {:box/id "abc"
   :box/type :sandbox
   :box/manifest "blake3:deadbeef"
   :box/runtime :yin.vm
   :box/space "space-1"
   :box/lease "lease-1"
   :box/provider :local
   :box/epoch 1
   :box/state :declared})


(deftest attributes-are-the-spec-vocabulary
  (testing "all eleven §16 attribute keywords are defined"
    (is (= #{:box/id :box/type :box/manifest :box/runtime :box/space
             :box/lease :box/provider :box/epoch :box/state
             :box/continuation :box/event-cursor}
           schema/attribute-names))
    (is (= :box/id (:id schema/attributes)))
    (is (= :box/event-cursor (:event-cursor schema/attributes)))))


(deftest fact-shape-and-entity-ids
  (testing "fact is a five-field [e a v t m] vector with m = 0"
    (is (= ["box:abc" :box/state :declared 7 0]
           (schema/fact "box:abc" :box/state :declared {:t 7}))))
  (testing "box-entity and its inverse"
    (is (= "box:abc" (schema/box-entity "abc")))
    (is (= "abc" (schema/entity-box-id "box:abc")))
    (is (nil? (schema/entity-box-id "other:x")))))


(deftest declaration-facts-emits-all-present-attributes
  (let [fs (schema/declaration-facts decl 1)]
    (testing "one fact per present attribute, all at the given tx"
      (is (= 9 (count fs)))
      (is (every? #(and (= 5 (count %)) (= 1 (nth % 3)) (= 0 (nth % 4)))
                  fs))
      (is (= ["box:abc" :box/id "abc" 1 0] (first fs))))
    (testing "the emitted map reads back exactly as declared"
      (is (= {:box/id "abc"
              :box/type :sandbox
              :box/manifest "blake3:deadbeef"
              :box/runtime :yin.vm
              :box/space "space-1"
              :box/lease "lease-1"
              :box/provider :local
              :box/epoch 1
              :box/state :declared}
             (schema/attrs-of fs "box:abc"))))
    (testing "a declaration without :box/id is rejected"
      (is (thrown? clojure.lang.ExceptionInfo
                   (schema/declaration-facts {:box/state :declared}))))))

(deftest tx-counter-is-monotonic-and-derivable
  (let [a (schema/fact "box:abc" :box/state :declared {:t 3})
        b (schema/fact "box:abc" :box/state :running {:t 1})]
    (testing "next-t is (max t) + 1, or 1 when empty"
      (is (= 1 (schema/next-t [])))
      (is (= 4 (schema/next-t [a b]))))
    (testing "facts-of threads a tx counter and reports the next unused tx"
      (let [{:keys [facts next-t]} (schema/facts-of [decl decl])]
        (is (= 18 (count facts)))
        (is (= 3 next-t))
        (is (= [1 2] (vec (distinct (map schema/tx-of facts))))))))
  (testing "facts-of seeded after existing facts starts at next-t"
    (let [prior [(schema/fact "box:abc" :box/epoch 1 {:t 10})]
          {:keys [facts next-t]} (schema/facts-of [decl] prior)]
      (is (= 11 (schema/tx-of (first facts))))
      (is (= 12 next-t)))))

(deftest history-and-declaration-predicate
  (let [old (schema/declaration-facts (assoc decl :box/state :declared) 1)
        new (schema/declaration-facts (assoc decl :box/state :halted) 5)
        all (vec (concat old new))]
    (testing "attrs-of returns the latest value per attribute"
      (is (= :halted (:box/state (schema/attrs-of all "box:abc")))))
    (testing "as-of restricts to facts at or before t"
      (is (= :declared (:box/state (schema/attrs-of (schema/as-of all "box:abc" 3)
                                                    "box:abc"))))
      (is (= 9 (count (schema/as-of all "box:abc" 3)))))
    (testing "declaration? requires a :box/id fact"
      (is (schema/declaration? all "box:abc"))
      (is (not (schema/declaration? all "box:other"))))))
