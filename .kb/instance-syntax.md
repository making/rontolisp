# Instances — the object value model, `#S(...)`/`#<...>` printing, the `%obj-*` primitives

**Invariant: a `defstruct` instance, a CLOS instance and a condition instance are ONE value type, and
every read, write, construction and type test of one goes through the `%obj-*` primitives — nothing
else may touch slot storage.** User-facing behavior:
`doc/*/reference/special-forms/{defstruct,defclass}.md`, `doc/*/reference/macros/make-condition.md`.

## The text contract

An instance is self-describing: it carries a `LispLayout` (tag, print name, `STRUCT`/`CLASS` kind,
ordered slot base names, initforms), so the printer needs no registry lookup and all three backends
render it with one fixed loop.

- `defstruct`: `#S(NAME :SLOT value ...)`. `defclass`/`define-condition`: `#<NAME :SLOT value ...>`.
  Slot-less: `#S(EMPTY)` / `#<EMPTY>`. **`NAME` is the type's symbol (`%obj-type`), and each of the
  three printer loops writes it as that symbol**, so its bars, its package and its case are the
  symbol printer's to decide: `#<GEO::|a b|>` under `prin1`, `#<a b>` under `princ`, as SBCL 2.2.9.
  Pinned by ci-spec `instance-type-name-follows-the-current-package`,
  `instances-follow-the-printer-controls-in-a-program-with-no-method` and
  `a-type-name-prints-as-its-symbol-in-a-program-with-no-printer-control`, one for each loop.
- A third layout kind `PATHNAME` is the ONE fixed layout of the pathname value (`.kb/pathnames.md`):
  `#P"namestring"` under `prin1`, bare namestring under `princ` — a per-kind arm in all three printer
  loops, never the slot-name syntax. Seeded layout-only (never in `classes()`, never a struct tag,
  excluded from the `#S` reader directories), and reads back through `#P`.
- The fourth kind `OPAQUE` prints the bare tag `#<NAME>` with NO slots — the render early-returns
  before the slot loop, on every escape mode and all four backends. Its one user is `LispLayout.STREAM`
  (`.kb/read-load-streams.md`): the stream carries a backend-LOCAL handle slot (needed so `equal`
  keeps CL's "two streams are the same only when they are the same stream"), and a handle number —
  a table index on one backend, a WASI descriptor on another — must never reach the output
  (`.kb/emitted-output-determinism.md`). A user `defstruct`/`defclass` can never join the kind.
- **A bare structure** (`LispLayout.bare`, off the header option `(:%bare)`, [defstruct.md](defstruct.md)) prints
  as an `OPAQUE` value does and answers `%obj-print-frame` nil, on every backend; `equal`, `equalp`, `typep`,
  `copy-structure`, the slot accessors and a slot asked by a name the program computes are a structure's. Printed
  to be read back (`RenderCycleGuard.readingBack`, `--dump-ir`) it has its slots. The JVM's kind is `"SO"`: what asks
  for a structure or an opaque value tests the first or the last letter. Not for a structure Common Lisp
  meets: `json-stringify` reads the frame.
  - **On wasm-GC its layout is a NUMBER** (`WasmInstanceLayouts`): -2 for the last registered, one less for each before
    it, so its sign tells it from an address and successive numbers are one run of a search. Only the structures some
    `%obj-new` form of the settled program makes have one (`SettledProgram.tagsMade`; one the prediction misses ends the
    attempt, `InstanceGateRefusal`), so a Java class whose allocator no form of the program calls has no constructor
    (`JavaLowering.structure`; not in a session): 126 of spring-di's 1,409 had a number and no place, a break in every
    run over it, 4,082 B at the size level (2026-12-31). No slot count: `%obj-slots` and `equalp` take the slots array's length, no bare
    structure reserving a cell past its slots.
  - **Its only text is its name**, quote-framed, in a data segment of its own behind every table (`Names`: a word a
    number, `offset | length << 24`, then the texts), read by one function (`_bare_name`): the printer's and
    `%obj-bare-name`'s. What reads neither has no name of it. Last because a hole of `DataPackSegments.CLUSTER_GAP`
    (64 KB) between two segments has only the longer run of them packed.
  - **Two instances' layouts are compared where `equal` is asked of two variables' `(%obj-tag v)`** (`tryEmitSameTag`,
    the prelude's `equalp`), in a program of numbers alone: written where it stands it was 12-25 B more on the Lisp
    Workers, whose tag read is one function.
  - **A record of the kind 4 instead where what is asked is a symbol**: a dynamic program, `%obj-slot-index`,
    `slot-exists-p`, and any `%obj-type` or `%obj-tag` of one argument -- met while compiling with numbers, the program is
    compiled again with records (`-Drontolisp.debug.gate=true`: `unresolved=%struct-`), so a form of the run time a Java
    program reaches must not ask them. `(%obj-tag c t)` asks no such record (`LispMacroExpander.conditionTypeName`).
  - spring-di at the size level: 1,305 records of 5,235 slot names 974,981 / 605,066 -> a word and the tag's text each
    948,606 / 578,389; 933,551 / 564,616 -> numbers 918,223 / 550,806 (2026-12-31, with how a class is found by it,
    [java-frontend.md](java-frontend.md), "That object is found"; raw / gzip -9).
- The `#S`/`#<` frame and each slot key's `:` are LITERAL syntax, emitted under `princ` too (CLHS
  22.1.3.12, matching SBCL); only slot VALUES follow the ambient escape mode, and `prin1`/`princ`/
  `format ~s`/`~a`/`print`/`*-to-string` all agree. ONE exception: a CONDITION under `princ`/`~A`
  renders its `:report` (`.kb/error-handling.md`).
- **A slot key is the keyword as `prin1` writes it, under `princ` too** (SBCL 2.2.9:
  `#S(KS :|k l| 1 :|a:b| 2)`, downcase `#S(ks :|k l| ...)`; `LispSymbol.keywordMemberPrint`).
- **A Scheme record's key is written as its type's name is**: `#S(point :point-x 1)` under `princ`,
  which Scheme's `write` and `display` end in, `#S(|point| :|point-x| 1)` under `prin1`, which reads
  back. The layout says so (`namedKeys`, off the header option `(:%named-keys)`,
  [defstruct.md](defstruct.md)), not the printer: a value of either kind prints the same inside the
  other.
- **`LispLayout.Keys` is what a program has to tell apart** (`ClosRegistry.slotKeys()`): `TEXT` where
  no slot name needs bars, which keeps every byte; `KEYWORD`; `NAME`; `BOTH`, told at run time.
  Raw printers: interpreter `renderUnlabelled`, JVM `_slotKey` (`BOTH`: `_namedKeys` compares the
  layout), WASM `_sym_esc_gc`'s member mode (`BOTH`: the named layouts' records lie last,
  `WasmInstanceLayouts.keywordsBelow`). `prin1` spells both kinds alike, so only the `princ` half
  tells them. `%obj-print-frame` answers strings, keywords or plain symbols; the walks
  (`%pos-instance`, `%pc-instance`) come in the matching form, the interpreter's always `BOTH`;
  json.lisp takes `(%symbol-name ...)` of either symbol. `_rdName`/`_rd_struct`'s keyword colon rule
  goes by `hasBarredSlot()`.
- **The prelude and json.lisp pick their form off the program's definitions**
  (`LispPreludeLibrary.Spellings.slotKeysOf`), the frame off the registry: a definition the scan
  misses hands the walk a symbol it takes for a string (`LENGTH: The value :|k l| is not of type
  SEQUENCE`, a wasm trap), so it reads them at any depth, a `defstruct` in a `let` too.
- Sizes (2026-12-27, raw / `gzip -9`): a Scheme program that only `write`s records 13,441 / 6,323,
  and 14,162 / 6,669 with keyword keys, whose `princ` half needs `_sym_esc_gc`. A `BOTH` program pays
  for telling: +26 raw in the raw printer, about +150 in a walk. A program with no named layout has
  the bytes it had without the rule: hello-clack 343,498 / 174,367, hello-ningle 713,881 / 347,948,
  httpbin 73,962 / 38,205, spring-di `--optimize=size` 1,039,033 / 626,160.
- Pins: the ci-spec cases above, scheme-spec `records` and the three standalone
  `a-record-prints-its-keys-as-its-type-...`,
  `WasmLispCompilerIntegrationTest#compileAndRunInstanceSlotsAndIdentityEqual` (packed records).
- A `#S` slot name is matched by its symbol member name: a keyword's colon is no package marker
  (`:|a:b|` names slot `a:b`), in `StructLiteralFolder`, JVM `_rdName` and WASM `_rd_struct`.
- `(read-from-string (prin1-to-string p))` round trips on EVERY backend. The compiled readers
  resolve the type in a baked directory of every registered layout (JVM `_rdStructs` `Object[][]`
  filled in `<clinit>`; WASM a blob after the `WasmInstanceLayouts` records) by `findStructTag`'s
  exact-then-member-fallback rule; an omitted slot takes a `nil` initform, re-reads a baked constant
  text (`EmittedReaderInitforms`), or signals -- never a silently wrong value. JVM messages match
  `StructLiteralFolder`'s verbatim; WASM signals static messages (trap outside EH mode).
  `.kb/read-load-streams.md`.

## Reading `#S(...)`

CL builds the structure inside the reader; rontolisp reads a whole file up front and `LispReader`
knows nothing about `ClosRegistry`, so reading is split in two:

- The lexer's `#S(`/`#s(` branch emits `Token.StructOpen` and `LispReader.readStruct` builds a
  **`LispStructLiteral`** — type name and slot name/value pairs as written. Only what the reader can
  decide alone is decided there: a non-symbol type name, a missing type name and an ODD slot list are
  `LispReadException`s.
- `StructLiteralFolder` turns each literal into a `LispInstance` against the registry, **per
  top-level form** on both paths — inside `expandTopLevelDefinitions` on the compile path, at the
  interpreter's two top-level `eval` entries via `LispEvaluator.resolveStructLiterals` (a sibling of
  `resolveReadTimeEval`). Per-form, not whole-program: that reproduces CL's rule that the `defstruct`
  must PRECEDE the literal, on every backend. The interpreter's runtime `read`/`read-from-string`
  fold their RESULT through the same folder — `LispEvaluator.registerEval` rebinds the FUNCTION
  binding, not the call sites, so `#'read-from-string` and every library that funcalls it fold too.
- The fold keeps the form's graph ([quoted-data.md](quoted-data.md), "A label's graph"): one instance per
  literal, made before its slots, so a `#n=` label shared by two places or naming the literal from inside
  it ([[reader-features]]) comes out as what it wrote.
- The carrier is a first-class `LispVal`, not a `(%read-struct ...)` marker cons: being neither
  symbol nor cons it rides through `quote`, backquote templates and `#(...)` literals with no special
  case. The fold walks conses AND `LispArray` storage for the same reason.
- Before the fold, `PackageResolver` reads its type name and slot values in the current package, quoted
  or not ([packages.md](packages.md), "Quoted data resolves against the current package"). A run-time
  `read` on a compiled backend reads them as tokens ([read-load-streams.md](read-load-streams.md), "A
  symbol token reads in the current package").
- Fold-time rules (CLHS 2.4.8.13 -- a `#S` literal is the constructor called with
  the given slots as keywords): values are DATA, never evaluated; each slot
  designator is coerced with `(string slot), so a symbol, a string (`"A"`) and a
  character (`#\A`) all name a slot (SYNTAX.SHARP-S.3/.4); a repeated slot keeps its
  LEFTMOST value; `:allow-other-keys` is never a slot and never an error -- the
  LEFTMOST pair naming it decides (case-insensitive base match, so a string
  designator counts too) and a non-nil value licenses every other unknown slot
  (SYNTAX.SHARP-S.6/.7/.8, order-independent: a first unknown is recorded, not
  signalled, so a later marker still licenses it); an omitted slot's initform must
  be a CONSTANT (the fold runs at compile time on three backends, so `(+ 1 2)`
  there is a clear error, not a per-backend divergence); an unknown type and an
  unlicensed slot the type lacks are errors. Slot names match by package-stripped
  base name with the keyword marker dropped, so `:X`, `X` and `PKG::X` all name
  `X`. The compiled runtime readers spell the same rules out: the JVM's
  `_readStruct` bytecode (message-verbatim with the fold) and WASM's `_rd_struct`
  (static messages), both single-pass with a recorded first unknown.

## Consequences of "an instance is not a list"

- `consp`, `listp`, `typep 'cons`/`'list`/`'sequence` are nil on an instance; `atom` is t.
  Internal `%class-designator` returns the instance TAG symbol (`%class-NAME` / `%struct-NAME`);
  `class-of` answers the class METAOBJECT (`.kb/clos.md`).
- **`eq`/`eql` on two instances are REFERENCE identity on all four backends** (CL's rule). JVM
  (`Object[]` identity) and both WASM (`ref.eq`) always were; the interpreter fell through to
  structural `LispInstance.equals` until instances joined conses in
  `Environment.isIdentityAggregate`. It stopped being theoretical when torch's records became
  defstructs: `torch::%t-topo`'s visited set and `torch::%m-collect`'s parameter dedup are `member`
  (i.e. `eql`) over records and BOTH mean identity (`.kb/torch.md`). An `eq`/`eql`
  hash table keys instances the same way on every backend (`.kb/hash-tables.md`).
- `equal` on two STRUCTURE or CLOS instances (a condition included) is IDENTITY on all four backends,
  CL's rule (`LispEquality.equalByIdentity`; the JVM `_equal` reads the layout's kind letter, wasm the
  record's kind); a pathname and an opaque built-in (a stream, a readtable, a random state) stay
  structural, same layout and every slot recursively `equal`. An `equal` table places such an instance
  by its identity, so a key whose slots change after it is stored keeps its bucket, and an `equalp` table
  by its fold ([hash-tables.md](hash-tables.md)). Structural from the tagged-list days until
  2026-11-07, recorded as a deviation to re-evaluate when a real program depends on CL's rule: petalisp
  did, twice -- a table with no test (an `equal` one until 2026-12-04) of layouts whose slots it
  writes lost every key, and its ucons blueprints, whose slots reach a cache holding their children, sent the structural
  `equal` round a cycle until the stack ran out (`lazy-sort`'s kernels).
- `equalp` descends slot-wise on top of that: the prelude compares `(%obj-tag a)` with `(%obj-tag b)`
  and hands `(%obj-slots a)`/`(%obj-slots b)` back to `equalp`, so the cons arm recurses. That is WHY
  `%obj-slots` exists — walking slots by name would drag registry dispatch into every
  `equalp`-using artifact; handing the slots back does not.

## The primitives (`LispNames.OBJ_*`, in `PackageRegistry.CL_INTERNALS` but for `%obj-slot-index`)

| primitive | meaning |
| --- | --- |
| `(%obj-new '<tag> v...)` | build an instance of the registered layout; values past its `capacity` are evaluated and dropped, missing ones are nil |
| `(%obj-ref obj <k>)` | read slot `k` (0-based); a negative `k` counts back from the END of the storage (`LispLayout.TAIL_CELL`, the Gray pushback). `k` may be a COMPUTED fixnum, which counts from the front only and which the caller checks: closer-mop's `standard-instance-access`, and a slot `%obj-slot-index` found |
| `(%obj-set obj <k> v)` | write slot `k`, returning `v`; `k` as for `%obj-ref` (object, index, value in that order). The checked forms (a trailing failure) take a literal `k` |
| `(%obj-is obj '<tag>...)` | t when `obj` is an instance of any of the tags |
| `(%obj-which obj '(<tag>...)...)` | the 0-based index of the first clause, a quoted list of tags, listing the instance's tag; nil for a non-instance or none: one search over the layouts on the compile paths, where `%obj-is` tests each tag (`.kb/java-frontend.md`, "A class's test and a dispatch over many classes are one search") |
| `(%obj-tag obj [t])` | the instance tag symbol, nil for a non-instance; the second argument says that `obj` is of no bare structure (a condition), of which it answers anything |
| `(%obj-bare-name obj)` | the name of the bare structure `obj` is an instance of, a string; nil for anything else |
| `(%obj-type obj)` | the symbol naming the type, `type-of`'s answer for an instance (the layout's `printName`: `PATHNAME`, where the tag is `%PATHNAME`), nil for a non-instance |
| `(%obj-p obj)` | t for any instance |
| `(%obj-slots obj)` | a FRESH list of slot values in layout order, nil for a non-instance |
| `(%slot-values obj)` | a FRESH list of what `slot-value` reads of each slot, in layout order, the unbound marker for an unbound one: `%obj-slots` where the program has no shared slot, no slot-access protocol and no class made at run time (`.kb/clos.md`, "A slot name known at run time"). With the names of the next, `json-stringify`'s walk |
| `(%obj-print-frame obj)` | a FRESH list `(class-p type slot...)` of what the printer writes around the slot values, the type as its symbol and the slot names as strings, or as symbols on the interpreter and in a program with a barred slot name (`LispLayout.Keys`, above); nil where it writes no slot syntax (a non-instance, a pathname, a stream). What the two walks spell an instance from (`.kb/clos.md`), so neither has to render one to find its name |
| `(%obj-slot-index obj name)` | the index of the first slot of `obj`'s own layout that the symbol `name` names, nil for none, for a non-instance and for a non-symbol (`.kb/clos.md`, "A slot name known at run time") |

On the compile path the tag and index must be LITERAL (quoted symbol / integer); every expansion
satisfies that via the private `objNew`/`objRef`/`objSet`/`objIs`/`objTag` builders in
`LispMacroExpander` (`%obj-slots` needs neither). `(setf (%obj-ref o k) v)` is a `setf` place
expanding to `%obj-set`, which is why `slot-value`, `with-slots` and a struct accessor all compose
with `setf`/`incf`/`push` without their own case.

## Per-backend representation

- **Interpreter**: `LispInstance` (layout + `LispVal[]`), a `LispVal` sealed permit, self-evaluating,
  Java's `equals`/`hashCode` structural (what Lisp's `equal` reads for a pathname or an opaque one only).
- **JVM**: `Object[]{ String[] layout, v1..vn }`. The `String[]` in slot 0 is both the layout
  (`{tag, printName, "S"|"C", slot0, ...}`) and the type DISCRIMINATOR: no other value this backend
  produces has a `String[]` there (a cons is `Object[2]` of Lisp values, a function value has an
  `Integer` in slot 0, a ratio is `BigInteger[]`, a character is `int[]`).
  `JvmLispCompiler.LayoutPool` interns one static field per referenced tag ON DEMAND, filled in a
  `<clinit>` merged with the condition channel's.
- **WASM-GC**: `TYPE_INSTANCE` = `struct {mut i32 layoutAddr, mut (ref null $buckets) slots}` (the
  slots field of the slots array's own type since 2026-11-16, `.kb/defstruct.md`) in its own rec
  group, appended after the fixed types, the `--simd` block and the async block so no existing type
  or `FUNC_*` index moves. Layout records live in linear memory (`WasmInstanceLayouts`), one shape a
  module (`Format`), each field one load: WIDE (`i32` words, 24 B + 8 a slot) where `WasmDataPack`
  packs the data on Preview 1 or a component; PACKED (u8 kind, name and tag lengths, slot count; u32
  tag and name offsets; a slot word `len | off << 8`: 12 B + 4 a slot) where the data stays as
  written (a served component) or for a `--no-wasi` module, and every text is under 256 B and
  every slot name below 2^24 (`fitsPacked`, bounded before interning). A `--no-wasi` module keeps
  PACKED even when it packs: on rest-controller `Application` it is 4,997 B smaller raw than WIDE
  (2,229,513 against 2,234,510), and WIDE grew small modules under `MIN_SAVING` (hello-java
  +183 B (3,041 against 2,858), Calc +181). The packed records are one block RESERVED AHEAD of the texts they cite
  (`StringTable.reserveBlob`/`patch`). Measured 2026-12-09: packed records grew a Preview 1 program
  (LZ4 had the zeros: +269 B data); gathered AFTER their texts the Spring Worker's code grew 5.3 KB
  (the condition records' `%obj-new` constants passed 8 KB, a third LEB byte); ahead, -59.8 KB data
  and -1.1 KB code. Alone they grew small Workers' gzip (hello-config +566 B): a wide record repeated
  the wide intern rows of its texts byte for byte, a match deflate took, so the intern rows packed
  in the same word where the records do (until 2026-12-22: the intern table names a string by
  its length since, [symbol-runtime-api.md](symbol-runtime-api.md), and a record's slot words
  are their one copy; every Worker's gzip is smaller with it). The
  print name is interned as a VIEW into the tag's bytes (`StringTable.addTailOf`, ~600 B on a library
  with two dozen types) -- declined when the container is already a tree-shake candidate, since a cut
  `DroppableDataRange` must own its bytes (`LispLayout.printNameOfTag`). Do NOT "simplify" the struct
  to three fields: `{i32, i32, eqref}` with an immutable tail canonicalizes equal to `TYPE_VBLOCK`
  under `--simd` and `ref.test` could no longer tell an instance from a packed-array block.
  `--no-gc` has no instances at all.

**A cell past the declared slots is storage, not value**: `%obj-slots`, the printers, `_equal` and
the `equal` hash all stop at the LAYOUT's slot count (JVM: `String[]` length - 3; WASM: the record's
slot count; interpreter: `slotCount()`), never at the storage length -- the reserved cells
(change-class room, the synonym-stream reader, the stream and Gray-input pushback, a funcallable
instance's function at `LispLayout.FUNCALLABLE_CELL`, `.kb/clos.md`) hold machinery.

**The layout sits at index 0 on the JVM, and NOT in the WASM slot array.** Any per-backend loop over
slots must account for that: the JVM cursor stops at 1, the WASM one at 0. `%obj-slots` got this
wrong on the JVM first and handed the `String[]` layout back as a list element, making the prelude's
`equalp` recurse forever — `compileAndRunInstanceSlotsAndEqualp` pins it.

**Bake-ALL vs demand-intern asymmetry (record, do not "fix")**: WASM bakes EVERY registered layout
into the data segment before Pass 2a; the JVM interns a layout field only for a tag it compiles.
Timing, not taste: `%obj-new` needs the layout ADDRESS as an `i32.const` inside a function body and
the tags a program uses only become known DURING Pass 2, whereas the JVM can add a constant-pool
field any time. The registry is complete after `expandTopLevelDefinitions`, so baking all of it is
the only pre-Pass-2 answer that cannot be wrong. The shake cuts the records no body names
([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "String blob: droppable
ranges").

## The emit gate

`LispMacroExpander.mayCreateInstances(program, closRegistry)` answers "can an instance value EXIST in
this artifact". It gates the WASM struct type + layout blob (`WasmLispCompiler.usesInstances`, which
fixes `instanceTypeIndex`) and the JVM predicates' instance exclusion + `_equal` instance arm
(`Ctx.mayUseInstances`); with the gate off, an instance-free program is byte-identical to a build
that never knew about instances. Only CONSTRUCTION needs it on -- the reading primitives compile to a
constant nil when it is off, so an over-approximation costs one unused type entry and an
under-approximation a second compile (below). The UNCHECKED `%obj-set` compiles
gate-off too, failing as a non-instance fails gate-on (JVM `checkcast`, WASM `unreachable`): no
operand can be an instance then, and a library writes a reserved cell behind an `%obj-is` test
without knowing the gate (`unread-char.lisp`'s pushback). The checked (defstruct) store still
requires it.

- Most of the answer is a scan for `%obj-new`, already spliced by `expandTopLevelDefinitions`. The
  rest are condition sites expanding during BODY compilation, after the gate must be fixed:
  `handler-case`/`ignore-errors` (they synthesize a `simple-error`), `signal` (always a
  `simple-condition`), and `error`/`warn`/`cerror`/`assert` with a quoted type, a literal
  `(make-condition ...)` datum, or -- for `error` -- a runtime datum carrying initargs. **That case split must stay in
  step with `expandSignalDesignator`**; the same analysis written twice.
- **Quoted data names nothing that runs.** Both walks -- the instance one (`mayCreateInstance`)
  and the condition one (`mayCreateCondition`) -- answer false for the datum of `quote` /
  `%unspelled-quote`; only a folded instance literal inside the datum (`#P"..."`, `#S(...)`) still
  counts for the instance walk. Reading a quoted list's head as a call made gray.lisp's
  `(%check-sequence sequence 'write-sequence)` -- and `(print 'write-sequence)` by itself -- route
  condition reports. Pin: `LispMacroExpanderTest#quotedOperatorNamesAreDataNotCallsForTheGate`.
- **A miss compiles the program again with the gate open** (`compiler/InstanceGateRefusal`, both
  backends' attempt loops): a construction no scan saw refuses and names its class or structure, whose
  layout wasm then bakes too. `(coerce <computed lambda> 'function)` alone takes that path: the compile
  runtime's `(setf (fdefinition name) f)` lowers to a `simple-type-error` while the bodies compile.
  `-Drontolisp.debug.gate=true` prints a miss. **Trap: nothing else does, so a construction in a body
  every program carries would compile every program twice and put the representation in it.** A fixed
  layout's (`%STREAM`) construction still fails the compile: its readers have gates of their own. Pinned by
  ci-spec `coerce-a-computed-lambda-expression-to-function` (standalone: another case of the corpus opens
  the gate), `JvmLispCompilerTest#compileAndRunRuntimeResolvedDesignatorsAreFunctionValues` (+ wasm twin).
- Do NOT gate on `closRegistry.classes().isEmpty()` / `layouts().isEmpty()`: the registry seeds 21
  built-in condition classes, so it is never empty. The scan also answers true for
  `read`/`read-from-string`/`load` heads (the emitted runtime reader can construct a PATHNAME
  instance from `#P"..."`) and for `mayCreateStreamValues` (`.kb/read-load-streams.md`).
- **Its sibling completes the exclusion list.** The JVM's cons-shaped predicates
  (`consp`/`listp`/`atom`) answer for an `Object[]` that is not a ratio, not a funcref and not an
  instance -- which left the ASYNC values, also `Object[]`s: a stream and a stream-read token are
  `Object[3]`s headed by an interned marker, and this backend alone answered `(consp a-stream)` = T.
  `JvmEmitHelper.emitAsyncValueExclusion` is that exclusion, gated the same way on
  `Ctx.mayUseAsyncValues` so a program without the async runtime stays byte-identical, comparing the
  marker by IDENTITY exactly as `_streamp`/`_futurep` do. Pinned by the
  `stream-new-builds-a-pull-stream-on-every-backend` ci-spec case; the cost before it was found is in
  `.kb/clack.md`.

## Where the expansions live

All in `LispMacroExpander` (shared by all backends, so the flip had to be atomic):
`expandDefstruct`, `expandDefclass`, `expandSetf`'s struct-accessor and `%obj-ref` places,
`makeClassInstanceTest` / `makeAnyClassInstanceTest` / `makeAnyStructInstanceTest`, the struct
specializer in `singleSpecializerTest`, `expandClassOf`, `expandSlotValue` /
`expandRuntimeSlotValue` / `expandSlotBoundp` / `expandRuntimeSlotBoundp`,
`expandConditionSlotReader`, `buildTypedConstruct`, `expandStringSignal`, `expandObjectSignal`,
`makeHandlerTypeTest`. The only instance construction outside it is the `simple-error` a
`handler-case` synthesizes, built as an AST by `Jvm/WasmHandlerCaseCompiler` and by
`LispEvaluator.synthesizeSimpleError`.

## Tests

`LispEvaluatorTest#structLiteral*` / `#instancePrimitivesBuildReadWriteAndTestAnInstance` /
`#instanceSlotsListsTheSlotValuesInLayoutOrder` / `#equalpDescendsIntoInstanceSlots` /
`#instancePrintsInStructSyntax` / `#classInstancePrintsInAngleSyntax` / `#defstruct*` / `#defclass*`;
`Jvm/WasmLispCompilerTest#compileAndRunStructLiteral*` + `#compileStructLiteral*Fails`;
`JvmLispCompilerTest#compileAndRunInstance*` (incl. `#compileAndRunInstanceSlotsAndEqualp`);
`WasmLispCompilerIntegrationTest#compileAndRunInstance*`; ci-spec `struct-literal-read-syntax` and
`instance-print-syntax-and-identity` (all four backends).

**Every new JVM test must RUN the class**: some verifier failures (an over-lossy merge under
`aaload`) pass the frame pass and only show as a `VerifyError` at run time.
