# **Yin.Box v0.2**

## **Semantic images, runtimes and continuation-native execution**

**Document type:** Technical architecture and implementation specification\
**Version:** 0.2\
**Status:** Proposed\
**Architecture:** Datom.world / Tao Architecture\
**Execution engine:** Yin.VM\
**Supersedes:** Yin.Box v0.1 container-centric design

## **1. Executive summary**

Yin.Box is a lightweight, distributed computational environment built on Yin.VM, designed to provide an alternative to conventional containers for semantically compatible applications.

Version 0.2 introduces two fundamental abstractions:

- **Yin.Box Images:** Immutable, content-addressed declarations of programs, semantic dependencies and execution requirements.
- **Yin.Box Runtimes:** Compatible interpretations of those images through Yin.VM, providing language semantics, libraries, primitives and mediated external effects.

Unlike Docker, Yin.Box does not require packaging an operating system, native language interpreter or complete filesystem for every application.

Instead, computation is represented through Universal AST datoms, interpreted through Yin.VM, governed by Shibi, allocated through DaoLease and communicated through DaoStream.

The continuation remains the fundamental computational unit.

## **2. Changes introduced in v0.2**

| Component          | v0.1                     | v0.2                               |
| ------------------ | ------------------------ | ---------------------------------- |
| Execution unit     | Container instance       | Authorized continuation            |
| Packaging          | Execution manifest       | Semantic image graph               |
| Language support   | Python-oriented          | Multiple runtime profiles          |
| Dependencies       | Workspace files          | Content-addressed semantic modules |
| Runtime selection  | Fixed engine             | Compatibility-based resolution     |
| Image distribution | Unspecified              | Datom discovery and DaoJing        |
| Scheduling         | Container scheduler      | Placement interpreters             |
| Graphics           | Custom display interface | PostGraphics integration           |
| Migration          | Complete state transfer  | Selective continuation transfer    |
| Authority          | Container permissions    | Shibi-scoped effects               |
| Resources          | Container limits         | DaoLease contracts                 |

## **3. Architectural principles**

Yin.Box must preserve the four foundational principles of Datom.world.

| Principle                        | Yin.Box interpretation                                                              |
| -------------------------------- | ----------------------------------------------------------------------------------- |
| Everything is a stream           | Execution requests, output, resource observations and lifecycle events are streams. |
| Interpretation creates semantics | Images declare semantics; compatible runtimes interpret them.                       |
| Code and state are datoms        | Programs and durable execution state have inspectable representations.              |
| Everything is a continuation     | Computation can be suspended and potentially resumed elsewhere.                     |

Yin.Box must not introduce a separate database, authorization system, distributed consensus mechanism or proprietary computational representation where existing Datom.world primitives are sufficient.

# **Part I. System architecture**

## **4. Architecture overview**

## **Yin.Box applications**

DaoSandbox · Distributed functions · AI agents · Services

Python

Clojure

PHP

Yang compiler

Source representation → Universal AST

Yin.Box Images

Programs · Modules · Semantic profiles

Yin.Box Runtimes

Interpretation · Libraries · Effects

### **Yin.VM**

Continuation execution · CESK state

Shibi

Authority

DaoLease

Resources

DaoStream

Communication

DaoSpace

Data environment

DaoJing

Content persistence

PostGraphics

Visual output

Datom Node Infrastructure

Physical hardware · Discovery · Transport · Confinement

## **5. Core abstractions**

Yin.Box defines five distinct computational objects.

| Object                | Description                                                           |
| --------------------- | --------------------------------------------------------------------- |
| Image                 | Immutable declaration of computational content                        |
| Runtime               | Interpreter realization satisfying a semantic profile                 |
| Module                | Independently addressable semantic dependency                         |
| Continuation          | Suspended or active computational state                               |
| Execution realization | Temporary binding of computation to authority, resources and hardware |

An image does not execute itself. A runtime interprets it. A continuation represents the progress of that interpretation.

An execution realization is defined as:

\\[ X=(I,R,C,A,L,S,E) \\]

Where:

| Symbol  | Meaning                   |
| ------- | ------------------------- |
| \\(I\\) | Image reference           |
| \\(R\\) | Compatible runtime        |
| \\(C\\) | Continuation              |
| \\(A\\) | Effective authority       |
| \\(L\\) | Resource lease            |
| \\(S\\) | Stream and space bindings |
| \\(E\\) | Execution epoch           |

# **Part II. Yin.Box Images**

## **6. Image definition**

A Yin.Box image is an immutable, content-addressed graph describing a computational artifact.

It is not a disk image, filesystem archive or executable operating-system environment.

An image may contain references to:

- Universal AST datoms.
- Semantic profiles.
- Language preludes.
- Reusable modules.
- Application resources.
- Effect interface requirements.
- Entry points.
- Provenance and compatibility metadata.

Images must not contain active authority, private credentials or physical resource allocations.

## **7. Image categories**

**Runtime image**

Declares language semantics, preludes and primitive interfaces.

**Application image**

Contains a program graph and its dependency references.

**Module image**

A reusable semantic library or computational component.

**Continuation image**

A portable descriptor of suspended computation.

Continuation images are private by default. Runtime and module images may be publicly distributed.

## **8. Image structure**

A proposed Yin.Box image manifest uses EDN for its human-readable representation.

```
{:yin.box/image-version 1

 :image/type :application
 :image/name "example-app"
 :image/version "1.0.0"

 :image/runtime
 "blake3:RUNTIME_MANIFEST_HASH"

 :image/program
 {:uast "blake3:PROGRAM_GRAPH_HASH"
  :entrypoint :main
  :source "blake3:OPTIONAL_SOURCE_HASH"}

 :image/modules
 ["blake3:MODULE_A"
  "blake3:MODULE_B"]

 :image/resources
 ["blake3:RESOURCE_A"]

 :image/effects
 #{:stream/read
   :stream/append}

 :image/compatibility
 {:uast-version 1
  :semantic-abi "yin-semantic-v1"}}
```

EDN is the authoring representation. A deterministic canonical encoding must be selected for hashing and signing.

Equivalent manifests must produce identical canonical bytes.

## **9. Content-addressed image graphs**

Every graph component is independently addressable and verifiable. Multiple applications can reference the same immutable modules.

Images form directed acyclic dependency graphs. Runtime resolution must reject invalid cycles, excessive dependency depth and oversized graphs.

Nodes retrieve missing blocks rather than repeatedly downloading entire environments.

## **10. Image identity**

Human-readable names are aliases. Content hashes are authoritative identities.

```
python:core
python:core-0.2
python:stable
```

These aliases resolve to immutable references:

```
blake3:RUNTIME_MANIFEST_HASH
```

An execution request must pin the resolved hash.

Updating `python:stable` must not silently modify an already running application.

## **11. Image datom representation**

```
[5000 :image/type :runtime 1 0]
[5000 :image/name "python" 1 0]
[5000 :image/tag "core-0.2" 1 0]
[5000 :image/hash "blake3:MANIFEST" 1 0]
[5000 :image/publisher "publisher-key" 1 0]
[5000 :image/semantic-abi "yin-semantic-v1" 1 0]
[5000 :image/module 5100 1 0]

[5100 :module/name "math" 1 0]
[5100 :module/hash "blake3:MATH" 1 0]
```

Image registration is a signed declaration published through authorized streams.

A mutable alias is represented through ordered alias-update events. The underlying content remains immutable.

## **12. Image inheritance**

Images can extend other images by referencing their immutable manifests.

```
{:image/type :runtime
 :image/name "python:graphics"

 :image/extends
 ["blake3:PYTHON_CORE"]

 :image/modules
 ["blake3:POSTGRAPHICS_BINDINGS"]

 :image/effects
 #{:graphics/emit
   :stream/read}}
```

Inheritance is dependency composition, not filesystem layering.

yin:core

Shared semantic foundation

python:core

clojure:core

php:core

python:graphics

python:standard

Illustrative profile inheritance. Language-specific modules retain their own semantic requirements.

## **13. Image resolution algorithm**

The image resolver must:

1. Resolve a requested alias to an immutable manifest.
2. Verify manifest integrity and publisher provenance.
3. Traverse the dependency graph.
4. Resolve inherited semantic requirements.
5. Reject incompatible or conflicting definitions.
6. Retrieve missing content.
7. Validate the resulting program graph.
8. Produce a deterministic resolved execution manifest.

Implicit dependency upgrades are prohibited during execution.

## **14. Image storage and caching**

Each node maintains a local content-addressed cache.

```
yin.box/
├── manifests/
├── content/
├── indexes/
├── leases/
└── checkpoints/
```

This is an illustrative local storage layout, not a required network representation.

Garbage collection should use reachability from pinned images, active executions, retained checkpoints and unexpired content leases.

Public content may be deduplicated across users. Private content must be isolated according to its authorization and encryption policy.

## **15. Image distribution**

Image distribution reuses the existing Datom node network.

Nodes discover image registrations and retrieve verified content from authorized peers. No mandatory central image registry is required.

Public image metadata can be widely replicated. Private application images and continuation descriptors must not enter unrestricted global synchronization streams.

# **Part III. Yin.Box Runtimes**

## **16. Runtime definition**

A Yin.Box runtime is an execution realization capable of interpreting a specified semantic profile through Yin.VM.

A runtime consists of:

| Component           | Responsibility                        |
| ------------------- | ------------------------------------- |
| Yin.VM adapter      | Execution and continuation management |
| Semantic profile    | Required computational semantics      |
| Language prelude    | Language-specific behavior            |
| Module resolver     | Semantic dependency loading           |
| Primitive table     | Approved intrinsic operations         |
| Effect broker       | Authorized external interactions      |
| Resource meter      | Execution accounting                  |
| Confinement adapter | Physical isolation                    |

A runtime image declares these requirements. A runtime implementation satisfies them.

This distinction is essential: downloading a runtime image must not automatically install arbitrary native code on the provider.

## **17. Runtime architecture**

Runtime image manifest

Required semantics and dependencies

**Yin.Box runtime resolver**

Semantic validator

Module loader

Prelude resolver

Primitive verifier

Yin.VM execution context

Resolved semantics · CESK · Continuation

Effect broker

Shibi

Resource meter

DaoLease

## **18. Initial runtime profiles**

Version 0.2 defines the following proposed runtime family.

| Runtime           | Frontend                     | Initial objective                  |
| ----------------- | ---------------------------- | ---------------------------------- |
| `yin:core`        | Universal AST                | Direct semantic execution          |
| `python:core`     | `yang.python`                | Supported Python subset            |
| `clojure:core`    | `yang.clojure`               | Supported Clojure subset           |
| `php:core`        | `yang.php`                   | Supported PHP subset               |
| `python:standard` | Extended Python frontend     | Additional libraries and semantics |
| `python:graphics` | Python + PostGraphics        | Graphical applications             |
| `agent:core`      | Compatible semantic frontend | Capability-controlled agents       |

The Python, Clojure and PHP profiles are based on previously identified Yang frontends. Their exact compatibility must be established through conformance testing.

## **19. Runtime image manifest**

```
{:yin.box/image-version 1

 :image/type :runtime
 :image/name "python:core"
 :image/version "0.2.0"

 :runtime
 {:engine :yin.vm
  :semantic-abi "yin-semantic-v1"
  :uast-version 1}

 :semantics
 {:language :python
  :profile :core
  :prelude "blake3:PYTHON_PRELUDE"
  :conformance "blake3:PYTHON_TESTS"}

 :compiler
 {:frontend :yang.python
  :version "PINNED_VERSION"}

 :modules
 ["blake3:BUILTINS"
  "blake3:MATH"]

 :primitives
 {:required
  #{:numeric/add
    :numeric/multiply
    :collection/get
    :function/apply}}

 :effects
 #{:stream/read
   :stream/append}

 :compatibility
 {:continuation-format "yin-continuation-v1"}}
```

The proposed ABI and continuation format identifiers are placeholders pending validation against upstream Yin.VM.

## **20. Semantic ABI**

A semantic ABI establishes the behavior that compatible runtime implementations must preserve.

It should specify:

- Universal AST schema version.
- Numeric representation and overflow behavior.
- Equality and comparison semantics.
- Evaluation order.
- Function application and closure behavior.
- Collection semantics.
- Error and exception representation.
- Primitive identifiers and signatures.
- Continuation compatibility.
- Effect request and response formats.

Two runtimes must not be considered compatible merely because they recognize the same AST nodes.

For example, Python integer behavior and Clojure numeric behavior may differ even when programs have structurally similar ASTs.

## **21. Language interoperability**

Python

Clojure

PHP

Yang semantic compilation

Universal AST + semantic profiles

Shared Yin.VM execution engine

Cross-language interoperability should occur through explicitly compatible semantic interfaces.

A Python application may import a Clojure-authored semantic module if the module's exported types, behavior and effects are compatible with the consuming runtime.

Cross-language compatibility is not automatic.

## **22. Semantic module format**

A module is an independently reusable computational artifact.

```
{:image/type :module

 :module/name "math.geometry"
 :module/version "1.0.0"

 :module/uast "blake3:MODULE_AST"

 :module/exports
 {:square
  {:arity 1
   :effects #{}}

  :area
  {:arity 2
   :effects #{}}}

 :module/requires
 {:semantic-abi "yin-semantic-v1"}

 :module/dependencies []}
```

Modules should be immutable, namespaced and explicitly exported.

Runtime module initialization must be bounded and must not implicitly acquire authority.

## **23. Runtime loading interface**

Proposed Clojure interface:

```
(defprotocol RuntimeProvider

  (runtime-capabilities [provider])

  (compatible?
    [provider semantic-profile])

  (resolve-runtime!
    [provider runtime-manifest])

  (initialize!
    [provider resolved-runtime context])

  (evaluate!
    [provider execution program budget])

  (suspend!
    [provider execution])

  (resume!
    [provider continuation event])

  (export-continuation!
    [provider execution])

  (destroy!
    [provider execution]))
```

The initial provider should adapt the existing `dao.sandbox.engine` implementation.

The runtime must explicitly report unsupported operations rather than pretend to support suspension, migration or instruction-level preemption.

## **24. Runtime sharing**

Nodes should share immutable runtime content while maintaining separate execution contexts.

Application A

Private context

Application B

Private context

Application C

Private context

Shared immutable semantic modules

Preludes · Libraries · Validated program graphs

Yin.VM implementation

Sharing immutable content does not imply sharing mutable stores, credentials or untrusted worker processes.

The initial secure implementation may require separate OS-confined workers, even when they use identical runtime images.

## **25. Native extensions**

Runtime images must not contain unrestricted native libraries or executable host extensions.

Extensions fall into three categories.

| Extension                     | Policy                           |
| ----------------------------- | -------------------------------- |
| Semantic modules              | Allowed after validation         |
| Provider-installed primitives | Explicitly approved and mediated |
| Arbitrary native binaries     | Unsupported by default           |

For example, a conventional Python package containing compiled C extensions cannot automatically execute inside Yin.VM.

Equivalent functionality may be provided through a semantic implementation or an authorized host service.

# **Part IV. Image construction**

## **26. Yinfile**

Yin.Box introduces an optional human-readable build declaration named `Yinfile.edn`.

```
{:name "hello-world"
 :version "1.0.0"

 :runtime "python:core-0.2"

 :source
 {:path "src/main.py"
  :frontend :yang.python}

 :entrypoint :main

 :dependencies
 {"math" "1.0.0"}

 :effects
 #{:stream/append}

 :resources/requested
 {:memory-mib 64
  :fuel 1000000}}
```

The Yinfile is declarative. Unlike a Dockerfile, it does not contain unrestricted shell instructions.

Resource declarations are requests, not allocations.

## **27. Build pipeline**

Read Yinfile

Validate build declaration

Resolve runtime

Pin semantic profile and dependencies

Compile source

Yang → Universal AST

Validate program

Check supported semantics and effects

Construct graph

Resolve and hash content blocks

Generate lockfile

Pin every dependency

Publish image

Store manifest and signed registration

The build process should be reproducible for identical canonical inputs, compiler versions and dependency graphs.

## **28. Lockfile**

```
{:lock/version 1

 :runtime
 {:name "python:core-0.2"
  :hash "blake3:RUNTIME"}

 :compiler
 {:name :yang.python
  :version "PINNED_VERSION"}

 :modules
 {"math"
  {:version "1.0.0"
   :hash "blake3:MATH"}}

 :program
 {:uast "blake3:PROGRAM"}

 :semantic-abi "yin-semantic-v1"}
```

The lockfile prevents dependency drift and supports reproducible execution.

## **29. Build security**

Builds must not automatically execute untrusted dependency initialization code on the host.

Compiler invocations and semantic transformations should run under bounded resources.

Images must be validated before publication and again before execution. A signed image is not necessarily a safe image.

# **Part V. Execution and lifecycle**

## **30. Starting an application**

```
yin.box pull python:core-0.2
yin.box build .
yin.box run hello-world
```

Internally, this produces a series of authorized operations.

Execution intent

Reference immutable application image

Runtime resolution

Find compatible interpreter

DaoLease reservation

Allocate physical resources

Shibi authorization

Establish effective capabilities

Continuation creation

Initialize Yin.VM state

Execution realization

Run within enforced limits

DaoStream output

Publish authorized results

## **31. Execution request**

```
{:execution/id "exec-001"

 :execution/image
 "blake3:APPLICATION"

 :execution/runtime
 "blake3:RUNTIME"

 :execution/consumer "consumer-key"

 :execution/lease "lease-001"

 :execution/authority
 ["cap-stdout" "cap-space-read"]

 :execution/streams
 {:stdout "stream-001"
  :stderr "stream-002"}

 :execution/epoch 1}
```

The execution request references authority and resources rather than embedding them inside the image.

## **32. Execution lifecycle**

Failed, revoked and terminated states are additional terminal outcomes. Suspension requires a runtime-supported safe point.

## **33. Execution facts**

```
[9000 :execution/image 5000 1 0]
[9000 :execution/runtime 5100 1 0]
[9000 :execution/lease 1000 2 0]
[9000 :execution/provider 2000 2 0]
[9000 :execution/epoch 1 2 0]
[9000 :execution/state :running 3 0]
[9000 :execution/continuation "blake3:CONT" 4 0]
```

Lifecycle state is derived from authorized ordered events.

The live interpreter may maintain ephemeral execution state locally. It is unnecessary to persist every VM instruction as a datom.

# **Part VI. Authority, resources and isolation**

## **34. Images cannot grant authority**

An image may declare that it requires a network operation.

```
{:image/effects
 #{:network/request}}
```

This declaration does not authorize the operation.

Effective authority is constrained by the consumer, provider, lease and Shibi grants.

\\[ A\_{\mathrm{effective}} =A\_{\mathrm{requested}} \cap A\_{\mathrm{granted}} \cap A\_{\mathrm{provider}} \cap A\_{\mathrm{lease}} \\]

Runtime images cannot override provider security policies.

## **35. Effect broker**

Every external effect must pass through an explicit mediation boundary.

Yin.VM computation

Effect broker

Validate · Authorize · Meter · Execute

DaoSpace

Scoped data

DaoStream

Communication

PostGraphics

Visual effects

Inference

AI services

Clock

Time

Randomness

Entropy

Host operations must have bounded arguments, bounded outputs, cancellation behavior and explicit resource accounting.

## **36. DaoLease resource contracts**

```
{:lease/resource :yin.box

 :lease/limits
 {:memory-bytes 67108864
  :cpu-millicores 250
  :fuel 10000000
  :wall-time-ms 300000
  :storage-bytes 10485760
  :output-bytes 1048576
  :max-continuations 4}

 :lease/settlement
 {:mode :free}}
```

Runtime requirements may influence provider selection, but the actual lease defines the maximum authorized resource allocation.

## **37. Isolation levels**

| Level | Implementation              | Intended use                         |
| ----- | --------------------------- | ------------------------------------ |
| L0    | In-process Yin.VM           | Trusted local code                   |
| L1    | Dedicated worker            | Controlled development               |
| L2    | OS-confined worker          | Untrusted workloads after validation |
| L3    | Hardware-backed confinement | Higher-risk workloads                |

Version 0.2 should prioritize Docker-independent Linux worker confinement using namespaces, cgroups, restricted system calls and unprivileged execution.

Yin.VM semantic isolation alone must not be assumed sufficient for hostile multi-tenant workloads.

## **38. Security invariants**

| Invariant             | Requirement                                            |
| --------------------- | ------------------------------------------------------ |
| Image integrity       | All executable content verified                        |
| Authority confinement | No implicit host access                                |
| Resource confinement  | Independent physical limits                            |
| Tenant isolation      | Separate private execution state                       |
| Runtime integrity     | Approved interpreter implementation                    |
| Dependency integrity  | Pinned content hashes                                  |
| Revocation            | Effects cease when authority expires                   |
| Confidentiality       | Private content distributed only to authorized parties |

A malicious provider may still inspect plaintext execution state. Protecting workloads from the provider itself requires additional trust mechanisms or suitable confidential computing.

# **Part VII. Continuation images**

## **39. Continuation descriptors**

A continuation image describes suspended computation and the references needed to reconstruct it.

```
{:image/type :continuation

 :continuation/version 1

 :application "blake3:APPLICATION"
 :runtime "blake3:RUNTIME"

 :continuation/state
 {:control "blake3:CONTROL"
  :environment "blake3:ENVIRONMENT"
  :store-root "blake3:STORE"
  :kontinuation "blake3:KONT"}

 :continuation/references
 ["blake3:DATA_REFERENCE"]

 :continuation/streams
 {:input-cursor 182
  :output-cursor 491}

 :continuation/pending-effects []

 :continuation/epoch 7}
```

This is a proposed envelope. The final format should adopt Datom.world's Universal Continuation Format where supported.

## **40. Selective state transfer**

The continuation descriptor should reference existing data rather than duplicate it.

Transfer control state and missing dependencies. Existing authorized data and runtime content remain where they are.

## **41. Migration protocol**

Migration requires:

1. Destination runtime compatibility verification.
2. Destination DaoLease reservation.
3. Suspension at a supported safe point.
4. Continuation serialization.
5. Encrypted transfer of missing state.
6. Destination integrity verification.
7. Fencing of the previous execution epoch.
8. Reauthorization and resumption.

The old execution must not retain authority to perform conflicting external effects after migration.

Exactly-once external effects cannot be assumed. Idempotency and transactional effect handling are required.

## **42. Continuation compatibility**

| Migration scenario            | Requirement                                |
| ----------------------------- | ------------------------------------------ |
| Same VM implementation        | Compatible serialized state                |
| Different VM versions         | Verified state compatibility or conversion |
| JVM to another implementation | Shared portable continuation format        |
| Different CPU architecture    | Architecture-independent semantics         |
| Native host handles           | Explicit reconstruction or rejection       |

Portable migration must be advertised only by runtimes that pass continuation conformance tests.

# **Part VIII. Distributed runtimes**

## **43. Node runtime advertisements**

A Datom node advertises the semantic profiles it can realize.

```
[2000 :node/name "mercury" 1 0]
[2000 :node/service :yin.box 1 0]
[2000 :runtime/engine :yin.vm 1 0]
[2000 :runtime/abi "yin-semantic-v1" 1 0]
[2000 :runtime/profile "blake3:PYTHON_CORE" 1 0]
[2000 :runtime/profile "blake3:CLOJURE_CORE" 1 0]
[2000 :runtime/isolation :os-worker 1 0]
[2000 :runtime/migration false 1 0]
[2000 :compute/memory-available 8589934592 1 0]
```

Advertisements must be signed and expire after a bounded interval.

A provider may support a runtime profile without having every application image cached.

## **44. Placement interpreters**

Placement interpreters observe execution requests and provider advertisements.

They evaluate runtime compatibility, data locality, cached dependencies, resource availability, trust and cost.

Execution intent stream

Image hash · Runtime requirements · Resources

Placement interpreter A

Placement interpreter B

Mercury

Provider

Wabbit

Provider

Luna

Provider

Placement proposals are decentralized. Actual resource admission remains atomic and provider-authoritative.

## **45. Node configuration**

```
[modules]
yin_box = true
image_cache = true

[yin_box]
engine = "yin.vm"
max_workers = 16
memory_mb = 8192
cpu_cores = 4

[runtimes]
allowed = [
  "yin:core",
  "python:core",
  "clojure:core",
  "php:core"
]

[images]
cache_mb = 2048
require_signature = true
allow_private_images = true
public_replication = true

[isolation]
mode = "os-worker"
allow_native_extensions = false
allow_host_network = false

[continuations]
migration_enabled = false
encrypt_private_state = true
```

Migration remains disabled until the node passes compatibility and security requirements.

# **Part IX. Developer experience**

## **46. Command-line interface**

```
# Runtime management
yin.box runtime list
yin.box runtime inspect python:core
yin.box runtime verify python:core

# Image management
yin.box pull python:core
yin.box images
yin.box image inspect python:core
yin.box image verify python:core
yin.box image prune

# Application development
yin.box init --runtime python:core
yin.box build .
yin.box run my-app
yin.box push my-app:1.0

# Execution management
yin.box ps
yin.box logs exec-001
yin.box inspect exec-001
yin.box stop exec-001

# Distributed execution
yin.box run my-app --provider mercury

# Continuation operations
yin.box suspend exec-001
yin.box checkpoint exec-001
yin.box restore blake3:CHECKPOINT
yin.box migrate exec-001 --provider luna
```

The CLI should expose unsupported runtime features clearly.

## **47. Example application**

Project structure:

```
hello-world/
├── Yinfile.edn
├── yin.lock.edn
└── src/
    └── main.py
```

Python program:

```
def square(x): return x * xprint(square(12))
```

Build declaration:

```
{:name "hello-world"
 :runtime "python:core"
 :source {:path "src/main.py"}
 :effects #{:stream/append}}
```

Execution:

```
$ yin.box build .
Resolving python:core
Compiling with Yang
Validating semantic graph
Storing application image
Build complete

$ yin.box run hello-world
Runtime: yin.vm
Output:
144
```

This is an illustrative CLI session, not output from an implemented Yin.Box command.

## **48. DaoSandbox integration**

The existing IDE should expose runtime profiles as selectable execution environments.

**DaoSandbox**

Yin.Box workspace

Runtime imagePython CoreExecution providerLocal nodeRequested memory

64 MiB128 MiB256 MiB

Generated execution command

yin.box run workspace \\\
&#x20; \--runtime python:core \\\
&#x20; \--provider local \\\
&#x20; \--memory 64MiB

&#x20;Copy commandInteractive interface concept. It generates a proposed command without executing a workload.

The existing CPython compatibility backend should remain available as a separately identified runtime.

It must not be presented as native Yin.VM execution.

# **Part X. Storage and performance**

## **49. Image storage efficiency**

Yin.Box's main storage advantage comes from shared immutable semantic dependencies.

### **Image storage simulator**

Application images100

Shared runtime content

5 MiB

Unique content per application

200 KiB

Independent copies without deduplication

# **519.5 MiB**

Shared content-addressed graph

# **24.5 MiB**

Illustrative storage reduction

# **95.3%**

This compares duplicated content with shared content, not measured Yin.Box versus Docker storage. Docker also supports layer deduplication.

## **50. Proposed image size targets**

| Artifact                      | Engineering target |
| ----------------------------- | ------------------ |
| Minimal image manifest        | 1–10 KiB           |
| Small semantic program        | 5–100 KiB          |
| Core language modules         | 100 KiB–2 MiB      |
| Expanded semantic library     | 2–20 MiB           |
| Small continuation descriptor | 1–100 KiB          |

These are aspirational targets, not measured sizes. They exclude the installed Yin.VM implementation and may exclude referenced external data.

## **51. Runtime performance targets**

| Metric                         | Target                 |
| ------------------------------ | ---------------------- |
| Cached image resolution        | Under 50 ms            |
| Warm execution initialization  | Under 100 ms           |
| Cold worker initialization     | Under 1 second         |
| Incremental context memory     | Under 32 MiB           |
| Idle suspended CPU consumption | Near zero              |
| Cached dependency transfer     | Zero duplicate content |
| Image verification             | Mandatory              |

The existing JVM runtime must be benchmarked before adopting these targets as guarantees.

# **Part XI. Implementation**

## **52. Repository structure**

```
yin.box/
├── deps.edn
├── README.md
├── DESIGN.md
├── src/yin/box/
│   ├── core.clj
│   ├── schema.clj
│   │
│   ├── image/
│   │   ├── manifest.clj
│   │   ├── graph.clj
│   │   ├── resolver.clj
│   │   ├── registry.clj
│   │   ├── cache.clj
│   │   ├── verifier.clj
│   │   └── builder.clj
│   │
│   ├── runtime/
│   │   ├── protocol.clj
│   │   ├── resolver.clj
│   │   ├── yin.clj
│   │   ├── prelude.clj
│   │   ├── modules.clj
│   │   ├── primitives.clj
│   │   └── compatibility.clj
│   │
│   ├── execution/
│   │   ├── lifecycle.clj
│   │   ├── worker.clj
│   │   ├── scheduler.clj
│   │   ├── isolation.clj
│   │   ├── fuel.clj
│   │   └── memory.clj
│   │
│   ├── continuation/
│   │   ├── descriptor.clj
│   │   ├── checkpoint.clj
│   │   ├── restore.clj
│   │   └── migration.clj
│   │
│   ├── effects/
│   │   ├── broker.clj
│   │   ├── streams.clj
│   │   ├── space.clj
│   │   └── graphics.clj
│   │
│   ├── authority.clj
│   ├── lease.clj
│   ├── placement.clj
│   └── cli.clj
│
├── runtimes/
│   ├── yin-core/
│   ├── python-core/
│   ├── clojure-core/
│   └── php-core/
├── adapters/
│   ├── dao-sandbox/
│   └── datom-node/
├── test/
├── benchmarks/
└── examples/
```

## **53. Image store interface**

```
(defprotocol ImageStore

  (put-content!
    [store canonical-bytes])

  (get-content
    [store content-hash])

  (has-content?
    [store content-hash])

  (put-manifest!
    [store manifest])

  (resolve-alias
    [store publisher alias])

  (resolve-graph!
    [store manifest-hash])

  (verify-image
    [store manifest-hash])

  (pin-image!
    [store manifest-hash lease])

  (collect-unreferenced!
    [store policy]))
```

The implementation should adapt DaoJing rather than introduce a competing content store.

## **54. Reusing the existing DaoSandbox codebase**

| Existing file   | Proposed reuse                         |
| --------------- | -------------------------------------- |
| `engine.clj`    | Yin.VM runtime adapter                 |
| `pyfront.clj`   | Python image compilation               |
| `code.clj`      | Program representation                 |
| `jing.clj`      | Image content storage                  |
| `facts.clj`     | Image and execution facts              |
| `worker.clj`    | Runtime worker protocol                |
| `isolation.clj` | Confinement adapter                    |
| `runtime.clj`   | Execution lifecycle foundation         |
| `lease.clj`     | Resource contract integration          |
| `shibi.clj`     | Authority integration                  |
| `events.clj`    | Execution streams                      |
| `snapshot.clj`  | Continuation research foundation       |
| `python.clj`    | Separate CPython compatibility backend |

The actual Yin.VM dependency should remain upstream.

Do not fork or duplicate the semantic engine unless required changes cannot reasonably be contributed upstream.

## **55. Implementation phases**

Phase 1

**Runtime extraction**

Extract the existing Yin.VM execution integration into a reusable runtime provider.

Phase 2

**Image infrastructure**

Implement canonical manifests, content hashing, dependency graphs, caching and verification.

Phase 3

**Core runtime profiles**

Package supported Python, Clojure and PHP semantics and establish conformance tests.

Phase 4

**Application builds**

Implement Yinfile, lockfiles, Yang compilation and application image construction.

Phase 5

**Confinement**

Implement independent resource enforcement and Docker-independent restricted workers.

Phase 6

**Distributed image discovery**

Integrate image registration, content retrieval and runtime advertisements with Datom nodes.

Phase 7

**Continuation portability**

Validate CESK serialization, safe points, selective state transfer and fencing.

Phase 8

**Production qualification**

Security testing, runtime compatibility validation, benchmarks and protocol stabilization.

## **56. Acceptance criteria for v0.2**

### **Implementation checklist**

0/12

Actual Yin.VM execution through a reusable adapter

Immutable content-addressed runtime manifests

Application images containing validated semantic programs

Deterministic dependency resolution and lockfiles

Shared immutable module caching

Python core runtime conformance tests

Clojure and PHP compatibility investigation

Shibi-mediated external effects

DaoLease resource enforcement

Docker-independent execution for supported workloads

Explicit separation of CPython compatibility execution

Integration with the existing DaoSandbox IDE

Development planning checklist, not a verified report of implementation progress.

Full continuation migration is not required for the initial v0.2 image and runtime release.

# **Part XII. Final architectural specification**

## **57. Docker versus Yin.Box**

| Property              | Docker                                  | Yin.Box v0.2                                   |
| --------------------- | --------------------------------------- | ---------------------------------------------- |
| Fundamental unit      | Container/process                       | Continuation                                   |
| Image representation  | Filesystem layers                       | Semantic dependency graph                      |
| Execution             | Native processes                        | Yin.VM                                         |
| Language environment  | Bundled interpreter                     | Semantic runtime profile                       |
| Data environment      | Filesystem and volumes                  | DaoSpace                                       |
| Communication         | OS networking and IPC                   | DaoStream                                      |
| Graphics              | Native display stack                    | PostGraphics                                   |
| Authority             | OS permissions                          | Shibi                                          |
| Resource allocation   | cgroups                                 | DaoLease with host enforcement                 |
| Registry              | OCI registry                            | Authorized discovery streams                   |
| Mobility              | Environment recreation or checkpointing | Portable continuation descriptors              |
| Native binary support | Broad                                   | Restricted                                     |
| OS dependency         | Container host kernel                   | Runtime implementation and confinement adapter |

## **58. Final computational model**

Image

What computation is declared

Runtime

How its semantics are interpreted

Continuation

Where computation currently stands

Shibi

What computation is authorized to do

DaoLease

What resources computation may consume

Datom Node

Where computation is physically realized

## **59. Reference architecture**

The following sources and existing components form the foundation of this proposal.

| Reference                                                                                         | Relevance                                 |
| ------------------------------------------------------------------------------------------------- | ----------------------------------------- |
| [Datom.world](https://datom.world?utm_source=chatgpt.com)                                         | Architectural foundation                  |
| [The Tao Architecture](https://datom.world/blog/the-tao-architecture.blog?utm_source=chatgpt.com) | Foundational principles                   |
| [Yin.VM](https://datom.world/yin.chp?utm_source=chatgpt.com)                                      | Semantic computation                      |
| [datomworld-sandbox](https://github.com/cannotkenpute/datomworld-sandbox?utm_source=chatgpt.com)  | Existing execution integration            |
| [datom-maps-node](https://github.com/cannotkenpute/datom-maps-node?utm_source=chatgpt.com)        | Proposed distributed infrastructure reuse |
| DaoLease design specification                                                                     | Resource contracts                        |
| Yin.Box v0.1                                                                                      | Original sandbox architecture             |

## **60. Conclusion**

Yin.Box v0.2 establishes an image and runtime ecosystem without abandoning the continuation-centric principles of Datom.world.

Images describe computation. Runtimes interpret it. Continuations preserve its progress. Shibi governs its authority. DaoLease governs its resources.

The long-term vision is a distributed computational environment in which applications can be published as small semantic graphs, interpreted by compatible nodes and moved toward the data they require.

**Instead of shipping an operating system to run a program, Yin.Box ships the semantic information necessary to realize a computation.**

**Specification status and limitations:** Yin.Box v0.2 is a proposed engineering specification, not an official or implemented Datom.world standard. The image schemas, semantic ABI, Yinfile format, CLI, runtime profiles, storage targets and implementation phases are design decisions introduced here. Existing Yin.VM integration was previously verified through the DaoSandbox source code, but full language compatibility, portable continuation serialization, module loading, runtime security and performance remain unverified. No repository changes have been made.