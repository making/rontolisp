# The Java lowering converges in fewer passes

Difficulty: High

Filed 2026-12-15 from o29: `mvn package` of `examples/java/spring-boot-webmvc` takes 11:33 min
(6.8 GB RSS; `process-aot` 4 s, the component 5:55, the Worker 5:29; 64 cores, load 4), and
most of each execution is work thrown away.

## Measured (2026-12-14, the Worker's execution, JFR method tracing)

| Phase | s |
| --- | ---: |
| the Java front end (`Java.read`) | 142 |
| of it, ten lowering passes | 139 (the kept one 11) |
| the expansion (`CompileFrontend.expand`) | 116 (the start-up image 83) |
| the backend (`WasmLispCompiler.compileProgram`), two attempts | 55 + 78 (the shake 33) |

The component: ten passes as well (138 s), and the same two attempts of the backend.

- **Ten passes**: `.kb/java-frontend.md`, "The lowering's passes" (the methods and what changed,
  pass by pass). A call over a supertype reaches the bodies of the classes made so far; a class
  made later in the pass is reached by the next one, so the passes are the depth of such chains.
- **A second attempt of the backend**: the member table `%class-members%placed%rest%2` is
  310,496 B (309,696 in the Worker), over the 256 KiB bound (`.kb/wasm-function-body-size.md`,
  "Keeping a defun bounded"), so the whole program is compiled again with it outlined: some
  55 s an output.

## Plan

1. **Discovery in about two passes**: when a class is made (`JavaLowering.makes`), reach what it
   implements for each `(receiver, method)` the pass has dispatched so far (`target`), rapid
   type analysis inside the pass. The next pass then starts from the whole table.
2. **The kept pass's order**: it lowers `classes.reached` and walks the class table in the
   order they were first met over all passes, so 1 reorders the output of every program lowered
   more than once. Either make that order independent of the history (the kept pass walking
   from its roots, the table ordered by it), or verify 1 as a size lever: no module larger
   over the size report, the ci-spec corpus and the Java examples, and the same answers on the
   four backends (`FetchSpecE2eTest` with `-Drontolisp.fetch-spec.profiles=spring`).
3. **No outlining retry for the member tables**: cut `%class-members%placed`'s segments by an
   estimate of their clauses' bytes where 256 clauses pass the bound; a program under it keeps
   its bytes.

Expected: per output the front end about 35 s and the backend about 80 s, `mvn package` of the
example about 7 min. Measured the same way: `MAVEN_OPTS=-XX:StartFlightRecording:filename=<f>,
method-trace=am.ik.rontolisp.java.JavaLowering::program;am.ik.rontolisp.codegen.wasm.WasmLispCompiler::compileProgram`,
then `jfr print --events jdk.MethodTrace <f>`.

Not taken: the two executions at once in one Maven JVM. Each holds 3.2-3.6 GB live (the heap
after GC), and twice that is past a 16-32 GB machine's default heap (a quarter of its memory);
the work stays the same.
