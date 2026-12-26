(ns yin.box.lease
  "Yin.Box lease book — a PROTOTYPE resource lease book as pure data.

  HONEST SCOPE: this namespace is SUBORDINATE to the operative `dao.lease.md`
  contract, which is NOT implemented in this checkout (the engine namespace
  `dao.lease` does not exist yet). This is a prototype book, NOT the contract,
  and it is not the authoritative lease engine. It mirrors the surface of
  `dao.sandbox.lease` (`lease`, `state`, `grant`, `renew`, `release`, `judge`)
  so the rest of yin.box can be built against the same shape.

  Contract rules this book honours, and the ways in which it does not carry
  the full contract:

    * NO ABSOLUTE TIME IN FACTS. A lease fact never stores an absolute time.
      A term is written as a DURATION `{unit -> positive-int}` (e.g.
      {:ms 1000} or {:s 5}). Time enters only through explicit `now`
      arguments on the operations below. Nothing here reads a clock.
    * RECLAIM FREES THE RESOURCE, NEVER THE RECORD. A lease record is never
      removed from the book: reclaim marks it \"reclaimed\" with its cause and
      `:lease/reclaimed-at`; `:lease/resource` remains in the record.
    * JUDGE LIVES INSIDE THE POSSESSOR. There is no lease server and no
      background reaper. `judge` is a pure step function the possessor calls
      when it wants to know which leases are dead; it takes `now` explicitly
      and returns a new book plus the list of leases reclaimed on this step.
      Reclamation is reported, never performed on any external resource.
    * LIMITS OF THIS PROTOTYPE. `now` is in milliseconds and durations are
      unit-qualified, so the book is still millisecond-granular and does not
      model per-holder monotonic clocks, epochs or clock skew; `:lease/policy`
      is a plain unverified fn; `judge` is a single step with no fairness or
      ordering guarantees beyond id order. The contract's full judgement and
      evidence rules are NOT implemented here. A lease's holder that wants to
      keep its resource MUST renew from its own control flow (see `renew`).

  A lease book is a map `{:leases {id lease-map}}`. Every operation is a pure
  function from (book, args, now) to a new book.

  Reclaim causes, first that holds wins:

    :release  the holder released the lease
    :cap      (now - granted-at) >= duration of :lease/max-tenure
    :policy   the lease's :lease/policy fn returns truthy for (lease, now)
    :silence  (now - renewed-at) > duration of :lease/duration

  Lease map (at least):
    {:lease/id string :lease/holder string :lease/resource keyword|string
     :lease/duration {unit -> positive-int}|nil     ; nil disables :silence
     :lease/max-tenure {unit -> positive-int}|nil   ; nil disables :cap
     :lease/granted-at long :lease/renewed-at long  ; deltas handed in by caller
     :lease/state \"granted\"|\"released\"|\"reclaimed\"
     :lease/cause kw|nil            ; set on release (pending) and on reclaim
     :lease/released-at long|nil
     :lease/reclaimed-at long|nil
     :lease/policy (fn [lease now] truthy)|nil}
  Durations are validated by `valid-duration?` and resolved to milliseconds by
  `duration-ms` only for the arithmetic in `judge`/`renew`; the duration fact
  itself is never rewritten.")

;; ===durations================================================================

(def duration-units
  "Recognised duration units -> milliseconds per unit. Used ONLY to resolve a
  duration for arithmetic inside `judge` and `renew`; duration facts stay as
  written."
  {:ms 1
   :s 1000
   :m 60000
   :h 3600000
   :d 86400000})

(defn valid-duration?
  "True when `d` is a duration map: a non-empty map of recognised unit keywords
  to positive integers, e.g. {:ms 1000} or {:s 5 :ms 500}."
  [d]
  (boolean
   (and (map? d)
        (seq d)
        (every? (fn [[u n]]
                  (and (contains? duration-units u)
                       (integer? n)
                       (pos? n)))
                d))))

(defn duration-ms
  "Total duration of `d` in milliseconds, or nil when `d` is nil or is not a
  valid duration. `d` is left as data; only the returned number is resolved
  for arithmetic."
  [d]
  (when (valid-duration? d)
    (reduce (fn [sum [u n]] (+ sum (* n (get duration-units u)))) 0 d)))

;; ===reads====================================================================

(defn lease
  "Lease map for `id` in `book`, or nil."
  [book id]
  (get-in book [:leases id]))

(defn state
  "Lease state string (\"granted\" | \"released\" | \"reclaimed\"), or nil for an
  unknown lease id."
  [book id]
  (get (lease book id) :lease/state))

(defn- granted? [l]
  (= "granted" (:lease/state l)))

(defn- held-by? [l holder]
  (= holder (:lease/holder l)))

(defn- past-cap?
  "True when the lease has reached (or passed) its maximum tenure.
  `>=` per contract: now - granted-at >= max-tenure. A nil or invalid
  max-tenure disables the cap."
  [l now]
  (let [cap (duration-ms (:lease/max-tenure l))
        g (:lease/granted-at l)]
    (and (some? cap) (some? g) (some? now)
         (>= (- now g) cap))))

(defn- silent?
  "True when the holder has been quiet for longer than the silence window.
  Strict `>` per contract: now - renewed-at > duration. A nil or invalid
  duration disables :silence."
  [l now]
  (let [d (duration-ms (:lease/duration l))
        r (:lease/renewed-at l)]
    (and (some? d) (some? r) (some? now)
         (> (- now r) d))))

(defn- policy?
  "True when the lease map carries a :lease/policy fn that returns truthy for
  (lease, now)."
  [l now]
  (when-let [f (:lease/policy l)]
    (boolean (f l now))))

;; ===writes===================================================================

(defn grant
  "Grant (or re-grant) the lease described by `spec` at `now`.
  `spec` carries :lease/id, :lease/holder, :lease/resource, :lease/duration
  (a duration map, or nil), :lease/max-tenure (a duration map, or nil) and
  optionally :lease/policy. Extra keys are preserved. `now` is a caller-
  supplied instant; no absolute time is stored in a duration. Returns a new
  book; `book` is not mutated."
  [book spec now]
  (let [id (:lease/id spec)]
    (assoc-in book [:leases id]
              (-> spec
                  (dissoc :lease/cause :lease/released-at :lease/reclaimed-at)
                  (merge {:lease/state "granted"
                          :lease/granted-at now
                          :lease/renewed-at now})))))

(defn renew
  "The holder renews the lease at `now` from its own control flow. Only
  applies when the lease is granted, `holder` matches, and `now` is still
  before the cap (now - granted-at < max-tenure). A renewal resets the silence
  window (renewed-at := now); it never moves the cap. Otherwise returns `book`
  unchanged."
  [book id holder now]
  (let [l (lease book id)]
    (if (and (granted? l)
             (held-by? l holder)
             (not (past-cap? l now)))
      (assoc-in book [:leases id] (assoc l :lease/renewed-at now))
      book)))

(defn release
  "The holder releases the lease at `now`. Only applies when the lease is
  granted and `holder` matches. The lease becomes \"released\" (pending
  reclaim) with cause :release recorded; the next `judge` reclaims it. Only
  the resource is freed by reclaim — the record stays in the book. Otherwise
  `book` unchanged."
  [book id holder now]
  (let [l (lease book id)]
    (if (and (granted? l) (held-by? l holder))
      (assoc-in book [:leases id]
                (assoc l
                       :lease/state "released"
                       :lease/released-at now
                       :lease/cause :release))
      book)))

;; ===judge====================================================================

(defn- cause-for
  "Reclaim cause for a lease that still has to be reclaimed, or nil when the
  lease stays as it is (alive, or already reclaimed). Precedence:
  :release -> :cap -> :policy -> :silence."
  [l now]
  (cond
    ;; Already reclaimed: never reclaimed twice, cause frozen.
    (= "reclaimed" (:lease/state l)) nil
    ;; Pending reclaim: keeps the cause it was given at release.
    (= "released" (:lease/state l)) (or (:lease/cause l) :release)
    (not (granted? l)) nil
    (past-cap? l now) :cap
    (policy? l now) :policy
    (silent? l now) :silence
    :else nil))

(defn judge
  "Run the lease policy at `now` FROM INSIDE THE POSSESSOR. There is no
  background reaper: the possessor calls this step function when it wants to
  know which leases are dead. Returns
    {:book book' :reclaimed [{:lease/id id :lease/cause kw} ...]}
  where `book'` marks every dead lease \"reclaimed\" with its cause (and
  :lease/reclaimed-at now), and `reclaimed` lists them in id order. A reclaim
  marks the record; it never removes it and never mutates any resource.
  Leases that were already reclaimed are skipped: their :lease/cause and
  :lease/reclaimed-at are untouched and they never appear in `reclaimed`
  again. When nothing is reclaimed the original book is returned as-is."
  [book now]
  (let [ids (sort-by str (keys (:leases book)))]
    (reduce
     (fn [acc id]
       (let [l (get-in (:book acc) [:leases id])
             c (cause-for l now)]
         (if c
           {:book (assoc-in (:book acc) [:leases id]
                            (assoc l
                                   :lease/state "reclaimed"
                                   :lease/cause c
                                   :lease/reclaimed-at now))
            :reclaimed (conj (:reclaimed acc) {:lease/id id :lease/cause c})}
           acc)))
     {:book book :reclaimed []}
     ids)))
