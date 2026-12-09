# The Spring Worker toward the lite one's size: what a closed program reaches

Difficulty: High

Goal: `examples/cloudflare-workers/hello-mvcfn-spring` (Spring Framework's own spring-webmvc
7.1.0) close to the lite hello world's Worker module (`hello-mvcfn-one-source`, 557,823 B).
The answers stay those of a JDK (the served corpus's requests); a program an assumption does
not hold for is refused at compile time or fails by name at run time, never answers
differently.

Measured 2026-12-09: the Worker module (`--optimize=closed`) 5,578,466 B / gzip -9 1,580,460
(code 3,440,499 in 21,656 functions, data 2,044,384 in 1,995 segments), 10.2x the lite one's
(548,985 / 177,806); 5,414,547 / 1,556,128 with the class objects' tests read off the table
(3 below, done). Done: one thread, the envelope's head, the ladders' ids and the spread
dispatcher (`.kb/webmvc-fn-lite.md`, `.kb/optimize-dead-code-elimination.md`); no pre-grown heap
on a closed `--no-wasi` module (`.kb/wasm-gc-heap-pregrow.md`), deployed: a request that makes
the instance 144-387 ms CPU (nine), a later one 1-11 ms.

**The start-up image and its fold are built and off** (`.kb/startup-image.md`,
`-Drontolisp.startup-image=true`). The image is bytes and the program's literals (the start-up's
heap after `main` 5,776,159 B, gzip -9 1,637,033, against the digits' 5,997,764); the clock answers
the build machine's time, so the example's `DispatcherServlet` (`loadOnStartup(1)` since
2026-12-08) is initialized at the build (18,570 objects, 135,647 bytes). The fold
(`eval/StartupFold`) turns an `if` arm no run takes over the frozen heap into a trap, cuts what
follows a form that never returns, drops a function of the Java program no reached code calls and
a global no kept code reads. Measured 2026-12-08: the module 5,657,234 B / gzip -9 1,615,705
against 5,664,817 / 1,595,673 without the image -- code -127 KB, the image's data +127 KB; the
first request 230-262 ms wall (250-306), process CPU 711-782 ms (544-602, V8's background
threads). Not smaller in gzip: not on by default. The analysis reaches 18,788 of 20,040 functions
in 37 s.

Left, in order; measure first and rewrite this plan if the measurement says otherwise:

1. **The fold's precision** -- what the image is for. It reaches 94% of the functions because
   the flows through shared library methods join every caller's values
   (`ThreadPerTaskExecutor.execute`'s lambda captures every `Runnable` handed to any executor,
   `ArrayList.remove`'s argument every object any list removes, so `Runnable.run()%v` and
   `%equals` reach every implementation, and with them CGLIB, ASM and SpEL;
   `.kb/startup-image.md`, "Measured"). Measured not to help (2026-12-08, 18,788 reached
   before): each function of at most 400 conses walked once per calling place and each closure
   once per maker, 18,620 in 118 s; each method walked once per heap object it is called on and
   its closures kept apart, 18,788 (unchanged); the heap's closures not walked as called by
   anything (unsound, a measurement), 18,541. Counted (a probe, not kept): 6,152 dispatch sites
   see a receiver of anything, 4,075 of them a parameter's, and the fields read as anything
   include every `logger` (`LogFactory.getLog`'s answer passes through `Hashtable` caches). The
   instances made after the start-up share their slots by class, so a cache of the heap written
   after the start-up (a new `HashMap.Node`) mixes every map's values into anything. Next: an
   allocation qualified by the heap object whose method made it (one level of object
   sensitivity), with methods walked once per heap receiver. Bound: a perfect flow over the
   heap leaves 1.94 MB of code; the fold is at 3.37 MB.
2. **The image's bytes** (133,570 for 18,218 objects; they compress less than the code they
   replace): a slot no kept code reads by name needs no value, and what only such slots hold no
   object -- sound only by the kept forms' names, as the globals are left out; the class objects'
   instance tests (2,815 closures of the heap, a lambda each) are 3 below.
3. **The class objects' instance tests as data**: done 2026-12-09 (`.kb/java-frontend.md`, "A
   class as a value": the object of a class whose instances are structures alone holds none
   where the table of the classes by tag is made); the tests left are the interfaces' of
   lambdas, arrays and intrinsic classes.
4. **The data**, 2.06 MB in 2,735 segments: the reflection tables' texts ~615 KB, reached as
   `getDeclaredMethods` is; the class objects' names (2,923 literals, 154 KB of text, one text
   by place with a package index each, some -75 KB). The zones (~127 KB), MIME types (27 KB) and
   Unicode tables (~50 KB) follow 1.
5. **`closed` where the threads keep their scheduler**: `--host-timer`, `--host-sockets`,
   `--component`, `--native` take `closed` as `size`. The common pool's idle workers and
   `...Async` under one thread are `.todo/o07-closed-async-work-in-a-request-handler.md`'s.
6. **Turning the image on** at `closed`, once the module is smaller raw and gzip -9 and the first
   request's CPU is not worse: `FetchSpecE2eTest#javaHttpServer`'s `closed` leg runs with it;
   `doc/*/compiling` and `.kb/startup-image.md`, "The run", say so.

Constraints: provenance rules of `.kb/java-frontend-provenance.md`. Outputs without the level
change only where a lever is a pure size win; record each lever's bytes (raw and gzip -9, the
Worker module) and the first-request CPU in `.kb/webmvc-fn-lite.md`; redeploy only the Worker
`rontolisp-hello-mvcfn-spring` when it is smaller.
