# An evaluated form does not find a macro a top-level `(setf (macro-function ...))` writes

Difficulty: Low

`doc/{en,ja}/guides/eval-limitations.md` says a form reaches a macro a `(setf (macro-function ...))` evaluated before it
defined. One at the program's top level is consumed by the macro pass, so the running program never writes it.
`(eval (list 'm 4))` after the definition, 2026-12-29:

| definition | SBCL 2.2.9, interpreter | compiled (P1) |
| --- | --- | --- |
| `(setf (macro-function 'm) (lambda (f e) (declare (ignore e)) (list '* 2 (second f))))` | 8 | `undefined-function` |
| `(let ((k 5)) (setf (macro-function 'm) (lambda (f e) (declare (ignore e)) (list '* k (second f)))))` | 20 | `undefined-function` |

A macro the program defines twice at top level is the last definition from the start: `(defmacro m () 1)`, `(eval (list 'm))`,
`(defmacro m () 2)`, `(eval (list 'm))` answer 1 and 2 on SBCL and the interpreter, 2 and 2 compiled (JVM, P1, component).

## Plan

1. ci-spec `eval-and-compile-run-the-macros-of-the-program` first: the rows above.
2. `UserMacroExpander`: where an evaluated form can name the macro (`CompiledAheadForms.evaluatesRegistered`), keep the `setf` in
   the program beside the replay, as `runTimeDefinition` keeps a definition in a binding form. The written function comes
   ahead of a row, so `CompiledAheadForms.writesMacro` has to know the name.
3. The first definition of a macro is its row, and `runTimeDefinition` writes a later one where it stands, as it does one
   behind a written definition (`UserMacroExpander.recordMacroDefinition` keeps the last).
4. `hello-clack`, `hello-ningle` and `httpbin` keep their bytes, or the cause is written down.
