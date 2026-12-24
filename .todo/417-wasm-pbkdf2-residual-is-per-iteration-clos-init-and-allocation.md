# 417. The wasm PBKDF2 round: what each function still pays

Difficulty: High (every lever left is a rule of the wasm backend's emission with every
program in its blast radius, and only a sampler of the machine code sees most of them:
fuel and the guest profiler are blind to what the engine makes of a body)

The ironclad `pbkdf2-derive-key :sha256` x4096 derivation as a `--component`
(`IroncladE2eTest`, cl-postgres' SCRAM login). Measurement kit:
`.todo/artefacts/417-wasm-pbkdf2-residual-is-per-iteration-clos-init-and-allocation/`.

## The premise was wrong, and what was made of it (2026-12-24)

This item was opened as "the compression runs at its fused floor; the residual is CLOS
re-initialization, keyword conses and allocation". Measured on the machine code (a ptrace
sampler, 2,471 samples), the compression was 61% of a derivation and the CLOS chain a few
percent: `update-sha256-block` computed its 64 rounds eight times a block
(`.kb/wasm-int-fusion.md`, "A value first used in two arms"). Made, each with its numbers
in the `.kb` section named:

| state | a derivation (CPU ms) | the component (B, gzip -9) |
|---|---|---|
| the tree this item was opened on | 469 | 1,067,305 / 243,623 |
| single-armed register stores (`.kb/wasm-int-fusion.md`, "A value first used in two arms") | 214 | 1,056,069 / 241,370 |
| literal packed vectors in one allocation (`.kb/packed-integer-vectors.md`); declared counts stepped by `incf` raw (`.kb/wasm-unboxed-locals.md`, "The exact flavour") | 184 | 1,051,923 / 239,436 |
| a declared packed parameter cast once (`.kb/declarations-type-checks.md`, "Declaration-driven array emission") | 134 | 1,049,797 / 239,426 |
| a declared dimension bounding a subscript (same section) | 135 | 1,042,309 / 238,400 |

wasmtime 51.0.0, Xeon E5-2697A v4, nine other workers on the machine: the median of six
alternating runs of 40 derivations at load 68-74. At load 30-57 the first row measured 255
and the fourth 103 (best 82): the repeated rounds' 200 KB of hot code lost more to a busy
sibling thread than what replaced it. The sizes of the second and third rows hold other
workers' changes merged between them. Fuel is not the measure: the first row is 643 M a
derivation, and the repeated rounds cost no fuel at all.

## Where a derivation goes now

1,687 samples of 40 derivations (after the cast; self time): `update-sha256-block` 18%,
`sha256-expand-block` 9%, `fill-block-ub8-be` 7%, `xor-block` 6%, `copy-to-buffer` 6%, the
`%produce-digest` method's closure 4%, hmac's `shared-initialize :after` 4%, `(setf
ub16ref/be)` 3%, `%replace-runtime-array` 3%, `_seq_len` 3%, `_ub_read` 2%, `%copy-digest`
2%, `_idx_ref` 2%, the host (allocation, `memset`) 4%, and under 2% each: the dispatchers,
`%ll-key-cell`, `%mop-fill-*`, `reinitialize-instance`.

## What is left, by what it should buy

1. **`loop`'s `of-type` is dropped** (`LoopExpander`: `(loop for i of-type (integer 0 16)
   ..)` binds `i` with no declaration). `fill-block-ub8-be` and `copy-to-buffer` (13%
   together) run their counters as dual locals: a sentinel test, a snapshot barrier and a
   fallback with calls at every read. Declared, they are exact locals. Blast radius: a
   `loop` variable declared narrower than the value it leaves the loop with is a false
   declaration and would trap on wasm; the vendored libraries have to be read for it first
   (113 `of-type` in `src/test/resources`, 37 of them ironclad's; the declared counts `incf`
   steps were read: `.kb/wasm-unboxed-locals.md`). Without trusting the declaration: a
   second counter stepped by a constant beside a counted one has the range its trip count
   gives it (`i` in `fill-block-ub8-be`: `j` runs `offset` to `offset + 63` by 4, sixteen
   times), which `WasmCountedLoopCompiler.analyze` reads of the first binding only.
2. **The round constants are tested and cast a round** (`update-sha256-block`: 64
   `ref.test` and 64 `ref.cast` of `+sha256-round-constants+`'s global a block, the casts
   left of its 256). A constant's vector held in a typed local where the function first
   reads it; the read before the definition has to keep reporting
   (`WasmArrayCompiler.constantArrays`).
3. **Views of what is no parameter**: a `let` binding, a struct slot's accessor
   (`(sha256-block state)` in `mdx-updater` and the `%produce-digest` closure), a parameter
   read through accessor calls alone (the `*-regs-digest` functions carry a view they never
   read, +5 B each). `WasmPackedViews` keeps a view by the parameter's slot; a `let`
   binding's slot is reused after its scope.
4. **A counted variable's range holds the value it leaves the loop with**, so
   `sha256-expand-block`'s store `(setf (aref block i) ..)` still compares `i` with the
   length though the body never runs at 64 (`WasmCountedLoopCompiler.Induction`).
5. **The two-arm store of an undeclared vector** (`(setf (aref v i) raw)`, `v` unpinned)
   still computes a raw value's chain in both arms (`.kb/wasm-int-fusion.md`, "Not
   closed"). No hot path measured with it yet; a store of a proven integer could skip the
   string arm if `%aset` of a string answered what `schar-set` does for an integer.
6. **`xor-block`, `(setf ub16ref/be)`**: three bound comparisons and four range checks a
   byte; `(setf ub16ref/be)` is called a byte pair with boxed arguments, and its declared
   `offset` stays boxed (one raw use, one subscript: `readMostlyRaw` needs more raw than
   boxed), so its stores go through `_idx_ref` and `_arr_check_rank` (3% together).
7. **The CLOS chain, keyword tails, `_t_sym`** -- this item's first plan -- are what the
   under-2% rows are: sized now, not worth their blast radius before the rows above.
8. **SHA-1, SHA-512, MD5**: their blocks keep fallbacks (2,990 calls in
   `update-sha1-block`'s 556 KB of machine code, 7.1 machine bytes a wasm byte against
   SHA-256's 2.4): their sites can bail where SHA-256's cannot. Not on the SCRAM path.

## Acceptance

- A measured share for whichever lands, in the `.kb` section it belongs to, and the
  derivation's number in `.kb/asdf.md` ("What a SCRAM login costs") kept current.
- CPU time by alternating runs on a precompiled component; the machine code's size
  (`probes/ratio.py`) for anything the engine may repeat; no wasm raw size growth in the
  size-level artefacts (the hello-clack and Java HTTP server Workers, spring-di).
- `IroncladE2eTest` + `ClPostgresE2eTest` on all four backends.
