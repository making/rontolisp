# The Spring Worker toward the lite one's size: what a closed program reaches

Difficulty: High

Goal: `examples/cloudflare-workers/hello-mvcfn-spring` (Spring Framework's own spring-webmvc
7.1.0) close to the lite hello world's Worker module (`hello-mvcfn-one-source`, 531,980 B).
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
in 37 s. Measured 2026-12-09 with 3 and 4's names: 5,568,846 / 1,605,968 against 5,319,809 /
1,534,754 without (+249,037 / +71,214; code -86,359, data +343,604): the image freezes what
start-up made of the texts -- 2,237 of the class objects' names are literals again (127,514 B)
-- so the levers on the class objects made where first asked for shrank the module without
the image only.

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
   instance tests (2,815 closures of the heap, a lambda each) are 3 below. A value start-up makes
   of a text alone (the class objects' names vector: 2,237 literals, 127 KB) is smaller made
   again from the text where the module starts.
3. **The class objects' instance tests as data**: done 2026-12-09 (`.kb/java-frontend.md`, "A
   class as a value": the object of a class whose instances are structures alone holds none
   where the table of the classes by tag is made); the tests left are the interfaces' of
   lambdas, arrays and intrinsic classes.
4. **The data**, 1.80 MB in 2,037 segments (2026-12-09): done, `.kb/java-frontend.md`: the class
   objects' names one text ("A class as a value", -94,738 / -21,374), the constructor lines'
   package and top-level class short ("The constructors are texts too", -38,248 / -1,953);
   `.kb/instance-syntax.md` and `.kb/symbol-runtime-api.md`: the layout records and the intern
   rows packed where the data is not (-137,779 / -20,324: records -59.8 KB, rows -73 KB, code
   -1.1 KB). Measured, left -- each a raw lever of 1% or less, and a text written shorter that
   gzip had already shortened grows the gzip (the rejected table of words, same file):
   - The intern rows themselves (`buildInternBlob`): 18,425 rows (74 KB packed), one for every
     string the module holds, because the Worker interns at run time (`usesIntern`): 11,418
     of them framed string values (a leading `"`), 346 upper-case names, the rest Java names
     and printer texts. `read` and `intern` look a token up by its own spelling, a computed
     `symbol-name` by its framed one (`framedEntries`, all a module without `intern` keeps), so
     where the module interns and computes no `symbol-name` the framed rows (45.7 KB) look
     droppable -- unless a symbol's name begins with a double quote (one entry serves both
     spellings). Unverified: read `_intern`'s callers first.
   - The literals (`WasmLiteralTable`): 10,869 globals, all `(mut eqref)`, read at 29,961
     places, 7,450 read once; a global and its start-up store are some 10 B a literal. Those
     read once as elements of one `$buckets` array: a read 7-9 B for 3, the store 2 B for 5,
     the global gone -- some -22 KB.
   - The reflection tables' texts (~600 KB, reached as `getDeclaredMethods` is):
     `%declared-methods%placed` 246 KB of method names (1,503 distinct lines of 2,922; sharing
     equal lines saves 15 KB, less its 8.8 KB of offsets), `%class-members%placed` 153 KB (348
     lines, near all distinct; its numbers decimal), `%array-of%placed` 40 KB. The zones
     (~127 KB: `ZoneNames`, `ZoneChanges`, reached as every step of a formatter is, through
     `Step.print%v` and `Step.parse%v`), MIME types (27 KB) and Unicode tables (~50 KB)
     follow 1.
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
