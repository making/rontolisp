# Library defun pruning (AST tree-shaking) + constant-pool deduplication

1. **`LibraryDefunPruner`** (`am.ik.rontolisp.eval`): an AST-level pre-pass dropping the
   definitions no live form reaches -- the bundled libraries', a system's, a shim included, and
   the program's (Part 3) -- before the compilers' Pass 1. The library pre-passes splice each
   library WHOLE, the `--optimize` shakers can only trim after a full serialization, and the gates
   between read what is still there.
2. **`ConstantPool` deduplication** (`am.ik.jvm`): the pool builder returns the existing entry
   when an identical constant is added again.

## Where it runs, and what is prunable
**Twice.** `pruneAhead(program, macroRows)` right behind the macro pass, for the third-party
systems' definitions and the program's ("The pass ahead" below), and `prune(program)` at the END of the
compile-path splice chain:
`RontoLispCli.compileToFile` (skipped under `--dynamic` and `--no-prune`, both flags of
`CliOptionTable`) and `RontoPlayground.compileJvm`/`compileWasm`
(the same `CompileFrontend.expand`, through `cli/PlaygroundFrontend`).
NOT the interpreter. A TEST reaches the pruned program through `CompileFrontend.expand` like
everything else (`.kb/architecture.md`, "Package rules"), so a backend test that reads a definition
out of the artifact, a library's or its program's own, needs a program that uses it (`'f` is
enough), or `noPrune(true)`.

- **Part 1 — rontolisp's own libraries**: top-level `defun`/`defparameter`/`defvar`/
  `defconstant` whose name is defined by linalg, torch, vec, json (+ its `#'` wrapper defuns),
  url, or the prelude, collected from their `forms()` (`JsonLibrary.wrapperForms()` /
  `LispPreludeLibrary.names()`). Also the Clojure lowering's per-program macro runtime
  (`ClojureLowering.programMacroRuntimeForms`: `C%MACRO-EXPANDER`, `C%MACRO-FN`,
  `C%MACROEXPAND(-1)`), so a program expanding nothing at run time loses every macro
  expander and what its template spells (`.kb/clojure-frontend.md`, "Macros").
- **The front ends' libraries (`scheme.lisp`, both feature variants, `clojure.lisp` and
  `starlark.lisp`) are asked behind their name gate** (2026-10-23): `isBundledName` is
  `prunableNames()` (every library above, read eagerly) or, for a name
  `SchemeLibrary.mayDefine` / `ClojureLibrary.mayDefine` / `StarlarkLibrary.mayDefine`
  admits, that library's definition names; `schemeStructNames` and `starlarkStructNames`
  likewise. In the eager union they cost every compile 0.33 s of reading and generating
  (JFR: 33 of 49 samples of a 0.9 s `-o P.class` of a one-line Common Lisp program); a
  program of neither language now never reads them, and the output is byte-identical
  (`.kb/source-language.md`, "The run-time libraries' name gate").
- **A `rontolisp:async-defun` of `java.lisp` is keyed as its `defun`s are** (2026-11-18,
  todo k00; `definitionName`, gated on `JavaLibrary.mayDefine`): the functions a thread of
  a Java program is suspended in on wasm. Kept as roots they named `sleep` in every Java
  program that starts a thread, and the component refused one that never sleeps for want
  of the `wait.lisp` binding. The async-defuns of every other library stay roots.
- **usocket (`usocket.lisp`, `usocket-names.lisp`, `usocket-wait.lisp`, `usocket-server.lisp`) is
  prunable; the calls its `with-*` built-in macros and `usocket::%usock-guard` expand into after this pass
  are edges of the macro's name** (`LispMacroExpander.usocketExpansionCalls`, beside the expansions; the `torch:no-grad`
  pattern).
  Unpruned, a dead body still fed the whole-program gates read before the shakers:
  `get-host-by-name`'s `make-array` turned on `%print-object-str`'s vector walk
  (`programUsesGeneralArrayOp`), and `(print 'usocket:ns-error)` was 149,640 B of Preview 1
  against 5,466 for `socket-error` (measured 2026-12-05; pruned, 2,669). Pinned by
  `LibraryDefunPrunerTest#usocketKeepsWhatItsMacrosExpandIntoAndNothingElse`.
- **What a pre-pass splices without a system bracket is a bundled library by name too**
  (`BundledDefinitions`: Gray streams, the pretty printer, `asdf.lisp`, `uiop`, the HTTP server's
  helpers, the reader's and the warnings' protocols), its classes, generics and methods under the
  third-party rules. Its edges are the names a LATER expansion or an injected wrapper calls
  (`LATE_CALLEES`, `LateHelpers`). **A backend asks whether some of these EXIST**, so half a
  family is worse than none: `%PP-LAYOUT` alone turned the renderer's real pretty arms on, which
  call `%PP-EMIT` and four more (`FormatRenderer.prettyPrinterNames` is the edge).
- **`rontolisp::%raw-failure` and its two siblings must stay with their callers**: the wasm
  backend asks only whether the first exists (`LispMacroExpander.signalsRawFailures`) and
  otherwise builds the failures itself, through the readable printer: `java/spring-di`
  +17,000 B.
- **Part 2 — a system's tree, a built-in system's shim included**: the same four kinds, and the
  CLOS kinds below, for every form `LoadInliner` spliced for a system.
- **Part 3 — the program's own definitions**, a `load`ed file's too, under the third-party rules
  (`OwnDefinitions`). Only compiling a dead one tells what it says (an error: `await` in a plain
  `defun`, a guest stream on Preview 1; a warning, so `--warnings-as-errors`), so there are two
  compiles where one is dead: of the program without them, which ships, and of the whole one
  (`CompileFrontend.Result.whole`), whose errors and warnings are the program's
  (`cli/CheckedCompile`, at once on two threads; `Builder.checks` ends it before the shakers). One
  walk answers both programs (`Pruned.live`, then on with every own definition a root:
  `Pruned.whole`), so a program without a dead one costs what it cost.
  - **What stays is what does something where it stands**: a `defvar`/`defparameter`/`defconstant`
    whose value is not provably silent, a class with such an `:initform` in a shared slot, a method on
    an `(eql FORM)` of one; and every definition of a generic function one definition of which is
    refused as it runs (a lambda list not congruent: ci-spec `uncaught-defmethod-lambda-list-refusal`)
    or that names a `:generic-function-class` or a `:method-class`.
  - **All of them stay where a live form makes a name of data** (`arriveFrom`: `eval`, a reader,
    `intern` of a string this compile does not see, a `~/name/` control or a piece of one
    (`FormatRenderer.mayCallByName`: a backend folds a `concatenate` of literals behind this pass), an
    `:s-expr` boundary; ahead of the splices also what walks a package, and
    `package-shadowing-symbols`), and in a program holding a lowered language's names, whose lowering
    writes names behind this pass (`C%E-NEW`, `ClojureProjectNamespacesTest`). `--dump-ir` prints the
    whole program.
  - **An instance's tag names its type** (`'|%class-P|`, `'|%struct-S|`: what a `make-load-form`
    answered): without that edge a literal of a class nothing else names had an unknown type.
  - Worth (2026-12-29, raw / gzip -9): nothing on a clack, ningle, httpbin or Spring Worker or
    `java/spring-di` (the same bytes); of the ci-spec's 751 cases with a definition, each alone, 16
    change: P1 711,566 -> 654,176, `--no-wasi --optimize=size` 453,181 -> 419,911, JVM 2,086,730 -> 1,597,640.

    | program | whole | shipped |
    |---|---|---|
    | deep-learning ch05 `train-neuralnet` | 130,884 / 47,918 | 108,661 / 41,367 |
    | ch06 `batch-norm-gradient-check` | 103,252 / 37,084 | 86,732 / 32,717 |
    | ch07 `gradient-check` | 124,051 / 45,906 | 95,691 / 34,761 |
    | ch08 `train-deepnet` | 168,443 / 56,835 | 143,590 / 52,244 |
    | P1, a dead `(load x)` beside a `funcall` | 196,080 / 99,877 | 1,038 / 691 |
    | `--no-wasi --optimize=size`, a dead `eval` of a `read` form | 129,585 / 82,602 | 4,138 / 2,204 |

    `defmacro-user-macros` grows 4 B, `reader-features-own-push-is-visible` and the example `line-numbers`
    1 each: the same code, whose data pack compresses the shifted string offsets otherwise.
  - **Two compiles, not a mark one compile skips**: ch08 cold takes 8.2 s as one program, 8.4 s as two
    (78 -> 84 s of CPU), 7.7 s as the live one alone, so a mark saves 0.7 s at most; and it would have to
    be read by every splice's gate: dropped behind the splices only, the last two rows stay at
    196,080 and 129,585.
- **What a vector and a `#S(...)` literal hold**, and the type of the latter, are references as a
  quoted list's elements are (`(funcall (aref #(f) 0) 1)`, `collectDatumReferences`).
- **A class is referenced by its member too**: `ClosRegistry.findClass` finds the one class of a member
  where no class has the exact name, so a symbol that is no class's name keeps every class with its
  member. Without it `(handler-case ... (timeout () ...))` outside `bordeaux-threads` took the `error`
  clause and said nothing, and `(defclass s (fundamental-character-output-stream) ...)` lost its generics.
  Not in rontolisp's own Lisp (`Prunable.inOwnLisp`), where such a symbol is a variable (all 635 read
  2026-12-27) **and a class must be named in full**: counted there, they kept 890 B of hello-ningle.
  Pins: `#aBuiltinSystemSplicedAsADependencyPrunesToWhatTheProgramReaches`,
  `WasmLispCompilerIntegrationTest#aLibraryTypeNamedFirstIsKnown`.
- **A walk of a package's symbols is a reference to each shim's definition it hands out**
  (`PackageWalks`: `do-symbols`, `do-external-symbols`, `loop`'s `being the symbols`), and to every
  shim's where it says no package this compile knows. Without it a walk of `:bordeaux-threads` answered
  4 functions of 28. A walk that says a package without a shim's names keeps nothing: cl-ppcre's of its
  own exports is a root of every program that loads it (hello-ningle +33.5 KB with every shim's).
- **A computed `find-symbol` of a literal package keeps that package's third-party definitions**
  (2027-01-02, `PackageWalks.computedLookup`): a library dispatch table built by a macro
  (`def-token-processor` ...) and looked up by a name spelled in run-time data is otherwise dead.
  Names computed (`(symbol-name x)` etc.), the package a literal (`(find-package "P")`, or the
  keyword it resolves to), `intern` excluded, shims/own excluded, and ASDF/UIOP/rontolisp
  definitions excluded (asdf.lisp looks up its own names that way). Measured (2027-01-02,
  final jar against the first r43 jar): all 17 Worker rows of the size report identical, 34
  of 36 wasm-family rows identical (the two `zlib_java_*` rows differ by the merged o03
  `Cold.java`, not this rule); a heavy example (`postgres-hello`) identical with the rule
  disabled; djula runs without `--no-prune`.
- **The limitation of every system and library** (`doc/*/compiling/jvm.md`): what only a name made at run
  time reaches goes, a shim's too: `(eval (read ...))` of `(bt:semaphore-p 1)`, `find-class` or
  `symbol-value` of an `intern`ed computed string. A third-party system's and `uiop`'s definitions
  a walk does not keep either (`alexandria` answers 5 functions of 128). Keeping every shim's definition
  while a live form can make a name costs hello-clack 6,537 B and hello-ningle 33,501 B: `clack`'s
  `%load-file` evaluates what it reads.
- **A bundled library's `define-condition` is keyed too** (2026-09-18, `.todo/865`), under
  the class name + its readers (`bundledConditionKeys`, the third-party key rule):
  signalling one spells its name. As a root, `scheme.lisp`'s three conditions made every
  lowered Scheme program able to create conditions, which routes the condition report
  runtime in: `(display (list 1 'a "s"))` went from 74,022 B of class / 11,481 B of wasm
  to 98,278 / 41,632; keyed, it is byte-identical again. Only `scheme.lisp` of the
  prunable libraries defines one; `defclass` stays a root (geom's type model).

## A BUNDLED library's `defstruct` is expanded BEFORE reachability
`BundledStructs.expand` inside `prune()`, right after resolution, expands it into exactly the
defuns the compilers would generate (`LispMacroExpander.expandDefstruct`, `.kb/defstruct.md`)
so every constructor, predicate, copier and accessor prunes INDIVIDUALLY. Deliberately NOT the
third-party `Candidates` keyed-unit rule.

- Recognized by the struct name's PACKAGE (`BUNDLED_STRUCT_PACKAGES`: torch/linalg/vec).
  Extend the set (never widen to `RONTOLISP`) if json/url/prelude gain one; third-party and
  user defstructs stay on the compilers' expansion path. The one exception is by NAME:
  `scheme.lisp`'s structs (`schemeStructNames`, the promise record), `starlark.lisp`'s
  five value structs (`starlarkStructNames`) and `java.lisp`'s carrier and monitor
  (`javaStructNames`), whose helpers live in `rontolisp::`. As a root the promise record cost every lowered Scheme program 1,181 B of
  class and 563 B of wasm; expanded, a printing program keeps only its predicate, +122 /
  +15 B (2026-09-17, `(display (list 1 'a "s"))`).
- The expansion populates compiler-owned state (`structAccessors` incl. the
  `TYPED_VECTOR_SLOT_BASE` encoding, and `ClosRegistry`), so a
  `(%struct-definition (defstruct ...))` marker (`LispNames.STRUCT_DEFINITION`) takes the
  form's place and `expandTopLevelDefinitions` re-runs `expandDefstruct` against the
  compilation's own registries, DISCARDING the regenerated forms; `refreshStructPredicates`
  rebuilds a kept predicate once the registry is known. The marker SURVIVES `PackageResolver`
  (explicit branch) and the reference scan SKIPS it -- its payload spells option names and slot
  initforms that would anchor the very defuns the expansion made prunable. It stays even when
  nothing of the struct is kept, so every compiler takes it: `--no-gc`'s `NoGcTopLevel` records
  it as a `defstruct` and emits nothing (a Java program there: `JavaWitImportTest`'s `--no-gc`
  legs).
- A generated `%setf-` writer is keyed under its ACCESSOR too (the writer call is synthesized
  after this pass). **A `(:print-object ...)` struct's generated method is keyed under the
  struct's CONSTRUCTORS** (`BundledStructs.printerKeysAt`) -- the one generated form with no
  definition name; as a nameless root it would anchor its printer and every accessor it reads.
- `resolveSymbolName` passes any `%struct-`-prefixed symbol through (its `::` is not a package
  qualifier); both expansions use the post-resolution export oracle `spellsAsExternal`.
- A defstruct the expansion cannot take stays an unexpanded root; `--dynamic`/`--no-prune` run
  `stripSystemMarkers` instead; `--no-gc` is carved out. **Carve-out**: a `#S(NAME ...)`
  literal is not a reference source, so a program whose ONLY use of a slot initform's callee is
  through `#S` fails loudly at compile.
- Consumer is torch's three records (`.kb/torch.md`); a `(:print-object ...)` struct turns the
  `print-object` seam on program-wide (`.kb/clos.md`), a cost the pruner cannot collect.
- Pins: the `aBundledDefstruct*` / `theStructDefinitionMarkerAnchorsNothingItSpells` /
  `aTypedVectorStructsSetfWriterRidesItsAccessor` / `aUserDefstructIsNeverExpandedOrPruned` /
  `theFrontEndsRecordsPruneByNameThoughTheyLiveInRontolisp`
  group in `LibraryDefunPrunerTest`, and
  `Jvm/WasmLispCompiler*Test#compileAndRunAPrunedBundledDefstructThroughTheRegistrationMarker`.

## Reachability (carve-out semantics)
A reference is ANY occurrence of the name in a kept form -- operator, argument, quoted data,
`(function ...)` -- PLUS, where a run can make a name of a string, any string literal that spells it ("The
matching rule"; keeps `(intern "linalg:norm")` idioms working). Fixpoint from the roots = every top-level form
that is not a prunable library definition.

- **Synthetic edges** (`LATE_CALLEES`): what an expansion or a backend writes AFTER the pruner is
  an edge of the name that makes it -- `vec:aref` references `vec:aset`, `torch:no-grad`
  `torch::*grad-enabled*`, `with-lock-held` the shim's `acquire-lock` and `release-lock`. A new
  built-in macro expansion that calls a library's or a shim's definition adds one, or its callers
  warn that the function is undefined (hello-ningle: `uiop:call-with-temporary-file`).
- **Synthesized-call prelude entries** (`SYNTHESIZED_ENTRIES`: `%stream-target`,
  `%print-cased`, `probe-file`, ...) are rooted by `LispPreludeLibrary.referencedBySurfaceForm`
  over the LIVE forms (`rootSynthesized`, re-run to a fixpoint after each walk), never the whole
  spliced program: a library splices whole, and a DEAD definition's spelling rooted the entry
  anyway. Every lowered Scheme program kept `%stream-target` because `scheme.lisp` spells
  `with-output-to-string` / `*error-output*` in helpers it never calls, and on the JVM its
  closure funcall then switched the eval runtime on (`(display x)`: 74,048 -> 43,141 B of class,
  8,505 -> 8,405 B of wasm, 2026-09-19, `.todo/894`). Pinned by
  `#aSynthesizedCallEntryIsRootedByTheLiveFormsOnly`. A round reads the live forms' names
  once (`LispPreludeLibrary.Spellings`) and asks no entry a round rooted again: a fact the
  forms showed stays shown. Asked a walk a name, the facts were 10 % of a compile of
  `examples/java/spring-di` (2026-12-01). One `Spellings` now lives across a prune's
  rounds and each round hands it only the forms gone live since, so every walk reads each
  form once (2026-12-20: `rest-controller` `WebMvcApplication` main thread, round 2
  1,109 -> 128 ms median of 3/2, prune 4,378 -> 3,207 ms). A walk handed to it must be an
  "any form" fact; the two facts across forms -- `RuntimeFunctionNames.sites`,
  `opensComputedWideStream` -- are made again over the whole program each round, and
  `prints-readably` is two per-form facts (`LispMacroExpander.printReadability`) combined
  by OR. Pinned by `LispPreludeLibraryTest#anIncrementalWalkAnswersAsAOneShotWalkDoes`.
- **A string waits for a maker** (`Reach`): what only strings spell goes live with the first live form that can
  make a name of a string it does not show -- an evaluator or a reader, `intern` / `find-symbol` and `uiop`'s of a
  computed one, a piece of a `~/name/` control, an `:s-expr` boundary: the facts `OwnDefinitions.arriveFrom` asks,
  and `RuntimeNameProducers`, by which the backends' gate lets a string count
  (`.kb/optimize-dead-code-elimination.md`). A maker handed a literal, or assembling around one
  (`NameTemplates`: `clojure.lisp`'s `c%...`), makes those names alone, so it opens nothing else; one named by a
  literal (`(find-symbol "INTERN")`) or held by a vector opens. A walk of a package compares names and makes
  none (`PackageWalks`). Ahead of the splices a string always counts.
  - **The string's language is not asked**: a program mixes languages, and Starlark's
    `load("@cl", rd="read-from-string")` reads its own strings. A program of Clojure, Scheme or Java with no
    maker calls nothing by its keywords, texts and method names.
  - **A string of rontolisp's own Lisp names nothing** but what it hands a maker itself, whoever else makes names
    (`Prunable.inOwnLisp`). Read 2026-12-30, all of the libraries, the prelude and the shims: each that spells a
    definition is the operator of an error, a method or a type of another language, a compared key, an HTTP
    method. **A new one that is called by its name must be handed to the maker where it stands.**
  - **Nor does the registry of the systems** (`%asdf-registry%`, made per program): it spells every file, often
    named as the function in it (`mac`, `uri`, `encode`), and `clack` and `ningle` hold a maker. It counts where it
    carries `:entry-point`, `:build-operation`, `:properties` or a component's initargs
    (`AsdfRuntimeLibrary.registersFunctionNames`).
- Two spellings widen this for THIRD-PARTY names only: an uninterned `'#:foo` designator, and
  a string literal whose WHOLE content is a canonical or member name. Both hash lookups.
- **Not reference sources**: a top-level `declaim`, or `proclaim` of a literal (the FORM STAYS for
  `SpecialVarCollector.collectForm`, only its symbol occurrences stop counting), and a
  `%component-import`, which binds names and calls none: the `"read"` of its
  `(:async "body-stream" "read" ...)`, an operation of the canonical ABI, kept `cl:read` and the `%rd-*`
  family in a component over `wasi:http` whose library spells `read`, which `clojure.lisp` does
  (2026-12-30, `--component --optimize=size`, raw / gzip -9: a Clojure GET 140,618 / 77,254 -> 128,823 /
  67,826, `examples/clojure/http-client.clj` 219,696 / 97,091 -> 192,554 / 87,205; a Lisp fetch or handler
  is the same bytes). A
  `set-dispatch-macro-character` hook IS one since readtables became values
  ([readtables.md](readtables.md)): `get-dispatch-macro-character` answers the function. Ironclad's
  `array-reader` -- and the `read` it calls -- goes with the `defparameter` whose readtable holds it
  ("A third-party variable definition needs a pure initform").
- **A class header is not a call site**: `collectClassDefinitionReferences` walks
  `defclass`/`define-condition` by POSITION, because the pass has ONE string key space while
  the language has two namespaces (`.kb/lisp2-namespaces.md`). Skipped are only the DEFINING
  positions (class name, slot names, and the `:reader`/`:writer`/`:accessor`/`:initarg`/
  `:allocation`/`:documentation` values); superclass list, `:initform`, `:type` and every other
  option still scan, `(:metaclass ...)` whole. Pins
  `#aDefclassDoesNotKeepTheDefunOfTheSameName`,
  `#aSlotAccessorNameIsADefinitionAndAnInitformIsStillCode`.

## Safety valves
- Analysis runs on a `PackageResolver.resolveProgram` copy (index-aligned 1:1); removal is by
  index on the pre-resolution list, so surviving forms are byte-identical.
- The pass first runs `LispMacroExpander.flattenTopLevel`, or the defuns cl-postgres'
  `deferror`/`define-message` emit inside a `progn` are all roots. Byte-identity relaxes to
  "byte-identical, progn-spliced".
- **Bail (prune nothing)** on a runtime `load`/`require` a LIVE form names, a resolution throw,
  or no prunable definition. **The bail is a cliff, not a gradient**: ONE quoted `'load` in a
  live form reverts the whole optimization with no diagnostic.
- **Documented limitation**: a program forging a qualified name at runtime and invoking it via
  `eval`/`apply` gets the ordinary "undefined function" error; `--no-prune`/`--dynamic`
  restores everything. Loud, never silent wrong output. Deliberately NOT a bail condition.

## Third-party provenance
`LoadInliner.spliceSystem` brackets everything it splices with `(%begin-system "NAME")` /
`(%end-system)` (`LispNames.BEGIN_SYSTEM`/`END_SYSTEM`, consumed by `PackageResolver.resolve`,
dropped by the pruner). **The provenance must ride IN the form list**: an identity map dies at
`UserMacroExpander.expand`, an index map dies because five passes between inliner and pruner
insert, expand 1->N, delete and splice N->M. Brackets NEST with `:depends-on`, innermost wins,
and a `BuiltinSystems` splice gets its OWN bracket: a shim's `with-*` built-in macros expand after
the pass, so what they call is an edge of the macro's name. Unbalanced brackets disable
third-party pruning rather than guess.

## The pass ahead
`EvalReferences.process` roots what an evaluator may name, wherever the evaluator stands: a dead
function of a system or of the program that reads and evaluates kept every wrapper it lists.
`pruneAhead` drops the third-party and own definitions no live form reaches before it asks. No library is spliced and no built-in
macro expanded there, so:
- what the expander of a macro calls is spelled in no form: `EvalReferences.macroRows` hands the
  rows it would add, live from the first live form that can run one (`runsForms`: an evaluator, or
  `EvalReferences.readsNames`: the readers, the package walks with `loop`'s, any function of
  `uiop`/`asdf`/`ql`). **An operator that starts to read or intern what it is handed joins them**, and
  `RuntimeNameProducers` where it does so in a backend, with no definition whose body shows it;
- a method on a generic of a library still to be spliced is gated by its specializers alone
  (`isLibraryGeneric`);
- a shim, a `defstruct` (its registration) and a program of a WIT world are left to the late pass.

### The CLOS definition kinds are candidates too (third-party provenance only)
`Candidates` in the pruner; the name summaries live BESIDE the expansions they mirror
(`LispMacroExpander.defstructDefinedNames`/`classDefinedNames`/`prunableGenericName`/
`defmethodSpecializerNames`) and must move with them.

- **Keyed kinds**, kept iff ANY defined name is referenced from a kept form:
  `defclass`/`define-condition` under the class name + every `:reader`/`:accessor`; `defstruct`
  under the struct name, every constructor, predicate, copier and accessor (including
  `:include`d ones resolved through the candidate chain; a parent outside the candidate set
  roots the child); `defgeneric` under its setf-normalized name. Generated names carry BOTH
  colon spellings.
- **A dropped third-party `defstruct` leaves its `(%struct-definition ...)` marker** (no
  generated defuns -- the struct is dead): the compilers' re-resolution replays the pruned
  program in a fresh `PackageResolver`, whose defpackage re-creation re-seals every package,
  and a kept defpackage may `:import-from` one of the struct's SLOT names (quri.uri.http
  imports quri.uri's `scheme`/`port`) -- a name only the defstruct's evaluation interns, so
  without the payload the sealed-source check refuses the import and the compile fails
  (2026-09-23). The marker is codegen-inert: `expandTopLevelDefinitions` re-runs only the
  registration side effects and discards the regenerated forms.
- **`defmethod` is gated, per method**: the GENERIC gate (some spelling of the generic name is
  live) plus one SPECIALIZER gate per required parameter naming a candidate class/condition/
  struct, satisfied when an INSTANTIATOR name is live -- an instance can only be made through a
  reference the scan sees, and a live SUBCLASS keeps its ancestors live textually. A kept
  form's OWN keys are excluded from the references it contributes.
- **The generic gate is absent for a CL protocol name** (`PackageRegistry.CL_SYMBOLS`):
  `initialize-instance`/`print-object`/`close`/... are called by SYNTHESIZED code, so those
  methods are kept on the specializer gate alone.
- **The `(:metaclass ...)` option is an edge to the `closer-mop` generics the metaobject runtime
  calls** (`MetaobjectGenerics`, read off the `defmethod`s of `mop-protocol.lisp` and
  `slot-protocol.lisp`: no program spells the calls, and a list by hand had missed `compute-slots` and
  the slot access), whose methods wait for their specializers whoever owns the generic. Not a root of
  every program: the `closer-mop` shim's `compute-slots` would bring what it calls into each that
  loads it. Without the edge postmodern's `dao-class`, clsql's and contextl's classes lose their
  slots on the compile paths (`ClsqlE2eTest`, `ContextlE2eTest`,
  `LibraryDefunPrunerTest#aMetaclassProtocolMethodIsCalledByTheRuntimeOfAMetaclassClass`).
- **The specializer gate applies only when the generic's method set stays closed**: an OWNED
  generic or a CL protocol name. A METHOD-ONLY local generic keeps its methods once the name is
  live, or a kept call site compiles against no definition.
- **What stays a root**: a `defclass` with `(:metaclass ...)`; EVERY class when the program
  mentions `class-direct-subclasses`/`%class-direct-subclasses` (cl-dbi's `find-driver` reaches
  a driver class through subclass ENUMERATION plus a forged string), dead or alive, so every
  program that loads `closer-mop`, whose shim defines it; the top-level
  `let`-over-`defmethod` idiom (not a definition form); a `deftype` of the program's own.
- **The name-template rule**: a `(concatenate 'string ...)` or `(format nil "..." ...)`
  argument of `intern`/`find-symbol` becomes a TEMPLATE (literal pieces literal, everything
  else and every format directive a hole), and every third-party member name it can produce
  counts as referenced (sxql's `(intern (concatenate 'string "MAKE-" ...))`). Fires only from
  KEPT forms; a piece-less assembly stays the computed-name carve-out. `NameTemplates` reads a piece
  through the `let` naming it (the variable neither assigned nor bound again nor special,
  `ChangedVariables`, and no form of the scope writes into a sequence or a place) and a `substitute` of
  a literal character as either character: lack's `find-middleware` keeps `*LACK-MIDDLEWARE-...*`, not
  every third-party `*...*`. A quoted symbol or keyword under `~A` is its name, and a
  `string-upcase`/`-downcase`/`-capitalize` around the assembly puts the pieces in that case (2026-12-28):
  rove's `(intern (string-upcase (format nil "~A-~A" style '#:reporter)))` keeps `...-REPORTER`; it was no
  template before, and the classes were gone at run time. **Trap: a function handed the string is taken
  not to write into it.**
- **Re-evaluation triggers**: a whole forged name staged through a variable
  (`(let ((n (concatenate ..))) (intern n))`) is no template; a string-assembly other than `concatenate`/`format nil` (`uiop:strcat`) needs
  its own arm; the `let`-over-`defmethod` root is the residual anchor on the cl-ppcre
  zero-reference probe.
- `defmacro`, `define-compiler-macro`, `define-modify-macro`, `defsetf`,
  `define-setf-expander`, `macrolet` need no rule: `UserMacroExpander` registers and drops them
  first.
- Pins: the full `ci-spec.yaml` native run, the 12 `AsdfLibraryE2eSupport` subclasses,
  `MitoE2eTest` (live PostgreSQL), `ClPostgresE2eTest`, `SxqlE2eTest` (the template rule), and
  the CLOS group in `LibraryDefunPrunerTest` (one test per rule above, e.g.
  `aMethodOnALiveGenericSpecializingADeadClassIsPruned`, `subclassEnumerationRootsEveryClass`,
  `aForgedNameTemplateKeepsEveryDefinitionItCanProduce`).

### A library's `deftype`
A system's, a shim's or a bundled library's is kept iff a kept form names the type, with every form about
that type: the copy `emitMacroGeneratedDeftypes` and the `%deftype-instance` records
`emitDeftypeInstances` put behind the program, where no bracket tells whose they are. What only its
expansion calls goes with it: the predicate of `bt2:native-lock` signals a `simple-error`, which took the
format directives into every program that handles a condition.

- **A record refers to what the expansion ADDS to the specifier** (`referencesOf`), though it is a `declaim`:
  the type of `(opt 1)` can call a predicate the bare `opt` of an `&optional` `deftype` does not. The specifier's
  own names do not count: any list headed by the name is recorded, a call or a binding with its code for the
  arguments. The clauses of a `typecase` are not recorded: as references, quri's
  `(simple-byte-vector (parse-uri-byte-vector ...))` cost hello-ningle 7,270 B.
- **A name made of data** (`ComputedTypes`): `typep`, `coerce`, `map` and `merge` signal on one no form spells,
  the definition there or not (`.kb/declarations-type-checks.md`, `narrowedDeftypeAliases`), so nothing is kept
  for them. **`subtypep` answers `NIL NIL` and `make-array` a general array, silently**: where a live form can
  make a name of data (`Reach`), a live `subtypep` of a computed type, or the function or its name as a value,
  keeps every type, and a live `make-array` of a computed `:element-type` those an array is specialized on.
  **An operator that starts to read a computed type joins them, or signals on an unknown one.**
- A type only a top-level `declaim` of its library spells goes, as `declaim` is no reference: a `typep` of that
  name read from data answered before and signals now.

Raw / `gzip -9 -n`, 2027-01-02, before -> after; a program without a library's `deftype` is the same bytes, and
of the 57 rows of the size report none grows:

| program | before | after |
| --- | --- | --- |
| an accept loop over `usocket` after `(asdf:load-system "bordeaux-threads")`, `--component` | 139,929 / 55,850 | 74,877 / 31,277 |
| the same, `.class` | 140,308 / 54,266 | 51,824 / 22,779 |
| a `handler-case` after that system, Preview 1 | 87,933 / 35,756 | 14,421 / 6,598 |
| hello-clack | 136,445 / 77,210 | 136,084 / 77,036 |
| hello-tiny-routes | 142,375 / 81,059 | 142,159 / 80,837 |
| hello-ningle | 457,495 / 236,012 | 456,146 / 235,230 |
| httpbin-ningle | 459,249 / 237,062 | 458,075 / 236,538 |
| btc-ticker | 140,448 / 79,381 | 140,008 / 79,156 |
| dog-fetcher | 146,733 / 83,530 | 146,412 / 83,378 |

The loop is then the same bytes as without the system (the `.class`: 48,906 / 21,534).

Pins: `LibraryDefunPrunerTest#aDeftypeIsKeptByWhatNamesItOrByARunThatCanBringItsName`, `UserMacroExpanderTest`
(the clauses), ci-spec `typep-parameterized-deftype-compound` and `bt2-thread-api-portable-surface`.

## The dead-branch stages
Two mechanisms inside `prune()` removing BRANCHES of kept third-party definitions so the
references inside them stop anchoring subtrees. chipz needs both to lose its bzip2 decoder. A
program using neither shape is byte-identical.

### Stage A — `ConstantCaseArmPruner`
In `eval`, called from `prune()` right after package resolution: deletes a `case`/`ecase` arm
inside a third-party form when NO value its subject can take may `eql` any of the arm's keys.

- Monotone least fixpoint over per-REQUIRED-parameter VALUE sets (constants: symbols/integers/
  characters; NON-KEY: struct instances / function objects; TOP otherwise), flowing through
  direct calls, `funcall`/`apply` of a literal `#'f`/`'f` (spread positions TOP), `let`/`let*`
  and expression tails (a tail `(error ...)` contributes nothing). Calls to a `defgeneric`
  family join into EVERY method's parameters -- dispatch is not modeled, only widening. A name
  escapes (parameters AND return TOP) on quoted data, a string, a keyword or a `#:` symbol
  spelling its member name, whatever the package (`(uiop:symbol-call :pkg :f ...)`), `#'f` outside
  `funcall`/`apply` head position, a `case` key, or a shadowing `flet`/`labels` local. Deleting a
  never-matching arm preserves EVERY execution.
- **The package of a lookup is read off the same sets**: a `find-symbol`/`intern` whose package argument is a
  variable holding one symbol other than nil gets that symbol's keyword. A computed package is any
  package, and one such lookup carries the names of them all (`.kb/packages.md`, "A package known
  whole"): lack's `locate-symbol`, called with `'#:ql` alone, did in every Clack Worker. Not in the
  program's own functions, which text read as it runs may call. Pin:
  `aLookupsPackageEveryCallerNamesAlikeIsThatLiteral`.
- **Stage A flows through struct SLOTS too**: every `defstruct` contributes a per-SLOT value
  set shared along the `:include` chain -- a keyword constructor maps `:slot` arguments, a BOA
  one its REQUIRED parameters (any `&`-marker widens every non-required slot to TOP), a
  defaulted slot joins its INITFORM, `(setf (accessor x) v)` joins the written value while RMW
  places and `(setf (slot-value ...))` widen. Parse: `LispMacroExpander.defstructSlotFlow` (a
  `:type` vector layout marks the summary opaque). Escapes: an accessor/constructor spelling in
  quoted data or strings, `#'(setf accessor)`, `with-slots`/`with-accessors`, a `#S` literal, a
  computed-class `make-instance`, and a runtime `read`/`read-from-string`. What sheds the BYTES
  behind a dead labels-state arm is the expansion-time drop of unreferenced locals
  (`.kb/flet-labels.md`).
- **Place semantics are load-bearing in `poisonPlace`, in BOTH directions.** A cons place
  mutates an object and must NOT poison the variable (poisoning every cons place costs the
  whole chipz fold). But the RMW places `expandSetf` lowers onto an INNER place -- `ldb`/
  `mask-field` (arg 2), `getf` (arg 1), `the` (arg 2), `values` (each subplace) -- DO assign
  the variable inside; treating cl-postgres's `(setf (ldb (byte 8 24) result) ...)` as object
  mutation folded `authenticate`'s ecase arms away (`ECASE: no clause matches 10`).
  **`poisonPlace` mirrors `expandSetf`'s case list; a new RMW place family must join both in
  the same commit.** Pinned by `aReadModifyWritePlaceKeepsTheCaseSubjectUnknown`.

### Stage B — instantiator-gated `typecase`/`etypecase` arms
`GatedArm` / `GateContext` in the pruner: an arm whose clause head names a candidate
struct/class contributes its references only once an INSTANTIATOR is live -- same soundness
argument and `gateBySpelling` table as the defmethod specializer gate. An arm still closed at
the end is DELETED (its body may name pruned definitions that would not compile). Deliberately
NOT extended to `case` (a case key needs no instantiator; Stage A is sound there). Gating
applies only to prunable-system provenance, so user code is never rewritten.

Both stages rewrite through `ConstantCaseArmPruner.FormRewriter`: clause conses deleted and package
arguments put in by identity with a lockstep walk over the pre-resolution/resolved twins, `LispCons.rebuilt` +
`SourceProvenance.inherit` per spine cell (`.kb/source-positions.md`), original subtree kept on
any structural mismatch. Byte-identity relaxes to "byte-identical minus proven-dead arms and with
those literals". A deleted arm of `ecase`/`etypecase` and the correctable two leaves its keys or type
([error-handling.md](error-handling.md), "A value no clause takes").

**Re-evaluation triggers**: Stage A's binder model walks `loop`/`macrolet`/`symbol-macrolet`
bodies under an opaque env and `handler-case` tails are TOP; a `defgeneric` narrowed by
dispatch (`compiler.ArgumentShapes`) would sharpen the join.

Tests: the `aCaseArm*` / `aTypecaseArm*` group in `LibraryDefunPrunerTest` plus its slot-flow
group (`aCaseArmNoStoredSlotValueCanReachIsFolded`,
`aReadModifyWriteOnTheSlotPlaceKeepsEveryArm`, `aRuntimeReadStandsTheSlotTrackingDown`, ...).
`ChipzE2eTest` pins it end to end.

## A third-party variable definition needs a pure initform
Pruned only when its initform is provably a pure value computation
(`hasPrunableInitform`/`isPureValue`: a literal, a variable read, a `quote`/`function`, a
call to a small allocation/arithmetic/reader set with pure arguments, or a `let` that makes a
readtable and gives that one its macro characters, `makesReadtable` -- deny by default). Beside
a type's name made of data ("A library's `deftype`") this is the one place the pass could
produce SILENT wrong output: a
`(defvar *registered* (register-all-types))` nobody reads would lose the registration. The
guard keeps `md5::*t*`, whose `loop` the judgment cannot see through. BUNDLED libraries keep
the unconditional rule they were audited under.

## The matching rule
A `defpackage` `:export` keyword does NOT anchor a library's API: the scan runs on the resolved
copy, where `PackageResolver.resolveDefpackage` has already replaced the form with
`(quote PKG)`. **Load-bearing**: 62% of the dead cl-postgres defuns are exported, so preserving
that clause list would drop the yield 38% -> 14%.
`anExportedButUnreferencedThirdPartyFunctionIsStillPruned` is the tripwire.

**An UNQUALIFIED bundled name (a prelude defun: `READ`, `SEARCH`) matches a string only as code
text** -- `(name ` / `(name)` or `'name` / `#'name` -- never as a word inside it. As a bare
substring `READ` sat in "already", "thread" and every docstring saying "read", so any Clojure
program kept the prelude reader; its `read-from-string` made `usesRead` true, `usesRead` opened
the dispatch gate for EVERY defun (`anyNameResolvable`), and the ladders then reached each
built-in wrapper -- `random` among them, hence `__ronto_seed_random` in a Worker's module
that draws nothing. Measured 2026-11-25 on `examples/clojure/ring-hello.clj`
(`--no-wasi --optimize=size`): 1,082,489 B -> 577,194 B, the hook gone with them.
Pin: `LibraryDefunPrunerTest#anUnqualifiedNameInAStringCountsOnlyAsCodeNotAsAWord`.

**A QUALIFIED one counts wherever it occurs and a reader would end it** (`namesInText`):
`LINALG:NORM-OF` is another token, and so is the `LINALG:NORM: ` that opens an error message (395
strings of the bundled Lisp). One such message kept `asdf:operate`, and with it the build, make and
test operations, in every program that splices a system. `~` ends a name: `(linalg:norm~{ ~a~})` is a
control string that writes code. 2026-12-27, `--no-wasi --optimize=size`, raw / `gzip -9 -n`:
hello-clack 229,337 / 124,358 -> 217,243 / 118,770, hello-ningle 707,121 / 346,602 -> 683,462 /
336,437. Pin: `#functionQuoteAndQuotedDesignatorAndAStringARunMakesANameOfCountAsReferences`.

**The rules for text are NOT extended to third-party names** (its only hits there are docstring
coincidences): those get exact / `#:`-stripped / whole-string hash lookups, O(1) per literal,
while the ~230-name substring scan stays. **Keywords deliberately do not widen**
(re-evaluation trigger): `(string :foo)` is as valid a designator as `(string '#:foo)`, but
reversing it rescues exactly ONE definition corpus-wide while colliding with 7 unrelated
keyword spellings. One line in `collectReferences`.

## What a string that waits for a maker was worth
Raw / `gzip -9 -n`, 2026-12-30, before -> after:

| program | before | after |
| --- | --- | --- |
| `(println (:read {:read 1 :write 2}))`, `--optimize=size` | 24,592 / 15,144 | 21,452 / 11,866 |
| the program of `clojure-http-spec.yaml`, `--component` | 749,096 / 234,738 | 735,537 / 224,220 |
| the same to the JVM, its two classes | 1,751,496 / 422,809 | 1,552,700 / 360,523 |
| hello-clack | 148,096 / 81,707 | 146,876 / 81,728 |
| hello-ningle | 532,985 / 266,869 | 495,740 / 250,371 |

The first three have no maker; the Workers have one, and lose what the registry of the systems spelled. The same
bytes: httpbin, spring-di, `examples/clojure` text, collections, java-interop, ring-hello and bundled-namespaces.
hello-clack's gzip grows by 21 B while its raw size falls by 1,220: the block boundaries of a deflate over the whole
module move. Each of its sections compressed alone is smaller, by 794 B in all.

Of some 4,750 programs (ci-spec, the specs of the other languages, the documents) 81 keep fewer definitions and none
more: 6,076,332 -> 5,866,804 B of Preview 1 at `size`. 15 of those are 2 to 39 B larger, and none is before its
data are packed (`WasmDataPack`): the strings stand in another order there.

## What the bracketless splices and the shims were worth
Raw / `gzip -9`, 2026-12-27, before -> after:

| program | before | after |
| --- | --- | --- |
| hello-clack | 213,627 / 115,632 | 165,540 / 93,078 |
| hello-tiny-routes | 235,239 / 125,520 | 173,130 / 97,629 |
| httpbin-clack | 219,769 / 118,425 | 170,728 / 95,793 |
| hello-ningle | 672,775 / 326,534 | 617,536 / 299,755 |
| httpbin-ningle | 675,480 / 327,503 | 619,910 / 300,856 |
| httpbin | 73,504 / 38,303 | 72,923 / 37,945 |

The splices alone took hello-clack 229,322 -> 178,294, with the shims 174,387, with the pass ahead
167,583; hello-ningle 707,076 -> 670,125 -> 643,281 -> 628,187. A program of Scheme, Starlark or
Java is the same but for the data pack; Clojure's `macros.clj` 453,933 -> 417,323 (the splices).
`java/spring-di` and the ci-spec cases as one program are the same bytes at `--optimize=size`;
`java/hello-mvcfn` on Spring at `closed` 463,410 / 316,797 -> 463,030 / 316,647.

## The Spring Workers, the corpus and the examples after the levers (2026-12-28)
Raw / `gzip -9`, `9d371a8ffb` -> `3bdc51b75a`, each tree's own sources built the same way:

| program | before | after |
| --- | --- | --- |
| `java/spring-boot-webmvc` Worker, `closed` | 2,778,713 / 1,786,988 | 2,777,292 / 1,785,050 |
| `java/rest-controller` Worker, `closed` | 1,261,402 / 787,097 | 1,260,912 / 786,657 |
| ci-spec cases as one program, default mode | 5,612,452 / 1,614,148 | 5,617,967 / 1,614,433 |

No module grew from the levers. The corpus grows only with its source: the `9d371a8ffb` corpus
with the new compiler is 5,596,867 / 1,610,239 (`ci-spec.yaml` gained 137 lines after
`9d371a8ffb`, 82 before it). The table's `18adc900b1` numbers were already overtaken at
`9d371a8ffb` (rest-controller +1,686 raw, boot -54, corpus +7,920): the rest-controller increase
predates the levers. On the `9d371a8ffb` corpus the new compiler warns `(SETF CI-WRITTEN-UPTO)
is undefined` (one case's `flet` gained its local `(setf ...)` after `9d371a8ffb`); the current
corpus has no undefined-function warning.

Every `.lisp` of `examples/examples.yaml` (128 unique paths, 132 entries), each at its manifest's
wasm / component / no-gc / JVM leg: 76 smaller, 49 identical, 3 not smaller in one metric and all
<= 10 B (`net/magic-8-ball` raw same, gzip +4; `wit/keyvalue/page-hits-server` raw -28, gzip +8,
`--no-prune` 103,709 = before; ch04 `gradient-simplenet` JVM +7 raw). None warns "is undefined" at
either commit.

## Standing relative to `--optimize`
`--optimize` cannot substitute: the WASM/JVM shakers root at exports, and a defun the
funcall-dispatch gate keeps dispatchable (`.kb/optimize-dead-code-elimination.md`) stays
reachable through the ladders. Pruning at the AST level removes a definition regardless of the
gate, and shrinks the UNOPTIMIZED artifact too. **A "dead top-level `let`" rule was measured
and rejected** (`definitionName` returns null for a `let`; 14 occurrences, two dead blocks, 771
bytes of a 1.55 MB module): a top-level `let` is STILL opaque to the pass.

## The parsed-library caches the splice reads from
Every `forms()` / `formsFor()` / `protocolForms()` in `eval` (and `macro`'s `CompileRuntime`,
`FormatRenderer`, `MopProtocol`) parses its bundled source ONCE and keeps it for the life of
the JVM -- a `volatile` field behind double-checked locking, or a `ConcurrentHashMap` keyed on
the feature set. **Every one of them hands back an IMMUTABLE list** (`List.copyOf` at the fill,
or `Collections.unmodifiableMap` over an insertion-ordered map where iteration order is part of
the contract -- `UiopLibrary.build`, because `Map.copyOf`'s order is salted per JVM run).

The rule is not stylistic. Handing back the reader's own `ArrayList` puts every later compile
in that JVM at the mercy of one splice site writing `forms().addAll(...)` instead of
`new ArrayList<>(forms())`, and a cache that grows per compile grows the next program's
function count with it -- silently, without bound, and only in a long-lived JVM, so a single
compile of the same program stays green. `.kb/wasm-function-body-size.md` records the run that
shape would explain. `CompileIndependenceTest` pins the observable half: one program's compiled
bytes must not move because of what else the JVM compiled, interpreted, or compiled alongside.

## The constant-pool dedup
`am.ik.jvm.ConstantPool` mints every entry in one `java.lang.classfile` `ConstantPoolBuilder`
(since 2026-09-29; before, a hand-written pool keyed entries by their serialized bytes), which
answers the existing entry for equal content -- a composite entry by its components' identity,
so sharing cascades, and a long/double's second slot counts once. Doubles compare by value
within one hash: `-0.0` and `0.0` hash apart and stay distinct entries
(`ConstantPoolTest#negativeZeroIsItsOwnDoubleConstant`); a NaN is never deduplicated, which only
repeats an entry. Duplicates are legal in the class format, so dedup needs no flag; nothing in
`am.ik.jvm`/`codegen.jvm` predicts "the next index will be `size()+1`" (grep-verified) and the
wrappers are immutable.

## The surface walks across the rounds (2026-12-20)
`rootSynthesized` built a fresh `Spellings` over every live form each round and re-ran the
surface walks on almost the same forms (round 2 differed by 17 forms of 31,810 in
`rest-controller`'s `WebMvcApplication`, 93 of 93,254 in `spring-boot-webmvc`'s Worker). One
`Spellings` now lives across a prune's rounds and each round hands it only the forms gone live
since; every walk reads each form once (`Spellings.walkedAny` / `walkedMerge` / `walkedWhole`;
`LispPreludeLibraryTest#anIncrementalWalkAnswersAsAOneShotWalkDoes`). Main-thread CPU (probe,
`ThreadMXBean`): round 2 1,109 -> 128 ms (median of 3 / 2), prune 4,378 -> 3,207 ms
(`WebMvcApplication`); round 2 2,581 -> 342 ms, prune 9,687 -> 7,286 ms (`spring-boot-webmvc`
Worker, one run each).

Left: round 1 (1.2-1.3 s WebMvc, 2.65 s Boot) and the prelude's surface fixpoint (1.40 /
3.11 s) still ask the same ~17 whole-program walks once each: names 0.10/0.26 s,
prints-readably 0.10/0.26, wide-element-stream 0.12/0.31 (with opensComputedWideStream
0.17/0.20), make-array 0.10+0.05/0.20+0.11, computed-package-designator 0.09/0.12,
operator-function 0.08/0.12, read-from-string 0.07/0.21, write-to-string 0.06/0.19, setf macro
pair 0.10/0.24, pprint 0.04/0.11, loop 0.04+0.04/0.12+0.11, format 0.03/-, eval-operators
0.04/-. One traversal or a head-symbol index would cut round 1 and the fixpoint by at most
~2 s WebMvc / ~5 s Boot; not done.
