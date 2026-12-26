# q11. Java library: Random and randomUUID repeat under threads, and the other unguarded statics

Difficulty: Medium

**Worth doing soon: concurrent requests get the same `UUID.randomUUID()`.** On the interpreter and
the JVM a program's threads are the host's, and state of the library's that threads share needs a
guard (`.kb/concurrent-served-requests.md`). wasm's threads take turns, so nothing is wrong there
and nothing has to grow there. Measured 2026-12-26, four threads at once (the JDK: all distinct):

| 4 threads x 20,000 | JVM | interpreter | wasm |
|---|---|---|---|
| `UUID.randomUUID()`, distinct of 80,000 | 73,461 - 74,650 | 66,592 | 80,000 |
| `nextLong()` of one shared `Random` | 52,756 - 62,814 | 46,943 | 80,000 |
| `new Random().nextLong()` | 79,991 - 79,994 | 79,997 | 80,000 |

- `java/util/Random.java`: `next` reads and writes `state` with no guard, though the specification
  says instances are safe for threads, and the constructor steps `distinct` so. `UUID.source` is one
  shared `Random`, so it repeats with it (and is made twice by two first calls);
  `rontolisp/internal/Disk.java`'s `unlikely` is another.
- `java/time/format/ZoneNames.java`: `last` / `entry`, `written` / `groups` / `length` and
  `table` / `characters` are read and written apart. Four threads formatting `zzz zzzz` of four
  zones 3,000 times each: 0 to 3 texts a run name another zone (`2001-09-09 10:46 JST Australian
  Eastern Standard Time`). Pairs published by one write of an immutable object need no lock.
- By reading only, each a value made twice by two first calls: `rontolisp/internal/Environment.java`
  (`variables`), `SystemProperties.java` (`made`: a `setProperty` between the two is lost),
  `java/io/StandardOutput.java`, `java/lang/module/Modules.java`,
  `java/util/logging/Configuration.java`; `%java-array-record` in `java.lisp` (two class objects of
  one array type; not reproduced in 480 tries). `Throwable.traces` says so itself.

Plan: a failing case first (java-spec `threads-are-started-joined-and-hold-monitors` has
`hashedApart` as the model: count distinct values), then a guard that costs wasm nothing --
`synchronized` is code there in a program with threads or a server, so either measure it
(httpbin's Worker, rest-controller, raw) or make the step a native the run time guards on the host
alone (`#-rontolisp-wasm`, `%java-guard`).
