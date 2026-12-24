# spring-di: the wasm as small as it goes

Difficulty: High

The goal is the smallest wasm a Java program over a large library compiles to;
`examples/java/spring-di` is the yardstick. The number minimized is the module's **raw bytes**
(Preview 1 and the component, `--optimize=size` and the default), with gzip -9 recorded beside
it: raw is the target also where gzip grows (`.kb/size-measurement.md`). A smaller module is
also a shorter Cranelift compile, which is spring-di's start-up without wasmtime's cache.

Measured 2026-12-24 and 2026-12-25 (the exec jar, `-o x.wasm`, raw / gzip -9): integration
`5405e370a`; the tree of `746901511`, which holds the first round (a body's `this` declared an
instance, the fold's two rules, the boxed arm of a trusted read as a call); `499e6a1e8`, with the
second (the misses of a body landing in one place, a field read again read once where the first
read stands straight in front); and `2124d8843`, with the third (the fields and the class tests
read once on every path, the frames' ends and the locals once more behind them)
(`.kb/optimize-dead-code-elimination.md`, "The misses of a body, one landing" and "A field read
again, read once"). Each tree holds what other items merged meanwhile:

| flags | at `5405e370a` | `746901511` | `499e6a1e8` | `2124d8843` | 2026-12-08 |
|---|---|---|---|---|---|
| default | 3,063,743 / 953,645 | 2,783,391 / 920,352 | 2,650,295 / 926,093 | 2,590,995 / 921,516 | 4,340,602 / 1,457,509 |
| `--optimize=size` | 1,235,655 / 657,013 | 1,190,081 / 645,081 | not compiled | 1,183,621 / 642,568 | 3,107,859 / 1,163,608 |
| `--component` | 3,073,628 / 959,298 | 2,793,298 / 925,552 | not compiled | 2,601,003 / 926,445 | 4,347,537 / 1,458,234 |
| `--component --optimize=size` | 1,244,597 / 661,963 | 1,198,551 / 649,312 | not compiled | 1,192,594 / 648,569 | 3,114,157 / 1,163,445 |

Each lever against its own tree without it: the landings 2,783,391 / 920,352 -> 2,728,939 /
924,774 (`746901511`), the fields read once behind a plain cast 2,706,125 / 922,114 -> 2,670,371
/ 927,724 (`5c62951da`), behind a cast that branches 2,670,268 / 927,767 -> 2,652,772 / 926,562
(`d68c66194`), on every path with the class tests, the ends and the locals behind 2,647,603 /
925,622 -> 2,590,995 / 921,516 (`2124d8843`); no size module changes a byte (1,183,621 with and
without the last).

hello-mvcfn-spring's Worker (`--no-wasi --host-output`, `SOURCE_DATE_EPOCH=1767225600`) at the
default level: 7,419,374 / 1,891,273 at `746901511`; on the tree of `499e6a1e8` 7,361,263 /
1,881,126 without the second round, 7,241,033 / 1,895,491 with it and 7,110,308 / 1,895,710 with
the third; 7,101,265 / 1,894,778 at `2124d8843`. At `--optimize=size` 3,959,069 / 1,448,546
(`746901511`); `--optimize=closed` 632,708 / 389,779 on the first round's tree; no change of the
rounds touches a size level. The default module is 2.2 times the size level's. What the rounds
made of the other programs, each against a tree without it:
`.kb/optimize-dead-code-elimination.md`, "The size level's calls, measured at the default
level", "The misses of a body, one landing" and "A field read again, read once".

Left, each sized on today's modules:

1. **The default level's speed paths.** Each of the size level's calls was measured at the
   default level, bytes and CPU, and none is taken
   (`.kb/optimize-dead-code-elimination.md`, "The size level's calls, measured at the default
   level"): readers -312,540 B for +20 % on field reads, trusted integer reads -152,626 for
   +52 %, the root's box -82,404 for +9 %, the null test -52,084 for +2.4 % where two
   dereferences are a loop's turn, the operator register -41,369 for +7 % on a generic float
   loop. What shrinks a path where it stands is what was made: the declared read, the boxed
   arm's call, the fold's rules, the landings, which leave a null test 2 B, a read of another
   receiver 17 and a store 14 less with no call on the path, and the fields and the class
   tests read once, which leave a slot read behind another of the same object 7 B where 14
   stood and a class test behind another 7 where 28 stood, for less CPU
   (`.todo/artefacts/o03-spring-di-the-wasm-as-small-as-it-goes/`: the programs, the
   censuses, the timing). What is left, of the default module at `2124d8843` (2,194,909 B of
   code; the artefacts' `tools/standing.py`, `tools/census.py` and `tools/hist.py`):
   - **The integer paths**, the most of it: a trusted 32-bit read with its boxed arm's call,
     4,530 sites of 19 B (86,070 B); the box by range, 3,887 sites of 22 to 24 B (1,761 of
     them behind a `local.tee`, 42,264 B); `local.get; ref.cast (ref i31); i31.get_s`, 9,486
     sites of 7 B (66,402 B); the 64-bit read's `ref.test (ref i31); if (result i64)`, 2,725
     sites. As calls the first two are the -152,626 and -82,404 B above. Read again of one
     local they are not worth a pass: an i31's integer -2,182 B for +1,514 gzip, a trusted
     read 178 repeats (`.kb/optimize-dead-code-elimination.md`, "A field read again, read
     once", not made). Nothing that shortens one where it stands is known.
   - **A class test that stands**: 1,022 of 28 B, and 553 of 30 that keep the layout's address
     for the tests behind them; 766 are the only test of their local in the body (a
     `br_table`'s arms each test alone). Not built, not sized: the reads of a reference in the
     arm its test selects cast again, where the test held says the cast does not fail (the
     fold's to know, `.kb/wasm-ref-type-fold.md`).
   - **A slots read that stands**: 3,928 `local.get; ref.cast; struct.get` (9 B, 35,352 B) and
     1,226 behind a cast that branches (12 B, 14,718 B): the only read of its local in the
     body (3,179 of the 3,407 pairs of a never-assigned local) or the first behind the
     local's assignment (769). A first read at a body's start would trap on a false
     declaration where no read runs and is 1,057 B over 56 bodies: not made.
   - **A null test alone in its frame**: 1,628 tests of 7 B (11,414 B). A landing is 6 B and
     its site 2: nothing smaller is known that reports the null where the test stands. Not
     built, not sized: a field read or stored through another receiver tests the receiver in
     front of a cast that fails on the null too, so a reader's miss that reported the null
     (`%struct-miss`, on every backend; a store's null then reported behind its value, as
     JLS 15.26.1 has it) would take that test.
   - **The operator register**: 3,620 sites of 8 B (29,362 B) and 1,338 stores of another
     shape (5,483 B). A Java program's are the fallbacks of fused sites, which run where a
     value left its range, and the runtime's own generic arithmetic: a call there costs a Java
     loop nothing measurable and a generic Common Lisp float loop 7 %. A pass that takes only
     the sites behind a fused site's bail would have the first without the second (not built;
     which of the 3,620 are such is not counted).
   - **gzip**: the second round cost the Worker +14,365 B gzip for -120,230 raw and the Java
     examples' 27 modules +31,369 for -353,230: a null test's 7 B and a read's 9 were strings
     a module repeats thousands of times, and a label counted from the site or a local of the
     body's own is none. Of the third, the reads of an assigned local cost the Worker +7,153
     for -65,936, the class tests -287 for -51,283, and the frames' ends and the locals once
     more behind the reads give back 6,944 (spring-di 4,407, under its gzip before the
     round). Nothing else that keeps the raw bytes and gives the gzip back is known.
   - **hello-ningle's size Worker, 18 B over what it was before the first round** (1,048,997
     B at `499e6a1e8`): the fold's rule leaves `numerator`'s body a run the module holds
     twice, of which the runs' pass makes a function (32 B) where the operands' merge made
     `numerator` and `denominator` one body; `denominator`'s 36 B stand alone. The merge ahead
     of the runs weighs a pair against the runs behind it, not what a third site calling the
     merged body would save. Not fixed.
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
