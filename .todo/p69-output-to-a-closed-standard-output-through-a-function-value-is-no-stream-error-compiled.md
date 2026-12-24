# Output to a closed `*standard-output*` through a function value or a nil destination is no `stream-error` compiled

Difficulty: Medium

With `*standard-output*` bound to a closed string output stream, 2026-12-25:

| form | SBCL 2.2.9, interpreter | JVM | Preview 1, component |
| --- | --- | --- | --- |
| `(princ 1)` | `stream-error` | `stream-error` | `stream-error` |
| `(funcall #'princ 1)`, `(funcall #'write-string "a")` | `stream-error` | a `simple-error` with a `NullPointerException`'s message | trap |
| `(princ 1 n)`, `n` nil at run time | `stream-error` | the same | trap |

`write-string`, `write-char`, `terpri` and `(format t "a")` with no stream argument are right on all of them: such a
call reads the variable through a check (`StreamOperandChecks.standardStreamOf`; `.kb/error-handling.md`, "A closed
stream and a stream of the wrong direction"). The function value's default stream (`BuiltinFunctionWrappers`) and a
nil a check passes as a designator become `*standard-output*` after it, unchecked. Input through `*standard-input*` is
not measured.

Plan: failing rows first, in ci-spec `stream-operators-refuse-a-closed-stream`. Then the variable's value is what the
check is given, where the program can hold a stream value and rebinds the variable, as for the stream-less call.
Measure: any other program stays byte-identical, a Worker does not grow.

Exit: every row is a `stream-error` on all four backends.
