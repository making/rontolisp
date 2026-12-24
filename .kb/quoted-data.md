# A quoted datum is ONE shared constant, on all four backends

**Invariant: every evaluation of one `quote` site answers the SAME object on the
interpreter, the JVM and both WASM backends** -- `(eq (f) (f))` is `T` for
`(defun f () '(1 2 3))`, and a write through the datum is visible next evaluation (CLHS
leaves writing into a literal undefined). Complement of `.kb/array-literals.md`: a BARE
array literal is a CONSTRUCTOR (fresh per evaluation), the same syntax under `quote` a
CONSTANT.

- Only quoted AGGREGATES are memoized (cons, general array, instance, packed float/int
  array); atoms keep inline emission. Both compile paths key the memo by the DATUM'S
  IDENTITY (`IdentityHashMap`), so textually equal quote sites stay distinct while a macro
  splicing ONE template datum into several sites shares one constant.
- **Interpreter**: `LispEvaluator.evalQuote` and `eval`'s `LispInstance` arm hand the
  datum back verbatim and MUST -- `(quote <value>)` is also the live-value splice
  (`quoteValue`). Fresh-per-evaluation is rejected, do not re-attempt: it breaks
  `read-sequence`.
- **JVM** (`JvmQuoteCompiler` + `JvmQuotePool`): one SLOT per datum in a class-wide
  `Object[] _qd`, named at the site by an int operand and built lazily there: `_qd(slot)`, on null the build, then `_qdSet(datum, slot)`. A slot holds
  the datum wrapped in a `java.util.Optional`: its final `value` publishes the whole
  datum fully built to a thread that reads the slot without synchronizing (JLS 17.5), so
  the read is a plain load. `_qdSet` is `synchronized`, creates the table on first use and
  answers the datum already in the slot if a racing thread stored first, so every
  evaluation sees one object even under a race. See "The JVM table" below. A string
  constant past one `CONSTANT_Utf8` (any string, not only a quoted one) takes a slot too,
  keyed by CONTENT, built by joining its pieces (`.kb/jvm-method-size-limits.md`).
- **WASM, Preview 1 and component** (`WasmQuoteCompiler` +
  `WasmLispCompiler.QuoteGlobals`): one `(mut (ref null eq)) = null` global per datum,
  appended AFTER every fixed-index global, filled lazily. The allocator is
  shared into `WasmAsyncEmit`'s fresh contexts so async resume bodies reach the one
  table. At an optimizing level the global of a datum made of numbers, characters and `nil`,
  and of `#'f`, is immutable and holds it from the start
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "An object an
  initializer makes").
- **At the size levels a wasm site calls the constant's one reader** (2026-12-10,
  `WasmQuoteCompiler.emitSlot`): the read, the build and store while the global is null, the
  read again are a function per constant (`builderFunction` under `QuoteGlobals.readerKey`),
  which the single-call-site move puts back where one site names the constant. `#'f`'s box is
  such a constant: the function a Java `throw` hands the run time was 23 B at each of the
  rest-controller Worker's 2,404 throws, a list of six symbols 66 B at 291 sites. That Worker
  4,607,352 / 1,410,761 -> 4,531,418 / 1,404,712 (raw / gzip -9); `(funcall g #'car)` 30 -> 15 B
  a site. Not inside a build, not at the speed levels (a frame on the read). Pin:
  `WasmLispCompilerTest#anInstanceSiteDoesNotCarryWhatEveryOneOfItsKindDoes`.
- **Trap: the JVM build must stay lazy at the site, not a `<clinit>` initializer.**
  The writer shakes on every build; with the injected wrapper defuns' package-registry
  constants pinned by `<clinit>` the class balloons. Do not
  "simplify" this into the `LayoutPool`/`BigIntPool` `<clinit>` shape. The same holds for
  the table itself: `_qdSet` creates it, so the field and both helpers go with the last
  surviving site, where a `<clinit>` allocation would pin them in every class whose
  quoted datums all sat in dropped wrappers.

## The JVM table
Until 2026-09-27 each datum was a volatile static field `_qd$N`, three constant-pool
entries apiece (`Fieldref`, `NameAndType`, name). Those were the one per-SITE pool cost in
the ci-spec corpus class (`JvmDeadMethodEliminationCorpusTest`, `--optimize=off`), whose tripwire
kept forcing ci-spec rows to be cut; the table replaced the fields on 2026-09-27 and the
corpus class's pool and size shrank accordingly.

Nothing else in the pool is per site: the `String`s are symbol
names and string literals, each deduped class-wide (the quote-framed ones are
the runtime's string representation, some also spelled as a bare symbol name -- a
representation cost, not a site cost), and the own-class
`Methodref`s are one per callee (`_lambda_N`, `_fx$N`, ...).

**The corpus is split, and the one-class tripwire is gone (measured 2026-10-31).** The
corpus class's pool count (`--optimize=off`, build info included) had a tripwire under it:
52,000 until 2026-10-07, 54,000 until 2026-10-17, 61,000 until 2026-10-30, 63,000 until
2026-10-31, 64,000 for a day (59,131 entries on 2026-10-17, 61,217 on 2026-10-30, 63,387
on 2026-10-31). It guarded that the corpus stayed ONE class, the only shape the
run-and-compare then covered: past 65,534 the class splits instead of failing
(`.kb/jvm-method-size-limits.md`), and the harness wrote only `Test.class`. On 2026-10-31
ci-spec growth tipped it: `Test` 61,223 entries + `Test$Part1` 26,149 at `off`, 61,222 +
26,049 at default, and the run died on `NoClassDefFoundError: Test$Part1`. The tripwire
could not fire: it read `Test`'s own count, which the splitter caps at its budget
(`MAX_INDEX - RESERVED_ENTRIES` = 61,438) below the alarm. Now the harness writes every file
`runtimeClassFiles()` returns beside the class and runs, shrinks and OSR-checks the class
and its parts, so the split shape is covered and the tripwire went with what it protected. Raising
it again would have made it a budget per ci-spec row, which it never was.

Other costs of the change:

- **Speed.** The volatile field could not be hoisted; the plain read through the final
  field can, and the hoisted read is measurably faster on a
  `member`-heavy defun called in a tight loop. `AtomicReferenceArray` was tried first and
  read no faster than the plain array, so
  the wrapper costs nothing and the volatile ordering was the expense.
- **Small programs** pay the table's fixed part once. A field
  cost per datum, so the table is smaller past ~15 datums; `(print (+ 1 2))` is
  unchanged.
- The site replaces `GETSTATIC` /
  `DUP; PUTSTATIC` with two `int` operands and two calls; the corpus class still shrank with the fields gone.

## A BARE instance literal shares the same slot
**Invariant: a `#P"..."` / `#S(...)` in CODE position -- outside any `quote` -- is one
shared constant per site on all four backends.** The one literal family not following
`.kb/array-literals.md`'s freshness rule: an instance is self-evaluating (CLHS 3.1.2.1.3),
so the compile side meets the interpreter. Same memo, via
`Jvm/WasmQuoteCompiler.emitSharedConstant`, called from `compile` (quoted aggregate) and
`compileLiteralInstance` (bare). Costs orphaned null globals on wasm
(`WasmTreeShaker` does not drop globals), nothing on the interpreter.

## A long list is built in runs (wasm-GC)
`WasmQuoteCompiler.compileQuotedCons` pushes every car, the tail, then one `struct.new` per
cell -- for up to `QUOTED_RUN` (16) cells. A longer list is built from its tail a run at a time,
the list so far carried through one local, so the operand stack never holds more than a run's
cars. The cost is what Cranelift does with a deep stack across CALLS: a symbol or string car is
a call, and every value live across it is spilled and listed in its stack map: on `wasmtime
compile` of a long literal symbol list, building every car first compiles far slower than
runs, and the gap grows with the list length.

A list of NUMBERS (no calls) never cared: every car first compiles as fast as runs. Runs of 64
compile slower than 16 on hand-written modules; 16 costs a few bytes per run,
and a list of 16 or fewer is
unchanged. A vector of lambdas (`WasmArrayCompiler.compileVector`) is built in runs of 16 too, of 256
at the size levels, where a run whose numbers count by one is a call
([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "The numbers of the function
values").

**What is left is not the stack.** Wasmtime's compile time grows with the square of the GC
allocations in ONE function, whatever the stack does: the same cells
split into helper functions of 64 compile in a fraction of the time, and
N x `struct.new` of an EMPTY struct -- no rontolisp in it -- shows the same curve. Those numbers are under the
DEFAULT collector, which in wasmtime 49 is `copying`;
`drc`, `null` and single-pass regalloc all compile the same module far faster. Unchanged on
51.0.0 (2026-11-22, the reducer's `empty` kind, best of two `wasmtime compile`s): 1.49 /
4.85 / 15.82 s at 5,000 / 10,000 / 20,000 against 49.0.0's 1.34 / 4.98 / 16.65.
Generators: `.todo/artefacts/955-wasmtime-compile-quadratic-in-allocations-per-function/`
(the reducer, and an upstream report that is drafted but not filed).

**Long data is NOT split into helper functions (measured 2026-09-24).** Real programs do
reach thousands of allocations in one function, but those functions never set the compile
time. Across every GC-wasm leg of `examples/`:

- Most programs stay at or below 317 allocations per function (`llm`).
- The HTTP Worker family goes higher, because its baked data is one function per datum:
  5,813 allocations in the ningle Worker's `%asdf-registry%`, 4,692 in its
  `%class-meta-table`, and 3,493 in tiny-routes.
- In tiny-routes and clack a different function compiles for as long or longer. In ningle that
  was fast-http's `parse-request`, while landing pads wrote back every local (gone,
  `.kb/wasm-landing-pad-refresh.md`). Since then
  ningle's slowest function IS the `%asdf-registry%` datum, whose body did not change.

Parallel compilation hides the datum's cost: on ningle the split would shave only a small
part of the wall time, and nothing on a machine whose cores are all busy. That is not worth a new emission shape, so the split is not built. It becomes
worth building when a datum's function sets a module's wall time by seconds (past about
10,000 cells it does). The split then builds such a datum in helper functions,
one per run, each taking the tail and returning the list; a tree splits per subtree. A helper
is larger than `WasmInliner.MAX_MOVED_BODY`, so the inliner leaves it out of line.

## A label's graph reaches one constant
**Invariant: a node reached twice in one literal is one object on all four backends, and a
circle stays a circle** (2026-11-05). `compiler/QuotedGraph` walks a datum by identity and names
the aggregates it reaches twice; a tree has no name and emits exactly what it did. With names,
`compileDatum` builds in two steps through an array of the named nodes held in one local: every
named node empty (a cons with nil fields, an array with no elements, an instance with its layout;
a packed array finished), then every one filled, where a named node reads the array. Every circle
runs through a named node, so a spine, an element or a size estimate stops there. The JVM cuts the
steps by `QUOTE_CHUNK_BUDGET` and passes the array to each `_ql$N` builder as an extra argument,
and a named spine chunk does the same. The root still goes through `_qdSet`: nothing is published before
the build ends, and the final field covers the graph (JLS 17.5). Source circles reach here as a
`LispCircularLiteral` ([reader-features.md](reader-features.md)), a macro's sharing as it is.

`StructLiteralFolder` keeps the graph: nodes with a path to a literal (a predecessor walk back from
the literals) get one copy each, made before its children, and every other node stands. A form with no
literal costs one identity walk. `LiteralArrays` copies each nested array once for the same reason.

## A node two literals reach is one object
**Invariant: a node reached from two literals of a program is one object on all four backends**, a
`#n=` label in two quotes or a macro's constant spliced into two (CLHS 3.2.4.4), and a circle between
them closes (2026-11-05, against SBCL). The interpreter has it from the reader's identity.

The compile backends need the sites before a body compiles: `compiler/QuotedSharing.of`, in front of
Pass 1, walks the program for its literals (a `quote`, a bare instance, a circle) and finds what two of
them reach. Those nodes are closed downward, since what a shared node reaches is reached twice too; a
literal keeps the nodes only it reaches. A connected set of shared nodes is a UNIT, with a graph naming
the nodes the literals come in through. Its slot (`_qd`, a wasm global) holds the array of named nodes,
built whole by whichever read runs first, and a read is the slot plus one array read: racing first
builds settle in `_qdSet` on one whole unit. A literal holding a shared node stops there and reads it
(`QuotedGraph.stopsAt`), so its private part stays behind its own slot, and the shaker drops a dead
site's part with it. A site made in Pass 2 builds what it holds, except an entry.

An array in code position is a constructor, so its elements stand for it: each non-array element it or
an array inside it holds is an entry, which keeps it one object across evaluations as the interpreter's
`LiteralArrays` does, and the array itself is built even when two quotes share it.

**The cost, measured 2026-11-05 before the build.** The todo this came from feared the frontends reuse
sublists between quote sites and every program's emission would move. Census over ci-spec's `cases:` as
one program and the 219 examples that compile on their own: ci-spec has 5,089 literals in 1,750,948
conses of code and 4 nodes two of them reach; 208 examples have none; the most is `jvm/cffi-sqlite` with
15 (31 literals), and what they are is type specifiers (`(UNSIGNED-BYTE 8)`) and a template's sublist.
The census counted two quotes reaching a node, not a list in an array literal, which is an entry too.
With neither `QuotedSharing.of` answers null and nothing else changes; a unit costs one read per
reference over what each literal built on its own. The walk is one identity pass, about 1 s on ci-spec's
program on a loaded machine.

**The code conses the walk has met are a top-level form's own** (`QuotedSharing.literals`,
2026-12-23): code two forms share is walked again by the second, its literals found already, and an
array in code position is opened once (the units are the same as with one set). One identity set over
every code cons of the Spring Boot Worker's program was 1.7 s of the native binary's main thread, 1.0
of it the table growing and rehashing; a form's own set, 188 samples of the walk down to 51 (10 ms
each, the compile's JFR).

A unit's build is one function each read calls when the slot is empty (`_qu$SLOT` on the JVM through
`JvmEmitHelper.emitSharedCall`, an arity-0 function on wasm, `WasmQuoteCompiler.unitBuilder`), so `k` reads
of a unit of `n` nodes cost `k` calls and `n` nodes once (2026-11-06). The read held the build inline until
then, `k * n`, harmless while the census held: coalton's library, whose environment updates share their
types as literals since `make-load-form`'s saving-slots objects stay literals
([make-load-form.md](make-load-form.md)), made one unit of them read from every update, and the JVM
compile ran out of a 40 GB heap.

## Not covered
Two DIFFERENT quote sites spelling the same text are not `eq` (CLHS permits but does not
require coalescing). `--no-gc` is scalar-only (`.kb/no-gc-scalar-wasm.md`). Two more, both measured
2026-11-05 and `T` on SBCL:

- A top-level `progn` in a package other than `cl-user`, with a label across two members, only one of them
  holding a macro call: the walk (`UserMacroExpander`) resolves that member and leaves the other's spelling
  for the compilers' resolver, so two copies are made. `NIL` on the compile backends.
- An array inside a bare array that two quotes also share is read from the unit, not fresh, on the compile
  backends.

## Tests
ci-spec `quoted-datum-shared-cross-backend`, `instance-literal-shared-cross-backend`,
`reader-label-sharing-and-circles-in-a-constant`, `reader-label-shared-between-quote-sites`;
`LispEvaluatorTest.{aQuotedDatum,anInstanceLiteral}IsOneSharedConstantOnEveryBackend`;
`{aQuotedDatum,aBareInstanceLiteral}IsOneSharedConstantAcrossEvaluations` in
`JvmLispCompilerTest` and `WasmLispCompilerIntegrationTest` (Preview 1 AND component).
JVM table: `JvmLispCompilerTest.aQuotedDatumCostsNoConstantPoolEntryOfItsOwn` (3 and 300
datums, one pool size), `aRacingFirstBuildOfAQuotedDatumAnswersTheDatumThatWon`.
Long strings: `LongStringConstantFixture` (interpreter, JVM, Preview 1 and component).
Runs: `WasmLispCompilerTest.aLongQuotedListKeepsNoMoreThanOneRunOfCellsOnTheOperandStack`,
`WasmLispCompilerIntegrationTest.aQuotedListLongerThanOneRunIsTheSameListAndStillOneConstant`.
