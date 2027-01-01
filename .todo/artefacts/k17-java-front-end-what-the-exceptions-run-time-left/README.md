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

## trace/: a trace made inside another (2026-12-05)

`Nested.java` (JDK 25.0.5.1, `Nested.out`, frames aside): a `toString()` that prints a trace,
on an exception whose cause leads back to it. A JDK writes each line once it is made, so the
inner trace comes before the line whose `toString()` made it, and the cycle ends in
`[CIRCULAR REFERENCE: ..]`. "before" (`b7f762919`) traced for ever on the interpreter (cut at
60 s, 383 KB of inner traces written): each step read the shared counter, which the inner trace
moved. After, the four backends write the JDK's lines, the two inner traces first
(`deviations.md`); java-spec `print-stack-trace-writes-the-causes-and-the-suppressed` holds the
cycle with the inner trace written to a discarded `PrintWriter`.

## walk/: the print-object walk (2026-12-05)

`big-routed.lisp`, wasmtime 51.0.0, GraalVM JDK 25.0.5: "before" `b7f762919`, "after" the walk
writing to one stream.

| | wasm | JVM class | interpreter |
|---|---|---|---|
| before | 32.76 s | 14.88 s | 5.52 s |
| after | 0.10 s | 0.16 s | 1.40 s |
| the same list, no condition in the program | 0.05 s | 0.12 s | 0.89 s |

Sizes, before -> after (B; the condition type's name and the no-applicable-method report's tag
strip by `%substring` included):

| Program | wasm | component | class |
|---|---|---|---|
| `init/size/Throws.java` | 47,892 -> 33,093 | 49,964 -> 35,184 | 70,282 -> 59,753 |
| `init/CanThrow.java` | 136,771 -> 133,980 | 138,897 -> 136,112 | 187,516 -> 188,184 |
| `init/size/Lazy2T.java` | 120,436 -> 117,642 | 122,825 -> 120,037 | 138,319 -> 138,987 |
| `examples/console/error-handling.lisp` | 42,546 -> 31,092 | 44,474 -> 32,935 | 68,181 -> 56,134 |
| `examples/java/shop` | 286,140 -> 283,178 | 293,988 -> 291,028 | 376,818 -> 376,972 |
| `examples/clojure/state.clj` | 376,101 -> 373,222 | 378,612 -> 375,736 | 358,406 -> 358,099 |

Of 149 outputs (`init/`, `examples/console`, `scheme`, `clojure`, `starlark`, `java/shop`,
`java/hello-java`), every program with no route is byte-identical. The printed text of
ci-spec's `print-object-nested` (with and without its printer controls), `instances-follow-the-
printer-controls-in-a-program-with-no-method`, five more print-object cases, a probe of every
arm of the walk under both modes, and every `init/` probe is byte-identical on the four
backends.

The lead the todo held, the value printers calling the leaf for an instance so that no
compiled program carries the walk, does not hold on wasm: `_princ_to_str` captures into
linear memory at `HEAP_PTR` under one global flag, and Lisp code run in the middle of a capture
(a method, a report) would start and end a capture of its own over it.

## raw/: a wasm module of Java alone signals its raw failures itself (2026-12-25)

JDK 25.0.5.1, wasmtime 51.0.0; "before" `0468f5532`, sizes raw. Sizes of the Workers and of
`init/size/`: `.kb/java-frontend.md`, "Exceptions".

`Pollute.java` and `PollutedFunction.java` use a value an unchecked cast let through; a JDK
throws a `ClassCastException` with a message for each, "CCE" below one without.

| Use | interpreter and JVM, before -> after | wasm, before -> after |
|---|---|---|
| `length()` | `RuntimeException: LENGTH: The value 1 is not of type SEQUENCE` -> CCE | the same |
| a call of an interface's method | `RuntimeException: slot: ..` -> CCE | trap (`cast failure`), both |
| an unboxing as `int` | `RuntimeException: +: ..`, the JVM `NullPointerException` -> CCE | trap (`cast failure`), both |
| a call as a lambda | `NullPointerException`, of a `Boolean` `RuntimeException` -> CCE | the same |
| the same through an interface a class implements too | `RuntimeException`, both | the same |
| a call of a lambda of another count | `RuntimeException`, both; CCE since 2027-01-01 | the same |

`Kinds.java` is the control: twenty uses of `null`, each a `NullPointerException` on the JDK and
the four backends.

`NoHost.java` (a component, `wasmtime run -S http,inherit-network`): a host no name server
knows is `java.io.IOException: the WIT call answered its error arm: (:DNS-ERROR :RCODE
"address not available" :INFO-CODE NIL)`, a JDK's `java.net.ConnectException`; the list is what
keeps `prin1`'s list arm in such a component. 190,988 -> 161,018 B.

`Digits.java`: every radix, `%x` and hash text is a JDK's on the four backends but one line,
before and after: `Object.toString()` of a class overriding `hashCode()` alone writes the
identity hash, where a JDK writes `hashCode()`'s.

`WrongCount.java` (2027-01-01): ten function values (lambdas of none to three parameters,
`Comparator.naturalOrder()`, `Function.identity()`, `BinaryOperator.maxBy(..)`, method references)
each called as a `Supplier`, a `Function`, a `BiFunction` and an interface of three parameters. Of
another count a JDK throws a `ClassCastException` at the cast in front of the call; so do the four
backends at the call, with no message (`java.lang.RuntimeException: Function expects N argument[s],
got M` until then).

`CountPlaces.java` and `CountUncaught.java` (2027-01-01) ask a JDK where and when it throws that
exception: 40 kinds of place a lambda of another count is read at. Always a `ClassCastException`,
where the value the type variable types is read as the interface: before a variable takes it, before
the call's arguments are evaluated, at the entry of the lambda whose parameter it is. An element
used as an `Object`, or whose value is dropped, throws none. The message is `class X$$Lambda/0xN
cannot be cast to class java.util.function.Function (..)`, N another number each run; a method
reference, an interface a class implements too and a method of no value make no difference. Nothing
caught it: the `finally` blocks run, standard error gets `Exception in thread "main"
java.lang.ClassCastException: class ..` and the frames, the exit code is 1. The four backends throw
at the same places in the same order, with no message: both programs have an unchecked operation of
their own, so what they read through a type argument is tested. Where it is trusted (a library's
source, a file Common Lisp loads) they throw at the call, its arguments evaluated; the `finally`
blocks run and the exit code is 1 (a `.wasm` of a program with no `catch` trapped until then, its
`finally` blocks not run).

`Reads.java` (JDK 25.0.5.1: `Reads.out`), `Uses.java` and `Bridge.java` (2027-01-01) ask a JDK where a
value of another class is refused once it is read through a type argument: 161 contexts, 68 uses
each in a run of its own (`java Uses.java N`), ten calls of a method through a wider one.
`.kb/java-frontend.md`, "A value read through a type argument", has the rules. The four backends
print the JDK's lines but seven of `Reads.java`: 91, 94 to 97 and 100 read an array of a generic
class as a `String[]`, which is not told from an `Object[]`, and 143 hands `String.replace` an
`Integer`. Every use of `Uses.java` is a `ClassCastException`; before, a `boolean` was a
`NullPointerException`, a `.wasm` trapped at an `int` and at an interface's method, and a value no
operation failed on was used as it was.

`fuzz/` (2027-01-02) holds generated programs that break what they read through a type argument:
`polluted.py K95FUZZ WHICH SEED PROGRAMS TESTS OUT [P]` writes the programs of k95's `functions.py`,
`results.py`, `inside.py`, `generics.py` or `streams.py` with a share `P` of the leaves handed on by an
unchecked cast, a batch for k95's `Four.java`; `poldiff.py WORK LEG` reads the answers, the words about
modules taken out.

| Generator | Seeds | Lines, of a `ClassCastException` | Differ |
|---|---|---|---|
| `functions` | 41 to 44, 61; 42 on the JVM and wasm | 2,014, 887 | none |
| `results` | 41 to 44, 61; 43 on the JVM and wasm | 2,020, 705 | 14, each a number made of a message's length |
| `inside` | 51, 61; 61 on the JVM and wasm | 1,123, 326 | none |
| `generics` | 51, 61; 61 on the JVM and wasm | 843, 262 | none |
| `streams` | 61, on the three | 426, 60 | 2: `toArray(Integer[]::new)` of a `String` (a JDK's `ArrayStoreException`), a `sorted()` in front of a `limit(0)`, which a JDK runs |

The values of the right class, with the tests forced (`JavaClasses.pollutes` true from the start): k95's
`results`, `inside`, `functions`, `streams`, `wild`, `gather`, `generics`, `patterns`, `matching`, `layers`,
`futures`, `arms` and `expressions` at seed 31 on the interpreter, five of them on the JVM and wasm, and the
414 legs of java-spec's standalone cases: nothing a JDK does not refuse is refused.

`NullText.java` (2027-01-01): an uncaught exception whose `toString()` is null. A JDK's standard
error is `Exception in thread "main" null` and the frames; the four backends' is that line, and was
`Exception in thread "main" #<error printing a %JAVA-THROWABLE: ..>` before the report answered its
text.
