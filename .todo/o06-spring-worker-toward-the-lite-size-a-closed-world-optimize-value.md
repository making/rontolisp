# The Spring Worker toward the lite one's size: a closed-world `--optimize` value

Difficulty: High

Goal: `examples/cloudflare-workers/hello-mvcfn-spring` (Spring Framework's own spring-webmvc
7.1.0) close to the lite hello world's Worker module, by a new `--optimize` value whose passes
may assume what a Worker program is: one thread, a known entry, start-up done once. The
answers stay those of a JDK (the served corpus's requests); a program the assumption does not
hold for is refused at compile time or fails loudly at run time, never answers differently.

Measured 2026-12-07 (`.kb/webmvc-fn-lite.md`, "Spring Framework itself, compiled"): the
Spring Worker module 14,527,293 B / gzip -9 2,943,586; the lite one 827,105 (17.6x). Code
12.19 MB in 30,468 functions, resume bodies 5.65 MB of it (8,744 of 23,192 functions
resumable); data 2.14 MB, the reflection tables' member texts 576 KB of it. The same compile
with every function plain: 8,661,256 / 1,924,792. The first request of an instance 305-364 ms
CPU deployed: start-up (context refresh, annotation scans, reflection) runs on it.

Levers, in order; measure each first and rewrite this plan if the measurement says otherwise:

1. **One thread**: under the new value `Thread.start` (and what reaches it: executors, timers)
   is refused, so no lock is ever contended and no thread-induced suspension exists; only the
   host's own awaits (fetch, a served body) stay resumable. Expected: toward the all-plain
   8.66 MB. Decide the refusal's form (compile-time error where a start is reached from the
   entry vs. a thrown error where it is only reachable through dispatch) by what Spring's
   hello world reaches. This is the Worker-only shortcut beside
   `.todo/o05-java-threads-on-a-js-hosts-own-stacks-jspi.md`, which stays for programs that
   do start threads.
2. **Measure the split before building lever 3**: which functions run only during start-up
   (static initializers, the servlet's `init`, the context refresh) and which a request
   reaches after it; the bytes of each set and of the reflection data the request path still
   reads. This number decides whether lever 3 is worth its size.
3. **Start-up at build time**: run the static initializers and the served program's
   initialization (through `init` of the servlet) at compile time, and emit the object graph
   it leaves as the module's initial heap (wasm-GC constants built at instantiation, as quoted
   data is: `.kb/quoted-data.md`); tree-shake from the request entry plus what that heap
   references. What the design has to answer: values that must not be frozen (time, random,
   environment, identity hashes keyed into hash tables), lambdas and method handles in the
   heap, `Class`/`Method` objects held by Spring's caches (they pull reflection data back),
   weak and soft references, thread locals, and which backends get it (the JVM output may stay
   as it is).

Constraints: provenance rules of `.kb/java-frontend-provenance.md` (Spring's behavior from its
sources and probes; no JDK internals). The other targets' outputs do not change unless the new
value is passed. Record each lever's bytes (raw and gzip -9, the Worker module and the
component) and the first-request CPU under node in `.kb/webmvc-fn-lite.md`; redeploy only the
Worker `rontolisp-hello-mvcfn-spring` when it is smaller.
