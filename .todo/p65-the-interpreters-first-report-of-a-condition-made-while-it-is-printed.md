# The interpreter's first report of a condition made while it is printed is the unreadable form

Difficulty: Low

As the first condition of a program, 2026-12-25 (JVM, Preview 1 and the component print the report):

| form | interpreter | the others, SBCL 2.2.9 |
| --- | --- | --- |
| `(princ-to-string (make-condition 'simple-error :format-control "x ~a" :format-arguments '(1)))` | `#<SIMPLE-ERROR :FORMAT-CONTROL x ~a :FORMAT-ARGUMENTS (1)>` | `x 1` |

The same form a second time, or with the condition bound by a `let` before it, is right, and so is a program that
holds a `define-condition` with a `:report`.

`LispEvaluator` expands a printing form before its argument runs: with the report runtime not loaded
(`closRegistry.routesConditionReports()`) it becomes the plain call, and `ensureConditionReportRuntimeLoaded` runs
only when the argument's `make-condition` does. The torch, geom and objc libraries have the same seam there, each
closed by looking for its names in the form; a condition can come out of a function the form calls, so the names
are not enough here.

## Plan

1. The failing case first: `LispEvaluatorTest.aConditionCarryingRenderedTextReportsItOnce` binds the condition
   before it prints it for this reason; print it in the form that makes it, as its JVM and wasm twins do.
2. Decide on the value: the plain printing call that meets a condition instance while the runtime is not loaded
   loads it and renders through the report.

Exit: the forms above answer `x 1` as a program's first condition, also through a function that makes it and
through `format ~a`, `print` and `write-to-string :escape nil`.
