(ns yin.box.adapter
  "YinRuntime adapter — the thin, verified seam between yin.box and the actual
  Yin.VM engine. This namespace deliberately wraps only the surface that the
  dao.sandbox integration already exercises: semantic-VM construction, `print`
  as a store-backed primitive, AST compilation via yang.python, and
  `vm/eval`/`vm/value`. Everything here is plain data in / plain data out; the
  only live state is the VM record plus the append-only output stream.

  The spec (§10) proposes `step!`, `resume!`, interrupt and continuation
  export/import as a fuller protocol. Those are deliberately NOT here: the
  engine's `park-continuation` / `resume-continuation` / `export-continuation`
  are real but unaudited for portability (spec §3, §47 honesty table). This
  adapter exposes only what is source-level verified today; the mobility
  surface is a later milestone (spec v0.4)."
  (:require [clojure.string :as str]
            [dao.stream :as ds]
            [yang.python :as py]
            [yin.vm :as vm]
            [yin.vm.semantic :as sem]))

(def stdout-stream-key
  "Store key (inside the VM record's :store) holding the box stdout DaoStream."
  :yin.box/stdout)


;; =============================================================================
;; VM construction / stdout
;; =============================================================================

(defn- print-primitive
  "Build the `print` primitive: appends one line (space-joined args) to the
  box stdout DaoStream and returns nil, matching Python's print."
  [out-stream]
  (fn [& args]
    (ds/put! out-stream (str/join " " (map str args)))
    nil))

(defn create-vm
  "Create a fresh Yin semantic VM wired for a box.

  `opts` carries optional `:env` (a {sym scalar}) and `:memory-bytes` (ignored
  by the JVM engine — the OS enforces memory; the value is retained for the
  manifest/contract layer). Returns the VM; the stdout stream is parked under
  `stdout-stream-key` in the VM's :store, assoc-in'ed AFTER construction because
  sem/create-vm builds the record itself and drops extra opts keys."
  [opts]
  (let [out-stream (ds/open! {:type :ringbuffer :capacity nil})
        prims (merge vm/primitives {'print (print-primitive out-stream)})]
    (-> (sem/create-vm {:env (:env opts)
                        :primitives prims})
        (assoc-in [:store stdout-stream-key] out-stream))))


;; =============================================================================
;; Output reading
;; =============================================================================

(defn read-lines
  "Read every line currently on a cursor-based DaoStream from position 0.
  Non-destructive: the cursor advances, the stream is untouched, so any number
  of readers see the same lines."
  [stream]
  (if (nil? stream)
    []
    (loop [cursor {:position 0}
           acc []]
      (let [res (ds/next stream cursor)]
        (if (map? res)
          (recur (:cursor res) (conj acc (:ok res)))
          (vec acc))))))

(defn output
  "All lines printed so far, as a snapshot read of the VM's stdout stream."
  [vm']
  (read-lines (get-in vm' [:store stdout-stream-key])))


;; =============================================================================
;; Evaluation
;; =============================================================================

(defn eval-ast
  "Evaluate a Yang/Yin AST on `vm`, returning the new VM. Throws on compile/VM
  failure; callers wrap to capture the error instead."
  [vm' ast]
  (vm/eval vm' ast))

(defn compile-source
  "Compile Python source into a Yin AST via the yang.python frontend.
  Throws on a syntax/parse error (a subset the frontend does not support —
  imports, lists, dicts, loops, assignment — raises here)."
  [src]
  (py/compile src))

(defn value
  "Current result value of the VM, or nil if not computed."
  [vm']
  (vm/value vm'))
