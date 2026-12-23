# A component's core import names are inner wiring

Difficulty: Medium

The core module of a component imports each host function by the interface's id and a field name
(`wasi:http/types@0.3.0` `[async-write]body-stream`, the id written out again for each), and the
component's core instances export the field names to it. Nothing outside the component reads
either. Measured 2026-12-23 (`--optimize`; the Spring ones `closed`), octets of the names alone:

| component | size | the imports' names | the core instances' | both |
| --- | ---: | ---: | ---: | ---: |
| `examples/net/http-handler.lisp` | 128,501 | 1,543 (39) | 1,037 (55) | 2,580, 2.0% |
| `examples/java/hello-servlet` | 525,622 | 1,857 (46) | 1,237 (66) | 3,094 |
| `examples/java/rest-controller` | 1,746,569 | 2,371 (60) | 1,237 (66) | 3,608 |
| `examples/java/spring-boot-rest-client` | 3,877,208 | 2,913 (72) | 1,634 (84) | 4,547 |

Names of one or two letters would leave some 130 to 200 octets of it.

Plan:

1. Number the names in `WasmComponentBuilder` where a core instance is made and the core module's
   import section is written, in one place, for the core modules this build makes itself (the
   adapter's own, `w` and `mem`, are short already). A `--no-wasi` module and a Preview 1 one keep theirs: the host reads them.
2. What else reads them: `rl_precompile`'s host, `WasmTreeShaker` (which imports survive), tests that
   look for a field by its name.
3. Raw and `gzip -9 -n` over the corpus; the names repeat, so gzip gains less.
