# `getf`: a loop at the site, or one scan the module shares (wasm-GC)

**Invariant: on all four backends `getf` reads its list by `car` and `cdr` alone until it is nil.** The
first key `eql` to the indicator answers its value; a value missing at the end is nil (SBCL signals); a
tail that is no list is `CDR`'s type-error, `CAR`'s behind a key that matched (wasm-GC: in EH mode, a
trap outside it). The arguments evaluate once, in order, the default too, and a `(return)` written in one
leaves the program's block, not one of the scan's.

On wasm-GC a site is that loop (`LispMacroExpander.expandGetf`) or a call of `%getf-runtime`
(`getfRuntimeWrapper`: the same loop over its parameters, `getfScan`). The interpreter's `GETF`
(`Environment`) walks alike by hand. The JVM writes the loop at every site.

## Which site calls (`WasmExprCompiler.callsSharedGetf`)

| Site | Size levels | Default level |
| --- | --- | --- |
| in a function of the runtime (`Ctx.getfCallers`): a built-in's wrapper, or a name starting with `%` | call | call |
| any other of the program | call | loop |

The helper is injected where two sites or more would call it: two in a function of the first row (of the
wrappers, one the program can reach), or, at the size levels, two `getf` forms in the program. One alone
is the smaller in line: a function of the first row holding one is a caller only where a reachable wrapper
holds two, for the shaker may leave it the only one.

- **Where the sites are** (hello-clack, default level, 2026-12-24): of 389 compiled, 289 are the keyword
  parsing of the wrappers (`#'remove` as a value: ten), 94 stand in generated functions
  (`%asdf-set-metadata` 22, `%asdf-build-component` 8, the arms of `%error-runtime` 1 to 4 each) and 6 in the
  program and its libraries. **A `&key` parameter is none**: it calls `%ll-key-cell`
  ([lambda-lists.md](lambda-lists.md)).
- **Why the default level keeps the program's loops**: the call is the slower where the key is near.
  CPU of a loop of `getf`s against the loop before 2026-12-24 (wasmtime 51, nine rounds alternated, min /
  median): the first of eight keys -4 / -13% in line, -3 / +19% called (EH mode -14 / -19%, +6 / +25%);
  the last of eight -33 / -32% and -12 / -15%; absent -17 / -18% and -13 / +14%; an indicator in a
  variable -2 / -8% and +22 / +16%. A wrapper's parsing called: `(funcall #'position ..  :start 1 :end 3)`
  in EH mode -19 / -10%, `#'remove` and `#'delete` with `:start` and `:count` -12 / -11%.
- **At the size level the call costs no time** (EH mode, seven rounds): six options read with `getf`
  -18 / -13%, `#'position` called with five keywords -15 / -4%, with two -7 / -4%.
- `--optimize=off` has no helper, so every site is the loop: nothing would shake it.
- The helper has no dispatcher case (`callOnlyRuntimes`). A program that reaches no `getf` is byte-identical.

## The loop

- A literal symbol is compared where it stands, one `ref.eq` without the general `eql` a variable would
  bring into the module.
- The loop ends on `null`, not `atom`: `atom` proves the cursor a cons for the reads behind it
  ([wasm-ref-type-fold.md](wasm-ref-type-fold.md)), which was worth 20 to 25 B a site in EH mode, but let
  a dotted tail answer the default. `(cdr cur)` is read once for both the value and the step.

## The type fold goes through the call

The fold ([wasm-ref-type-fold.md](wasm-ref-type-fold.md), "A search") decides a site's loop from what the
site passes; one body joins what every site passes, and decided nothing: `(getf nil k d)`, which a wrapper
called without keywords is, cost `mapcar` with `position` 784 B at the size level, and a list with no
symbol in it 727 B at the default. `WasmLispCompiler` declares the helper a `WasmRefTypeFolder.Search`: a
call of a list that is only null is its default, and any other answers the default or a car, the car only
where one can have the key's type.

## Places

`(setf (getf place k default) v)` evaluates `place`'s subforms once (`PlaceTemps`), then `k`, an effectful
default, `v`. `remf` removes a key whose value is missing with it: the splice is `cdr`'s read of the cell,
nil answering nil (`WasmRemfTailCompiler`, `JvmRemfTailCompiler`, `%REMF-TAIL` in `Environment`).

## Numbers (2026-12-24, raw / `gzip -9`)

| Module | Before | After |
| --- | --- | --- |
| hello-clack Worker | 532,573 / 229,824 | 515,299 / 228,667 |
| hello-ningle Worker | 1,077,306 / 439,712 | 1,050,531 / 437,184 |
| hello-tiny-routes Worker | 554,058 / 240,461 | 536,029 / 239,315 |
| httpbin Worker | 119,875 / 54,251 | 119,459 / 54,184 |
| hello-servlet Worker | 200,294 / 97,185 | 199,832 / 97,071 |
| hello-mvcfn-spring Worker | 616,929 / 386,012 | 616,187 / 385,750 |
| rest-controller Worker | 1,422,346 / 812,825 | 1,421,658 / 812,847 |
| spring-di, size level | 1,189,080 / 644,787 | 1,188,996 / 644,777 |
| hello-clack, default level | 1,190,223 / 303,718 | 1,139,468 / 301,796 |
| zlib, default level | 110,854 / 34,901 | 110,751 / 34,910 |
| zlib, `--optimize=off` (the loop alone) | 569,670 / 159,775 | 550,945 / 157,915 |
| a program that can call any built-in by name (`examples/console/calc.lisp`), default level | 211,189 / 53,036 | 183,044 / 51,979 |
| the same, size level | 111,394 / 44,685 | 101,087 / 44,042 |

The rest-controller, spring-di, hello-clack default and `calc.lisp` rows were taken a merge earlier than the
others. None of the 29 rows of the size report measured is larger, nor of 36 ci-spec cases at the size
level. Larger: `examples/clojure/collections.clj` at the size level (+7 B: of the module's sites the shaker
leaves `make-hash-table`'s alone) and a lone `getf` with a computed indicator in EH mode at the default
(+20 B, the report of a tail that is no list). JVM classes of 22 programs: 850,538 / 312,527 -> 836,476 /
311,799, none larger.

## Pinning tests

- `PropertyListFixture` (interpreter, JVM, wasm at three levels: malformed lists through a literal
  indicator, a computed one and `#'getf`), `GethashPlaceOrderFixture.EVALUATION_ORDER` (a `getf` place),
  ci-spec `getf` and `getf-default-and-rassoc-if`.
- `WasmLispCompilerTest.aSequenceOperatorSiteDoesNotCarryItsOwnCopyOfTheSharedConversions`: a site at the
  size level, a wrapper at the default.
- `WasmRefTypeFolderTest.aSearchCallAnswersAsItsLoopWouldWhereTheCallStands`.
