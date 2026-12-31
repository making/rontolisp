# Command-Line Options

`rontolisp --help` describes every option, grouped by what it belongs to: the options every
run takes, those of one front end (the source language, picked by the file's extension or
`--source-language`) and those of one back end (picked by `-o`).

```bash
rontolisp --help                              # every group, the same as --help=all
rontolisp --help=frontend:java,backend:wasm   # the common options, Java and WASM
```

`--help=` takes group names, comma-separated, and always prints the common options as well.
A name that is no group is refused with the list of those that exist. An option of several
printed groups is described under the first of them; the others name it at their end
(`See backend:jvm for --dynamic, --optimize, ...`). The value is glued with `=`, as for
`--optimize=size`.

An option no group holds is refused (`unknown option '--simdd' (try: rontolisp --help)`)
rather than ignored. The subcommands `format`, `test`, `build` and `notices` have help of
their own (`rontolisp test --help`).

## Groups

| Group | Options |
|---|---|
| `common` | `-h`, `-v`, `-e`, `-o`, `--source-language`, `--dump-ir` |
| `frontend:common-lisp` | `--system-path`, `--dist`, `--fetch-systems`, `--feature`, `--swank` |
| `frontend:clojure` | `-A`, `-M`, `-X`, `--nrepl`, `--java-update-snapshots` |
| `frontend:scheme` | `--scheme-standard` |
| `frontend:starlark` | `--starlark-standard` |
| `frontend:java` | `--java-source-path`, `--java-source-dep`, `--java-metadata-repository`, `--java-repository`, `--java-snapshots`, `--java-update-snapshots`, `--java-parameters`, `--java-reflection-report`, `--wasi-logging` |
| `backend:interpreter` | `--stack`, `--buffered-output`, `--simd`, `--parallel`, `--blas`, `--gpu`, `--java-classpath`, `--java-dep`, `--warn-java-reflection`, `--swank`, `--nrepl`, `--java-repository`, `--java-snapshots`, `--java-update-snapshots` |
| `backend:jvm` | `--class-name`, `--no-main`, `--maven-coordinates`, `--emit-pom`, `--java-release`, `--java-static`, `--dynamic`, `--optimize`, `--no-prune`, `--warnings-as-errors`, `--warnings-file`, `--progress`, `--simd`, `--parallel`, `--blas`, `--gpu`, `--java-classpath`, `--java-dep`, `--warn-java-reflection`, `--java-repository`, `--java-snapshots`, `--java-update-snapshots` |
| `backend:wasm` | `--no-gc`, `--no-wasi`, `--host-random`, `--host-output`, `--host-fetch`, `--host-sockets`, `--host-timer`, `--host-boundary`, `--reentrant`, `--emit-js-glue`, `--emit-worker-entry`, `--report-locations`, `--dynamic`, `--optimize`, `--no-prune`, `--warnings-as-errors`, `--warnings-file`, `--progress`, `--simd`, `--wasi-logging` |
| `backend:component` | `--component`, `--emit-wit`, `--scaffold-wit`, `--world`, `--no-gc`, `--no-wasi`, `--report-locations`, `--dynamic`, `--optimize`, `--no-prune`, `--warnings-as-errors`, `--warnings-file`, `--progress`, `--wasi-logging` |
| `backend:native` | `--native`, `--native-target`, `--native-cpu`, `--report-locations`, `--dynamic`, `--optimize`, `--no-prune`, `--warnings-as-errors`, `--warnings-file`, `--progress`, `--simd` |

The back ends: `interpreter` runs the program in the `rontolisp` process (no `-o`); `jvm`
compiles to `-o OUT.class`, `OUT.jar` or `OUT.war`; `wasm` to `-o OUT.wasm`; `component` to
`-o OUT.wasm --component`; `native` to an executable with `--native -o OUT`.

## The stages of a compile (`--progress`)

By default a compile (`-o`) does not say how far it is. With `--progress` it says on standard
error which stage runs: a line a stage, with the time it took, and one every 15 seconds while
a stage lasts.

```console
$ rontolisp Hello.java -o hello.wasm --progress
progress: reading the Java source: 0.4 s
progress: expanding macros: 0.1 s
progress: adding the libraries the program uses: 1.4 s
progress: removing unused definitions: 0.3 s
progress: generating WebAssembly: 1.4 s
progress: optimizing WebAssembly: 0.5 s
progress: shortening the code: 0.1 s
```

`--progress=details` adds what each stage found and made: classes, functions, bytes. The
output is the same bytes. The [Maven plugin](../compiling/maven-plugin.md#a-java-project) logs
the same stages without being asked.

## The native binary's heap

The heap may grow to 80% of the machine's memory. On Linux a compile's (`-o`) starts at 1 GiB,
or half of that bound where it is less, and grows for what the compile holds
(`-XX:GCTimeRatio=1`): a small program's compile is a process of 0.2 to 0.7 GB, the largest
example's, a Spring Boot application's Worker, one of 4 GB. The heap of a program that runs
grows until it is rarely collected.

A heap option of the command line (`-Xmx4g`, `-XX:GCTimeRatio=12`) replaces the compile's own,
and with `RONTOLISP_COMPILE_HEAP` set to any value a compile has the heap of a run.
