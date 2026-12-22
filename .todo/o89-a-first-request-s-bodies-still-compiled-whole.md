# A served Java program's first request: the bodies still compiled whole

Difficulty: High

Filed 2026-12-22 out of o87; rewritten 2026-12-22 around what its first round left. Raw
bytes first: a lever that grows a module is listed with what it buys and not made; the
corpus (the Java examples, size-report, ci-spec) with each, no Worker larger, the answers
the same on the four backends.

## Made (2026-12-22)

- `Object`'s three dispatchers, and every dispatch whose arms each leave the function, are a
  `return_call_indirect` through a table of functions at the size levels
  (`am.ik.wasm.WasmTabledArms`; `.kb/optimize-dead-code-elimination.md`, "The arms of a
  dispatch, a table of functions").
- The LZ4 decoder writes a sequence's literals by `memory.init`.

## Measured (2026-12-22, `spring-boot-webmvc`'s Worker of 4,263,301 B on `b69d500d2` with those, node 24.22.3)

The first `GET /` compiles 3,204 functions: 326,452 B of body, 2,653,792 B of machine code
(3,376,280 before the ladders' arms were read once and merged, 3,024,360 with that;
`.kb/startup-image.md`, "The first request": "The bodies compiled whole"). Over a quarter of
it is still a body compiled for one of its arms:

| what | functions | body | machine code |
| --- | ---: | ---: | ---: |
| the dispatchers over function values | 22 | 52,524 | 544,972 |
| of them `_dispatch_0`, 925 cases in one body | 1 | 28,853 | 289,240 |
| the tables over class objects | 40 | 19,040 | 192,560 |

## Levers

1. **The dispatch over function values through a table of functions.** Boot's 77 dispatch
   functions are 154,027 B of body (3.6% of the module): a per-arity dispatcher tables
   every function value of the other arities by its shape, 33,132 of the selectors' 52,578
   labels (`.kb/optimize-dead-code-elimination.md`, "A ladder's arms"). One table indexed by
   the function's id, a segment a run of ids that are values; `_dispatch_N` its prologue,
   `table.get`, a test of the function's type (`ref.test` of the callable type of N
   arguments) and `return_call_ref` with the environment and the arguments; a function of
   another arity is then a miss by its type, reported by a shape read off that type, with no
   label an id; a variadic or optional callee stays a case of a ladder over those alone.
   No case is compiled for another's call, and the labels go. Against it, each to be
   measured: every pass in front of `WasmTabledArms` leaves a module with a table as it is,
   so the table is written last from cases the passes kept as they were, or each pass learns
   the table; `WasmUnusedParams` takes the environment parameter of a callee that reads
   none, whose type is then another; the single-call move puts a callee's body into its case
   (two fifths of `_dispatch_0`'s arms); Cranelift's indirect call is 1.4-4.2 ns dearer
   (`.kb/wasm-tail-calls.md`, "Engines"), so the size levels at most; a slot's function
   index is what deflate packs least, and the arms' table left the Workers' gzip where it
   was within some hundred bytes either way, so the labels that go are the gain to count.
   `WasmTabledArms` leaves a ladder as it is today for its wrong-count reports, which `br`
   to the assembly behind the cases, and for its selector in two digits.
2. **A dispatcher's cases handing on the environment read once** (a local the body sets in
   front of its selector; `.kb/wasm-function-body-size.md`, "Keeping the dispatch ladder
   bounded"): on `b69d500d2` Boot's Worker 4,266,019 / 2,105,019 -> 4,253,617 / 2,102,402
   (4,250,899 / 2,100,429 with the arms' table), rest-controller's -8,446 B, hello-mvcfn
   `-Pspring`'s -1,706, hello-servlet's -325, the corpus none larger -- and Boot's component
   at `size` 10,654 B larger (15,877,796 -> 15,888,450). What the ladders' pass loses there
   is where to look: it is the one module found that grows.
3. **Every dispatcher of more than 256 cases in pages at the size levels**: over lever 2,
   Boot's Worker 4,250,899 / 2,100,429 -> 4,245,879 / 2,101,144 and 2,630,336 B of machine
   code at its first `GET /` -> 2,452,324, rest-controller's, shiori's and spring-di's
   modules some 1,000 B smaller, the Clack, tiny-routes and ningle Workers 87-3,207 B
   larger. A page costs 104-190 B as built and some 20 B either way behind the
   passes; paged only where its pages are the fewer bytes as built, no module grows and
   Boot's `_dispatch_0` stays one body. A page's own copy of the wrong-count report is the
   largest part of its cost: one report a dispatcher, which its pages tail-call, is where to
   look first.
4. **The tables over class objects**: their arms are their own instructions, so through the
   table each is a function appended and the table grows by a seventh and more
   (`%class-annotations%placed` and the like, 600-2,900 B a table of 257 arms).
   `JavaLowering.armFunctions` makes an arm a function where a sparse text's saving pays
   8 B for it; what the arms cost as functions from the start, against these 192,560 B of
   machine code, is not measured.
5. **The intern table's slots**: 512 KB of memory reserved for 21,952 entries hashed at the
   first `intern` (4.4-8.7 ms left of it). Rows sorted and searched take both away and cost
   bytes (`.kb/symbol-runtime-api.md`, "`_intern` is a hash table").

## Exit

Each lever made, or measured on the corpus and recorded in `.kb/startup-image.md` with what
it costs.
