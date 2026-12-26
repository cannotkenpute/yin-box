# **Yin.Box Python3**

## **Python semantic image, runtime and container specification**

**Version:** 0.2.1\
**Parent specification:** Yin.Box v0.2\
**Runtime identifier:** `python3:core`\
**Execution engine:** Yin.VM\
**Compiler:** Yang.Python\
**Implementation language:** Clojure, initially\
**Status:** Proposed reference implementation

## **1. Executive summary**

Yin.Box Python3 provides a lightweight, isolated Python execution environment powered directly by Yin.VM rather than CPython.

It is intended to become the first fully implemented language-specific runtime for Yin.Box and the default semantic execution environment for DaoSandbox.

The implementation consists of three distinct components:

| Component           | Responsibility                                                      |
| ------------------- | ------------------------------------------------------------------- |
| `python3` image     | Immutable Python semantics, libraries and dependency declarations   |
| `python3` runtime   | Compilation, interpretation, module resolution and effect mediation |
| `python3` container | Isolated, resource-leased realization of a Python computation       |

Unlike conventional Python Docker containers, Yin.Box Python3 does not require a Linux distribution, CPython interpreter, native package manager or complete operating-system filesystem.

Python programs are compiled into Universal AST representations and executed through Yin.VM.

Full Python 3 compatibility is a long-term objective, not a prerequisite for the initial release.

## **2. Architectural overview**

### **Python 3 source code**

main.py · modules · dependencies

Yang.Python

Parsing · Semantic compilation · Universal AST

Python3 image

Prelude · Builtins · Standard library · Semantic requirements

### **Python3 runtime**

Module loader · Python semantics · Effect interfaces

**Python3 container**

### **Yin.VM**

Control · Environment · Store · Kontinuation

Shibi

Authority

DaoLease

Resources

DaoSpace

DaoStream

PostGraphics

## **3. Existing implementation foundation**

The existing `datomworld-sandbox` repository already integrates Yin.VM and Yang.Python.

```
[yang.python :as py]
[yin.vm :as vm]
[yin.vm.semantic :as sem]
```

The Python3 runtime should extract and extend these existing components.

| Existing component | Responsibility                            |
| ------------------ | ----------------------------------------- |
| `engine.clj`       | Semantic VM initialization and evaluation |
| `pyfront.clj`      | Python script compilation                 |
| `code.clj`         | Program AST construction                  |
| `runtime.clj`      | Execution lifecycle                       |
| `worker.clj`       | Worker communication                      |
| `isolation.clj`    | Worker isolation                          |
| `events.clj`       | Execution streams                         |
| `snapshot.clj`     | Snapshot and replay foundation            |
| `python.clj`       | Existing CPython compatibility backend    |

Reference: [datomworld-sandbox source code](https://github.com/cannotkenpute/datomworld-sandbox?utm_source=chatgpt.com).

The currently inspected Yang Python subset has substantial limitations. In particular, general Python statements, mutable collections, imports and control flow require additional frontend or semantic implementation.

Yin.Box Python3 must address these limitations rather than conceal them behind automatic CPython fallback.

# **Part I. Python3 image**

## **4. Image definition**

The Python3 image is an immutable declaration of the semantics and dependencies required to execute a supported Python program.

It contains no running interpreter, active process, allocated memory or granted capabilities.

### **python3:core**

**Image manifest**

Identity, version and compatibility requirements

**Python semantic prelude**

Language-specific behavior

**Builtin definitions**

print, len, range, int, str and related functions

**Object model**

Types, values, identity and attribute semantics

**Standard library modules**

Pure semantic implementations

**Effect interface declarations**

Input, output, data and graphics

**Conformance metadata**

Supported features and test-suite references

All executable semantic content is referenced by immutable content hashes.

## **5. Python3 image profiles**

| Image               | Intended use                            |
| ------------------- | --------------------------------------- |
| `python3:core`      | Minimal supported Python execution      |
| `python3:standard`  | General-purpose Python applications     |
| `python3:graphics`  | Games and graphical applications        |
| `python3:compute`   | Numerical and data-processing workloads |
| `python3:agent`     | Capability-controlled AI agents         |
| `python3:education` | Interactive programming education       |

All profiles share the same underlying Yin.VM execution engine.

The initial implementation should ship only `python3:core`. Other profiles extend it as their required semantics become available.

## **6. Image manifest**

Proposed file: `image.edn`.

```
{:yin.box/image-version 1

 :image/type :runtime
 :image/name "python3"
 :image/tag "core"
 :image/version "0.2.1"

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
 {:frontend :yang.python
  :content "blake3:COMPILER_HASH"}

 :semantics
 {:prelude "blake3:PRELUDE_HASH"
  :object-model "blake3:OBJECT_MODEL_HASH"
  :exceptions "blake3:EXCEPTIONS_HASH"
  :builtins "blake3:BUILTINS_HASH"}

 :modules
 {"math" "blake3:MATH_HASH"
  "json" "blake3:JSON_HASH"
  "random" "blake3:RANDOM_HASH"}

 :effects
 {:required #{:stream/append}
  :optional #{:stream/read
              :space/read
              :space/write
              :clock/read
              :random/read}}

 :conformance
 {:suite "blake3:TEST_SUITE_HASH"
  :profile :python3-core}

 :native-extensions false}
```

Python 3.12 is selected as a proposed semantic reference baseline. The image must not claim full Python 3.12 compatibility until conformance is demonstrated.

The manifest above describes the intended image, including modules that still require implementation.

## **7. Image source repository**

```
runtimes/python3/
├── image.edn
├── compatibility.edn
├── yin.lock.edn
│
├── semantics/
│   ├── prelude.edn
│   ├── objects.edn
│   ├── numbers.edn
│   ├── collections.edn
│   ├── functions.edn
│   ├── exceptions.edn
│   └── iteration.edn
│
├── builtins/
│   ├── print.py
│   ├── len.py
│   ├── range.py
│   ├── enumerate.py
│   ├── conversions.py
│   └── collections.py
│
├── stdlib/
│   ├── math/
│   ├── json/
│   ├── random/
│   ├── statistics/
│   └── itertools/
│
├── effects/
│   ├── streams.edn
│   ├── filesystem.edn
│   ├── clock.edn
│   └── graphics.edn
│
└── tests/
    ├── semantics/
    ├── builtins/
    ├── stdlib/
    └── compatibility/
```

These source files are compiled or transformed into validated semantic artifacts during image construction.

The distributed image consists of the resulting content-addressed graph, not necessarily this directory structure.

## **8. Image dependency graph**

python3:core manifest

Immutable root hash

Python prelude

Content hash

Object model

Content hash

Builtin functions

Content hash

Exception model

Content hash

math

json

random

DaoJing

Shared content-addressed storage

## **9. Image construction**

```
yin.box image build runtimes/python3
yin.box image verify python3:core
yin.box image publish python3:core
```

The build system performs semantic compilation, dependency resolution, canonical serialization, content hashing and conformance validation.

No unrestricted shell build instructions are permitted.

A provider receiving the image must verify its manifest, dependency graph and compatibility requirements before allowing execution.

# **Part II. Python3 runtime**

## **10. Runtime definition**

The Python3 runtime is responsible for realizing the semantics declared by a Python3 image through Yin.VM.

It does not execute CPython bytecode.

Its responsibilities include:

- Compiling Python source through Yang.Python.
- Loading the Python semantic prelude.
- Resolving imported semantic modules.
- Implementing Python object behavior.
- Managing function calls and exceptions.
- Mediating external effects.
- Accounting for computational resources.
- Creating and resuming supported continuations.

## **11. Compilation pipeline**

Python source

Human-readable Python 3 program

Tokenizer and parser

Python syntax and indentation

Python AST

Language-specific representation

Semantic lowering

Translate Python constructs into Universal AST

Universal AST datoms

Canonical executable representation

Yin.VM

Semantic evaluation

The Python-specific AST is an intermediate representation. The Universal AST remains the executable semantic representation.

Source code can be retained for debugging, editing and diagnostics.

## **12. Python compatibility roadmap**

| Language feature        | Existing foundation               | Target release    |
| ----------------------- | --------------------------------- | ----------------- |
| Arithmetic expressions  | Existing subset                   | Core              |
| Comparisons             | Existing subset; verify coverage  | Core              |
| Lambda expressions      | Existing subset                   | Core              |
| Simple functions        | Existing subset                   | Core              |
| Simple assignments      | Limited frontend support          | Core              |
| Boolean expressions     | Existing subset; verify semantics | Core              |
| Conditional statements  | Requires expansion                | Core              |
| `for` loops             | Requires implementation           | Core              |
| `while` loops           | Requires implementation           | Core              |
| Lists and tuples        | Requires expansion                | Core              |
| Dictionaries and sets   | Requires implementation           | Core              |
| String methods          | Requires expansion                | Core              |
| Imports                 | Requires module resolver          | Core              |
| Exceptions              | Requires semantic implementation  | Standard          |
| Classes and inheritance | Requires object model expansion   | Standard          |
| Comprehensions          | Requires lowering                 | Standard          |
| Generators              | Requires continuation integration | Standard          |
| Decorators              | Requires semantic lowering        | Standard          |
| Async/await             | Requires asynchronous effects     | Advanced          |
| Metaclasses             | Requires advanced object model    | Advanced          |
| Native C extensions     | Not directly compatible           | External services |

The runtime must publish its actual compatibility matrix with every release.

Unsupported syntax must produce a structured error rather than silently invoke another interpreter.

## **13. Python object model**

Python objects should be represented using portable values and references within the Yin.VM store.

| Python type | Proposed semantic representation       |
| ----------- | -------------------------------------- |
| `None`      | Distinguished null value               |
| `bool`      | Boolean value                          |
| `int`       | Arbitrary-precision integer            |
| `float`     | Defined floating-point representation  |
| `str`       | Unicode string                         |
| `bytes`     | Immutable byte sequence                |
| `tuple`     | Immutable ordered collection           |
| `list`      | Reference to mutable sequence state    |
| `dict`      | Reference to ordered mapping state     |
| `set`       | Reference to unique-value collection   |
| Function    | Closure and semantic program reference |
| Class       | Type descriptor and method table       |
| Instance    | Object identity and attribute store    |
| Generator   | Resumable continuation                 |

A Python object may have stable logical identity independently of its physical memory address.

Example internal representation:

```
{:object/id 1201
 :object/type :python/list
 :object/value [10 20 30]}
```

This is a proposed representation. The final implementation must conform to the actual Yin.VM store model.

## **14. Mutable Python objects**

Python supports mutable objects, while Datom.world emphasizes immutable facts and inspectable state.

These principles can coexist.

For example:

```
numbers = [1, 2, 3]numbers.append(4)
```

Conceptually, the runtime updates the logical list object by producing a new internal value.

Store version 1

**[1, 2, 3]**

Store version 2

**[1, 2, 3, 4]**

The logical object identity remains unchanged. Its associated state changes.

The runtime must preserve Python aliasing semantics.

```
a = [1, 2]b = ab.append(3)print(a)
```

Expected output:

```
[1, 2, 3]
```

Immutable implementation structures must not accidentally change the observable behavior of mutable Python objects.

Not every mutation needs to become a durable network datom. Durable checkpoints and relevant application state can be persisted selectively.

## **15. Control flow and continuations**

Python control flow should be lowered into supported Yin semantic operations.

| Python construct | Runtime interpretation                    |
| ---------------- | ----------------------------------------- |
| `if`             | Conditional evaluation                    |
| `while`          | Bounded recursive or iterative evaluation |
| `for`            | Iterator-driven continuation              |
| `break`          | Transfer to loop exit                     |
| `continue`       | Transfer to next iteration                |
| `return`         | Function continuation completion          |
| `raise`          | Exception propagation                     |
| `yield`          | Suspend generator continuation            |
| `await`          | Suspend pending authorized effect         |

The exact lowering strategy depends on upstream Yin.VM capabilities.

Loop implementations must avoid uncontrolled host recursion and must participate in resource metering.

## **16. Builtin functions**

The Python3 image should provide a semantic builtin environment.

| Category         | Functions                                   |
| ---------------- | ------------------------------------------- |
| Output and input | `print`, `input`                            |
| Numeric          | `abs`, `round`, `min`, `max`, `sum`, `pow`  |
| Conversion       | `int`, `float`, `str`, `bool`, `bytes`      |
| Collections      | `list`, `tuple`, `dict`, `set`, `len`       |
| Iteration        | `range`, `enumerate`, `zip`, `iter`, `next` |
| Functional       | `map`, `filter`, `all`, `any`               |
| Ordering         | `sorted`, `reversed`                        |
| Inspection       | `type`, `isinstance`, `repr`                |

Dangerous or host-dependent functions require restricted implementations.

| Builtin        | Policy                               |
| -------------- | ------------------------------------ |
| `open()`       | Scoped virtual filesystem            |
| `__import__()` | Validated semantic module resolution |
| `eval()`       | Disabled initially                   |
| `exec()`       | Disabled initially                   |
| `compile()`    | Disabled or capability-controlled    |
| `globals()`    | Restricted to guest environment      |
| `getattr()`    | Guest objects only                   |
| `setattr()`    | Guest objects only                   |

Python introspection must never expose JVM classes, reflection facilities, native host handles or implementation internals.

## **17. Module system**

Python imports should resolve through content-addressed semantic modules.

```
import mathfrom random import randint
```

The runtime resolves these names using the pinned module table.

```
{:modules
 {"math" "blake3:MATH_MODULE"
  "random" "blake3:RANDOM_MODULE"}}
```

Python import

import math

Module resolver

Resolve pinned dependency

DaoJing

Retrieve verified semantic module

Module initialization

Execute within the current lease and authority

Guest namespace

Expose permitted exports

Immutable module definitions may be shared across containers. Mutable module state must remain isolated per execution environment.

## **18. Standard library implementation**

| Module        | Proposed implementation                        |
| ------------- | ---------------------------------------------- |
| `math`        | Pure semantics and approved numeric primitives |
| `json`        | Bounded semantic parser and serializer         |
| `random`      | Guest PRNG or mediated entropy                 |
| `statistics`  | Pure Python semantic module                    |
| `itertools`   | Iterator and continuation operations           |
| `collections` | Guest collection implementations               |
| `functools`   | Closure-based utilities                        |
| `decimal`     | Approved arbitrary-precision operations        |
| `datetime`    | Pure calendar logic and mediated clock         |
| `time`        | Clock and timer effects                        |
| `pathlib`     | Virtual path operations                        |
| `os`          | Restricted virtual environment                 |
| `sys`         | Guest runtime metadata                         |
| `tkinter`     | PostGraphics compatibility layer               |
| `socket`      | Disabled initially                             |
| `subprocess`  | Unsupported                                    |
| `ctypes`      | Unsupported                                    |

Pure Python libraries may be portable if all their required language features are supported.

Native packages require separate semantic implementations or approved external services.

## **19. Package management**

Yin.Box should introduce a semantic package installer rather than directly execute arbitrary `pip` installation procedures.

```
yin.box package add math-utils
yin.box package add game-utils
yin.box package lock
```

Existing `requirements.txt` files can be interpreted as dependency requests.

```
math-utils==1.0.0
game-utils==0.2.0
```

The resolver must determine whether each dependency is:

- Available as a validated semantic module.
- Compilable from supported pure Python source.
- Available through an authorized service.
- Incompatible with Yin.VM.

Packages requiring native build scripts must not be installed automatically on provider hosts.

## **20. Runtime adapter**

Proposed Clojure interface:

```
(defprotocol Python3Runtime

  (load-image!
    [runtime image-hash])

  (compile-source!
    [runtime source options])

  (create-context!
    [runtime image execution-context])

  (load-module!
    [runtime context module-name])

  (evaluate!
    [runtime context program budget])

  (deliver-input!
    [runtime context input-event])

  (inspect-context
    [runtime context])

  (suspend!
    [runtime context])

  (export-continuation!
    [runtime context])

  (restore-continuation!
    [runtime descriptor])

  (destroy!
    [runtime context]))
```

The first adapter must wrap the actual existing `yin.vm` and `yin.vm.semantic` implementations.

It must not introduce a separate Python interpreter as its primary execution engine.

# **Part III. Python3 container**

## **21. Container definition**

A Python3 container is a temporary, isolated realization of a Python computation.

It is not an operating-system container.

It combines:

\\[ P=(I,R,C,S,A,L,E) \\]

| Symbol  | Component                            |
| ------- | ------------------------------------ |
| \\(I\\) | Immutable Python3 image              |
| \\(R\\) | Compatible Python3 runtime           |
| \\(C\\) | Yin.VM continuation                  |
| \\(S\\) | Private store, workspace and streams |
| \\(A\\) | Shibi authority                      |
| \\(L\\) | DaoLease resource allocation         |
| \\(E\\) | Execution epoch                      |

The container exists as a logical execution context. Its physical realization may change between compatible providers.

## **22. Container anatomy**

**Physical Datom node**

**OS-confined Python3 worker**

**Yin.Box Python3 container**

Python3 semantic environment

Builtins · Modules · Object model

Yin.VM CESK state

Control

Environment

Store

Kontinuation

Private DaoSpace

Private streams

Shibi effect enforcement and DaoLease resource limits

## **23. Container manifest**

```
{:yin.box/container-version 1

 :container/id "python3-001"

 :container/image
 "blake3:PYTHON3_CORE"

 :container/application
 "blake3:APPLICATION"

 :container/runtime
 {:engine :yin.vm
  :profile :python3-core}

 :container/workspace
 {:space "workspace-001"
  :root "blake3:WORKSPACE_ROOT"
  :writable true}

 :container/streams
 {:stdin "stream-input"
  :stdout "stream-output"
  :stderr "stream-error"}

 :container/lease "lease-001"

 :container/authority
 ["cap-workspace"
  "cap-input"
  "cap-output"]

 :container/epoch 1

 :container/state :declared}
```

## **24. Container lifecycle**

Termination, failure and lease revocation can end execution from active states.

A container must not execute until its image is verified, resources are reserved and required authority is granted.

## **25. Resource profiles**

Proposed default profiles:

| Resource                 | Nano      | Standard   | Compute     |
| ------------------------ | --------- | ---------- | ----------- |
| Guest memory             | 16 MiB    | 64 MiB     | 256 MiB     |
| CPU reservation          | 0.1 core  | 0.25 core  | 1 core      |
| Initial fuel             | 1 million | 10 million | 100 million |
| Workspace storage        | 2 MiB     | 10 MiB     | 100 MiB     |
| Output allowance         | 256 KiB   | 1 MiB      | 10 MiB      |
| Execution timeout        | 10 sec    | 300 sec    | 600 sec     |
| Concurrent continuations | 1         | 4          | 8           |
| Direct networking        | Disabled  | Disabled   | Disabled    |

These are proposed guest allocations. Physical worker overhead, including JVM memory, must be reserved separately.

## **26. DaoLease integration**

```
{:lease/id "lease-001"
 :lease/resource :yin.box/python3

 :lease/provider "mercury"
 :lease/consumer "consumer-001"

 :lease/limits
 {:guest-memory-bytes 67108864
  :cpu-millicores 250
  :fuel 10000000
  :storage-bytes 10485760
  :output-bytes 1048576
  :wall-time-ms 300000}

 :lease/settlement
 {:mode :free}}
```

The runtime must stop, suspend or reject further operations when contractual limits are reached.

Lease expiration cannot be bypassed by a Python program.

## **27. Instruction metering**

Python-level operations may have dramatically different computational costs.

```
x = 1 + 1
```

and:

```
x = 2 ** 100000000
```

must not receive equivalent resource treatment merely because each contains one arithmetic expression.

| Operation                | Metering strategy             |
| ------------------------ | ----------------------------- |
| Scalar arithmetic        | Base fuel                     |
| Large integer arithmetic | Operand-size-dependent charge |
| Collection allocation    | Element count and memory      |
| String concatenation     | Result-size-dependent charge  |
| Sorting                  | Input-size-dependent charge   |
| Recursion                | Call fuel and stack limits    |
| Module initialization    | Normal execution budget       |
| Host effects             | Separate bounded accounting   |

The implementation must also enforce physical CPU and memory limits independently of fuel.

## **28. Virtual filesystem**

Python applications should have access to a familiar logical filesystem backed by DaoSpace and content-addressed storage.

```
/
├── workspace/
│   ├── main.py
│   └── data.json
├── lib/
│   └── python3/
├── tmp/
└── dev/
    ├── stdin
    ├── stdout
    └── stderr
```

| Path            | Policy                          |
| --------------- | ------------------------------- |
| `/workspace`    | Private, optionally writable    |
| `/lib/python3`  | Immutable semantic libraries    |
| `/tmp`          | Temporary quota-limited storage |
| `/dev`          | Mediated virtual devices        |
| Host filesystem | Inaccessible                    |

For example:

```
with open("score.txt", "w") as file:    file.write("100")
```

The runtime interprets this operation as an authorized workspace write.

It must never directly resolve the guest path against unrestricted host directories.

## **29. Filesystem persistence**

Python open() / write()

Guest filesystem interface

Virtual path resolver

Resolve scoped workspace path

Shibi

Verify read or write authority

DaoLease

Check storage allowance

DaoSpace / DaoJing

Persist authorized content and references

Workspace changes should create new content references and authorized durable facts.

Temporary files may remain ephemeral until explicitly persisted.

# **Part IV. Interactive execution**

## **30. Standard output**

Python `print()` is implemented as a mediated DaoStream append operation.

```
print("Hello, Yin.Box!")
```

Proposed output event:

```
{:event/type :python/stdout
 :execution/id "python3-001"
 :event/sequence 1
 :event/text "Hello, Yin.Box!\n"}
```

The existing DaoSandbox engine already provides a useful foundation by storing stdout as a DaoStream within the VM store.

## **31. Standard input**

Python `input()` should suspend the current continuation until an authorized input event arrives.

```
name = input("Your name: ")print("Hello", name)
```

Running Python continuation

Evaluate input()

Input effect request

Emit prompt through DaoStream

Waiting continuation

Suspend computational progress

Authorized user input

Receive stream event

Resume Yin.VM

Bind returned string and continue

If native suspension is not yet supported, the initial implementation may use a bounded blocking worker. This must be identified as an interim compatibility mechanism.

## **32. REPL support**

```
Yin.Box Python3 Core
Engine: Yin.VM

>>> x = 10
>>> x * 2
20

>>> def square(n):
...     return n * n
...
>>> square(12)
144
```

The REPL requires persistent guest bindings across evaluation requests.

The existing Yang Python evaluation limitations must be addressed to provide conventional REPL behavior.

A REPL session should retain its private environment, store, lease and stream bindings without granting access to the host interpreter.

## **33. Exception reporting**

Errors should be represented as structured semantic events.

```
{:event/type :python/exception

 :exception/type "ZeroDivisionError"
 :exception/message "division by zero"

 :source
 {:file "main.py"
  :line 12
  :column 8}

 :trace
 [{:function "calculate"
   :line 12}]}
```

The runtime must distinguish:

- Python language exceptions.
- Compilation errors.
- Unsupported language features.
- Resource exhaustion.
- Authorization failures.
- Internal runtime faults.

Resource exhaustion and security termination must not be catchable in a manner that allows execution to continue beyond enforced limits.

# **Part V. Graphical Python runtime**

## **34. Python3 Graphics image**

The `python3:graphics` image extends the core Python environment with PostGraphics bindings.

```
{:image/type :runtime
 :image/name "python3:graphics"

 :image/extends
 ["blake3:PYTHON3_CORE"]

 :image/modules
 {"tkinter" "blake3:VIRTUAL_TKINTER"
  "graphics" "blake3:POSTGRAPHICS"}

 :image/effects
 #{:graphics/emit
   :graphics/input
   :clock/timer}}
```

The goal is to execute compatible graphical applications without X11, Wayland, a desktop environment or native Tk libraries.

## **35. Tkinter compatibility**

A supported Python program might look like:

```
import tkinter as tkroot = tk.Tk()root.title("Yin.Box")canvas = tk.Canvas(root, width=400, height=300)canvas.pack()canvas.create_rectangle(    50, 50, 150, 100,    fill="blue")root.mainloop()
```

The virtual Tkinter module translates supported widget and drawing operations into PostGraphics representations.

Python Tkinter API

Canvas · Widgets · Events

Yin.VM

Application state

PostGraphics stream

**Yin.Box**

Illustrative browser rendering of the guest's graphical output.

## **36. Event-driven applications**

Graphical programs should use continuations for event handlers and timers.

```
def tick():    update_game()    root.after(16, tick)
```

The timer is a mediated effect. The guest cannot create unrestricted host threads or timers.

This model could support lightweight games such as Pong, Snake, Tetris and basic educational simulations directly through Yin.VM, once the required Python semantics and graphical bindings exist.

# **Part VI. Security**

## **37. Isolation model**

The Python3 runtime must provide two independent layers of protection.

| Layer                | Responsibility                                |
| -------------------- | --------------------------------------------- |
| Semantic confinement | Prevent unauthorized operations within Yin.VM |
| Physical confinement | Limit the consequences of runtime defects     |

The initial implementation should use OS-confined worker processes without requiring Docker.

Linux workers should employ appropriate namespaces, cgroups, restricted system calls, unprivileged identities and restricted filesystem access.

A separate JVM process by itself is not a sufficient security boundary.

## **38. Host access policy**

| Host capability           | Default            |
| ------------------------- | ------------------ |
| Host filesystem           | Denied             |
| Native process creation   | Denied             |
| JVM reflection            | Denied             |
| Native library loading    | Denied             |
| Arbitrary network sockets | Denied             |
| Environment variables     | Guest-defined only |
| Physical devices          | Denied             |
| Host credentials          | Denied             |
| Workspace access          | Scoped capability  |
| Standard output           | Scoped capability  |
| Clock                     | Mediated           |
| Randomness                | Mediated           |

The Python object model must not expose host objects in ways that permit escaping the semantic environment.

## **39. Resource exhaustion protection**

The runtime must account for malicious or accidentally expensive programs, including infinite loops, recursive functions, oversized collections, expensive arithmetic, decompression bombs and excessive output.

Resource enforcement must operate independently of guest cooperation.

An exhausted worker must be terminable even if the Yin.VM interpreter is unable to reach a safe point.

## **40. Security qualification**

Public multi-tenant execution requires tests for:

| Test                            | Expected result                   |
| ------------------------------- | --------------------------------- |
| Unauthorized file access        | Rejected                          |
| Unauthorized networking         | Rejected                          |
| Host reflection access          | Rejected                          |
| Cross-container object access   | Rejected                          |
| Infinite loop                   | Terminated within enforced budget |
| Oversized allocation            | Contained                         |
| Excessive output                | Bounded                           |
| Malicious module initialization | Confined                          |
| Expired lease                   | Execution stopped or suspended    |
| Revoked capability              | Subsequent effects denied         |

Until these tests and independent security reviews are completed, the runtime should be classified as experimental.

# **Part VII. Persistence and distributed execution**

## **41. Python continuation state**

A suspended Python3 container should eventually be representable as a portable continuation descriptor.

```
{:continuation/type :python3

 :runtime "blake3:PYTHON3_CORE"
 :application "blake3:APP"

 :cesk
 {:control "blake3:CONTROL"
  :environment "blake3:ENVIRONMENT"
  :store "blake3:STORE"
  :kontinuation "blake3:KONTINUATION"}

 :python
 {:modules "blake3:MODULE_STATE"
  :objects "blake3:OBJECT_STATE"}

 :workspace "blake3:WORKSPACE"

 :streams
 {:stdin-cursor 14
  :stdout-cursor 82}

 :pending-effects []
 :execution-epoch 1}
```

The final representation should reuse the upstream Universal Continuation Format where available.

Python object identities, mutable aliases, exception handlers and generator state must survive restoration.

## **42. Migration example**

Consider a Python program that performs a long computation:

```
total = 0for i in range(1000000):    total += iprint(total)
```

A future compatible runtime could suspend execution before the loop completes and resume it elsewhere.

**Mercury**

i = 400,000

**Wabbit**

i = 1,000,000

Conceptual continuation migration. The destination resumes from the transferred state rather than restarting the program.

Migration requires compatible runtime semantics, serialized state, a new resource lease, reauthorized effects and fencing of the previous execution epoch.

## **43. Node advertisements**

```
[2000 :node/name "mercury" 1 0]
[2000 :node/service :yin.box 1 0]
[2000 :runtime/profile "python3:core" 1 0]
[2000 :runtime/engine :yin.vm 1 0]
[2000 :runtime/image "blake3:PYTHON3" 1 0]
[2000 :runtime/isolation :os-worker 1 0]
[2000 :runtime/migration false 1 0]
[2000 :compute/memory-available 4294967296 1 0]
```

Nodes can advertise the Python3 image and runtime capabilities through the existing Datom node infrastructure.

Private Python programs, input streams and continuation state must not be globally replicated.

# **Part VIII. Performance**

## **44. Image size objectives**

| Component               | Proposed target         |
| ----------------------- | ----------------------- |
| Image manifest          | 1–10 KiB                |
| Python semantic prelude | 50–250 KiB              |
| Builtin definitions     | 100–500 KiB             |
| Core semantic modules   | 250 KiB–2 MiB           |
| Core image total        | Approximately 0.4–3 MiB |
| Expanded standard image | 2–20 MiB                |
| Graphics extension      | 0.5–5 MiB               |

These are engineering targets, not measured artifacts. They exclude the host-installed Yin.VM implementation, JVM and application-specific dependencies.

## **45. Shared runtime architecture**

Container A

Private storePrivate lease

Container B

Private storePrivate lease

Container C

Private storePrivate lease

Shared Python3 image content

Immutable builtins and semantic modules

Host Yin.VM installation

Shared image storage does not require sharing mutable execution memory.

Secure worker processes may each load their own VM state, even when their image dependencies are deduplicated on disk.

## **46. Container density calculator**

### **Python3 node capacity**

Default host configuration approximates your 32 GB mini PC.

Host RAM

32 GiB

Reserved host memory

4 GiB

Guest memory

16 MiB64 MiB256 MiB

Physical worker overhead

64 MiB

Available CPU cores8

CPU reservation per active container

0.1 core0.25 core1 core

Memory-limited capacity

# **224**

CPU-limited capacity

# **32**

Combined active reservation capacity

# **32 containers**

Theoretical calculation, not a Yin.VM benchmark. Actual JVM overhead, garbage collection, workload complexity and isolation requirements may reduce capacity.

## **47. Performance qualification**

The runtime should benchmark:

| Benchmark             | Measurement                      |
| --------------------- | -------------------------------- |
| Arithmetic            | Operations per second            |
| Function calls        | Calls per second                 |
| Collection operations | Throughput and memory            |
| Cold initialization   | Startup latency                  |
| Warm initialization   | Context creation latency         |
| Idle execution        | CPU and memory overhead          |
| Input suspension      | Suspension and resume latency    |
| Image loading         | Cached and uncached latency      |
| Checkpointing         | Serialization size and latency   |
| Migration             | Transfer and restoration latency |

Comparisons with CPython should use equivalent programs and supported language semantics.

Yin.Box should not assume it will outperform CPython simply because its images are smaller.

# **Part IX. Developer experience**

## **48. Command-line interface**

```
# Download the runtime image
yin.box pull python3:core

# Create an interactive container
yin.box run -it python3:core

# Execute a Python program
yin.box run python3:core main.py

# Create a persistent workspace
yin.box run python3:core \
  --name my-python \
  --workspace ./project

# Inspect the container
yin.box inspect my-python

# View output
yin.box logs my-python

# Resume a supported suspended container
yin.box resume my-python

# Terminate execution
yin.box stop my-python

# Execute remotely
yin.box run python3:core main.py \
  --provider mercury
```

These commands describe the proposed CLI, not existing implemented commands.

## **49. DaoSandbox integration**

**DaoSandbox**

Python3 environment

Runtime imagePython3 CoreExecution providerLocal nodeGuest memory

16 MiB64 MiB256 MiB

main.py

def square(x):\
&#x20;   return x \* x\
\
print(square(12))

Generated command

yin.box run python3:core main.py\
&#x20; \--provider local\
&#x20; \--memory 64MiB

Interactive design mockup. It does not execute Python or connect to the node network.

DaoSandbox should expose the runtime identity and compatibility profile to the user.

A separate CPython backend may remain available for incompatible workloads, but switching to it must be explicit.

# **Part X. Implementation specification**

## **50. Repository structure**

```
yin.box/
├── src/yin/box/
│   ├── image/
│   ├── execution/
│   ├── continuation/
│   ├── authority/
│   ├── lease/
│   │
│   └── runtime/python3/
│       ├── core.clj
│       ├── compiler.clj
│       ├── adapter.clj
│       ├── prelude.clj
│       ├── objects.clj
│       ├── numbers.clj
│       ├── collections.clj
│       ├── functions.clj
│       ├── iteration.clj
│       ├── exceptions.clj
│       ├── builtins.clj
│       ├── modules.clj
│       ├── imports.clj
│       ├── filesystem.clj
│       ├── streams.clj
│       ├── graphics.clj
│       ├── repl.clj
│       ├── metering.clj
│       ├── worker.clj
│       ├── container.clj
│       └── compatibility.clj
│
├── runtimes/python3/
│   ├── image.edn
│   ├── semantics/
│   ├── builtins/
│   ├── stdlib/
│   └── effects/
│
├── test/yin/box/python3/
├── benchmarks/python3/
└── examples/python3/
```

## **51. Upstream Yin.VM requirements**

Before implementing advanced Python compatibility, the engineering team must audit the actual Yin.VM engine for these capabilities.

| Required capability             | Verification needed                      |
| ------------------------------- | ---------------------------------------- |
| Semantic primitive registration | Existing integration provides foundation |
| Persistent guest environments   | Verify and extend                        |
| Mutable object references       | Verify store semantics                   |
| Iterative execution             | Verify stack behavior                    |
| Instruction-level metering      | Verify or implement                      |
| Safe interruption               | Verify or implement                      |
| Continuation suspension         | Verify or implement                      |
| Portable serialization          | Verify or implement                      |
| Exception propagation           | Verify semantic representation           |
| Host effect mediation           | Verify primitive restrictions            |

Where fundamental VM changes are necessary, they should preferably be implemented upstream rather than duplicated inside the Python3 runtime.

## **52. Implementation milestones**

P0

**Extract existing execution engine**

Reuse dao.sandbox.engine and Yang.Python. Establish reproducible upstream dependency versions.

P1

**Build Python3 Core image**

Create immutable manifests, prelude definitions, builtin declarations and image resolution.

P2

**Expand Python semantics**

Implement assignments, conditionals, loops, collections, functions and object references.

P3

**Implement isolated containers**

Add confined workers, resource enforcement, private workspaces and lifecycle operations.

P4

**Interactive execution**

Implement REPL sessions, input effects, structured errors and persistent bindings.

P5

**Module ecosystem**

Implement imports, semantic packages, dependency locking and core standard libraries.

P6

**Graphics profile**

Implement PostGraphics integration and a supported Tkinter subset.

P7

**Continuation portability**

Implement supported safe points, checkpoint serialization, restoration and migration.

P8

**Distributed deployment**

Integrate provider advertisements, DaoLease negotiation and remote execution.

P9

**Production qualification**

Complete adversarial security tests, compatibility tests and performance benchmarks.

## **53. Minimum viable Python3 container**

The first release should be capable of running a program such as this entirely through Yin.VM:

```
scores = [10, 20, 30, 40]def average(values):    total = 0    for value in values:        total += value    return total / len(values)result = average(scores)if result >= 20:    print("Passed")else:    print("Failed")print(result)
```

Expected output:

```
Passed
25.0
```

This example requires several capabilities beyond the currently inspected Yang Python subset and should serve as an implementation acceptance test.

## **54. Acceptance checklist**

### **Python3 Core release criteria**

0/18

Execute through actual Yin.VM

Load immutable Python3 runtime images

Compile Python into Universal AST

Support assignments and persistent bindings

Support conditional statements and loops

Support mutable lists and dictionaries

Support function definitions and calls

Provide core builtin functions

Provide semantic module imports

Provide DaoStream standard output

Provide capability-controlled input

Provide private virtual workspaces

Enforce independent CPU and memory limits

Enforce DaoLease expiration

Run supported workloads without Docker

Never silently fall back to CPython

Pass Python semantic conformance tests

Pass adversarial confinement tests

Implementation planning checklist. Checked items are not independently verified.

# **Part XI. Final specification**

## **55. Comparison with conventional Python containers**

| Feature                   | Python Docker container     | Yin.Box Python3                          |
| ------------------------- | --------------------------- | ---------------------------------------- |
| Interpreter               | CPython                     | Yin.VM                                   |
| Compiler                  | Python bytecode compiler    | Yang.Python                              |
| Executable representation | Python bytecode             | Universal AST                            |
| Image                     | OS and filesystem layers    | Semantic dependency graph                |
| Standard library          | CPython standard library    | Semantic modules                         |
| Package manager           | pip                         | Semantic package resolver                |
| Memory model              | Native Python heap          | Yin.VM store                             |
| Isolation                 | OS container                | Semantic and OS confinement              |
| File operations           | Host-mounted filesystem     | Scoped DaoSpace                          |
| Output                    | Process stdout              | DaoStream                                |
| Graphics                  | Native Tk or display server | PostGraphics                             |
| Resource management       | cgroups                     | DaoLease plus host enforcement           |
| Authority                 | OS permissions              | Shibi                                    |
| Migration                 | Process checkpointing       | Portable continuations, when implemented |
| Compatibility             | Broad Python compatibility  | Explicitly supported subset              |

## **56. Final architectural invariants**

The Python3 runtime must preserve these requirements:

- Python programs execute through Yin.VM.
- Images are immutable semantic declarations.
- Authority is never embedded in an image.
- External effects require explicit authorization.
- Physical resource consumption is independently bounded.
- Private execution state is isolated.
- Unsupported Python behavior is reported explicitly.
- Continuations are portable only when compatibility is established.
- The runtime reuses Datom.world primitives rather than creating competing systems.

## **57. Conclusion**

Yin.Box Python3 should become the first complete reference implementation of the Yin.Box image and runtime architecture.

Its fundamental distinction is that Python is treated as a semantic language interpreted by Yin.VM, rather than as an operating-system process running CPython.

Python3 image

Defines Python semantics and dependencies

Python3 runtime

Realizes those semantics through Yin.VM

Python3 container

Confines and leases the computation

Python3 continuation

Preserves computational progress

The eventual result would be a Python execution environment that can operate across compatible Datom nodes without transporting a complete operating system.

**The priority is to make Python3 Core genuinely functional through Yin.VM before expanding into distributed execution, graphical applications or advanced continuation migration.**

**Specification limitations:** This is a proposed design, not an implemented Python distribution. Python 3.12 was selected as the reference semantic baseline, and the image formats, resource profiles, package system, object representation and performance targets are proposed engineering decisions. The existing DaoSandbox source confirms direct Yin.VM integration, but substantial Python compatibility work and upstream VM validation remain necessary. No code or repository modifications have been made.