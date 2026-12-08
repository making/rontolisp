# Java threads on a JS host's own stacks (JSPI): no resumable bodies

Difficulty: High

On a host with JavaScript Promise Integration -- workerd unflagged, node 24, the browsers
(`.kb/wasm-import.md`, "Asynchronous hosts: JSPI") -- a Java thread can be a wasm stack of its
own instead of a body lowered twice: `Thread.start` hands the host an entry it calls through
`WebAssembly.promising`, and a thread that cannot go on (a monitor held, `wait`, `sleep`, a
`ReentrantLock`, a reply) calls a `WebAssembly.Suspending` import the host resolves when it may
go on. No function of such a target is resumable, and `JavaResumable` does not run.

**Deferred (2026-12-08): not made while no program a JS host is to run needs it.** Such a
module is `--optimize=closed`'s size (nothing lowered twice) plus the per-thread state saved at
every park, and closed already takes every Java Worker example but one. What only this would
shrink is what closed refuses, and none of that is a deployed program.

Measured 2026-12-08 (raw / gzip -9; `.kb/java-frontend.md`, "A thread suspended and resumed:
the two leads measured", and `.kb/webmvc-fn-lite.md`, "Spring Framework itself, compiled"):

- `examples/cloudflare-workers/hello-mvcfn-spring`'s module at closed (what `build.sh` ships)
  5,578,581 / 1,580,483; at `size` 10,901,300 / 2,602,229 (resume bodies 5,980,328 B in 6,160,
  69% of the code; 8,743 of 23,188 functions and lambdas resumable); at the default level
  12,785,003 / 3,007,931.
- The other Java Workers lose 1-3% to closed (`.todo/o11-java-worker-examples-at-closed.md`);
  `hello-jdbc` is `--host-sockets`, where closed is `size`: 631,146 B, resume bodies 34,054
  (`.todo/o06-spring-worker-toward-the-lite-size-a-closed-world-optimize-value.md`, item 5).
- What closed refuses, the module at `size` against closed (raw): java-spec's `Turns` 294,191 /
  192,527, `Handing` 536,963 / 342,688, `Sharing` 580,687 / 463,613, `Waits` 166,721 /
  142,677, `Timed` 242,878 / 216,415 (`--no-wasi --host-timer --host-output` against
  `--no-wasi --host-output`); the served `server` 638,871 / 598,760 and `servlet` 899,037 /
  824,748 (the reactor leg's flags, `--host-timer` against none); `peers` (`--host-sockets`)
  403,634, resume bodies 37,575.
- Spring's `ServerResponse.async` is refused at closed by servlet-httpserver's deadline thread,
  not by anything JSPI alone answers: with the deadlines on a pool it answers at closed
  (`.todo/o10-servlet-httpserver-async-deadlines-under-closed.md`).

Take it up when one of these has to run on a JS host:

- threads that hand work to one below them (java-spec's `Turns`, `Waits`, `Handing`,
  `Sharing`, `Timed`), or a library whose thread waits so (a `Cleaner` made by a factory);
- a wait across requests (`DeferredResult` set by another request, a long poll) -- on node, a
  long-lived host; on a Worker a request reaches any isolate, so no such program;
- sockets, if o06's item 5 does not make closed take `--host-sockets`;
- overlapping calls of an I/O-bound Java Worker, the gain that is no size: the glue's queue
  holds every request behind one request's fetch, KV or R2 wait.

What the design has to answer (unchanged; measure first):

1. **Re-entry**: a parked stack lets the host enter the module again (`.kb/wasm-import.md`,
   "The re-entry guard"): the dynamic specials, the handler and restart stacks, the arena's
   mark, the multiple-value channel and `%java-carrier` are per thread, saved where a thread
   parks and restored where it goes on (`--reentrant`'s per-task store is the start).
2. **The run time**: `java.lisp`'s threads (`#+rontolisp-wasm`) as a third variant beside the
   host threads and the one-stack scheduler: park and unpark over the host's promises; the
   program's end once only daemons are left.
3. **The glue**: `HostGlueEmitter`'s one-call queue and `--host-timer`'s lock hand the module
   from one stack to the next; a served request is a stack of its own.
4. **Which targets**: `--no-wasi` with the generated glue (a Worker, node, a page). Preview 1,
   the component and `--native` keep the resumable lowering until wasmtime's stack switching
   or the component model's threads are on by default (`.kb/java-frontend.md`, "A thread
   suspended and resumed: the two leads measured").
5. **Pinned**: the java-spec thread corpus and the served corpus on a node JSPI leg, as the
   reactor leg is; skipped where node has no JSPI (`HostBoundaryRuns.jspiAvailable()`).
