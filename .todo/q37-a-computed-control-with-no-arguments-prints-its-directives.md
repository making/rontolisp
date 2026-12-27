# A computed control with no arguments prints its directives

Difficulty: Medium

Probed 2026-12-27:

```lisp
(defun e (s) (error s))
(handler-case (e (concatenate 'string "a ~~ " "b ~% c")) (error (c) (princ (princ-to-string c))))
```

SBCL prints `a ~ b`, a newline and `c`; the interpreter, the JVM, Preview 1 and the component print
`a ~~ b ~% c`. `warn`, `signal`, `cerror` and `assert` do the same, and so does a
`(concatenate 'string ...)` written as the datum. With an argument after the control all four render it, and
`doc/en/reference/macros/error.md` says a computed control is taken "exactly as for a literal one".

`LispMacroExpander.expandObjectSignal`: with no arguments the string is taken for the message
(`stringMessage`), and the text control made of it doubles every `~`.

## Plan

1. Not through the format renderer: a program whose only computed datum has no arguments would keep it, about
   74 KB of Preview 1 (`.kb/error-handling.md`, "The condition floor"), and most such data are conditions
   signalled again. With no arguments only the directives that take none can render (`~%`, `~&`, `~|`, `~~`, a
   `~` at the end of a line): a prelude function for those, called from the string arm alone. Measure what it
   costs a program that signals a condition again.
2. Decide what a control that wants an argument does (`"~a"` alone): SBCL's report fails on it. A text such as
   `(error (princ-to-string x))` may hold a `~` nobody meant as a directive, and today it prints.
3. Pins: the ci-spec case `signal-runtime-control-string` and its evaluator twin; the two language pages of
   `error` say what the four do.
