# k17 artefacts

Programs written here; run 2026-11-30 under JDK 25.0.5.1 (`java X.java`, output in `X.out`),
wasmtime 51.0.0 and the four backends (interpreter, `-o X.class`, `-o X.wasm`, `--component`).
"before" is the tree at `4f111e17c`.

## init/: an error of the run time out of a static initialization

What a JDK answers (`*.out`, frames aside):

| Probe | JDK |
|---|---|
| `Plain.java` | first use `ExceptionInInitializerError`, its cause the `ArrayIndexOutOfBoundsException`, no message; every later use (read, write) `NoClassDefFoundError: Could not initialize class Table`, its cause `ExceptionInInitializerError: Exception <the cause's toString()> [in thread "main"]`, whose cause is null |
| `Catches.java` | the first use's error is an `Error`: a `RuntimeException` clause does not take it, an `Error` clause does; `LinkageError.getMessage()` is the message alone |
| `FirstUncaught.java` | uncaught: `Exception in thread "main" java.lang.ExceptionInInitializerError`, then `Caused by: <the error>` |
| `SecondUncaught.java` | uncaught at the second use: the `NoClassDefFoundError` line, then `Caused by: java.lang.ExceptionInInitializerError: Exception ... [in thread "main"]` |
| `CanThrow.java` | an initialization that can throw an object and ends with an error of the run time: as `Plain.java` |
| `Threads.java` | the kept text names the thread whose initialization failed (`[in thread "worker"]`) |
| `Needs.java` | a class whose initialization needs one that fails ends with the `ExceptionInInitializerError` as it is: its kept text is `Exception java.lang.ExceptionInInitializerError [in thread "main"]` |
| `Cells.java` | `doc/*/java/deviations.md`'s example: a compact source file, uncaught |
| `Swallowed.java` (`Swallowed-x.out`: with an argument) | no catch clause, no thread: a `finally` ending abruptly swallows the first use's error, and the second use's `NoClassDefFoundError` has its cause |

rontolisp prints the JDK's lines on all four backends (its location line in place of the
frames) for every probe but `FirstUncaught.java`, `Cells.java` and `Swallowed.java`: a program
no catch clause of which takes an error of the run time and that starts no thread reports the
`ArrayIndexOutOfBoundsException` itself, and a later use's `NoClassDefFoundError` has no
`Caused by:` line. Before, every probe differed: the error passed as itself and the class stayed
usable (`Plain.java` printed `2` at the second read).

## init/size/: wasm, before -> after

| Program | before | after |
|---|---|---|
| `Fib.java`, no lazy class | 2,701 | identical |
| `Throws.java`, one object thrown, no lazy class | 46,666 | identical |
| `Lazy.java`, a lazy class that only prints | 2,730 | identical (12,336 with the mark, before `JavaLowering.endsNormally`) |
| `Lazy2.java`, the same and an array read in `main` | 20,691 | identical |
| `LazyThrowable.java`, the same with a catch of `Throwable` | 126,960 | identical |
| `../Plain.java`, a catch of `Throwable` around an initialization that fails | 130,748 | 134,279 |
| `Lazy2T.java`, an object thrown out of an initialization, no catch | 119,571 | 119,221 |
| `examples/java/shop` (threads) | 317,155 | 317,837 |

Rejected, measured on `Lazy2.java`'s IR compiled back (20,722 B): the initialization's clause
holding every error (`%java-thrown-text` of it, the record and the raise) where no catch
clause holds one, 52,259 B.
