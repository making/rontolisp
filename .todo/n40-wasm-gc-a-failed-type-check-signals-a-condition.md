# n40. wasm-GC: a failed type check signals a condition instead of trapping

Difficulty: Medium

Done (2026-12-03): `code-char` (`(MOD 1114112)`), `symbol-function`, `get`, `symbol-plist`,
`remprop` (`SYMBOL`), `fboundp`, `fmakunbound`, `fdefinition` (the function-name type) --
`.kb/error-handling.md`, "A string or symbol argument is checked".

The premise -- a failed `ref.cast` or an `unreachable` is what a typical program meets when it
tests its own error handling -- no longer holds in EH mode: built-in casts, `car`/`cdr`, the
accessors, arithmetic and (since this item) the operators taking a string or a symbol all signal
the interpreter's `type-error` there (`.kb/error-handling.md`, "A string or symbol argument is
checked" and "What still traps in EH mode", with the census). What is left, each to be decided as
one contract on all four backends, test first:

- `class-name` of a non-class traps on wasm (interpreter: `%OBJ-REF expects an instance`, JVM
  generic; SBCL: `no-applicable-method`, `class-name` being generic).
- `throw` to a tag no `catch` holds: no backend lets a handler catch it (SBCL: `control-error`).
- `progv` of a non-list answers on the compiled backends (interpreter: `simple-error`). SBCL
  2.2.9: `LIST` for a non-list or dotted symbols or values list, `SYMBOL` for a non-symbol
  element. The compiled lowering (`LispMacroExpander.expandProgvForCompile`, the shared
  `%progv-bind-runtime` walk) is where the walk can check; progv forces EH mode on wasm.
- The string designators (`string`, `string-upcase`, `string=`, ...): a `simple-error` whose text
  differs per backend (`STRING-UPCASE expects a string designator, got: 5` / `STRING expects ...,
  got: 5` / `STRING expects a string designator`). SBCL 2.2.9: `(OR STRING SYMBOL CHARACTER)`
  for a designator position (`string-trim`'s bag: `SEQUENCE`; `nstring-*`: `STRING`). Every
  compiled position goes through one `(string x)` coercion that does not know its operator
  (`strictStringDesignatorForm`, `WasmSymbolApiCompiler.compileString`, the `%string-compare`
  walk), so naming the operator means handing it down; a pass row per position would cost a
  check at every `string=` site (an inline `(OR ...)` check measured ~165 B per wasm site for
  the function-name type).
- wasm reports an operator unnamed where the program does not spell it (`union` under `MEMBER`,
  `ldb` under `LOGAND`, `character`, `nth-value` under `NTHCDR`); the other backends name it.

Not this item: the ANSI tests that end a wasm run on a VALID program (a two-way `*terminal-io*`
under the `t` designator, a broadcast stream under the pretty printer, `load` of a string stream,
a displaced packed `vector-push-extend`, `describe`) are `.todo/n66`'s. A false declaration
traps by policy (`.kb/declarations-type-checks.md`). Outside EH mode a wasm module reads a string
or symbol argument blind (`symbol-name` of 5 answers `"5"`) so that it keeps its bytes.
