# An `nthcdr` by a computed count is a loop at every site on wasm

Difficulty: Low

`WasmNthcdrCompiler` writes a small literal count as that many `cdr`s
(`.kb/cons-access-runtime.md`). Any other count, `(nth i x)` with it, is a loop at the site: two
temporaries, the count's check, boxing and test, about 43 B. The hello-clack Worker (`--no-wasi
--optimize=size`, 493,639 / 223,780 raw / `gzip -9`, 2026-12-25) holds 35 of them, 1.5 KB raw.

## Plan

1. At the size levels one function of the count and the list, the loop as it is; a site is its two
   operands and a call, as `_car` and `_cdr` are. The count's check and the type-error under `NTHCDR`'s
   name move into the body.
2. At the other levels the loop stays unless a call an `nthcdr` measures as fast (a call a STEP does not,
   `.kb/cons-access-runtime.md`).
3. A program of one site must not grow: the body, its row of the function section and its type are paid
   once, the site's loop goes.
4. Pins to extend: `WasmLispCompilerTest.aConsAccessSiteIsOneCallAtTheSizeLevelAndReadsAPlainLocalInPlaceOtherwise`
   for the bytes; the answers and the operator's name are pinned by the ci-spec cases `nthcdr`,
   `first-nth-nthcdr` and `list-walks-and-string-indices-name-the-operator`.
