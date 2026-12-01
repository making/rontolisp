# wasm: `eql` of a quoted fixnum makes its boolean twice

Difficulty: Low

`case` expands its keys quoted, `(eql k '3)`, which `WasmEmitHelper.tryEmitLiteralComparison`
does not take for a literal (`isI31Literal` reads a `LispInteger`, not `(quote 3)`): the
general path leaves `ref.eq`, `if (result i32) i32.const 1 else i32.const 0 end` where
`(eql k 3)` is `ref.eq` alone. Measured 2026-12-01 on `examples/java/spring-di`'s Preview 1:
2,391 such sequences after a comparison (1,844 after `ref.eq`, 515 after `i64.lt_u`), some
7 B each, ~17 KB, every `case` over integers of every program.

Take `(quote <fixnum>)` as the literal, and look at where `i64.lt_u` leaves the same
sequence. Every wasm program using `case` on integers changes (smaller); the non-GC backend
(`NoGcWasmCompiler`) has its own `eql`.
