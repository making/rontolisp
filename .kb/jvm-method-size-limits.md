# JVM backend: no emitted method may outgrow the 64 KB code limit (a branch past the 16-bit offset is written in its goto_w form), a program past one class's 65534-entry constant pool or 2,000 String constants is split into `$PartN` classes, and every class is written through `java.lang.classfile`

Scope: JVM backend (`codegen.jvm`), HARD format limits, and the writer that enforces them. WASM
sibling: [wasm-function-body-size.md](wasm-function-body-size.md). Run
`-Drontolisp.jvm.debug-method-sizes=true` (the 40 largest bodies plus every computed-typep
expansion) first when a large program trips the guard; `-Drontolisp.jvm.debug-write=true` prints
the write phase's time and every written class's size, pool count and String entries.

## The four format limits
- **Branch offset, signed 16 bits** — a branch that does not reach is written in its long form
  (`goto_w`, or an inverted short branch over one) by `am.ik.jvm.CodeReplay.farBranches`, a
  fixpoint over the method's records (widening one branch moves every later instruction). Every
  emitter branches to a `MethodCode` label; the branch record names the label, so no offset is
  ever encoded (the raw-list `patchBranch`, which threw, is gone). NOT the writer's own
  relaxation: see "Emission on java.lang.classfile" below.
- **Code array <= 65535 bytes** (JVMS 4.7.3). HARD; `JvmClassSplitter` rejects the emitted body
  loudly, naming the method, and the API rejects a written one the relaxation grew past it. A
  single enormous USER defun cannot be outlined.
- **`sipush` operand is signed 16 bits.** `JvmEmitHelper.emitIntConst` used to truncate
  silently into a class that VERIFIES and computes the wrong number — reachable via a character
  above the BMP (`.kb/characters-code-points.md`). Now `ldc`/`ldc_w`; `MethodCode.loadConstant`
  refuses a value past the short range (the caller `ldc`s an Integer entry, as `JvmQuotePool`'s
  table size does), and `MethodCode.loadConstant(cp, value)` is that choice in one call. A
  function id passes it: the clojure-spec corpus reached 33,246 functions on 2026-10-29 (g97)
  and the dispatchers' search trees (`JvmRuntimeBuilder.emitSegmentRouter`/`emitDispatchTree`)
  and the eval registry's rows refused it (`not a short: 33246`); they take the pool overload
  since (`MethodCodeTest#anIntPastTheShortRangeIsNotAPush`, the corpus's JVM leg).
- **65534 constant-pool entries per CLASS** (`ConstantPool.MAX_INDEX`). Every distinct integer
  literal costs TWO entries (boxed `long` = `CONSTANT_Long`); ~25,000 distinct numbers suffice.
  Not a program limit: past it the program is SPLIT (below). The limit is checked where a class
  is written, never where an entry is minted.
- **65535 bytes of modified UTF-8 per `CONSTANT_Utf8`** (JVMS 4.4.7; U+0000 two bytes, a
  supplementary character six). `ConstantPool.utf8Entry` refuses past it where the entry is
  minted. Not a program limit for a string constant: `compileUnspelledLiteral` loads a longer
  one (a literal, a symbol name, a packed baked-package universe) as `ConstantPool.utf8Pieces`
  -- cut between code points -- appended and `intern`ed once behind a content-keyed slot of the
  quoted-datum table (`JvmQuoteCompiler.emitLongString`, `.kb/quoted-data.md`), so every site
  answers the object an `ldc` of the whole would have. A program with no such constant is
  emitted byte for byte as before. `JvmSourceSites`' tables use the same cut. A table searched
  for a whole line (the reader's re-exports) is cut between two lines instead
  (`ConstantPool.utf8Tables`), and each string is searched in turn.

## How a class is written
The class is assembled as data, `am.ik.jvm.ClassDefinition` (header, fields, methods whose
bodies are the emitters' `MethodCode` records, with their line tables), and
`am.ik.jvm.JvmClassSplitter.write` writes it -- every class the backend generates, the
`java:` interface implementations included:

- **One master pool.** `ConstantPool` wraps one `java.lang.classfile` `ConstantPoolBuilder`
  for the whole program; an instruction record names its master entry itself, so no index is
  ever encoded and none can be cut. The builder refuses nothing as entries are added -- only a
  pool being WRITTEN is held to 65535 (`Constant pool is too large`).
- **The scan** (`JvmClassSplitter.Scan`) reads every body's entries once: the own-call
  graph (`OwnCallGraph`) answers `unresolvedSelfMethods` (the gate check, on every build) and
  the shake (every `--optimize` level but `off`), and each method's closure of master entries
  is what placement counts: a list of indexes, not a `BitSet` over the master pool (a Spring
  Boot application's tests, 74 MB of classes: 17.4 GB at the peak, 4.9 GB as lists, the
  classes byte-identical, 2026-12-31).
- **Each class is built with a pool of its own** (`ClassFile.build`, a fresh
  `ConstantPoolBuilder`), holding exactly the entries its members reference in write order --
  so `--optimize=off` output is compacted too. `CodeReplay` plays every body's records into
  the `CodeBuilder`: branch targets and handler ranges become labels, a master entry is re-minted
  in the class's pool as its instruction is written (an `ldc` takes the width its index there
  needs, both ways), a local's load/store, an `iinc` and an int constant take their SHORTEST
  form (as `CodeBuilder` writes them), and the frames, `max_stack` and `max_locals` come from
  `StackMapsOption.GENERATE_STACK_MAPS` over `StackMapFrames.resolver`
  ([stack-map-frames.md](stack-map-frames.md)). Nothing is decoded: no code bytes exist before
  the class's own.
- **The decision**: what the class keeps (after the shake) summed over master-entry closures;
  within `classPoolLimit` (the format limit) it is written as one class. Past it, or when the
  frames' own entries overflow a class that fit, it is split.

## A program past one class's pool is split
**Invariant: a program whose kept members fit one class file and hold at most 2,000 String
constants ("A class's String constants" below) is one class; one that does not is its class plus
`Name$Part1`, `Name$Part2`, ..., each with a pool of its own.** mito's
`MitoE2eTest` probe (mito-core + migration + dbd-postgres) outgrew one class's pool at
`af1c467fe` (2026-08-28, the
bignum pool tipped it), and the program keeps growing -- hence a split, not a diet. The quoted datums are one table
since 2026-09-27 (`.kb/quoted-data.md`, "The JVM table"): by arithmetic, not re-measured,
3 x 3,747 = ~11.2k entries out of the probe's pool; the split stays the answer for the rest.

- **Placement** (`JvmClassSplitter.place`): the class keeps every field and each method found by
  name or by class identity: `main`, jvm-export wrappers and their defuns,
  `REFLECTIVELY_FOUND_METHODS` (`_apply`/`_strv` for the bridges' `getDeclaredMethod`,
  `_gpuMaterialize`/`_gpuWritten` for `RontoFloatArray`'s MethodHandles), plus by the
  splitter's own rule every instance method and initializer, `synchronized` method (monitor =
  class) and `MethodHandles` caller (lookup = class). The rest goes in DECLARATION order into
  the class while it has room for the method's entries and its String constants, then into parts
  (a part takes its first method whatever its strings); budget `MAX_INDEX - RESERVED_ENTRIES`
  (4096: the frames' Class entries, the parts' own).
- **Re-pointing**: a `Methodref` or `Fieldref` to a moved member is re-minted naming its part
  as the call or access is written (a per-master-index map, resolved in `CodeReplay`'s operand
  function); members lose `ACC_PRIVATE` (one package). Fields stay in the class while the
  fixed part fits, so a common program's `Fieldref` never changes; past it the static
  non-final fields no fixed method references move to parts of fields. Instance fields and
  static final fields stay.
- **Where they go**: parts join `runtimeClassFiles()` (`path/Name$PartN.class`), which every
  output shape already writes beside the class (`.kb/jvm-export.md`, "What travels").
- **Placement parity** (mito probe, default `--optimize`, the writer below): the record writer
  places entries as the byte writer did, writing `ldc` where the byte writer wrote `ldc_w`.
- **Still bounded**: instance fields and static final fields plus the fixed methods must fit
  one pool (`the class's fixed part ... needs N`, with the movable static fields already
  moved); one method's own references must fit one pool (`_funName`'s name table grows with
  the program, 2 entries per nameable function, but is cut into `_funName$k` segments, so no
  one method holds them all).
- **Fields measured** (2026-12-16, the Spring Boot webmvc example with logback and SnakeYAML
  2.7, `-o app.jar` by the CLI): 59,287 kept fields at `--optimize=default` (26,497 `Object`,
  26,495 `ThreadLocal`, 6,282 arrays, 13 other; 9 instance, 3 static final, 59,275 static
  other), 59,257 pool entries for them, 18 fixed methods with 680 entries and 11 header:
  59,948 of the 61,438 budget; `--optimize=off` 59,289 fields, 20 fixed methods, 59,959
  entries. The earlier 61,722 refusal does not reproduce; the 13,160,140 B jar reads
  `application.yaml` and answers as the JDK. Pin:
  `JvmClassSplitterTest#staticFieldsMoveToPartsWhenTheFixedPartOutgrowsOneClass`.
- **Test instrument** (a system property, also a `Builder` method):
  `-Drontolisp.jvm.class-pool-limit=N` forces the split onto small programs;
  `JvmLispCompilerTest`'s programs behave the same in classes of 1,200. Its sibling
  `-Drontolisp.jvm.pool-index-origin` (every index started past 65535, so an emitter cutting one
  to 16 bits named a filler entry) went with the last index sink (a91): no index is encoded.
- **A test loading a compiled program loads its parts too**: `JvmSourceCompiler.Result`'s
  `runtimeClasses` (`CompiledClasses` holds them in memory). A loader of `classBytes` alone ran
  only while the program fit one class.

## A class's String constants
**Invariant: no class the compiler writes holds more than `JvmClassSplitter.STRING_LIMIT` (2,000)
String constants, but a part whose one method needs more.** Past it a class is split as past its
pool's limit (`-Drontolisp.jvm.class-string-limit=N` measures another; the splitter's 5-argument
`write`, which `java:` implementations take, limits none).

- **Why** (JDK 25.0.5.1, Oracle GraalVM, 64 cores; ptrace samples of the program's thread
  against libjvm's symbols): every request a method's profiled code (tier 3) makes to compile it
  at the top tier, method or OSR, costs the requesting thread
  `ConstantPool::resolve_string_constants_impl` (under `CompileBroker::compile_method`, from
  `Runtime1::counter_overflow`). spring-di's thread (classes of 5,039-12,895 strings) spent 67 %
  of its samples there: 2.8 s of CPU with no wait, invisible to JFR (its CPU-time sampler lost
  2,652 samples of 3,016). Requests from the interpreter walk nothing.
- **Probe** (`.todo/artefacts/n50-spring-di-what-the-wasm-and-the-compile-are-made-of/probes/CompileRequestPool.java`:
  1,500 hot methods of one class, 2,000 rounds, one run each): the class's strings 0 1.19 s,
  500 1.28, 750 1.30, 1,000 1.94, 1,500 2.80, 2,000 4.12, 3,000 7.78: about quadratic past
  1,000. The same slots as `long`s 1.22-1.24 s; the strings in a class nothing runs 1.16 s;
  resolved first (each `ldc` run once) as unresolved; C2 at the top tier as Graal.
- **The limit weighed** (spring-di's JVM jar, 41,262 String entries in 5 classes; median of 5
  to its line, the jar's bytes): none 3.12 s, 3,833,936 B; 8,000 1.90 s, +0.01 %; 6,000 1.80,
  +0.4 %; 4,000 1.47, +4.6 %; 3,000 1.34, +6.5 %; **2,000 1.28, +8.7 % (25 classes)**; 1,500
  1.27, +10.4 %; 1,000 1.30, +13.3 %. Methods with strings in classes apart from those without
  cost more bytes for the same time (2,000: 1.30 s, +11.8 %). Smaller pools alone had measured
  the same effect (parts of 12K entries 1.72 s, +12 %). The Java examples one class held past
  2,000 strings start 0-18 % sooner (yavi `Member` 0.242 -> 0.198 s, +1.4 % bytes; `Booking`
  0.211 -> 0.207 s, +9 %), every output unchanged.
- **What is left** (spring-di 0.98 s once a resource's computed name no longer held 1,669
  tests in one method's handlers, `.kb/java-frontend.md`, "The lowering's time"; a JDK 0.55 s):
  C1 alone 0.75 s, interpreted 0.99 s, without verification 0.77 s; the walk in classes of at
  most 2,000 strings 8.6 % of the program thread's samples, class loading and verification
  most of the rest.
- **Weighed again** (2026-12-02, spring-di at 0.73 s, 3,947,065 B in 22 classes, 64 cores; median
  of 15 in turn): 1,000 strings a class 0.698 s against 0.729, +178 KB (56 classes); 200 a
  class 0.766 s, +705 KB. Three runs of ptrace samples of the program's thread at 2,000: the
  walk under `Runtime1::counter_overflow` 9.5 % of them, some 60 ms a run.
- **A table apart from the code** (2026-12-02, `JvmClassSplitter.TABLE_STRINGS` 64,
  `JvmClassSplitterTest#aTableOfStringsIsPlacedApartFromTheCode`): a method of 64 String
  constants or more (`_k$N`, `_funName$N`, `_lookup$N`, `_top$N`, the class records) fills
  parts of tables, the rest the main class and parts of code. The walk is paid per tier-3
  counter overflow, again while a method waits in C2's queue; spring-di's run-time helpers
  (`_charRef`, `_eqv`, `_cmp`, ... some 40 of its 60 top-tier requests) shared a class of
  1,966 strings, 1,796 of them in 9 tables, and now one of 246. Spring-di (64 cores, load
  4-8; median of 25 in turn): 0.754 -> 0.711 s with the character read below
  (`characters-code-points.md`), the jar 3,877,599 -> 3,837,514 B (like methods together
  repeat fewer entries); the walk 82 -> 33 of some 680 ptrace samples of the program's
  thread (three runs each). A program of one class is written as before.
- **Weighed with tables apart, not made** (against 64): 16 strings a table the same samples,
  +39 KB; 32 +21 KB, no sooner in turn; a code limit of 1,000 or 1,500 strings (tables 2,000) 30 and 31
  samples, +134 / +73 KB; methods of no string in classes of their own 25 samples, +155 KB;
  the main class only its fixed part 33-49 samples, +57 KB. What is left walks in the classes
  of the Java library's hot functions (`%JAVA-STRING-HASH`, `%JAVA-MONITOR-*`, accessors),
  each of some 2,000 strings of code.
- **The jar's entries stored, not deflated**: 0.712 -> 0.672 s, 3.8 -> 17 MB (class bytes
  inflated and copied as each class loads, `Resource.getBytes` -> `Arrays.copyOf` 6 % of
  JFR's samples). Not made.
- **Where the start-up goes** (2026-12-03, spring-di's jar at 0.72 s, 64 cores, load 6-25;
  ptrace samples of the program's thread, three runs): its Java code 25 %, linking -- the
  verifier, under `resolve_from_cache` -- 34 %, parsing (`defineClass1`) 16 %, inflating 8 %,
  tier-3 counter overflows 6 %. Verification off (`-XX:-BytecodeVerificationRemote`, a
  measurement only) 0.715 -> 0.527 s. 18 of the 23 classes load, 16.2 of 17.0 MB of class
  files: 53 % Utf8 entries (member names 5.1 MB -- a Java method's name spells its class and
  its parameters' -- and String constants 3.9 MB, 1.8 MB of them in 44 tables), 25 % code,
  11 % stack maps.
- **A layout by what runs: the lever, out of a compiler's reach** (same day, median of 25 in
  turn). JFR's `method-timing` over the loaded classes but the dispatchers' (its
  instrumentation cannot take a pool that full): 873 KB of their 2.84 MB of code ran. A
  probe moving the methods that never ran to classes of their own (`java.lang.classfile`,
  every reference retargeted; the same rewrite moving nothing is the control, 0.737 s):
  0.555 s, a JDK's 0.55. No static layout approaches it: a JVM class per top-level Java
  class 0.732 -> 0.762 s (465 of 1,107 load), only the Java classes of 4,000 / 16,000 code
  bytes or more 0.735 / 0.725 s (85 of 117 / 10 of 16 load); 79 of the 100 packages run
  something, mostly an eager initialization's constructors (enum constants) and structure
  predicates. What only a training run knows, the AOT cache holds better
  ([jvm-aot-cache.md](jvm-aot-cache.md), "A program its classes' loading dominates").
- **Short method names, not made**: every method `m<hex>` 17.0 -> 13.7 MB of class files,
  the jar -365 KB, -12 / -32 ms in two sets; a readable tail and a hash past 40 characters
  (`..doCreateBean$<13 base32>`) 0 ms and the jar +216 KB (a hash does not deflate).

## The start-up's idioms: instructions, not frames
Class verification follows the instructions verified more than the stack-map frames
(spring-di's jar, 2026-12-05, 64 cores, load 3-6; HotSpot's own counter, read with
`-XX:+UsePerfData -XX:PerfDataSaveFile=F -XX:+PerfDataSaveToFile`, then
`jstat -J-Djstat.showUnsupported=true -snap file://F`, `sun.cls.classVerifyTime.self`, medians of
9; the start-up medians of 40 in turn, two or three sets):

| step | frames | code B | instructions | verify ms | start-up s |
|---|---|---|---|---|---|
| before | 201,346 | 4,006,502 | 2,026,426 | 144-155 | 0.656-0.695 |
| a test compiled as a branch | 173,970 | 3,883,730 | 1,970,856 | 140-143 | 0.642-0.679 |
| + the depth helper, setq for effect | 169,293 | 3,766,825 | 1,887,982 | 130-133 | 0.633-0.652 |
| + a goto to a return ([stack-map-frames.md](stack-map-frames.md)) | 153,483 | 3,721,051 | 1,886,790 | 127-134 | 0.652 |
| 2026-12-09, load 3-6: before | 123,488 | 2,908,147 | 1,475,207 | 114-118 | 0.601-0.617 |
| + the instance guard a call | 123,478 | 2,745,010 | 1,394,410 | 108-111 | 0.601-0.609 |
| + a value's `or` by a `dup`, the null failure a call | 95,271 | 2,585,726 | 1,324,099 | 96-98 | 0.584-0.599 |

- **A test compiled as a branch** (`JvmIfCompiler.branchUnless`, `if` and `while`): a `null`/`not`
  flips the branch, an `and`/`or`/`if` branches on its operands' tests, so no t/nil is pushed to
  be tested again (8,653 `(null x)` materialized, 6,738 of them tested at once). A program's own
  `null`/`not` keeps the operator's compilation and its warning. Left: a predicate answering an
  int (`equal` 984 sites, character compares 922, `instanceof` tests some 200) still makes its t/nil
  -- some 2,700 sites, 2 frames and 8 bytes each.
- **The handler depth by a call**: a `handler-case`'s three adjustments of `_hcDepthTl` call the
  class's `_hcDepthUp` / `_hcDepthDown` (4 bytes, no frame) where they were 32 bytes and two
  frames inline (2,124 in spring-di).
- **A `setq` for effect consumes its value** (`JvmSetqCompiler.compileForEffect`): a local's, a
  plain global's and the multiple-value channel's store take the value with no `dup`/`pop`
  (21,537 `(setq %mv-spill nil)` clears and 9,300 others). A dynamically bindable special, a
  boxed or captured variable and an eval-mirrored global keep their emission and pop.
- **The instance guard a call** (`JvmObjCompiler.emitChecked`): a checked slot read's or
  store's guard calls the class's `_isInst`, which answers its operand or null (5 bytes where
  the guard inline was some 25 bytes and 15 instructions; 6,722 sites). `%obj-is` keeps it
  inline: it reads the header the guard loads.
- **A value's two-operand `or`** (`JvmLetCompiler.compileOrShape`): its expansion
  `(let ((v x)) (if v v y))`, `y` not naming `v`, is `x; dup; ifnonnull E; pop; y; E:` -- no
  local, one frame where there were two. On the exit chain the `let` keeps its emission (`y` a tail, each arm
  returns). Where `y` is `(rontolisp::%java-npe)` or `%java-null-unbox` (a Java dereference,
  12,991 + 375 sites) it is a call of the class's `_orNpe` / `_orNullUnbox`: no frame.
  The dup alone: frames -15,436, instructions -31K, verification -5 ms; with the calls -28K
  frames, -70K instructions, -11 ms. The interpreter's extra call costs nothing measurable.
- **Where the gap to a JDK is** (2026-12-09, median of 25 in turn): the jar 0.60-0.62 s,
  javac's classes of the same program with Spring's jars 0.54-0.56 s; verification off
  (`-XX:+UnlockDiagnosticVMOptions -XX:-BytecodeVerificationRemote`) the jar 0.478 s, the JDK
  0.511 s: the whole gap is verification. C1 alone (`-XX:TieredStopAtLevel=1`) the jar 0.536 s
  and the JDK 0.450 s, C2 for Graal (`-XX:-UseJVMCICompiler`) the jar 0.578 s: the top tier's
  own start-up, not the program's code. The program thread's ptrace samples (1,678, three
runs): `resolve_from_cache` (linking, the verifier) 29 %, `defineClass1` 16 %, inflating 8 %,
tier-3 counter overflows 6 % (the string walk 3.5 %), Java code 28 %. The jar's class files (12.8 MB): Utf8 56 % (member
  names 1.65 MB defined and 2.25 MB referenced, String constants 2.65 MB), code 23 %, frames
  10 %.
- **A two-string `%string-concat` a call, not made** (2026-12-09): the quote cuts and the
  concatenation in a shared `_strCat` over the operands normalized and the first cast where
  they run (4 instructions a site where they were 17; 3,434 sites): instructions -44,624,
  code -79 KB, the jar -5 KB; verification 98.0 -> 99.5 ms, the start-up +8 / -9 ms in two
  sets of 40. Instructions with no branch, no frame and no type to check weigh too little.
- **What is left by instruction count** (2026-12-09): a `let` chain's store and reload of one value (`astore; aload; astore; aload`,
  6,592); a two-cell `Object[]` filled inline (4,587); 25,373 `Long.valueOf`; 7,190 `_strv`.

## Emission on `java.lang.classfile`
Every class is WRITTEN by the API ("How a class is written" above), and no method body exists as
bytes before the written class's own. What replaces the byte emitters is three stages:

**Recorded -- `MethodCode`.** Every body is `am.ik.jvm.MethodCode` (`Ctx.body` on a compile
context; a builder makes its own): typed instruction records in three parallel arrays -- the
opcode (a local's load or store in its explicit-slot form, `LDC` for any one-slot constant), one
int (a slot, a constant, a `newarray` code, an `iinc`'s slot and increment), and the master-pool
entry or the label a branch names. A position -- a label's, a handler range's, a line entry's
(`MethodCode.position()`, `ClassDefinition.Line`) -- is an instruction's index, so nothing is ever
recomputed from offsets. Labels bind (`newLabel`/`labelBinding`; a branch to an unbound label
waits, `checkComplete` refuses one left waiting), `exceptionCatch` takes bound labels, and
`append` splices a body built apart with every label bound (the dispatch tables' case bodies,
`<clinit>`'s pieces; records copied, labels and handlers rebased; never onto a body feeding an
operand-stack model). `ClassDefinition.Builder.addMethod(access, name, desc, body)` adds it; the
layer names no class definition (a `MethodCode.addTo` made the pair a class cycle,
`PackageCycleTest`). Over a compile context it feeds `Ctx.stack` every typed instruction and
reconciles the operand-stack model where a forward branch's label is bound. The emitters hold
`java.lang.classfile` entries directly (`ConstantPool.entries()`, plus `utf8Entry`/`classEntry`/
`methodRef`/`interfaceMethodRef`/`fieldRef`/`stringEntry` for one built from names); the former
wrapper types and `add*` facades are gone (2026-09-29), as are `JvmAsm`, the private `Asm` copies,
`Ctx.emit`/`emitU2`/`code` and `JvmEmitHelper.patchBranch` -- every emitter, builder and spliced
block writes records.

**Measured -- `size()` is the written size.** A local's load or store, an `iinc` and an int
constant in their shortest forms, an `ldc` by its master index, and a branch in its long form once
the layer knows it far (+2 `goto`, +5 conditional; its offset is known at its label's binding, or
at once for a bound one). The measure can fall short of the written length only where the writer
knows better: a branch pushed out of reach by ANOTHER's widening (+2/+5) or an `ldc` whose
constant landed past 255 in the class's own pool (+1). Every size budget reads this measure --
`chunkCodeBudget` 24,000 (Pass 2b), `JvmBodyOutliner.CODE_BUDGET`, `AstOutliner`'s
bytes-per-node, `DISPATCH_SEGMENT_BUDGET`, `debug-method-sizes` -- because `CodeBuilder` cannot:
it exists only inside the `ClassFile.build` callback of the class the method lands in, which the
split decides after every body is emitted, and the API re-runs a handler to relax a branch, which
emission's side effects would not survive. So a body is BUFFERED and the budgets measure the
buffer. The buffer was checked against the written `CodeAttribute` length per kept
method, forms as emitted: never longer, and with the writer's shortest forms often shorter; the methods over 8,000 bytes
are the same COUNT either way.

**Written -- `CodeReplay`.** It plays every body's records into the class's `CodeBuilder`:
branch targets and handler ranges become labels, a master entry is re-minted in the class's pool
as its instruction is written (an `ldc` takes the width its index there needs, both ways), a
local's load/store, an `iinc` and an int constant take their shortest form, and the frames,
`max_stack` and `max_locals` come from `StackMapsOption.GENERATE_STACK_MAPS` over
`StackMapFrames.resolver` ([stack-map-frames.md](stack-map-frames.md)). Far branches are
`CodeReplay.farBranches`, a fixpoint over the records' written sizes: the branch record names a
label, so no offset is ever encoded, and only the branches that do not reach are widened
(`JvmClassSplitter` runs under `FAIL_ON_SHORT_JUMPS`, so a branch the fixpoint missed is a loud
compile error). That replaced the API's own `FIX_SHORT_JUMPS` relaxation, which is not minimal --
premise overturned by measurement: once ONE short jump overflows it re-emits the method with
EVERY forward branch long, and the jose suite's `JSON::DECODE-JSON-ARRAY` (7,038 branches, one
past reach) came out 82,541 B -- past the limit -- where the fixpoint wrote 59,751; on the
records' written sizes, 57,909 B, one `goto_w` (`JoseTestSuiteE2eTest` pins it).

**Why** (2026-09-29, JDK 25.0.4): the
byte writer -- `toBytes`, then the shaker's parse+write, then the frame pass's parse+write, or the
split's writer then frames per class -- handled each class three times over where one
`ClassFile.build` per class writes it once. Each stage landed byte-identical over 4,857 programs extracted from
the JVM-side tests plus the CLI compiles of the corpus (three levels, `--dynamic`), the mito probe
with `$Part1`, the jose suite and 28 example compiles -- the build timestamp in the version
strings the only difference, and two deliberate form changes without one (`iconst_m1` for
`bipush -1`, `aload 0` for `aload_0`) checked alone. The move retired `BranchRelaxer`,
`ByteCodeWriter` and its section DSL, `JvmClassShaker`, `ClassDefinition.toBytes`, the splitter's
byte writer and the pool's own storage. Per-slice history lives in git history.

**The two designs that depended on byte positions, and why they survive:**

1. **Size budgets** -- the measure above; a record buffer, not a byte stream, is what they read.
2. **The lossless over-limit pool.** The master pool is a `ConstantPoolBuilder`, which grows past
   65535 without complaint (checked only when written), so the split keeps its design: placement
   over master-entry closures, and re-pointing as a call is written into a class whose builder
   re-mints the entry. Nothing had to be kept symbolic beyond what the definition already was.


## Bodies bounded by construction
- Registry-proportional expansions (computed `typep` 37 KB/site, runtime `subtypep` 59 KB,
  computed-`error` dispatch 90 KB) are shared injected defuns over quoted DATA tables
  ([clos.md](clos.md)). A cond over every condition class lowers to NESTED ifs and hit the
  BRANCH limit at ~195 bytes/class — hence chained dispatch (`%error-runtime` -> its next part -> ...,
  `chainedDispatchDefuns`, all four backends). Ambiguous literal `slot-value` outlines onto
  `%slot-value(-set)-runtime`.
- `_invoke_<arity>` (66 KB at arity 9) and the spread `_invoke_v` are split by
  `JvmRuntimeBuilder.buildDispatchMethods` into chained segments (`_invoke_9$1`, ...) under
  `DISPATCH_SEGMENT_BUDGET`, 6000 bytes for HotSpot's HugeMethodLimit
  ([hot-path-method-size.md](hot-path-method-size.md)); the branch reach sets no bound there
  (a far branch is written `goto_w`).
  A class holds the per-arity dispatchers its own calls ask for, `_eval` none (2026-12-28); `_apply` goes through
  `_invoke_v` alone. Over a per-arity ladder it answered nil for an 8+-argument `apply` through a COMPUTED designator.
- `_lookup` (60 KB) is split by `JvmEvalRuntimeBuilder.buildLookupSegments` (`_lookup$1`, ...).
- The top level is chunked (`_top$0`, ..., `chunkCodeBudget` 24,000 bytes, `JvmLispCompiler`
  Pass 2b) but only BETWEEN forms, so injected data tables emit as `defvar`/`setq`-append forms
  of 48. Per-arm branches inside a dispatch chain are LOCAL, so 24 KB leaves slack for both
  limits. The budget counts code, not frames: on the ci-spec corpus (2026-11-26) the chunks'
  frames hold 4.0 M locals and stack items over 3.16 MB of code, and a change that shrank the
  code by 8.8 KB grew the classes by 50 KB through the repacking alone
  ([array-literals.md](array-literals.md), "A `vector` call").
  A check repeated at every call site belongs in a shared helper, not inline: the
  trampoline's bounce unwrap, inline, took the corpus's largest form past the
  headroom (2026-10-03); as `invokestatic _unw` it is a single call
  ([jvm-tail-bounce.md](jvm-tail-bounce.md)).
- One top-level form past the cap has had nowhere to go since chunking only splits
  between forms -- until 2026-10-13, when the hiccup 2.0.0 probe's `(h/html ...)`
  literal (one variant per `*html-mode*` x `*escape-strings?*`, 8 compiled bodies)
  stopped `-o Probe.class` with `method _top$1: method code exceeds the JVM's
  65535-byte limit: 69502`. A chunk measured past `TOP_CHUNK_LIMIT_BYTES` (60,000,
  the cap less the writer's widening margin) is now re-compiled with its largest
  form cut by `AstOutliner.outlineTopLevel` (`MethodTooLarge`'s `topBudgets`, riding the
  `GateUnderpredicted` retry loop): the branches of a large `case`/`cond`/`if` and
  the arguments of a long call each become a method of their own closing over
  nothing but the form's own `let`s, calibrated to `TOP_OUTLINE_TARGET_BYTES`
  (24,000, the chunk-budget parity) down to a `TOP_OUTLINE_FLOOR_BYTES` (8,000)
  floor. The cut runs after the exit lowering, so a form with a lexical exit
  (`go`, `return-from`, `return`) stays whole and keeps the loud report. Checked
  2026-10-13 on a top-level `(print (case ...))` of 8 x 800 branches -- its branches
  became methods, the output oracle-identical -- and on the hiccup probe's
  big literal, JVM content-identical to `clj`
  (the `#object` hash the oracle prints a `RawString` with, rontolisp does not).
  The top level runs once, so only the hard cap is enforced there, never the
  8000-bytecode cliff (`JvmLibraryMethodSizeTest` still allows `_top$N` over it).
  The shared walker's new plain-call arguments also reach oversized defuns (and the
  WASM twin's), byte-identical where no budget fires.
  What the cut does not reach is ONE call of thousands of small arguments (measured
  2026-11-15): `(print (mk 0 1 .. 2999))` over a `&rest` defun, and a Starlark list
  expression of 3,000 elements that are not all constants, which is the same call (one of
  constants is quoted data, [starlark-frontend.md](starlark-frontend.md)), stop at `method
  _top$0: method code exceeds the JVM's 65535-byte limit: 97874`; 1,500 arguments fit. Each argument is already
  smaller than a method of its own would be, so outlining them saves nothing: the pushes are
  the bytes. A quoted list of 3,000 elements compiles (the literal builders below); a `vector`
  call fits some 8,000 elements of a 3 B push ([array-literals.md](array-literals.md), "A
  `vector` call") and past that is its elements' stores (below).
  **Such a form that fits a method alone starts a chunk of its own** on the retry
  (`MethodTooLarge`'s `topBreaks`, 2026-12-12): appended to a chunk under the budget it took the
  chunk past the cap. rest-controller's `WebMvcApplication` through Spring's AOT engine: the
  `%class-objects` vector, 3,685 class objects at 14 B a read (a special read in a program
  with threads, `_dget`), 50.5 KB after 20.7 KB of forms, `_top$14` 71,236 B. A program with
  no over-limit chunk is compiled as before. Pinned by
  `JvmLispCompilerTest#aTopLevelFormOrAnInitializerPastTheMethodSizeLimitIsCut` (vectors of
  3,500, 2,500 and 6,000 reads).
  **A `vector` call that fits no method is its elements' stores** (2026-12-13): in a form or
  a defun measured at `TOP_CHUNK_LIMIT_BYTES` or more, a call estimated at half of that
  (`STORES_BYTES`; its nodes at the method's own bytes a node, `AstOutliner.Budget`'s
  `storesBytes`) becomes `LispMacroExpander.expandVector`'s `make-array` and a `%aset` an
  element in a piece of its own, a run the tail-spine splitter cuts. Spring Boot's
  `%class-objects`: 5,686 class objects, 79,487 B. A store is 31 B against the
  push's 7 (12,000 defvar reads: 62 methods of 6 KB, 372 KB of code), so a call that fits
  stays a call. The margin is the estimate's: without it (every call past the node budget)
  rest-controller's `%class-members%placed%rest`, 128,546 B and cut by its branches, had its
  tables of some 1,500 nodes stored too (+4,538 B of classes); with it the JVM output of 21
  Java programs is byte-identical. Not reached: a call the estimate takes for less than half
  a method (its elements costlier than the method's average), which keeps the loud report,
  and a call of thousands of arguments to a function. Pinned by the same test (12,000 reads
  at the top level and in a defun) and
  `AstOutlinerTest#aTopLevelFormOfSmallPartsIsLeftWholeUnlessItIsARunOfStatements`.
  Nor was a Java program's initialization: `(%reporting-uncaught .. init.. (main))` is one
  form with an exit, so the `java-spec.yaml` corpus stopped at `method _top$0: method code
  exceeds the JVM's 65535-byte limit: 65740` (2026-11-20, k55), and one class whose static
  block held 3,000 statements and a loop at `422144`. Since k63 the form holds no
  initializer: what cannot throw is a top-level form of its own, the initializers that run
  before `main` are the function `%initialization`, cut as any defun is
  ([java-frontend.md](java-frontend.md), "Static initialization"). The corpus's form went
  from 45,834 B to a call (`%initialization` 6,430 B).
- **`<clinit>`'s work that grows with the program is cut into methods** (k63,
  `JvmClinitSteps`): the UNBOUND marker's settings (6 B a global of no value), the instance
  layouts (some 25 B a `defstruct` or Java class), the bignums and the bound specials'
  ThreadLocals are each a run of stack-neutral steps, written into `<clinit>` while the run
  fits 12,000 B (byte for byte as before) and past it into `_clinit$unbound$N`,
  `_clinit$layouts$N`, `_clinit$bignums$N`, `_clinit$dynvar$N` called in order. Measured
  2026-11-20: 12,000 `(defvar *vN*)` were a `<clinit>` of 72,011 B, 2,000 Java classes of
  three static fields each 86,049 B; 5,000 Java classes with a static block each, or with
  three static fields each, now compile and print the JDK's line. The `#S` directory a program
  that `read`s fills (`JvmReadRuntimeBuilder.structTableClinit`, ~40 B a struct type) kept its
  array on the stack across entries, so 3,000 `defstruct`s were a `<clinit>` of 102,762 B; a
  table past one segment now stores the array first and writes each entry as a step
  (`getstatic`, entry, `aastore`) into `_clinit$structs$N`, while one that fits a segment is
  built on the stack exactly as before. Pin:
  `JvmLispCompilerTest#whatARunTimeReadLooksUpIsCutPastOneMethodAndOneConstant` (2,100
  structs; interpreter, JVM and both WASM backends print the same). Note a test reading
  the main class's methods sees only that class: a program past one pool is split and the
  segments may land in a `$PartN`.

- An array literal of any family is filled by `_ql$N` builders past a budget, and a run of equal
  immediates costs one `addAll` ([array-literals.md](array-literals.md), "A long literal").
- **A literal's build is a method of its own past `OUT_OF_LINE_BYTES`** (400,
  `JvmQuoteCompiler.emitSharedConstant`, `_qb$SLOT`), a unit's always (`_qu$SLOT`,
  [quoted-data.md](quoted-data.md)), and an instance's slots take `_ql$N` builders past the chunk
  budget like a list's spine (2026-11-06). One form holding many literals had their sum: coalton's
  environment updates, a statement each in one `let` no cut splits, stopped the whole library's
  compile at `method _top$474: method code exceeds the JVM's 65535-byte limit: 150122`. The wasm
  twin: [wasm-function-body-size.md](wasm-function-body-size.md), "Keeping a literal's build
  bounded". Pin: ci-spec `quoted-builds-larger-than-one-function-body` (300 literals of 40 cells
  in one form, a 5000-cell list two literals share, a 4095-object tree).

## Generated data must not become pool entries
- **Read the text back; do not scan it** (`ClUnicodeTables`): a scanned table cost ~208,000 pool
  entries, so each travels as PRINTED TEXT in ~230 string literals (570 entries) read by the
  native reader. Caps: a string constant may not exceed 65535 UTF-8 bytes and the reader
  recurses per element, so a chunk holds at most 20,000 characters AND 1,000 elements.
- A package-qualified symbol read at run time is `eq` to the literal the compiler resolved, so a
  range table's VALUES can be text too.
- Cost: the READER travels into the program — worth it for
  megabytes, not a small table (`Uax15Tables` scans short chunks on FIRST READ, `.kb/asdf.md`).
  `--optimize` chunking helps the METHOD limit but makes the pool WORSE.
- **A run of numeric constants is one cluster of the master pool's lookup table** (measured
  2026-11-06): `ConstantPoolBuilder`'s table probes linearly from a hash that is a `Long` or
  `Integer` entry's value plus a per-tag constant (a `String` entry's is its Utf8's index), so
  consecutive values fill consecutive slots and every later entry landing there walks the run.
  100,000 consecutive longs minted among string literals took 9.5 s, the next 100,000 25 s, then 38
  and 68; 680,000 load-time-value slot indices kept coalton's JVM compile in the pool past half an
  hour. A long in the short range is an immediate widened (`JvmEmitHelper.emitRawLong`), as an int
  is (`MethodCode.loadConstant`); a long or int past it still takes an entry.

## Symbol function designators
`(funcall f ...)` with a SYMBOL at run time resolves through `_lookup` in dispatcher segment 0
(a String funcval's `Object[]{funcId, arity}` carries the id in slot 0; a miss throws
`The function X is undefined`), so `_lookup` is emitted whenever the program has indirect calls,
not only under eval. WASM mirrors it.

## Local slots (relaxed)
`ALOAD`/`ASTORE` once carried a one-byte index, so slot 256 became slot 0 — a wrong answer, not
a crash, and `AstOutliner`'s 8000-byte `HugeMethodLimit` never fired because `ctx.nextLocal`
only grows. Past 255 a load/store takes the `wide` prefix
([stack-map-frames.md](stack-map-frames.md)); the hard limit is the u2 `max_locals`, which
`Ctx.allocTemp` refuses to cross. `iinc` was the one-byte slot the byte emitter's rewrite missed
(`maphash`, `%obj-slots`; fixed 2026-09-29 by `MethodCode.iinc`). Still open: a temporary's slot
is never reused.

## Pinning tests
- `JvmLispCompilerTest#compileAndRunABranchSpanningPastTheSigned16BitOffset`,
  `#compileAndRunTypepWithComputedSpecifier`, `#compileAndRunErrorWithComputedConditionType`,
  `#aCapturedLetVariableAssignedInlineInASiblingBranchPastTheSlotCeiling`,
  `#aMaphashWhoseCounterLandsPastSlot255IncrementsItsOwnLocal`,
  `#anObjSlotsWalkWhoseCursorLandsPastSlot255DecrementsItsOwnLocal`,
  `.compileCharBeyondBmpCodePoint`
- The layer: `am.ik.jvm.MethodCodeTest` (labels both ways, a far branch measured long forward
  and backward, `wide` locals and `iinc`, the measure as the written size, an unbound label
  refused, `invokeinterface`'s count, a handler, the operand-stack model kept in step and a join
  reached with two shapes refused, an array store and a return chosen by kind, a block spliced
  twice and what cannot be spliced)
- The writer: `am.ik.jvm.CodeReplayTest` (a long branch over wide locals, only the branch that
  does not reach widened, a widening cascade past the measure, handlers, `ldc` widened and
  narrowed by the class's pool, wide `iinc`, a body past the limit), `LineNumberTableTest` (lines
  through the shake, a relaxed branch and a part), `ConstantPoolTest` (a pool past the limit,
  `-0.0`, the Utf8 cap, one entry per content through every facade), and
  `JoseTestSuiteE2eTest` (the real 57,909-byte method)
- The split: `am.ik.jvm.JvmClassSplitterTest` (parts run, held to a pool or to a String limit,
  a method past the String limit alone, what cannot move stays, static fields moved past a
  fixed part, entries past 65535 re-minted, the shake, unresolved own calls), `JvmLispCompilerSplitTest` (`SplitPrograms` past one
  class for real, its 35,000 strings at most 2,000 a class, forced splits at both optimize
  levels, an export library),
  `RontoLispCliTest#aProgramPastOneClassesPoolTravelsWithItsPartsInEveryOutputShape`, and the
  three JVM legs of `MitoE2eTest`
- `Uax15E2eTest`, `ClUnicodeTablesTest`; ci-spec `runtime-type-dispatch-and-symbol-designators`
- `JvmLispCompilerTest#anArrayLiteralOfAnyFamilyIsHeldToNoMethodLimit`,
  `#aTopLevelFormOrAnInitializerPastTheMethodSizeLimitIsCut` (12,000 globals of no value),
  `#whatARunTimeReadLooksUpIsCutPastOneMethodAndOneConstant`,
  `JavaSpecE2eTest#aStaticInitializationPastOneMethodOfAJvmClassRuns`
