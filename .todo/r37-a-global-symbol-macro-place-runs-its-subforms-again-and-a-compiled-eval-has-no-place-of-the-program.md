# A global symbol macro's place runs its subforms again, and a compiled `eval` has no place of the program's

Difficulty: Medium

Measured 2027-01-01 against SBCL 2.2.9. `gs` is a `define-symbol-macro` of the program for `(car (once *l*))`, `da` has a
`defsetf`, `once` counts its calls.

| | SBCL | here |
| --- | --- | --- |
| `(pop gs)`, `(pushnew 7 gs)`, `(setf (getf gs :b) 2)`; `push`, `incf`, `rotatef`, `shiftf`, `remf` | runs `once` once | the interpreter three times, the second group twice; compiled once |
| `(eval (list 'setf 'gs 9))`, a form known only at run time | stores 9 | compiled: no error, and the place keeps its value |
| `(eval (list 'setf '(da 0) 7))`, and every other operator writing a place | stores 7 | compiled: `The function (SETF DA) is undefined` |
| `(eval (list 'setf '(getf (the list *l*) :z) 6))` | stores 6 | compiled: `The variable LIST is unbound`; with `(the t *l*)` no error and nothing stored |
| `(push 2 (documentation k t))`, `documentation` and its writer methods of the program | reads the method's answer | compiled: reads nil |
| `(let ((l (list (copy-seq "abc")))) (setf (aref (car l) 0) 1) (princ-to-string l))` | signals | P1 traps (`cast failure`) where the string is printed; a literal in `l` traps at the store |
| `(rotatef (car (once *l*)))` | runs `once` | nothing runs, on every backend |

## Plan

1. The interpreter expands the symbol macros of a place, nested ones too (`(car gs)`, `(getf gs k)`, `(the list gs)`),
   before the operator's expansion (`LispEvaluator.modifyMacroExpansion`), as `UserMacroExpander.namedPlace` does for a
   `define-modify-macro` macro. A variable of the name hides it.
2. The compiled `eval`'s `_store` and `%eval-setf-expander` (`.kb/eval-runtime.md`) know the setf expanders and the
   symbol macros a form defines at run time. The program's own are carried as its macros are, where the data can name
   them; a program without one stays byte-identical.
3. `the` as a place inside a place in the rows of
   `src/main/resources/am/ik/rontolisp/macro/eval-macros.lisp` (`%eval-arguments-of`, `%eval-once-place`).
4. The rest as far as it costs no other program a byte: the read of a `documentation` place through the dispatcher
   (`.kb/clos.md`), a single `rotatef` place, a non-character stored into a string by `%aset`
   (`.kb/string-write-runtime.md`).
