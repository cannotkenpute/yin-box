(ns yin.box.streams
  "Virtual-device / stream allocator for a yin.box (spec §26).

  A *virtual device* is an authorized communication interface, NOT a physical
  device. There is no host stdin, no real display, no real NIC, no real RNG
  here: the standard devices (stdin stdout stderr display clock random network
  inference events) are names that map to dao.stream channels. \"Allocating a
  device\" means opening a dao.stream and binding its name to an allocator-side
  id in a plain registry map. Nothing in this namespace reads the OS clock, the
  filesystem, the network, or any hardware.

  The module is plain data in / plain data out, except the registry itself,
  which is the allocator's own in-memory book. Following the dao.stream model
  the registry is an atom because an allocator is the one place shared mutable
  book is inherent (mirroring `yin.box.events`' same-process registry):

    - `empty-registry` / `registry?` — plain map shape, no atoms.
    - `allocate`  registry + device -> [registry' allocation]   (pure; the atom
      only wraps this so callers can thread state).
    - `lookup`    registry + name   -> allocation | nil.
    - `put!`      allocation + v    -> dao.stream put! result.
    - `next`      allocation + cur  -> dao.stream next result.

  Honest limitations (prototype-grade, §47 honesty table):
  - Devices are *authorized interfaces*, not physical: `allocate` only opens a
    ringbuffer channel and records a name. Wiring the devices to real hardware
    or to a capability check (authority/shibi) is deferred; allocation here is
    book-keeping, not enforcement.
  - The registry is same-process and in-memory; it is not persisted and an
    allocation id is not portable across processes.
  - dao.stream/put! throws ex-info when a stream is closed; `put!` surfaces
    that as an {:outcome :closed} map instead of throwing, mirroring events.
  - A bounded stream answers {:outcome :full} on overflow; eviction is the
    caller's responsibility (default ringbuffer policy is :reject)."
  (:require
    [dao.stream :as ds]
    [dao.stream.ringbuffer])
  (:refer-clojure :exclude [next]))

;; =============================================================================
;; Standard devices
;; =============================================================================

(def standard-devices
  "The standard virtual-device names of spec §26. Each is an authorized
  communication interface name, not a physical device."
  #{:stdin :stdout :stderr :display :clock :random :network :inference :events})

(def default-capacities
  "Per-device default ringbuffer capacity. nil = unbounded. stdout/stderr are
  unbounded so print output is never silently rejected; the rest are small
  bounded channels a box is expected to read promptly."
  {:stdin nil :stdout nil :stderr nil
   :display 1024 :clock 64 :random 64
   :network 1024 :inference 256 :events 4096})

(defn device-name?
  "True if `device` is one of the standard virtual-device names."
  [device]
  (contains? standard-devices device))

;; =============================================================================
;; Registry + allocation records (plain data)
;; =============================================================================

(defn empty-registry
  "A fresh, empty allocator registry: a plain map of id -> allocation."
  []
  {})

(defn registry?
  "True if `r` is an allocator registry map."
  [r]
  (map? r))

(defn allocation?
  "True if `a` is an allocation record (plain map describing a live channel)."
  [a]
  (and (map? a)
       (keyword? (:device a))
       (some? (:stream a))))

(defn- new-id
  "Fresh allocation id for `device`, unique within `registry`."
  [registry device]
  (loop [n 1]
    (let [id (keyword (str "yin.box/stream-" (name device) "-" n))]
      (if (contains? registry id)
        (recur (inc n))
        id))))

;; =============================================================================
;; Allocation
;; =============================================================================

(defn- open-channel
  "Open the dao.stream channel backing a device. `opts` may carry
  :capacity (nil = unbounded), :eviction-policy, or a descriptor :type
  (defaults to :ringbuffer)."
  [device opts]
  (let [capacity (if (contains? opts :capacity)
                   (:capacity opts)
                   (get default-capacities device))
        descriptor (cond-> {:type (or (:type opts) :ringbuffer) :capacity capacity}
                     (:eviction-policy opts)
                     (assoc :eviction-policy (:eviction-policy opts)))]
    (ds/open! descriptor)))

(defn- allocate-pure
  "Pure allocation: add a new entry for `device` to `registry`, returning
  [registry' allocation]. Throws ex-info on an unknown device."
  [registry device opts]
  (when-not (device-name? device)
    (throw (ex-info (str "unknown virtual device: " device)
                    {:device device :known standard-devices})))
  (let [id (new-id registry device)
        stream (open-channel device opts)
        allocation {:id id
                    :device device
                    :stream stream
                    :capacity (if (contains? opts :capacity)
                                (:capacity opts)
                                (get default-capacities device))
                    :interface true}]
    [(assoc registry id allocation) allocation]))

;; =============================================================================
;; Registry-persistent allocator (plain data in / plain data out)
;; =============================================================================

(defn allocate
  "Allocate a virtual device named `device` in `registry`, returning
  [registry' allocation]. `opts` may carry :capacity (nil = unbounded),
  :eviction-policy, or a :type (defaults to :ringbuffer). Unknown device names
  (anything not in `standard-devices`) throw ex-info — deny-by-default.

  The allocation is a plain map {:id :device :stream :capacity :interface}:
  :id is the allocator key, :stream is the live dao.stream channel, and
  :interface true records that a virtual device is an authorized interface,
  not a physical device. `registry` is never mutated; thread the returned
  registry' onward."
  [registry device opts]
  (allocate-pure registry device (or opts {})))

(defn lookup
  "The allocation for `id` in `registry`, or nil if absent."
  [registry id]
  (get registry id))

(defn allocations
  "All allocations in `registry`, as a vector ordered by id."
  [registry]
  (vec (sort-by (comp str :id) (vals registry))))

(defn allocated-devices
  "The set of device names currently allocated in `registry`."
  [registry]
  (set (map :device (vals registry))))

(defn release
  "Release the allocation for `id`: close its dao.stream and remove it from
  `registry`, returning registry'. A missing id is a no-op. Buffered values are
  left readable by closing (dao.stream/close! does not erase data)."
  [registry id]
  (if-let [a (get registry id)]
    (do (ds/close! (:stream a))
        (dissoc registry id))
    registry))

;; =============================================================================
;; Delegation to dao.stream
;; =============================================================================

(defn put!
  "Append value `v` to the allocation's device channel.
  Returns {:outcome :ok :result r} on success, {:outcome :full} when a bounded
  channel is full, or {:outcome :closed} if the stream was closed (dao.stream
  throws on a closed put; this surfaces it as data)."
  [allocation v]
  (let [r (try
            (ds/put! (:stream allocation) v)
            (catch clojure.lang.ExceptionInfo e
              (if (re-find #"[Cc]losed" (or (.getMessage e) ""))
                ::closed
                (throw e))))]
    (cond
      (= r ::closed) {:outcome :closed}
      (= :full (:result r)) {:outcome :full}
      (= :ok (:result r)) {:outcome :ok :result r}
      :else {:outcome :ok :result r})))

(defn next
  "Read the value at `cursor` from the allocation's device channel, delegating
  to dao.stream/next. `cursor` is a plain {:position n} map (defaults to
  {:position 0}).
  Returns dao.stream's raw shape: {:ok v :cursor c'} | :blocked | :end |
  :daostream/gap."
  [allocation cursor]
  (ds/next (:stream allocation) (or cursor {:position 0})))

(defn read-all
  "Read every currently-available value from the allocation's channel starting
  at position 0, non-destructively. A leading :daostream/gap is skipped (for
  evict-oldest streams)."
  [allocation]
  (loop [cur {:position 0} acc []]
    (let [r (next allocation cur)]
      (cond
        (and (map? r) (contains? r :ok))
        (recur (:cursor r) (conj acc (:ok r)))

        (= r :daostream/gap)
        (recur (update cur :position inc) acc)

        :else acc))))

;; =============================================================================
;; Atom-based allocator (inherent shared book; the mirror module pattern)
;; =============================================================================

(defn new-allocator
  "A fresh allocator atom holding an empty registry, ready for allocate! /
  lookup! / put! / next! / release!."
  []
  (atom (empty-registry)))

(defn allocate!
  "Allocate `device` in the allocator atom `alloc`, returning the allocation.
  Throws ex-info on an unknown device (deny-by-default)."
  [alloc device opts]
  (let [a (atom nil)]
    (swap! alloc (fn [reg]
                   (let [[reg' allocation] (allocate-pure reg device (or opts {}))]
                     (reset! a allocation)
                     reg')))
    @a))

(defn lookup!
  "The allocation for `id` in allocator atom `alloc`, or nil."
  [alloc id]
  (lookup @alloc id))

(defn release!
  "Release allocation `id` from allocator atom `alloc`. Returns the allocator."
  [alloc id]
  (swap! alloc (fn [reg] (release reg id)))
  alloc)
