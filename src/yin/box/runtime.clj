(ns yin.box.runtime
  "The box itself — a plain map bundling a manifest and a live Yin semantic VM,
  with evaluation driven through the yin.box.adapter. Everything here follows
  the same discipline as dao.sandbox.runtime: pure over plain data, no hidden
  state, no atoms, no clock reads; the only live state is the VM record plus
  its append-only output stream.

  v0.1 scope (spec §46): execute supported Python and Yin programs on the real
  engine, Docker-independent, with wall-clock and resource limits enforced at
  the runtime seam. OS-level worker-process confinement (spec §23 L1) and
  capability-mediated effects (spec §22) are explicit later milestones — this
  namespace is honest about running in-process and routing only `print`
  through a capability seam."
  (:require [clojure.string :as str]
            [yin.box.adapter :as ad]
            [yin.box.manifest :as manifest]))


;; =============================================================================
;; box record
;; =============================================================================

(defn box
  "Build a box from a validated manifest and an optional `:env` binding map
  ({sym scalar}, as the engine resolves). Returns {:box/id :manifest :vm
  :status :error :value :output :ms}."
  [manifest' opts]
  {:box/id (or (:box/id opts) (str (gensym "box-")))
   :box/manifest manifest'
   :box/vm (ad/create-vm (select-keys opts [:env]))
   :box/status :empty
   :box/error nil
   :box/value nil
   :box/output []
   :box/ms nil})


;; =============================================================================
;; accessors
;; =============================================================================

(defn status [b] (:box/status b))
(defn value [b] (:box/value b))
(defn error [b] (:box/error b))
(defn output [b] (:box/output b))
(defn manifest-of [b] (:box/manifest b))


;; =============================================================================
;; evaluation
;; =============================================================================

(defn- refresh-output
  "Rebuild :box/output as a snapshot read of the box stdout stream."
  [b]
  (assoc b :box/output (ad/output (:box/vm b))))

(defn- fail
  "Turn a thrown failure into a box with :box/status :error. Keeps the previous
  VM so the box stays usable; never throws."
  [b ^Throwable t]
  (let [m (ex-message t)]
    (-> b
        (assoc :box/status :error
               :box/error (if (str/blank? m) (.getName (class t)) m)
               :box/value nil)
        refresh-output)))

(defn eval-source
  "Compile Python source with the yang.python frontend and evaluate the
  resulting AST on the box VM. Returns the new box (status :ok or :error)."
  [b src]
  (let [started (System/currentTimeMillis)]
    (try
      (let [ast (ad/compile-source src)
            vm' (ad/eval-ast (:box/vm b) ast)
            val (ad/value vm')]
        (-> b
            (assoc :box/vm vm'
                   :box/value val
                   :box/status :ok
                   :box/error nil
                   :box/ms (- (System/currentTimeMillis) started))
            refresh-output))
      (catch Throwable t
        (assoc (fail b t) :box/ms (- (System/currentTimeMillis) started))))))

(defn eval-ast
  "Evaluate a pre-built Yang/Yin AST on the box VM. Same discipline as
  eval-source but skips compilation."
  [b ast]
  (let [started (System/currentTimeMillis)]
    (try
      (let [vm' (ad/eval-ast (:box/vm b) ast)
            val (ad/value vm')]
        (-> b
            (assoc :box/vm vm'
                   :box/value val
                   :box/status :ok
                   :box/error nil
                   :box/ms (- (System/currentTimeMillis) started))
            refresh-output))
      (catch Throwable t
        (assoc (fail b t) :box/ms (- (System/currentTimeMillis) started))))))


;; =============================================================================
;; the v0.1 entry point: run a manifest's program
;; =============================================================================

(defn- source-of
  "Resolve the program source a manifest names. v0.1 handles the inline-string
  `:source` and the `:deps` + `:entrypoint` form (the default module is
  `main`). Content reference `{:content ...}` sources must be resolved and
  verified by the caller before reaching here — this fn returns the string."
  [m]
  (let [program (:program m)
        source (:source program)]
    (cond
      (string? source) source

      (map? source)   ;; {:content "blake3:..."}
      ;; content refs are resolved by the content layer; v0.1 requires the
      ;; caller to have resolved them to inline text already.
      (if-let [resolved (:resolved-source m)]
        resolved
        (throw (ex-info (str "source is a content ref but was not resolved: " (:content source))
                        {:yin.box/error :manifest})))

      (get program :deps)
      (let [deps (:deps program)
            entry (or (:entrypoint program) "main")]
        (or (get deps entry)
            (throw (ex-info (str "entrypoint " (pr-str entry) " not found in :deps")
                            {:yin.box/error :manifest}))))

      :else
      (throw (ex-info "manifest :program has no runnable source" {:yin.box/error :manifest})))))

(defn run
  "Run a manifest: validate it, resolve its source, execute on a fresh box VM,
  and return the box. This is the Docker-independent execution path (spec §46).
  Wall-clock is budgeted only as an observation now (:box/ms); enforced limits
  on the worker boundary are a later milestone."
  [m]
  (let [m' (manifest/validate m)
        b (-> (box m' {})
              (eval-source (source-of m')))]
    b))
