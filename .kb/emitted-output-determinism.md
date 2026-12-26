# Emitted output is a function of the program, not of the JVM run

Compiling the same source with the same build twice must produce byte-identical output, on every
backend. Byte-identity is how changes are shown to leave unrelated programs alone
(`.kb/library-defun-pruning.md`).

## The trap: `Map.of` / `Set.of` iterate in a per-process-random order
`java.util.ImmutableCollections` seeds `SALT` from `System.nanoTime()` at class-init, so `Map.of`,
`Map.ofEntries`, `Set.of`, `Map.copyOf`, `Set.copyOf` iterate differently between JVM runs. Fine
for `contains`/`get`; a live bug the moment ITERATION order reaches emitted output. Two
occurrences, both fixed:

- `LispMacroExpander.SUBTYPEP_PARENTS` -> `subtypepUniverse` -> `subtypepAncestorTableForms`,
  emitted as `%SUBTYPEP-ANCESTOR-TABLE`. Now `LispMacroExpander.orderedMap`; pinned by
  `LispMacroExpanderTest#theRuntimeSubtypepTableIsEmittedInLatticeDeclarationOrder`.
- `SpecialVarCollector`'s three standard-stream specials passed as a `Set.of` to
  `collectDynamicallyBound`, whose `progv` over-collection arm is the order both backends mint
  globals in — eight compiles of one six-line program gave three distinct `.class` and three
  distinct `.wasm`. Fixed by TYPING the order: `SEEDED_STREAM_SPECIALS` is an unmodifiable
  `SequencedSet` and the parameter is declared `SequencedSet`, which no `Set.of`/`Set.copyOf`
  satisfies. `WitImportDirective.defpackageForm` took the same tightening. Pinned by
  `SpecialVarCollectorTest#aProgvProgramSeedsTheStreamSpecialsInAFixedOrder`.

`ClosRegistry` is the model to copy: every map a `LinkedHashMap`, `classes()` documented "in
definition order".

## Sweep status
Every such site in `src/main/java` walked twice (313, then 384 sites; 0 in `src/web/java`), and
neither walk found a third emission-reaching site. A third came later:
`ClosRegistry.VALUE_LAYOUT_CLASS_NAMES` (added 2026-11-05), a `Map.of` whose entries
`expandClassOf` turns into `class-of`'s arms on both compiled backends. It was found 2026-11-07
when two builds of one clack Worker differed in five ASDF bodies, and is now a `SequencedMap`,
pinned by `LispMacroExpanderTest#classOfTestsTheValueLayoutsInDeclarationOrder`. After the fix the
concatenated `ci-spec` corpus (Preview 1, component, JVM) and every size-report and Worker row
compile byte-identically twice. `am.ik.wasm` holds no hash collection at all. Four
are one careless refactor from the same bug: `BuiltinFunctionWrappers.REFERENCE_GATED_FUNCTIONS`,
`WasmSocketsRewrite.SYNC_DISPATCH`, `UiopLibrary.RESOURCES`, and the `LinkedHashSet` chains in
`FreeVarAnalyzer`/`GlobalVarCollector`.
A sixth was closed: `LibraryDefunPruner`/`ConstantCaseArmPruner.spellingsOf` now share
`PackageRegistry.spellings`, a fixed-order `List.of` (external `pkg:member` first, then internal
`pkg::member`); pinned by
`PackageRegistryTest#bothSpellingsOfAQualifiedNameComeBackInAFixedOrder`.
Another reached emission through a sort: `EvalMacroRows.operatorsOf` filled a `TreeSet` and
returned `Set.copyOf` of it, and `select` queues the `%EVAL-SCOPED-*` definitions in that order.
One `eval` program compiled in eight processes gave four modules and four classes, all of one
size. The method now returns a `SequencedSet`; pinned by
`EvalReferencesTest#aFormReadAtRunTimeCanReachTheWholeTable`.

`JvmLinkage.Table`'s `Map.copyOf` maps do order the globals of a run-time fragment
(`.kb/jvm-run-time-lowering.md`), a class made inside the running program and never written; the
table an output carries is encoded through `TreeMap`s.

**Sweep by reversing, not by repeating.** Repeated compiles show a site only when two processes
happen to differ. A Java agent that turns `Set.of`/`Map.of`/`copyOf`/`ofEntries`/
`toUnmodifiableSet`/`toSet` and `new HashSet`/`HashMap`/`IdentityHashMap` in `am.ik.*` into
collections iterating sorted in one run and reversed in the next shows every site the program
reaches in two compiles. Measured 2026-12-26, no site left:

- the front end alone (`--dump-ir`, which costs about 15 ms a program in one process): every
  ci-spec case, 109 Scheme, 12 Starlark, 166 Clojure and 65 Java spec programs;
- whole outputs: the concatenated corpus (Preview 1); the 170 cases that spell `eval`, `compile`,
  `load`, a `coerce` to `function` or `uiop` (Preview 1, JVM); the 45 of them that carry `%EVAL-*`
  rows also as a component and under `--no-wasi`.

Not swept: the other Clojure and Java spec programs, the back ends outside those cases.

Parameters that genuinely carry emission order are all typed `SequencedSet`:
`SpecialVarCollector.collectDynamicallyBound`, `JvmDynVarRuntimeBuilder.build`,
`JvmRawGlobals.collect`, `WitComponentTypeEncoder.encode`, `WitImportWorldEmitter.iface`,
`WitImportDirective.defpackageForm`.

## Rules
- A collection whose iteration order can reach emitted bytes, generated AST or WIT text must be
  insertion-ordered (`LinkedHashMap`/`LinkedHashSet`/`orderedMap`) or explicitly sorted. Never
  `Map.of`/`Set.of`. `Set.copyOf` of a sorted set is unsorted again: hand it out through
  `Collections.unmodifiableSequencedSet`.
- Say it in the TYPE, not a comment, when the collection crosses a method boundary: declare the
  parameter and field `SequencedSet`/`SequencedMap`. Both bugs above were a `Set.of` passed to a
  `Set` parameter.
- A plain `HashMap`/`HashSet` is deterministic for a given key set (`String.hashCode` is
  specified) — but only while its keys have stable hash codes; identity hashes vary per run.
- **Filesystem order (`Files.list`, `File.listFiles`, `Files.walk`) is not an order. Sort it.**
  `cli/FormatCommand` and `eval/DistClient.addAsdDirs` do; the latter's quicklisp `.asd` search
  path was host-directory order, so it varied per HOST rather than per run. Pinned by
  `DistClientTest#theAsdDirectoriesOfAReleaseAreSortedWhateverOrderTheHostWalkedThemIn`,
  `#aReleaseDefiningOneSystemTwiceResolvesToItsTopLevelAsd` (a top-level `.asd` beats a nested
  one) and `#aVendoredCopyDoesNotShadowThatLibrarysOwnReleaseInEitherQuickloadOrder` (a release
  contributes the `.asd` files its dist index names, per DIRECTORY — `.kb/dists.md`).
  `eval/SourceLoader.list` is unsorted but only feeds the runtime `directory` built-in, which CL
  leaves unordered.
- Generated temp names (`__mv<N>`, `__db<N>`, `__flet<N>`, `gensym`) may legitimately renumber
  when macro-time evaluation changes (`.kb/flet-labels.md`, `.kb/gensym-macroexpand.md`), and
  across two DIFFERENT compilers; renumbering across two runs of the SAME compiler is this bug.
  Two compiles at once (`cli/ForkedCompile`) keep it: the second thread's counters are its own,
  continued from the forking thread's (`macro/NameCounter`), so no name depends on how the
  threads interleave.
- Sibling invariant: what the emitted program PRINTS must not vary either. The way to break it is
  to let a host `toString` reach a printer (the default ends in an identity hash) — the JVM
  backend did that for a hash table and still does for the mutex handle, hence
  `.kb/mutexes.md`'s opaque/unprintable handle; the fix shape is in `.kb/hash-tables.md`.
  The same rule settled the two remaining backend-dependent printables: a FUNCTION value prints
  the registered NAME (never a funcId or closure address; `.kb/core-representation.md`, "A function
  value prints its registered NAME") and a STREAM the plain `#<STREAM>` tag (never its handle — a
  table index on one backend is not an address on another; `.kb/read-load-streams.md`). The ci-spec
  case `function-and-stream-values-print-one-text-on-every-backend` is the standing pin.

## Why CI cannot catch this
`native-image` freezes `ImmutableCollections.SALT` at BUILD time, so the native binary is
reproducible even when the JVM build is not; `CiSpecE2eTest` runs the native binary and `./mvnw
test` compares behavior, not bytes. Check it the way the bugs were found: compile the same program
N times with `java -jar` and compare bytes, to a FIXED output path (the emitted class name derives
from the `-o` path) from a FIXED source path (a module embeds its source file's path as a string; since
2026-12-16 location lines name only the simple file name, so a class does not vary with the
source path -- `.kb/source-positions.md` Phase 5).

**Comparing two BUILDS (a refactor that must not change output) has one more variable: the build
itself.** `am/ik/rontolisp/version.properties` carries the build timestamp and git commit, and a
program that calls `(rontolisp:version)` -- the `ci-spec` corpus does -- embeds them: two builds of
the SAME commit emit same-size, different-byte modules. Copy one build's `version.properties` over
the other's before comparing. Done that way on 2026-09-24 for the WASM compile-CPU series
(`.kb/wasm-ref-type-fold.md`, `.kb/optimize-dead-code-elimination.md`): the corpus at every level
and WASI mode, plus the ~3,000 programs `WasmLispCompilerIntegrationTest` compiles, byte-identical
at every commit.

**A module holding a start-up image holds the time of its compile**
([startup-image.md](startup-image.md), "The run"): two compiles of one closed Spring Worker
by one compiler differ in 11-12 bytes of one size, an `i64` and the time in the log's text
twice (measured 2026-12-13, hello-mvcfn-spring's Worker). With `SOURCE_DATE_EPOCH` set, or
`project.build.outputTimestamp` under the Maven plugin, they are one module: two `mvn clean
package` of hello-mvcfn `-Pspring` and of rest-controller are byte-identical (module and
component, 2026-12-15), and equal the CLI's from the source directories under the same clock.
Without either, compare such modules by size.

**Through the e2e suites** (a `-Drontolisp.binary` driver keeping each build's outputs):
`FetchSpecE2eTest` writes each program into a temp dir with its origin's and its peers' ports,
picked per run, so both builds compile in one run from that one source (the second beside the
first, `-o` a file of the same name in a side directory: a wasm module does not hold the
directory); `ExamplesE2eTest` compiles from the worktree, so both runs from one worktree. A
shell driver `exec`s the compiler where it keeps no output: the suite destroys the driver, and
an interpreter leg's server, its child, runs on.
