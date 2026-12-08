# servlet-httpserver's asynchronous deadlines under --optimize=closed

Difficulty: Medium

Goal: a servlet program whose request goes asynchronous -- Spring's `ServerResponse.async`,
`DeferredResult`, `Callable`, a `startAsync` of its own -- answers at `--optimize=closed` on a
Worker as at `size`, and a program that never goes asynchronous does not grow.

Measured 2026-12-08 (raw / gzip -9; `examples/java/hello-mvcfn` over spring-webmvc 7.1.0,
`build.sh`'s flags, a route `.GET("/async", r -> ServerResponse.async(CompletableFuture
.supplyAsync(() -> ServerResponse.ok().body("Hello later!"))))` and `asyncSupported()` on the
servlet; asked through the generated `worker()` under node 24):

- `size`: 10,946,211 / 2,612,683, `/async` 200.
- closed: 5,605,304 / 1,587,074, `/async` 500, "a thread waits while a thread below it, which
  cannot go on before this one has ended, could": `Timeouts.run()` -> `Waiting.await()`. The
  deadline thread `Timeouts.arm` starts runs where the request's thread waits, finds no
  deadline left, and waits for a signal only that thread, below it, can give
  (`.kb/java-frontend.md`, "One thread").
- A probe (not kept): `Timeouts` on a `ScheduledThreadPoolExecutor` of one daemon thread,
  `setRemoveOnCancelPolicy(true)`, an arm a `schedule`, a release a `cancel`: closed
  5,626,026 / 1,593,347, `/async` 200 twice -- the pool's thread rests. Its cost: the plain
  hello at closed 5,578,581 -> 5,619,824 (+41,243, gzip +10,276; Spring reaches
  `startAsync` whether or not a route goes asynchronous), the corpus's `servlet` program +7.5
  KB at `size`, +24 KB at closed; `hello-servlet` unchanged (it reaches no `startAsync`).

Plan (measure first):

1. A design keeping what `Timeouts` is for (`.kb/servlet-httpserver.md`, "No thread a request
   in hand": O(log n) arm and release; releasing the soonest wakes the thread, so no host timer
   stays armed for a request that ended) whose thread rests at closed: the heap kept and one
   scheduled task for its soonest deadline, a `Timer`, or the probe's pool -- each against the
   probe's +41 KB. The library's `Timetable.remove` notifies, so a cancelled soonest re-arms.
   On a JDK the class must stay what Tomcat and Jetty are measured against
   (`ServletContainerTest`).
2. Its pin on the closed leg: `FetchSpecE2eTest#javaHttpServer` runs no async servlet there
   (`servlet` is `hostTimer`: a request it completes from another needs the host's wait). The
   `async-handlers` program lost its closed leg when it was marked `hostTimer` to be skipped
   where node has no JSPI (its handlers fetch, a promise of the host): a mark of its own for
   "the reactor legs need JSPI" gives it back.
3. Sizes: every servlet example and Worker, the corpus's programs at `size`, the default and
   closed; the Spring Worker must not grow, or the growth listed with its reason; redeploy
   `rontolisp-hello-mvcfn-spring` if its module changes.
4. `doc/*/java/servlet.md` (and `doc/*/compiling/wasm.md`, "No Thread Switch Inside a
   Function", if what closed refuses changes), en and ja together; `.kb/servlet-httpserver.md`,
   `.kb/webmvc-fn-lite.md`.
