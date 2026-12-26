(ns yin.box.runtime.python3.adapter
  "The Python3Runtime protocol (§20) and the real Yin.VM provider.

  A `Python3Runtime` realization is a provider value plus a plain-map
  container context carrying a live Yin semantic VM over `yin.box.adapter`.
  This is the honest seam for v0.2: only the source-level verified subset of
  the engine is wired (expressions, `print`, single-line `def` + call). The
  parts the engine does not expose through the audited adapter surface —
  module loading, input delivery, suspension and continuation mobility — are
  NOT silently no-op'ed: every one returns the shared unsupported marker
  `{:unsupported <keyword> :reason \"<string>\"}`. Likewise `load-image!`,
  since image resolution lives in the image layer and this provider owns no
  content store.

  The `budget` argument of `evaluate!` is accepted for protocol compatibility
  and observed only via `:ms`; hard resource limits are a later milestone."
  (:require [clojure.string :as str]
            [yin.box.adapter :as ad]))


;; =============================================================================
;; protocol (§20)
;; =============================================================================

(defprotocol Python3Runtime
  (load-image!
    [runtime image-hash]
    "Load a Python3 image identified by `image-hash`. Returns the loaded image
    descriptor or an unsupported marker.")
  (compile-source!
    [runtime source options]
    "Compile Python `source` to a Yin AST. `options` is a map of compiler
    options (currently ignored). Throws on syntax outside the supported
    subset, exactly as yin.box.adapter/compile-source does.")
  (create-context!
    [runtime image execution-context]
    "Create a fresh container context for `image` under `execution-context`.
    Returns {:vm <vm> :status :ready :output []}.")
  (load-module!
    [runtime context module-name]
    "Load a module into `context`. Unsupported in v0.2 — returns the marker.")
  (evaluate!
    [runtime context program budget]
    "Compile and evaluate `program` on the context's VM. `program` may be a
    Python source string, {:source <string>}, or {:ast <ast>}. Returns
    {:vm <vm> :status :ok|:error :value <v> :output [<line> ...] :ms <long>}
    (plus :error \"<message>\" on failure). Never throws.")
  (deliver-input!
    [runtime context input-event]
    "Deliver an input event to `context`. Unsupported in v0.2 — returns the
    marker.")
  (inspect-context
    [runtime context]
    "Summarize `context`: status, output, value and whether a VM is present.")
  (suspend!
    [runtime context]
    "Suspend `context`. Unsupported in v0.2 — returns the marker.")
  (export-continuation!
    [runtime context]
    "Export a portable continuation for `context`. Unsupported in v0.2 —
    returns the marker.")
  (restore-continuation!
    [runtime descriptor]
    "Restore a continuation from `descriptor`. Unsupported in v0.2 — returns
    the marker.")
  (destroy!
    [runtime context]
    "Destroy `context`. Returns {:status :destroyed}."))


;; =============================================================================
;; helpers
;; =============================================================================

(defn- unsupported
  "The shared unsupported marker (shared vocabulary of the v0.2 contract)."
  [op reason]
  {:unsupported op :reason reason})

(defn- ast-of
  "Resolve what `program` names to a Yin AST: a source string, {:source s},
  {:ast ast}, or a pre-built AST."
  [program]
  (cond
    (string? program) (ad/compile-source program)
    (and (map? program) (string? (:source program))) (ad/compile-source (:source program))
    (and (map? program) (contains? program :ast)) (:ast program)
    :else program))

(defn- error-message
  "Best-effort human message for a Throwable (class name when blank)."
  [^Throwable t]
  (let [m (ex-message t)]
    (if (str/blank? m) (.getName (class t)) m)))


;; =============================================================================
;; the real Yin.VM provider
;; =============================================================================

(defrecord YinProvider []
  Python3Runtime

  (load-image! [_ image-hash]
    (unsupported :load-image
                 (str "Yin provider has no image store; image resolution is done "
                      "by the image layer (image-hash=" (pr-str image-hash) ")")))

  (compile-source! [_ source _options]
    (ad/compile-source source))

  (create-context! [_ _image _execution-context]
    {:vm (ad/create-vm {})
     :status :ready
     :output []})

  (load-module! [_ _context module-name]
    (unsupported :load-module
                 (str "module loading is not wired to the engine yet (module="
                      (pr-str module-name) ")")))

  (evaluate! [_ context program _budget]
    (let [started (System/currentTimeMillis)
          vm0 (or (:vm context) (ad/create-vm {}))]
      (try
        (let [ast (ast-of program)
              vm' (ad/eval-ast vm0 ast)]
          {:vm vm'
           :status :ok
           :value (ad/value vm')
           :output (ad/output vm')
           :ms (- (System/currentTimeMillis) started)})
        (catch Throwable t
          {:vm vm0
           :status :error
           :value nil
           :error (error-message t)
           :output (ad/output vm0)
           :ms (- (System/currentTimeMillis) started)}))))

  (deliver-input! [_ _context input-event]
    (unsupported :deliver-input
                 (str "interactive input delivery is not wired to the engine yet (event="
                      (pr-str input-event) ")")))

  (inspect-context [_ context]
    (let [vm (:vm context)]
      {:status (:status context)
       :output (if vm (ad/output vm) [])
       :value (if vm (ad/value vm) nil)
       :has-vm (some? vm)}))

  (suspend! [_ _context]
    (unsupported :suspend
                 "engine park/resume is unaudited for portability; suspension is a later milestone"))

  (export-continuation! [_ _context]
    (unsupported :export-continuation
                 "engine export-continuation is unaudited for portability; mobility is a later milestone"))

  (restore-continuation! [_ _descriptor]
    (unsupported :restore-continuation
                 "engine restore-continuation is unaudited for portability; mobility is a later milestone"))

  (destroy! [_ _context]
    {:status :destroyed}))


(def yin-provider
  "The real Yin.VM-backed Python3Runtime provider instance."
  (->YinProvider))
