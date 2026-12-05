# A program function named like a compile-path internal is silently shadowed

Difficulty: Medium

A program that defines or `rontolisp:wasm-import`s a function whose name the compile paths
also claim for an internal operator loses its calls to the internal one, and the error, if
any, names the internal one. Observed: a `--no-gc` program importing rontolisp:memory's
`string` as `'%string` (the wasm-import reference's example, until it was renamed
`%memory-string`) failed with `--no-gc: string takes one argument in ...`, because
`NoGcWasmCompiler`'s operator dispatch claims `%STRING` (`LispNames.STRING_RAW`, the
designator coercion `LispMacroExpander.designatorCoercion` emits) before the program's own
function. Even routed to the program's function, the coercions the expander emits as
`(%string x (%unspelled-quote OP))` would then call the program's import.

Names are compared by symbol name, so a program cannot avoid the clash by its package.

## Plan

- Measure which internal names a program can collide with on each backend (interpreter,
  JVM, wasm-GC, `--no-gc`): a `defun` / `wasm-import` / `wit-import` of `%STRING` and of a
  few other `%`-names the expander emits.
- Decide between (a) refusing such a definition at compile time with a message naming the
  clash, and (b) keeping the expander's emitted operators in a namespace a program cannot
  spell. Prefer the one that keeps every backend identical and costs no bytes on programs
  that do not clash.
- Pin it with an existing test (`WasmImportCompiler` / `--no-gc` tests) before changing it.
