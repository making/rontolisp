# spring-di: the wasm as small as it goes

Difficulty: High

The goal is the smallest wasm a Java program over a large library compiles to;
`examples/java/spring-di` is the yardstick. The number minimized is the module's **raw bytes**
(Preview 1 and the component, `--optimize=size` and the default); gzip is recorded beside it
and must not be what pays (`.kb/size-measurement.md`). A smaller module is also a shorter
Cranelift compile, which is spring-di's start-up without wasmtime's cache.

Measured 2026-12-24 (the exec jar, `-o x.wasm`, raw / gzip -9): integration `5405e370a`, then
the tree this round left, with a body's `this` declared an instance
(`.kb/java-frontend.md`, "A field read through this"), the fold's two rules
(`.kb/wasm-ref-type-fold.md`, "A guard of a copy", "A call that answers nothing") and the boxed
arm of a trusted read as a call (`.kb/wasm-int-fusion.md`, `WasmBoxedReads`):

| flags | at `5405e370a` | after this round | 2026-12-08 |
|---|---|---|---|
| default | 3,063,743 / 953,645 | 2,823,773 / 921,524 | 4,340,602 / 1,457,509 |
| `--optimize=size` | 1,235,655 / 657,013 | 1,215,382 / 649,960 | 3,107,859 / 1,163,608 |
| `--component` | 3,073,628 / 959,298 | 2,833,550 / 926,436 | 4,347,537 / 1,458,234 |
| `--component --optimize=size` | 1,244,597 / 661,963 | 1,224,138 / 654,758 | 3,114,157 / 1,163,445 |

Of the default's 240 KB, other items' changes merged meanwhile are 20.6 KB (2,954,290 ->
2,933,685 with the declared read alone on both trees), the declared read 109.5 KB, the fold
29.5 KB and the boxed arm 80.6 KB measured apart (109.9 KB together). hello-mvcfn-spring's
Worker (`--no-wasi --host-output`, `SOURCE_DATE_EPOCH=1767225600`): `--optimize=closed`
640,713 / 392,462 at `5405e370a`, 634,505 / 390,316 on the merged tree, 632,708 / 389,779 with the
fold (the other two change no size level); the default level 7,929,119 / 1,951,556 ->
7,772,938 / 1,941,485 with the declared read (not compiled again behind the other two);
`--optimize=size` 4,039,817 / 1,468,202 at `5405e370a`. The default module is 2.3 times the
size level's. With what other items merged by the round's end (the tree of `2a12e5fe1`):
default 2,790,132 / 921,576, `--optimize=size` 1,190,857 / 645,227.

Left, each sized on today's modules:

1. **The default level's speed paths.** Each of the size level's calls was measured at the
   default level, bytes and CPU, and none is taken
   (`.kb/optimize-dead-code-elimination.md`, "The size level's calls, measured at the default
   level"): readers -312,540 B for +20 % on field reads, trusted integer reads -152,626 for
   +52 %, the root's box -82,404 for +9 %, the null test -52,084 for +2.4 % where two
   dereferences are a loop's turn, the operator register -41,369 for +7 % on a generic float
   loop. What shrinks a path where it stands is what was made (the boxed arm's call is the
   one that costs: +9 % on a loop reading only values past the i31 range, -5 % on one within
   it), and what is left
   (`.todo/artefacts/o03-spring-di-the-wasm-as-small-as-it-goes/`: the programs, the census,
   the timing; the census below is of the default module after this round, 2,427,536 B of
   code):
   - **A null test of a local tested before**: 7,485 tests of 7 B left (10,090 before the
     fold's rules), 2,662 of a local, 604 of those of a local a test in front of it tested
     with no assignment between (the count ignores control flow: an arm that ended, a loop).
     At most 4 KB.
   - **A store through `this`**: 978 checked stores of some 40 B. The place of a `setf` keeps
     the bare `this`: a declared object is bound to a temporary by the expansion, and the
     size levels' shared store reads a symbol (`compileSharedSet`). 16 B a store if the
     expansion and `%obj-set` read through the declaration: some 23 KB.
   - **A read of another receiver**: 2,379 inline reads of 27 B (64,701 B). A null test and
     the declared read is 21 B and throws the `NullPointerException` itself: some 14 KB, and
     the accessors' definitions go where nothing else calls them.
   - **The root's box**: 1,781 sites of 24 B (42,744 B); its call is +9 % on an `int` loop.
   - **The operator register**: 5,106 sites of 8 B (41,539 B). A Java program's are the
     fallbacks of fused sites, which run where a value left its range: a call there costs a
     Java loop nothing measurable and a generic Common Lisp float loop 7 %. A pass that
     takes only the sites behind a fused site's bail would have the first without the second
     (not built).
2. **The Worker's channel** (done 2026-12-17, `.kb/multiple-values.md`): the premise of
   the 2026-12-08 numbers no longer holds. The three closed Spring Workers
   (`--optimize=closed`, one thread) have no async frames and no `%mv-spill` global: 0
   `struct.set` / 0 reads. The size-level hello-mvcfn Worker holds 4 `struct.set(73,3)` of
   its 1,509 channel reads, and its one restore is live (an await caller reads the channel),
   so making a struct field a heap save slot removes nothing there. Left: nothing of the old
   -25 KB prediction; a resume whose tail settled one value still clears then stores nil,
   which would need a way to store nil without the clear (not sized).
3. **The literal globals' start** (measured 2026-12-17): spring-di `--optimize=size` 5,501
   literal globals: start `call N; global.set g` 27,402 B, table 6,343 B, declarations 27,505 B
   (5 B each), reads 29,367 B over 10,609 sites (4,107 literals read once, 16 never). One
   `$buckets` array element per literal (`.kb/wasm-gc-strings.md`, "Where the bytes are, and
   why one array does not pay") removes declarations and stores but makes a read `global.get`
   2 + `i32.const` 2-3 + `array.get` 3-4 B against 2-3 B, counted +20,478 B on spring-di and
   +14,878 B on the Worker. Left: the per-literal `call; global.set` pair has no smaller
   encoding; the table's 6,343 B is ~1.15 B an entry.
4. **The empty passive segments** (done 2026-12-17, `.kb/optimize-dead-code-elimination.md`).
5. **gzip**: the packed memory costs +38 KB gzip; its sequences compress worse than the text.

The former Left 3 (SpEL, ASM, CGLIB reached through run-time values) was measured 2026-12-22
at `93374d90a`: 86% of spring-di's sits behind two run-time guards and no general compile-time
rule drops it. Numbers and paths: `.kb/java-frontend.md`, "SpEL, ASM and CGLIB still
standing".

Every change: the four backends' output the same, spring-di's `Hello, Spring!` on Preview 1,
the component and `--native`; the other Java examples' and `size-report/`'s wasm not larger
(list the ones that change); the start-up with and without wasmtime's cache recorded.
Record each lever's measured bytes in `.kb` whether made or rejected.
