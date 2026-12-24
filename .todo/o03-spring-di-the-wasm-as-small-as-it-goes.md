# spring-di: the wasm as small as it goes

Difficulty: High

The goal is the smallest wasm a Java program over a large library compiles to;
`examples/java/spring-di` is the yardstick. The number minimized is the module's **raw bytes**
(Preview 1 and the component, `--optimize=size` and the default), with gzip -9 recorded beside
it: raw is the target also where gzip grows (`.kb/size-measurement.md`). A smaller module is
also a shorter Cranelift compile, which is spring-di's start-up without wasmtime's cache.

Measured 2026-12-24 (the exec jar, `-o x.wasm`, raw / gzip -9): integration `5405e370a`; the
tree of `746901511`, which holds the day's first round (a body's `this` declared an instance,
the fold's two rules, the boxed arm of a trusted read as a call); and that tree with the misses
of a body landing in one place (`.kb/optimize-dead-code-elimination.md`, "The misses of a body,
one landing"):

| flags | at `5405e370a` | `746901511` | with the landings | 2026-12-08 |
|---|---|---|---|---|
| default | 3,063,743 / 953,645 | 2,783,391 / 920,352 | 2,728,939 / 924,774 | 4,340,602 / 1,457,509 |
| `--optimize=size` | 1,235,655 / 657,013 | 1,190,081 / 645,081 | the same bytes | 3,107,859 / 1,163,608 |
| `--component` | 3,073,628 / 959,298 | 2,793,298 / 925,552 | 2,738,790 / 930,267 | 4,347,537 / 1,458,234 |
| `--component --optimize=size` | 1,244,597 / 661,963 | 1,198,551 / 649,312 | the same bytes | 3,114,157 / 1,163,445 |

With what other items merged by then (the tree of `4fb7f853c`): default 2,709,139 / 922,912,
`--optimize=size` 1,189,080 / 644,787.

hello-mvcfn-spring's Worker (`--no-wasi --host-output`, `SOURCE_DATE_EPOCH=1767225600`), the
tree of `746901511`: the default level 7,419,374 / 1,891,273, 7,321,927 / 1,901,395 with the
landings; `--optimize=size` 3,959,069 / 1,448,546; `--optimize=closed` 632,708 / 389,779 on the
first round's tree. The default module is 2.3 times the size level's. What the first round made of
the other programs, measured against a tree without it: `.kb/optimize-dead-code-elimination.md`,
"The size level's calls, measured at the default level".

Left, each sized on today's modules:

1. **The default level's speed paths.** Each of the size level's calls was measured at the
   default level, bytes and CPU, and none is taken
   (`.kb/optimize-dead-code-elimination.md`, "The size level's calls, measured at the default
   level"): readers -312,540 B for +20 % on field reads, trusted integer reads -152,626 for
   +52 %, the root's box -82,404 for +9 %, the null test -52,084 for +2.4 % where two
   dereferences are a loop's turn, the operator register -41,369 for +7 % on a generic float
   loop. What shrinks a path where it stands is what was made: the declared read, the boxed
   arm's call, the fold's rules, and the landings, which leave a null test 2 B, a read of
   another receiver 17 and a store 14 less with no call on the path
   (`.todo/artefacts/o03-spring-di-the-wasm-as-small-as-it-goes/`: the programs, the censuses,
   the timing). What is left, of the default module with the landings (2,332,712 B of code):
   - **A null test alone in its frame**: 1,646 tests of 7 B (11,540 B). A landing is 6 B and
     saves a test 5: nothing smaller is known that reports the null where the test stands.
   - **A store through `this`**: 732 stores cast with a branch to the landing (6 B) where a
     declared `this` would trap (3 B), and the landing of a body whose only cast is such a
     store: some 3 KB. The place of a `setf` keeps the bare `this`: a declared object is bound
     to a temporary by the expansion (`checkedStructWrite`), the size levels' shared store reads
     a symbol (`compileSharedSet`), and the lowering writes the place in five spots
     (`fieldPlace` and the constructors' own stores).
   - **The root's box**: 1,764 sites of 24 B (42,336 B); its call is +9 % on an `int` loop.
   - **The operator register**: 3,624 sites of 8 B (29,394 B) and 1,368 stores of another
     shape (5,611 B). A Java program's are the fallbacks of fused sites, which run where a
     value left its range, and the runtime's own generic arithmetic: a call there costs a Java
     loop nothing measurable and a generic Common Lisp float loop 7 %. A pass that takes only
     the sites behind a fused site's bail would have the first without the second (not built;
     which of the 3,624 are such is not counted).
   - **gzip**: the landings cost spring-di +4,422 B gzip for -54,452 raw, the null tests'
     nearly all of it (a test's 7 B were one repeated string, a label counted from the site is
     none). Nothing that keeps the raw bytes and gives the gzip back is known.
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
