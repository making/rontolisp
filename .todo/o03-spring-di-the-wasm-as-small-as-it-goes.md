# spring-di: the wasm as small as it goes

Difficulty: High

The goal is the smallest wasm a Java program over a large library compiles to;
`examples/java/spring-di` is the yardstick. The number minimized is the module's **raw bytes**
(Preview 1 and the component, `--optimize=size` and the default), with gzip -9 recorded beside
it: raw is the target also where gzip grows (`.kb/size-measurement.md`). A smaller module is
also a shorter Cranelift compile, which is spring-di's start-up without wasmtime's cache.

Measured 2026-12-24 (the exec jar, `-o x.wasm`, raw / gzip -9): integration `5405e370a`; the
tree of `746901511`, which holds the day's first round (a body's `this` declared an instance,
the fold's two rules, the boxed arm of a trusted read as a call); `5c62951da`, with the misses
of a body landing in one place; `d68c66194`, with a field read again read once behind a plain
cast; and the round's end, with the casts that branch read once too
(`.kb/optimize-dead-code-elimination.md`, "The misses of a body, one landing" and "A field read
again, read once"). Each tree holds what other items merged meanwhile:

| flags | at `5405e370a` | `746901511` | `5c62951da` | `d68c66194` | the round's end | 2026-12-08 |
|---|---|---|---|---|---|---|
| default | 3,063,743 / 953,645 | 2,783,391 / 920,352 | 2,706,125 / 922,114 | 2,670,268 / 927,767 | 2,652,772 / 926,562 | 4,340,602 / 1,457,509 |
| `--optimize=size` | 1,235,655 / 657,013 | 1,190,081 / 645,081 | 1,188,483 / 644,643 | 1,188,399 / 644,653 | the same bytes | 3,107,859 / 1,163,608 |
| `--component` | 3,073,628 / 959,298 | 2,793,298 / 925,552 | 2,715,980 / 927,012 | not compiled | 2,662,627 / 931,275 | 4,347,537 / 1,458,234 |
| `--component --optimize=size` | 1,244,597 / 661,963 | 1,198,551 / 649,312 | not compiled | not compiled | not compiled | 3,114,157 / 1,163,445 |

Each lever against its own tree without it: the landings 2,783,391 / 920,352 -> 2,728,939 /
924,774 (`746901511`), the fields read once behind a plain cast 2,706,125 / 922,114 -> 2,670,371
/ 927,724 (`5c62951da`), behind a cast that branches 2,670,268 / 927,767 -> 2,652,772 / 926,562
(`d68c66194`); no size module changes a byte.

hello-mvcfn-spring's Worker (`--no-wasi --host-output`, `SOURCE_DATE_EPOCH=1767225600`) at the
default level: 7,419,374 / 1,891,273 at `746901511`, 7,321,927 / 1,901,395 with the landings;
7,270,245 / 1,892,821 at `5c62951da`, 7,256,402 / 1,896,298 with the fields read once. At
`--optimize=size` 3,959,069 / 1,448,546 (`746901511`); `--optimize=closed` 632,708 / 389,779 on
the first round's tree; no change of the round touches a size level. The default module is 2.2
times the size level's. What the first round made of the other programs, measured against a tree
without it: `.kb/optimize-dead-code-elimination.md`, "The size level's calls, measured at the
default level".

Left, each sized on today's modules:

1. **The default level's speed paths.** Each of the size level's calls was measured at the
   default level, bytes and CPU, and none is taken
   (`.kb/optimize-dead-code-elimination.md`, "The size level's calls, measured at the default
   level"): readers -312,540 B for +20 % on field reads, trusted integer reads -152,626 for
   +52 %, the root's box -82,404 for +9 %, the null test -52,084 for +2.4 % where two
   dereferences are a loop's turn, the operator register -41,369 for +7 % on a generic float
   loop. What shrinks a path where it stands is what was made: the declared read, the boxed
   arm's call, the fold's rules, the landings, which leave a null test 2 B, a read of another
   receiver 17 and a store 14 less with no call on the path, and the fields read once, which
   leave a slot read behind another of the same object 7 B where 14 stood (17 through another
   receiver) and cost a loop of them less CPU
   (`.todo/artefacts/o03-spring-di-the-wasm-as-small-as-it-goes/`: the programs, the
   censuses, the timing). What is left, of the default module at the round's end (2,256,688 B
   of code):
   - **A slots read that stands**: 6,076 `local.get; ref.cast; struct.get` (9 B) and 3,141
     behind a cast that branches (12 B) are a body's first or stand in an arm of their own,
     3,526 of them of a local the body assigns. A first read where the frames of a body's
     reads meet would take most (it traps on a false declaration where no read runs, so it
     is the lowering's to ask for, of a body's `this`); a local assigned once in front of its
     reads is the resumable bodies' `this` (9,428 of the Worker's 15,057 plain reads).
   - **A null test alone in its frame**: 1,628 tests of 7 B (11,414 B). A landing is 6 B and
     saves a test 5: nothing smaller is known that reports the null where the test stands.
   - **The root's box**: 1,764 sites of 24 B (42,336 B); its call is +9 % on an `int` loop.
   - **The operator register**: 3,620 sites of 8 B (29,362 B) and 1,370 stores of another
     shape (5,619 B). A Java program's are the fallbacks of fused sites, which run where a
     value left its range, and the runtime's own generic arithmetic: a call there costs a Java
     loop nothing measurable and a generic Common Lisp float loop 7 %. A pass that takes only
     the sites behind a fused site's bail would have the first without the second (not built;
     which of the 3,620 are such is not counted).
   - **gzip**: the landings cost spring-di +4,422 B gzip for -54,452 raw and the fields read
     once behind a plain cast +5,610 for -35,754 (behind a cast that branches -1,205 for
     -17,496): what the first two shorten was a string a module repeats thousands of times,
     and a label counted from the site or a local of the body's own is none. Nothing that
     keeps the raw bytes and gives the gzip back is known.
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
