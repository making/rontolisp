# spring-di: the wasm as small as it goes

Difficulty: High

The goal is the smallest wasm a Java program over a large library compiles to;
`examples/java/spring-di` is the yardstick. The number minimized is the module's **raw bytes**
(Preview 1 and the component, `--optimize=size` and the default); gzip is recorded beside it
and must not be what pays (`.kb/size-measurement.md`). A smaller module is also a shorter
Cranelift compile, which is spring-di's start-up without wasmtime's cache.

Measured 2026-12-07 (the exec jar, `-o x.wasm`), develop `2d6398133` -> integration after the
census and four levers:

| flags | bytes | gzip -9 | on `2d6398133` |
|---|---|---|---|
| default | 4,685,025 | 1,578,235 | 6,490,350 / 1,654,892 |
| `--optimize=size` | 3,567,557 | 1,270,929 | 5,525,125 / 1,383,106 |
| `--component` | 4,691,606 | 1,577,309 | 6,473,367 / 1,654,704 |
| `--component --optimize=size` | 3,573,319 | 1,270,546 | 5,514,284 / 1,382,121 |

`--native` 34,924,272 -> 32,144,440 B; the JVM jar 3,715,955 -> 3,223,249 B. Start-up (median
of 7, in turn): Preview 1 0.247 -> 0.229 s cached, 1.457 -> 1.487 s uncached; the component
0.246 -> 0.227 / 1.453 -> 1.327 s.

The census and the levers made, with their numbers: `.kb/java-frontend.md` ("What the wasm is
made of, 2026-12-07"), `.kb/optimize-dead-code-elimination.md` (the `%unspelled-quote` bullet,
"A parameter no body reads", "The initial memory, packed"), `.kb/wasm-int-fusion.md` (the size
level's box and unbox). The module now: code 4.04 MB in 14,685 functions (Spring 1.72 MB, the
JDK's library 774 KB, `java.lisp` 333 KB, the reflection tables 325 KB, dispatchers 162 KB),
data 577 KB (a 1.86 MB image packed).

Left, each sized on today's Preview 1 module (default / `--optimize=size`):

1. **The inlined slot read** of the speed levels (`WasmStructAccess`): 10,082 sites of ~34 B,
   343 KB / none -- the default level's largest idiom, most of the 977 KB it holds over
   `--optimize=size` (the rest is fusion's fast paths). Its miss path re-reads a temp to call
   the accessor; with the accessor's environment gone it could take the value the
   `br_on_cast_fail` carries, and its multiple-value clear is dead wherever the read is no
   settled tail.
2. **The multiple-value clear** at a function tail (`ref.null; global.set`): 28,591 / 16,002
   sites, 114 / 64 KB. Needed only where a consumer can read the channel behind the tail: a
   whole-program set of the functions a consumer's producer reaches through tail positions
   (`funcall` and dispatch included) decides which tails keep it.
3. **The operator register** set and cleared around a generic helper (`i32.const K;
   global.set; call; i32.const 0; global.set`): 5,369 / 11,355 sites, 67 / 141 KB. A helper of
   the callee's own signature per (helper, operator), or the code as an argument.
4. **A member's null test**, `(or x (%java-npe))`: ~9,400 sites of ~12 B, ~110 KB at both
   levels; a call of one helper at the size level.
5. **gzip**: the packed memory costs +38 KB gzip (+2.5 %); its sequences compress worse than
   the text did. Streams split by kind (tokens, literals, distances) would cost the decoder
   little.
6. **What the program reaches**: SpEL 249 KB, ASM 338 KB, CGLIB 109 KB of code no JDK run of
   this program calls, and the resources a computed name carries (253 KB of the image:
   Spring's XSDs, a DTD, a `pom.xml`, a LICENSE), all reached through values decided where the
   program runs; a resource name bounded by the constants every caller passes would need the
   values a parameter takes.
7. **The empty passive segments** the pack leaves ahead of the literal table's (2 B each,
   ~3 KB): renumbering the data index `array.new_data` names instead.

Every change: the four backends' output the same, spring-di's `Hello, Spring!` on Preview 1,
the component and `--native`; the other Java examples' and `size-report/`'s wasm not larger
(list the ones that change); the start-up with and without wasmtime's cache recorded.
Record each lever's measured bytes in `.kb` whether made or rejected.
