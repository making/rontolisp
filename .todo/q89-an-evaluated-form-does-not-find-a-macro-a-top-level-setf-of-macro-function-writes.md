# An evaluated form does not find a macro a top-level `(setf (macro-function ...))` writes

Difficulty: Low

`doc/{en,ja}/guides/eval-limitations.md` says a form reaches a macro a `(setf (macro-function ...))` evaluated before it
defined. One at the program's top level is consumed by the macro pass, so the running program never writes it. After
`(eval (list 'm 4))`, 2026-12-29:

| definition | SBCL 2.2.9, interpreter | compiled (P1) |
| --- | --- | --- |
| `(setf (macro-function 'm) (lambda (f e) (declare (ignore e)) (list '* 2 (second f))))` | 8 | `undefined-function` |
| `(let ((k 5)) (setf (macro-function 'm) (lambda (f e) (declare (ignore e)) (list '* k (second f)))))` | 20 | `undefined-function` |

## Plan

1. ci-spec `eval-and-compile-run-the-macros-of-the-program` first: the rows above.
2. `UserMacroExpander`: where an evaluated form can name the macro (`CompiledAheadForms.evaluatesRegistered`), keep the form in
   the program beside the replay, as `runTimeDefinition` keeps a definition in a binding form. The written function comes
   ahead of a row, so `CompiledAheadForms.writesMacro` has to know the name.
3. `hello-clack`, `hello-ningle` and `httpbin` keep their bytes, or the cause is written down.
