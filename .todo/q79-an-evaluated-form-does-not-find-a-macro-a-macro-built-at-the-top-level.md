# An evaluated form does not find a macro whose top-level definition a macro built

Difficulty: Medium

A form built at run time expands the macros the program defines at its top level (`UserMacroExpander.recordMacroDefinition`,
`.kb/eval-runtime.md`, "A macro of the program") and below it. Two definitions at the top level are neither: one a macro
expands to, and a `let` or a `flet` of nothing but macro definitions. `(eval (list 'm))`, 2026-12-29 (compiled is the JVM, P1
and the component):

| definition | SBCL 2.2.9, interpreter | compiled |
| --- | --- | --- |
| `` (defmacro defmac (name v) `(defmacro ,name () ,v)) (defmac m 11) `` | 11 | `undefined-function` |
| `` `(progn (defmacro ,name () ,v) (defvar *seen* ',name)) `` built by a macro | 11 | `undefined-function` |
| `(let ((k 6)) (defmacro m () k))` | 6 | `undefined-function` |

The same holds for a `define-modify-macro`. A call in the program's code expands in every row. A `flet` whose definition calls
the local function is one more, once the call in the program's code works (`.todo/q81`).
`doc/{en,ja}/guides/eval-limitations.md` says a form reaches "a macro the program defines, at its top level or below it".

## Plan

1. ci-spec `eval-and-compile-run-the-macros-of-the-program` first: the rows above.
2. `stripDefmacroDefinitions` consumes them all. A bare one is a row like a top-level one's: hand the session's
   `recordMacroDefinition` to it. One in a `let` needs its bindings when it runs: where a form can name the macro
   (`CompiledAheadForms.defineNestedMacro`), keep the form with the function written there, beside the replay.
3. Sizes: a spliced system's macros select no row, a program's own do. `hello-clack`, `hello-ningle` and `httpbin` have to
   keep their bytes, or the cause is written down.
