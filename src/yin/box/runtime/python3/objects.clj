(ns yin.box.runtime.python3.objects
  "Python 3 object model for the `python3:core` runtime (spec §13).

  Portable, self-contained representation of Python values as plain Clojure
  data. A first-class Python object is a map:

      {:object/id    <long>
       :object/type  <python type keyword>
       :object/value <any>}

  Object ids are allocated from a process-local counter; they give stable
  logical identity within a run but are NOT persisted and NOT cryptographic.
  Status: representation only — the Yin.VM engine cannot yet run lists,
  dicts, sets, classes, instances or generators (see docs/CONTRACT-v0.2.md);
  this namespace does not claim execution of those types.")

(def types
  "The set of Python type keywords known to the object model (spec §13)."
  #{:python/none
    :python/bool
    :python/int
    :python/float
    :python/str
    :python/bytes
    :python/tuple
    :python/list
    :python/dict
    :python/set
    :python/function
    :python/class
    :python/instance
    :python/generator})

(def ^:private next-id
  "Process-local counter for :object/id allocation (monotonic, not persisted)."
  (atom 0))

(defn- fresh-id!
  "Allocate the next object id as a long (starts at 1)."
  []
  (long (swap! next-id inc)))

(defn type-of
  "Return the Python type keyword for the Clojure value `v`, or nil when the
  value has no mapping in the object model.

  nil -> :python/none, boolean -> :python/bool, integer -> :python/int,
  double -> :python/float, string -> :python/str, bytes -> :python/bytes,
  vector -> :python/list, map -> :python/dict, set -> :python/set,
  fn -> :python/function."
  [v]
  (cond
    (nil? v)          :python/none
    (boolean? v)      :python/bool
    (integer? v)      :python/int
    (float? v)        :python/float
    (string? v)       :python/str
    (bytes? v)        :python/bytes
    (vector? v)       :python/list
    (map? v)          :python/dict
    (set? v)          :python/set
    (fn? v)           :python/function
    :else             nil))

(defn make-object
  "Create a Python object map for `type` (a :python/* keyword in `types`) and
  `value`. Allocates a fresh long :object/id. Throws ex-info {:yin.box/error
  :python-object} when `type` is not a known python type keyword."
  [type value]
  (when-not (contains? types type)
    (throw (ex-info (str "unknown python type: " (pr-str type))
                    {:yin.box/error :python-object :type type})))
  {:object/id    (fresh-id!)
   :object/type  type
   :object/value value})

(defn object?
  "True when `v` is a well-formed Python object map: a map carrying a long
  :object/id, a known :object/type keyword, and an :object/value key."
  [v]
  (and (map? v)
       (contains? v :object/id)
       (contains? v :object/type)
       (contains? v :object/value)
       (integer? (:object/id v))
       (contains? types (:object/type v))))
