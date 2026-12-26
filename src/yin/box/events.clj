(ns yin.box.events
  "Execution-event stream for a yin.box, built on the engine's dao.stream.

  This is an observation-only channel: facts are the source of truth and the
  event stream is a replayable trace of execution (runs, evals, halts, errors,
  scheduler and lifecycle markers). Two consequences follow, by design:

   - append! NEVER throws. A closed stream yields {:outcome :ended}; a
     capacity-bounded stream that is full yields {:outcome :full}. Losing an
     observation must not fail the computation it observes.
   - next! never consumes. Every cursor advances independently over the same
     buffer.

  A thin adapter in the shape of dao.sandbox.events: every read/write goes
  through dao.stream's IDaoStreamReader / IDaoStreamWriter / IDaoStreamBound
  protocols on a real ringbuffer transport (not a bespoke queue). dao.stream
  cursors are plain {:position n} maps; reading is non-destructive.

  Handles are records wrapping the live stream plus its portable identity. A
  same-process registry (atom, keyed by :dao.stream/identity) lets
  (attach! descriptor) resolve a portable descriptor map back to the live
  handle. Descriptors contain only plain data and round-trip through
  pr-str / read-string.

  Prototype-grade notes / deviations (honest):
  - dao.stream/put! returns {:result :ok :woke [...]} | {:result :full}, and
    throws ex-info on a closed stream; both shapes are handled here.
  - dao.stream's ringbuffer default eviction policy is :reject, so a bounded
    stream answers {:outcome :full} on overflow and existing cursors never
    gap. Pass :eviction-policy :evict-oldest in create! to enable eviction
    (an overflowing append then evicts the oldest value and cursors pointing
    at evicted positions yield :gap).
  - The registry is same-process and in-memory only: a descriptor cannot be
    attached in a different process, and handles are not garbage-collectable
    until the registry entry is replaced (no unregister! yet).
  - Event buffers are unbounded by default; capacity/eviction is the caller's
    responsibility for long-running boxes.
  - append! reports the position it expected the value to land at (a
    pre-put count snapshot); concurrent writers to the same handle could
    report the same position. Single-writer use is assumed."
  (:require
    [dao.stream :as ds]
    [dao.stream.ringbuffer]))

;; =============================================================================
;; Handle + same-process registry
;; =============================================================================

(defrecord EventsHandle [stream stream-id capacity eviction-policy])

;; Same-process registry: :dao.stream/identity -> handle.
(def ^:private registry (atom {}))

(def ^:private anon-counter (atom 0))

(defn- new-identity []
  (str "box-event-anon-" (swap! anon-counter inc)))

(defn- register! [handle]
  (swap! registry assoc (:stream-id handle) handle)
  handle)

(defn- portable? [descriptor]
  (and (map? descriptor)
       (not (record? descriptor))
       (keyword? (:dao.stream/type descriptor))
       (string? (:dao.stream/identity descriptor))))

(defn- put-ok? [r]
  (or (= r :ok) (= :ok (:result r))))

;; =============================================================================
;; Lifecycle
;; =============================================================================

(defn create!
  "Create a ringbuffer-backed event stream. opts: {:capacity n|nil
  :identity \"…\" :eviction-policy :reject|:evict-oldest}. Returns a handle
  (also registered for attach!). Capacity nil means unbounded."
  [{:keys [capacity identity eviction-policy]}]
  (let [id (or identity (new-identity))
        descriptor (cond-> {:type :ringbuffer :capacity capacity}
                     eviction-policy (assoc :eviction-policy eviction-policy))
        stream (ds/open! descriptor)]
    (register! (->EventsHandle stream id capacity eviction-policy))))

(defn attach!
  "Resolve a portable descriptor back to its live handle in this process.
  Throws ex-info if the descriptor is not a box event stream descriptor or its
  identity is not registered in this process."
  [descriptor]
  (when-not (portable? descriptor)
    (throw (ex-info "attach! expects a portable descriptor map"
                    {:descriptor descriptor})))
  (when-not (= :box.event (:dao.stream/type descriptor))
    (throw (ex-info "Descriptor is not a box event stream"
                    {:descriptor descriptor})))
  (if-let [handle (get @registry (:dao.stream/identity descriptor))]
    handle
    (throw (ex-info "No live handle registered for identity"
                    {:descriptor descriptor
                     :identity (:dao.stream/identity descriptor)}))))

(defn descriptor
  "Portable descriptor for a handle — plain data only, safe to pr-str."
  [handle]
  {:dao.stream/type :box.event
   :dao.stream/identity (:stream-id handle)})

(defn close!
  "Close the event stream. Values already buffered stay readable; further
  reads report :ended and further appends report :ended. Returns {:outcome :ok}."
  [handle]
  (ds/close! (:stream handle))
  {:outcome :ok})

;; =============================================================================
;; Reading
;; =============================================================================

(defn cursor
  "Cursor starting at position 0. Cursors are plain {:position n} maps."
  [_handle]
  {:position 0})

(defn next!
  "Read the value at cursor without consuming it.
  Maps dao.stream/next outcomes: :ok -> {:outcome :ok :value v :cursor c'},
  :blocked -> {:outcome :blocked}, :daostream/gap -> {:outcome :gap},
  :end -> {:outcome :ended}."
  [handle cursor]
  (let [r (ds/next (:stream handle) (or cursor {:position 0}))]
    (cond
      (and (map? r) (contains? r :ok))
      {:outcome :ok :value (:ok r) :cursor (:cursor r)}

      (= r :blocked) {:outcome :blocked}
      (= r :daostream/gap) {:outcome :gap}
      (= r :end) {:outcome :ended}

      :else (throw (ex-info "Unexpected dao.stream/next result" {:result r})))))

(defn to-vector
  "All currently available values, walking a fresh cursor from position 0 until
  :blocked or :ended. Non-consuming. Leading evicted positions (:gap) are
  skipped so an evict-oldest stream still returns its buffered values."
  [handle]
  (loop [cur {:position 0} acc []]
    (let [r (next! handle cur)]
      (case (:outcome r)
        :ok (recur (:cursor r) (conj acc (:value r)))
        :gap (recur (update cur :position inc) acc)
        acc))))

;; =============================================================================
;; Writing (observation channel)
;; =============================================================================

(defn append!
  "Append an event value v. Never throws on a full or closed stream.
  Returns {:outcome :ok :position n} | {:outcome :full} | {:outcome :ended}.
  Observation-only: a :full or :ended outcome is not an error, the caller may
  ignore it — facts remain the source of truth."
  [handle v]
  (let [pos (count (:stream handle))
        r (try
            (ds/put! (:stream handle) v)
            (catch clojure.lang.ExceptionInfo e
              (if (= "Cannot put to closed stream" (.getMessage e))
                ::closed
                (throw e))))]
    (cond
      (= r ::closed) {:outcome :ended}
      (put-ok? r) {:outcome :ok :position pos}
      (= :full (:result r)) {:outcome :full}
      :else (throw (ex-info "Unexpected dao.stream/put! result" {:result r})))))
