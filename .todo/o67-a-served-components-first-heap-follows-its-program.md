# A served component's first heap follows its program at every level

Difficulty: Low

wasmtime's copying collector grows the heap only for an allocation that does not fit, so a module
grows it once as it starts (`.kb/wasm-gc-heap-pregrow.md`). A served component grows it by 1 MiB
whatever it holds, which a small program wants and a framework pays for: the Spring Boot example's
default component answers its first request in 14.9 s, in 5.9 s under
`-O gc-heap-initial-size=64MiB` (2026-12-21, wasmtime 51.0.0); one thread, 12.3 -> 6.0 s.

At `--optimize=closed` the size follows the code since 2026-12-21
(`WasmLispCompiler.GC_HEAP_PREGROW_CLOSED_SERVE_CODE_FACTOR` 2, 1 to 64 MiB; the table is in that
file). The other levels were left as they were: their code is larger for the same program (Boot
26.8 MB against 5.6), so the factor is another, and Lisp servers (cl-postgres, cl-who) are among
them.

Plan:

1. The first request by the constant, patched in one module, at default and `size`: `hello-servlet`,
   a Lisp handler of a few KB, the Clack examples, a handler loading cl-postgres and cl-who,
   `rest-controller`, Spring Boot.
2. One rule for the levels if one fits, the constant where none does.

Keep: no first request of a small server slower beyond the spread, the sizes a power of two
(`WasmGcHeapPregrowTest`).
