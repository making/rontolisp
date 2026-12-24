# spring-di: the wasm as small as it goes

Difficulty: High

The goal is the smallest wasm a Java program over a large library compiles to;
`examples/java/spring-di` is the yardstick. The number minimized is the module's **raw bytes**
(Preview 1 and the component, `--optimize=size` and the default); gzip is recorded beside it
and must not be what pays (`.kb/size-measurement.md`). A smaller module is also a shorter
Cranelift compile, which is spring-di's start-up without wasmtime's cache.

Measured 2026-12-24 (the exec jar, `-o x.wasm`, raw / gzip -9), integration `5405e370a` and
then with a body's `this` declared an instance (`.kb/java-frontend.md`, "A field read through
this"):

| flags | at `5405e370a` | with the declared read | 2026-12-08 |
|---|---|---|---|
| default | 3,063,743 / 953,645 | 2,954,290 / 945,227 | 4,340,602 / 1,457,509 |
| `--optimize=size` | 1,235,655 / 657,013 | the same bytes | 3,107,859 / 1,163,608 |
| `--component` | 3,073,628 / 959,298 | 2,964,120 / 949,873 | 4,347,537 / 1,458,234 |
| `--component --optimize=size` | 1,244,597 / 661,963 | the same bytes | 3,114,157 / 1,163,445 |

hello-mvcfn-spring's Worker (`--no-wasi --host-output`, `SOURCE_DATE_EPOCH=1767225600`):
`--optimize=closed` 640,713 / 392,462, the same bytes with the declared read; the default
level 7,929,119 / 1,951,556 -> 7,772,938 / 1,941,485; `--optimize=size` 4,039,817 /
1,468,202 at `5405e370a` (not compiled again: the size levels keep the reader's call). The
default module is 2.4 times the size level's: 2,557,874 B of code against 954,000.

Left, each sized on today's modules:

1. **The default level's speed paths.** Each of the size level's calls was measured at the
   default level, bytes and CPU, and none is taken
   (`.kb/optimize-dead-code-elimination.md`, "The size level's calls, measured at the default
   level"): readers -312,540 B for +20 % on field reads, trusted integer reads -152,626 for
   +52 %, the root's box -82,404 for +9 %, the null test -52,084 for +2.4 % where two
   dereferences are a loop's turn, the operator register -41,369 for +7 % on a generic float
   loop. What shrinks a path where it stands is what is left
   (`.todo/artefacts/o03-spring-di-the-wasm-as-small-as-it-goes/`: the programs, the census,
   the timing):
   - **The boxed arm of a trusted integer read as a call** (not built): 4,030 sites of 38 B
     with their local (`local.tee S; ref.test i31; if (result i64) .. else local.get S;
     ref.cast $bignum; struct.get; the range's trap end`) as `block (eqref -> i64) block
     (eqref -> eqref) br_on_cast_fail 0 eqref (ref i31); i31.get_s; i64.extend_i32_s; br 1 end
     call W end`, 20 B, W one function a struct and width as `WasmCheckedReads` makes them;
     566 64-bit sites of 26 B the same. Some 76 KB. The i31 arm keeps its place; a value past
     the i31 range pays a call where its box paid `_int_new`. Measure a loop of such values
     (`IntBench.mix`) before taking it. The trap's temporary may only go where every read of
     it is inside a site.
   - **A null test of a local a dereference tested before**: at most 2,691 of the 5,242
     tests of a local (7 B each, 19 KB; the count ignores control flow). The fold refines the
     temporary the test reads (`local.get A; local.set T; local.get T; ref.is_null; if`),
     not `A`. A refinement of `T` read at `g` is one of `A` as read at `p` where `T`'s last
     assignment `s` stored `A`'s read and no loop opens between `s` and `g` holding `g`;
     `heldUntil(A, p, ..)` then ends it at `A`'s next assignment.
   - **A store through `this`**: 978 checked stores of some 40 B. The place of a `setf` keeps
     the bare `this`: a declared object is bound to a temporary by the expansion, and the
     size levels' shared store reads a symbol (`compileSharedSet`). 16 B a store if the
     expansion and `%obj-set` read through the declaration.
   - **A read of another receiver**: 2,392 inline reads of 27 B left. A null test and the
     declared read is 21 B and throws the `NullPointerException` itself.
   - 3,356 casts of a first parameter left before the declared read were of a tag
     (`%obj-which`, the predicates) and of the stores: not sized again.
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
