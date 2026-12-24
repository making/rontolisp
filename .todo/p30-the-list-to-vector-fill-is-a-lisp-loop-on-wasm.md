# The list-to-vector fill is a Lisp loop over generic accesses on wasm

Difficulty: Low

`%seq-list-to-vector` (`.kb/seq-conversion-runtime.md`) is `(make-array (length l))` and a `do` that
stores each element through the subscript check, the generic setter and the generic `+`.

State 2026-12-24: written, measured and NOT on integration, for one failing test. Three commits and a
merge of `ed2c4ec39` on the local branch `todo/p30`:

1. `7fedbdceb` `WasmLocalCopies` takes a copy by `local.tee` as one by `local.set`. Without it 2 fails
   `WasmLispCompilerTest#aFunctionThatOnlyHandsItsParametersOnIsNoneAtTheOptimizingLevels`.
2. `d067b4a46` a runtime function `_list_to_vec`, and `_vec_of` / `_charvec_of` as the maker of every
   vector and string whose storage is at hand (the JSON parser, `make-array` of a dimension proven an
   integer), the cell made with its fields. The JVM keeps the defun, its output the same bytes.
3. `79ea755c0` `WasmInliner` counts live callers only, and a body's own bytes, where it moves once (the
   default level, `--no-gc`). **The one that fails**
   `WasmRefTypeFolderTest#anOptionalNoCallPassesCostsNothingOnceTheMarkerTestIsDecided`: an optional's
   program is 750 B against its two-required twin's 745, where both were 761. The moved body leaves
   `i32.const 2; ref.i31; ref.cast (ref i31); i31.get_s`. Compiled with 2 alone the two are 761.

The other 548 tests of the last run passed on the merge.

Measured raw / `gzip -9`, all three without and with them, on `ff642a00b`: httpbin's Worker 120,465 /
54,378 -> 120,213 / 54,330, hello-clack's 581,281 / 251,068 -> 580,622 / 250,862, hello-ningle's
1,137,410 / 467,022 -> 1,135,285 / 466,178, `examples/java/http/Server.java`'s 157,328 / 76,137 ->
157,002 / 76,078, zlib at the size level 59,362 / 27,332 -> 59,273 / 27,298; 71 small programs 633,211 ->
610,711 at the default level, 576,274 -> 560,326 at the size level. One of the 71 is larger, a
`json-parse` under a `json-stringify`: 36,681 -> 36,702, 21 B, and 15 at the size level (`gzip` 18 and 1
smaller): `WasmCallSites` gives `_vec_sync` the header its four callers build, a shared maker by itself.
3 alone, on `ddb895e1c`: the 71 at the default level 616,682 -> 614,331, nothing at the size levels.

Plan:

1. Leave 3 out, or teach `WasmPeephole` that a box unboxed at once is its integer and keep it. Out is
   the short way: it is worth nothing at the size levels.
2. Run the tests of the wasm passes, all of them (`WasmRefTypeFolderTest` was run late), the array,
   string, sequence and JSON ones, and the four backends.
3. Measure again behind the string form (`b7bec0410`), which took two callers of `_charvec_of`; the
   JSON program too. Correct the numbers the branch has in `.kb/`.
4. A Spring Worker without and with it: only hello-mvcfn-spring's was measured, on `ddb895e1c` and
   without 1's commit (634,505 -> 634,039 raw).
5. spring-boot-rest-client's Worker, `9753e3ba7~` against `20bceb47a`: not measured.
   spring-boot-webmvc's is smaller (`.kb/map-family.md`, "Size").

Exit: no module of the size report and no Spring Worker larger than before, the four backends alike, and
the numbers in `.kb/seq-conversion-runtime.md`.
