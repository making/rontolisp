# spring-di: the wasm as small as it goes

Difficulty: High

The goal is the smallest wasm a Java program over a large library compiles to;
`examples/java/spring-di` is the yardstick. The number minimized is the module's **raw bytes**,
`--optimize=size` first (Preview 1 and the component), then the default level, with gzip -9
recorded beside it: raw is the target also where gzip grows (`.kb/size-measurement.md`). A
smaller module is also a shorter Cranelift compile, which is spring-di's start-up without
wasmtime's cache.

By the compiler's classes, `-o x.wasm` (raw / gzip -9): the tree with the seventh round (2026-12-30) and
the one with the eighth (2026-12-31, over an integration whose Java refuses a null receiver at more calls):

| flags | 2026-12-08 | the seventh round | the eighth round |
|---|---|---|---|
| `--optimize=size` | 3,107,859 / 1,163,608 | 933,594 / 564,588 | 913,725 / 546,755 |
| `--component --optimize=size` | 3,114,157 / 1,163,445 | 943,853 / 570,231 | 921,611 / 551,793 |
| default | 4,340,602 / 1,457,509 | 1,988,924 / 812,495 | 1,957,757 / 787,139 |
| `--component` | 4,347,537 / 1,458,234 | 2,001,668 / 817,140 | 1,966,277 / 791,951 |

The levers, each with its bytes, are in `.kb/wasm-gc-strings.md` ("At the size levels the literals are
elements of one array"), `.kb/optimize-dead-code-elimination.md` ("The least body bytes a place are 4",
"Those of 2026-12-31"), `.kb/instance-syntax.md` ("A bare structure") and `.kb/java-frontend.md` ("That object
is found", a failed dispatch, a text of lines, a zone's city).

## Left at the size level

The module is code 724,082 B (`call` 205,698 B, `local.get` 161,844, `i32.const` 52,236 on 2026-12-30), data
156,622, functions 10,849, elements 10,278, globals 7,865, types 3,288. No lever known is 1 % of it; at most
(2026-12-31, spring-di):

1. **A class nobody makes an instance of has no constructor**: 4,082 B less, first of all. 126 of the 1,409
   structures (abstract classes, classes a test or a slot alone names) have an allocator nobody calls, so a
   number of their own and no place: 1,395 runs of `%structure-place`, 3,967 B of the pack, where there
   would be one. In `JavaLowering.structure` the option is `(:constructor nil)` where the forms of the
   program (`named`) do not hold the allocator's name and no session follows. Tried by the compiler's
   classes alone, no test run: spring-di 913,725 / 546,755 -> 909,643 / 542,696, JMustache's `Shelf` 88,903
   / 50,888 -> 88,282 / 50,575, but the shop 50,697 / 27,540 -> 50,757 / 27,464: three bodies that differ by
   five callees are one with five references as parameters there, which is more bytes than it saves. To be
   found first: what that merge leaves out of its count (the declared references' segment is 21 B more, the
   types 9).
2. **What the memory image holds** (the artefacts' `tools/cost.py`: what the pack's codes cost a literal, by
   kind). The pack is settled (LZ and Huffman; no adaptive coder, the user's decision of 2026-12-22), so what
   is left is its content. Of 155,979 B: `%class-members` 30.8 KB (134,460 B of text), the 2,109 sentences 21.0
   (messages of exceptions), the zones' names 14.6, `%java-class-names` 10.5 (54,301), the `%class-object` records
   7.6, the generics 6.0, `%jdk-named-methods` 5.8, 1,099 words 5.6, the zones' display names 4.4, 517 dotted names 4.0,
   the runs of `%obj-which` 6.0 (4.0 of them item 1's).
   - **The literals below 200 bytes in the order of their characters**: 2,126 B less of the packed memory in one block,
     moved behind the shake where they are a droppable range and every `i32.const` that cites them builds a
     literal, and kept where the pack is smaller. Interned in that order in front of the code three programs of eight are
     larger (`.kb/wasm-gc-strings.md`, "In the order of their characters"; `tools/litorder.py`, `tools/litscan.py`).
     Neighbours that share a quote are 130 B less again. What a data table names a literal by (`WasmKeyedConstants`)
     has to be written behind the move.
   - **The trees of 16 runs or more in a test position**: 3.4 KB of code in nine functions; as one search over tables of
     where the runs begin some 1.5 to 2 KB less (`.kb/java-frontend.md`, "Counted, not built"). Slower at the
     size level alone.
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
5. **The report of a wrong argument count** in a program that is Java alone: `_arity_err`, its pieces and
   the callee's shape in the dispatchers, 1.7 KB of hello-mvcfn-spring's Worker on 2026-12-25 (k17). A JDK
   raises a `ClassCastException` there, as a failed dispatch does here now.

Measured and not taken: an outliner of three bytes (larger on six of eight programs), more rounds of
it, a `catch_ref` for each pair of handlers (1.6 KB, another meaning), the literals interned in the order of
their characters.

## Left at the default level

1. **An `int` handed to and answered by a function unboxed** where the call is bound: a second entry of
   `i64`, the boxed one a wrapper the shake drops where nothing dispatches to it. 3,441 trusted reads of
   two blocks (19 B), 829 that leave, 2,711 boxes in line (22 B). At most 43,311 B when the module had
   3,586 and 2,906 (a minimum cut over the direct calls, without the wrappers and the soundness),
   29,788 with only the parameters read as integers. Not built.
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
4. **The run time's Lisp with its counters and lengths declared**: the reads that bail and the dual
   locals are its (`%regex-gr-next`, `%java-utf8-string`, `%java-format-to`, `%java-nearest-binary`,
   `%java-read-number`). A false declaration traps on wasm where no handler catches it, so each needs
   what the callers can hand in; `LispFormatterTest`.

## Every change

The four backends' output the same, spring-di's `Hello, Spring!` on Preview 1 and the component; no
row of the artefacts' `tools/rows.txt` larger (`tools/Rows.java`, some 3 minutes), nor a case of
`ci-spec.yaml` at the size level, nor the Spring Workers (list the ones that change); no more CPU at
the default level where a lever reaches it (`tools/btime.py`). Record each lever's measured bytes in
`.kb` whether made or rejected.
