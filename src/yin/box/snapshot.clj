(ns yin.box.snapshot
  "Deterministic replay snapshots for boxes (spec §30–§31, §44 replay).

  A snapshot is NOT a serialised continuation and NOT a VM image. It is a
  *manifest of what was run*, stored in a content-addressed store:

      {:files  {path source}        ; the workspace, byte for byte
       :order  [path …]             ; the workspace order, preserved
       :defs   [src …]              ; top-level defs in file order
       :expr   s                    ; the last expression replayed
       :value  v                    ; the value the replay produced
       :created-at ms}

  The manifest is normalised to canonical EDN (maps sorted by key, sets sorted,
  sequential things as vectors) and its sha256 is the snapshot identity, so the
  same manifest always hashes to the same `sha256:<64hex>` across runs and
  machines. `verify` re-hashes the stored bytes; `restore` returns the file map
  and the ordered program, so a workspace can be rebuilt without ever
  serialising a continuation.

  Two distinct things live here, and the shape says so:

  - **Expression replay** — `:expr` + `:value` + `:created-at` are the
    dao.sandbox.snapshot manifest. A replay snapshot records what was run and
    what came out; replaying it is a fresh evaluation, not a resume.
  - **Workspace recovery** — `:order` + `:files` are what a *workspace*
    snapshot needs to put the exact sources back. Without them the manifest
    could only say 'the program was 1 + 2', not 'this was the file tree'.
    `snapshot!` always records both, so one hash covers both the ordered path
    list and the exact sources.

  Prototype limits (honest):

  - `restore` verifies and returns data; it does NOT re-run the program. A
    caller that wants the replayed value must compile and evaluate `:defs` +
    `:expr` itself (yin.box.runtime/run does that for a manifest).
  - `:value` must be EDN-printable (numbers, strings, booleans, nil, keywords,
    vectors, maps, sets). Arbitrary host objects do not survive the round trip.
  - The hash is dirty by design: workspace snapshots include source text, so a
    snapshot of a real box is as sensitive as the box's own files. Content
    addressing gives you identity, not confidentiality.
  - No clock is read here. `:created-at` is passed in by the caller (nil is
    fine and hashes deterministically)."
  (:require [clojure.edn :as edn]
            [clojure.string :as str])
  (:import (java.nio.charset StandardCharsets)
           (java.nio.file Files Paths LinkOption)
           (java.security MessageDigest)))

;; =============================================================================
;; hashing + canonical serialisation
;; =============================================================================

(def hash-prefix
  "Prefix carried by public snapshot hashes."
  "sha256:")

(defn sha256-hex
  "Lower-case 64-char sha256 hex of `x` (String encoded UTF-8, or byte[])."
  [x]
  (let [bs (cond
             (bytes? x) x
             (string? x) (.getBytes ^String x StandardCharsets/UTF_8)
             :else (throw (IllegalArgumentException.
                           "sha256-hex: expected String or byte[]")))
        d (.digest (MessageDigest/getInstance "SHA-256") ^bytes bs)]
    (apply str (map #(format "%02x" (bit-and (int %) 0xff)) d))))

(defn- key-sort
  "Total order over any keys: compare their printed forms. Keeps mixed-type
  keys and stable output regardless of hash-map iteration order."
  [a b]
  (compare (pr-str a) (pr-str b)))

(defn canonical
  "Recursively normalise `x` so that pr-str is deterministic: maps become
  sorted maps, sets become sorted sets, other collections become vectors."
  [x]
  (cond
    (map? x) (into (sorted-map-by key-sort)
                   (map (fn [[k v]] [(canonical k) (canonical v)]) x))
    (set? x) (into (sorted-set-by key-sort) (map canonical x))
    (and (sequential? x) (not (string? x))) (vec (map canonical x))
    :else x))

(defn serialize
  "Deterministic EDN text for any manifest-shaped value. Sorted keys => stable
  sha256."
  [m]
  (pr-str (canonical m)))

(defn deserialize
  "Read EDN text back to data; nil when the text is unreadable."
  [s]
  (try
    (edn/read-string s)
    (catch Throwable _ nil)))

;; =============================================================================
;; manifest construction
;; =============================================================================

(def manifest-keys
  "The manifest fields, in the order they are normalised. Anything else in an
  input map is dropped: it is not part of the hashed manifest."
  [:files :order :defs :expr :value :created-at])

(defn normalize-manifest
  "Coerce a manifest-shaped input into the canonical manifest map. Total: nils
  become defaults, non-maps become the empty manifest. `:files` is coerced to
  string keys and string values (source text), `:order` and `:defs` to
  vectors; the other fields pass through as EDN data."
  [m]
  (let [m' (if (map? m) m {})
        files (if (map? (:files m')) (:files m') {})
        order (vec (or (:order m') []))
        defs (vec (or (:defs m') []))]
    {:files (into {} (map (fn [[k v]] [(str k) (str v)]) files))
     :order order
     :defs defs
     :expr (:expr m')
     :value (:value m')
     :created-at (:created-at m')}))

(defn- validate-order!
  "Reject an :order that names paths absent from :files. The order list is part
  of the hash, so a typo here would silently change every future snapshot;
  fail closed."
  [man]
  (let [missing (remove (set (keys (:files man))) (:order man))]
    (when (seq missing)
      (throw (ex-info (str "snapshot :order names paths absent from :files: "
                           (pr-str (vec missing)))
                      {:yin.box/error :snapshot
                       :snapshot/missing (vec missing)}))))
  man)

(defn- file-map
  "The ordered `{path source}` map of a manifest. An empty :files means the
  manifest never recorded a workspace (expression-only replay snapshot); nil is
  returned then, matching the difference between 'no files' and 'empty
  workspace'. An :order that repeats a path restores it once, at its first
  position (Clojure maps are keyed by path)."
  [man]
  (when (seq (:files man))
    (apply array-map
           (mapcat (fn [p] [p (get (:files man) p "")])
                   (distinct (:order man))))))

(defn- def-lines
  "The Python `def` source lines of `src`, trimmed, in file order. The Yang
  subset only has single-line defs, so one line == one def source."
  [src]
  (->> (str/split-lines (str src))
       (map str/trim)
       (filter #(str/starts-with? % "def "))))

(defn- file-defs
  "All def sources in a files map, following the order list."
  [files order]
  (vec (mapcat (fn [p] (def-lines (get files p ""))) order)))

(defn- program
  "The ordered [[path source] …] program a manifest names. Prefers :order, then
  the sorted :files keys, then :defs for expression-only manifests."
  [man]
  (let [files (or (:files man) {})
        order (if (seq (:order man)) (:order man) (vec (sort (keys files))))]
    (if (seq order)
      (mapv (fn [p] [p (get files p "")]) order)
      (mapv (fn [i d] [(str "def-" (inc i) ".py") (str d)])
            (range) (:defs man)))))

;; =============================================================================
;; manifest -> hash
;; =============================================================================

(defn hash-of
  "Canonical sha256 identity (`sha256:<64hex>`) of a manifest-shaped map. Pure:
  the same content always yields the same hash."
  [m]
  (str hash-prefix (sha256-hex (serialize (normalize-manifest m)))))

;; =============================================================================
;; content-addressed store
;; =============================================================================

(defn- segments-dir
  "The `<dir>/segments` path of a store map."
  [store]
  (.resolve (Paths/get ^String (str (:dir store)) (make-array String 0))
            "segments"))

(defn- abs-dir
  "Absolute, normalised form of a directory string."
  [dir]
  (str (.normalize (.toAbsolutePath (Paths/get ^String (str dir) (make-array String 0))))))

(defn create
  "Open (or create) a content-addressed snapshot store rooted at `dir`. Layout
  is `<dir>/segments/<64hex>`, mirroring DaoJing; public hashes carry the
  `sha256:` prefix. Returns {:dir \"/abs/path\"}."
  [dir]
  (let [d (Paths/get (abs-dir dir) (make-array String 0))]
    (Files/createDirectories (.resolve d "segments")
                             (make-array java.nio.file.attribute.FileAttribute 0))
    {:dir (str d)}))

(defn- bare-hex
  "Strip a valid `sha256:` prefix, or nil when `h` is not a sha256 hash."
  [h]
  (let [h (cond
            (keyword? h) (name h)
            (string? h) h
            :else nil)
        h (if (and h (str/starts-with? h hash-prefix))
            (subs h (count hash-prefix))
            h)]
    (when (and h (re-matches #"[0-9a-f]{64}" h)) h)))

(defn- segment-path
  "Filesystem path for a hash inside a store, or nil when the hash is malformed."
  [store h]
  (when-let [hex (bare-hex h)]
    (.resolve ^java.nio.file.Path (segments-dir store) hex)))

(defn- write-once!
  "Write bytes to `target` only when absent. Idempotent."
  [target ^bytes bs]
  (when-not (Files/exists target (make-array LinkOption 0))
    (let [parent (.getParent target)
          tmp (Files/createTempFile parent ".snap-" ".tmp"
                                    (make-array java.nio.file.attribute.FileAttribute 0))]
      (try
        (Files/write tmp bs (make-array java.nio.file.OpenOption 0))
        (try
          (Files/move tmp target
                      (into-array java.nio.file.CopyOption
                                  [java.nio.file.StandardCopyOption/ATOMIC_MOVE]))
          (catch java.nio.file.FileAlreadyExistsException _ nil))
        (finally
          (Files/deleteIfExists tmp))))))

(defn get-string
  "Stored manifest text for `h`, or nil when absent/unreadable."
  [store h]
  (when (map? store)
    (when-let [p (segment-path store h)]
      (when (Files/isRegularFile p (make-array LinkOption 0))
        (String. ^bytes (Files/readAllBytes p) StandardCharsets/UTF_8)))))

(defn exists?
  "True when `h` is present in the store."
  [store h]
  (boolean (and (map? store)
                (when-let [p (segment-path store h)]
                  (Files/isRegularFile p (make-array LinkOption 0))))))

(defn list-hashes
  "All snapshot hashes in the store, with the `sha256:` prefix, sorted."
  [store]
  (if-not (map? store)
    []
    (let [seg (segments-dir store)]
      (if-not (Files/isDirectory seg (make-array LinkOption 0))
        []
        (with-open [s (Files/list seg)]
          (->> (.toList s)
               (filter #(Files/isRegularFile ^java.nio.file.Path % (make-array LinkOption 0)))
               (map #(str (.getFileName ^java.nio.file.Path %)))
               (filter #(re-matches #"[0-9a-f]{64}" %))
               (sort)
               (mapv #(str hash-prefix %))))))))

;; =============================================================================
;; public API (contract §3.8 / spec §30–§31, §44)
;; =============================================================================

(defn snapshot!
  "Capture an ordered files/defs map + sources into a hashed manifest, store it
  in `store`, and return the result map.

  `store` is a store map ({:dir \"/abs/path\"}, see `create`). `snapshot` is
  either a plain manifest map

      {:files {path source} :order [path …] :defs [src …]
       :expr s :value v :created-at ms}

  or a box map in the shape yin.box.runtime/box produces (mirroring
  dao.sandbox.runtime/snapshot!): its :box/files, :box/file-order, :box/defs,
  :box/last and :box/ms are read into the same manifest.

  Returns {:snapshot/hash \"sha256:…\" :snapshot/size n
           :snapshot/files true|false :snapshot/order n}. Idempotent: the same
  manifest yields the same hash and is written once. `files`/`order` are the
  honest labels: true/n means a workspace snapshot whose restore returns a file
  map; false/0 means an expression-only replay manifest.

  Pure given (store, snapshot): the only effect is one content-addressed write,
  and the hash is a function of the normalised manifest alone."
  [store snapshot]
  (let [s (if (map? snapshot) snapshot {})
        src (cond
              (contains? s :files) s
              (:box/files s) {:files (:box/files s)
                              :order (:box/file-order s)
                              :defs (:box/defs s)
                              :expr (:expr (:box/last s))
                              :value (:value (:box/last s))
                              :created-at (:box/ms s)}
              :else s)
        man (validate-order! (normalize-manifest src))
        text (serialize man)
        h (str hash-prefix (sha256-hex text))
        bs (.getBytes ^String text StandardCharsets/UTF_8)]
    (write-once! (segment-path store h) bs)
    {:snapshot/hash h
     :snapshot/size (alength bs)
     :snapshot/files (boolean (seq (:files man)))
     :snapshot/order (count (:order man))}))

(defn verify
  "True when the stored bytes for `h` exist and hash to `h`. Re-hashes the
  store's content; a tampered segment or a missing one fails closed. Malformed
  hashes answer false rather than throwing."
  [store h]
  (boolean
   (when (string? h)
     (when-let [s (get-string store h)]
       (= h (str hash-prefix (sha256-hex s)))))))

(defn manifest
  "The stored manifest for hash `h` as a normalised map, or nil when the
  snapshot is absent or its bytes no longer hash to `h` (tampered). Callers that
  want the raw EDN text should use `get-string`; `verify` is the check."
  [store h]
  (when (and (string? h) (verify store h))
    (let [m (deserialize (get-string store h))]
      (when (map? m) (normalize-manifest m)))))

(defn restore
  "Restore data for snapshot hash `h`. Verifies the content hash first; returns
  nil when the snapshot is missing or its bytes do not match the hash.

  Returns a workspace-recovery map:

      {:snapshot/hash h
       :snapshot/verified true
       :snapshot/files  {path source}   ; ordered, exact sources (nil for
                                        ;   expression-only replay snapshots)
       :snapshot/order  [path …]
       :snapshot/defs   [src …]
       :snapshot/expr   s
       :snapshot/value  v
       :snapshot/created-at ms
       :snapshot/program [[path source] …]}

  This is recovery of the *inputs*, not of the running computation: `:value` is
  what the original replay produced, carried forward as data. Replaying is the
  caller's job (compile `:program`'s defs + `:expr` again); `:value` is never
  checked against a re-run — that check belongs to the verifier layer."
  [store h]
  (when-let [man (manifest store h)]
    {:snapshot/hash h
     :snapshot/verified true
     :snapshot/files (file-map man)
     :snapshot/order (:order man)
     :snapshot/defs (:defs man)
     :snapshot/expr (:expr man)
     :snapshot/value (:value man)
     :snapshot/created-at (:created-at man)
     :snapshot/program (program man)}))

;; =============================================================================
;; deterministic expression replay (spec §44)
;; =============================================================================

(def ^:private def-pattern
  "Single-line `def name(params): return body` — the only def shape the Yang
  Python subset compiles."
  #"(?s)\s*def\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(([^)]*)\)\s*:\s*return\s+(.+?)\s*")

(defn- parse-def
  "Parse one single-line Python def source into {:name :params :body}."
  [src]
  (if-let [[_ name params body] (re-matches def-pattern src)]
    {:name name :params params :body body}
    (throw (ex-info (str "Cannot parse def: " src) {:yin.box/error :snapshot
                                                    :source src}))))

(defn- compose-program
  "Compose `defs` + `expr` into one nested-lambda Yang program source, the
  verified pattern:

      (lambda f: (lambda g: <expr>)(lambda y: <body-g>))(lambda x: <body-f>)

  Top-level defs do NOT survive separate vm/eval calls on the engine, so the
  whole replay has to be a single expression. Consecutive defs with the same
  name are rejected: the composition would shadow one silently."
  [defs expr]
  (let [parsed (mapv parse-def defs)
        names (map :name parsed)]
    (when-not (= (count names) (count (distinct names)))
      (throw (ex-info (str "snapshot :defs contains duplicate defs: "
                           (pr-str (vec names)))
                      {:yin.box/error :snapshot :snapshot/defs names})))
    (reduce (fn [inner {:keys [name params body]}]
              (str "(lambda " name ": (" inner "))"
                   "(lambda " params ": " body ")"))
            (str expr)
            (rseq parsed))))

(defn- replay-defs
  "The defs to replay for a restored manifest: the manifest's own :defs when
  present, else the `def ` lines of its ordered files."
  [man]
  (let [d (vec (:defs man))]
    (if (seq d) d (file-defs (or (:files man) {}) (:order man)))))

(defn- eval-on-fresh-vm
  "Compile `defs` + `expr` as one nested-lambda program and evaluate it on a
  fresh Yin semantic VM. Returns {:value v :output [lines]}; throws on a
  compile/engine failure."
  [defs expr]
  (let [adapter (requiring-resolve 'yin.box.adapter/create-vm)
        ev (requiring-resolve 'yin.box.adapter/eval-ast)
        value-of (requiring-resolve 'yin.box.adapter/value)
        output-of (requiring-resolve 'yin.box.adapter/output)
        compile (requiring-resolve 'yin.box.adapter/compile-source)
        vm (ev (adapter {}) (compile (compose-program defs expr)))]
    {:value (value-of vm)
     :output (output-of vm)}))

(defn- replay-outcome
  "Evaluate the snapshot's program without throwing. Returns
  {:status :ok :value v :output lines} or {:status :error :error message}."
  [defs expr]
  (try
    {:status :ok
     ::ok (eval-on-fresh-vm defs expr)}
    (catch Throwable t
      {:status :error
       :error (or (ex-message t) (.getName (class t)))})))

(defn replay
  "Deterministic expression replay of a snapshot: the manifest's defs in order
  composed with `:expr` into one program, evaluated on a fresh Yin semantic VM
  (spec §44). Returns

      {:snapshot/hash h
       :snapshot/status :ok | :error
       :snapshot/defs n
       :snapshot/expr s
       :snapshot/value v        ; nil on :error
       :snapshot/output [lines] ; [] on :error
       :snapshot/error nil | msg}

  or nil when the snapshot is missing or fails verification. This is the second
  half of the story, deliberately separate from `restore`: `restore` gives the
  workspace back as data, `replay` gives a fresh evaluation of the expression.
  It does NOT reattach a continuation, so the re-run value is the caller's to
  compare against `:snapshot/value`. Needs a live VM: yin.box.adapter is
  resolved lazily so this namespace loads without the engine."
  [store h]
  (when-let [man (manifest store h)]
    (let [defs (replay-defs man)
          expr (:expr man)
          outcome (replay-outcome defs expr)
          ok (::ok outcome)]
      {:snapshot/hash h
       :snapshot/status (:status outcome)
       :snapshot/defs (count defs)
       :snapshot/expr expr
       :snapshot/value (:value ok)
       :snapshot/output (or (:output ok) [])
       :snapshot/error (:error outcome)})))
