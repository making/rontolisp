# `--optimize=closed`: async work inside a request handler

Difficulty: High

A `--no-wasi` program compiled with `--optimize=closed` stops with "a thread waits while a
thread below it ... could" (status 1; a Worker answers 500 and re-initializes the instance)
on the common shapes of async work in a handler. The same handlers at `--optimize=size`
answer 200.

Measured 2026-12-08: `hello-mvcfn` + `--host-fetch`, under `wrangler dev`, with these routes:

| route | `size` (13,800,479 B) | `closed` (8,055,833 B) |
| --- | --- | --- |
| `HttpClient.send` | 200 | 200 |
| `HttpClient.sendAsync(...).thenApply(HttpResponse::body).join()` | 200 | 500 |
| `CompletableFuture.supplyAsync(() -> "x").join()` | 200 | 500 |
| `Executors.newSingleThreadExecutor().submit(() -> "y").get()` | 200 | 500 |

Cause: a pool worker runs the task to its end, then waits for the next task. The request
thread below it could go on, so the wait is refused.

Goal: these shapes answer as they do at `size`, and the size win of `closed` stays.

Direction, to be measured before it is chosen:
- A worker that would wait on an empty queue under `closed` ends, and the pool starts a new
  worker on the next task. This is a legal pool, the same as keep-alive 0 with core threads
  timing out. Check what it changes that a program can observe: thread names, `getPoolSize`,
  `ThreadLocal`, and `shutdown`/`awaitTermination`.
- Any other wait whose waker can only be a thread below it may need the same treatment.
  Enumerate them; do not guess.
- What stays refused keeps its message, and the docs name it.

This item takes over item 4 of the o06 Todo (the common pool's idle workers). Leave the rest
of item 4 (`closed` on `--host-timer`/`--host-sockets`/`--component`/`--native`) to o06.

Docs, in the same commit as the behavior: `doc/{en,ja}/compiling/wasm.md` "Assuming One
Thread (`--optimize=closed`)" and `doc/{en,ja}/java/deviations.md` (Threads). The heading
and text say "one thread", but what `closed` assumes is that no thread switches in the middle
of a function: a started thread runs to its end where the running one waits. Reword them to
say that.

Verify: an existing Java E2E for `--no-wasi` threads extended with these three shapes at
`closed`, plus the Spring Worker (`examples/cloudflare-workers/hello-mvcfn-spring`) built
and its module size recorded in `.kb/webmvc-fn-lite.md`. Redeploy only the Worker
`rontolisp-hello-mvcfn-spring`, and only if its module changes.
