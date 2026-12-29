# `:index` of an evaluated `with-input-from-string` stores nothing on the compile paths

Difficulty: Low

```lisp
(eval '(let ((i 0)) (with-input-from-string (s "abcdef" :index i :start 1) (read-char s)) i))
```

SBCL 2.2.9 and the interpreter answer `2`, the JVM, P1 and the component `0` (2026-12-29); the same form in the program's code
is `2` everywhere. `%eval-row-with-input-from-string` (`src/main/resources/am/ik/rontolisp/macro/eval-macros.lisp`) takes the
option and drops it. The row also leaves the stream open, which the interpreter and compiled code close.

## Plan

1. Extend ci-spec `eval-expands-the-built-in-macros` with an `:index` (a `:start`, a character `unread-char` put back, a
   place that is no variable).
2. Expand as `LispMacroExpander.withInputFromStringIndexed` does: string, start and end bound, then
   `(setf PLACE (+ start (file-position s)))` behind the body's values. `file-position` of a string stream is gated on the
   program's text (`LispMacroExpander.indexesStringInput`), so the gate has to see an `:index` in evaluated data: a program with no
   such option keeps its bytes. `(print (eval (read)))` has `file-position` already.
