# A Worker from `mvn package` carries no build artefact

Difficulty: Low

Filed 2026-12-15. Since the Spring Workers are built by `mvn package`
(`.kb/spring-native-lessons.md`, "The Workers from `mvn package`"), each module is larger than
the CLI's with the source path `build.sh` used, by what is not the program:

- A dependency's sources jar brings `META-INF/maven/<group>/<artifact>/pom.properties` (and
  `pom.xml` where the jar has it) into the resource table: +135 to +187 B raw a Worker.
- Under `-Pwebmvc` the resource table lists the directories of `target/classes` where javac
  wrote the AOT sources' classes: +54 B.
- The start-up image holds its compile time: two builds of the same sources differ in 9 bytes,
  so no build is reproducible.

Goal: the three `mvn package` Workers byte-identical to the CLI's from the source directories,
and two builds of one source byte-identical. The program reads no `META-INF/maven` entry and no
class directory listing (measure first: a program that reads one keeps it). Record the bytes in
`.kb/spring-native-lessons.md`; redeploy `rontolisp-hello-mvcfn-spring` and
`rontolisp-rest-controller` only when raw gets smaller.
