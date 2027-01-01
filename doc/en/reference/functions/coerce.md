# coerce

`(coerce object result-type)`

Converts `object` to the given sequence, float, complex, character or function type. An object already of `result-type` is returned unchanged; when it is not and nothing here converts it, a `type-error` over the object and the type is signaled, so `(coerce 5 'integer)` is `5` and `(coerce "x" 'integer)` an error. `result-type` may be `'list`, `'vector`, `'string` (and their `simple-`/`base-` spellings), `'cons` (a list) and `'null` (a list that must be empty), a compound spec such as `'(vector t)` or `'(string 8)`, a float type (`'float`, `'single-float`, `'double-float`, `'short-float`, `'long-float` -- all the one double representation; `'single-float` and `'short-float` answer the binary32 nearest it, so `(coerce 1/3 'single-float)` is `0.3333333432674408`, [data types](../data-types.md)), `'complex` (a complex answers itself; a real answers [`complex`](complex.md) of itself, demoted when exact, so `(coerce 5 'complex)` is `5` and `(coerce 5.0 'complex)` is `#C(5.0 0.0)`), `'(complex part-type)` (both parts are coerced first, so `(coerce 5 '(complex single-float))` is `#C(5.0 0.0)`), `'character` (what [`character`](character.md) answers for a character designator), `'function` (a function is returned as is, a symbol resolves through [`symbol-function`](symbol-function.md), and a lambda expression becomes the closure -- a literal one directly, one built at run time as [`compile`](compile.md) `nil` answers it), or `t` (the identity). An `(and ...)` type converts by its first sequence type and is then checked whole. A [`deftype`](../macros/deftype.md) name, or a `(name args...)` of a parameterized one, resolves to what it expands to first, as the element type of a vector type too, a class object, such as `(find-class 'list)`, means what its name does, and a type that spells a length, as `'(string 8)` does, signals a `type-error` for a result of any other. A COMPUTED result type is accepted too and dispatches at runtime over exactly those families, so an expression like `(coerce seq type)` with `type` in a variable behaves the same as the literal form. A computed compound vector type builds the specialized vector the paragraphs below describe; in a compiled program that takes the program spelling `unsigned-byte`, a float type or `character` somewhere, and one spelling none of them builds a general vector. A `'string` result requires a sequence of characters. What is already of the type follows [`typep`](../macros/typep.md): a fill-pointered or adjustable character vector is no `simple-string` and is rebuilt as one, a string and a bit vector are a `vector`, so `(coerce "ab" 'vector)` is the string, and no `simple-vector` or `(vector t)`, which get a general vector of the elements. `#'coerce` is a function value too, with the same computed-type dispatch.

In a compiled program (JVM / WASM output) a lambda expression built at run time is coerced only when the program carries `compile`: when it calls `compile`, or when the coerced form itself builds the `(lambda ...)` list (a backquote template, `(list 'lambda ...)`). Otherwise it signals, as any other non-function, non-symbol does.

A vector `result-type` spelling an `(unsigned-byte 8)`, `(unsigned-byte 16)` or `(unsigned-byte 32)` element type -- `'(vector (unsigned-byte 8))`, `'(simple-array (unsigned-byte 32) (*))` -- builds a specialized vector of that element type, the same representation [`make-array`](make-array.md) and [`concatenate`](concatenate.md) produce, so `array-element-type` reports it and `typep` against the matching `simple-array` specifier answers true. Elements are stored masked to the element width. `bit` builds a bit vector, as `'bit-vector` does, and any other element type a general vector, whose element type is `t`. This is the spelling a lookup table usually takes, and a table whose elements are all literals is built at compile time on the compiled backends.

A vector `result-type` spelling one of the packed float element types -- `'(vector single-float)`, `'(simple-array double-float (*))`, `'(array bfloat16)` -- builds a packed float array of that width, the same representation [`make-array`](make-array.md) produces, so `array-element-type` reports it back. Elements are stored at the array's own width, so an integer element becomes a float and a wider one is narrowed; a non-real element is an error. `bfloat16` arrays exist on the interpreter and the JVM backend only.

A vector `result-type` spelling `character` -- `'(vector character)` -- builds a string instead, the same representation `make-array`'s `:element-type 'character` produces: `array-element-type` answers `character`, `stringp` is true, and the printed form is a normal string.

```lisp
(coerce '(1 2 3) 'vector) ; => #(1 2 3)
(coerce (vector 1 2 3) 'list) ; => (1 2 3)
(coerce "ab" 'list) ; => (#\a #\b)
(coerce '(#\a #\b) 'string) ; => "ab"
(coerce '(1 0) 'bit-vector) ; => #*10
```

```lisp
(list (coerce "ab" 'vector) (coerce "ab" 'simple-vector)) ; => ("ab" #(#\a #\b))
```

```lisp
(handler-case (coerce "x" 'integer)
  (type-error (e) (type-error-expected-type e))) ; => INTEGER
```

```lisp
(coerce '(1 2 260) '(vector (unsigned-byte 8))) ; => #(1 2 4)
(array-element-type (coerce '(1) '(simple-array (unsigned-byte 32) (*)))) ; => (UNSIGNED-BYTE 32)
```

```lisp
(coerce '(1 2) '(vector single-float)) ; => #f(1.0 2.0)
(array-element-type (coerce '(1.0) '(simple-array double-float (*)))) ; => DOUBLE-FLOAT
```

```lisp
(coerce '(#\a #\b) '(vector character)) ; => "ab"
(array-element-type (coerce '(#\a #\b) '(vector character))) ; => CHARACTER
```

```lisp
(coerce 1/4 'double-float) ; => 0.25
```

```lisp
(coerce 5 'complex) ; => 5
```

```lisp
(coerce 5.0 'complex) ; => #C(5.0 0.0)
```

```lisp
(coerce 5 '(complex single-float)) ; => #C(5.0 0.0)
```

```lisp
(funcall (coerce 'car 'function) '(1 2 3)) ; => 1
```

```lisp
(defun run-code (code) (funcall (coerce `(lambda () ,@code) 'function)))
(run-code '((+ 1 2))) ; => 3
```

```lisp
(defun convert (seq type) (coerce seq type))
(convert (vector 1 2) 'list) ; => (1 2)
```
