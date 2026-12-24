# Type system: what `subtypep`, `coerce`, `deftype` and `typep` still answer wrongly

Difficulty: Medium

`typep`, `subtypep`, `deftype`, `check-type`, the `typecase` family and the declarations are there
on all four backends (`.kb/declarations-type-checks.md`). What is left, from a 2026-12-25 run of the
ANSI suite (`ca06bd9`; 139 rows of `types-and-classes` fail on wasm, the same on the interpreter but
for a handful) and probes against SBCL 2.2.9 that answer alike on the interpreter, the JVM and wasm.

## Wrong answers first

- **`coerce` to a literal type it has no conversion for answers an object of another type instead of
  signalling**: `(coerce "x" 'integer)` is `#(#\x)`, `(coerce '(1 2) 'symbol)` `#(1 2)`,
  `(coerce 'a 'integer)` `A`, `(coerce 97 'character)` `97`, `(coerce 1.5 'integer)` `1.5`,
  `(coerce nil 'symbol)` `#()`, `(coerce '(1) 'sequence)` `#(1)`, and `(coerce "A" 'character)` `#(#\A)` where
  CL has the character. A type read at run time signals, a `simple-error` where CL has a `type-error` or, for
  `character`, the character; `(coerce 5 'list)` expects `sequence` where CL expects `list`.
  `coerce.10`, `coerce.error.2`-`.4`/`.9`. An object already of the type stays itself; a program whose
  `coerce` is right must not grow. The three sites read a `deftype` first (`ConcatenateForms.resolvedCoerce`),
  so the arm to change in `LispMacroExpander.expandCoerce`, a vector for a name it has no arm for, meets names
  no program defines alone; `LispEvaluatorTest` pins `(coerce '(1 2) 'no-such-type)` there as `#(1 2)`.
- `(coerce v 'bit-vector)` and `(coerce #*10 'simple-vector)` answer a vector of the other kind
  (`coerce.12`/`.15`).
- **`(subtypep x 'atom)` is `nil t`, "certainly not", for every type but `atom`.** Of the names it is
  wrong for all but `cons`, `list`, `sequence` and `t`. `types.3`/`.6`, `keyword-`, `ratio-` and
  `extended-char-is-subtype-of-atom`. The same `nil t` for `integer` under `signed-byte`,
  `generic-function` under `function`, `structure-class` under `class` (`types.3`).
- A specifier `typep` cannot take is nil where CL signals: `(typep 3 'no-such-type)`,
  `(typep nil 'values)`, `(typep nil '(function () t))`. `typep.error.4`-`.7`.

## `nil nil`, "cannot tell", where the answer is known

| what | rows | where |
|---|---:|---|
| intervals of `real`, `rational`, `float` and the four float types: `(subtypep '(float 0.0 10.0) '(real 0 10))`, `(subtypep '(integer 0 10) '(rational 0 10))`, bounds that meet at a zero | 73 (`subtypep.float.*` 17, `*.zero.3`-`.10` 40, `.integer.real`/`.integer.rational`/`.rational`/`.real` 16) | `IntegerTypeRange` and its Lisp twin `RUNTIME_SUBTYPEP_INTERVAL_SOURCE` read integer bounds only; the gate is `INTERVAL_HEADS` |
| `(cons a b)` under a wider or an empty `(cons c d)`: `(subtypep '(cons integer t) '(cons number t))` | 5 (`subtypep.cons.1`/`.2`/`.35`-`.37`) | the compound half |
| `(array t dims)` against other dimension lists | 4 (`subtypep.array.3`-`.5`/`.10`) | |
| `(complex part)` | 4 (`subtypep-complex.4`/`.5`/`.7`/`.8`) | |

The float intervals are the largest single cause left in the suite, and what they cost is known in
advance: the Lisp twin travels with every program that calls `subtypep` on a computed type. Measure
such a program before and after; one without must stay byte-identical.

## `deftype` as a value and at run time

`deftype.7`-`.13`/`.15`-`.19` (12): `(deftype ...)` answers nil where CL has the name (documented);
`(eval '(deftype name (args) ...))` is no definition the compiled `eval` runs (`The function DEFTYPE
is undefined`); `subtypep` of a computed `(name arg)` does not expand the definition, `typep` does.

## The rest

- A class object where a type goes: `(coerce x (find-class 'vector))` (`coerce.11`).
- `*-cpl` of `reader-error`, `simple-error`, `simple-type-error`, `simple-warning` (4): their class
  precedence lists differ from CL's.
- An anonymous class, `(setf (class-name c) nil)` (`type-of.8`-`.10`).
- Decided, not to do: a `(find-class 'some-structure)` is no `structure-class` (`.kb/clos.md`; also
  `all-standard-classes-are-subtypes-of-standard-object`), a vector of element type `nil` is no
  string (`string-is-not-vector-of-character.*`), `fixnum` is 63 bits (`subtypep.fixnum.integer`),
  generic functions are no instances of `standard-generic-function`, a package's value is a keyword
  (`type-of.1`, `universe-elements-in-at-most-one-disjoint-type`; `.kb/packages.md`).
- `ignore`, `inline`, `notinline` and `optimize` have no effect: a compiler feature, not this item.
