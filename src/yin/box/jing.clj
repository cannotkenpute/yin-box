(ns yin.box.jing
  "Yin.Box Jing — a DaoJing mirror: a content-addressed, immutable, deduping
  blob store on the local filesystem.

  Layout: <dir>/segments/<sha256-hex>  (lowercase hex, WITHOUT the \\\"sha256:\\\"
  prefix). Public refs carry the prefix: \\\"sha256:<64hex>\\\". Same bytes ->
  same ref -> written once; no hash is ever rewritten, so a ref is valid
  forever.

  This module is a plain local-directory blob store, NOT a distributed store:
  there is no replication, no garbage collection, and no cross-host sync.
  Content addressing covers only the BYTES of a blob — a ref says nothing about
  who wrote them or whether they are safe to execute. Callers verify content
  before trusting it (spec §15).

  `manifest` here is the store's content index. A content-hash of a NAMED SET
  OF BLOBS (a directory listing) is `dir-manifest`."
  (:require [clojure.string :as str])
  (:import (java.nio.charset StandardCharsets)
           (java.nio.file Files FileAlreadyExistsException LinkOption Path Paths
                          StandardCopyOption)
           (java.nio.file.attribute FileAttribute)
           (java.security MessageDigest)
           (java.util Arrays)))

(def hash-prefix
  "Prefix carried by every public content reference."
  "sha256:")

(def hex-pattern
  "Shape of a bare sha256 digest: 64 lowercase hex characters."
  #"[0-9a-f]{64}")

;; =============================================================================
;; Hashing
;; =============================================================================

(defn- hex-of
  "Lowercase 64-char hex encoding of a byte array."
  ^String [^bytes bs]
  (let [sb (StringBuilder.)]
    (doseq [b bs]
      (.append sb (format "%02x" (bit-and (int b) 0xff))))
    (.toString sb)))

(defn- digest
  "SHA-256 digest of `bs` as a 32-byte array."
  ^bytes [^bytes bs]
  (.digest (MessageDigest/getInstance "SHA-256") bs))

(defn- to-bytes
  "Coerce a String (UTF-8) or byte[] to byte[]. Throws on anything else. A
  byte[] is copied, so a caller that reuses its buffer after a put! cannot
  change the bytes the hash promised."
  ^bytes [x]
  (cond
    (bytes? x) (Arrays/copyOf ^bytes x (alength ^bytes x))
    (string? x) (.getBytes ^String x StandardCharsets/UTF_8)
    :else (throw (IllegalArgumentException.
                  (str "yin.box.jing: expected byte[] or String, got "
                       (pr-str (class x)))))))

(defn- bare-hex
  "Strip the \\\"sha256:\\\" prefix when present. Returns the 64-char hex digest,
  or nil when `ref` is not a usable ref at all (not a valid hex digest)."
  [ref]
  (let [s (cond
            (keyword? ref) (name ref)
            (string? ref) ref
            :else nil)
        s (if (and s (str/starts-with? s hash-prefix))
            (subs s (count hash-prefix))
            s)]
    (when (and s (re-matches hex-pattern s))
      s)))

(defn- digest-hash
  "Public content ref (\\\"sha256:<64hex>\\\") of a byte array."
  [^bytes bs]
  (str hash-prefix (hex-of (digest bs))))

(defn content-hash
  "Deterministic content ref of `bytes-or-string` (String is UTF-8): the
  \\\"sha256:<64hex>\\\" string. Pure: same bytes always give the same ref, and
  nothing is stored. Throws on any type other than String or byte[]."
  [bytes-or-string]
  (digest-hash (to-bytes bytes-or-string)))

;; =============================================================================
;; Store handle + paths
;; =============================================================================

(defn- abs-dir
  "Absolute, normalized string form of a directory path."
  ^String [dir]
  (str (.normalize (.toAbsolutePath (Paths/get ^String (str dir) (make-array String 0))))))

(defn- segments-dir
  "The `segments/` directory of `store` as a Path."
  ^Path [store]
  (.resolve ^Path (Paths/get ^String (:dir store) (make-array String 0)) "segments"))

(defn- segment-path
  "Path of the segment file for `ref`, or nil when `ref` is not a valid digest."
  ^Path [store ref]
  (when-let [hex (bare-hex ref)]
    (.resolve (segments-dir store) hex)))

(defn- no-links
  "Empty varargs array for java.nio.file calls that take LinkOption..."
  []
  (make-array LinkOption 0))

(defn- is-file?
  "True when `p` is a regular file (does not follow symlinks)."
  [p]
  (and p (Files/isRegularFile ^Path p (no-links))))

(defn- is-dir?
  "True when `p` is a directory (does not follow symlinks)."
  [p]
  (and p (Files/isDirectory ^Path p (no-links))))

;; =============================================================================
;; Store lifecycle
;; =============================================================================

(defn create
  "Create (or open) a Jing store rooted at `dir`, creating the directory tree
  as needed. Returns {:dir \\\"/abs/path\\\"} — a plain map, the only state a
  store carries. Safe to call on an existing store (idempotent)."
  [dir]
  (let [d (Paths/get (abs-dir dir) (make-array String 0))]
    (Files/createDirectories (.resolve d "segments") (make-array FileAttribute 0))
    {:dir (str d)}))

;; =============================================================================
;; Writing
;; =============================================================================

(defn- write-once!
  "Write `bs` to `target` only when `target` does not already exist. The bytes
  go to a temp file in the same directory and are then moved into place, so a
  reader never observes a partial segment. Idempotent; an existing segment is
  never rewritten."
  [^Path target ^bytes bs]
  (when-not (Files/exists target (no-links))
    (let [parent (.getParent target)
          tmp (Files/createTempFile parent ".jing-" ".tmp" (make-array FileAttribute 0))]
      (try
        (Files/write tmp bs (make-array java.nio.file.OpenOption 0))
        (try
          (Files/move tmp target
                      (into-array java.nio.file.CopyOption [StandardCopyOption/ATOMIC_MOVE]))
          (catch FileAlreadyExistsException _ nil))
        (finally
          (Files/deleteIfExists tmp))))))

(defn put!
  "Store `bytes-or-string` (byte[] or String, UTF-8 for String). Returns
  {:hash \\\"sha256:<64hex>\\\" :size n}. Idempotent: identical bytes hash to
  the same ref and are written once. Throws on any type other than String or
  byte[]."
  [store bytes-or-string]
  (let [bs (to-bytes bytes-or-string)
        h (digest-hash bs)
        p (segment-path store h)]
    (write-once! p bs)
    {:hash h :size (alength bs)}))

;; =============================================================================
;; Reading
;; =============================================================================

(defn- read-segment
  "Raw byte[] for `ref`, or nil when absent or not a valid ref."
  [store ref]
  (when-let [^Path p (segment-path store ref)]
    (when (is-file? p)
      (Files/readAllBytes p))))

(defn get-bytes
  "The stored byte[] for `ref`, or nil if absent or not a valid ref. A ref may
  be given with or without the \\\"sha256:\\\" prefix. Returns the stored bytes
  as-is: integrity of the read is the caller's check (see `verify`)."
  [store ref]
  (read-segment store ref))

(defn get-string
  "The stored content of `ref` decoded as UTF-8, or nil if absent or not a
  valid ref. Note: decoding is lossy for non-UTF-8 blobs — use `get-bytes` when
  the exact bytes matter."
  [store ref]
  (when-let [bs (read-segment store ref)]
    (String. ^bytes bs StandardCharsets/UTF_8)))

(defn exists?
  "True when `ref` names a segment present in the store, else false. Never
  throws: an invalid ref is simply absent."
  [store ref]
  (boolean
   (when-let [p (segment-path store ref)]
     (is-file? p))))

(defn verify
  "True when the bytes stored under `ref` hash back to `ref` itself. Absent or
  invalid refs verify false (never throws). A content store should be able to
  prove a read; a caller that distrusts the disk checks here."
  [store ref]
  (let [expected (bare-hex ref)]
    (if-not expected
      false
      (if-let [bs (read-segment store ref)]
        (= expected (hex-of (digest bs)))
        false))))

(defn list-hashes
  "Every ref present in the store, each with the \\\"sha256:\\\" prefix, sorted
  ascending. A missing segments directory is an empty store, not an error."
  [store]
  (let [^Path seg (segments-dir store)]
    (if-not (is-dir? seg)
      []
      (with-open [s (Files/list seg)]
        (->> (.toList s)
             (filter is-file?)
             (map #(str (.getFileName ^Path %)))
             (filter #(re-matches hex-pattern %))
             (sort)
             (mapv #(str hash-prefix %)))))))

;; =============================================================================
;; Manifests
;; =============================================================================

(defn manifest
  "Content index of a store: {:version 1 :segments {ref {:size n}}} over the
  refs currently present, in a sorted map by ref. This describes the store;
  it is not the content-hash of a named blob set — that is `dir-manifest`."
  [store]
  {:version 1
   :segments (into (sorted-map)
                   (for [h (list-hashes store)
                         :let [p (segment-path store h)]
                         :when (is-file? p)]
                     [h {:size (Files/size ^Path p)}]))})

(defn canonical-bytes
  "Canonical serialization of a directory manifest: UTF-8 bytes of the line
  \"yin.box.jing/dir-manifest v1\" followed by one \"<name> <ref>\" line per
  entry, entries sorted by name. The manifest is a set: map order never leaks
  into the hash. A String name is content only where a blob is named; a ref is
  recognized by its shape, never by position."
  ^bytes [entries]
  (let [lines (->> entries
                   (sort-by (comp str first))
                   (map (fn [[name ref]] (str name " " ref))))]
    (.getBytes (str "yin.box.jing/dir-manifest v1\n"
                    (str/join "\n" lines)
                    (if (seq lines) "\n" ""))
               StandardCharsets/UTF_8)))

(defn dir-manifest
  "Content-hash a NAMED SET OF BLOBS. `entries` maps a name (string) to either
  the blob's content ref (\"sha256:<64hex>\", or bare hex) or the bytes
  itself (byte[] or String, stored first). Returns
  {:manifest-hash \"sha256:<64hex>\" :entries {name ref}}. The hash covers
  the names and their content refs, in name order, so the same named set always
  gives the same manifest hash, and binding a new name changes it. Entries are
  not copied; a named entry is the ref it was given (or the ref `put!` just
  returned). A String value is CONTENT unless it has the shape of a ref (a
  64-hex digest, bare or prefixed) — so a name pointing at a blob can never be
  confused with a name pointing at the text of a ref. Throws on a name that is
  not a string or a value that is not bytes, a string, or a ref."
  [store entries]
  (when-not (map? entries)
    (throw (IllegalArgumentException. "yin.box.jing: dir-manifest expects a map of name -> ref or bytes")))
  (let [resolved (into (sorted-map)
                       (map (fn [[name v]]
                              (when-not (string? name)
                                (throw (IllegalArgumentException.
                                        (str "yin.box.jing: manifest name must be a string, got "
                                             (pr-str name)))))
                              [name (cond
                                      (bytes? v) (:hash (put! store v))
                                      (string? v) (let [h (bare-hex v)]
                                                    (if h
                                                      (str hash-prefix h)
                                                      (:hash (put! store v))))
                                      :else (throw (IllegalArgumentException.
                                                    (str "yin.box.jing: manifest value for "
                                                         name " must be a content ref or bytes"))))])
                            entries))]
    {:manifest-hash (digest-hash (canonical-bytes resolved))
     :entries resolved}))
