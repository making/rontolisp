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

**Measured again 2026-12-11** (raw / gzip -9): `hello-mvcfn-spring` 3,267,789 / 1,185,459, 9.9x
the lite one's (328,751 / 132,240); `rest-controller` 3,563,902 / 1,299,411, under
`@EnableWebMvc` 4,313,863 / 1,512,288 (its start-up left to the module); `mvcfn` 3,313,693 /
1,200,773; `spring-di` at `size` 1,921,658 / 956,231. The last lever: a value handed out is one
of the instances handed out (`.kb/startup-image.md`, "The fold": -26 KB, -19 KB, -7 KB).

Left, in order; measure first and rewrite this plan if the measurement says otherwise:

1. **The fold's reach**: 15,535 of 19,694 functions (hello), 18,317 of 20,683
   (`rest-controller`), 22,496 of 25,248 (`@EnableWebMvc`). **The bound is known** (2026-12-11,
   `.kb/startup-image.md`, "The fold"): 31 functions no run of the served requests enters, held
   unreached by hand, leave 7,003 reached and a module of 2,241,856 / 800,361 (-32%) once the
   767 functions between are traps; what ten requests enter is 1,563,134 / 553,512. It is all
   or nothing: six of the 31 reach 13,400-13,600 functions each alone. Not a matter of the
   limits (2026-12-10), of instances obtained, of per-object slots, of `array-element-type`
   (2026-12-11, each measured: no gain). What is left is of three kinds, to take together and
   measure with the 31 held but one:
   - **Reflection on a class the walk cannot name.** Behind `AttributeMethods.canLoad`,
     `MergedAnnotationFinder.process` and `initLookupPath` is `getDeclaredMethods()` or
     `getMethod(..)` of any class, then `Method.invoke` of any method -- `main`'s among them --
     and behind `Constructor.newInstance` the two tables (`%class-constructor%placed%make`,
     `%jdk-methods`). First: text constants in the walk (a literal, a heap string no code
     writes), so `loadClass("com.ibm.ws.webcontainer.WebContainer")` -- a name no class of the
     program has -- throws and `%class-named`, `%class-members%placed` and the constructor
     tables are walked for the classes named. Read off the kept forms (2026-12-11):
     `%class-named` has 16 arms in the hello world, each `equal` of the name and a literal,
     and a caller's literal reaches it through `ClassLoader.loadClass(String)` and
     `Class.forName(String,boolean,ClassLoader)`, where the walk joins every caller's name --
     such callees are to be walked apart for a constant text. A class object the start-up
     did not make is made by one site for every place (`%class-object`: `Class.made` of the
     place's line), its `kind` a number the walk does not hold, so each table is walked for
     any place; 460 places of the 2,817 are literals in the kept forms. With the
     constructor table alone opened it is walked for 30 class objects, 27 the heap's with
     their `kind`; the three others -- any `Class`, two made after the start-up -- walk
     every constructor (`.kb/startup-image.md`, "The fold"). So, to measure first: every
     class object made where the start-up ends (the heap holds all 2,817, `Class.made` is
     unreached; its cost is the image's bytes), and a value of class objects never widened
     to the class. Then `Method` and `Constructor` values kept apart past 24 of a class (a
     set of the heap's own objects, never the class). With the 31 held 2,624 instances are
     still handed out, 492 of them `Class` objects (`.kb/startup-image.md`, "What is handed
     out"): 2,097 as a known value joined into a place already handed out -- a parameter, a
     cell --, which a value that is "handed out, or one of these" would keep the walk's (the
     walk tests a top value some 80 times). `BeanUtils.instantiateClass(Class)` is walked
     for a class handed out: without that value the class objects handed out are every
     constructor again.
   - **A path a run skips for a reason the walk does not hold**: a cache hit
     (`AnnotationsScanner.declaredAnnotationCache`), a request attribute set earlier in the same
     request (`ServletRequestPathUtils.hasCachedPath` before `initLookupPath`),
     `supportsEvent(ConfigurableBeanFactory,String,ResolvableType)`. These stay reached; what
     is behind them must be bounded by the first kind (`usesPathPatterns()` decided from the
     mappings' `patternParser`, the attribute methods of the annotation types the heap holds).
   - **The body of an unreached function kept code still names** is kept whole with all it
     names (`StartupImage.Image.fold`): 97 functions, 16 KB today, but with the 31 held 4,629
     functions dropped against 10,984. A trap for the body where the program builds no symbol
     from a text; measure where it does (the Spring Workers call `intern`).
   - The alternative, a decision for the user and not a measurement: reflection after the
     start-up closed over what the start-up asked (a member no start-up looked up fails by
     name, as a native image's unregistered one). It breaks a program that reflects on a new
     class in a request; Spring does (`@ExceptionHandler` and `@ResponseStatus` lookups, a
     handler method's parameter annotations on its first call).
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
   - **The data does not follow the reach** (2026-12-11, `.kb/startup-image.md`, "The fold"):
     1,545,762 B of the hello world's 3,267,789 today, 1,339,480 of the bound's 2,241,856
     (60%), 1,120,564 of the 1,563,134 ten requests enter (72%). What stays whatever is
     reached: the texts of the tables over the class objects (`%declared-methods%placed`
     242,868 B, zlib 58,928; `%class-members%placed` 157,251, zlib 44,318; `%array-of%placed`
     38,807; `%class-object` 29,169; `%class-constructor%placed` 15,503) and all 2,154 layout
     records with their texts, 220,925 B (records 59,448, tags 132,917, slot names 28,560).
     A row or a record goes only where the walk says which class objects reach a table and
     which classes are made after the start-up: with 1, not after it (today the kept forms
     make 1,681 of the 2,103 Java structures; the other 422 records are some 37 KB). A
     shorter spelling was rejected for its gzip (`.kb/java-frontend.md`). The zones
     (`ZoneNames`, `ZoneChanges`: 127 KB), `%unorm-mappings` (21 KB) and the MIME types
     follow 1 too: a zone or a form asked by a constant name.
   - The class objects' tables, reported by the `rest-controller` size work (2026-12-10, not
     measured here): `%class-members%placed%rest` 42 KB, `%jdk-methods` 65 KB, `%equals` and
     `%hash` 21 KB each; the data is 36% of the Worker.
4. **Start-ups left to the module that need not be** (`.kb/startup-image.md`, "Measured"): one
   reading a WIT config import (`hello-config`), a `defvar` after the entry (`async-handlers`),
   an unseeded `Random` nothing draws from before the first request (`files`). The allowlist
   (320 of 718 built-ins) grows by review, one built-in at a time.
5. **`closed` where the threads keep their scheduler**: `--host-timer`, `--host-sockets`,
   `--component`, `--native` take `closed` as `size`.
6. **The Spring Workers' closed compile in half the served corpus's limit**:
   `.todo/o26-the-spring-workers-closed-compile-in-half-the-served-corpus-limit.md`.

Constraints: provenance rules of `.kb/java-frontend-provenance.md`. Outputs without the level
change only where a lever is a pure size win; record each lever's bytes (raw and gzip -9, the
Worker module) and the first-request CPU in `.kb/webmvc-fn-lite.md`; redeploy only the Worker
`rontolisp-hello-mvcfn-spring` when it is smaller.
