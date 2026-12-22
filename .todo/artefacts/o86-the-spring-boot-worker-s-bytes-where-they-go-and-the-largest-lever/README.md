# The Spring Boot Worker's bytes: the census tools and the coder's lab

What `.kb/spring-boot-worker-census.md` and `.kb/optimize-dead-code-elimination.md` ("The
initial memory, packed: range coding") were measured with, 2026-12-22 at `e59586aca`.

Nothing here was read off another coder's source. The range coder is range coding as G. N. N.
Martin described it (1979), with binary decisions and adaptive probabilities; the model's
shape (the trees, the slots) is `WasmRangeDataPack`'s own. `xz`, `zstd` and `gzip` were run as
programs, for their sizes and times alone.

## The module compiled

The CLI's build of the pom's `worker` execution, from a `mvn package` of a copy of
`examples/java/spring-boot-webmvc` (its `target/classes`, `target/spring-aot/main/sources`,
then the sources jar of each dependency: the `sourcePath` lines of
`target/rontolisp/worker.wasm.status`, in that order, joined with `:`):

```bash
SOURCE_DATE_EPOCH=1767225600 java -Drontolisp.startup-image=all \
  -Drontolisp.wasm.debug-func-sizes=true \
  -jar rontolisp-exec.jar src/main/java/com/example/Application.java \
  --java-source-path "$roots" --java-parameters --optimize=closed \
  -o worker.wasm --no-wasi --host-output --emit-worker-entry 2> build.err
```

The same bytes as `mvn package`'s `target/worker/worker.wasm`.

## The census (`tools/`)

| Tool | Reads | Answers |
| --- | --- | --- |
| `wasmsec.py MODULE` | a module | its sections, a row each, summing to the file; the data segments |
| `origin.py BUILD.ERR [ORIGIN]` | the `[func-size]` lines | the bodies' bytes by origin (a lambda is its owner's); an origin's forty largest functions |
| `ophist.py DUMP [TOP]` | `wasm-tools dump MODULE` | the code section's bytes by instruction; with `OPERANDS=N`, the N commonest whole instructions |
| `datacensus.py MODULE [DATA_MAP [KIND]]` | a module packed by `WasmDataPack` (LZ4), the string table's map | the packed bytes by what they make, every packed byte charged to the memory bytes it makes; a kind's forty largest entries |
| `census.diff` | -- | two measurement switches, never a build: `-Drontolisp.wasm.debug-data-map=FILE` (the string table: kind, address, bytes, who placed it, the text's beginning) and `-Drontolisp.startup-image.debug-bytes=FILE` (the image's bytes by what they are of: an instance's by its class) |

`census.diff` applies to `e59586aca`; the module it compiles is the same bytes.
`datacensus.py` reads an LZ4-packed module: one compiled before the range-coded pack, or at
the default level.

## The coder (`lab/`, `tools/`)

- `lab/Lab.java IMAGE`: the image's cost, in the model's own bits, under several parses
  (window, chain, lazy, the distance before) and models (the literals' context, a literal
  behind a match, the probabilities' shift); `Lab2.java` the same tokens under tables of
  codes, whole and by block; `Lab4.java IMAGE N` with N distances kept; `Lab5.java IMAGE
  CHAIN` a parse by prices. `IMAGE` is the memory a module starts with, as bytes
  (`datacensus.py`'s decoding, or the active segments of `-Drontolisp.wasm.debug-core`'s
  module).
- `tools/mkmodule.py IMAGE BASE OUT.wasm`: a module whose memory starts as the image;
  `tools/PackDrive.java` (package `am.ik.wasm`, beside the compiled classes) packs it by each
  pack; `tools/time.mjs IMAGE BASE MODULE...` instantiates each under node, checks the
  memory and prints the medians (`--liftoff-only`, `--no-liftoff` for a tier alone).
- `tools/RangeProbe.java IMAGE [NAME FROM LENGTH]...` (package `am.ik.wasm`): the range-coded
  stream of an image, and what each named span costs it (the stream with the span zeroed,
  less).
- `tools/requests.mjs DIR REQUESTS [ROUNDS]`: a Worker (`worker.js`, `worker.wasm`)
  answering a request a line (the o40 artefacts' `boot-requests.txt`), the instance's making
  and the first request timed over fresh instances.
