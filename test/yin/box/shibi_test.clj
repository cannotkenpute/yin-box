(ns yin.box.shibi-test
  "Acceptance tests for yin.box.shibi — capability tokens as plain data (spec §21).

  Every assertion goes through the pure functions only: `now` is always passed in,
  the clock is never read, and expiry is a duration-from-issue, never an absolute
  instant stored in the token."
  (:require [clojure.test :refer [deftest is testing]]
            [yin.box.shibi :as shibi]))

(def secret "prototype-secret")
(def t0 1700000000000)                      ; an issue-time reading (epoch ms)

(defn- minted
  "Mint a small standard token: issuer \"alice\", grantee \"bob\"."
  ([] (minted nil))
  ([validity-ms]
   (shibi/mint {:issuer "alice"
                :grantee "bob"
                :caps #{:stream/read :space/read}
                :issued-at t0
                :validity-ms validity-ms
                :secret secret})))

;; ============================ signing / verifying ============================

(deftest sign-is-a-sha256-hex-digest
  (testing "sign produces a 64-char lowercase hex sha256 over (pr-str token-without-sig secret)"
    (let [tok    {:token/id "t1" :token/issuer "a" :token/grantee "b"
                  :token/caps #{:stream/read}}
          signed (shibi/sign tok secret)
          expected (->> (.digest (java.security.MessageDigest/getInstance "SHA-256")
                                 (.getBytes (pr-str (dissoc signed :token/sig) secret)
                                            java.nio.charset.StandardCharsets/UTF_8))
                        (map #(format "%02x" (bit-and (int %) 0xff)))
                        (apply str))]
      (is (= 64 (count (:token/sig signed))))
      (is (re-matches #"[0-9a-f]{64}" (:token/sig signed)))
      (is (= expected (:token/sig signed))))))

(deftest sign-replaces-existing-signature
  (let [once  (shibi/sign {:token/id "t1" :token/caps #{}} secret)
        twice (shibi/sign once secret)]
    (is (= once twice))
    (is (not= (:token/sig once) (:token/sig (shibi/sign once "other-secret"))))))

(deftest sign-requires-a-secret
  (is (thrown? clojure.lang.ExceptionInfo (shibi/sign {:token/id "t1"} nil))))

(deftest verify-accepts-matching-secret-and-rejects-forgeries
  (let [tok (minted)]
    (is (true? (shibi/verify tok secret)))
    (is (false? (shibi/verify tok "wrong-secret")))
    (is (false? (shibi/verify (assoc tok :token/caps #{:stream/read :stream/write}) secret)))
    (is (false? (shibi/verify (dissoc tok :token/sig) secret)))
    (is (false? (shibi/verify "not a token" secret)))
    (is (false? (shibi/verify tok nil)))))

;; ================================= minting =================================

(deftest mint-produces-a-signed-plain-map
  (let [tok (minted 60000)]
    (is (map? tok))
    (is (string? (:token/id tok)))
    (is (string? (:token/issuer tok)))
    (is (= "bob" (:token/grantee tok)))
    (is (= #{:stream/read :space/read} (:token/caps tok)))
    (is (= t0 (:token/issued-at tok)))
    (is (= 60000 (:token/validity-ms tok)))
    (is (shibi/verify tok secret))))

(deftest mint-never-stores-an-absolute-expires-at
  (let [tok (minted 60000)]
    (is (not (contains? tok :token/expires-at)))
    (is (not (contains? tok :token/expires)))
    (testing "no absolute wall-clock instant appears among the token's values"
      (is (not (some #(= t0 60000 %) (vals tok)))))))

(deftest mint-explicit-id-and-cap-normalisation
  (let [tok (shibi/mint {:id "tok-fixed" :issuer "a" :grantee "b"
                         :caps [:stream/read :stream/read] :issued-at t0 :secret secret})]
    (is (= "tok-fixed" (:token/id tok)))
    (is (set? (:token/caps tok)))
    (is (= #{:stream/read} (:token/caps tok)))))

(deftest mint-rejects-invalid-validity-and-missing-secret
  (is (thrown? clojure.lang.ExceptionInfo
               (shibi/mint {:issuer "a" :grantee "b" :caps #{} :issued-at t0
                            :validity-ms 0 :secret secret})))
  (is (thrown? clojure.lang.ExceptionInfo
               (shibi/mint {:issuer "a" :grantee "b" :caps #{} :validity-ms 10})))
  (is (thrown? clojure.lang.ExceptionInfo
               (shibi/mint {:issuer "a" :grantee "b" :caps #{} :secret nil}))))

;; =============================== allows? ===============================

(deftest allows?-checks-capability-membership
  (let [tok (minted)]
    (is (true? (shibi/allows? tok :stream/read t0)))
    (is (true? (shibi/allows? tok :space/read t0)))
    (is (false? (shibi/allows? tok :stream/write t0)))
    (is (false? (shibi/allows? (dissoc tok :token/sig) :stream/read t0)))))

(deftest allows?-takes-now-and-never-reads-the-clock
  (let [tok (minted 30000)]                 ; valid for 30s from t0
    (testing "now before expiry is allowed, at/after expiry is denied"
      (is (true? (shibi/allows? tok :stream/read (dec (+ t0 30000)))))
      (is (false? (shibi/allows? tok :stream/read (+ t0 30000))))
      (is (false? (shibi/allows? tok :stream/read (+ t0 30001)))))
    (testing "a nil validity never expires regardless of now"
      (let [forever (minted nil)]
        (is (true? (shibi/allows? forever :stream/read (+ t0 1000000000))))))
    (testing "a validity without an integer issue-time fails closed"
      (let [no-issue (shibi/mint {:issuer "a" :grantee "b" :caps #{:stream/read}
                                  :validity-ms 30000 :secret secret})]
        (is (false? (shibi/allows? no-issue :stream/read t0)))))))

(deftest allows?-arity-4-verifies-signature-too
  (let [tok (minted 30000)]
    (is (true? (shibi/allows? tok :stream/read t0 secret)))
    (is (false? (shibi/allows? tok :stream/read t0 "wrong-secret")))
    (is (false? (shibi/allows? tok :stream/write t0 secret)))
    (testing "a tampered capability is rejected even if structurally present"
      (let [tampered (assoc tok :token/caps #{:stream/read :stream/write})]
        (is (true? (shibi/allows? tampered :stream/write t0)))
        (is (false? (shibi/allows? tampered :stream/write t0 secret)))))))

(deftest expires-at-is-derived-not-stored
  (let [tok (minted 30000)]
    (is (= (+ t0 30000) (shibi/expires-at tok)))
    (is (nil? (shibi/expires-at (minted nil))))
    (is (nil? (shibi/expires-at (shibi/mint {:issuer "a" :caps #{} :validity-ms 5 :secret secret}))))))

;; =============================== attenuation ===============================

(deftest attenuate-can-only-narrow-caps
  (let [tok    (minted 30000)
        narrow (shibi/attenuate tok #{:stream/read :stream/write} secret)]
    (is (= #{:stream/read} (:token/caps narrow)) "unheld :stream/write is dropped, not granted")
    (is (= #{:stream/read :space/read} (:token/caps tok)) "input token untouched")
    (is (shibi/verify narrow secret))
    (is (true? (shibi/allows? narrow :stream/read t0 secret)))
    (is (false? (shibi/allows? narrow :space/read t0 secret)))
    (is (false? (shibi/allows? narrow :stream/write t0 secret)))))

(deftest attenuate-is-idempotent-when-narrowing-to-same-set
  (let [tok (minted 30000)
        same (shibi/attenuate tok (:token/caps tok) secret)]
    (is (= (:token/caps tok) (:token/caps same)))
    (is (= (:token/sig tok) (:token/sig same)))))

(deftest attenuate-can-tighten-validity-but-never-extend-it
  (let [tok (minted 30000)
        tighter (shibi/attenuate tok #{:stream/read} 10000 secret)
        looser  (shibi/attenuate tok #{:stream/read} 90000 secret)]
    (is (= 10000 (:token/validity-ms tighter)))
    (is (false? (shibi/allows? tighter :stream/read (+ t0 10000) secret)))
    (is (= 30000 (:token/validity-ms looser)) "a longer validity does not widen the token")
    (is (false? (shibi/allows? looser :stream/read (+ t0 30000) secret)))))

(deftest attenuate-requires-a-secret
  (is (thrown? clojure.lang.ExceptionInfo (shibi/attenuate (minted) #{:stream/read} nil))))

;; ============================== bearer encoding ==============================

(deftest bearer-round-trips-through-from-bearer
  (let [tok (minted 30000)
        s   (shibi/bearer tok)]
    (is (string? s))
    (is (not (re-find #"\n" s)) "base64 has no line breaks")
    (is (= tok (shibi/from-bearer s)))
    (is (true? (shibi/allows? (shibi/from-bearer s) :stream/read t0 secret)))))

(deftest from-bearer-returns-nil-for-garbage
  (is (nil? (shibi/from-bearer nil)))
  (is (nil? (shibi/from-bearer "")))
  (is (nil? (shibi/from-bearer "   ")))
  (is (nil? (shibi/from-bearer "!!! not base64 !!!")))
  (is (nil? (shibi/from-bearer (shibi/bearer [1 2 3]))) "non-map EDN decodes to nil"))
