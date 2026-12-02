# n40. wasm-GC: a failed type check signals a condition instead of trapping

Difficulty: Medium

The premise -- a failed `ref.cast` or an `unreachable` is what a typical program meets when it
tests its own error handling -- no longer holds in EH mode: built-in casts, `car`/`cdr`, the
accessors, arithmetic and (since this item) the operators taking a string or a symbol all signal
the interpreter's `type-error` there (`.kb/error-handling.md`, "A string or symbol argument is
checked" and "What still traps in EH mode", with the census). What is left, each to be decided as
one contract on all four backends, test first:

- `code-char` of a non-integer traps on wasm (interpreter: unnamed `INTEGER` type-error, JVM:
  `the value is not of the expected type`), and `(code-char -1)` answers on all four where SBCL
  refuses `(MOD 1114112)`: one range check, `CODE-CHAR: The value X is not of type (INTEGER 0
  (1114112))`?
- `class-name` of a non-class traps on wasm (interpreter: `%OBJ-REF expects an instance`, JVM
  generic; SBCL: `no-applicable-method`, `class-name` being generic).
- `throw` to a tag no `catch` holds: no backend lets a handler catch it (SBCL: `control-error`).
- The function-name operators `fboundp`, `fmakunbound`, `symbol-function`, `fdefinition` of a
  non-name: the compiled backends answer nil or `Not a function: X`, the interpreter a
  `simple-error` (SBCL: a `type-error` / `Invalid function name`). The type is `(OR SYMBOL (CONS
  (EQL SETF) (CONS SYMBOL NULL)))`, so the check is no `%check-symbol`.
- `get`, `symbol-plist`, `remprop` of a non-symbol answer nil on all four (ANSI `get.error.4`,
  `symbol-plist.error.3`, `remprop.error.4` expect a `type-error`); `progv` of a non-list answers on
  the compiled backends.
- The string designators (`string`, `string-upcase`, `string=`, ...): a `simple-error` whose text
  differs per backend (`STRING-UPCASE expects a string designator, got: 5` / `STRING expects ...,
  got: 5` / `STRING expects a string designator`).
- wasm reports an operator unnamed where the program does not spell it (`union` under `MEMBER`,
  `ldb` under `LOGAND`, `character`, `nth-value` under `NTHCDR`); the other backends name it.

Not this item: the ANSI tests that end a wasm run on a VALID program (a two-way `*terminal-io*`
under the `t` designator, a broadcast stream under the pretty printer, `load` of a string stream,
a displaced packed `vector-push-extend`, `describe`) are `.todo/n51`'s cause 7. A false declaration
traps by policy (`.kb/declarations-type-checks.md`). Outside EH mode a wasm module reads a string
or symbol argument blind (`symbol-name` of 5 answers `"5"`) so that it keeps its bytes.
