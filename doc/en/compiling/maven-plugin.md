# Maven Plugin (rontolisp-maven-plugin)

`rontolisp-maven-plugin` builds a Maven project's Lisp and Java with rontolisp: it compiles
`src/main/lisp` into the project's jar beside the Java classes, compiles the program in
`src/main/java` to WebAssembly, and runs the project's tests on the programs rontolisp makes.
The same plugin serves a Lisp project and a Java project; a goal finds nothing to do in a
project without its source tree.

## Goals

| Goal | Default phase | What it does |
| --- | --- | --- |
| `compile` | `process-sources` | Compiles `src/main/lisp` into `target/classes`: each file that declares a `rontolisp:jvm-export` becomes a class |
| `testCompile` | `process-test-sources` | The same for `src/test/lisp` into `target/test-classes` |
| `test` | `test` | Runs the rove suite of `src/test/lisp` with `rontolisp test`, or with no such tree the JUnit Jupiter tests of `src/test/java` |
| `process-aot` | `prepare-package` | Runs Spring Framework's AOT engine on the main class, whose output `wasm` compiles with the program |
| `wasm` | `package` | Compiles the program in `src/main/java` to a `.wasm` module, a WASI 0.3 component or a native executable |

Every goal stops at `-Drontolisp.skip=true`. The goal prefix is `rontolisp`
(`mvn rontolisp:wasm` in a project that declares the plugin).

## Setting up

The plugin needs Java 25 and Maven 3.9.9 or newer. Its version is the version of the
rontolisp it embeds. The poms below name the newest release on
[Maven Central](https://central.sonatype.com/artifact/am.ik.rontolisp/rontolisp-maven-plugin),
`{{rontolisp-release}}`.

The version `0.1.0-SNAPSHOT` is what the `develop` branch holds. It is on Central's
snapshot repository, which a pom that names it declares as a plugin repository:

```xml
<pluginRepositories>
	<pluginRepository>
		<id>central-snapshots</id>
		<url>https://central.sonatype.com/repository/maven-snapshots/</url>
		<releases>
			<enabled>false</enabled>
		</releases>
		<snapshots>
			<enabled>true</enabled>
		</snapshots>
	</pluginRepository>
</pluginRepositories>
```

A plugin built from a checkout (`./mvnw install -DskipTests`, then
`./mvnw -f rontolisp-maven-plugin/pom.xml install -DskipTests`) is found in the local
repository with no plugin repository.

## A Lisp project

Lisp kernels, the Java that calls them and a rove test, built into one jar:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
		 xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
		 xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
	<modelVersion>4.0.0</modelVersion>

	<groupId>com.example</groupId>
	<artifactId>kernels</artifactId>
	<version>1.0.0-SNAPSHOT</version>

	<properties>
		<maven.compiler.release>25</maven.compiler.release>
		<project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
		<rontolisp.version>{{rontolisp-release}}</rontolisp.version>
	</properties>

	<build>
		<plugins>
			<plugin>
				<groupId>am.ik.rontolisp</groupId>
				<artifactId>rontolisp-maven-plugin</artifactId>
				<version>${rontolisp.version}</version>
				<executions>
					<execution>
						<goals>
							<goal>compile</goal>
							<goal>test</goal>
						</goals>
					</execution>
				</executions>
			</plugin>
		</plugins>
	</build>
</project>
```

```console
;; src/main/lisp/com/example/Kernels.lisp: a class, com.example.Kernels
(load "scale.lisp")

(defun scaled-sum (a b)
  (scale-by 2.0 (+ a b)))

(rontolisp:jvm-export 'scaled-sum :params '(:float :float) :returns :float)

;; src/main/lisp/com/example/scale.lisp: no export, so no class
(defun scale-by (scale x)
  (* scale x))

;; src/test/lisp/com/example/scale-test.lisp: a rove suite
(defpackage #:scale-test
  (:use #:cl #:rove))
(in-package #:scale-test)

(load "../../../../main/lisp/com/example/scale.lisp")

(deftest scale-by-doubles
  (ok (= (scale-by 2 3) 6)))
```

```java
// src/main/java/app/App.java
package app;

import com.example.Kernels;

public class App {
	public static void main(String[] args) {
		System.out.println(Kernels.scaledSum(2.5, 3.5));
	}
}
```

```console
$ mvn package
...
[INFO] --- rontolisp:{{rontolisp-release}}:compile (default) @ kernels ---
[INFO] Compiling 2 Lisp sources of .../src/main/lisp
[INFO]   options: --optimize=default --no-main
[INFO]   compiling com/example/Kernels.lisp: 2.0 s
[INFO] Compiled 1 of 2 Lisp sources to .../target/classes in 2.0 s
[INFO] 1 Lisp source declare no (rontolisp:jvm-export ...) and stay Lisp
...
[INFO] --- rontolisp:{{rontolisp-release}}:test (default) @ kernels ---
[INFO] rontolisp test on the interpreter: src/test/lisp/com/example/scale-test.lisp
[INFO]   (the default; -Drontolisp.backends=component, wasm or jvm runs them compiled)
...
[INFO]   All 1 test passed.
[INFO]   reading and running the tests: 2.9 s
...
$ java -cp target/kernels-1.0.0-SNAPSHOT.jar app.App
12.0
```

**A source set is Lisp, not a pile of exports.** A file becomes a class exactly when it
declares at least one `rontolisp:jvm-export`, the entry point a Java caller uses
([Export a JVM Library](../guides/jvm-library.md)). Everything else in `src/main/lisp`
stays ordinary Lisp: the support code the exported files `(load ...)`, a program run with
the interpreter. It is not compiled, it is not an error, and it does not have to be named
like a class.

**The path under `src/main/lisp` is the class name** of a file that exports, as a `.java`
file's path is: `src/main/lisp/com/example/Kernels.lisp` becomes `com.example.Kernels`. The
output is ordinary classes in the ordinary place, so `mvn install`, `mvn deploy`, a Gradle
consumer of the jar and an IDE need nothing more.

- `compile` runs at `process-sources`, before javac, because `src/main/java` compiles
  against what it writes: the kernel's class and the `am.ik.rontolisp.runtime` handle
  type a `:float-vector` export hands out. Maven runs the default bindings of a phase
  ahead of a declared plugin, so a goal bound to `compile` would run after javac.
- `testCompile` is its twin: `src/test/lisp` into `target/test-classes` at
  `process-test-sources`, for `src/test/java` to compile against
  (`<goal>testCompile</goal>` in the execution).
- `noMain` is on by default, unlike the command line's `--no-main`: a source set is a
  library, and that is what leaves an unexported file Lisp. With `<noMain>false</noMain>`
  every file gets a `main` and compiles, as `rontolisp prog.lisp -o Prog.class` compiles a
  program.
- A compile error fails the build with the rontolisp diagnostic verbatim, its
  `file:line:column:` prefix included, so an IDE can jump to it.
- When no source is stale, nothing is compiled; when one is, the whole source set is. A
  `(load "...")` splices one file into another, so a per-file timestamp cannot decide alone.

### A war project

With `<servlet>true</servlet>` and `<packaging>war</packaging>`, `compile` builds a
[Servlet war](../guides/http-handler.md#compiled-to-a-servlet-war) from
`src/main/lisp`, the plugin's execution in the pom above becoming:

```xml
<execution>
	<goals>
		<goal>compile</goal>
	</goals>
	<configuration>
		<servlet>true</servlet>
	</configuration>
</execution>
```

```console
pom.xml                 <- <packaging>war</packaging>, a provided jakarta.servlet-api
src/main/lisp/App.lisp  <- the rontolisp:http-handler directive
```

```bash
mvn package     # target/<finalName>.war, deployable with no further configuration
```

- `maven-war-plugin` needs no configuration: it copies `target/classes` into
  `WEB-INF/classes`. The goal writes the one other file the war needs, the
  `jakarta.servlet.ServletContainerInitializer` service declaration, so there is no
  `web.xml`, program name or init parameter to set.
- The `jakarta.servlet-api` dependency (`provided`, 6.0.0 or newer) is the project's own;
  rontolisp bundles it into nothing it compiles.
- Servlet mode ignores `noMain`: every file under `src/main/lisp` compiles and must carry
  its own `rontolisp:http-handler` directive (or the `%http-server-start` seam a
  [Clack](../guides/clack.md) application rides on), as `-o app.war` requires. Shared code
  belongs in a file the handler loads with `(load ...)`, not in another `.lisp` file under
  `src/main/lisp`.
- `servlet` and the packaging are checked against each other. `<servlet>true</servlet>`
  without `<packaging>war</packaging>`, or the reverse, fails the build naming which is
  missing, rather than building a war that answers every request with a 404.

## A Java project

A program in [the subset of the Java language](../java/index.md), compiled by javac as
ever and, at `package`, to WebAssembly. This is the pom of
[`examples/java/hello-java`](https://github.com/making/rontolisp/tree/develop/examples/java/hello-java)
with the release in the place of the snapshot, less the lifecycle plugin versions it pins
and the `exec-maven-plugin` that runs the program on the JDK:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
		 xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
		 xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
	<modelVersion>4.0.0</modelVersion>

	<groupId>com.example</groupId>
	<artifactId>hello-java</artifactId>
	<version>1.0.0-SNAPSHOT</version>

	<properties>
		<maven.compiler.release>25</maven.compiler.release>
		<project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
		<rontolisp.version>{{rontolisp-release}}</rontolisp.version>
		<rontolisp.mainClass>Hello</rontolisp.mainClass>
	</properties>

	<build>
		<finalName>${project.artifactId}</finalName>
		<plugins>
			<plugin>
				<groupId>am.ik.rontolisp</groupId>
				<artifactId>rontolisp-maven-plugin</artifactId>
				<version>${rontolisp.version}</version>
				<executions>
					<execution>
						<goals>
							<goal>wasm</goal>
						</goals>
					</execution>
				</executions>
			</plugin>
		</plugins>
	</build>
</project>
```

```java
// src/main/java/Hello.java
void main() {
    IO.println("Hello World!");
}
```

```console
$ mvn package
$ wasmtime run target/hello-java.wasm
Hello World!
```

A compile of a large program takes minutes, so the goal logs what it is doing: first the
options in effect, what compiles (the JVM running Maven or the native binary, below) and how
long the last compile of the output took, then each stage with its time, and a line every 15
seconds while a stage lasts. A Spring Boot application's:

```console
[INFO] Compiling com.example.demo.DemoApplication to target/demo.wasm
[INFO]   options: --component --optimize=closed --java-parameters startupImage=config
[INFO]   compiler: rontolisp {{rontolisp-release}} (...) in this JVM, Java 25.0.5
[INFO]   the last compile took 3 min 51 s in the JVM
[INFO]   reading the Java source ...
[INFO]   still reading the Java source, 15 s so far
...
[INFO]   reading the Java source: 48.2 s
[INFO]   expanding macros ...
[INFO]   expanding macros: 6.4 s
...
[INFO] Compiled com.example.demo.DemoApplication to target/demo.wasm: 3,066,244 bytes (1,837,345 gzipped) in 3 min 42 s
```

The debug log adds:

- the source path and every setting
- why the output is compiled again (`com/example/demo/DemoApplication.java changed`)
- why the native binary compiles it or does not, and the binary's command line
- what each stage found and made (`8937 classes read, 40280 methods reached, in 2 passes`)

`-X` shows it among Maven's own debug lines,
`-Dorg.slf4j.simpleLogger.log.am.ik.rontolisp.maven=debug` alone. The other goals log in the
same form.

One execution per output; two build a Preview 1 module and a component:

```xml
<executions>
	<execution>
		<id>preview1</id>
		<goals>
			<goal>wasm</goal>
		</goals>
	</execution>
	<execution>
		<id>component</id>
		<goals>
			<goal>wasm</goal>
		</goals>
		<configuration>
			<component>true</component>
			<outputFile>${project.build.directory}/${project.artifactId}-component.wasm</outputFile>
		</configuration>
	</execution>
</executions>
```

- An execution of `wasm` that comes right after another in the build is compiled while
  that one compiles, each on a thread of its own: two outputs take the time of the longer
  compile and the memory of both, and are the same bytes as compiled one after the other.
  It is so where the JVM running Maven may take 6 GiB of heap or more (`-Xmx`; by default
  a quarter of the machine's memory), and for two compiles by the native binary (below)
  where the machine has 12 GiB of memory or more; `<concurrent>` says `true` or `false`
  whatever the memory (`-Drontolisp.concurrent=false`). Two executions of which one writes
  a file the other writes or reads compile one after the other. While two compile, the
  stages of both are said as they run, each line under the id of its execution
  (`[component] expanding macros: 10.5 s`).
- Where the rontolisp native binary of the plugin's own build is there for the platform,
  it compiles each execution, a process of its own, in the place of the JVM running
  Maven: the same bytes for about half the processor time, because half the processor
  time of a compile in the JVM is its JIT compiler's. With `<engine>` unset (`auto`) the
  plugin does so on Linux once a compile of the output has taken ten seconds in the JVM:
  the next build downloads the binary of the plugin's version's release
  (`rontolisp-linux-amd64` or `rontolisp-linux-arm64`, about 220 MB), once, and keeps it
  under `~/.rontolisp/compiler` (`RONTOLISP_DIST_HOME` in the place of `~/.rontolisp`),
  where every later build finds it, an offline one (`-o`) too. `<engine>binary</engine>`
  downloads it whatever a compile took, and on macOS too; `embedded` compiles in the JVM
  whatever the platform (`-Drontolisp.engine=embedded`); `<binary>` names a binary to
  use in the place of the release's. A downloaded file is kept, and run, only where its
  SHA-256 is the one the plugin's jar carries: the deploy that publishes the plugin
  writes the digests of the binaries its release holds, so the release's server is
  trusted with nothing, and `<binaryReleases>` may name a repository manager's proxy of
  the releases for a build that reaches no GitHub. A plugin built outside the project's
  deploy carries no digest and downloads nothing. A binary is asked its version, its
  commit and the digest of its sources (`rontolisp -v`) and compiles only where they are
  those of the plugin's rontolisp; the release of a `SNAPSHOT` may be of another build.
  Where there is no such binary, where the output is a native executable or
  `metadataRepository` is read, and where the binary ends neither as a compile that
  succeeded nor as one that failed (ended by a signal, out of memory), the JVM compiles:
  a binary that cannot be had or run fails no build. A binary's heap is bounded by a
  quarter of the machine's memory, between 2 and 8 GiB.
- The program is the one `rontolisp src/main/java/app/Main.java -o target/app.wasm`
  compiles for `<mainClass>app.Main</mainClass>`: the main class's file and the files of
  the tree it names ([A program of several files](../java/index.md#a-program-of-several-files)).
  With no `mainClass` the program is the classes `@WitExport` marks, a component
  (`<component>true</component>`) exporting their worlds ([WIT interfaces and
  worlds](../java/wit.md)).
- The output is `target/<finalName>.wasm` unless `outputFile` names another;
  `<native>true</native>` writes the native executable `target/<finalName>`, which needs a
  rontolisp carrying the native toolchain ([Compile to a Native Executable](native.md)).
- The front end reads source, not class files
  ([Using a third-party library](../java/index.md#using-a-third-party-library)). The
  sources jar of each `compile`, `provided` and `system` dependency is fetched from the
  project's repositories and joins the source path after `<javaSourcePath>`. A dependency
  with no sources jar is a warning; a class of it the program names fails the goal with its
  name and position: `.../app/Main.java:7:9: cannot find symbol: class Nullable`.
- The compiler's warnings are Maven `[WARNING]` lines, the program's own first. Library
  statements the program's classes do not reach in one step are counted; the complete
  list is written to `target/rontolisp/<output>.warnings`.
- The project's [resources](../java/index.md#resources) are those of `target/classes`
  (`classesDirectory`), where `process-resources` copied and filtered them, searched ahead
  of `<javaSourcePath>` and the dependencies, the class path's order.
  [Reachability metadata](../java/index.md#reflection-from-reachability-metadata) is read
  from there (`src/main/resources/META-INF/native-image/`) and from the dependencies'
  jars, as GraalVM's `native-image` reads it from the class path.
- When every file of the tree and of the source path's directories, the resources among
  them, has the content the last build read, no jar is newer than that build, none was
  added or removed, the parameters and the source path are the same and the output exists,
  nothing is compiled. Otherwise, or when the plugin's rontolisp changed, the whole program
  is. A file written again as it was compiles nothing: a generator that runs on every
  build, as Spring Boot's `process-aot` does, costs no second compilation. Nor does a CGLIB
  `FastClass` Spring's AOT engine writes with its method indexes in another order, as it does
  on every run: a class file is compared as the program reads it, the indexes in the order
  of the methods' signatures.
- An [HTTP](../java/index.md#http) server built with `component` runs from `target/` under
  `wasmtime serve`.

The applications of
[`examples/java/`](https://github.com/making/rontolisp/tree/develop/examples/java) that use
a library are such projects, each standalone: a `pom.xml` with no parent, so a directory
copied out of the repository builds on its own.

## Tests

`test` runs the project's tests with `rontolisp test` at `test`, after surefire: a JDK's
green run is no proof of the program rontolisp makes. Each run is a process of its own in
the project's directory, once per backend `<backends>` names:

- `interpreter` (the default, the quickest: it compiles nothing first), `jvm`, `wasm`
  (WASI Preview 1) and `component` (WASI 0.3); the last two need `wasmtime` on `PATH`. The
  interpreter runs with [`--stack=64`](../getting-started/file-interpretation.md#recursion-depth).
- `-Drontolisp.backends=interpreter,jvm,wasm,component` runs on all four. A compiled run
  says the stages of its compile, and the size of the artifact, before the tests run.
- The rontolisp native binary takes the place of a JVM where `<engine>`, `<binary>` and
  `<binaryReleases>` find one, as they do for the `wasm` goal
  ([A Java project](#a-java-project)): it compiles the tests, and runs the interpreter's Java
  tests, a run of a few seconds in a quarter to a third of a JVM's time. `auto` downloads it
  once a compile of the project, of an output or of the tests, or a run of its Java tests on
  the interpreter has taken ten seconds in a JVM; before that a JVM does it all.
- `-Drontolisp.engine=embedded` leaves everything to JVMs. It is for tests that compute for
  tens of seconds: a JVM's JIT compiler makes machine code of them, and with processors to
  spare for it they end up to a sixth sooner.
- On the interpreter a JVM always runs a rove suite, whose `java:` calls may name any class,
  and under `auto` also Java tests in an environment that sets system properties for JVMs
  (`JAVA_TOOL_OPTIONS=-Dhttps.proxyHost=...`), which the binary does not take. The log names
  the one at work (`interpreter: ...`, `compiler: ...`); the tests print the same, and the
  build ends the same.
- A failed test fails the build with its name, for each backend. `-DskipTests`,
  `-Dmaven.test.skip=true` and `-Drontolisp.skip=true` skip the goal.

A project with a `src/test/lisp` tree is a Lisp project and runs its rove suite; any other
runs its Java tests.

### Rove suites (`src/test/lisp`)

Each file of `src/test/lisp` that defines a test with `deftest` is a `rontolisp test` run
of its own ([Testing (rove)](../guides/testing.md)), with `src/main/lisp`,
`src/test/lisp` and `<systemPath>` on the system path, so a system's `.asd` in either tree
is found. `<includes>` and `<excludes>` select the files by their paths below the tree
(every `.lisp` by default), and `<dists>` names the dists `ql:quickload` may download
from. The [Lisp project](#a-lisp-project) above declares the goal beside `compile`.

### JUnit Jupiter tests (`src/test/java`)

The tests of `src/test/java` run as one program against JUnit Jupiter compiled from the
sources jars of the project's test dependencies ([Testing a Java
program](../java/testing.md)). The execution, beside `wasm` in the
[Java project](#a-java-project) with a `junit-jupiter` dependency of scope `test`:

```xml
<execution>
	<id>rontolisp-test</id>
	<goals>
		<goal>test</goal>
	</goals>
</execution>
```

```console
$ mvn test
...
[INFO] --- rontolisp:{{rontolisp-release}}:test (rontolisp-test) @ shop ---
[INFO] rontolisp test on the interpreter: 2 files of src/test/java
[INFO]   (the default; -Drontolisp.backends=component, wasm or jvm runs them compiled)
[INFO]   files: shop/CartTest.java, shop/PriceTest.java
[INFO]   interpreter: rontolisp {{rontolisp-release}} (...) in a JVM of its own, Java 25.0.5
[INFO] Running shop.CartTest
[INFO] Tests run: 4, Failures: 1, Errors: 0, Skipped: 0 <<< FAILURE! -- in shop.CartTest
...
[ERROR] Failed to execute goal am.ik.rontolisp:rontolisp-maven-plugin:{{rontolisp-release}}:test (rontolisp-test) on project shop: rontolisp test on the interpreter: failed: shop.CartTest.aLineCostsItsPriceTimesItsCount[2]
```

- The files are surefire's: those of `src/test/java` whose paths match `<includes>` and no
  `<excludes>`, surefire's defaults (`**/Test*.java`, `**/*Test.java`, `**/*Tests.java`,
  `**/*TestCase.java`; `**/*$*`) unless set. A file whose tests the subset refuses fails
  the run, and `<excludes>` leaves it out.
- The source path is the project's: its test resources and resources (`target/test-classes`,
  `target/classes`), its source roots (`src/main/java`), `<javaSourcePath>`, then the
  sources jar of each dependency javac compiles the tests against, JUnit Jupiter's among
  them. A dependency with no sources jar is a warning.
- A `.wasm` runs with `/tmp` preopened, where a `@TempDir` is made.
- In a project whose tests have Spring's TestContext framework (`spring-test`, which
  `spring-boot-starter-test` brings), Spring's AOT engine first generates the application
  contexts the test classes ask for, as it does for a native image's tests, in a JVM of its
  own on the tests' class path. They land under `target/rontolisp/test/spring-aot`, on the
  source path before the project's sources, and the project needs no execution for it. Where the
  build has one of `spring-boot-maven-plugin`'s `process-test-aot`, what that goal generated is
  read instead ([Spring Boot tests](../java/testing.md#spring-boot-tests)).

## Parameters

A parameter is set in the plugin's or an execution's `<configuration>`, and one with a user
property also on the command line (`-Drontolisp.optimize=size`). A compiler flag keeps the
command line's name in camel case: `--warnings-as-errors` is `warningsAsErrors`.

### `compile` and `testCompile`

| Parameter | User property | Default | |
| --- | --- | --- | --- |
| `sourceDirectory` (`compile`) | | `${project.basedir}/src/main/lisp` | The Lisp tree |
| `outputDirectory` (`compile`) | | `${project.build.outputDirectory}` | Where the classes go |
| `testSourceDirectory` (`testCompile`) | | `${project.basedir}/src/test/lisp` | The test Lisp tree |
| `testOutputDirectory` (`testCompile`) | | `${project.build.testOutputDirectory}` | Where the test classes go |
| `noMain` | `rontolisp.noMain` | `true` | `--no-main`: only files with a `rontolisp:jvm-export` compile |
| `servlet` | `rontolisp.servlet` | `false` | Servlet mode (`-o app.war`'s); needs `war` packaging |
| `outputTimestamp` | `project.build.outputTimestamp` | the project's | the time a Java program's start-up run where the program is compiled reads (an ISO 8601 date and time with an offset, or seconds since the epoch), as [`SOURCE_DATE_EPOCH`](wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed) does for the command line: with it set, two builds of one source are one module; unset, the environment's `SOURCE_DATE_EPOCH`, else the machine's clock |
| `simd` | `rontolisp.simd` | `false` | [`--simd`](../guides/simd-acceleration.md): the Vector API kernels |
| `blas` | `rontolisp.blas` | `false` | [`--blas`](../guides/blas-acceleration.md) |
| `gpu` | `rontolisp.gpu` | `false` | [`--gpu`](../guides/gpu-acceleration.md) |
| `parallel` | `rontolisp.parallel` | `false` | [`--parallel`](../guides/simd-acceleration.md#using-more-than-one-core---parallel); needs `simd` |
| `dynamic` | `rontolisp.dynamic` | `false` | [`--dynamic`](dynamic.md) |
| `optimize` | `rontolisp.optimize` | `default` | [`--optimize`](jvm.md#optimize-dead-code-elimination): `default`, `size`, `closed` or `off` |
| `noPrune` | `rontolisp.noPrune` | `false` | `--no-prune`: keep every definition, reachable or not |
| `warningsAsErrors` | `rontolisp.warningsAsErrors` | `false` | [`--warnings-as-errors`](warnings.md) |
| `systemPath` | | | `--system-path`: a list of directories the ASDF loader searches |
| `dists` | | | `--dist`: a list of Quicklisp-format dists `ql:quickload` reads |
| `skip` | `rontolisp.skip` | `false` | Skips the goal |

A JVM that runs a class compiled with `simd` gets the vector kernels only with
`--add-modules jdk.incubator.vector`; without it the class runs the scalar reference.

### `test`

| Parameter | User property | Default | |
| --- | --- | --- | --- |
| `backends` | `rontolisp.backends` | `interpreter` | `interpreter`, `jvm`, `wasm`, `component`; a list or comma-separated |
| `includes` | | surefire's for Java, every `.lisp` for Lisp | Ant-style patterns of the test files' paths below the tree |
| `excludes` | | `**/*$*` for Java, none for Lisp | Ant-style patterns of the files left out |
| `testSourceDirectory` | | `${project.build.testSourceDirectory}` | The Java test tree |
| `lispTestSourceDirectory` | | `${project.basedir}/src/test/lisp` | The Lisp test tree; its presence makes the project a Lisp one |
| `lispSourceDirectory` | | `${project.basedir}/src/main/lisp` | Searched for systems with the test tree |
| `javaSourcePath` | | | `--java-source-path`: directories and sources jars searched before the dependencies' sources jars |
| `systemPath` | | | `--system-path`: more directories a Lisp test's systems are found in |
| `dists` | | | `--dist`: the dists `ql:quickload` may download from |
| `assertjFromSourcePath` | `rontolisp.assertjFromSourcePath` | `false` | `--assertj-from-source-path`: the Java tests' AssertJ from the sources jar of the project's dependency at once, not first the subset's part of it ([Testing a Java program](../java/testing.md)) |
| `engine` | `rontolisp.engine` | `auto` | What compiles the tests and runs the interpreter's Java tests, as for [`wasm`](#wasm), `embedded` being a JVM of the run's own ([Tests](#tests)) |
| `binary` | `rontolisp.binary` | | The native binary to use in the place of the release's, as for `wasm` |
| `binaryReleases` | `rontolisp.binaryReleases` | the project's releases | Where the binary is downloaded from, as for `wasm` |
| `optimize` | `rontolisp.testOptimize` | `off` | [`--optimize`](wasm.md#optimize-tree-shaking) of a compiled backend's artifact, which is run once: `off` compiles it soonest; `default` or `size` as the program is compiled |
| `javaParameters` | `rontolisp.javaParameters` | what `maven-compiler-plugin` compiles `src/test/java` with | [`--java-parameters`](../java/index.md#parameter-names---java-parameters): parameters keep their names; on where the compiler plugin's `<parameters>` is `true` or `-parameters` is among its `<compilerArgs>` |
| `skip` | `rontolisp.skip` | `false` | Skips the goal |
| `skipTests` | `skipTests` | `false` | Skips the goal, as it skips surefire |
| `mavenTestSkip` | `maven.test.skip` | `false` | Skips the goal |

### `wasm`

| Parameter | User property | Default | |
| --- | --- | --- | --- |
| `mainClass` | `rontolisp.mainClass` | | The binary name of the class the program starts at; unset, the `@WitExport` classes |
| `sourceDirectory` | | `${project.build.sourceDirectory}` | The source tree the program is read from |
| `classesDirectory` | | `${project.build.outputDirectory}` | The resources, first on the source path |
| `outputFile` | `rontolisp.outputFile` | `${project.build.directory}/${project.build.finalName}.wasm` | The output; no `.wasm` under `native` |
| `component` | `rontolisp.component` | `false` | [`--component`](../guides/wasm-component.md): a WASI 0.3 component |
| `noWasi` | `rontolisp.noWasi` | `false` | [`--no-wasi`](wasm.md#host-boundaries): a reactor module that imports no WASI |
| `hostBoundary` | `rontolisp.hostBoundary` | | [`--host-boundary`](wasm.md#host-boundaries): the `noWasi` module's body boundary |
| `hostRandom` | `rontolisp.hostRandom` | `false` | `--host-random`: `random_get` from a host import |
| `hostOutput` | `rontolisp.hostOutput` | `false` | `--host-output`: standard output and error to a host import |
| `hostFetch` | `rontolisp.hostFetch` | `false` | `--host-fetch`: fetches through a host import |
| `hostSockets` | `rontolisp.hostSockets` | `false` | [`--host-sockets`](../guides/wasm-gc-module.md#sockets-from-the-host---host-sockets): sockets through the host's, on a `--no-wasi` module |
| `hostTimer` | `rontolisp.hostTimer` | `false` | `--host-timer`: the host waits for the module, through JSPI |
| `wasiLogging` | `rontolisp.wasiLogging` | `false` | [`--wasi-logging`](../java/logging.md#the-hosts-log): a Java program's log records to the host's `wasi:logging` |
| `reentrant` | `rontolisp.reentrant` | `false` | `--reentrant`: overlapped JSPI calls |
| `emitWit` | `rontolisp.emitWit` | `false` | `--emit-wit`: the component's world beside the output |
| `emitJsGlue` | `rontolisp.emitJsGlue` | `false` | `--emit-js-glue`: the host glue beside the output |
| `emitWorkerEntry` | `rontolisp.emitWorkerEntry` | `false` | [`--emit-worker-entry`](../guides/wasm-host-boundary.md#generating-the-host-glue---emit-js-glue): the Cloudflare Worker's `index.js` beside the glue, written only where none is there; implies `emitJsGlue` |
| `optimize` | `rontolisp.optimize` | `default` | [`--optimize`](wasm.md#optimize-tree-shaking): `default`, `size`, `closed` or `off` |
| `startupImage` | `rontolisp.startupImage` | `auto` | [`-Drontolisp.startup-image`](wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed) for this execution, a `noWasi` module or a `component` at `closed`: `auto`, `config`, `all` or `off` (`true` and `false` are also `all` and `off`); the level decides the environment, the arguments, the files and the zone the start-up is answered, and keeps an image depending on the clock where a second run shows it does so only through readings written again as an instance starts (at `all`, any); at `config` and `all` the build warns of a start-up left to the module, with the reason |
| `simd` | `rontolisp.simd` | `false` | [`--simd`](wasm.md#simd-acceleration---simd): v128 kernels |
| `reportLocations` | `rontolisp.reportLocations` | | [`--report-locations`](wasm.md#uncaught-condition-locations---report-locations) |
| `native` | `rontolisp.native` | `false` | [`--native`](native.md): a native executable |
| `nativeTarget` | `rontolisp.nativeTarget` | the host's | [`--native-target`](native.md#flags); needs `native` |
| `nativeCpu` | `rontolisp.nativeCpu` | `baseline` | [`--native-cpu`](native.md#flags); needs `native` |
| `dynamic` | `rontolisp.dynamic` | `false` | [`--dynamic`](dynamic.md) |
| `noPrune` | `rontolisp.noPrune` | `false` | `--no-prune`: keep every definition, reachable or not |
| `warningsAsErrors` | `rontolisp.warningsAsErrors` | `false` | [`--warnings-as-errors`](warnings.md) |
| `javaSourcePath` | | | `--java-source-path`: directories and sources jars searched before the dependencies' sources jars |
| `metadataRepository` | `rontolisp.metadataRepository` | | [`--java-metadata-repository`](../java/index.md#reflection-from-reachability-metadata): the shared repository of GraalVM reachability metadata, read for the dependencies -- a version of `org.graalvm.buildtools:graalvm-reachability-metadata`, resolved from the project's repositories, or a directory or zip of it |
| `javaParameters` | `rontolisp.javaParameters` | what `maven-compiler-plugin` compiles `src/main/java` with | [`--java-parameters`](../java/index.md#parameter-names---java-parameters): parameters keep their names; on where the compiler plugin's `<parameters>` is `true` or `-parameters` is among its `<compilerArgs>`, as Spring Boot's parent POM sets |
| `reflectionReport` | `rontolisp.reflectionReport` | `false` | [`--java-reflection-report`](../java/index.md#reporting-unregistered-reflection---java-reflection-report): a Java program reports each reflection question it asks of a class whose members it does not keep, and each computed name `Class.forName` finds no class for, once each on the standard error where it runs |
| `concurrent` | `rontolisp.concurrent` | where the JVM running Maven may take 6 GiB of heap, or for two compiles by the native binary where the machine has 12 GiB of memory | Whether the `wasm` execution right after this one in the build is compiled while this one compiles: the time of the longer compile, the memory of both, the same outputs. `false` on either execution compiles one after the other |
| `engine` | `rontolisp.engine` | `auto` | What compiles: `embedded`, the plugin's rontolisp in the JVM running Maven; `binary`, the rontolisp native binary of the plugin's version, commit and sources, a process an execution, downloaded once from the version's release and kept under `~/.rontolisp/compiler`; `auto`, the binary where `binary` names one and, on Linux, the one kept, downloaded once a compile of the output has taken ten seconds in the JVM. A download is run only where its SHA-256 is the one the plugin's jar carries. The output is the same bytes, and the JVM compiles wherever there is no such binary |
| `binary` | `rontolisp.binary` | | The native binary to compile with in the place of the release's, used where it answers the plugin's version, commit and sources |
| `binaryReleases` | `rontolisp.binaryReleases` | the project's releases | The URL under which `<version>/rontolisp-<system>-<architecture>` is the binary to download, a repository manager's proxy of the releases included: the file is checked against the plugin's digest wherever it comes from |
| `skip` | `rontolisp.skip` | `false` | Skips the goal |

### `process-aot`

A Spring application's main class, a configuration (`@Configuration`, `@ComponentScan`), is
registered on a `GenericApplicationContext` that Spring Framework's AOT engine refreshes on the
JDK running Maven, in a JVM of its own on the project's class path, as Spring Boot's
`process-aot` does for a native image. What the scan, the conditions and the bean definitions
decided is written as Java source under `target/spring-aot/main/sources` -- an
`ApplicationContextInitializer` named after the class with `__ApplicationContextInitializer`
and bean definitions made with no reflection -- and the runtime hints as reachability
metadata under `target/spring-aot/main/resources`. The `wasm` goal of the same build reads
both, after `classesDirectory`, and the program starts from them as it would in a native
image ([Component scanning through Spring's AOT
engine](../java/spring-mvc.md#component-scanning-through-springs-aot-engine)). The sources are
compiled into `target/classes` too, where a JDK runs them under `-Dspring.aot.enabled=true`.
The class files the engine writes -- the CGLIB subclass of a proxied `@Configuration` and the
classes its method proxies index -- are copied there beside them, and the `wasm` goal reads a
class no source declares from its class file
([Using a third-party library](../java/index.md#using-a-third-party-library)).
A file the engine writes as it was keeps its time, so a build that changes nothing compiles
nothing again. The engine numbers a `FastClass`'s methods in the order reflection lists them,
which changes from run to run; the goal writes the class with the indexes in the order of the
methods' signatures, so one source gives one class file, one jar and one module.

A Spring Boot application runs Spring Boot's own goal instead, `process-aot` of
`spring-boot-maven-plugin`, which starts the engine through `SpringApplication` and so
evaluates the auto-configuration: where the project's `spring-boot-maven-plugin` has an
execution of it, the `wasm` goal reads the sources it generated (its `generatedSources`,
`target/spring-aot/main/sources`), and the metadata from `classesDirectory`, where that goal
copies it ([A Spring Boot application](../java/spring-mvc.md#a-spring-boot-application)).

| Parameter | User property | Default | |
| --- | --- | --- | --- |
| `mainClass` | `rontolisp.mainClass` | | The binary name of the main class, the context's configuration: the `wasm` goal's |
| `generatedSources` | | `${project.build.directory}/spring-aot/main/sources` | The generated Java sources |
| `generatedResources` | | `${project.build.directory}/spring-aot/main/resources` | The generated reachability metadata |
| `generatedClasses` | | `${project.build.directory}/spring-aot/main/classes` | The generated class files, copied into `classesDirectory` |
| `classesDirectory` | | `${project.build.outputDirectory}` | Where the generated sources are compiled to |
| `skip` | `rontolisp.skip` | `false` | Skips the goal |
