# A function cell is a global and a compare row where a table element would do

Difficulty: Medium

A name a write by a computed name can reach has a cell, a wasm global a reference checks (`WasmFunctionCells`,
`.kb/symbol-runtime-api.md`, "A write through a computed name"). Making a binding finds the global by a chain of compares
with each name's offset, `_fc_publish`: 15 bytes a cell, and the global is 5 more. 2026-12-28, hello-ningle
(`--no-wasi --optimize=size`, 588,933 raw): 830 cells, 12,500 bytes of rows, 4,150 of globals; `(print (eval (read)))`
has 43 cells left, 650 bytes of rows.

A wasm table of `(ref null eq)` indexed by the function's number needs neither: `_lookup` of the name's offset answers
the number, and a table of nulls has no bytes per element. The class comment of `WasmFunctionCells` rejects one *array*
of cells for its speed; a table is nearer the global. `fib 40` over `i31`, every call through an entry that checks its
cell, hand-written modules, 2026-12-28:

| | direct | global | table |
|---|---|---|---|
| wasmtime 51 | 1.24 s | 1.63 s | 1.81 s |
| node 24 | 0.69 s | 0.82 s | 0.97 s |

## Plan

1. Prototype: a site reads `i32.const n; table.get`, n the function's number, which is given last
   (`WasmValueNumbers.write`), and `_fc_publish(off, binding)` is a `_lookup` and a `table.set`. A site reads its cell
   twice today (1,724 `global.get` of hello-ningle's 830 cells), and the table read is 2 to 3 bytes longer: read it once.
   Expected, not measured: some 10 KB of hello-ningle.
2. Count the cells with no number first: a name whose registry row is dead, a forwarder (`%fenv-function` reads its
   cell), a generic on a lowered built-in (two spellings, one cell). They may keep their global and row.
3. The tree shaker drops a global nothing reads, and its row with it; a table has nothing to drop. `table.get` and
   `table.set` have to pass every later pass (`WasmTreeShaker`, `WasmPeephole`, `WasmLocalCopies`).
4. Before and after: `fib 38` of a program holding `eval` (`.kb/symbol-runtime-api.md`, "Cost"), hello-ningle, the
   ci-spec corpus. Keep the globals if the speed is not worth it, and record the numbers.
