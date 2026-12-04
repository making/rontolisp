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
| `Unfilled.java` (2026-12-04) | as `FirstUncaught.java`, through a `finally` that can end abruptly and does not, around a catch clause that takes an object |
| `Swallowing.java` (2026-12-04) | a `finally` returning, and one throwing what a catch clause takes, each take the place of what ended an initialization: what nothing catches afterwards is reported as itself |
| `Unusable.java` (2026-12-04) | a class's initialization meets the `NoClassDefFoundError` of a class whose failure a `finally` swallowed: the error passes it as it is, with its cause |

rontolisp prints the JDK's lines on all four backends (its location line in place of the
frames) for every probe but `Swallowed.java` and `Unusable.java`: in a program no catch clause
of which takes an error of the run time and that starts no thread, a later use's
`NoClassDefFoundError` has no `Caused by:` line once a `finally` swallowed the error (nothing
holds its text). Until 2026-12-04 `FirstUncaught.java` and `Cells.java` differed too: such a
program reported the `ArrayIndexOutOfBoundsException` itself. Before 2026-11-30, every probe
differed: the error passed as itself and the class stayed usable (`Plain.java` printed `2` at
the second read).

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

## The mark (2026-12-04): wasm / component / class, before -> after

"before" is `cbd666ee8`. Compiled by both trees to a `.wasm`, a component and a `.class`,
every output of a program with no lazy class that can fail, or that holds such errors anyway,
is the same bytes: 457 outputs of the java-spec corpus program and its standalone cases, the
`.todo/artefacts/k*` programs, `examples/java/shop` and `examples/java/http`. 13 programs
differ, each with such a class (k87's `Fields`, `Regions` and `Ties` as `Digits`):

| Program | wasm | component | class |
|---|---|---|---|
| `init/FirstUncaught.java` | 16,988 -> 17,163 | 18,745 -> 18,964 | 30,515 -> 31,022 |
| `init/Cells.java` | 16,824 -> 17,041 | 18,622 -> 18,841 | 30,767 -> 31,273 |
| `init/Swallowed.java` | 120,944 -> 121,182 | 123,334 -> 123,587 | 143,621 -> 144,521 |
| `init/Unfilled.java` | 54,984 -> 55,277 | 57,492 -> 57,738 | 79,577 -> 80,229 |
| `init/Swallowing.java` | 55,497 -> 55,681 | 57,943 -> 58,200 | 80,715 -> 81,367 |
| `init/Unusable.java` | 17,330 -> 17,562 | 19,131 -> 19,365 | 31,253 -> 31,836 |
| `init/size/Lazy2T.java` | 120,238 -> 120,436 | 122,600 -> 122,836 | 142,232 -> 142,696 |
| java-spec `Unstarted` | 117,054 -> 117,291 | 119,092 -> 119,329 | 139,100 -> 139,564 |
| k87's `Digits.java` (`java.math` lazy) | 262,416 -> 262,624 | 264,688 -> 264,945 | 355,010 -> 355,494 |
| k90's `Compare.java` | 134,577 -> 134,845 | 136,882 -> 137,129 | 184,253 -> 184,769 |

## The print-object seam of a program that throws (2026-12-04)

`init/size/Throws.java`'s IR (`--dump-ir`) compiled back is 48,145 B of wasm. Edited and
compiled again: `%java-raise`'s and `%java-no-receiver`'s `(error "~A" ..)` as `%text-control`
48,254 B; also the loop's `%decimal-piece` as the raw `%princ-to-string`, `getMessage()`'s
checked accessor and `%java-throwable`'s readers as `%obj-ref` 46,861 B. In the call graph of
the module (`-Drontolisp.wasm.debug-func-sizes`, `wasm-tools print`), the code only
`%print-object-str` reaches is 12.0 KB (`%pos-walk` 7,135 B, `%pos-instance` 1,923 B,
`%seq-to-string` 1,795 B, ...), the printers (`FUNC_PRINC_VAL`, `FUNC_PRINT_VAL`) stay,
reached from `%signal-text` and the report arms of the raw failures' classes.
