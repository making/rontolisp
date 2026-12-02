# n60. wasm-GC: a declared double-float array's elements read and stored raw

Difficulty: Medium

`bench-report/programs/matmul.lisp` declares its matrices `(simple-array double-float (* *))` and
`aik` a `double-float`. With the float declarations raw (`.kb/wasm-unboxed-locals.md`, "Declared
floats") its multiply-add computes in `f64`, but each `(aref c i j)` still answers a boxed double
that the site unboxes again through `_as_f64`, the store boxes its value to unbox it, and each
access checks its rank (`_arr_check_rank`) and its subscripts (`_idx_in`) by call: 1,150 -> 1,013
ms on wasmtime 51 (2026-12-02, load 3), against 12 ms on SBCL in the bench report.

- Measure first: split matmul's inner loop between the counters (n59), the rank and bound checks,
  and the element's box on read and on store.
- If the accesses are the cost: a rank-1 or rank-2 `aref` of an array a declaration pins to doubles
  is a raw site (the packed storage's `array.get`, no `struct.new`), and a store of a raw value
  takes it raw; the rank is the declaration's, checked once where the variable is bound. Otherwise
  rewrite this item around what is.
- A program that declares no float array compiles byte-identical; all four backends print the
  same.
