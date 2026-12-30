# The literal table is measured before the index order that pays for it

Difficulty: Low

`am.ik.wasm.WasmLiteralTable.rewrite` answers its module only where it is smaller, and compares before
`am.ik.wasm.WasmIndexOrder` runs. The reader it appends has the highest function index there, so each literal's `call`
counts two bytes where the order would give it one.

Measured 2026-12-30 on one program at `--optimize=size`: both modules 75,372 B at the comparison, the table refused, and
the finished module 52,829 B where the table's is 52,770.

## Plan

1. Compare what the order would leave: count the reader's `call` at one byte, or order both candidates.
2. Extend `WasmLiteralTableTest` with a module of more than 128 functions whose table only the order pays for.
3. The corpus and the size programs: none may grow. Then `.kb/wasm-gc-strings.md` ("A literal is one object").
