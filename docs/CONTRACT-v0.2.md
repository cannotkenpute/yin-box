# yin.box v0.2 contract — 15-agent parallel build (image + python3)

Ground truth for the v0.2 wave (Yin.Box image architecture + `python3:core` runtime).
One owner per file. Each agent creates exactly its `.clj` and its `_test.clj`; nothing else.

## Environment

- Project root: `/home/kshen/Documents/projects/yin-box` (Clojure, offline, JVM).
- Clojure CLI: `~/.local/bin/clojure` — **NOT on PATH**.
- Run one test: `cd ~/Documents/projects/yin-box && ~/.local/bin/clojure -M:test -n <your.ns>-test`
- Full suite: `~/.local/bin/clojure -M:test` (currently 158 tests / 1025 assertions / 0 failures — keep it green for YOUR file).
- Engine checkout (read-only): `/home/kshen/.gemini/antigravity/scratch/datomworld`.
- Specs in-tree: `docs/SPEC-v0.2.md` (parent), `docs/SPEC-python3.md` (python3 child). Read only.

## Verified ground truth (do not re-derive)

Engine probe (ran here, `yin.box.core/run-source`):

| Input | Result |
|---|---|
| `"1 + 2"` | `:box/status :ok`, `:box/value 3` |
| `"print(\"hi\")"` | `:ok`, output `["hi"]` |
| `"def square(x): return x * x\nprint(square(6))"` | `:ok`, output `["36"]` |
| `"[1, 2, 3]"` | `:error` "Tokenization error" |
| `"x = 5"` | `:error` "Expected :newline " |

So: **expressions, `print`, single-line `def` + call are the runnable subset.** Lists, assignment,
loops, `if`, dicts, imports are NOT runnable today — every module must say so honestly, not fake it.

Existing stable modules you MAY require (nothing else):

- `yin.box.adapter`: `create-vm opts` → VM (opts: `:env`); `compile-source src` → AST (throws on
  unsupported syntax); `eval-ast vm ast` → new VM; `value vm`; `output vm` → vector of lines;
  `stdout-stream-key`.
- `yin.box.verifier`: `content-hash s` → `"sha256:<64hex>"`; `hash-prefix` = `"sha256:"`;
  `valid-ref?`, `normalize-ref`, `verify-content`.
- `yin.box.manifest`: `validate`, `current-version` (1), `valid-frontends` (#{:yang.python}),
  `valid-resource-keys`, `valid-requested-caps`.
- `yin.box.jing`: content store (`put-content!`, `get-content`, `has-content?`, refs sha256 hex).
- `clojure.string`, `clojure.set`, `clojure.java.io` (core).

You MUST NOT require any `yin.box.image.*`, `yin.box.runtime.*`, or
`yin.box.runtime.python3.*` namespace — those are written in parallel. Every module is
self-contained over plain maps/data using the shared vocabulary below.

## Shared vocabulary (the seams the parent wires later)

- Content ref: `"sha256:<64 lowercase hex>"` (reuse `yin.box.verifier/content-hash`).
- Image manifest keys — `:yin.box/image-version` (1), `:image/type` ∈
  #{:runtime :application :module :continuation}, `:image/name` (string), `:image/tag` (string),
  `:image/version` (string), `:image/extends` (vec of refs), `:image/modules` (map name→ref OR
  vec of refs), `:image/resources` (vec of refs), `:image/effects` (set of keywords),
  `:image/compatibility` (map, e.g. {:uast-version 1 :semantic-abi "yin-semantic-v1"}),
  `:image/program` (map), `:image/runtime` (ref or map), `:image/hash` (ref, the identity).
- Semantic ABI strings: `"yin-semantic-v1"`, `"yin-python3-v1"`.
- Status keywords: `:ok :error :empty :ready :loaded :resolved :unavailable :destroyed`.
- Unsupported marker (MUST be used for anything not yet real, never silently no-op):
  `{:unsupported <keyword> :reason "<string>"}`.
- A "container context" is a plain map carrying at least `:status` and a live `:vm` where relevant.

## Module map (15 agents — one file each, STRICT)

### A. v0.2 image / runtime — 7 agents

1. `src/yin/box/image/manifest.clj` (+ test) — image manifest schema (§8/§10).
   `image-types` (set), `validate m` → m or throw ex-info `{:yin.box/error :image-manifest}`,
   `canonical m` → deterministic String (recursively sort map keys and sets; keep vectors in
   order; `pr-str`), `content-hash m` → ref via `yin.box.verifier/content-hash` of canonical,
   `ref m` → alias for `content-hash`. Strict: reject unknown `:image/*` keys and bad types.

2. `src/yin/box/image/graph.clj` (+ test) — content-addressed DAG (§9).
   `dependencies m` → vec of refs (from `:image/extends` + `:image/modules` + `:image/runtime`
   when refs), `validate-graph manifest-map` (map ref→manifest) → throw on cycle / depth
   (> `max-depth` 32) / node count (> `max-nodes` 1000), `topo-order manifest-map` → vec of refs
   (deps before dependents), `reachable manifest-map root-ref` → set of refs. Pure over maps.

3. `src/yin/box/image/resolver.clj` (+ test) — resolution algorithm (§13).
   `resolve lookup alias-or-ref` → manifest map (walk `:image/extends`/`:image/modules`,
   reject cycles via inline DFS), `resolve-graph lookup root-ref` →
   `{:root ref :manifests {ref m} :order [refs]}`. `lookup` is a map ref→manifest or a fn
   ref→manifest; missing ref throws ex-info `{:yin.box/error :unresolved}`.

4. `src/yin/box/runtime/protocol.clj` (+ test) — the `RuntimeProvider` protocol (§23).
   `defprotocol RuntimeProvider` with `runtime-capabilities`, `compatible?`,
   `resolve-runtime!`, `initialize!`, `evaluate!`, `suspend!`, `resume!`,
   `export-continuation!`, `destroy!` (each takes provider + documented args). Also
   `unsupported op reason` → `{:unsupported op :reason reason}`. A test provider record that
   implements `evaluate!` trivially and marks suspend/resume/export `unsupported`.

5. `src/yin/box/runtime/profile.clj` (+ test) — semantic profiles (§18/§20).
   `profiles` → map of profile keyword → `{:frontend :yang.python|:yin|:yang.clojure|:yang.php
   :profile :core|:standard|:graphics :semantic-abi "..."}`, `compatible? profile runtime-manifest`
   → boolean (both `:semantic-abi` and `:uast-version` match), `profile-for name-keyword` → map
   or nil. Profiles: `:yin/core :python/core :clojure/core :php/core :python/standard
   :python/graphics :agent/core`.

6. `src/yin/box/image/registry.clj` (+ test) — aliases + signed registration (§11/§14).
   `register registry publisher manifest` → registry' (alias→latest-ref + `:registrations`
   vec of `{:ref :publisher :at}`), `resolve-alias registry alias` → ref (throws if unknown),
   `registration-facts manifest` → vec of `[e a v t m]` d5 tuples per §11 (entities may be
   keywords; `t` a long, `m` 0).

7. `src/yin/box/image/builder.clj` (+ test) — Yinfile + lockfile (§26–28).
   `read-yinfile edn-string` → map (validate required keys `:name :version :runtime :source`),
   `build yinfile sources` → image manifest map (hash each source string via
   `yin.box.verifier/content-hash`, set `:image/program` and `:image/modules`),
   `lock yinfile manifest` → lockfile map `{:lock/version 1 :runtime {:hash ...} :modules {...
   :hash} :program {:uast ...} :semantic-abi ...}`.

### B. python3 image / runtime — 8 agents

8. `src/yin/box/runtime/python3/image.clj` (+ test) — `python3:core` image (§5/§6).
   `image-version` = `"0.2.1"`, `profiles` → map `:python3/core :python3/standard
   :python3/graphics :python3/compute :python3/agent :python3/education` → `{:extends ...
   :language ... :compatibility :subset}`, `core-image` → the `python3:core` manifest map (§6
   shape: `:image/type :runtime`, `:image/name "python3"`, `:image/tag "core"`,
   `:language {:name :python :major 3 :compatibility :subset :reference-version "3.12"}`,
   `:runtime {:engine :yin.vm :semantic-abi "yin-python3-v1" :uast-version 1}`,
   `:compiler {:frontend :yang.python}`, `:effects {:required #{:stream/append}}`,
   `:native-extensions false`), `validate-image m` → m or throw.

9. `src/yin/box/runtime/python3/compatibility.clj` (+ test) — compatibility matrix (§12).
   `matrix` → feature-keyword → `{:status :supported|:planned|:unsupported :target
   :core|:standard|:advanced|:external}`; `supported? feature`, `status-of feature`,
   `target-of feature`, `features` (all), `supported-features`. MUST reflect the verified
   subset: `:arithmetic :comparisons :lambda :simple-functions :boolean :ternary` are
   `:supported`; `:assignments :conditionals :for-loops :while-loops :lists-tuples :dicts-sets
   :imports` are `:planned :core`; `:exceptions :classes :comprehensions :generators :decorators`
   are `:planned :standard`; `:async-await :metaclasses` `:unsupported`; `:native-c-extensions`
   `:unsupported :external`.

10. `src/yin/box/runtime/python3/adapter.clj` (+ test) — the `Python3Runtime` protocol + the
    real Yin provider (§20). `defprotocol Python3Runtime` with `load-image! compile-source!
    create-context! load-module! evaluate! deliver-input! inspect-context suspend!
    export-continuation! restore-continuation! destroy!`; `->YinProvider` record and
    `yin-provider` instance. `compile-source!` wraps `yin.box.adapter/compile-source`;
    `create-context!` builds `{:vm (yin.box.adapter/create-vm {}) :status :ready :output []}`;
    `evaluate!` compiles, evals, returns `{:vm ... :status :ok/:error :value ... :output [...]
    :ms ...}` (catch Throwable → `:status :error`); `load-module! deliver-input! suspend!
    export-continuation! restore-continuation!` return the `unsupported` marker; `destroy!` →
    `{:status :destroyed}`. **evaluate! must actually run** `"def square(x): return x * x\nprint(square(6))"` → output `["36"]` in the test.

11. `src/yin/box/runtime/python3/compiler.clj` (+ test) — compilation pipeline (§11).
    `compile source` → `{:ast <ast>}` for the supported subset (wrap
    `yin.box.adapter/compile-source`; on throw return `{:error msg :kind ...}` not throw),
    `detect-unsupported source` → feature keyword (e.g. `:lists-tuples` for `[`, `:assignments`
    for `x =`, `:imports` for `import `, `:conditionals` for `if `, `:for-loops` for `for `,
    `:while-loops` for `while `) or nil, `classify-error throwable` →
    `{:kind :syntax-error|:unsupported|:runtime-error :message ...}`.

12. `src/yin/box/runtime/python3/builtins.clj` (+ test) — builtin table (§16).
    `builtins` → map name-string → `{:arity n|:variadic :policy :allowed|:restricted
    :status :available|:planned}`, `restricted` → map of dangerous builtins →
    policy string (`open` scoped-vfs, `__import__` semantic-resolver, `eval`/`exec` disabled,
    `compile` disabled-or-cap, `globals` guest-only, `getattr`/`setattr` guest-only),
    `available? name`, `policy-of name`. `print` is `:available :allowed`; `len`/`range`/`int`/
    `str`/`abs`/`min`/`max`/`sum`/`pow`/`list`/`dict`/`set`/`tuple`/`bool`/`float`/`round`/
    `sorted`/`reversed`/`enumerate`/`zip`/`map`/`filter`/`all`/`any`/`type`/`isinstance`/`repr`
    are `:planned` (declared, not yet wired).

13. `src/yin/box/runtime/python3/objects.clj` (+ test) — object model (§13).
    `types` → set of python type keywords (`:python/none :python/bool :python/int :python/float
    :python/str :python/bytes :python/tuple :python/list :python/dict :python/set :python/function
    :python/class :python/instance :python/generator`), `type-of v` → keyword (Clojure nil →
    `:python/none`, boolean → `:python/bool`, integer → `:python/int`, double → `:python/float`,
    string → `:python/str`, vector → `:python/list`, map → `:python/dict`, set → `:python/set`,
    fn → `:python/function`), `make-object type value` → `{:object/id <long> :object/type type
    :object/value value}`, `object? v`.

14. `src/yin/box/runtime/python3/modules.clj` (+ test) — module system (§17).
    `module-table` → map `{"math" "sha256:<64hex placeholder>" "json" "..." "random" "..."}`
    (clearly placeholder refs, documented), `resolve-module table name` →
    `{:name name :ref ref :status :resolved}` or `{:name name :status :unavailable}`,
    `import-name source-line` → module name or nil (handle `import math`,
    `from random import randint`), `available-modules table` → set of names.

15. `src/yin/box/runtime/python3/prelude.clj` (+ test) — semantic prelude (§4).
    `prelude` → map of the builtin names → `{:status :available|:planned}` (mirror builtins),
    `install-print! vm` → VM with the `print` primitive installed (use `yin.box.adapter/create-vm`
    + re-wire — simplest: build a fresh VM via `yin.box.adapter/create-vm {}` which already
    installs `print`), `installed? vm` → boolean (checks the stdout stream key exists).

## Hard rules (every agent)

1. Create ONLY your `.clj` and `_test.clj`. Never edit `deps.edn`, `docs/*`, or another agent's
   files (they write in parallel).
2. JVM Clojure only, offline. Names, arities and return shapes EXACT as in the module map.
3. Honesty is mandatory: anything the engine cannot run must return the `unsupported` marker or
   a `:planned`/`:unsupported` status — never a silent no-op, never a fake result.
4. Require only the allowed existing modules + core; never require a sibling namespace.
5. Run your own test; report `files, command, pass-line, deviations`.
