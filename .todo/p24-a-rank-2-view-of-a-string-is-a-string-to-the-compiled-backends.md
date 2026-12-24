# A rank-2 view of a string is a string to the compiled backends

Difficulty: Low

```lisp
(defun ask (v)
  (print (list (stringp v) (vectorp v) (typep v 'string) (typep v 'vector) (typep v 'sequence)
               (class-name (class-of v)))))
(ask (make-array '(1 2) :element-type 'character :displaced-to "abc"))
```

2026-12-24:

| | `stringp`, `typep 'string` | `vectorp`, `typep 'vector`, `'sequence` | `class-of` |
| --- | --- | --- | --- |
| SBCL | NIL | NIL | `array` |
| JVM, every level | T | T | `string` |
| wasm, every level, and a component | T | NIL | `array` |
| the interpreter | refuses the array: "MAKE-ARRAY: a string :displaced-to target needs a rank-1 view" | | |

The same with a character vector for the target; `(make-array '(1 2) :element-type 'character)`, not
displaced, is right everywhere.

Plan:

1. Failing rows in the ci-spec case `vectorp-and-the-vector-specifier-check-the-rank`.
2. The interpreter makes the view: `Environment` answers a `LispString` for a string target and refuses
   another rank (`make-array` and `adjust-array`), and a `LispArray` displaced to a string does not alias
   it today. `stringp` of the compiled backends asks the rank of a character vector (`_charvec_p`,
   `JvmStringpCompiler`).
3. What reads a string's characters (`char`, `string=`, `princ`) refuses the array as it does another
   rank-2 one.

Exit: the four backends answer SBCL's row; no module larger that makes no such view.
