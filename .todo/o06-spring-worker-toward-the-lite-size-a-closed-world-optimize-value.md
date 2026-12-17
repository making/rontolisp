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

**Measured again 2026-12-15** (raw / gzip -9, the Workers' CLI build): `hello-mvcfn-spring`
2,671,438 / 972,128, 8.6x the lite one's (310,699 / 119,597); `rest-controller` 3,192,717 /
1,149,237; `mvcfn` 2,745,743 / 999,477; `spring-di` at `size` 1,829,846 / 849,576. The deployed
Workers (`mvn package`, o30): 2,671,625 and 3,192,852.

**Measured 2026-12-17** (`mvn package` on integration 8c05e5e98, deployed so): `hello-mvcfn-spring`
2,419,231 / 876,838, `rest-controller` 2,930,516 / 1,055,543, `spring-boot-webmvc` 7,095,424 /
2,443,099.

Left, in order; measure first and rewrite this plan if the measurement says otherwise:

1. **The fold's reach** (re-measured 2026-12-15, `.kb/startup-image.md`, "The fold": the
   table per entry, the bound, why `supportsEvent` flooded): 13,671 of 16,071 functions
   reached; the 31 held leave 5,637. Six entries flood, each to `main` or `createBean`; on
   2026-12-17 12,890 of 16,012, the 31 held leave 5,398, and four flood (`supportsEvent`
   stopped, `%class-constructor%placed%make` 5,453 opened alone); with classes kept apart
   (step 3) 12,883, the 31 held 5,345, one floods (`process` 11,051), `%jdk-methods` opened
   alone 6,810 (its tables, step 2) and `%class-constructor%placed%make` 5,400; on 2026-12-18,
   with the containers past a function's walks walked apart (step 3, not kept), none of step
   3 floods and the two of step 2 flood together (12,529), full reach 12,883. The bound (-41%
   raw, -40% gzip) needs all of them stopped and then the rule that keeps an unreached
   function kept code names whole changed (step 4). **Decided
   2026-12-11: the fold is made more exact; reflection is not closed over what the start-up
   asked, and no contract changes** (Spring reflects on new classes in a request).
   - **Protocol.** One entry opened, the other 30 held: `-Drontolisp.startup-image=true`,
     `-Drontolisp.startup-image.fold.held=FILE` (the names, a line each), `.fold.reached=FILE`
     and `.fold.edges=FILE`; `.fold.why=NAME;NAME` with `.fold.stats=true` prints a
     function's walks, `.fold.why-handed=NAME;NAME` where a structure is handed out whole,
     and the debug summary the joins. An entry is stopped when its count is the one with all
     held. A lever
     is kept when no module grows (the three Spring Workers, `mvcfn` -- the canary of a fold
     past its budget --, the eight Java Workers, `spring-di`), the served corpus's closed leg
     answers as before (`-Drontolisp.fetch-spec.profiles=spring`, the native binary too), and
     the first request is no slower.
   - **What each half is worth** (measured 2026-12-17, raw / gzip -9 and functions reached,
     the entries held by hand at full reach): the two of step 2 against the four of steps 1
     and 3.

     | Worker | none held | the four held | the two held | the six held |
     | --- | --- | --- | --- | --- |
     | `hello-mvcfn-spring` | 2,458,121 / 887,253 (12,890) | 2,431,620 / 878,836 (12,676) | 2,374,341 / 857,941 (11,290) | 1,979,902 / 723,503 (6,253) |
     | `rest-controller` | 2,952,894 / 1,054,760 (17,404) | 2,949,487 / 1,053,857 (17,362) | 2,874,481 / 1,029,574 (15,861) | 2,870,193 / 1,027,148 (15,784) |
     | `spring-boot-webmvc` | 7,178,073 / 2,444,251 (46,434) | 7,158,559 / 2,436,587 (46,246) | 6,662,785 / 2,271,998 (39,861) | 6,642,801 / 2,263,407 (39,643) |

     Step 2 alone is most of `rest-controller`'s and the Boot Worker's; the hello world needs
     both halves (-478 KB together, -84 and -27 KB apart).
   - **Left, in the order to take them** (reached with the entry opened alone):
     1. `supportsEvent`: stopped 2026-12-17 (`.kb/startup-image.md`, "Why every iteration of
        a `LinkedHashMap` answered handed out"): the hello world, the 31 held, 10,904 ->
        5,398 = all held.
     2. `%class-constructor%placed%make` and `%jdk-methods`: re-measured 2026-12-17, 5,453
        and 6,772 opened alone (`.kb/startup-image.md`, "What the constructor tables are
        reached through"). The LogFactory chain floods no more: `Class.forName` of any name
        answers the 7 classes the metadata makes findable. Left of each: the
        `commons-logging.properties` lookup (`ResourceTable.search` answers a number the walk
        does not hold, so `newFactory` is walked with any name: those 7 constructors, +55),
        and the use numbers `Constructor.linedAll` parses out of `%class-members%placed`'s
        text for them (+1,374). At full reach both are walked for `any java.lang.Class`
        from step 3's floods: **this step moves no module before step 3**. Re-measured
        2026-12-18 with step 3's floods stopped (the overflow walk of step 3, the other 29
        held): the two opened together 12,529 -- the one flood left --, alone 6,810 and 5,400
        as before; together they reach `HelloMvcfn.main()` through `LogFactoryImpl.newInstance`
        -> `Method.invoked` (`LogFactory.newStandardFactory` -> `Constructor.made`), and
        `%jdk-methods`' own tables 2,205 (through `Constructor.jdkAll`'s closures). Take it
        with step 3's lever: a module moves only when both are in. The evaluation the plan
        named was built and measured
        (`.kb/startup-image.md`, "Measured, not kept: a call of constants evaluated where
        the program is compiled"; `.todo/artefacts/o06-spring-worker-toward-the-lite-size-a-closed-world-optimize-value/evaluated-calls.diff`):
        it decides the member lines, their fields and `owned(module)`, not
        `%java-split-text` (the program's `search`: `funcall` of `:key` / `:test`, `do`,
        `eql` of two elements), and `mvcfn` grew (+601 / +578 B: more `WeekFields$Computed`
        instances kept apart than a value keeps; the hello world -771 / -392,
        `rest-controller` -442 / -77). To take it up again: an `eql` of two values allowed
        where neither may be a string an evaluation was handed (its identity is the run's,
        not the interpreter's), the constructors of exceptions evaluable (a `<init>` writing
        the fresh `this` its maker made) so that `use(String)`'s `parseInt` is, then
        `ResourceTable`'s search split so that the part answering where a name is writes no
        array (the `props` half, unmeasured), each lever measured against `mvcfn`'s limit.
     3. `AttributeMethods.canLoad`, `AggregatesCollector.doWithAnnotations` and
        `MergedAnnotationFinder.process`: **`canLoad` and `doWithAnnotations` stopped
        2026-12-17** (5,449 and 5,352, all held 5,345) by classes kept apart, the place summary
        and `ARRAY-ELEMENT-TYPE` a reader, kept together (`.kb/startup-image.md`, "What is kept
        apart beside what was handed out": the two growths of a lever alone explained, one of
        them the shaker's -- `.kb/optimize-dead-code-elimination.md`, "A constant `ref.i31`
        boxes at once is no citation"). **`process` (11,051) stops with the containers past a
        function's walks walked apart from its wild walk** (measured 2026-12-18,
        `.kb/startup-image.md`, "What floods is the walk past a function's walks": 5,687, the
        four of steps 1 and 3 opened together 5,699; the hub `%java-arraycopy`), not kept:
        `mvcfn` +40 B raw (-174 gzip), four arms the base traps kept; the hello world and
        `rest-controller` the same bytes. The plan's premise was wrong twice: `Class` whole is
        not what floods `process` (never whole, a measurement build: 11,105), and the frozen
        containers of one slot as one container stop nothing (5,256 all held, `Class` whole by
        another path, `vectors-as-one.diff`); no join kept apart moves it either (instances,
        places, functions, parameters, callers: the same section). Next, in order:
        1. Land the overflow walk (`.todo/artefacts/o06-spring-worker-toward-the-lite-size-a-closed-world-optimize-value/overflow-walk.diff`,
           its `StartupImageTest` case failing without it): find why `mvcfn` keeps the four
           arms (diff the two `--dump-ir`: two `%java-null-unbox` of `DefaultLifecycleProcessor`'s
           `LifecycleGroup.new` phase, a `%java-npe` of a `BeanExpressionContext`, a
           `%java-no-receiver` of `HandedAttributesServerRequestWrapper.attribute(String)`) --
           the base's trap unsound there (then it lands as a fix) or a limit moving (then
           make it not); then measure the eight Java Workers, `spring-di`, Boot's joins and the
           served corpus's closed legs (the spring profile, the native binary too).
        2. Then step 2, together with it.
        3. The fold's cost (2026-12-17, the three kept): joins at full reach the hello world
           65.8 M -> 111.2 M, `rest-controller` 53.0 M -> 133.0 M, `mvcfn` 60.3 M -> 75.1 M,
           Boot 163.3 M -> 169.7 M of 200 M; with the overflow walk 112.0 M, 132.7 M, 77.5 M,
           Boot unmeasured.
     4. `StartupImage.Image.fold` keeps an unreached function kept code names whole: a trap
        for its body where the program builds no symbol from a text; measure where it does
        (the Spring Workers call `intern`). Alone today: -1,284 B.
   - **A path a run skips for a reason the walk does not hold**: a cache hit
     (`AnnotationsScanner.declaredAnnotationCache`), a request attribute set earlier in the
     same request (`ServletRequestPathUtils.hasCachedPath` before `initLookupPath`). These
     stay reached; what is behind them is bounded by the steps above.
   - The o27 goal (no hand-written metadata,
     `.todo/o27-spring-aot-output-compiled-to-wasm-no-hand-written-metadata.md`, Left 2)
     wants step 2's evaluation in the lowering, not in the fold: the metadata is read where
     the program is lowered and its classes are found by the start-up's own run
     (`Jdk14Logger` among them), so no fold step removes an entry. Seen 2026-12-17 with the
     fold's evaluation built: it runs on the lowered program, whose `%class-named` the
     metadata already decided.
2. **The image's bytes** (117 KB on hello 2026-12-15; 164,487 for 17,341 objects on hello,
   199,486 on `rest-controller` on 2026-12-11, whose gzip is only -0.6%, 345,280 on
   `@EnableWebMvc`'s, whose gzip grows: zlib -9 makes half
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
   - The literals (`WasmLiteralTable`): measured 2026-12-17 in `.kb/wasm-gc-strings.md`
     ("Where the bytes are, and why one array does not pay": this Worker 6,001 `eqref`
     globals, 3,481 read once); one `$buckets` array was counted +14,878 B and rejected.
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
     follow 1 too: a zone or a form asked by a constant name. Seen 2026-12-15:
     `MediaTypeFactory.parseMimeTypes` holds `mime.types` (27 KB) as one literal; the zones
     some 128 KB; `%class-members%placed` 150 KB.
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
