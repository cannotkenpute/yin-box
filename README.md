# yin.box

**Continuation-native sandbox and distributed execution protocol — a Docker-independent
execution layer on datom.world's Yin.VM.**

Yin.Box packages the information needed to execute and resume computation within a compatible
Yin.VM environment, instead of shipping an operating-system environment like a container. It is
the computational portability and confinement primitive behind [datom.world](https://github.com/sonwh98/datomworld),
composed from that project's own primitives (`dao.stream`, `yin.vm`, `yang.*`) rather than
introducing competing infrastructure. Its first concrete foundation — the Yin.VM/Python IDE
integration and the `{facts,jing,space,events,lease,shibi,snapshot}` surfaces this repository
generalizes — lives in [datomworld-sandbox](https://github.com/cannotkenpute/datomworld-sandbox).

> **Status: v0.1.** This repository implements the "extract the Yin engine" milestone (spec §45
> v0.1/v0.2). It runs supported Python and Yin programs on the *real* Yin.VM engine, without
> Docker. Portable continuations, distributed execution, migration and OS-level multi-tenancy
> are later milestones and are stated as such, not silently approximated.

## What works today

- `yin.box run <file.py>` — execute a Python program (the Yang Python *subset*) on the Yin.VM
  engine, Docker-independent.
- `yin.box eval "<expr>"` — evaluate a single expression.
- Immutable, content-addressed manifests (spec §14) with strict, deny-by-default validation.
- A verified adapter over the actual Yin.VM API (`vm/eval`, `yang.python/compile`,
  `yin.vm.semantic/create-vm`, `dao.stream` output).

## What it is not (honest limits)

1. **Not a general Python runtime.** The Yang Python frontend supports a *subset* — expressions,
   single-line `def`, calls, arithmetic, `print` — but **no imports, lists/dicts, assignment,
   loops, or third-party packages**. Programs that run under Docker CPython will not all run
   under yin.box. This is a real semantic gap (spec §3 "Linux/POSIX compatibility: not a primary
   goal"), not an implementation bug.
2. **Not OS-confined.** v0.1 runs in-process in the host JVM. Worker-process isolation (spec §23
   L1) is a later milestone; do not run untrusted workloads yet.
3. **Not a secure public sandbox.** Capabilities, leases and fuel here are prototype-grade
   bookkeeping subordinate to the operative `dao.lease.md` contract; they have not been
   adversarially tested (spec §24, §44).

## Modules

| namespace | responsibility |
|---|---|
| `yin.box.adapter` | Thin, verified seam over the Yin.VM engine |
| `yin.box.manifest` | Immutable manifest + strict validation |
| `yin.box.runtime` | The box: manifest + live VM + evaluation |
| `yin.box.core` | Public entry points |
| `yin.box.cli` | `yin.box` command line |
| `yin.box.{facts,jing,space,events}` | durable facts, content store, scoped space, event stream |
| `yin.box.{lease,shibi,authority}` | prototype lease book, capability tokens, effective authority |
| `yin.box.{fuel,memory,verifier,schema}` | instruction fuel, memory accounting, content verification, box schema |
| `yin.box.{scheduler,lifecycle,snapshot,streams}` | scheduling, lifecycle, replay-snapshot, virtual devices |

See `docs/CONTRACT.md` for the module contract and the verified engine facts this build is
grounded on.

## Running

```bash
export PATH="$PATH:$HOME/.local/bin"   # clojure lives here
clojure -M:run version
clojure -M:run eval "1 + 2"           # => 3
clojure -M:run run example.py
```

Tests:

```bash
clojure -M:test                        # all
clojure -M:test -n yin.box.runtime-test
```

## Structure

```
yin.box/
├── deps.edn            # datomworld/datomworld -> engine checkout
├── src/yin/box/*.clj
├── test/yin/box/*_test.clj
├── docs/CONTRACT.md    # module contract (parallel-build ground truth)
└── docs/SPEC.md        # the Yin.Box design specification (v0.2)
```

The engine (`yin.vm`, `yang.*`, `dao.stream`, `dao.db`) is consumed from the datom.world
checkout via `deps.edn`'s `:local/root`; yin.box does not duplicate it.

## Related repositories

- [datom.world](https://github.com/sonwh98/datomworld) — the engine and axioms (Yin.VM, Yang,
  `dao.stream`, `dao.db`, the operative `dao.lease` contract).
- [datomworld-sandbox](https://github.com/cannotkenpute/datomworld-sandbox) — the Replit-style
  Python/Yin IDE whose engine integration and `{facts,jing,space,events,lease,shibi,snapshot}`
  surfaces yin.box extracts and generalizes.

## Contributors

- **cannotkenpute** — author, owner, maintainer
