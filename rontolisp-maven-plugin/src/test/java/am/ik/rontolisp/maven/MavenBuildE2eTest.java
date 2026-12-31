package am.ik.rontolisp.maven;

import java.io.BufferedReader;
import java.io.File;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import am.ik.rontolisp.cli.RontoLispCli;
import am.ik.yavi.core.Validator;
import org.apache.catalina.startup.Tomcat;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The half {@link LispSourceSetTest} cannot reach: that a REAL Maven build, with the
 * plugin declared in a pom and nothing else configured, runs the goal early enough for
 * {@code src/main/java} to compile against the classes it writes, and that
 * {@code maven-jar-plugin} then packages the Lisp and Java classes into one jar.
 * <p>
 * The phase binding is the whole point of the test. Maven injects the default lifecycle
 * bindings ahead of a POM-declared plugin, so a goal bound to {@code compile} would run
 * after javac and the Java source would not compile; {@code process-sources} is the only
 * ordering declaration order cannot break, and only a real build can say so. The
 * {@code wasm} goal's legs need {@code wasmtime} on PATH.
 * <p>
 * Opt-in ({@code -Drontolisp.plugin.e2e=true}), because it shells out to Maven and needs
 * this plugin -- and the rontolisp it embeds -- already installed. Every shelled-out
 * build runs on the Maven running this test and the local repository it uses (the
 * module's surefire configuration passes both), never an {@code mvn} found on PATH: a
 * machine's Maven moves on its own schedule, and its default bindings with it.
 *
 * <pre>
 * ./mvnw install -DskipTests
 * ./mvnw -f rontolisp-maven-plugin/pom.xml install -DskipTests
 * ./mvnw -f rontolisp-maven-plugin/pom.xml -Drontolisp.plugin.e2e=true test
 * </pre>
 */
class MavenBuildE2eTest {

	/** Has the goals log what {@code -X} shows of them, and Maven no more than ever. */
	private static final String DEBUG = "-Dorg.slf4j.simpleLogger.log.am.ik.rontolisp.maven=debug";

	/** What the test goal says of its backends where the build names none. */
	private static final String BACKENDS = "(the default; -Drontolisp.backends=component, wasm or jvm runs them compiled)";

	/** Whether the platform is one whose native binary a build has unasked. */
	private static final boolean LINUX = System.getProperty("os.name").startsWith("Linux");

	/** An output's size, as the goals say it. */
	private static final String SIZE = "[\\d,]+ bytes \\([\\d,]+ gzipped\\)";

	/** What a stage of a compile made, a line of the debug log. */
	private static final String MADE = "\\[DEBUG] {5}\\d+ functions in \\d+ bytes optimized \\(after ";

	@TempDir
	Path project;

	@Test
	void aRealBuildCompilesTheLispBeforeTheJavaAndJarsBoth() throws Exception {
		Ready ready = assumeReady();
		writeProject(ready.version(), ready.lifecyclePlugins());
		assertThat(run(this.project, ready.maven("-o", "package")))
			.contains("Compiling 2 Lisp sources of ", "  options: --optimize=default --no-main\n")
			.containsPattern("compiling com/example/Kernels\\.lisp: \\d+\\.\\d s\n")
			.containsPattern("Compiled 1 of 2 Lisp sources to .* in \\d+\\.\\d s\n");

		Path jar = this.project.resolve("target/consumer-1.0.0.jar");
		assertThat(jar).exists();
		// One jar, both languages -- and the handle class the export hands out. The
		// unexported helper is spliced into the kernel, so it is no class of its own.
		assertThat(entries(jar)).contains("com/example/Kernels.class", "app/App.class",
				"am/ik/rontolisp/runtime/RontoFloatArray.class");
		assertThat(entries(jar)).noneMatch(entry -> entry.contains("scale-helpers"));
		assertThat(run(this.project, List.of(javaExecutable().toString(), "-cp", jar.toString(), "app.App")).lines()
			.toList()).containsExactly("12.0", "5.0");

		// And the second build compiles nothing, because nothing is stale; the rove
		// suite of src/test/lisp runs on the interpreter at test, as the test goal runs
		// it, and a failed test fails the build by its name. Two suites are told once how
		// to choose a backend. A suite, or a macro of it, may call a Java class the
		// native
		// binary does not hold: a JVM interprets it, and compiles what the binary
		// refuses.
		Path refusing = nativeBinary("rontolisp-refusing",
				"[ \"$1\" = -v ] || { echo 'error: No such class'; exit 1; }");
		assertThat(run(this.project,
				ready.maven("-o", "-Drontolisp.backends=interpreter,jvm", "-Drontolisp.binary=" + refusing, "package")))
			.contains("Nothing to compile")
			.contains("rontolisp test on the interpreter: src/test/lisp/com/example/scale-test.lisp",
					"  interpreter: rontolisp " + ready.version() + " (")
			.contains("rontolisp test on the JVM: src/test/lisp/com/example/scale-test.lisp",
					"  compiler: the rontolisp native binary " + refusing + ", ", "[INFO] error: No such class\n",
					"[WARNING] compiling in a JVM of its own: " + refusing + " refused the tests\n")
			.contains("All 1 test passed");
		Path test = this.project.resolve("src/test/lisp/com/example/scale-test.lisp");
		Files.copy(test, test.resolveSibling("scale-again-test.lisp"));
		Files.writeString(test, Files.readString(test).replace("6", "7"));
		ProcessResult failed = runAllowingFailure(this.project, ready.maven("-o", "test"));
		assertThat(failed.status()).isNotZero();
		// rove spells the name, with its package since the 2026-12-26 dist.
		assertThat(failed.output()).containsOnlyOnce(BACKENDS)
			.contains("rontolisp test on the interpreter: src/test/lisp/com/example/scale-again-test.lisp")
			.containsPattern("rontolisp test on the interpreter: failed: (?i:(scale-test::)?scale-by-doubles)");
	}

	private void writeProject(String version, Map<String, String> plugins) throws Exception {
		Path kernels = this.project.resolve("src/main/lisp/com/example/Kernels.lisp");
		Files.createDirectories(kernels.getParent());
		Files.writeString(kernels, """
				(load "scale-helpers.lisp")

				(defvar *scale* 2.0)

				(defun scaled-sum (a b)
				  (scale-by *scale* (+ a b)))

				(defun norm2 (x)
				  (sqrt (vec:dot x x)))

				(rontolisp:jvm-export 'scaled-sum :params '(:float :float) :returns :float)
				(rontolisp:jvm-export 'norm2 :params '(:float-vector) :returns :float)
				""");
		// Ordinary Lisp beside the kernels: no export, a name no class could carry, and
		// the build has to be fine with both -- a source set is Lisp, not a pile of
		// exports.
		Files.writeString(this.project.resolve("src/main/lisp/com/example/scale-helpers.lisp"), """
				(defun scale-by (scale x)
				  (* scale x))
				""");
		// A rove suite of the helper, which the test goal runs.
		Path test = this.project.resolve("src/test/lisp/com/example/scale-test.lisp");
		Files.createDirectories(test.getParent());
		Files.writeString(test, """
				(defpackage #:scale-test
				  (:use #:cl #:rove))
				(in-package #:scale-test)

				(load (merge-pathnames "../../../../main/lisp/com/example/scale-helpers.lisp" *load-truename*))

				(deftest scale-by-doubles
				  (ok (= (scale-by 2 3) 6)))
				""");
		Path app = this.project.resolve("src/main/java/app/App.java");
		Files.createDirectories(app.getParent());
		Files.writeString(app, """
				package app;

				import am.ik.rontolisp.runtime.RontoFloatArray;
				import com.example.Kernels;

				public class App {
					public static void main(String[] args) {
						System.out.println(Kernels.scaledSum(2.5, 3.5));
						System.out.println(Kernels.norm2(RontoFloatArray.of(new double[] { 3.0, 4.0 })));
					}
				}
				""");
		// The source-set plugin needs no dependency, source-directory declaration, or
		// jar configuration. Every lifecycle plugin this `package` binds is declared with
		// the version this module's own build pins, so the offline build resolves only
		// what the seeding `install` executed in full. Neither a Maven's default bindings
		// (3.9.16 moved maven-jar-plugin from 3.4.1 to 3.5.0, 3.10.0 to 3.5.1) nor the
		// newest version the local repository holds will do: an online build that only
		// computed a lifecycle -- the failing-build legs below -- leaves a plugin's jar
		// without its dependencies.
		Files.writeString(this.project.resolve("pom.xml"),
				"""
						<project xmlns="http://maven.apache.org/POM/4.0.0">
						  <modelVersion>4.0.0</modelVersion>
						  <groupId>app</groupId>
						  <artifactId>consumer</artifactId>
						  <version>1.0.0</version>
						  <properties>
						    <maven.compiler.release>%d</maven.compiler.release>
						    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
						  </properties>
						  <build>
						    <plugins>
						      <plugin>
						        <groupId>org.apache.maven.plugins</groupId>
						        <artifactId>maven-resources-plugin</artifactId>
						        <version>%s</version>
						      </plugin>
						      <plugin>
						        <groupId>org.apache.maven.plugins</groupId>
						        <artifactId>maven-jar-plugin</artifactId>
						        <version>%s</version>
						      </plugin>
						      <plugin>
						        <groupId>org.apache.maven.plugins</groupId>
						        <artifactId>maven-surefire-plugin</artifactId>
						        <version>%s</version>
						      </plugin>
						      <plugin>
						        <groupId>org.apache.maven.plugins</groupId>
						        <artifactId>maven-compiler-plugin</artifactId>
						        <version>%s</version>
						      </plugin>
						      <plugin>
						        <groupId>am.ik.rontolisp</groupId>
						        <artifactId>rontolisp-maven-plugin</artifactId>
						        <version>%s</version>
						        <executions>
						          <execution>
						            <goals><goal>compile</goal><goal>test</goal></goals>
						          </execution>
						        </executions>
						      </plugin>
						    </plugins>
						  </build>
						</project>
						""".formatted(Runtime.version().feature(), plugins.get("maven-resources-plugin"),
						plugins.get("maven-jar-plugin"), plugins.get("maven-surefire-plugin"),
						plugins.get("maven-compiler-plugin"), version));
	}

	/**
	 * The {@code wasm} goal: {@code src/main/java} -- two packages, a record, a thread, a
	 * record checked with YAVI, a filtered resource of {@code src/main/resources}, a
	 * parameter's name javac keeps under the compiler plugin's {@code <parameters>} --
	 * builds with javac as ever and, at {@code package}, to a Preview 1 module and a
	 * component, each printing what {@code java} prints from javac's classes: the
	 * component's execution, right after the module's, compiled while that one compiles
	 * ({@code concurrent}), or after it where the build says so or the component reads
	 * what the module's execution writes. YAVI is read from the sources jar of the
	 * project's dependency. A changed resource rebuilds. A dependency with no sources jar
	 * is a warning, and a class of it the program names is refused by name at its
	 * position.
	 * <p>
	 * The rontolisp native binary a build names ({@code rontolisp.binary}) compiles in
	 * the place of the JVM, a process an execution, unless the engine is {@code embedded}
	 * -- here the plugin's own rontolisp on this JDK behind the binary's command line:
	 * the module is the bytes the JVM compiles, a refusal is the build's failure in the
	 * same words, and a binary that ends as no compile ends leaves the compile to the
	 * JVM.
	 */
	@Test
	void aJavaProgramBuildsToWasmThatPrintsWhatTheJdkPrints() throws Exception {
		Ready ready = assumeReady();
		String wasmtime = "wasmtime";
		assumeTrue(runAllowingFailure(this.project, List.of(wasmtime, "--version")).status() == 0,
				"wasmtime is not on PATH");
		String yavi = System.getProperty("rontolisp.plugin.e2e.yavi");
		assumeTrue(yavi != null, "rontolisp.plugin.e2e.yavi is unset");
		writeJavaProject(ready.version(), ready.lifecyclePlugins(), yavi);
		Path binary = nativeBinary("rontolisp-on-this-jdk", "");
		Path ended = nativeBinary("rontolisp-ended", "case \"$*\" in *.java*) exit 137 ;; esac");

		// embedded compiles in this JVM whatever binary is named
		assertThat(run(this.project,
				ready.maven("-o", "-Drontolisp.concurrent=true", "-Drontolisp.engine=embedded",
						"-Drontolisp.binary=" + binary, "package")))
			.contains("Compiling app.Main to target/javaapp-1.0.0.wasm\n",
					"  options: --optimize=default --java-parameters\n",
					"  compiler: rontolisp " + ready.version() + " (")
			.contains("Compiling the execution component at the same time")
			// the compile that runs ahead of its turn says its stages while it runs
			.containsPattern("\\[INFO] {3}\\[component] generating WebAssembly( \\.\\.\\.|: )")
			.containsPattern("Compiled app\\.Main to target/javaapp-1\\.0\\.0\\.wasm: " + SIZE + " in \\d")
			.containsPattern("Compiled app\\.Main to target/javaapp-component\\.wasm: " + SIZE + " in \\d")
			.doesNotContain("native binary");

		String expected = run(this.project, List.of(javaExecutable().toString(), "-cp",
				this.project.resolve("target/classes") + File.pathSeparator + jarOf(Validator.class), "app.Main"));
		assertThat(expected).contains("total 1850")
			.contains("shop v1.0.0")
			.contains("The size of \"item\" must be less than or equal to 5. The given size is 9")
			.contains("parameter args");
		assertThat(run(this.project, List.of(wasmtime, "run", "target/javaapp-1.0.0.wasm"))).isEqualTo(expected);
		assertThat(run(this.project, List.of(wasmtime, "run", "target/javaapp-component.wasm"))).isEqualTo(expected);
		assertThat(run(this.project, ready.maven("-o", "package"))).contains("target/javaapp-1.0.0.wasm is up to date")
			.contains("target/javaapp-component.wasm is up to date");

		Files.writeString(this.project.resolve("src/main/resources/app.properties"),
				"name=shop v${project.version}!\n");
		assertThat(run(this.project,
				ready.maven("-o", DEBUG, "-Drontolisp.concurrent=false", "-Drontolisp.binary=" + ended, "package")))
			.doesNotContain("at the same time")
			.contains(
					"[DEBUG] compiling because " + this.project.resolve("target/classes/app.properties") + " changed\n")
			.contains("  the last compile took ")
			.contains("compiling in this JVM: " + ended + " ended with status 137")
			.containsPattern(MADE);
		assertThat(run(this.project, List.of(wasmtime, "run", "target/javaapp-1.0.0.wasm"))).contains("shop v1.0.0!");
		// and an execution whose output the next one reads -- a module in the classes
		// directory, first on the source path -- compiles before it, whatever the build
		// says
		assertThat(run(this.project,
				ready.maven("-o", DEBUG, "-Drontolisp.concurrent=true", "-Drontolisp.binary=" + binary,
						"-Drontolisp.outputFile=" + this.project.resolve("target/classes/shop.wasm"), "package")))
			.doesNotContain("at the same time")
			.contains("  compiler: the rontolisp native binary " + binary + ", ")
			.contains("[DEBUG]   running " + binary + " ")
			.containsPattern("\\[INFO] {3}generating WebAssembly \\.\\.\\.")
			.containsPattern(MADE);
		assertThat(this.project.resolve("target/classes/shop.wasm"))
			.hasSameBinaryContentAs(this.project.resolve("target/javaapp-1.0.0.wasm"));
		assertThat(run(this.project, List.of(wasmtime, "run", "target/classes/shop.wasm"))).contains("shop v1.0.0!");

		Files.writeString(this.project.resolve("src/main/java/app/Main.java"), """
				package app;

				import org.jspecify.annotations.Nullable;

				public class Main {
				    public static void main(String[] args) {
				        @Nullable String name = args.length > 0 ? args[0] : null;
				        System.out.println(name);
				    }
				}
				""");
		ProcessResult refused = runAllowingFailure(this.project,
				ready.maven("-o", "-Drontolisp.binary=" + binary, "package"));
		assertThat(refused.status()).isNotZero();
		assertThat(refused.output()).contains("[WARNING] no sources jar for e2e:annotations:jar:1.0.0")
			.contains("app/Main.java:7:9: cannot find symbol: class Nullable")
			.doesNotContain("compiling in this JVM");
	}

	private void writeJavaProject(String version, Map<String, String> plugins, String yavi) throws Exception {
		Path main = this.project.resolve("src/main/java/app/Main.java");
		Files.createDirectories(main.getParent());
		Files.writeString(main, """
				package app;

				import am.ik.yavi.builder.ValidatorBuilder;
				import am.ik.yavi.core.Validator;
				import app.model.Order;
				import java.lang.reflect.Parameter;
				import java.nio.charset.StandardCharsets;
				import java.util.List;

				public class Main {
				    static final Validator<Order> validator = ValidatorBuilder.<Order>of()
				        .constraint(Order::item, "item", c -> c.notBlank().lessThanOrEqual(5))
				        .build();

				    public static void main(String[] args) throws Exception {
				        System.out.print(new String(Main.class.getResourceAsStream("/app.properties").readAllBytes(),
				            StandardCharsets.UTF_8));
				        List<Order> orders = List.of(new Order("tea", 3, 250), new Order("cake", 2, 400),
				            new Order("chocolate", 1, 300));
				        int[] total = new int[1];
				        Thread worker = new Thread(() -> {
				            for (Order order : orders) {
				                total[0] += order.amount();
				            }
				        });
				        worker.start();
				        worker.join();
				        orders.forEach(System.out::println);
				        System.out.println("total " + total[0]);
				        for (Order order : orders) {
				            validator.validate(order).forEach(violation -> System.out.println(violation.message()));
				        }
				        Parameter first = Main.class.getMethod("main", String[].class).getParameters()[0];
				        System.out.println("parameter " + first.getName());
				    }
				}
				""");
		Path properties = this.project.resolve("src/main/resources/app.properties");
		Files.createDirectories(properties.getParent());
		Files.writeString(properties, "name=shop v${project.version}\n");
		Path order = this.project.resolve("src/main/java/app/model/Order.java");
		Files.createDirectories(order.getParent());
		Files.writeString(order, """
				package app.model;

				public record Order(String item, int quantity, int unitPrice) {
				    public int amount() {
				        return quantity * unitPrice;
				    }
				}
				""");
		// YAVI and its sources jar are in the local repository because this module's own
		// build depends on both. The refusal leg's dependency is jspecify's jar under
		// coordinates no repository has: javac compiles against it, and no machine finds
		// a sources jar for it.
		Files.writeString(this.project.resolve("pom.xml"),
				"""
						<project xmlns="http://maven.apache.org/POM/4.0.0">
						  <modelVersion>4.0.0</modelVersion>
						  <groupId>app</groupId>
						  <artifactId>javaapp</artifactId>
						  <version>1.0.0</version>
						  <properties>
						    <maven.compiler.release>%d</maven.compiler.release>
						    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
						  </properties>
						  <dependencies>
						    <dependency>
						      <groupId>am.ik.yavi</groupId>
						      <artifactId>yavi</artifactId>
						      <version>%s</version>
						    </dependency>
						    <dependency>
						      <groupId>e2e</groupId>
						      <artifactId>annotations</artifactId>
						      <version>1.0.0</version>
						      <scope>system</scope>
						      <systemPath>%s</systemPath>
						    </dependency>
						  </dependencies>
						  <build>
						    <resources>
						      <resource>
						        <directory>src/main/resources</directory>
						        <filtering>true</filtering>
						      </resource>
						    </resources>
						    <plugins>
						      <plugin>
						        <groupId>org.apache.maven.plugins</groupId>
						        <artifactId>maven-resources-plugin</artifactId>
						        <version>%s</version>
						      </plugin>
						      <plugin>
						        <groupId>org.apache.maven.plugins</groupId>
						        <artifactId>maven-jar-plugin</artifactId>
						        <version>%s</version>
						      </plugin>
						      <plugin>
						        <groupId>org.apache.maven.plugins</groupId>
						        <artifactId>maven-surefire-plugin</artifactId>
						        <version>%s</version>
						      </plugin>
						      <plugin>
						        <groupId>org.apache.maven.plugins</groupId>
						        <artifactId>maven-compiler-plugin</artifactId>
						        <version>%s</version>
						        <configuration>
						          <parameters>true</parameters>
						        </configuration>
						      </plugin>
						      <plugin>
						        <groupId>am.ik.rontolisp</groupId>
						        <artifactId>rontolisp-maven-plugin</artifactId>
						        <version>%s</version>
						        <configuration>
						          <mainClass>app.Main</mainClass>
						        </configuration>
						        <executions>
						          <execution>
						            <id>preview1</id>
						            <goals><goal>wasm</goal></goals>
						          </execution>
						          <execution>
						            <id>component</id>
						            <goals><goal>wasm</goal></goals>
						            <configuration>
						              <component>true</component>
						              <outputFile>${project.build.directory}/javaapp-component.wasm</outputFile>
						            </configuration>
						          </execution>
						        </executions>
						      </plugin>
						    </plugins>
						  </build>
						</project>
						""".formatted(Runtime.version().feature(), yavi, jarOf(Nullable.class),
						plugins.get("maven-resources-plugin"), plugins.get("maven-jar-plugin"),
						plugins.get("maven-surefire-plugin"), plugins.get("maven-compiler-plugin"), version));
	}

	/**
	 * The {@code process-aot} goal: a Spring application whose main class is the
	 * configuration, its {@code @ComponentScan} finding a component, gets Spring
	 * Framework's AOT engine at {@code prepare-package}, and the {@code wasm} goal
	 * compiles what the engine generated with the program, which starts from it as a
	 * native image does: the module prints what the jar prints under
	 * {@code -Dspring.aot.enabled=true}, and the jar without the flag scans its classes.
	 * A second build compiles nothing.
	 */
	@Test
	void aSpringProgramBuildsFromWhatTheAotEngineGenerated() throws Exception {
		Ready ready = assumeReady();
		assumeTrue(runAllowingFailure(this.project, List.of("wasmtime", "--version")).status() == 0,
				"wasmtime is not on PATH");
		writeSpringProject(ready.version(), ready.lifecyclePlugins());
		String built = run(this.project, ready.maven("-nsu", "package"));
		// the libraries' statements are counted, and the full list is in the status
		// directory; the program's own warnings come as Maven's [WARNING] lines
		Path libraryWarnings = this.project.resolve("target/rontolisp/springapp-1.0.0.wasm.warnings");
		assertThat(built).contains("Running Spring's AOT engine on app.App\n")
			.containsPattern("Spring's AOT engine generated app\\.App__ApplicationContextInitializer in .*: "
					+ "\\d+ sources, \\d+ resources and \\d+ classes in \\d")
			.contains("[WARNING] warning: ")
			.contains("statements of the libraries the program uses throw where they run")
			.contains("[WARNING] the full list is in target/rontolisp/springapp-1.0.0.wasm.warnings");
		assertThat(libraryWarnings).exists();
		assertThat(Files.readString(libraryWarnings)).contains("reached through");

		assertThat(this.project.resolve("target/spring-aot/main/sources/app/App__ApplicationContextInitializer.java"))
			.exists();
		assertThat(entries(this.project.resolve("target/springapp-1.0.0.jar"))).contains(
				"app/App__ApplicationContextInitializer.class", "app/Greeter__BeanDefinitions.class",
				"app/App$$SpringCGLIB$$0.class");
		String classPath = this.project.resolve("target/classes") + File.pathSeparator
				+ this.project.resolve("target/dependency") + File.separator + "*";
		assertThat(run(this.project, List.of(javaExecutable().toString(), "-cp", classPath, "app.App")))
			.isEqualTo("Hello, Spring! (generated: false, one journal: true)\n");
		String generated = run(this.project,
				List.of(javaExecutable().toString(), "-Dspring.aot.enabled=true", "-cp", classPath, "app.App"));
		assertThat(generated).isEqualTo("Hello, Spring! (generated: true, one journal: true)\n");
		assertThat(run(this.project, List.of("wasmtime", "run", "target/springapp-1.0.0.wasm"))).isEqualTo(generated);
		// the engine numbers the subclass's FastClass in a new order on every run: the
		// goal writes it in one, and the wasm goal reads it so
		Path fastClass = this.project.resolve("target/classes/app/App$$SpringCGLIB$$FastClass$$1.class");
		byte[] first = Files.readAllBytes(fastClass);
		assertThat(run(this.project, ready.maven("-o", "package")))
			.contains("target/springapp-1.0.0.wasm is up to date");
		assertThat(fastClass).hasBinaryContent(first);
	}

	private void writeSpringProject(String version, Map<String, String> plugins) throws Exception {
		Path app = this.project.resolve("src/main/java/app/App.java");
		Files.createDirectories(app.getParent());
		Files.writeString(app, """
				package app;

				import org.springframework.aot.AotDetector;
				import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
				import org.springframework.context.annotation.Bean;
				import org.springframework.context.annotation.ComponentScan;
				import org.springframework.context.annotation.Configuration;
				import org.springframework.context.aot.AotApplicationContextInitializer;
				import org.springframework.context.support.GenericApplicationContext;

				// proxied: the @Bean method called again answers the bean, through the CGLIB
				// subclass the AOT engine writes as class files
				@Configuration
				@ComponentScan
				public class App {
				    @Bean
				    public StringBuilder journal() {
				        return new StringBuilder();
				    }

				    public static void main(String[] args) {
				        GenericApplicationContext context = new GenericApplicationContext();
				        if (AotDetector.useGeneratedArtifacts()) {
				            AotApplicationContextInitializer
				                .forInitializerClasses(App.class.getName() + "__ApplicationContextInitializer")
				                .initialize(context);
				        }
				        else {
				            new AnnotatedBeanDefinitionReader(context).register(App.class);
				        }
				        context.refresh();
				        boolean one = context.getBean(App.class).journal() == context.getBean(StringBuilder.class);
				        System.out.println(context.getBean(Greeter.class).greet("Spring") + " (generated: "
				                + AotDetector.useGeneratedArtifacts() + ", one journal: " + one + ")");
				        context.close();
				    }
				}
				""");
		Files.writeString(app.resolveSibling("Greeter.java"), """
				package app;

				import org.springframework.stereotype.Component;

				@Component
				public class Greeter {
				    public String greet(String name) {
				        return "Hello, " + name + "!";
				    }
				}
				""");
		// Commons Logging's logger, which it finds by a name it computes
		Path metadata = this.project
			.resolve("src/main/resources/META-INF/native-image/app/springapp/reachability-metadata.json");
		Files.createDirectories(metadata.getParent());
		Files.writeString(metadata, """
				{
				  "reflection": [
				    {
				      "type": "org.apache.commons.logging.impl.Jdk14Logger",
				      "methods": [ { "name": "<init>", "parameterTypes": [ "java.lang.String" ] } ]
				    }
				  ]
				}
				""");
		// Spring Framework's version is the checkout's examples'
		Files.writeString(this.project.resolve("pom.xml"),
				"""
						<project xmlns="http://maven.apache.org/POM/4.0.0">
						  <modelVersion>4.0.0</modelVersion>
						  <groupId>app</groupId>
						  <artifactId>springapp</artifactId>
						  <version>1.0.0</version>
						  <properties>
						    <maven.compiler.release>%d</maven.compiler.release>
						    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
						  </properties>
						  <dependencies>
						    <dependency>
						      <groupId>org.springframework</groupId>
						      <artifactId>spring-context</artifactId>
						      <version>7.1.0</version>
						    </dependency>
						  </dependencies>
						  <build>
						    <plugins>
						      <plugin>
						        <groupId>org.apache.maven.plugins</groupId>
						        <artifactId>maven-resources-plugin</artifactId>
						        <version>%s</version>
						      </plugin>
						      <plugin>
						        <groupId>org.apache.maven.plugins</groupId>
						        <artifactId>maven-jar-plugin</artifactId>
						        <version>%s</version>
						      </plugin>
						      <plugin>
						        <groupId>org.apache.maven.plugins</groupId>
						        <artifactId>maven-surefire-plugin</artifactId>
						        <version>%s</version>
						      </plugin>
						      <plugin>
						        <groupId>org.apache.maven.plugins</groupId>
						        <artifactId>maven-compiler-plugin</artifactId>
						        <version>%s</version>
						      </plugin>
						      <plugin>
						        <groupId>org.apache.maven.plugins</groupId>
						        <artifactId>maven-dependency-plugin</artifactId>
						        <version>3.7.0</version>
						        <executions>
						          <execution>
						            <phase>package</phase>
						            <goals><goal>copy-dependencies</goal></goals>
						          </execution>
						        </executions>
						      </plugin>
						      <plugin>
						        <groupId>am.ik.rontolisp</groupId>
						        <artifactId>rontolisp-maven-plugin</artifactId>
						        <version>%s</version>
						        <configuration>
						          <mainClass>app.App</mainClass>
						        </configuration>
						        <executions>
						          <execution>
						            <goals>
						              <goal>process-aot</goal>
						              <goal>wasm</goal>
						            </goals>
						          </execution>
						        </executions>
						      </plugin>
						    </plugins>
						  </build>
						</project>
						""".formatted(Runtime.version().feature(), plugins.get("maven-resources-plugin"),
						plugins.get("maven-jar-plugin"), plugins.get("maven-surefire-plugin"),
						plugins.get("maven-compiler-plugin"), version));
	}

	/**
	 * An example of the checkout, {@code examples/java/guestbook} -- a war on a module of
	 * this repository and a library -- builds with {@code mvn package} as its README
	 * says: a war a servlet container serves and a component {@code wasmtime serve}
	 * serves, answering alike. The module is installed from the checkout first and the
	 * build takes no SNAPSHOT update, so the component is compiled from this checkout's
	 * sources of it, not the last deployed ones.
	 */
	@Test
	void anExampleOfTheCheckoutBuildsToAWarAndAComponentThatAnswerAlike() throws Exception {
		Ready ready = assumeReady();
		assumeTrue(runAllowingFailure(this.project, List.of("wasmtime", "--version")).status() == 0,
				"wasmtime is not on PATH");
		String checkout = System.getProperty("rontolisp.plugin.e2e.checkout");
		assumeTrue(checkout != null, "rontolisp.plugin.e2e.checkout is unset");
		Path module = copyTree(Path.of(checkout, "servlet-httpserver"), this.project.resolve("servlet-httpserver"));
		run(module, ready.maven("-q", "install", "-DskipTests", "-Dmaven.javadoc.skip=true"));
		Path guestbook = copyTree(Path.of(checkout, "examples", "java", "guestbook"),
				this.project.resolve("guestbook"));
		run(guestbook, ready.maven("-q", "-nsu", "-Drontolisp.version=" + ready.version(), "package"));

		Path war = guestbook.resolve("target/guestbook.war");
		assertThat(entries(war)).contains("WEB-INF/classes/guestbook/Guestbook.class")
			.anyMatch(entry -> entry.startsWith("WEB-INF/lib/tiny-json-"))
			.noneMatch(entry -> entry.contains("servlet-httpserver") || entry.contains("servlet-api"));
		String path = "/guestbook/api/entries";
		String onTomcat;
		Tomcat tomcat = new Tomcat();
		Path base = this.project.resolve("tomcat-base");
		Files.createDirectories(base.resolve("webapps"));
		tomcat.setBaseDir(base.toAbsolutePath().toString());
		tomcat.setPort(0);
		tomcat.getConnector();
		// the context path servlet-httpserver serves it under in main
		tomcat.addWebapp("/guestbook", war.toAbsolutePath().toString());
		tomcat.start();
		try {
			onTomcat = get(tomcat.getConnector().getLocalPort(), path);
		}
		finally {
			tomcat.stop();
			tomcat.destroy();
		}
		assertThat(onTomcat).contains("Hello from the guestbook!");
		assertThat(answered(guestbook, wasmtimeServe("target/guestbook.wasm"), path)).isEqualTo(onTomcat);
	}

	/**
	 * A Spring Boot application of the checkout,
	 * {@code examples/java/spring-boot-webmvc}, builds with one {@code mvn package}, as
	 * its README says: Spring Boot's own {@code process-aot} evaluates the
	 * auto-configuration, and the {@code wasm} goal compiles what it generated with the
	 * program -- to a component, which {@code wasmtime serve} serves answering as the jar
	 * does on a JDK, text and the JSON Jackson writes and reads, and to a Cloudflare
	 * Worker's module with its glue and its entry. The starter of this repository it
	 * depends on, and the two modules under it, are installed from the checkout first. A
	 * second build compiles nothing: {@code process-aot} writes every file again, each as
	 * it was. {@code examples/java/spring-boot-runtime-hints}, on the same starter, finds
	 * a class by a name it computes, which its {@code RuntimeHintsRegistrar} declares:
	 * {@code process-aot} writes the registrar's hints as reachability metadata, and the
	 * component finds the classes declared and no other, as the jar does. The tests of
	 * {@code examples/java/spring-boot-test} pass as surefire's do through the
	 * {@code test} goal, which generates their application contexts itself, and with them
	 * a class of further shapes of a test: a nested class, a constructor given beans, a
	 * profile, a property registered where the test runs, the captured output, the
	 * recorded events and a bean Mockito spies on. One that fails fails the build by its
	 * name.
	 */
	@Test
	void aSpringBootApplicationOfTheCheckoutBuildsToAComponentAndAWorkerWithOnePackage() throws Exception {
		Ready ready = assumeReady();
		assumeTrue(runAllowingFailure(this.project, List.of("wasmtime", "--version")).status() == 0,
				"wasmtime is not on PATH");
		String checkout = System.getProperty("rontolisp.plugin.e2e.checkout");
		assumeTrue(checkout != null, "rontolisp.plugin.e2e.checkout is unset");
		for (String module : List.of("servlet-httpserver", "servlet-httpserver-spring-boot",
				"servlet-httpserver-spring-boot-starter-webmvc")) {
			run(copyTree(Path.of(checkout, module), this.project.resolve(module)),
					ready.maven("-q", "install", "-DskipTests", "-Dmaven.javadoc.skip=true"));
		}
		Path application = copyTree(Path.of(checkout, "examples", "java", "spring-boot-webmvc"),
				this.project.resolve("spring-boot-webmvc"));
		List<String> build = ready.maven("-nsu", "-Drontolisp.version=" + ready.version(), "package");
		run(application, build);

		for (String file : List.of("worker.wasm", "worker.js", "index.js")) {
			assertThat(application.resolve("target/worker").resolve(file)).isNotEmptyFile();
		}
		String[] asked = { "/hello/Spring?greeting=Hi", "/greeting/Spring",
				"POST /greeting {\"name\":\"json\",\"message\":\"Hi\"}" };
		String onJdk = answered(application,
				List.of(javaExecutable().toString(), "-jar", "target/spring-boot-webmvc.jar", "--server.port=0"),
				asked);
		assertThat(onJdk).isEqualTo("""
				Hi, Spring!
				{"name":"Spring","message":"Hello, Spring!"}
				{"name":"JSON","message":"Hi"}""");
		assertThat(answered(application, wasmtimeServe("target/spring-boot-webmvc.wasm"), asked)).isEqualTo(onJdk);
		assertThat(run(application, build)).contains("target/spring-boot-webmvc.wasm is up to date")
			.contains("target/worker/worker.wasm is up to date");

		Path hinted = copyTree(Path.of(checkout, "examples", "java", "spring-boot-runtime-hints"),
				this.project.resolve("spring-boot-runtime-hints"));
		run(hinted, build);
		assertThat(hinted.resolve(
				"target/classes/META-INF/native-image/com.example/spring-boot-runtime-hints/reachability-metadata.json"))
			.content()
			.contains("com.example.greeters.English", "com.example.greeters.Japanese");
		String[] greetings = { "/greet/english/Ann", "/greet/japanese/Ann", "/greet/esperanto/Ann" };
		String greeted = answered(hinted,
				List.of(javaExecutable().toString(), "-jar", "target/spring-boot-runtime-hints.jar", "--server.port=0"),
				greetings);
		assertThat(greeted).isEqualTo("""
				Hello, Ann!
				こんにちは、Annさん
				404 no greeter com.example.greeters.Esperanto""");
		assertThat(answered(hinted, wasmtimeServe("target/spring-boot-runtime-hints.wasm"), greetings))
			.isEqualTo(greeted);

		Path tested = copyTree(Path.of(checkout, "examples", "java", "spring-boot-test"),
				this.project.resolve("spring-boot-test"));
		Files.writeString(tested.resolve("src/main/resources/application-shapes.properties"), "hello.name=shapes\n");
		Files.writeString(tested.resolve("src/test/java/com/example/ShapesTests.java"),
				"""
						package com.example;

						import org.junit.jupiter.api.Nested;
						import org.junit.jupiter.api.Test;
						import org.junit.jupiter.api.extension.ExtendWith;
						import org.springframework.beans.factory.annotation.Autowired;
						import org.springframework.beans.factory.annotation.Value;
						import org.springframework.boot.test.context.SpringBootTest;
						import org.springframework.boot.test.system.CapturedOutput;
						import org.springframework.boot.test.system.OutputCaptureExtension;
						import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
						import org.springframework.context.ApplicationEventPublisher;
						import org.springframework.test.context.ActiveProfiles;
						import org.springframework.test.context.DynamicPropertyRegistry;
						import org.springframework.test.context.DynamicPropertySource;
						import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
						import org.springframework.test.context.event.ApplicationEvents;
						import org.springframework.test.context.event.RecordApplicationEvents;
						import org.springframework.test.web.servlet.MockMvc;

						import static org.assertj.core.api.Assertions.assertThat;
						import static org.mockito.Mockito.verify;
						import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
						import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

						@SpringBootTest
						@AutoConfigureMockMvc
						@ActiveProfiles("shapes")
						@RecordApplicationEvents
						@ExtendWith(OutputCaptureExtension.class)
						class ShapesTests {

						    private final MockMvc mockMvc;

						    private final String name;

						    @MockitoSpyBean
						    GreetingController controller;

						    ShapesTests(@Autowired MockMvc mockMvc, @Value("${hello.name}") String name) {
						        this.mockMvc = mockMvc;
						        this.name = name;
						    }

						    @DynamicPropertySource
						    static void greeting(DynamicPropertyRegistry registry) {
						        registry.add("hello.greeting", () -> "Hei");
						    }

						    @Test
						    void recordsAnEvent(@Autowired ApplicationEventPublisher publisher, @Autowired ApplicationEvents events) {
						        publisher.publishEvent(new Greeting("event", "Hei"));
						        assertThat(events.stream(Greeting.class)).containsExactly(new Greeting("event", "Hei"));
						    }

						    @Nested
						    class Asked {

						        @Test
						        void greetsByTheProfilesName(CapturedOutput output) throws Exception {
						            mockMvc.perform(get("/greeting").param("name", name))
						                .andExpect(jsonPath("$.message").value("Hei, shapes!"));
						            verify(controller).greeting("shapes");
						            System.out.println("asked for " + name);
						            assertThat(output).contains("asked for shapes");
						        }

						    }

						}
						""");
		String passed = run(tested, ready.maven("-nsu", "-Drontolisp.version=" + ready.version(), "test"));
		// The reading of Spring's sources is most of the run: the native binary's where
		// there is one, and a build that has none is told what brings it.
		if (LINUX) {
			assertThat(passed).contains("no rontolisp native binary is downloaded yet: ");
		}
		assertThat(passed).contains("  interpreter: rontolisp " + ready.version() + " (")
			.contains("Spring's AOT engine made the application contexts of 4 test classes in ")
			.contains("rontolisp test on the interpreter: 3 files of src/test/java")
			.contains("Tests run: 2, Failures: 0, Errors: 0, Skipped: 0 -- in com.example.ApplicationTests",
					"Tests run: 2, Failures: 0, Errors: 0, Skipped: 0 -- in com.example.GreetingControllerTests",
					"Tests run: 1, Failures: 0, Errors: 0, Skipped: 0 -- in com.example.ShapesTests$Asked",
					"Tests run: 6, Failures: 0, Errors: 0, Skipped: 0\n");
		Path properties = tested.resolve("src/main/resources/application.properties");
		Files.writeString(properties, Files.readString(properties).replace("=Hello", "=Hey"));
		Path binary = nativeBinary("rontolisp-on-this-jdk", "");
		ProcessResult failed = runAllowingFailure(tested, ready.maven("-nsu", "-Drontolisp.version=" + ready.version(),
				"-Dmaven.test.failure.ignore=true", "-Drontolisp.binary=" + binary, "test"));
		assertThat(failed.status()).isNotZero();
		assertThat(failed.output()).contains("  interpreter: the rontolisp native binary " + binary + ", ")
			.contains("rontolisp test on the interpreter: failed: com.example.ApplicationTests.greetsByName -> ");
	}

	/**
	 * An example of the checkout with no main class,
	 * {@code examples/java/rust-calls-java}, builds as its README says: its test calls
	 * the exported method under a JDK and, through the {@code test} goal, on the
	 * interpreter, and the {@code wasm} goal compiles the class {@code @WitExport} marks,
	 * found with no {@code <mainClass>}, to a component exporting the world -- which
	 * answers {@code wasmtime run --invoke} and has no {@code run} to start. The
	 * {@code test} goal runs the test files of the tree as one program on each backend
	 * asked for, fails the build naming a failed test of each, and is skipped with
	 * surefire.
	 */
	@Test
	void anExampleWithNoMainClassBuildsToTheComponentOfItsWorld() throws Exception {
		Ready ready = assumeReady();
		assumeTrue(runAllowingFailure(this.project, List.of("wasmtime", "--version")).status() == 0,
				"wasmtime is not on PATH");
		String checkout = System.getProperty("rontolisp.plugin.e2e.checkout");
		assumeTrue(checkout != null, "rontolisp.plugin.e2e.checkout is unset");
		Path api = copyTree(Path.of(checkout, "rontolisp-java-wit"), this.project.resolve("rontolisp-java-wit"));
		run(api, ready.maven("-q", "install", "-DskipTests", "-Dmaven.javadoc.skip=true"));
		Path example = copyTree(Path.of(checkout, "examples", "java", "rust-calls-java"),
				this.project.resolve("rust-calls-java"));
		String built = run(example, ready.maven("-nsu", "-Drontolisp.version=" + ready.version(), "package"));
		assertThat(built).contains("Tests run: 1, Failures: 0")
			.contains("rontolisp test on the interpreter: 1 file of src/test/java")
			.contains("  files: com/example/vowels/CounterTest.java\n", BACKENDS)
			.contains("  interpreter: rontolisp " + ready.version() + " (")
			.contains("Tests run: 1, Failures: 0, Errors: 0, Skipped: 0 -- in com.example.vowels.CounterTest")
			.contains("Compiled the @WitExport classes of src/main/java to target/rust-calls-java.wasm: ");
		assertThat(run(example,
				List.of("wasmtime", "run", "--invoke", "vowel-count(\"hello world\")", "target/rust-calls-java.wasm")))
			.isEqualTo("3\n");
		assertThat(runAllowingFailure(example, List.of("wasmtime", "run", "target/rust-calls-java.wasm")).status())
			.isNotZero();

		Path other = example.resolve("src/test/java/com/example/other/OtherTest.java");
		Files.createDirectories(other.getParent());
		Files.writeString(other, """
				package com.example.other;

				import com.example.vowels.Counter;
				import org.junit.jupiter.api.Test;

				import static org.assertj.core.api.Assertions.assertThat;

				class OtherTest {

				    @Test
				    void countsTwice() {
				        assertThat(Counter.vowelCount("a")).isEqualTo(2);
				    }

				}
				""");
		String[] failures = { "rontolisp test on the interpreter: failed: com.example.other.OtherTest.countsTwice",
				"rontolisp test on the JVM: failed: com.example.other.OtherTest.countsTwice",
				"rontolisp test on WASM Preview 1: failed: com.example.other.OtherTest.countsTwice",
				"rontolisp test on the WASI 0.3 component: failed: com.example.other.OtherTest.countsTwice" };
		// After a compile of ten seconds in the JVM the goal asks for a binary, on Linux,
		// and there is none: no server is at the address, and the plugin built here
		// carries no digest of one.
		Path records = example.resolve("target/rontolisp");
		Files.writeString(records.resolve("slow.wasm.took"), "10");
		ProcessResult failed = runAllowingFailure(example,
				ready.maven("-nsu", "-Drontolisp.version=" + ready.version(), "-Dmaven.test.failure.ignore=true",
						"-Drontolisp.backends=interpreter,jvm,wasm,component",
						"-Drontolisp.binaryReleases=http://127.0.0.1:1", "test"));
		assertThat(failed.status()).isNotZero();
		assertThat(failed.output())
			.contains("Running com.example.vowels.CounterTest", "Running com.example.other.OtherTest")
			.contains(failures)
			.contains("  compiler: rontolisp " + ready.version() + " (")
			.contains("  compiling the tests to target/rontolisp/test/java/component/tests.wasm\n")
			.containsPattern(
					"compiled the tests to target/rontolisp/test/java/component/tests\\.wasm: " + SIZE + " in \\d")
			.doesNotContain(BACKENDS);
		if (LINUX) {
			assertThat(failed.output()).containsOnlyOnce(": compiling in a JVM of its own\n");
		}
		assertThat(records.resolve("test/java/component/tests.wasm.took")).content().containsOnlyDigits();

		// The same by the native binary, which a build that names it has interpret too;
		// what a signal ends is a JVM's.
		Path binary = nativeBinary("rontolisp-ending-once", "case \"$*\" in */wasm/tests.wasm*) exit 137 ;; esac");
		ProcessResult byTheBinary = runAllowingFailure(example,
				ready.maven("-o", "-Drontolisp.version=" + ready.version(), "-Dmaven.test.failure.ignore=true",
						"-Drontolisp.backends=interpreter,jvm,wasm,component", "-Drontolisp.engine=binary",
						"-Drontolisp.binary=" + binary, "test"));
		assertThat(byTheBinary.status()).isNotZero();
		assertThat(byTheBinary.output()).contains(failures)
			.contains("  interpreter: the rontolisp native binary " + binary + ", ",
					"  compiler: the rontolisp native binary " + binary + ", ")
			.containsOnlyOnce("[WARNING] compiling in a JVM of its own: " + binary
					+ " ended with status 137 and no error of the compile\n");
		assertThat(run(example, ready.maven("-o", "-Drontolisp.version=" + ready.version(), "-DskipTests", "test")))
			.contains("Tests are skipped (rontolisp test)");
	}

	/**
	 * What stands for the rontolisp native binary of the plugin's build: the rontolisp of
	 * this test's class path on this JDK, which takes the options of the binary's own run
	 * ahead of its arguments.
	 * @param first a line of the shell run on the arguments first
	 */
	private Path nativeBinary(String name, String first) throws Exception {
		Path binary = this.project.resolve(name);
		Files.writeString(binary, """
				#!/bin/sh
				options=""
				while [ $# -gt 0 ]; do
				  case "$1" in
				    -X*|-D*) options="$options $1"; shift ;;
				    *) break ;;
				  esac
				done
				%s
				exec "%s" $options -cp "%s" %s "$@"
				""".formatted(first, javaExecutable(), jarOf(RontoLispCli.class), RontoLispCli.class.getName()));
		assertThat(binary.toFile().setExecutable(true)).isTrue();
		return binary;
	}

	/** {@code wasmtime serve} of a component on a free port. */
	private static List<String> wasmtimeServe(String component) {
		return List.of("wasmtime", "serve", "--addr", "127.0.0.1:0", component);
	}

	/**
	 * What a server answers a GET: the command started in a directory, the port read from
	 * the line of its output that says it -- wasmtime's {@code Serving HTTP on}, a Spring
	 * Boot application's {@code started on port} --, and the server stopped once it has
	 * answered.
	 */
	/**
	 * The bodies a served program answers, a line each, the status ahead of one that is
	 * no 200: a request is a path to get, or {@code POST <path> <json>}.
	 */
	private static String answered(Path directory, List<String> command, String... requests) throws Exception {
		Process served = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true).start();
		try {
			BufferedReader output = served.inputReader(StandardCharsets.UTF_8);
			Pattern listening = Pattern
				.compile("Serving HTTP on http://127\\.0\\.0\\.1:(\\d+)/|started on port (\\d+) ");
			Integer port = null;
			for (String line; port == null && (line = output.readLine()) != null;) {
				Matcher serving = listening.matcher(line);
				port = !serving.find() ? null
						: Integer.valueOf((serving.group(1) != null) ? serving.group(1) : serving.group(2));
			}
			assertThat(port).as("the port " + command + " says").isNotNull();
			List<String> bodies = new ArrayList<>();
			for (String request : requests) {
				bodies.add(get(Objects.requireNonNull(port), request));
			}
			return String.join("\n", bodies);
		}
		finally {
			served.destroy();
			served.waitFor();
		}
	}

	private static String get(int port, String request) throws Exception {
		String[] post = request.startsWith("POST ") ? request.substring(5).split(" ", 2) : null;
		HttpRequest.Builder builder = HttpRequest
			.newBuilder(URI.create("http://127.0.0.1:" + port + ((post != null) ? post[0] : request)));
		if (post != null) {
			builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(post[1]));
		}
		HttpResponse<String> response = HttpClient.newHttpClient()
			.send(builder.build(), HttpResponse.BodyHandlers.ofString());
		return (response.statusCode() == 200) ? response.body() : response.statusCode() + " " + response.body();
	}

	/** Copies a directory but its {@code target}, into a new one. */
	private static Path copyTree(Path from, Path to) throws Exception {
		try (Stream<Path> files = Files.walk(from)) {
			for (Path file : files.filter(file -> !from.relativize(file).startsWith("target")).toList()) {
				Path copy = to.resolve(from.relativize(file).toString());
				if (Files.isDirectory(file)) {
					Files.createDirectories(copy);
				}
				else {
					Files.copy(file, copy);
				}
			}
		}
		return to;
	}

	/** The jar a class of this test's class path was loaded from. */
	private static Path jarOf(Class<?> type) throws Exception {
		return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
	}

	/**
	 * The war leg: {@code <packaging>war</packaging>}, a {@code provided}
	 * jakarta.servlet-api and one execution's {@code <servlet>true</servlet>} is a
	 * deployable war with no further configuration -- verified by deploying it,
	 * UNMODIFIED, into an embedded Tomcat and driving it.
	 */
	@Test
	void aWarProjectPackagesAWarThatServesOnTomcat() throws Exception {
		Ready ready = assumeReady();
		writeWarProject(ready.version(), "war", true);
		run(this.project, ready.maven("-q", "package"));

		Path war = this.project.resolve("target/warconsumer-1.0.0.war");
		assertThat(war).exists();
		// No web.xml, no file naming the program class -- only the class files
		// maven-war-plugin copied from target/classes on its own, plus the one-line
		// service declaration this goal wrote there.
		assertThat(entries(war)).contains("WEB-INF/classes/App.class",
				"WEB-INF/classes/am/ik/rontolisp/runtime/RontoHttpServer.class",
				"WEB-INF/classes/am/ik/rontolisp/runtime/RontoHttpServlet.class",
				"WEB-INF/classes/am/ik/rontolisp/runtime/RontoHttpServletInitializer.class",
				"WEB-INF/classes/META-INF/services/jakarta.servlet.ServletContainerInitializer");
		assertThat(entries(war)).noneMatch(entry -> entry.equals("WEB-INF/web.xml"));

		Tomcat tomcat = new Tomcat();
		Path base = Files.createDirectories(this.project.resolve("tomcat-base"));
		Files.createDirectories(base.resolve("webapps"));
		tomcat.setBaseDir(base.toAbsolutePath().toString());
		tomcat.setPort(0);
		tomcat.getConnector();
		tomcat.addWebapp("", war.toAbsolutePath().toString());
		tomcat.start();
		try {
			int port = tomcat.getConnector().getLocalPort();
			HttpResponse<String> response = HttpClient.newHttpClient()
				.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/")).build(),
						HttpResponse.BodyHandlers.ofString());
			assertThat(response.statusCode()).isEqualTo(200);
			assertThat(response.body()).isEqualTo("hello from the war");
		}
		finally {
			tomcat.stop();
			tomcat.destroy();
		}
	}

	@Test
	void aWarPackagingWithoutTheServletFlagFailsNamingWhichIsMissing() throws Exception {
		Ready ready = assumeReady();
		writeWarProject(ready.version(), "war", false);

		ProcessResult result = runAllowingFailure(this.project, ready.maven("package"));
		assertThat(result.status()).isNotZero();
		assertThat(result.output()).contains("rontolisp.servlet").contains("packaging");
	}

	@Test
	void theServletFlagWithoutWarPackagingFailsNamingWhichIsMissing() throws Exception {
		Ready ready = assumeReady();
		writeWarProject(ready.version(), "jar", true);

		ProcessResult result = runAllowingFailure(this.project, ready.maven("package"));
		assertThat(result.status()).isNotZero();
		assertThat(result.output()).contains("rontolisp.servlet").contains("<packaging>war</packaging>");
	}

	private void writeWarProject(String version, String packaging, boolean servlet) throws Exception {
		Path app = this.project.resolve("src/main/lisp/App.lisp");
		Files.createDirectories(app.getParent());
		Files.writeString(app, """
				(defun handle (env)
				  (declare (ignore env))
				  (list 200 '(:content-type "text/plain") (list "hello from the war")))

				(rontolisp:http-handler 'handle)
				""");
		Files.writeString(this.project.resolve("pom.xml"), """
				<project xmlns="http://maven.apache.org/POM/4.0.0">
				  <modelVersion>4.0.0</modelVersion>
				  <groupId>app</groupId>
				  <artifactId>warconsumer</artifactId>
				  <version>1.0.0</version>
				  <packaging>%s</packaging>
				  <properties>
				    <maven.compiler.release>%d</maven.compiler.release>
				    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
				  </properties>
				  <dependencies>
				    <dependency>
				      <groupId>jakarta.servlet</groupId>
				      <artifactId>jakarta.servlet-api</artifactId>
				      <version>6.0.0</version>
				      <scope>provided</scope>
				    </dependency>
				  </dependencies>
				  <build>
				    <plugins>
				      <plugin>
				        <groupId>org.apache.maven.plugins</groupId>
				        <artifactId>maven-war-plugin</artifactId>
				        <version>3.5.1</version>
				        <configuration>
				          <failOnMissingWebXml>false</failOnMissingWebXml>
				        </configuration>
				      </plugin>
				      <plugin>
				        <groupId>am.ik.rontolisp</groupId>
				        <artifactId>rontolisp-maven-plugin</artifactId>
				        <version>%s</version>
				        <executions>
				          <execution>
				            <goals><goal>compile</goal></goals>
				            <configuration>
				              <servlet>%s</servlet>
				            </configuration>
				          </execution>
				        </executions>
				      </plugin>
				    </plugins>
				  </build>
				</project>
				""".formatted(packaging, Runtime.version().feature(), version, servlet));
	}

	private Ready assumeReady() {
		assumeTrue("true".equals(System.getProperty("rontolisp.plugin.e2e")),
				"the Maven build E2E is opt-in (it shells out to Maven): pass -Drontolisp.plugin.e2e=true");
		String version = System.getProperty("rontolisp.plugin.version");
		String mavenHome = System.getProperty("rontolisp.plugin.e2e.maven.home");
		String localRepository = System.getProperty("rontolisp.plugin.e2e.local.repository");
		assumeTrue(version != null && mavenHome != null && localRepository != null,
				"run through this module's pom, whose surefire configuration names the plugin version,"
						+ " the Maven and the local repository");
		Path maven = Path.of(mavenHome, "bin", "mvn");
		assumeTrue(Files.isExecutable(maven), "no Maven executable at " + maven);
		Path installed = Path.of(localRepository, "am", "ik", "rontolisp", "rontolisp-maven-plugin", version,
				"rontolisp-maven-plugin-" + version + ".jar");
		assumeTrue(Files.isRegularFile(installed),
				"the plugin is not in the local repository: run `./mvnw -f rontolisp-maven-plugin/pom.xml install`");
		Map<String, String> lifecyclePlugins = new LinkedHashMap<>();
		for (String artifactId : List.of("maven-resources-plugin", "maven-jar-plugin", "maven-surefire-plugin",
				"maven-compiler-plugin")) {
			String pinned = System.getProperty("rontolisp.plugin.e2e." + artifactId);
			assumeTrue(pinned != null, "rontolisp.plugin.e2e." + artifactId + " is unset");
			lifecyclePlugins.put(artifactId, pinned);
		}
		return new Ready(maven, Path.of(localRepository), version, lifecyclePlugins);
	}

	/**
	 * The Maven running this test, the local repository it uses, this plugin's version,
	 * and the version this module's build pins for each lifecycle plugin the offline
	 * fixture declares, keyed by artifact id.
	 */
	private record Ready(Path mavenExecutable, Path localRepository, String version,
			Map<String, String> lifecyclePlugins) {

		List<String> maven(String... arguments) {
			List<String> command = new ArrayList<>();
			command.add(this.mavenExecutable.toString());
			command.add("-Dmaven.repo.local=" + this.localRepository);
			command.addAll(List.of(arguments));
			return command;
		}

	}

	private record ProcessResult(int status, String output) {
	}

	private static List<String> entries(Path jar) throws Exception {
		try (JarFile file = new JarFile(jar.toFile())) {
			return file.stream().map(JarEntry::getName).toList();
		}
	}

	private static Path javaExecutable() {
		return Path.of(System.getProperty("java.home"), "bin", "java");
	}

	private static String run(Path directory, List<String> command) throws Exception {
		ProcessResult result = runAllowingFailure(directory, command);
		assertThat(result.status()).describedAs("%s exited %d:%n%s", command, result.status(), result.output())
			.isZero();
		return result.output();
	}

	private static ProcessResult runAllowingFailure(Path directory, List<String> command) throws Exception {
		ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true);
		// no build of these compiles with a native binary the machine happens to keep
		builder.environment().put("RONTOLISP_DIST_HOME", directory.resolve("no-rontolisp-home").toString());
		Process process = builder.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		int status = process.waitFor();
		return new ProcessResult(status, output);
	}

}
