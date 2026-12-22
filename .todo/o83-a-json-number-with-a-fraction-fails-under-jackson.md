# A JSON number with a fraction fails under Jackson: its fast double parser is in no sources jar

Difficulty: Medium

## Why

A program on Jackson 3.1.8 compiled from the sources jars answers a 500 to a body holding a
number with a fraction (`{"k":2.5}` read as a `Map<String, Object>`), with or without a
start-up image:
`java.lang.NoClassDefFoundError: cannot find symbol: class ch.randelshofer.fastdoubleparser.JavaDoubleParser`.
A JDK answers 200. `tools.jackson.core.io.NumberInput.parseDouble(String, boolean)` calls that
class where the fast parser is on, which is how the request got there; `BigDecimalParser` and
`BigIntegerParser` name `JavaBigDecimalParser` and `JavaBigIntegerParser` the same way.
`jackson-core`'s jar holds the three shaded; its sources jar holds none of them, and the
coordinate `--java-source-dep tools.jackson.core:jackson-databind` resolves brings no source
of them.

Measured 2026-12-22 (`.kb/startup-image.md`, "A Jackson mapper made at start-up"):
`rest-controller` with Spring's `JacksonJsonHttpMessageConverter`,
`POST /map {"x":1,"z":{"k":2.5}}`, a Worker under node 24, its start-up run where it is
compiled or left to the module. A body of integers, strings, booleans and nulls answers as a
JDK.

## Plan

1. Measure which calls reach the three classes (a `double`, a `BigDecimal`, an integer past a
   `long`), on which backends, and what naming `ch.randelshofer:fastdoubleparser`'s sources as a
   dependency beside Jackson gives: whether the program compiles, answers as a JDK, and at what
   size.
2. Choose by that: the dependency said in `doc/*/java` for a Jackson program; the compile
   naming the class a reached call lacks and the coordinate that has it, where today the
   failure is a 500 at the request; or the resolver finding what a library shades.
3. A case reading a fraction through Jackson, on the four backends and a JDK.

## Exit

Done when a JSON number with a fraction read by Jackson answers as a JDK on every backend, or
the missing source is refused where the program is compiled, naming what to add.
