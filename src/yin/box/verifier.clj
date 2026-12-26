(ns yin.box.verifier
  "Content verification before execution (spec §15, §24, §44 'manifest
  verification: modified content is rejected').

  A manifest is a description of a computation; verification establishes that
  the content the manifest NAMES is the content that will actually run. Every
  program-level content reference — the source, each semantic-image hash, each
  dependency — is resolved through a caller-supplied lookup (a plain map of
  hash -> content, or a lookup fn) and re-hashed here. A hash is trusted only
  when the bytes it names hash back to it: an absent (missing) reference, a
  reference whose content hashes to something else (modified content), or a
  reference that cannot be resolved at all are all rejected. A declared but
  unreadable content root (e.g. a program with no source and no deps) is a
  structural defect and is rejected too.

  Hash convention: `sha256:<64 lowercase hex>` for every content reference
  (matching the jing module and the engine's `yin.content` refs). Bare 64-char
  hex is accepted and normalised; any other syntax is rejected. `content-hash`
  is a deterministic SHA-256 over UTF-8 bytes; no jing dependency is required.

  Purity: no I/O, no atoms, no clock reads. `now` is never consulted — a
  manifest carries no expiry here. The lookup may be a pure map or a pure fn;
  both are deterministic. This namespace requires only Clojure core and the
  java.security MessageDigest."
  (:require [clojure.string :as str])
  (:import (java.nio.charset StandardCharsets)
           (java.security MessageDigest)))


;; ===... content hashing (sha256 hex)

(def hash-prefix
  "Prefix carried by every public content reference."
  "sha256:")

(def hash-pattern
  "Shape of a content reference digest: 64 lowercase hex characters."
  #"[0-9a-f]{64}")

(defn- bytes-of
  "UTF-8 bytes of a String, or the byte[] itself. Anything else is not valid
  content (nil) and will never hash to a well-formed ref."
  [x]
  (cond
    (bytes? x) x
    (string? x) (.getBytes ^String x StandardCharsets/UTF_8)
    :else nil))

(defn- hex-of
  "Lowercase 64-char hex encoding of a byte array."
  ^String [^bytes bs]
  (let [sb (StringBuilder.)]
    (doseq [b bs]
      (.append sb (format "%02x" (bit-and (int b) 0xff))))
    (.toString sb)))

(defn content-hash
  "Deterministic content ref of `bytes-or-string` (String is UTF-8):
  \"sha256:<64hex>\". Pure: same bytes always give the same ref. Returns nil
  for anything that is not a String or byte[] — nil is never a valid content
  hash, so a nil piece of content can never verify."
  [bytes-or-string]
  (when-let [bs (bytes-of bytes-or-string)]
    (let [digest (MessageDigest/getInstance "SHA-256")]
      (str hash-prefix (hex-of (.digest digest bs))))))


;; ===... reference syntax

(defn- bare-hex
  "The 64-char hex digest of `ref`, stripping an optional \"sha256:\" prefix,
  or nil when `ref` is not a usable content reference at all (wrong length,
  uppercase, other scheme, non-string)."
  [ref]
  (when (string? ref)
    (let [s (if (str/starts-with? ref hash-prefix)
              (subs ref (count hash-prefix))
              ref)]
      (when (re-matches hash-pattern s)
        s))))

(defn valid-ref?
  "True when `ref` is a syntactically valid content reference: \"sha256:<64hex>\"
  or a bare 64-char lowercase hex digest."
  [ref]
  (some? (bare-hex ref)))

(defn normalize-ref
  "Canonical \"sha256:<64hex>\" form of a valid `ref`, else nil."
  [ref]
  (when-let [h (bare-hex ref)]
    (str hash-prefix h)))

(defn verify-content
  "True when `content` hashes to `ref` (the ref is well-formed and the computed
  hash equals it exactly, prefix-insensitive). This is the primitive behind
  every check in `verify`: content that was modified no longer matches its ref."
  [ref content]
  (when-let [expected (bare-hex ref)]
    (when-let [actual (content-hash content)]
      (= expected (bare-hex actual)))))


;; ===... manifest structure (self-contained; the full manifest schema is
;; ===... yin.box.manifest/validate — this only checks what verification needs)

(def program-keys
  "The only keys a `:program` map may carry. Unknown keys are a structural
  defect (forward-compat would add a key here deliberately)."
  #{:source :source-hash :deps :entrypoint :image})

(defn source-ref?
  "True when a `:source` entry is a content reference: a string holding a valid
  ref, or a map with a string `:content` holding a valid ref."
  [s]
  (cond
    (string? s) (valid-ref? s)
    (map? s) (valid-ref? (:content s))
    :else false))

(defn source-text?
  "True when a `:source` entry is inline program text (a plain string that is
  not a content reference)."
  [s]
  (and (string? s) (not (valid-ref? s))))

(defn- source-ref
  "The content reference a `:source` entry names, or nil when the entry is
  inline text (or malformed)."
  [s]
  (when (or (string? s) (map? s))
    (let [c (if (map? s) (:content s) s)]
      (when (valid-ref? c)
        (normalize-ref c)))))

(defn- structural-reasons
  "Structural problems with `m` as a verifiable manifest. Returns a vector of
  human-readable reasons (empty when structurally sound). Never throws."
  [m]
  (cond
    (not (map? m))
    ["manifest must be a map"]

    (not (map? (:program m)))
    ["(:program m) must be a map"]

    :else
    (let [reasons (transient [])
          bad! (fn [msg] (conj! reasons msg))
          program (:program m)]
      (doseq [[k _] program
              :when (not (contains? program-keys k))]
        (bad! (str "unknown :program key: " (pr-str k))))
      (let [source (:source program)
            deps (:deps program)
            entry (:entrypoint program)
            image (:image program)
            shash (:source-hash program)
            has-source? (contains? program :source)
            has-deps? (contains? program :deps)]
        ;; shape of :source, if present
        (when (and has-source?
                   (not (or (nil? source)
                            (string? source)
                            (and (map? source) (string? (:content source))))))
          (bad! ":program/:source must be a string or a map with :content"))
        ;; shape of :deps, if present
        (when (and has-deps? (not (or (nil? deps) (map? deps))))
          (bad! ":program/:deps must be a map of name -> content ref or bytes"))
        ;; shape of :entrypoint, if present
        (when (and (contains? program :entrypoint) (not (string? entry)))
          (bad! ":program/:entrypoint must be a string"))
        ;; shape of :image, if present: ref string, {:content ref}, or a map
        (when (and (contains? program :image)
                   (not (or (nil? image)
                            (string? image)
                            (map? image))))
          (bad! ":program/:image must be a content ref, {:content ref}, or a map of name -> ref or bytes"))
        (when (and (map? image)
                   (seq image)
                   (every? keyword? (keys image)))
          (bad! ":program/:image map keys must be names (strings), not keywords; use {:content ref} for a single ref"))
        ;; shape of :source-hash, if present
        (when (and (contains? program :source-hash)
                   (not (valid-ref? shash)))
          (bad! ":program/:source-hash must be a valid content ref"))
        ;; at least one content root must exist
        (when-not (or (and has-source? (some? source))
                      (and has-deps? (some? deps)))
          (bad! ":program has no content root (:source or :deps)"))
        ;; deps + entrypoint coherence
        (when (and has-deps? (map? deps) (string? entry))
          (when-not (contains? deps entry)
            (bad! (str ":program/:entrypoint " (pr-str entry)
                       " not found in :deps"))))
        ;; :source-hash, when present, must name the :source reference
        (when (and (contains? program :source-hash)
                   has-source? (some? source))
          (let [sref (source-ref source)]
            (when-not (and sref (= (normalize-ref shash) sref))
              (bad! ":program/:source-hash does not match the :source reference")))))
      (persistent! reasons))))

(defn validate
  "Structural validation of a manifest for verification only. Returns nil when
  `m` is structurally sound, else a vector of reason strings. Never throws.
  This is NOT the full manifest schema (that is yin.box.manifest/validate); it
  checks the shape the verifier needs: `:program` map, known `:program` keys,
  a content root (`:source` or `:deps`), coherent `:entrypoint`, `:source-hash`
  naming the `:source` ref, and hashes in valid syntax."
  [m]
  (when-let [rs (seq (structural-reasons m))]
    (vec rs)))


;; ===... lookup

(defn- lookup-content
  "Resolve `ref` to raw content through `lookup`, or nil when the lookup has no
  content for it. A lookup fn is called with the normalised ref, then bare hex;
  a map is indexed by the normalised ref, then bare hex. A lookup fn that
  throws is treated as a miss — verification never throws on bad input."
  [lookup ref]
  (let [norm (normalize-ref ref)
        hex (bare-hex ref)]
    (when norm
      (or (when (map? lookup)
            (if (contains? lookup norm)
              (get lookup norm)
              (get lookup hex)))
          (when (ifn? lookup)
            (try (or (lookup norm) (lookup hex))
                 (catch Throwable _ nil)))))))


;; ===... content checks

(defn- source-check
  "Verify the `:source` entry of a program. Returns nil when the source is
  absent or is inline text (nothing referenced); else a check map. A declared
  content ref must resolve through `lookup` (:missing when it does not) and
  its content must hash back to the ref (:tampered when it does not)."
  [lookup source]
  (cond
    (or (nil? source) (source-text? source)) nil

    (source-ref? source)
    (let [ref (source-ref source)
          content (lookup-content lookup ref)]
      (cond
        (nil? content) {:ok false :reason :missing :kind :source :name :source :ref ref}
        (verify-content ref content) {:ok true :kind :source :name :source :ref ref}
        :else {:ok false :reason :tampered :kind :source :name :source :ref ref}))

    :else
    {:ok false :reason :malformed :kind :source :name :source
     :detail "invalid :source entry"}))

(defn- ref-shaped?
  "True when `s` LOOKS like it was meant to be a content reference (a string
  with the sha256: prefix, or 64 hex-ish chars) even if it is malformed. Used
  to refuse treating a bad hash as inline program text."
  [s]
  (and (string? s)
       (or (str/starts-with? s hash-prefix)
           (boolean (re-matches #"[0-9a-fA-F]{64}" s)))))

(defn- dep-check
  "Verify one named dependency entry. `value` is a content reference, an inline
  String, or {:content ref} / {:content text}. A reference must resolve
  through `lookup` and its content must hash back to the ref; inline text is
  hashed directly and recorded as its own content ref. A ref-shaped string that
  is not a valid hash is :malformed (never silently treated as text). Returns a
  check map."
  [lookup kind name value]
  (let [ref (cond
              (valid-ref? value) (normalize-ref value)
              (and (map? value) (string? (:content value)) (valid-ref? (:content value)))
              (normalize-ref (:content value))
              (string? value) nil
              (and (map? value) (string? (:content value))) nil
              :else ::bad)
        inline (cond
                 (and (string? value) (not (ref-shaped? value))) value
                 (and (map? value) (string? (:content value))
                      (not (valid-ref? (:content value)))
                      (not (ref-shaped? (:content value)))) (:content value)
                 :else nil)
        content (when (and (not= ::bad ref) ref)
                  (lookup-content lookup ref))]
    (cond
      (and (not= ::bad ref) ref (some? content))
      (if (verify-content ref content)
        {:ok true :kind kind :name name :ref ref}
        {:ok false :reason :tampered :kind kind :name name :ref ref})

      (and (not= ::bad ref) ref (nil? content))
      {:ok false :reason :missing :kind kind :name name :ref ref}

      (some? inline)
      (if-let [h (content-hash inline)]
        {:ok true :kind kind :name name :ref h :inline true}
        {:ok false :reason :malformed :kind kind :name name :detail "non-string content"})

      :else
      {:ok false :reason :malformed :kind kind :name name
       :detail "dep must be a content ref, string, or {:content ...}"})))

(defn- image-entries
  "Normalise `:program/:image` to a vector of [name ref] pairs. Handles a ref
  string, {:content ref}, or a map of name -> ref / {:content ref}."
  [image]
  (cond
    (nil? image) []
    (string? image) [[:image image]]
    (and (map? image) (contains? image :content)) [[:image (:content image)]]
    (map? image) (vec image)
    :else [[:image image]]))

(defn- image-check
  "Verify one semantic-image entry [name v]. `v` must be a content ref (or
  {:content ref}) that resolves through `lookup` and hashes back to the ref.
  Returns a check map."
  [lookup [name v]]
  (let [ref (cond
              (valid-ref? v) (normalize-ref v)
              (and (map? v) (string? (:content v)) (valid-ref? (:content v)))
              (normalize-ref (:content v))
              :else nil)
        content (when ref (lookup-content lookup ref))]
    (cond
      (nil? ref)
      {:ok false :reason :malformed :kind :image :name name
       :detail "image entry must be a content ref or {:content ref}"}

      (nil? content)
      {:ok false :reason :missing :kind :image :name name :ref ref}

      (verify-content ref content)
      {:ok true :kind :image :name name :ref ref}

      :else
      {:ok false :reason :tampered :kind :image :name name :ref ref})))

(defn- dep-entries
  "All declared dependency entries as [kind name value] triples:
  `:program/:deps` (kind :entry for the `:entrypoint` key, else :dep) plus any
  manifest-level `:dependencies` map (kind :dep)."
  [m]
  (let [program (:program m)
        deps (:deps program)
        entry (:entrypoint program)
        top (:dependencies m)]
    (vec (concat
          (for [[n v] (if (map? deps) deps {})]
            [(if (= n entry) :entry :dep) n v])
          (for [[n v] (if (map? top) top {})]
            [:dep n v])))))


;; ===... verification

(defn- run-checks
  "Run every check for `manifest` against `lookup`, in a deterministic order:
  source, deps, semantic image. Returns a vector of check maps."
  [manifest lookup]
  (let [program (:program manifest)
        source-c (source-check lookup (:source program))
        dep-cs (mapv (fn [[kind name value]] (dep-check lookup kind name value))
                     (dep-entries manifest))
        image-cs (mapv (fn [e] (image-check lookup e))
                       (image-entries (:image program)))]
    (vec (concat (when source-c [source-c]) dep-cs image-cs))))

(defn- summarize
  "Build the success result from passing checks: {:ok true :verified [...]
  :content-hashes {name ref}}."
  [checks]
  {:ok true
   :verified checks
   :content-hashes (into {}
                         (keep (fn [c] (when (:ref c) [(:name c) (:ref c)])))
                         checks)})

(defn verify
  "Verify a manifest's content before execution (spec §15, §24, §44).

  `manifest` is a manifest map whose `:program` declares its content. `lookup`
  resolves content references to raw content (String or byte[]) and may be:
  - a map of hash -> content (keys \"sha256:<64hex>\" or bare hex), or
  - a fn of ref -> content (or nil).

  Checks, in order:
  1. Structure: the manifest is a map with a valid `:program` (a content root,
     coherent `:entrypoint`, `:source-hash` naming the `:source` ref, all hashes
     in valid syntax). A defect returns {:ok false :error :invalid-manifest ...}.
  2. Content: every `:source` ref, `:image` ref, `:deps` entry and top-level
     `:dependencies` entry resolves through `lookup` and re-hashes to its ref.
     A ref that cannot be resolved is :missing; one whose content hashes
     elsewhere is :tampered.

  Returns {:ok true :verified [checks] :content-hashes {name ref}} on success,
  or {:ok false :error <reason> :detail <check> :reasons <structural reasons>}
  on the first failure, where `:error` is one of :invalid-manifest, :missing,
  :tampered, :malformed. Pure and deterministic; never throws."
  [manifest lookup]
  (if-let [reasons (validate manifest)]
    {:ok false
     :error :invalid-manifest
     :reasons reasons
     :detail (first reasons)}
    (let [checks (run-checks manifest lookup)
          failure (first (filter #(false? (:ok %)) checks))]
      (if failure
        {:ok false :error (:reason failure) :detail failure}
        (summarize checks)))))

(defn verify-map
  "Verify a manifest against an inline map of hash -> content. A thin alias of
  `verify`; the map is passed through as the lookup. Returns the same shape."
  [manifest hash->content]
  (verify manifest hash->content))

(defn verified?
  "True when `verify` returns an :ok result. Never throws; bad input is false."
  [manifest lookup]
  (true? (:ok (verify manifest lookup))))
