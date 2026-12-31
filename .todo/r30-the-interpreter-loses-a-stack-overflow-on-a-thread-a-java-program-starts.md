# r30: the interpreter loses a stack overflow on a thread a Java program starts

Difficulty: Medium

A thread a Java program starts has the JVM's default stack (1 MiB), which holds some
1,000 calls of a Java method as the interpreter runs them; the program's own thread
has 16 MiB, or what `--stack` says. An overflow there is lost. Measured 2027-01-01,
`depth(n)` being `n == 0 ? 0 : 1 + depth(n - 1)`:

| | a JDK, JVM classes, WASM, the native binary's interpreter | the interpreter in a JVM |
|---|---|---|
| `new Thread(() -> println(depth(4000)))`, started and joined | prints 4000 | prints nothing of it and ends with status 0 |
| `newFixedThreadPool(1).submit(() -> depth(1500)).get()` | 1500 | never returns |

A test of `rontolisp test` that does the second hangs the build.

## Plan
1. The stack `--stack` names, on the threads a program starts too: `Thread`, the
   threads of the executors, those of a `CompletableFuture`. Measure what virtual
   threads hold.
2. An overflow that still comes: a future ends with an `ExecutionException` of it and a
   thread says `Exception in thread ...`, as a JDK has it, or the program ends as it
   does on its own thread. g11 (the interpreter catches a stack overflow) decides what
   an overflow is to a program; follow it.
