# Jackson's bytes in the Spring Boot Worker: what the probes asked

Nothing here was read off a JDK's or GraalVM's sources. `probes/PoolNi.java` was run on JDK
25.0.5.1 (`javac` then `java PoolNi`, `outputs/jdk.out`) and as a native image of Oracle
GraalVM `native-image` 25.0.5.1 (`native-image --initialize-at-build-time='PoolNi$AtBuild,PoolNi$Kept'`,
`outputs/native-image.out`), 2026-12-16.

| Probe | Asks | Decided |
| --- | --- | --- |
| `PoolNi` | whether `intern()` of a string made of a literal's text answers the literal, by where the literal's code ran: a class initialized at build time that uses its literal only there, one that keeps its literal in a field, a method no run calls, a method `main` calls first | the image's start-up holds in `String.intern()`'s table only the strings something else holds (`.kb/startup-image.md`, "The table `String.intern()` answers from holds what something else holds") |

The two answer alike but for the literal only a build-time initialization used: a JDK
initializes the class where `main` first touches it, and pools the literal; the image never
runs that code, and a string made of the text interns to itself.
