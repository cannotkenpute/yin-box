(ns yin.box.scheduler
  "Cooperative runnable-queue scheduler (spec §11): bounded execution quanta
  over plain data.

  The scheduler is a pure value, NOT a service: every function here takes a
  scheduler state and returns a new one. There are no atoms, no futures, no
  background threads — the caller drives the loop by calling `schedule` (pick
  the next box), `step-box` (advance its VM by one bounded step), and `tick`
  (one schedule+step turn) until it decides to stop. Time is a `now` argument,
  never a clock read (spec §11 / rule 3).

  STATE SHAPE
    {:runnable  [entry ...]        ; FIFO queue, front = next to run
     :priority  :round-robin       ; :round-robin | :fifo | :priority
     :epoch     n                  ; increments once per completed turn
     :last      \"box-id\" | nil     ; box that ran on the previous turn
     :turns     k                  ; total completed turns (monotone)}

    entry = {:box \"box-id\"          ; caller-chosen identity
             :vm  vm                 ; any Yin VM (see yin.vm/step)
             :fuel n}                ; remaining quantum steps for this turn

  QUANTUM MODEL
  A box is given `quantum` fuel when enqueued. Each step decrements its fuel;
  when the fuel reaches 0 the box is pre-empted, its fuel is replenished with a
  fresh `quantum`, and it goes to the TAIL of the queue so the next box runs.
  That is the cooperative-bounded-execution guarantee: no single box can hold
  the scheduler for more than `quantum` steps per turn.

  ENGINE MIRROR
  `step-box` calls the engine's `vm/step` exactly once per invocation (the
  step function the spec asks us to mirror). NOTE, honestly: on the current
  datomworld checkout `vm/step` is a no-op on an already-halted VM, and
  `vm/eval` runs a program straight to completion. A box is steppable only
  after `yin.vm/reset` (which loads the program with :halted? false); see
  `steppable-vm`. The scheduler does not depend on that quirk — it makes no
  assumption about how many steps a box needs; it just stops counting when
  the VM reports halted or blocked.

  PROTOTYPE-GRADE: the ready queue is a plain vector (O(n) rotate); no
  wait-sets, no blocking-yield handling beyond skipping halted VMs, and no
  cross-box priority pre-emption. Subordinate to the fuller spec §11 scheduler
  in a later milestone."
  (:require [yin.vm :as vm]
            [yin.vm.semantic :as sem]))

;; =============================================================================
;; State
;; =============================================================================

(def default-priority
  "The default selection discipline: fair round-robin."
  :round-robin)

(defn state
  "Create an empty scheduler state. `opts` may carry `:priority`
  (`:round-robin` | `:fifo` | `:priority`); other keys are ignored."
  ([]
   (state nil))
  ([opts]
   {:runnable []
    :priority (or (:priority opts) default-priority)
    :epoch 0
    :last nil
    :turns 0}))

(defn runnable
  "The current queue of runnable entries, front first (a plain vector)."
  [sched]
  (:runnable sched))

(defn count-runnable
  "How many entries are queued right now."
  [sched]
  (count (:runnable sched)))

(defn queue-empty?
  "True when there is nothing runnable."
  [sched]
  (empty? (:runnable sched)))

(defn epoch
  "The scheduler's monotone turn counter (incremented once per completed turn)."
  [sched]
  (:epoch sched))

;; =============================================================================
;; Enqueue
;; =============================================================================

(defn enqueue
  "Append a box to the tail of the runnable queue with `quantum` steps of fuel.

  `box` is a caller-chosen identity (string/keyword); `vm` is any Yin VM.
  Returns the new scheduler state. Pure — the input state is unmodified."
  [sched box vm quantum]
  (let [q (if (and (number? quantum) (pos? quantum)) quantum 0)]
    (update sched :runnable conj {:box box :vm vm :fuel q})))

;; =============================================================================
;; Selection
;; =============================================================================

(defn- pick
  "Index + entry of the next runnable box under `:priority`.

  `:round-robin` and `:fifo` take the front of the queue (the queue is rotated
  to the tail after each completed turn, which is what makes it fair); they
  differ only in naming intent and are both O(1). `:priority` takes the entry
  with the most remaining fuel (a crude 'ready-now' bias), ties broken by
  queue order so it stays deterministic."
  [sched]
  (let [rs (:runnable sched)]
    (when (seq rs)
      (let [i (case (:priority sched)
                :priority (let [best (apply max (map :fuel rs))]
                            (first (keep-indexed
                                     (fn [idx e] (when (= best (:fuel e)) idx))
                                     rs)))
                (first (range)))]           ; :round-robin / :fifo
        [i (nth rs i)]))))

(defn schedule
  "Select the next runnable box WITHOUT running it.

  Returns `{:index i :entry e :state sched'}` — the index of the chosen entry
  in the queue, the entry itself, and the state with `:last` updated to the
  chosen box id. Returns `{:index nil :entry nil :state sched}` when the
  queue is empty.

  Unlike `tick`, this does not touch `:epoch` and runs nothing: it is the pure
  selection half alone, for callers that want to inspect the choice before
  committing a step."
  [sched]
  (if-let [[i e] (pick sched)]
    {:index i
     :entry e
     :state (assoc sched :last (:box e))}
    {:index nil :entry nil :state sched}))

;; =============================================================================
;; Stepping a box
;; =============================================================================

(defn step-box
  "Advance a single runnable `entry` by one bounded step.

  Calls the engine's `vm/step` once for the entry's VM, decrements its
  `:fuel` by one, and returns `{:entry entry' :exhausted? bool :halted? bool
  :blocked? bool}`. `entry'` is the updated entry; `:exhausted?` is true when
  this step brought the fuel to 0 or below (the caller should pre-empt and
  refill it) — but a halted/blocked VM is never treated as exhausted, so a box
  that finishes early can still be retired by the queue.

  Mirrors the engine contract: exactly one `vm/step` per call, no looping, no
  hidden budget. The caller is responsible for the quantum loop (`tick`)."
  [entry]
  (let [vm' (vm/step (:vm entry))
        halted (boolean (vm/halted? vm'))
        blocked (boolean (vm/blocked? vm'))
        fuel' (dec (long (or (:fuel entry) 0)))
        exhausted? (and (not halted) (not blocked) (<= fuel' 0))]
    {:entry (-> entry
                (assoc :vm vm')
                (assoc :fuel fuel'))
     :exhausted? exhausted?
     :halted? halted
     :blocked? blocked}))

(defn- replenish
  "Refill an entry's fuel to `quantum` (used when a box is pre-empted mid-run)."
  [entry quantum]
  (assoc entry :fuel (if (and (number? quantum) (pos? quantum)) quantum 0)))

;; =============================================================================
;; One scheduler turn
;; =============================================================================

(defn tick
  "Run ONE scheduler turn against `now`: select the next box (see `pick`),
  advance it by at most `quantum` engine steps or until its fuel runs out,
  then rotate it to the tail of the queue (or retire it if it halted/blocked).

  Returns `{:state sched' :ran box-or-nil :steps n :halted? bool :blocked?
  bool :quantum-exhausted? bool :now now}` where:
    :ran            identity of the box that ran (nil when the queue was empty)
    :steps          number of `vm/step` calls actually made this turn
    :halted?        the box's VM halted during the turn (box retired)
    :blocked?       the box's VM blocked during the turn (box retired with
                    its VM; a caller that wants to resume it can re-enqueue)
    :quantum-exhausted? true when the box used its whole quantum without
                    finishing (classic pre-emption signal)
    :now            echoed back so callers can log without a clock read

  Pure: `sched` is untouched, the returned state is fresh. This is the
  cooperative half of spec §11 — fairness comes from the rotate-to-tail on
  pre-emption and from the bounded `:steps`."
  [sched quantum now]
  (if-let [[i chosen] (pick sched)]
    (let [vm0 (:vm chosen)
          max-steps (if (and (number? quantum) (pos? quantum)) (long quantum) 0)
          ;; run up to max-steps engine steps, stopping early on halt/block
          loop-result
          (loop [entry chosen
                 n 0
                 halted? (boolean (vm/halted? vm0))
                 blocked? (boolean (vm/blocked? vm0))]
            (if (or halted? blocked? (>= n max-steps))
              {:entry entry :steps n :halted? halted? :blocked? blocked?}
              (let [{:keys [entry exhausted? halted? blocked?]}
                    (step-box entry)]
                (recur entry (inc n)
                       (boolean halted?)
                       (boolean blocked?)))))
          {:keys [entry steps halted? blocked?]} loop-result
          exhausted? (and (not halted?) (not blocked?)
                          (<= (long (or (:fuel entry) 0)) 0))
          others (vec (concat (subvec (:runnable sched) 0 i)
                              (subvec (:runnable sched) (inc i))))
          state' (assoc sched
                        :runnable (if (or halted? blocked?)
                                    others
                                    (conj others (replenish entry quantum)))
                        :epoch (inc (long (:epoch sched 0)))
                        :turns (inc (long (:turns sched 0)))
                        :last (:box entry))]
      {:state state'
       :ran (:box entry)
       :steps steps
       :halted? halted?
       :blocked? blocked?
       :quantum-exhausted? exhausted?
       :now now})
    ;; queue empty: a no-op turn (still bumps epoch? no — nothing happened)
    {:state sched
     :ran nil
     :steps 0
     :halted? false
     :blocked? false
     :quantum-exhausted? false
     :now now}))

;; =============================================================================
;; Convenience: build a steppable VM
;; =============================================================================

(defn steppable-vm
  "Produce a VM that is loaded with `ast` but NOT yet run, so `vm/step` makes
  real progress one step at a time.

  Works around a verified engine fact: `vm/eval` runs a program straight to
  completion (halting the VM), after which `vm/step` is a no-op. Evaluating
  then `vm/reset` yields a loaded program with `:halted? false` that the
  scheduler can step incrementally.

  Call with one arg to build a semantic VM from `yin.vm/primitives` yourself,
  or two args to reuse `base` (e.g. from `yin.box.adapter/create-vm`)."
  ([ast]
   (steppable-vm
     (sem/create-vm {:primitives vm/primitives})
     ast))
  ([base ast]
   (vm/reset (vm/eval base ast))))
