# The Java lowering's second pass and its rounds over the class objects

Difficulty: High

Filed 2026-12-15 from o49, which lowered the Spring Boot example in three passes where it took
ten (`.kb/java-frontend.md`, "The lowering's passes"). Its Worker, measured (64 cores): the passes
39.4, 13.0 and 9.9 s, `Java.read` 65 s; the expansion 119 s (the start-up image 84), the backend
89 s.

## What is left

- **Pass 2 finds what pass 1 asked too early** (21 changes: 457 methods first reached, 10
  classes made, 6 registered). Each is a body lowered under an answer that changed later in
  pass 1: a format's natives (`Conversions.exacts()`, `generals()`, ..., answered by what the
  program formats: `Conversions.more` reaches `BigInteger.digits()` once `exacts()` is true),
  `Thread.getContextClassLoader()`'s `InheritableThreadLocal.of`, annotation holders
  `declareGenerated` makes at the end of a pass (jspecify's `NonNull$Annotations`), a proxy
  class. o49's `lowerAgain` takes such bodies one kind at a time: note the body (`reaching`)
  where an emitter answers by a fact that can still change, lower it again where the fact
  changes. Two passes would save some 13 s an output, both outputs of `mvn package`.
- **The functions over the class objects run eight rounds in pass 1** (15.6 s of its 39; the
  kept pass two, 2.0 s): each round reaches bodies (24,143 in the second) that ask for more
  class objects. The rounds are discovery; their forms are thrown away in a pass that changed
  the table. Cheaper rounds: `placed`'s `armText` keys each arm by `print()`, a fifth of a
  round; `classMembersFunction` a ninth.

Measured as o49 measured: `MAVEN_OPTS=-XX:StartFlightRecording:filename=<f>,method-trace=am.ik.rontolisp.java.JavaLowering::program;am.ik.rontolisp.codegen.wasm.WasmLispCompiler::compileProgram`,
then `jfr print --events jdk.MethodTrace <f>`; the causes by a trace of `JavaClasses.changed()` and
its `version++` by caller (`StackWalker`), and of each pass's first-reached methods with their
`reachedFrom`.
