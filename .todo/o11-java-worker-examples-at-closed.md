# The Java Worker examples at --optimize=closed

Difficulty: Low

`examples/cloudflare-workers/hello-mvcfn-spring` is compiled `--optimize=closed` (one thread:
nothing lowered twice); the other Java Workers are still `--optimize=size`, and none of them
does what closed refuses (`doc/en/compiling/wasm.md`, "No Thread Switch Inside a Function"): a
request's thread runs to its end on the host's call. The served corpus's closed leg runs the
same libraries (`hello-servlet`, `hello-mvcfn`, `mvcfn`, `guestbook`, `keyvalue-sessions`,
`blobstore-parts`).

Measured 2026-12-08 (raw / gzip -9; each example's `build.sh` flags, `size` -> closed):

| example | `size` | closed | resumable at `size` |
| --- | --- | --- | --- |
| `hello-mvcfn-one-source` | 558,024 / 180,995 | 549,139 / 177,814 | 6 of 1,481 |
| `hello-servlet-one-source` | 452,259 / 151,252 | 441,664 / 147,203 | 6 of 827 |
| `hello-session-one-source` | 527,177 / 173,647 | 518,642 / 170,466 | 6 of 1,248 |
| `uploads-one-source` | 708,123 / 229,268 | 685,871 / 222,842 | 32 of 1,744 |
| `hello-config` | 343,566 / 116,545 | 339,513 / 114,962 | 0 of 412 |
| `hello-blobstore` | 355,203 / 120,547 | 350,894 / 119,004 | 0 of 389 |
| `hello-java` | 3,047 / 1,705 | 3,038 / 1,697 | none |

The generated `worker.js` is byte-identical at both levels, and to the checked-in one. Under
node 24 through `worker()`, `hello-servlet-one-source` and `hello-mvcfn-one-source` answer `/`
and `/nope` the same at both levels.
`hello-jdbc` is `--host-sockets`, where closed is `size`
(`.todo/o06-spring-worker-toward-the-lite-size-a-closed-world-optimize-value.md`, item 5).

Plan: each `build.sh` (and the reason its comment gives), its README,
`examples/cloudflare-workers/README.md`'s table, `examples/examples.yaml`'s `compileFlags`
where they are listed, and the doc pages quoting the flags or the sizes (grep
`doc/en` and `doc/ja` for the example names), en and ja together. Run each module as its README
says (`wrangler dev`, or node through `worker()` with the stand-ins the corpus's reactor host
has for KV, R2 and the settings); `ExamplesE2eTest -Drontolisp.examples.only=<paths>`; record
the sizes where `.kb/webmvc-fn-lite.md` and `.kb/servlet-httpserver.md` quote them.
