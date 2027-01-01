# make-sequence

`(make-sequence result-type size &key initial-element)`

Creates a sequence of the given type and size. A string type (`string`, `simple-string`, `base-string`, `simple-base-string`) builds a string like [`make-string`](make-string.md), `list` builds a list like [`make-list`](make-list.md) (so do `cons`, which signals a `type-error` for size 0, and `null`, which signals one for any other size than 0), and a vector type builds an array like [`make-array`](make-array.md): `vector` and `simple-vector` a general one, `bit-vector` a bit vector, and a type spelling an element type, such as `(vector (unsigned-byte 8))`, one of that element type. Without `:initial-element` the elements are the constructor's default: `nil`, zeros or spaces. A [`deftype`](../macros/deftype.md) name, or a `(name args...)` of a parameterized one, means what it expands to, as the element type too, and a class object, such as `(find-class 'vector)`, what its name means. A `result-type` computed at run time, in a call or through `#'make-sequence`, means what the same type written literally means, and one that names no sequence type signals a `type-error` when the call runs. A type that spells a length, as `(string 3)` does, signals a `type-error` for any other `size`.

```lisp
(length (make-sequence 'simple-string 5)) ; => 5
```

```lisp
(make-sequence 'list 3) ; => (NIL NIL NIL)
(make-sequence '(vector (unsigned-byte 8)) 3 :initial-element 1) ; => #(1 1 1)
(handler-case (make-sequence '(string 2) 3) (type-error (e) (type-error-datum e))) ; => 3
```
