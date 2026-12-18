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

**Measured 2026-12-18** (the CLI's Worker build, Boot by its pom; with the objects of lambdas
of one place as one and the overflow walk, `.kb/startup-image.md`): `hello-mvcfn-spring`
2,414,250 / 875,351 (12,849 of 16,012 reached), `rest-controller` 2,926,424 / 1,053,277,
`mvcfn` 2,517,536 / 911,566, `spring-boot-webmvc` 7,083,950 / 2,442,871; deployed by `mvn
package` on integration a055ae150 (with o40's own-lined declared classes): the hello world and
`rest-controller` those bytes, `spring-boot-webmvc` 7,080,330 / 2,442,346.

**The fold's cost, 2026-12-18** (`.kb/startup-image.md`, "The fold": the fold's cost, and the
two bullets after it): half of the joins were walks made again that changed nothing. Two
wakes no longer made (a caller throwing anything already where only what a callee throws
changed; a caller dropping an answer one walk alone gives, as that answer grows) and a new
instance known by its class no longer written into every instance's slots: Boot's fold 192.3
M -> 139.0 M joins of its 200 M budget (61.0 M left), the hello world 111.7 -> 88.2 M,
`rest-controller` 132.7 -> 110.2 M, `mvcfn` 78.1 -> 70.4 M; every module the same bytes but
Boot's (-3 B). The budget is not raised
(`.todo/o26-the-spring-workers-closed-compile-in-half-the-served-corpus-limit.md`): a lever
that adds joins records them; `.fold.stats=true` prints the joins by function.

**Measured 2026-12-18 on 93298a9d0** (the CLI's Worker build, Boot by its pom; raw / gzip
-9): with a built-in's call no run makes naming nothing and the entry form out of the fold's
names (`.kb/startup-image.md`), `hello-mvcfn-spring` 2,346,618 / 886,648 -> 2,330,853 /
880,849, `rest-controller` 2,852,545 / 1,059,920 -> 2,839,743 / 1,052,647, `mvcfn` 2,449,614 /
923,323 -> 2,436,442 / 915,645, `spring-boot-webmvc` 7,048,481 / 2,457,756 -> 7,039,072 /
2,452,283; the fold's joins the same (88.2, 109.8, 70.4 and 146.8 M). The two on a86bc258c (the
Worker's data packed, which makes gzip grow): 1,842,514 / 909,959 -> 1,829,440 / 902,595,
2,229,512 / 1,089,084 -> 2,218,271 / 1,080,863, 1,929,129 / 946,379 -> 1,918,694 / 940,265,
5,252,178 / 2,513,986 -> 5,245,570 / 2,514,611.

**Deployed 2026-12-18** by `mvn package` on integration 15ab53d5f (the Worker's data packed,
a86bc258c, and this round's two levers; raw below the deployed, gzip above: the pack's): the
served corpus's three programs passing there (208 tests), `hello-mvcfn-spring` 1,829,440 /
902,595 (wrangler 4.173.1: 1,792.30 KiB, gzip 889.81), `rest-controller` 2,218,271 / 1,080,863
(2,172.03, gzip 1,069.65), `spring-boot-webmvc` 5,245,570 / 2,514,611 (5,128.49, gzip
2,479.39); `/` 200 and `/nope` 404 from each public address, the Boot Worker's README
requests as written.

**Measured 2026-12-18, round 9** (the tables' lines read where the program is compiled and the
walks keyed by immediates, `.kb/startup-image.md`; the CLI's Worker build, Boot by its pom):
`hello-mvcfn-spring` 1,829,440 / 902,595 -> 1,828,875 / 902,159 (the fold 88.2 -> 66.2 M
joins), `rest-controller` 2,218,271 / 1,080,863 -> 2,217,440 / 1,080,544 (109.7 -> 64.1 M),
`mvcfn` 1,918,694 / 940,265 -> 1,917,805 / 940,189 (70.4 -> 69.5 M), `spring-boot-webmvc`
5,245,570 / 2,514,611 -> 5,239,365 / 2,512,071 (146.8 -> 140.3 M). Deployed by `mvn package`
on integration 984cae761 (with o23's data pack match search): `hello-mvcfn-spring` 1,813,260 /
892,877 (wrangler 4.176.0: 1,776.50 KiB, gzip 880.93), `rest-controller` 2,199,139 / 1,069,894
(2,153.34, gzip 1,059.60), `spring-boot-webmvc` 5,194,985 / 2,485,950 (5,079.09, gzip 2,454.44);
the served corpus's three programs passing there (208 tests), `/` 200 and `/nope` 404 from each
public address, the Boot Worker's README requests as written.

**Measured 2026-12-19, round 10** (no method entered with nil, and a method's call its
receiver's classes refuse no run's, `.kb/startup-image.md`; on 6453749f0, the CLI's Worker
build, Boot by its pom): `hello-mvcfn-spring` 1,810,466 / 892,144 -> 1,806,824 / 889,860
(65.9 -> 62.7 M joins), `rest-controller` 2,196,056 / 1,068,566 -> 2,191,265 / 1,066,920
(63.6 -> 66.8 M), `mvcfn` 1,896,900 / 930,466 -> 1,893,890 / 928,580 (69.0 -> 61.0 M),
`spring-boot-webmvc` 5,178,441 / 2,481,133 -> 5,169,619 / 2,477,800 (139.0 -> 144.5 M); the
other Java Workers and `spring-di` the same bytes. **Step 5 is stopped; the bound is step 2
alone**: the hello world with step 2's two held, the other 29 open, 5,658 functions reached
(round 9: 11,323) and 1,354,489 / 696,472 B, against 12,527 and 1,806,824 / 889,860 at full
reach. Deployed 2026-12-19 by `mvn package` on integration 48b0cbbd8 (with the chains over
integer keys as tables): `hello-mvcfn-spring` 1,785,557 / 884,938 (wrangler 4.176.0: 1,749.44
KiB, gzip 873.99), `rest-controller` 2,166,206 / 1,060,700 (2,121.18, gzip 1,049.36),
`spring-boot-webmvc` 5,115,765 / 2,465,794 (5,001.73, gzip 2,434.42); the served corpus's
`spring` lane passing there (1,486 tests), `/` 200 and `/nope` 404 from each public address,
the Boot Worker's README requests as written.

Left, in order; measure first and rewrite this plan if the measurement says otherwise:

1. **The fold's reach** (re-measured 2026-12-15, `.kb/startup-image.md`, "The fold": the
   table per entry, the bound, why `supportsEvent` flooded): 13,671 of 16,071 functions
   reached; the 31 held leave 5,637. Six entries flood, each to `main` or `createBean`; on
   2026-12-17 12,890 of 16,012, the 31 held leave 5,398, and four flood (`supportsEvent`
   stopped, `%class-constructor%placed%make` 5,453 opened alone); with classes kept apart
   (step 3) 12,883, the 31 held 5,345, one floods (`process` 11,051), `%jdk-methods` opened
   alone 6,810 (its tables, step 2) and `%class-constructor%placed%make` 5,400; on 2026-12-18,
   with the containers past a function's walks walked apart (step 3, kept), none of step 3
   floods while the others are held and the two of step 2 flood together (12,529), full reach
   12,849. **The bound needs more than step 2** (2026-12-18): step 2's two held, the other 29
   open, 11,323 (2,361,172 / 858,145 B): `supportsEvent` floods again to `getType(String)`,
   SpEL and `createBean` once the first twelve of the other 25 entries are open (step 5 below).
   **Since 2026-12-19 it does not** (step 5 stopped): step 2's two held, 5,658 (1,354,489 /
   696,472 B, the held kept whole where named). The rule step 4 named is not in its way since
   2026-12-18 (the 31 held and their calls made by no run, a measurement build: the hello world
   1,326,941 / 505,443 against 2,330,853 / 880,849 at full reach, -43% / -43%). **Decided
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
        `%jdk-methods`' own tables 2,205 (through `Constructor.jdkAll`'s closures). Step 3's
        lever is in; held by hand at full reach the two leave 11,323 (step 5 floods).
        Re-measured 2026-12-18 on a055ae150 (the hello world, the other entries held): all
        held 5,182, `%jdk-methods` alone 6,724, `%class-constructor%placed%make` alone 5,241,
        the two together 12,528 (125.7 M joins): `HelloMvcfn.main()` (1,977) through a
        closure of `%class-members%placed%rest`, `%jdk-methods`' own tables 2,247,
        `createBean` 650. The evaluation the plan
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
        **Round 9 (2026-12-18)**: the readers of the tables' lines are evaluated where the
        program is compiled and a function's walks are told apart by the immediates a `case`
        compares (`.kb/startup-image.md`, the two bullets after "A function comparing a
        parameter with a literal"; kept): all held 5,182 -> 5,059, `%jdk-methods` alone 6,724
        -> 6,635, `%class-constructor%placed%make` alone 5,241 -> 5,145, the two together
        12,528 -> 12,513 (94.9 -> 63.4 M joins): the same flood. What is left of it: the use
        numbers come out of `split` and `parseInt` in `Method.jdkAll` / `Constructor.jdkAll`,
        whose loop joins the words of every entry (40 texts for Object's 8, past a value's
        8), so only an evaluation of the whole call would tell them, and its answer is a
        structure (a `Method`, its `Found`, a closure over the use) the walk cannot take as an
        answer yet; and the members asked of `any java.lang.Class` are any line.
        **Round 10 (2026-12-19)**, no method entered with nil: all held 4,166,
        `%jdk-methods` alone 5,405, `%class-constructor%placed%make` alone 4,250, the two
        together 7,294; the two held, the other 29 open, 5,658 -- **the one flood left**.
        Opened at full reach (12,527) they reach `createBean` (1,751 functions first reached
        below it), `%jdk-methods`' own tables (1,666), `%class-constructor%placed%make`
        (462), `getBean(String,Class)%v` (338), SpEL (260) and `HelloMvcfn.main()` (163):
        `%jdk-methods%2`, walked for any use number, calls `Map.replaceAll(BiFunction)`
        with what reflection was handed, so `BiFunction.apply(Object,Object)%v` calls each
        `BiFunction` handed out, `resolveValueIfNecessary`'s `(name, mbd) ->
        resolveInnerBeanValue(..)` among them, and that `createBean`. What stops it is
        named above: the use numbers of the entries a run reads -- the whole `jdkAll` call
        evaluated and its answer (an array of `Method`s, each a `Found` and a closure over
        its use) taken by the walk --, or the lowering deciding them where the program is
        lowered (`.todo/o27-spring-aot-output-compiled-to-wasm-no-hand-written-metadata.md`).
     3. `AttributeMethods.canLoad`, `AggregatesCollector.doWithAnnotations` and
        `MergedAnnotationFinder.process`: **stopped 2026-12-18** (the other entries held) by
        the containers past a function's walks walked apart, landed with the objects of
        lambdas of one place as one, which takes back the growth it made alone (`mvcfn` +40 B:
        a limit moving, not a trap unsound; `.kb/startup-image.md`, "What floods is the walk
        past a function's walks" and "The objects of lambdas of one place as one"). The
        fold's joins at full reach: the hello world 111.7 M, `rest-controller` 132.7 M,
        `mvcfn` 78.1 M, Boot 192.3 M of 200 M (the overflow walk 16.6 M of it); with the
        fold's cost levers (2026-12-18) 88.2, 110.2, 70.4 and 139.0 M.
     4. **Done 2026-12-18**: what kept an unreached function whole at the bound was the entry
        form, which the fold's name scan began at though the image stands for it
        (`.kb/startup-image.md`, "What only the entry names is no kept code's"): left out,
        every Worker of an image is smaller (the hello world -12.8 KB, Boot -7.4 KB) and the
        bound above below every unreached function dropped (1,399,260 / 532,636). The rest of
        the plan was overturned (same file, "Unreached functions kept whole are none of the
        fold's to trap"): the run time's are the backend's expansion's to call
        (`%CHARACTER-STREAM-P` from the reached `%GRAY-READ-SEQUENCE-DISPATCH`), and the Java
        program's were named after an argument of a built-in's call that never returns, gone
        with those calls (-2.0 to -3.1 KB a Spring Worker).
     5. `supportsEvent` again, with the overflow walk (2026-12-18, the hello world, step 2's
        two held): `retrieveApplicationListeners` -> `getType(String)` -> `predictBeanType`
        -> `resolveBeanClass` -> `evaluateBeanDefinitionString` -> SpEL (1,494), and
        `createBean`, once the first twelve of the 25 small entries of the held list
        (`.todo/artefacts/o06-spring-worker-toward-the-lite-size-a-closed-world-optimize-value/held-31.txt`:
        `getBean(String,Class)%v` .. `SmartHttpMessageConverter.write(Object,MediaType,
        HttpOutputMessage)`) are open with the four of steps 1 and 3:
        either half of the twelve floods (11,181, 11,153), the last thirteen do not (5,997);
        the six held 6,169. Re-measured 2026-12-18 on 21bbe1c0f (the fold's cost levers;
        full reach 12,851, step 2's two held 11,278): step 2's two and the 25 held 5,558;
        each of the twelve opened alone at most 5,661 (`StaticApplicationContext.new()`),
        but `OrderComparator.compare(Object,Object)` 11,090, alone: `HelloMvcfn.main()` --
        named and never walked with it held -- is walked through `getOrder` ->
        `ObjectUtils.toObjectArray`'s message -> `%string` of a JDK proxy ->
        `Proxy.toString()` -> `Proxy.handed` -> `AutowireUtils.ObjectFactoryDelegatingInvocationHandler.invoke`,
        whose `method` is any `Method` (the switch on its name takes every arm) ->
        `Method.invoked` -> a closure of `%class-members%placed%rest`. It is reached through
        `Comparator.compare(Object,Object)%v` (`TreeMap.compare`/`find`, `Arrays.order`,
        `PathPattern.compareTo`, the `nullsLast` and `thenComparingInt` closures). Step 2's
        two and it held, the other 28 open: 11,255, the same hub from
        `CaseInsensitiveEntry.getValue()` -> `ConcurrentHashMap.find` -> `%equals` ->
        `Proxy.equals`, and `supportsEvent` -> `getType(String)` (2,331) walked for a bean
        name handed out (`.fold.why`: `supportsEvent`'s and `retrieveApplicationListeners`'
        walks are of a `SimpleApplicationEventMulticaster` handed out; the heap's one is
        handed out where `ConcurrentHashMap.Node.<init>` of a new node joins it with a value
        handed out, `.fold.why-handed`). **Diagnosed 2026-12-18** on 93298a9d0 (11,090, all
        held 5,558; `.kb/startup-image.md`, "Why the `Method` a proxy's `toString` hands is
        any"): the proxies are the annotation proxies a request makes (`@ResponseStatus`'s
        synthesis), so `Proxy.OfObject` is initialized in a request, and
        `Object.class.getDeclaredMethod(name)` answers any `Method`: a JDK class not reflected
        is looked up in `%jdk-named-methods`' text (`Method.jdkNamed`), whose `Method` calls
        through `%jdk-methods` by a use number read off that text. **Step 2's root**: a JDK
        class's reflection read off texts; take the two together. **Round 9 (2026-12-18),
        the three leads measured** (the hello world, `OrderComparator.compare` opened, the
        other 26 held): `Proxy.OfObject` initialized at the start-up's end (a probe) 11,088 ->
        11,086, no flood stopped; the evaluation of the tables' readers with the walks keyed by
        immediates (kept, step 2 above) 11,072, and every `getDeclaredMethod` of a JDK class
        answers `{nil, new Method}`: the union was `(%class-members o 4)` sharing its walk with
        `(%class-members o 0)`, not the text (`.kb/startup-image.md`, "Why the `Method` a
        proxy's `toString` hands is any", re-diagnosed); `%class-method%placed` arms for a JDK
        class asked by a constant name, not built: the union they would remove is gone.
        **Stopped 2026-12-19** (`.kb/startup-image.md`, "No method is entered with nil"):
        what walked `main` was `main` walked for `this` nil, through `Method.invoked`'s
        invoker closure, whose refusal of null the walk does not decide; a method is entered
        with an instance of its class only now, and a call whose receiver is then none is no
        run's. The hello world: all held 4,166, the four of steps 1 and 3 open 4,783,
        `OrderComparator.compare` open too 5,064; step 2's two held and the other 29 open
        5,658.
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
