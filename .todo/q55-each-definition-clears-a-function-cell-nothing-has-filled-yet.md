# Each definition clears a function cell before anything can have filled it

Difficulty: Medium

A program that can write a function name the compile cannot read (`eval` of a form it reads,
`(setf (fdefinition name) ...)`) gives its `defun`s cells, and `RedefinedDefuns.rewrite` puts
`(%restore-compiled-definition 'name)` behind each of them (`.kb/symbol-runtime-api.md`). On WASM that is 14 bytes a
definition: a call with the name where the cell is not nil
(`WasmSymbolApiCompiler.compileRestoreCompiledDefinition`). 2026-12-28, Preview 1, raw:

| module | definitions | bytes | module size |
|---|---|---|---|
| hello-ningle (`--no-wasi --optimize=size`) | 1,040 | 14,559 | 614,504 |
| `(print (eval (read)))` | 208 | 2,911 | 687,553 |
| ci-spec `defstruct-options` | 85 | 1,126 | 201,932 |

hello-clack, httpbin and spring-di have none. In hello-ningle 1,029 of them stand in two top-level chunks as 159 runs
with nothing between, the longest of 211. Until a write, `_fenv` is empty and every one of these checks answers no.

## Plan

1. No check behind a definition no running form stands ahead of. Count what is left in hello-ningle.
2. A run of definitions asks once whether `_fenv` holds anything, and clears its names from a table where it does.
   About 5 KB instead of 14.5 KB in hello-ningle, estimated from the runs.
3. The JVM has the same form per definition: the class sizes, before and after.
4. ci-spec `a-defun-written-through-a-computed-name-answers-the-new-definition` and the standalone
   `a-defun-written-through-a-name-held-as-a-value` stay as they are.
