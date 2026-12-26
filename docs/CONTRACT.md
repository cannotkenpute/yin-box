# yin.box module contract (v0.1 parallel build)

This is the ground truth for the 15-agent parallel build. Each agent owns exactly one
namespace (file) and MUST NOT create or edit any other file. The only shared shell command
is the read-only test runner; no agent re-runs another agent's file's tests.

## Verified engine facts (do not re-derive; trust these)

- Engine checkout: `/home/kshen/.gemini/antigravity/scratch/datomworld` (read-only reference).
- `deps.edn` already wires `datomworld/datomworld {:local/root "/home/kshen/.gemini/antigravity/scratch/datomworld"}`.
  Everything is on the classpath; `:paths ["src" "test"]`.
- Engine namespaces that EXIST in the checkout: `yin.vm`, `yin.vm.semantic`, `yin.vm.engine`,
  `yin.content`, `yin.transport`, `yang.python`, `dao.stream`, `dao.stream.apply`,
  `dao.stream.ringbuffer`, `dao.stream.ws`, `dao.db`, `dao.db.in-memory`.
- Engine namespaces that DO NOT exist (checkout lags upstream): `dao.lease`, `dao.shibi`,
  `dao.jing`, `dao.space`. Build these as `yin.box.*` modules (see assignments), mirroring the
  `dao.sandbox.*` prototype surface in `/home/kshen/Documents/projects/datomworld-sandbox/src/dao/sandbox/`.
- `yin.box.adapter` (existing): `create-vm`, `eval-ast`, `compile-source`, `value`, `output`,
  `stdout-stream-key`.
- `yin.box.manifest` (existing): `validate`, `validate-resources`, `validate-authority`,
  `current-version`, `valid-frontends`, `valid-resource-keys`, `valid-requested-caps`.
- `yin.box.runtime` (existing): `box`, `run`, `eval-source`, `eval-ast`, accessors `status value
  error output manifest-of`.
- `yin.box.core` (existing): `run-manifest`, `run-source`, `validate-manifest`, `version`.
- `yin.box.cli` (existing): `-main` (run/eval/version + later-milestone stubs).

## Engine API ground truth (verified live)

- `(sem/create-vm {:env {:x 5} :primitives <map>})` → SemanticVM. `:primitives` REPLACES the
  table; merge `yin.vm/primitives` first. Extra opts keys are DROPPED — assoc `:store` keys
  after construction.
- `(vm/eval vm ast)` → new VM; `(vm/value vm)` → result; `(vm/halted? vm)`, `(vm/blocked? vm)`.
- `(py/compile "1 + 2")` → AST map `{:type :literal ...}`; subset: literals, vars, `+ - * /`,
  comparisons, and/or, `lambda`, single-line `def`, calls, ternary. NO assignment/imports/lists/
  dicts/loops.
- `(vm/ast->datoms ast)` → `[e a v t m]` vector; `(vm/datoms->ast ...)` round-trips.
- `dao.stream`: `(ds/open! {:type :ringbuffer :capacity nil})`; `(ds/put! s v)` →
  `{:result :ok ...}` / `{:result :full}`; `(ds/next s {:position n})` →
  `{:ok v :cursor c}` | `:blocked` | `:end` | `:daostream/gap`.
- `dao.db.in-memory`: `(im/create {})`; `(db/with db [[:db/add 1 :name "a"]])` →
  `{:db-after ...}`; `(db/q '[:find ?e ?n :where [?e :name ?n]] db)`; **entity ids are numbers**.
- `yin.vm.engine`: `park-continuation`, `resume-continuation`, `resolve-var`, `vm-value`.
  `yin.transport`: `export-continuation` (2-arg: parked-cont + hash-cache),
  `import-continuation`, `export-ast`, `import-ast`. `yin.content`: `compute-content-hashes`.
- Clojure CLI: `~/.local/bin/clojure` (NOT on PATH). Run tests read-only:
  `cd ~/Documents/projects/yin-box && ~/.local/bin/clojure -M:test -n <your.ns-test>`.

## File ownership (15 agents — one file each; STRICT)

| Agent | Owns (create) | Test (create) | Notes |
|---|---|---|---|
| 1 | `src/yin/box/facts.clj` | `test/yin/box/facts_test.clj` | d5 tuple facts, append/tx/lookup/query |
| 2 | `src/yin/box/jing.clj` | `test/yin/box/jing_test.clj` | content store, sha256 hex refs |
| 3 | `src/yin/box/space.clj` | `test/yin/box/space_test.clj` | scoped tuple space (proto dao.space) |
| 4 | `src/yin/box/events.clj` | `test/yin/box/events_test.clj` | event stream on dao.stream |
| 5 | `src/yin/box/lease.clj` | `test/yin/box/lease_test.clj` | prototype lease book, subordinate to dao.lease.md |
| 6 | `src/yin/box/shibi.clj` | `test/yin/box/shibi_test.clj` | capability tokens, allows?/attenuate |
| 7 | `src/yin/box/authority.clj` | `test/yin/box/authority_test.clj` | effective-authority = intersection (spec §21) |
| 8 | `src/yin/box/fuel.clj` | `test/yin/box/fuel_test.clj` | instruction fuel cost model (§12) |
| 9 | `src/yin/box/memory.clj` | `test/yin/box/memory_test.clj` | memory accounting book (§13) |
| 10 | `src/yin/box/verifier.clj` | `test/yin/box/verifier_test.clj` | manifest integrity (hash/deps) (§15) |
| 11 | `src/yin/box/schema.clj` | `test/yin/box/schema_test.clj` | box datom schema + fact templates (§16) |
| 12 | `src/yin/box/scheduler.clj` | `test/yin/box/scheduler_test.clj` | runnable-queue quantum scheduler (§11) |
| 13 | `src/yin/box/lifecycle.clj` | `test/yin/box/lifecycle_test.clj` | box state transitions (§18) |
| 14 | `src/yin/box/snapshot.clj` | `test/yin/box/snapshot_test.clj` | checkpoint/replay on content hashes |
| 15 | `src/yin/box/streams.clj` | `test/yin/box/streams_test.clj` | virtual-device allocator (§26) |

## Rules for every agent

1. Create ONLY your two files (the `.clj` and its `_test.clj`). Do not touch `core.clj`,
   `runtime.clj`, `manifest.clj`, `adapter.clj`, `cli.clj`, `deps.edn`, or any other agent's file.
2. Your namespace is `yin.box.<name>`; require only: engine namespaces, existing `yin.box.*`
   namespaces that ALREADY EXIST (adapter/manifest/runtime/core), and clojure core. Do NOT
   require another agent's namespace that does not exist yet — agents 1–15 may not depend on
   each other. If you think you need another agent's module, reimplement the tiny bit you need
   locally instead (self-contained namespaces only).
3. Plain data in / plain data out; no atoms except where the mirror module uses them; never read
   a clock implicitly — pass `now` as an argument where time matters (lease, scheduler).
4. Mark anything prototype-grade or deferred HONESTLY in the docstring (e.g. "subordinate to
   dao.lease.md, prototype book only, no absolute time in facts").
5. Every public fn gets a docstring; every fn you test is verified by RUNNING the test.
6. Verify with the read-only runner: `~/.local/bin/clojure -M:test -n <ns-test>` — the test must
   pass before you report done. Report the passing test line.
7. Do not add dependencies to `deps.edn`.
8. Report back: what you built, the exact test result line, and any honest limitation.

## Style

Mirror the existing files: `(ns yin.box.<name> "...")`, `(:require ...)`, `;; ===...` section
dividers, 2-space indent, plain maps, `defn` with docstrings. Prefer total functions; avoid
cleverness; name things after what they do to streams.
