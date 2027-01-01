# Argument evaluation order is LEFT TO RIGHT on every backend

**Invariant: the argument forms of any call, and the element forms of `list` (and of
everything lowering onto it -- backquote with unquotes, `make-array :initial-contents`), are
evaluated left to right on the interpreter, the JVM and both WASM backends.**

- A cons chain is LINKED from the last element back, so compiling each element as it is
  consumed runs side effects right to left while still producing the correct value.
- `compiler/ArgumentOrder.isOrderIndependent` decides whether an argument may be reordered;
  `Jvm/WasmListCompiler` pre-evaluate every argument that cannot into a temp, in source
  order, then link from the temps.
- `list*` takes the same path (2026-11-06), linked onto its last argument, evaluated after the
  temps: one loop, not `expandListStar`'s `cons` per argument, which cost a Java frame each on
  both compile backends. `AstOutliner.splitArguments` emits a `list*` of up to a node budget's
  arguments, and the wasm compile of the expansion overflowed `WideListStackTest`'s 1 MiB
  525 conses deep.
  `(list* x)` and `(list*)` still go through the expansion.
- Order-independent = self-evaluating literals, `nil`/`t`/keywords, `(quote DATUM)`. **A bare
  variable reference is NOT** -- an earlier argument may `setq` it.
- `rontolisp:await`-promoted reads were always correct (`WasmAwaitNormalizer` hoists them
  into sequenced bindings).

## Sibling: read-modify-write macros evaluate a place's subforms ONCE

**`incf`/`decf`, `push`/`pushnew`/`pop`, `remf`, `rotatef`/`shiftf`, `psetf` and a `define-modify-macro` macro evaluate
each subform of their place exactly once, in its turn**, on every backend, via `LispMacroExpander.PlaceTemps` (each CALL
argument of the place bound to a temp in a `let*` in front of the expansion; temp names from
`freshTemps`, which skips every name the form holds: these expansions nest).

- A literal, `(quote ...)` or `#'...` subform stays written out.
- **A VARIABLE is bound exactly where a form evaluated behind it, ahead of the expansion's last use of the place, may
  assign it** (`mayAssign`, below): a later subform, a delta, a value, `remf`'s indicator, the function `pushnew` calls,
  another place's accessor, the store into a place ahead of it (`(rotatef i (aref s i))`). Anywhere else it is written
  out: the same module, and a place the backends read by its shape. Measured 2027-01-01 over 5,934 generated forms
  (place x operator x what the subforms assign, by what spelling): none differs from SBCL 2.2.9 on any backend at
  `off`, speed, size or closed; with variables bound for a delta or an indicator alone, 1,042 did.
  - The variable of a string place goes through `ownString` under an operator that can store a character
    ([string-write-runtime.md](string-write-runtime.md)).
  - The analysis passes have no `Ctx` to ask and take every variable for one a call assigns: they bind a superset.
- **The place itself is read once where an accessor of the program reads it** (`hasProgramAccessor`), by `pop` and
  `(setf (getf place k) v)` from a temporary. A standard accessor's second read shows nothing, and a temporary for it can
  cost bytes (raw, size / speed level: `(pop (getf ..))` +11 / -111, `(setf (getf (aref ..) k) v)` +6 / -19). `pushnew`
  names its place three times and reads any place but a variable and a `slot-value` once.
  - `slot-value` runs the program's `slot-unbound` or `slot-missing` method. `(setf (getf (slot-value ..) k) v)` reads it
    once (-7 / -199), `pop` and `pushnew` twice. At the size level the sites share the read as a function, and one site
    less inlines it again: once is +28 for `pop` in `examples/console/roman.lisp`, -1, +5 and +18 for `pushnew` in the
    examples with rove (-12 and -91 at speed).
  - `pushnew`, `(setf (getf ..))` and `remf` store only where the place's list becomes another, SBCL always: a slot's
    writer called with the value the slot holds costs a CLOS program 265 to 276 bytes. The compiled eval's `pushnew` row
    is an `adjoin`, stored always (-51 to +17 at size, a `let` of the value +34 to +71).
  - What 1,856 generated forms, compiled and in `eval`, still answer otherwise than SBCL (2027-01-01): that store, the
    order of `rotatef`'s reads (ours left to right), a `rotatef` of one place, which evaluates nothing, a global symbol
    macro's subforms on the interpreter, and in the compiled `eval` the program's own places and `the` inside a place.
- **`incf`/`decf` evaluate the delta and `remf` the indicator BEFORE the place is read** (`steppedValue`, `expandRemf`:
  `(incf x (setf x 1))` is 2, SBCL's `(setq x (+ delta x))`). The compiled eval's rows alike (`%eval-step-place`,
  `%eval-row-remf`). `pushnew`'s keyword values run before the read too (CLHS 5.1.3; SBCL and the eval row: after it).
- **A `define-modify-macro` macro's call is `(%modify place 'function argument...)`** (`expandModify`), its arguments
  treated as `incf`'s delta. `UserMacroExpander` lowers it where the macro expands, the place's own macro call
  expanded first (its arguments are no subforms) and a symbol macro read as the place it names (`namedPlace`; as a
  variable it evaluated that place's subforms twice), so no pass behind it and no backend meets the operator; the
  interpreter dispatches it as `incf`, and the compiled eval has a row, which a macro the program carries needs too.
  `uiop:appendf` and `uiop:latest-timestamp-f` are such calls.
  A user place goes through its setf expansion ([user-setf-places.md](user-setf-places.md)). ci-spec
  `argument-evaluation-order-left-to-right`.
- **An argument that is itself a place stays one** (`isSubplace`: `values`, `the`, `ldb`, `mask-field`,
  the first of `getf`; CLHS 5.1.2.2-5.1.2.4), its own subforms hoisted, in `psetf` and `(setf (values ...))`
  too: read into a temporary it took the store with it (`(psetf (getf p :a) 1)`, `(push x (getf (cdr c) :k))`
  assigned nothing). A type specifier and a `(byte size position)` stay written out, the latter's subforms
  hoisted. An `apply` place hoists like a call: its `#'name` stays written out.
- **A `(values p1 ... pn)` place of `psetf`/`rotatef`/`shiftf` gives and takes a value a place**, nil for one
  too few (`valuePlaces`). ci-spec `psetf`, `rotatef`, `shiftf`, `setf-values-and-setf-through-the`.
- **`(setf (ldb|mask-field bytespec place) v)`** (`expandSetfByteField`): the bytespec, then the
  inner place's subforms (hoisted by `PlaceTemps`), then the value, each once, then `dpb` /
  `deposit-field` into the place. Before 2026-12-06 the value ran before the place's subforms and
  those ran twice, and a `mask-field` place was refused. ANSI `ldb.place.order`,
  `mask-field.place.*`; ci-spec `mask-field-and-scale-float`.

## Sibling: a setf-function place evaluates its arguments before the value

**`(setf (name arg...) value)` evaluates the arguments left to right, then the value, then
looks the function up (CLHS 5.1.2.9), on every backend**, though the call passes the value
first. `LispMacroExpander.setfFunctionCall` builds both arms of `expandSetf`'s default
branch (a `%setf-` writer a definition makes -- `defun (setf ...)`, `defmethod (setf ...)`,
a CLOS `:accessor`, the prelude's `bit`/`sbit`/`get` -- and the late-bound `#'(setf name)`), and
of an `apply` place, where the call is `apply` rather than `funcall`.

- No temporaries where the order is unobservable: every subform a constant or a read (a
  variable, `#'name`), a constant value, or (a writer a definition makes) every argument a
  constant. So `(setf (acc o) v)` / `(setf (acc o) 1)` are the bare call they always were.
- Otherwise every non-constant argument goes to a `let*` temp ahead of the value; a lone
  variable on either side is not enough (the other side may assign it, directly or through a
  closure). The late-bound arm binds the value too, so an undefined function signals after
  both. `incf`/`push` hand their `PlaceTemps` temps over as variables, so a non-constant new
  value binds them once more.
- Lite: a writer a definition makes is still looked up before the value on the interpreter,
  so a place whose own subforms redefine or `fmakunbound` it differs from SBCL (the compile
  paths bind it directly anyway); when every subform is a read, an undefined late-bound
  function is reported ahead of an unbound variable among them.

On SBCL 2.2.9, the interpreter, JVM, P1 and the component backend alike, `(setf (eo-u (f "a")) (f "b"))` / a CLOS accessor / `bit` / `get` /
`defmethod (setf ...)` agree; a value
form assigning the argument variable redirected the write; `(setf (undefined (f "a"))
(f "b"))` ran neither before signalling. Pinned by `SetfFunctionNameFixture.EVALUATION_ORDER`
(`aSetfFunctionPlaceEvaluatesItsArgumentsBeforeTheValue` in the three backend suites) and
`LispMacroExpanderTest#aSetfFunctionPlaceBindsItsArgumentsOnlyWhereTheOrderIsObservable`.

## Sibling: an indexed place reads its variables before the value

**`(setf (aref v i) value)`, the `elt` / `char` / `schar` place of a variable, `rotatef` and `shiftf` read
the array and the subscript before a form after them runs** (CLHS 5.1.1.1; Java's `z[q] = q = 2`, JLS
15.26.1). The store through a variable is a `stringp` dispatch that names both once the value ran, so
`expandSetf` binds each ahead of it where `mayAssign` says the value can change it: the value assigns the
variable in its own text (`AssignedVariables`), or runs code (`!storesNothing`) and the variable is one a
call reaches -- the backends' `Ctx.assignableByCall` (a special, a global, a captured local); on the
interpreter, which cannot tell, any. An immutable string's copy still goes to the variable while it
holds what was read (`scharSetThrough`, the interpreter's `evalScharSet`). `rotatef` / `shiftf`: `PlaceTemps`, above.

- **Trap: a form bound ahead of a dispatch must come after what the dispatch names.** Binding the value
  alone (2026-12-02 to 2026-12-25) made `(let ((v (vector 0 1 2)) (i 0)) (setf (aref v i) (setq i 2)) v)`
  `#(0 1 2)` on every backend, SBCL `#(2 1 2)`; 18 to 20 of 37 forms, and 20 of 34 lines of a Java program on
  the interpreter (a compiled Java array is typed, so its store is `%aset`, in order).
- Bytes: the 14 CL and 5 Java programs measured, hello-mvcfn-spring's and rest-controller's Workers compile
  identically: `storesNothing` has to know every operator a front end's index is made of
  (`%mask-signed-field`), or a loop's `a[++i] = f(x)` binds its array. The interpreter pays nothing for the
  two more bindings when they are ONE `let` with the value (1.3 s for 3,000,000 stores); as nested `let`s
  +60 %.

Pinned by ci-spec `argument-evaluation-order-left-to-right`, `GethashPlaceOrderFixture.EVALUATION_ORDER`'s last eight
rows, java-spec `a-compound-assignment-evaluates-its-place-once` and `LispMacroExpanderTest`'s string-write case.

## Sibling: a `gethash` place evaluates key, table, default, then the value

**`(setf (gethash key table [default]) value)` and a `gethash` read evaluate their operands
left to right on every backend**, the place's default included though a write never stores
it. Until 2026-10-07 the interpreter and the JVM never evaluated a `setf` default
(`LispMacroExpander.expandSetf` lowered the place to `(%puthash key table value)` and dropped
it), and P1 and the component evaluated `%puthash`'s value before its table and a read's
default before its table (`(setf (gethash (f "a") (f "b" h)) (f "c" 2))` was SBCL 2.2.9 and
interpreter/JVM `abc`, P1/component `acb`; the read `(gethash (f "a") (f "b" h) (f "x" 0))`
was `abx` and, on P1/component, `axb`).

- `expandSetf`: a constant or a read default is dropped, as before; any other default leads the
  value, `(%puthash key table (progn default value))`, so no temporary is bound.
- `WasmHashTableCompiler.compilePut` / `compileGet`: the table is evaluated into a temporary
  ahead of the value / default, and its type check follows them (a non-table signals after the
  value ran, as in SBCL), unless the order is unobservable -- the later operand a constant, or
  both a variable or constant (`isOrderFreeAfterTable`). Those sites emit what they did
  before; the JVM, being stack-based, was already in order.
- `incf`/`push` through such a place bind the default once with `PlaceTemps`, so it already ran.
- `(setf (getf place k default) v)` is alike (2026-12-24): `place`'s subforms once (`PlaceTemps`; they ran
  for the search and again for the store), then `k`, an effectful default, `v`.

Pinned by `GethashPlaceOrderFixture.EVALUATION_ORDER` (`aGethashPlaceEvaluatesItsSubformsLeftToRightIncludingTheDefault`
in the three backend suites; the fixture also covers a variable the value or default
reassigns, and a non-table with a traced value) and
`LispMacroExpanderTest#aGethashPlaceKeepsAnEffectfulDefaultAheadOfTheValue`.

## Sibling: keyword values and a two-call operand pair evaluate in the call's order

**`make-array`, `fill` and `replace` keyword values, `getf`'s plist and indicator, `logbitp`'s
index and integer, and `constantp`'s environment evaluate left to right on every backend**,
the interpreter's order. The backends read the values in an order of their own, observable only
when two forms are calls, so a call without two non-quiet forms (`LispMacroExpander.isQuietForm`:
literals, variables, `getf`/`if`/`car`/... over those) keeps its bytes -- the first-class
`make-array` wrapper spells `:adjustable` before `:fill-pointer`, and a hoist there changed
`calc`'s JVM class. `hoistMakeArrayKeywords` binds a `make-array` call's non-inert forms in a
`let*` only when its computed values are out of `MAKE_ARRAY_KEYWORDS`' order (the backends' own);
`fill`/`replace` reuse `KeywordTail`; `getf` binds the plist before the indicator, JVM `logbitp`
swaps after pushing the index first. Pinned by `GethashPlaceOrderFixture.EVALUATION_ORDER`'s last
nine rows (a `getf` place's among them; ANSI `make-array.order.1`/`.2`, `getf.order.1`/`.2`, `fill.order.3`, `replace.order.3`,
`logbitp.order.1`, `constantp.order.2`). 2026-12-03: `calc`, `sorting`, `word-frequency`,
`mandelbrot`, `contact-book`, `llm`, `nn-vec`, `life` compile byte-identically on P1, component
and JVM.

## Sibling: an argument the operator has no use for is evaluated all the same

**Invariant: a form in an argument position runs in its place, whatever the operator does with the
value, on every backend**: a keyword it does not read (`make-hash-table`'s `:size`, `make-string`'s
`:element-type`), one `:allow-other-keys` admits, `read-char`'s `recursive-p`, `documentation`'s
operands, `proclaim`'s declaration. `macro/IgnoredArgument` takes the form out of the call:

- `drop`, at both backends' call dispatch: the positional ones (`POSITIONS`) and the tails a backend
  takes apart itself (`TAIL_STARTS`). `dropKeywords`: every expansion, through `keywordTailError`, and
  `boundsInCallOrder`. A keyword of its own an operator does not read is an `UNREAD_KEYWORDS` entry.
- The form moves behind the nearest computed argument before it (`prog1`), else in front of the call
  (`progn`), so the literal a lowering folds -- a dimension, a type, `#'<` -- stays where it is. A call
  whose ignored values are constants stays as written -- but for `open` and `close`, whose lowerings
  take no such pair (`TAKES_READ_PAIRS_ONLY`); a quiet variable (`isQuietVariable`) is left out.
- **Only a quoted `:element-type`, or `t`, is a type** (`isRuntimeElementType`): `(nth 1 types)`,
  `(unsigned-byte 8)` and a variable named `character` are forms, as on the interpreter and SBCL.
- **`proclaim` is a function: a walk may skip a `declaim`, never `proclaim`'s argument** (a quoted one
  ends the walk by itself). Skipped by `FreeVarAnalyzer`, a closure's variable read nil inside it.
  `expandProclaim` answering nil is the test for a literal declaration (`LibraryDefunPruner`,
  `DefvarGuards`, `NoGcTopLevel`).
- Pinned by ci-spec `argument-evaluation-order-left-to-right`,
  `gray-stream-unbounded-write-passes-integer-bounds` and the `IgnoredArgumentFixture` trio. 2026-12-25:
  no module of the size report changes a byte.

## An operation applies after its operands

**Invariant: an operation applies -- and signals -- only once every argument is evaluated,
and an inner operation applies before its outer one's later arguments run; nothing
evaluated later may run before an earlier operation signals, exit before it, or store
into what it reads.** The interpreter does this by construction (CLHS 3.1.2.1.2.3). The
compiled fast paths evaluated in orders of their own until 2026-10-07: the unboxed float
paths converted (`_dbl`, `_as_f64`) each operand before the next ran, the JVM reported an
inner float-literal operation under the outer operator, integer fusion evaluated every
leaf before applying anything, and the two-argument `log` of a complex-capable program
took the number's logarithm before evaluating the base. So `(+ a (progn (princ "z") 1.5))`
lost its output, `(block nil (+ (* 2 a) (return 5)))` returned instead of signalling, and
`(+ (aref v 0) (progn (setf (aref v 0) 99) 1))` answered 100.

SBCL 2.2.9 (measured 2026-10-07) agrees for every binary operation, every inner operation
and every exit, and an earlier operation's condition wins over a later argument's.
The generic n-ary fold applied each step as it went until the same day: `(/ a 0 (f))`, and
`+ - *` wherever fusion declined (`--optimize=size`, a complex literal), signalled before
`(f)` ran. Its steps now wait like the float site's conversions (`FloatFold.waiting`), and a
float site's exact prefix (`.kb/jvm-double-arithmetic.md`, "The exact prefix") is that same
fold.
Compiled n-ary arithmetic is its one difference: `(+ 1.5 a (f))` is source-transformed to
`(+ (+ 1.5 a) (f))` and signals before `(f)` runs, while its own full call
(`notinline`, `funcall` of the symbol, `eval`) evaluates `(f)` first. Every backend here
follows the interpreter, i.e. CLHS and SBCL's full call.

The shared predicates live in `compiler/ArgumentOrder`:

- `isQuiet(form, quietVariable)`: a constant, or a read of a variable that cannot fail --
  a lexical one, or a global whose read tests no UNBOUND marker and is not dynamically
  bound (`JvmArithCompiler.isQuietVariable`, `WasmArithCompiler.isQuietVariable`: the
  read emission's own unbound test decides, so a global that comes to carry the marker
  stops being quiet with it).
- `isRealValued(form)`: a number literal or an arithmetic call -- converting its value
  cannot signal once it returns.
- `integerArithmeticVariables(form, quietVariable)`: integer arithmetic over quiet
  variables, which cannot signal once each holds an integer (fusion's leaf guard).

A float site (`JvmArithCompiler.compileOperands`, `WasmArithCompiler.compileOperands`, the
plan in `compiler/FloatFold.waiting`) holds back only an operand whose conversion -- or, for a
boxed operand, generic step -- can fail and that has an observable operand after it; those, up to the last observable one, wait in temporaries and convert in order
afterwards, every other operand converts where it stands. An inner float-literal operation
is applied where it stands, under its own operator (inlined raw: on the JVM its `_dbl`
calls go through its own operator's wrapper). Why this shape: the conversion is the
only step that moves -- the same calls on the same values, no test and no allocation added
-- and a temporary costs no machine work once compiled. A site without such a pair emits
what it did before, so float code whose operands are literals, declared floats and
arithmetic (the hot shape) is untouched. Rejected: deferring every site's conversions
(temporaries at every float site, bytecode a hot method's inlining budget pays for), and a
type test of each operand before the later ones run (work on every evaluation). Fusion's
order is `.kb/jvm-int-fusion.md` / `.kb/wasm-int-fusion.md`, "The interpreter's order".

## Tests
ci-spec `argument-evaluation-order-left-to-right` and
`array-operations-enablement-language-group` (four backends);
ci-spec `argument-forms-evaluate-left-to-right`,
`LispEvaluatorTest#aPlaceSubformEvaluatesOncePerReadModifyWriteMacro`.
The operation order: `FastPathEvaluationOrderFixture` (`LispEvaluatorTest`,
`JvmLispCompilerTest` and `WasmLispCompilerIntegrationTest#...FastPathsKeepTheInterpretersEvaluationOrder`:
a complex-free program under handlers, one without handlers, a complex-capable one; every
level, P1 and component) and ci-spec `fast-paths-keep-the-evaluation-order`; the generic
fold's held-back steps: `ExactPrefixFloatFoldFixture`'s traced rows.
