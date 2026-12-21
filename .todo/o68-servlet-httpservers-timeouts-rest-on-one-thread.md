# servlet-httpserver's timeouts rest on one thread

Difficulty: Medium

Under `--optimize=closed` an asynchronous servlet whose task sleeps, or is left to another request
to complete, ends its instance by name. The thread that waits for the soonest deadline of the
asynchronous cycles (`servlet-httpserver/src/main/java/am/ik/servlet/httpserver/Timeouts.java`) is
the container's own, so it cannot rest as a pool's does (`.kb/java-frontend.md`, "One thread"): it
waits on the stack, above a task that sleeps ("a thread waits while a thread below it .. could"), or
for the 30 s of the default timeout, which is past what a request's threads may hold an instance
for.

## Measured (2026-12-21)

`Timeouts` over a `java.util.Timer` (a `Timetable` thread, made by the first deadline and ended when
the heap empties; the wake task cancelled by reference and re-armed only when the soonest moved;
fields held as `Object`, task anonymous) works on `component-closed`: `/later/held` and
`/later/start` with a `Thread.sleep(20)` task answer (the `component-closed` deviation is gone), a
30 s timeout answers at its time, `/later/timeout` answers in 0.1 s, and the instance stays up.
Raw / gzip -9 (base -> candidate): `servlet` `component-closed` 464,976 / 201,032 -> 470,469 /
203,392 (+5,493 / +2,360); its default-level component 1,096,878 / 280,438 -> 1,092,025 / 280,768
(-4,853 / +330).

Workers: hello-servlet, hello-session, uploads byte-identical; hello-mvcfn-spring 924,619 /
500,313 -> 924,925 / 500,613 (+306 / +300); mvcfn-spring 1,841,426 / 912,696 -> 1,845,916 /
914,997 (+4,490 / +2,301); rest-controller 2,130,332 / 1,054,158 -> 2,136,642 / 1,056,620
(+6,310 / +2,462); spring-boot-webmvc 5,013,049 / 2,451,063 -> 5,018,796 / 2,453,239
(+5,747 / +2,176).

Not adopted (plan 2: the Workers' raw may not grow; `.kb/java-frontend.md`, "One thread of a
component", "Tried, not adopted: the deadline thread resting"). A Worker whose servlet code
reaches `Timeouts` (Spring's `DispatcherServlet` does) lowers `Timer` and `Timetable`, the resting
pool; a Worker that does not still names `Timer`'s statics in its class table (hello-mvcfn-spring
+306). The same on a named `TimerTask` inner class and typed fields: +474 / +331 on
hello-mvcfn-spring. `ScheduledThreadPoolExecutor` (+2,845 / +2,273) and
`CompletableFuture.delayedExecutor` (+3,011 / +2,309; its delayer lives for ever) cost more.

## Left (todo stays open)

1. A resting deadline wait that costs the Workers nothing: e.g. lower the resting `Timeouts` only
   for a component (where a thread can rest and the host wakes its deadlines) and keep the current
   one for `--no-wasi` closed reactors (whose async timeout waits are documented as ending the
   instance unless `--host-timer`), without a rontolisp-specific condition in the Java source; or a
   wait that adds no `Timetable` code to a closed reactor.
2. Restore plan 3's test when adopted: `servlet`'s requests on every leg, `component-closed`
   `/later/held` answered (the deviation removed from `java-http-server-spec.yaml`) and
   `/later/start` with a `Thread.sleep(20)` task; Workers' raw must not grow.
