# Yin.Box — specification (v0.2 draft, implementation-tracking)

This file is the *living* spec: the reference design (the `Yin.Box` technical spec posted
elsewhere) annotated with what this repository actually implements, so the two can't drift.
Left column = the spec's claim; right = the truth in this tree.

## Architectural position

Yin.Box realizes a missing part of datom.world's computational architecture: the
**authorized, resource-bounded continuation** — computation that can be created, inspected,
suspended, leased, transferred and resumed without transporting an operating system.

It is *subordinate to* and *composed from* the datom.world axioms and operative contracts:

- **Four Foundational Axioms** (`docs/design/datom.world.md`): Everything is a Stream;
  Interpretation Creates Semantics; Code and State are Datoms; Everything is a Continuation.
- **The operative lease contract** (`docs/design/dao.lease.md`): a lease is a grant that lapses
  unless renewed; it adds no operation to any contract and no key to any stream result map.
- **The six Non-Negotiable Invariants**: no hidden global state, no implicit control flow, no
  callbacks (callbacks are stream events), no shared mutable state, don't collapse interpretation
  and execution, don't assume graphs — construct them from tuples.

## Design principles → obligations here

| Principle | Obligation in this tree |
|---|---|
| Everything is a stream | Output is a `dao.stream`; events are stream events; external effects are mediated (later). |
| Interpretation creates semantics | A box meaning is whatever an interpreter makes of its manifest + VM state; no privileged reader. |
| Code and state are datoms | Manifest/facts are d5 tuples; the live CESK state is a VM value, not a file. |
| Everything is a continuation | Later milestone: park/resume + portable serialization (spec v0.4). |
| Explicit authority | Capabilities (shibi) + effective-authority intersection (spec §21). |
| Contractual resources | Lease book + fuel + memory accounting (prototype; subordinate to dao.lease.md). |
| Minimal infrastructure | Reuse the engine checkout; no competing infra. |

## Implementation status (spec §47 honesty table applied)

| Spec capability | Status here |
|---|---|
| Yin.VM integration | ✅ verified at source + live (adapter) |
| Yang Python compilation | ✅ verified (subset) |
| Semantic execution | ✅ via `vm/eval` |
| DaoStream output | ✅ `print` → ringbuffer stream |
| Manifests (content-addressed) | ✅ `yin.box.manifest` (strict validation) |
| Resource leasing | ⚠️ prototype book (`yin.box.lease`), NOT the operative dao.lease contract |
| Shibi authorization | ⚠️ prototype tokens (`yin.box.shibi`) |
| Instruction fuel / memory accounting | ⚠️ placeholder cost model (`yin.box.fuel`/`memory`) |
| Worker-process confinement | ❌ later (spec §23 L1) |
| Portable CESK serialization | ❌ later (spec v0.4) |
| Distributed execution / migration / recovery | ❌ later (spec v0.5/v0.6) |
| Secure public multi-tenancy | ❌ hardening required (spec §24/§44) |

## Ground-truth corrections to the reference spec

1. **§6 "source-level verified" foundation maps to `dao.sandbox.*`, not the operative
   `dao.lease`.** The engine checkout has no `dao.lease`/`dao.shibi`/`dao.jing`/`dao.space`
   implementation (it lags upstream). yin.box builds those surfaces itself as `yin.box.*`
   prototype modules and is explicit that they are subordinate to the operative `dao.lease.md`.
2. **§6's existing-module table** (engine.clj/pyfront.clj/runtime.clj/worker.clj/isolation.clj/
   facts.clj/jing.clj/space.clj/events.clj/lease.clj/shibi.clj/snapshot.clj) matches the
   `datomworld-sandbox` repo, which is *this* repo's sibling, not a dependency — those modules
   are the pattern yin.box generalizes, not the thing yin.box imports.
3. **§16/§21 absolute time.** `:capability/expires-at <epoch-ms>` in the reference spec violates
   the operative contract's "no absolute time in any fact" rule. yin.box represents expiry as a
   duration-from-issue and passes `now` into `allows?`/`judge` instead of storing wall-clock
   timestamps in facts.
4. **§7's physical-host-exclusion** is correct and is preserved: a box's logical identity carries
   no host binding; migration revalidates authority per epoch (§32).

## Acceptance criteria (v0.1, spec §46) — met/due

- [x] Execute supported Python and Yin programs on the actual Yin.VM engine.
- [x] Run without Docker for those supported programs.
- [ ] Restricted worker-process execution (later).
- [ ] Enforce CPU, memory and wall-clock limits (fuel/memory are bookkeeping only; OS limits later).
- [ ] Route external operations through explicit capabilities (print seam only today).
- [x] Expose input and output through DaoStream (output only; input later).
- [x] Load immutable content-addressed manifests.
- [ ] Integrate with the DaoSandbox IDE (the sandbox branch is a separate repo/step).
