# `random` draws from a generator inside the program, seeded once from the host

`(random n)` is a PSEUDO-random draw from a generator the program CARRIES, on every backend; a
host call per draw is the defect this file prevents. Entropy is a SEPARATE API:
`rontolisp::%random-byte` behind `rontolisp:random-bytes` calls `random_get` (wasm) /
`SecureRandom` (JVM, interpreter) per byte, `rontolisp::%random-long` once for all 64 bits of
one such call, and answering either from the generator below is a security regression. The
Java subset's `SecureRandom.nextBytes` draws through the first (`%java-random-fill`), its
other draws and `UUID.randomUUID()` through the second ([java-frontend.md](java-frontend.md),
"java.security and javax.crypto" and "`java.util.UUID`"). Two `%random-long` against sixteen
`%random-byte`, a UUID: 71 B of P1 less, 0.43 against 2.9 us (2026-12-26, wasmtime).

| backend | generator | seed |
| --- | --- | --- |
| interpreter, JVM | `java.util.concurrent.ThreadLocalRandom` | the JDK's, per thread |
| wasm Preview 1 | inline SplitMix64 over `RANDOM_STATE_ADDR` | 8 bytes of `random_get`, first draw |
| wasm `--component` | same | 8 bytes of `wasi:random` via the adapter's `random_get` |
| wasm `--no-wasi` | same | none -- fixed start, or `__ronto_seed_random` (`.kb/wasm-export-no-wasi.md`) |
| wasm `--no-wasi --host-random` | same | 8 bytes of the `env.random_get` host import (a SEED) |

- **Four JVM sites must agree on the FORMULA** `(long) (current().nextDouble() * limit)`:
  `Environment.createGlobal`, `JvmRandomCompiler`, `JvmNumericRuntimeBuilder.buildRandom`
  (`_random`), `JvmIntFusionCompiler.emitRandomDraw` (`.kb/jvm-int-fusion.md`). Constant pool
  `JvmMathFnCompiler.TLR_CURRENT` / `TLR_NEXT_DOUBLE`. The same four sites (plus wasm's one
  inline site) must also agree on the DOMAIN check -- a ratio limit, or an integer/float limit
  `<= 0` -- since two of the four bypass `_random` for performance and drew from an unchecked
  limit until `.todo/981` (`.kb/error-handling.md`, "`random`'s domain").
- **A bignum limit draws uniformly with every bit random, by rejection, on all four backends**:
  a candidate of the limit's bit width (wasm: as many limbs as the limit, the top one masked to
  the top limb's width), drawn again while it is not below the limit -- fewer than two candidates
  on average, no division. Interpreter `Environment`'s `RANDOM` and the JVM's `_random`
  (`new BigInteger(limit.bitLength(), ThreadLocalRandom.current())`), wasm `_rand_big`
  (`WasmRandomCompiler.buildRandBigBody`, `FUNC_RAND_BIG`; `_limb_cmp` then `_limb_new`). The site
  tests `ref.test TYPE_BIGINT` only once the limit is known to be no float, and the site's one
  draw has seeded the generator before `_rand_big` steps it. Before, the interpreter scaled a
  double up by the limit (half a mantissa of random bits), the JVM's `(long)` of the same
  saturated at `Long.MAX_VALUE`, and
  wasm trapped in `_int_val`'s limb arm; `_random` now opens with a `Long` arm (no `_dbl`
  dispatch, the same formula), then the `BigInteger` one, then the old path for the rest.
- Trap: a fused site draws exactly ONCE, in the prologue before any guard, and the fallback only
  READS it -- a drawing fallback re-emits twice for a substituted parameter used twice, so
  `(defun dif (x) (- x x))` over `(dif (random lim))` would stop answering 0.
- wasm emits the SplitMix64 step INLINE (`WasmRandomCompiler`);
  `WasmIoRuntimeBuilder.emitSplitMix64Next` is the ONE implementation, shared with the
  `--no-wasi` `random_get` slot body. Float path masks the low 32 bits to `[0, 2^31)`, integer
  path masks 64 to `[0, 2^63)` then `rem_u limit`; an unknown limit type draws once before
  `ref.test TYPE_FLOAT`.
- Seeding is lazy, once per INSTANCE, self-gating on flag cell `RANDOM_SEEDED_ADDR` (252, the last
  word under `DATA_BASE_OFFSET=256`), then `random_get(RANDOM_SCRATCH_ADDR, 8)` -- at the CALL
  SITE, not a `_start` prologue (which would import `random_get` into modules that have none).
- Invariants: emitted BYTES deterministic while drawn NUMBERS are not
  (`.kb/emitted-output-determinism.md`); a program that never draws emits no seeding and no
  `random_get` import; `(random 1)` is 0 everywhere; limit type decides result type.

## Random-states
- A random-state is a value of the fixed `LispLayout.RANDOM_STATE` layout whose one cell holds
  the seed of its next draw, nil before the first: nothing asks for a seed a program does not
  use. The cell has no slot name: every module that reads would hold the name (+12 bytes).
- `(random n s)` is the prelude's `(%random-in n s)`: `(%random-from limit seed)` answers
  `(draw . next-seed)`. On wasm that is the module's own generator run from the seed, with
  `RANDOM_STATE_ADDR` set aside meanwhile (`WasmRandomCompiler.compileFrom`); a nil seed is a
  draw of that generator, so the host's entropy, `--host-random` and `__ronto_seed_random` all
  reach a state. `ThreadLocalRandom` takes no seed, so the interpreter and the JVM run
  L'Ecuyer's combined generator in Lisp (`LispMacroExpander.expandRandomFrom`; CACM 31(6),
  1988). On wasm, a program drawing integers, a bignum and a float from a state and its copy
  is 3,913 bytes (2,350 gzip) at `--optimize=size`, with the generator in Lisp 6,883 (3,739).
- **A `random` without a state draws from `*random-state*` only where the program can tell**:
  it names the variable, or `make-random-state` can copy it (every mention but a literal
  `(make-random-state t)`, `LispPreludeLibrary`'s variant). Every other program keeps the
  native draw and its bytes. The interpreter decides by the value: an unseeded
  `*random-state*` draws natively.
- `(random 10 s)` beside `(make-random-state t)`: 1,215 bytes (826 gzip) at `--optimize=size`.

## Tests
ci-spec `random-deterministic-properties` (the states too); `WasmLispCompilerIntegrationTest`'s four `noWasi*` /
`aWasiBuildDrawsFromTheInModuleGenerator...` cases;
`WasmImportCompilerTest#underHostRandomTheEntropyApiReachesTheHostAndAnUnusedImportIsStillShaken`;
`LispEvaluatorTest` / `JvmLispCompilerTest` `random` cases. The bignum draw: ci-spec
`random-of-a-bignum-limit-draws-uniformly-below-it` and the
`aBignumDimensionOrRandomLimitIsCheckedOrDrawnInFull` triple. The domain check: ci-spec
`random-limit-domain-violations-signal-a-type-error` and the
`randomLimitDomainViolationsSignalATypeError` / `ehRandomLimitDomainViolationsSignalATypeError`
triple (`.kb/error-handling.md`, "`random`'s domain").
