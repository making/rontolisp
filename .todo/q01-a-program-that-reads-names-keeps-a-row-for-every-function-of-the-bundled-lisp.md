# A program that reads names keeps a row for every function of the bundled Lisp

Difficulty: Medium

A program with `eval`, `read`, `read-from-string` or a run-time `load` (`anyNameResolvable`) has a registry row for
every defun of its own **and** for every internal function of the bundled Lisp it was spliced (`registryFuncIds`, both
compilers): `%pc-walk`, `rontolisp::%gray-...-dispatch`, `%subtypep-...`. No program is told of those names
(`ImplementationNames.isInternal`), but a row keeps its function alive and, on wasm, the function's parameters boxed.
The helpers the compilers inject have none already (`.kb/optimize-dead-code-elimination.md`, "A helper the compiler
injects is call-only").

Tried on wasm, one condition in the `anyNameResolvable` arm of `WasmLispCompiler.registryFuncIds`, `--dynamic` left
out: no row for a name that `isInternal` and that `DesignatorSpellings.anySpelled` does not find. Raw / gzip -9 of the
hello-ningle Worker (`--no-wasi --optimize=size`), 2026-12-25: 756,020 / 365,367 -> 721,120 / 346,762 (**-34,900 /
-18,605**), 6,967 -> 6,425 functions. The module validates; nothing of it was run.

## Plan

1. First find what calls an internal function by a name it holds as data: `eval` of an expansion of a library's macro
   (it spells internal operators) and the rows of `eval-macros.lisp`, a file loaded at run time, swank. Those names keep
   their rows, or are spelled; a `%unspelled-quote` literal is no spelling.
2. The condition on both backends, beside what they share in `compiler/DesignatorSpellings`, and an internal name in the
   rows of `WasmLispCompilerIntegrationTest#fboundpChecksFunctionsMacrosAndSpecialForms` and
   `JvmLispCompilerTest#compileAndRunFboundp`.
3. Measure hello-clack, hello-ningle, `console/roman.lisp` (rove), HelloServlet and `console/calc.lisp`, which
   evaluates; run the ci-spec corpus, which reads and evaluates, on the four backends.

Exit: the Workers smaller; the corpus and the programs that evaluate unchanged on the four backends.
