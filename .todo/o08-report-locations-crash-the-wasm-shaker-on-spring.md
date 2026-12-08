# `--report-locations` crashes the wasm shaker on Spring's hello world

Difficulty: Medium

`examples/cloudflare-workers/hello-mvcfn-spring`'s compile (`build.sh`'s flags, Spring
Framework 7.1's `spring-webmvc` from its sources jars) with `--report-locations=function` or
`=line` added fails before a module is written (2026-12-08, `integration` at aa3d94e6a, without
any `-Drontolisp.startup-image`):

```
java.lang.ArrayIndexOutOfBoundsException: Index 37420 out of bounds for length 37420
	at am.ik.wasm.WasmTreeShaker.markUsedTypes(WasmTreeShaker.java:842)
	at am.ik.wasm.WasmTreeShaker.dropUnreachable(WasmTreeShaker.java:552)
	at am.ik.wasm.WasmTreeShaker.shakeWithRemap(WasmTreeShaker.java:353)
	at am.ik.rontolisp.codegen.wasm.WasmLispCompiler.shakeCore(WasmLispCompiler.java:11385)
```

The same compile without the flag writes the module. A type index one past the type section is
marked: something the location tables add names a type the module does not declare, or the
section's count is read before the last type is added. Measure first: the smallest program that
fails (a shrink of the IR), whether `--optimize=size` and Preview 1 fail too, then a failing test
(`WasmLispCompilerIntegrationTest`'s report-locations cases are the place) before the fix.
