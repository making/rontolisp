# A module that encodes a string keeps a clock hook nothing in it reads

Difficulty: Low

The shake keeps `__ronto_set_time` while a surviving body holds an `i32.const` of the cell's address
(`.kb/wasm-export-no-wasi.md`, "Both hooks are DROPPED from a module whose program cannot use them"), and
`WasmLispCompiler.HOST_TIME_ADDR` is 224: 0xE0, the lead byte of a three-byte UTF-8 character. So every `--no-wasi`
module that encodes or decodes a string keeps the export, and the glue written for it calls it twice.

## Measured (2026-12-26, `af2294109`)

- No clock read (`i32.const 224` then `i64.load`), and the export kept: `examples/cloudflare-workers/httpbin`,
  `examples/clojure/ring-hello.clj`, a `rontolisp:http-handler` answering a constant (all `--optimize=size`), and six
  demos of `examples/browser` (`minesweeper`, `rainbow`, `webgl-battlefront`, `webgl-heat3d`, `webgl-robot-arm`,
  `webgl-solids`).
- By count 36 B of httpbin's 75,749: the export entry 20, the body 11, the function entry 1, the type 4.
- `i32.const 232` is in none of httpbin's module, `examples/cloudflare-workers/hello`'s and the ten demos'
  (`webgl-*`, `minesweeper`, `rainbow`), and no `*_ADDR` constant names 232..239. Its LEB128 is two octets, as 224's.

## Plan

- Move the cell to 232.
- `HostGlueEmitterTest` says the transport reads the clock: it does not. The checked-in `worker.js` of a Worker whose
  shaken build drops the hook loses the calls (`fixWorkerGlue`, and the glue each `build.sh` writes).
- Correct the "Trap" on 224 in the `.kb` file.

## Exit

The modules above export no `__ronto_set_time`, one that reads a clock still does and weighs what it did, and no
module grows.
