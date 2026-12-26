(ns yin.box.core
  "Public entry points for yin.box. A thin, namespace-flattening surface over
  runtime/manifest/adapter so callers (the CLI now, the dao.sandbox backend
  soon) never reach into the internals."
  (:require [yin.box.manifest :as manifest]
            [yin.box.runtime :as runtime]))

(def ^:const version "0.1.0")

(defn validate-manifest
  "Validate a manifest map; returns it unchanged or throws ex-info."
  [m]
  (manifest/validate m))

(defn run-manifest
  "Run a manifest on the real Yin.VM engine. Returns a box map (see
  yin.box.runtime/box)."
  [m]
  (runtime/run m))

(defn run-source
  "Run a single Python source string as an ad-hoc box (a manifest is built
  around it). Convenience for REPL/probe use."
  [src]
  (runtime/run {:yin.box/version 1
                :box/name "adhoc"
                :runtime {:engine :yin.vm
                          :abi "yin-semantic-v1"
                          :frontend :yang.python}
                :program {:source src}}))
