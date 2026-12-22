# spring-di: the wasm as small as it goes

Difficulty: High

The goal is the smallest wasm a Java program over a large library compiles to;
`examples/java/spring-di` is the yardstick. The number minimized is the module's **raw bytes**
(Preview 1 and the component, `--optimize=size` and the default); gzip is recorded beside it
and must not be what pays (`.kb/size-measurement.md`). A smaller module is also a shorter
Cranelift compile, which is spring-di's start-up without wasmtime's cache.

Measured 2026-12-08 (the exec jar, `-o x.wasm`), integration after this round's eight levers,
each with its bytes in `.kb`: the operator register's call, a null test a call answers and the
trusted read (the size level's, `.kb/optimize-dead-code-elimination.md`), the indices by use,
the channel's dead stores (`.kb/multiple-values.md`), a variable read in place and the cast's
miss (`.kb/defstruct.md`), spring-di's declared resources (`.kb/java-frontend.md`):

| flags | bytes | gzip -9 | at `ce2e5a5e9` | on develop `2d6398133` |
|---|---|---|---|---|
| default | 4,340,602 | 1,457,509 | 4,706,858 / 1,582,254 | 6,490,350 / 1,654,892 |
| `--optimize=size` | 3,107,859 | 1,163,608 | 3,589,333 / 1,276,359 | 5,525,125 / 1,383,106 |
| `--component` | 4,347,537 | 1,458,234 | 4,713,724 / 1,581,925 | 6,473,367 / 1,654,704 |
| `--component --optimize=size` | 3,114,157 | 1,163,445 | 3,595,305 / 1,274,749 | 5,514,284 / 1,382,121 |

hello-mvcfn-spring's Worker (`--no-wasi --optimize=size`): 14,527,293 / 2,943,586 ->
13,645,166 / 2,887,106. `--native` 31,860,704 B (32,286,304 with `ce2e5a5e9`'s jar over
today's metadata; `rontolisp-native/build.sh` into a scratch directory on the class path).
Start-up (median of 7, load 6-19, from `ce2e5a5e9`): Preview 1 0.224 -> 0.220 s cached,
1.397 -> 1.304 s uncached; at size 0.201 -> 0.194 / 1.335 -> 1.273 s; the component 0.215 ->
0.200 / 1.277 -> 1.343 s (within noise).

Left, each sized on today's modules:

1. **The default level's speed paths**, each a trade the size level declines: the inline slot
   read (10,073 sites, ~290 KB), a dereference's null test (~9,400 sites of ~12 B; a
   `br_on_non_null` shape is 2-3 B shorter, but the opcode is outside `WasmSections` and
   `WasmCodeModel` and every pass that follows branches would need it), the operator register
   around a generic helper (5,375 sites, 44 KB; as a function, +7 % on a generic float loop),
   the trusted 32-bit unbox's inline i31 test.
2. **The Worker's channel** (done 2026-12-17, `.kb/multiple-values.md`): the premise of
   the 2026-12-08 numbers no longer holds. The three closed Spring Workers
   (`--optimize=closed`, one thread) have no async frames and no `%mv-spill` global: 0
   `struct.set` / 0 reads (hello-mvcfn 2,458,083, rest-controller 2,952,891,
   spring-boot-webmvc 7,177,494 B). The size-level hello-mvcfn Worker (`--no-wasi
   --optimize=size`, 6,039,721 / 1,707,510 B) holds 4 `struct.set(73,3)` of its 1,509
   channel reads, and its one restore is live (an await caller reads the channel), so
   making a struct field a heap save slot removes nothing there. The pass still takes
   mvcfn Preview 1 620,732 -> 610,556 B (182,545 -> 181,008 gzip); closed Workers,
   spring-di, yavi and mvcfn component unchanged. Left: nothing of the old -25 KB
   prediction; a resume whose tail settled one value still clears then stores nil, which
   would need a way to store nil without the clear (not sized).
3. **The literal globals' start** (measured 2026-12-17): spring-di `--optimize=size` 5,501
   literal globals: start `call N; global.set g` 27,402 B, table 6,343 B, declarations 27,505 B
   (5 B each), reads 29,367 B over 10,609 sites (4,107 literals read once, 16 never);
   hello-mvcfn-spring's Worker 4,652 (6,001 eqref globals): 23,173 / 5,208 / 23,260 / 23,797 B
   over 8,616 sites (3,481 once, 35 never). One `$buckets` array element per literal
   (`.kb/wasm-gc-strings.md`, "Where the bytes are, and why one array does not pay")
   removes declarations and stores but makes a read `global.get` 2 + `i32.const` 2-3 +
   `array.get` 3-4 B against 2-3 B, counted +20,478 B on spring-di and +14,878 B on the
   Worker (a 128-field struct adds 2 B of field type each: still a loss). Left: the per-literal
   `call; global.set` pair has no smaller encoding (one call builds one value, each set names a
   distinct global); the table's 6,343 B is ~1.15 B an entry.
4. **The empty passive segments** (done 2026-12-17, `.kb/optimize-dead-code-elimination.md`):
   142 in spring-di (284 B) / 53 yavi / 79 mvcfn; dropped with the data indices renumbered:
   spring-di -288/-296 B raw (Preview 1 / component), yavi Member -106/-102, Booking -100/-96,
   mvcfn -158; Workers (`--no-wasi`) byte-identical.
5. **gzip**: the packed memory costs +38 KB gzip; its sequences compress worse than the text.

The former Left 3 (SpEL, ASM, CGLIB reached through run-time values) was measured 2026-12-22
at `93374d90a`: code left is spring-di 589,727 B default / 206,227 B size (Preview 1) and
589,902 / 206,276 B (component), zero on hello-mvcfn-spring's closed Worker, 86,221 B on
rest-controller `Application`'s, 116,919 B on spring-boot-webmvc's; 86% of spring-di's sits
behind two run-time guards and no general compile-time rule drops it. Numbers and paths:
`.kb/java-frontend.md`, "SpEL, ASM and CGLIB still standing".

Every change: the four backends' output the same, spring-di's `Hello, Spring!` on Preview 1,
the component and `--native`; the other Java examples' and `size-report/`'s wasm not larger
(list the ones that change); the start-up with and without wasmtime's cache recorded.
Record each lever's measured bytes in `.kb` whether made or rejected.
