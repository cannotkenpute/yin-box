(ns yin.box.runtime.protocol
  "The RuntimeProvider protocol (v0.2 spec §23) — the seam between the box and
  a concrete runtime implementation (e.g. the Yin VM or a future python3
  image provider).

  The contract is deliberately explicit: a runtime must report unsupported
  operations rather than pretend to support suspension, migration or
  instruction-level preemption. Anything not yet real returns the standard
  unsupported marker `{:unsupported <keyword> :reason \"<string>\"}` (see
  `unsupported`) — never a silent no-op and never a fake result.

  Pure data in, plain maps out; no atoms, no clock reads, no hidden state.
  The only live object threaded through a provider is the execution/context
  map handed back by the provider itself.")

;; =============================================================================
;; unsupported marker helper
;; =============================================================================

(defn unsupported
  "Build the standard unsupported-operation marker: a plain map carrying
  `:unsupported op` (a keyword naming the operation, e.g. :suspend) and
  `:reason reason` (a human-readable string explaining why it is not
  available). Honest stand-in for anything the runtime cannot yet do."
  [op reason]
  {:unsupported op :reason reason})


;; =============================================================================
;; RuntimeProvider
;; =============================================================================

(defprotocol RuntimeProvider
  "Contract every box runtime provider must implement (spec §23).

  `provider` is the provider value itself (typically a record). The remaining
  arguments are plain maps/values as documented on each method."

  (runtime-capabilities
    [provider]
    "Return a map describing what this provider honestly supports. Expected
    keys include `:evaluate` (boolean), `:suspend` (boolean), `:resume`
    (boolean), `:export-continuation` (boolean) and `:destroy` (boolean).
    A false/absent capability means the corresponding method returns the
    `unsupported` marker.")

  (compatible?
    [provider semantic-profile]
    "Return a boolean: whether this provider can honour `semantic-profile`,
    a map carrying at least `:semantic-abi` (e.g. \"yin-semantic-v1\") and
    `:uast-version` (e.g. 1) per spec §18/§20.")

  (resolve-runtime!
    [provider runtime-manifest]
    "Resolve `runtime-manifest` (an image manifest map whose `:image/type` is
    `:runtime`) into a concrete runtime descriptor. Returns a plain map with
    at least `:status` (e.g. :resolved or :unavailable) and the resolved
    runtime under `:runtime`.")

  (initialize!
    [provider resolved-runtime context]
    "Prepare a fresh execution context for `resolved-runtime` (the value
    returned by `resolve-runtime!` or its `:runtime`). `context` is a plain
    container-context map. Returns a map with at least `:status` (e.g.
    :ready) and the usable `:context` / `:vm` where relevant.")

  (evaluate!
    [provider execution program budget]
    "Run `program` (a plain map, e.g. `{:source \"...\"}`) inside `execution`
    (the container context) under `budget` (a plain map of limits such as
    `{:fuel n :wall-time-ms n}`). Returns a result map with at least
    `:status` (:ok or :error), plus `:value` / `:output` / `:vm` where the
    provider can supply them. Must catch runtime failures into :error rather
    than throw.")

  (suspend!
    [provider execution]
    "Suspend `execution` and capture a resumable state. Returns a map with at
    least `:status` (e.g. :suspended) or the `unsupported` marker when
    suspension is not implemented.")

  (resume!
    [provider continuation event]
    "Resume a previously suspended `continuation` in response to `event`
    (a plain map). Returns a map with at least `:status` or the `unsupported`
    marker when resumption is not implemented.")

  (export-continuation!
    [provider execution]
    "Export `execution`'s state as a portable continuation artifact (a map
    suitable for migration across nodes). Returns a map with at least
    `:status` or the `unsupported` marker when export is not implemented.")

  (destroy!
    [provider execution]
    "Release `execution`'s resources. Returns a map with at least `:status`
    (typically `:destroyed`)."))


;; =============================================================================
;; test provider (test double — not a real runtime)
;; =============================================================================

(defrecord TestProvider
  []
  RuntimeProvider

  (runtime-capabilities [_]
    {:evaluate true
     :suspend false
     :resume false
     :export-continuation false
     :destroy true})

  (compatible? [_ semantic-profile]
    ;; Trivial test double: compatible whenever a semantic ABI is declared.
    (boolean (:semantic-abi semantic-profile)))

  (resolve-runtime! [_ runtime-manifest]
    ;; Trivial test double: echo the manifest back as the resolved runtime.
    {:status :resolved :runtime runtime-manifest})

  (initialize! [_ resolved-runtime context]
    ;; Trivial test double: mark the given context ready.
    {:status :ready
     :context (assoc (or context {}) :status :ready :runtime resolved-runtime)})

  (evaluate! [_ execution program budget]
    ;; Trivial test double: always succeeds and echoes the program as :value.
    ;; Real providers must actually execute; this record only exercises the
    ;; protocol plumbing.
    {:status :ok
     :value program
     :execution execution
     :budget budget})

  (suspend! [_ _execution]
    (unsupported :suspend "test provider does not implement suspension"))

  (resume! [_ _continuation _event]
    (unsupported :resume "test provider does not implement resumption"))

  (export-continuation! [_ _execution]
    (unsupported :export-continuation
                 "test provider does not implement continuation export"))

  (destroy! [_ _execution]
    {:status :destroyed}))

(defn test-provider
  "Return a fresh TestProvider test double (see `->TestProvider`)."
  []
  (->TestProvider))
