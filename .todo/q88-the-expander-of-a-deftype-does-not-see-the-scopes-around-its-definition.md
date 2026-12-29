# The expander of a `deftype` does not see the scopes around its definition

Difficulty: Medium

A `deftype`'s body is a function of the environment the definition stands in (CLHS deftype), as a `defmacro`'s, a
`defsetf`'s and a `define-compiler-macro`'s are (`.kb/defmacro-backquote.md`, "An expander sees every scope its definition
stands in"). `(list (typep 3 'upto) (typep 7 'upto))` after the definition, 2026-12-29:

| definition | SBCL 2.2.9 | interpreter | compiled (P1) |
| --- | --- | --- | --- |
| `(let ((n 5)) (deftype upto () (list 'integer 0 n)))` | `(T NIL)` | unknown type specifier | unknown type specifier |
| `(symbol-macrolet ((n 5)) (deftype upto () (list 'integer 0 n)))` | `(T NIL)` | unknown type specifier | unknown type specifier |
| `(flet ((n () 5)) (deftype upto () (list 'integer 0 (n))))` | `(T NIL)` | unknown type specifier | unknown type specifier |
| `(macrolet ((n () 5)) (deftype upto () (list 'integer 0 (n))))` | `(T NIL)` | `(T NIL)` | unknown type specifier |

## Plan

1. ci-spec `typep-resolves-user-deftype` first: the rows above.
2. The interpreter: `LispEvaluator.evalDeftype` keeps the definition alone; it needs the `Environment` as `UserMacro` has it,
   and `ExpanderDefinition` a `deftype` arm, for the `flet` and the `symbol-macrolet` that rewrite a body.
3. The compile paths: a type is resolved when the program compiles, so a computed definition below the top level is expanded
   inside the scopes around it (`UserMacroExpander.inside`) and hoisted as a literal one is
   (`NestedClassDefinitions.literalTypeExpansion`; `.kb/declarations-type-checks.md`, "A `deftype` below the top level"). One
   whose expansion needs the running program stays unknown.
