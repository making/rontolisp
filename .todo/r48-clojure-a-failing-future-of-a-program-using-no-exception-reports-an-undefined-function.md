# Clojure: a failing `future` of a program using no exception reports an undefined function

Difficulty: Low

`(println @(future (first 5)))` ends with `The function C%E-NEW is undefined` on the interpreter
and as a JVM class, and with a bare `unreachable` trap on wasm (2027-01-01); the oracle reports
the `ExecutionException` and its cause. The library wraps what a body threw in an exception it
builds with `c%e-new` (`src/main/resources/am/ik/rontolisp/eval/clojure.lisp`), which the
lowering defines only where a form of the program names an exception
(`ClojureStateLowering`, the `C%E-NEW` runtime). A `try` or an `ex-info` anywhere hides it.
Check the other places the library builds one (`c%e-new` in that file) for a program that
reaches them naming none.

Done when the report names the cause on all four backends, pinned in `clojure-spec.yaml`, and
programs that start no thread are byte-identical.
