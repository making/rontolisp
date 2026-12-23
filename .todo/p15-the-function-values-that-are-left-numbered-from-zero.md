# The function values a module makes, numbered from 0 once the dead ones are gone

Difficulty: High

A function value's number (`funcId`, the closure's first field) is its place among all the
functions the compiler saw: the defuns first, the lambdas behind them. What the shake leaves is a
few thousand of them, most of them lambdas, so nearly every number is large and the table by
funcId (`am.ik.wasm.WasmKeyedCallees`, `.kb/optimize-dead-code-elimination.md`, "The callees of
function values, a table by funcId") is mostly empty.

Measured 2026-12-24 on `152ac802c`, in front of `WasmKeyedCallees` (the numbers a dispatcher is
handed; the constants in code that are one of them and take three bytes of LEB):

| module | function values | numbers up to | such constants | the table's slots |
| --- | --- | --- | --- | --- |
| spring-boot-webmvc's Worker | 3,808 | 78,528 | 3,701 | 10,225 |
| its start-up left to the module | 4,172 | 89,453 | 4,245 | 10,978 |
| spring-boot-rest-client's Worker | 3,861 | 80,019 | 3,933 | 10,363 |
| rest-controller's Worker | 1,295 | 35,054 | 1,368 | 5,021 |
| hello-mvcfn `-Pspring`'s Worker | 1,117 | 27,843 | 1,189 | 4,266 |
| spring-di at `size` | 964 | 23,728 | 975 | 3,400 |
| the ci-spec corpus at `size` | 11,723 | 21,615 | 4,403 | 16,163 |
| hello-clack's Worker | 1,529 | 3,497 | 0 | 3,497 |

Numbered 0 .. n-1 (computed, not built):

- a byte of each such constant (up to 8,191 is two bytes of LEB): 1.0-1.4 KB of a Spring Worker,
  3.7-4.2 KB of a Boot one.
- the number is the slot: no choice of two places in a dispatcher (18 B each), no null slots
  between, shorter element segments.
- 6,400 of the 20,000 slots free on Boot, which `WasmKeyedFunctions` runs out of ("The functions
  of a dispatch's arms"). Freeing 3,696 of them, by leaving to its ladder the one key that stands
  alone (68,560, between 302 and 72,256; each dispatcher's read of its slot longer by some 26 B
  for it), measured: spring-boot-rest-client's Worker -3,678 B, Boot's -463, Boot's with its
  start-up left -3,186. Not made: this item frees more for nothing.

## Where

- `WasmLispCompiler.narrowLadders` knows the values a kept function makes (`live`) and rebuilds
  the ladders over them: the place to give the new numbers, a permutation (the live ones first,
  each part in its old order) rather than a map with holes, so that a table sorted by funcId can
  be sorted again.
- The constants: `WasmLambdaCompiler.emitClosureValue`, `WasmQuoteCompiler.compileSharedFunctionBox`
  (two), `WasmAsyncEmit`'s resume function (two; one packed beside the site's number in an i31).
  They have to be told from any other `i32.const` once the bodies are bytes: a LEB padded to five
  bytes, as a relocation of an object file is, which nothing else emits, keeps the module valid
  before the rewrite.
- The data: `_lookup`'s registry rows, `_fun_name`'s rows (sorted by funcId, a defun's its index).
- What else reads or compares one: the arity shapes (`WasmRuntimeBuilder.arityShape`, the number
  from bit 16 up, 65,535 the largest it names -- the renumbering lifts that ceiling for most),
  `_uc_frame_p`, the ladders' pages.
- A smaller step if that is too much: number a function as a value where it is first made one, in
  the lambdas' counter, so that Boot's numbers end near 10,300 (most constants a byte shorter, the
  table's key its slot, no slot freed).

## Exit

No module of the corpus larger (the Java examples, size-report, the ci-spec corpus, the Workers
and served components), the answers the same on the four backends, the sizes in
`.kb/optimize-dead-code-elimination.md`; or the numbers there that say why not.
