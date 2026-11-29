# A class withdrawn where its verification needs a class nobody has

Difficulty: High

A dependency's NESTED class whose supertype is absent still withdraws its whole file, top-level
class included. A JVM loads the nested class apart (probe:
`.todo/artefacts/n33-nested-class-absent-supertype`), so `jdbc-postgresql`'s `AnyCertificate`
has to live in a file of its own. Letting the nested class go alone was tried and undone: the
classes it kept were reached and lowered where a JVM never links them (numbers:
`.kb/java-frontend.md`, "A NESTED class whose supertype is absent withdraws its file").

What a JDK does instead: it refuses a class at LINK time when verifying it needs a class it
cannot load (JVMS 4.10.1.2: assignability to a class type loads that type). JDK 25:
`Class.forName("org.apache.commons.logging.impl.Log4jApiLogFactory", true, ..)` with
commons-logging 1.3.6 and no Log4j throws `NoClassDefFoundError:
org/apache/logging/log4j/spi/LoggerAdapter`; `initialize=false` loads it.

Plan:

1. Decide from the JVMS (4.10.1.2, 5.4) and probes which conversions in a class's code make
   its verification load a class (a value of class type stored, passed or returned as another
   class type; not `Object`, not an array store), and record each with its source.
2. A dependency class whose code has such a conversion to a class nobody has is withdrawn as a
   whole (as a refused file is), at the first reach of the class; then let a nested class whose
   supertype is absent go alone again.
3. Measure: `a-project-s-own-assertj-...` with Byte Buddy (which classes stay, compile time,
   sizes), `a-program-logs-through-slf4j-...` (no warning), `jdbc-postgresql` with
   `AnyCertificate` nested in `Tls`.

Verification is per class and covers every method, reached or not; typing the unreached
methods of a library may meet refusals of its own. Measure that before choosing.
