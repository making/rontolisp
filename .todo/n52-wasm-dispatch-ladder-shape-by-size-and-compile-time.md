# wasm: a dispatch ladder's shape by its size and by what it costs Cranelift

Difficulty: Medium

A `funcall` ladder is one flat `br_table` over every funcId up to the largest, paged
(8-bit digits) only past `DISPATCH_PAGE_BUDGET_BYTES` (128 KiB): the gate keeps the hot
path's ladders one call deep (`.kb/wasm-function-body-size.md`, "Keeping the dispatch ladder
bounded"). Measured 2026-12-01 on `examples/java/spring-di` (maxFuncId ~14,000, wasmtime
51, 64 cores):

- Its five flat ladders hold 171 KB of the module's code, most of it labels for funcIds no
  case of that arity has. Every ladder paged past 16 KiB: the dispatchers 267 -> 195 KB,
  the module -93 KB.
- Cranelift compiles functions in parallel, so the no-cache start-up is the largest
  function's compile when one stands out. A flat arity-1 ladder of 104 KB (the class
  objects' tests made one table, `.kb/java-frontend.md`, "The class objects' tests as one
  table") took `wasmtime compile` 1.69 -> 3.32 s wall for the same 40 s of CPU, the
  start-up without the cache 1.73 -> 2.80 s; paged past 16 KiB, 1.61 s.
- So a change removing many lambdas of one arity can flip that ladder from paged to flat
  and slow every no-cache start-up of the program: the trap any further cut of spring-di's
  lambdas meets first.

To decide: the shape by the smaller body, or by a bound on a flat body's size well under
the gate, against the cost of one more call on a paged ladder's dispatch (the `funcall`,
`mapcar`, `sort` hot path; `bench-report/` measures it). Measure the shipped examples and
the bench report before and after; a program whose ladders stay flat keeps its bytes.
