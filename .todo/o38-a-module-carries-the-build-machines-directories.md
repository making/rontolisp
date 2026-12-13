# A module carries the build machine's directories

Difficulty: Medium

Filed 2026-12-13 from the Spring Boot example (`examples/java/spring-boot-webmvc`). A Java
module that carries resources, or statements that throw where they run, holds the absolute
paths the compiler was given:

| module (2026-12-13) | absolute paths a scan of its bytes finds | bytes of their directories |
|---|---|---|
| the Spring Boot example's Worker | 64: 26 places of the resource table, 23 files a constant name finds, 15 messages | 5,413 |
| its component | 94: 26, 23, 45 | 7,655 |
| `rest-controller`'s `WebMvcApplication` Worker | 27: 18 places, 9 messages | 1,978 |
| `rest-controller`'s Worker | 21: 16, 5 | 1,563 |
| `hello-mvcfn-spring`'s Worker | 19: 15, 4 | 1,418 |

A module whose texts are one compressed segment shows a scan fewer than it holds
(`examples/java/spring-di`: 2).

They come from three places. The resource table names each place by its absolute path where
the program is compiled, for a resource's URL (`JavaResourceTable`; the URL is the JDK
launcher's, `jar:file:<the sources jar>!/<name>`: `.kb/java-frontend.md`, "URLs"). A
resource name that is a constant is found where the program is compiled
(`JavaClasses.located`), each file with the path of its root: 14 of the 23 are the jars'
`META-INF/MANIFEST.MF`. The message of a statement that throws where it runs names its file
by the root as the compiler was given it (`<jar>!/<entry>:<line>:<column>`), and the Maven
plugin gives the path of the local repository.

What follows:

1. A deployed module names the user and the directories of the machine that built it (the
   local repository under the home directory, the project's directory).
2. The same sources are other bytes elsewhere. Measured: the example built twice, the
   second time with 37 of the Worker's 61 repository paths (64 of the component's 91) 14
   characters longer -- the Worker 6,128,790 -> 6,129,132 B, the component 19,725,878 ->
   19,726,726 B (gzip -9: 13 and 20 B less). So the size report's rows of the Spring
   Workers, and their sizes in `.kb` and the docs, are those of the machine that measured.
3. The bytes of the table above.

To decide by measurement, then make on the four backends:

- What a program that runs elsewhere than it was built is told. A native image is the
  oracle: a class's code source there is the executable (the probe
  `.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm/probes/native-image/Domain.java`);
  what `getResource` answers and what a `URL` of it is cut into have not been probed, nor
  what Spring does with it (its resource pattern resolver, Apache-2.0, readable).
- The general form: a root's name in a module is not its path on the build machine --
  a prefix map, as compilers have for reproducible builds, which the plugin fills with the
  local repository and the project's directory; or the image's naming. The interpreter reads
  the real files, so what its URLs say when a module's change is part of the decision. The
  cases that pin a URL's text on the four backends (`java-spec.yaml`,
  `JavaClassPathCliTest`) say what moves.
- A message's place: the jar's file name and the entry find the statement.

No module grows.
