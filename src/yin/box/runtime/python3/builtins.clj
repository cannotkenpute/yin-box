(ns yin.box.runtime.python3.builtins
  "Builtin function table for the python3:core runtime (contract §16).

  Self-contained data module over plain maps. Only `print` is actually wired
  into the engine today (verified in docs/CONTRACT-v0.2.md); every other
  builtin is declared :planned and must not be reported as runnable.

  Shape of `builtins`:
    {name-string {:arity n | :variadic
                  :policy :allowed | :restricted
                  :status :available | :planned}}

  `restricted` maps dangerous builtin names to a human-readable policy string.
  `policy-of` returns that policy string for restricted names and the
  :allowed / :restricted keyword for ordinary table entries."
)

(def restricted
  "Dangerous builtins and the policy that governs them."
  {"open"       "scoped-vfs"
   "__import__" "semantic-resolver"
   "eval"       "disabled"
   "exec"       "disabled"
   "compile"    "disabled-or-cap"
   "globals"    "guest-only"
   "getattr"    "guest-only"
   "setattr"    "guest-only"})

(def ^:private allowed-builtins
  "Ordinary builtins: name -> [arity status]. Only `print` is wired today."
  {"print"      [:variadic :available]
   "len"        [1         :planned]
   "range"      [:variadic :planned]
   "int"        [:variadic :planned]
   "str"        [:variadic :planned]
   "abs"        [1         :planned]
   "min"        [:variadic :planned]
   "max"        [:variadic :planned]
   "sum"        [:variadic :planned]
   "pow"        [:variadic :planned]
   "list"       [:variadic :planned]
   "dict"       [:variadic :planned]
   "set"        [:variadic :planned]
   "tuple"      [:variadic :planned]
   "bool"       [:variadic :planned]
   "float"      [:variadic :planned]
   "round"      [:variadic :planned]
   "sorted"     [:variadic :planned]
   "reversed"   [1         :planned]
   "enumerate"  [:variadic :planned]
   "zip"        [:variadic :planned]
   "map"        [:variadic :planned]
   "filter"     [2         :planned]
   "all"        [1         :planned]
   "any"        [1         :planned]
   "type"       [1         :planned]
   "isinstance" [2         :planned]
   "repr"       [1         :planned]})

(def builtins
  "Full builtin table. Restricted names are listed with :policy :restricted
  and :status :planned — none of them is wired into the engine yet."
  (merge
   (into {}
         (map (fn [[n [arity status]]]
                [n {:arity arity :policy :allowed :status status}]))
         allowed-builtins)
   (into {}
         (map (fn [n]
                [n {:arity :variadic :policy :restricted :status :planned}]))
         (keys restricted))))

(defn available?
  "True only when `name` is wired into the runtime (:status :available)."
  [name]
  (= :available (:status (get builtins name))))

(defn policy-of
  "Policy for `name`: the policy string for restricted builtins, the policy
  keyword (:allowed / :restricted) for table entries, nil when unknown."
  [name]
  (if (contains? restricted name)
    (get restricted name)
    (:policy (get builtins name))))
