# A `define-modify-macro` below the top level is an undefined function on the compile paths

Difficulty: Low

```lisp
(let ((n 1)) (define-modify-macro addf (x) +) (print n))
(when t (define-modify-macro mulf (x) *))
(let ((v 3)) (addf v 4) (print v) (mulf v 2) (print v))
```

SBCL 2.2.9 and the interpreter print `1 7 14` (2026-12-29); compiled, `DEFINE-MODIFY-MACRO`, `ADDF` and `MULF` are warned
undefined and the program ends at line 1. A `defsetf`, `define-setf-expander` and `defmacro` there work (`.kb/defmacro-backquote.md`,
"below the top level").

## Plan

1. Extend the ci-spec case `user-setf-expander-and-defsetf` or the one of the nested `defmacro` with the program above.
2. Take it as the nested `defmacro` it expands to (`LispMacroExpander.expandDefineModifyMacro`) in
   `UserMacroExpander.registerNestedDefinitions` and the walk, so that the calls behind it expand and an evaluated form finds it
   (`CompiledAheadForms.defineNestedMacro`).
