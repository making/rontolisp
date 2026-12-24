# The PBKDF2 round on wasm: measurement kit

Every number of the item and of the `.kb` sections it names was taken with these, on a
precompiled component (`wasmtime compile X.wasm -o X.cwasm`, `wasmtime run --allow-precompiled
X.cwasm </dev/null`), so that a run's CPU time is the program's and not the engine's compile.

- `probes/pbkdf2-derivations.lisp.tmpl`, `probes/sha256-blocks.lisp.tmpl`: the two programs,
  `@N@` the number of 4096-round derivations and of 16,384-block digests. Compile with
  `--system-path src/test/resources/ironclad --component`; with `@N@` 0 the run is the start-up
  alone.
- `probes/wsample.py OUT PERIOD_MS X.cwasm -- wasmtime run --allow-precompiled X.cwasm`: a
  ptrace sampler of the machine code (no `perf` here: `perf_event_paranoid` is 4). It samples
  the running threads' `rip` and `rbp` chain and names a frame by the `.cwasm`'s own symbols
  (`wasm[2]::function[N]`, the core module's function index, imports included), the leaf's
  text offset beside it for `objdump -d -j .text X.cwasm`.
- `probes/wsummary.py SAMPLES FUNC_SIZES [N]`: self and inclusive samples by function, named
  through the `[func-size]` lines `-Drontolisp.wasm.debug-func-sizes=1` writes on the compile's
  standard error.
- `probes/ratio.py X.cwasm FUNC_SIZES [N]`: each function's machine bytes over its wasm bytes.
  A fused body is about 2.4, code over references 5 to 8; a body the engine repeats stands out
  (`update-sha256-block` was 16).
- `probes/fuel.sh X.wasm`: the least `-W fuel=N` a run completes with, by bisection. Fuel
  counts wasm instructions: blind to what the engine makes of them (a repeated body, a cast's
  dozen instructions).
- `probes/castonce.py IN.wat OUT.wat`: the hand edit that sized the cast of a declared vector
  before it was made (the function numbers are those of one build).
