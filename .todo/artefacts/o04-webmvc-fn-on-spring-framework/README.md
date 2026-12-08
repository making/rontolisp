# o04: WebMvc.fn on Spring Framework itself: probes

Nothing of a JDK, of GraalVM or of Spring Framework is here: programs written for the item and
what JDK 25.0.5.1 and Oracle GraalVM `native-image` 25.0.5.1 printed.

- `probes/native-image/`: what reflection answers of a library's classes no reachability
  metadata names (a type token's generic superclass, a generic interface, a type parameter's
  bound, a class annotation, a JDK map's): `lib/` the library (a jar), `app/Main.java` the
  program; `jdk.out` is `java -cp lib.jar:app Main`, `native-image.out` the executable
  `native-image -cp lib.jar:app Main` made with no metadata. Identical.
- `probes/Chm.java`: the table a `ConcurrentHashMap` is made with, for 14 capacities x 5
  densities x 6 thread counts (and the refusals), by the order two keys of one remainder walk
  in; `Chm.jdk.out` JDK 25's lines. `Fit.java` checks the rule the item wrote against them
  (0 of 490 rows differ).
- `probes/resource-globs/`: what a resource name computed where the program runs finds under
  `native-image` for each glob of a `reachability-metadata.json`'s `resources` section (a
  segment's `*`, `**` at the start, middle and end, a `**` among other characters, `\*`, a
  backslash before another character, a directory, a condition never reached, a leading or
  doubled `/`, a last `/`) and which globs its build refuses; `run.sh` makes each case's
  files and metadata and builds it, `run.out` what each executable printed, with the JDK's
  lines for three of them.
- `probes/getenv/`: what `System.getenv()`'s map answers (its class and
  `Collections.unmodifiableMap`'s, the changes it refuses, a query of null and of another
  type); `jdk.out` is `java EnvProbe.java` on JDK 25.0.5.1 in an empty environment.
