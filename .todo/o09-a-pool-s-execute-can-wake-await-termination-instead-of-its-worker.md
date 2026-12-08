# A pool's execute() can wake a thread in awaitTermination() instead of its idle worker

Difficulty: Medium

`ThreadPoolExecutor.execute` queues a task and calls `notify()` on the pool's monitor, on
which its idle workers and the threads in `awaitTermination` both wait. Where a thread waits
in `awaitTermination` before a worker goes idle, the notify wakes that thread, which waits
again, and the task is never run.

Measured 2026-12-08 (`.todo/artefacts/o07-closed-async-work-in-a-request-handler/Wake.java`:
a fixed pool of one, a thread in `awaitTermination(3 s)` first, then its worker idle, then a
task): a JDK runs the task at once, and `awaitTermination` answers `true` after `shutdown`;
the interpreter never runs it (`get` with a limit of 6 s times out), and `awaitTermination`
answers `false`. Not measured on the other targets.

To do: a failing case first (java-spec, every leg, and `--optimize=closed`, where a resting
worker's ticket is among the same waiters); then wake a worker for a task and a waiter for
the pool's end apart -- e.g. the end waited for on an object of its own -- and check what
else of the library notifies a monitor that two kinds of thread wait on. Every program
using a pool changes: record the bytes at `size` and `closed`.
