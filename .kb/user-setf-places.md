# Places of the program's setf expanders

**`eval/UserPlaces` expands every form that writes a place a `defsetf` or a `define-setf-expander` of the
program stores into**: a call of the accessor, the same inside `getf`, `the`, `ldb`, `mask-field` or `values`,
and a macro call or a symbol macro standing for one. `LispMacroExpander`'s own expansions know the built-in
places only and the compilers have no expander to ask, so the form has to be expanded before them: in
`UserMacroExpander`'s walk (all compile paths), in the interpreter's arms (`setfExpansion`,
`userPlaceExpansion`) and in `macroexpand-1` (`programPlaceExpansion`), whose answer a code walker emits. A
program with no expander never gets there (`definesSetfExpander`).

- **Order** (CLHS 5.1.2, 5.1.3; where it leaves one open, SBCL 2.2.9's): the subforms of each place once, in
  order. `setf` / `psetf`: each place's subforms, then its value; the stores last. `rotatef`: all subforms, the
  reads from the second place on, the first place's read last, the stores. `shiftf`: all subforms, the reads,
  the new value, the stores. A read-modify-write: the pushed item, the subforms, `remf`'s indicator, the read.
- **A macro call as a place** is expanded before the `setf` is, inside `getf`, `the`, `ldb`, `mask-field` and
  `values` too (`LispEvaluator.expandUserMacroPlaces`; the compile walk expands every subform first). Until
  2026-12-30 the interpreter took `(setf (getf (m x) :a) 1)` for a call of `#'(setf m)`.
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
  consumer that mentions an accessor before the consumer's own expansion (`expandForConsumer`). Before,
  `(multiple-value-list (setf (two l) (values 7 8)))` was `(7)` there and `(7 8)` compiled.
- `get-setf-expansion`: an evaluator puts `placeAwareSetfExpansion` over the prelude's function; the walk folds
  a quoted place, since a compiled program has the prelude's alone, but for one that evaluates forms storing in such
  places ([eval-runtime.md](eval-runtime.md), "A place of the program").
- An expander's lambda list is a macro's (2027-01-01): `&whole` is the place, `&environment` the symbol macros in scope at
  it (nil in the compiled `eval`, whose macros have none either), a pattern parameter a `destructuring-bind`. A name that is
  a `cl` symbol asks no other package's table: `(setf (cl:car x) v)` took the expander of a package's own `car`.
- A standard place beside a user's: every subform in a temporary, the variable of a string place through `ownString`
  ([string-write-runtime.md](string-write-runtime.md)).
- **`uiop:appendf` and `uiop:latest-timestamp-f` are `%modify` calls** (`LispMacroExpander.uiopModification`): a
  user place and a local `(setf name)` are theirs as they are `incf`'s, a call subform of the place runs once. The
  walk lowers them; the backends' `expandUiopMacro` does in a program the walk skips (one with no macro).
- **The `store-value` restart of `check-type`, `assert`, `ccase` and `ctypecase`**: the backend expands the four
  behind the walk (their type tests ask the whole class registry) and writes the store there. So the walk leaves the
  store beside the place, `(%place place (lambda (value) store))` (`macro/StoredPlaces`), as the expansion of a
  `flet` does for a place of a local function ([flet-labels.md](flet-labels.md)). An expansion asked for
  without the mode (`FreeVarAnalyzer`, the special-variable passes) has the restart when an operand says so
  (`anyIn`).
  - Restart mode is known when the walk ends (`Session.settled`); the stores leave any other program there, and one
    that names no operator of the restart system gets none (`PlaceStores.wanted`). Same bytes then, but for the JVM
    line table where a program names the system without using it: a form around such a place keeps its position.
  - Over a place the expander reads by something else than a call of the accessor, `ccase` and `ctypecase` dispatch
    on the access form in either mode, the subforms once around the loop (`UserPlaces.dispatchOn`). `check-type`
    evaluates the place as a form, as SBCL does.
  - After a store `ccase` and `ctypecase` read the place again; SBCL dispatches on the stored value (CLHS allows
    both).
- Bytes (2026-12-27): unchanged, raw / gzip -9, for hello-clack 343,659 / 174,560, httpbin 74,022 / 38,274,
  hello-ningle 714,277 / 348,146, spring-di 1,040,077 / 626,713, the four `--no-gc` proxy-wasm filters (which
  have `defsetf`s) and the JVM classes of hello-clack's `check.lisp`. `(uiop:appendf (car (once l)) (list 3))` in a
  program of its own, `--optimize=size` Preview 1: 1,146 / 747 -> 1,128 / 735; over a variable or an accessor
  call without call subforms, the same module (in the JVM class the line table gains the form's line).

Tests: ci-spec `user-setf-expander-and-defsetf`, `correctable-operators-store-value-restart`,
`a-walker-expanding-with-slots-keeps-the-names-in-scope`,
`a-symbol-macro-naming-a-user-setf-place-writes-through-its-expander`;
`LispEvaluatorTest#aCallSiteFollowsWhatItsOperatorBecomes` (an expander redefined after its site ran).
