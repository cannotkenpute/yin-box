(ns yin.box.runtime.python3.image
  "The `python3:core` semantic image and Python3 profile declarations
  (SPEC-python3 §5/§6, v0.2 contract agent 8).

  An image is an immutable declaration of semantics and dependencies — no
  running interpreter, process, memory or granted capability (SPEC-python3 §4).
  Only `python3:core` ships in v0.2; the other profiles declare that they
  `:extend` it and are not yet realized. This namespace carries no authority
  and never claims more compatibility than the verified Yang.Python subset:
  `:language/:compatibility :subset`.

  Honesty: the reference manifest deliberately omits placeholder content
  hashes (semantics/modules/conformance). Nothing referenced here exists as a
  content-addressed artifact yet, so no fake refs are emitted."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]))

(def image-version
  "Version of the Python3 image format/manifest shipped by this build."
  "0.2.1")

(def image-file
  "Classpath path of the python3:core image file. Yin.Box images are `.box`
  files: a single EDN manifest whose canonical bytes content-address the
  image. This one is `python.box`."
  "runtimes/python3/python.box")

(defn- bad!
  "Throw a python3 image validation error with a stable shape."
  [msg data]
  (throw (ex-info msg (merge {:yin.box/error :python3-image} data))))

(def profiles
  "Python3 image profiles (SPEC-python3 §5). All share the Yin.VM execution
  engine; every non-core profile extends `:python3/core`, which is the only
  one implemented in v0.2. `:extends` lists parent profile keywords in order."
  {:python3/core      {:extends []            :language :python :compatibility :subset}
   :python3/standard  {:extends [:python3/core] :language :python :compatibility :subset}
   :python3/graphics  {:extends [:python3/core] :language :python :compatibility :subset}
   :python3/compute   {:extends [:python3/core] :language :python :compatibility :subset}
   :python3/agent     {:extends [:python3/core] :language :python :compatibility :subset}
   :python3/education {:extends [:python3/core] :language :python :compatibility :subset}})

(def core-image
  "The `python3:core` image manifest (SPEC-python3 §6 shape).

  Declares semantics only: Python 3 subset compatibility referenced against
  3.12, executed by Yin.VM through the Yang.Python frontend, with the single
  required effect `:stream/append` (mediated DaoStream stdout, §30). Native C
  extensions are explicitly unsupported (`:native-extensions false`)."
  {:yin.box/image-version 1

   :image/type :runtime
   :image/name "python3"
   :image/tag "core"
   :image/version image-version

   :language
   {:name :python
    :major 3
    :compatibility :subset
    :reference-version "3.12"}

   :runtime
   {:engine :yin.vm
    :semantic-abi "yin-python3-v1"
    :uast-version 1}

   :compiler
   {:frontend :yang.python}

   :effects
   {:required #{:stream/append}}

   :native-extensions false})

(defn- non-blank-string? [v]
  (and (string? v) (not (str/blank? v))))

(defn validate-image
  "Validate a Python3 image manifest; returns `m` unchanged on success and
  throws ex-info `{:yin.box/error :python3-image}` on any violation. Checks
  the §6 manifest shape: type, identity, language compatibility, Yin.VM
  runtime ABI, compiler frontend, required effects and native-extension
  policy. Strict about types so a malformed image fails closed."
  [m]
  (when-not (map? m)
    (bad! "image manifest must be a map" {:given m}))
  (when-not (= 1 (:yin.box/image-version m))
    (bad! ":yin.box/image-version must be 1"
          {:value (:yin.box/image-version m)}))
  (when-not (= :runtime (:image/type m))
    (bad! ":image/type must be :runtime" {:value (:image/type m)}))
  (when-not (= "python3" (:image/name m))
    (bad! ":image/name must be \"python3\"" {:value (:image/name m)}))
  (when-not (non-blank-string? (:image/tag m))
    (bad! ":image/tag must be a non-blank string" {:value (:image/tag m)}))
  (when-not (non-blank-string? (:image/version m))
    (bad! ":image/version must be a non-blank string" {:value (:image/version m)}))

  (let [lang (:language m)]
    (when-not (map? lang)
      (bad! ":language must be a map" {:value lang}))
    (when-not (= :python (:name lang))
      (bad! ":language/:name must be :python" {:value (:name lang)}))
    (when-not (= 3 (:major lang))
      (bad! ":language/:major must be 3" {:value (:major lang)}))
    (when-not (= :subset (:compatibility lang))
      (bad! ":language/:compatibility must be :subset" {:value (:compatibility lang)}))
    (when-not (non-blank-string? (:reference-version lang))
      (bad! ":language/:reference-version must be a non-blank string"
            {:value (:reference-version lang)})))

  (let [rt (:runtime m)]
    (when-not (map? rt)
      (bad! ":runtime must be a map" {:value rt}))
    (when-not (= :yin.vm (:engine rt))
      (bad! ":runtime/:engine must be :yin.vm" {:value (:engine rt)}))
    (when-not (= "yin-python3-v1" (:semantic-abi rt))
      (bad! ":runtime/:semantic-abi must be \"yin-python3-v1\""
            {:value (:semantic-abi rt)}))
    (when-not (= 1 (:uast-version rt))
      (bad! ":runtime/:uast-version must be 1" {:value (:uast-version rt)})))

  (let [compiler (:compiler m)]
    (when-not (map? compiler)
      (bad! ":compiler must be a map" {:value compiler}))
    (when-not (= :yang.python (:frontend compiler))
      (bad! ":compiler/:frontend must be :yang.python" {:value (:frontend compiler)})))

  (let [effects (:effects m)]
    (when-not (map? effects)
      (bad! ":effects must be a map" {:value effects}))
    (let [req (:required effects)]
      (when-not (set? req)
        (bad! ":effects/:required must be a set" {:value req}))
      (when-not (contains? req :stream/append)
        (bad! ":effects/:required must contain :stream/append" {:value req}))))

  (when-not (false? (:native-extensions m))
    (bad! ":native-extensions must be false" {:value (:native-extensions m)}))

  m)

(defn read-image
  "Read the `python.box` image file from the classpath and return its manifest
  map, validated. Throws `{:yin.box/error :python3-image}` if the resource is
  missing or not valid EDN. This is the on-disk form of `core-image`; a test
  pins that the two stay in sync."
  []
  (let [url (io/resource image-file)]
    (when-not url
      (bad! (str "image file not on classpath: " image-file) {:file image-file}))
    (validate-image (edn/read-string (slurp url)))))
