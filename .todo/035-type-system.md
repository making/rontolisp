# Type system: what `subtypep`, `deftype` and `typep` still answer wrongly

Difficulty: Medium

`typep`, `subtypep`, `coerce`, `deftype`, `check-type`, the `typecase` family and the declarations are there
on all four backends (`.kb/declarations-type-checks.md`; `coerce` and what its errors cost in
`.kb/seq-conversion-runtime.md`, "What `coerce` answers"). What is left, from 2026-12-26: the
`types-and-classes` chapter of the ANSI suite on the interpreter, where 490 of 626 pass, and probes against
SBCL 2.2.9 that answer alike on the four backends unless it says otherwise. The chapter ran on wasm last
before `coerce` checked its types, when it failed the interpreter's rows but for a handful.

## Wrong answers first

The first two have a draft in `.todo/artefacts/035-type-system/`, beside the probe it was tried with. It
applies to `4044b455c` and answers the probe as below on the interpreter; no test and no other backend has
run it.

- **`(subtypep x 'atom)` is `nil t`, "certainly not", for every type but `atom`** (`subtypep-atom.diff`,
  `names.lisp`). SBCL answers `t` for 112 pairs of the 105 standard names that are `nil` here, 91 of them
  under `atom`. The others the draft adds: `bit` under `unsigned-byte`, the integer types under `signed-byte`,
  `null` under `boolean`, `logical-pathname` under `pathname`, `structure-class` under `class` and
  `standard-object`. It leaves 11, SBCL's own representation (a stream is a `structure-object`), and makes
  `extended-char`, the type of no value here, a subtype of every type, not the same type as `character`.
  `types.3`/`.6`/`.9a`, `keyword-`, `ratio-` and `extended-char-is-subtype-of-atom`,
  `subtypep.extended-char.1`.
  - The run-time table lists `atom` in no row but its own: an arm of the dispatch answers it, in a program
    that quotes the name. `LispMacroExpanderTest#theRuntimeSubtypepTableAnswersEveryPairAsSubtypepDoes`
    reads the rows, so it has to know that arm. Measure a program that computes a type for `subtypep`.
  - `SPECIALIZER_PARENTS` holds some of the new edges, for the order of methods: one of the two goes.
  - `(subtypep 'no-such-type 'integer)` is `nil t` too, SBCL's `nil nil`; the draft leaves it. A computed
    `no-such-type` is a subtype of itself on the interpreter, as in SBCL, and `nil t` on the compiled ones.
- **A specifier `typep` cannot take is nil where CL signals** (`typep-unknown-specifier.diff`, `typep.lisp`):
  `(typep 3 'no-such-type)`, `(typep nil 'values)`, `(typep nil '(function () t))`. `typep.error.4`-`.7`.
  - Of a literal specifier the message is known where it is compiled, SBCL's `unknown type specifier: X`, a
    plain `error`. The parts of an `or` decide in order: `(typep 3 '(or integer no-such-type))` is `T`, nil
    here. An `and` with such a part signals in SBCL whatever the parts before it answer,
    `(typep 3 '(and string no-such-type))` too: **the draft takes those in order as well, to be changed**.
    `(coerce 3 'no-such-type)` then signals the same.
  - One computed at run time stays nil: telling it from a class with no instance needs the class table, 3 KB
    of a wasm module. `check-type` takes such a type as no check, `typecase` refuses it, both as now.
  - `(typep 3 '(integer a))` and `(typep 3 '(member . 3))` do not compile, and the message is an internal one
    (`Cannot compile symbol reference: A`, a cast of `LispNil`); the draft does not touch them. They are not in
    `typep.lisp`, which compiles everywhere.
  - It moves the pins of the nil (`LispEvaluatorTest`, `JvmLispCompilerTest`, `WasmLispCompilerIntegrationTest`,
    two ci-spec cases) and `doc/{en,ja}/reference/macros/typep.md`, "matches nothing".
  - A program with a right `typep` is to keep its bytes; one that names an unknown type pays for the signal,
    as `coerce` does (169 B, 16 KB where a `handler-case` prints the error).
- **The interpreter alone answers `t` for `(eql s1)` under `(eql s2)`, and `(member s1)` under
  `(member s2)`, over two strings or two lists of the same elements** that are not one object: it takes two
  `equal` specifiers for one type. The compiled backends answer `nil t`, as CLHS and the suite have it, SBCL
  `t`. `subtypep.eql.1`/`.2`, `subtypep.member.17`/`.18`. No draft.

## `nil nil`, "cannot tell", where the answer is known

| what | rows | where |
|---|---:|---|
| intervals of `real`, `rational`, `float` and the four float types: `(subtypep '(float 0.0 10.0) '(real 0 10))`, `(subtypep '(integer 0 10) '(rational 0 10))`, bounds that meet at a zero | 73 (`subtypep.float.*` 17, `*.zero.3`-`.10` 40, `.integer.real`/`.integer.rational`/`.rational`/`.real` 16) | `IntegerTypeRange` and its Lisp twin `RUNTIME_SUBTYPEP_INTERVAL_SOURCE` read integer bounds only; the gate is `INTERVAL_HEADS` |
| `(cons a b)` under a wider or an empty `(cons c d)`: `(subtypep '(cons integer t) '(cons number t))` | 5 (`subtypep.cons.1`/`.2`/`.35`-`.37`) | the compound half |
| `(array t dims)` against other dimension lists | 4 (`subtypep.array.3`-`.5`/`.10`) | a rank above 7 is read as no array type |
| `(complex part)` | 4 (`subtypep-complex.4`/`.5`/`.7`/`.8`) | |

The float intervals are the largest single cause left in the suite, and what they cost is known in
advance: the Lisp twin travels with every program that calls `subtypep` on a computed type and spells an
interval. One that builds its intervals, by `list` or a backquote with a computed bound, does not have it:
`(subtypep (list 'integer 0 5) (list 'integer 0 9))` is `nil nil` there, `t t` on the interpreter. Measure
such a program before and after; one without must stay byte-identical. A plan for them:

- A specifier is a kind and two bounds. `integer` is below `rational` below `real`, `single-float` below
  `float` below `real`; the bounds compare with `=` and `<`, so `-0.0` is `0.0`; only the integer kinds
  close an open bound.
- An empty interval is below everything. A kind below the other leaves it to the bounds, both ways; any other
  pair is a certain no unless the two bounds of the first meet.
- `ratio` and an `and` or `or` of these stay out, as do the programs that name integer intervals alone, which
  keep the twin they have.

## `deftype` as a value and at run time

`deftype.7`-`.13`/`.15`-`.19` (12): `(deftype ...)` answers nil where CL has the name (documented);
`(eval '(deftype name (args) ...))` is no definition the compiled `eval` runs (`The function DEFTYPE
is undefined`).

## The rest

- A class object where a type goes: `(coerce x (find-class 'vector))` (`coerce.11`), a `deftype` whose body
  answers one, `(deftype k () (find-class 'integer))`: an unknown type on the four backends.
- `*-cpl` of `reader-error`, `simple-error`, `simple-type-error`, `simple-warning` (4): their class
  precedence lists differ from CL's.
- An anonymous class, `(setf (class-name c) nil)` (`type-of.8`-`.10`).
- Decided, not to do: a `(find-class 'some-structure)` is no `structure-class` (`.kb/clos.md`; also
  `all-standard-classes-are-subtypes-of-standard-object`), a vector of element type `nil` is no
  string (`string-is-not-vector-of-character.*`), `fixnum` is 63 bits on wasm too, where
  `most-positive-fixnum` is 2^30-1 (`subtypep.fixnum.integer` fails there alone), generic functions are no
  instances of `standard-generic-function`, a package's value is a keyword
  (`type-of.1`, `universe-elements-in-at-most-one-disjoint-type`; `.kb/packages.md`).
- `ignore`, `inline`, `notinline` and `optimize` have no effect: a compiler feature, not this item.
