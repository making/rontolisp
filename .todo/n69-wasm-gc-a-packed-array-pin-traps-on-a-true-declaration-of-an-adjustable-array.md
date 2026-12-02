# n69. wasm-GC: a packed-array pin traps on a true declaration of an adjustable array

Difficulty: Medium

`DeclaredArrayTypes.pinOfSpec` gives `(vector (unsigned-byte 8))`, `(array double-float (*))` and the
other non-simple rank-1 specifiers a packed kind (`U8`/`U16`/`U32`/`FLOAT`). An adjustable,
fill-pointered or displaced array of that element type is of that type too, but on wasm-GC it is the
general representation, so the kinded access's `ref.cast` traps on a true declaration. Interpreter
and JVM answer (2026-12-02):

```lisp
(defun f (v) (declare (type (array double-float (*)) v)) (aref v 1))
(print (f (make-array 3 :element-type 'double-float :initial-element 3d0 :adjustable t)))
;; interpreter, JVM: 3.0; wasm-GC: wasm trap: cast failure
(defun g (v) (declare (type (vector (unsigned-byte 8)) v)) (aref v 1))
(print (g (make-array 3 :element-type '(unsigned-byte 8) :initial-element 3 :adjustable t :fill-pointer 3)))
;; interpreter, JVM: 3; wasm-GC: cast failure
```

- First failing test: extend `ArefRankAndSubscriptChecksFixture` (or `DeclaredFloatProgram`) with
  these shapes on every backend.
- The fix is in what a pin proves: only `simple-array` (and `simple-vector`) proves a packed
  representation; `array`/`vector` of a packed element type proves at most "an array". Measure what
  the change costs the programs that declare the non-simple forms (chipz, ironclad, the Java front
  end declares `simple-array`) before choosing between narrowing the pin and a site that tests the
  packed type and falls back to the generic access.
