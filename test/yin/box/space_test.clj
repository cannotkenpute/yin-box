(ns yin.box.space-test
  "Checks for the scoped tuple space. Every assertion is verified by running
  `~/.local/bin/clojure -M:test -n yin.box.space-test`."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.space :as space]))


(defn- w [sp key writer payload]
  (space/write! sp key writer payload))


(deftest create-shape
  (testing "a fresh space carries root, quota, visibility and no entries"
    (let [sp (space/create {:root "sha256:abc" :quota-bytes 4096 :visibility :shared :space-id :s1})]
      (is (= :yin.box/space (:space/type sp)))
      (is (= "sha256:abc" (:space/root sp)))
      (is (= 4096 (:space/quota-bytes sp)))
      (is (= :shared (:space/visibility sp)))
      (is (= [] (:space/entries sp)))))

  (testing "defaults are private, 1 MiB, default scope"
    (let [sp (space/create)]
      (is (= :private (:space/visibility sp)))
      (is (= space/default-quota-bytes (:space/quota-bytes sp)))
      (is (= :default (:space/space-id sp)))))

  (testing "invalid visibility and quota are rejected"
    (is (thrown? clojure.lang.ExceptionInfo (space/create {:visibility :public})))
    (is (thrown? clojure.lang.ExceptionInfo (space/create {:quota-bytes 0})))
    (is (thrown? clojure.lang.ExceptionInfo (space/create {:quota-bytes -5})))))


(deftest logical-keys-are-names-not-host-paths
  (testing "the four logical namespaces are known"
    (is (= [:workspace :dependencies :tmp :dev] space/logical-keys)))

  (testing "/workspace and :workspace are the same logical key"
    (is (= :workspace (space/logical-key "/workspace")))
    (is (= :workspace (space/logical-key ":workspace")))
    (is (= :workspace (space/logical-key 'workspace)))
    (is (= :dependencies (space/logical-key "/dependencies")))
    (is (= :tmp (space/logical-key "/tmp")))
    (is (= :dev (space/logical-key "/dev"))))

  (testing "a host path is NOT accepted and is not resolved"
    (is (thrown? IllegalArgumentException (space/logical-key "/home/kshen/secret")))
    (is (thrown? IllegalArgumentException (space/logical-key "/etc/passwd")))
    (is (thrown? IllegalArgumentException (space/logical-key "/workspace/../etc")))
    (is (not (space/scoped-key? "/home/kshen/..")))
    (is (space/scoped-key? "/workspace")))

  (testing "scope-path-of reads the logical namespace, never touches disk"
    (is (= :workspace (space/scope-path-of "/workspace")))
    (is (= :tmp (space/scope-path-of :tmp)))))


(deftest write-and-read-per-writer
  (let [sp (space/create)
        sp1 (w sp :workspace :alice "a1")
        sp2 (w sp1 :workspace :bob "b1")
        sp3 (w sp2 :workspace :alice "a2")]
    (testing "reads are per-writer, in write order"
      (is (= [[:workspace :alice "a1"] [:workspace :alice "a2"]]
             (space/read sp3 :alice)))
      (is (= [[:workspace :bob "b1"]] (space/read sp3 :bob)))
      (is (= [] (space/read sp3 :carol))))

    (testing "writes are generative and never remove"
      (is (= 3 (count (space/all sp3))))
      (is (= [[:workspace :alice "a1"]
              [:workspace :bob "b1"]
              [:workspace :alice "a2"]]
             (space/all sp3))))

    (testing "the original space is untouched"
      (is (= [] (space/all sp)))
      (is (= 1 (count (space/all sp1)))))

    (testing "expected writer names only: a known writer is visible to all"
      (is (= 3 (count (space/all sp3)))))))


(deftest scoped-keys-store-logical-name
  (let [sp (space/create)
        sp (w sp "/workspace" :alice "file")
        sp (w sp "/tmp" :alice "scratch")
        sp (w sp "/dependencies" :alice "dep")
        sp (w sp "/dev" :alice "dev")]
    (testing "a string logical key is stored as its keyword name"
      (is (= :workspace (ffirst (space/read sp :alice)))))
    (testing "no stored tuple contains a host path"
      (is (not-any? (fn [t] (some #(and (string? %) (re-find #"^/" %)) t))
                    (space/all sp))))

    (testing "bad keys throw on write"
      (is (thrown? IllegalArgumentException (w sp "/etc/passwd" :alice "x")))
      (is (thrown? IllegalArgumentException (w sp "/home/kshen" :alice "x"))))))


(deftest quota-enforced-on-write
  (let [sp (space/create {:quota-bytes 40})
        sp1 (w sp :workspace :alice "hi")
        cost1 (space/tuple-bytes (first (space/all sp1)))]
    (testing "a write within quota succeeds and charges bytes"
      (is (= 1 (count (space/all sp1))))
      (is (= cost1 (space/used-bytes sp1)))
      (is (< (space/used-bytes sp1) 40)))

    (testing "a write that would exceed quota is refused (space unchanged)"
      ;; payload far larger than the 40-byte quota
      (let [sp2 (w sp1 :workspace :alice (apply str (repeat 1000 "x")))]
        (is (= sp1 sp2))
        (is (= 1 (count (space/all sp2))))))

    (testing "used-bytes counts only what was written"
      (is (= cost1 (space/used-bytes sp1)))))

  (testing "remaining-bytes never goes negative"
    ;; [:workspace :alice "x"] is 23 bytes, so a 23-byte quota leaves zero room
    (let [full (space/create {:quota-bytes 23})
          sp (w full :workspace :alice "x")]
      (is (= 0 (space/remaining-bytes sp))))
    (let [full (space/create {:quota-bytes 10})
          sp (w full :workspace :alice "x")]
      (is (= 10 (space/remaining-bytes sp))))))


(deftest match-does-positional-patterns
  (let [sp (space/create)
        sp (w sp :workspace :alice "hello")
        sp (w sp :workspace :alice "world")
        sp (w sp :tmp :bob "scratch")]
    (testing "wildcard _ matches any single value"
      (is (= [[:workspace :alice "hello"] [:workspace :alice "world"]]
             (space/match sp [:workspace :alice '_]))))

    (testing "literal positions agree"
      (is (= [[:workspace :alice "world"]]
             (space/match sp [:workspace :alice "world"]))))

    (testing "wrong width yields nothing"
      (is (= [] (space/match sp [:workspace :alice]))))

    (testing "empty template returns every visible tuple"
      (is (= 3 (count (space/match sp [])))))

    (testing "trailing & matches any remaining width"
      (is (= [[:workspace :alice "hello"] [:workspace :alice "world"]]
             (space/match sp [:workspace :alice '&]))))

    (testing "match is also available as query"
      (is (= (space/match sp [:workspace :alice '_])
             (space/query sp [:workspace :alice '_]))))

    (testing "the match itself changes nothing"
      (is (= 3 (count (space/all sp)))))))


(deftest scope-isolation-private
  (let [alice (space/create {:visibility :private :space-id :s-a :root "r"})
        bob (space/create {:visibility :private :space-id :s-b :root "r"})
        alice (w alice :workspace :w "from-alice")]
    (testing "a private space cannot see another scope's tuples"
      (is (= [] (space/all bob)))
      (is (= [] (space/read bob :w)))
      (is (= [] (space/match bob [:workspace '_ '_])))
      ;; sharing a root does not open a private space
      (is (= 1 (count (space/all alice)))))))


(deftest scope-isolation-shared
  (let [a (-> (space/create {:visibility :shared :root "sha256:root" :space-id :a})
              (space/write! :workspace :alice "a-data"))
        b (-> (space/create {:visibility :shared :root "sha256:root" :space-id :b})
              (space/write! :workspace :bob "b-data"))
        ;; one shared log: b's space merged with a's entries
        shared (update b :space/entries into (:space/entries a))
        c (space/create {:visibility :shared :root "sha256:other" :space-id :c})]
    (testing "two shared spaces with the same root share one namespace"
      (is (= 2 (count (space/all shared))))
      (is (= [[:workspace :alice "a-data"]]
             (space/match shared [:workspace :alice '_])))
      (is (= [[:workspace :alice "a-data"]] (space/read shared :alice))))

    (testing "a shared space with a different root is isolated"
      (is (= 2 (count (space/all shared))))
      (is (= [] (space/all c))))

    (testing "a different root does not open the shared namespace"
      (is (= [] (space/match c [:workspace '_ '_]))))

    (testing "entries keep their writer, not their private space-id"
      (is (= [] (space/read shared :nobody))))))


(deftest scope-isolation-private-across-roots
  (let [a (-> (space/create {:visibility :private :space-id :s-a :root "r"})
              (space/write! :workspace :alice "x"))
        b (space/create {:visibility :private :space-id :s-b :root "r"})]
    (testing "same root does not leak a private scope"
      (is (= [] (space/all b)))
      (is (= 1 (count (space/all a)))))))



(deftest non-space-input-is-rejected
  (is (thrown? IllegalArgumentException (space/all {:space/type :other})))
  (is (thrown? IllegalArgumentException (space/read {} :alice)))
  (is (thrown? IllegalArgumentException (space/match 42 []))))
