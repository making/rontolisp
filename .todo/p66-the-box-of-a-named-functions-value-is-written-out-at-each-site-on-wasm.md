# The box of a named function's value is written out at each site on wasm

Difficulty: Medium

`#'name` as a value reads the function's one shared box. A module with `_funcref` calls it with the function's number;
any other module writes the lazy global out at each site (`WasmQuoteCompiler.compileSharedFunctionBox`), about 29 B more
a site. `WasmLispCompiler.emitsFuncref` is decided before Pass 2 by whether a name can be boxed at run time, not by how
many sites there are.

Measured 2026-12-25, P1 raw / `gzip -9`, `examples/llm/llm.lisp`: 833,149 / 211,695 with `_funcref`, 834,907 / 211,849
without it. The sites are the `#'eql` and `#'identity` defaults of the wrappers a module whose names are held keeps
(`DELETE`, `REMOVE-DUPLICATES`, `UNION`, `ADJOIN`: 58 to 87 B each); `_funcref` is 82 B.

## Plan

1. Measure where it pays: `_funcref` in every module of the size report, the Workers and the ci-spec sample, and the
   number of reached sites a module has. Both are known only once Pass 2 is done and the shake has run, so a rewrite of
   the finished module (one function a site calls, the box written out where a function has one site) is the likely shape.
2. The box stays one object a function: `(eq (symbol-function s) #'f)` where the program boxes by name.

Exit: no module larger, the answers of the four backends unchanged, the numbers in `.kb/`; or the measurement that says
it is not worth it.
