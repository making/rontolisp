# spring-di: the wasm as small as it goes

Difficulty: High

The goal is the smallest wasm a Java program over a large library compiles to;
`examples/java/spring-di` is the yardstick. The number minimized is the module's **raw bytes**,
`--optimize=size` first (Preview 1 and the component), then the default level, with gzip -9
recorded beside it: raw is the target also where gzip grows (`.kb/size-measurement.md`). A
smaller module is also a shorter Cranelift compile, which is spring-di's start-up without
wasmtime's cache.

By the compiler's classes, `-o x.wasm` (raw / gzip -9): the tree the seventh round began from
(2026-12-30) and the tree with that round and the text of an object whose type tells its classes:

| flags | 2026-12-08 | `ebd76ce737` | the seventh round |
|---|---|---|---|
| `--optimize=size` | 3,107,859 / 1,163,608 | 1,017,582 / 614,311 | 933,594 / 564,588 |
| `--component --optimize=size` | 3,114,157 / 1,163,445 | 1,025,565 / 619,175 | 943,853 / 570,231 |
| default | 4,340,602 / 1,457,509 | 2,032,433 / 848,551 | 1,988,924 / 812,495 |
| `--component` | 4,347,537 / 1,458,234 | 2,040,849 / 852,985 | 2,001,668 / 817,140 |

The round's levers, each with its bytes, are in `.kb/wasm-gc-strings.md` ("At the size levels the
literals are elements of one array"), `.kb/optimize-dead-code-elimination.md` ("The least body bytes
a place are 4"), `.kb/instance-syntax.md` ("A bare structure") and `.kb/java-frontend.md` (a failed
dispatch, a text of lines, a zone's city).

## Left at the size level

The module is code 727,146 B (10,305 functions; `call` 205,698 B, `local.get` 161,844, `i32.const`
52,236), the packed memory 173,946, functions 10,666, elements 9,919, globals 7,895, types 3,281. No
lever known is 1 % of it; at most (2026-12-30, spring-di):

1. **What the memory image holds** (the artefacts' `tools/texts.py`, `tools/PackSize.java`). The pack is
   settled (LZ and Huffman; no adaptive coder, the user's decision of 2026-12-22), so what is left is
   its content. What each text costs, before the round's last three levers: `%class-members` 37 KB,
   the zones' rules 17, `%java-class-names` 13, `%jdk-named-methods` 12, `%class-object` 10, `%array-of` 9,
   the zones' names 8 (6 now), `%jdk-generics` 8.
   - **The literals below 200 bytes stand in the order the code named them**: 5,179 of 160,891 B, some 44 KB
     of the pack, half of it the messages of exceptions. In one block and sorted 2,606 B less (the packer
     over the edited image; in one block as they are 587), and the table loses its gaps. Interned in that
     order in front of the code (`StringTable`, behind the layouts' words) nothing has to be moved. Every
     program has them, so this is the one to try first.
   - **A structure's tag is a text**, `%struct-` and the class's name: 6 KB, and 2 KB of the words that say
     where each is. It is what finds an object's class (`%obj-tag`, `%java-class-of-tag`,
     `JavaLowering.lambdasByTag`). By the structure's number (`%obj-which` over all of them as they are
     registered) no text is needed; a bare structure then prints no name of its own.
   - **The lists `getMethods()` picks from, and its runs**: 955 and 1,567 B of `%class-members`. They say what
     a class overrides, which the lists themselves tell where the program runs. Its code is not sized.
   - **A member's use is a number, nearly always the one before and one more** (`u316`, `u317`: 2,023 of
     2,379): counted by the reader (`AccessibleObject.use`'s callers) from a line's first, 1,392 B.
   - **The table of the literals** (their lengths and gaps) stands beside the packed memory: packed with
     it 600 to 1,000 B.
2. **A run of instructions that differs by a constant in its middle**, the constant a parameter:
   1,711 B in 79 functions. Whole bodies that differ by constants alone 127 B, by constants and
   callees 1,075.
3. **A function that answers a boolean, as `i32`**: 1,094 B, 168 of 499 such functions pay (1,996 sites
   test the answer, 1,568 take it as a value). A `void` method's nil: 0.5 KB.
4. **The report of a wrong argument count** in a program that is Java alone: `_arity_err`, its pieces and
   the callee's shape in the dispatchers, 1.7 KB of hello-mvcfn-spring's Worker on 2026-12-25 (k17). A JDK
   raises a `ClassCastException` there, as a failed dispatch does here now.

Measured and not taken: an outliner of three bytes (larger on six of eight programs), more rounds of
it, a `catch_ref` for each pair of handlers (1.6 KB, another meaning).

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
