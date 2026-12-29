# A type form expanded by macroexpand-1 tests only the built-in classes
Difficulty: Medium
A macro that hands back the `macroexpand-1` of a `typecase`, `etypecase`, `ctypecase`, `check-type` or `handler-bind`
(a code walker does) gets tests made against no registry (`EMPTY_CLOS_REGISTRY`): for a type that registry holds or
answers by itself -- `error`, `condition`, ..., `standard-object`, `structure-object` -- they list the built-in classes
alone, so an instance of a program's class passes. The forms themselves answer right.
2026-12-29, the interpreter, the JVM and Preview 1 alike, with `(defmacro walk (form &environment env)
(macroexpand-1 form env))` and `c` an instance of a program's `(define-condition mx-error (error) ())`, `defclass`,
`defstruct`; SBCL 2.2.9 in parentheses:
- `(walk (typecase c (error :error) (t :other)))` `:OTHER` (`:ERROR`), and so `condition`, `standard-object`,
  `structure-object`; `(walk (check-type c error))` signals (NIL); an `error` handler of a walked `handler-bind` does
  not run (it does).
- `(walk (typecase c (mx-error :mine) (t :other)))` `:MINE`: a name the registry lacks is a `typep` already.
- Compiled, the walked `handler-bind` also warns `the function %RUN-HANDLERS is undefined`: `usesRestartSystem` reads
  the surface program, where the form is an argument of the macro.
## Plan
1. One ci-spec case with the walker over the five operators and the four types.
2. Make such a test the `typep` the interpreter's is (`LispMacroExpander.typeTestIn`, `ASKED_WHERE_IT_RUNS`,
   `.kb/clos.md`) in what `macroexpand-1` reaches. `FreeVarAnalyzer` and `BuiltinMacroLowering` take the same
   registry-less expansions: a program with no walker compiles to the same bytes.
3. The size of the programs with a walker (iterate, trivia) before and after: a `typep` of a literal type should cost
   what the `typecase` arm costs.
