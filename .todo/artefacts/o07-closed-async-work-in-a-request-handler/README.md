# o07 artefacts: what a JDK's pools do with an idle worker

Programs written here, run 2026-12-08 under JDK 25.0.5.1 on Linux (`java X.java`, output in
`X.out`). Nothing of a JDK's source or documentation text is in them
(`.kb/java-frontend-provenance.md`). They settle what the library's pools keep when, under
`--optimize=closed`, an idle worker rests off the stack instead of waiting
(`.kb/java-frontend.md`, "One thread").

| Probe | What it settled |
|---|---|
| `IdleWorkers.java` | an idle worker of a single-thread executor is the same thread for the next task, its `ThreadLocal` kept, `WAITING` while idle; an interrupt while idle is spent (`isInterrupted()` false after, the same thread runs on); a fixed pool's idle worker counts in `getPoolSize` and not in `getActiveCount`; a cached pool's idle worker is `TIMED_WAITING` and runs the next task; past its keep-alive a worker has ended (`TERMINATED`, `getPoolSize` 0) and the next task has a new thread; the common pool's thread is a daemon; a worker that is no daemon, idle at the end of `main` with a keep-alive, keeps the program until it is up. Three runs, the same output: the case `a-pool-s-idle-worker-is-the-same-thread-until-its-time-is-up` of `java-spec.yaml` |
| `Pools.java` | the same over five pools, a core thread allowed to time out among them. Two lines vary between runs: after `awaitTermination` answered true the worker may still be alive (`RUNNABLE`), and which of the common pool's threads runs a task is the pool's choice -- the case above asks neither |
| `Wake.java` | a task handed to a pool whose idle worker and a thread in `awaitTermination` both wait, the latter first: a JDK runs it at once (`Wake.out`); the library's pool on the interpreter never does (`Wake.interpreter.out`), its `notify()` taken by the waiter of the pool's end -- a bug of its own, not of `--optimize=closed`; since fixed (`.kb/java-frontend.md`, "A monitor the library wakes with `notify()`") |
