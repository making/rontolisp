# The httpbin Worker's index.js calls a seed export its module does not have

Difficulty: Low

`examples/cloudflare-workers/httpbin/src/index.js` calls `instance.exports.__ronto_seed_random(...)` ahead of
`_initialize`. The module its `build.sh` makes (`--no-wasi --host-boundary=streaming --optimize=size`) never draws, so
it carries no such export, and every request ends in `TypeError: instance.exports.__ronto_seed_random is not a
function` (2026-12-26, Node 24.22.3 driving that file, only its `./worker.wasm` import replaced; with the call made
optional 25 requests answer). The glue `--emit-js-glue` writes leaves the call out for such a module; no other
hand-written host under `examples/` makes it.

Plan: call it with `?.`, as `doc/en/guides/clock-and-random.md` says ("Seeding the generator"), and say why in the
comment above it. Drive the module through `index.js` as it stands in a test that already runs `node`
(`WasmReactorBodyE2eTest` is the synchronous host of the same boundary), or the next export to go breaks it unseen.

Exit: every endpoint of the example answers under Node through the file as it stands.
