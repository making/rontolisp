# The documented wasm sizes are those of before the values held

Difficulty: Low

`doc/{en,ja}/compiling/wasm.md`, `doc/{en,ja}/java/spring-mvc.md`, `doc/{en,ja}/java/webmvc-fn.md` and the READMEs
under `examples/cloudflare-workers/` and `examples/java/` state the sizes of `fba24d1e9`. The modules are 0.8 to
1.3 % smaller since (`.kb/optimize-dead-code-elimination.md`, "The order of the operands"). Not restated: it takes
some twenty Spring compiles, 1 to 4 minutes each, on a machine that was to be kept free.

Measured on `4381bf84a`, 2026-12-24, raw / `gzip -9`, the documented number in front. The array type test in one
call (`4af15f8ca`) is not in it: with it spring-boot-webmvc's Worker is 3,170,519 / 1,844,482.

| module | documented | now |
| --- | ---: | ---: |
| hello-mvcfn-spring's Worker | 652,913 / 394,756 | 647,965 / 393,173 |
| its component | 673,315 / 403,868 | 666,265 / 401,837 |
| rest-controller's Worker | 1,504,046 / 832,575 | 1,491,471 / 828,418 |
| its component | 1,569,366 / 863,402 | 1,549,240 / 857,897 |
| spring-boot-webmvc's Worker | 3,247,312 / 1,865,615 | 3,217,471 / 1,854,960 |
| hello-mvcfn's on `webmvc-fn-lite` | 203,903 / 99,280 | 202,095 / 98,791 |

Plan: with no other size change on its way, compile on one tree each module the pages name (also mvcfn `-Pspring`,
the `--optimize=size` ones, the start-ups left to the module, `@EnableWebMvc`, spring-boot-webmvc's component and
spring-boot-rest-client), and replace the numbers in both languages and the READMEs, the shares computed from
them too.

Exit: the pages state one tree's sizes.
