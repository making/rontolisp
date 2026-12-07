# Java threads on a JS host's own stacks (JSPI): no resumable bodies

Difficulty: High

On a host with JavaScript Promise Integration -- workerd unflagged, node 24, the browsers
(`.kb/wasm-import.md`, "Asynchronous hosts: JSPI") -- a Java thread can be a wasm stack of its
own instead of a body lowered twice: `Thread.start` hands the host an entry it calls through
`WebAssembly.promising`, and a thread that cannot go on (a monitor held, `wait`, `sleep`, a
`ReentrantLock`, a reply) calls a `WebAssembly.Suspending` import the host resolves when it may
go on. No function of such a target is resumable, and `JavaResumable` does not run.

Measured 2026-12-07 on `examples/cloudflare-workers/hello-mvcfn-spring`'s Worker module (after
o04's resource bound and resume-body levers): 8,744 of 23,192 functions and lambdas resumable;
the module 14,527,293 B / gzip -9 2,943,586, its resume bodies 5,647,028 B (46% of the code);
the same compile with the resumable lowering skipped (which no longer runs threads) 8,661,256 /
1,924,792. Before the levers resume bodies were 4.8x the plain bodies of the same functions.
Why the analysis keeps them: `.kb/webmvc-fn-lite.md`, "Spring Framework itself, compiled".

What the design has to answer:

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
   reactor leg is.
