# spring-di's default level: what the speed paths weigh and cost

What `.kb/optimize-dead-code-elimination.md`, "The size level's calls, measured at the default
level", was measured with, 2026-12-24 at `5405e370a` (wasmtime 51.0.0, wasm-tools 1.263.0).

| File | What it is |
| --- | --- |
| `tools/sdi.sh`, `tools/worker.sh` | spring-di and hello-mvcfn-spring's Worker by the CLI, their bytes and `gzip -9 -n` |
| `tools/census.py DUMP` | the speed paths' idioms counted in `wasm-tools dump MODULE` (reads `tools/dumpfn.py`): sites, bytes, bytes a site |
| `tools/landings.py DUMP` | the null tests, inline reads and checked stores of a module built without `am.ik.wasm.WasmMissLandings`, by function and `try_table`: the sites a group, and what one landing a group saves |
| `tools/standing.py DUMP` | the slot reads and the class tests that stand as the emitter wrote them: how many, of a local the body assigns, a (function, local) by its sites, and what one read at a body's start would save |
| `tools/hist.py DUMP [N]` | the code section's bytes by mnemonic and the commonest runs of 2 to 5 instructions (overlapping) |
| `tools/byfunc.py DUMP NAMES` | the integer idioms by the function holding them, the functions grouped by where they come from (a library's Java, the JDK's, the run time's Lisp): reads that bail, plain and of a dual local, two-block reads, boxes of a local as it stands and of a value just computed. NAMES is the `[func-size]` lines `-Drontolisp.wasm.debug-func-sizes` prints |
| `tools/javabail.py DUMP NAMES` | the Java methods by their reads that bail, and what stands behind such a read |
| `tools/duals.py DUMP NAMES` | what is left of the dual locals (reads `tools/dumpfn.py`): the snapshot barriers and the shadow tests by the function holding them, with their bytes, and the calls by callee |
| `tools/dumpstage.py COPY`, `tools/Replay.java` | one of the last passes measured without a compile each: a copy of `WasmLispCompiler.java` edited to write the module in front of the misses' landings under `-Dstage.dir`, then the last passes of the speed levels over that file, a variant of a pass in front of the compiler's classes, or (`without`) without `WasmValuesOnce`. As the tree has them the bytes are the compiler's (`cmp`). `java -Xss16m`, the stack the compiler's own threads have |
| `tools/Rows.java OUTDIR ROWFILE [PREFIX...]`, `tools/rows.txt` | the programs none of which may grow (size-report's, the Workers, Java's) compiled in one JVM from the repository's root by the classes in front of it, their bytes, gzip -9 and hash; its class is of `am.ik.rontolisp.cli`; set `SOURCE_DATE_EPOCH` |
| `tools/texts.py MODULE [N]` | the longest texts of a module's memory image, written in front of `WasmDataPack`, and what each costs of it compressed |
| `tools/PackSize.java IMAGE...` | the bytes the size levels' packer makes of an image, one edited by hand against another; its class is of `am.ik.wasm` |
| `tools/cost.py MODULE COSTS`, `tools/PackCost.java IMAGE OUT` | what the pack's codes cost each kind of literal and the longest other regions of the memory: the bits a byte of the image, written by `PackCost` (of `am.ik.wasm`), summed over what `tools/mod.py` reads of the module `WasmDataPack` takes (a copy of it edited to write its argument to a file) |
| `tools/litorder.py MODULE OUTDIR`, `tools/litscan.py MODULE OUTDIR` | the memory's images with the literals in other orders, and with those that tell their own lengths in one block, for `PackSize` |
| `tools/WasmLiteralOrder.java` | the texts only literals cite in the order of their characters, moved behind the shake (2026-12-31, as tried; its class is of `am.ik.wasm`). In a copy of `WasmLispCompiler.shakeCore`: `WasmLateConstants.shorten(WasmLiteralOrder.sort(res.module(), swept, stringRanges, builders))`, `builders` the functions `build` and `counted` are behind the shake. `-Dtail.variant`: `sort`, with `:pin` the texts of 200 bytes or more where they lie, with `:holes` what the shake cut taken as room; `-Dlit.debug` prints the rooms and the breaks, `-Dlit.dump=FILE` writes them |
| `tools/bound.py MODULE DUMP OUTDIR` | the memory's images with those texts in one block, for `PackSize`: `DUMP` what `-Dlit.dump` wrote, `MODULE` what `WasmDataPack` takes |
| `tools/cmprows.py BEFORE AFTER` | the programs two outputs of `tools/Rows.java` tell apart |
| `tools/RawBlame.java MODULE BOXER NAMES` | what keeps a place a reference in `WasmRawIntegers`, by the bytes its boxes and reads would save: its class is of `am.ik.wasm`, `MODULE` what the pass takes, `BOXER` the index of `_int_new` there (81 in spring-di's); `-Droots=true` follows a place to the first that is no integer, `-Dtop`, `-Dex` how many kinds and examples |
| `tools/stress.py SOURCE OUT` | `WasmRawIntegers` with every place a number that may be one, and a second body wherever one may be: in front of the tree's classes, with `-ea -Dstress.raw=true -Dstress.split=true` |
| `tools/gen.py OUTDIR FROM TO` | programs of functions over declared integers that hand them on every way, one a seed, each call's answer and what ran printed; `OUTDIR/rows.txt` for `tools/Rows.java` |
| `tools/funcsizes.py PATTERN ERR...` | the functions whose names match, by their bytes in several compiles side by side: a run-time library's typed, at speed 0 and as it was |
| `tools/tcmp.py ROUNDS A.wasm B.wasm` | two modules of `bench/store-times.lisp`, `library.lisp` or `formats.lisp` run in turn: each row's least CPU and the ratio, and whether an answer differs |
| `tools/fn.py DUMP INDEX [FROM] [TO]` | one function's instructions, indented by frame |
| `tools/bcompile.sh`, `tools/btime.py` | the programs of `bench/` compiled and precompiled under a tag, then their CPU (user + sys) over N rounds with the tags taken in turn: the least and the median |
| `tools/sections.py ROUNDS N DIR BENCH TAG... -- SECTION...` | the sections of `bench/ColdBench.java`, each in a process of its own, the tags in turn: the least and the median |
| `tools/profile.sh MODULE NAMES OUT ARGS...` | a guest profile of a command module, its functions by samples under the names of the `[func-size]` lines |
| `bench/FieldBench.java` | slot reads through `this` and through another reference |
| `bench/IntBench.java`, `bench/IntSmall.java`, `bench/IntBig.java` | trusted 32-bit reads, small and past the i31 range, and their boxes; each kind's loop alone |
| `bench/NullBench.java`, `bench/NullBench2.java` | dereferences no test proved: a method on a ring's node, a string's length and character; `cold` holds the sites that make a shared test pay |
| `bench/ArithBench.java` | `double` and `long` loops (a Java program's register sites are fallbacks: this loop reaches none) |
| `bench/Macro.java` | `HashMap`, `ArrayList`, a sort, `TreeMap`, `StringBuilder` |
| `bench/Base64Bench.java` | the JDK's Base64 encoder and its two decoders over 3,000 bytes: `int` parameters handed on and computed with |
| `bench/TestBench.java` | class tests of one reference: a chain of `instanceof` over five classes and an interface's method; a JDK 25 prints `27050400000`, as every backend |
| `bench/Wrong.java` | receivers a body is not written for: a method reference's null, an unchecked cast's string, reflection's null and wrong class (the JDK's lines: `6`, `npe of a method reference`, `cce of a cast`, `cce of a call`, `6`, `npe of invoke`, `iae of invoke`) |
| `bench/ForEachProbe.java`, `bench/SwitchProbe.java` | an enhanced `for` beside the `for` it stands for; a `switch` over an `int` its method computes with, cases side by side and as far apart as an `int` goes (a JDK 25's two lines on every backend) |
| `bench/EachBench.java`, `bench/LengthBench.java`, `bench/SwitchBench.java` | an enhanced `for` of a body past what a loop is compiled twice for; lengths compared and computed with; a `switch` over an `int` its method computes with, cases side by side and far apart |
| `bench/lengths-and-keys.lisp` | `pick`, a `case` over an unboxed local of 32 bits, and `spans`, lengths compared, computed with and counted to: the lines `testsupport/DeclaredIntegerProgram` pins |
| `bench/untyped.lisp` | what no inline path takes: arrays of six representations through one undeclared function, arithmetic over floats nothing declares, a string's characters |
| `bench/RegexFuzz.java SEED COUNT` | random patterns over random texts, every find, group, flag, replacement and split a line: a false declaration of `regex.lisp` traps or differs from the tree without it; a JDK 25's lines but for 1.5 % (`requireEnd()` behind a search that failed, a grapheme's boundary in a region, a repeated body that took nothing), on every backend the same |
| `bench/stores.lisp` | untyped stores of every kind of value at every kind of subscript into 16 representations, answers and messages; `bench/store-times.lisp`, what one costs by representation |
| `bench/library.lisp`, `bench/formats.lisp` | what the library's functions whose numbers are declared cost (`search`, `subseq`, `parse-integer`, a URL's escapes), and the renderer of a computed `format` control by directive |
| `bench/JavaMoves.java ROUNDS WHICH` | what `java.lisp` moves and searches (`rotate`, `regions`, `repeats`, `builder`, copies, sorts, `all`): a JDK's lines |
| `bench/UniProbe.java` | 41 properties and classes over the code points, a count and a hash each: a JDK 25's lines |
| `bench/RegexBench.java ROUNDS`, `bench/RegexCompileBench.java ROUNDS`, `bench/JavaCold.java ROUNDS WHICH` | twelve patterns searched, replaced and split; the twelve compiled; what `java.lisp` converts and scans (`parse`, `bits`, `radix`, `format`, `builder`, `text`, `all`) |
| `bench/ColdBench.java HUNDREDS [SECTION]` | what the library marks `@Cold` and what runs beside it, a section a line: reflective calls, lookups, members and annotations, a `Locale`, formats, exceptions, zones, a `Path`, `Map.of` of ten; a JDK's hashes but for `forName`, a computed name nothing registers |
| `bench/Misses.java` | the misses a landing takes: a null read, stored and called through, alone and several in a body, under a `try` with a `finally`, in two `try`s of one body with a `synchronized` block, in a loop, and one nothing catches; a JDK 25's lines are the expectation on every backend |

The five calls were switched on by system properties in a build of its own (a reader's call
where `WasmStructAccess.accessDefun` answers, `_fx_val` and `_int_new` where
`speedTradesEnabled` is asked in `emitTrustedUnbox` and `emitBoxI64FromSlot`,
`WasmNullTests`, `WasmCheckedReads` and `WasmBracketedCalls` at every level in `shakeCore`):
never a build that shipped.

Every timed program prints the JDK's line on wasm at each setting (`bench/Wrong.java`'s lines:
`.kb/java-frontend.md`, "A field read through this"). CPU, the least of the runs
(the baseline 1.000): `FieldBench` readers as calls 1.199, the declared read 0.830;
`IntBench` the read as a call 1.520, the box 1.088; `NullBench` 0.983, `NullBench2` 1.024
(median 1.084); `ArithBench` the register's call 1.020; `Macro` each alone 0.91-0.99, all five
1.154, `--optimize=size` 1.923. The boxed arm of a trusted read as a call
(`am.ik.wasm.WasmBoxedReads`, with the fold's two rules): `IntSmall` 0.947, `IntBig` 1.093 (median
1.116, of 21), `IntBench` 1.047, `Macro` 0.920 (median 1.025), `NullBench` 1.014 (median 1.049, of
15), `NullBench2` 0.949, `FieldBench` 0.963.

The landings of the misses (`am.ik.wasm.WasmMissLandings`, the tree of `746901511` with and
without them, 7 rounds then 13, the least / the median): `NullBench` 1.017 / 0.993 and 0.925 /
1.028, `NullBench2` 0.812 / 1.030 and 0.994 / 0.978, `FieldBench` 0.925 / 1.033 and 1.012 /
1.011, `Macro` 0.845 / 1.055 and 1.064 / 1.003; `IntBench` and `ArithBench`, the same bytes
with and without, 1.025 / 1.000 and 1.064 / 1.025. `Misses.java` and `Wrong.java` print the
same on the interpreter, the JVM, wasm at the default and the size level and the component
with and without them, `Misses.java` a JDK 25's lines.

A field read again read once (`am.ik.wasm.WasmFieldsOnce`, applied to the modules above, 9
rounds, the least / the median): `FieldBench` 0.962 / 0.910, `IntBench` 0.822 / 0.917,
`NullBench` 0.934 / 0.973, `Macro` 0.957 / 0.918; the two probes print the same with and
without it on every backend. With the casts that branch read
once too and the blocks' pass behind (7 rounds): `FieldBench` 0.871 / 0.900, `IntBench` 0.747 /
0.862, `Macro` 1.071 / 0.964 against the modules with the landings alone.

The fields and the tests read once on every path, with the locals coalesced behind
(`am.ik.wasm.WasmFieldsOnce`, 2026-12-25; the last passes replayed over one module of each
program, as `shakeCore` hands it to the pass, with the rule before and with this one; 9 rounds,
load 75-80 of 64, the least / the median): `TestBench` 0.712 / 0.710, `FieldBench` 0.955 / 0.970,
`IntBench` 1.000 / 0.981, `NullBench` 1.008 / 1.000, `NullBench2` 0.956 / 1.006 (of 31; 1.036 /
0.918 of 15 and 1.098 / 1.138 of 9 in the same hour), `Macro` 0.990 / 1.034. With the frames'
ends shortened once more behind them (load 55-70): `TestBench` 0.822 / 0.755, `FieldBench` 0.962
/ 0.959 (of 13), `NullBench` 0.891 / 1.015, `Macro` 0.809 / 0.966; `IntBench` and `NullBench2`
are the same bytes with and without the ends, and measured 1.05 / 1.06 and 1.08 / 1.03 apart
from themselves. `Misses.java` prints a JDK 25's lines on every backend and `Wrong.java` what
it printed before.

The integer paths of 2026-12-25 (`.kb/optimize-dead-code-elimination.md`, "The integer paths at
the default level"), the tree of `912cbb391` and the one with all of them, load 50-60 of 64, the
least / the median: `EachBench` 0.919 / 0.870, `LengthBench` 0.768 / 0.939, `SwitchBench` 0.707 /
0.636 (7 rounds each), `Macro` 1.155 / 1.152 of 9 rounds and 0.986 / 1.046 of 17; `IntBench` the
same bytes. The two probes print a JDK 25's lines and `lengths-and-keys.lisp` the interpreter's on
every backend, at the default, the size and the off level.

A declared variable handed on in the box it came in (`.kb/wasm-unboxed-locals.md`, "The exact
flavour"), the tree of `6839b6783` with and without it, load 8-13 of 64, the least / the median:
`Macro` 0.984 / 1.005 and `SwitchBench` 1.000 / 0.939 (11 rounds), `Base64Bench` 1.030 / 1.028 (41
rounds; 1.000 / 1.000 of 21 with the binding exact and no box kept, so the box is what costs).
`IntBench`, `IntSmall`, `IntBig`, `ArithBench`, `LengthBench`, `EachBench` and `FieldBench` are the
same bytes with and without.

A value computed again, computed once (`am.ik.wasm.WasmValuesOnce`, 2026-12-26), the tree of `283532961`
with and without it, load 9-24 of 64, the least / the median: `Macro` 0.977 / 1.006 and `Base64Bench`
0.901 / 0.895 (11 rounds); 7 rounds each `IntBench` 1.019 / 1.012, `IntSmall` 0.995 / 1.009, `IntBig`
0.965 / 0.959, `FieldBench` 0.929 / 1.007, `TestBench` 0.941 / 0.957, `EachBench` 1.000 / 0.939,
`LengthBench` 0.948 / 0.979, `ArithBench` 1.000 / 1.018, `NullBench` 0.974 / 0.987, `NullBench2` 0.979 /
0.931. `SwitchBench` comes out as the same machine code (`wasmtime objdump`) and measures 0.978 / 1.000
of 25 rounds and 1.045 / 1.020 of 41: what the clock tells apart here. The probes print a JDK 25's lines
on wasm at both levels and as a component, `Wrong.java` at the default level what it printed.
