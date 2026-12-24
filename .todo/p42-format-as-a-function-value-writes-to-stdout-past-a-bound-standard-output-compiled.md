# `format` as a function value writes to stdout past a bound `*standard-output*` in a compiled program

Difficulty: Medium

`(with-output-to-string (*standard-output*) (funcall #'format t "~a" 1))` answers `"1"` on the interpreter and SBCL. The
JVM and Preview 1 print the `1` on the process's stdout and answer `""` (2026-12-25). So do `(apply 'format (list t ...))`
and `(eval '(format t "~a" 2))`. The call `(format t ...)` is right.

Cause: `BuiltinFunctionWrappers.formatWrapper` hands its destination to `write-string` and `fresh-line` as given, whose
`t` is `*terminal-io*`; `format`'s `t` is `*standard-output*`. The twin a program with a Gray stream class gets maps it
(`grayFormatWrapper`: `(if (eq dest t) nil dest)`).

Plan:
1. Failing rows first: ci-spec's shared cases carry the Gray twin, so a standalone one; `GrayStreamCallFixture` has the
   Gray half (`gsd-format-to`, `#'format t`).
2. The same map in the plain wrapper where the program binds the variable (what the redirect of the stream designator is
   gated on, `.kb/standard-output-redirect.md`). A program that binds none stays byte-identical.

Exit: the three forms answer the text on all four backends.
