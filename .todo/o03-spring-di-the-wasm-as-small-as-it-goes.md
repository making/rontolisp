# spring-di: the wasm as small as it goes

Difficulty: High

The goal is the smallest wasm a Java program over a large library compiles to;
`examples/java/spring-di` is the yardstick. The number minimized is the module's **raw bytes**,
`--optimize=size` first (Preview 1 and the component), then the default level, with gzip -9
recorded beside it: raw is the target also where gzip grows (`.kb/size-measurement.md`). A
smaller module is also a shorter Cranelift compile, which is spring-di's start-up without
wasmtime's cache.

By the compiler's classes, `-o x.wasm` (raw / gzip -9), the tree with the ninth round (2026-12-31), with the tenth and
the eleventh (2027-01-01), with the twelfth, in front of the thirteenth and with it (2027-01-02), the last four the
default level's, the size level's by chance:

| flags | 2026-12-08 | the ninth round | the tenth | the eleventh | the twelfth | in front of the thirteenth | the thirteenth |
|---|---|---|---|---|---|---|---|
| `--optimize=size` | 3,107,859 / 1,163,608 | 902,033 / 537,774 | 847,280 / 501,703 | 847,050 / 501,591 | 846,081 / 501,264 | 845,040 / 500,709 | 843,975 / 500,155 |
| `--component --optimize=size` | 3,114,157 / 1,163,445 | 914,561 / 544,556 before the tables of runs | not measured | not measured | not measured | 852,805 / 504,684 | 851,693 / 503,922 |
| default | 4,340,602 / 1,457,509 | 1,953,494 / 785,364 | 1,796,230 / 729,233 | 1,739,243 / 718,549 | 1,718,228 / 715,522 | 1,716,287 / 714,630 | 1,616,083 / 707,589 |
| `--component` | 4,347,537 / 1,458,234 | not measured | not measured | not measured | not measured | 1,725,161 / 718,383 | 1,624,973 / 711,499 |

The Spring Workers (`closed`), in front of the thirteenth round and with it: hello-mvcfn-spring 408,342 / 281,180 ->
407,592 / 280,895; rest-controller 1,125,081 / 694,503 -> 1,120,991 / 692,454; spring-boot-webmvc 2,467,400 /
1,566,219 -> 2,464,779 / 1,563,050.

Not measured with the tables of runs (`.kb/java-frontend.md`, "In a test position no tree"): 132 of the 278 cases of
`ci-spec.yaml` at the size level (from `0722-builtin-function-values-take-their-keywords` on; none of the 146 before it
is larger by them).

The levers, each with its bytes, are in `.kb/wasm-gc-strings.md` ("At the size levels the literals are
elements of one array"), `.kb/optimize-dead-code-elimination.md` ("The least body bytes a place are 4",
"Those of 2026-12-31", "And what the last move would"), `.kb/instance-syntax.md` ("A bare structure") and
`.kb/java-frontend.md` ("That object is found", "In a test position no tree", a failed dispatch, a text of lines, a
zone's city).

## Left at the size level

The module is code 717,423 B (`call` 207,463 B, `local.get` 161,210, `i32.const` 52,336), data 153,392, functions
10,593, elements 9,420, globals 7,871, types 2,593. No lever known is 1 % of it; at most (2026-12-31, spring-di):

1. **The literals below 200 bytes in the order of their characters**: at most 2,184 B less of the pack, in one block
   behind everything else; gzip grows by a kilobyte, for the numbers a body reads its literals by are then no longer one
   after another. A pass behind the shake that moves the texts only literals cite into the room they leave
   (`tools/WasmLiteralOrder.java`, tried in front of `WasmDataPack`, no test run): spring-di 906,478 / 539,961 -> 905,768
   / 541,053, the shop 50,593 / 27,349 -> 50,563 / 27,318. Two thirds are lost to the 112 rooms, each break some
   8 B and a hole left 14 B: between them lie 27 longer literals (472 KB, whose ranges the pass does not take yet), 52
   holes the shake left (10 KB, free), 21 texts something else cites and 11 tables. With the long ones moved and the
   holes filled some 32 breaks would be left. Both modules are to be built and the smaller kept, in front of every pass
   that writes down what a literal is (`WasmKeyedConstants`'s tables); nothing moves where the intern table is alive,
   which names the texts by where they lie (`.kb/wasm-gc-strings.md`, "In the order of their characters";
   `tools/litorder.py`, `tools/litscan.py`, `tools/bound.py`). Neighbours that share a quote are 130 B less again.
2. **What the memory image holds** (the artefacts' `tools/cost.py`: what the pack's codes cost a literal, by
   kind). The pack is settled (LZ and Huffman; no adaptive coder, the user's decision of 2026-12-22), so what
   is left is its content. Of 155,979 B: `%class-members` 30.8 KB (134,460 B of text), the 2,109 sentences 21.0
   (messages of exceptions), the zones' names 14.6, `%java-class-names` 10.5 (54,301), the `%class-object` records
   7.6, the generics 6.0, `%jdk-named-methods` 5.8, 1,099 words 5.6, the zones' display names 4.4, 517 dotted names 4.0.
   - **The lists `getMethods()` picks from, and its runs**: 955 and 1,567 B of `%class-members`. They say what
     a class overrides, which the lists themselves tell where the program runs. Its code is not sized.
   - **A member's use is a number, nearly always the one before and one more** (`u316`, `u317`: 2,023 of
     2,379): counted by the reader from a line's first, 1,392 B, less six readers of some 15 B
     (`AccessibleObject.use`'s callers), so a program of few uses would be larger: a text of the other kind there.
3. **A run of instructions that differs by a constant in its middle**, the constant a parameter:
   1,711 B in 79 functions. Whole bodies that differ by constants alone 127 B, by constants and
   callees 1,075.
4. **A function that answers a boolean, as `i32`**: 1,094 B, 168 of 499 such functions pay (1,996 sites
   test the answer, 1,568 take it as a value). A `void` method's nil: 0.5 KB.

Measured and not taken: an outliner of three bytes (larger on six of eight programs), more rounds of
it, a `catch_ref` for each pair of handlers (1.6 KB, another meaning), the literals interned in the order of
their characters.

## Left at the default level

1. **What an untyped store calls** (`_vec_set`; `.kb/adjustable-arrays.md`, "The speed levels' store"): with its slow
   paths tail calls the body has no reference to spill, and a store through it is 0.46 to 0.61 of its time into floats
   and 0.69 to 0.97 into 32-bit integers, two of the kinds the shared function is slower for than the arms at the site
   were. A module of one such store is 20 to 40 B larger by it, one of two or more was not sized.
   What an integer still crosses in a box is measured and is no lever of its own: moving a box or a read gives nothing
   (`.kb/wasm-unboxed-locals.md`, "An integer handed on as a number", its last bullet), a declaration does (4. below).
   An immutable global of a boxed `i64` is no number to `WasmRawIntegers` yet, and the JVM backend hands every `int` on
   in a `Long`.
2. **The speed paths** (`.kb/optimize-dead-code-elimination.md`, "The size level's calls, measured at the
   default level"):
   - **A slots read that stands**: 3,458 `local.get; ref.cast; struct.get` (31,122 B) and 1,171 behind a cast
     that branches (14,058 B), 3,025 the only read of their local. One read at a body's start is 693 B.
   - **A class test that stands**: 981 of 28 B. An `if` is 31 B, and a wasm type for each class makes every
     slot read's cast 8 times as slow ("The class tests that stand alone"). Not sized: the reads of a
     reference in the arm its test selects cast again (`.kb/wasm-ref-type-fold.md`).
   - **A null test alone in its frame**: 1,454 of 7 B. A reader's miss that reported the null
     (`%struct-miss`, on every backend) would take the test in front of a cast that fails on null too.
   - **The dispatch of an untyped `aref`** over strings and packed vectors: as runs -24,566 B for 12 to
     17 % of a loop over such arrays, counted before `aref`'s arms were made a function.
   - **The operator register's fallbacks** behind fused sites: a call there costs a Java loop nothing
     measurable, a generic Common Lisp float loop 7 %.
   - **What `WasmValuesOnce` finds and leaves**: a cast of a value whose type is the cast's, a test whose
     answer the type tells, a branch on a null that is none, 2.4 KB. The pass has the types, not an
     edit that drops one instruction.
   - **The literals in one array** (`WasmLiteralArray`) with the read in line: some 8 KB. Not timed.
3. **Where each line of a text of lines begins** (`JavaLowering.linesText`): three digits a place. By groups
   of four 15,316 B less, and a fifth more CPU of a loop over generic signatures, for a line is searched
   behind the others of its group; a line's place told by its group's and its own offset in it is not
   measured.
4. **What no mark says runs seldom.** What the library marks `@Cold`, exceptions' constructors and the generated tables
   are written for their bytes (`.kb/java-frontend.md`, "`@Cold`"). The bound of it all, the whole Java library so, is
   119 KB more of spring-di and twice the time of a loop. Of the program's own 717,928 B (Spring's) 2,299 functions are
   80,774 B smaller so, and nothing says which of them are hot. A function that only cold ones call is cold in that
   program and is not found, each being marked by hand: 836 functions of spring-di, 40,837 B (2027-01-02), of which
   the 250 found under one name at both levels are 8,890 B smaller at size. That is a bound: dispatchers, smaller there
   by their tables, and functions kept typed (`%java-text-sparse`, 426 B) are among them. The largest:
   `ZoneChanges.ruled` 890 -> 395 B, `Yearly.at` 650 -> 224, which a loop over a zone's offsets runs in another program.
5. **The run time's Lisp**: what runs seldom of `java.lisp`, `regex.lisp`, `localtime.lisp`, the paths' and the
   renderer's declares speed 0 (`.kb/declarations-type-checks.md`, "The run time's own Lisp"). By what
   speed 0 gives the others: `DELETE` 1,346 -> 951 B, `COUNT` 921 -> 598, `%CHECK-SEQUENCE-BOUNDS` 771 -> 463,
   `%FILL-RUNTIME-ARRAY` 479 -> 211 (nothing checks its bounds: a declaration would trap). `clojure.lisp` was not looked
   at.

## Every change

The four backends' output the same, spring-di's `Hello, Spring!` on Preview 1 and the component; no
row of the artefacts' `tools/rows.txt` larger (`tools/Rows.java`, some 3 minutes), nor a case of
`ci-spec.yaml` at the size level, nor the Spring Workers (list the ones that change); no more CPU at
the default level where a lever reaches it (`tools/btime.py`). Record each lever's measured bytes in
`.kb` whether made or rejected.
