# A served Java program's first request: the bodies still compiled whole

Difficulty: High

Filed 2026-12-22 out of o87, which made the intern table's fill a quarter and `Object`'s
three searches tables in the data (`.kb/startup-image.md`, "The first request": "What was
made of those levers"). What a first request still has the engine's baseline tier compile
whole is below. Raw bytes first: a lever that grows a module is listed with what it buys and
not made; the corpus (the Java examples, size-report, ci-spec) with each, no Worker larger,
the answers the same on the four backends.

## Measured (2026-12-22, `spring-boot-webmvc`'s Worker of 4,381,187 B under node 24.22.3)

The first `GET /` compiles 3,199 functions: 407,236 B of body, 3,434,952 B of machine code
(`--trace-wasm-compilation-times`; the o29 artefacts' `first-request.mjs` and
`trace-report.py`). A quarter of that machine code is four functions:

| function | body | machine code | what it is |
| --- | ---: | ---: | --- |
| `_dispatch_0` | 33,656 | 322,000 | the ladder of a call of no argument, its cases in line |
| `%string` | 19,394 | 206,368 | the table's loop, then a `br_table` of 1,468 arms |
| `%equals` | 18,105 | 187,172 | the same |
| `%hash` | 14,020 | 159,572 | the same |

An arm is `local.get; return_call`, or the constant of a method moved into it: some 13 B
with its block and its label. The 22 `_dispatch*` functions the request enters are 65,488 B
of body and 628,808 B of machine code.

## Levers

1. **The arms in pages**: a function a page of arms, chosen by the clause's upper bits, so
   a request compiles the pages its classes' clauses fall in. Some 12 B a page and
   dispatcher: raw grows, so sized first, and made only where something else pays for it.
2. **The arms through a table of functions**: an element a method (2-3 B) where an arm is
   some 13, some 30-40 KB of the three, and no arm to compile. Against it: a dispatcher stays
   a `br_table` of direct calls because Cranelift's `call_ref` is many times a direct call
   (`.kb/wasm-tail-calls.md`, "Engines"), so this is a Worker's shape at most, measured on V8
   and on wasmtime; a method moved into its arm is a function again; the element segment is
   bytes the pack does not see.
3. **`_dispatch_0`'s cases in pages of functions**, as a ladder past its body bound already
   is (`.kb/wasm-function-body-size.md`): the request's closures fall in few of its pages.
   Raw grows by a page's header.
4. **The intern table's slots**: 512 KB of memory reserved for 21,952 entries hashed at the
   first `intern` (4.4-8.7 ms left of it). Rows sorted and searched take both away and cost
   bytes (`.kb/symbol-runtime-api.md`, "`_intern` is a hash table").
5. **The LZ4 decoder's literals by `memory.init`** out of the segment, a sequence of none no
   call: 17 B less of decoder and 2 of its 12 ms on Boot's stream, measured in o87 and not
   made. A default-level module and a served component keep LZ4
   (`.kb/optimize-dead-code-elimination.md`, "The initial memory, packed: Huffman codes by
   block"), so it stands by itself; whether a served component at `closed` keeps it is todo
   o92's.

## Exit

Each lever made, or measured on the corpus and recorded in `.kb/startup-image.md` with what
it costs.
