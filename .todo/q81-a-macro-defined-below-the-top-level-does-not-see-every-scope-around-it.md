# A macro defined below the top level does not see every scope around it

Difficulty: Medium

The expander of a `defmacro` or a `define-modify-macro` is a function of the environment the definition stands in (CLHS
defmacro). It sees the constant `let`s and the `macrolet`s around it (`.kb/defmacro-backquote.md`, "A `defmacro` below the top
level"), not the symbol macros and the local functions. SBCL 2.2.9 against the rest, 2026-12-29:

| definition, then the call | SBCL | interpreter | compiled |
| --- | --- | --- | --- |
| `(symbol-macrolet ((x 5)) (defmacro m () x))`, `(m)` | 5 | `x` is unbound | the compile fails |
| the same, `(eval (list 'm))` | 5 | `x` is unbound | 5 |
| `(flet ((h (x) (list '* 3 x))) (defmacro m (x) (h x)))`, `(m 7)` | 21 | `h` is undefined | the compile fails |
| the same, `(eval (list 'm 7))` | 21 | `h` is undefined | 21 |
| `(flet ((twice (x) (list :local x))) (defmacro m (x) (list 'quote (twice x))))` over a macro `twice`, `(eval (list 'm 1))` | `(:LOCAL 1)` | `(1 1)` | `(:LOCAL 1)` |

## Plan

1. ci-spec `defmacro-user-macros` first: the rows above.
2. The interpreter: a macro function calls through the environment of its definition (`LispEvaluator.makeUserMacro` has it),
   and `UserMacroExpander.seeingSymbolMacros`, which closes a `macrolet` definition over the symbol macros, fits here too.
3. The compile paths follow the interpreter: `UserMacroExpander.registerNestedDefinitions` replays the definition inside the
   `symbol-macrolet`s and the `flet`s and `labels`' around it as it does inside the `let`s. A definition in a `flet` only runs
   when its macro is called, so a local function that needs the running program fails the call, not the replay.
