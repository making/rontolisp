# n17 probes: composed annotations, `@ArgumentsSource`, a program's `TempDirFactory`

Each `cN/` holds a probe and what JUnit Jupiter 6.0.3 printed for it on JDK 25
(`junit-6.0.3.txt`), run by `probes/Probe.java` (the Platform launcher with a listener
printing each node, its tags and result). Class path: `junit-jupiter-api`, `-params`,
`-engine`, `junit-platform-commons`, `-engine`, `-launcher` 6.0.3, opentest4j 1.3.0,
apiguardian 1.1.2, jspecify 1.0.0.

- `c1`, `c2`: JUnit's annotations meta-present on methods, classes, fields, parameters; the
  first found and the repeatable order; a class above's composed annotations.
- `c3`, `c4`: a program's repeatable annotation and its container; sources kind by kind.
- `c5`, `c7`, `c8`: what an `ArgumentsProvider` and a `TempDirFactory` are told; unique IDs.
- `c6`, `c10`: providers and method sources are lazy, CSV is not; `AnnotationConsumer`.
- `c9`, `c11`: a factory's cleanup modes, lifecycle parameters, a constructor's parameter.
