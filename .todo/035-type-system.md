# Type system: what `deftype` and the type operators still refuse

Difficulty: Medium

What `subtypep`, `typep` and `deftype` answer, and what a program pays for it, is in
`.kb/declarations-type-checks.md`. Of the 627 tests of the ANSI suite's `types-and-classes`, 607 pass on the
interpreter, 595 on the JVM and 594 on wasm (2027-01-01). Every row that fails is named below. Nothing left is
a silent wrong answer but the array types'.

## `deftype` at run time, compiled

- `(eval '(deftype name (args) ...))`: the compiled `eval` defines no type, `The function DEFTYPE is undefined`.
  `deftype.7`-`.13`/`.15`-`.19` (12 rows, which pass on the interpreter).
- A `(name args...)` of a parameterized `deftype` that the program computes,
  `(defun f (x n) (typep x (list 'upto n)))`, is a type only where the program spells that very specifier:
  `unknown type specifier: UPTO` from `typep` and `coerce`, `nil nil` from `subtypep`. The expander runs in the
  macro pass and is not in the module. Putting it there must cost nothing in a program that computes no such
  specifier; `LispMacroExpander.compoundTypeParts` already finds the heads a program builds lists of.

Both want the same thing, an expander the running program can call.

## The rest

- A class object where a type goes: `(coerce x (find-class 'vector))` is a `type-error` (`coerce.11`), and a
  `deftype` whose body answers one, `(deftype k () (find-class 'integer))`, names an unknown type. `typep` and
  `subtypep` take one.
- `(typep (vector 1) '(vector no-such-type))` is `T`, the element type upgrading to `t`; SBCL signals.
- `(make-array 2 :element-type 'short-float)` and `'long-float` upgrade to `t`, `'single-float` and
  `'double-float` to themselves, though each pair is one type here. CLHS 15.1.2.1 has the upgrade of a subtype be
  a subtype. `subtypep` of two array types follows `make-array` (`macro/ArrayTypeShape`, `%subtypep-element`).
- An anonymous class, `(setf (class-name c) nil)`: `make-instance` of it signals, so `type-of` of an instance
  has no class object to answer (`type-of.8`-`.10`).

## Decided, not to do

- A `(find-class 'some-structure)` is no `structure-class` (`.kb/clos.md`;
  `structure-object-is-in-structure-class`, `all-standard-classes-are-subtypes-of-standard-object`/`.2`).
- Generic functions are no instances of `standard-generic-function` (`standard-generic-function.1`/`.2`/`-cpl`,
  `all-standard-generic-functions-are-instances-of-that-class`).
- A vector of element type `nil` is no string (`string-is-not-vector-of-character.1`/`.3`/`.5`,
  `simple-string-is-not-simple-1d-array-of-character.1`/`.3`/`.5`).
- A float is a double and `single-float` a subset of its values, so `short-float` is under `long-float` and not
  the other way round (`subtypep.float.2`).
- `fixnum` is 63 bits on wasm too, where `most-positive-fixnum` is 2^30-1 (`subtypep.fixnum.integer`, there
  alone).
- A package's value is a keyword (`type-of.1`, `universe-elements-in-at-most-one-disjoint-type`;
  `.kb/packages.md`).
- A computed list that is no specifier, `(list 'integer 'a)`, signals on the interpreter and is read as far as it
  goes by a compiled program (CLHS leaves it undefined; `doc/en/reference/macros/typep.md`).
- `ignore`, `inline`, `notinline` and `optimize` have no effect: a compiler feature, not this item.

An array type whose element is a class object: `(subtypep (list 'vector (find-class 'character)) '(vector character))` is
`T T` in SBCL and compiled, `NIL T` on the interpreter (2027-01-01).
