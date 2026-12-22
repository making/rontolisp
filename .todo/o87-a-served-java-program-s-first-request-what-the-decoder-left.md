# A served Java program's first request: what the image's decoder left

Difficulty: High

Filed 2026-12-22 out of o29. A start-up image's decoder was the largest part of a Spring
Worker's first request and is the backend's own code now (`.kb/startup-image.md`, "The
decoder's own bodies"). What a first request is made of since is measured there ("The first
request", "What a first fetch is made of after the decoder's own bodies"), with the probes
in `.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm/boot-probe/`. Each lever
below is the run time's or the lowering's, not the image's: it moves every module's bytes.
So: the corpus (the Java examples, size-report, ci-spec) with each, no Worker larger, the
answers the same on the four backends.

## Measured (2026-12-22, `spring-boot-webmvc`'s Worker under node 24.22.3, thread CPU, load 40)

A fresh process's first `GET /`: 233 ms -- the instance 25, `_initialize` 78, the request
134 (423 before the decoder's bodies: 25, 262, 135). `rest-controller` 148 (15, 24, 112),
`hello-mvcfn -Pspring` 76 (7, 15, 53).

## Levers, largest first

1. **The intern table's fill**, 10-11 ms of Boot's request and a fifth of what the request
   itself runs: the first run-time `intern` or `symbol-name` (`%http-method-keyword` of the
   request's method, whose keyword java.lisp turns back into text; `getClass()` through
   `%java-class-of-tag`) hashes every compile-time row into the table -- 21,991 rows into
   65,536 slots, FNV-1a over each name. Candidates: the rows sorted by hash where the module
   is compiled and searched, a table only for what a run interns anew (no fill, and no
   512 KB reserved); or no keyword where the program reads the method as text. A table
   filled in the data is the slots' bytes in every module.
2. **The universal methods' searches, compiled whole at their first call**: `%string`
   46,827 B, `%equals` 40,844, `%hash` 36,325 and `_dispatch_0` 33,979 are a third of the
   485,606 B of body the first request has Liftoff compile (some 40 ms; 3,252 functions,
   3,718,624 B of machine code), each a search over every class's layout address of which a
   request passes a few leaves. Cut into pages as `_dispatch_page_N` is, a request compiles
   the pages its classes fall in; some 12 B a page and function, to be sized on the corpus.
3. **The data's unpack**, 17 of the instance's 25 ms: 1,363,798 B to 3,215,756 B in 219,382
   sequences, each match (11.6 B on average) a `memory.copy` call. An inline copy of a short
   match is bytes in every packed module's decoder (`am.ik.wasm.WasmDataPack`).
4. **`call; global.set` by the thousand**: the three chunks of `(setq g (%startup-value))`
   are 44 KB of body and 815 KB of machine code, the literal strings' function 30,839 B and
   550,044 B -- a reference stored into a global is some 90 B of machine code a site. Only a
   global that is no wasm global of its own changes it (todo 013).

Measured and no lever found: `_initialize`'s three scavenges (21.8 ms, everything they copy
is the image's and lives), the collector's marking during the request (25 ms, the heap
33 MB), Spring's own first dispatch (37 ms compiled ahead, `AnnotationsScanner.scan` 24).

## Exit

Each lever made, or measured on the corpus and recorded in `.kb/startup-image.md` with what
it costs.
