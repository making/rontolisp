# Size report

How big a rontolisp artifact is, measured rather than remembered.

The numbers used to live in the example READMEs, where they went stale as soon
as the compiler changed. They live here instead: one script measures everything,
[`results/`](results) holds what it produced, and
[`.github/workflows/size-report.yaml`](../.github/workflows/size-report.yaml)
re-runs it daily and commits the diff -- only when a number actually moved, so
the `measured:` line in a report is the last run that changed something, not the
last run. Example READMEs link here; they quote no byte counts of their own.

## The reports

| File | What it measures |
| --- | --- |
| [`results/wasm-flags.md`](results/wasm-flags.md) | Two micro programs, a browser reactor -- each in Common Lisp and in Java -- and one real library (chipz gunzip) across every size-relevant compiler flag -- what `--optimize`, `--component` and `--no-gc` are each worth |
| [`results/cloudflare-workers.md`](results/cloudflare-workers.md) | The [Cloudflare Worker](../examples/cloudflare-workers) modules, raw and gzipped -- what a web framework costs in a bundle |
| [`results/sizes.json`](results/sizes.json) | The same numbers, machine-readable |

Each report explains itself: what its family measures, how to read the numbers,
and the cross-language context sit below the table in the report, not here, so
the explanation travels with the numbers. That prose lives in
[`notes/`](notes) -- one file per report, appended verbatim by `measure.sh`
every time it regenerates `results/`. Edit `notes/`, never `results/`.

## Running it

```bash
./measure.sh            # both families, rewrite results/
./measure.sh wasm       # the flag matrix only (seconds)
./measure.sh workers    # the Worker modules only
./measure.sh clean      # remove out/
```

It uses `target/rontolisp` when the GraalVM native binary is built and the
executable jar otherwise (override with `RONTOLISP=/path/to/rontolisp`). The
Spring Boot Worker's row is a Maven build of its example against the compiler,
the plugin and the servlet-httpserver modules installed from this checkout (the
install steps of `.github/workflows/size-report.yaml`; `MAVEN_ARGS` reaches that
build); where it does not build, the row is left out with a note.
`wasmtime` is optional -- without it the `programs/` modules are built and measured
but not run. `node` is optional too, and is what runs the one program `wasmtime`
cannot: `dom_reactor` imports from a host page rather than from WASI, so its
check drives it under a stub host instead. `npx` is optional -- without it the
jco-transpiled glue row is skipped. The Worker builds `ql:quickload` clack / lack / tiny-routes / ningle,
so the first run needs network.
