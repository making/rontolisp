# JVM run-time lowering: a host class compiles each lowering verb into a fragment linked against itself

**Invariant: a Clojure program whose run-time code reaches a lowering verb over computed
arguments (`ClojureRunTime.ENTRIES`: `eval`, a computed `resolve` / `require` /
`load-string` ...; "What opens a program") compiles to a HOST class that carries its
program's image and the compiler. Its first verb
reads and lowers the program again from the image, from where the compile's open passes
began -- the same decisions, so the same names ("The first verb's read") -- and each verb's lowered forms compile into a FRAGMENT class defined into the host's
package through the host's own lookup, linked against the host and the fragments before
it: functions by name, globals and run-time state through the host's fields, function
values routed by id; a defn a fragment redefines through its cell ("Redefinition").**
clojure-spec `the-interpreter-lowers-at-run-time` runs on the JVM
leg as `-o App.class` / `-o app.jar` with nothing else on the class path (2026-10-30).
Wasm refuses by name (`.kb/clojure-frontend.md`, "Lowering at run time").

Trap: one such case makes a whole concatenated corpus a host, which then checks only
host-mode output (no arm stripping, raw globals, non-threads specials or tree shaking).
Such a case is marked `host:`; the JVM leg runs the marked cases as one host program of
their own and refuses a corpus class that has `_rtImage`. Measured 2026-10-30: five
clojure-spec cases were marked -- the run-time lowering case and four naming a verb in a
macro body, a helper or a value. Once the decision became reachability (below),
`ns-map-answers-interns-refers-and-core-vars` turned out a host through its top-level
`(ns-map 'user)`, not its macro body, and is back in the corpus; the two whose macro
bodies `eval` / `resolve` each lower alone as ordinary classes but stay marked, because
the corpus expands at run time and so reaches every macro body; `ns-map` as a value stays
a host.

## What opens a program

`ClojureLowering.lowerWhole` asks `ClojureRunTime.reachesAny` of each closed pass, for the
interpreter and the JVM alike: the top-level forms (a `progn`'s members) run, and a `defun`
runs where a form that runs names it -- the library calls none the lowering defines but the
ex-info, protocol and hierarchy runtimes', which reach no verb. A macro's expander sits in
the note behind its `defmacro` and, only for a run-time expansion (`macroRuntime`: every
expander, a head computed as it runs may name any macro) or a read of the macro's var
(`macroRootRuntime` over `macroRootsRead`: those macros' alone), in `C%MACRO-EXPANDER`; so
a verb only a macro body or a helper only macro bodies call names opens nothing otherwise
(compile-if, defconversion, tools.reader's `resolve-symbol`). No use either: the
statements handing a root to a table that never calls it (`ROOT_NOTES`: a macro's noted
expander, a redefinition's validate-and-notify -- a watch meets a root only through the
var, whose object names it -- and a fn's class name), and a core var a namespace's mapping
lists (`mappedCoreVars`, by identity). Weighed 2026-10-30:

- A verb the program takes as a value or as a var (`(map eval xs)`, `(= ns-map ns-map)`,
  `(resolve 'eval)`) opens: the value may be called over arguments only the lowering
  answers, and refusing would turn programs the JVM runs into refusals.
- A run-time expansion reaches every macro body, so it opens beside any body naming a
  verb: a run-time expansion of `compile-if` keeps answering on the interpreter and the
  JVM, and only a program both expanding at run time (or taking such a macro's var) and
  defining such a macro pays.
- A mapping's core vars hold the verbs' values (`eval`, `require`, `ns-map` ...): counted,
  every `ns-map` the program runs (and `ns-publics` / `ns-interns` of `clojure.core`)
  carried the compiler, for a path -- a verb taken out of the mapping and called over
  computed arguments -- that refuses instead (all four backends).

**A closed pass stops where its program turns out open** (`ClojureRunTime.Reach`, the walk
of `reachesAny` fed the forms as they join the program: a loaded namespace's definitions and
init, a top-level datum's forms). The forms so far run in the whole program too, so the
answer only turns true, and what the pass would lower from there on the open pass lowers
again. The stop (`ClojureLowering.reopenWhereReached`) is taken between two namespaces or
top-level datums, never under a macro body's evaluation (`ClojureMacroEvaluator.evaluating`:
the body could catch it, and the image would be left half way); the misses so far seed the
open pass, which finds the rest, and walks, guards and binders are the open shape's anyway.
Measured 2026-12-25 on core.async's one-line probe (`.kb/clojure-frontend.md`, "core.async
and tools.analyzer.jvm (g87)"): the closed pass 81.7 s -> 4.9 s of the lowering thread's CPU,
stopping once tools.reader, whose `read-eval` calls `eval`, is whole.

Pins: `ClojureLoweringTest#evalAndResolveRefuseWhatTheyCannotTake`,
`#aClosedPassStopsWhereItsProgramTurnsOutOpen`, clojure-spec
`ns-map-answers-interns-refers-and-core-vars` in the JVM leg's corpus.

## Compile time: the host

- `CompileFrontend.run`: Clojure on a JVM target reads through
  `eval/ClojureProgramLowering` (the run-time half reads through the same class) over a
  recording loader (`cli/RunTimeImage.Recording`): every file read, existence answer and
  listing joins the image, so the run-time read decides as this one did wherever the class
  runs; so do the decisions its open passes began from (`ClojureWholeDecisions`, "The first
  verb's read"). A program keeping its lowering sets `Loaded.lowersAtRunTime`:
  - `ClojureLibrary.process(..., lowersAtRunTime)`: the whole library, unstripped (host arms
    and every family -- a value a fragment makes may meet any arm), the refusing
    `%clojure-lower-at-run-time` stood in by the hand-off (`HOST_LOWERING`) and the
    transport appended (`HOST_TRANSPORT`).
  - The lowering (`ClojureLowering.carriesRuntimes`: open and a compiled target) emits the
    ex-info, hierarchy, protocol, STM and macro runtimes up front: the class's library links
    what it calls when it is compiled. Measured: without it a fragment-made `ex-info`
    printed by the host printed as a raw `C%E-EXCEPTION` condition. An open program always
    defines `*ns*` (the hand-off reads it).
- `JvmLispCompiler` host mode (`Builder.runTimeImage`): `_rtImage` / `_rtLink` (the image and
  the `JvmLinkage.Table`, chunked past one `ldc`), `_lowerAtRunTime` (hands
  `MethodHandles.lookup()` to `cli/JvmRunTimeLowering.lower`, a class named, never
  imported), `_foreignApply` over `_foreign` (a `MethodHandle` the run-time half installs).
  Every member package access (`JvmClassSplitter.write(..., packageAccess)`, which also keeps
  every field); every program defun a shake root; the apply tier forced; threads mode forced
  (every special has its `_d$` ThreadLocal: a fragment may bind any of them) and raw globals
  off (one storage protocol a fragment can follow).
- The output: `JvmSourceCompiler` adds `cli/RunTimeCompilerFiles` -- every class and resource
  of the build, read once off its code source (jar or classes directory; `META-INF/` and the
  native output's shims and stubs, `am/ik/rontolisp/native/`, left out) -- to the travelling
  files: beside `-o App.class`, inside `-o app.jar` (the spec case's jar: 9.99 MB). A native
  image holds no class files (opened as a jar, its code source failed with `zip END header
  not found`): `src/native/java/.../cli/RunTimeCompilerFeature` (`--features` of the
  `native` profile) stores the same files, read off the image's class path while it builds,
  as the resource `am/ik/rontolisp/cli/run-time-compiler.zip`, which `RunTimeCompilerFiles`
  reads first; the binary's `-o App.class` / `-o app.jar` (9.92 MB) of the late-binding case
  run with nothing else on the class path (2026-10-30). Decided against resolving the
  binary's version through `am.ik.maven`: that costs the binary nothing but hands a snapshot
  binary whatever snapshot jar was published last, a compiler other than the one that
  compiled the host. The archive is about the main jar's 9.5 MB, beside the 135 MB
  linux-amd64 binary of 2026-10-29.

## Run time: the fragments

- **The transport.** The stand-in hands over `(%clojure-transport args consts)`: lists,
  symbols, numbers, characters as data; vectors, maps, sets and a collection's metadata as
  `:c%t-*` lists; anything else (a function, an atom, a record, a host object)
  `(:c%t-embed i)`, the value itself in the `(count . reversed)` constants cell. A string goes
  as `(symbol-name (make-symbol s))`. Trap: every string producer answers a MUTABLE character
  vector on the JVM (`MutableStringProducers`), `princ-to-string` and a string stream's
  capture included; a symbol's name never. `ClojureProgramLowering.lower` reads the
  transport back into the interpreter's values (metadata through a side map), an embedded
  value lowering to `(rontolisp::%run-time-constant i)`.
- **The program.** The entries' forms, the echoing entry's last form wrapped
  `(rontolisp::%run-time-answer f)` (a definer stays top level, its name answered after it),
  through `CompileFrontend.expand` with `lowersAtRunTime` and what the table defines
  (`Loaded.linked`, `eval/LinkedDefinitions`), then `JvmRunTimeLowering.unlinked`: a spliced
  definition a class before holds is dropped -- `defun` / `defgeneric` / `defmethod` of a
  linked function, `defvar` / `defparameter` / `defconstant` of a linked global (spliced
  again it would start its state over), `defclass` / `define-condition` of a linked class (a
  generic defined anew would hold the fragment's methods alone); the forms' own definitions
  stay (a redefinition stores into the linked field).
- **What a fragment splices** (h15, 2026-10-30): `ClojureLibrary.process(..., linked)`
  takes only the library definitions its forms reach that no class before holds,
  transitively through the ones it takes -- a held one is called there with everything it
  reaches, which the host's pruner kept too. The references are `LibraryDefunPruner`'s for a
  bundled name (the symbol anywhere, a string containing the name, a `~/name/` directive),
  read once over the host-lowering library (`HostReferences`), so the fragment holds every
  definition the pruner would keep. A pass whose rewrite a value crossing classes needs
  takes the host's shape from the table: `GrayStreamsLibrary` rewrites where the host's
  registry knows `rontolisp:fundamental-stream`, both standard streams routed, and splices
  no protocol; `UnreadCharLibrary` where the host defines `%unread-char-take`. Until h15
  every fragment spliced the whole library, which every later pass walked once per verb.
- **Built-in wrappers** (h15): a class's table lists the wrappers it injected
  (`JvmLinkage.Function.wrapper`, a registry row of the class). A fragment generates none a
  class before holds; a value of one its program spells is an external function of that
  class whose name joins no user definitions (a call stays the built-in's), and an unspelled
  `#'name` resolves when it runs (`Ctx.linkedWrappers`). Measured: the ~260 wrappers were the
  roots that kept most per-class helpers alive -- a fragment of a `require` of a loaded
  namespace went from 288 KB (644 methods) to 12.9 KB (33 methods); the probe's host grew
  14 KB, 0.2% (the rows and their dispatch cases).
- **The compile** (`Builder.fragment`): `ConstantPool.linkFields` -- every fieldref to a
  linked `name:descriptor` is minted naming the declaring class, and
  `ClassDefinition.Builder.addField` declares none of them; `<clinit>`'s writes of a linked
  field go to dead `_init$` fields (`MethodCode.retargetFieldWrites`, the same instruction
  size, so no position moves); a linked global, special, thread-bound or checked from the
  table, only the ones the fragment names; an external function a `FunctionInfo` whose
  methodref names its class, with a fragment-local id (a value of it is this class's value,
  whose case calls that class); ids from `funcIdBase` (`_funcrefs` indexed `id - base`);
  `_run` answers `_answer`; no `main`, no uncaught report. The classes beside it are defined
  in `runtimeClassFiles`'s order, so that order puts a class ahead of the ones extending it:
  in `Map.copyOf`'s, another each run, `(eval '(clojure.walk/keywordize-keys {"a" 1}))`
  failed 4 of 6 runs with `NoClassDefFoundError` (clojure-spec
  `the-interpreter-lowers-at-run-time`).
- **What a fragment compiles under** (h05, 2026-10-30): the link table also carries each
  class's registry classes (`JvmLinkage.ClassLink`: supers, precedence list, ancestors,
  slots by name) and its program-wide shapes (`JvmLinkage.Mode`: the restart system, the
  signal clause match, the non-local-exit channel, instances, landing pads, stream values,
  the printer controls, `equalp` and identity tables, arrays, packed float and integer
  arrays, complex numbers). A fragment seeds its registry with the classes
  (`seedLinkedClasses`), so a `handler-case` clause's type test -- a `%obj-is` over the
  descendants' tags its registry knows -- takes the host's `C%E-EXCEPTION`, and compiles
  under every shape, its helper groups forced to the host's, so its `_hashPut` keys the
  host's `eq` table by identity. Measured before: an eval'd `catch` took no ex-info and no
  host exception the program threw, and spec.test.alpha's setter table missed what a
  fragment put (`_hashPut` without the identity helpers); test.check's property, loaded as
  the program runs, let spec's returned ex-info escape its `catch Throwable`. Pins:
  clojure-spec `the-interpreter-lowers-at-run-time` (its eval'd catch),
  `ClojureAlterVarRootE2eTest`.
- **A condition's text** (2027-01-02): the table names a class's conditions without their
  `:report`, and a fragment that throws makes none itself (the host's `C%E-NEW` does), so it
  routed no report: an eval'd throw nothing caught read `Condition of type C%E-EXCEPTION was
  signalled.`. Now a fragment whose signals hand on a condition they hold routes their text
  (`LispMacroExpander.recordConditionRouting`), and its `%condition-report-str` asks the one of
  the classes before it for what it has no report for (`%linked-condition-report-str`,
  `ClosRegistry.linksConditionReports`). A fragment's renderer joins the table only where it
  defines a condition class (`JvmLispCompiler.unlinkedRuntime`): one per fragment would make that
  fallback a chain as long as the run's verbs. Rejected: routing in every fragment, the rule the
  modes above follow -- each verb's class grew 1.7 KB (14.4 -> 16.1 KB for a throw) and its
  compile 2-7 ms of 26-32; as it is the one fragment that first throws grows (44.0 -> 49.2 KB).
  Pin: `UncaughtReportParityTest#anExceptionAnEvaledFormThrowsReportsWhatTheProgramsOwnWould`.
- **Shared fields** (`JvmLinkage.shared`): `_g$`, `_d$`, `_ly$`, the stream table, `_col`,
  `_gensymCtr`, the condition / non-local-exit / wrong-type channels, `_jexMap`, `_jsigTl`,
  `_unbound`, `_unsupplied`, the multiple-value register, `_curThreadTl`, `_handoffTl`, the
  render guard. Everything program-specific stays the fragment's own (`_qd`, `_bi$`,
  `_funcrefs`).
- **Function values.** Every dispatcher of a linked class (`JvmRuntimeBuilder.Foreign`) hands
  an id outside its own range to the host's `_foreignApply`, whose router finds the class
  that made it and calls its `_invoke_v` (pinned in the class). `rebuildDispatchers` keeps an
  external function's case: it has no own method for a kept body to "make". Trap: dropped,
  the spread dispatcher's miss answered `nil` silently.
- **The definition.** `lookup.defineClass` for the fragment (`Host$EvalN`) and its parts and
  bridges in the package, the constants set, `_run` called on the caller's thread (its
  bindings); lowering, compile and definition under the session lock, the id ranges replaced
  whole (a foreign call reads them without one). Each class's table is `located`: a function
  re-pointed to the class declaring its method, since a split class keeps functions in its
  `$PartN` classes (checked with `-Drontolisp.jvm.class-pool-limit=4000`, host and fragments
  split, oracle-identical).
- Found on the way: `usesMutexes` counts `with-mutex` (a fragment holds its host's mutex and
  makes none).

## Late binding

A name no definition of a linked class (host or fragment, `Ctx.linked`) has resolves when
the code runs: a literal `fboundp` probes, `#'name` boxes what `_lookup` answers
(`JvmFunctionFormCompiler.emitResolvedFunction`; a global of the name is a Clojure var's root,
never its function, so it does not decide), a call applies that `#'name`. The open lowering's
declared-only call `(%clojure-call (if (fboundp 'f) #'f f) ...)` takes this path. Every
program defun of a linked class is a registry row (so dispatchable), `JvmLinkage.Function`
carries its id, and `_lookup`'s miss calls the host's `_foreignLookup`, which asks the
session's merged table and answers `{id, arity}`; the calling class's dispatcher hands the
foreign id to `_foreignApply`. `_funcref` of an id outside the class's range calls the host's
`_foreignFuncref`: the owning class's own box (its `_funcref`), else one the session keeps
per id. Before the first verb the handles are unset and `_foreignLookup` answers null.
clojure-spec `a-declared-name-a-run-time-eval-defines-is-called-where-the-program-names-it`.

## Redefinition: a defn's calls go through its cell

**Invariant: a defn (or deftest) a fragment redefines -- or a `def` over it -- reaches every
caller, the host's compiled calls and its dispatch functions' (`.kb/clojure-frontend.md`,
"Dispatch") included, as the interpreter's re-pointed cells and the oracle's calls through the
var do; a function value taken before keeps its code.**

- The lowering: the open lowering re-points on the JVM too (`repointsRedefinitions()`:
  `incremental` there): a fragment's redefinition stores into every version a pinning pass
  defined, `(rontolisp::%run-time-redefine 'cell fn)` where the interpreter has `(setf
  (symbol-function 'cell) fn)`. Where `carriesRuntimes`, each function such a store may
  target -- every version the whole-program pass defines, a fragment's first definition of
  a name -- is declared `(declaim (notinline cell))` ahead of its `defun`
  (`ClojureLowering.define`). A JVM-only primitive, not `setf symbol-function`, because
  that place forces `_fenv`, the eval runtime and the setf-only forwarder defun into the
  fragment (`.kb/symbol-runtime-api.md`).
- The backend (`JvmFunctionCell`): in a linked class only (an ordinary class's cells are the run-time
  namespace's, `.kb/symbol-runtime-api.md`, "A write through a computed name"; the declaration
  changes nothing there), a notinline defun gets a volatile static `_fc$<name>` --
  null until `%run-time-redefine` stores into it -- shared with later fragments like a
  global (`JvmLinkage.shared`, the table's `celled` flag). Each class
  calling it by name has a named entry `_n$<name>` of its descriptor: the method while the
  cell is null, `_apply` of the cell over the arguments rebuilt as a list once set (an
  UNSUPPLIED optional ends them; `_apply` answers a value, never a bounce).
  `emitDirectCall` calls the entry; `#'name` reads the cell first; a self or tail group
  jump checks the cell with the arguments on the stack and takes the entry instead once set
  (so `(def f (memoize f))` memoizes a tail-recursive f too); a call or a literal `apply`
  of a count this definition rules out goes through `#'name` (a redefinition may take it);
  `_foreignFuncref` -- a late-bound name's resolution -- answers the cell's function once
  set; a `jvm-export` wrapper calls the entry. The dispatcher cases keep calling the method:
  a value runs the code it was made of. A tail group roots a member whose entry a body
  calls.
- Measured before choosing (2026-10-30, Xeon E5-2697A v4, Oracle GraalVM 25.0.4, the box
  loaded by other builds). A Java model of the three shapes, boxed `fib 32` (trivial bodies,
  the adverse case): static call 12 ms, a plain-field cell 14 ms (+14%), a volatile cell
  15 ms, a `MutableCallSite` through a constant dynamic invoker (the indy shape) 17 ms on
  Graal; on C2 static 20, cell 22, indy 20. A tight loop of calls: Graal folds the static,
  plain-cell and indy loops to one cost, a volatile load blocks that (4.6x there); C2 +8%
  for the cell. The real host (`fib 27` and 1e7 calls of an identity defn in a `loop`, best
  of 40 rounds): Graal `fib` 38-41 ms before, 38-44 ms with plain or volatile cells, the
  loop 396-560 ms before and 384-534 ms with either; C2 `fib` 51 -> 47 ms, the loop 894 ->
  933 ms -- inside the noise, Clojure's arithmetic owning the time. Not indy: `am.ik.jvm`
  has no `invokedynamic` (`CodeReplay` refuses 0xBA; the splitter's walk, the tail groups'
  and the shake's call scans all read `invokestatic`), and Graal's recursion through a call
  site lost. Volatile, like the oracle's var root: a redefinition on one thread reaches a
  loop of calls on another.
- Pins: clojure-spec `a-run-time-redefinition-reaches-every-caller` (`host:`; the
  interpreter and the JVM host, oracle-identical). Before, the JVM host refused the call of
  a count only the redefinition takes, and every other line kept the replaced definition
  (`1 1 (1) :old`, `75025 242785`, `:late1 :k1` twice).

## A defn in a body: its global, shared like any other

**Invariant: a defun below the top level of a host or a fragment keeps its function in its
global `_g$` -- never in `_fenv` -- and a later fragment's call, `#'name`, literal
`fboundp` and redefinition of the name read and store that field.**

- `NestedDefunNamespace.heldNames` is empty in a linked class (`JvmLispCompiler`). Elsewhere
  a nested defun a run-time name can reach moves to `_fenv` (`.kb/core-representation.md`);
  in a Clojure program the run-time names are the lowering verbs', and their fragment links
  the name when it compiles. Measured before (2026-10-30): the host held every nested defun
  (its unstripped library resolves names), its global stayed nil, and a fragment, which links
  the global, called nil (`The function NIL is undefined`); its redefinition signalled.
- The table's `Global.nestedDefun` (encoded `f`, `rontolisp-link-4`): a fragment adds a
  linked global so flagged that it names to its `nestedDefunNames`, so every reference takes
  the nested-defun path; a fragment whose nested defun makes a global of a class before hold
  a function re-lists it flagged, owner kept. `%run-time-redefine` of such a name is the
  store into the global (`JvmRunTimeLinkCompiler`); a name with no function and no such
  global is a compile error.
- Weighed: sharing `_fenv` instead (a shared field, the held names carried, `_envLookup` in
  every fragment that names one). Rejected: a fragment's own nested defuns already lived in
  their shared global, so `_fenv` would have been a second home for the same kind of
  definition, and every fragment holding one would have carried the eval runtime
  (`writesFunctionNamespace`) or a split-safe route to the host's `_envLookup`.
- Pins: clojure-spec `a-run-time-redefinition-reaches-every-caller`'s last two lines (a
  host's nested defn called and redefined by an eval, an eval's taken as a value by a later
  one; oracle-identical). Before, the second line also failed on a fragment's nested defn
  (`#'name` late-bound through `_lookup`, which never knew it).

## The first verb's read

**Invariant: the run-time read is the compile's whole-program lowering from the point its
open passes began -- `ClojureLowering.lowerWhole` called with the decisions recorded there
(`ClojureWholeDecisions`: redefinable vars, walked protocols, interface guards, root setters,
thread binders, conveyed dynamics, each in the loop's iteration order), carried in the image
(`rontolisp-run-time-image-2`).** For a compiled target the first open pass takes a fresh
macro evaluator and source path, so nothing a closed pass left behind (the macro-time gensym
and `RT/nextID` counters, an evaluated definition) reaches it; the read repeats only the open
passes. Pin: `ClojureLoweringTest#aCompiledClassReadsItsProgramAgainFromWhereItsOpenPassesBegan`
(a macro-time gensym naming a `def`: with the closed pass's evaluator carried over, the
replay named another global).

Measured 2026-10-30 on spec's `instrument`/`check` probe (Xeon E5-2697A v4, GraalVM 25.0.4,
load 5-7). The first verb comes 70 ms into `main` (gen's `dynaload` while spec loads), so
the whole read is waited for:

- Before: the read 4.2-4.5 s of a 9.9-10.2 s run, as passes: a closed one (3.0-3.4 s, its
  macro evaluator's start included) and an open one (0.74-0.9 s). JFR over the read: the
  interpreter running macro bodies 27%, the macro evaluator's start (evaluating
  `ClojureLibrary.forms()`) 18%, the lowering itself 17%, the case-mapping tables 16%,
  pending definitions 13%, parsing `clojure.lisp` 6%.
- The case-mapping tables (`ClojureCaseMapping`, built once per JVM into
  `ClojureLibrary.forms()`, so paid by every Clojure read, the interpreter's too) asked
  `String.toUpperCase` / `toLowerCase` of all 1,114,112 code points: 650 ms cold. The
  959,049 unassigned, private-use and surrogate ones have no case mapping and are passed over
  (JDK 25: none departs, checked over all of them): 280 ms.
- After both: the read 3.1 s, the run 8.5-8.9 s; JFR samples in the read 310 -> 202. The
  probe's compile is unchanged (22 s both; the fresh evaluator's start, about 260 ms, against
  the tables' saving).
- Weighed and not made:
  - Starting the read on its own thread as the host's `main` starts. The probe gains nothing
    (its verb comes 70 ms in). A host whose verb comes later gained the read (a `fib 32`
    then an `eval`: 2.72-2.97 s -> 2.51-2.60 s), but a run never reaching its verb paid
    every time: 0.59-0.67 s -> 0.66-0.70 s wall, 0.89 -> 1.72 s CPU, 460 -> 495 MB RSS.
  - Carrying the lowering's state instead of the source: its macro expanders are closures
    of the interpreter's environment, which no image holds; the decisions are the part that
    travels.
  - Lowering only the namespaces a verb names: the passes' misses are program-wide, so a
    part lowered alone decides otherwise and names other functions than the class holds.
- What is left in the read: the interpreter running spec's and test.check's macro bodies
  (30% of its samples), the macro evaluator's start (24%), the lowering (14%), pending
  definitions (10%), parsing `clojure.lisp` (10%, needed by the first fragment's splice
  too), the tables (8%).

## Limits (2026-10-30)

- A computed symbol designator (`(funcall 'name)` through `_lookup`) reaches the definition's
  method, not its cell; Clojure code spells none. A Common Lisp `(setf (symbol-function
  'f) ...)` still reaches no compiled call (`.kb/symbol-runtime-api.md`).
- Every verb compiles and defines a class, never unloaded; the first verb pays the program's
  open passes again ("The first verb's read"). Measured 2026-10-30 on spec's `instrument`/`check` probe
  (`.kb/clojure-frontend.md`, "clojure.spec.alpha"): 69 verbs -- 41 `resolve`s (the
  registry walk, `instrument`, `check`) and 28 `require`s (gen's `dynaload`, once per
  combinator, 26 of a namespace already loaded). Before h15: 22.9 MB of fragments (about
  300 KB each), 61 s where the interpreter takes 7.7 s; JFR put 78% of the samples in the
  fragment's front end (the whole library re-spliced, above), 12% in its compile. After:
  1.48 MB (13-27 KB each; the two that load a namespace, 169 and 203 KB), 10 s. What was left:
  the first verb's re-read of the program 34% of the samples (8.5-8.9 s and 44% after h17,
  "The first verb's read"), the program 27%, the
  fragments' compile 20%, front end 12%, lowering 5%; per verb (timed) 25-40 ms, mostly the
  compile pipeline's fixed cost. Weighed and not made: a `require` of a loaded namespace or a
  `resolve` of a lowered var answered without a compile (the first checks a run-time flag,
  the second interns a var whose getter reads the class's global) -- at most about 1.7 s of
  the 10 s for two special cases.
- The image keeps the files the lowering read, not a `deps.edn` dependency's jars or
  coordinates: those resolve again where the class runs.

## Debug

`-Drontolisp.debug.run-time-lowering=true` prints each verb's lowered forms;
`-Drontolisp.debug.run-time-classes=<dir>` writes each fragment's class file for `javap`.

## Tests

clojure-spec `the-interpreter-lowers-at-run-time` (its built-in values: the host's wrappers
and one a fragment generates) and the other `host:` cases (`ClojureSpecE2eTest`'s JVM leg,
`HOST_CLASS` / `HOST_JAR`: compiled by the command line, each output run as its own
process). What a fragment splices: `ClojureLibraryTest#aProgramReferencingAPrinterHelperGetsTheLibrarySpliced`;
its stream shapes: `GrayStreamsLibraryTest#bindingAStandardStreamRoutesOnlyItsOwnFamily`.
