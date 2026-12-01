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
