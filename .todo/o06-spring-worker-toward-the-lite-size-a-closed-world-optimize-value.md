# The Spring Worker toward the lite one's size: what a closed program reaches

Difficulty: High

Spring's native-image route is the reference for this item: `.kb/spring-native-lessons.md`.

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

**Measured again 2026-12-12** (raw / gzip -9): `hello-mvcfn-spring` 3,253,519 / 1,179,887,
10.3x the lite one's (314,600 / 126,982); `rest-controller` 3,552,623 / 1,293,376, under
`@EnableWebMvc` 4,313,863 / 1,512,288 (its start-up left to the module); `mvcfn` 3,301,629 /
1,198,707; `spring-di` at `size` 1,921,658 / 956,231. The last levers
(`.kb/startup-image.md`, "The fold"): a text is an element, a function is walked for each
text it compares, an element read is its container's (-13 KB, -10 KB, and -14 KB of the lite
one's); the class objects a run makes later are known before (-1.7 KB, -1.3 KB; the bound
6,747 -> 6,583 functions).

Left, in order; measure first and rewrite this plan if the measurement says otherwise:

1. **The fold's reach**: 15,476 of 19,694 functions (hello), 18,236 of 20,683
   (`rest-controller`), 22,422 of 25,248 (`@EnableWebMvc`). The bound (`.kb/startup-image.md`,
   "The fold", the table per entry): 31 functions no run of the served requests enters, held
   unreached by hand, leave 6,583 reached -- a module of some 2.2 MB / 0.8 MB once the
   functions between are traps too; what ten requests enter is 1.6 MB / 0.55 MB. **Decided
   2026-12-11: the fold is made more exact; reflection is not closed over what the start-up
   asked, and no contract changes** (that would break a program reflecting on a new class in
   a request, which Spring does: `@ExceptionHandler` and `@ResponseStatus` lookups, a handler
   method's parameter annotations on its first call). It is all or nothing: each entry left
   reaches `main` or `createBean`, so the module moves only when the last is stopped; until
   then an entry stopped shows in the table, not in the bytes.
   - **Protocol.** One entry opened, the other 30 held: `-Drontolisp.startup-image=true`,
     `-Drontolisp.startup-image.fold.held=FILE` (the names, a line each), `.fold.reached=FILE`
     and `.fold.edges=FILE`. An entry is stopped when its count is the one with all held;
     what reaches the rest is a shortest path among the calls the open fold found and the
     held one did not. A lever is kept when no module grows (the three Spring Workers,
     `mvcfn` -- the canary of a fold past its budget --, the eight Java Workers,
     `spring-di`), the served corpus's closed leg answers as before
     (`-Drontolisp.fetch-spec.profiles=spring`, the native binary too), and the first
     request is no slower. An entry opened floods, so its count moves by tens with which
     values pass a limit: compare the count with none opened.
   - **Stopped (2026-12-12)**: `initLookupPath` (6,653; `loadClass` of WebSphere's class, a
     name no class has, throws) and `supportsEvent` (6,583; an element read is its
     container's).
   - **Done (2026-12-12): the class objects a run makes later are known before**
     (`StartupImage.Image.classObjects`, `StartupFold.filledAsAsked`): `%class-object`
     answers the heap's object alone at each literal place, `%class-constructor` is walked
     for 15 class objects and any `Class`. It stops no entry alone (the constructor table
     opened 14,117 -> 14,101, `%jdk-methods` 8,653 -> 8,645); the steps below build on it.
   - **Left, in the order to take them** (reached with the entry opened alone):
     1. `%class-constructor%placed%make` (14,101): what still asks the constructor table
        of any class, all 31 held, is `LogFactory.getFactory()` -> `newFactory(name, ..)`
        -> `createFactory` -> `Class.forName(name)` -> `getConstructor()` -> `newInstance`,
        the name any string. It is
        `props.getProperty("org.apache.commons.logging.LogFactory")` of
        `commons-logging.properties`, a resource no place holds (the system property of
        that name is decided: `Support.property` is a chain of `equals`).
        `getConfigurationFile` answers a `Properties` because
        `ResourceTable.findAll(reach, name)` walks one text for the name, and `search`
        answers a number the walk does not hold. To decide it: a function that writes
        nothing but its own variables, called with constants, run where the program is
        compiled (the interpreter is at hand) -- its answer an immediate, its walk kept
        for what it reaches, the fold redone without it where a global it reads is
        written --, and `ResourceTable`'s search split so that the part answering where a
        name is writes no array. The same decides `key.isEmpty()` of a text (the walk
        has `Support.property` throw today).
     2. A name the walk does not hold elsewhere: `%class-named` is walked for "handed
        out" too and answers every class's object. Trace who asks
        (`.fold.why=Class.forName(String,boolean,ClassLoader)`; its callers are
        `ClassUtils.forName`, `LogFactory.createFactory` and `getFactory`, cglib's
        `ReflectUtils`, asm's `ClassWriter.getCommonSuperClass`). Then the members' tables
        for each class (`%jdk-methods`, 8,645; `%class-members%placed`,
        `%declared-methods%placed`: a line of a constant text), which need the class
        objects exact.
     3. `AttributeMethods.canLoad` (13,375): `AnnotationUtils.invokeAnnotationMethod` ->
        `Method.invoked` calls a closure of `%class-members%placed%rest`, any member of any
        class, `main` among them; the `Method` asked is an attribute method of an
        annotation type. `Method` and `Constructor` values kept apart past 24 of a class
        (a set of the heap's own objects, never the class), and the member's closure read
        off the `Method`.
     4. `MergedAnnotationFinder.process` (13,526): `AnnotationTypeMappings.getCache` ->
        `ConcurrentHashMap.computeIfAbsent` -> `Function.apply(Object)%v` of every function
        handed out: a method walked for a receiver known by its class joins every
        caller's function. To measure: `computeIfAbsent` walked for its function too.
   - **Measured beside them (2026-12-12, `.kb/startup-image.md`, "The fold")**, to take
     where a step above needs it:
     - More than 24 instances of ONE place in a value are widened to their class, and
       joined into a place handed out the class is handed out whole (`mvcfn`: 25 consumers
       of `AnnotationTypeMappings.<init>`, so 32 functions more reached; 678 classes
       widened somewhere, 828 handed out whole). The instances of one place as one, before
       their class, as the containers of one place are.
     - `(%class-is x place)` of the place's own object answers `{nil, t}`: `t` is sound.
     - Rejected: the vectors a slot of many instances holds as one container (6,583 ->
       6,560).
     - Fixed beside it (2026-12-12): a write through the container standing for a whole
       place reached that one alone (a wrong trap; `StartupFold.stored`). Read and found
       covered: a structure's instances, the closures of one form. Not probed: `NCONC`,
       `NREVERSE` and `DELETE` called for their effect alone leave the tails of the list
       given as the walk had them (the Java Workers' programs call no `NCONC`, and take
       what `NREVERSE` answers).
   - With the 31 held 2,624 instances were handed out (2026-12-11), 492 of them `Class`
     objects (`.kb/startup-image.md`, "What is handed out"): 2,097 as a known value joined
     into a place already handed out -- a parameter, a cell --, which a value that is
     "handed out, or one of these" would keep the walk's. `BeanUtils.instantiateClass(Class)`
     is walked for a class handed out: without that value the class objects handed out are
     every constructor again.
   - **A path a run skips for a reason the walk does not hold**: a cache hit
     (`AnnotationsScanner.declaredAnnotationCache`), a request attribute set earlier in the same
     request (`ServletRequestPathUtils.hasCachedPath` before `initLookupPath`). These stay
     reached; what is behind them is bounded by the steps above.
   - **The body of an unreached function kept code still names** is kept whole with all it
     names (`StartupImage.Image.fold`): 97 functions, 16 KB today, but with the 31 held 4,629
     functions dropped against 10,984. A trap for the body where the program builds no symbol
     from a text; measure where it does (the Spring Workers call `intern`).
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
