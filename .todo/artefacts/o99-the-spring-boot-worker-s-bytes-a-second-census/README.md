# The Spring Boot Worker's bytes, a second census: the tools

What `.kb/spring-boot-worker-census.md` ("The third census") and the `with-mutex` lever's
numbers were measured with, 2026-12-23 at `3e04cf0ab`. The census itself reuses the tools of
`.todo/artefacts/o86-the-spring-boot-worker-s-bytes-where-they-go-and-the-largest-lever/`
(`wasmsec.py`, `origin.py`, `ophist.py`, `census2.diff`, `ImageOf.java`, `ZeroProbe.java`):
`census2.diff` applies to `3e04cf0ab`, and its two changed classes compiled with `javac`
against the exec jar and put in front of it on the class path make the same bytes as the jar
alone. Every script reads `O99` (a scratch directory: `tools/`, `req/`, the examples' built
copies under `ex/` and `ex-spring/`, `corpus/`) and `CHECKOUT` (the checkout).

| Tool | Reads | Answers |
| --- | --- | --- |
| `datacat.py DATA_MAP BASE LENGTH [OUTDIR]` | the string table's map (`census2.diff`), the image's first address and length (`ImageOf`) | the entries by kind (`datacensus.py`'s `category`, the start-up image's blob apart), memory bytes each; a span file a kind for `ZeroProbe` |
| `ngrams.py DUMP N [TOP] [norm]` | `wasm-tools dump MODULE` | the commonest runs of N instructions by their bytes, `norm` the indices taken out |
| `funcof.py DUMP LOG PATTERN [TOP]` | the dump, the `[func-size]` lines | the functions whose instructions match, by origin (`origin.py`) |
| `uwp.py WAT` | `wasm-tools print MODULE` | the `unwind-protect` shapes (a `try_table` catching tags 0 and 1) by what their two cleanups hold: 780 of the Boot Worker's empty |
| `PeepProbe.java MODULE [OUT]` (package `am.ik.wasm`) | a module | `WasmPeephole` over it, its size before and after |
| `build-ex.sh OUTDIR EXAMPLE [MVN-ARGS]`, `mvn.sh` | -- | a copy of an example packaged against the compiler, the plugin and the side modules `install`ed into `$O99/repo` |
| `Recompile.java`, `recompile.sh CP EXAMPLE-DIR WHICH OUTDIR [KEY=VALUE]` | a built example's status file | its execution again with the compiler on `CP` (the same bytes as `mvn package`) |
| `workers.sh OUTDIR CP [NAME...]`, `servlet.sh`, `lispworker.sh` | the built examples | the census's Workers and components, each as its pom or `build.sh` compiles it |
| `corpus.sh OUTDIR CP`, `corpus.txt`, `corpus-diff.py A -- B`, `corpus-run.sh` | -- | the 95 modules (the Java examples at the default level and at `size`, size-report's, the closed Workers and components), what two compilers make of them, their runs under wasmtime; `sed/w4.lisp` and `w10.lisp` are hello- and httpbin-tiny-routes' `worker.lisp` with `tiny-routes/lite` read as `tiny-routes` |
| `cicorpus.sh TAG CP` | `cicorpus/ci-corpus.lisp`, the cases' sources of `ci-spec.yaml` in order | the corpus as one program at the default level, at `size` and as a component, run |
| `answers.sh LIST DIR...`, `requests.mjs`, `req/` | Workers (`worker.js`, `worker.wasm`) | their answers to a list, each against the first's |
| `serve-rc.sh COMPONENT OUT LIST` | a component | its answers under `wasmtime serve` |
| `trace.sh DIR LISTING`, `trace-top.py`, `first-request.mjs`, `fresh.sh ROUNDS DIR...` | a Worker | what its first `GET /` compiles under node 24 (`--trace-wasm-compilation-times`); the thread CPU of fresh processes in turn |

The peephole's second run was found by printing, at the first run, each function called and
dropped with its body's bytes: `%java-volatile`'s body there was `ref.null eq; local.tee;
global.set` (the multiple-value channel's clear) `; local.get; drop; global.get` -- one pure
value only after `WasmDeadGlobalStores` and `WasmLocalSink`.
