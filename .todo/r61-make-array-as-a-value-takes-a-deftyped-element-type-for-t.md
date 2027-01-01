# r61. `#'make-array` takes the name of a `deftype` for `t` in compiled output

Difficulty: Low

Measured 2027-01-02: the JVM and both wasm outputs make a general array, without a word, where the
interpreter makes an octet vector.

```lisp
(deftype octet () '(unsigned-byte 8))
(array-element-type (apply #'make-array (list 2 :element-type 'octet)))
;; interpreter (UNSIGNED-BYTE 8), compiled T
```

`(funcall #'make-array 2 :element-type 'octet)`, `'make-array` and a call with `:adjustable t` answer
the same. A `make-array` in call position is right, its element type literal or computed, and so are
`#'make-array` of `'(unsigned-byte 8)` and, in a program that also computes an element type in call
position, one with `:initial-contents`.

- `BuiltinFunctionWrappers.fullMakeArray` hands the element type to `%make-array-et` and
  `%make-array-et-fp` as it is; `makeSequenceWrapper` asks `%make-array-et-alias` first, where the
  program holds it.
- The resolver is made for a computed `:element-type` in call position alone
  (`LispMacroExpander.callsMakeArrayWithAnyRuntimeElementType`), not for `make-array` as a value.

Plan:

1. The failing line goes into the ci-spec case `make-array-element-type-resolves-a-deftype-alias`.
2. Count `#'make-array` and `'make-array` in the gate, and ask the resolver in the wrapper.
   `LibraryDefunPruner.ComputedTypes` reads the same gate: a library's `deftype` a run names by data
   (`(apply #'make-array (list 3 :element-type (read)))`) then stays too.
3. Sizes: a program with `make-array` as a value and a `deftype` an array is specialized on grows by
   the resolver. Measure hello-ningle, httpbin-ningle and an `alexandria:copy-array`.
