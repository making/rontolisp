# n41. The cost of a non-local exit on V8

Difficulty: Low

Non-local exits on wasm-GC use `try_table`/`throw_ref` in EH mode (`.kb/error-handling.md`), and
the performance notes are measured on wasmtime (Cranelift). The browser playground and edge hosts
such as Cloudflare Workers run on V8, where a throw may cost much more than a branch.

- Measure only: a loop of `return-from`/`throw`/`handler-case` exits at a few depths, compiled once,
  run on wasmtime and on Node 24 (`node:wasi`). Record ns per exit and the ratio to a plain return
  in `.kb/error-handling.md`.
- If V8 is an order of magnitude slower and a real program pays it, rewrite this item around an
  alternative lowering (e.g. a sentinel return checked by the caller for exits that do not cross a
  foreign frame) with its size cost; otherwise close it with the numbers.
