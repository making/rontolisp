# 417. The wasm PBKDF2 round: what each function still pays

Difficulty: High (every lever left is a rule of the wasm backend's emission with every
program in its blast radius, and only a sampler of the machine code sees most of them:
fuel and the guest profiler are blind to what the engine makes of a body)

The ironclad `pbkdf2-derive-key :sha256` x4096 derivation as a `--component`
(`IroncladE2eTest`, cl-postgres' SCRAM login). Measurement kit:
`.todo/artefacts/417-wasm-pbkdf2-residual-is-per-iteration-clos-init-and-allocation/`.

## What was made (2026-12-24, two rounds)

This item was opened as "the compression runs at its fused floor; the residual is CLOS
re-initialization, keyword conses and allocation". Measured on the machine code (a ptrace
sampler), the compression was 61% of a derivation: `update-sha256-block` computed its 64
rounds eight times a block. The first round made that and what stood beside it; the second
the plumbing around the compression. Each row's numbers are in the `.kb` section named.

| state | a derivation (CPU ms) | the component (B, gzip -9) |
|---|---|---|
| the tree this item was opened on | 469 | 1,067,305 / 243,623 |
| single-armed register stores (`.kb/wasm-int-fusion.md`, "A value first used in two arms") | 214 | 1,056,069 / 241,370 |
| literal packed vectors in one allocation (`.kb/packed-integer-vectors.md`); declared counts stepped by `incf` raw (`.kb/wasm-unboxed-locals.md`, "The exact flavour") | 184 | 1,051,923 / 239,436 |
| a declared packed parameter cast once, a declared dimension bounding a subscript (`.kb/declarations-type-checks.md`, "Declaration-driven array emission") | 135 | 1,042,309 / 238,400 |
| the second round's start (other workers' changes merged) | 140 | 1,034,302 / 237,245 |
| counters stepped beside a counted one (`.kb/wasm-counted-loops.md`, "A counter stepped beside the counted one") | 128 | 1,028,445 / 236,866 |
| `replace` between packed vectors (`.kb/sequence-op-runtimes.md`, "The bulk-copy arm") | 112 | 1,029,194 / 237,096 |
| an accessor call that is one element read (`.kb/wasm-int-fusion.md`, "What else rides the fast path") | 102 | 1,030,117 / 237,115 |
| a constant's table held from the entry (`.kb/wasm-int-fusion.md`, "Ranges, and sites with nothing to bail on") | 102 | 1,029,615 / 237,123 |
| the same, merged with the other workers' passes over the finished module | 89 | 885,182 / 177,062 |
| a literal fill as one `array.new`, no array of an integer dimension (`.kb/packed-integer-vectors.md`, "Unboxed fast paths") | 85 | 884,861 / 177,035 |

wasmtime 51.0.0, Xeon E5-2697A v4, a dozen other workers on the machine. The first round's
rows are medians of six alternating runs at load 68-74, the second's of seven at load
75-116, each row alternated with its neighbours and the round's start (`probes/alt.sh`); the
constant's row is its neighbour's within the noise (2.77 against 2.78 s at load 38-44, where
the round's start is 92 ms a derivation and that row 69), and the last two rows were
alternated with each other alone, nine runs at load 64-94. Two runs minutes apart differ by
a third: only the alternation compares.

**Not taken, measured**: `loop`'s type-spec as the variable's declaration. It gave the
counters' functions the same code, and ironclad's own `copy-to-buffer` is false under it
(`buffer-index of-type (integer 0 64)`, stepped to 128 by SHA-512, in a branch SBCL never
compiles): `IroncladE2eTest` trapped on both wasm legs. The trip-count ranges need no
declaration.

## Where a derivation goes now

976 samples of 40 derivations (self time): `update-sha256-block` 18%,
`sha256-expand-block` 15%, `xor-block` 10%, `fill-block-ub8-be` 7%, `(setf ub16ref/be)`
5%, `copy-to-buffer` 4%, the `%produce-digest` method's closure 4%, `%make-sha256-digest`
2%, the `%copy-digest` method 2%, `mdx-updater` 2%, the host (allocation, `memset`,
`memcpy`) 3%, and 1.6% or less each: `%ll-key-cell`, `copy-digest`, `%update-digest`,
`(setf ub32ref/be)`, the dispatchers, `sha256-regs-digest`, `_seq_len`,
`reinitialize-instance`; hmac's `shared-initialize :after` is 0.6% where it was 6.

## What is left, by what it should buy

1. **`xor-block`** (10%): a byte a trip, three bound comparisons and four range checks of
   its declared `index` counts each (`incf` of a parameter declared `(mod
   array-dimension-limit)` checks the store). The three starts are stepped beside
   `block-length`, which the test bounds: the stepped ranges
   (`WasmCountedLoopCompiler.steppedRange`) read `let` bindings only, and these are
   parameters stepped by `incf` in a `loop until` -- a parameter's range from its trips
   would drop the four checks.
2. **`sha256-expand-block`** (15%) is five element accesses a trip, each the engine's own
   bound check; its store still compares `i` with the length though the body never runs at
   64 (a counted variable's range holds the value it leaves the loop with,
   `WasmCountedLoopCompiler.Induction`). Nothing else is left in it to take.
3. **`(setf ub32ref/be)` and `(setf ub16ref/be)`** (6% together): a digest's eight words go
   out through two calls each with boxed arguments, a word past the fixnum range allocated
   for the call. They are `(declaim (inline ..))` setf functions whose bodies are stores of
   closed integer trees: substituting such a body at its call would keep the word raw from
   the register to the octets. `offset` in `(setf ub16ref/be)` also stays boxed (one raw use,
   one subscript: `readMostlyRaw` needs more raw than boxed).
4. **The allocations of a reinitialization** (the host's 3%, `%make-sha256-digest` 2%):
   hmac's three 64-octet vectors, and a whole digest structure a `copy-digest`. A packed
   vector made with a computed `:initial-element` still fills through a boxed counter
   (`.kb/packed-integer-vectors.md`); none is on this path.
5. **Views of what is no parameter**: a `let` binding, a struct slot's accessor
   (`(sha256-block state)` in `mdx-updater`, the `%produce-digest` closure and
   `%copy-digest`: 8% of self time together). The closure's two zero-fill loops cast
   `buffer` twice a trip, two of the trip's four or five type-test-sized steps; the other
   two functions cast once a call. `WasmPackedViews` keeps a view by the slot, and a `let`
   binding's slot is reused after its scope: the view has to leave with it. Cast where the
   binding is made, a false declaration would trap there and no longer at an access -- a
   test and a cast into a local that stays null traps nowhere new, for about 19 B a
   binding against a parameter's 8.
6. **A counter beside a counted one bound outside it** (`for i from 0 below n for k from 10
   by 2`: the limited clause first). `steppedRange` takes the counter beside only where the
   path binds it; an outer one needs its `while` known to be entered once in its lifetime.
7. **The two-arm store of an undeclared vector** (`(setf (aref v i) raw)`, `v` unpinned)
   still computes a raw value's chain in both arms (`.kb/wasm-int-fusion.md`, "Not
   closed"). No hot path measured with it yet.
8. **The CLOS chain, keyword tails, `_t_sym`** -- this item's first plan -- are the
   under-1.5% rows.
9. **SHA-1, SHA-512, MD5**: their blocks keep fallbacks (2,990 calls in
   `update-sha1-block`'s 556 KB of machine code, 7.1 machine bytes a wasm byte against
   SHA-256's 2.0): their sites can bail where SHA-256's cannot. Not on the SCRAM path.

## Acceptance

- A measured share for whichever lands, in the `.kb` section it belongs to, and the
  derivation's number in `.kb/asdf.md` ("What a SCRAM login costs") kept current.
- CPU time by alternating runs on a precompiled component (`probes/alt.sh`); the machine
  code's size (`probes/ratio.py`) for anything the engine may repeat; byte-identical
  modules at `--optimize=size` (the hello-clack and Java HTTP server Workers, spring-di).
- `IroncladE2eTest` + `ClPostgresE2eTest` on all four backends: the first is what found
  ironclad's false type-spec, on SHA-512's path, which no PBKDF2 probe runs.
