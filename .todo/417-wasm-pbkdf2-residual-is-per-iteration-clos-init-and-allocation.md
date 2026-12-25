# 417. The wasm PBKDF2 round: what each function still pays

Difficulty: High (every lever left is a rule of the wasm backend's emission with every
program in its blast radius, and only a sampler of the machine code sees most of them:
fuel and the guest profiler are blind to what the engine makes of a body)

The ironclad `pbkdf2-derive-key :sha256` x4096 derivation as a `--component`
(`IroncladE2eTest`, cl-postgres' SCRAM login). Measurement kit:
`.todo/artefacts/417-wasm-pbkdf2-residual-is-per-iteration-clos-init-and-allocation/`.

## What was made (2026-12-24 two rounds, 2026-12-25 a third)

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
| the second round's start (other workers' changes merged) | 128 | 1,034,302 / 237,245 |
| counters stepped beside a counted one (`.kb/wasm-counted-loops.md`, "A counter stepped beside the counted one") | 120 | 1,028,445 / 236,866 |
| `replace` between packed vectors (`.kb/sequence-op-runtimes.md`, "The bulk-copy arm") | 108 | 1,029,194 / 237,096 |
| an accessor call that is one element read (`.kb/wasm-int-fusion.md`, "What else rides the fast path") | 94 | 1,030,117 / 237,115 |
| a constant's table held from the entry (`.kb/wasm-int-fusion.md`, "Ranges, and sites with nothing to bail on") | 94 | 1,029,615 / 237,123 |
| the same, merged with the other workers' passes over the finished module | 88 | 885,182 / 177,062 |
| a literal fill as one `array.new`, no array of an integer dimension (`.kb/packed-integer-vectors.md`, "Unboxed fast paths") | 75 | 884,861 / 177,035 |
| the third round's start (other workers' passes over the finished module merged) | 53 | 665,158 / 160,585 |
| a rotation one `i32.rotl`, no mask whose bits nothing reads (`.kb/wasm-int-fusion.md`, "The low bits a consumer keeps") | 47 | 648,221 / 159,844 |

wasmtime 51.0.0, Xeon E5-2697A v4, a dozen other workers on the machine. The first round's
rows are medians of six alternating runs at load 68-74; the second's seven are the medians of
nine runs that alternate all seven components (`probes/alt.sh`, load 59-101), so they are on
one scale, which is not the first round's. The third's two are a machine left alone (load 4, 45
alternating rounds of ten derivations, `probes/altq.py`): ratio 0.879 [0.875, 0.890], the same
0.878 at load 50-100. Two runs minutes apart differ by a third (the second round's start measured
92 ms at load 38-44 and 140 at 108-116): only the alternation compares, and each `.kb` section
has its lever's own pair.

**Not taken, measured**: `loop`'s type-spec as the variable's declaration. It gave the
counters' functions the same code, and ironclad's own `copy-to-buffer` is false under it
(`buffer-index of-type (integer 0 64)`, stepped to 128 by SHA-512, in a branch SBCL never
compiles): `IroncladE2eTest` trapped on both wasm legs. The trip-count ranges need no
declaration.

**Not taken, measured by hand edits of the third round's module (2026-12-25)**: `xor-block`'s four
range checks removed 0.969 [0.927, 1.022] of the time and 60 B, its three bound comparisons with
them 0.969 [0.904, 1.004] and 106 B: not told from nothing (`probes/handedit.py`). This was the
item's first lever; it is not worth a rule. The compression in i32 throughout (`probes/lane32.py`)
is no faster than the masks and rotations above.

## Where a derivation goes now

Self time at the third round's start (the component, samples of the machine code):
`update-sha256-block` 22%, `sha256-expand-block` 15%, `xor-block` 10%, `fill-block-ub8-be` 6%,
`copy-to-buffer` 4%, `(setf ub16ref/be)` 4%, `(setf ub32ref/be)` 2% (`sha256-regs-digest` with what
it calls 7%), then the `%produce-digest` method's closure, `%make-sha256-digest`, the
`%copy-digest` method, `mdx-updater`, the host (allocation, `memset`, `memcpy`), `%ll-key-cell`,
the dispatchers and `reinitialize-instance`, 4% or less each. Sample again before the next lever:
the first of them has since lost half its code.

## What is left, by what it should buy

1. **`(setf ub32ref/be)` and `(setf ub16ref/be)`** (7% at most, `sha256-regs-digest` and all it
   calls): a digest's eight words go out through two calls each with boxed arguments, a word past
   the fixnum range allocated for the call. They are `(declaim (inline ..))` setf functions whose
   bodies are stores of closed integer trees and the value: substituting such a body at its call
   would keep the word raw from the register to the octets. Not begun. The call is
   `(funcall #'%setf-NAME value args..)` (`LispMacroExpander.setfFunctionCall`, `expandSetf`'s
   default branch), the value first; `WasmFunctionCallCompiler.compileFuncall` reaches it through
   `WasmDesignatorCall.direct`, and `inlinableDefuns` (`WasmLispCompiler`, the fixpoint over
   `isInlinableDefun`) holds bodies that are ONE closed tree. A declared `let` of the arguments
   around the body, at a statement-position call, is the shape to try; the speed levels only, the
   order of the arguments' effects and a celled name (`eval` in the program) to keep, and no
   module larger. `offset` in `(setf ub16ref/be)` also stays boxed (one raw use, one subscript:
   `readMostlyRaw` needs more raw than boxed).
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
   SHA-256's 2.0): their sites can bail where SHA-256's cannot. Not on the SCRAM path. The third
   round took their masks and rotations too (`md5-demo` 122,313 -> 117,244 B).
10. **A constant table read at a literal index** (`+sha256-round-constants+`, 64 reads a block): the
    element itself in place of the read; estimated at 3% and 1 kB, not measured. It needs the whole
    program to store into no such table, and the first read's check of a definition that has not
    run. Measured by hand edit: the null checks behind the first read alone are 819 B (gzip 481)
    and no time.
11. **Java's rotation**: `x << s | x >>> 32 - s` of an int is `(logior (%mask-signed-field 32 (ash x
    s)) (logand (ash x (- s 32)) mask))`, whose right side `WasmIntFusionCompiler.rotation` does not
    read (measured: no `i32.rotl` in a hash loop's module). The mask picks the bits, so it is one
    for every int `x`, whatever its range.

## Acceptance

- A measured share for whichever lands, in the `.kb` section it belongs to, and the
  derivation's number in `.kb/asdf.md` ("What a SCRAM login costs") kept current.
- CPU time by alternating runs on a precompiled component (`probes/altq.py`); the machine
  code's size (`probes/ratio.py`) for anything the engine may repeat; at `--optimize=size` no
  module larger (the hello-clack, httpbin and Java HTTP server Workers, `ironclad-demo`,
  spring-di), byte-identical for a speed lever.
- `probes/fuzz.sh` for anything that changes what a wrapped subtree computes.
- `IroncladE2eTest` + `ClPostgresE2eTest` on all four backends: the first is what found
  ironclad's false type-spec, on SHA-512's path, which no PBKDF2 probe runs.
- Not run for the third round (2026-12-26): the native image and `CiSpecE2eTest` on it. Nothing in
  the round is the image's own (no reflection, resource or reachability change), but the wasm legs
  of the corpus have only been compiled and validated over its emission
  (`WasmTreeShakerCorpusTest`), not run: the periodic run's.
