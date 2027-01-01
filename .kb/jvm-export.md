# `rontolisp:jvm-export` (typed Java-callable methods) + `--no-main` library mode

`(rontolisp:jvm-export 'name :params '(T...) :returns T :as "javaName")` — the JVM twin of
`rontolisp:wasm-export` ([wasm-export-no-wasi.md](wasm-export-no-wasi.md)): `JvmLispCompiler`
emits a typed `public static` wrapper beside the untyped `(Object...)Object` method. **The
boundary carries the value exactly or it throws.** `compiler.JvmExportDirective` +
`codegen.jvm.JvmExportRuntimeBuilder`; docs `doc/{en,ja}/guides/jvm-library.md`. A no-op
elsewhere, and gated on `!exportDecls.isEmpty()` or `--no-main`, so a flagless program is
byte-identical ([emitted-output-determinism.md](emitted-output-determinism.md)).

## Type mapping (`BoundaryType`, `JvmExportRuntimeBuilder.javaDesc`)

`:s8/:s16/:s32/:s64` -> `byte/short/int/long` (result guarded only); `:u8/:u16` -> `int`,
`:u32/:u64` -> `long`, guarded by `_exArg` in / `_exRes` out, `:u64` >= 2^63 throws; `:float`
-> `double`; `:bool` -> `boolean` (`false`=nil=`null`, `true`=`"T"`); `:string`, `:s-expr` ->
`String`; `:bytes` -> `byte[]` (the octet vector's own `byte[]`, copied each way as the WASM
boundary copies the same designator: `Arrays.copyOf` in `_exBytesIn` / `_exBytesOut`);
`:float-vector`/`:float-matrix` -> `RontoFloatArray`, JVM-ONLY (`jvmOnly()`). Out of range =
`IllegalArgumentException` in / `ArithmeticException` out; wrong representation =
`ClassCastException`, a BARE string included since that is a SYMBOL (`_exStr`;
`.kb/core-representation.md`). `:s-expr` forces the reader runtime on
(`JvmExportRuntimeBuilder.needsReader`). **`:string` framing must not regress**: a Lisp string
stores its frame quotes, so an unframed Java `String` through the untyped method is mis-read
(`GREET("ron")` -> `"hello, o"`). Refused after Pass 1: unknown / non-defun target, arity
mismatch, a variadic target, and a name failing `JvmExportDirective.isJavaMethodName`, leading
with `_`, `main`, or colliding with another export or a MANGLED defun name.

## The packed float array handle

`am.ik.rontolisp.runtime.RontoFloatArray`, ONE class at every rank and width, over a packed
float array ([vec.md](vec.md)); `jvmOnly()` has `WasmExportCompiler.typeDesignator` refuse it
BY NAME instead of failing later in a component lift.

- **Aliasing is the CONTRACT**: `RontoBoundary.floatArrayArgument`/`floatArrayResult` pass
  `handle.packed()` uncopied, only `of(...)`/`to*Array()` copy. Width dispatches in ONE place
  (`widthOf`/`headerAt`/`dimAt`/`dataOffset`) as `Width`; a declared handle forces
  `usesFloatArray` on.
- **`Width` has THREE members** -- it shipped with two, and a caller must not assume the count
  it has now. All three cross the ONE designator pair; the handle reads each width's header its
  own way, which is why the enum is not a `double[]`/`float[]` boolean:

  | `Width` | backing | header | copy-in / copy-out |
  | --- | --- | --- | --- |
  | `DOUBLE_FLOAT` | `double[]` | `1 + rank` | `of(double[], int...)` / `toArray()` |
  | `SINGLE_FLOAT` | `float[]` | `1 + rank` | `of(float[], int...)` / `toFloatArray()` |
  | `BFLOAT16` | `short[]` | `1 + 2 * rank` | `of(short[], int...)` / `toShortArray()` |

  `BFLOAT16` arrived 2026-09-08 (`.todo/689`); before it, a `#bf16` weight matrix reaching the
  boundary was REFUSED by `checkPacked` ("not a packed float array: [S") -- a correct refusal
  and never a wrong number, but a Java caller of a compiled model could not hand a bf16 weight
  matrix across or receive one. `of(short[], ...)`/`toShortArray()` take BIT PATTERNS, not
  values; `get`/`set`/`toArray` still read and write `double` at every width, `toFloatArray`
  widens a bf16 by the SHIFT ALONE (never by way of a `double`, which quiets 126 of the 65536
  patterns). Two slots per dimension because a `short` caps at 32767; the offset is named
  (`BFLOAT16_HEADER_SLOTS_PER_DIM`) and applied in `dataOffset` alone, since `runtime` cannot
  import the emitter's authority `codegen.jvm.JvmPackedFloatWidth`. Same reason the widen /
  narrow pair is a THIRD hand-written copy of `am.ik.rontolisp.BFloat16` (`.kb/bfloat16.md`,
  "The conversion arithmetic census"), swept against it by
  `RontoFloatArrayTest#theNarrowingMatchesTheAuthorityOnEveryF32PatternAndEveryDoubleNaN` and
  `#everyBfloat16PatternWidensExactlyAsTheAuthorityDoes`.
- They travel VERBATIM at canonical names, NOT renamed per program like the acceleration
  bridges ([template-class-embedding.md](template-class-embedding.md)) — one canonical boundary
  TYPE is what keeps two rontolisp libraries' vectors interoperable.
- `--gpu`: the handle does NOT materialize; it adopts the generated class (`ldc thisClass`) and
  resolves its private `_gpuMaterialize`/`_gpuWritten` through `MethodHandles` ([gpu.md](gpu.md)).
  A lazy result's host array is the HEADER ALONE, so `checkPacked` requires only the header
  (`1 + rank`, or `1 + 2 * rank` at `BFLOAT16`) and not the elements.

## What travels

`am.ik.rontolisp.runtime` is THE package that ships inside someone else's artifact; hand-kept
lists (`JvmRuntimeClassFilesTest` names them all):

| list | travels when | what it is |
| --- | --- | --- |
| `JvmExportRuntimeBuilder.RUNTIME_CLASS_FILES` | a `:float-vector`/`:float-matrix` export | `RontoFloatArray` + `RontoBoundary` |
| `JvmHttpHandlerRuntimeBuilder.RUNTIME_CLASS_FILES` | `rontolisp:http-handler` / `%http-server-start` | `RontoHttpServer`, `RontoHttpClack`, `RontoClackEnv`, `RontoHashTable` and its nested classes |
| `JvmHttpHandlerRuntimeBuilder.WAR_RUNTIME_CLASS_FILES` | a `.war` or `<servlet>true</servlet>`, IN ADDITION to the served list | `RontoHttpServlet` + `RontoHttpServletInitializer` |
| `JvmFetchRuntimeBuilder.RUNTIME_CLASS_FILES` | `rontolisp:fetch` | `RontoFetch` -- the whole transport -- and `RontoFetch$BodyPump`, the subscriber filling a reply's body stream as it arrives (`.kb/fetch-http.md`), and the `RontoFuture` it answers |
| `JvmAsyncRuntimeBuilder.RUNTIME_CLASS_FILES` | the async runtime (`usesAsyncRuntime`: an await, an async body, a timer, a stream verb, a served handler, ...) | `RontoFuture` -- the future that knows whether it is known settled (`.kb/async-await.md`, "Where the eager part ends") |
| `JvmLispCompiler.INFLATE_RUNTIME_CLASS_FILES` | `rontolisp::%inflate-new` (the Clojure HTTP client) | `RontoInflate` and its `$Code`/`$Stop` -- the decoder of a compressed reply (`.kb/fetch-http.md`, "Decompression") |
| `JvmLispCompiler.CONDITION_VARIABLE_RUNTIME_CLASS_FILES` | `rontolisp::%condition-variable-new` (the `bordeaux-threads` shim) | `RontoConditionVariable` -- the interpreter runs the same class (`.kb/mutexes.md`) |
| `JvmLispCompiler.PROCESS_RUNTIME_CLASS_FILES` | `rontolisp::%launch-program` or a `%process-` primitive (`uiop:launch-program`, `uiop:run-program`) | `RontoProcess` -- the interpreter starts programs through the same class (`.kb/uiop.md`, "uiop/launch-program and uiop/run-program") |
| `JvmLispCompiler.CONS_CAS_RUNTIME_CLASS_FILES` | `rontolisp::%cons-cas-car` / `-cdr` (the atomics arm) | `RontoConsCas` (`.kb/asdf.md`, `eval/AtomicsForms`) |
| `JvmLispCompiler.STUB_CLASSES_RUNTIME_CLASS_FILES` | `rontolisp::%host-stub-class` (a Clojure `java:` program's class values) | `RontoStubClasses` and its `$Loader`/`$Pool` -- the interpreter defines through the same class (`.kb/clojure-frontend.md`, "Class values") |
| `JvmSignalThrow.RUNTIME_CLASS_FILES` | a compiled signal whose text is its condition's report (`.kb/error-handling.md`, "A signal renders nothing") | `RontoSignal` -- the throwable rendering it when `getMessage` asks |
| `JvmInterruptPoll.RUNTIME_CLASS_FILES` | a program naming `rontolisp:interactive-interrupt` that its own `main` runs (`JvmLispCompiler.takesInterrupts`) | `RontoInterruptSignal` -- SIGINT as that condition (`.kb/error-handling.md`, "SIGINT") |
| `JvmComplexRuntimeBuilder.RUNTIME_CLASS_FILES` | a program that may observe a complex (`ComplexCapability`) | `RontoComplex` -- the complex holder (`.kb/jvm-complex.md`) |
| `JvmQuantizedMatrixRuntimeBuilder.RUNTIME_CLASS_FILES` | `rontolisp:quantize` / `make-quantized-matrix` (`usesQuantized`) | `RontoQuantizedMatrix` -- the quantized matrix's holder (`.kb/quantized-matrix.md`) |
| `JvmHashRuntimeBuilder.RUNTIME_CLASS_FILES` | any hash-table use: every table is one (`.kb/hash-tables.md`, "Representation") | `RontoHashTable` again, with `$Entry`, `$Flat`, `$Trie`, `$Node`, `$VNode` -- a nested class is its own file, so each is listed |
| `JvmSocketRuntimeBuilder.RUNTIME_CLASS_FILES` | a tcp or tls built-in (`usesSockets`) | `RontoSocketInput` -- a connected socket's input buffer; the interpreter reads through the same class (`.kb/tcp-sockets.md`, "A byte at a time") |
| `JvmSocketRuntimeBuilder.LISTENERS_RUNTIME_CLASS_FILES` | `rontolisp::%tcp-pending` (`usocket:wait-for-input`) | `RontoListeners` -- a listener asked for its connections; the interpreter asks through the same class (`.kb/tcp-sockets.md`, "Read deadlines") |
| `JvmLispCompiler.FILE_MODES_RUNTIME_CLASS_FILES` | `%file-access` / `%file-space` / `%file-set-mode` / `%file-make` / `%file-unix` / `%file-set-owner` (the Java subset's permission bits, owners and disk space) | `RontoFileModes` -- the interpreter answers through the same class (`.kb/java-frontend.md`, "What l68 added") |
| `JvmLispCompiler.NAMES_RUNTIME_CLASS_FILES` | `rontolisp::%host-lookup` / `%host-name-of` / `%host-local` (the Java subset's `InetAddress`) | `RontoNames` -- the JDK's resolver; the interpreter asks through the same class ([java-frontend.md](java-frontend.md), "java.net's names and addresses of sixteen octets") |
| `JvmIoRuntimeBuilder.RUNTIME_CLASS_FILES` | an `open` that can ask for `:direction :io` / `:if-exists :overwrite` (`OpenAdmission.bidirectional`, `.kb/read-load-streams.md`) | `RontoIoFileStream` -- the interpreter runs the same class |
| `JvmJavaImplementations.RUNTIME_CLASS_FILES` | `java:handle` or `java:view` (`JvmLispCompiler.needsJavaValueRuntime`, `.kb/java-interop.md` "Handles and views") | `RontoJavaValue`, `RontoJavaCalls`, `RontoJavaHandle`, `RontoJavaNumberHandle` -- the interpreter makes the same classes |
| `JvmJavaImplementations.VIEW_RUNTIME_CLASS_FILES` | `java:view` (`needsJavaViewRuntime`) | the four `RontoJava*View` classes |
| `cli/RunTimeCompilerFiles` (added by `JvmSourceCompiler`, not the backend) | a Clojure program that lowers as it runs (a host, `.kb/jvm-run-time-lowering.md`) | every class and resource of the build that compiled it -- the compiler the class hands its lowering verbs to; none from a native image, which warns |

Path: `JvmRuntimeClassFiles.read` -> `JvmLispCompiler.runtimeClassFiles()` -> `RontoLispCli`
(beside `-o X.class`, INSIDE `-o X.jar`) and `LispSourceSet` (plugin, `target/classes`);
`resource-config.json` covers the native binary. The same map carries a program's own
`Name$PartN.class` files when its pool outgrew one class (`.kb/jvm-method-size-limits.md`),
keyed in the class's own package rather than at a canonical name (a default-package part has
no directory, which the CLI's writer allows for), and so does a shipped template bridge
(`Name$JavaBridge.class`, `Name$GeomBridge.class`, `.kb/template-class-embedding.md`). A split keeps the exports and the defuns
behind them in the class itself, so the Java API does not move. **The price**: a `runtime` class imports
nothing at all, not even `@Nullable` — so `RontoHashTable.get` takes the absent value and
`RontoHttpServer` nests its own `ServerException`. ONE exception, the war row's
`jakarta.servlet`, `provided` (`.kb/http-server.md`).

## Two consequences of declaring an export

- **Tree-shaker root, the third liveness source** beside `main` and the dispatchable-funcId
  set ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md)): the wrapper's
  name joins the shake's roots with `main` and `_apply`/`handle`/`run`/`call`, and
  without one a library shakes to nothing under `--optimize` (ON by default). `--no-prune` is
  the AST splice pruner, a different mechanism.
- **The top level moves into `<clinit>`** (the `--no-wasi` reactor precedent): `_top$0..N`, the
  `System.out.flush()` epilogue and the `JvmUncaughtHandler` table become `_top$run`, invoked
  LAST after the ThreadLocal/stream/layout/struct seeding. A signalling top-level form therefore
  surfaces as `ExceptionInInitializerError`, poisoning the class; `uiop:quit` kills the JVM.
- **Such a class keeps the plain `main`** -- no sized-stack launcher ([interpreter-stack.md](
  interpreter-stack.md), `JvmSizedMainBuilder`): `<clinit>` runs on the caller's thread before
  `main` exists to move it, so a launcher would add bytes and move nothing. The launcher is
  emitted only for a class with a `main` whose top level runs IN `main`; a `--no-main`, jvm-export
  or war output is byte-identical to before it (checked 2026-09-19).

## `--no-main` and `-o out.jar`

`--no-main` drops `main` (`JvmLispCompiler.noMain(boolean)`, a flag in `CliOptionTable` +
`RontoLispCli`), refusing a non-JVM output, a jar with no `--class-name`, and — in the compiler,
so embedders get it too — a program with no jvm-export; it also decides a jar's `Main-Class`.
`.class` and `.jar` are the SAME compile (`cli/JvmJarWriter`, `cli/MavenCoordinates`,
`cli/JvmArtifactOptions`), the two `RontoLispCli.jvmOutput` extensions.

- **A `.class` path's directory is the PACKAGE only when it can be one**
  (`JvmArtifactOptions.classNameFromClassPath`, by JVMS 4.2.2): `-o out-dir/T3.class` emits
  `out-dir.T3`, while an ABSOLUTE path (EMPTY segment -> `ClassFormatError`) or `./`/`../`
  leaves the stem as the whole name and `classRoot` roots the travelling classes at that
  directory; an impossible stem is REFUSED naming `--class-name`.
- `--class-name` is required by the LIBRARY jar, not by jar output: a program jar derives one
  from its stem (`classNameFromStem`, CamelCase: `my-app-1.0.0.jar` -> `MyApp100`), a stray `.`
  there being an unresolvable `Main-Class`.
- **Entries, in this fixed order**: manifest (`Main-Class` exactly when the class HAS a main),
  the `META-INF/maven` pair under `--maven-coordinates`, the class at its package path, then
  `runtimeClassFiles()` SORTED (`Map.copyOf` iterates randomly), under one fixed DOS timestamp
  (`setTimeLocal`). **Omitting them is a `NoClassDefFoundError` in the CONSUMER.**
- The embedded `META-INF/maven/<g>/<a>/pom.xml` + `pom.properties` let `install:install-file`
  run with no coordinate flags; `<dependencies>` lists the `--java-dep` coordinates and is
  `<dependencies/>` (EMPTY, not omitted) without any; `--emit-pom` writes the pom beside the
  jar, guarded against `MavenCoordinates.POM_MARKER`. A program jar's manifest carries
  `Class-Path` into `<stem>-lib/` (`.kb/java-interop.md`, "The program's Java class path").

## `rontolisp-maven-plugin` — `src/main/lisp` as a source set

`src/main/lisp/com/acme/Kernels.lisp` beside `src/main/java`, one jar out. Own module outside
the root reactor, on the rontolisp artifact by coordinates; goals `compile`/`testCompile`, a
parameter per JVM-reaching CLI flag under the same name.

The user-facing description of every goal and parameter is one page,
`doc/en/compiling/maven-plugin.md` (and its `doc/ja` mirror), summarized by
`rontolisp-maven-plugin/README.md`; other pages only link to it. A new or changed
`@Parameter` updates the page's table and, for a main one, the README.

- **The path IS the class name**, refused by name for a non-identifier segment, and only for a
  file that earns a class (`string-utils.lisp` beside `Kernels.lisp` is fine).
- **`process-sources`, not `compile`**: Maven merges lifecycle-injected plugins AHEAD of
  POM-declared ones, so a `compile`-bound goal runs after `maven-compiler-plugin:compile` and
  `src/main/java` fails with `package ... does not exist`.
- **A source set is Lisp, not a pile of exports**: `noMain` defaults to TRUE here (the CLI's
  flag does not) and a file becomes a class exactly when it has exports;
  `JvmSourceCompiler.compileIfExported` asks the EXPANDED program.
- **`<servlet>true</servlet>` is `-o app.war`'s mode**: `JvmSourceCompiler.servlet` adds
  `WAR_RUNTIME_CLASS_FILES` plus the `META-INF/services/jakarta.servlet.ServletContainerInitializer`
  line naming `RontoHttpServletInitializer` (no `web.xml`), and forces `noMain` off — so every
  file needs its own handler against `servletMode && !usesHttpHandler` (`.kb/http-server.md`)
  and **shared code must be `(load ...)`ed, not a sibling `.lisp`**. `CompileMojo` checks
  `${project.packaging}` — not `TestCompileMojo`, whose classes never reach a war.
- **Staleness is all-or-nothing** (a `(load "...")`ed file's own timestamp need not move), so
  state is a STATUS FILE (`target/rontolisp/compile-status.txt`), not the output directory.
- It compiles IN PROCESS: `cli/CompileFrontend` (the shared, order-critical front end) +
  `cli/JvmSourceCompiler`, whose `compileProgram` also serves `-o out.class`/`-o out.jar`;
  `cli/CompileDiagnostics` reaches Maven as a `MojoFailureException` -- so does
  `warningsAsErrors`' `WarningsAsErrorsException`, at the first file that warns, the files
  compiled before it already written (the same as a compile error) ([compile-warnings.md](compile-warnings.md)).

## The plugin's `wasm` goal -- `src/main/java` to WebAssembly (2026-11-19, k09)

`<mainClass>app.Main</mainClass>` is the program `rontolisp src/main/java/app/Main.java -o
target/<finalName>.wasm` compiles, at `package` (javac and surefire keep the same sources on a
JDK; the module is one more artifact). A goal of this plugin, not a new one (user, 2026-11-19).
With no `<mainClass>` (l85, 2026-11-24) the entry is the first file of the tree, in path order,
that writes `@WitExport`, and the program is the classes it marks, a component's entry points
([java-frontend.md](java-frontend.md), "WIT exports").

- **One code path with the CLI**: `cli/WasmSourceCompiler` is the wasm half the CLI's `-o
  x.wasm` / `--native` used to hold inline -- the flag refusals (`refuseConflicts`, the
  `--native` flag list included; the `-o` extension check stays the CLI's), `compileProgram`
  (`--no-gc` or wasm-GC, the serve/wit-world refusal) and `Result.write` (the module or the
  native executable, `.wit`, the `.js` glue guard). The CLI holds one for its flags; its embedded
  `compile(source, entryFile)` runs the front end as `JvmSourceCompiler` does. Pinned by
  `JvmSourceCompilerTest#theEmbeddedWasmCompileIsByteIdenticalToTheCommandLines` (a two-package
  Java program, `--component --emit-wit`).
- **Parameters** are the wasm flags camel-cased; `native` is `@Parameter(alias = "native")` on a
  field that cannot carry the keyword. No `noGc`: the Java front end refuses it. Output default
  `${project.build.directory}/${project.build.finalName}.wasm`, no extension under `native`.
- **A project's dependencies are its source path** (k32, 2026-11-20; `java-frontend.md`, "A
  library from the source path"): `requiresDependencyResolution = COMPILE`; each artifact of
  scope `compile`, `provided` or `system` that goes on a class path is asked again with the
  classifier `sources` through the build's `RepositorySystem` and the project's remote
  repositories (`WasmMojo.sourcePath`), in the class path's order, after `<javaSourcePath>`'s
  directories and jars (`--java-source-path`'s place on the command line). One with none is a
  `[WARNING] no sources jar for g:a:jar:v`, never a failure: javac needs only the class file and
  the program may never reach it. A dependency's test and optional ones are not in Maven's
  graph; the project's own optional one is, as on javac's class path.
  `WasmSourceCompiler.javaSourcePath` carries the roots, as `JvmSourceCompiler`'s does
  (`JvmSourceCompilerTest#theEmbeddedWasmCompileIsByteIdenticalToTheCommandLines` has a
  `--java-source-path` directory). Measured 2026-11-20: YAVI's schema example
  as a
  project depending on `am.ik.yavi:yavi:0.18.0`: `mvn -o package` 17.3 s, 1,216,108 B (the
  CLI's size), the JDK's 23 lines under `wasmtime`; the second build 2.6 s, up to date.
- **Staleness is all-or-nothing over every `.java` of the tree** (`maven/WasmProgram`): only the
  compile knows which files the program reads. The status file is per output
  (`target/rontolisp/<output name>.status`, so two executions -- Preview 1 and `--component` --
  do not share one) and holds the configuration line (the compiler's version, git commit and
  source digest included, so a new SNAPSHOT rebuilds, and so does a compiler changed in place) plus the sorted source list and each source-path root
  (`sourcePath <absolute>`, a directory's `.java` files under it); every listed file and jar is
  stamped against it, stamped before the work. A `.class` is digested as the compile reads it,
  a CGLIB `FastClass` renumbered (`java-frontend.md`, "A `FastClass` is numbered again"). A missing `<javaSourcePath>` entry fails as
  `--java-source-path`'s does.
- **An execution right after another compiles beside it** (`WasmMojo.concurrent`,
  `CompileAhead`, 2026-12-22). **Invariant: the output, the status file and the log lines
  under each execution's header are those of one compile after the other, but for the stage
  lines (below); only the time and the memory differ.** Maven runs executions in sequence,
  so the earlier one starts the next one's compile on a daemon thread and the later one
  takes it at its turn:
  - The next execution is the build plan's (`LifecycleExecutor.calculateExecutionPlan` of
    the session's goals), taken only where it is the `wasm` goal of this plugin directly
    after this one; its mojo is the one Maven configures
    (`BuildPluginManager.getPluginRealm`, then `MavenPluginManager.getConfiguredMojo`: the
    plan's plugin descriptor is a copy without the class loader), so no parameter is read
    twice. Whatever of this fails (another Maven, a parameter missing), nothing is started
    and the execution compiles and fails at its turn.
  - What it says while it compiles goes to a `BufferedLog`, said at its turn and from then
    on as it is told. Its stage lines are said at once, to the log of the execution before
    it, under `[<execution id>]`, as that one's are while the two compile.
  - Nothing is started where one of the two would write what the other reads or writes,
    which one after the other they do in the build's order: one output for both, an output
    under the other's source tree, classes directory, AOT sources or `javaSourcePath`
    (`WasmMojo.reads`), a Worker's `index.js` for both in one directory.
  - A compile is keyed by project directory and execution id, and is its build's
    (`MavenSession.getRequest()`, held weakly) for one output, source tree and flag line: one
    left by a build that failed before reaching it (a JVM that outlives the build) is
    waited for and dropped, never used, and no second compile of a key starts while one is
    there -- no two compiles write one output.
  - `concurrent` unset: where `Runtime.maxMemory()` is 6 GiB or more (two compiles by the
    native binary: below). Measured: one compile of the Spring Boot example holds 2.2 GiB
    after a collection at its peak (4.3 before); its two at once end under `-Xmx8g` (RSS
    7.1 GB) and under `-Xmx32g` (9.1 GB); one alone ends under `-Xmx4g` (3.8 GB). At once
    against one after the other under less heap (2026-12-22, four builds started together,
    load 138 falling to 65 and back to 153; wall s / CPU s / RSS GB): `-Xmx6g` 683 /
    2,419 / 7.4 against 1,135 / 2,601 / 5.0; `-Xmx4g` 614 / 2,432 / 5.4 against 1,330 /
    2,836 / 4.6, the same bytes in the four. Not lowered to 4 GiB: the two peaks are 4.4
    GiB together, and it was run once. `concurrent` is no part of the status line: turning
    it on or off rebuilds nothing. An `OutOfMemoryError` of either compile while two run is a
    `MojoExecutionException` naming `-Drontolisp.concurrent=false` and `-Xmx`.
  - **Trap: the expander's name counters are the process's** (`NameCounter.shared`), so two
    compiles at once would number each other's `__flet<N>`/`__mv<N>` names by how their
    threads interleave. `WasmSourceCompiler.compile` forks them
    (`LispMacroExpander.forkNameCounters`): an embedded compile numbers from where the
    process stands and advances nothing, so a build's second compile numbers as its first
    and as the command line. The modules measured were the same bytes before the fork too
    (the numbers do not reach them).
  - Measured (2026-12-22, `examples/java/spring-boot-webmvc`, `mvn -o package`, the two
    builds of a pair started together): one after the other 868 s wall / 2,387 CPU s /
    5.6 GB RSS, at once 501 s / 2,128 / 8.4 GB (load 50 to 300); the component
    `aa0accde797fda26` and the Worker `4f26076736c0235c` (sha-256) in both, and in each
    later run of the two compiles in one JVM. `examples/java/yavi`'s four executions, each
    started by the one before it: 61 -> 43 s, the four outputs the same bytes.
  - Pinned by `MavenBuildE2eTest#aJavaProgramBuildsToWasmThatPrintsWhatTheJdkPrints`
    (`-Drontolisp.concurrent=true` and `=false`).
- **The native binary compiles where there is one of the plugin's build** (`engine`,
  `CompilerBinary`, `BinaryCompile`, 2026-12-22). **`engine` defaults to `auto` only
  because a downloaded binary runs where its digest is the one the plugin carries**
  (below; user, 2026-12-22): without that check the default is `embedded`.
  **Invariant: the output and the status
  file are the JVM compile's, and so is what the build says but for the line naming what
  compiles; with no binary of the build, or one that ends as no compile ends, the JVM
  compiles, and nothing of the binary fails a build.** Why: half the CPU of a compile in
  the JVM is its JIT's, and the binary has none
  ([spring-native-lessons.md](spring-native-lessons.md), "The build's time").
  - **The compile is the command line**: `<binary> <options> <entry> -o <output> <flags>
    --java-source-path <roots> --warnings-file <status dir>/<output>.warnings
    --progress[=details]`, the flags spelt by `WasmMojo.flags` from the parameters
    `configure` sets, the start-up level as
    `-Drontolisp.startup-image=`, the build's clock as `SOURCE_DATE_EPOCH`, every
    `rontolisp.*` system property of Maven's JVM as a `-D`; the working directory and the
    environment are Maven's.
  - **What the binary writes on its standard error is what the JVM compile tells the
    build**: `rontolisp: X` is the notice X; `warning: the full list is in <the file
    given>` says statements were left out (the goal words its own line); `progress: X` and
    `detail: X` are the stage lines X, info and debug; the lines from
    the last `error: ` on are the failure of a status other than 0, a
    `MojoFailureException` of the same words; every other line is a `[WARNING]`.
  - **Left to the JVM** (`BinaryCompile.compile` answers `null`; `WasmProgram.compiledHere`
    then, one such compile at a time, the binaries having started without asking for the
    JVM's heap): `<native>` (the toolchain is the plugin's jar's), `metadataRepository`
    (the command line reads it for `--java-source-dep`'s coordinates alone), an output
    not named `.wasm` (the command line takes the backend from the extension), a
    source-path entry holding the path separator or named twice (the command line's is
    one argument, each entry once), a binary that does not start, and a status other
    than 0 with no `error: ` line (ended by a signal, out of memory: an `Error`'s trace
    is no such line).
  - **Trap: an option the binary does not know is an `error: ` line of its own** (`error:
    Could not find option 'G1NewSizePercent'`, status 1), which would read as the
    compile's failure. The options of the binary's own run are `-Xmx` and `-D`, which
    every binary takes, and the collector's (below), given only where the binary answers
    `-v` with them.
  - **Which binary** (`CompilerBinary`): `<binary>`; else, on Linux under `auto` and on
    any platform a release has a file for under `binary`,
    `~/.rontolisp/compiler/<version>/<commit>-<source digest>/<asset>`
    (`ArtifactCache.defaultRoot()`), downloaded from `<binaryReleases>/<version>/<asset>`
    -- the GitHub release's `rontolisp-linux-amd64`, `rontolisp-linux-arm64`,
    `rontolisp-darwin-arm64` -- unless the build is offline. It is asked `-v` at each use
    (30 ms) and taken only where its version, `gitCommit` and `sourceDigest` are
    `Version`'s.
  - **A downloaded file is run only where its SHA-256 is the one the plugin's jar
    carries** (`CompilerBinary.PUBLISHED`, `compiler-binaries.sha256` in `sha256sum`'s
    lines): `native-image` uploads each binary's digest (`compiler-digest-<asset>`),
    `deploy` waits for `native-image` (any result) and writes them into the plugin through
    `-Drontolisp.compilerDigests`; a release's `central` job needs all three. The trust is
    the build's repositories' (checksums, signature), not the release server's, so
    `binaryReleases` may name a repository manager's proxy of the releases. A plugin built
    anywhere else carries none and downloads nothing (a named `<binary>` still compiles). The
    digest is taken once, at download (Java's SHA-256, 252 MB: 1.2-1.5 s at load 60;
    `sha256sum` 0.7 s), not at each use: the cache is trusted as `~/.m2` is. `.release` notes
    the file's `sha256` in the place of its build, and a file of another build is no longer
    kept for that build's plugin (it could not check it). Checked by hand (2026-12-22,
    `examples/java/yavi`, `engine=binary`, a local server, a plugin packaged with a stand-in's
    digest): the published file kept and compiling the four executions; one line appended, not
    run, the JVM compiling, one request for the four.
  - **Not published to Maven Central** (measured 2026-12-22): three binaries are 750 MB a
    deploy (a third of it compressed); the Central Portal takes a bundle of 1 GB, and its
    monthly limits per organisation are set at the 90th percentile of publishers (78 MB of
    release size, 1,167 files), so a version's binaries alone are ten times that. A build
    behind a repository manager reaches them through `binaryReleases` instead.
  - **Trap: a module carries its compiler's version and commit** where its program
    fetches: the request's default `User-Agent` is `rontolisp/<version> (<commit>)`,
    spelt into the spliced source (`FetchResponseShape.defaultUserAgent`,
    `HostFetchLibrary`). Two builds of one source digest and two commits (a commit that
    changes no file of `src/main`) are two compilers by that string, so the commit is
    asked too. The build's timestamp and branch are carried by `(rontolisp:version)`
    alone, which no Java program reaches.
  - **Trap: the commit does not name the compiler.** A tree with changes not committed
    is of its commit, and in a linked worktree `git-commit-id` (JGit) reads the main
    checkout's `HEAD`: every build of every worktree of one machine said `b4433f6`. A
    binary matched by its commit would compile with the released compiler the program
    a changed one was asked to, and nothing would say so. Hence
    `Version.getSourceDigest()`: the SHA-256 of every file of `src/main` (path, length,
    content, in the paths' order), taken by `src/build-info/SourceDigest.java` at
    `generate-resources` (`gen-build-info`, about a second), in `version.properties`,
    `-v` and the goal's status line -- a changed compiler now rebuilds an output its
    commit left up to date.
  - **Trap: a `SNAPSHOT`'s release is one file that moves**, so what it holds may be of
    another build. That file is kept under its own commit and digest (the plugin of that
    build finds it there; the binaries of other builds are removed), and `<asset>.release`
    notes its build and what the server said of it (`ETag`, `Last-Modified`,
    `Content-Length`): a release found to hold another build is not asked again for six
    hours, whichever build asks (a failed request counts), then asked conditionally
    (`If-None-Match`), and an answer 200 with the headers noted is not read -- no server's
    way with the condition makes a build download the file twice. What a build ended in
    its download left (`.<asset>*.download`) the next download removes, an hour old. Measured against a local server, the Linux binary (252,184,984
    B): 6 s in a JVM of `-Xmx256m` (the body goes to a file), 60 ms for the 304.
  - **`auto` downloads for a program worth it**: with no binary kept, the release is asked
    only once a compile of the output has taken 10 s in the JVM (`SLOW_SECONDS`;
    `<output>.took` beside the status file, written by a compile in the JVM alone), so a
    build's first compile is what it was and a program of seconds downloads nothing;
    `binary` asks whatever a compile took. Measured (2026-12-22, `examples/java/yavi`'s
    four executions, load 106 to 150, a local server in the release's place, Maven online
    with every repository mirrored to a directory that is not there): the first build 73 s
    in the JVM (24 to 38 s an execution), the next 28 s with the download of 221 MiB in
    it, the one after, offline, 19 s; the same bytes in the three.
  - **Not `auto` on macOS**: its binary collects with the serial collector (no G1 there),
    under which a Spring compile was a sixth longer than the JVM's
    ([startup-image.md](startup-image.md), "The image"); not measured since.
  - **Memory**: a binary's heap is bounded by `-Xmx`, a quarter of the machine's memory
    between 2 and 8 GiB (`binaryHeapBytes`; why a bound and how many collector threads:
    [spring-native-lessons.md](spring-native-lessons.md), "The build's time"), and two
    executions are compiled at once by binaries where the machine has 12 GiB
    (`CONCURRENT_MEMORY_BYTES`): a process of the Spring Boot example is 3.6 GB under
    `-Xmx4g`, 3.8 under `-Xmx8g` (2026-12-30; it holds 1.8:
    [native-binary-heap.md](native-binary-heap.md)). A compile in the JVM beside another keeps
    the JVM's rule.
  - Measured (2026-12-22, `mvn -o package`, the two builds of an example started together,
    the integration branch's plugin with the executions at once in the JVM against the
    binary; wall s / CPU s / RSS GB, a process's for the binary; load 140 to 179), the same
    bytes in both: `rest-controller` 406 / 1,377 / 10.3 -> 329 / 475 / 5.3; `spring-di`
    226 / 593 / 4.8 -> 145 / 162 / 2.1; `yavi` 105 / 276 / 2.8 -> 64 / 76 / 1.5. The
    Spring Boot example: [spring-native-lessons.md](spring-native-lessons.md). A program
    that fetches, whose module carries the compiler's version and commit
    (`examples/java/spring-boot-rest-client`, its Worker with `hostFetch`; load 54 to 93):
    416 / 1,984 / 11.4 -> 411 / 1,068 / 4.2, the same bytes (component 5,187,018 /
    2,511,274, Worker 4,623,088 / 2,247,236).
  - Pinned by `CompilerBinaryTest` (a local server: kept once, bytes other than the
    published never run, no digest no request, the conditional request, a file not read,
    a release that moves, another platform) and
    `MavenBuildE2eTest#aJavaProgramBuildsToWasmThatPrintsWhatTheJdkPrints` (the plugin's
    rontolisp on the JDK behind the binary's command line: the JVM compile's bytes, a
    refusal's words, a status of 137 left to the JVM); `RontoLispCliTest#versionOption`
    for the digest. No test runs the binary itself: the plugin's CI job has none.
- Any `RuntimeException` (a front-end refusal with `file:line:column`, a flag conflict,
  `WarningsAsErrorsException`) is a `MojoFailureException` with the message verbatim. A class of
  a dependency with no sources jar is refused by name: `@Nullable` is `Main.java:7:9: cannot find
  symbol: class Nullable` (at the use: an import of a class outside the program is resolved where
  it is used, `java-frontend.md`).
- `MavenBuildE2eTest#aJavaProgramBuildsToWasmThatPrintsWhatTheJdkPrints` (needs `wasmtime` on
  PATH; the CI job installs it): the program checks a record with YAVI, whose jar and sources
  jar the module's own test dependencies put in the local repository its offline build reads;
  the refusal leg's dependency is jspecify's jar as a `system` dependency of coordinates no
  repository has, so no machine finds a sources jar for it. Checked by hand 2026-11-19: `examples/java/http/Server.java`
  built with `<component>true</component>` serves under `wasmtime serve` from `target/`,
  and `<native>true</native>` writes a running executable when the installed rontolisp jar carries
  the shim (the CI job's does not build it, so the E2E has no native leg).
- **The Java examples that use a library are Maven projects** (2026-11-23):
  `examples/java/<name>/pom.xml`, each standalone (2026-11-23, l51: no parent; a copied
  directory builds): its own versions as properties, the snapshot repository, the `exec:exec`
  JDK run and a `native` profile (a native execution of the plugin). The war examples set
  `maven-war-plugin`'s `webappDirectory` to `target/war`: `target/<finalName>` is the native
  executable's. `MavenBuildE2eTest#anExampleOfTheCheckoutBuildsToAWarAndAComponentThatAnswerAlike`
  builds the guestbook and serves the war on Tomcat and the component under `wasmtime serve`
  (`session-workflow.md`). The tests that compile an example on the CLI read the pom
  (`running-backends.md`, `ExampleProject`).

- **What a compile says while it runs** (`compiler/CompileProgress`, `cli/ProgressLines`,
  `--progress`, 2026-12-30). A pass says that its stage begins (`stage`) and what it found or
  made (`detail`, evaluated only where a log asks); one listener a thread hears it, the clock
  is the listener's, and with none both do nothing. **Invariant: the stages are said in the
  pipeline's own code, once, for the command line, the plugin and the binary's process
  alike; the bytes are the same with a listener and without** (a Spring Boot component of
  3,067,589 B, `examples/java/yavi`, `hello-java`, `hello-clack`; the CPU time no further
  apart than that of two runs of one jar).
  - A compile forked beside another (`ForkedCompile`: `CheckedCompile`,
    `WasmSourceCompiler.smaller`) has no listener and says nothing; the wait for it is a
    stage of the thread that waits.
  - The lines' labels on standard error are `progress: ` and `detail: `, not `rontolisp: `,
    which `TestRuns` takes for an error and `BinaryCompile` for a notice.
  - Where the time goes, a Spring Boot component of 3.07 MB at `closed` in the JVM (222 s,
    load about 25): reading the Java source 48, macros 6, libraries 7, pruning 3, the
    start-up's run 24, code generation 39, the folds and the move 29, what is left of the
    functions 6, the data pack 36, the outliner 14, the rest 9. The last five are
    `WasmLispCompiler.shakeCore`, one stage of 112 s in a slower run until each had its own.
  - `target/rontolisp/<output>.last` holds the last compile's time in words, for the next
    build's header; `.took`, which decides the download of the binary, stays the JVM
    compile's alone.
  - **Trap: a `List` parameter with no default that the build leaves unset is an empty list,
    not `null`** (`TestMojo.backends`, whose default is said and not declared so that the
    log can tell it from a choice).
  - Pinned by `MavenBuildE2eTest` (each goal's lines in the cases above),
    `JavaClassPathCliTest#aCompileSaysItsWarningsAndItsStages`.

## The plugin's `test` goal -- `rontolisp test` at `test` (2026-11-24, l82)

`TestMojo` (Maven) over `TestRuns` (no Maven type): after surefire, the project's tests run
by the command line a user types, `java -cp <the plugin's rontolisp jar>
am.ik.rontolisp.cli.RontoLispCli test ...`, a process a backend in `${basedir}` (surefire's
working directory; an in-process interpreter run would read a relative path against the
directory Maven was started in), and for a compiled backend the artifact after it
(`target/rontolisp/test/...`: `java -cp`, `wasmtime run`) -- or the native binary's
`rontolisp test ...` (below). Every line is logged at INFO; a
failed test's name (`... <<< FAILURE!` / `<<< ERROR!`, rove's `Summary:` list) or the
`error:` line is the `MojoFailureException`, every backend run first. A compile runs under
`--progress`, its lines said as the `wasm` goal says a stage. A JVM is given
`-Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8`: the goal reads UTF-8, which the binary prints
in any locale, and a JVM in a C locale printed a `?` for each letter outside ASCII.

- **Which half**: a project with `src/test/lisp` is a Lisp one -- each file of it whose text
  holds a `deftest` is a run (`rontolisp test` takes one rove target), `--system-path
  src/main/lisp:src/test/lisp` plus `<systemPath>`; any other project's tests are its Java
  ones. Not both: a Lisp source set's `src/test/java` calls the exported classes, which
  only a JVM has.
- **Java: one run a backend, every file at once** (several files of one tree,
  [java-frontend.md](java-frontend.md), "Tests of a program"), the files surefire's
  `<includes>`/`<excludes>` and defaults select (Ant patterns, `TestRuns.glob`). The source
  path is surefire's class path order: `target/test-classes`, `target/classes` (resources),
  the compile and test source roots but the tree, `<javaSourcePath>`, then the sources jar
  of each `compile`/`provided`/`system`/`test` artifact (a warning where there is none).
  AssertJ there is read under `<assertjFromSourcePath>` (`--assertj-from-source-path`) or
  where the subset's part of it does not suffice ([java-frontend.md](java-frontend.md), "Tests
  of a program"): having its sources jar is no choice, since every test dependency's is there.
- **The default backend is the interpreter: measured** (2026-11-24, cold CLI, wall time of
  compile + run): `CounterTest` of `examples/java/rust-calls-java` 2.0 s / 4.5 / 5.5 / 5.7
  (interpreter / JVM / P1 / component), `UrlCodecTest` 2.5 / 5.3 / 6.3 / 6.6, `ScramTest`
  3.0 / 6.7 / 7.8 / 7.9; a rove file of one test 2.9 / 14.1 / 16.8 / 16.6 (rove compiled
  in: 3.7 MB class, 3.1 MB wasm).
- **A compiled backend's tests are compiled at `off`: measured** (2026-12-31, load 40-60; compile
  wall / CPU s, then the run's wall; `<optimize>`, `rontolisp.testOptimize`): the artifact runs
  once, and what the levels save in it they cost several times over in the compile.

  | | `default` | `off` |
  |---|---|---|
  | `CounterTest`, component | 9.8 / 67, 0.1 | 8.1 / 40, 0.5 |
  | a rove file of one test, component | 25.2 / 212, 0.7 | 16.7 / 86, 1.0 |
  | the same, JVM | 15.3 / 85 | 11.4 / 73 |
  | `examples/java/spring-boot-test`, component | 333 / 1,545, 10.5 GB, 36.3 | 255 / 844, 7.3 GB, 36.7 |

  The last row since (2026-12-31, the compiler before and after, compile wall / CPU s and resident
  size, the outputs the same bytes; in turn at load 12-20, the mocks' at 16-55 and then 55-70, the
  JVM's under the flight recorder at 20-47):

  | | before | after |
  |---|---|---|
  | its component at `off` | 196 / 762, 8.2 GB | 177 / 718, 4.7 GB |
  | its JVM classes | 594 / 1,399, 5.4 GB | 290 / 906, 4.2 GB |
  | four test classes with `@MockitoBean`, component at `default` | 440 / 1,818, 17.8 GB | 423 / 1,875, 13.3 GB |

  The mocks' second run was at the higher load, so its time tells nothing; its memory does.
  The JVM's were six whole compiles for the methods over the limit and are two
  ([hot-path-method-size.md](hot-path-method-size.md), "The branch cut"); a component's memory was
  the readers `JavaResumable` keeps ([java-frontend.md](java-frontend.md)) and its time the scans of
  `expandTopLevelDefinitions`, 29 s of the main thread and now 9
  ([startup-image.md](startup-image.md), "A question of names is a look-up").

  Two passes of the lowering where that tree took six ([java-frontend.md](java-frontend.md), "The
  lowering's passes"; 2026-12-31): the component 276 / 947, 4.4 GB (load 47-52) -> 153 / 664, 3.8 GB
  (load 14-25), 238 / 867 at load 46-61. Of the 153 s the reading is 69, the generating 66, macros,
  libraries and pruning 17. Its JVM classes take 279 / 882, 3.5 GB (load 43-69), and run in 15-19 s
  where they took 36-44 ([hot-path-method-size.md](hot-path-method-size.md), "A piece has a whole
  method's budget"). More than half of the CPU is the JIT's.

  **The memory of the mocks' compile is garbage the collector lets stand**, not what the compiler
  holds (2026-12-31; live objects by a class histogram in each stage, and what was resident then, a
  heap of 30 GB at most): 0.9 GB of 3.8 with the source read, 1.3 of 4.0 generating, 1.9 and 2.1 of
  6.1 optimizing, 1.7 of 8.4 simplifying, 1.9 of 7.9 packing. With `-Xmx4g`, what a JVM takes of
  a machine of 16 GB, the same bytes in the same time: 341 s / 2,171 CPU s and 5.3 GB resident against
  358 / 1,732 and 10.9. A quarter more CPU is the collector's in the smaller heap, so what is live is
  what a lever would lower: while the module is optimized 0.8 of the 2.1 GB are the program's
  lowered forms and their positions, which nothing reads any more.

  **The forms are let go before the optimizer** (2026-12-31). The wasm-GC compile takes the
  program in a `WasmLispCompiler.ProgramForms` holder; at the end of generation it empties
  the holder (and the front end's list through `CompileFrontend.Result#releaseProgram`),
  drops the recorded positions (`SourceProvenance.releaseForms`; the last top-level form's
  location stays as a failure's fallback) and forgets the symbol census, then
  `WasmLispCompiler.finishModule` optimizes and wraps the bytes alone. Every retry of the
  attempt loop (oversized function, unforeseen uncaught report, instance gate, undefined
  read) is thrown while generating, before that release. Live objects at the optimizer
  (class histogram 15 s / 35 s in, the mocks' compile, 4 GB heap): 1.89 / 2.14 GB -> 0.77 /
  0.89 GB (`LispCons` 18.6M -> 1.03M, `LispSymbol` 7.5M -> 0.58M). Measured 2026-12-31,
  `-Xss8m`, load 20-53, the same bytes throughout: the mocks' compile at `-Xmx4g`, CPU s
  1,774.8 / 1,922.9 -> 1,681.7 / 1,569.9 and peak RSS MB 5,256 / 5,426 -> 5,015 / 5,082
  (wall in the noise); at `-Xmx3g` both before runs ended in `OutOfMemoryError` (304.9 and
  309.7 s, 4,055 and 4,716 CPU s) where both after runs finished (277.2 and 280.1 s, 1,590
  and 1,631 CPU s, 4,202 and 4,126 MB); `rest-controller`'s closed Worker at `-Xmx4g`,
  1,037.3 / 1,071.8 -> 979.8 / 1,012.1 CPU s and 4,724 / 5,223 -> 3,196 / 3,747 MB. The
  native binary was not measured. Pinned by
  `WasmLispCompilerTest#aReleasableHolderIsEmptiedAndItsPositionsDropped`,
  `#aReleasableHolderSurvivesARetryAndADirectCompileKeepsItsCallersList`.

  In 4 GB of heap the last compiles at `off` too (`-Xmx4g`, 4.9 GB resident). A property of its
  own, not the program's `rontolisp.optimize`: `closed` assumes one thread, where a test's server
  and client are two. `wasmtime -O opt-level=0` saves nothing of the run (34.6 against 36.3 s).
- **A program of few sources is compiled by the JIT's first tier alone**
  (`TestRuns.compileOptions`: `-XX:TieredStopAtLevel=1` where the `.java` files and the jars of the
  source path are 4 MB at most, those of AssertJ and Byte Buddy not counted while the subset's part
  answers for AssertJ; 2026-12-31). Wall / CPU s at `off`, a component where not said, the same bytes,
  each pair in turn; 4 processors are `taskset` and `-XX:MaxRAM=16g`, beside whatever else ran there:

  | | load | the whole JIT | the first tier | on 4 processors |
  |---|---|---|---|---|
  | `CounterTest` | 28-45 | 6.9 / 38, 1.0 GB | 4.7 / 10, 0.5 GB | 9.9 / 22 -> 6.2 / 9 |
  | the same, JVM classes | 47-49 | 7.1 / 40 | 5.7 / 9 | |
  | a test with a mock | 28-33 | 15.3 / 108, 1.4 GB | 14.6 / 26, 1.1 GB | |
  | `examples/java/http` | 29-30 | 8.0 / 50 | 6.5 / 12 | 11.9 / 27 -> 10.4 / 14 |
  | `examples/java/hello-servlet` | 75-87 | 13.7 / 73 | 9.3 / 16 | 21.3 / 40 -> 13.7 / 17 |
  | `examples/java/mustache` | 65-75 | 11.5 / 65 | 9.0 / 15 | 20.1 / 35 -> 15.8 / 16 |
  | `examples/java/yavi` (1.2 MB) | 29-35 | 11.4 / 66 | 8.4 / 15 | 22.7 / 40 -> 17.7 / 18 |
  | `examples/java/spring-di` (4.3 MB) | 70-93 | 73.6 / 265 | 64.4 / 81 | 84.7 / 161 -> 68.9 / 79 |
  | the same | 35-58 | **50.1** / 238 | 60.5 / 79 | |
  | `examples/java/rest-controller` (7.3 MB) | 49-81 | 109 / 416 | 112 / 153 | |
  | `examples/java/spring-boot-test` (18.6 MB) | 17-61 | **238** / 867 | 305 / 481 | |
  | a rove file of one test | 17-20 | 10.4 / 78 | 10.5 / 17 | |

  So Spring stays with the whole JIT (with JUnit 5.2 MB), and JUnit (0.9), Mockito (0.9) and a library
  of 2 MB do not. Where the environment names a tier it stands (`JAVA_TOOL_OPTIONS`,
  `JDK_JAVA_OPTIONS`: a command line's option would win over them). The interpreter's JVM, which runs
  the tests too, and a Lisp run, whose systems no path measures, keep the whole JIT. Pin
  `TestRunsTest`.
  - **No other option is worth its place** (the same day, the same bytes; wall / CPU s, resident MB):

    | | `CounterTest` | on 4 processors | `spring-boot-test` |
    |---|---|---|---|
    | as it is | 6.9 / 38, 1015 | 9.9 / 22, 606 | 276 / 947, 4414 |
    | `UseCompactObjectHeaders` | 6.4 / 38, 889 | 10.8 / 24, 481 | 231 / 847, 4138 |
    | `UseParallelGC` | 6.1 / 37, 1185 | 9.1 / 21, 539 | 215 / 796, 6214 |
    | `UseSerialGC` | 7.2 / 38, 1196 | 10.6 / 22, 442 | |
    | `CICompilerCount=4` (2 on four) | 6.1 / 23, 822 | 8.3 / 20, 598 | 379 / 989, 4304 |
    | `CompileThresholdScaling=4` | 6.8 / 22, 918 | 10.7 / 20, 577 | |
    | C2 (`-UseJVMCICompiler`) | 6.4 / 32, 832 | 8.1 / 24, 554 | |

    One run each of the last column, at loads that do not compare. The compact headers have no
    class-data archive in this JDK (0.2 s of each start), the parallel collector takes 40 % more
    memory. A larger heap to begin with gains nothing on 4 processors, which begin with 256 MB:
    `CounterTest` at the first tier 6.0-6.9 / 9-10, with `-Xms1g` 7.0-7.4 / 10; spring-di 156 CPU s
    and 1.6 GB, with `-Xms2g` 151 and 1.9.
- **The native binary does a JVM's work where the `wasm` goal would have one** (2027-01-01;
  `AbstractEngineMojo`: `engine`, `binary`, `binaryReleases` and the look-up, both goals';
  `TestRuns.by`). It compiles the tests of every compiled backend and interprets the Java tests.
  - **What took 10 s in a JVM brings it**: `auto` asks the release after a compile of the project, or
    a run of its Java tests on the interpreter, that long -- the longest `.took` under
    `target/rontolisp` (`WasmProgram.longestInTheJvm`): an output's of the `wasm` goal,
    `test/**/<artifact>.took`, `test/java/interpreter.took`, each written where no binary was there.
    A run notes its time only if it reported its tests: one refused in a second tells nothing of the
    next. So a run a JVM ends in seconds downloads nothing. Where a JVM would do it all, none is
    looked for. **Seen once from the release** (2027-01-01, this plugin over the published snapshot's
    jar and digests): a run of 14.9 s in a JVM; the next build downloaded 226 MiB in 23 s and ran by
    the binary; the third, and an offline one, found it, and so did another project's first build
    (0.8 s for `CounterTest`). With none kept, offline or the asset not there (404): a JVM.
  - **Two kinds of run on the interpreter stay a JVM's**: a rove file, whatever `engine` says, and
    under `auto` Java tests where `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS` or `_JAVA_OPTIONS` sets a
    system property (`TestRuns.settingProperties`). The binary reads none of them, and the proxies and
    the trust store of `java.net.http` reach a test (measured; `user.timezone`, `user.language`,
    `file.encoding`, `java.io.tmpdir`, `-Xint` and `-ea` change no line of one).
  - **What the binary does not end as rontolisp ends is run again in a JVM**, under a `[WARNING]`:
    any status but 0, 2, and 1 with a report of the tests or an `error: ` line (a signal; out of
    memory, which is a trace and status 1 in both). What the front end refuses it refuses in both,
    so a Java compile's `error: ` stands; **a rove file's compile that the binary refuses is made
    again**, since a macro may call a Java class it does not hold (`AtomicLong`'s constructor), and a
    rove file on the interpreter is a JVM's whatever `engine` says.
  - **Both say the same** (2027-01-01, a JVM and a binary built here; every line, the status and how
    the build ends): `java-spec.yaml`'s corpus as one program (4,333 lines, 102 s and 49) and its 80
    standalone Java cases (585 s and 194, four at once), the suites of
    `JavaSpecE2eTest#theSuitesOfTheTreesModulesRunUnchanged`, `CounterTest`, `AppTest` of
    `examples/java/java-calls-rust`, and through the goal probes of failures of JUnit and AssertJ,
    causes, `printStackTrace`, both standard streams, system properties, the environment, the working
    directory, `@TempDir`, charsets, `TZ`, locales, threads and sockets. What differs:
    - A JVM in a locale that is not UTF-8's (`C`, `ja_JP.eucJP`) garbles an environment value outside
      it and has no file of such a name, whatever `-Dsun.jnu.encoding` says; the binary reads UTF-8
      in any, as a compiled module does. Such tests pass by the binary alone; the binary keeps them.
    - An overflow of the stack comes at another depth, the same `error: stack overflow` in both.
      **So a run has `--stack=64`** (`TestRuns.STACK`), not the command's own 16 MiB, where the
      published binary held 7,200 to 14,400 calls of four shapes of recursion and a JVM 8,400 to
      17,100 once compiled; a JDK's own thread (1 MiB) holds 4,800 to 17,600 the first time. At 64
      the binary holds 27,000 to 58,000, a JVM 22,000 to 44,000 the first time (one shape 70,000
      once compiled). On a thread a test starts, `--stack` says nothing: a JVM interprets some
      1,000 calls there, the binary 4,000 and more.
    - A test that calls `System.exit(3)` leaves no report, so it runs again in a JVM and fails the same.
  - **Tests that compute for long are the JVM's gain** (`engine=embedded`, which the manual names for
    them): the JIT has processors to spare, and a run of 15 s of calls alone, or of 70 s, is up to a
    sixth sooner there; nothing tells before a run what its tests compute. Interpreted, wall / CPU s
    and resident size, a JVM against the published binary (its profile:
    [spring-native-lessons.md](spring-native-lessons.md)), in turn at load 12-54, 4 processors by
    `taskset`:

    | | a JVM | the binary |
    |---|---|---|
    | `CounterTest` | 3.0-4.3 / 20-21, 0.8 GB | 0.7-0.9 / 0.7-0.9, 0.35 GB |
    | `AppTest` (by a binary built here) | 10.4-10.6 | 3.4-3.9 |
    | the tree's suites (the same) | 3.8-8.3 | 1.0-2.4 |
    | a test that computes for 10 s | 12.0-15.4 / 43-50 | 9.4-11.2 / 11-12 |
    | `fib(34)` | 14.3-17.6 / 38-39, 1.7 GB | 17.0-18.9 / 17-19, 1.6 GB |
    | the same on 4 processors | 15.2-16.6 / 22-24, 1.9 GB | 17.0-17.4 / 17, 1.6 GB |
    | for 70 s (calls, arrays, maps, a sort, doubles) | 72-75 / 110-113, 2.3 GB | 75-87 / 82-93, 1.6 GB |
    | the same on 4 processors | 102 / 117 | 87 / 87 |
    | `examples/java/spring-boot-test` | 131-140 / 457-466, 4.0-4.6 GB | 104-114 / 138-150, 2.4-2.7 GB |
    | the same on 4 processors | 241 / 438, 3.9 GB | 128 / 150, 2.9 GB |
    | the example and the test of 70 s in one run | 280 / 622, 3.9 GB | 226 / 296, 2.3 GB |

    A binary built here has no profile: 114 / 115 for the 70 s, 96 / 115 for the example (a JVM 111 / 403
    beside it). The seven cases of `java-spec.yaml` with `tests:` print the same 4,260 lines, but for
    times, by both, in 0.3 to 0.7 of the JVM's 7 to 29 s by that binary.
  - Compiled at `off`, the same bytes, a JVM (few sources: its first tier) against a binary built here,
    in turn at load 15-49; on 4 processors with a heap of 4 GB:

    | | a JVM | the binary |
    |---|---|---|
    | `CounterTest`, component | 4.7 / 11, 0.6 GB | 1.6 / 2.0, 0.5 GB |
    | the same, JVM classes | 4.2 / 9 | 1.5 / 2.0 |
    | a rove file of one test, JVM classes | 9.5-15.1 / 72-92 | 3.1-5.4 / 3.5-6.2 |
    | `examples/java/spring-boot-test`, component | 176 / 714, 3.7 GB | 161 / 292, 2.8 GB |
    | the same on 4 processors | 197 / 466, 2.9 GB | 154 / 234, 2.9 GB |
    | the same, JVM classes | 204 / 727, 3.8 GB | 218 / 337, 2.5 GB |
    | four test classes with `@MockitoBean`, component | 165 / 670, 4.1 GB | 171 / 303, 3.0 GB |
    | the same on 4 processors | | 162 / 243, 2.9 GB |

    So on 64 processors a binary without a profile makes a large compile no sooner, for less than half
    of the CPU and a quarter less memory (the published one, an older compiler with its profile, took
    174 / 301 for the example's component). **The least heap the goal gives a binary, 2 GB, holds the
    largest runs**: the example interpreted 94 / 153, 1.8 GB; the mocks' component 156 / 289, 2.2 GB, the
    same bytes.
- Skipped by `rontolisp.skip`, `skipTests` and `maven.test.skip`; no staleness (surefire
  runs every time).
- `MavenBuildE2eTest#anExampleWithNoMainClassBuildsToTheComponentOfItsWorld` (the example's
  pom has the goal; a failing file of another package on the four backends, by JVMs and by what
  stands for the binary, one compile of it ended by a signal; `-DskipTests`),
  `#aRealBuildCompilesTheLispBeforeTheJavaAndJarsBoth` (a rove file, passing then failing; a
  compile the binary refuses) and
  `#aSpringBootApplicationOfTheCheckoutBuildsToAComponentAndAWorkerWithOnePackage` (Spring's
  sources interpreted by a binary that is there); `TestRunsTest` (what the environment sets).

## Tests

`JvmExportTest` (framing, handle identity, `<clinit>` signalling, shaker roots),
`JvmExportExampleTest` (`examples/jvm/kernels-library.lisp` from Java), `JvmArtifactOptionsTest`,
`RontoLispCliTest`, `JvmSourceCompilerTest#theEmbeddedCompileIsByteIdenticalToTheCommandLines`,
`JvmRuntimeClassFilesTest`, `JvmHttpHandlerTravellingRuntimeTest`, `RontoFloatArrayTest`,
`MavenBuildE2eTest`, `e2e/JarMavenConsumerE2eTest` (`-Drontolisp.jar.e2e=true`), and the no-op
pins in `LispEvaluatorTest` / `WasmLispCompilerIntegrationTest`.
