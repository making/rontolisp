# The Spring Worker toward the lite one's size: what a closed program reaches

Difficulty: High

Goal: `examples/cloudflare-workers/hello-mvcfn-spring` (Spring Framework's own spring-webmvc
7.1.0) close to the lite hello world's Worker module (`hello-mvcfn-one-source`, 581,008 B).
The answers stay those of a JDK (the served corpus's requests); a program an assumption does
not hold for is refused at compile time or fails by name at run time, never answers
differently.

Measured 2026-12-08 (`.kb/webmvc-fn-lite.md`, "Spring Framework itself, compiled"): the
Worker module (`--optimize=closed`) 6,046,096 B / gzip -9 1,609,291, 10.4x the lite one's;
14,527,293 / 2,943,586 on 2026-12-07. Done: one thread under `--optimize=closed`
(`.kb/java-frontend.md`, "One thread": 13,645,166 -> 7,954,218), the reactor envelope's head
without json-stringify's instance arm (`.kb/json.md`: -1.9 MB at every level). Of its code,
3,847,256 B in 22,684 functions, the requests after the first run 571,897 B (14.9%), start-up
alone 718,797 (18.7%), never run 2,556,562 (66.5%); data 2,076,591 B, globals 71,204.

Left, each sized on that module; measure first and rewrite this plan if the measurement says
otherwise:

1. **What a funcall and a receiver may be**: the 2.56 MB never run stays reachable because a
   funcall goes through dispatch ladders that call every function taken as a value (the
   module has no `ref.func`; not following the ladders, the module's roots reach 520 of its
   22,684 functions) and a dispatcher reads every arm of a class made anywhere. Measure
   first what closures as function references (`ref.func`, `call_ref`) would leave: a
   lambda then reachable where it is made (`i32.const K ... struct.new` of the closure type,
   K >> 8 the ladder's slot), which needs the slot-to-function map from the compiler. Never
   run, by package: Spring's ASM 167 KB, SpEL ~140 KB, CGLIB ~75 KB, `beans.factory.support` 61 KB,
   `web.util` 71 KB; `java.util` 121 KB; `_dispatch_page_*` 191 KB and two ladders 77 KB;
   `%jdk-methods%*` 54 KB, `%class-generic%placed` 29 KB. A closed-world flow (what
   `JavaResumable.Flow` finds of values, program-wide) would let the lowering and the
   ladders keep the arms a value can reach. o03's item 3 is the same question for spring-di.
2. **The data**, 2.08 MB in 2,735 segments: one segment of 576,987 B is the reflection
   tables' member texts (every method's signature, `write(org.springframework.expression.
   EvaluationContext,Object,Object,Object)` and the rest), two of the run time's strings
   334,229 and 229,041 B. Which classes need their members' texts at request time, and which
   only at start-up or never, decides the first; the strings follow 1. Not packed under
   `--no-wasi` (`WasmLispCompiler.packsData`: a Worker's limit counts gzip, which a packed
   segment grows); on spring-di the pack took -1.08 MB raw for +38 KB gzip, and this module
   is far inside the 3 MiB gzip limit.
3. **Start-up at build time** (the plan's lever 3): measured 2026-12-08 it is no size lever
   while the dispatch is as in 1 -- `_initialize` alone reached 339 KB of code (6%), the rest of
   the start-up's stays reachable from the requests. Its value is the first request's CPU
   (270-330 ms deployed): run the static initializers and the servlet's `init` where the
   program is compiled and emit the heap they leave (time, random, identity hashes, lambdas
   and `Class` objects in it, weak references, thread locals: what must not be frozen).
4. **`closed` where the threads keep their scheduler**: `--host-timer`, `--host-sockets`,
   `--component`, `--native` take `closed` as `size`. The common pool's idle workers keep
   `CompletableFuture`'s `...Async` methods refused under one thread (a keep-alive of 0 there,
   a legal pool, would let them run).

Constraints: provenance rules of `.kb/java-frontend-provenance.md`. Outputs without the level
change only where a lever is a pure size win; record each lever's bytes (raw and gzip -9, the
Worker module) and the first-request CPU in `.kb/webmvc-fn-lite.md`; redeploy only the Worker
`rontolisp-hello-mvcfn-spring` when it is smaller.
