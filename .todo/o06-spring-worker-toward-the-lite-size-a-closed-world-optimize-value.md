# The Spring Worker toward the lite one's size: what a closed program reaches

Difficulty: High

Goal: `examples/cloudflare-workers/hello-mvcfn-spring` (Spring Framework's own spring-webmvc
7.1.0) close to the lite hello world's Worker module (`hello-mvcfn-one-source`, 557,823 B).
The answers stay those of a JDK (the served corpus's requests); a program an assumption does
not hold for is refused at compile time or fails by name at run time, never answers
differently.

Measured 2026-12-08 (`.kb/webmvc-fn-lite.md`, "Spring Framework itself, compiled"): the
Worker module (`--optimize=closed`) 5,664,416 B / gzip -9 1,595,690, 10.2x the lite one's
(6,046,096 / 1,609,291 at the round's start). Done this round: the ladders' funcIds in two
digits (-225 KB) and the spread dispatcher handing a short list to a per-arity one (-156 KB),
`.kb/optimize-dead-code-elimination.md`; deployed, a request making the instance 221-386 ms
CPU. Of the code (3,847,256 B at the start), 1,290,694 B runs.

Left, each sized on that module; measure first and rewrite this plan if the measurement says
otherwise:

1. **Branches over a frozen heap** -- the one lever measured to go far. With start-up at build
   time and every dispatch followed only to what the later requests run (a perfect flow over
   that heap), the code is still 1.94 MB, 1.37 MB of it never run: direct calls on branches
   not taken over state the heap would freeze (a logger's level, an empty cache, a bean
   definition's flags); an RTA over the heap alone leaves 3.50 MB. Run the static
   initializers, `main` and the servlet's `init` where the program is compiled, emit the heap
   they leave (what must not be frozen: time, random, identity hashes, lambdas and `Class`
   objects in it, weak references, thread locals), then fold the branches that read frozen
   state. Its first value is the first request's CPU (221-386 ms deployed).
2. **What a funcall and a receiver may be**: a 0-CFA (a prototype, `.kb/webmvc-fn-lite.md`, "A
   whole-program 0-CFA, measured") reaches ASM, CGLIB and the zone tables whole; SpEL
   (138 KB) is undecided -- the prototype missed the request's path (the serving closure
   passes through an operator it does not model). Worth building as 1's seed (the heap's
   objects as what a value may be), not alone. The class objects' instance tests are a
   lambda each (2,798; their bodies 44 KB and `_dispatch_1`'s pages some 55 KB): a test of
   the class's tags read as data would leave no lambda.
3. **The data**, 2.06 MB in 2,735 segments: the reflection tables' texts ~615 KB (declared
   methods 246 KB, class members 153 KB, constructors 55 KB, array-of 40 KB, the JDK's named
   methods 38 KB and generics 33 KB, class records 30 KB), reached as `getDeclaredMethods` is
   (an `OPTIONS` request runs `HttpServlet.getAllDeclaredMethods`); a dictionary of their
   words was rejected (`.kb/java-frontend.md`: -132 KB raw for +13 KB gzip, spring-di larger,
   the LZ4 pack had the repetition). The class objects' names: 2,923 literals, 154 KB of text
   (585 of them also literals elsewhere), each a global and its start: one text by place
   with a package index each, some -75 KB. The zones (~127 KB), MIME types (27 KB) and Unicode
   tables (~50 KB) follow 1.
4. **`closed` where the threads keep their scheduler**: `--host-timer`, `--host-sockets`,
   `--component`, `--native` take `closed` as `size`. The common pool's idle workers keep
   `CompletableFuture`'s `...Async` methods refused under one thread (a keep-alive of 0 there,
   a legal pool, would let them run).

Constraints: provenance rules of `.kb/java-frontend-provenance.md`. Outputs without the level
change only where a lever is a pure size win; record each lever's bytes (raw and gzip -9, the
Worker module) and the first-request CPU in `.kb/webmvc-fn-lite.md`; redeploy only the Worker
`rontolisp-hello-mvcfn-spring` when it is smaller.
