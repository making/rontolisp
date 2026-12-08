# The Spring Worker toward the lite one's size: what a closed program reaches

Difficulty: High

Goal: `examples/cloudflare-workers/hello-mvcfn-spring` (Spring Framework's own spring-webmvc
7.1.0) close to the lite hello world's Worker module (`hello-mvcfn-one-source`, 557,823 B).
The answers stay those of a JDK (the served corpus's requests); a program an assumption does
not hold for is refused at compile time or fails by name at run time, never answers
differently.

Measured 2026-12-08: the Worker module (`--optimize=closed`) 5,664,407 B / gzip -9 1,595,682,
10.2x the lite one's. Done: one thread, the envelope's head, the ladders' ids and the spread
dispatcher (`.kb/webmvc-fn-lite.md`, `.kb/optimize-dead-code-elimination.md`); no pre-grown heap
on a closed `--no-wasi` module (`.kb/wasm-gc-heap-pregrow.md`), deployed: a request that makes
the instance 144-387 ms CPU (nine), a later one 1-11 ms.

**The start-up run where the program is compiled is built and off** (`.kb/startup-image.md`,
`-Drontolisp.startup-image=true`): the top-level forms, the static initialization and `main`
run in the interpreter at the end of the front end, and the module starts from the heap they
left (13,721 objects, 2,995 globals), answering the ten requests as before. It does not pay
alone: the module 5,664,407 -> 5,997,310 B (gzip -9 1,687,881; data +305 KB, the digits and
the strings' text; code +33 KB, `main`'s code being reached from the requests anyway), and the
instantiation 124-126 -> 225-240 ms under node (the decoder 47 ms, V8 compiling the 121 KB
top-level function that holds the makers and the 2,995 assignments).

Left, in order; measure first and rewrite this plan if the measurement says otherwise:

1. **Fold what the frozen heap holds** -- the lever the image is for. With the image, every
   function runs after the start-up, so a global or a field no later code writes (a `%done`
   flag, a logger's level, a bean definition's flags, an empty cache's size) is a constant: fold
   its reads, then the branches on them, then what only they reached (the bound: a perfect flow
   over that heap leaves 1.94 MB of code, 1.37 MB of it on branches not taken; an RTA over the
   heap alone 3.50 MB, `.kb/webmvc-fn-lite.md`). Before turning the image on:
   - make it cheap: the digits as a packed `(unsigned-byte 8)` literal (`char` of the text is
     6 ms, `subseq` and its string conversion 26), the makers and the assignments in pieces V8
     compiles one at a time, a string referenced once as its global's literal;
   - time, decided 2026-12-08 by the user: the clock is no longer a barrier. The build answers
     `%nano-time`/`%unix-nano-time` from the build machine's epoch clock (the `--no-wasi` clock's
     own unit). Later readings stay consistent with it; the instance's log shows the build's time
     for what start-up logged. This moves `DispatcherServlet`'s initialization
     (`loadOnStartup(1)` in `HelloMvcfn.java`, 62 ms of the first request) into the build.
     Update .kb/startup-image.md, "The run", and the docs when the image is turned on.
2. **What a funcall and a receiver may be**: a 0-CFA (a prototype, `.kb/webmvc-fn-lite.md`, "A
   whole-program 0-CFA, measured") reaches ASM, CGLIB and the zone tables whole; SpEL (138 KB)
   is undecided -- the prototype missed the request's path. Worth building as 1's seed (the
   heap's objects as what a value may be), not alone. The class objects' instance tests are a
   lambda each (2,798; their bodies 44 KB and `_dispatch_1`'s pages some 55 KB): a test of the
   class's tags read as data would leave no lambda.
3. **The data**, 2.06 MB in 2,735 segments: the reflection tables' texts ~615 KB, reached as
   `getDeclaredMethods` is; the class objects' names (2,923 literals, 154 KB of text, one text
   by place with a package index each, some -75 KB). The zones (~127 KB), MIME types (27 KB) and
   Unicode tables (~50 KB) follow 1.
4. **`closed` where the threads keep their scheduler**: `--host-timer`, `--host-sockets`,
   `--component`, `--native` take `closed` as `size`. The common pool's idle workers and
   `...Async` under one thread are `.todo/o07-closed-async-work-in-a-request-handler.md`'s.

Constraints: provenance rules of `.kb/java-frontend-provenance.md`. Outputs without the level
change only where a lever is a pure size win; record each lever's bytes (raw and gzip -9, the
Worker module) and the first-request CPU in `.kb/webmvc-fn-lite.md`; redeploy only the Worker
`rontolisp-hello-mvcfn-spring` when it is smaller.
