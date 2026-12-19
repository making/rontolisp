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

**Measured 2026-12-19, round 11** (on 4f77279f7, the hello world, measurement builds run
under node; `.kb/startup-image.md`, "The bound held what a run enters" and "The use numbers
of `%jdk-methods` read exactly"): **the bound of rounds 1-10 was below what a run needs.** A
run enters two of the 31 held: `%jdk-methods` (the first request makes a `Jdk14Logger`
through the reflective constructor, use 2239, for `WebAsyncManager`'s logger) and
`ServletRequestHeadersAdapter.getFirst(String)`; a module built with them held answers no
request. "Step 2's flood" was `LogFactory.getLog` of a new name never returning while
`%jdk-methods` was held. The bound is the other 29 held: 5,690 functions, 1,325,246 /
686,001 B, `/` 200 and `/nope` 404 (full reach 12,527, 1,785,557 / 884,938). The plan's next
move for step 2 (the use numbers exact, measured as a model of the readers) moves no function
at full reach (+431 / -15 B), but at the bound it is the lever: 5,690 -> 4,571, and it stops
`supportsEvent` (11,711 opened alone without it). With it the floods left are the member
readers walked for unknown classes (`process`, `make`, ..); with it and those five held,
4,980 functions, 1,247,404 / 657,341 B (-30% / -26%), the requests answering: the target
for item 1 below. Deployed 2026-12-19 by `mvn package` on integration b0fd60832 (o33's and
o23's levers since 48b0cbbd8; raw below the deployed, gzip above but the hello world's):
`hello-mvcfn-spring` 1,779,588 / 884,698 (wrangler 4.176.0: 1,743.61 KiB, gzip 874.16),
`rest-controller` 2,157,881 / 1,062,050 (2,113.05, gzip 1,050.67), `spring-boot-webmvc`
5,091,245 / 2,471,957 (4,977.78, gzip 2,440.45); the served corpus's three programs passing
there (`FetchSpecE2eTest#javaHttpServer` under `spring`, 183 tests, the 3 native legs
skipped: no runner stub in the build), `/` 200 and `/nope` 404 from each public address,
the Boot Worker's README requests as written.

**Measured 2026-12-19, round 12** (on aaaec44f2, the hello world of 16,252 functions;
measurement builds of `exp-readers.diff` of the artefacts; `.kb/startup-image.md`, "The
readers are walked for any class because what reaches them is one"): full reach 12,767,
1,774,886 / 882,128 B, 63.6 M joins; the bound (`held-29.txt`) 5,932. **The plan's premise
is overturned**: the five readers are walked for any class because the values reaching them
are any class upstream, so neither exact uses (`E6E7E8`: the bound 4,819, full reach the
hello world +10 B, `rest-controller` +3,109, `mvcfn` -202) nor the readers told their class
moves a module; what hands them any class is the steps of 1 below. The target on this tree:
exact uses, the five held, 5,222 functions, 1,243,311 / 656,204 B (`/` 200, `/nope` 404).
No lever landed. Deployed 2026-12-19 by `mvn package` on integration 242263852 (o23's arm
search since b0fd60832; raw and gzip below the deployed): `hello-mvcfn-spring` 1,774,886 /
882,128 (wrangler 4.176.0: 1,739.02 KiB, gzip 871.49), `rest-controller` 2,151,107 /
1,058,890 (2,106.44, gzip 1,047.49), `spring-boot-webmvc` 5,063,853 / 2,462,290 (4,951.03,
gzip 2,431.63); the served corpus's three programs passing there
(`FetchSpecE2eTest#javaHttpServer` under `spring`, 183 tests, the 3 native legs skipped: no
runner stub in the build), `/` 200 and `/nope` 404 from each public address, the Boot
Worker's README requests as written.

**Measured 2026-12-19, round 13** (on aaaec44f2 and integration 5d7dada0f, the hello world;
measurement builds of `exp-r13.diff` of the artefacts; `.kb/startup-image.md`, "An assignment
refines its local" .. "What `process` is handed"). **`make` is the first request's Commons
Logging factory discovery**: with the five held but `make` (12,665), holding `newFactory`,
`newStandardFactory` and `createFactory` too leaves 5,140. A run skips it on the factory the
start-up cached; the walk had neither the context class loader (a local a try assigns read
`{nil, loader}`) nor the cached factory (`Hashtable.find` of the factories table answers
`{nil, any Hashtable$Slot}`). **Landed: an assignment refines its local** (raw -411 to
-1,436 B on the four Spring Workers, no module grows; the bound with exact uses 5,222 ->
5,207). With it and `getCachedFactory` answered by the start-up's interpreter (unsound)
`make` opened is 5,087: stopped. Not levers: the class of what was handed out (198
structures with an instance handed out in the bound, 79 whole: past what a value keeps), the
`ambient` exceptions (left out, unsound: the bound 5,217, full reach the same 12,767),
`PER_SITE` 32, every heap map's lookup of known arguments answered by the interpreter (93 of
4,325 lookups in the bound have such arguments; `process` and `make` the same). Deployed
2026-12-19 by `mvn package` on integration 9b8726c0b (raw below the deployed):
`hello-mvcfn-spring` 1,774,195 / 882,034 (wrangler 4.176.0: 1,738.35 KiB, gzip 871.31),
`rest-controller` 2,150,696 / 1,058,809 (2,106.04, gzip 1,047.39), `spring-boot-webmvc`
5,059,043 / 2,462,004 (4,946.34, gzip 2,430.54); the served corpus's `spring` lane passing
there (`FetchSpecE2eTest#javaHttpServer`, 1,280 tests; with the native binary and its runner
stub 1,486), `/` 200 and `/nope` 404 from each public address, the Boot Worker's README
requests as written.

**Measured 2026-12-19, round 14** (on 689a812f2, the hello world; measurement builds of
`exp-r14.diff` of the artefacts; `.kb/startup-image.md`, "The heap's objects of one array as
its group" .. "What `process` floods through, round 14"). **Landed, the three together**: the
heap's objects of one array (and what their slots of that class hold) as its group past
`OBJECTS`, before their class; a table's lookup by an object the start-up numbered exact (its
identity number, a heap vector's `length`, `rem` of known integers); a structure's constructor
the run time writes out as a function (`%java-monitor-new`) made where it is called. Apart
each grows a module (the groups the hello world +413 B; the lookups `rest-controller` +911:
its arity ladders' ids moved). Together (raw / gzip -9): `hello-mvcfn-spring` 1,774,195 /
882,034 -> 1,772,691 / 881,246 (65.4 -> 71.2 M joins), `rest-controller` 2,150,696 /
1,058,809 -> 2,150,659 / 1,057,767, `mvcfn` 1,860,219 / 921,902 -> 1,856,911 / 921,187,
`spring-boot-webmvc` (`mvn package`) 5,059,043 / 2,462,004 -> 5,053,042 / 2,458,733 (122.6 M
joins of 200 M), the one-source Workers -226 to -265 B, the rest the same bytes; the first
request the same CPU. **`make` is stopped** (opened 12,649 -> 5,084 with the five held and
exact uses; the bound 5,207 -> 5,080), `StaticApplicationContext.new()` no flood; left
`process` (12,229) and `OrderComparator.compare` with `canLoad` (12,195; alone 5,456 and
5,243). `process`'s root is no cache: `ResponseStatusExceptionResolver.doResolveException`
is walked with its exception handed out (what a request throws is anything), so
`findMergedAnnotation(ex.getClass(), ..)` scans every heap class; and every
`ConcurrentReferenceHashMap.get` answers what was handed out, its `Segment`s handed out in
`%java-monitor` through the monitor record's `object` summary (`all`) cell. Not levers (each
`process` opened): `G2` (a heap vector's elements read at an unknown index as their group:
12,230), `H1` (a hand-out into a cell no walk read deferred to its first read, an upper
bound: 12,225), `X14` (12,229). Deployed 2026-12-19 by `mvn package` on integration
a4175715d (raw and gzip below the deployed): `hello-mvcfn-spring` 1,772,691 / 881,246
(wrangler 4.176.0: 1,736.88 KiB, gzip 870.46), `rest-controller` 2,150,659 / 1,057,767
(2,106.00, gzip 1,046.45), `spring-boot-webmvc` 5,053,042 / 2,458,733 (4,940.48, gzip
2,428.15); the served corpus's `spring` lane passing there (`FetchSpecE2eTest#javaHttpServer`,
1,280 tests; with the native binary and its runner stub 1,486), `/` 200 and `/nope` 404 from
each public address, the Boot Worker's README requests as written.

**Measured 2026-12-19, round 15** (on 65103fedb, the hello world; measurement builds of
`exp-r15.diff` of the artefacts; `.kb/startup-image.md`, "And the readers of a class's place"
and "What `process` floods through, round 15"). **Landed: the readers of a class's place
evaluated where the program is compiled** (`%java-text-placed`, `%java-text-sparse`; a known
class had taken every arm of the tables over the class objects read off texts):
`hello-mvcfn-spring` 1,772,691 / 881,246 -> 1,771,951 / 880,982 (71.2 -> 79.5 M joins),
`rest-controller` 2,150,659 / 1,057,767 -> 2,149,592 / 1,057,530, `mvcfn` 1,856,911 / 921,187
-> 1,856,585 / 921,078, `spring-boot-webmvc` (`mvn package`) 5,053,042 / 2,458,733 ->
5,052,923 / 2,458,689 (122.6 -> 114.4 M joins), the rest the same bytes; the first request
the same CPU; the bound 5,080 -> 5,038. **`process` is entered through
`ResponseStatusExceptionResolver.doResolveException` alone** (held as well: 4,541), and
stopping it is a chain of five links, each found with the ones before it made exact by a
switch: the exception (`X30`), its class (`X14`), the annotation cache (`X15`), the class's
annotations (landed) -- with the four 12,201 --, then the scanner's recursion, a static
method walked once for its `context`. Deployed 2026-12-19 by `mvn package` on integration
6b01b125d (raw and gzip below the deployed): `hello-mvcfn-spring` 1,771,951 / 880,982
(wrangler 4.176.0: 1,736.16 KiB, gzip 870.21), `rest-controller` 2,149,592 / 1,057,530
(2,104.96, gzip 1,046.21), `spring-boot-webmvc` 5,052,923 / 2,458,689 (4,940.36, gzip
2,428.11); the served corpus passing there (`FetchSpecE2eTest` under `spring`, 1,736 tests;
with the native binary and its runner stub 2,059), `/` 200 and `/nope` 404 from each public
address, the Boot Worker's README requests as written.

Left, in order; measure first and rewrite this plan if the measurement says otherwise:

1. **The fold's reach** (re-based 2026-12-19, round 11: `.kb/startup-image.md`, "The bound held
   what a run enters"). The bound is `held-29.txt` of the artefacts (the 31 held of rounds
   1-10 less the two a run enters): 5,690 of 16,012 functions reached, 9.5 M joins, 1,325,246 /
   686,001 B (a measurement build, the held kept whole where named; `/` 200, `/nope` 404),
   against 12,527 and 1,785,557 / 884,938 at full reach (-26% / -22%). Rounds 1-10 measured
   against the 31 held, which hold `LogFactory.getLog` of a new name (no request answers so):
   their "stopped" and "floods" (steps 1, 3 and 5 below, `.kb/startup-image.md` "The bound,
   and what holds the reach" .. "No method is entered with nil") are of that base, and their
   levers stay (each kept on its own measurement at full reach). **Decided 2026-12-11: the
   fold is made more exact; reflection is not closed over what the start-up asked, and no
   contract changes** (Spring reflects on new classes in a request).
   - **Protocol.** One step's entries opened, the rest of `five.txt` held and the other 24 of
     `held-29.txt` open (since round 12; before, one entry opened and the other 28 held):
     `-Drontolisp.startup-image=true`, `-Drontolisp.startup-image.fold.held=FILE` (the names,
     a line each), `.fold.reached=FILE` and `.fold.edges=FILE`; `.fold.why=NAME;NAME` with
     `.fold.stats=true` prints a function's walks, `.fold.why-handed=NAME;NAME` where a
     structure is handed out whole, and the debug summary the joins. An entry is stopped when
     its count is the one with all held. **A held set is checked by building it and running
     the served requests** (`/` and `/nope` under node): a module that answers 500 holds what
     a run enters (`.fold.trace=true` names the trap). A lever is kept when no module grows
     (the three Spring Workers, `mvcfn` -- the canary of a fold past its budget --, the eight
     Java Workers, `spring-di`), the served corpus's closed leg answers as before
     (`-Drontolisp.fetch-spec.profiles=spring`, the native binary too), and the first request
     is no slower.
   - **Left, in the order to take them** (re-based 2026-12-19, round 15:
     `.kb/startup-image.md`, "What `process` floods through, round 15"). Measured with exact
     uses (`E6E7E8` of `exp-r15.diff`), the five of `five.txt` held and one step's entries
     opened (the five held 5,038): `process` 12,223, `OrderComparator.compare` and `canLoad`
     together 12,196 (alone 5,454 and 5,094). The floods reach one region: the module moves
     only once all are stopped. **The target** (round 12): 5,222 functions, 1,243,311 / 656,204 B
     (-531,575 / -225,924 against full reach), `/` 200 and `/nope` 404. Exact uses alone move
     no module; build them as a model of the readers (a `use` of a reader of a known text is
     one of that text's uses) with a test and land them with the last of these. `process`'s
     links, each measured with the switches of the ones before it on (`X30X14X15`):
     1. **The scanner's recursion** (link 5): `AnnotationsScanner.processClassHierarchy` is
        walked once per `context`, its first argument, so its `source` joins every class
        scanned and what was handed out. Measure a static method's walks keyed by the
        argument a test of its body decides by (`hasPlainJavaAnnotationsOnly(source)`), or
        the recursion's classes kept apart, and what floods past it.
     2. **What a request's exception is** (link 1, `X30` its upper bound): the 55-57 classes
        thrown anywhere in the bound, handed out once the flood passes `ELEMENTS` (128) of
        them. A walk keeps what it throws to 4 classes (`THROWN`) and the `ambient`
        exceptions are anything (`%java-throwable`'s `:report` closure, walked as called with
        anything, calls every describer); `THROWN` raised with the `ambient` left out still
        gives 55: what keeps `ex` exact is the classes a handler's code throws, kept apart
        past `OBJECTS` where they meet `getClass()` (X9 up to 128: `process` 7,417 at 97.4 M
        joins, round 12).
     3. **The class of a value** (link 2, `X14`): `getClass()` of a known instance exact (a
        heap table's key answers its value alone while reached code removes none; alone at
        full reach the hello world -44 B, `rest-controller` +48, `mvcfn` +43, round 12).
     4. **What a heap cache answers** (link 3, `X15` its unsound upper bound): a
        `ConcurrentReferenceHashMap.get` answers every value the map holds and what was
        handed out -- the hash arithmetic is not evaluated, its `Segment`s are handed out in
        `%java-monitor` (the monitor record's `object` summary cell, which only `eq`, `null`
        and `remhash` read), `SoftEntryReference` whole in `getSegmentForHash` of any map,
        `Segment.doTask`'s `entries` lambda past `PER_SITE`.
     5. **A JDK class's annotation line** (the rest of link 4): `%java-jdk-annotations` of a
        literal line is one walk for every line (a text keys no walk) and the line's
        positions are sums the walk leaves numbers, so a JDK class answers the annotations of
        every such line.
     6. **`%jdk-methods` of any use hands classes out whole** (`OrderComparator.compare` with
        `canLoad`): `%class-method%placed` of a class handed out or any and
        `Constructor.linedAll` of any class; `LinkedHashSet` whole opens the listener-bean
        chain (`supportsEvent` -> `getType(String)` -> SpEL -> `createBean`) again.
     Measured, not kept: the heap's class objects kept apart past `OBJECTS` (X9: all, the
     bound past the fold's budget); a heap vector's elements read at an index the walk does
     not know as their group (`G2`, `process` 12,230); `H1` alone (`process` 12,225); the
     run time's pure string functions evaluated as the readers are (the hello world +1,377
     B at full reach, round 15); `+` and `-` of known integers evaluated outside the walk's
     loops (`X40`: the hello world -8 / +66 B, round 15).
   - **What each half was worth by the old base** (measured 2026-12-17 against the 31 held,
     before the bound was re-based; raw / gzip -9 and functions reached):

     | Worker | none held | the four held | the two held | the six held |
     | --- | --- | --- | --- | --- |
     | `hello-mvcfn-spring` | 2,458,121 / 887,253 (12,890) | 2,431,620 / 878,836 (12,676) | 2,374,341 / 857,941 (11,290) | 1,979,902 / 723,503 (6,253) |
     | `rest-controller` | 2,952,894 / 1,054,760 (17,404) | 2,949,487 / 1,053,857 (17,362) | 2,874,481 / 1,029,574 (15,861) | 2,870,193 / 1,027,148 (15,784) |
     | `spring-boot-webmvc` | 7,178,073 / 2,444,251 (46,434) | 7,158,559 / 2,436,587 (46,246) | 6,662,785 / 2,271,998 (39,861) | 6,642,801 / 2,263,407 (39,643) |

     "The two" held `%jdk-methods`, which a run enters: those columns are below what the
     requests need.
   - **A path a run skips for a reason the walk does not hold**: a cache hit
     (`AnnotationsScanner.declaredAnnotationCache`), a request attribute set earlier in the
     same request (`ServletRequestPathUtils.hasCachedPath` before `initLookupPath`). These
     stay reached; what is behind them is bounded by the steps above.
   - **o27's metadata is no step of this item**: o27's third measurement
     (`.kb/java-frontend.md`, "A computed name's classes evaluated where the program is
     compiled") found that an entry of the metadata records what a run decided (Commons
     Logging's candidates tried in order, the strategies a context holds no bean of), not a
     function of constants, so no evaluation in the lowering or in the fold removes one; and
     the uses a run enters are the members it reflects on, which the fold decides (5 above).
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
