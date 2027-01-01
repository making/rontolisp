# Systems (asdf)

The `asdf` package provides a **limited, API-compatible subset of ASDF**, the
Common Lisp build facility: you describe a multi-file project once in a
`NAME.asd` file with [`asdf:defsystem`](../reference/functions/asdf-defsystem.md),
and [`asdf:load-system`](../reference/functions/asdf-load-system.md) loads the
files in dependency order — on every backend. Real ASDF is not ported (it
depends on CLOS, the condition system and the pathname API, none of which
exist here); instead, a `.asd` file runs as Lisp with its `defsystem` forms
parsed as data, and the supported `defsystem` subset drives the same machinery
as `load`/`require`. A `.asd` that stays inside the subset works unchanged.

| Operator | Purpose |
|----------|---------|
| [`asdf:defsystem`](../reference/functions/asdf-defsystem.md) | Define a system: `:depends-on`, `:serial`, `:components` |
| [`asdf:load-system`](../reference/functions/asdf-load-system.md) | Load a system (dependencies first, files in order, idempotent) |

## A complete project

```console
app/
  my-app.asd
  package.lisp
  main.lisp
  run.lisp
registry/base/
  base.asd
  base.lisp
```

```console
;; app/my-app.asd
(defsystem :my-app
  :version "0.1.0"
  :depends-on (:base)
  :serial t
  :components ((:file "package")
               (:file "main")))

;; app/package.lisp
(defpackage :my-app (:use :cl) (:export :run))

;; app/main.lisp
(in-package :my-app)
(defun run () (print (base:double 21)))

;; app/run.lisp
(asdf:load-system :my-app)
(my-app:run)
```

Run or compile the entry file; the same directive works on all four backends:

```console
rontolisp app/run.lisp --system-path registry/base                 # interpret
rontolisp app/run.lisp --system-path registry/base -o Prog.class   # JVM
rontolisp app/run.lisp --system-path registry/base -o app.wasm     # WASM
```

`my-app.asd` is found next to `run.lisp`; the `:base` dependency system is
found through `--system-path`. On the compile path the whole system (its
dependency first) is spliced into the program at compile time, exactly like
the compile-time `load` include, so the JVM and WASM compilers see every
`defun` natively.

## The system search path

`asdf:load-system` calls the functions on
[`asdf:*system-definition-search-functions*`](../reference/functions/asdf-system-definition-search-functions.md),
which at the start look for `NAME.asd` in, in order:

1. the directories on [`asdf:*central-registry*`](../reference/functions/asdf-central-registry.md),
2. what [`asdf:initialize-source-registry`](../reference/functions/asdf-initialize-source-registry.md)
   configured,
3. the directory of the file doing the `load-system` (like `load`),
4. the directories given with `--system-path` (several can be joined with the
   platform path separator, like `PATH`),
5. the directories in the `RONTOLISP_SOURCE_REGISTRY` environment variable
   (same format).

The last three are the configuration it inherits, so `:inherit-configuration` places them and
`:ignore-inherited-configuration` drops them.

A dependency system's `.asd` is searched starting from the depending system's
directory, so sibling systems in one registry directory find each other.

## Downloading with quickload

To skip the manual download, [`ql:quickload`](../reference/functions/ql-quickload.md)
fetches a system (and its dependencies) from the real
[Quicklisp](https://www.quicklisp.org/) distribution and then loads it through
exactly the machinery above. What the search already finds, such as your own project,
is loaded from there, and only what it lacks is downloaded:

```console
$ rontolisp
CL-USER> (ql:quickload "split-sequence")
(split-sequence)
CL-USER> (split-sequence:split-sequence #\, "a,b,c")
("a" "b" "c")
```

The Quicklisp dist metadata drives the download (`systems.txt` for dependency
resolution, `releases.txt` for the tarball URLs); each release is extracted and
cached under `~/.rontolisp/quicklisp/` (override with `RONTOLISP_QUICKLISP_HOME`),
so a repeat `quickload` does no network I/O. The index names a dependency by its
primary system only, so one a secondary system needs (cl-smtp's
`frugal-uuid/non-frugal` needs `ironclad/prngs`) is downloaded when the load first
asks for it, as Quicklisp's own client does. Each tarball is checked against the
size and MD5 its `releases.txt` line publishes before it is extracted; a mismatch
fails the `quickload` and caches nothing. A server that sends no data for 60
seconds fails the download instead of hanging. The download runs at interpret time
or compile time (Java-side): a compiled program has the sources spliced in and
never fetches at runtime, so `ql:quickload` works on all four backends. Because
loading still goes through the `asdf` subset, the same limitations apply — a
downloaded library only loads if its sources stay inside the supported subset
below.

## Fetching what a load lacks

[`asdf:load-system`](../reference/functions/asdf-load-system.md) and a
`:depends-on` reach no network. A system the search does not find fails the load
(`asdf:missing-component`, or `asdf:missing-dependency` for a dependency), and the
message names the option that downloads it. The project above, with
`:split-sequence` added to its `:depends-on`:

```console
$ rontolisp app/run.lisp --system-path registry/base
Unhandled condition: Component "split-sequence" not found, required by my-app (tried: app/split-sequence.asd, registry/base/split-sequence.asd); add its directory to --system-path or RONTOLISP_SOURCE_REGISTRY, or try --fetch-systems (or RONTOLISP_FETCH_SYSTEMS=1), which downloads it if an installed dist (quicklisp) has it (not checked)
  at run.lisp:1
$ rontolisp app/run.lisp --system-path registry/base --fetch-systems
42
```

Under `--fetch-systems`, or with `RONTOLISP_FETCH_SYSTEMS=1` in the environment,
every load of a system downloads what the search lacks, as `ql:quickload` does: in
a run, `-e`, the REPL, `rontolisp test`, `rontolisp build` and, while it compiles,
`-o`. A system no installed dist has still fails the load the same way, and the
message says that too.

## Adding a dist (Ultralisp)

Quicklisp's dist format is spoken by more than one distribution, and
[Ultralisp](https://ultralisp.org/) — rebuilt every few minutes, so a library
lands in it the day it is published — is the usual second one. It is **opt-in**:
a program installs it with
[`ql-dist:install-dist`](../reference/functions/ql-dist-install-dist.md), the
same call real Quicklisp takes,

```console
$ rontolisp
CL-USER> (ql-dist:install-dist "http://dist.ultralisp.org/" :prompt nil)
"ultralisp"
CL-USER> (ql:quickload "circular-buffer")
(circular-buffer)
```

and an invocation with nowhere to put a form (`rontolisp test SYSTEM`, a build
script that must not edit the sources it compiles) names it on the command line
instead — `--dist ultralisp`, several comma-separated, or the
`RONTOLISP_DISTS` environment variable. Either channel also takes the URL of any
other Quicklisp-format distinfo.

The dists are searched **in installation order, per system**: `ql:quickload`
takes each system — and each dependency — from the first dist that lists it, so
adding one supplies the names Quicklisp does not have and changes where nothing
else comes from. Quicklisp is installed first unless it is named explicitly, so
`--dist ultralisp,quicklisp` is how Ultralisp's copy of a library both dists
carry wins. A dist's index is downloaded only when a lookup actually reaches it,
and each dist caches under its own `~/.rontolisp/<dist>/` (`RONTOLISP_DIST_HOME`
overrides the base; `RONTOLISP_QUICKLISP_HOME` still overrides the quicklisp
one). Because the index is then cached forever,
[`ql:update-dist`](../reference/functions/ql-update-dist.md) is what makes a
fast-moving dist worth having:

```console
$ rontolisp -e '(ql:update-dist "ultralisp")'
```

Everything else is unchanged: the download happens at interpret time or compile
time, so an installed dist works the same on all four backends, and a downloaded
library still has to stay inside the supported subset below.

## What is (and is not) supported

- A `.asd` file **runs as Lisp**, form at a time, in the `asdf-user` package
  (which uses `cl`, `asdf` and `uiop`): a conditional `defpackage`, a `warn`, a
  `find-system` probe (it answers the systems registered so far and the
  built-in ones and searches for a `.asd`, as a load does), a `defparameter`, a feature
  computed and pushed, an `asdf:load-system` of another system — which then
  loads ahead of every system the file defines after the call. On a compile
  path the file runs at compile time in an interpreter of its own, and what
  reaches the program is the systems the file describes and, for their sources,
  the features it pushes and the packages it makes (below). An error the file
  signals — an implementation guard such as `#-(or sbcl ...) (error ...)` —
  fails the load with its own message. Four forms are taken by their shape
  instead of being run:
  - `defsystem` (bare or `asdf:`-qualified): its options are data, below.
  - `register-system-packages`: records "this package lives in that system" —
    read when a package-inferred system turns a `defpackage` dependency into a
    system name.
  - A `defclass` of a **component class**: every superclass is one of ASDF's
    (`cl-source-file`, `cl-source-file.cl`, `cl-source-file.lsp`,
    `static-file`, `doc-file`, `html-file`) or one declared earlier in the same
    file. The declaration decides whether components of the class contribute a
    source file (inherited from the superclasses) and which extension their
    names get (inherited too, and overridable with a `(type :initform "cl")`
    slot or a `source-file-type` method). So `(defclass txt-file (doc-file) ())`
    gives an ordering-only `:txt-file`, and
    `(defclass legacy-acl-source-file (cl-source-file.cl) ())` gives a
    `:legacy-acl-source-file` whose components load `NAME.cl`. Any other
    `defclass` runs.
  - `defmethod`: ignored — the plan a system loads by is fixed, not computed by
    ASDF's generic functions (a method in a library's own sources does run, see
    below) — except
    `(defmethod source-file-type ((c CLASS) (s module)) "ext")`, which sets that
    class's file extension wherever in the file it sits.

  A `progn`, and an `eval-when` whose situations fire on load, are opened so
  these rules apply inside them; an `eval-when` whose situations are only
  `(:compile-toplevel)` is skipped (ASDF loads a `.asd`, it never compiles
  one), and so is a top-level `#.` (an ASDF version guard).
- `#+`/`#-` feature conditionals work (evaluated against the target backend's
  features, see
  [Data Types](../reference/data-types.md#comments-feature-conditionals-and-features)),
  and each form is read after the ones above it ran, so a feature the file
  pushes decides every `#+`/`#-` below the push, and the `:if-feature` /
  `(:feature ...)` clauses of the systems it defines there. It also stays in
  `*features*` for the sources. As in real ASDF, a load reads every `.asd` it
  needs before the first source, so each source of the load, a dependency's
  included, is read with what all of them pushed, and the features are there at
  macro expansion and at run time. Only another `.asd` does not see them (real
  ASDF's does), so what a `.asd` reads never depends on which systems happened
  to load first. A push in a component file is an ordinary push: it stays in
  `*features*`, and every file read after it sees it (see
  [Data Types](../reference/data-types.md#comments-feature-conditionals-and-features)).
  A system the file
  loads with `asdf:load-system` is loaded as from outside the file: in the
  package current when the file began loading, keeping the features it pushes.
- A package the `.asd` makes is there for the sources, with what the file's
  top-level forms define in it, so a source may `:use` or import from
  `my-app-system`, or read `my-app-system:*option*`. A compiled program has the
  packages its sources name, in a `defpackage` option, a qualified symbol or a
  string; `find-package` of a name it computes does not find any other. A
  variable starts there with the value the file left in it at compile time, or
  is computed again where that value has no literal form (a hash table).
- A `#.` read-time-eval form in a `defsystem` is resolved where its value is
  **used**: in a clause that decides what gets loaded it is evaluated in the
  image the file runs in (the `(:file #.*string-file*)` idiom reads a
  `defparameter` above it), and one that fails is an error naming the file and
  the clause; in ignored metadata (`:long-description`, `:version`, …) it is
  dropped unevaluated and unremarked. A `:depends-on`
  entry may be `(:feature EXPR DEP)`, contributing its dependency only when the
  feature expression holds, or `(:version NAME "1.2.3")`, resolving to the
  plain dependency (the version constraint is not checked — the `:version`
  option is ignored metadata here, so there is nothing to check against).
- `defsystem` supports the metadata options (ignored, except that a `:version`
  is read back by
  [`asdf:component-version`](../reference/functions/asdf-component-version.md)),
  `:depends-on`, `:defsystem-depends-on` (systems real ASDF loads while the
  `.asd` is **read**: located the same way, loaded before the sources of every
  `:depends-on` of the load, never
  a sideway dependency of the system, and a built-in shim named there announces
  its features to this system — `("trivial-features")` puts `:unix` and
  `:little-endian` in force for its clauses and component files),
  `:serial`, `:pathname` (a literal directory prefixed to every component, so
  a system whose sources live in `src/` can name them bare),
  `:default-component-class` (the class a bare `(:file "name")` entry takes —
  writable on the system or on a module, and ASDF's `cl-source-file` when
  nothing says otherwise, so `:default-component-class cl-source-file.cl`
  makes every bare entry name `NAME.cl`) and `:components` with
  `:file`/`:module`/`:static-file` entries or an entry naming any other
  component class in scope (`(:cl-source-file.cl "main")`,
  `(:txt-file "readme")`), by keyword or by the class symbol itself
  (`(txt-file "readme")`);
  a component may carry `:if-feature expr`, which drops the component's files
  when the feature expression does not hold (how libraries gate CLOS-only
  files behind `(:or :sbcl ...)`) while keeping its place in the dependency
  order. The test-op wiring options are recorded:
  `:in-order-to ((test-op (test-op ...)))` and
  `:perform (test-op (o c) ...)`, also written `(test-op :after (o c) ...)`, are
  driven by [`asdf:test-system`](../reference/functions/asdf-test-system.md) (a
  `#.` in the body reads in the image the file runs in; one it cannot read, and
  a `:perform` for any other operation, stay tolerated and ignored). A
  `:version` value may be a string, ASDF's `(:read-file-form ...)` and
  `(:read-file-line ...)` indirections, which a `.asd` file reads, or any other
  literal form, which answers nil. `:around-compile`, `:encoding :utf-8`/`:default` and
  `:weakly-depends-on` are honored, and the `program-op` options
  (`:entry-point`, `:build-operation`, `:build-pathname`) say what executable
  `asdf:make` builds, as
  [Build an Executable from an ASDF System](../compiling/asdf-programs.md) describes.
  Anything else (`:output-files`, ...) is an error naming the clause.
- `:class :package-inferred-system` is supported — the style ningle, rove and
  array-operations use. Such a system has **no `:components` at all**: a
  sub-system name is a file path under the system's directory (`my-lib/main`
  is `main.lisp`, `my-lib/util/text` is `util/text.lisp`, both below
  `:pathname` when the system has one), and that file's own **`defpackage`**
  names its dependencies — every package in `:use`, `:mix`,
  `:reexport`, `:use-reexport` and `:mix-reexport`, plus the first argument of
  each `:import-from` / `:shadowing-import-from`. A package name becomes a
  system name: what a `register-system-packages` form declared, otherwise the
  downcased package name itself (`cl` and friends drop out). Only the forms up
  to the first package definition form of each file are read, so the common
  `(in-package #:cl-user)` header before the `defpackage` is fine; a file with
  no `defpackage`/`uiop:define-package` at all is an error. A package-inferred
  system that also lists `:components` is an error.
- **A class that loaded code defines** works as that class. Once
  `:defsystem-depends-on` has loaded, a `:class`, a component type and a
  `:default-component-class` are looked up among the live classes: a keyword
  finds its symbol in `asdf` or the current package (`(:test-file "t1")` after
  prove-asdf imports the name), a string is read in `asdf`
  (`:class "hu.dwim.asdf:hu.dwim.system"`), any other symbol names the class. The
  class answers for its instances:
  - which file: what `source-file-type` answers for an instance, by a method, a
    `(type :initform "coal")` slot or a `:type` default-initarg;
  - whether a loader reads it: a `cl-source-file` subclass is Lisp, any other
    class's file (`:lass-file`) is only its methods' business;
  - what `asdf:perform` does: `find-system` and `component-children` answer
    instances of the class, so its methods run. prove-asdf's `load-op` only
    remembers a test file, and `load-source-op` runs it when a test asks;
  - what a system class says of its components: the `default-component-class`
    slot, and a default-initarg's `:around-compile`, unless the definition says.

  A system instance is reinitialized once made, as real ASDF does, and a
  component's options the definition grammar does not read are its initargs
  (`(:lass-file "style" :output "style.css")`). A class the `.asd` itself defines
  has its methods ignored like any other there: an instance is of the nearest
  superclass outside the file.

  On a compile path the class is looked up where the `.asd` runs, at compile
  time, and the program carries the same code through its own
  `:defsystem-depends-on` splice, so the methods run in the program. A method on
  `compile-op` therefore runs when the program starts, and needs its file then.
  The forms of a component whose `load-op` leaves it unread are compiled but do
  not run at compile time, and run each time something performs `load-source-op`
  on it.
- Loading a system twice is a no-op; circular `:depends-on` chains are
  detected and reported — including one written as a cycle between two
  sub-systems' `defpackage` forms.
- The compile path requires a literal, top-level `(asdf:load-system NAME)`;
  the interpreter also accepts a computed name at runtime. Both accept and
  ignore trailing keyword options (`:verbose nil`, `:force t`, `:silent t`),
  which real libraries pass when they load a system at runtime. A nested or
  computed `load-system`/`ql:quickload` in a compiled program answers `nil`
  when the system was already spliced and signals otherwise — nothing can be
  loaded at run time there.
- **The component metaobjects are real at run time.**
  [`asdf:find-system`](../reference/functions/asdf-find-system.md) answers a
  memoized CLOS instance per system (`eq` across calls) over real classes —
  `asdf:component`, `asdf:child-component`/`asdf:parent-component`,
  `asdf:module`, `asdf:system`, `asdf:package-inferred-system`,
  `asdf:source-file`, `asdf:cl-source-file`, `asdf:static-file`, `asdf:doc-file` — so `typep`,
  `typecase` and `defmethod` specializers over them work on every backend. The
  readers [`asdf:component-name`](../reference/functions/asdf-component-name.md),
  [`asdf:component-version`](../reference/functions/asdf-component-version.md)
  (the declared `:version` string),
  [`asdf:component-pathname`](../reference/functions/asdf-component-pathname.md),
  [`asdf:component-children`](../reference/functions/asdf-component-children.md)
  (the instances the definition writes, in its order: a `:module` is an `asdf:module`
  holding its own children, a `:static-file` an `asdf:static-file`),
  [`asdf:component-sideway-dependencies`](../reference/functions/asdf-component-sideway-dependencies.md),
  [`asdf:component-parent`](../reference/functions/asdf-component-parent.md) and
  [`asdf:component-system`](../reference/functions/asdf-component-system.md)
  walk the model;
  [`asdf:registered-systems`](../reference/functions/asdf-registered-systems.md)
  lists every registered name, and `asdf:*user-cache*` is external and `nil`
  (there is no fasl cache), and `asdf:asdf-version` answers `"3.3.7"`, the
  release whose API this subset follows (a `.asd` that loads its own bundled
  ASDF when the version is older, as lisp-binary's does, keeps it unloaded).
  This is the component model rove's system-driven test runner reads.
- **Every name real ASDF exports is here.** All 230 externals of ASDF 3.3.1, and the
  members of its `asdf/*` packages, read on every backend, so a file naming one in code
  that never runs still loads. What programs do is implemented: the
  [metadata readers](../reference/functions/asdf-system-description.md),
  [`asdf:oos`](../reference/functions/asdf-oos.md),
  [`asdf:load-asd`](../reference/functions/asdf-load-asd.md),
  [`asdf:clear-system`](../reference/functions/asdf-clear-system.md),
  [`asdf:map-systems`](../reference/functions/asdf-map-systems.md),
  [`asdf:find-component`](../reference/functions/asdf-find-component.md),
  `load-source-op`, the slot names and the conditions a load signals
  (`missing-component`, `missing-dependency`, `load-system-definition-error`). The rest
  are real ASDF's classes and generics standing empty: calling one signals
  `uiop:not-implemented-error` naming it, and the plan family is among them.
- **So is the operation protocol.** Every action of a load is an
  [`asdf:perform`](../reference/functions/asdf-perform.md) call on an
  operation instance (`asdf:prepare-op`, `asdf:compile-op`, `asdf:load-op`,
  `asdf:test-op`, all `asdf:operation`s) and a component: `prepare-op` on the
  system, `prepare-op`/`compile-op`/`load-op` on each component file in load
  order, then `compile-op`/`load-op` on the system. A library's method on
  `perform` therefore runs around every component load on every backend —
  asdf-flv's `:around` method gives fiveam its file-local `*suite*`.
  [`asdf:operate`](../reference/functions/asdf-operate.md) performs `load-op`
  (`load-system`), `test-op` (`test-system`) or `program-op` (the system's
  executable, on the interpreter); `asdf:make-operation`,
  `asdf:input-files`, `asdf:output-files`, `asdf:source-file-type` and
  `asdf:operation-done-p` exist for the methods libraries define. `asdf/interface` and real ASDF's internal
  packages (`asdf/component`, `asdf/action`, ...) name these same symbols.
- **`asdf:test-system` runs the recorded test-op wiring.**
  [`asdf:test-system`](../reference/functions/asdf-test-system.md) loads the
  system, follows its `:in-order-to` test-op chain, and performs `test-op` on
  each system, whose default method runs the recorded
  `:perform (test-op (o c) ...)` body with the operation bound to the
  `asdf:test-op` instance and the component to the system metaobject. On the
  compile paths a literal top-level call splices the test systems too.
- **Compiling tree-shakes the system.** A function, variable or constant a
  loaded system defines but your program never reaches is left out of the
  `.class`/`.wasm` — classes, generic functions, methods, conditions, structures
  and types included (a method also leaves when no reachable code can create an
  instance it applies to). Names are followed through the source, quoted symbols
  included; a string literal that is a name counts where the program can make a
  name out of a string as it runs (`intern`, `find-symbol`, `read`, `eval`).
  Compile with `--no-prune` (or `--dynamic`) to keep every definition; see
  [Compiling to the JVM](../compiling/jvm.md) for the one consequence.

- **The load-context variables hold the file being loaded, on every backend.**
  While a file is being loaded, `*load-pathname*` holds the path `load` was
  called with and `*load-truename*` the file's truename (its absolute path,
  symbolic links resolved); the enclosing file's values come back when it
  finishes. The program file you run or compile counts as a file being loaded,
  so its own forms see its path; a program read from standard input or `-e`
  has none, and outside every load both are `nil` — read at top level or from
  a function the load defined and your program calls later. **A component is
  loaded by its resolved path**, so `*load-pathname*` holds what
  [`asdf:component-pathname`](../reference/functions/asdf-component-pathname.md)
  answers for it, which is what lets a test framework correlate the definitions
  of a file with the system that owns it. This works the same on the compile
  backends: a spliced file's forms are compiled with its own load context,
  because nothing is being loaded at run time there for them to read otherwise.
  `*compile-file-pathname*` and `*compile-file-truename*` are always `nil` —
  there is no `compile-file` here. Libraries use the `(or
  *compile-file-truename* *load-truename*)` idiom to find data files beside
  their own sources. **That works at read time too**: a `#.` form — the way
  that idiom is normally spelled, so the file is read while the source is being
  read — sees its own file's load context on every backend, so a library can
  bake in a data file that ships next to it. **A form that reads the file when it
  runs reads it when the compiled program starts**, at the path it was compiled
  against: cxml's `catalog.dtd`, for one, so a `.wasm` holding cxml needs that
  directory preopened (`wasmtime run --dir DIR::DIR`).

## Built-in shim systems

Some Quicklisp libraries depend on per-implementation portability layers that
cannot know rontolisp from their side. rontolisp ships those as **built-in
ASDF systems**: `asdf:load-system`/`ql:quickload` (and a `:depends-on` from a
real library) resolve the name to a bundled shim instead of downloading it.

| System | What the shim provides |
|--------|------------------------|
| `usocket` | the socket API over `rontolisp:tcp-*` (see the [TCP guide](tcp-sockets.md#the-usocket-compatible-shim)) |
| `usocket-server` | [`usocket:socket-server`](../reference/functions/usocket-socket-server.md), in threads of `bordeaux-threads`, which it loads |
| `trivial-gray-streams` | the portable Gray-stream classes/generics (every name the real package exports: the base-class hierarchy incl. the binary/input classes and `trivial-gray-stream-mixin`, the read/write/sequence generics, `stream-file-position` + its `(setf ...)` writer), adapting onto rontolisp's own protocol — what the stream-taking built-ins dispatch to for a CLOS instance stream (see [Gray Streams](gray-streams.md)) |
| `closer-mop` | the class-introspection readers over the real class metaobjects ([`find-class`](../reference/functions/find-class.md) / [`class-of`](../reference/functions/class-of.md) answers): `classp`, `class-slots`, `slot-definition-name`/`-initargs`/`-initform`/`-type`/`-readers`/`-writers`/`-initfunction`/`-allocation` (`:class` or `:instance`), `class-name`, `class-direct-superclasses`, `class-direct-slots`, `class-direct-subclasses`, `class-finalized-p`, `ensure-finalized`, `finalize-inheritance` (of any class), plus `subclassp`, `class-prototype` (one all-slots-unbound instance per class, a value of the class for a built-in one, the same object on every call), `ensure-class` (a `defclass` of its initargs on the interpreter; on the compiled backends the class set is fixed at compile time, so an unknown name signals), `required-args`, `extract-lambda-list` and `extract-specializer-names`, `class-default-initargs` (`(initarg form function)` for the class and its superclasses), `slot-definition-location` (an instance slot's index, on an effective slot definition; `nil` for a class-allocated slot) and `standard-instance-access` / `funcallable-standard-instance-access` with their `setf` (the slot at that index, an unbound one answering the marker, not checked past the instance's slots), and the slot-access protocol generics `slot-value-using-class` (and its `setf`), `slot-boundp-using-class` and `slot-makunbound-using-class`, whose methods the slot operations of a `:metaclass` class's instances call (see [`defclass`](../reference/special-forms/defclass.md)). `class-slots` answers `standard-effective-slot-definition` instances and `class-direct-slots` `standard-direct-slot-definition` instances (only the direct ones carry writers); both are `typep` of `slot-definition`, and of `effective-slot-definition` respectively `direct-slot-definition`. A struct's `class-direct-slots` is `nil`. A legacy tag-symbol designator still answers `(name declared-type)` pairs. Funcallable instances on all four backends: a class with `(:metaclass closer-mop:funcallable-standard-class)` (its default superclass `funcallable-standard-object`) makes instances that are functions — `functionp` and `(typep x 'function)` answer `t`, and `funcall`/`apply`/any function argument calls what `set-funcallable-instance-function` installed (an instance with none signals a `type-error` when called). The package also exports the `cl` metaobject names upstream does (`closer-mop:standard-object` is `cl:standard-object`) and its own method metaobject classes `standard-accessor-method`, `standard-reader-method`, `standard-writer-method` and `eql-specializer` (specializers, types and superclasses, see [`defmethod`](../reference/special-forms/defmethod.md)). The flat `closer-common-lisp` re-export package (nickname `c2cl`: all of `cl` overlaid with these, closer-mop winning collisions) is always registered, so a `(:use :closer-common-lisp)` package works |
| `flexi-streams` | the `flexi-stream` WRAPPER class — a Gray stream that lends characters to the octet stream it wraps through its external format (`make-flexi-stream`, `flexi-stream-stream`, `flexi-stream-external-format` and its `setf`, `:bound`) — plus the in-memory octet pair: `make-in-memory-input-stream` (over a vector or a list) and `make-in-memory-output-stream` / `get-output-stream-sequence` (which resets the stream, as upstream does), and `with-input-from-sequence` / `with-output-to-sequence`. External formats: `make-external-format` with `:eol-style` (`:lf`, `:cr`, `:crlf`) for `:utf-8`, `:iso-8859-1` (`:latin-1`) and `:us-ascii`; any other name signals, and a character a format cannot encode signals unless `*substitution-char*` is set. The string functions and `make-flexi-stream` default to UTF-8 (upstream: Latin-1). `close` on a wrapper does not close the stream it wraps. See [Gray Streams](gray-streams.md) |
| `babel` | the UTF-8 codec in both of babel's layers. The everyday one: `babel:string-to-octets` (with `:start`/`:end`/`:errorp`/`:use-bom`)/`octets-to-string`, `babel:concatenate-strings-to-octets`, `babel:string-size-in-octets`/`vector-size-in-chars` (`:max` included), `babel:encodable-character-p`/`encodable-string-p`, `babel-encodings:*default-character-encoding*` (`:utf-8`, read when a call runs) and `babel:list-character-encodings`. The MAPPING layer underneath, for a library that decodes incrementally and has no whole octet vector to convert: `babel-encodings:get-character-encoding`, `enc-max-units-per-char`, `lookup-mapping` over `babel:*string-vector-mappings*`, and the `code-point-counter` / `octet-counter` / `decoder` / `encoder` it answers, plus the `babel:unicode-char` type, `with-simple-vector`/`with-checked-simple-vector` and the other `enc-*` readers. `babel:make-external-format`/`ensure-external-format` pair an encoding with an end-of-line style nothing here reads, as in babel. Malformed input signals babel's own conditions (`babel:character-decoding-error` and the leaves `end-of-input-in-character`, `character-out-of-range`, `invalid-utf8-starter-byte`, `invalid-utf8-continuation-byte`, `overlong-utf8-sequence`; `babel:character-encoding-error` on the way out), and `babel-encodings:*suppress-character-coding-errors*` — which every `:errorp` defaults from — replaces the signal with the substitution character. An encoding and a mapping are both just the encoding NAME here: real babel generates 40+ code pages from 20,000 lines of tables, while rontolisp has one character model (a character IS a Unicode code point, the wire form is UTF-8), so the shim implements that codec, treats `:iso-8859-1` (`:latin-1`) and `:ascii` (`:us-ascii`) as the code-point identity they are for the octets they can represent, and **signals on any other `:encoding`** rather than handing back mis-coded bytes. **Not implemented**, though every name is exported so a `defpackage` reads it: `instantiate-concrete-mappings`, which generates codecs over a caller's own accessors, and the `#\uXXXX` reader syntax (`enable-sharp-backslash-syntax`, `set-sharp-backslash-syntax-in-readtable`); each signals when used. `babel:external-format` is a structure, not a class |
| `float-features` | `single-float-bits`/`bits-single-float` and the double and long variants over the IEEE 754 bit primitives (interpreter + JVM; the WASM numeric model cannot carry 64-bit bit patterns); the infinities and NaNs of every float type, which are the double's, `float-infinity-p`, `float-nan-p`, and `with-float-traps-masked` and `with-rounding-mode` as their bodies (all four); `short-float-bits`/`bits-short-float` signal |
| `bordeaux-threads` (nicknames `bt` and `bt2`) | the v1 API of bordeaux-threads 0.9, with the `bt2` names that mean the same. Locks — `make-lock`, `make-recursive-lock`, `acquire-lock`, `release-lock`, `with-lock-held`, their recursive twins, `lock-p` — ride [`rontolisp:make-mutex`](../reference/functions/rontolisp-make-mutex.md) and friends; a lock is a structure of type `bt:lock`, so a method can specialize on it. Condition variables (`make-condition-variable`, `condition-wait` with `:timeout`, `condition-notify`, `condition-broadcast`) and semaphores (`make-semaphore`, `signal-semaphore`, `wait-on-semaphore` with `:timeout`, `semaphore-p`) are real. Threads — `make-thread` (with `:name` and `:initial-bindings`), `join-thread`, `threadp`, `thread-alive-p`, `destroy-thread`, `current-thread`, `thread-name`, `all-threads`, `thread-yield` — ride [`rontolisp:make-thread`](../reference/functions/rontolisp-make-thread.md), a real virtual thread on the interpreter and the JVM. `bt2`'s atomic counter (`make-atomic-integer`, `atomic-integer-value` and its `setf`, `atomic-integer-incf`, `atomic-integer-decf`, `atomic-integer-compare-and-swap`) is a 64-bit word under a lock of its own, answering what SBCL's does. The rest of `bt2`'s names are there too: `lockp`, `lock-name` (either spelling of `make-lock` keeps the name), `lock-native-lock` (the mutex handle), `semaphorep`, `condition-variable-p`, `thread-native-thread` (the thread itself), `+supports-threads-p+`, and the conditions `bordeaux-threads-error`, `not-implemented` and `abnormal-exit`, which `join-thread` signals over the error that ended the thread. On the single-threaded WASM backends the thread entry points and `condition-wait` signal `bt2:not-implemented` at call time, `condition-notify` wakes nobody, and `bt:*supports-threads-p*` is `nil`. Differences from upstream: `make-lock` returns a reentrant lock (so `make-recursive-lock` makes the same type); `acquire-lock`'s `wait-p`, `:wait` and `:timeout` are ignored — the acquisition always blocks; an `:initial-bindings` value form must be a quote form or self-evaluating (anything else would need the new thread's dynamic environment and signals); `all-threads` lists the main thread and the live threads `make-thread` spawned; `interrupt-thread` (with `signal-in-thread`, `warn-in-thread` and `error-in-thread`) and `with-timeout` signal `bt2:not-implemented` on every backend, as upstream does on an implementation without them, and so do `native-lock-p` and `native-recursive-lock-p`, since a mutex handle has no type of its own |
| `uiop` | ASDF's portability layer, registered as 15 sub-packages and 429 exports. See **[The uiop Package](../reference/uiop.md)** for what is implemented; every other export resolves and signals `uiop:not-implemented-error` naming the operation, so a library that merely names one still loads |
| `swank` | `swank:create-server` and `swank:stop-server` only. On the interpreter they start and stop the [SWANK server](../getting-started/swank.md#from-a-running-program) `rontolisp --swank` runs, on the program's own image; in a compiled program `create-server` signals and `stop-server` returns `nil`. Real swank is SLIME's server half, whose `.asd` picks one backend file per implementation and has none for rontolisp -- without the shim, `(ql:quickload "clack")` fetches the SLIME tarball and dies on it |
| `mgl-pax-bootstrap` | the `mgl-pax` package (nickname `pax`) as a stub, so a library documented with [mgl-pax](https://github.com/melisgl/mgl-pax) can load (trivial-utf-8, a uuid dependency, hard-depends on it). `pax:define-package` acts as `defpackage`, `pax:defsection` defines its section name as a `nil` variable **and exports the section's `(symbol locative)` entries** — mgl-pax's documented default, and how such libraries export their public API — and the PAX-World registration helpers are `nil` no-ops. No documentation is generated |
| `trivial-features` | the platform-feature announcement upstream trivial-features exists to make portable, without the CFFI probing: naming it in `:defsystem-depends-on` (or `:depends-on`) declares **`:unix`**, **`:little-endian`** and **`:64-bit`** for the depending system's own clauses and component files, and pushes them onto `*features*` when it loads, so every file read after that sees them too. `:unix` because every backend's file/path/environment surface is POSIX-shaped and none is Windows; `:little-endian` because the only places a program can see machine layout (WASM linear memory, a reactor's `:bytes` boundary) are little-endian by the wasm spec; `:64-bit` because every backend has 64-bit fixnums and every pointer-shaped value is 8 bytes wherever pointers exist at all — cffi's `types.lisp` reads exactly this to give `:size` a base type. On the interpreter and the JVM, where the program runs on the machine that built it, it also names that machine: `:darwin` and `:bsd` or `:linux`, and `:arm64` or `:x86-64` (see the [CFFI guide](cffi.md)); a WASM program runs on WASI and gets none of them. `:32-bit` is never announced. Upstream's own `.asd` cannot load here at all: it ends in `(error "Sorry, your Lisp is not supported")` for an implementation it does not recognize |
| `trivial-garbage` (nickname `tg`) | GC finalizers as honest no-ops: `tg:finalize` registers nothing and returns the object, `tg:cancel-finalization` is a `nil` no-op. `tg:make-weak-hash-table` answers an ORDINARY hash table (`:weakness` and `:weakness-matters` are dropped, every other argument reaches `make-hash-table`) and `tg:hash-table-weakness` answers `nil`: weakness is not observable from within Common Lisp, so the only difference is that the table retains more. `tg:make-weak-pointer`, `tg:weak-pointer-p` and `tg:weak-pointer-value` make the same trade: the object is never collected. No backend exposes GC hooks — and Common Lisp gives finalizers no guarantee of ever running, so a conforming consumer must already work when they never fire. Practical consequence for `dbd-postgres` (its consumer): a leaked prepared statement lives until the connection closes; call `dbi:disconnect` explicitly |
| `cl+ssl` | the CLIENT side of the TLS library every CL HTTP client (dexador, drakma, ...) reaches TLS through, over [`rontolisp:tls-upgrade`](../reference/functions/rontolisp-tls-upgrade.md) — the real cl+ssl is a CFFI binding to OpenSSL and cannot load here. `cl+ssl:make-ssl-client-stream` upgrades an already-connected stream to TLS against its `:hostname` (which is required); `make-context :verify-mode` + `with-global-context` + `ssl-check-verify-p` carry the verify mode, so a client's "insecure" knob (e.g. `dex:*not-verify-ssl*`) reaches the primitive's `:insecure`; `ensure-initialized` is a no-op. What has no backing **signals** instead of being accepted and ignored: client certificates (`:key`/`:certificate`/`:password`, and `use-certificate-chain-file`) and a `:verify-location` CA path — point the `javax.net.ssl.trustStore` system properties at your trust store instead. Runs on the interpreter, the JVM and the WASM `--component` backend (`tls-upgrade` rides `wasi:tls@0.3.0-draft` there — add `-S tls=y` to the run flags; a non-`nil` insecure knob signals, since the draft exposes no verification opt-out); on WASM Preview 1, a native executable included, `make-ssl-client-stream` signals when it runs, so a client whose `https://` branch is never taken still builds |
| `clack-handler-rontolisp` | the [Clack](https://github.com/fukamachi/clack) handler backend: package `clack.handler.rontolisp` exporting `run`/`stop`, bridging the Clack application protocol onto rontolisp's embedded HTTP server. You never load it by hand — `(clack:clackup app :server :rontolisp)` resolves it by name at run time (the system also answers to the dotted spelling `clack.handler.rontolisp` that clack derives from the package name). See the [Clack guide](clack.md) |
| `clack-handler-reactor` | the Clack handler backend for a **host-driven reactor**: a Cloudflare Worker, a browser page, a node or JVM embedding — any host that has already parsed the request and calls an exported function instead of handing the program a socket. Package `clack.handler.reactor` exports `run`/`stop` and, under them, `handle` (an application and a JSON request string in, a JSON response string out) and `dispatch` (the same over the application `clackup` stored). Resolved by `(clack:clackup app :server :reactor)`, the dotted spelling included, exactly like the backend above. See the [Clack guide](clack.md#driving-the-reactor-by-hand-clack-handler-reactor) |

The shims are deliberately thin: they satisfy what the loadable libraries
actually call, not the full upstream APIs.

## What can I actually load?

The real-world libraries below load unmodified today. The **Backends** column says
where each one is verified — "all four" means the interpreter, the JVM, WASM
Preview 1 and `--component`. **Notes** covers what is special about the load and
what does not work.

| Library | Backends | Notes |
|---------|----------|-------|
| [alexandria](https://gitlab.common-lisp.net/alexandria/alexandria) 1.0.1 | all four | The ecosystem's most-depended-on utility library, both packages (`alexandria`/`alexandria-1` and `alexandria-2`), from its real sources. Every library below with dependencies pulls it in. `type=` answers unknown (`nil`, `nil`) for compound type specifiers that `subtypep` cannot decide. `format-symbol`/`ensure-symbol` and `ensure-function` on a **symbol** work on the interpreter only (a compile-backend error, not a wrong answer). `shuffle`/`random-elt`/`gaussian-random` draw each backend's own entropy, so their output is not comparable across backends |
| [split-sequence](https://github.com/sharplispers/split-sequence) v2.0.1 | all four | The whole API on strings and lists, including the second return value (the resume index). Its CLOS-only `extended-sequence.lisp` is gated behind `:if-feature (:or :sbcl :abcl)` and drops out automatically |
| [parse-number](https://github.com/sharplispers/parse-number) v1.8 | all four | The whole API over integers, ratios, floats, radix-prefixed literals (`#xFF`, `#3r12`) and exponent markers; the `invalid-number` condition signals with the intended diagnostics |
| [cl-who](https://edicl.github.io/cl-who/) v1.1.5 | all four | (X)HTML generation macros — `with-html-output(-to-string)` with attributes, nested tags and the local `str`/`esc`/`fmt`/`htm` operators; `:xml` and `:html5` both render correctly. **`:indent` (pretty-printed output) is unsupported**, and the output mode must be switched with **`(setf (html-mode) :html5)`**: cl-who reads it at macro-expansion time, so a runtime `let` on `*html-mode*` is not observed |
| [cl-mustache](https://github.com/kanru/cl-mustache) 0.12.3 | all four | Mustache template renderer, verbatim — `render`/`render*` over string AND file templates, `compile-template` (parse once, render many), `define` (bind a renderer to a name) and `make-context` with `:data`/`:partials`. A context is an alist, a hash table or a chain of them; sections, inverted sections, partials, dynamic partial names (`{{>*name}}`) and lambda sections all render. Its own copy of the **194-case mustache spec suite scores 158/194 on every backend — the identical set SBCL passes**, so the 36 are upstream limits (null interpolation, dotted names pushing a context frame, and the whole 26-case inheritance module, which postdates the 1.1.2 spec cl-mustache targets), and `t/test-api.lisp` is 20/20. A missing partial `signal`s `partial-cant-be-found` offering a `use-value` restart, so an artifact that handles it compiles in EH mode on both WASM backends |
| [assoc-utils](https://github.com/fukamachi/assoc-utils) | all four | Alist utilities, whole API — `aget` (settable), the alist/plist/hash conversions, `remove-from-alist`/`delete-from-alistf`, `with-keys`, `alist-get`, `alist=`, `alistp` |
| [cl-base64](https://github.com/darabi/cl-base64) v3.4 | all four | Base64 over strings, `(unsigned-byte 8)` arrays and integers, with `:columns` wrapping and the `:uri` alphabet; a bad input character signals `bad-base64-character`. That condition's `:input`/`:position`/`:code` slots are readable on the interpreter only — the compiled backends signal a plain condition, caught by the same `handler-case` |
| [md5](https://github.com/pmai/md5) v2.0.4 | all four | MD5 (RFC 1321) — `md5sum-sequence`/`md5sum-string` and the incremental API, matching the RFC test vectors identically on all four backends |
| [chipz](https://github.com/froydnj/chipz) 0.8 | all four | Decompression — `chipz:decompress` for the `gzip`, `zlib` and `deflate` formats (to a fresh vector, into a supplied one, or incrementally through `make-dstate`), plus the CRC32/Adler-32 checksum entry points. The inflate state machine is a `labels` whose transitions store `#'local-function` in a struct slot, and it exits through `catch`/`throw`, so a compiled artifact is always in EH mode on both WASM backends. bzip2 loads with it — `decompress`'s own `typecase` names `bzip2-state` — but is untested here. [`size-report/programs/zlib`](https://github.com/making/rontolisp/tree/develop/size-report/programs/zlib) is built on it |
| [cl-fad](https://edicl.github.io/cl-fad/) 0.7.6 | all four | Portable pathname utilities — `list-directory`, `file-exists-p`/`directory-exists-p`, `walk-directory`, `copy-file`, `delete-directory-and-files`, the `pathname-as-directory`/`-as-file` conversions and `open-temporary`. Its per-implementation arms are replaced with rontolisp operations when the system loads; its load defines the `TEMPORARY-FILES` logical host (`/tmp/` or `$TMPDIR`), whose templates `translate-logical-pathname` maps. `with-output-to-temporary-file` and `with-open-temporary-file` stop at `(pathname stream)`, which a file stream does not answer yet |
| [cl-ppcre](https://github.com/edicl/cl-ppcre) v2.1.2 | all four | Perl-compatible regular expressions from its real sources — `scan`, `scan-to-strings`, `split`, `regex-replace(-all)`, `all-matches`, `count-matches`, the `do-scans`/`do-matches` macros, `register-groups-bind`, `quote-meta-chars`, parse-tree regexes and inline modifiers like `(?i)` |
| [cl-unicode](https://edicl.github.io/cl-unicode/) 0.1.6 (with cl-ppcre-unicode) | all four | The Unicode character database as a library — `general-category`, `script`, `code-block`, `unicode-name`, `character-named`, `property-test`, `has-binary-property`, the case and numeric mappings and the four normalization forms — plus the `cl-ppcre-unicode` resolver that makes `\\p{L}`, `\\p{Nd}` and the other property escapes work in a regex. Three of the eight components cl-unicode names **do not exist in the release**: real ASDF generates them by running a second system that parses the bundled UCD text and writes them next to the sources. rontolisp does that build step itself, deriving the same tables from the same files at load time, so the library needs nothing but `(ql:quickload "cl-unicode")`. The tables are a few MB of data — more constants than one `.class` may name — so they travel as their own printed text in a couple of hundred string literals and are read back with `read-from-string`, and each of the fourteen range tables is built the first time that property is asked for. A compiled artifact is around 5 MB and `(str:title-case "HELLO LISP!")` answers the same on every backend |
| [str](https://github.com/vindarel/cl-str) 0.21 | all four | The string library — `title-case`/`camel-case`/`snake-case`/`kebab-case` and the rest of the case family (over cl-change-case), `split`/`join`/`words`/`lines`, `trim`/`pad`/`shorten`, `starts-with-p`/`ends-with-p`/`containsp`, `replace-all`/`replace-using`, `remove-punctuation` and the `lettersp`/`alphanump`/`digitp` predicates. The predicates are Unicode-aware because they go through cl-ppcre's `\\p{L}` escapes, which is why `str` pulls in cl-unicode and, with it, a few MB of Unicode tables |
| [com.inuoe.jzon](https://github.com/Zulu-Inuoe/jzon) v1.1.4 | all four | JSON parsing and stringification including the README walkthrough — hash-table / vector round-trips, `:key-fn`, the Gray-stream `:stream` writer, `jzon:writer`, CLOS-instance stringification; its dependencies resolve to the built-in shim systems above. Its three numeric leaf components (the eisel-lemire reader and Schubfach printer) are replaced by shims over rontolisp's own float arithmetic — float output is rontolisp's own shortest round-trip decimal, identical on every backend — and an extreme exponent can be a few ulps off when parsing (a decimal exponent of magnitude 22 or less rounds exactly). The usual WASM caveat applies: non-ASCII `\u` escapes |
| [yason](https://github.com/phmarek/yason) 0.8.3 | all four | JSON parser/encoder from its verbatim sources via `(ql:quickload "yason")` — `parse` from a string or stream into hash tables, alists or plists (`:object-as`, `:object-key-fn`, `:json-arrays-as-vectors`, `:json-booleans-as-symbols`, `:json-nulls-as-keyword`), `encode` of hash tables, lists, vectors, strings and numbers, `encode-alist`/`encode-plist` (under a `*symbol-key-encoder*` for symbol keys), and the streaming encoder: `with-output`/`with-output-to-string*` (`:indent t` included), `with-object`/`with-array`, `encode-object-element(s)`/`encode-array-element(s)`, `with-object-element`, and `encode-object` over user `encode-slots progn` methods. Its dependencies are alexandria and the built-in `trivial-gray-streams` |
| [ironclad](https://github.com/sharplispers/ironclad) v0.61 (the digest / HMAC / PBKDF2 / HKDF / SCRAM / RSA slice) | all four | From its real sources, reproducing the published FIPS 180-2, RFC 1321, RFC 4231, RFC 5869 and RFC 7677 vectors — including SCRAM-SHA-256's client proof end to end, the sequence a PostgreSQL client authenticates with. `ironclad` brings SHA-1, MD5 and SHA-224/256/384/512 and the MACs and KDFs over them (`hmac`, `hmac-kdf`, `pbkdf2`, `pbkdf2-hash-password`); the RSA stack is real too — `generate-key-pair`, `sign-message`/`verify-signature` and `encrypt-message`/`decrypt-message`, with and without PSS/OAEP. Every other digest but three loads by its own system name — `ironclad/digest/adler32`, `blake2`, `blake2s`, `crc24`, `crc32`, `groestl`, `jh`, `md2`, `md4`, `ripemd-128`, `ripemd-160`, `sm3`, `streebog`, `tiger` (the 32-bit variant), `tree-hash` and `whirlpool` — and `ironclad/prngs` answers the OS generator. Only that slice loads (its own `.asd` is an executable program, so a bundled replacement declares the slice): **the ciphers, the AEAD modes, the other public-key algorithms (DSA, ElGamal, the elliptic curves, ed25519) and the digests SHA-3, Kupyna and Skein are absent**, and requesting one signals at the call. `prng.lisp` is narrowed to the OS-entropy surface over `rontolisp:random-bytes` — nonces, RSA key generation and the PSS salt are cryptographically strong everywhere, but `:fortuna` and the seed-file operations are gone. PBKDF2 runs on a native kernel on the interpreter — the same bytes, roughly three orders of magnitude faster — so password hashing and SCRAM authentication are not interpreter-bound |
| [uax-15](https://github.com/sabracrolleton/uax-15) v0.1.3 | all four | Unicode normalization (UAX #15) in all four forms from its real sources; **`--system-path` needs three directories** (uax-15, split-sequence, cl-ppcre, joined with `:`). Upstream builds its tables by parsing 2.7 MB of bundled Unicode text at load time (minutes interpreted); rontolisp derives the same tables from the same files at compile/load time and builds each one on first read, leaving every normalization function verbatim — so loading is nearly free and a program that never normalizes pays nothing. One deliberate difference, and it is a fix: `(unicode-letter-p #\A)` answers `T` where the real load answers `NIL` (upstream's loop reads `#+utf-32`). `get-mapping` signals on every backend — it is broken upstream and nothing calls it |
| [quri](https://github.com/fukamachi/quri) v0.7.0 | all four | URI library from its real sources via `(ql:quickload "quri")` — parsing into the scheme-specific structs, the accessors, `render-uri`, `merge-uris`, `uri-query-params`, percent-encoding, the public-suffix API and the address predicates. Its `babel` dependency resolves to the built-in UTF-8 shim, so a non-UTF-8 `:encoding` signals; the effective-TLD tables build on first read from the bundled 152 KB list, so `(load-etld-data OTHER-FILE)` reads that list rather than `OTHER-FILE`. `:lenient` percent-decoding skips a bad escape with a `go` out of a `handler-bind` handler, which the compile backends lower to a non-local exit, so it answers the same on all four. Needs alexandria, split-sequence, cl-utilities and idna on `--system-path` |
| [local-time](https://github.com/dlowe-net/local-time) v1.0.6 | all four | Date/time library from its real sources via `(ql:quickload "local-time")` — `encode-timestamp`/`decode-timestamp`, `now`/`today`, the unix and universal-time conversions, `parse-timestring`, `format-timestring` over every bundled format (ISO 8601, RFC 3339, RFC 1123, asctime, ISO week date) and custom format lists, the comparison family, `timestamp+`/`timestamp-`/`adjust-timestamp`/`timestamp-minimize-part`, the julian-date pair and `print-object`. Its only dependency is the built-in `uiop`. **Real TZif zone files load wherever the host has a filesystem** — `(local-time:define-timezone tokyo #p"/usr/share/zoneinfo/Asia/Tokyo" :load t)` — and the load-time `/etc/localtime` read that seeds `*default-timezone*` works the same way, falling back to `+utc-zone+` where the file cannot be read (which is what the WASM backends do without `--dir`). **`reread-timezone-repository` walks the bundled `zoneinfo/` tree on all four backends** now that `directory` exists, so `find-timezone-by-location-name` resolves `"Asia/Tokyo"` and friends; its default repository no longer comes up `nil` on the compiled backends — the folder folds the load-time `(eval (read-from-string ...))` that asks ASDF for the system's source directory into a literal — but that literal is the directory of the machine that compiled the artifact, so a portable JVM artifact or a WASM build without `--dir` still passes the repository explicitly (`(local-time:reread-timezone-repository :timezone-repository "zoneinfo/")`) |
| [trivia](https://github.com/guicho271828/trivia) (the `trivia.trivial` route) | all four | Optima-compatible pattern matching from its real sources via `(ql:quickload "trivia")` — `match`/`match*`/`ematch` (failure signals `match-error`), constant / variable / `cons` / `list` / `list*` / `vector` patterns, `guard`, `or`/`and`/`not` patterns, `defpattern`, struct patterns (keyword and conc-name shapes), class patterns (keyword slot and `(class name (slot var))` shapes) and `(type spec)` patterns. System `trivia` is mapped to `trivia.trivial` — upstream's own base system for extensions — so clauses run under the `:trivial` optimizer: identical semantics, no balland2006 clause optimization (which would need `iterate` + `type-i`). Its dependencies (alexandria, lisp-namespace, the closer-mop / trivial-cltl2 shims) load with it. Note the interpreter re-expands macros per evaluation, so a hot `match` loop belongs on a compiled backend |
| [sxql](https://github.com/fukamachi/sxql) | all four | SQL generator from its verbatim sources via `(ql:quickload "sxql")` — `sxql:yield` returns the SQL string plus the bind-value list as multiple values, byte-identically on every backend (and identically to SBCL on the same sources): `select` with `from`/`where` (incl. `:and`/`:or`/`:in`/`:like`), `order-by` (`:desc`, `nulls`), `limit`/`offset`, `left-join ... :on`, `insert-into` with `set=`, `update`, `delete-from`, `create-table` with column options (the mito `deftable` shape), `drop-table` and `alter-table`. Its dependencies (trivia via the `trivia.trivial` route, alexandria, cl-package-locks — the last a no-op-shaped lock library) load with it. Like every macro-heavy library, hot query construction belongs on a compiled backend (the interpreter re-expands macros per evaluation). The [O/R mapping guide](mito.md) walks through `yield` and the statement builders |
| [esrap](https://github.com/scymtym/esrap) 0.19 | all four | Packrat / PEG parser from its verbatim sources via `(ql:quickload "esrap")` — `esrap:parse` over an inline expression or a named rule, `defrule` with `:lambda` / `:destructure` / `:text` transforms, `add-rule` / `make-instance 'esrap:rule`, case-insensitive `(~ "lit")` terminals, `and` / `or` / `not` / `*` / `+` / `?` sequencing, semantic predicates (`(oddp decimal)`), `:junk-allowed`, and the accurate parse-error report (`esrap:esrap-parse-error`, whose text is byte-identical to SBCL's apart from SBCL's non-standard Unicode character NAMES). The parser is pure computation, so **Preview 1 WASM is in** — no sockets, no extra flags needed. Its dependencies (alexandria, trivial-with-current-source-form) load with it. `esrap:trace-rule` needs `break`, which does not exist here, and the swank indentation hook needs `set`; both are dead unless called |
| [postmodern](https://github.com/marijnh/Postmodern) v1.33.12 (the MOP build) | interpreter, JVM, WASM component | PostgreSQL stack — s-sql included — from its verbatim upstream sources via `(ql:quickload "postmodern")`: `with-connection`/`connect` and the pool, `query`/`execute` over S-SQL forms or strings in every result style, `doquery`, prepared statements with the `:reconnect`/`reset-prepared-statement` restarts, transactions and savepoints, `execute-file`, `deftable`, and `:postmodern-thread-safe` ON so its locks really serialize. The **DAO layer is in**: the build takes `:postmodern-use-mop` ON, so `table.lisp` loads verbatim over the static metaobject subset — `(defclass ... (:metaclass pomo:dao-class))` with `:col-type`/`:keys`/`:table-name`, `dao-table-definition`, `deftable`'s `!dao-def`, `insert-dao`/`get-dao`/`update-dao`/`upsert-dao`/`delete-dao`/`save-dao`/`select-dao`/`query-dao` and `make-dao`. The metaclass protocol runs at DEFINITION time, so DAO classes must be top-level `defclass` forms with literal options (classes built from runtime data signal), and `finalize-inheritance` runs eagerly at class definition rather than at first use — definition errors surface earlier, results are unchanged. Connecting needs cl-postgres' socket layer, so **Preview 1 WASM is out**; a `--component` run additionally needs `-S inherit-network=y`. The s-sql layer alone (`(ql:quickload "s-sql")`) opens no sockets and renders identical SQL on all four backends |
| [dexador](https://github.com/fukamachi/dexador) 0.9.15 | interpreter, JVM, WASM component, native executable (HTTP); WASM Preview 1 compiles | The HTTP client from its verbatim sources via `(ql:quickload "dexador")`, over the built-in `usocket` and `cl+ssl` shims — covered by the [HTTP client guide](dexador.md). `get`/`post`/`head`/`put`/`patch`/`delete` with the body, status and headers as three values, form, JSON and multipart bodies, redirects, gzip, cookie jars, the keep-alive pool, `:want-stream` and `:read-timeout`. `https://` on the interpreter, the JVM and the WASM component; a native executable signals at an `https://` request |
| [clack](https://github.com/fukamachi/clack) v2.1.0 (with [lack](https://github.com/fukamachi/lack)) | interpreter, JVM, WASM component | Web application environment from its verbatim upstream sources via `(ql:quickload "clack")`, served by the built-in `clack-handler-rontolisp` backend — see the [Clack guide](clack.md). The lack side loads too: `lack:builder`, `lack-util`'s `generate-random-id` (over the ironclad slice) and the backtrace middleware, which `clackup`'s default `:use-default-middlewares t` exercises end to end. `clackup`'s default `:use-thread t` runs the acceptor on a real thread ([`rontolisp:make-thread`](../reference/functions/rontolisp-make-thread.md)) on the interpreter and the JVM; the WASM component serves under `wasmtime serve` instead (the host owns the socket). Preview 1 WASM has no incoming TCP by design, so `clackup` signals at call time there |
| [tiny-routes](https://github.com/jeko2000/tiny-routes) v0.1.1 | all four | A routing layer for Clack applications, from its verbatim sources via `(ql:quickload "tiny-routes")` — the piece between `clack:clackup` and an application with routes. `define-get`/`define-post`/`define-put`/`define-delete`/`define-any`/`define-route` and `define-routes`, the `:id`-style path template (and a regex one with `:regex t`) over cl-ppcre, `path-parameter`, `with-request`/`with-path-parameters`, the `pipe` middleware combinator with `wrap-request-body` (the Clack `:raw-body` stream), `wrap-query-parameters`, `wrap-request-predicate`/`-mapper`, the response wrappers and the whole `ok`/`created`/`not-found`/… constructor set. Its companion system `tiny-routes-middleware-cookie` loads too (`parse-cookie-header`, `write-set-cookie-header`, `wrap-request-cookies`, `wrap-response-cookies`), pulling in cl-cookie, quri, local-time and proc-parse. Routing itself is pure computation, so **all four backends are in**; SERVING the routes needs `clackup`, which rules Preview 1 out — see the [Clack guide](clack.md). Its only dependency is cl-ppcre, so `--system-path` needs two directories when you load it from disk. The test system needs fiveam, which does not load. For a size-constrained compiled module there is a ppcre-free **opt-in**, `tiny-routes/lite` — the subsection right below |
| [ningle](https://github.com/fukamachi/ningle) v0.3.0 | all four | The "super micro framework" over Clack, from its verbatim sources via `(ql:quickload "ningle")` — the second routing layer here, and a genuinely different model from tiny-routes rather than another spelling. The application is a CLOS OBJECT (`(make-instance 'ningle:app)`, a `lack-component`), every route is a `setf` (`(setf (ningle:route app "/x") controller)`), a controller receives the matched PARAMETERS rather than the environment, and a controller that is not a function is answered as the response body. Path templates with `:name` tokens and `*` splats, `:regexp t` routes, `:method`, `:accept` content negotiation and user-defined requirements (`(setf (ningle:requirement app :key) fn)`) — a route can therefore be selected by something that is not the path at all — plus the `ningle:*request*`/`*response*`/`*session*` specials, `ningle:context` and `with-context-variables`, `ningle:next-route`, and `ningle:not-found`, the overridable 404 method. Its router [myway](https://github.com/fukamachi/myway) and myway's `map-set` load with it, as does the whole lack request chain it reads every request through (http-body, fast-http, smart-buffer, circular-streams, quri, yason, trivial-mimes) — which is why a compiled ningle module is an order of magnitude larger than the same routes through tiny-routes, and there is **no size opt-in** to offer: myway compiles every rule to a cl-ppcre scanner, so the regex engine is genuinely reachable. Routing itself is pure computation, so **all four backends are in**; SERVING the routes needs `clackup`, which rules Preview 1 out — see the [Clack guide](clack.md) |
| [hunchentoot](https://edicl.github.io/hunchentoot/) 1.3.1 (with [easy-routes](https://github.com/mmontone/easy-routes)) | interpreter, JVM, WASM component, native executable | The web server from its verbatim sources via `(ql:quickload "hunchentoot")` — `easy-acceptor`, `define-easy-handler`, `start` and `stop`. The interpreter and the JVM give each connection a thread of its own. A WASM component (`wasmtime run -S inherit-network=y -S tls=y`) and a native executable run one thread: `start` serves there, one connection after another, until a handler calls `stop`. `:read-timeout` is the read deadline of a connection; `:write-timeout` sets nothing. easy-routes is verified on the interpreter and the JVM. `toot`, a smaller server made from hunchentoot, serves in the same way |
| [cl-dbi](https://github.com/fukamachi/cl-dbi) 0.11.1 (`dbd-postgres` only) | interpreter, JVM, WASM component | Database-independent interface from its verbatim sources via `(ql:quickload "dbd-postgres")`: `dbi:connect` (the driver resolves over the already-loaded system — a compiled program must contain the `ql:quickload` itself, since it cannot load a system at run time), `dbi:do-sql`, `dbi:prepare`/`execute`/`fetch`/`fetch-all`, `dbi:with-transaction` (commit and rollback), `dbi:connect-cached` and `dbi:disconnect`. The `:mysql` and `:sqlite3` drivers need FFI and are absent. On the thread-capable backends the connection cache is per-thread (`cache/thread.lisp` over the `bt2` shim's real locks and [`rontolisp:current-thread`](../reference/functions/rontolisp-current-thread.md)); the single-threaded WASM backends use upstream's own threadless cache. Its `trivial-garbage` dependency resolves to the no-op finalizer shim above, so call `dbi:disconnect` explicitly. Same socket constraints as postmodern: Preview 1 WASM is out, a component needs `-S inherit-network=y` |
| [mito](https://github.com/fukamachi/mito) 0.2.0 | interpreter, JVM, WASM component | O/R mapper from its verbatim sources via `(ql:quickload "mito")` — the **full** system (`mito-core` + `mito-migration` + `lack-middleware-mito`), covered by the [O/R mapping guide](mito.md). The DAO layer: `connect-toplevel`/`disconnect-toplevel`, `deftable` (the `dao-table-class` metaclass over the static metaobject protocol — auto-pk `:serial` and `:uuid`, `record-timestamps-mixin`'s `created-at`/`updated-at`), `table-definition`, `ensure-table-exists`, `create-dao`/`insert-dao`/`save-dao`/`delete-dao`, `find-dao`, `select-dao` with sxql clauses, `object-id`, `retrieve-by-sql` and `execute-sql`. The migration layer: `migration-expressions` and `migrate-table` diff a class against the live schema on all three backends, while `generate-migrations` / `migrate` over migration FILES are interpreter + JVM (the WASM backends import no directory-creation or file-removal call, so they signal at the call); `migrate` re-reads the generated `.sql` with esrap, and the advisory lock rides a CRC32-only slice of chipz. PostgreSQL only (`dbd-postgres`, which must be quickloaded explicitly); like every metaclass consumer, `deftable` forms must be top level with literal options. Known gap, in the guide: the `:conc-name` accessors are not generated (`slot-value` works). Two shapes fail identically on SBCL and are upstream defects, not gaps: a bare `:references` without a `:col-type`, and adding a NOT NULL column with an `:initform`. The uuid dependency loads (its v1/v4 generation draws the backend's own entropy) and `dissect`'s stack introspection is the no-op interface. Same socket constraints as cl-dbi: Preview 1 WASM is out, a component needs `-S inherit-network=y` |
| [rove](https://github.com/fukamachi/rove) v0.10.0 | all four | Testing framework from its verbatim sources via `(ql:quickload "rove")`, covered by the [testing guide](testing.md) — `deftest`/`testing`/`ok`/`ng`/`signals`/`outputs`/`expands`/`pass`/`fail`/`skip`/`failing`/`setup`/`teardown`/`defhook`/`diag` with the `:spec` (default) and `:dot` reporters, and every entry point: `rove:run` over a `:package-inferred-system` or a plain `defsystem` test system, `run-test`/`run-tests`, and `run-suite` at the end of a test file. A test body that signals becomes a recorded failure instead of ending the run (on the WASM backends a raw trap — `(car 1)`, `(/ 1 0)` — still ends it), and `rontolisp test TARGET` (or `(uiop:quit (if (rove:run ...) 0 1))` inside your own runner) turns the result into a CI exit code on every backend. Its dissect dependency loads from its real sources with the stack introspection empty, so failure reports carry no backtraces, and assertion descriptions print symbols package-qualified where SBCL prints them bare — details and the run commands are in the guide |
| [prove](https://github.com/fukamachi/prove) (Quicklisp 2020-02-18) | all four | Testing framework from its verbatim sources: `(asdf:test-system :prove-test)` runs prove's own suite through its `:test-file` component class and prints what SBCL prints, and `proc-parse-test`, `xsubseq-test`, `myway-test` and the like run the same way |
| [jose](https://github.com/fukamachi/jose) | all four | JSON Object Signing and Encryption (JWS/JWT) from its verbatim sources via `(ql:quickload "jose")` — `encode`/`decode`/`inspect-token` over HS256/384/512, RS256/384/512, PS256/384/512 and the unsecured `none`, with the registered claim checks (`iat`/`nbf`/`exp`/`jti`, plus the `:issuer`/`:audience`/`:subject` keywords). The tokens are byte-identical to SBCL's on the same sources and to Python's `hmac`/`hashlib` — the HS256 one is the token jose's own README publishes. RSA keys are ironclad objects, so `ironclad:generate-key-pair :rsa` (or any parser that produces one) supplies them; PS512 needs a modulus of at least 1040 bits, which is ironclad's own assertion, not a limit here. An expired `exp`, an `nbf` in the future and a failed signature all signal through `cerror`, so a `handler-bind` that `continue`s decodes anyway — and any program handling them compiles in EH mode on both WASM backends. Upstream's own `jose/tests/jwt` suite runs green under `rontolisp test` on all four backends; its `jose/tests/jws` sibling runs nowhere, on any implementation — it `(:use #:pem)`, and `pem` is not in the Quicklisp distribution. Loading from vendored sources instead of the Quicklisp cache needs **eight directories** in `--system-path`: jose, cl-json, ironclad, cl-base64, split-sequence, assoc-utils, alexandria and trivial-utf-8 |
| [cffi](https://cffi.common-lisp.dev/) | interpreter, JVM | The Common Foreign Function Interface — the library every C binding in the ecosystem is written against — from its verbatim sources via `(ql:quickload "cffi")`, covered by the [C libraries guide](cffi.md). `defcfun`, `foreign-funcall` (variadic included), `define-foreign-library`/`use-foreign-library`, `with-foreign-object` + `mem-ref`/`mem-aref`, `defctype`, `defcstruct` + `foreign-slot-value`, `defcallback`, `defcvar` and the whole foreign-string family all work; structures **by value** work with no `cffi-libffi`, because the foreign function API lays them out itself. What rontolisp supplies is the `cffi-sys` backend, a replacement `cffi.asd` and a substitute for `src/strings.lisp`; the other eleven files are upstream's, byte for byte. A binding that grovels (`cffi-grovel`) runs the machine's own C compiler and is refused, naming it, where there is none ([Grovelling](cffi.md#grovelling)); `cffi-libffi` is **refused with the reason** rather than half-loaded. Runs under `java -jar`, in the native binary (against a registered call-shape grid; an outlying shape signals the one metadata entry that would register it) and in a compiled `.class`/`.jar`, which carry the binding beside the class; neither WASM backend has a foreign function API at all, so those refuse to compile it, permanently |
| [uffi](http://uffi.b9.com/) | interpreter, JVM | `(ql:quickload "uffi")` loads `cffi-uffi-compat`, the same API and package over cffi, as cffi's own `uffi-compat/uffi.asd` does; upstream's sources are not read. Backends as for cffi |
| [clsql](http://clsql.kpe.io/) 6.4 | all four (the core); interpreter, JVM (`clsql-sqlite3`, `clsql-postgresql-socket3`) | The SQL interface from its real sources via `(ql:quickload "clsql")`, over `closer-mop` where the release names one MOP package per implementation: `connect`, `query`, `select`, `execute-command`, transactions, the `[...]` reader syntax in a source file, and view classes (`def-view-class`, `create-view-from-class`, `update-records-from-instance`, `select` of a class, join slots) with the SQL SBCL generates. A database type needs a backend: `clsql-sqlite3` loads the system's `libsqlite3.so`, and `clsql-postgresql-socket3` talks to the server over cl-postgres. `~/.clsql-init.lisp` is not read, and a database cache warns `UNSAFE!` at first use, since hash tables here are not weak |
| [with-user-abort](https://github.com/compufox/with-user-abort) 0.1 | all four | Its `user-abort` condition derives from [`rontolisp:interactive-interrupt`](../reference/functions/rontolisp.md), which replaces the library's per-implementation arm. A real Ctrl-C reaches the handlers on the interpreter and the JVM; a WebAssembly program ends at it without running them |
| [vom](https://github.com/orthecreedence/vom) 0.1.4 | all four | A small logging library from its verbatim sources via `(ql:quickload "vom")` — `config`, the level macros, `*log-stream*`, `*time-formatter*` |
| [atomics](https://github.com/Shinmera/atomics) 1.0.0 | all four | Compare-and-swap with a rontolisp arm over its verbatim source. On the interpreter and the JVM `cas` on a `car` or `cdr` is a real compare-and-swap; any other place (`svref`, `slot-value`, a structure accessor, a special variable) compares and stores under one lock, so it is atomic against other `cas` calls and not against a plain `setf` of the same place. `atomic-incf`, `atomic-decf`, `atomic-push`, `atomic-pop` and `atomic-update` retry over it. The WASM backends are single-threaded, so there it is a plain compare and store |
| [fset](https://github.com/slburson/fset) 2.2.0 | all four | Functional sets, maps, seqs, bags and tuples from its verbatim sources via `(ql:quickload "fset")`, with their printed forms. `with-lock`'s `:wait? nil` waits for the lock instead of moving on, which only delays a tuple's key reordering |
| [sento](https://github.com/mdbergmann/cl-gserver) 3.4.2 | interpreter, JVM | Actors, agents, futures and routers from its verbatim sources via `(ql:quickload "sento")`. It compiles to a `.wasm` too, where `asys:make-actor-system` signals: its dispatchers are threads |
| [clingon](https://github.com/dnaeon/clingon) 0.5.0 | all four | Command-line parsing — `make-command`, `make-option`, `parse-command-line`, `print-usage`, `getopt`, `run` — over with-user-abort, so on the interpreter Ctrl-C prints `Received SIGINT, exiting.` and exits 130 |
| [deploy](https://shinmera.com/docs/deploy/) 3.0.0 | builds on the interpreter; its executables run as a JVM jar, a module and natively | `asdf:make` of a `deploy-op` system: the build-time hooks run on the interpreter, the boot and quit hooks in the executable, and `deploy:data-directory` is the executable's directory. See [Build an Executable from an ASDF System](../compiling/asdf-programs.md#deploy) |
| [cl-reexport](https://github.com/takagi/cl-reexport) | all four | `reexport-from` with a literal package and literal `:include` / `:exclude` makes the names readable for the forms after it. On the compile paths a computed package or list is an ordinary call that changes nothing, since a compiled program's packages are fixed |
| [iterate](https://gitlab.common-lisp.net/iterate/iterate) 1.6.0 | all four | Jonathan Amsterdam's iteration DSL from its verbatim sources via `(ql:quickload "iterate")` — `iter`/`iterate` with the numeric driver (`from`/`to`/`downto`/`below`/`by`), the sequence drivers (`in`, `on`, `in-string`, `in-vector`, `in-hashtable`), the accumulators (`collect`/`collecting` with and without `into`, `sum`, `multiply`, `maximize`, `minimize`, `counting`, `always`, `thereis`, `appending`, `reducing`) and the control clauses (`repeat`, `with`, `while`, `until`, `if-first-time`, `finally`), plus a nested `iter` feeding a named outer one through `(in outer ...)`. It is a macro over pure computation with no dependencies, so **all four backends are in**. Clause heads are ordinary symbols, so `(use-package :iterate)` — not the `iterate:` prefix — is what makes them recognizable, exactly as on SBCL |
| [contextl](https://github.com/pcostanza/contextl) (Quicklisp 2024-10-12) | all four | Context-oriented programming from its verbatim sources via `(ql:quickload "contextl")`, layer GC included, in `contextl-user` or `contextl` — `deflayer` (superlayers included), `define-layered-function`/`define-layered-method` with `:in` a layer, qualifiers and `call-next-method`, `with-active-layers`/`with-inactive-layers`, `ensure-active-layer`, `active-layers`, `layer-active-p`, `adjoin-layer-using-class`/`remove-layer-using-class` methods on a `standard-layer-class` subclass, `deflayer` slots, which contextl makes class-allocated (read through `find-layer`, as its grouped layers do), special slots of a `special-class` with `dletf`/`dreletf` and captured dynamic environments, the layer caches a later `define-layered-method` on `adjoin-layer-using-class`/`remove-layer-using-class` clears (the `defmethod` reaches [`add-method`](../reference/functions/add-method.md)), singleton classes and layers redefined with and without `:reinitialize t` slots, `layer-makunbound`, `define-layered-class`'s layered accessors, a class defined again `:in` a layer (a partial class, which may add superclasses and slots), `:layered` slots read through `slot-value-using-layer`, and a special slot a later definition gives existing instances. Each activation makes an anonymous layer class at run time (see [`defclass`](../reference/special-forms/defclass.md)). Redefining a class to make an existing instance's slot special works on the interpreter; on the compilation path an `eval`'d redefinition defines no class |
| [array-operations](https://lisp-stat.dev/docs/manuals/array-operations) 1.2.1 | all four | The Lisp-Stat array library from its verbatim sources via `(ql:quickload "array-operations")` — `aops:generate`/`generate*`, `zeros`/`ones`/`rand`/`randn`/`linspace` and their `*`/`!` variants, `dims`/`size`/`rank`/`nrow`/`ncol`, `reshape`/`flatten`/`displace`/`subvec`/`sub`/`partition`/`split`/`combine`, `permute`/`each`/`margin`/`recycle`/`outer`/`turn`/`vectorize`, `most`/`best`/`argmax`/`argmin`/`vectorize-reduce` and the `each-index`/`sum-index`/`reduce-index` macros. It loads over let-plus and anaphora, which come with it. Two gaps are left, both in rontolisp and neither specific to this library: there is no rank-0 array, so `(aops:dims 1)` — `as-array` of a scalar — errors and `stack-rows`/`stack-cols` cannot take a scalar argument; and `type-of` answers `t` for an array rather than `(simple-array single-float (4))`, so code that inspects an array's type specifier sees less than it would on SBCL |
| [cl-csv](https://github.com/AccelerationNet/cl-csv) 1.0.7 | all four | CSV reading and writing from its verbatim sources via `(ql:quickload "cl-csv")` — `read-csv` and `write-csv` (quoted fields included) print what SBCL prints. Its `.asd` opens with a `defpackage` guarded by `find-package`, which loads because a `.asd` runs as Lisp. The compile paths read its `cl-interpol` dependency's source with the readtable named-readtables installs at compile time ([readtables](readtables.md)) |
| [McCLIM](https://mcclim.common-lisp.dev/) (Quicklisp 2026-01-01) | interpreter | The CLIM 2 implementation from its verbatim sources via `(ql:quickload "clim")` — presentation types, `present-to-string`, `accept-from-string`, command tables, `define-application-frame`, regions, transformations and text styles, and Drei's buffers and Lisp syntax answer what SBCL answers. Nothing that needs a display server was run |
| [arnesi](https://github.com/AccelerationNet/arnesi) (Quicklisp 2025-06-22) | interpreter | Utilities from its verbatim sources via `(ql:quickload "arnesi")` — its `wrapping-standard` method combination, `with-call/cc`, `defun/cc` and `defmethod/cc` answer what SBCL answers. It warns that it has no MOP portability layer for this implementation |
| [djula](https://github.com/mmontone/djula) (Quicklisp 2026-01-01) | interpreter | Django-style templates from its verbatim sources via `(ql:quickload "djula")` — `{{ }}`, filters, `{% for %}` and `{% if %}` render what SBCL renders |
| [serapeum](https://github.com/ruricolist/serapeum) (Quicklisp 2026-01-01) | interpreter | Utilities from its verbatim sources via `(ql:quickload "serapeum")` — its `standard/context` method combination, sequences, hash tables, `nlet`, `op`, `~>`, `string-case`, `defunion` and `match-of` answer what SBCL answers |
| [function-cache](https://github.com/AccelerationNet/function-cache) 1.0.3 | all four | Memoized functions from its verbatim sources via `(ql:quickload "function-cache")` — `defcached` computes once per argument list. Same `.asd` header as cl-csv |
| [parenscript](https://parenscript.common-lisp.dev/) (Quicklisp 2025-06-22) | all four | Lisp-to-JavaScript translation from its verbatim sources via `(ql:quickload "parenscript")` — `ps`/`ps*` print the JavaScript SBCL prints, `chain`/`@`/`create`/`while` and the DOM symbol packages included |
| [jonathan](https://github.com/Rudolph-Miller/jonathan) 0.1 | all four | JSON encoding and decoding from its verbatim sources via `(ql:quickload "jonathan")` — `to-json` and `parse` (plist, alist and hash-table results) print what SBCL prints, but for the last digits of a decimal fraction: it scales them by a single-float power of ten, and every float is a double here (`2.5` reads as `2.5000000074505806`) |
| [40ants-doc](https://github.com/40ants/doc) (Quicklisp 2026-01-01) | interpreter | Documentation sections from its verbatim sources via `(ql:quickload "40ants-doc")` — `defsection` and `section-title` answer what SBCL answers, and pythonic-string-reader's `"""..."""` strings read under `in-readtable`. The compile paths stop in serapeum (`internal-definitions.lisp`) |
| [petalisp](https://github.com/marcoheisig/Petalisp) (Quicklisp 2026-01-01) | interpreter | Lazy, parallel array programming from its verbatim sources via `(ql:quickload "petalisp")` — `lazy`, `lazy-reshape`, `lazy-fuse`, `lazy-overwrite`, `lazy-reduce`, `lazy-sort`, `lazy-multiple-value`, `transform` and `compute` answer what SBCL answers, computed by petalisp's own native backend over its worker threads, which are virtual threads here. Its buffers are ordinary Lisp vectors read element by element rather than static vectors handed around by address, so the `static-vectors` dependency is dropped. The compile paths stop: a compiled program cannot compile the kernels the backend generates as it runs, since they use petalisp's own macros, and a `.wasm` refuses its cffi dependency |

### The size opt-in: `tiny-routes/lite`

`(ql:quickload "tiny-routes/lite")` loads the same tiny-routes tree with one
component substituted — `path-template.lisp`, whose matcher upstream is a
cl-ppcre scanner — and the `:cl-ppcre` dependency dropped with it. It exists
because routing keeps the regex engine **live**: a route template compiles to
a scanner when the route is *built*, so in a compiled module no amount of
tree-shaking can remove cl-ppcre, and on a size-limited target that is most of
the module — the
[routed Worker example](https://github.com/making/rontolisp/tree/develop/examples/cloudflare-workers/httpbin-tiny-routes)
measures 974,530 B raw with the full system and 408,448 B with the lite
one, same routes, same answers, request for request.

The substitution never changes what a template *matches* — it matches
identically to the full system, or it refuses loudly when the route is built:

- **Accepted**: templates made of literal characters and `:name` tokens — a
  token is `:` followed by a letter or `_`, continuing over letters, digits,
  `_` and `-`, anywhere in the template: `/users/:id`, `/files/v:version`,
  `/pair/:a/:b`. Within this subset the lite matcher reproduces the full
  system's semantics exactly, greedy backtracking and upstream's greedy
  token-*name* scan included (in `/a/:x-:y` the first token is named `x-`);
  the two engines are pinned template-for-template by the test suite.
- **Refused at route-build time**, with an error naming the escape: a
  template containing any regex metacharacter — `.` `\` `[` `]` `(` `)`
  `{` `}` `|` `^` `$` `*` `+` `?` — and every `:regex t` template. (A
  template with no `:name` token is never a regex upstream either — it is
  compared with `string=` — so metacharacters there are fine on both
  systems.)

Plain `(ql:quickload "tiny-routes")` is untouched — the verbatim library,
cl-ppcre included — and the two systems refuse to load into one program,
in either order (whichever loaded last would silently redefine the matcher).
`tiny-routes/lite` is not in the Quicklisp index; the name downloads the
tiny-routes release and resolves against its `.asd`.

cl-ppcre's load drove the widest feature batch so far — local
`(declare (special ...))`, CLOS slot accessors as generics,
`initialize-instance :after`, `&environment` + `get-setf-expansion`, `psetf`,
`(setf (subseq ...))`, `subst`/`search`/`copy-tree` and the
descending/case-insensitive character comparisons.

uax-15's load drove the second widest: compile-time folding of the ASDF/UIOP
pathname primitives, inlining a bundled data file read with `with-open-file`
into the artifact, a per-clause rewrite of the `LOOP` macro, and the UTF-8 byte
model behind WASM GC strings.

alexandria's is the batch every other library inherits, because everything above
that has dependencies depends on it: `&whole` in `defmacro`/`destructuring-bind`,
a destructuring pattern after `&rest`/`&body` (`if-let`), `lambda-list-keywords`,
`do-external-symbols`, `intern` with a package designator, the hash-table
introspection readers (`hash-table-test`/`-size`/`-rehash-size`/`-rehash-threshold`),
`mismatch`, `arrayp`, `with-open-stream` and `#'open` as a first-class value —
plus, for `mappend`, `#'mapcar` as a value over more than one list.

Runnable demos for sixteen of them — with the per-backend commands and
expected output — live in
[`examples/asdf/`](https://github.com/making/rontolisp/tree/develop/examples/asdf).

A library qualifies today roughly when it stays inside: plain
`defun`/`defmacro`/`defpackage` code, `loop`, `multiple-value-bind` over
`values`-tailed functions, `check-type`/`etypecase` with the supported type
specifiers, declarations (parsed no-ops, `deftype` included), the CLOS static
subset (`defclass`/`defgeneric`/`defmethod`/`make-instance`/`slot-value` with
single dispatch, plus `(defun (setf name) ...)` setf functions), the condition and
restart system (`define-condition`/`handler-case`/`handler-bind`/`restart-case`/
`invoke-restart`), `return-from`, and dynamic (special) variable binding (`let`/`let*` over a `defvar`
special). Libraries built on the full metaobject protocol or the interactive
debugger (`break`, `*debugger-hook*`) do not load yet (see
[Unsupported CL Features](missing-features.md)). For anything else, the
practical use is structuring **your own** multi-file rontolisp projects —
with `.asd` files that real ASDF can read too.
