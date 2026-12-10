# The Spring Worker toward the lite one's size: what a closed program reaches

Difficulty: High

Goal: `examples/cloudflare-workers/hello-mvcfn-spring` (Spring Framework's own spring-webmvc
7.1.0) close to the lite hello world's Worker module (`hello-mvcfn-one-source`, 461,400 B).
The answers stay those of a JDK (the served corpus's requests); a program an assumption does
not hold for is refused at compile time or fails by name at run time, never answers
differently.

Measured 2026-12-09: the Worker module (`--optimize=closed`) 5,578,466 B / gzip -9 1,580,460
(code 3,440,499 in 21,656 functions, data 2,044,384 in 1,995 segments), 10.2x the lite one's
(548,985 / 177,806); 5,414,547 / 1,556,128 with the class objects' tests read off the table
(3 below, done), 5,319,809 / 1,534,754 with their names one text and 5,281,561 / 1,532,801
with the constructor lines short and 5,143,782 / 1,512,477 with the layout records and the
intern rows packed (4 below), 9.7x the lite one's (531,980 / 175,318; it shrank too). Done:
one thread, the envelope's head, the ladders' ids and the spread dispatcher
(`.kb/webmvc-fn-lite.md`, `.kb/optimize-dead-code-elimination.md`); no pre-grown heap on a
closed `--no-wasi` module (`.kb/wasm-gc-heap-pregrow.md`). Deployed 2026-12-09: a request that
makes the instance 118-247 ms CPU (eleven), a later one 1-10 ms.

**The start-up image and its fold are on at `closed` since 2026-12-10** (`.kb/startup-image.md`):
the Worker module 5,201,139 B / gzip -9 1,538,599 -> 4,646,706 / 1,416,445 (-10.7% / -7.9%), 10.1x
the lite one's (461,400 / 155,353, down from 531,955 / 175,271); the first request under node
256-293 -> 194-220 ms wall, process CPU 513-555 -> 391-445 ms; deployed (`wrangler deploy` gzip
1,398.31 KiB), a request that makes the instance 100-188 ms CPU (twelve), a later one 1-17 ms.
`rest-controller`'s 5,384,186 / 1,580,908 -> 5,119,668 / 1,562,929. What it took beyond the image of 2026-12-08: the fold walked
per receiver (a method once for each object it is called on, an instance made after the start-up
named by its place and the receivers behind it), the run's built-ins an allowlist, the decoder
shaped for V8's tier-up, and the strings a start-up computes made of one text of the image's own
(they had put 287 KB of class names in the module twice). Beside it, at every level: the class
name `Object.toString()` prints is read off the instance's tag and no longer through `type-of`
(10-47 KB of wasm a Java program; 23 KB / 6 KB gzip of this Worker).

**Since the `rest-controller` size work's five levers** (2026-12-10, `.kb/defstruct.md`): the
Worker module 3,874,106 / 1,272,388, 9.2x the lite one's (419,178 / 145,911).

**`@EnableWebMvc`'s Worker is where the image stops paying** (`rest-controller`'s
`WebMvcApplication`, 2026-12-10): 6,349,122 / 1,829,037 with its start-up in the module, 6,171,423
/ 1,873,042 run where compiled (-2.8% raw, +2.4% gzip: 345,280 bytes of image for 34,534 objects,
22,595 of 25,002 functions still reached) -- and its first request 319-350 ms for 633-686; with
the code smaller since, 5,092,059 against 5,110,988 run where compiled, larger raw too. The
compiler compiles such a program both ways and keeps the smaller module as it is stored
(2026-12-11, `.kb/startup-image.md`, "The image": why stored and not compressed), here the one
with its start-up; `-Drontolisp.startup-image=true` takes the other. A program of more beans is
this one, not the hello world: 1 and 2 below are what the goal needs.

Left, in order; measure first and rewrite this plan if the measurement says otherwise:

1. **The fold's reach**: 15,764 of 19,510 functions (hello), 18,390 of 20,486
   (`rest-controller`). **Not a matter of its limits** (measured 2026-12-10, `.kb/startup-image.md`,
   "The fold": every bound raised, up to 10x the time, 15,762-15,764), and not of one chain
   (`main` held unreached by hand 15,317, `createBean` too 14,753). The walk loses what a run
   keeps apart: a write through a receiver known only by its class is a write to every instance
   of the class, so `HashMap.count` of every map is a number and `isEmpty()` of a heap set no
   code adds to answers both (`applicationListenerBeans`, the test before `getBean` on the
   request path: `publishRequestHandledEvent` -> ... -> `createBean`); with every bound raised
   the walk still notes 766 thousand walks past what is kept apart. Next, each measured before
   it is kept:
   - Find which rule still joins with the bounds raised (`.fold.why` on `HashSet.isEmpty()` and
     `HashMap.put(Object,Object)`: which walk writes `count` by class), and whether heap
     receivers can be kept as sets of the heap's own objects, never a class.
   - A heap container no reached code writes holds exactly what the start-up left: its count, a
     lookup by a known key, its elements in order. `Method.invoke` and `Constructor.newInstance`
     of a member found by a known name are that lookup (they reach `main` and every placed
     constructor today).
   - Bound, from 2026-12-08: a perfect flow over the heap left 1.94 MB of code of 3.37 MB.
   - Reported by the `rest-controller` size work (2026-12-10, not measured here): Spring's asm
     140 KB, expression 122 KB and cglib 49 KB are still reached.
2. **The image's bytes** (164,487 for 17,341 objects on hello, 199,486 on `rest-controller`,
   whose gzip is only -0.6%, 345,280 on `@EnableWebMvc`'s, whose gzip grows: zlib -9 makes half
   of them, a third of the code they replace): first measure the bytes by kind of object. A
   slot no kept code reads by name needs no value, and what only such slots hold no object --
   sound only by the kept forms' names, as the globals are left out. A joined string is
   immutable on wasm and a copy or a part a character vector: parts as `%substring` would need
   no copy.
3. **The data** (measured 2026-12-09, each a raw lever of 1% or less; a text written shorter that
   gzip had already shortened grows the gzip):
   - The intern rows (`buildInternBlob`): 18,425 rows (74 KB packed); the 11,418 framed ones
     (45.7 KB) look droppable where the module interns and computes no `symbol-name` -- unless
     a symbol's name begins with a double quote. Unverified: read `_intern`'s callers first
     (`type-of`'s `intern` is gone from a Java module since 2026-12-10; `%java-structure-name`
     reads `symbol-name` of a tag).
   - The literals (`WasmLiteralTable`): 10,869 `(mut eqref)` globals, 7,450 read once; those as
     elements of one `$buckets` array, some -22 KB.
   - The reflection tables' texts (~600 KB, reached as `getDeclaredMethods` is):
     `%declared-methods%placed` 246 KB, `%class-members%placed` 153 KB, `%array-of%placed`
     40 KB; the zones (~127 KB), MIME types (27 KB) and Unicode tables (~50 KB) follow 1.
   - The class objects' tables, reported by the `rest-controller` size work (2026-12-10, not
     measured here): `%class-members%placed%rest` 42 KB, `%jdk-methods` 65 KB, `%equals` and
     `%hash` 21 KB each; the data is 36% of the Worker.
4. **Start-ups left to the module that need not be** (`.kb/startup-image.md`, "Measured"): one
   reading a WIT config import (`hello-config`), a `defvar` after the entry (`async-handlers`),
   an unseeded `Random` nothing draws from before the first request (`files`). The allowlist
   (320 of 718 built-ins) grows by review, one built-in at a time.
5. **`closed` where the threads keep their scheduler**: `--host-timer`, `--host-sockets`,
   `--component`, `--native` take `closed` as `size`.
6. **The compile's time since the size rule compiles both modules** (2026-12-11,
   `.kb/startup-image.md`, "The image": the size rule): one more backend run, after the other
   -- `rest-controller` 118 -> 156 s on a JVM and 175 s by the native binary;
   `@EnableWebMvc`'s 189 s and 236 s, against the served corpus's 300 s a compile.
   Unmeasured: whether two backend runs can share a process at once (what of
   `WasmLispCompiler` is per thread or per process), and what of a run both programs share (the
   definitions the fold left alone).

Constraints: provenance rules of `.kb/java-frontend-provenance.md`. Outputs without the level
change only where a lever is a pure size win; record each lever's bytes (raw and gzip -9, the
Worker module) and the first-request CPU in `.kb/webmvc-fn-lite.md`; redeploy only the Worker
`rontolisp-hello-mvcfn-spring` when it is smaller.
