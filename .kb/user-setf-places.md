# Places of the program's setf expanders

**`eval/UserPlaces` expands every form that writes a place a `defsetf` or a `define-setf-expander` of the
program stores into**: a call of the accessor, the same inside `getf`, `the`, `ldb`, `mask-field` or `values`,
and a macro call or a symbol macro standing for one. `LispMacroExpander`'s own expansions know the built-in
places only and the compilers have no expander to ask, so the form has to be expanded before them: in
`UserMacroExpander`'s walk (all compile paths) and in the interpreter's arms (`setfExpansion`,
`modifyMacroExpansion`). A program with no expander never gets there (`definesSetfExpander`).

- **Order** (CLHS 5.1.2, 5.1.3; where it leaves one open, SBCL 2.2.9's): the subforms of each place once, in
  order. `setf` / `psetf`: each place's subforms, then its value; the stores last. `rotatef`: all subforms, the
  reads from the second place on, the first place's read last, the stores. `shiftf`: all subforms, the reads,
  the new value, the stores. A read-modify-write: the pushed item, the subforms, `remf`'s indicator, the read.
- **A place of several store variables** takes them from the value form's values. As one of the places of
  `values`, and under `incf` and its like, the first variable takes the value and the others nil.
- **Names**: the expander comes before a global macro of the name (CLHS 5.1.2.7), a local macro or function
  before the expander. Behind a local function the place is `#'(setf name)`'s; a local `(setf name)` alone hides
  nothing. The walk reads `shadowedMacros` (so `withShadowedMacros` holds names with an expander too) and
  `UserMacro.local`. The interpreter has lowered its locals when it runs the form, so it walks an
  `flet`/`labels` that mentions an accessor first (`preExpandLocalMacros`).
- `setq`, `psetq` and `multiple-value-setq` of a symbol macro standing for a user place are a `setf` (CLHS); a
  `with-accessors` variable likewise.
- **Trap: a multiple-value consumer settles a `setf` as one value** (`settleTail`), so the interpreter walks a
  consumer that mentions an accessor before the consumer's own expansion (`expandUserStores`). Before,
  `(multiple-value-list (setf (two l) (values 7 8)))` was `(7)` there and `(7 8)` compiled.
- `get-setf-expansion`: an evaluator puts `placeAwareSetfExpansion` over the prelude's function; the walk folds
  a quoted place, since a compiled program has the prelude's alone.
- A store into a string literal writes the copy back to the variable, so the first argument of `aref`, `char`,
  `schar`, `elt` and `row-major-aref` stays a variable (`STRING_PLACES`) unless the form assigns it.
- **Not covered on the compile paths** (2026-12-26, `The function (SETF ACC) is undefined`): the `store-value`
  restart of `check-type`, `assert`, `ccase` and `ctypecase`, and `uiop:appendf` / `uiop:latest-timestamp-f`.
  The backend writes their `(setf place ...)` after the walk.
- Bytes (2026-12-26): unchanged, raw / gzip -9, for hello-clack 346,553 / 174,686, httpbin 74,096 / 38,313,
  spring-di 1,052,124 / 625,376, hello-ningle, zlib, the four `--no-gc` proxy-wasm filters (which have
  `defsetf`s) and the JVM classes of hello-clack's `check.lisp`.

Tests: ci-spec `user-setf-expander-and-defsetf`,
`a-symbol-macro-naming-a-user-setf-place-writes-through-its-expander`;
`LispEvaluatorTest#aCallSiteFollowsWhatItsOperatorBecomes` (an expander redefined after its site ran).
