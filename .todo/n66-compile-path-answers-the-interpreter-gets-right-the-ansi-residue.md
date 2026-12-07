# n66. Compile-path answers the interpreter gets right: the ANSI residue

Difficulty: Medium

What is left of the compile-path gap (`.todo/715`, "The compile paths") once the owned causes are
taken out. Each row is a cross-backend divergence; fix it on all four backends, test first, or
decide it and say so in `doc/{en,ja}`. Both = JVM and wasm.

Measured 2026-12-07 (suite `ca06bd9`, every chapter but `objects`, a diff of passing names against
the interpreter's): before the fixes below the interpreter passed 215 tests the JVM did not and 235
wasm did not; the rows here are the part of that this item owns.

| shape | tests | where |
|---|---:|---|
| a macro defined or looked up at run time: an eval'd `defmacro` (`defmacro.1`-`.21`, `define-compiler-macro.3`/`.5`/`.6`/`.8`), `(setf macro-function)` of a run-time function and `eval` of a form calling a run-time-named macro (`macro-function.7`-`.10`, `.12`-`.14`): a compiled program cannot expand a macro at run time, `(macro-function 'pop)` is a stub | ~33 | both |
| `open` through `eval` or `#'open` (the ANSI `signals-error-always` wraps its form in `eval`), and a COMPUTED option value: `:direction :io`/`:probe`, `:if-exists :overwrite` (`open.error.3`/`.9`-`.11`/`.13`/`.14`) and an `:element-type` other than `character`/`(unsigned-byte 8)` (`stream-element-type.2`-`.4`, `read-byte.3`/`.4`, `file-length.2`-`.5`) are refused with `... supports only ...` on every compiled backend and by `with-open-file` on the interpreter; the interpreter's `open` function takes all of them. Plan below | 15 | both |
| `find-symbol.5`, `find-symbol.order.1`: a literal name in `"COMMON-LISP-USER"` that the program never read answers a built symbol where the interpreter answers `nil nil` (the documented spelling-identity deviation, `.kb/symbol-runtime-api.md`); a package argument written `(progn side-effect "COMMON-LISP")` is not a literal designator, so the computed arm builds `COMMON-LISP:CAR`. Folding the first needs the cl-user member table to be complete (no run-time `intern`/`read` into it); the second needs the side effects hoisted ahead of the lookup without evaluating the designator twice across the value/status halves | 2 | both |
| `load` of a string stream (`load.3`/`.8`/`.13`/`.15`/`.15a`/`.16`/`.16a`): CLHS `load` takes a source stream; the interpreter and JVM refuse it as no pathname designator, wasm traps (`cast failure`). The tests also pass `:allow-other-keys t` (refused as an unsupported option everywhere) and `:verbose`/`:print`, whose output the test reads | 7 | wasm traps; all four refuse |
| `#'read-line` with a true eof-error-p in a program with neither Gray streams nor `unread-char`: the plain wrapper answers nil at the end (it is not reference-gated, so it cannot construct the `end-of-file`; `.kb/read-load-streams.md`, "`read-line`, `read-char`, `peek-char`"); the interpreter signals | 0 ANSI | both |
| `adjust-array` of a packed vector: CL answers a fresh array of the same element type; the interpreter and JVM refuse it (`not applicable to a packed ... array`), wasm traps (pinned as the parity bar by `WasmLispCompilerIntegrationTest#compileAdjustArrayTrapsOnAPackedFloatArray`) | 0 ANSI | all four refuse |

**The `open` row, plan (not measured yet).** The literal-only trade (`.kb/read-load-streams.md`,
"`:direction :io` and `:if-exists :overwrite`", "Element types wider and narrower than one octet")
is about programs that never pass these values; gate on what a computed value can be:

- `:io` / `:overwrite`: a computed value is one the program spells (a quoted `'(open ... :direction
  :io)` handed to `eval` spells it) unless it is made at run time (`read`, `intern`). Extend
  `LispMacroExpander.opensBidirectionally` to "a literal option, or the keyword spelled anywhere in
  the program, data included", and admit the value in `lowerRuntimeOpenOptions` (the `io` /
  `overwrite` `OpenModeTest`s already take a run-time test; the dispatch grows from 6 to 14 leaves
  only there). Plumbing: the flag has to reach `OpenModes.lowerRuntimeOptions` (both open
  compilers), `expandWithOpenFile` (both backends; the interpreter's always admits), and the
  `#'open` wrapper (a static `WrapperDef`: replace it per program as `withFreshStringWrapper`
  does). Measure: 261 example / size-report / bench programs byte-identical, and the size of a
  program that spells `:io` with a computed open.
- `:probe`: needs no runtime (input open + close). Admit it where `:probe` is spelled; a computed
  direction then dispatches `(if (eq d :probe) <probe lowering> <the rest>)` over values bound
  once.
- a wide `:element-type`: a computed `(unsigned-byte ,i)` spells no width, so the mention gate does
  not work; it needs a run-time `StreamElementType.of` in prelude Lisp and the registry
  (`%file-stream-*`, `%wide-*`, +21 KB on a small JVM program, +1.7 KB wasm, measured 2026-12-07)
  in every program with a run-time open dispatch. Decide on a measurement of the corpus programs
  that have one.

Done: 2026-12-07 (the seven chapters the fixes reach, passing names: JVM 5,141 -> 5,145, wasm 5,138
-> 5,142): `array-displacement` of a packed vector answers nil / 0 (`vector-push-extend.26`/`.30`;
the JVM refused, wasm trapped); an eval'd `(declaim (special x))` makes `x` special for later
eval'd bindings, and a quoted `with-input-from-string` / `with-open-file` / `dolist` / `do` /
`multiple-value-bind` ... binding a special selects the special-binding hook as a quoted `let`
did (`declaim.11`); the `end-of-file` of a read with no stream reports `*standard-input*`, under
the multiple-value `read-line` and the `--component` dispatchers too (`peek-char.error.2`, which
was the two together: `_eval` bound `*standard-input*` lexically and the condition's stream was
nil); `#'open` and a computed-key `open` refuse a key `open` does not take at run time, and a
literal one is an error when the call runs instead of a refused compile (`open.error.18`);
`#'read-line` beside Gray streams or `unread-char` defaulted eof-error-p to t, so
`read-line.error.2` passed compiled only -- it now fails as on the interpreter (the documented
nil default). Earlier (2026-12-05): a Gray rewrite took the LAST of a repeated `:start`/`:end`
(`read-sequence.string.12`, `write-sequence.string.12`, `write-sequence.bv.6`);
`SpecialDeclarationScoping` did not expand `do-all-symbols` (`do-all-symbols.4`); `#'open` /
`eval`'d `open` of a missing file with `:if-exists :append` created it (`open.error.12`).

Gone since 2026-12-02 without a fix here: `*terminal-io*` bound to a two-way stream, a broadcast
stream under the pretty printer, `describe` of an instance end no wasm run;
`make-concatenated-stream.error.2` is no longer an interpreter-only pass. The printer's JVM-only
failures (`format.:@{.error.5`, `print.symbol.prefix.7`, a random `print.backquote.random`) are
unchanged and not this item's.

Decided, not gaps: `*load-pathname*`/`*load-truename*` hold the entry file in a compiled program,
as a file run by the interpreter does (`load-pathname.1`/`load-truename.1` assume a non-loading
run; the suite's own drivers remove them when `*load-pathname*` is set; `.kb/read-load-streams.md`,
"Load-context variables"); `most-positive-fixnum` is `2^30-1` on wasm (`.kb/read-time-constants.md`;
`incf.9`, `logandc2.3`, `function.17`, `ecase.8`, `subtypep.fixnum.integer`); a wrong-type or
erroneous call that traps on wasm is `.todo/n40`; the `format`/`formatter` traps over every code
below #x10000 are an interpreter failure too (`.kb/error-handling.md`, "What still traps in EH
mode").
