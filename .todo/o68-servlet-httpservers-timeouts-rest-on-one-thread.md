# servlet-httpserver's timeouts rest on one thread

Difficulty: Medium

Under `--optimize=closed` an asynchronous servlet whose task sleeps, or is left to another request
to complete, ends its instance by name. The thread that waits for the soonest deadline of the
asynchronous cycles (`servlet-httpserver/src/main/java/am/ik/servlet/httpserver/Timeouts.java`) is
the container's own, so it cannot rest as a pool's does (`.kb/java-frontend.md`, "One thread"): it
waits on the stack, above a task that sleeps ("a thread waits while a thread below it .. could"), or
for the 30 s of the default timeout, which is past what a request's threads may hold an instance
for. Measured 2026-12-21 (`java-http-server-spec.yaml`'s `servlet` on `component-closed`): `/later/held`
is refused, and `/later/start` with a `Thread.sleep(20)` in its task is too; both answer at `size`.

A scheduled pool's thread rests, and a cycle's deadline is a task of it. Then a component's
instance is free while a cycle waits, so another request of the same instance can complete it, as at
the other levels.

Plan:

1. `Timeouts` over a `ScheduledThreadPoolExecutor` of one daemon thread made by the first deadline,
   or `CompletableFuture.delayedExecutor`: which keeps what is said there (no thread while no
   cycle waits; a cycle re-armed or disarmed by its place, not searched for).
2. The sizes: every servlet program changes at every level. The Workers (raw first) may not grow,
   or by less than the pool they reach already costs.
3. `servlet`'s requests on every leg; on `component-closed` `/later/held` answered (the deviation
   gone), `/later/start` sleeping.
