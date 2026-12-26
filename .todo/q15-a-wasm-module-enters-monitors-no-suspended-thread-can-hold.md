# A wasm module enters monitors no suspended thread can hold

Difficulty: High

On wasm a program's threads take turns where one waits, so a monitor is found held only
by a thread suspended inside one of its regions. Every other entry and exit finds nothing
and stops nobody, and each program with a thread or a server carries its code.

Upper bound, measured by entering no monitor at all (2026-12-26, a1d1a09c1; raw / gzip -9):

| Program | Now | None entered |
|---|---|---|
| `examples/java/http/Server.java`, Worker (`--no-wasi --optimize=size`) | 106,560 / 56,954 | 103,753 / 55,834 |
| the same, component | 203,439 / 73,922 | 198,450 / 72,485 |
| four threads logging, Preview 1 | 167,704 / 66,954 | 162,459 / 65,323 |
| four threads drawing numbers and UUIDs, Preview 1 | 72,991 / 31,587 | 68,613 / 30,306 |

That is 2.5 to 6% raw. Not measured: `examples/java/hello-mvcfn`'s Worker (479,496 / 322,533) and
a Spring Boot one, which decide whether the rest is worth doing. The blunt probe of the table
(`JavaLowering.holds` answering false on one stack) does not build the first: its start-up run
stops at `CLOSE`.

## Plan

1. The bound on those two Workers, by a probe that leaves out only the monitors step 2 names.
   Record it in `.kb/java-frontend.md`, "Threads", either way.
2. `JavaResumable` already tells which regions a thread can be suspended in and which locks may
   be one object (`JavaResumable.Lock.mayBe`). Enter a monitor only where some region that may
   be of the same object can suspend, or where `wait`, `notify`, `notifyAll` or
   `Thread.holdsLock` may ask who holds it (an `IllegalMonitorStateException` is an answer a
   program sees).
3. `--optimize=closed` runs no such analysis, a started thread running to its end where another
   waits: decide whether the rule needs it there.
4. `JavaLowering.KEPT_APART` is this rule written by hand for eleven classes of the library, and
   `JavaLowering.generatorsHeld` its exception for a `Random`'s own monitor, blind to one locked
   through a value typed `Object`. Both go once the rule finds them.

Pins: java-spec `threads-are-started-joined-and-hold-monitors`,
`threads-wait-for-one-another-again-and-again` and
`threads-wait-are-notified-and-interrupted` on both wasm targets.
