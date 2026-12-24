# p21: one table of the functions' names for `_lookup` and `_fun_name`

Taken 2026-12-24, against `4e03fc0a3`. The plan and the numbers are in the item.

- `tree.diff`: the whole change (`git apply`): `WasmFunctionNames` (the table, its three forms, the choice by
  cost), its two readers, `WasmFunctionNamesTest`, one more program of
  `WasmLispCompilerIntegrationTest#optimizedModulesPrintExactlyWhatTheUnoptimizedOnesDo`, the text of `.kb`.
  Compiled and measured with javac; no maven run has seen it (`spring-javaformat:apply` may move lines).
