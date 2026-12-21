# Type indices by use

Difficulty: Medium

`WasmIndexOrder` renumbers functions and globals by use, not types, and the outliner appends
its function types after the module's, past index 127 in the larger modules: a function of
such a type pays two bytes in the function section, and so does every type immediate naming
it. Measured 2026-12-21 (function section only, a by-use order of its own uses): rest-controller
Worker 248 types, 533 functions typed >= 128, 427 B; `httpbin-ningle` 261 / 708 / 593 B;
`yavi/Booking.java` 151 / 42 / 33 B. It is also what stops the callee merge's floors at
16 B a pair / 1 B a member: a new type there moves one of the outliner's types from 127 to
128 (`.kb/optimize-dead-code-elimination.md`, "The outliner's runs are charged").

Plan:

1. Count every use of a type index (function section, `call_indirect`/`call_ref`, block
   types, GC instructions, value types in locals, fields, globals, imports) per module.
2. Renumber types by use within what validation allows (a rec group stays together; a
   supertype before its subtypes), as `WasmIndexOrder` does functions.
3. Measure the Spring Workers, the Java examples, `size-report` and the corpus (raw and
   gzip -9); then try the callee merge with no floor again (no floor was Boot closed
   -3,322 B, Java examples -4,104 B more than 16 / 1, but `httpbin-ningle` +125).

Keep: no module larger, wasmtime output the same.
