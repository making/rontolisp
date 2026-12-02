# spring-di's tables and compile: measurement kit

- `probes/JdkGenerics.java`: what JDK 25 answers of the generic types of four JDK members the
  java-spec case `a-class-is-a-value` prints (a member class's owner, an array of a type
  variable, a type variable thrown, a constructor's wildcard); `.jdk.out` its output, the
  case's expected line.
- `probes/Generics.java`: the generic types of the public members of 28 JDK classes (up to
  `Class`, whose the subset refuses). `Generics.subset.out` is what the subset printed before
  and after the JDK's generic signatures became a text, byte for byte on the interpreter and on
  Preview 1 (712 lines); `Generics.jdk.out` the JDK's, which differs where `deviations.md` says
  (the order of declared members, a member the library lacks).
- `probes/CompileRequestPool.java`: what a JIT's compile requests cost the requesting thread
  against the String constants of the requested method's class (classes written with
  `java.lang.classfile`, each run in a child JVM); its numbers are in
  `.kb/jvm-method-size-limits.md`, "A class's String constants".
- `probes/psample.py`: ptrace samples of one thread of a child JVM (its `rip` and `rbp` chain,
  symbolized against libjvm's and libc's symbol tables; `-XX:+PreserveFramePointer` for the
  compiled frames), `probes/psample-summary.py` their count by the VM function entered from
  Java. `perf` needs `perf_event_paranoid` below 4; ptrace reaches a child process.
- `probes/jfr-dispatch.py`: the JVM jar's JFR execution samples (1 ms, `jdk.ExecutionSample`)
  by the kind of dispatch they are in; `probes/guest-profile.py`: a wasmtime guest profile
  (`--profile=guest,FILE,100us`) by function. Their numbers are in `.kb/java-frontend.md`,
  "A class's test and a dispatch over many classes are one search", and in the todo.
- `item1-class-objects-text.patch`: the class objects made from texts before `main`
  (`Class.made`, `JavaClassTexts`), measured and not made: its numbers are in
  `.kb/java-frontend.md`, "The class objects made from a text before `main`". It applies to
  the tree it was measured on (`git apply`); the way left is an object made where first asked.
