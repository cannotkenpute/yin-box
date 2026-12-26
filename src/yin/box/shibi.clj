(ns yin.box.shibi
  "Shibi — capability tokens as plain data (spec §21).

  HONEST LIMITATION: prototype-grade crypto. The signature is a bare SHA-256 hex
  digest of `(pr-str (dissoc token :token/sig) secret)` using java.security.MessageDigest
  — no HMAC, no key management, no rotation, no revocation list, no constant-time promises
  beyond MessageDigest/isEqual. This is a SEAM for the capability check, not a security
  boundary: anyone who learns `secret` can forge every token, and anyone who sees the token
  can replay it. Replace with real signed capabilities (HMAC or asymmetric) before trusting
  it across a trust boundary.

  A token is a plain map:

      {:token/id string
       :token/issuer string
       :token/grantee string
       :token/caps #{kw ...}            ; scoped keywords: operation/resource/subject
       :token/issued-at long|nil        ; a READING, supplied by the caller
       :token/validity-ms long|nil      ; a DURATION from issue; nil = never expires
       :token/sig string}

  Expiry is never stored as an absolute wall-clock instant in the token (dao.lease.md:
  no absolute time in facts). Validity is a duration measured from `:token/issued-at`,
  and `allows?` takes `now` explicitly — nothing in this namespace reads a clock, and
  `mint`/`sign` never call a clock either: the issuer passes the issue reading in.

  All functions are pure over plain data. `caps` are kept as opaque keywords here; this
  namespace knows no capability vocabulary of its own (deny is `contains?` on the set)."
  (:require [clojure.edn :as edn]
            [clojure.string :as str])
  (:import (java.nio.charset StandardCharsets)
           (java.security MessageDigest)
           (java.util Base64 UUID)))

;; ============================ hashing / signing ============================

(defn- sha256-hex
  "Lowercase hex SHA-256 of a UTF-8 string."
  [^String s]
  (let [md (MessageDigest/getInstance "SHA-256")]
    (->> (.digest md (.getBytes s StandardCharsets/UTF_8))
         (map #(format "%02x" (bit-and (int %) 0xff)))
         (apply str))))

(defn- require-secret!
  "Return `secret`, or throw when it is nil — a token cannot be signed without one."
  [secret]
  (when (nil? secret)
    (throw (ex-info "shibi: secret is required" {:type ::missing-secret})))
  secret)

(defn- sig-input
  "The exact string that gets hashed: pr-str of the token without :token/sig, then
  the secret."
  [token secret]
  (pr-str (dissoc token :token/sig) secret))

(defn sign
  "Return `token` with :token/sig filled: SHA-256 hex of
  `(pr-str (dissoc token :token/sig) secret)`. Re-signing replaces an existing
  signature. Pure; does not read a clock."
  [token secret]
  (require-secret! secret)
  (assoc token :token/sig (sha256-hex (sig-input token secret))))

;; ================================ minting ================================

(defn mint
  "Mint a signed token map from
  `{:keys [id issuer grantee caps secret issued-at validity-ms]}`.

  `caps` is normalised to a set of scoped keywords. `issued-at` is the issuer's own
  clock reading at mint time (epoch ms, or nil) and `validity-ms` is a duration
  (positive integer, or nil meaning never expires) — an absolute `:expires-at`
  instant is deliberately NOT accepted: expiry lives as issued-at + duration and is
  evaluated by `allows?` against a caller-supplied `now`."
  [{:keys [id issuer grantee caps secret issued-at validity-ms]}]
  (require-secret! secret)
  (when (and (some? validity-ms)
             (not (and (integer? validity-ms) (pos? validity-ms))))
    (throw (ex-info "shibi: :validity-ms must be a positive integer or nil"
                    {:type ::bad-validity :validity-ms validity-ms})))
  (sign {:token/id (or id (str "tok-" (UUID/randomUUID)))
         :token/issuer issuer
         :token/grantee grantee
         :token/caps (set caps)
         :token/issued-at issued-at
         :token/validity-ms validity-ms}
        secret))

;; ============================== verification ==============================

(defn verify
  "True iff `token` is a map carrying a signature that matches `secret`."
  [token secret]
  (boolean
   (and (map? token)
        (string? (:token/sig token))
        (some? secret)
        (let [expected (sig-input token secret)]
          (MessageDigest/isEqual
           (.getBytes ^String (sha256-hex expected) StandardCharsets/UTF_8)
           (.getBytes ^String (:token/sig token) StandardCharsets/UTF_8))))))

(defn expires-at
  "The absolute instant (epoch ms) at which `token` lapses, derived as
  `issued-at + validity-ms`, or nil when the token never expires or lacks the
  readings to compute one. Derived on demand — never stored in the token."
  [token]
  (let [issued   (:token/issued-at token)
        validity (:token/validity-ms token)]
    (when (and (integer? issued) (integer? validity))
      (+ issued validity))))

(defn allows?
  "True iff `token` carries `cap` and (when it has `:token/validity-ms`) `now` is
  strictly before `issued-at + validity-ms`. `now` is an explicit epoch-ms argument;
  this function never reads the clock.

  A token with a `:token/validity-ms` but no integer `:token/issued-at` cannot prove
  it is live, so it fails closed (false). A token with nil validity has no expiry.

  Arity 3 is the structural check (no secret on hand). Arity 4 additionally verifies
  the signature against `secret` — prefer it whenever the secret is available."
  ([token cap now]
   (boolean
    (and (map? token)
         (string? (:token/sig token))
         (contains? (set (:token/caps token)) cap)
         (let [validity (:token/validity-ms token)]
           (if (nil? validity)
             true
             (let [exp (expires-at token)]
               (and (some? exp) (< now exp))))))))
  ([token cap now secret]
   (boolean
    (and (verify token secret)
         (allows? token cap now)))))

;; ============================== attenuation ==============================

(defn attenuate
  "Return a re-signed token whose caps are `caps` restricted to the token's existing
  caps — attenuation can only narrow, never widen: caps the token did not hold are
  dropped rather than granted. Validity can also only narrow: a `validity-ms` passed
  here is applied only if it is strictly shorter than the token's own (a nil or longer
  value leaves the existing validity unchanged). The input token is untouched."
  ([token caps secret]
   (attenuate token caps nil secret))
  ([token caps validity-ms secret]
   (require-secret! secret)
   (let [held     (set (:token/caps token))
         narrowed (set (filter held caps))
         current  (:token/validity-ms token)
         tighter  (if (and (some? validity-ms)
                           (pos? validity-ms)
                           (or (nil? current) (< validity-ms current)))
                    validity-ms
                    current)]
     (sign (assoc token :token/caps narrowed :token/validity-ms tighter) secret))))

;; ============================ bearer encoding ============================

(defn bearer
  "Encode a token as a bearer string: Base64 (standard, no line breaks) of UTF-8
  `pr-str` — portable enough for stream descriptors and manifest authority fields."
  [token]
  (.encodeToString (Base64/getEncoder)
                   (.getBytes (pr-str token) StandardCharsets/UTF_8)))

(defn from-bearer
  "Inverse of `bearer`: decode a bearer string back to a token map. Returns nil for
  nil/blank input or anything that does not decode to an EDN map (never throws,
  never evaluates code)."
  [s]
  (when (and (string? s) (not (str/blank? s)))
    (try
      (let [text   (String. (.decode (Base64/getDecoder)
                                     ^String (.trim s))
                            StandardCharsets/UTF_8)
            parsed (edn/read-string text)]
        (when (map? parsed) parsed))
      (catch Exception _ nil))))
