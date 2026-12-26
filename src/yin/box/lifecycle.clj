(ns yin.box.lifecycle
  "Yin.Box lifecycle — a pure state machine over box states (spec §18).

  A box state is a plain map:

    {:box/state  keyword   ;; one of `states`
     :epoch      integer   ;; execution epoch, strictly increasing
     :provider   keyword   ;; the provider whose interpreter is the authority
     :box/reason keyword}  ;; optional, set on terminal failure/revocation

  Transitions are pure functions. Each one validates the previous state, the
  execution epoch, and the requested provider authority, and either returns the
  next state map or a structured error map:

    {:yin.box/error :lifecycle
     :reason        keyword   ;; :invalid-box / :invalid-transition / :bad-epoch /
                              ;; :stale-epoch / :provider-mismatch / :provider-missing /
                              ;; :missing-reason
     :from          keyword   ;; previous state (when known)
     :to            keyword}  ;; attempted target state

  No server, no registry, no lease: datom.world has no lease server and the
  provider's own interpreter is the only authority. `:provider` is the authority
  identity, checked only for consistency across a transition — this namespace
  never grants or judges capabilities, it just records who holds authority.
  There are no atoms and no clock: time is not an input, and `now` is not read.
  Every function is total — an invalid transition is a value, never a throw.

  Prototype-grade (v0.1): the transition table below is a conservative reading
  of §18. Restart of a suspended box is modelled as a new epoch (a checkpoint /
  replay concern, spec §17) rather than an in-place resurrection; `:suspended`
  may therefore resume in place, while `:stopped` is terminal."
  (:refer-clojure :exclude [declare])
  (:require [clojure.core]))

;; ===states================================================================

(def states
  "Every box state the lifecycle machine knows."
  #{:declared :reserved :running :suspended :stopped :failed :revoked :terminated})

(def terminal-states
  "States with no outgoing transitions (terminal failure / end of life)."
  #{:failed :revoked :terminated})

(def initial-state
  "The state a freshly declared box starts in."
  :declared)


;; ===transition-table======================================================

(def transitions
  "Allowed state transitions: from -> #{to ...}. Terminal states are absent
  from the map, so `allowed?` is false for them."
  {:declared   #{:reserved :failed :revoked :terminated}
   :reserved   #{:running :failed :revoked :terminated}
   :running    #{:suspended :stopped :failed :revoked :terminated}
   :suspended  #{:running :stopped :failed :revoked :terminated}
   :stopped    #{:terminated}
   :terminated #{}})


;; ===errors================================================================

(defn error?
  "True when `x` is a structured lifecycle error map."
  [x]
  (and (map? x) (= :lifecycle (:yin.box/error x))))

(defn- fail
  "Build a structured lifecycle error value."
  [reason msg from to]
  (merge {:yin.box/error :lifecycle
          :reason reason
          :message msg
          :from from
          :to to}))

(defn- bad-transition
  "Error for a disallowed from->to transition."
  [from to msg]
  (fail :invalid-transition (or msg (str "cannot transition " from " -> " to)) from to))


;; ===validation============================================================

(defn valid-box?
  "True when `box` is a well-formed state map: a known keyword state, a
  non-negative integer epoch (nil only before a box is first declared), and a
  keyword provider (nil only while `:declared`)."
  [box]
  (and (map? box)
       (contains? states (:box/state box))
       (let [state (:box/state box)
             epoch (:epoch box)
             provider (:provider box)]
         (and (or (nil? epoch) (and (integer? epoch) (not (neg? epoch))))
              (or (nil? provider) (keyword? provider))
              (or (some? provider) (= :declared state))
              (or (some? epoch) (= :declared state))))))

(defn- check-epoch
  "Return nil when the epoch advance is legal for `from` -> `to`, else an error.
  Epochs never decrease (no stale rewind). Every transition out of a running or
  suspended box must move to a strictly newer epoch; terminal close-out
  (`:stopped` -> `:terminated`) keeps the same epoch."
  [from to from-epoch to-epoch]
  (when (some? to-epoch)
    (when-not (integer? to-epoch)
      (fail :bad-epoch (str "epoch must be an integer, got " (pr-str to-epoch)) from to))
    (if (some? from-epoch)
      (cond
        (< to-epoch from-epoch)
        (fail :stale-epoch (str "epoch " to-epoch " is stale (prev " from-epoch ")") from to)

        (and (= :running from) (= :running to))
        (fail :stale-epoch "running -> running requires a strictly newer epoch" from to)

        (and (= :suspended from) (= :running to) (not (> to-epoch from-epoch)))
        (fail :stale-epoch (str "resume requires a strictly newer epoch than " from-epoch) from to)

        (and (= :stopped from) (= :terminated to) (not= to-epoch from-epoch))
        (fail :stale-epoch "stopped -> terminated keeps the same epoch" from to)
        :else nil)
      ;; from-epoch nil: only legal from :declared -> :reserved; any non-negative epoch accepted
      nil)))

(defn- check-provider
  "Return nil when the provider authority is consistent, else an error.
  A launched box (:reserved and later) must carry a provider; a transition may
  not hand that authority to a different provider."
  [from to from-provider to-provider]
  (cond
    (and (contains? #{:reserved :running :suspended :stopped} to) (nil? to-provider))
    (fail :provider-missing (str "state " to " requires a provider") from to)

    (and (some? to-provider) (some? from-provider) (not= to-provider from-provider))
    (fail :provider-mismatch (str "provider " from-provider " -> " to-provider " not allowed") from to)

    :else nil))

(defn- valid-type?
  "Shape check only: known state, epoch integer/nil, provider keyword/nil.
  Used before the transition table, so a well-formed box with a missing
  provider still gets a transition-level :provider-missing error rather than
  :invalid-box."
  [box]
  (and (map? box)
       (contains? states (:box/state box))
       (or (nil? (:epoch box)) (and (integer? (:epoch box)) (not (neg? (:epoch box)))))
       (or (nil? (:provider box)) (keyword? (:provider box)))))


;; ===construction==========================================================

(defn new-box
  "Create the initial box state map for a box that has just been declared.
  `opts` may carry `:provider` (keyword) and `:epoch` (non-negative integer,
  default 0). Returns the state map, or a structured error if invalid."
  ([] (new-box {}))
  ([{:keys [provider epoch] :as opts}]
   (let [epoch (if (contains? opts :epoch) epoch 0)
         box {:box/state :declared :epoch epoch :provider provider}]
     (if (valid-box? box)
       box
       (fail :invalid-box "cannot declare a box with a malformed provider/epoch" nil :declared)))))

(defn declare
  "Alias for `new-box`: the initial state map of a freshly declared box."
  ([] (new-box {}))
  ([opts] (new-box opts)))

(defn current
  "Accessor: the state keyword of `box` (nil-safe)."
  [box]
  (:box/state box))

(defn epoch
  "Accessor: the execution epoch of `box` (nil-safe)."
  [box]
  (:epoch box))

(defn provider
  "Accessor: the provider authority of `box` (nil-safe)."
  [box]
  (:provider box))

(defn terminal?
  "True when `box` is in a terminal state with no outgoing transitions."
  [box]
  (contains? terminal-states (current box)))


;; ===transitions===========================================================

(defn allowed?
  "True when the state pair from->to is in the transition table."
  [from to]
  (contains? (get transitions from #{}) to))

(defn transition
  "The general transition function. Attempt to move `box` to the target state
  `to` (keyword), optionally supplying a new `:epoch`, a `:provider` (must
  match the existing authority if one is set), and a `:reason`. Returns the
  next state map on success, or a structured error map (see ns docstring).

  `opts`:
    :to       target state keyword (required)
    :epoch    target epoch; defaults to the box's current epoch, except
               running->running and suspended->running require a strictly
               newer epoch to be supplied explicitly
    :provider provider authority; defaults to the box's current provider
    :reason   terminal reason keyword; required to enter :failed/:revoked"
  [box to opts]
  (let [opts (or opts {})
        from (:box/state box)
        from-epoch (:epoch box)
        from-provider (:provider box)
        to-epoch (if (contains? opts :epoch) (:epoch opts) from-epoch)
        to-provider (if (contains? opts :provider) (:provider opts) from-provider)
        reason (:reason opts)
        candidate (cond-> {:box/state to :epoch to-epoch :provider to-provider}
                    (some? reason) (assoc :box/reason reason))]
    (cond
      (not (valid-type? box))
      (fail :invalid-box "previous box state is malformed" from to)

      (not (allowed? from to))
      (bad-transition from to nil)

      :else
      (or (check-epoch from to from-epoch to-epoch)
          (check-provider from to from-provider to-provider)
          (when (and (contains? #{:failed :revoked} to) (nil? reason))
            (fail :missing-reason (str "entering " to " requires a :reason") from to))
          (when-not (valid-box? candidate)
            (fail :invalid-box "resulting box state would be malformed" from to))
          candidate))))

(defn declare->reserved
  "Transition: a declared box is reserved and bound to a provider epoch.  Old
  epoch is nil (declared) or 0; the target epoch is taken from `opts`."
  ([box] (declare->reserved box {}))
  ([box opts]
  (let [opts (or opts {})
        cur (:epoch box)
        next-epoch (if (contains? opts :epoch)
                     (:epoch opts)
                     (if (some? cur) (inc cur) 0))]
    (transition box :reserved (assoc opts :epoch next-epoch)))))

(defn reserve->running
  "Transition: a reserved box starts running on the provider's interpreter,
  advancing to `opts` :epoch (default one past the reservation epoch)."
  ([box] (reserve->running box {}))
  ([box opts]
  (let [opts (or opts {})
        next-epoch (if (contains? opts :epoch) (:epoch opts) (inc (:epoch box)))]
    (transition box :running (assoc opts :epoch next-epoch)))))

(defn running->suspended
  "Transition: a running box is suspended (checkpointed), keeping or advancing
  the epoch per `opts`."
  ([box] (running->suspended box {}))
  ([box opts]
  (transition box :suspended (or opts {}))))

(defn suspended->running
  "Transition: a suspended box resumes, requiring a strictly newer `:epoch`."
  ([box] (suspended->running box {}))
  ([box opts]
  (transition box :running (or opts {}))))

(defn running->stopped
  "Transition: a running box stops normally. Terminal close-out to
  :terminated is a separate step."
  ([box] (running->stopped box {}))
  ([box opts]
  (transition box :stopped (or opts {}))))

(defn suspended->stopped
  "Transition: a suspended box stops normally (discarding its checkpoint)."
  ([box] (suspended->stopped box {}))
  ([box opts]
  (transition box :stopped (or opts {}))))

(defn ->terminated
  "Transition: close out a stopped box. Keeps the same epoch and provider."
  [box]
  (transition box :terminated {}))

(defn ->failed
  "Transition: the box fails. Any live state may fail; `reason` is required."
  [box reason]
  (transition box :failed {:reason reason}))

(defn ->revoked
  "Transition: the box's authority is revoked. Any live state may be revoked;
  `reason` is required."
  [box reason]
  (transition box :revoked {:reason reason}))

(defn step
  "Convenience dispatcher: applies the transition named by `event` to `box`
  with `opts`. `event` is one of :reserve, :run, :resume, :suspend, :stop,
  :terminate, :fail, :revoke. Returns the next state map or a structured error.
  This is the single higher-level entry point for callers that drive the
  machine from events rather than from explicit state pairs."
  [box event opts]
  (case event
    :reserve   (declare->reserved box opts)
    :run       (reserve->running box opts)
    :suspend   (running->suspended box opts)
    :resume    (suspended->running box opts)
    :stop      (running->stopped box opts)
    :terminate (->terminated box)
    :fail      (->failed box (:reason (or opts {})))
    :revoke    (->revoked box (:reason (or opts {})))
    (fail :invalid-transition (str "unknown event " (pr-str event)) (current box) nil)))
