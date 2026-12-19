# WebMvc.fn on the Servlet API alone (`webmvc-fn-lite/`, 2026-11-22, l32)

**Invariant: `webmvc-fn-lite/` is an ordinary Java project that knows nothing of rontolisp
-- outside the root reactor, its only dependency `jakarta.servlet:jakarta.servlet-api` --
holding a part of Spring MVC's functional endpoints under the names and the signatures of
Spring Framework's classes, so that one application source compiles against it and against
Spring Framework; what it answers is what Spring Framework answers, pinned by running both.
It has none of Spring Framework's code, and it is not Spring Framework: every surface says
so.** Coordinates `am.ik.spring:webmvc-fn-lite`.

```bash
./mvnw -f webmvc-fn-lite/pom.xml spring-javaformat:apply test   # its own build, beside Spring Framework
```

`.github/workflows/webmvc-fn-lite.yaml` runs that on a change under the directory and, on a
push, deploys it to Maven Central (`.kb/session-workflow.md`, "The deploy job"); `ci.yaml`
runs on a change of its `src/main` (the served corpus compiles it).

## Spring Framework measured (2026-11-22)

**Spring Framework 7.1.0 did not compile from its sources jars, at any of three depths**
(it does since 2026-12-07: "Spring Framework itself, compiled")
(measured as pgjdbc was: [java-frontend.md](java-frontend.md), "pgjdbc measured", "A census
of a library").
Several refusals named here are gone since (reflection k89/l64-l66, `Cloneable` k16); the
sizes are lower bounds, each refused statement hiding what it reaches.

- `spring-webmvc` and its dependencies: 3,360 files, 561,278 lines; the library lacked 299
  of the JDK classes they import, 184 more one level down.
- The article's application (`DispatcherServlet` over a `StaticWebApplicationContext`):
  282 refusals in 5,565 methods lowered over shells; what is left is 11,607,768 B.
- Spring's own `function` package under a servlet of ours: 16 refusals in 2,239 methods;
  the hello world reaches 74 files of 28,822 lines, 5,699,341 B as a component. A servlet
  answering the same hello: 983,203 B.
- Jackson 3.1: 17 refusals in 1,264 methods before the mapper is built; its bean
  introspection is reflection throughout.
- Under a JDK, Spring Framework runs on `servlet-httpserver` (`@HandlesTypes`:
  [servlet-httpserver.md](servlet-httpserver.md), "Discovery").

**Decided: a light jar, written from the API.** Spring's jars would be more than five times
a servlet program. Copying and trimming was rejected: the hello world's reach is 28,822
lines written for a JVM (logging and assertions in every method, caches, reactive branches),
each trimmed file a fork; written here the surface is 45 files of 5,642 lines, pinned
against the original by a test instead of by its text.

## Spring Framework itself, compiled (2026-12-07)

**`examples/java/hello-mvcfn` and `examples/java/mvcfn` compile against spring-webmvc 7.1.0
from its sources jars and answer as a JDK does** -- the served corpus's 1 and 14 requests --
on the interpreter, the JVM, a component under `wasmtime serve`, a Worker module under node
and `wrangler dev`, and deployed (`examples/cloudflare-workers/hello-mvcfn-spring`). What it
took is in [java-frontend.md](java-frontend.md): the platform packages, `<>` against the
class's type parameters, a constructor reference's bound, a library class's own generic
signature, `ConcurrentHashMap(int, float, int)`, an interface initialized where an
implementor reads it, `URI.toASCIIString`.

- **Metadata, no source change**: `DispatcherServlet` makes its default strategies by the
  names `DispatcherServlet.properties` lists, and Commons Logging its logger by name: five
  `reflection` entries (twelve for a context without the beans below). Without them: `Could
  not find DispatcherServlet's default strategy class`, `No suitable Log implementation`. Two `resources` entries
  (`DispatcherServlet.properties`, `META-INF/spring.factories`, what `native-image-agent`
  traced a JDK run reading) make the module carry those two files, not every file of the
  14 places ([java-frontend.md](java-frontend.md), "Resources": -2.28 MB, -297 KB gzip).
  **It is each example's `src/main/resources`** (2026-12-08): `mvn -Pspring package` (or
  `-Dspring`, the profile's activation, which `ExampleProject` sets) compiles the component
  on `spring-webmvc`, and the Worker beside it (`target/worker/`). On `webmvc-fn-lite` none
  of the classes and resources it names exists: a lite compile is the same, but for one root
  more in the resource table (+5 B) where a test's source path gains the directory.
- **An MVC.fn program registers the handler functions' strategies** (2026-12-14, decided):
  `HandlerFunctionAdapter`, `ResponseStatusExceptionResolver`, `DefaultHandlerExceptionResolver`
  as beans beside the mapping (hello-mvcfn, mvcfn, the doc's bootstrap). `DispatcherServlet`
  makes the default of each strategy its context has no bean of, so without them it makes
  `RequestMappingHandlerAdapter` and `ExceptionHandlerExceptionResolver` too, which a program
  of handler functions never answers with (EHER: no `@ControllerAdvice` bean, no handler
  method) but the module carries, live in the start-up image. The metadata then names 4 defaults,
  not 11. Rejected: dropping the defaults in the compiler
  (they are made and asked `supports(..)` on every request; only an evaluation of branches
  over the frozen heap could tell), sources split from the lite build (one source on both is
  the point). Closed Worker, rest-controller's `build.sh` flags, raw / gzip -9:
  - mvcfn 3,001,225 / 1,137,801 -> 2,761,797 / 1,065,625 (-239,428 / -72,176); hello-mvcfn
    (its own flags) 2,956,757 / 1,119,606 -> 2,686,273 / 1,033,628 (-270,484 / -85,978);
    rest-controller 3,209,856 / 1,220,925 (unchanged): mvcfn -14.0% raw, -12.7% gzip.
    hello-mvcfn-spring redeployed (`wrangler deploy` 2,629.06 KiB / gzip 1,023.26 KiB): `/`
    200 `Hello World!`, `/nope` the 404.
  - What else a handler-function program holds and never runs: the locale resolver, view
    resolver, view name translator and flash map manager as beans of its own, -32,874 more
    (not taken: four beans more); DHER alone in place of both resolvers -3,800 (not taken:
    RSER answers a `ResponseStatusException` that is a cause). `loadOnStartup(1)` on mvcfn
    +23,390 (the start-up image holds more than the code it drops). `DispatcherServlet`'s
    own `ModelAndView`/`render` path and multipart check stay: no bean takes them out.
  - webmvc-fn-lite grew the seams to honor these beans (`HandlerAdapter`,
    `HandlerExceptionResolver`, the three classes; defaults when the context has none):
    the lite Workers hello-mvcfn 310,693 / 126,548 -> 312,891 / 127,597, mvcfn 353,975 ->
    356,390 (+1,826 of it with the bootstrap unchanged: code +666 B, the rest the three
    default objects and their classes in the start-up heap). Pinned by `ConformanceTest`
    (`named`: the beans, `/ctx`: the defaults, errors on both) and
    `FetchSpecE2eTest#javaHttpServer`'s mvcfn, hello-mvcfn and their `-spring`.
- **Sizes** (hello-mvcfn; raw / `gzip -9`): the Worker module (`--no-wasi --host-output
  --optimize=size`) 14,527,293 / 2,943,586 (`wrangler deploy`: 2,910.04 KiB gzip, within the
  Free plan's 3 MiB), its glue 11,090; 18,413,359 / 3,376,880 (3,351.51 KiB) before the
  resources were declared and the resume bodies cut. The component 14,643,080 (18,650,718),
  the JVM jar 5,220,959 (5,523,950: the resources alone); mvcfn's Worker 14,700,985
  (18,612,385), its component 14,826,757. The lite hello world's Worker: 827,105.
- **What the module is made of** (Worker, 2026-12-07, after both): code 12,189,450 B in
  30,468 functions, of which the resume bodies 5,647,028 in 6,120 (46%; 7,729,649 in 6,159,
  56%, before): 8,744 of 23,192 functions and lambdas are resumable
  (`-Drontolisp.java.resumable`). Data 2,140,901 B (gzip 587,219; not packed under
  `--no-wasi`), of which the resource table 19,471 (2,303,527 before: every file of 14 places,
  jakarta.servlet-api's XSDs 1.84 MB of it); the reflection tables' member texts 576 KB of the
  rest.
- **Why the resumable functions stay, measured 2026-12-07**: no seed holds the rest. The
  dispatchers every caller reaches through a receiver the flow finds anything of (`%string`,
  `%hash`, `%equals`, `Map.get(Object)%v`, `Iterator.hasNext()%v`, `Supplier.get()%v`,
  `Runnable.run()%v`) have 20-40 resumable arms each (`Map.get%v` 25, `HashMap.get` among them
  through `%hash`); 3,153 resumable arms in all. Cut and counted (of 8,744): locks told apart by
  what the flow finds of each beside its type, 0; a receiver the flow finds only lambdas of
  reading the lambda arms alone, -14; a `lock(); try { } finally { unlock(); }` on `this` read
  as a region, 0; and, unsound, `ReentrantLock.regain`'s lock taken by no other, every lock of
  `Object` or an interface type the flow knows nothing of, and every loop's turn, all three at
  once, -144. The resume bodies are 4.8x the plain bodies of the same functions (5,278
  compared: 1.62 MB plain, 7.77 MB resume body and entry), so the levers were the resume
  lowering's own bytes ([async-await.md](async-await.md), "What a suspend site costs") and,
  on a JS host, a thread's own stack: the module with every function plain is 8,661,256 B /
  gzip 1,924,792 (with the resources bounded; it no longer runs threads).
- **Start-up**: the first request of an instance 507-519 ms under node 24 (585 before);
  deployed, `wrangler tail` reports 305-364 ms CPU (324-380 ms wall) for a request that makes
  the instance (372-381 before), 3-10 ms for one that does not.
- **One thread** (`--optimize=closed`, what `build.sh` passes since 2026-12-07;
  [java-frontend.md](java-frontend.md), "One thread"): the Worker module 13,645,166 /
  2,887,118 -> 7,954,218 / 1,852,601 (code 5,704,051 B in 23,004 functions, data 2,081,875,
  globals 144,550), mvcfn's 13,809,821 / 2,908,280 -> 8,031,774 / 1,865,429; the first
  request of an instance under node 24 504-516 -> 356-373 ms. A request's virtual thread
  (servlet-httpserver's executor) runs to its end on the host's call.
- **The other Java Workers at `closed`** (2026-12-09; none starts a thread; raw / gzip -9,
  `size` -> `closed`; `worker.js` byte-identical; the same requests answer the same under
  node 24 through `worker()` with KV and R2 stand-ins): `hello-mvcfn-one-source` 558,024 /
  181,011 -> 549,139 / 177,830, `hello-servlet-one-source` 452,259 / 151,270 -> 441,664 /
  147,221, `hello-session-one-source` 527,177 / 173,665 -> 518,642 / 170,484,
  `uploads-one-source` 708,123 / 229,280 -> 685,871 / 222,854, `hello-config` 343,566 /
  116,551 -> 339,513 / 114,968, `hello-blobstore` 355,203 / 120,556 -> 350,894 / 119,013,
  `hello-java` 3,047 / 1,709 -> 3,038 / 1,701. `hello-jdbc` is `--host-sockets`, where
  `closed` is `size`: it stays.
- **What runs, measured** (2026-12-08, the closed module, a store at each function's entry,
  node 24): code 5,675,773 B in 23,004 functions. `_initialize` and the first request (which
  initializes `DispatcherServlet`) run 4,931 functions, 1,589,966 B; the later requests (`/`,
  a 404) 2,041 / 575,270 B (10.1%); start-up only 3,005 / 1,031,130 (18.2%, `_initialize`
  alone 661 / 550,888); never run 17,958 / 4,069,373 (71.7%). Statically `handle-request`
  reaches 22,942 functions (5,220,762 B): a value funcalled goes through the dispatch
  ladders, which call every function taken as a value (the module has no `ref.func`), so
  what `_initialize` alone reaches is 59 functions, 339,454 B.
- **The envelope's head, written without json-stringify's instance arm** (2026-12-08;
  [json.md](json.md), "The wasm-GC codec"): 1,467,732 B of that code was the arm's slot reads
  by a computed name over every class. The Worker module 7,954,218 / 1,852,601 ->
  6,046,096 / 1,609,291 (at size 13,645,166 / 2,887,118 -> 11,722,093 / 2,642,943); mvcfn's
  8,031,774 -> 6,109,080 (1,626,993; at size 11,872,048 / 2,666,015); the lite hello world's
  780,594 -> 581,008 (183,772). Every Worker example smaller or the same.
- **Deployed** (2026-12-08, the closed module): `wrangler deploy` 5,910.14 KiB / gzip
  1,590.86 KiB (2,910.04 before); `GET /` the corpus's 200 `Hello World!`, `/nope` a 404;
  `wrangler tail`: a request that makes the instance 270-330 ms CPU (two of nine 539-550),
  a later one 2-3 ms.
- **What the dispatch keeps, measured** (2026-12-08, the module of 6,046,096 B: code 3,847,256 B
  in 22,684 functions, 1,290,694 B of it run by `_initialize` and five requests): the ladders
  themselves 487 KB -- the five flat ones 270 KB, nine tenths of it a `br_table` label per id of
  a 36,918-id space holding some 4,000 live; the spread one's pages 172 KB, reached only
  through `_apply` (`%fmt-render-raw`'s function control, `MAP`'s wrapper), which nothing
  runs; `_dispatch_1`'s pages 45 KB. Were every ladder and `%v` dispatcher followed only to
  what runs (a perfect flow's bound), the code would be 2,367,581 B (-1.48 MB); were what a
  run makes the made set (an exact RTA), 3,046,177 B (-0.80 MB). The 1.08 MB never run past
  that bound sits behind a direct call on a branch not taken (CGLIB behind
  `hasMethodOverrides()`, SpEL behind a bean definition's string, the exception resolvers'
  caches): no flow of values reaches it. The 2,798 class objects' instance tests
  (`%class-tests`, a lambda each) cost 51 KB of bodies, 52 KB of `_dispatch_1`'s pages and
  103 KB of the spread one's. The probes (not kept): a store at each function's entry, the
  edges read off `wasm-tools print`.
- **Start-up at build time, bounded** (2026-12-08, the same module, the heap taken as what
  start-up made): from `handle-request` alone, an RTA over that heap reaches 3,497,686 B of
  code (-0.35 MB); with every ladder and `%v` dispatcher followed only to what the later
  requests (two `/`, two 404s) ran, 1,943,759 B, 1,371,983 of it never run by them -- direct
  calls on branches not taken over state such a heap freezes (a logger's level, an empty
  cache, a bean definition's flags); what they ran, 571,897 B. Only an evaluation of those
  branches over the frozen heap goes below the second number; without it, start-up at
  build time is worth the first request's CPU (221-386 ms deployed), not bytes.
- **A whole-program 0-CFA, measured** (2026-12-08, a prototype over `--dump-ir`, not kept):
  values as structures by type, lambdas and functions by identity, containers by
  allocation site; a structure predicate or `%is` test of a local nothing assigns refines
  it in each arm, which is walked once its set holds something; a function once called;
  what reaches no model escapes. It reached 14,967 of the IR's 20,036 defuns: ASM (517 of
  the module's 517), CGLIB (408 of 411) and the zone tables whole -- what keeps them is the
  branch on `hasMethodOverrides()` and the like, not what a value may be. It left SpEL at 79
  of 581, but missed the request's path (the serving closure passes through an operator it
  does not model): 478 defuns that run were among the 3,519 (583 KB) it left out, so 583 KB
  is a loose upper bound of what such a flow takes.
- **The ladders' ids in two digits** ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md),
  "Sparse arity ladders"): the Worker module 6,046,096 / 1,609,291 -> 5,820,588 / 1,610,033.
  The spread dispatcher handing a short list to a per-arity one (same file): 5,664,416 /
  1,595,690; the lite hello world's 557,823 / 180,946, so 10.2x. Deployed: `wrangler deploy`
  5,537.40 KiB / gzip 1,574.42 KiB; the corpus's two answers; a request that makes the
  instance 221-386 ms CPU (one of seven 527), a later one 2-3 ms.
- **No pre-grown heap at closed** (2026-12-08, [wasm-gc-heap-pregrow.md](wasm-gc-heap-pregrow.md),
  "A --no-wasi module at closed has none"): the Worker module 5,664,416 / 1,595,690 ->
  5,664,407 / 1,595,682; under node 24 the first request of an instance 331-384 -> 265-307 ms
  wall (five runs each, in turn). Where an instance's first request goes, under node (a V8
  profile at 100 us, the module before): instantiation 110 ms -- the 64 MiB array 51, `main`
  52 (`RouterFunctions.<clinit>` 24, Commons Logging's discovery in it 14,
  `StaticWebApplicationContext.new()` 13), the eager initializations 8, the top-level forms
  4 -- then `DispatcherServlet`'s initialization 62 and the request 22. Deployed
  (`wrangler deploy` 5,537.39 KiB / gzip 1,574.41 KiB): the corpus's two answers; a request that
  makes the instance 144-387 ms CPU (nine), a later one 1-11 ms.
- **A pool's idle thread rests at closed** (2026-12-08, [java-frontend.md](java-frontend.md),
  "One thread"): the Worker reaches no pool, and pays for the scheduler's part alone -- the
  entry a carrier keeps, the wake of a rest where a thread would sleep and at the end --:
  5,664,407 / 1,595,682 -> 5,664,817 / 1,595,673 (code +411 B, data the same). A handler
  of the program that hands work to a pool (`sendAsync(..).join()`, `supplyAsync(..).join()`,
  `newSingleThreadExecutor().submit(..).get()`) answers as at size, where it answered 500.
  Deployed (`wrangler deploy` 5,537.79 KiB / gzip 1,574.39 KiB): the corpus's two answers; a
  request that makes the instance 129-252 ms CPU (eight), a later one 1-12 ms.
- **The start-up run where the program is compiled and its fold** ([startup-image.md](startup-image.md),
  on at closed since 2026-12-10): `main` and `DispatcherServlet`'s initialization (the example's
  `loadOnStartup(1)`) run at the build. The Worker module 5,201,139 / 1,538,599 ->
  4,646,706 / 1,416,445 with the class name read off the tag (10.1x the lite hello world's
  461,400, which shrank from 531,955); the first request of a fresh node process 256-293 ->
  194-220 ms wall, process CPU 513-555 -> 391-445 ms. Deployed (`wrangler deploy`
  4,543.50 KiB / gzip 1,398.31 KiB, the module 4,646,658 / 1,416,386): the corpus's two
  answers; `wrangler tail`, 27 requests: a request that makes the instance 100-188 ms CPU
  (twelve; ten of them 100-130), a later one 1-17 ms.
- **Every Java program's accessors, stores, static initializations and channel stores smaller**
  (2026-12-10; [defstruct.md](defstruct.md), "An instance's construction and stores"): the
  Worker module 4,646,666 / 1,416,391 -> 3,874,039 / 1,272,330, 9.2x the lite hello world's
  419,178 / 145,911 (which was 461,400 / 155,353); at size 10,613,928 / 2,572,070 ->
  9,710,039 / 2,366,348. The first request of a fresh node process 193-214 -> 181-207 ms
  wall, process CPU 450-478 -> 415-461 ms (nine each, in turn). Deployed (`wrangler deploy` 3,788.99 KiB / gzip
  1,255.21 KiB): the corpus's answer; `wrangler tail`, 64 requests: a request that makes the
  instance 96-245 ms CPU (twelve; six of them 96-122), a later one 1-8 ms.
- **The fold more exact** ([startup-image.md](startup-image.md), "The fold" and "Measured"): the
  Worker module 3,253,519 / 1,179,887 (2026-12-12), 10.3x the lite hello world's 314,600 /
  126,982; the first request of a fresh node process 171-200 ms wall, process CPU 364-395 ms
  (five). Deployed (`wrangler deploy` 3,183.01 KiB / gzip 1,167.87 KiB): the corpus's answer.
- **The log is a JDK's** (2026-12-08): two INFO records (`Failed to introspect annotations
  on class rontolisp.internal.Environment`) were Spring's scan of the `systemEnvironment` bean,
  `System.getenv()`'s map, of a class of the library's own; it is of `java.util` now
  ([java-frontend.md](java-frontend.md), "Spring Framework's spring-context", the trap of
  Spring's annotation scan). The Worker module 5,664,818 / 1,595,034 -> 5,663,135 / 1,595,669.
- **The library's classes' own generic signatures are lines of text** (2026-12-08,
  [java-frontend.md](java-frontend.md), "Generic types, records and the annotations of
  members"): 60,444 B of `%class-generic`'s arms -> 8,151; the Worker module 5,663,135 /
  1,595,669 -> 5,578,581 / 1,580,483 (the metadata read from hello-mvcfn's
  `src/main/resources`); at size 10,901,300 / 2,602,229. Deployed (`wrangler deploy`
  5,453.58 KiB / gzip 1,558.64 KiB): the corpus's two answers; a request that makes the
  instance 154-255 ms CPU (seven), a later one 2 ms.
- **A class object whose instances are structures alone holds no test** (2026-12-09,
  [java-frontend.md](java-frontend.md), "A class as a value"): the Worker module 5,578,466 /
  1,580,460 -> 5,414,547 / 1,556,128 (functions 21,656 -> 19,134). Deployed (`wrangler deploy`
  5,293.39 KiB / gzip 1,536.19 KiB): the corpus's two answers; a request that makes the
  instance 119-289 ms CPU (twelve), a later one 1-9 ms.
- **The class objects' names one text** (2026-12-09, [java-frontend.md](java-frontend.md), "A
  class as a value"): the Worker module 5,414,547 / 1,556,128 -> 5,319,809 / 1,534,754; the
  first request in node the same (median of six, in turn). Deployed (`wrangler deploy`
  5,200.87 KiB / gzip 1,515.00 KiB): the corpus's two answers; a request that makes the
  instance 128-238 ms CPU (eleven), a later one 1-6 ms.
- **A constructor line's own package and top-level class short** (2026-12-09,
  [java-frontend.md](java-frontend.md), "The constructors are texts too"): the Worker module
  5,319,809 / 1,534,754 -> 5,281,561 / 1,532,801 (9.6x the lite hello world's 548,662).
  Deployed (`wrangler deploy` 5,163.52 KiB / gzip 1,513.40 KiB): the corpus's two answers; a
  request that makes the instance 121-247 ms CPU (nine), a later one 1-10 ms.
- **The layout records and the intern rows packed** (2026-12-09,
  [instance-syntax.md](instance-syntax.md), [symbol-runtime-api.md](symbol-runtime-api.md)): the
  Worker module 5,281,561 / 1,532,801 -> 5,143,782 / 1,512,477 (9.7x the lite hello world's
  531,980, which shrank too); at size 10,467,578 / 2,537,921. Deployed (`wrangler deploy`
  5,028.97 KiB / gzip 1,494.07 KiB): the corpus's two answers; a request that makes the
  instance 118-247 ms CPU (eleven), a later one 1-10 ms.
- **A built-in's call no run makes names nothing** (2026-12-18, [startup-image.md](startup-image.md),
  "A call no run makes names nothing"): the Worker module 2,346,618 / 886,648 -> 2,343,678 /
  886,559; the first request under node 24, five fresh processes each in turn, 0.49-0.56 s
  process CPU either way.
- **What only the entry names is no kept code's** (2026-12-18, [startup-image.md](startup-image.md),
  the same name): the Worker module 2,343,678 / 886,559 -> 2,330,853 / 880,849; the first
  request 0.49-0.56 -> 0.50-0.56 s process CPU (as above).
- **The tables' lines read where the program is compiled** (2026-12-18,
  [startup-image.md](startup-image.md), "A call of constants of the run time's table readers
  is evaluated"; the Worker's data packed): the Worker module 1,829,440 / 902,595 ->
  1,828,875 / 902,159, the fold 88.2 -> 66.2 M joins; the first request 0.40-0.48 -> 0.39-0.48
  s process CPU (five each, in turn).
- **No method is entered with nil** (2026-12-19, [startup-image.md](startup-image.md), the same
  name): the Worker module 1,810,466 / 892,144 -> 1,806,824 / 889,860, the fold 65.9 -> 62.7 M
  joins; the first request 0.45-0.50 s process CPU either way (five each, in turn), its
  answers the same. Deployed by `mvn package` on integration 48b0cbbd8 (wrangler 4.176.0:
  1,749.44 KiB / gzip 873.99 KiB): `/` 200, `/nope` 404.
- **The heap's objects of one array as its group, a table's lookup by a numbered object
  exact, a constructor written out as a function made where it is called** (2026-12-19,
  [startup-image.md](startup-image.md), the same names): the Worker module 1,774,195 / 882,034
  -> 1,772,691 / 881,246, the fold 65.4 -> 71.2 M joins; the first request 0.44-0.46 ->
  0.43-0.46 s process CPU (five each, in turn), its answers the same.
- **The readers of a class's place evaluated where the program is compiled** (2026-12-19,
  [startup-image.md](startup-image.md), "A call of constants of the run time's table readers
  is evaluated"): the Worker module 1,772,691 / 881,246 -> 1,771,951 / 880,982, the fold
  71.2 -> 79.5 M joins; the first request 0.42-0.47 -> 0.41-0.48 s process CPU (ten each, in
  turn), `/` 200 and `/nope` 404. Deployed by `mvn package` on integration 6b01b125d
  (wrangler 4.176.0: 1,736.16 KiB / gzip 870.21 KiB): `/` 200, `/nope` 404.
- **Pinned by** `FetchSpecE2eTest#javaHttpServer`'s `hello-mvcfn-spring` and `mvcfn-spring`
  (the corpus's two programs under their pom's `spring` profile), run only where
  `-Drontolisp.fetch-spec.profiles=spring`: each leg compiles Spring, too dear for CI.
  Measured 2026-12-08 on 4 cores of this host (CI's runners have 4 vCPUs, 16 GB, macOS's 3
  and 7 GB; their speed varies 1.4x): the exec jar (test-e2e's compiles, in its fork's 6 GB
  heap) jvm 146 s / 2.64 GB RSS, component 124 / 2.76, reactor 126 / 2.60, closed 97 /
  2.12, the interpreter listening after 44 s; the native binary (native-image-verify's and
  the examples job's), one thread: jvm 173 s / 2.40 GB, component 139 / 1.35, reactor 143 /
  1.30, closed 91 / 0.93, native 149 / 2.11, the interpreter 37 s. So test-e2e: five such
  compiles at once in one fork's heap, or six JVMs beside two forks on 16 GB, or some 11
  min a program one after another, the shard past test-rest's 39-49 min; native-image-verify:
  six processes of 1-2.4 GB at once (7 GB on macOS), 695 s of one-thread compile a program
  against a 300 s cap a process; the examples job (240 s a process, two at a time): the jvm
  leg 173 s x 1.4 = 242 s. On this host (64 cores) both programs' legs, apart and at once:
  some 2.5 min a program.
- **What the resumable lowering costs here, and what closed refuses** (2026-12-08, against
  the closed module's 5,578,581 / 1,580,483, code 3,414,054 B): at `size` 10,901,300 /
  2,602,229 (code 8,674,950, the resume bodies 5,980,328 of it in 6,160, 69%; 8,743 of
  23,188 functions and lambdas resumable), at the default level 12,785,003 / 3,007,931
  (resume bodies 6,988,893). A route answering `ServerResponse.async(CompletableFuture
  .supplyAsync(..))` (the servlet `asyncSupported()`) answers at `size` (10,946,211 /
  2,612,683) and at closed (5,605,335 / 1,587,112, 2026-12-09): servlet-httpserver's
  deadline thread ends once no deadline is left instead of waiting
  ([servlet-httpserver.md](servlet-httpserver.md), "No thread a request in hand"). Threads on the
  host's own stacks (JSPI) would give closed's size to what closed refuses; no example is
  that ([java-frontend.md](java-frontend.md), "A thread suspended and resumed: the two
  leads measured").

## Annotated controllers (`@RestController`) on Spring Framework, measured (2026-12-10)

A probe (not kept): one `@RestController` (`@GetMapping` returning a `String`, `@PathVariable`,
`@RequestParam int` with a default, `@RequestBody`/a JSON answer as tiny-json's `JsonObject`,
`JsonNode` and a `Map<String, Object>`, an `@ExceptionHandler` answering `ResponseEntity<String>`)
over a `StaticWebApplicationContext` holding the controller, a `RequestMappingHandlerMapping` and
a `RequestMappingHandlerAdapter` given tiny-json's converter, on spring-webmvc 7.1.0 and
servlet-httpserver, compiled as hello-mvcfn-spring is (`--no-wasi --host-output
--optimize=closed`), 15 requests against a JDK 25's answers.

- **What stops it, in order** (the same on the interpreter, the JVM jar and the Worker module):
  1. `AbstractHandlerMethodMapping$EmptyHandler`'s, `RequestMappingInfoHandlerMapping`'s
     `HttpOptionsHandler`'s and `HttpHeadQueryHandler`'s `getDeclaredMethod("handle")` (their
     static initializers): three `reflection` entries beside hello-mvcfn's twelve. No entry for
     the annotation types or the controller is needed. Leaving the handler mapping to
     `DispatcherServlet.properties` needs `BeanNameUrlHandlerMapping`, `RequestMappingHandlerMapping`
     and `RouterFunctionMapping` declared too.
  2. (fixed 2026-12-10 by five `proxy` entries; the annotations' four need none since
     2026-12-13: [java-frontend.md](java-frontend.md), "Proxies") `Proxy.newProxyInstance`: Spring synthesizes every annotation with `@AliasFor`
     attributes (`@RequestMapping` behind `@GetMapping`, `@PathVariable`, `@RequestParam`,
     `@ExceptionHandler`) as a JDK proxy, and wraps a generic parameter or return type
     (`Map<String, Object>`, `ResponseEntity<String>`) in a proxy of `ParameterizedType`,
     `SerializableTypeProxy` and `Serializable` unless `NativeDetector.inNativeImage()` (answered
     since 2026-12-12: no such proxy, no entry).
     `native-image-agent` on the JDK run lists exactly those five proxies, in the form read.
     Cost on the closed Worker (raw / gzip -9): no proxy entry 5,398,627 / 1,580,973 (it fails
     where it starts); `RequestMapping`'s +20,842 / +7,223; the other three annotations'
     +9,200 / +62; the type wrapper's +3,254 / +541.
  3. (fixed 2026-12-10) `Method.invoke` of an annotation element of a reference-array type
     answered an `Object[]`; it answers the declared class now (`.kb/java-frontend.md`,
     "Annotations read where the program runs").
     Cost (measured 2026-12-10, before/after, raw / gzip -9): hello-mvcfn-spring closed Worker
     5,143,782 / 1,512,490 -> 5,148,057 / 1,512,426 (+4,275 / -64); `spring-di` wasm
     4,045,275 / 1,423,882 -> 4,048,943 / 1,424,607 (+3,668 / +725); JVM jars +1,055 and +734 B.
     Cause: Spring asks array classes, so the record call (`array-widened`) is now emitted at
     each reflective `invoke`/`get` of an array-typed member. Byte-identical: hello-mvcfn on
     webmvc-fn-lite (wasm and jar), `examples/java/shop` (wasm and jar).
  4. (fixed 2026-12-10 by `--java-parameters`, javac's `-parameters`: `.kb/java-frontend.md`,
     "Parameters") A parameter named by its declaration (`@PathVariable String who`): Spring 7
     asks `Parameter.getName()` and refuses without it. Under the switch `/hi/Lisp` answers
     the JDK's on the interpreter, the JVM jar and the Worker module (node 24); the Worker
     5,353,220 / 1,560,567 -> 5,354,784 / 1,560,314 B (raw / gzip -9).
  5. Resolved: `@RequestParam int` with no `ConversionService` converts through the default
     property editors (`java.beans`, `Currency`, `HexFormat`, `InputSource` are in the library:
     [java-frontend.md](java-frontend.md), "java.beans and what Spring's binding reaches");
     `/add?a=2&b=3` answers 200, `?a=x` 400 `For input string: "x"` as the JDK does.
- **Past them, the source a JDK runs, unchanged** (measured 2026-12-10: the three entries of
  1 beside hello-mvcfn's twelve, the five proxy entries, `--java-parameters`; no class
  standing in for anything; 15 requests): every answer is the JDK's byte for byte on the
  interpreter and the JVM jar, and in status, content type and body on the Worker module
  (node 24) and the component (`wasmtime serve`). What differs there is the transport's:
  header names in lower case, the component's `transfer-encoding: chunked` for a
  `Content-length`. The agent's file as written (87 reflection entries, 22 resources) answers
  the same (interpreter, Worker).
- **`@EnableWebMvc`** over an `AnnotationConfigWebApplicationContext` (`register` of the
  configuration, `@Configuration(proxyBeanMethods = false)`, and the controller): with the
  agent's file as written (174 reflection entries, the same five proxies; 87 without
  `@EnableWebMvc`) it stopped at `requestMappingHandlerMapping`'s parameter
  `@Qualifier("mvcApiVersionStrategy") @Nullable ApiVersionStrategy` (fixed: JSpecify's
  type-use `@Nullable` read, java-frontend.md "Annotations read where the program runs"),
  then at `getMethods()` of `FormatterRegistry` and `getMethod("close")` of
  `ResourceUrlProvider` (fixed: java-frontend.md "Reflection from reachability metadata"),
  then on the component and reactor legs at the resumable analysis (fixed: java-frontend.md
  "What a receiver may be"). The JDK run also reads `WebMvcConfigurationSupport.class` as a
  resource (the `@Bean` order, falling back to reflection) and `META-INF/spring.components`.
  - **Its metadata, by leaving each entry out** (2026-12-10): 21 entries beside the 20 of
    `Application`, each conditioned on `AnnotationConfigWebApplicationContext`: the
    constructors of the four processors the context registers by name, `DelegatingWebMvcConfiguration`'s
    constructor and `setConfigurers`, the 24 `@Bean` methods of `WebMvcConfigurationSupport`,
    and 15 classes Spring asks for by name alone. `Application`'s Worker is byte-identical
    with them (the source path aside).
  - **What stays outside**: component scanning (class files; through the AOT engine since
    2026-12-12, below); a proxied `@Configuration` with a `@Bean` method where no AOT output is
    on the source path -- CGLIB's own refusal in an image (`CGLIB runtime enhancement not
    supported on native image`, 2026-12-13), Spring's `Could not enhance configuration class`
    where a JDK answers `WebConfig$$SpringCGLIB$$0` (a full configuration without `@Bean`
    methods is not enhanced, on both). From the engine's class files it runs (2026-12-15,
    [java-frontend.md](java-frontend.md), "A class no source declares: its class file"):
    `WebConfig` is proxied since. Differs from the JDK
    without effect: a package-level `@NullMarked` of a library root's `package-info` is not
    read, so `Nullness.forMethodParameter` answers `UNSPECIFIED` where a JDK answers
    `NON_NULL`; Spring compares only with `NULLABLE`.
  - **Pinned by** `FetchSpecE2eTest#javaHttpServer`'s `rest-controller-webmvc` (`mains` of
    `rest-controller`, `profile: spring`): 91 tests (15 requests x six legs, native skipped
    without a binary) in 221 s. Under `-Drontolisp.binary` the native leg answers too, and
    the JVM leg's compile by the binary times out (the harness's 300 s): alone, two at once,
    229 s / 2.2 GB for `Application`, 294 s / 2.6 GB for `WebMvcApplication` (2026-12-10). CI
    runs no `spring` profile.
  - **Sizes** (raw / gzip -9, closed Worker): 6,373,675 / 1,836,815 against `Application`'s
    5,382,218 / 1,580,435 (+991,457 / +256,380) with both start-ups in the module; since the
    start-up runs where the program is compiled (startup-image.md, "Measured") 6,349,122 /
    1,829,037 against 5,119,668 / 1,562,929 -- `WebMvcApplication`'s is left to the module,
    which would be larger compressed (`-Drontolisp.startup-image=true`: 6,171,423 / 1,873,042,
    the first request 319-350 ms for 633-686). The component 15,272,575 / 3,550,721 against
    13,042,065 / 3,079,936. Compile: the Worker 116 s / 3.7 GB RSS, the component 154 s /
    4.3 GB (four at once on a loaded host). First request of an instance under node 24, six
    runs: 628-798 ms against `Application`'s 322-372 ms; later requests 2-19 ms.
- **Component scanning through Spring's AOT engine** (2026-12-12): `WebMvcApplication` is
  `@Configuration(proxyBeanMethods = false) @ComponentScan`, its `main` an
  `AotDetector.useGeneratedArtifacts()` if/else over a `GenericWebApplicationContext`
  (`AotApplicationContextInitializer.forInitializerClasses(..)`, else
  `AnnotatedBeanDefinitionReader.register`). The plugin's `process-aot` (`ProcessAotMojo`) runs
  `SpringAot.java` (a `ContextAotProcessor` over a `GenericApplicationContext`) by the JDK's
  source launcher on the project's class path: 1.0-1.6 s; a `GenericWebApplicationContext`
  gives the same output. Out: 10 sources (5 of `com.example`, 5 of Spring's configuration),
  metadata of 96 reflection and 13 resource entries, no proxy. A program here takes the
  native-image branch (java-frontend.md, "The native image's property").
  - **Still declared by hand** (2026-12-12, after the lookups through a helper and of a
    constant name in a computed class, java-frontend.md, "Reflection from reachability
    metadata"): `Jdk14Logger` (the 4 annotation proxies of both mains until 2026-12-13:
    java-frontend.md, "Proxies"), and `Application`'s own: the 11
    classes of `DispatcherServlet.properties` and the 2 resources, under `typeReached`
    `com.example.Application` (Spring MVC's configuration makes the strategies as beans).
    Since 2026-12-14 7 classes: the 4 handler adapters are not declared, `Application`'s
    context having one (the Worker -14,967 / -4,576 B).
    Gone: the 18 classes conditioned on `WebMvcConfigurationSupport` and the 7 bean classes
    among the shared ones (the AOT output keeps `setDestroyMethodNames("(inferred)")`: each
    `@Bean`'s class gets `getMethod("close")`, `"shutdown"`), the 3 handlers
    (`ClassUtils.getMethod(EmptyHandler.class, "handle")`). Metadata file 158 -> 104 -> 68
    lines; what `WebMvcApplication` reads, 5 entries.
  - **The lookups' cost** (closed Worker, raw / gzip -9, before -> after, 2026-12-12):
    `WebMvcApplication` 4,345,409 / 1,581,758 -> 4,309,856 / 1,572,815; `Application`
    3,482,902 / 1,287,377 -> 3,485,504 / 1,288,024 (+2,602 / +647); hello-mvcfn-spring
    3,197,334 / 1,176,465 -> 3,200,019 / 1,176,473 (+2,685 / +8). The growth is the census's
    arms in `%class-method%placed` (the classes declaring an asked name, most of them for
    `VfsUtils`' nine, and the 57 classes of the JDK's the library does not have); the Java
    examples and Workers of no such lookup byte-identical (12 modules). First request (node
    24, ms, before -> after): `WebMvcApplication` 270-311 -> 260-280, `Application` 199-213
    -> 187-240, hello-mvcfn-spring 137-167 -> 137-163; the compile 104 -> 104 s and 138 ->
    126 s: within the spread.
  - **Sizes** (closed Worker, raw / gzip -9): 4,345,510 / 1,581,752 against the register
    route's 4,226,512 / 1,504,738 (+118,998 / +77,014); the start-up image is the smaller (kept
    asked or not). First request (node 24): 303 ms against 536. Compile 124-130 s / 3.4-4.7 GB
    against 138-139 s / 5.1 GB; `mvn -Pwebmvc package` (component, default) 2 min 24 s, the
    next build 4.7 s, nothing compiled. Where the bytes are (probes on the tree before the
    property, raw): the `else` branch, compiled and never run, +198 KB (not compiled since
    `AotDetector.useGeneratedArtifacts()` is decided: java-frontend.md, "A `static final` the
    property decides"); Spring's binding hints of the controller's types (`HttpHeaders`'
    91 methods, `ProblemDetail`, `MediaType`, all their fields and constructors) +111 KB
    (measured again 2026-12-17, the 17 entries removed from the AOT metadata: closed Worker
    3,508,397 / 1,232,888 -> 3,390,657 / 1,204,048; `spring-boot-webmvc`'s Worker
    7,178,073 / 2,444,251 -> 7,061,262 / 2,415,002 with its 16: the same share; java-frontend.md,
    "Reflection from reachability metadata"); the
    shared repository's metadata for Spring 7.1.0, an untested version answered by `latest`,
    +349 KB (not used).
  - **The alternative, not taken**: the compiler running `aot.factories` registrars and
    proxying annotations itself still leaves the scan to read class files where the program
    runs; Spring's engine is the route native-image takes.
  - **JDK**: the same jar answers the 15 requests with and without `-Dspring.aot.enabled=true`.
  - **The JVM output**: the `%class-objects` vector (3,685 class objects) is one top-level
    form of 50.5 KB; appended to a chunk of 20.7 KB it took `_top$14` to 71,236 B. It starts a
    chunk of its own since (jvm-method-size-limits.md), the largest 51,474 B.
  - **Pinned by** `FetchSpecE2eTest#javaHttpServer`'s `rest-controller-webmvc` (`aotMains:
    [webmvc]`): 106 tests (15 requests x seven legs, `jdk-aot` among them; native skipped
    without a binary) in 212 s; the plugin's goal by
    `MavenBuildE2eTest#aSpringProgramBuildsFromWhatTheAotEngineGenerated` (71 s).
  - **Redeployed** (2026-12-12, the property's tree): `Application`'s module 3,482,902 /
    1,287,377, `wrangler deploy` 3,407.02 KiB / gzip 1,274.00 KiB, the 15 requests as the spec
    writes them; hello-mvcfn-spring 3,197,334 / 1,176,463, 3,128.14 / 1,164.73 KiB. The
    public URL refuses Python's default client (`error code: 1010`); a request naming
    another client is answered.
- **Sizes** (raw / gzip -9, 2026-12-10): the Worker module 5,431,923 / 1,588,799 against
  hello-mvcfn-spring's 5,237,054 / 1,543,463 (+194,869 / +45,336; within the Free plan's 3 MiB
  gzip), with the agent's file 5,419,297 / 1,587,927; the component 13,077,652 / 3,087,810;
  the JVM jar 5,058,858. The compile: the Worker 95-110 s / 2.8-3.3 GB RSS, the component
  145 s / 3.4 GB, the JVM jar 181 s / 4.7 GB (64 cores, three at once).
- **Start-up** (node 24): the first request of an instance 303-311 ms against
  hello-mvcfn-spring's 245-257; later requests 2-13 ms.
- **The editors' cost** (measured with hand-written classes standing in for the proxies, raw
  / gzip -9): the Worker module 5,328,204 / 1,556,857 without `java.beans` -> 5,413,495 /
  1,586,896 (+85,291 / +30,039); the first request 302-352 ms -> 308-354 ms (four runs
  each), no difference beyond the spread.
- **The example: `examples/java/rest-controller`** (2026-12-10; Worker
  `examples/cloudflare-workers/rest-controller`, doc `doc/*/java/spring-mvc.md`): the probe's
  bootstrap and metadata (hello-mvcfn's 12 + the three handlers + the five proxies), no
  `ConversionService`, names by `-parameters` alone. A Spring-only pom (no lite profile).
  Answers, 15 requests: the interpreter byte for byte the JDK's; the closed Worker module under
  node 24 and `wrangler dev`, status, content type and body.
  - **The `Map` bridge is tiny-json's `am.ik.json.spring.TinyJsonHttpMessageConverter`** (0.5.0; the example had it as its own class before): tiny-json reads a number
    losing no digit (`BigDecimal` for a fraction), the `Map` wants Jackson's untyped binding
    (`Integer`, `Long`, `BigInteger`, `Double`); the `Double` is parsed from `JsonNode.toString()`
    (the canonical text), so that path calls no `java.math`. **What `java.math` costs here:
    nothing** -- Spring already reaches it. Closed Worker, raw / gzip -9: Jackson's numbers
    5,426,037 / 1,589,082; `node.value()` (`BigDecimal` fractions) 5,425,125 / 1,588,752; no
    `BigInteger` branch 5,425,826 / 1,588,840. Trap: `-0.0` binds as `0.0` (the canonical text
    drops the sign of a zero; Jackson keeps it), on a JDK too.
  - **Sizes** (same tree): the Worker module 5,426,037 / 1,589,082 against hello-mvcfn-spring's
    5,237,054 / 1,543,453 (+188,983 / +45,629). The first request of an instance under node 24,
    six runs in turn on a loaded host: 412-502 ms against 354-463; later requests 2-25 ms.
  - **Deployed** (2026-12-10, rebuilt on a later tree: the module 5,384,138 / 1,580,886, under node
    24 the first request 350 ms): `wrangler deploy` 5,263.69 KiB / gzip 1,560.29 KiB
    (`rontolisp-rest-controller`); the 15 requests answer the JDK's status, content type and
    body. `wrangler tail`, 35 requests: a request that makes the instance 170-718 ms CPU
    (twelve; eight of them 170-352), a later one 1-16 ms. The deployed hello-mvcfn-spring the
    same hour (as last deployed, not rebuilt), 20 requests: 134-305 ms (nine), later 1-6 ms.
  - **With the start-up run where the program is compiled** (2026-12-10, startup-image.md):
    5,384,186 / 1,580,908 -> 5,119,668 / 1,562,929; the first request of a fresh node process
    262-282 ms wall / 607-649 ms process CPU against 346-389 / 904-1,006. Not redeployed: the
    deployed Worker is the module above.
  - **With every Java program's accessors, stores, static initializations and channel stores
    smaller** (2026-12-10; defstruct.md, "An instance's construction and stores"):
    5,119,628 / 1,562,926 -> 4,317,655 / 1,381,352 with the start-up left to the module, as
    the weight of the forms then decided, the first request of a fresh node process
    255-299 -> 310-366 ms wall -- and 4,222,989 / 1,387,351 with the image asked for, which the
    Worker's `build.sh` does (243-282 ms; process CPU 686-747 ms against 682-757 before).
    Since 2026-12-11 the compiler keeps that module unasked, the smaller stored
    (startup-image.md, "The image": the size rule).
    `WebMvcApplication` 6,349,086 / 1,829,046 -> 5,092,001 / 1,610,035 (584-653 ms).
    **Deployed** with the image (`wrangler deploy` 4,129.76 KiB / gzip 1,373.36 KiB): the 15
    requests answer the JDK's status, content type and body; `wrangler tail`, 64 requests: a
    request that makes the instance 142-255 ms CPU (eleven; nine of them 142-190), a later one
    1-24 ms.
  - **Compile**: the closed Worker 132 s / 3.3 GB RSS (64 cores, beside another compile); a
    `--no-wasi --optimize` reactor on 4 cores (`taskset`) 141 s / 6.05 GB. **Not in
    `examples.yaml`**, as hello-mvcfn-spring is not: the examples job's 240 s a process, two at
    a time on 16 GB, runners up to 1.4x slower.
  - **Pinned by** `FetchSpecE2eTest#javaHttpServer`'s `rest-controller`, `profile: spring` (one
    program served under the profile alone): 91 tests (15 requests x six legs, native skipped
    without a binary) in 198 s, every leg at once on 64 cores. The pom's
    `maven.compiler.parameters` (`ExampleProject.parameters`) gives every leg
    `--java-parameters` and the JDK leg javac's `-parameters`, compiling the program's files:
    the source launcher keeps no names (`getName()` is `arg0`).

## What it is

The surface is the module's `README.md`. Behind it:

- **Path variables reach the request only when a whole route matches**
  (`RequestPredicates.VariablePredicate`: `match` answers them, `test` hands them over). A
  `path(..)` nest hands its routes a `NestedRequest`; the handler gets the variables as the
  attribute `RouterFunctions.URI_TEMPLATE_VARIABLES_ATTRIBUTE`.
- **`RoutePattern`** was read off Spring's `PathPattern` (18 patterns x 24 paths,
  `matchAndExtract`, `matchStartOfPath`): segments compared decoded, without path
  parameters; the empty pattern matches the empty path and `/`; `*` and a variable match no
  empty segment except the one after a trailing slash (a whole `{name}` not that one
  either); a variable among other text takes as much as lets the rest match; `{*rest}` is
  the decoded rest. Refused when the route is made: `{name:regex}` (it would put the regex
  engine in every program), `**` and `{*name}` anywhere but last (as Spring 7).
- **A response is written as Spring writes it**: a 200 to a GET/HEAD naming the entity tag
  in `If-None-Match` is a 304 (`*` is no match; `If-Match` and dates not read); the first
  converter writing the body's class as the `Content-Type` (no `Accept` negotiation:
  WebMvc.fn has none), else `HttpMediaTypeNotAcceptableException`.
  `ServletServerHttpResponse`'s flush is no flush, so a body inside the container's buffer
  goes with its length (Spring 7.1: `spring.http.response.flush.enabled` off).
- **`DispatcherServlet`** maps the exceptions to statuses as Spring does, through the
  context's `HandlerExceptionResolver`s (else `ResponseStatusExceptionResolver` then
  `DefaultHandlerExceptionResolver`) and runs a handler through its `HandlerAdapter`s (else
  `HandlerFunctionAdapter`); the default converters are `byte[]` and `String` (Spring's form
  converter is not there).
- **`JacksonJsonHttpMessageConverter` is no Jackson**: measured against Jackson 3.1 for
  escapes, numbers, `null`, enums, map keys, the narrowest of `Integer`/`Long`/`Double`
  read. An integer past a `long` is refused where Jackson reads a `BigInteger` (it would
  put `java.math` in every program reading JSON).
- **Cookies**: a program naming none never names the Servlet API's `Cookie`; the method
  reference that hands cookies to the response is made only by `cookie(..)`/`cookies(..)`.

## Beside Spring Framework: `ConformanceTest`

One application (`webmvc-fn-lite/src/test/resources/conformance/`, every member of the
surface, ~80 routes) is compiled by `javax.tools` against Spring Framework 7.1.0 + Jackson
3.1.7 and against the module, each started on embedded Tomcat 11.0.27 in its own JVM (class
paths cut from `surefire.test.class.path`); ~190 requests, every answer compared (a 500's
page holds a stack trace: status only).

- **One row differs, by decision** (`DIFFERENT`): a nested path under a servlet mapped to a
  prefix (`/sub/*`) is a 500 on Spring 7.1 (`ServletRequestPathUtils`), answered here.
- Not compared: `TRACE` (Tomcat answers 405 itself), the order of `pathVariables()` (a
  `HashMap`'s there), the default converters' number.
- `OwnConverter` (an `AbstractHttpMessageConverter` of the application's own): the
  `Accept` of a 415 lists the converters' types sorted by specificity, as Spring does
  (`DefaultServerRequest.bySpecificity`).

## Written for the compiler

**A program pays for what it reaches, and on wasm for every function a thread can be
suspended in, twice** ([java-frontend.md](java-frontend.md), "Resumable bodies").
`-Drontolisp.java.resumable=FILE` shows what made each function resumable. Four rules took
the example from 546 of 1,777 resumable functions (1,616,684 B) to 65 (1,180,408 B); since
l34 the analysis itself keeps the first, third and fourth out (the example: 16 of 1,787;
[java-frontend.md](java-frontend.md), "What made functions resumable that cannot suspend"),
and the module keeps the shapes:

- **A class whose initializer may throw is initialized lazily, and its static calls, `new`
  and static reads are then synchronization actions "by name"**: a loop around one takes a
  turn. `MediaType`'s twelve constants are made by a private constructor that validates
  nothing, so the class is eager (alone: 521 -> 179).
- **`equals`, `hashCode`, `toString` and `Map` methods reach every caller of the universal
  dispatchers** (`%hash`, `%equals`, `%string`, `Map.get%v` ..): one resumable
  `HttpHeaders.hashCode()` made `HashMap.get` resumable program-wide. So no class here that
  is a `Map` or is hashed walks an `Enumeration` or calls a lazy class, and fields are of
  their exact class (`LinkedHashMap`), called by name.
- **A loop whose test asks an `Enumeration` or an `Iterator` by hand takes a turn** in any
  program holding a `ConcurrentHashMap` (an enhanced `for` is exempt): the Servlet API's
  enumerations are walked recursively (`drain`, `collect`).
- **`Collections.emptyMap()`/`singletonMap()` bring `AbstractMap.remove`**, such a loop,
  into `Map.remove%v`.

`URI.toASCIIString()` is not called: `HttpHeaders.setLocation` writes it without the
normalization that would bring its tables. What stays resumable is the container's dispatch
and `DispatcherServlet.service` down to the handler.

## Sizes and where the bytes go (2026-11-22, wasmtime 51.0.0)

- **The hello world is 1,101,485 B as a component, 118,282 B (12%) over a servlet's**;
  a fifth of what Spring's own `function` package would need at least, a tenth of the
  whole application's.
- **`java.math` costs ~80 KB** (httpbin: 739,881 B with it, 659,088 without; `BigDecimal`
  pulls `BigInteger` in). tiny-json 0.4.1 therefore keeps a number no `long` holds, or one
  with a fraction or exponent, as its text (`NumberText`) and converts only in
  `value()`/`asNumber()`/`asBigInteger()`/`asDecimal()`. **A class only an `instanceof` or a
  signature names costs nothing** (byte-identical). **A program calling `value()` links
  `java.math` again**: read `isString()`/`asString()`.
- tiny-json 0.2.0's `Character.isLetter`/`isWhitespace` brought the regex engine's Unicode
  tables (~11 KB of code and data); 0.2.2 on lexes with ASCII tests.
- On tiny-json 0.4.1, component / `--native`: httpbin 664,911 / 9,469,112; mvcfn
  1,212,254 / 14,388,024; the guestbook 1,218,217 / 14,693,168.
- **tiny-json 0.5.0, whose own `TinyJsonHttpMessageConverter` the examples use** (2026-12-14,
  component raw / gzip -9; the sources jar also holds `am.ik.json.yavi`, which no compile of
  these examples reaches -- the warnings are the same): httpbin 483,490 / 158,516, the
  guestbook 844,575 / 266,351, shiori 2,492,654 / 721,969 (all three byte-for-byte the size
  they had); the rest-controller Worker 3,226,346 / 1,226,891 -> 3,225,943 / 1,226,049;
  mvcfn 745,972 / 234,955 -> 753,622 / 239,270 (+7,650 / +4,315) and its spring variant
  11,658,764 / 2,781,170 -> 11,664,847 / 2,782,684. Measuring `mapAndList` (2026-12-16,
  component raw / gzip -9, compiler before the instance-field fold): a copy of the converter
  whose reads are replaced by `false` was 749,513 / 200,961 against 749,766 / 201,023 (the
  field's branches are 253 / 62 B), and deleting the `Map`/`List` branches of `supports` and
  `canRead` outright was 751,215 / 199,981 (raw grew as data packing changed): the growth
  was not the field's branches -- `plain` and `node` read a `Map` or `List` whatever the
  flag. With the fold mvcfn is 748,410 / 200,752 (-1,356 / -271).

## The example and its tests

`examples/java/mvcfn/`: `com.example.Routing`, `com.example.Application` (registers the
`DispatcherServlet` with servlet-httpserver's builder, no discovery) and
tiny-json's `TinyJsonHttpMessageConverter(false)` (no `Map`/`List`), over a task list. **The package starts in the
example's own directory**: under a shared source tree the guestbook's annotated servlets
were found by discovery and answered `GET /` -- what a JDK does with two applications in
one classes directory, so no switch narrows discovery
([servlet-httpserver.md](servlet-httpserver.md), "Discovery"). Every example using a library
is a Maven project with its own `src/main/java` ([jvm-export.md](jvm-export.md), "The
plugin's `wasm` goal"). `examples/java/hello-mvcfn` is also a Cloudflare Worker, unchanged
(`examples/cloudflare-workers/hello-mvcfn-one-source/`); `mvcfn` and `hello-mvcfn` answer on
the `reactor` leg as on the others (`.kb/java-frontend.md`, "A server as a reactor").

- **Pinned by** `FetchSpecE2eTest#javaHttpServer`, program `mvcfn`: the JDK (javac over the
  two modules' sources) and the four legs answer the same requests; compile legs in
  `examples.yaml`.
- User doc: `doc/*/java/webmvc-fn.md`; the module's `README.md`; the example's.
- **`examples/java/shiori`**: HTML pages (jmustache, `StringHttpMessageConverter`), a form
  read by a YAVI schema. Its cookies are header fields, never `cookie(..)`, which would name
  the Servlet API's `Cookie`. Pinned on the four targets by `ClPostgresE2eTest`
  ([jdbc-postgresql.md](jdbc-postgresql.md), "In a served program").

## JSpecify and NullAway (l55, 2026-11-23)

Every package is `@NullMarked`; NullAway runs on the main compile, `-Werror`, as
servlet-httpserver's ([servlet-httpserver.md](servlet-httpserver.md), "The builder");
jspecify is `provided`.

- **The nullness of each member is Spring Framework 7.1's**, read from its sources jars, not
  only what NullAway asked (`MultiValueMap<K, V extends @Nullable Object>`,
  `header(String, @Nullable String...)` ..). A member never null here keeps Spring's
  non-null.
- One `@SuppressWarnings("NullAway")`: the JSON converter's `readInternal`, Spring's
  non-null `T`, reads the document `null` as null, as Jackson does.
- **Pinned by** `ConformanceTest` and `FetchSpecE2eTest#javaHttpServer`'s `mvcfn`; the
  nullness forms (`V extends @Nullable Object`, `List<@Nullable Object>`,
  `@Nullable String...`) compile on every leg.

## Provenance

The module's 50 files carry the header rule 5 of
[java-frontend-provenance.md](java-frontend-provenance.md) asks of a port and are listed
under "Spring Framework" in `THIRD-PARTY-NOTICES.txt` (`ThirdPartyNoticesTest`): names,
signatures and behaviour are Spring Framework's, the text is not. Its jar carries
`META-INF/NOTICE` with Spring Framework's notice and `META-INF/LICENSE`. The root `NOTICE`
is unchanged: neither the rontolisp jar nor a program compiled without the module holds it.
The behaviour was learned from Spring Framework's sources (Apache-2.0) and from running
it; the enum of statuses and the names of the header fields were printed from its classes
by reflection.
