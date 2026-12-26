(ns yin.box.facts-test
  "Acceptance for yin.box.facts: d5 tuple facts, append/tx/lookup/query.
  Every assertion here was verified by running the read-only test runner."
  (:require [clojure.test :refer [deftest is testing]]
            [dao.db :as db]
            [yin.box.facts :as f]))

(defn- sample
  "Small log: one box entity (1000) with two artifacts (1001, 1002)."
  []
  (let [facts (f/tx [] [[1000 :yin.box/kind "box"]
                        [1000 :yin.box/key "alpha"]
                        [1000 :yin.box/status "open"]
                        [1001 :yin.box/kind "artifact"]
                        [1001 :file/path "main.py"]
                        [1001 :file/source "def f(x): return x + 1"]
                        [1002 :yin.box/kind "artifact"]
                        [1002 :file/path "util.py"]])]
    ;; 1000 becomes closed later; 1001's source is edited later
    (-> facts
        (f/append 1000 :yin.box/status "closed")
        (f/append 1001 :file/source "def f(x): return x + 10"))))

;; ===... constructors and validators

(deftest fact-shape-and-accessors
  (let [x (f/fact 1000 :yin.box/key "alpha" 1)]
    (is (= [1000 :yin.box/key "alpha" 1 0] x))
    (is (vector? x))
    (is (= 5 (count x)))
    (is (= 1000 (f/e x)))
    (is (= :yin.box/key (f/a x)))
    (is (= "alpha" (f/v x)))
    (is (= 1 (f/t x)))
    (is (= 0 (f/m x)))
    (is (= [1000 :yin.box/key "alpha" 1 7] (f/fact 1000 :yin.box/key "alpha" 1 7))
        "metadata is passable explicitly")))

(deftest fact?-predicate
  (is (true? (f/fact? (f/fact 1000 :yin.box/key "alpha" 1))))
  (is (true? (f/fact? [1000 :yin.box/key "alpha" 7 0])))
  (is (false? (f/fact? nil)))
  (is (false? (f/fact? :yin.box/key)))
  (is (false? (f/fact? [1000 :yin.box/key "alpha"])))
  (is (false? (f/fact? [1000 :yin.box/key "alpha" 1 0 99])))
  (is (false? (f/fact? ["1000" :yin.box/key "alpha" 1 0])))
  (is (false? (f/fact? [1000 "yin.box/key" "alpha" 1 0])))
  (is (false? (f/fact? [1000 :yin.box/key "alpha" "1" 0]))))

(deftest validity-and-validate
  (is (true? (f/valid-fact? (f/fact 1000 :yin.box/key "alpha" 1))))
  (is (false? (f/valid-fact? (f/fact -1 :yin.box/key "alpha" 1)))
      "negative entity ids are tempids in dao.db, so not valid here")
  (is (false? (f/valid-fact? [1000 :yin.box/key "alpha"])))
  (is (true? (f/valid-facts? (sample))))
  (is (true? (f/valid-facts? [])) "every? on empty is vacuously true")
  (is (false? (f/valid-facts? [[1000 :a 1]])) "malformed tuple is not a valid log")
  (is (false? (f/valid-facts? :nope)))
  (is (= [] (f/validate (sample))))
  (is (= [] (f/validate [])))
  (is (= 3 (count (f/validate [[1000 :a 1]
                               ["bad" :a 1]
                               [1000 :a 1 2 0 9]])))
      "validate reports one reason per bad element")
  (is (= 1 (count (f/validate (f/append [] -5 :a 1))))
      "negative entity id is reported")
  (is (= 1 (count (f/validate :not-a-collection)))))

;; ===... empty log baselines

(deftest empty-log-baselines
  (is (= [] (f/as-of [] 100)))
  (is (= 1 (f/next-t [])))
  (is (= 1000 (f/next-eid [])))
  (is (nil? (f/lookup [] 1000 :yin.box/key)))
  (is (= [] (f/lookup-all [] 1000 :yin.box/key)))
  (is (= {} (f/entity [] 1000)))
  (is (= [] (f/by-attr [] :yin.box/key)))
  (is (true? (f/fact? (first (f/append [] 1000 :yin.box/key "alpha")))))
  (is (= #{} (f/query [] '[:find ?e :where [?e :yin.box/key ?v]])) "empty db, no matches")
  (is (= #{} (f/query [] '[:find ?e :where [?e :yin.box/kind _ ?t]]))))

;; ===... t and eid allocation

(deftest t-is-monotonic
  (let [facts (sample)
        ts (mapv f/t facts)]
    (is (= (range 1 (inc (count facts))) ts))
    (is (apply < ts) "t strictly increases on append")
    (is (= (inc (apply max ts)) (f/next-t facts)))))

(deftest append-is-append-only
  (let [f0 []
        f1 (f/append f0 1000 :yin.box/key "alpha")
        f2 (f/append f1 1000 :yin.box/owner "me")]
    (is (= [] f0) "original empty vector untouched")
    (is (= 1 (count f1)))
    (is (= 2 (count f2)))
    (is (= [1000 :yin.box/key "alpha" 1 0] (first f2)))
    (is (= [1000 :yin.box/owner "me" 2 0] (second f2)))
    (is (= (f/next-t f1) 2))))

(deftest tx-assigns-own-t-per-triple
  (let [facts (f/tx [] [[1000 :yin.box/kind "box"]
                        [1000 :yin.box/key "alpha"]
                        [1000 :yin.box/key "beta"]])]
    (is (= 3 (count facts)))
    (is (= [1 2 3] (mapv f/t facts)))
    (is (every? f/fact? facts))
    (is (= "beta" (f/lookup facts 1000 :yin.box/key)))
    (is (= ["alpha" "beta"] (f/lookup-all facts 1000 :yin.box/key)))
    (testing "tx appends after existing facts without rewriting them"
      (let [more (f/tx facts [[1001 :yin.box/kind "artifact"]])]
        (is (= 4 (count more)))
        (is (= facts (subvec more 0 3)))
        (is (= 4 (f/t (last more))))))))

(deftest next-eid-is-max-plus-one
  (is (= 1000 (f/next-eid [])))
  (is (= 1001 (f/next-eid (f/append [] 1000 :yin.box/key "alpha"))))
  (is (= 1003 (f/next-eid (sample))))
  (is (= 1002 (f/next-eid (f/append (f/append [] 1001 :x 1) 1000 :x 2)))))

;; ===... reads

(deftest lookup-latest-wins
  (let [facts (sample)]
    (is (= "closed" (f/lookup facts 1000 :yin.box/status)))
    (is (= "box" (f/lookup facts 1000 :yin.box/kind)))
    (is (= "def f(x): return x + 10" (f/lookup facts 1001 :file/source)))
    (is (nil? (f/lookup facts 1000 :file/path)))
    (is (nil? (f/lookup facts 9999 :yin.box/key)))
    (testing "value order, not just last-appended, decides (out-of-order t)"
      (let [weird [(f/fact 1000 :yin.box/status "later" 9)
                   (f/fact 1000 :yin.box/status "earlier" 2)]]
        (is (= "later" (f/lookup weird 1000 :yin.box/status)))))))

(deftest lookup-all-in-t-order
  (let [facts (sample)]
    (is (= ["open" "closed"] (f/lookup-all facts 1000 :yin.box/status)))
    (is (= ["def f(x): return x + 1" "def f(x): return x + 10"]
           (f/lookup-all facts 1001 :file/source)))
    (is (= [] (f/lookup-all facts 1000 :file/path)))))

(deftest entity-latest-per-attr
  (let [facts (sample)]
    (is (= {:yin.box/kind "box" :yin.box/key "alpha" :yin.box/status "closed"}
           (f/entity facts 1000)))
    (is (= {:yin.box/kind "artifact"
            :file/path "main.py"
            :file/source "def f(x): return x + 10"}
           (f/entity facts 1001)))
    (is (= {:yin.box/kind "artifact" :file/path "util.py"} (f/entity facts 1002)))
    (is (= {} (f/entity facts 12345)))))

(deftest by-attr-returns-t-ordered-maps
  (let [facts (sample)
        statuses (f/by-attr facts :yin.box/status)]
    (is (= [{:e 1000 :a :yin.box/status :v "open" :t 3}
            {:e 1000 :a :yin.box/status :v "closed" :t 9}]
           statuses))
    (is (= [1 4 7] (mapv :t (f/by-attr facts :yin.box/kind))) "filtered view keeps t order")
    (is (= 3 (count (f/by-attr facts :yin.box/kind))))
    (is (= [] (f/by-attr facts :no/such-attr)))))

(deftest as-of-filters-by-t
  (let [facts (sample)]
    (is (= [] (f/as-of facts 0)))
    (is (= facts (f/as-of facts (f/next-t facts))) "as-of after the end is the whole log")
    (is (= facts (f/as-of facts 1000000)))
    (testing "as-of t=3 sees the original status, not the later one"
      (let [then (f/as-of facts 3)]
        (is (= 3 (count then)))
        (is (= "open" (f/lookup then 1000 :yin.box/status)))
        (is (= {} (f/entity then 1001)))))
    (testing "as-of rescinding the later source edit"
      (let [then (f/as-of facts 7)]
        (is (= "def f(x): return x + 1" (f/lookup then 1001 :file/source)))
        (is (= "open" (f/lookup then 1000 :yin.box/status)))))))

;; ===... dao.db bridge

(deftest to-db-is-a-dao-db
  (let [facts (sample)
        db (f/to-db facts)]
    (is (some? db))
    (is (= #{[1000 "alpha"]}
           (f/query facts '[:find ?e ?v :where [?e :yin.box/key ?v]])))
    (testing "dao.db sees latest value per attribute"
      (is (= #{["closed"]}
             (f/query facts '[:find ?s :where [1000 :yin.box/status ?s]])))
      (is (= "closed" (:yin.box/status (db/entity-attrs db 1000))))
      (is (= "closed" (:yin.box/status (db/entity db 1000))))
      (is (contains? (db/q '[:find ?e :where [?e :yin.box/kind "box"]] db) [1000])))
    (testing "string entity ids are rejected with a clear error"
      (let [bad (f/append [] "box-1" :yin.box/key "alpha")]
        (is (thrown-with-msg?
              clojure.lang.ExceptionInfo
              #"non-negative numeric entity ids"
              (f/to-db bad)))))))

(deftest query-returns-set-of-tuples
  (let [facts (sample)]
    (is (= #{[1000 "box"] [1001 "artifact"] [1002 "artifact"]}
           (f/query facts '[:find ?e ?k :where [?e :yin.box/kind ?k]])))
    (testing "joins across attributes (only entities that have both)"
      (is (= #{[1001 "main.py"] [1002 "util.py"]}
             (f/query facts '[:find ?e ?p :where
                              [?e :yin.box/kind "artifact"]
                              [?e :file/path ?p]])))
      (is (= #{}
             (f/query facts '[:find ?p :where
                              [?e :yin.box/kind "artifact"]
                              [?e :yin.box/status ?s]
                              [?e :file/path ?p]]))
          "no status on artifact entities, so inner join yields nothing"))
    (testing "constants and attribute-only patterns"
      (is (= #{[1000]}
             (f/query facts '[:find ?e :where [?e :yin.box/key "alpha"]])))
      (is (= 3 (count (f/query facts '[:find ?e ?t :where [?e :yin.box/kind _ ?t]])))
          "3 entities have :yin.box/kind, one tuple each"))
    (testing ":in scalar input"
      (is (= #{[1001]}
             (f/query facts '[:find ?e :in $ ?p :where [?e :file/path ?p]] "main.py")))
      (is (= #{}
             (f/query facts '[:find ?e :in $ ?p :where [?e :file/path ?p]] "nope.py"))))
    (testing "set input"
      (is (= #{["main.py"] ["util.py"]}
             (f/query facts '[:find ?p :in $ [?p ...] :where [?e :file/path ?p]]
                     ["main.py" "util.py" "missing.py"]))))
    (testing "query on an as-of view sees historical values"
      (let [then (f/as-of facts 6)]
        (is (= #{["open"]}
               (f/query then '[:find ?s :where [1000 :yin.box/status ?s]])))
        (is (= #{["def f(x): return x + 1"]}
               (f/query then '[:find ?s :where [1001 :file/source ?s]])))))
    (testing "result is a plain set"
      (is (set? (f/query facts '[:find ?e :where [?e :yin.box/key ?v]]))))))

(deftest query-handles-richer-values
  (testing "vectors and sets survive the round trip through dao.db"
    (let [facts (-> (f/tx [] [[1000 :yin.box/kind "box"]
                              [1010 :yin.box/kind "artifact"]
                              [1010 :file/ast-datoms [[1 :lit 42 0 0] [1 :var "x" 0 0]]]
                              [1020 :yin.box/kind "token"]
                              [1020 :token/caps #{:box/read :box/eval}]])
                    (f/append 1010 :file/ast-hash "sha256:abc"))]
      (is (= #{[[[1 :lit 42 0 0] [1 :var "x" 0 0]]]}
             (f/query facts '[:find ?d :where [1010 :file/ast-datoms ?d]])))
      (is (= #{[#{:box/read :box/eval}]}
             (f/query facts '[:find ?c :where [1020 :token/caps ?c]])))
      (is (= "sha256:abc" (f/lookup facts 1010 :file/ast-hash))))))

(deftest reads-and-writes-are-non-destructive
  (let [f0 []
        f1 (f/tx f0 [[1000 :yin.box/kind "box"] [1000 :yin.box/key "alpha"]])
        f2 (f/append f1 1000 :yin.box/key "beta")
        snapshot (vec f1)]
    (is (= [] f0) "tx leaves its input untouched")
    (is (= snapshot (vec f1)) "append leaves its input untouched")
    (is (= 2 (count f1)) "the old log still has its own length")
    (is (= 3 (count f2)))
    (is (every? vector? f2) "log entries are plain vectors")
    (is (every? vector? (f/as-of f2 2)) "as-of returns a vector of plain facts")
    (doseq [x f2] (is (f/fact? x)))
    (is (= f2 (vec f2)) "reading (lookup/entity/by-attr/query) does not consume the log")
    (f/lookup f2 1000 :yin.box/key)
    (f/entity f2 1000)
    (f/by-attr f2 :yin.box/kind)
    (f/query f2 '[:find ?e :where [?e :yin.box/kind ?v]])
    (is (= f2 (vec f2)))))

(deftest to-db-preserves-the-log-as-the-authority
  (let [facts (sample)
        db (f/to-db facts)]
    (testing "db is a derived current view; the log keeps all older values"
      (is (= "closed" (:yin.box/status (db/entity db 1000))))
      (is (= ["open" "closed"] (f/lookup-all facts 1000 :yin.box/status)))
      (is (= 10 (count facts))))
    (testing "as-of rebuilds a db from the historical slice"
      (is (= #{["open"]}
             (f/query (f/as-of facts 8) '[:find ?s :where [1000 :yin.box/status ?s]]))))))

(deftest prototype-log-used-like-the-other-modules-will
  (testing "next-eid + next-t driven workflow (box creation + eval facts)"
    (let [f0 []
          e0 (f/next-eid f0)
          f1 (f/tx f0 [[e0 :yin.box/kind "box"]
                       [e0 :yin.box/key "alpha"]
                       [e0 :yin.box/created-at 1700000000000]])
          e1 (f/next-eid f1)
          f2 (f/tx f1 [[e1 :yin.box/kind "eval"]
                       [e1 :eval/source "1 + 2"]
                       [e1 :eval/status "ok"]
                       [e1 :eval/value 3]])
          f3 (f/tx f2 [[e1 :eval/source "1 + 2"]
                       [e0 :yin.box/status "closed"]])]
      (is (= 1000 e0))
      (is (= 1001 e1))
      (is (= 9 (count f3)))
      (is (= "closed" (f/lookup f3 e0 :yin.box/status)))
      (is (= ["1 + 2" "1 + 2"] (f/lookup-all f3 e1 :eval/source)))
      (is (= #{[1001 3]}
             (f/query f3 '[:find ?e ?v :where
                           [?e :eval/status "ok"]
                           [?e :eval/value ?v]])))
      (is (= #{[1000]}
             (f/query f3 '[:find ?e :where [?e :yin.box/status "closed"]])))
      (is (= #{[1000 "alpha" 1001 3]}
             (f/query f3 '[:find ?s ?k ?ev ?val :where
                           [?s :yin.box/key ?k]
                           [?s :yin.box/kind "box"]
                           [?ev :yin.box/kind "eval"]
                           [?ev :eval/value ?val]]))))))
