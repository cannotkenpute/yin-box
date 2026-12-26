(ns yin.box.runtime.profile
  "Semantic runtime profiles (spec §18 / §20).

  A profile is a plain map naming the frontend that must interpret a program,
  the semantic profile level and the semantic ABI it is written against.
  `compatible?` answers whether a runtime manifest can interpret a profile:
  only when both the semantic ABI and the UAST version agree. Nothing here
  executes code; this namespace is pure data over the shared vocabulary.")

(def uast-version
  "The UAST version every v0.2 profile is defined against."
  1)

(def semantic-abi
  "Canonical semantic ABI string for the universal (non-language) frontends."
  "yin-semantic-v1")

(def python-abi
  "Semantic ABI string for the Python 3 profile family (spec-python3 §6)."
  "yin-python3-v1")

(defn- profile
  "Build a profile map of exactly the contract shape."
  [frontend level abi]
  {:frontend frontend
   :profile level
   :semantic-abi abi})

(def profiles
  "Map of profile keyword → {:frontend :yin|:yang.python|:yang.clojure|:yang.php
  :profile :core|:standard|:graphics :semantic-abi <string>}."
  {:yin/core        (profile :yin :core semantic-abi)
   :python/core     (profile :yang.python :core python-abi)
   :clojure/core    (profile :yang.clojure :core semantic-abi)
   :php/core        (profile :yang.php :core semantic-abi)
   :python/standard (profile :yang.python :standard python-abi)
   :python/graphics (profile :yang.python :graphics python-abi)
   :agent/core      (profile :yin :core semantic-abi)})

(defn profile-for
  "Look up a profile map by name keyword, or nil when the profile is unknown."
  [name-keyword]
  (get profiles name-keyword))

(defn- manifest-abi
  "Semantic ABI declared by a runtime manifest.

  Accepts a flat manifest carrying :semantic-abi, a runtime image manifest
  with the pair under :runtime, or an image manifest carrying the pair under
  :image/compatibility."
  [manifest]
  (when (map? manifest)
    (or (:semantic-abi manifest)
        (let [r (:runtime manifest)]
          (when (map? r) (:semantic-abi r)))
        (let [c (:image/compatibility manifest)]
          (when (map? c) (:semantic-abi c))))))

(defn- manifest-uast-version
  "UAST version declared by a runtime manifest, read the same way as the ABI."
  [manifest]
  (when (map? manifest)
    (or (:uast-version manifest)
        (let [r (:runtime manifest)]
          (when (map? r) (:uast-version r)))
        (let [c (:image/compatibility manifest)]
          (when (map? c) (:uast-version c))))))

(defn compatible?
  "True only when `p` (a profile keyword) and the runtime manifest `manifest`
  agree on both :semantic-abi and :uast-version. Unknown profiles and
  manifests missing either field are not compatible (false)."
  [p manifest]
  (if-let [prof (profile-for p)]
    (and (= (:semantic-abi prof) (manifest-abi manifest))
         (= uast-version (manifest-uast-version manifest)))
    false))
