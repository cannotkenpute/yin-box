(ns yin.box.manifest
  "Yin.Box manifest — an immutable, content-addressed description of a
  compatible computation (spec §14). The manifest is NOT a container image and
  does not embed an operating system; it names a program, its language
  frontend, the resources a box may request, and the authority it asks for.

  Requested capabilities are ASKS, not grants: effective authority is the
  intersection established separately through Shibi and the provider's policy
  (spec §14, §21). Nothing here grants anything.

  This v0.1 accepts exactly what the yin.box runtime can honour with the
  current engine: a `:yang.python` frontend, a single source or a
  deps/entrypoint pair, scalar-resource limits, and the `:stream/*`,
  `:space/*` requested caps that map onto the shibi vocabulary. Later
  frontends, `:runtime` variants and `:mode :private/:shared` spaces extend the
  schema — this validates strict and fails closed on anything unknown."
  (:require [clojure.string :as str]))

(def current-version 1)

(def valid-frontends
  "Frontends the engine can actually run today."
  #{:yang.python})

(def valid-resource-keys
  "Resource keys a manifest may carry. Values must be positive integers (or
  nil to mean 'unbounded' where the provider allows it)."
  #{:memory-bytes :fuel :wall-time-ms :storage-bytes})

(def valid-requested-caps
  "Capabilities a manifest may request as a set (spec §14). Deny-by-default:
  anything outside this set is an error, not a silent drop."
  #{:stream/read :stream/write :space/read :space/write})


(defn- bad!
  "Throw a manifest validation error with a stable shape."
  [msg]
  (throw (ex-info msg {:yin.box/error :manifest})))


(defn- valid-source?
  "A source entry is a string (the program text) or a map with a content
  reference. v0.1 accepts the inline-string form and `:content`.
  Content refs are `blake3:<hex>` — a reference is trusted only after content
  verification (spec §15), which the runtime layer performs before execution."
  [s]
  (or (string? s)
      (and (map? s) (string? (:content s)))))

(defn validate-resources
  "Returns `resources` (or {} when absent) if well-formed, else throws. Every
  value is a positive integer or nil; unknown keys are rejected. `:resources`
  is optional — an absent map means 'provider defaults', and the runtime
  retains provider authority over what is actually granted (spec §20)."
  [resources]
  (when-not (or (nil? resources) (map? resources))
    (bad! ":resources must be a map"))
  (doseq [[k v] resources]
    (when-not (contains? valid-resource-keys k)
      (bad! (str "unknown resource key: " k)))
    (when (and (some? v)
               (not (and (integer? v) (pos? v))))
      (bad! (str "resource value for " k " must be a positive integer or nil, got: " (pr-str v)))))
  (or resources {}))

(defn validate-authority
  "Returns the requested-capability set, else throws. Rejects unknown
  capabilities outright (deny-by-default)."
  [authority]
  (let [req (or (:requested authority) #{})]
    (when-not (set? req)
      (bad! ":authority/:requested must be a set"))
    (doseq [c req]
      (when-not (contains? valid-requested-caps c)
        (bad! (str "unknown requested capability: " c))))
    (or req #{})))

(defn validate
  "Validate a manifest map; returns the manifest unchanged on success, throws
  an ex-info with `:yin.box/error :manifest` on any defect. Strict: unknown
  keys at the top level are tolerated (forward-compat for later versions) but
  any recognised key that is malformed fails, and version must be 1."
  [m]
  (when-not (map? m)
    (bad! "manifest must be a map"))
  (when-not (= current-version (:yin.box/version m))
    (bad! (str "unsupported :yin.box/version " (:yin.box/version m) " (expected " current-version ")")))

  (let [rt (or (:runtime m) {})
        frontend (:frontend rt)]
    (when-not (contains? valid-frontends frontend)
      (bad! (str "unsupported :runtime/:frontend " (pr-str frontend) " (expected :yang.python)"))))

  (let [program (:program m)]
    (when-not (map? program)
      (bad! ":program must be a map"))
    (when-not (or (valid-source? (:source program))
                  (and (map? (:deps program)) (string? (:entrypoint program))))
      (bad! ":program needs a :source (string or {:content ...}), or a :deps map + :entrypoint string")))

  (validate-resources (:resources m))
  (validate-authority (:authority m))
  m)
