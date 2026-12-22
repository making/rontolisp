# A served Java program's first request: the bodies still compiled whole

Difficulty: High

Filed 2026-12-22 out of o87; rewritten 2026-12-23 around what its second round left. Raw
bytes first: a lever that grows a module is listed with what it buys and not made; the
corpus (the Java examples, size-report, ci-spec) with each, no Worker larger, the answers
the same on the four backends.

## Made

- (2026-12-22) `Object`'s three dispatchers, and every dispatch whose arms each leave the
  function, are a `return_call_indirect` through a table of functions at the size levels
  (`am.ik.wasm.WasmTabledArms`; `.kb/optimize-dead-code-elimination.md`, "The arms of a
  dispatch, a table of functions"). The LZ4 decoder writes a sequence's literals by
  `memory.init`.
- (2026-12-23) The dispatchers over function values call a callee of a fixed count through
  that table by its funcId at the size levels (`am.ik.wasm.WasmKeyedCallees`;
  `.kb/optimize-dead-code-elimination.md`, "The callees of function values, a table by
  funcId"): Boot's Worker 4,035,870 / 2,048,890 -> 3,991,630 / 2,044,102, its 29 dispatch
  functions of 94,627 B seven of 6,592, its first `GET /` 2,654,608 B of machine code ->
  2,126,132. The environment read once and the ladders in pages (the levers 2 and 3 of the
  first round) went with the ladders.

## Measured (2026-12-23, `spring-boot-webmvc`'s Worker of 3,991,630 B, node 24.22.3)

The first `GET /` compiles 3,164 functions: 277,521 B of body, 2,126,132 B of machine code
(`.kb/startup-image.md`, "The first request": "The bodies compiled whole"). The largest
bodies still compiled whole for one of their arms:

| what | body | machine code |
| --- | ---: | ---: |
| `%class-uses%placed` | 5,351 | 30,884 |
| `%class-annotations%placed` and its `%2` | 3,153 | 35,428 |
| `%own-annotation` and its three parts | 7,084 | 88,604 |
| `%method-default%placed` | 2,625 | 16,992 |
| two runtime bodies (`_func_358`, `_func_359` of the listing) | 11,735 | 64,684 |

## Levers

1. **The tables over class objects**: their arms are their own instructions, so through
   the arms' table each is a function appended and the table grows by a seventh and more
   (`%class-annotations%placed` and the like, 600-2,900 B a table of 257 arms).
   `JavaLowering.armFunctions` makes an arm a function where a sparse text's saving pays
   8 B for it; what the arms cost as functions from the start, against the machine code
   above, is not measured. The module's one table holds 20,000 slots, of which Boot's
   Worker has 14,897 taken (10,234 by funcId, 4,663 arms).
2. **What the table by funcId leaves**, each with what it is worth:
   - **A module whose function values fit no table keeps its ladders.** Boot's component
     at `size` (no `closed`: some 29,000 function values) has 422,933 B of dispatch in 222
     functions of 15,635,194. The slots are 20,000 because `wasmtime serve`'s pooling
     allocator gives a table that many and an instance one table; a table of the keys of
     the densest runs alone, the others left to the ladder, is not tried. Its cases
     handing on the environment read once made this module 10,654 B larger in the first
     round (`.kb/wasm-function-body-size.md`, "Keeping the dispatch ladder bounded"), and
     why is still not looked into: the modules that shipped that lever's gain are the
     table's now.
   - **A ladder in pages is left as it is**: the ci-spec corpus as one program, thousands
     of callees of a rest list or optional parameters. Built as one body there it was
     10,580 B larger (`.kb/wasm-function-body-size.md`).
   - **A callee of a rest list or optional parameters stays an arm of each arity.** A Lisp
     Worker's dispatch is these arms: hello-clack's six dispatchers are 63,910 B of
     756,025 with the table (76,280 before). An arm is its own code, so a function for it
     saves a block and a label and costs an entry and a slot: bytes about even, what an
     engine compiles at a dispatcher's first call the gain (hello-clack's instance,
     `_initialize` and first `GET /` compile 1,640,836 B of machine code with the table,
     1,778,276 before; what of it is these arms is not measured).
   - **The reports a dispatcher assembles**: what is left of Boot's seven dispatchers is
     6,592 B, some 800 B each, most of it the not-a-function and undefined-function
     messages each assembles for itself. One function they call would take some 4 KB of
     Boot's and of rest-controller's Worker; it needs an index among the runtime's.
   - **A callee without its environment parameter is a function appended to pass the
     others on** (some 350 of Boot's 1,701 appended functions, nine bytes each).
     `WasmUnusedParams` keeps the parameter where at most one other call pushes a null
     for it; with two, rest-controller's Worker was 222 B larger and hello-clack's 426 B
     smaller.
3. **The intern table's slots**: 512 KB of memory reserved for 21,952 entries hashed at the
   first `intern` (4.4-8.7 ms left of it). Rows sorted and searched take both away and cost
   bytes (`.kb/symbol-runtime-api.md`, "`_intern` is a hash table").

## Exit

Each lever made, or measured on the corpus and recorded in `.kb/startup-image.md` with what
it costs.
