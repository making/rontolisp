# A computed element type beside a fill pointer warns of an undefined helper

Difficulty: Low

```lisp
(defun f (n et fp) (make-array n :element-type et :fill-pointer fp :initial-element 0))
(print (f 3 '(unsigned-byte 8) 2))
```

Compiled to a `.class`, a `.wasm` or a `--component` (2026-12-26), it prints `#(0 0)` as the interpreter does, but the
compile says `warning: the function %MAKE-ARRAY-ET is undefined; compiled as a call-time error`: no call of the program
reaches one. cl-utilities' `copy-array` is the program that shows it in practice.

`BuiltinFunctionWrappers.HELPER_WRAPPERS` gives `#'make-array` its full wrapper where `%make-array-et-fp` is defined, and
that wrapper calls `%make-array-et` too. The prelude splices the second for a site with neither `:fill-pointer` nor
`:adjustable`, or for a program naming `make-array` as a value or in data, so a program whose only computed
`:element-type` is beside one of them has the first alone. The field's Javadoc already says "where the two entries are
spliced".

Plan: a `HelperWrapper` names every helper its full body calls and is taken where all are defined, as a `DispatchWrapper`
is; `make-array`'s are the two. Such a program then gets the narrow wrapper (`variadicMakeArray`), which nothing in it
reaches: a name built at run time answers `The function MAKE-ARRAY is undefined` there on every compiled backend
(measured), and `'(make-array)` in data splices both helpers.

Exit: the warning is gone, and `compileClUtilitiesCopyArray` and the `GethashPlaceOrderFixture.EVALUATION_ORDER` tests
of `JvmLispCompilerTest` and `WasmLispCompilerIntegrationTest` go from `compileAndRunReported` back to `compileAndRun`,
which fails on the warning.
