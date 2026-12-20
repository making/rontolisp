# The Spring Workers' bytes: what a closed program reaches, its image and its data

Difficulty: High

Goal: the three Spring Workers -- `examples/java/hello-mvcfn` (`-Pspring`),
`examples/java/rest-controller`, `examples/java/spring-boot-webmvc`, all `--no-wasi
--optimize=closed` -- with the fewest raw bytes, `gzip -9` recorded beside them. The sources stay
the ones a JDK runs, with no metadata written by hand, and the answers the JDK's (the served
corpus's `closed` leg); a program an assumption does not hold for is refused at compile time or
fails by name at run time, never answers differently. No lever makes the first request slower
(node 24, process CPU). References: `.kb/startup-image.md` (the image, the fold and every
measurement named here), `.kb/optimize-dead-code-elimination.md` ("What a request never calls"),
`.kb/spring-native-lessons.md`. This file holds what the items `o06` (the hello world toward the
lite one's size) and `o62` (what a request never calls) had left, closed 2026-12-20.

Measured 2026-12-20 with what a method is given told by its parameter's type (the CLI's Worker
build, Boot by its pom's `worker` execution, `SOURCE_DATE_EPOCH` set):

| Worker | raw / gzip -9 | the fold's joins | what is known of the floor |
| --- | --- | --- | --- |
| `hello-mvcfn-spring` | 1,766,123 / 879,151 | 60.9 M | 1,243,311 / 656,204 with the five of `five.txt` held and exact uses (2026-12-19, of 1,774,886 / 882,128), `/` and `/nope` answered; the lite one 258,206 / 113,386 |
| `rest-controller` | 2,145,791 / 1,057,159 | 67.9 M | its 15 requests enter 562,977 B of 1,500,023 B of code |
| `spring-boot-webmvc` | 5,040,937 / 2,456,277 | 179.0 M of 200 M | 4,716,154 / 2,324,973 with Jackson's five dispatchers held, their calls dead (2026-12-20, of 5,052,923 / 2,458,689); without Jackson 4,044,936 / 2,004,323; its 12 requests enter 966,645 B of 3,507,850 B of code |

Left, in order; measure first and rewrite this plan where the measurement says otherwise:

1. **The fold's reach.** Decided 2026-12-11: the fold is made more exact; reflection is not
   closed over what the start-up asked, and no contract changes. The floods reach one region, so
   a module moves by much only once all are stopped, and each fact found alone moves it by little.
   - **Protocol.** Make each link exact by a measurement switch first, find the set that stops a
     flood, then build it. The switches are the artefacts' `exp-r15.diff` (the hello world) and
     `exp-r7.diff` (Boot; `README.md` there says how to run many variants of the fold over one
     start-up, and which records show the walks that led to a function). Hold what the step does
     not open by hand (`-Drontolisp.startup-image.fold.held=FILE`): for the hello world
     `five.txt`, the other 24 of `held-29.txt` open, with exact uses (`E6E7E8`); for Boot
     `boot-held-26.txt`. A function is stopped when the count is the one with it held. A held set
     is checked by building it and running the served requests; an unsound switch by the functions
     the requests enter that it leaves unreached (`tools/estimate.py`): such a count is no bound.
   - **A lever is kept** when no module grows (the Workers of `examples/java` and
     `examples/cloudflare-workers`, `mvcfn`, `spring-proxies`, `spring-di`, the Java examples at
     default and size, size-report), the spring profile of `FetchSpecE2eTest#javaHttpServer` and
     the native lane answer as before, and Boot's joins stay under the 200 M budget, which is not
     raised (`.todo/o26-the-spring-workers-closed-compile-in-half-the-served-corpus-limit.md`).
     Boot has 21 M left: a lever that adds joins first needs one that saves them
     (`.fold.stats=true` prints them by function).
   - **What the hello world floods through** (`.kb/startup-image.md`, "What `process` floods
     through, round 15"): opened alone, `MergedAnnotationFinder.process` 12,223 and
     `OrderComparator.compare` with `AttributeMethods.canLoad` 12,196 functions of the 5,038 all
     held. Each link with the ones before it made exact (`X30X14X15`):
     1. The annotation scanner's recursion: `AnnotationsScanner.processClassHierarchy` walked
        once per `context`, so its `source` joins every class scanned: a static method's walks
        keyed by the argument a test of its body decides by.
     2. What a request's exception is: the 55 classes thrown anywhere, kept apart past what a
        value keeps where they meet `getClass()`.
     3. The class of a value (`X14`): `getClass()` of a known instance exact.
     4. What a heap cache answers (`X15`, unsound): a lookup by a known key in a map of the heap
        answers that entry while no reached code writes the map. Boot needs it too.
     5. A JDK class's annotation line, one walk for every line.
     6. `%jdk-methods` of any use number, which hands classes out whole. Exact uses move no module
        alone; they land with the last of these.
   - **What Boot floods through** (`.kb/startup-image.md`, "What holds Boot's reach"): the 26
     start-up functions, then the items of any `ArrayList`. First causes left, in the order the
     walks meet them:
     1. `%hash`, `%equals` and `%string` of data share the walk for what was handed out (`D1`:
        1.3 KB of code and 12 M joins alone).
     2. `%java-line-numbers` of a known line as a list the walk knows, so that
        `Class.getMethods()` and `getMethod(name)` of a known class are its own and its parents'
        (logback's `LoggingEvent` asks `Thread`'s `isVirtual`), and the method of a name the one
        of that name.
     3. Commons Logging's factory with the two application loaders of Boot's heap.
     4. The listener beans' names: `supportsEvent` walks `getType` of any name.
     5. The items of a list known by its class alone: 19 readers of `ArrayList.items`. Groups made
        while the walk runs (`DG`) do not narrow them: most lists there are new or handed out.
   - **Then Jackson** (8,390 of its 10,715 functions reached, 1,398 entered): with the dispatch
     objects no longer handed out, the parameter `HandlerMethodArgumentResolver.resolveArgument
     (..)%v` joins over every caller, walked once per resolver; the class of
     `TypeFactory._fromClass` and the deserializer factories, joined the same way (the error
     page's map writes values of any class); the caches (`_typeCache`, `DeserializerCache`) and
     `SimpleDeserializers._find`'s `ClassKey` as heap maps' lookups; then the factories' tests of
     the raw class and the reflection of the bean introspection (`%class-members`' lines), decided
     over the known type.
   - **What a request never calls** (`rest-controller`: 937,046 B of code; 440,761 behind a branch
     a called function does not take, 229,931 behind the reflection tables, 208,244 behind the
     arms of the `funcall` ladders, 58,110 behind `%string` / `%equals` / `%hash`) is statically
     reachable, the named guards being error and message paths: no lever of the backend's call
     graph is sound (`.kb/optimize-dead-code-elimination.md`, "What the named guards are held
     by"). What drops more of it is an analysis of the values: what this step makes exact, the
     calls through a value a closure gets to (the ladders' arms), the kinds of value made at all
     (no float box).
   - A path a run skips for a reason the walk does not hold (a cache hit, a request attribute set
     earlier in the same request) stays reached; o27's metadata is no step of this item
     (`.kb/java-frontend.md`, "A computed name's classes evaluated where the program is
     compiled").
2. **The image's bytes** (117 KB on the hello world 2026-12-15; of `@EnableWebMvc`'s 345 KB half
   are ones zlib -9 makes, a third of the code they replace): first measure them by kind of object.
   A slot no kept code reads by name needs no value, and what only such slots hold no object --
   sound only by the kept forms' names, as the globals are left out. A joined string is immutable
   on wasm and a copy or a part a character vector: parts as `%substring` would need no copy.
3. **The data**, each a raw lever of 1% or less; a text written shorter that gzip had already
   shortened grows the gzip:
   - The intern rows (`buildInternBlob`): the framed ones look droppable where the module interns
     and computes no `symbol-name` -- unless a symbol's name begins with a double quote. Read
     `_intern`'s callers first (`%java-structure-name` reads `symbol-name` of a tag).
   - What stays whatever is reached: the texts of the tables over the class objects and the layout
     records (`.kb/startup-image.md`, "The data does not follow the reach").
     A row or a record goes only where the walk says which class objects reach a table and which
     classes are made after the start-up: with 1, not after it. So with the zones
     (`ZoneNames`, `ZoneChanges`), `%unorm-mappings` and `mime.types`: a zone, a form or a type
     asked by a constant name.
   - The literals (`WasmLiteralTable`): `.kb/wasm-gc-strings.md`, "Where the bytes are, and why
     one array does not pay".
4. **Start-ups left to the module that need not be** (`.kb/startup-image.md`, "Measured"): one
   reading a WIT config import (`hello-config`), a `defvar` after the entry (`async-handlers`),
   an unseeded `Random` nothing draws from before the first request (`files`). The allowlist of
   built-ins grows by review, one at a time.
5. **`closed` where the threads keep their scheduler**: `--host-timer`, `--host-sockets`,
   `--component`, `--native` take `closed` as `size`.
6. **The library's classes as lines** (`.kb/java-frontend.md`, "A library's class none of whose
   members runs is a line too"): `%class-components` (8 arms of Boot's) as a field of the line
   saved 947 B on a 64-record program and grew Boot's Worker 4,447 B, cause not found; measure why
   before trying it again.

Constraints: the provenance rules of `.kb/java-frontend-provenance.md`. Outputs without the level
change only where a lever is a pure size win. Record each lever's raw and `gzip -9` bytes, its
joins and the first request's CPU in `.kb/startup-image.md`. Redeploy a Worker
(`rontolisp-hello-mvcfn-spring`, `rontolisp-rest-controller`, `rontolisp-spring-boot`) only when its
raw bytes are below the deployed ones, after the served corpus's closed leg passes; then `/` 200 and
`/nope` 404.

The tools and the held sets are in
`.todo/artefacts/o40-jackson-s-bytes-in-the-spring-boot-worker/` (`README.md`).
