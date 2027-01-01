# `format`: two renderings, one directive set

A LITERAL control string is parsed at COMPILE time by `LispMacroExpander.expandFormat`
(`FmtParser` -> `FmtOp`s -> `%string-concat` / `princ` calls); a RUNTIME control value goes to
`%fmt-render`, a Lisp-source interpreter injected once per program (`macro/format-render.lisp`,
`format-render-slash.lisp`, `-stub.lisp`, `macro/FormatRenderer.java`).

**Invariant: the same control string and arguments render to the same text whichever path
renders them, on all four backends.** Pinned by
`FormatRendererTest.staticAndRuntimeRenderingAgree` (a table run through BOTH paths) and
ci-spec `format-runtime-control-string`; add a directive to one path and you add a row. Two
implementations is a deliberate cost: an ordinary `(format t "...")` compiles to concatenation
with no parser and no renderer in the artifact.

`--no-gc` has neither path: its value model cannot hold the temporaries and type tests of the literal
one. `NoGcFormatLowering` spells a literal control of `~a`, `~d`, `~%` and `~~`, to `t` or `nil`, as
`princ` or as `concatenate` over `princ-to-string`, which gives the same text because `~a` and `~d`
of what that backend holds are `princ`. It runs on the defuns before any scan, because `collectLiterals`,
`usesStringOp` and the print scans read the forms as written. Anything else is refused by name.

## What reaches the runtime renderer
Six ways into `(%fmt-render control arguments)`: a computed control expression; `#'format` as a
value (`BuiltinFunctionWrappers.formatWrapper`, or the interpreter's `format` `LispFunction`);
`~?`/`~@?`; a literal control the static parser DECLINES (`UnsupportedOperationException` --
justification `~<`, an argument-divergent `~[` nested in a composite (clauses ending at different
positions; without `~:;` the no-clause outcome is one more, consuming nothing), `~t`, `~p`, `~:^` or
a `~^` with parameters, `~a`/`~s` with a colinc or minpad, an empty `~{` body, a comma character or
interval read by `v`, a parameter past 64 bits, or a read past the call's own arguments (below) -- so
`expandFormat` falls back rather than failing the compile); a condition's `format-control` slot via `%format-condition`
([error-handling.md](error-handling.md)); and
`(error/warn/signal/cerror <computed datum> args...)` with a run-time STRING datum (without arguments
`%datum-text` renders it, [error-handling.md](error-handling.md)).

A FUNCTION control (CLHS 22.2.1.3) is called with a string output stream and the arguments
(`%fmt-run`'s arm, which reads the cursor off the arguments the function answers), so `~?`, `~@?`, an
empty `~{~}` body and a computed control take one. `formatter` expands to
`#'(lambda (stream &rest args) (%fmt-apply stream "control" args))`: the renderer's `%fmt-run`, whose
cursor gives the arguments left over, which the function answers. A program spelling `formatter`
gets the renderer (`reachesFormatRenderer`; `FormatRenderer.isUsed` knows `%fmt-apply`). Consumer:
spinneret's `fast-format` compiler macro. ci-spec `format-runtime-control-string`.

## A literal control that cannot render never fails a compile
Two exceptions out of `FmtParser`, the same answer from `expandFormat` and `formatMessagePieces`
(`error`/`warn`/`signal`/`cerror`), so on all four backends, and each wrapped in
`(%compile-warning "text; checked when the call runs" form)`, which only JVM and WASM read
(`CompileWarnings.warnedForm`: placed at the located form around it, counted by
`--warnings-as-errors`; only compiled code warns, so a dropped branch says nothing):

- **`FmtShortOfArguments`** (`FmtArgs.next`/`move` past a static source; extends the declining
  exception) -> the renderer answers at the call. It has to: the parser walks every clause, so
  `(format nil "~[~a~;b~]" 1)` is short only on a clause the selector skips (SBCL 2.2.9: `"b"`), and
  the text is the renderer's. The gate needs nothing new, its `catch` already answers true. A
  divergent `~[` whose remainder is short on SOME clauses still folds those clauses to a signal
  (`clauseExprs`), the others static.
- **`IllegalArgumentException`** (ends with `~`, misplaced `~;`, missing close, `~:[` clause count,
  `~e` precision) -> `(error <the text, tilde escaped>)` after the arguments, no renderer: it would
  render this as text (below). SBCL signals at the call too and compiles the file (2026-11-04).

Before 2026-11-04 the literal path threw at expansion: the compilers refused the program (clingon's
`~:*` before any argument, on a branch only command aliases reach), the interpreter signalled at
the call without evaluating the arguments, and a short clause the selector skips signalled there
too. A clause's fold spelled `(error "...~a")`, so the signal was itself refused. Pinned by ci-spec
`format-runtime-control-signals-a-missing-argument` and
`RontoLispCliStreamsTest.warningsAsErrorsPrintsEveryWarningExitsOneAndWritesNothingOnEveryCompileBackend`.

## What the LITERAL path lowers to
A `t` destination lowers to print calls, a `nil` one to `%string-concat` pieces
(`formatOutputForms` / `opsToPieces`). Four rules, all four backends:

- A self-evaluating literal argument is NOT bound to a `__format_arg` temp (`formatArgExprs`);
  the temps exist so an argument is evaluated once, left to right, even when a directive reads
  a position twice (`~:*`). **The renderer gate calls the same function**, so predicted and
  built shapes cannot diverge.
- `~d`/`~x`/`~o`/`~b`/`~nR` print a NON-INTEGER as if by `~A` (CLHS 22.3.2), with no padding, sign
  or grouping: SBCL 2.2.9 (2026-12-06), `~5d`/`~5,'*d`/`~5:d`/`~@d`/`~5x`/`~5,8r` of `:x`, `"ab"`,
  `1.5`, `1/2`, `#c(1 2)`. `signedDigitsExpr` and `integerPadExpr` test `integerp`, as the renderer's
  `%fmt-field-integer` does. A RATIO under `~x`/`~o`/`~b`/`~nR` is its numerator and denominator in
  the radix, the rest as above (`~b` of 3/5 is `11/101`; SBCL 2.2.9, 2026-12-27). Not matched: a
  complex keeps its decimal parts (`~b` of `#c(1 2)`, SBCL `#C(1 10)`).
- **One radix loop for both paths**: `(%fmt-radix-text n base)`, `format-radix.lisp`, injected beside
  the renderer and, alone, into a program one of whose string literals spells such a directive
  (`FormatRenderer.spellsRadixDirective`). Inlined at each site it cost, P1 B: one `~x` 5,685
  against 5,632, three sites 6,817 against 5,697 (JVM class 18,218 / 18,450 and 21,065 / 18,772).
  `~@d` takes no digits apart: a plus before the text of a non-negative integer (2,986 -> 1,395).
- `~D` prints in decimal without a radix whatever `*print-base*`/`*print-radix*` say (CLHS
  22.3.2.2; SBCL binds both): both paths print it through the leaf `%decimal-piece` (stream twin
  `%decimal-princ`, what `printPiece` makes of it), which `expandDecimalLeaf` lowers to the
  `%decimal-text` prelude defun (binds the two) where the program carries it -- spliced only
  for a program naming a printer-control variable -- and to `%princ-piece`/`princ` elsewhere,
  so neither the expansion nor `format-render.lisp` names a variable (naming one pulls the
  case-aware renderer, [pretty-printer.md](pretty-printer.md)). The interpreter takes the
  defun while either variable is off its default. `~B`/`~O`/`~X`/`~R` build their own digits;
  their non-integer arm still reads the variables (SBCL binds the base to the radix there).
  ci-spec `format-tilde-d-prints-in-decimal-under-any-print-base`.
- Every piece renders through `%princ-piece`/`%prin1-piece`, never the public
  `princ-to-string`/`prin1-to-string` -- same print-object routing without the mutable-result
  wrap ([string-write-runtime.md](string-write-runtime.md)). Pinned by
  `LispMacroExpanderTest.anExpanderBuiltStringPieceIsTheInternalConversionNotThePublicProducer`.
- A piece that IS such a call prints straight to the destination (`printPiece` emits
  `(princ x)`/`(prin1 x)`), matching the two-element call SHAPE only, so a padded or composite
  piece keeps building its string.

A `~&` that opens the control asks the destination, whichever path renders it (SBCL 2.2.9,
2026-11-05, every row of ci-spec `format-opening-fresh-line-asks-the-destination`): the
text is built from column 0, so `~&` is silent in it, and `(fresh-line d)` runs after the arguments and
before the write (`LispMacroExpander.formatStartsFresh`: `~&`, `~n&` with a nonzero `n`). Every destination
has a line start to ask ([standard-output-redirect.md](standard-output-redirect.md), "A stream's line start");
until it did, a `%STREAM` that was no string stream was not asked, or `(format *error-output* "~&x~%")`, the usual
spelling, would have opened every message with a blank line (uiop's fatal report did). A literal control decides
at expansion, so one with no such `~&` lowers as it did; a computed one is held in a temp and asks
`%fmt-starts-fresh-p` (`format-render.lisp`, there because a computed control means the renderer is),
at each write site: `formatDestinationDispatch`, `runtimeRenderFallback`'s `t`, the Gray rewrite, the
`#'format` wrappers, `%format-write` and the interpreter's function value. A `~&` anywhere else asks the
text, a value piece assumed not to end a line. Before 2026-11-05 `(format s "~&x")` and
`(format t ctrl)` lost it: `(princ "a") (format *standard-output* "~&b")` printed `ab`, on all four.

**A `~&` in a composite asks for the line the text before the composite is on** (2027-01-01; until then
each composite's text began at column 0, and lass, cl-markup and every `~{~&...~}` listing lost
newlines). The static path hands each composite's pieces a form that says whether their text starts a
line (`FmtString.lineStart`; an iteration's later passes ask the text so far, `FmtPass`), folded away
where a constant answers. One that opens the control asks the destination where the composite's text
opens with a `~&` (`opensFresh`): `"~@[~&~a~]"` for a true argument alone, so the arguments are bound
ahead of the question (`LispMacroExpander.formatOpening`, for the Gray rewrite and `%format-write`).
The renderer hands each composite the last line of the text so far, at most 99 characters of it
(`%fmt-lead`): with no cap 10,000 elements on one line took 18 s on Preview 1, with it 0.11 s.
Rows: `FormatRendererTest#directiveAnswersMatchTheSbclProbes`, the ci-spec case above. Left, the same on
all four: a COMPUTED control that opens with a composite's `~&` does not ask the destination; the
text of a literal `~?` is rendered from column 0.

`(format D (if test a b) ...)` distributes over the branches (`distributeFormat`, also for the Gray
rewrite and `formatThroughDestination`, so each branch keeps its literal control). A computed `D` is bound
first: until 2026-11-05 `test` ran before it.

Together these put a literal in FRONT of a backend's literal fold
([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md)).

A `~{` body binds its items eagerly (`letItems`, `(car (nthcdr k base))`), so a read past the
list cannot be caught at the binding: a `~^` or a clause may never reach it. Instead
`FmtArgs` tracks how many elements of the pass's list are KNOWN present (`guaranteed`: 1 for a
flat pass, whose loop tests `consp`; 0 for a sublist and for a pass `~:}` forces), and a read or
`~*` beyond it adds an `FmtNeed` that `opsToPieces` wraps around the next piece as
`(if (nthcdr k base) piece (error ...))`. A non-firing `~^` and a clause set every clause covers
raise the guarantee, so `~{~a~^, ~}` and `~{~a~^ ~a~}` carry no check. Cost, measured
2026-10-30: +24 B P1 and +282 B JVM class for one `~{~a=~a~%~}`; +212 B P1 for that plus a
three-item `~:{` (four checks) under EH mode. Before it the body read NIL past the end and
ignored `~:}` (the renderer already signalled and forced).

## A string with a fill pointer
**Invariant: `(format d ...)` appends to a string with a fill pointer on all four backends, growing
it past its capacity, and answers nil** (SBCL 2.2.9, 2026-11-05: the same, for an `:adjustable` one and
a `base-char` one too). `(%format-write (%format-destination D) (format nil C ARGS...))`: two prelude
defuns, `%format-destination` the check that passes such a string ahead of `%check-stream`,
`%format-write` the dispatch on nil, a string, `t` and a stream. `StreamOperandChecks.formatThroughDestination`
builds it; the destination is still evaluated and checked first.

- Gate: both defuns are in the program where `referencedBySurfaceForm` says, the program spelling
  `:fill-pointer` and either a `format` whose destination takes a check or a `#'format` / `'format`;
  a `:fill-pointer` only in a dead library defun does not count (`LibraryDefunPruner.SYNTHESIZED_ENTRIES`).
  `formatTakesStrings` reads that one fact, after the splice, for each of the three writers:
  `StreamOperandChecks`' site rewrite, `GrayStreamsLibrary`'s `format` rewrite (which runs first; the
  `write-string`s in `%format-write` are ordinary sites of its walk, so a Gray instance still reaches its
  dispatch) and the `#'format` wrapper (`BuiltinFunctionWrappers.formatThroughDestinationWrapper`, over the
  Gray twin). Every other program lowers as it did, one `stringp` arm spared per computed destination.
- A keyword built at run time (`(intern "FILL-POINTER" :keyword)` handed to `#'make-array`) defeats the
  gate: a compile path refuses that string where the interpreter appends. `--no-gc` refuses `:fill-pointer`
  outright.
- The interpreter has no gate: `case FORMAT` takes the same rewrite for every computed destination, the
  defuns load on first call, and `#'format` writes through `%format-write`
  (`installStreamOperandChecks` lets the string past its check).
- **A string with no fill pointer stays `FORMAT: The value X is not of type STREAM`**, where SBCL signals a
  `simple-error` `X is not a string with a fill-pointer`. CLHS leaves it undefined, a handler for `error`
  takes both, and SBCL's condition on all four would cost an arm in `%check-stream-runtime` of every program
  with a computed destination, not only the gated ones (an interpreter and a compile path must not answer
  differently by what else the program spells).
- The text is written when the arguments are done, as for a stream. Pinned by ci-spec
  `format-to-a-string-with-a-fill-pointer` (standalone, no Gray) and
  `format-to-a-string-with-a-fill-pointer-beside-the-gray-dispatch`.

## `~F` / `~$` lower to ONE call, and must keep doing so
`decimalFloatExpr` emits exactly `(%fixed-decimal value places int-digits plus-p)` --
`compiler/FixedDecimal` in the interpreter, `_fixdec` on the JVM (`JvmNumericRuntimeBuilder`),
`_fixed_dec` on WASM (`WasmFixedDecimalRuntimeBuilder`); the renderer's `%fmt-field-fixed` and
`%fmt-field-money` make the same call, for reals only.

- Cross-backend contract: `10^places` by repeated multiplication (WASM has no `pow`),
  `Math.rint` = `f64.nearest` = round half to even. A scaled magnitude `>= 2^53` (the product
  `x * 10^d` no longer exact to the unit; past `2^63` no `long` holds it) takes the SHORTEST
  digits, `Double.toString` / `_f64_dec`, padded with zeros: `~,2F` of `1e30` is
  `1000000000000000000000000000000.00`, of `123456789012345.67` itself, SBCL 2.2.9's answers.
  Nothing rounds there: the numbers reading back as x span at least `2^-53 x`, one step of the last
  place is at most that, so one of them ends within the `d` places (1.5 M values and every binade
  end, 2026-12-27). The threshold is not a free choice: at `2^54` the products between print their
  even neighbour (`...345.68`). An infinity still saturates. `places` and `int-digits` clamp to
  `[0, FixedDecimal.MAX_DIGITS]`. `~,0F`/`~0$` keep the point (`2.`). `FixedDecimalTest`.
- `int-digits` 0 prints no integer digit below 1 (`~2,0$` of 1/2 is `.50`, `~0,0$` of 0 `.`): a zero
  has no digits of its own, only the padding to `int-digits + d`.
- **`~w,dF` prints the zero before the point only where `w` holds it, by asking the primitive for
  0 or 1 integer digits, never by cutting the text**: SBCL 2.2.9 (2026-12-27) `~3,2F` of 1/2 `.50`,
  `~4,2F` `0.50`, `~4,2@F` `+.50`, `~3,2F` of -1/2 `-.50`; `~1,0F` of 0.004 `.` but of 99.99 `100.`
  and of 10.5 `10.`, where no zero is a leading one. The text with 0 is the answer unless it is
  shorter than `w`. A literal `w` and `d` decide at expansion (`fixedInWidthExpr`), so the site is one
  call; at `w = d + 2` the sign decides, at run time.
- Cost (2026-12-30): `_fixed_dec` reaches the shortest-decimal selection. `(format t "~,2F"
  (/ 1.0 3.0))` is 2,615 B (P1, default, with the table printer) and 1,463 (`size`, window);
  printing a float beside it adds 44 and 37.
- `_fixed_dec` cuts the shortest digits behind the places one division at a time: a value below
  1e-308 asks for more of them than one power of ten holds, and its digits stood at the wrong
  place on wasm (ci-spec `format-fixed-decimal-negative-cross-backend`).
- Not matched: a tie rounds half to even (`~,0F` of 2.5 `2.`, SBCL `3.`), and so does a value whose
  product rounds onto one (`~,1F` of 0.95 `1.0`; the value is below the tie, SBCL `0.9`); `-0.0`
  prints unsigned (`minusp` is false; SBCL `-0.00`); `~:$` prints the sign against the digits (SBCL
  before the padding: `~2,,8:$` of -1/2 `-   0.50`).
- The piece goes out through `write-string`, not `princ`: it is a string by construction, and
  `princ` of an opaque-typed value keeps the generic float printer reachable. `write-string`
  tracks the column the same way. These sites skip the character-vector normalizer via
  `compiler/StringValuedForms.certainlyString` -- a closed, conservative set, since a false
  true drops a needed normalization.
- **A future `~F` case the primitive cannot express goes INTO the primitive, never back into an
  inline arm**; `LispMacroExpanderTest.aFixedDecimalDirectiveIsOneCallAndNotAnInlinedScaleRoundSliceExpansion`
  fails the moment `round`/`princ-to-string`/`subseq`/`%string-concat` reappear.
- `~F` WITHOUT `d` is not this primitive: it is one call of `%fmt-fixed-field` (below), because
  it needs the shortest digits and an exact tie, which `_fixed_dec` has no way to decide on WASM
  (no bignum in the hand-written body). A `~,2F` program is byte-identical across that change
  (2026-12-06: 3,510 B P1, 4,913 B component, 11,575 B JVM class).

## The shortest-digit directives: `~E` without `d`, and `~G`
`format-float.lisp`, called by BOTH paths. Entries: `(%fmt-exp-field x w d e k ovf pad marker at
general)` (the renderer's `~E`-without-`d` and `~G` arms, and the literal call when `w` or `d` --
for `~G` also `k` -- is given), `%fmt-exp-free` / `%fmt-general-free` (the literal call otherwise).
`~E` WITH `d` stays inline (`decimalExpExpr`) and in the renderer's `%fmt-exp`: a `~,2e` program
carries no float printer's digits (14,132 B P1, byte-identical across this). The digits are parsed
out of the free-format printer's text, so nothing is computed per backend.

- **From the 17 significant digits of a double on** (`FormatRenderer.exponentDigits(d, k)`; `~,16e`)
  `~E` with `d` is the shortest digits too, followed by zeros: scaled and rounded, the mantissa is
  wrong in its 17th digit (`~,16e` of pi `...7932`, SBCL 2.2.9 `...7930`) and leaves 64 bits from the
  19th on. Nothing rounds, so without `w`, and with `k <= d`, the call is `%fmt-exp-free`: a `~,18e`
  program is 14,825 B P1 (2026-12-28), a `~26,18e` one, through `%fmt-exp-field` and its rounding,
  25,177; the wrong digits were 11,951 and 12,233.
- **The float gate reads the control's TEXT**, so a digit count only an argument's VALUE gives (`~,vE`
  of a literal 20, `~,vF` of a literal nil) would call definitions nobody injected.
  `FmtParser.requireSpelled` declines those, and the renderer the gate injects for a declined control
  prints them. Opening the gate at every such `v` instead cost each `~,vF` program 4.2 KB of JVM class.
- **Why two free entries**: they never round (every digit is printed; `~G`'s `d` is at least
  `q`), and the exact-tie rounding (`%fmt-fixed-round-up-p`'s `rational`) is what costs: routing
  them through `%fmt-exp-field` made a `~e`-only program 17,861 -> 29,893 B P1 (+12 KB, and the
  call was the only one, so no shaker could drop the arm). Their texts are `%fmt-exp-field`'s with
  `w` and `d` absent; `FormatRendererTest` compares them (literal free entry vs runtime field).
  `%fmt-fixed-finish` + `%fmt-float-trim-zeros` cost ~3.5 KB P1 there, so the free entries join
  with `%fmt-float-join` instead (zero takes `f = 0`, so no trailing zeros arise).
- Rules, each from CLHS 22.3.3.2/22.3.3.3 or a probe of SBCL 2.2.9 (2026-12-06, double-float
  default): `~wE` fits `f = w - sign - exponent - max(k,0) - 1` fraction digits, at least one
  significant digit (`k <= 0`: `1 - k` places), no trailing zeros, the fraction's `0` and then an
  integer `0` only where `w` holds them (probe: `~5e` of 0.0 `.0e+0`, `~6e` of -0.0 `-.0e+0`,
  `~8,,,0e` of 1d10 ` 0.1e+11`). One column or none left past the sign and the exponent prints
  every digit (probe: `~4e`/`~3e` of 1/3 `3.333333333333333e-1`, `~4,,,3e` likewise; `~5,,,3e` of
  1/3 `333.e-3`). Rounding is `%fmt-fixed-digits`' (exact value, tie away from zero: `~6e` of 1.25
  `1.3e+0`, `~5e` of 2.5 `3.e+0`); a carry starts over one power up. `e` too small: a larger `e`,
  or `w` overflow characters (probe `~9,,1,,'*e` of 1d10). A non-real is `%fmt-nonreal-field`'s
  (both paths); an infinity prints unpadded (SBCL prints it unpadded under `~E`/`~G`).
  `-0.0` keeps its sign (`~e` `-0.0e+0`, `~g` `-0.    `, as SBCL).
- `~G` (CLHS): `ee = e + 2` (4), `ww = w - ee`; the F branch is `~ww,dd,,ovf,padF` plus `ee`
  spaces, `k` reaches only the E branch. An F-branch overflow prints `max(ww, 0) + ee` overflow
  characters (probe: `~8,,,,'*g` of 123.456 `********`, `~1,,,,'*g` of 1.5 `****`). `n` comes from
  the unrounded value (`~,2g` of 9.999 `10.0    `).
- Not matched, SBCL 2.2.9's (2026-12-06; a 2,100-row grid, `~1e`..`~13e`, k -2..3, 26 `~G`
  controls, 30 values; 249 rows differ, every one below):
  - `~E` rounding at `w` on a float-scaled value: ties either way (`~5e` of 1.5 `1.e+0`, of 3.5
    `3.e+0`), non-ties too (`~8e` of 1.0005 `1.001e+0`, the exact value is below the tie); the
    every-digit case prints that value's digits (`~4e` of 1.5 `1.4999999999999997e+0`).
  - A carry is not renormalized or is dodged: `~5e` of 9.99 `10.e+0`, `~7e` of 9.999 `9.999e+0`
    (8 columns), `~6e` of 9.96 `9.96e+0`; here `1.e+1`, ` 1.0e+1`, `1.0e+1`.
  - `~G` without `d`: more than 7 integer digits, more than the shortest digits, print in fixed
    notation (`~g` of 1d10 `10000000000.    `; SBCL counts the integer's trailing zeros in `q`),
    here `1.0000000e+10` (CLHS's `q` has no trailing zeros); the
    E branch prints `dd` fraction digits (`1.23450000e-4`; CLHS `d`, `1.23450e-4`), which also
    overflows `~8,,,,'*g` of 1d-5 to stars where this prints `  1.0e-5`.
  - A rational: SBCL converts to single-float (`~8e` of 1/3 `3.333f-1`), here to double.
  - SBCL's own free `~E` of 1234.5 is `1.2344999999999999e+3`.
- Cost (2026-12-06, P1 / JVM class, before -> after): `~8e` 17,808 -> 32,204 / 20,175 -> 47,329
  (the rounding, which `~8f` already carries: 27,540); `~8,2g` 113,908 -> 30,588 / 107,384 ->
  47,335 (the renderer is gone); `~e` 17,861 -> 18,310 / 34,585 -> 37,158; `~g` 18,477 ->
  18,887 / 35,248 -> 37,023; a renderer program 114,486 -> 116,853 / 107,989 -> 112,088. No
  float directive, `~,2f`, `~$`, `~,2e`: byte-identical. `~f`/`~8f`: the same code, but the file
  is injected whole before the shakers, so its helper numbering and one 6-byte dead constant
  slot moved (P1 -6 B, JVM same size, different bytes).
- Pinned by `FormatRendererTest` (both paths, the gate's rows) and ci-spec `format-fixed-overflow`
  (both paths, SBCL leg), `format-exponential`, `format-directive-exponential`,
  `format-general-float` (two).

## `~F` without a digit count: `%fmt-fixed-field`
`(%fmt-fixed-field x w k overflowchar padchar at)` in `format-float.lisp` is the whole field, the
literal expansion's one call and the renderer's arm; the gate is the float gate's (`~f` whose
second parameter is absent). Each rule's source, CLHS 22.3.3.1 or a probe of SBCL 2.2.9
(2026-12-06, `*read-default-float-format*` `double-float`):

- A rational is converted by `(float x 1.0)` (CLHS; SBCL's single-float gives `0.33333334` for
  `~f` of 1/3, here `0.3333333333333333`).
- No `w`: the shortest digits in fixed notation at any magnitude, `k` a digit shift (probe:
  `~f` of 1d7, 1d-5, 1d100, 1.7976931348623157d308 never take an exponent).
- `w`: `f = w - sign - integer digits - 1` fraction digits; the shortest digits when they fit,
  else rounded at `f` on the EXACT value, a tie away from zero (probe: `~2f` of 0.95 is `.9`,
  `~4f` of 1.015 `1.01`, `~3f` of 0.125 `.13`, `~3f` of -2.5 `-3.`). Only a dropped tail of
  exactly `5` needs the exact value (the shortest digits are then the tie point itself), so
  `rational` runs only there. Trailing zeros go; an empty fraction takes `0` and an empty integer
  part `0` only where `w` holds them (CLHS; `~3f` of 1d-10 `0.0`, `~2f` `.0`). One column past
  the sign holds nothing, so it takes every digit (probe: `~1f` of 0.3333333333333333 is
  `.3333333333333333`, `~2@f` likewise). `-0.0` keeps its sign (read off the printed text; probe `-.0` in `~3f`).
- A non-real: its `princ` text padded on the RIGHT with padchar to `w`, the overflow character
  unused; a complex on the LEFT with spaces (probe: `~5,,,'*,'-f` of `'abcdefg` `ABCDEFG`,
  `~10,,,,'*f` of `#c(1 2)` `   #C(1 2)`). `%fmt-nonreal-field` serves `~E`/`~G`/`~,dF` in the
  renderer the same way, and `~$` with spaces on the left for both kinds (probe: `~,,5,'*$` of
  `:x` is `    X`).
- Not matched: a rounding that carries into a new integer digit. SBCL prints `~3f` of 0.999 as
  `.999` (`***` with an overflow character), `~2f` of 0.995 as `.99`, `~4f` of 99.96 as `99.96`;
  here `1.0`, `1.`, `100.` -- what `w` holds. And `k` with `w`: SBCL fits the unscaled value
  (`~2,,-1f` of 0.5 is `.05`, `~2,,2f` of 1d-10 `00.`); here the scaled one (`.1`, `.0`).
- Under a LITERAL control, a non-real argument of `~,dF`, `~$` and `~E` with `d` still
  signals a `type-error` from `%fixed-decimal` or the inline `~E` arithmetic; the renderer prints
  it as above. The literal path would need a `realp` arm with `%princ-piece` behind it at every
  such site: +1,596 B P1 / +1,322 B JVM on a `~,2F`-only program (2026-12-06), for an argument
  that is a bug in the program. Not made.
- `%fmt-float-finite-p` declares its argument a double: undeclared, its subtraction was the only
  generic one a `~f` program had, 13,999 B P1 against 12,298 (2026-12-28).
- Cost (2026-12-06): `(format t "~f" x)` 3,803 -> 17,135 B P1, 11,518 -> 42,076 B JVM; `~8f`
  5,182 -> 27,931 B P1 -- of which the exact-tie rounding is ~8 KB, absent from `~f` without `w`. A renderer program +8,156 B P1 (106,515 -> 114,671). A native shortest mode of
  `_fixed_dec` would be the route if that size matters.
- Pinned by ci-spec `format-fixed-overflow` (both paths, SBCL leg) and `FormatRendererTest`.

## `~E`'s scale factor
`decimalExpExpr` and `%fmt-exp` share one rule (CLHS 22.3.3.2): `k > 0` puts `k` digits before
the point, `k <= 0` puts `-k` zeros after it; the exponent counter STARTS at `1 - k`, so the
normalization loop leaves the printed exponent. The point is always printed (`~,0e` of 2.0 is
`2.e+0`, as SBCL). Not matched: SBCL's own deviations when rounding carries
(`~,3,,0E` of -9.9999 is SBCL `-1.000e+1`, here `-0.100e+2`); up to 16 digits the zero before the
point stays where `w` does not hold it (`~5,2e` of 0.0 `0.00e+0`, SBCL `.00e+0`). An infinity and a
NaN have no normalized form (the loop would not end): they print as `~A` prints them, unpadded, as
SBCL does and as `~E` without `d` does. The literal expansion's test is `(= (* a 0.0) 0.0)`, 35 B P1 a
site; `(- a a)` costs 103 there. Pinned by ci-spec `format-directive-exponential`, the infinities by
`FormatRendererTest` and `LispEvaluatorTest.evalFormatExponentialParams`.

## Injection (compile path) and lazy load (interpreter)
`LispMacroExpander.expandTopLevelDefinitions` appends `FormatRenderer.defuns()` at BOTH exits
(`withFormatRenderer`) -- including the early "nothing to splice" fast path that the plainest
runtime-control programs take. The gate scans the PRE-EXPANSION program for (a) a renderer call
already present; (b) `#'format`; (c) a `(format ...)` whose control the static path will
decline, decided by running the SAME `FmtParser`; (d) a signal designator with a computed datum
and arguments after it, or with a LITERAL control whose message `formatMessagePieces` builds as a
renderer call (`~p` and the other declined directives) -- `signalRendersRuntimeControl`, repeating
`expandSignalDesignatorInner`'s case split because the expansion it predicts has not run yet, and
calling `formatMessagePieces` itself for the literal. (d) carries the renderer for
`(warn ctrl a b)`; only `error` also injects `%error-runtime`. Until 2026-09-29 the literal half was
missing: `(error "~d arg~:p" n)` in a program with no `handler-case` compiled to a call of the
undefined `%fmt-render` (`JvmLispCompilerTest.anUncaughtErrorWhoseLiteralControlOnlyTheRendererCanLowerReportsItsMessage`,
`WasmLispCompilerIntegrationTest.warnWithALiteralControlOnlyTheRendererCanLowerRendersIt`). (e) The
registry's condition `:report`s are scanned beside the program, as `mayCreateInstances` and
`mayCreateComplex` scan them: a `warn` of a class with a report of its own inlines that
report at the site (`expandTypedSignal`), and `define-condition` left it in the registry. Only the
routed report runtime carries it into the scan otherwise, so under `SignalMessages.LAZY` (wasm-GC
outside EH mode) `uiop:not-implemented-error`'s `(apply #'format ...)` report compiled to a call
of an undefined `%fmt-render` and warned
(`WasmLispCompilerIntegrationTest.anUncaughtConditionOutsideEhModeStaysSilent`, under
`UndefinedWarnings.forbid`). The cost, measured 2026-10-23: the dead-code pass drops the renderer
such a module never reaches, but the `*print-pretty*` initialization it spells stays (+48 B on
`(uiop:chdir "/tmp")`, +171 B on a two-form toy). A program with no way in carries
none of the renderer (NOT tree-shakeable -- every arm is reachable from
`%fmt-render`). The interpreter cannot inject top-level defuns, so
`LispEvaluator.ensureFormatRendererLoaded` evaluates the same forms on the first resolution of a
`%FMT-` name.

### The `~/name/` arm is injected SEPARATELY
`%fmt-user-function` lives in `format-render-slash.lisp`; `withFormatRenderer` appends either it
or `format-render-slash-stub.lisp` -- never both, never neither, since `%fmt-directive`'s `#\/`
arm calls the name unconditionally. That arm resolves a function out of runtime data, exactly
the condition under which `--optimize`'s funcall-dispatch gate must keep every function
dispatchable ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md)). The function
takes the directive's prefix parameters after `at-p`, an omitted one as nil (CLHS 22.3.5.4; SBCL
2.2.9, 2026-12-27: `~3@/f/` passes five arguments, 3 last).

- Presence is signalled BY NAME: `FormatRenderer.FUNCTION_DESIGNATOR`
  (`%fmt-function-designator`, defined only by the real arm) is in `RuntimeNameProducers`'
  trigger set. The gate is `FormatRenderer.namesFunctionDesignator` -- does any STRING LITERAL
  (post-splice, post-prune) spell a `~/name/` -- plus `--dynamic`. Compile-path only; the
  interpreter always loads the real arm.
- `FormatRenderer.functionDesignatorNames` is the ONE scanner behind both this gate and
  `LibraryDefunPruner`'s "a `~/name/` is a function reference" rule.
- **Trap: the stub's message must contain no TILDE.** A signalled condition carries the rendered
  text in `format-control` and printing it renders that text AGAIN as a control string, so a
  directive in the message re-enters the stub outside the `handler-case` that caught the first
  one. Pinned by
  `JvmLispCompilerTest.formatUserFunctionDirectiveSignalsWhenTheCompileNeverSawTheDirective`
  and its WASM twin.

## Why the renderer is Lisp source
`FormatRenderer` reads `format-render.lisp` with the real `LispReader` -- the reason `macro`
sits ABOVE `reader` in the dependency order. Many small defuns on purpose
([wasm-function-body-size.md](wasm-function-body-size.md)); the resource needs a
`resource-config.json` entry to survive native-image (`NativeImageResourceConfigTest`).

## The argument list is a materialized VECTOR
**Invariant: inside the renderer `all` is not the argument list — it is the pair
`(list <the list as given> <a vector of it, or nil>)` that `%fmt-args` builds once per rendering
LEVEL, and every read goes through `%fmt-arg` / `%fmt-count`.** A read the vector cannot serve
falls back to the very `(nth i list)` / `(length list)` the renderer used to make, so no answer
moves; before it, `(format nil "~{~a~}" <n-element list>)` was quadratic in `n`. A monotone cons
cursor cannot serve it -- `~*`, `~:*`, `~n@*` and `~?`/`~{` recursion make the access RANDOM.

- Only a PROPER list is materialized, and only at 8+ elements; a dotted list, a non-sequence, a
  string, a vector and a short list get `(list x nil)`.
- `(%fmt-arg all i d)` reads index `i` for directive `d` and SIGNALS past either end
  (`%fmt-no-arg`, below); a non-list keeps `(nth i x)`'s answer. `%fmt-count` of a non-list is 1
  (the argument is never inspected), so `(format nil "~{~a~}" 5)` is `(nth 0 5)`'s type-error on
  the body's first read, while `(format nil "~v{ ~}" 2 0)` is `"  "` (SBCL 2.2.9, 2026-12-06: a
  body reading nothing runs to the count over any argument but nil). A pass that consumes nothing
  ends the loop only without a count (SBCL would not end). ci-spec `format-runtime-control-string`;
  the static path declines such a body, so only the renderer implements it. `%fmt-shape` scans with a nil `all`, so `%fmt-param` reads a `v`
  only when `all` is non-nil.
- The pair is rebuilt per NESTED level: `~{`'s list argument, `~:{`/`~:@{`'s per-pass sublist, a
  logical block's list argument, `~?`'s list through `%fmt-render`.
- The iteration directives collect their pieces and join once: `%fmt-join` halves the piece list
  until one string is left, O(n log n) characters copied, no mutable buffer.
- **Trap: a new directive arm reading `all` must use those three functions.** `(nth i all)` reads
  the wrapper cons and answers quietly wrong text instead of signalling past the end.
  `%fmt-cat`-per-character inside `%fmt-run` stays quadratic in the CONTROL STRING.

## Deliberate divergences
- **A malformed control renders as text**: an unknown directive, an unterminated `~{`, a trailing
  `~`; a literal control the static parser rejects signals at the call instead (above; an unknown
  directive it declines, so it renders there too). Exceptions: the absent `~/name/` arm,
  a missing capability rather than bad input, and the range errors of the no-radix `~r` below.
- **A read past the argument list SIGNALS** a `simple-error` (`format:
  not enough arguments for directive ~a`, `format: ~* moves outside the argument list`) -- every
  directive SBCL 2.2.9 rejects with `No more arguments` / `No previous argument` / `Index out of
  bounds`, measured directive by directive 2026-10-30: the argument directives, `v`, `~[` (all three
  forms), `~{`, `~?`/`~@?`, a block `~<...~:>`, `~/name/`, `~:p` at the first argument, and `~*`
  / `~:*` / `~n@*` leaving `[0, count]`. `~@{`, `~^`, `#` and `~t` still render; a forced `~:{...~:}`
  over no sublist runs against an empty one (`%fmt-sublist`), so its first read signals, as SBCL's
  does. Until 2026-10-30 the missing argument rendered `NIL` ("a report must not fail while
  reporting"); a rendered message now enters a condition only as its text control
  ([error-handling.md](error-handling.md)), so only a report whose own `:format-control` lacks its
  arguments signals while printing, as SBCL's does. Pinned by ci-spec
  `format-runtime-control-signals-a-missing-argument`, whose `ci-fmt-both` rows run a `~{` body
  through BOTH paths. A `~^` ends only the current pass of a `~:{`/`~:@{` (CLHS 22.3.9.2); until
  2026-10-30 the renderer ended the whole iteration there.
- **`~t`, `~p`, `~<...~>`, `~_`, `~i` and `~/name/` are renderer-only.** If the static path grows them,
  drop them from this list, not from the renderer.
- **`~<...~>` is JUSTIFICATION, `~<...~:>` a LOGICAL BLOCK, and the closing directive decides.**
  A justification's `~;` segments consume arguments in turn; a logical block's first section is
  the prefix (a `~@;` separator makes it per-line) and, with three sections, the last is the
  suffix, neither consuming an argument, and a `~:<` block's prefix and suffix default to `(` and
  `)` (CLHS 22.3.5.2; petalisp prints a shape `(~ 3)` through one, which came out `~ 3` until
  2026-11-07; ci-spec `esrap-enablement-language-group`); a block WITHOUT `@` takes one LIST
  argument as its whole argument list, and prints any other as `write` does.
- **The pretty arms are a stub pair** (`format-render-pretty.lisp` / `-stub.lisp`, like the slash arm):
  the real one, taken exactly where the program defines `%pp-layout` (`FormatRenderer.definesPrettyLayout`),
  writes a logical block, `~_`, `~I`, `~:T` and a block's `~T`/`~&` as the pretty printer's markers
  ([pretty-printer.md](pretty-printer.md), "The layout of a logical block") and lays a rendered text out
  where it is written: `%fmt-render` (a string) from column 0, `%fmt-render-to` (a written text, the
  destination handed in by every write site, `FormatRenderer.callTo`) from the destination's column,
  or not at all when the destination is the pretty stream of a block in progress. `~?` recurses through
  `%fmt-render-raw`, never laid out half-way. `formatThroughDestination` renders a computed control, and
  a literal one the static path declines, for its held destination (`rendersWholeAtRunTime`). **Trap:**
  rendered through `(format nil ...)`, such a text is laid out apart from the block it is written into.
  The stub renders as on a stream that is no pretty stream: a block unbroken, `~:@_` a newline, `~:T`
  nothing. Cost: a
  renderer program +1.6 KB P1 / +0.8 KB JVM (2026-12-05).
- **Justification is a stub pair too** (`format-render-justify.lisp`, real where a string literal spells a
  `~>` without colon, `FormatRenderer.spellsJustification`, or under `--dynamic`): segments padded into
  `mincol` + k `colinc`, `minpad` in every gap but a lone right-justified segment's, uneven padding to the
  LAST gaps (SBCL: `~10<a~;b~;c~>` is `"a   b    c"`), only the segments processed to their end; `~:;`
  writes the first segment when `column + text + n` passes the width (72 by default). A justification
  holding `~W`, `~_`, `~I`, `~:T` or a logical block, any of them anywhere in a control whose
  justification spells `~:;`, and a logical block whose prefix or suffix holds a directive or that has
  more than three segments signal (CLHS 22.3.5.2). Cost: +7.8 KB P1 for a program spelling one. The
  pretty, justification and `~W` gates share the float gate's scanner and its test's rows (`FormatRendererTest`).
- **Columns run through a composite**: every `~(`, `~[`, `~{` pass and `~?` goes on behind the last
  line of `out` (`%fmt-lead`), so `~T`, `~&` and `~:;` inside one measure from the line's start, up to
  the cap above.
- **`~/name/` resolves as if by `find-symbol`, INTERNAL spelling first** (`:` and `::` equivalent,
  CLHS 22.3.5.4): `find-symbol`'s answer, then `PKG::NAME`, then `PKG:NAME`, first `fboundp`
  wins. It opens and closes its string stream by hand, never `with-output-to-string`, because the
  WASM EH gate scans for a `with-*` form and would put a tag section into modules that catch
  nothing.
- **`~W` is `write`: `prin1` while `*print-escape*` or `*print-readably*` is on, `princ` otherwise**, on
  both paths. The static path expands in Pass 2, after `injectMvSpillGlobal` chose the `defvar`s, so a
  literal control spelling `~W` counts as a mention of both (`FormatRenderer.spellsWriteDirective`).
  `~:W` and `~@W` bind nothing: `*print-level*`/`*print-length*` bound in the expansion would route
  every such program through `%print-cased`. ci-spec `format-directive-write`,
  `pretty-printer-lays-out-logical-blocks`.
- `~r` without a radix (none, or `v` reading NIL) is renderer-only (the static parser declines it) and
  spells the integer: cardinal, `~:r` ordinal, `~@r` Roman 1..3999, `~:@r` old Roman 1..4999, every other
  parameter ignored; `|n| >= 10^66` (cardinal, ordinal) and the Roman ranges SIGNAL `simple-error` with
  SBCL's text -- signalled on data like a missing argument. The
  ordinal's error names `|n|` with its last two digits dropped, as SBCL does. A non-integer argument prints
  as `~a` (CLHS 22.3.2; SBCL signals a `format-error` instead). Pinned by `FormatSpelledNumbersFixture` on
  all four backends and ci-spec `format-r-without-a-radix-spells-the-number`; SBCL 2.2.9 answered all 1,312
  rows of a 0..10^100 sweep identically on the interpreter, JVM, P1 and component, literal and runtime
  control (2026-10-07).
- **A `v` that reads nil is a parameter not given** (CLHS 22.3.1.2; SBCL 2.2.9), on both paths: the
  static path reads a run-time width as `(or v 0)` and a pad character as `(or v #\Space)`, the
  renderer's `%fmt-nth` treats nil and absent alike. A sign may be `+`.
- **`~^` takes up to three parameters** (`~n^` zero, `~n,m^` equal, `~n,m,k^` non-decreasing). `~:^`
  ends the `~:{`/`~:@{` around its pass (`%fmt-escape` answers `:all`), and without a parameter fires in
  the last pass: `%fmt-sublist` hands a pass the count of the sublists after it behind `%fmt-args`' pair.
  `~{` over a list and over the arguments share one loop, `%fmt-passes`.
- `~x`/`~o`/`~b`/`~r` answer UPPERCASE digits on both paths (`ClWhoE2eTest`); `~&` measures the
  column from the text rendered so far, the literal path's `t` destination using the real one and
  an opening `~&` asking the destination ("What the LITERAL path lowers to").
- **A signal's runtime control renders EAGERLY, into the message** -- the condition carries the
  rendered text in `format-control` and nil `format-arguments`, on BOTH paths
  ([error-handling.md](error-handling.md)).

### `%shortest-decimal`: Java's `%.nf`, another rule
`(%shortest-decimal value places)` rounds the digits of `Double.toString` half up and writes zeros
behind them (`java.util.Formatter`, "Float and Double"): 1/4 at one place is `0.3`, 1.005 at two
`1.01`, where `%fixed-decimal` rounds `x * 10^d` half to even, so neither can be the other. The sign is
the double's highest bit (`-0.00`), no places leave no point, a NaN and an infinity are their names.
`FixedDecimal.shortest`, `_shortdec`, `_shortest_dec`; `FixedDecimalTest`. The WASM body holds no data --
it writes its text from the last character to the first and its names are `i64` constants -- and
interning a string while a runtime body is built is too late: the data is fixed by then. Only a program
naming the primitive holds the body, at `--optimize=off` too.

`%shortest-scientific` (Java's `%.{places}e`) and `%shortest-general` (`%.{places + 1}g`) round the same
digits half up. All three are one function `_shortest_dec` of `(f64, i32)` on WASM, whose body holds the
forms the program names and reads which from the number: `places`, `~(places * 2)`, `~(places * 2 + 1)`;
a program naming `%shortest-decimal` alone holds the body it had. The exponent is told after rounding
(9.995 at two places is `1.00e+01`), and `%g`'s form by the rounded number (999999.5 of six digits is `1.00000e+06`).
The interpreter and the JVM ask `String.format` with no locale.

## The float printer: one Schubfach selection on all four backends
Free-format float text (`print`/`princ`/`prin1`, `princ-to-string`, `format ~A`/`~S`, the array
printers, jzon JSON output) is **byte-identical on all four backends**: the shortest decimal that
reads back as the same IEEE value, chosen exactly as `Double.toString` chooses it (Schubfach;
fewest round-tripping digits, two-digit minimum, closest to the value, ties to the even
significand), with Java's notation thresholds (plain for decimal exponent -3..6) and CL's
lowercase exponent marker. Authority: `am.ik.rontolisp.FloatText` (`doubleText` =
`Double.toString` + the `E -> e` rewrite, `singleText` likewise).

- Interpreter `LispDouble.print()` / `Environment.displayString`/`printString`; JVM
  `_lispToString`/`_lispToDisplayString`; WASM GC and `--no-gc` one hand-emitted runtime
  (`WasmSchubfachRuntimeBuilder`): `_dec_fmt` writes the text after either digit printer below.
  The selection is Raffaello Giulietti's (`todec`, MIT; its notice heads the files,
  `.kb/java-frontend-provenance.md`).
- **The table at the default level, the window at `size`** (2026-12-30): the default level and
  `--optimize=off` select with the 523-byte sparse table of powers of ten (`SchubfachTables`;
  `_schub_umulhi`/`_schub_g`/`_schub_rop`, `_f64_dec`/`_f32_dec`); `--optimize=size` and `closed`
  keep the 272-byte window (`_dec_scale` over `_dec`, one factor of ten a pass). Both print the
  same text (probe over random bits, subnormals, max/min, powers of two on interpreter, JVM, P1
  and component, plus `--no-gc`; `WasmLispCompilerIntegrationTest.`
  `theTableAndWindowFloatPrintersAgreeOnEveryBackend`). `--no-gc` follows the same two levels.
  A module that prints no float is byte-identical across levels: GC places the table as an
  `OwnedDataSegment` behind the character tables (owned by `FUNC_DEC_G`) and keeps the window
  reserved for address stability; `--no-gc` lays the table only when `ftoaUsed`.
- Size (raw / gzip -9, 2026-12-30): pi_approx default 1,755/1,197 -> 2,774/2,061, PiApprox
  1,601/1,121 -> 2,620/1,969 (+1,019 raw); every `--optimize=size` row and the Workers
  (hello-clack, hello-ningle, httpbin, spring-di) byte-identical; every `--optimize=off` row
  +1,756 raw (the unshaken module carries the table). Time, 200,000 `princ-to-string` of a double
  on wasmtime 51, CPU s minimum of 5 runs: two-digit decimals 0.10 / 0.15, quotients 0.12 / 0.21,
  random bit patterns 0.15 / 4.98 at default(table) / size(window); the pre-change default
  window (nine powers a pass) took 2.59 on random.
- A division goes down to sixteen bytes of fraction, and eight of them answer "is there one": the
  exact quotient says otherwise for three doubles, whose digits are the same either way.
- `ShortestDecimalTest` mirrors the arithmetic against `Double.toString` / `Float.toString`; ci-spec
  `ieee-float-shortest-round-trip-printing` and java-spec
  `a-double-prints-as-the-shortest-text-that-reads-back` run the emitted code. A longer run of the
  mirror: 12.5 million edge and random doubles, 24 million decimals and quotients, 165 million
  floats.
- **`(%double-text d)` / `(%single-text f)`** (internal) are the text with the letter `E`: a Java
  `Double.toString`. `_dec_fmt` takes the letter as an argument, a constant where a program holds
  one spelling; a literal operand folds (`PureBuiltinFolder`). `--no-gc` has only `%double-text`.
- **Single-float width**: scalars are all `double-float`, but a packed `#f(...)` element prints at
  its **f32** width (`FloatText.singleText`, `_f32_dec` on wasm, a transient `Float`/`TYPE_F32BOX`
  box on the JVM/GC print path) so `#f(0.1)` round-trips; `aref` still answers the widened double.
- A program whose only prints are literals folds them to static text (`WasmLiteralPrint`) and
  carries none of it. Not touched: `~F`/`~$`/`~E` keep their
  fixed-decimal renderers (a REQUESTED digit count), and `read`/`parse` stay on the
  eisel-lemire/parseDouble side.
