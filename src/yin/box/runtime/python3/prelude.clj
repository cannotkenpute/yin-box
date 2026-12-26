(ns yin.box.runtime.python3.prelude
  "The Python semantic prelude for `python3:core` (contract v0.2 §4).

  Declares, honestly, which builtins exist in the prelude at v0.2: only `print`
  is wired into the live Yin.VM (`yin.box.adapter/create-vm` installs it as a
  store-backed primitive writing to the box stdout stream). Every other builtin
  named in the builtin table is declared `:planned` — present in the semantic
  surface, NOT yet runnable. Nothing here fakes a builtin or silently no-ops.

  Self-contained over plain data + `yin.box.adapter`; never requires a sibling
  `yin.box.runtime.python3.*` namespace."
  (:require [yin.box.adapter :as adapter]))

(def ^:private planned-builtins
  "Builtin names declared in the python3 builtin table but not yet wired."
  ["len" "range" "int" "str" "abs" "min" "max" "sum" "pow"
   "list" "dict" "set" "tuple" "bool" "float" "round"
   "sorted" "reversed" "enumerate" "zip" "map" "filter"
   "all" "any" "type" "isinstance" "repr"])

(def prelude
  "Map of builtin name (string) → `{:status :available|:planned}`.
  `print` is `:available` (installed on the VM by `install-print!`);
  every other builtin in the table is `:planned` (declared, not yet wired)."
  (reduce (fn [m n] (assoc m n {:status :planned}))
          {"print" {:status :available}}
          planned-builtins))

(defn installed?
  "True iff `vm`'s store carries the box stdout stream under
  `yin.box.adapter/stdout-stream-key` — i.e. the `print` primitive is wired."
  [vm]
  (boolean
   (and (map? vm)
        (contains? (:store vm) adapter/stdout-stream-key))))

(defn install-print!
  "Return a VM with the `print` primitive installed. `yin.box.adapter/create-vm`
  already wires `print` to a fresh box stdout stream under `stdout-stream-key`,
  so this builds a fresh VM via it. (If `vm` already has the stdout stream, a
  fresh VM is still built per the contract's simplest path.)"
  [vm]
  (adapter/create-vm {}))
