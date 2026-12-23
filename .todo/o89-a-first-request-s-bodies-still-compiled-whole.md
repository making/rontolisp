# A served Java program's first request: the bodies still compiled whole

Difficulty: High

Filed 2026-12-22 out of o87; rewritten 2026-12-23 around what its third round left. Raw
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
- (2026-12-23, third round) An arm that tail-calls a function of another type than its
  dispatcher's is the callee's slot (the arms' own call; a default's arm that reads the key
  stays behind the call), and at the size levels integer keys too spread for a table are
  searched in the data in front of the arms' blocks (`.kb/optimize-dead-code-elimination.md`,
  "The arms of a dispatch, a table of functions" and "A chain over integer keys, a
  table"): Boot's Worker 3,991,630 / 2,044,102 -> 3,969,431 / 2,042,157, its first `GET /`
  2,126,132 B of machine code -> 2,017,740 (`%own-annotation` and `%method-default%placed`
  gone from it). The dispatchers' not-a-function and undefined-function reports are one
  function where that pays (`.kb/error-handling.md`, "Applying a value that names no
  function"): every Worker and served component 1.4-2.6 KB smaller, Boot's 3,967,852 /
  2,041,724.

## Measured (2026-12-23, `spring-boot-webmvc`'s Worker of 3,969,431 B, node 24.22.3)

The first `GET /` compiles 3,168 functions: 265,532 B of body, 2,017,740 B of machine code
(`.kb/startup-image.md`, "The first request"). The largest bodies left:

| what | body | machine code |
| --- | ---: | ---: |
| two runtime bodies (`_func_358`, `_func_359` of the listing) | 11,735 | 64,684 |
| `%class-annotations%placed` and its `%2` (arms the same but for the global they read) | 3,153 | 35,428 |
| `%class-uses%placed` (searched; 158 of 234 arms `i32.const K; return_call F`) | 2,747 | 27,104 |
| `ObjectUtils.arrayEquals` | 4,235 | 24,400 |
| the value printer (`FUNC_PRINC_VAL`) | 3,770 | 23,096 |

## Levers

1. **Arms the same but for a constant**: 846 arms in 11 dispatches of Boot's Worker push
   one `i32.const` in front of the same instructions (the constructor makers'
   `i32.const K; call; return`, `%class-uses%placed`'s `i32.const K; return_call F`,
   `%jdk-tests`). The constants as a table in the data read by the index, and one call,
   would be some 8 B an arm less and take `%class-uses%placed` from the first request.
   Not tried; gzip grew on every Worker whose arms became slots, and a table of constants
   in the packed data may again.
2. **Arms the same but for the global they read** (`%class-annotations%placed`): a global
   is nothing the data can hold, and a second table (of `eqref`) is refused by `wasmtime
   serve`'s pooling allocator. An array of the globals, made once, is the candidate; its
   cost is not measured.
3. **The wrong-count report a dispatcher assembles**: some 110 B of each of Boot's seven
   dispatchers (the message through `_arity_message` where the module names operators,
   the pieces otherwise, then the `program-error` and the throw). One function
   `(shape, got)` for every dispatcher and `_arity_chk` needs the shape's two encodings
   (a funcId above it where `namedArms`) read alike; not measured.
4. **What the table by funcId leaves** (each measured in the second round): a module whose
   function values fit no table keeps its ladders (Boot's component at `size`: 422,933 B
   of dispatch in 222 functions); a ladder in pages is left as it is (the ci-spec corpus
   as one program); a callee of a rest list or optional parameters stays an arm of each
   arity (hello-clack's six dispatchers 63,910 B of 756,025); a callee without its
   environment parameter is a function appended to pass the others on (some 350 of Boot's
   1,701, nine bytes each; `WasmUnusedParams` keeps the parameter where at most one other
   call pushes a null for it).
5. **The intern table's slots**: 512 KB of memory reserved for 21,952 entries hashed at the
   first `intern` (4.4-8.7 ms left of it). Rows sorted and searched take both away and cost
   bytes (`.kb/symbol-runtime-api.md`, "`_intern` is a hash table").

## Exit

Each lever made, or measured on the corpus and recorded in `.kb/startup-image.md` with what
it costs.
