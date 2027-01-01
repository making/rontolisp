package am.ik.rontolisp.cli;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.HostGlueEmitter;
import am.ik.rontolisp.eval.DistClient;
import am.ik.rontolisp.testsupport.CliStack;
import am.ik.rontolisp.testsupport.CompiledClasses;
import am.ik.rontolisp.testsupport.SplitPrograms;
import am.ik.rontolisp.testsupport.ThreadStdio;
import am.ik.wasm.UnpackedData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The CLI end to end, in process. The methods run CONCURRENTLY: each owns its
 * {@code @TempDir} and its streams. The ones that take over a process-wide stream --
 * {@code System.err} to read what the CLI reported there, or {@code System.out} -- are
 * {@link RontoLispCliStreamsTest}, a class of its own and so never beside these.
 */
@Execution(ExecutionMode.CONCURRENT)
class RontoLispCliTest {

	/** A group heading of the help, its selector captured. */
	private static final Pattern HELP_HEADING = Pattern
		.compile("^[A-Z].* \\((common|(?:frontend|backend):[a-z-]+)\\)$");

	/** A row of the command-line reference's group table. */
	private static final Pattern GROUP_ROW = Pattern.compile("^\\| `([a-z:-]+)` \\| (.*) \\|$");

	private static final Pattern CODE = Pattern.compile("`([^`]+)`");

	@TempDir
	Path tempDir;

	private String runCli(String input, String... args) {
		ByteArrayInputStream in = new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8));
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		RontoLispCli cli = new RontoLispCli(in, new PrintStream(out));
		cli.run(args);
		return out.toString(StandardCharsets.UTF_8);
	}

	@Test
	void compileOutputCreatesMissingPackageDirectories() throws Exception {
		// -o com/acme/Kernels.class places the class in a package via its path, so the
		// directory is part of the request (it used to be a NoSuchFileException).
		Path program = this.tempDir.resolve("kernels.lisp");
		Files.writeString(program, "(defun norm (x) x)\n");
		Path output = this.tempDir.resolve("com/acme/Kernels.class");
		runCli("", program.toString(), "-o", output.toString());
		assertThat(output).exists();
	}

	@Test
	void anAbsoluteOutputPathEmitsALoadableClass() throws Exception {
		// -o /abs/dir/T2.class cannot mean a package (the leading separator opens the
		// name with an empty segment, which the JVM refuses at load time), so the
		// directory is just a directory and the class is T2 -- what `java -cp dir T2`
		// runs. It used to compile successfully into a class nothing could load.
		Path program = this.tempDir.resolve("prog.lisp");
		Files.writeString(program, "(print (+ 1 2))\n");
		Path output = this.tempDir.resolve("out/T2.class");
		runCli("", program.toString(), "-o", output.toString());
		assertThat(output).exists();
		assertThat(loadClassName(this.tempDir.resolve("out"), "T2")).isEqualTo("T2");
	}

	@Test
	void anAbsoluteOutputPathTakesItsPackageFromClassName() throws Exception {
		// The escape hatch the refusal message names: an absolute path that ends in the
		// package path still emits a packaged class, because --class-name says the
		// package the path cannot. (JvmArtifactOptions.classRoot then roots the output
		// at the package root, so the class loads from there.)
		Path program = this.tempDir.resolve("prog.lisp");
		Files.writeString(program, "(print (+ 1 2))\n");
		Path output = this.tempDir.resolve("classes/com/acme/Kernels.class");
		runCli("", program.toString(), "-o", output.toString(), "--class-name", "com.acme.Kernels");
		assertThat(loadClassName(this.tempDir.resolve("classes"), "com.acme.Kernels")).isEqualTo("com.acme.Kernels");
	}

	/**
	 * Loads the emitted class file by the name it is expected to carry, which is the
	 * check a compiled {@code .class} exists to pass: a name the JVM refuses fails here
	 * with {@code ClassFormatError} exactly as {@code java -cp root Name} would.
	 * @param root the class path root the emitted class file sits under
	 * @param binaryName the name the class is expected to answer to
	 * @return the loaded class's name
	 */
	private String loadClassName(Path root, String binaryName) throws Exception {
		try (URLClassLoader loader = new URLClassLoader(new URL[] { root.toUri().toURL() },
				ClassLoader.getPlatformClassLoader())) {
			return Class.forName(binaryName, false, loader).getName();
		}
	}

	@Test
	void noMainCompilesALibraryClass() throws Exception {
		Path program = this.tempDir.resolve("lib.lisp");
		Files.writeString(program,
				"(defun twice (x) (* x 2))\n" + "(rontolisp:jvm-export 'twice :params '(:s64) :returns :s64)\n");
		Path output = this.tempDir.resolve("Lib.class");
		runCli("", program.toString(), "-o", output.toString(), "--no-main");
		assertThat(output).exists();
	}

	@Test
	void noMainNeedsAClassOutput() throws Exception {
		Path program = this.tempDir.resolve("lib.lisp");
		Files.writeString(program, "(defun twice (x) (* x 2))\n");
		assertThatThrownBy(
				() -> runCli("", program.toString(), "-o", this.tempDir.resolve("lib.wasm").toString(), "--no-main"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--no-main")
			.hasMessageContaining(".class");
		assertThatThrownBy(() -> runCli("", program.toString(), "--no-main"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--no-main");
	}

	/** The library the jar tests below compile: an export of each interesting shape. */
	private Path kernelsLibrary() throws Exception {
		Path program = this.tempDir.resolve("kernels.lisp");
		Files.writeString(program, kernelsLibrarySource());
		return program;
	}

	private static String kernelsLibrarySource() {
		return """
				(defvar *scale* 2.0)
				(defun scaled-sum (a b) (* *scale* (+ a b)))
				(defun norm2 (x) (sqrt (vec:dot x x)))
				(rontolisp:jvm-export 'scaled-sum :params '(:float :float) :returns :float)
				(rontolisp:jvm-export 'norm2 :params '(:float-vector) :returns :float)
				""";
	}

	/**
	 * Runs the jar the way its user will -- {@code java -jar}, so the manifest is what
	 * finds the entry point -- and answers its output.
	 */
	private static String runJar(Path jar) throws Exception {
		Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-jar",
				jar.toString())
			.redirectErrorStream(true)
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).describedAs("java -jar %s said:%n%s", jar, output).isZero();
		return output;
	}

	private static Map<String, byte[]> entries(Path jar) throws Exception {
		Map<String, byte[]> entries = new LinkedHashMap<>();
		try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(jar))) {
			for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				entries.put(entry.getName(), zip.readAllBytes());
			}
		}
		return entries;
	}

	@Test
	void aLibraryJarCarriesTheClassTheHandleRuntimeAndItsOwnCoordinates() throws Exception {
		Path jar = this.tempDir.resolve("acme-kernels-1.0.0.jar");
		runCli("", kernelsLibrary().toString(), "-o", jar.toString(), "--class-name", "com.acme.Kernels",
				"--maven-coordinates", "com.acme:acme-kernels:1.0.0", "--no-main");
		Map<String, byte[]> entries = entries(jar);
		// The handle runtime travels INSIDE the artifact: the .class path writes it
		// beside the output class, and a jar that left it out is a NoClassDefFoundError
		// in the consumer rather than an error at compile time. The complex holder
		// travels for the same reason: norm2 roots through sqrt, which can answer a
		// complex for a negative input (.kb/jvm-complex.md).
		assertThat(entries.keySet()).containsExactly("META-INF/MANIFEST.MF",
				"META-INF/maven/com.acme/acme-kernels/pom.xml", "META-INF/maven/com.acme/acme-kernels/pom.properties",
				"com/acme/Kernels.class", "am/ik/rontolisp/runtime/RontoBoundary.class",
				"am/ik/rontolisp/runtime/RontoComplex.class", "am/ik/rontolisp/runtime/RontoFloatArray$Width.class",
				"am/ik/rontolisp/runtime/RontoFloatArray.class");
		String manifest = new String(entries.get("META-INF/MANIFEST.MF"), StandardCharsets.UTF_8);
		// A library is not a program: nobody should java -jar it, so it carries no
		// Main-Class.
		assertThat(manifest).contains("Manifest-Version: 1.0")
			.contains("Created-By: rontolisp ")
			.doesNotContain("Main-Class");
		// Every jar enables native access for its unnamed module, like rontolisp's own
		// exec jar: an objc:/--blas/--gpu program then runs under java -jar without
		// the JDK's restricted-method warning, and the header is inert otherwise.
		assertThat(manifest).contains("Enable-Native-Access: ALL-UNNAMED");
		assertThat(new String(entries.get("META-INF/maven/com.acme/acme-kernels/pom.xml"), StandardCharsets.UTF_8))
			.contains("<artifactId>acme-kernels</artifactId>");
		assertThat(
				new String(entries.get("META-INF/maven/com.acme/acme-kernels/pom.properties"), StandardCharsets.UTF_8))
			.isEqualTo("groupId=com.acme\nartifactId=acme-kernels\nversion=1.0.0\n");
	}

	@Test
	void aLibraryJarIsSelfContainedOnAClasspathThatCarriesNothingOfRontolisp() throws Exception {
		Path jar = this.tempDir.resolve("kernels.jar");
		runCli("", kernelsLibrary().toString(), "-o", jar.toString(), "--class-name", "com.acme.Kernels", "--no-main");
		// The platform loader as parent, so nothing of rontolisp is visible except what
		// the jar itself carries -- which is the whole claim the artifact makes.
		try (URLClassLoader loader = new URLClassLoader(new URL[] { jar.toUri().toURL() },
				ClassLoader.getPlatformClassLoader())) {
			Class<?> kernels = loader.loadClass("com.acme.Kernels");
			assertThat(kernels.getMethod("scaledSum", double.class, double.class).invoke(null, 2.5, 3.5))
				.isEqualTo(12.0);
			Class<?> handle = loader.loadClass("am.ik.rontolisp.runtime.RontoFloatArray");
			Object x = handle.getMethod("of", double[].class, int[].class)
				.invoke(null, new double[] { 3.0, 4.0 }, new int[0]);
			assertThat(kernels.getMethod("norm2", handle).invoke(null, x)).isEqualTo(5.0);
		}
	}

	@Test
	void aProgramJarKeepsItsMainClassSoJavaJarStillRunsIt() throws Exception {
		Path program = this.tempDir.resolve("prog.lisp");
		Files.writeString(program, "(print (+ 1 2))\n");
		Path jar = this.tempDir.resolve("prog.jar");
		runCli("", program.toString(), "-o", jar.toString(), "--class-name", "com.example.Prog");
		assertThat(new String(entries(jar).get("META-INF/MANIFEST.MF"), StandardCharsets.UTF_8))
			.contains("Main-Class: com.example.Prog");
	}

	// A program too large for one class file is its class plus $PartN classes, and both
	// output shapes carry them: beside a .class (in its package directory), inside a jar
	// that `java -jar` still runs (.kb/jvm-method-size-limits.md).
	@Test
	void aProgramPastOneClassesPoolTravelsWithItsPartsInEveryOutputShape() throws Exception {
		Path program = this.tempDir.resolve("big.lisp");
		Files.writeString(program, SplitPrograms.pastOneClass());
		Path classes = this.tempDir.resolve("classes");
		runCli("", program.toString(), "-o", classes.resolve("com/acme/Big.class").toString(), "--class-name",
				"com.acme.Big");
		assertThat(classes.resolve("com/acme/Big$Part1.class")).exists();
		assertThat(loadClassName(classes, "com.acme.Big$Part1")).isEqualTo("com.acme.Big$Part1");

		Path jar = this.tempDir.resolve("big.jar");
		runCli("", program.toString(), "-o", jar.toString());
		assertThat(entries(jar)).containsKeys("Big.class", "Big$Part1.class");
		assertThat(runJar(jar).strip()).isEqualTo(SplitPrograms.pastOneClassOutput());
	}

	@Test
	void aProgramJarNeedsNoClassNameAndIsExecutable() throws Exception {
		// -o app.jar on its own has to produce something `java -jar` runs: the class a
		// program jar holds is an implementation detail behind the manifest, so there is
		// nothing for the user to name.
		Path program = this.tempDir.resolve("app.lisp");
		Files.writeString(program, "(print (+ 1 2))\n");
		Path jar = this.tempDir.resolve("app.jar");
		runCli("", program.toString(), "-o", jar.toString());
		assertThat(entries(jar)).containsKey("App.class");
		assertThat(new String(entries(jar).get("META-INF/MANIFEST.MF"), StandardCharsets.UTF_8))
			.contains("Main-Class: App");
		assertThat(runJar(jar)).isEqualTo("3\n");
	}

	@Test
	void aServedProgramJarDrainsInFlightRequestsWhenTheProcessIsTerminated() throws Exception {
		// The deployment shape the graceful shutdown exists for: `java -jar app.jar`
		// serving, then SIGTERM from whatever is rolling it. The request the handler is
		// already inside has to come back whole -- before the drain the JVM halted where
		// it stood and the client read a connection reset instead of a response.
		int port = freePort();
		Path program = this.tempDir.resolve("app.lisp");
		Files.writeString(program, """
				(defun handle (env)
				  (cond ((string= (getf env :path-info) "/slow")
				         (format t "slow-begin~%%")
				         (finish-output)
				         (sleep 1)
				         (list 200 '(:content-type "text/plain") (list "slow-done")))
				        (t (list 200 '(:content-type "text/plain") (list "ready")))))

				(rontolisp:http-handler 'handle %d)
				""".formatted(port));
		Path jar = this.tempDir.resolve("app.jar");
		runCli("", program.toString(), "-o", jar.toString());
		Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-jar",
				jar.toString())
			.redirectErrorStream(true)
			.start();
		StringBuilder output = new StringBuilder();
		Thread reader = Thread.ofVirtual().start(() -> readInto(process, output));
		try {
			awaitReady(port, process, output);
			HttpClient client = HttpClient.newHttpClient();
			CompletableFuture<HttpResponse<String>> inFlight = client.sendAsync(
					HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/slow")).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			// The signal must land while the handler is INSIDE the request; the handler
			// says so on stdout before it starts sleeping.
			assertThat(awaitOutput(output, "slow-begin", Duration.ofSeconds(20)))
				.describedAs("the served jar said:%n%s", output)
				.isTrue();
			process.destroy(); // SIGTERM
			HttpResponse<String> response = inFlight.get(30, TimeUnit.SECONDS);
			assertThat(response.statusCode()).isEqualTo(200);
			assertThat(response.body()).isEqualTo("slow-done");
			assertThat(process.waitFor(30, TimeUnit.SECONDS)).describedAs("the terminated jar never exited").isTrue();
		}
		finally {
			process.destroyForcibly();
			reader.join();
		}
	}

	// A free TCP port (bound then released; a tiny race, acceptable for a test).
	private static int freePort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}

	// Drains the spawned jar's merged output into the buffer the test polls.
	private static void readInto(Process process, StringBuilder output) {
		try (BufferedReader lines = new BufferedReader(
				new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
			for (String line = lines.readLine(); line != null; line = lines.readLine()) {
				synchronized (output) {
					output.append(line).append('\n');
				}
			}
		}
		catch (IOException closed) {
			// The process went away mid-read; whatever it said is already in the buffer.
		}
	}

	private static boolean awaitOutput(StringBuilder output, String marker, Duration wait) throws Exception {
		long deadline = System.nanoTime() + wait.toNanos();
		while (System.nanoTime() < deadline) {
			synchronized (output) {
				if (output.indexOf(marker) >= 0) {
					return true;
				}
			}
			Thread.sleep(20);
		}
		return false;
	}

	// Polls the spawned server until it answers, so the test never races its start-up.
	private static void awaitReady(int port, Process process, StringBuilder output) throws Exception {
		HttpClient client = HttpClient.newHttpClient();
		HttpRequest ping = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/ready"))
			.timeout(Duration.ofSeconds(2))
			.GET()
			.build();
		long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
		while (System.nanoTime() < deadline) {
			assertThat(process.isAlive()).describedAs("the served jar died before serving:%n%s", output).isTrue();
			try {
				if (client.send(ping, HttpResponse.BodyHandlers.ofString()).statusCode() == 200) {
					return;
				}
			}
			catch (IOException notYet) {
				Thread.sleep(50);
			}
		}
		throw new AssertionError("the served jar never came up on port " + port + ":%n" + output);
	}

	@Test
	void aProgramJarsClassNameIsItsFileNameInCamelCase() throws Exception {
		// The stem is a FILE name and may hold anything a file name may: a '.' read as a
		// package separator would leave the manifest naming a class the jar does not
		// have.
		Path program = this.tempDir.resolve("app.lisp");
		Files.writeString(program, "(print 1)\n");
		Path jar = this.tempDir.resolve("build/my-app-1.0.0.jar");
		runCli("", program.toString(), "-o", jar.toString());
		assertThat(entries(jar)).containsKey("MyApp100.class");
		assertThat(new String(entries(jar).get("META-INF/MANIFEST.MF"), StandardCharsets.UTF_8))
			.contains("Main-Class: MyApp100");
		// A stem that starts with a digit is still not a class name after capitalizing.
		Path digits = this.tempDir.resolve("2048.jar");
		runCli("", program.toString(), "-o", digits.toString());
		assertThat(entries(digits)).containsKey("_2048.class");
	}

	@Test
	void aLibraryJarStillNeedsAClassNameBecauseItsClassIsItsApi() throws Exception {
		assertThatThrownBy(() -> runCli("", kernelsLibrary().toString(), "-o",
				this.tempDir.resolve("kernels.jar").toString(), "--no-main"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--class-name");
	}

	@Test
	void theClassNameFlagReplacesTheNameTheOutputPathWouldGive() throws Exception {
		// -o names the FILE; --class-name names the class inside it, so a build directory
		// no longer has to be shaped like the package.
		Path output = this.tempDir.resolve("build/K.class");
		runCli("", kernelsLibrary().toString(), "-o", output.toString(), "--class-name", "com.acme.Kernels",
				"--no-main");
		assertThat(Files.readString(output, StandardCharsets.ISO_8859_1)).contains("com/acme/Kernels");
		// The handle runtime has no package path to hang off here, so it lands beside the
		// output file rather than nowhere.
		assertThat(this.tempDir.resolve("build/am/ik/rontolisp/runtime/RontoFloatArray.class")).exists();
	}

	@Test
	void theArtifactFlagsAreRefusedOnAnOutputThatCannotCarryThem() throws Exception {
		Path program = kernelsLibrary();
		Path wasm = this.tempDir.resolve("k.wasm");
		Path classFile = this.tempDir.resolve("K.class");
		Path jar = this.tempDir.resolve("k.jar");
		assertThatThrownBy(
				() -> runCli("", program.toString(), "-o", wasm.toString(), "--class-name", "com.acme.Kernels"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--class-name");
		// A bare .class has no META-INF to carry the pair in.
		assertThatThrownBy(() -> runCli("", program.toString(), "-o", classFile.toString(), "--maven-coordinates",
				"com.acme:kernels:1.0.0"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--maven-coordinates");
		assertThatThrownBy(() -> runCli("", program.toString(), "-o", jar.toString(), "--class-name",
				"com.acme.Kernels", "--no-main", "--emit-pom"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--maven-coordinates");
		assertThatThrownBy(() -> runCli("", program.toString(), "--class-name", "com.acme.Kernels"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("-o");
		assertThatThrownBy(() -> runCli("", program.toString(), "-o", jar.toString(), "--class-name", "9lives"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("not a Java identifier");
	}

	@Test
	void nativeRefusesWhatAWasiCommandModuleCannotBeAndAnOutputNamedForAnotherBackend() throws Exception {
		Path program = this.tempDir.resolve("hello.lisp");
		Files.writeString(program, "(print 1)\n");
		String output = this.tempDir.resolve("hello").toString();
		for (List<String> flags : List.of(List.of("--component"), List.of("--no-wasi"), List.of("--no-gc"),
				List.of("--host-random"), List.of("--host-output"), List.of("--host-fetch"), List.of("--host-sockets"),
				List.of("--host-timer"), List.of("--wasi-logging"), List.of("--host-boundary=envelope"),
				List.of("--reentrant"), List.of("--emit-js-glue"), List.of("--emit-worker-entry"))) {
			List<String> args = new ArrayList<>(List.of(program.toString(), "--native", "-o", output));
			args.addAll(flags);
			assertThatThrownBy(() -> runCli("", args.toArray(String[]::new)))
				.isInstanceOf(UnsupportedOperationException.class)
				.hasMessageStartingWith("--native cannot be combined with " + flags.getFirst().split("=")[0] + ": ");
		}
		for (String extension : List.of(".wasm", ".class", ".jar", ".war")) {
			assertThatThrownBy(() -> runCli("", program.toString(), "--native", "-o", output + extension))
				.isInstanceOf(UnsupportedOperationException.class)
				.hasMessageContaining("names a " + extension + " output");
		}
		assertThatThrownBy(() -> runCli("", program.toString(), "--native"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--native writes a native executable, so it needs -o <file>");
		// Refused before anything is written.
		assertThat(this.tempDir).isDirectoryNotContaining(
				path -> path.getFileName().toString().startsWith("hello") && !path.equals(program));
	}

	@Test
	void nativeTargetAndCpuDescribeANativeOutputAndNameAKnownPlatform() throws Exception {
		Path program = this.tempDir.resolve("hello.lisp");
		Files.writeString(program, "(print 1)\n");
		String output = this.tempDir.resolve("hello").toString();
		for (String flag : List.of("--native-target=linux-aarch64", "--native-cpu=host")) {
			assertThatThrownBy(() -> runCli("", program.toString(), flag, "-o", output + ".wasm"))
				.isInstanceOf(UnsupportedOperationException.class)
				.hasMessage(flag.split("=")[0] + " describes a native executable, so it needs --native -o <file>");
			assertThatThrownBy(() -> runCli("", program.toString(), flag))
				.isInstanceOf(UnsupportedOperationException.class)
				.hasMessageContaining("needs --native -o <file>");
		}
		assertThatThrownBy(
				() -> runCli("", program.toString(), "--native", "--native-target", "windows-x86_64", "-o", output))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessage("--native-target windows-x86_64: expected one of linux-x86_64, linux-aarch64, macos-aarch64,"
					+ " macos-x86_64");
		assertThatThrownBy(() -> runCli("", program.toString(), "--native", "--native-cpu=", "-o", output))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageStartingWith("--native-cpu needs a value");
		assertThat(this.tempDir).isDirectoryNotContaining(
				path -> path.getFileName().toString().startsWith("hello") && !path.equals(program));
	}

	@Test
	void emitPomWritesThePomBesideTheJarAndRefusesToOverwriteAFileItDidNotWrite() throws Exception {
		Path program = kernelsLibrary();
		Path jar = this.tempDir.resolve("kernels-1.0.0.jar");
		Path pom = this.tempDir.resolve("kernels-1.0.0.pom");
		runCli("", program.toString(), "-o", jar.toString(), "--class-name", "com.acme.Kernels", "--maven-coordinates",
				"com.acme:kernels:1.0.0", "--no-main", "--emit-pom");
		assertThat(Files.readString(pom)).contains("<artifactId>kernels</artifactId>");
		// Rewriting our own pom is the ordinary rebuild; a hand-written one is the
		// build's, and the jar is already committed by the time we get here.
		runCli("", program.toString(), "-o", jar.toString(), "--class-name", "com.acme.Kernels", "--maven-coordinates",
				"com.acme:kernels:1.0.0", "--no-main", "--emit-pom");
		Files.writeString(pom, "<project>hand written</project>");
		assertThatThrownBy(() -> runCli("", program.toString(), "-o", jar.toString(), "--class-name",
				"com.acme.Kernels", "--maven-coordinates", "com.acme:kernels:1.0.0", "--no-main", "--emit-pom"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--emit-pom would overwrite");
	}

	@Test
	void twoCheckoutsCompilingOneProgramProduceByteIdenticalClassesAndJars() throws Exception {
		// The jar is emitted output like every other artifact: one fixed entry timestamp
		// and a fixed entry order (.kb/emitted-output-determinism.md). And a class names
		// its source only by its simple name, so the directory a compile was given does
		// not reach its bytes (.kb/source-positions.md Phase 5).
		String source = kernelsLibrarySource();
		String java = """
				public class Fails {
				    public static void main(String[] args) {
				        throw new RuntimeException("boom");
				    }
				}
				""";
		List<byte[]> classes = new ArrayList<>();
		List<byte[]> jars = new ArrayList<>();
		List<byte[]> javaClasses = new ArrayList<>();
		for (String checkout : List.of("checkout-a", "checkout-b")) {
			Path dir = Files.createDirectories(this.tempDir.resolve(checkout));
			Path program = dir.resolve("kernels.lisp");
			Files.writeString(program, source);
			Path classFile = dir.resolve("classes/com/acme/Kernels.class");
			runCli("", program.toString(), "-o", classFile.toString(), "--class-name", "com.acme.Kernels", "--no-main");
			classes.add(Files.readAllBytes(classFile));
			Path jar = dir.resolve("kernels.jar");
			runCli("", program.toString(), "-o", jar.toString(), "--class-name", "com.acme.Kernels",
					"--maven-coordinates", "com.acme:kernels:1.0.0", "--no-main");
			jars.add(Files.readAllBytes(jar));
			Path javaProgram = dir.resolve("Fails.java");
			Files.writeString(javaProgram, java);
			Path javaClass = dir.resolve("out/Fails.class");
			runCli("", javaProgram.toString(), "-o", javaClass.toString());
			javaClasses.add(Files.readAllBytes(javaClass));
		}
		assertThat(classes.get(0)).isEqualTo(classes.get(1));
		assertThat(jars.get(0)).isEqualTo(jars.get(1));
		assertThat(javaClasses.get(0)).isEqualTo(javaClasses.get(1));
	}

	/** The serving program the war tests below compile. */
	private Path servedProgram() throws Exception {
		Path program = this.tempDir.resolve("app.lisp");
		Files.writeString(program, """
				(defun handle (env)
				  (list 200 '(:content-type "text/plain") (list (getf env :path-info))))
				(rontolisp:http-handler 'handle)
				""");
		return program;
	}

	@Test
	void aWarCarriesTheProgramTheRuntimeAndTheOneLineServiceDeclaration() throws Exception {
		Path war = this.tempDir.resolve("app.war");
		runCli("", servedProgram().toString(), "-o", war.toString());
		Map<String, byte[]> entries = entries(war);
		// The class name is derived from the war's stem exactly as a program jar's is.
		assertThat(entries).containsKey("WEB-INF/classes/App.class");
		// The travelling closure plus the servlet transport, all under WEB-INF/classes.
		assertThat(entries).containsKey("WEB-INF/classes/am/ik/rontolisp/runtime/RontoHttpServer.class")
			.containsKey("WEB-INF/classes/am/ik/rontolisp/runtime/RontoHttpServlet.class")
			.containsKey("WEB-INF/classes/am/ik/rontolisp/runtime/RontoHttpServletInitializer.class");
		// The one non-class file: the same line in every war rontolisp ever emits. No
		// web.xml, and nothing naming the program class.
		assertThat(
				new String(entries.get("WEB-INF/classes/META-INF/services/jakarta.servlet.ServletContainerInitializer"),
						StandardCharsets.UTF_8))
			.isEqualTo("am.ik.rontolisp.runtime.RontoHttpServletInitializer\n");
		assertThat(entries).doesNotContainKey("WEB-INF/web.xml");
		// No Main-Class: a war has no entry point. Enable-Native-Access stays (a
		// --blas/--gpu war still wants it; inert otherwise).
		String manifest = new String(entries.get("META-INF/MANIFEST.MF"), StandardCharsets.UTF_8);
		assertThat(manifest).doesNotContain("Main-Class").contains("Enable-Native-Access: ALL-UNNAMED");
	}

	@Test
	void twoCompilesOfOneProgramProduceByteIdenticalWars() throws Exception {
		Path program = servedProgram();
		Path first = this.tempDir.resolve("a.war");
		Path second = this.tempDir.resolve("b.war");
		for (Path war : List.of(first, second)) {
			runCli("", program.toString(), "-o", war.toString(), "--class-name", "com.example.App");
		}
		assertThat(Files.readAllBytes(first)).isEqualTo(Files.readAllBytes(second));
	}

	@Test
	void aWarWithNothingToServeIsRefusedAtCompileTime() throws Exception {
		// There would be nothing for the container to call.
		Path program = this.tempDir.resolve("plain.lisp");
		Files.writeString(program, "(print (+ 1 2))\n");
		assertThatThrownBy(() -> runCli("", program.toString(), "-o", this.tempDir.resolve("app.war").toString()))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("nothing for the container to call");
	}

	@Test
	void noMainIsRefusedByNameOnAWar() throws Exception {
		assertThatThrownBy(() -> runCli("", servedProgram().toString(), "-o",
				this.tempDir.resolve("app.war").toString(), "--no-main"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--no-main")
			.hasMessageContaining(".war");
	}

	@Test
	void aWarIsAMavenArtifactSoTheCoordinatesRideInItsMetaInf() throws Exception {
		Path war = this.tempDir.resolve("app-1.0.0.war");
		runCli("", servedProgram().toString(), "-o", war.toString(), "--class-name", "com.example.App",
				"--maven-coordinates", "com.example:app:1.0.0", "--emit-pom");
		Map<String, byte[]> entries = entries(war);
		assertThat(entries).containsKey("META-INF/maven/com.example/app/pom.xml")
			.containsKey("META-INF/maven/com.example/app/pom.properties");
		assertThat(Files.readString(this.tempDir.resolve("app-1.0.0.pom"))).contains("<artifactId>app</artifactId>");
	}

	@Test
	void clackRontolispBackendOnAWarRegistersWithoutBindingOrJoining() throws Exception {
		// The one-clackup-source contract's war leg (.kb/clack.md), the twin of
		// clackRontolispBackendUnderNoWasiSynthesizesTheReactorExport above: read with
		// #+rontolisp-servlet, the clack-handler-rontolisp shim's run hands the app to
		// the %http-server-start seam and RETURNS -- the container owns the port and the
		// top level has to finish. What the compiled program must NOT contain is the
		// socket leg: no startServer, and no joinServer to block <clinit> forever.
		// quickloading the shim directly (a BUILT-IN system, no network) and calling its
		// run is the clackup shape minus the clack dist.
		Path file = this.tempDir.resolve("app.lisp");
		Files.writeString(file, """
				(ql:quickload "clack-handler-rontolisp")
				(defun app (env) (list 200 (list :content-type "text/plain") (list "ok")))
				(clack.handler.rontolisp:run #'app :port 8080)
				""");
		Path war = this.tempDir.resolve("app.war");
		runCli("", file.toString(), "-o", war.toString());
		String program = new String(entries(war).get("WEB-INF/classes/App.class"), StandardCharsets.ISO_8859_1);
		assertThat(program).doesNotContain("startServer").doesNotContain("joinServer").doesNotContain("stopServer");
		// And it still IS a served program: the slot the servlet dispatches through.
		assertThat(program).contains("_httpHandlerFn");
	}

	@Test
	void replEvaluatesExpression() {
		String output = runCli("(+ 1 2)\n");
		assertThat(output).contains("3");
		// Each input is read with the *features* the inputs before it left, and with the
		// ones --feature declares.
		assertThat(runCli("(progn (pushnew :repl-pushed *features*) t)\n#+repl-pushed :seen #-repl-pushed :unseen\n"))
			.isEqualTo("T\n:SEEN\n");
		assertThat(runCli("#+sbcl :declared #-sbcl :absent\n", "--feature", "sbcl")).isEqualTo(":DECLARED\n");
		// With the readtable too, which says whether a line ends the form.
		assertThat(
				runCli("""
						(set-macro-character #\\] (get-macro-character #\\)))
						(set-macro-character #\\[ (lambda (s c) (declare (ignore c)) (cons 'list (read-delimited-list #\\] s t))))
						[1 "]
						" ; ]
						  (+ 1 1)] :end
						"""))
			.isEqualTo("T\nT\n(1 \"]\n\" 2)\n:END\n");
	}

	@Test
	void replEchoesEveryValueOnItsOwnLine() {
		// As in any CL REPL: (floor 10 3) echoes the quotient AND the remainder.
		assertThat(runCli("(floor 10 3)\n")).isEqualTo("3\n1\n");
		assertThat(runCli("(values 1 2 3)\n")).isEqualTo("1\n2\n3\n");
		assertThat(runCli("(defun f () (values 1 2))\n(f)\n")).isEqualTo("F\n1\n2\n");
		// No values at all echoes nothing, and a single value stays a single line.
		assertThat(runCli("(values)\n")).isEmpty();
		assertThat(runCli("(+ 1 2)\n")).isEqualTo("3\n");
		// Two forms on one line echo twice, as SBCL does reading them one at a time,
		// and each form's own output precedes its own value.
		assertThat(runCli("(values 1 2) (+ 3 4)\n")).isEqualTo("1\n2\n7\n");
		assertThat(runCli("(print 'a) (print 'b)\n")).isEqualTo("A\nA\nB\nB\n");
	}

	@Test
	void aPipedReplWritesNoPromptForEitherLanguage() {
		// A pipe is a script runner: stdout is the values and the program's own output,
		// nothing else -- not a prompt per form, and not one per blank or comment line.
		assertThat(runCli("\n; a comment\n(* 5 5)\n\n")).isEqualTo("25\n");
		assertThat(runCli("\n; a comment\n(* 5 5)\n\n", "--source-language", "scheme")).isEqualTo("25\n");
	}

	@Test
	void theSchemeReplDefinesRedefinesAssignsAndCallsAcrossPrompts() throws Exception {
		// One form per prompt, so no lowering ever sees two of them together -- and the
		// answers are the ones the same text gives as a file.
		String program = """
				(define (f x) (* x 2))
				(f 2)
				(set! f car)
				(f '(1 2))
				(define g 1)
				(define (g) 5)
				(g)
				(define (h x) (+ x 1))
				(map h '(1 2))
				(define (ev? n) (if (= n 0) #t (od? (- n 1))))
				(define (od? n) (if (= n 0) #f (ev? (- n 1))))
				(ev? 10)
				(set! od? (lambda (n) 'assigned))
				(ev? 10)
				(define (count i) (if (= i 0) 'done (count (- i 1))))
				(count 1000000)
				""";
		String answers = "4\n1\n5\n(2 3)\n#t\nassigned\ndone\n";
		assertThat(runCli(program, "--source-language", "scheme")).isEqualTo(answers);
		StringBuilder echoes = new StringBuilder();
		for (String line : program.lines().toList()) {
			echoes.append(
					line.startsWith("(define") || line.startsWith("(set!") ? line : "(write " + line + ") (newline)")
				.append('\n');
		}
		Path file = this.tempDir.resolve("transcript.scm");
		Files.writeString(file, echoes.toString());
		assertThat(runCli("", file.toString())).isEqualTo(answers);
	}

	@Test
	void theSchemeReplEchoesThroughTheSchemePrinter() {
		assertThat(runCli("(list #t #f '() 'Sym \"s\" #\\a 1.5)\n", "--source-language", "scheme"))
			.isEqualTo("(#t #f () Sym \"s\" #\\a 1.5)\n");
		// One value per line; no value, a definition and an effect echo nothing, and an
		// effect's own output still ends its line.
		assertThat(runCli("(values 1 'a)\n(values)\n(display \"hi\")\n(newline)\n", "--source-language", "scheme"))
			.isEqualTo("1\na\nhi\n\n");
		assertThat(runCli("(define-record-type point (make-point x) point? (x point-x))\n(point? (make-point 1))\n"
				+ "(point-x (make-point 7))\n", "--source-language", "scheme"))
			.isEqualTo("#t\n7\n");
		// An argument's extra values are not the call's: each form echoes one value.
		assertThat(runCli("(+ 1 (values 5 6))\n(car (list (values 5 6)))\n(define (two) (values 1 2))\n(list (two))\n",
				"--source-language", "scheme"))
			.isEqualTo("6\n5\n(1)\n");
	}

	@Test
	void theSchemeReplRunsATopLevelBeginAsOneStep() {
		// A top-level begin must still splice (its definitions need to land at the top
		// level), but the splicing must answer as ONE step: SchemeLowering#interact used
		// to return one SchemeTopLevel per spliced form, so ReplBuffer's per-step
		// fresh-line put each on its own line ("3", "4", "5") instead of running the
		// effects together and echoing only the last value -- as the Common Lisp REPL
		// does for (progn (princ 1) (princ 2)): "12" then "2".
		assertThat(runCli("(begin (display 3) (display 4) 5)\n", "--source-language", "scheme")).isEqualTo("34\n5\n");
		// A macro whose template is a begin of effects splices the same way, from
		// expansion instead of a typed begin.
		assertThat(
				runCli("(define-syntax two-effects (syntax-rules () ((_ a b v) (begin (display a) (display b) v))))\n"
						+ "(two-effects 3 4 5)\n", "--source-language", "scheme"))
			.isEqualTo("34\n5\n");
	}

	@Test
	void theSchemeReplEchoesNothingForTheUnspecifiedValue() {
		// What an effect answers is ONE object, not the value its Common Lisp half
		// happened to return ("a" from display, () from a one-armed if) -- and the echo
		// skips it however the procedure producing it was written.
		String input = """
				(if #f #f)
				(define (g) (display "a"))
				(g)
				(define (print-rat x) (display x) (newline))
				(print-rat 1/2)
				(define v 0)
				(set! v 1)
				(for-each display '(1 2))
				(when #f 1)
				(cond (#f 1))
				(case 1 ((2) 3))
				(vector-set! (make-vector 1) 0 v)
				(list (if #f #f))
				(length (list (if #f #f)))
				(if (if #f #f) 'true 'false)
				""";
		assertThat(runCli(input, "--source-language", "scheme")).isEqualTo("a\n1/2\n12\n(#!unspecific)\n1\ntrue\n");
	}

	@Test
	void theSchemeReplContinuesAnIncompleteDatumByTheSchemeReadersRules() {
		// A Common Lisp paren count would stop early on #\( and never on a #| comment.
		String input = "(list #\\(\n 1)\n#| (\n |# 2\n#;(a\n b) 3\n\"a\n(\"\n";
		assertThat(runCli(input, "--source-language", "scheme")).isEqualTo("(#\\( 1)\n2\n3\n\"a\\n(\"\n");
	}

	@Test
	void replWithSimdInterceptsVecKernels() {
		// The installed Vector API kernel prints #<function VEC:DOT> -- and so does the
		// vec.lisp defun it replaces, since defuns carry names now. The REPL text can no
		// longer tell the pair apart; VecSimdTest's type guards (LispFunction vs
		// LispLambda) hold the interception line. The surefire JVM has
		// jdk.incubator.vector on the module path, so VecSimd.available() is true here.
		String output = runCli("(vec:dot #d(1.0) #d(1.0)) #'vec:dot\n", "--simd");
		assertThat(output).contains("#<function VEC:DOT>");
	}

	@Test
	void replPrintsTheLinalgProductByNameWhetherOrNotTheMachineHasATunedLibrary() {
		// Whether a tuned CBLAS exists is a property of the MACHINE, and the printed
		// value may not depend on it: the library kernel and the linalg.lisp defun it
		// replaces answer the same #<function LINALG:DOT> now that defuns carry names.
		// Which of the two is installed is pinned in-process by LinalgBlasTest's type
		// guards (LispFunction vs LispLambda), not by the REPL text.
		String output = runCli("(linalg:zeros 1) #'linalg:dot\n", "--blas");
		assertThat(output).contains("#<function LINALG:DOT>");
	}

	@Test
	void replPrintsTheLinalgProductByNameWhetherOrNotTheMachineHasADevice() {
		// The same machine-independence --gpu installs buys for the REPL text: with a
		// device the defun is replaced by the interceptor, without one the REPL says so
		// on stderr and keeps the defun, and both print #<function LINALG:DOT>. The
		// interception itself is pinned by LinalgGpuTest's type guards.
		String output = runCli("(linalg:zeros 1) #'linalg:dot\n", "--gpu");
		assertThat(output).contains("#<function LINALG:DOT>");
	}

	@Test
	void replWithParallelKeepsTheSimdNativesAndRefusesToRunWithoutThem() {
		// --parallel modifies the --simd natives (vec:matvec stays the native function,
		// now splitting its rows) and intercepts nothing of its own, so without --simd it
		// is the dead flag CliOptionsTest is about -- a hard error, not a silent no-op.
		String output = runCli("(vec:zeros 1) #'vec:matvec\n", "--simd", "--parallel");
		assertThat(output).contains("#<function VEC:MATVEC>");
		assertThatThrownBy(() -> runCli("(vec:zeros 1) #'vec:matvec\n", "--parallel"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--parallel splits the --simd kernels across threads, so it needs --simd");
	}

	/**
	 * The surefire JVM always has {@code jdk.incubator.vector} on its module path (the
	 * {@code --add-modules} argLine), so {@code runCli} above can never reproduce the
	 * module-absent interpreter path; only a FRESH child JVM launched without that flag
	 * can. Mirrors {@code JvmSimdModuleFallbackTest}'s subprocess technique, one layer up
	 * (the interpreter's own process instead of a class it defines in-process).
	 */
	private static Process runWithoutTheIncubatorModule(String... args) throws Exception {
		String java = ProcessHandle.current().info().command().orElse("java");
		List<String> command = new java.util.ArrayList<>(
				List.of(java, "-cp", System.getProperty("java.class.path"), "am.ik.rontolisp.cli.RontoLispCli"));
		command.addAll(List.of(args));
		return new ProcessBuilder(command).start();
	}

	@Test
	void interpreterSimdParallelIsAHardErrorWithoutTheIncubatorModule() throws Exception {
		// On a JVM without jdk.incubator.vector, --simd --parallel used to
		// degrade to the SCALAR vec:/linalg: kernels split across threads -- a ~100x
		// slowdown that reads as a hang under a long program's own output, with only a
		// one-line warning (easily scrolled off) as the tell. --parallel is asked for
		// only by someone about to run something large, and unlike a compiled .class
		// (which may run on a different machine later, so JvmSimdModuleFallbackTest
		// keeps it degrading there), the interpreter knows RIGHT NOW whether the module
		// is there -- so it refuses instead.
		Path program = this.tempDir.resolve("prog.lisp");
		Files.writeString(program, "(print (vec:matvec #d((1 2) (3 4)) #d(5 6)))\n");
		Process process = runWithoutTheIncubatorModule(program.toString(), "--simd", "--parallel");
		String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		String err = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).as("stdout:%n%s%nstderr:%n%s", out, err).isEqualTo(1);
		assertThat(out).isEmpty();
		assertThat(err).contains("error:")
			.contains("--parallel")
			.contains("jdk.incubator.vector")
			.contains("--add-modules jdk.incubator.vector");
	}

	@Test
	void interpreterSimdAloneStillDegradesWithoutTheIncubatorModule() throws Exception {
		// The counterpart to the hard error above: plain --simd (no --parallel) keeps
		// degrading to the scalar kernels with a warning -- the same shape --blas/--gpu
		// give with no library/device, and the same the compiled .class output gives
		// (JvmSimdModuleFallbackTest). Only --parallel raises the stakes enough to
		// refuse outright.
		Path program = this.tempDir.resolve("prog.lisp");
		Files.writeString(program, "(print (vec:matvec #d((1 2) (3 4)) #d(5 6)))\n");
		Process process = runWithoutTheIncubatorModule(program.toString(), "--simd");
		String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		String err = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).as("stdout:%n%s%nstderr:%n%s", out, err).isZero();
		assertThat(out.trim()).isEqualTo("#d(17.0 39.0)");
		assertThat(err).contains("rontolisp: warning: --simd:").contains("jdk.incubator.vector");
	}

	@Test
	void parallelOnAWasmOutputIsAHardErrorWhileTheClassOutputBindsTheParallelEntries() throws Exception {
		// WASM has no threads, so a .wasm build could only ignore the flag; the JVM class
		// output binds the matrix products to the bridge entries that split their rows.
		Path file = tempDir.resolve("prog.lisp");
		Files.writeString(file, "(print (vec:matvec #d((1 2) (3 4)) #d(5 6)))\n");
		assertThatThrownBy(
				() -> runCli("", file.toString(), "-o", tempDir.resolve("p.wasm").toString(), "--simd", "--parallel"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--parallel reaches the interpreter and the JVM class output only");
		assertThatThrownBy(() -> runCli("", file.toString(), "-o", tempDir.resolve("P.class").toString(), "--parallel"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("needs --simd");
		Path classFile = tempDir.resolve("P.class");
		runCli("", file.toString(), "-o", classFile.toString(), "--simd", "--parallel");
		assertThat(Files.readString(classFile, java.nio.charset.StandardCharsets.ISO_8859_1))
			.contains("simdMatvecParallel");
	}

	@Test
	void gpuOnAWasmOutputIsAHardErrorWhileTheClassOutputEmbedsTheBridge() throws Exception {
		// WASM has no foreign function API, so a .wasm build could only IGNORE the flag
		// -- and silently running unaccelerated is exactly what an acceleration flag
		// exists to make visible. The JVM class output HAS one: it carries the whole
		// device binding into the emitted class instead.
		Path file = tempDir.resolve("prog.lisp");
		// A program that reaches the matrix product: the bridge is embedded only for one
		// that does, exactly as --blas's and --simd's are.
		Files.writeString(file, "(print (linalg:matmul (linalg:eye 2) (linalg:eye 2)))\n");
		assertThatThrownBy(() -> runCli("", file.toString(), "-o", tempDir.resolve("p.wasm").toString(), "--gpu"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--gpu reaches the interpreter and the JVM class output only");
		Path classFile = tempDir.resolve("P.class");
		runCli("", file.toString(), "-o", classFile.toString(), "--gpu");
		// The bridge's own name is an ordinary class constant and the PTX kernels are
		// there verbatim; the bridge and the CUDA binding it calls are class files of
		// their own beside the class.
		assertThat(Files.readString(classFile, java.nio.charset.StandardCharsets.ISO_8859_1)).contains("P$GpuBridge")
			.contains(".visible .entry gemm_f64");
		assertThat(tempDir.resolve("P$GpuBridge.class")).exists();
		assertThat(tempDir.resolve("P$GpuGpu.class")).exists();
	}

	@Test
	void replPrintsVecDotByNameWithoutSimdToo() {
		// Without --simd the defun stays scalar -- and still prints #<function VEC:DOT>,
		// the same text the lane kernel answers with. The flag may not move the printed
		// name; whether the kernel is installed is pinned by VecSimdTest's type guards.
		String output = runCli("(vec:dot #d(1.0) #d(1.0)) #'vec:dot\n");
		assertThat(output).contains("#<function VEC:DOT>");
	}

	@Test
	void interpretFile() throws Exception {
		Path file = tempDir.resolve("test.lisp");
		Files.writeString(file, "(print (+ 1 2))");
		String output = runCli("", file.toString());
		assertThat(output).contains("3");
	}

	@Test
	void evaluateInlineProgram() {
		// -e runs like a file, not like the REPL: nothing is echoed, so the only output
		// is what the program prints.
		assertThat(runCli("", "-e", "(print (+ 1 2))")).isEqualTo("3\n");
		assertThat(runCli("", "--eval", "(print (+ 1 2))")).isEqualTo("3\n");
		assertThat(runCli("", "-e", "(+ 1 2)")).isEmpty();
	}

	@Test
	void inlineProgramsShareOneEnvironmentInOrder() {
		// Every -e/--eval appends to the same program, so a definition in one is visible
		// to the next.
		assertThat(runCli("", "-e", "(defun f (x) (* x x))", "--eval", "(print (f 5))")).isEqualTo("25\n");
	}

	@Test
	void aProgramTheModeCannotTakeIsAClearError() throws Exception {
		Path file = tempDir.resolve("test.lisp");
		Files.writeString(file, "(print 1)");
		assertThatThrownBy(() -> runCli("", file.toString(), "-e", "(print 2)"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("-e/--eval cannot be combined with the input file");
		// --nrepl serves a Clojure REPL: refused before anything listens
		assertThatThrownBy(() -> runCli("", "--nrepl", file.toString())).isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("--nrepl serves a Clojure REPL over nREPL: it takes no program");
		assertThatThrownBy(() -> runCli("", "--nrepl", "--source-language", "scheme"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("--nrepl serves Clojure: --source-language scheme");
		assertThatThrownBy(() -> runCli("", "--nrepl=70000")).isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("--nrepl=PORT expects a port between 0 and 65535, not '70000'");
		// --swank serves a Common Lisp REPL, likewise
		assertThatThrownBy(() -> runCli("", "--swank", file.toString())).isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("--swank serves a Common Lisp REPL over SWANK: it takes no program");
		assertThatThrownBy(() -> runCli("", "--swank", "--source-language", "clojure"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("--swank serves Common Lisp: --source-language clojure");
		assertThatThrownBy(() -> runCli("", "--swank=x")).isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("--swank=PORT expects a port between 0 and 65535, not 'x'");
		assertThatThrownBy(() -> runCli("", "--nrepl", "--swank")).isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("--nrepl and --swank cannot be combined");
	}

	@Test
	void compileInlineProgramToClassFile() throws Exception {
		// The inline program is the same program a file holds, so -o compiles it.
		Path classFile = tempDir.resolve("Inline.class");
		runCli("", "-e", "(print (+ 1 2))", "-o", classFile.toString());
		assertThat(Files.readAllBytes(classFile)).startsWith((byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE);
	}

	@Test
	void compileToClassFile() throws Exception {
		Path file = tempDir.resolve("test.lisp");
		Files.writeString(file, "(print (+ 1 2))");
		Path classFile = tempDir.resolve("Test.class");
		runCli("", file.toString(), "-o", classFile.toString());
		assertThat(Files.exists(classFile)).isTrue();
		byte[] bytes = Files.readAllBytes(classFile);
		// Check class file magic number
		assertThat(bytes[0]).isEqualTo((byte) 0xCA);
		assertThat(bytes[1]).isEqualTo((byte) 0xFE);
		assertThat(bytes[2]).isEqualTo((byte) 0xBA);
		assertThat(bytes[3]).isEqualTo((byte) 0xBE);
	}

	@Test
	void compileToWasmFile() throws Exception {
		Path file = tempDir.resolve("test.lisp");
		Files.writeString(file, "(print (+ 1 2))");
		Path wasmFile = tempDir.resolve("test.wasm");
		runCli("", file.toString(), "-o", wasmFile.toString());
		assertThat(Files.exists(wasmFile)).isTrue();
		byte[] bytes = Files.readAllBytes(wasmFile);
		// Check WASM magic number
		assertThat(bytes[0]).isEqualTo((byte) 0x00);
		assertThat(bytes[1]).isEqualTo((byte) 'a');
		assertThat(bytes[2]).isEqualTo((byte) 's');
		assertThat(bytes[3]).isEqualTo((byte) 'm');
	}

	@Test
	void clackRontolispBackendUnderNoWasiSynthesizesTheReactorExport() throws Exception {
		// The one-clackup-source contract (.kb/clack.md): under --no-wasi the
		// clack-handler-rontolisp shim is read with #+rontolisp-reactor, its run
		// carries the %http-reactor marker instead of the http-handler directive, and
		// the compiler answers with the synthesized handle-request export over the
		// shared http-reactor.lisp dispatcher. quickloading the shim directly (a
		// BUILT-IN system, no network) and calling its run is the clackup shape
		// minus the clack dist.
		Path file = tempDir.resolve("worker.lisp");
		Files.writeString(file, """
				(ql:quickload "clack-handler-rontolisp")
				(defun app (env) (list 200 (list :content-type "text/plain") (list "ok")))
				(clack.handler.rontolisp:run #'app :port 8080)
				""");
		Path wasmFile = tempDir.resolve("worker.wasm");
		runCli("", file.toString(), "-o", wasmFile.toString(), "--no-wasi");
		String bytes = new String(Files.readAllBytes(wasmFile), StandardCharsets.ISO_8859_1);
		// The export section carries the name; the marker string itself is consumed.
		assertThat(bytes).contains("handle-request");
	}

	@Test
	void httpHandlerDirectiveUnderNoWasiLowersToTheReactorExport() throws Exception {
		// A reactor owns no socket, so the directive means the host-driven transport
		// there: the same handle-request export + JSON envelope clack:clackup takes.
		// The handler is an async-defun (the fetch-capable shape) -- the transport
		// resolves its future at the boundary.
		Path file = tempDir.resolve("app.lisp");
		Files.writeString(file, """
				(rontolisp:async-defun handle (env)
				  (list 200 (list :content-type "text/plain") (list "ok")))
				(rontolisp:http-handler 'handle 8080)
				""");
		Path wasmFile = tempDir.resolve("app.wasm");
		runCli("", file.toString(), "-o", wasmFile.toString(), "--no-wasi");
		String bytes = new String(Files.readAllBytes(wasmFile), StandardCharsets.ISO_8859_1);
		assertThat(bytes).contains("handle-request");
	}

	@Test
	void hostFetchOutputAndLoggingGuardsNameTheBackendConflicts() throws Exception {
		Path file = tempDir.resolve("f.lisp");
		Files.writeString(file, "(print 1)");
		// a wasm-only flag beside any JVM output is refused by name, not ignored
		for (String flag : List.of("--host-fetch", "--host-output", "--component", "--no-wasi", "--no-gc")) {
			for (String jvm : List.of("f.class", "f.jar", "f.war")) {
				assertThatThrownBy(() -> runCli("", file.toString(), "-o", tempDir.resolve(jvm).toString(), flag))
					.hasMessageContaining(flag + " requires a .wasm output");
			}
		}
		for (String flag : List.of("--host-fetch", "--host-output")) {
			assertThatThrownBy(() -> runCli("", file.toString(), "-o", tempDir.resolve("f.wasm").toString(),
					"--no-wasi", "--no-gc", flag))
				.hasMessageContaining(flag + " cannot be combined with --no-gc");
		}
		// --host-sockets: a --no-wasi core module's imports, nothing else
		for (List<String> target : List.of(List.of("-o", tempDir.resolve("f.class").toString()),
				List.of("-o", tempDir.resolve("f.wasm").toString()),
				List.of("-o", tempDir.resolve("f.wasm").toString(), "--component"),
				List.of("-o", tempDir.resolve("f.wasm").toString(), "--no-wasi", "--component"),
				List.of("-o", tempDir.resolve("f.wasm").toString(), "--no-wasi", "--no-gc"))) {
			List<String> args = new ArrayList<>(List.of(file.toString(), "--host-sockets"));
			args.addAll(target);
			assertThatThrownBy(() -> runCli("", args.toArray(String[]::new)))
				.hasMessageContaining("--host-sockets requires --no-wasi and a .wasm output");
		}
		// --wasi-logging: a component's import or a --no-wasi module's, nothing else
		for (List<String> output : List.of(List.of("-o", tempDir.resolve("f.class").toString()),
				List.of("-o", tempDir.resolve("f.wasm").toString()))) {
			List<String> args = new ArrayList<>(List.of(file.toString(), "--wasi-logging"));
			args.addAll(output);
			assertThatThrownBy(() -> runCli("", args.toArray(String[]::new)))
				.hasMessageContaining("--wasi-logging requires --component or --no-wasi and a .wasm output");
		}
		assertThatThrownBy(() -> runCli("", file.toString(), "-o", tempDir.resolve("f.wasm").toString(), "--component",
				"--no-gc", "--wasi-logging"))
			.hasMessageContaining("--wasi-logging cannot be combined with --no-gc");
		assertThatThrownBy(() -> runCli("", file.toString(), "--wasi-logging"))
			.hasMessageContaining("--wasi-logging imports wasi:logging, so it needs -o");
		// --host-timer: the --no-wasi wasm-GC core module's imports, and no --reentrant
		for (List<String> shape : List.of(List.of("-o", tempDir.resolve("f.class").toString(), "--no-wasi"),
				List.of("-o", tempDir.resolve("f.wasm").toString()),
				List.of("-o", tempDir.resolve("f.wasm").toString(), "--no-wasi", "--component"),
				List.of("-o", tempDir.resolve("f.wasm").toString(), "--no-wasi", "--no-gc"))) {
			List<String> args = new ArrayList<>(List.of(file.toString(), "--host-timer"));
			args.addAll(shape);
			assertThatThrownBy(() -> runCli("", args.toArray(String[]::new)))
				.hasMessageContaining("--host-timer requires --no-wasi and a .wasm output");
		}
		assertThatThrownBy(() -> runCli("", file.toString(), "-o", tempDir.resolve("f.wasm").toString(), "--no-wasi",
				"--host-fetch", "--reentrant", "--host-timer"))
			.hasMessageContaining("--host-timer cannot be combined with --reentrant");
		assertThatThrownBy(() -> runCli("", file.toString(), "--host-timer"))
			.hasMessageContaining("--host-timer is a WASM module's contract with its host");
	}

	@Test
	void aComponentBuildReadsTheSourceWithTheComponentFeature() throws Exception {
		// #+rontolisp-reactor cannot say "not a component" -- a --component --no-wasi
		// build IS a reactor and carries it too -- so the component BOUNDARY has its own
		// feature. A source that declares a core wasm-import (which a component refuses
		// outright, its host functions crossing the canonical ABI) guards it with
		// #-rontolisp-component and still compiles both ways;
		// examples/cloudflare-workers/httpbin/worker.lisp is built both ways on exactly
		// this line.
		Path file = tempDir.resolve("both.lisp");
		Files.writeString(file, """
				#-rontolisp-component
				(rontolisp:wasm-import 'pull :from "env" :as "pull" :params '() :returns :int)
				#-rontolisp-component
				(defun body () (pull))
				#+rontolisp-component
				(defun body () 0)
				(rontolisp:wasm-export 'body :params '() :returns :int)
				""");
		Path core = tempDir.resolve("core.wasm");
		runCli("", file.toString(), "-o", core.toString(), "--no-wasi");
		assertThat(new String(Files.readAllBytes(core), StandardCharsets.ISO_8859_1)).contains("envpull");

		Path component = tempDir.resolve("component.wasm");
		runCli("", file.toString(), "-o", component.toString(), "--component", "--no-wasi");
		assertThat(new String(Files.readAllBytes(component), StandardCharsets.ISO_8859_1)).doesNotContain("envpull");
	}

	@Test
	void hostFetchCompilesAFetchingReactorEndToEnd() throws Exception {
		// The full CLI pipeline: the HostFetchLibrary splice, the JSON library and the
		// prelude behind it, and the env.fetch import in the emitted module (the import
		// section spells module and field as length-prefixed names).
		Path file = tempDir.resolve("dog.lisp");
		Files.writeString(file, """
				(rontolisp:async-defun dog ()
				  (let ((res (rontolisp:await (rontolisp:fetch "https://example.com/"))))
				    (rontolisp:await (rontolisp:read-all (getf res :body)))))
				(defun run () (rontolisp::%future-force (dog)))
				(rontolisp:wasm-export 'run :params '() :returns :string)
				""");
		Path wasmFile = tempDir.resolve("dog.wasm");
		runCli("", file.toString(), "-o", wasmFile.toString(), "--no-wasi", "--host-fetch");
		String bytes = new String(Files.readAllBytes(wasmFile), StandardCharsets.ISO_8859_1);
		assertThat(bytes).contains("\u0003env\u0005fetch");
	}

	@Test
	void clackRontolispBackendWithoutNoWasiKeepsTheSocketDirective() throws Exception {
		// The same source on a WASI target reads the #-rontolisp-reactor leg: the
		// http-handler directive (a call-time error on Preview 1, the wasi:http
		// serve wiring under --component) and no reactor export.
		Path file = tempDir.resolve("worker.lisp");
		Files.writeString(file, """
				(ql:quickload "clack-handler-rontolisp")
				(defun app (env) (list 200 (list :content-type "text/plain") (list "ok")))
				(clack.handler.rontolisp:run #'app :port 8080)
				""");
		Path wasmFile = tempDir.resolve("worker.wasm");
		runCli("", file.toString(), "-o", wasmFile.toString());
		String bytes = new String(Files.readAllBytes(wasmFile), StandardCharsets.ISO_8859_1);
		assertThat(bytes).doesNotContain("handle-request");
	}

	@Test
	void compileToComponentWithWitWritesTheWitFileNextToTheWasm() throws Exception {
		Path file = tempDir.resolve("test.lisp");
		Files.writeString(file, """
				(defun pure-add (a b) (+ a b))
				(rontolisp:wasm-export 'pure-add :params '(:int :int) :returns :int)
				""");
		Path wasmFile = tempDir.resolve("test.wasm");
		runCli("", file.toString(), "-o", wasmFile.toString(), "--component", "--emit-wit");
		assertThat(Files.exists(wasmFile)).isTrue();
		String wit = Files.readString(tempDir.resolve("test.wit"));
		assertThat(wit).startsWith("package root:component;\n")
			.contains("  export pure-add: func(p0: s32, p1: s32) -> s32;");
	}

	@Test
	void noGcComponentWithHostImportsWritesTheirWit() throws Exception {
		// --no-gc --component takes rontolisp:wasm-import: the reached host functions
		// become the component's imports, and --emit-wit describes them beside the
		// exports (a plain :from label prints as an inline interface).
		Path file = tempDir.resolve("test.lisp");
		Files.writeString(file,
				"""
						(rontolisp:wasm-import 'host-log :from "env" :as "host-log" :params '(:string) :param-names '(line) :returns :void)
						(defun run (n) (host-log "hello") n)
						(rontolisp:wasm-export 'run :params '(:int) :returns :int)
						""");
		Path wasmFile = tempDir.resolve("test.wasm");
		runCli("", file.toString(), "-o", wasmFile.toString(), "--no-gc", "--component", "--emit-wit");
		assertThat(Files.exists(wasmFile)).isTrue();
		String wit = Files.readString(tempDir.resolve("test.wit"));
		assertThat(wit).contains("  import env: interface {\n    host-log: func(line: string);\n  }\n")
			.contains("  export run: func(p0: s32) -> s32;");
	}

	@Test
	void witWithoutComponentIsAClearError() throws Exception {
		Path file = tempDir.resolve("test.lisp");
		Files.writeString(file, "(print 1)");
		Path wasmFile = tempDir.resolve("test.wasm");
		assertThatThrownBy(() -> runCli("", file.toString(), "-o", wasmFile.toString(), "--emit-wit"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--emit-wit requires --component");
		Path classFile = tempDir.resolve("Test.class");
		assertThatThrownBy(() -> runCli("", file.toString(), "-o", classFile.toString(), "--component", "--emit-wit"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--emit-wit requires --component");
	}

	@Test
	void compileWithJsGlueWritesTheHostGlueNextToTheWasm() throws Exception {
		Path file = tempDir.resolve("test.lisp");
		Files.writeString(file, """
				(rontolisp:wasm-import 'pull :from "net" :as "pull" :params '(:string) :returns :string :async t)
				(rontolisp:async-defun grab (u) (rontolisp:await (pull u)))
				(rontolisp:wasm-export 'grab :params '(:string) :returns :string)
				""");
		Path wasmFile = tempDir.resolve("test.wasm");
		runCli("", file.toString(), "-o", wasmFile.toString(), "--no-wasi", "--emit-js-glue");
		assertThat(Files.exists(wasmFile)).isTrue();
		// The glue is named after the module and knows it: the import object it writes
		// carries the declared field, and the entry point the build listed is the one it
		// enters through promising.
		String glue = Files.readString(tempDir.resolve("test.js"));
		assertThat(glue).startsWith("// GENERATED by rontolisp --emit-js-glue -- do not edit.")
			.contains("from \"./test.js\"")
			.contains("pull: bind(\"net\", \"pull\"")
			.contains("WebAssembly.promising(exports[\"grab\"])");
		// --emit-worker-entry asks for the Worker's index.js beside the glue, so a module
		// whose glue has no worker() -- no reactor entry point -- is refused before
		// anything is written.
		Path noWorker = tempDir.resolve("plain").resolve("test.wasm");
		assertThatThrownBy(
				() -> runCli("", file.toString(), "-o", noWorker.toString(), "--no-wasi", "--emit-worker-entry"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--emit-worker-entry")
			.hasMessageContaining("no worker()");
		assertThat(noWorker).doesNotExist();

		// A reactor's: the flag implies the glue and writes the entry over the names -o
		// gives, once. A later build leaves the file alone, edited or not, and says so.
		Path reactor = tempDir.resolve("reactor.lisp");
		Files.writeString(reactor, """
				(defun app (env)
				  (declare (ignore env))
				  (list 200 (list :content-type "text/plain") (list "ok")))
				(rontolisp:http-handler 'app)
				""");
		Path module = tempDir.resolve("site").resolve("src").resolve("app.wasm");
		runCli("", reactor.toString(), "-o", module.toString(), "--no-wasi", "--emit-worker-entry");
		assertThat(module.resolveSibling("app.js")).content().startsWith(HostGlueEmitter.MARKER);
		Path entry = module.resolveSibling("index.js");
		assertThat(entry).content().endsWith("""
				import module from "./app.wasm";
				import { worker } from "./app.js";

				export default worker(module);
				""");
		Files.writeString(entry, "// taken over\n");
		List<String> notices = new ArrayList<>();
		new WasmSourceCompiler().noWasi(true)
			.emitWorkerEntry(true)
			.notices(notices::add)
			.compile(Files.readString(reactor), reactor.toString())
			.write(module);
		assertThat(entry).hasContent("// taken over");
		assertThat(notices).hasSize(1);
		assertThat(notices.getFirst()).contains(entry.toString()).contains("left as it is");
		// The entry's name is fixed, so a module named index would claim it for the glue.
		assertThatThrownBy(() -> runCli("", reactor.toString(), "-o", module.resolveSibling("index.wasm").toString(),
				"--no-wasi", "--emit-worker-entry"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("index.js");
		// And a module importing what the glue does not implement would answer every
		// request with a missing import: the three lines are not the Worker there.
		Files.writeString(reactor, """
				(rontolisp:wasm-import 'note :from "log" :as "note" :params '(:string) :returns :int)
				(defun app (env)
				  (declare (ignore env))
				  (note "hi")
				  (list 200 (list :content-type "text/plain") (list "ok")))
				(rontolisp:http-handler 'app)
				""");
		Path hosted = tempDir.resolve("hosted").resolve("app.wasm");
		assertThatThrownBy(
				() -> runCli("", reactor.toString(), "-o", hosted.toString(), "--no-wasi", "--emit-worker-entry"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("log.note");
		assertThat(hosted).doesNotExist();
		// So does one importing a WIT interface through the canonical ABI that the glue
		// lifts and lowers but does not answer (wasi:keyvalue's store it does).
		Files.writeString(reactor.resolveSibling("api.wit"), """
				package example:app@0.1.0;

				interface api {
				  find: func(key: string) -> option<string>;
				}
				""");
		Files.writeString(reactor, """
				(rontolisp:wit-import "api.wit" :interface "example:app/api" :package api)
				(defun app (env)
				  (declare (ignore env))
				  (list 200 (list :content-type "text/plain") (list (or (api:find "k") "none"))))
				(rontolisp:http-handler 'app)
				""");
		assertThatThrownBy(
				() -> runCli("", reactor.toString(), "-o", hosted.toString(), "--no-wasi", "--emit-worker-entry"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("example:app/api@0.1.0.find");
	}

	@Test
	void jsGlueOutsideANoWasiCoreModuleIsAClearError() throws Exception {
		Path file = tempDir.resolve("test.lisp");
		Files.writeString(file, "(print 1)");
		Path wasmFile = tempDir.resolve("test.wasm");
		// A WASI module's host is wasmtime, a component's is its bindings generator, and
		// --no-gc imports nothing at all -- none of the three has this glue to write.
		assertThatThrownBy(() -> runCli("", file.toString(), "-o", wasmFile.toString(), "--emit-js-glue"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--emit-js-glue requires --no-wasi");
		assertThatThrownBy(() -> runCli("", file.toString(), "-o", wasmFile.toString(), "--no-wasi", "--component",
				"--emit-js-glue"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--emit-js-glue requires --no-wasi");
		assertThatThrownBy(
				() -> runCli("", file.toString(), "-o", wasmFile.toString(), "--no-wasi", "--no-gc", "--emit-js-glue"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--emit-js-glue requires --no-wasi");
		// The entry is written beside the glue, so it is refused where the glue is.
		assertThatThrownBy(() -> runCli("", file.toString(), "-o", wasmFile.toString(), "--emit-worker-entry"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--emit-worker-entry requires --no-wasi");
	}

	@Test
	void anUnknownHostBoundaryIsRefusedByName() throws Exception {
		// The flag used to be spelled --emit-js-glue=envelope, which PARSED (the key is
		// in CliOptions.noValueKeys, which still takes an `=` form) and was thrown away:
		// a build script asking for one boundary silently got the other. Both spellings
		// of that mistake now say so.
		Path file = tempDir.resolve("test.lisp");
		Files.writeString(file, "(print 1)");
		Path wasmFile = tempDir.resolve("test.wasm");
		for (String bad : List.of("simple", "in-band", "ENVELOPE", "")) {
			assertThatThrownBy(
					() -> runCli("", file.toString(), "-o", wasmFile.toString(), "--no-wasi", "--host-boundary=" + bad))
				.as("--host-boundary=%s", bad)
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("unknown --host-boundary '" + bad + "'")
				.hasMessageContaining("streaming, envelope");
		}
		assertThatThrownBy(
				() -> runCli("", file.toString(), "-o", wasmFile.toString(), "--no-wasi", "--emit-js-glue=envelope"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("--emit-js-glue takes no value")
			.hasMessageContaining("--host-boundary=");
		// The entry's name is fixed: wrangler's `main` already names it.
		assertThatThrownBy(() -> runCli("", file.toString(), "-o", wasmFile.toString(), "--no-wasi",
				"--emit-worker-entry=src/main.js"))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("--emit-worker-entry takes no value");
	}

	@Test
	void aHostBoundaryOutsideANoWasiCoreModuleIsAClearError() throws Exception {
		// A reactor component is in band already, --no-gc imports nothing, and a WASI
		// command module has no host to import from -- so on none of the three is there a
		// boundary to choose. Refusing beats accepting a flag that would do nothing.
		Path file = tempDir.resolve("test.lisp");
		Files.writeString(file, "(print 1)");
		Path wasmFile = tempDir.resolve("test.wasm");
		Path classFile = tempDir.resolve("Test.class");
		List<String[]> refused = List.of(new String[] { "-o", wasmFile.toString() },
				new String[] { "-o", wasmFile.toString(), "--no-wasi", "--component" },
				new String[] { "-o", wasmFile.toString(), "--no-wasi", "--no-gc" },
				new String[] { "-o", classFile.toString(), "--no-wasi" });
		for (String[] flags : refused) {
			List<String> args = new java.util.ArrayList<>(List.of(file.toString()));
			args.addAll(List.of(flags));
			args.add("--host-boundary=envelope");
			assertThatThrownBy(() -> runCli("", args.toArray(new String[0]))).as("%s", String.join(" ", args))
				.isInstanceOf(UnsupportedOperationException.class)
				.hasMessageContaining("--host-boundary requires --no-wasi");
		}
	}

	@Test
	void theEnvelopeBoundaryBuildsAModuleWithNoBodyImports() throws Exception {
		// The boundary is a MODULE decision, and this is what it decides: the same source
		// compiled twice, and only the build that ASKS for streaming declares the body
		// imports -- the one that says nothing gets the envelope. The
		// checks are on the emitted names in the import section, the way
		// aComponentBuildReadsTheSourceWithTheComponentFeature reads envpull.
		Path file = tempDir.resolve("w.lisp");
		Files.writeString(file, """
				(rontolisp:async-defun app (env)
				  (declare (ignore env))
				  (let ((res (rontolisp:await (rontolisp:fetch "https://example.test/"))))
				    (list (getf res :status) nil (list "ok"))))
				(rontolisp:http-handler 'app)
				""");
		Path streaming = tempDir.resolve("streaming.wasm");
		runCli("", file.toString(), "-o", streaming.toString(), "--no-wasi", "--host-fetch",
				"--host-boundary=streaming");
		String split = new String(Files.readAllBytes(streaming), StandardCharsets.ISO_8859_1);
		assertThat(split).contains("readRequestBody").contains("writeResponseBody").contains("readResponseBody");

		// ...and the DEFAULT is the envelope, so saying nothing is the second leg.
		Path envelope = tempDir.resolve("envelope.wasm");
		runCli("", file.toString(), "-o", envelope.toString(), "--no-wasi", "--host-fetch");
		String inBand = new String(Files.readAllBytes(envelope), StandardCharsets.ISO_8859_1);
		// The import section is length-prefixed, so env.fetch reads as "\3env\5fetch".
		assertThat(inBand).as("one import, and it is env.fetch")
			.contains("\u0003env\u0005fetch")
			.doesNotContain("readRequestBody")
			.doesNotContain("writeResponseBody")
			.doesNotContain("readResponseBody");
	}

	@Test
	void theStreamingBoundaryComposesWithReentrant() throws Exception {
		// The composed-boundary wiring pin: the CLI threads --reentrant into the
		// body-import
		// synthesis, so the composed build declares the ID-CARRYING shape. Without
		// that threading the synthesized imports are id-less and the compiler's own
		// "call identity" refusal fires -- which is exactly what this would catch.
		Path file = tempDir.resolve("wr.lisp");
		Files.writeString(file, """
				(rontolisp:async-defun app (env)
				  (declare (ignore env))
				  (let ((res (rontolisp:await (rontolisp:fetch "https://example.test/"))))
				    (list (getf res :status) nil (list "ok"))))
				(rontolisp:http-handler 'app)
				""");
		Path wasm = tempDir.resolve("wr.wasm");
		runCli("", file.toString(), "-o", wasm.toString(), "--no-wasi", "--host-fetch", "--host-boundary=streaming",
				"--reentrant");
		assertThat(new String(Files.readAllBytes(wasm), StandardCharsets.ISO_8859_1)).contains("readRequestBody")
			.contains("writeResponseBody")
			.contains("readResponseBody");
		// And the Java front end is told that the host's calls overlap: another call may
		// find a monitor held wherever one waits in the host, so none is left out
		Path counted = tempDir.resolve("Counted.java");
		Files.writeString(counted, """
				class Counted {
				    static int hits;
				    static synchronized void hit() { hits++; }
				    public static void main(String[] args) throws Exception {
				        Thread thread = new Thread(Counted::hit);
				        thread.start();
				        thread.join();
				        System.out.println(hits);
				    }
				}
				""");
		String entry = "(RONTOLISP::%JAVA-MONITOR-ENTER '|Counted|)";
		assertThat(runCli("", counted.toString(), "-o", wasm.toString(), "--no-wasi", "--dump-ir", "--reentrant"))
			.contains(entry);
		assertThat(runCli("", counted.toString(), "-o", wasm.toString(), "--no-wasi", "--dump-ir"))
			.contains("(DEFUN |Counted.hit()| ")
			.doesNotContain(entry);
	}

	@Test
	void theStreamingBoundaryReadsTheSourceWithTheBodyImportsFeature() throws Exception {
		// The feature a HAND-WRITTEN reactor guards its own body imports with
		// (examples/cloudflare-workers/httpbin/worker.lisp). Pinned the way
		// aComponentBuildReadsTheSourceWithTheComponentFeature pins
		// #-rontolisp-component:
		// one source read twice, the guarded declaration surviving in exactly one build.
		// Without this, dropping the Features.BODY_IMPORTS widening would stay green and
		// silently flip that example to its in-band arm on every build.
		Path file = tempDir.resolve("hand.lisp");
		Files.writeString(file, """
				#+rontolisp-body-imports
				(rontolisp:wasm-import '%pull :from "env" :as "readRequestBody"
				                       :params '() :returns :bytes :async t)
				#+rontolisp-body-imports
				(defun body (buf) (%pull buf))
				#-rontolisp-body-imports
				(defun body (buf) (declare (ignore buf)) nil)
				(defun handle (json)
				  (if (body (make-array 0 :element-type '(unsigned-byte 8))) json json))
				(rontolisp:wasm-export 'handle :params '(:string) :returns :string)
				""");
		// The buffer is a real byte vector: handing the :bytes import nil would be a type
		// error the type-test fold proves, and the import -- unreachable past the trap --
		// would be shaken out of the module the assertion below reads.
		Path streaming = tempDir.resolve("hand-streaming.wasm");
		runCli("", file.toString(), "-o", streaming.toString(), "--no-wasi", "--host-boundary=streaming");
		assertThat(new String(Files.readAllBytes(streaming), StandardCharsets.ISO_8859_1))
			.as("the streaming boundary HAS the body imports, so the guarded declaration is read")
			.contains("readRequestBody");

		Path envelope = tempDir.resolve("hand-envelope.wasm");
		runCli("", file.toString(), "-o", envelope.toString(), "--no-wasi");
		assertThat(new String(Files.readAllBytes(envelope), StandardCharsets.ISO_8859_1))
			.as("the DEFAULT boundary has none, so the same source takes its #- arm")
			.doesNotContain("readRequestBody");

		// And nor does any target that could not carry them whatever the flag said.
		Path component = tempDir.resolve("hand-component.wasm");
		runCli("", file.toString(), "-o", component.toString(), "--no-wasi", "--component");
		assertThat(new String(Files.readAllBytes(component), StandardCharsets.ISO_8859_1))
			.doesNotContain("readRequestBody");
	}

	@Test
	void jsGlueRefusesToOverwriteAFileItDidNotWrite() throws Exception {
		// The glue is named after the module, so `-o src/index.wasm` in a Worker
		// directory aims straight at a hand-written src/index.js. Regenerating over the
		// glue's OWN output is the normal case and stays silent.
		Path file = tempDir.resolve("w.lisp");
		Files.writeString(file, """
				(defun twice (n) (* n 2))
				(rontolisp:wasm-export 'twice :params '(:int) :returns :int)
				""");
		Path wasmFile = tempDir.resolve("w.wasm");
		Path glue = tempDir.resolve("w.js");
		Files.writeString(glue, "export default { fetch() {} };\n");
		assertThatThrownBy(() -> runCli("", file.toString(), "-o", wasmFile.toString(), "--no-wasi", "--emit-js-glue"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("would overwrite")
			.hasMessageContaining("w.js");
		assertThat(Files.readString(glue)).isEqualTo("export default { fetch() {} };\n");
		// Its own output is rewritten without complaint, twice over.
		Files.delete(glue);
		runCli("", file.toString(), "-o", wasmFile.toString(), "--no-wasi", "--emit-js-glue");
		runCli("", file.toString(), "-o", wasmFile.toString(), "--no-wasi", "--emit-js-glue");
		assertThat(Files.readString(glue)).startsWith(HostGlueEmitter.MARKER);
	}

	@Test
	void aSideArtifactFlagWithoutAnOutputIsAClearError() throws Exception {
		// Without -o there is no output to write the file beside, and interpreting the
		// program instead is the least useful answer -- a Worker source would try to
		// bind a socket.
		Path file = tempDir.resolve("test.lisp");
		Files.writeString(file, "(print 1)");
		assertThatThrownBy(() -> runCli("", file.toString(), "--no-wasi", "--emit-js-glue"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--emit-js-glue")
			.hasMessageContaining("needs -o");
		assertThatThrownBy(() -> runCli("", file.toString(), "--component", "--emit-wit"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--emit-wit")
			.hasMessageContaining("needs -o");
		assertThatThrownBy(() -> runCli("", file.toString(), "--no-wasi", "--emit-worker-entry"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--emit-worker-entry")
			.hasMessageContaining("needs -o");
	}

	@Test
	void theHelpGroupsTheOptionsByFrontEndAndBackEnd() throws IOException {
		String all = runCli("", "-h");
		assertThat(runCli("", "--help=all")).isEqualTo(all);
		assertThat(all).startsWith("Usage: rontolisp").contains("test TARGET");
		Map<String, String> sections = helpSections(all);
		assertThat(sections.keySet())
			.containsExactlyElementsOf(Arrays.stream(CliOption.Group.values()).map(CliOption.Group::selector).toList());
		assertThat(sections.get("frontend:scheme")).contains("Scheme (.scm) is EXPERIMENTAL");
		assertThat(sections.get("frontend:clojure")).contains("Clojure (.clj, .cljc) is EXPERIMENTAL");
		assertThat(sections.get("frontend:starlark")).contains("Starlark (.star) is EXPERIMENTAL");
		assertThat(sections.get("frontend:java")).contains("EXPERIMENTAL subset of the Java language");
		// Every option the parser accepts outside `test` is listed in each group it
		// belongs to and in no other -- in full under the first, by name after.
		for (CliOption option : CliOptionTable.OPTIONS) {
			for (CliOption.Group group : CliOption.Group.values()) {
				assertThat(listed(sections.getOrDefault(group.selector(), ""), option))
					.as(option.syntax() + " in " + group)
					.isEqualTo(option.groups().contains(group));
			}
			assertThat(option.groups().isEmpty()).as(option.syntax()).isEqualTo(option.testOnly());
		}
		// A selection prints the common group and the named ones, an option in full
		// under the first of them it belongs to.
		Map<String, String> some = helpSections(runCli("", "--help=frontend:java,backend:wasm"));
		assertThat(some.keySet()).containsExactly("common", "frontend:java", "backend:wasm");
		assertThat(some.get("backend:wasm")).contains("  --simd             Accelerate")
			.contains("  See frontend:java for --wasi-logging");
		assertThat(sections.get("backend:wasm")).contains("  See backend:interpreter for --simd\n");
		assertThatThrownBy(() -> runCli("", "--help=frontend:jav")).isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("'frontend:jav'")
			.hasMessageContaining("frontend:java")
			.hasMessageContaining("backend:native");
		// The command-line reference states the same groups, in both languages.
		Map<String, Set<String>> table = new LinkedHashMap<>();
		for (CliOption.Group group : CliOption.Group.values()) {
			table.put(group.selector(),
					CliOptionTable.OPTIONS.stream()
						.filter(option -> option.groups().contains(group))
						.map(option -> option.names().get(0))
						.collect(Collectors.toSet()));
		}
		for (String lang : List.of("en", "ja")) {
			Map<String, Set<String>> documented = new LinkedHashMap<>();
			for (String line : Files.readAllLines(Path.of("doc", lang, "getting-started", "command-line.md"))) {
				Matcher row = GROUP_ROW.matcher(line);
				if (row.matches()) {
					documented.put(row.group(1),
							CODE.matcher(row.group(2)).results().map(m -> m.group(1)).collect(Collectors.toSet()));
				}
			}
			assertThat(documented).as(lang).isEqualTo(table);
		}
	}

	/** The help's groups by selector, each its text below the heading. */
	private static Map<String, String> helpSections(String help) {
		Map<String, String> sections = new LinkedHashMap<>();
		String selector = null;
		StringBuilder body = new StringBuilder();
		for (String line : (help + "\n").lines().toList()) {
			Matcher heading = HELP_HEADING.matcher(line);
			if (heading.matches() || line.isEmpty()) {
				if (selector != null) {
					sections.put(selector, body.toString());
				}
				selector = heading.matches() ? heading.group(1) : null;
				body.setLength(0);
			}
			else if (selector != null) {
				body.append(line).append('\n');
			}
		}
		return sections;
	}

	private static boolean listed(String section, CliOption option) {
		List<String> named = new ArrayList<>();
		boolean see = false;
		for (String line : section.lines().toList()) {
			see = line.startsWith("  See ") || see && line.startsWith("    -");
			if (see) {
				for (String name : line.substring(line.startsWith("  See ") ? line.indexOf(" for ") + 5 : 0)
					.split(",")) {
					named.add(name.strip());
				}
			}
			else if (line.equals("  " + option.syntax()) || line.startsWith("  " + option.syntax() + " ")) {
				return true;
			}
		}
		return named.contains(option.names().get(0));
	}

	@Test
	void sourceLanguageOverrideNamesTheEntryLanguage() throws Exception {
		// --source-language overrides the pick from the entry file's extension; with
		// the one language this build reads the program runs exactly as without it.
		Path program = this.tempDir.resolve("hello.lisp");
		Files.writeString(program, "(print (+ 1 2))\n");
		assertThat(runCli("", program.toString(), "--source-language=common-lisp")).contains("3");
	}

	@Test
	void aSchemeFileIsPickedByItsExtension() throws Exception {
		Path program = this.tempDir.resolve("hello.scm");
		Files.writeString(program, """
				(import (scheme base) (scheme write))
				(define (greet Name) (string-append "hello, " Name))
				(display (greet "scheme")) (newline)
				(write (list #t #f '() 'Sym)) (newline)
				""");
		assertThat(runCli("", program.toString())).isEqualTo("hello, scheme\n(#t #f () Sym)\n");
	}

	@Test
	void sourceLanguageSchemeReadsAnyExtensionAsScheme() throws Exception {
		Path program = this.tempDir.resolve("hello.txt");
		Files.writeString(program, "(display (if '() 'empty-list-is-true 'no)) (newline)\n");
		assertThat(runCli("", program.toString(), "--source-language=scheme")).isEqualTo("empty-list-is-true\n");
	}

	@Test
	void aCommonLispProgramLoadsFilesOfTheOtherLanguages() throws Exception {
		// The language is picked per FILE: the loaded .scm is Scheme, and its top-level
		// procedure is an ordinary function the Common Lisp side calls by its
		// case-sensitive name. The other languages have no *default-pathname-defaults*:
		// their file functions find a relative path from the working directory, and
		// Scheme's load from the loading file, whatever the Common Lisp side set.
		Path files = Files.createDirectories(Path.of("target", "loaded-languages"));
		Files.createDirectories(this.tempDir.resolve("sub"));
		Files.writeString(this.tempDir.resolve("sub/o.txt"), "merged\n");
		Files.writeString(this.tempDir.resolve("lib.scm"), "(define (twice x) (* 2 x))\n");
		Files.writeString(this.tempDir.resolve("loaded.scm"), """
				(load "lib.scm")
				(define path "%s/scm.txt")
				(call-with-output-file path (lambda (port) (write (twice 2) port)))
				(write (list (call-with-input-file path read) (file-exists? path) (file-exists? "o.txt")))
				(delete-file path)
				(newline)
				""".formatted(files));
		Files.writeString(this.tempDir.resolve("loaded.clj"),
				"""
						(ns loaded (:require [clojure.java.io :as io]))
						(def path "%s/clj.txt")
						(spit path "a\\n")
						(spit path "b\\n" :append true)
						(prn (slurp path) (line-seq path))
						(with-open [out (io/output-stream path)] (.write out 65))
						(with-open [out (io/writer path :append true)] (.write out "c"))
						(prn (with-open [in (io/input-stream path)] (.read in)) (with-open [in (io/reader path)] (.readLine in)))
						(let [f (io/file path)]
						  (prn (.length f) (pos? (.lastModified f)) (.delete f) (.createNewFile f) (.delete f)))
						"""
					.formatted(files));
		Files.writeString(this.tempDir.resolve("Loaded.java"), """
				import java.nio.file.Files;
				import java.nio.file.Path;

				public class Loaded {

					public static void main(String[] args) throws Exception {
						Path path = Path.of("%s/java.txt");
						Files.writeString(path, "java");
						System.out.println(Files.readString(path));
						Files.delete(path);
					}

				}
				""".formatted(files));
		String program = """
				(load "%1$s/lib.scm")
				(print (|twice| 21))
				(setq *default-pathname-defaults* #P"%1$s/sub/")
				(load "%1$s/loaded.scm")
				(load "%1$s/loaded.clj")
				(load "%1$s/Loaded.java")
				(print (with-open-file (s "o.txt") (read-line s)))
				""".formatted(this.tempDir);
		String out = """
				42
				(4 #t #f)
				"a\\nb\\n" ("a" "b")
				65 "Ac"
				2 true true true true
				java
				"merged"
				""";
		assertThat(runCli("", "-e", program)).isEqualTo(out);
		assertThat(runOnTheJvm(program)).isEqualTo(out);
	}

	@Test
	void aSchemeProgramReadsItsLibraryFilesAndIncludesBesideItOnEveryPath() throws Exception {
		Files.createDirectories(this.tempDir.resolve("lib"));
		Files.writeString(this.tempDir.resolve("lib/m.sld"), """
				(define-library (lib m) (export twice) (import (scheme base) (scheme write))
				  (include "m-body.scm"))
				""");
		Files.writeString(this.tempDir.resolve("lib/m-body.scm"),
				"(define (twice x) (* 2 x))\n(display \"m\") (newline)\n");
		Files.writeString(this.tempDir.resolve("a.scm"), "(import (scheme write) (lib m)) (display (twice 1))\n");
		Files.writeString(this.tempDir.resolve("b.scm"), "(import (scheme write) (lib m)) (display (twice 2))\n");
		Path program = this.tempDir.resolve("main.scm");
		Files.writeString(this.tempDir.resolve("main-body.scm"), "(display (twice 1))\n");
		Files.writeString(program, "(import (scheme base) (scheme write) (lib m))\n(include \"main-body.scm\")\n");
		assertThat(runCli("", program.toString())).isEqualTo("m\n2");
		Path compiled = this.tempDir.resolve("Libraries.class");
		runCli("", program.toString(), "-o", compiled.toString());
		assertThat(Files.size(compiled)).isPositive();
		// Two separately lowered files importing one library: it runs once.
		Path mixed = this.tempDir.resolve("mixed.lisp");
		Files.writeString(mixed, "(load \"a.scm\")\n(load \"b.scm\")\n");
		assertThat(runCli("", mixed.toString())).isEqualTo("m\n24");
		// A session reads what it names relative to the working directory.
		Files.writeString(this.tempDir.resolve("lib/pure.scm"), "(define (thrice x) (* 3 x))\n");
		assertThat(runCli("(include \"" + this.tempDir.resolve("lib/pure.scm") + "\")\n(thrice 21)\n",
				"--source-language", "scheme"))
			.isEqualTo("63\n");
	}

	@Test
	void aClojureFileIsPickedByItsExtension() throws Exception {
		Path program = this.tempDir.resolve("hello.clj");
		Files.writeString(program, "(defn greet [name] (str \"hello, \" name)) (println (greet \"clojure\"))\n");
		assertThat(runCli("", program.toString())).isEqualTo("hello, clojure\n");
	}

	@Test
	void sourceLanguageClojureReadsAnyExtensionAsClojure() throws Exception {
		Path program = this.tempDir.resolve("hello.txt");
		Files.writeString(program, "(println (+ 1 2))\n");
		assertThat(runCli("", program.toString(), "--source-language=clojure")).isEqualTo("3\n");
	}

	@Test
	void theClojureReplDefinesAndCallsAcrossPrompts() {
		String program = """
				(defn twice [x] (* 2 x))
				(twice 21)
				(def x 1)
				(+ x 41)
				""";
		assertThat(runCli(program, "--source-language", "clojure")).isEqualTo("#'user/twice\n42\n#'user/x\n42\n");
	}

	@Test
	void theClojureReplEchoesTheVarADefinitionDefines() {
		// every line below is what the clj REPL (1.12.6) answers
		String program = """
				(defn f "d" [a] a)
				(defn f "e" [] 1)
				(def x 1)
				(def y)
				(defmacro m [] 1)
				(defmulti mm identity)
				(defmulti mm identity)
				(defonce z 1)
				(defonce z 2)
				(defn- p [] 1)
				(def ^:dynamic *d* 1)
				(defstruct s :a)
				(def first 1)
				(f)
				(ns foo)
				(defn g [] 1)
				(def w 2)
				(def x 1) (def x2 2)
				(defprotocol P (pm [x]))
				(defrecord R [a])
				(deftype T [a])
				(declare q)
				(declare qa qb)
				(do (def v 3))
				(let [a 1] (def u a))
				(def nested (def inner 1))
				(println (def shown 1))
				(ns my-app)
				(defrecord R2 [a])
				""";
		assertThat(runCli(program, "--source-language", "clojure")).isEqualTo("""
				#'user/f
				#'user/f
				#'user/x
				#'user/y
				#'user/m
				#'user/mm
				nil
				#'user/z
				nil
				#'user/p
				#'user/*d*
				#'user/s
				#'user/first
				1
				#'foo/g
				#'foo/w
				#'foo/x
				#'foo/x2
				P
				foo.R
				foo.T
				#'foo/q
				#'foo/qb
				#'foo/v
				#'foo/u
				#'foo/nested
				#'foo/shown
				nil
				my_app.R2
				""");
	}

	@Test
	void theClojureReplContinuesAnIncompleteForm() {
		assertThat(runCli("(defn f [x]\n (* x 2))\n(f 21)\n", "--source-language", "clojure"))
			.isEqualTo("#'user/f\n42\n");
	}

	@Test
	void theStarlarkReplRunsItsBuffersAsOneFile() throws Exception {
		// A block ends at a blank line, a bracket continues; an expression echoes its
		// repr, None nothing. A global bound again is what an earlier buffer's function
		// calls, an error leaves no list counted as iterated, no buffer freezes what an
		// earlier one made, and a module runs once.
		Path module = this.tempDir.resolve("m.star");
		Files.writeString(module, "print(\"m runs\")\ndef pair(x):\n    return [x, x]\n");
		String program = """
				def twice(x):
				    return 2 * x

				def quad(x):
				    return twice(twice(x))

				quad(1)
				twice = lambda x: x + 1
				quad(1)
				xs = [1,
				      2]
				for x in xs:
				    xs.append(1 // 0)

				xs.append(3)
				xs
				"a"
				print("hi")
				None
				load("%s", "pair")
				p = pair(1)
				p.append(2)
				p
				load("%s", again = "pair")
				again(3)
				""".formatted(module, module);
		assertThat(runCli(program, "--source-language", "starlark"))
			.isEqualTo("4\n3\n[1, 2, 3]\n\"a\"\nhi\nm runs\n[1, 1, 2]\n[3, 3]\n");
	}

	@Test
	void theTestSubcommandHasItsOwnHelp() {
		assertThat(runCli("", "test", "--help")).contains("Usage: rontolisp test")
			.contains("--reporter")
			.doesNotContain("--scaffold-wit");
		// ...and the top-level usage says the subcommand exists at all.
		assertThat(runCli("", "-h")).contains("test TARGET");
	}

	@Test
	void versionOption() {
		String output = runCli("", "-v");
		assertThat(output).contains("\"version\":");
		assertThat(output).contains("\"buildTimestamp\":");
		assertThat(output).contains("\"gitCommit\":");
		// the digest of src/main the build took, which names the compiler a commit does
		// not (a tree with changes, a linked worktree)
		assertThat(output).containsPattern(output.contains("\"version\": \"unknown\"") ? "\"sourceDigest\": \"unknown\""
				: "\"sourceDigest\": \"[0-9a-f]{64}\"");
	}

	@Test
	void interpretFileUsingPackages() throws Exception {
		Path file = tempDir.resolve("pkg.lisp");
		Files.writeString(file, """
				(print *package*)
				(in-package :rontolisp)
				(cl:print (cl:car (version)))
				""");
		String output = runCli("", file.toString());
		assertThat(output).contains("CL-USER").contains(":VERSION");
	}

	@Test
	void warningsAsErrorsNeedsACompile() {
		// The interpreter warns about nothing before it runs, so there is nothing for
		// the option to fail on: refused, like every other compile-only flag.
		assertThatThrownBy(() -> runCli("", "-e", "(print 1)", "--warnings-as-errors"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--warnings-as-errors")
			.hasMessageContaining("needs -o");
	}

	@Test
	void warningsAsErrorsLeavesACompileThatWarnsAboutNothingAlone() throws Exception {
		Path program = this.tempDir.resolve("clean.lisp");
		Files.writeString(program, "(defun add (a b) (+ a b))\n(print (add 1 2))\n");
		Path output = this.tempDir.resolve("Clean.class");
		runCli("", program.toString(), "-o", output.toString(), "--warnings-as-errors");
		assertThat(output).exists();
	}

	@Test
	void warningsAsErrorsFailsAnInlineProgramToo() {
		// An -e program has no file to name, but it is the program's own source.
		Path output = this.tempDir.resolve("E.class");
		assertThatThrownBy(
				() -> runCli("", "-e", "(print (car '(1) 2))", "-o", output.toString(), "--warnings-as-errors"))
			.isInstanceOf(WarningsAsErrorsException.class)
			.hasMessage("1 warning about the program's source, treated as errors (--warnings-as-errors)");
		assertThat(output).doesNotExist();
	}

	// -- frontend source positions ------------------------

	@Test
	void aMacroThatSignalsWhileExpandingNamesItsCallSiteInTheLoadedFile() throws Exception {
		// The error comes out of the macro-time evaluator, whose forms the macro BUILT:
		// nothing in the exception knows a file. The nearest enclosing form that WAS read
		// is the call site, and that is what has to be reported -- in the spliced file's
		// own coordinates, not the flattened entry program's.
		Files.writeString(this.tempDir.resolve("lib.lisp"), """
				(defmacro twice (x)
				  (error "twice: bad argument ~a" x))

				(defun f (n)
				  (twice n))
				""");
		Path main = this.tempDir.resolve("main.lisp");
		Files.writeString(main, "(load \"lib.lisp\")\n(print (f 1))\n");
		assertThatThrownBy(() -> runCli("", main.toString(), "-o", this.tempDir.resolve("Main.class").toString()))
			.isInstanceOf(LispCompileException.class)
			.hasMessageContaining("lib.lisp:5:3: twice: bad argument N")
			.hasCauseInstanceOf(RuntimeException.class);
	}

	@Test
	void aMalformedFormDeepInsideADefunNamesItsOwnLineOnBothCompileBackends() throws Exception {
		// The position must survive the whole pipeline -- inliner, resolver, expander,
		// lambda-list desugaring, the cross-lambda exit lowering -- down to the form that
		// actually fails, on the JVM and the WASM backend alike. The free-variable walk
		// reads a lambda's body before the backend compiles it, and a generic function
		// defined below the top level is registered by a pass of its own, before the
		// backend reaches the form.
		record Case(String source, String position) {
		}
		Case[] cases = { new Case("""
				(defun g (x)
				  (lambda (a)
				    a . 2))
				(print (g 1))
				""", "bad.lisp:2:3:"), new Case("""
				(print (funcall (lambda (x)
				                  (lambda (a)
				                    a . 2))
				                1))
				""", "bad.lisp:2:19:"), new Case("""
				(handler-case
				    (defgeneric g (x) (:method))
				  (error (e) (print e)))
				""", "bad.lisp:2:5:") };
		Path file = this.tempDir.resolve("bad.lisp");
		for (Case testCase : cases) {
			Files.writeString(file, testCase.source());
			for (String output : new String[] { "Bad.class", "bad.wasm" }) {
				assertThatThrownBy(() -> runCli("", file.toString(), "-o", this.tempDir.resolve(output).toString()))
					.isInstanceOf(LispCompileException.class)
					.hasMessageContaining(testCase.position());
			}
		}
	}

	@Test
	void aMalformedFormKeepsItsLineWhenTheProgramAlsoTriggersALibrarySplice() throws Exception {
		// The cons-identity rule, end to end: a program that pulls in a spliced library
		// runs the whole rewrite chain over EVERY form, and a pass that rebuilt an
		// untouched form used to erase the position of everything below the top level --
		// which is exactly the multi-library program the feature exists for. One case per
		// pass that used to rebuild unconditionally: the JSON call-site rewrite, the Gray
		// binding-form walk, the component sockets/async rewrite (which also runs
		// ShadowedBuiltins with a non-empty alias map, the arity bundler and the
		// cross-lambda lowering over the spliced library), and the unread-char pushback
		// rewrite -- both naming unread-char directly and through read, the prelude Lisp
		// spliced over it (LispPreludeLibrary), so the whole program (this malformed form
		// included) goes through UnreadCharLibrary's rewrite.
		record Case(String trigger, String output, String[] flags) {
		}
		Case[] cases = { new Case("(print (rontolisp:json-parse \"{}\"))", "Json.class", new String[0]),
				new Case("(defclass s (rontolisp:fundamental-character-output-stream) ())", "Gray.class",
						new String[0]),
				new Case("(print (rontolisp:tcp-connect \"localhost\" 80))", "tcp.wasm",
						new String[] { "--component" }),
				new Case("(print (rontolisp:fetch \"http://example.com/\"))", "fetch.wasm",
						new String[] { "--component" }),
				new Case("(print (unread-char #\\a))", "UnreadChar.class", new String[0]),
				new Case("(print (read))", "read.wasm", new String[0]) };
		for (Case testCase : cases) {
			Path file = this.tempDir.resolve("bad.lisp");
			Files.writeString(file, """
					(defun g (x)
					  (lambda (a)
					    a . 2))
					%s
					(print (g 1))
					""".formatted(testCase.trigger()));
			String[] args = new String[3 + testCase.flags().length];
			args[0] = file.toString();
			args[1] = "-o";
			args[2] = this.tempDir.resolve(testCase.output()).toString();
			System.arraycopy(testCase.flags(), 0, args, 3, testCase.flags().length);
			assertThatThrownBy(() -> runCli("", args)).as("%s", testCase.trigger())
				.isInstanceOf(LispCompileException.class)
				.hasMessageContaining("bad.lisp:2:3:");
		}
	}

	@Test
	void aMalformedFormKeepsItsLineInsideAPackageQualifiedFile() throws Exception {
		// The OTHER half of the same rule: the package resolver genuinely REWRITES
		// every form that names something the current package resolves differently
		// -- *package*, an unqualified name of a non-cl-user package -- so the rebuilt
		// cons has to INHERIT the position of the one it replaces. That is not a rare
		// shape: it is every form of every file that says (in-package :foo) and then
		// names anything qualified, i.e. the whole of every quickloaded library, which
		// used to report with no position at all -- neither its own line nor the
		// top-level one.
		Path file = this.tempDir.resolve("bad.lisp");
		Files.writeString(file, """
				(defpackage :probe
				  (:use :cl))
				(in-package :probe)
				(defun g (x)
				  (lambda (a)
				    (list a *package* (helper x)) . 2))
				(defun helper (x) x)
				(print (g 1))
				""");
		for (String output : new String[] { "Bad.class", "bad.wasm" }) {
			assertThatThrownBy(() -> runCli("", file.toString(), "-o", this.tempDir.resolve(output).toString()))
				.isInstanceOf(LispCompileException.class)
				.hasMessageContaining("bad.lisp:5:3:");
		}
	}

	@Test
	void aMalformedFormKeepsItsLineUnderALetBoundDesignator() throws Exception {
		// The same inheriting half for the designator propagation: the binding leaves and
		// its funcall site is rewritten, which rebuilds every cons from the outer let
		// down to the mapcar -- the malformed lambda among them. Without the inherit,
		// that lambda is a cons the position table has never seen and the failure loses
		// its own line.
		Path file = this.tempDir.resolve("bad.lisp");
		Files.writeString(file, """
				(defun dbl (x) (* x 2))
				(defun g (xs)
				  (let ((f #'dbl))
				    (lambda (a)
				      (mapcar f xs) . 2)))
				(print (g '(1 2)))
				""");
		for (String output : new String[] { "Bad.class", "bad.wasm" }) {
			assertThatThrownBy(() -> runCli("", file.toString(), "-o", this.tempDir.resolve(output).toString()))
				.isInstanceOf(LispCompileException.class)
				.hasMessageContaining("bad.lisp:4:5:");
		}
	}

	@Test
	void theSourcePositionLiteralsNameTheLoadedFileNotTheEntryFile() throws Exception {
		// A file pulled in by load names ITSELF -- the reason these
		// exist at all is a program assembled from many files -- and the interpreter and
		// the compile path must agree, which they do by construction (one reader).
		Files.writeString(this.tempDir.resolve("lib.lisp"), """
				(defun where ()
				  (list rontolisp:current-file rontolisp:current-line))
				""");
		Path main = this.tempDir.resolve("main.lisp");
		Files.writeString(main, """
				(load "lib.lisp")
				(print (where))
				(print (list rontolisp:current-file rontolisp:current-line))
				""");
		// The file is spelled exactly as the frontend saw it (the path load resolved
		// here), which is also how the reader's own error prefixes spell it.
		assertThat(runCli("", main.toString()).strip().lines()).satisfiesExactly(
				first -> assertThat(first).endsWith("lib.lisp\" 2)"),
				second -> assertThat(second).endsWith("main.lisp\" 3)"));
		// The compile path splices lib.lisp into main.lisp but reads it under its OWN
		// name, so both literals are baked into the class. (That the backends agree on
		// the VALUES is pinned end-to-end by ci-spec.yaml's source-position-literals
		// case; here the point is that the load splice does not relabel them.)
		Path classFile = this.tempDir.resolve("Main.class");
		runCli("", main.toString(), "-o", classFile.toString());
		String constants = new String(Files.readAllBytes(classFile), StandardCharsets.ISO_8859_1);
		assertThat(constants).contains(this.tempDir.resolve("lib.lisp").toString())
			.contains(this.tempDir.resolve("main.lisp").toString());
	}

	@Test
	void theRecordingScopeIsClosedEvenWhenTheCompileFails() throws Exception {
		// The table holds the whole program's conses alive; a scope left open on a failed
		// compile would keep them for the life of the thread.
		Path file = this.tempDir.resolve("bad.lisp");
		Files.writeString(file, "(defun g (x) (lambda (a) a . 2))\n");
		assertThatThrownBy(() -> runCli("", file.toString(), "-o", this.tempDir.resolve("Bad.class").toString()))
			.isInstanceOf(LispCompileException.class);
		assertThat(SourceProvenance.isRecording()).isFalse();
	}

	@Test
	void theInterpreterKeepsItsBareErrorText() throws Exception {
		// The interpreter reaches the same expander at EVALUATION time, so a position
		// prefix there would land on runtime error text a program can read. It opens no
		// recording scope and its message stays exactly as it was; where it happened
		// goes UNDER the uncaught report instead (RontoLispCliStreamsTest#anUncaught*).
		Files.writeString(this.tempDir.resolve("lib.lisp"), """
				(defmacro twice (x)
				  (error "twice: bad argument ~a" x))

				(defun f (n)
				  (twice n))
				""");
		Path main = this.tempDir.resolve("main.lisp");
		Files.writeString(main, "(load \"lib.lisp\")\n(print (f 1))\n");
		assertThatThrownBy(() -> runCli("", main.toString())).hasMessage("twice: bad argument N");
		assertThat(SourceProvenance.isRecording()).isFalse();
	}

	@Test
	void declaredFeaturesAreParsedLikeDistsAndRefuseTheBuildsOwnNames() {
		// Comma-separated, newline-separated where a repeated --feature accumulated,
		// spelled with or without the keyword colon, downcased and deduplicated.
		assertThat(RontoLispCli.declaredFeatures("sbcl")).containsExactly("sbcl");
		assertThat(RontoLispCli.declaredFeatures(":SBCL,#:x86-64")).containsExactly("sbcl", "x86-64");
		assertThat(RontoLispCli.declaredFeatures("sbcl\nclisp")).containsExactly("sbcl", "clisp");
		assertThat(RontoLispCli.declaredFeatures(" sbcl , sbcl ")).containsExactly("sbcl");
		assertThat(RontoLispCli.declaredFeatures(null)).isEmpty();
		// The names that describe the BUILD are refused: -o and the flags beside it are
		// what decide the backend and the boundary, and a source that read
		// #+rontolisp-wasm because the command line said so and then compiled to a class
		// would be broken by its own conditional.
		assertThatThrownBy(() -> RontoLispCli.declaredFeatures("rontolisp-wasm"))
			.hasMessageContaining("--feature cannot declare 'rontolisp-wasm'");
		assertThatThrownBy(() -> RontoLispCli.declaredFeatures(":rontolisp"))
			.hasMessageContaining("--feature cannot declare 'rontolisp'");
	}

	@Test
	void aDeclaredFeatureReachesTheReadTheLoadedFileAndTheRuntimeFeaturesList() throws Exception {
		// What the flag is FOR: a portable library whose #+ chain predates rontolisp and
		// so names none of our features, leaving every call in its #-(or ...) else
		// branch. The claim reaches the entry file, the files it loads -- and the
		// run-time *features*, so a (member :sbcl *features*) and the #+sbcl beside it
		// cannot disagree.
		Files.writeString(this.tempDir.resolve("lib.lisp"), """
				(defun greet ()
				  #+sbcl "sbcl-branch"
				  #-sbcl (error "not implemented"))
				""");
		Path main = this.tempDir.resolve("main.lisp");
		Files.writeString(main, """
				(load "lib.lisp")
				(princ (greet))
				(terpri)
				(princ (if (member :sbcl *features*) "declared" "absent"))
				(terpri)
				""");
		assertThat(runCli("", main.toString(), "--feature", "sbcl")).isEqualTo("sbcl-branch\ndeclared\n");
		// Without it the library falls into its else branch, which is the whole
		// complaint -- and *features* says so too.
		assertThatThrownBy(() -> runCli("", main.toString())).hasMessage("not implemented");
	}

	@Test
	void aDeclaredFeatureReachesTheCompiledBackendsToo() throws Exception {
		// The read is the frontend's, which every backend shares, so the flag selects
		// the same branch in a compiled artifact -- and the program's *features* is
		// seeded from the set it was READ with, target features and declared ones alike.
		// A macro asks the compile-time *features*, as it does on the interpreter, and so
		// does a push the program computes, which decides the read of the form after it.
		Path program = this.tempDir.resolve("app.lisp");
		Files.writeString(program, """
				(princ #+sbcl "sbcl-branch" #-sbcl "portable-branch")
				(terpri)
				(princ (if (member :sbcl *features*) "declared" "absent"))
				(terpri)
				(defmacro asks-features ()
				  (if (member :sbcl *features*) "macro-declared" "macro-absent"))
				(princ (asks-features))
				(terpri)
				(eval-when (:compile-toplevel :load-toplevel :execute)
				  (when (member :sbcl *features*) (pushnew :computed *features*)))
				(princ #+computed "pushed-branch" #-computed "unpushed-branch")
				(terpri)
				""");
		String expected = "sbcl-branch\ndeclared\nmacro-declared\npushed-branch\n";
		assertThat(runCli("", program.toString(), "--feature", "sbcl")).isEqualTo(expected);
		Path jar = this.tempDir.resolve("app.jar");
		runCli("", program.toString(), "-o", jar.toString(), "--feature", "sbcl");
		assertThat(runJar(jar)).isEqualTo(expected);
		// And on the WASM backend, which no test here runs: the branch it kept is the
		// one whose string constant travels.
		Path wasm = this.tempDir.resolve("app.wasm");
		runCli("", program.toString(), "-o", wasm.toString(), "--feature", "sbcl");
		String bytes = new String(UnpackedData.of(Files.readAllBytes(wasm)), StandardCharsets.ISO_8859_1);
		assertThat(bytes).contains("sbcl-branch", "macro-declared", "pushed-branch")
			.doesNotContain("portable-branch", "macro-absent", "unpushed-branch");
	}

	@Test
	void theDistsAndWhatIsFetchedFromThemReadTheOptionThenTheEnvironment() {
		// Comma-separated (a distinfo URL contains the path separator --system-path
		// joins on), newline-separated where a repeated --dist accumulated, and
		// deduplicated while keeping the order the search will follow.
		assertThat(RontoLispCli.distSpecs("ultralisp", null)).containsExactly("ultralisp");
		assertThat(RontoLispCli.distSpecs("ultralisp,http://dist.example.org/x.txt", null)).containsExactly("ultralisp",
				"http://dist.example.org/x.txt");
		assertThat(RontoLispCli.distSpecs("ultralisp\nquicklisp", null)).containsExactly("ultralisp", "quicklisp");
		assertThat(RontoLispCli.distSpecs(" ultralisp , ", "ultralisp,other")).containsExactly("ultralisp", "other");
		assertThat(RontoLispCli.distSpecs(null, null)).isEmpty();
		assertThat(RontoLispCli.missingSystems(null, null)).isEqualTo(DistClient.MissingSystems.SUGGEST);
		assertThat(RontoLispCli.missingSystems("", null)).isEqualTo(DistClient.MissingSystems.FETCH);
		assertThat(RontoLispCli.missingSystems(null, "1")).isEqualTo(DistClient.MissingSystems.FETCH);
		assertThat(RontoLispCli.missingSystems(null, "0")).isEqualTo(DistClient.MissingSystems.SUGGEST);
		assertThatThrownBy(() -> RontoLispCli.missingSystems("0", null)).isInstanceOf(IllegalArgumentException.class)
			.hasMessageStartingWith("--fetch-systems takes no value ('0' given)");
	}

	@Test
	void theStackOptionIsReadOffTheRawArgumentsAndConsumed() {
		// No parser downstream knows --stack exists, so it is removed from the arguments
		// the CLI goes on to read -- in either spelling.
		RontoLispCli.LaunchStack stack = RontoLispCli.LaunchStack.of(new String[] { "--stack", "64", "prog.lisp" });
		assertThat(stack.bytes()).isEqualTo(64L << 20);
		assertThat(stack.args()).containsExactly("prog.lisp");
		stack = RontoLispCli.LaunchStack.of(new String[] { "--stack=8", "prog.lisp" });
		assertThat(stack.bytes()).isEqualTo(8L << 20);
		assertThat(stack.args()).containsExactly("prog.lisp");
		// The default is the one ceiling every platform gets.
		stack = RontoLispCli.LaunchStack.of(new String[] { "prog.lisp" });
		assertThat(stack.bytes()).isEqualTo(16L << 20);
		assertThat(stack.args()).containsExactly("prog.lisp");
		// The in-process test legs run on the same ceiling.
		assertThat(CliStack.BYTES).isEqualTo(stack.bytes());
		// Everything after the bare -- is the interpreted program's own argument vector,
		// including a word that would otherwise be this option.
		stack = RontoLispCli.LaunchStack.of(new String[] { "prog.lisp", "--", "--stack", "9" });
		assertThat(stack.bytes()).isEqualTo(16L << 20);
		assertThat(stack.args()).containsExactly("prog.lisp", "--", "--stack", "9");
		// The raw arguments also say whether the native binary runs again in a heap for a
		// compile (CompileHeap): an output named before the program's own arguments. The
		// heap's options go ahead of the command line's own, which count. A JVM sizes its
		// own and returns.
		assertThat(CompileHeap.compiles(new String[] { "App.java", "-o", "app.wasm" })).isTrue();
		assertThat(CompileHeap.compiles(new String[] { "-o=app.wasm", "App.java" })).isTrue();
		assertThat(CompileHeap.compiles(new String[] { "prog.lisp", "--", "-o", "x" })).isFalse();
		assertThat(CompileHeap.compiles(new String[] { "prog.lisp" })).isFalse();
		assertThat(CompileHeap.again(List.of("rontolisp", "App.java", "-o", "app.wasm"), 13L << 30, true))
			.containsExactly("rontolisp", "-XX:MinHeapSize=1073741824", "-XX:GCTimeRatio=1", "App.java", "-o",
					"app.wasm");
		assertThat(CompileHeap.again(List.of("rontolisp", "-Xmx1g", "App.java"), 1L << 30, false))
			.containsExactly("rontolisp", "-XX:MinHeapSize=536870912", "-Xmx1g", "App.java");
		CompileHeap.size(new String[] { "App.java", "-o", "app.wasm" });
	}

	@Test
	void theStackOptionRefusesASizeNoThreadCanBeGiven() {
		assertThatThrownBy(() -> RontoLispCli.LaunchStack.of(new String[] { "--stack", "huge", "prog.lisp" }))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("--stack expects a stack size in MiB");
		assertThatThrownBy(() -> RontoLispCli.LaunchStack.of(new String[] { "--stack=0", "prog.lisp" }))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> RontoLispCli.LaunchStack.of(new String[] { "--stack=1048576", "prog.lisp" }))
			.isInstanceOf(IllegalArgumentException.class);
	}

	// What the program a compile of the source makes prints when it runs on the JVM.
	private static String runOnTheJvm(String source) throws Exception {
		JvmSourceCompiler.Result compiled = new JvmSourceCompiler("DumpIr").compile(source, null);
		ClassLoader loader = new CompiledClasses(compiled, RontoLispCliTest.class.getClassLoader());
		Method main = loader.loadClass(compiled.className()).getMethod("main", String[].class);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (ThreadStdio.Scope _ = ThreadStdio.out(out)) {
			CliStack.call("dump-ir", () -> main.invoke(null, (Object) new String[0]));
		}
		return out.toString(StandardCharsets.UTF_8);
	}

	@Test
	void dumpIrShowsTheExpandedCoreFormsAndRoundTrips() throws Exception {
		// A user macro is expanded by the front end: the dump must show the expansion's
		// output, not the call site -- and feeding the dump back in must run the same
		// program to the same output, a form nested past the depth a printed value is
		// cut at (RenderCycleGuard.MAX_RENDER_DEPTH) printed whole, and a lone surrogate,
		// which the UTF-8 output cannot carry, spelled so it reads back. string< splices
		// its library, whose definition of the implementation-internal %string-compare
		// prints CL:: qualified: unqualified, it reads back as a cl-user definition of
		// that name, which every path refuses.
		String program = """
				(defmacro inc (v) `(+ ,v 1))
				(defun classify (n)
				  (cond ((< n 0) 'negative)
				        ((= n 0) 'zero)
				        (t 'positive)))
				(print (inc 41))
				(print (classify 5))
				(defun deep (n) %s)
				(print (deep 0))
				(print (map 'list #'char-code '#.(concatenate 'string "a\\\\" (string (code-char #xD800)) "b")))
				(print (map 'list #'char-code (list #\\U+DC00)))
				(print (string< "a" "b"))
				""".formatted("(+ 1 ".repeat(300) + "n" + ")".repeat(300));
		String ran = runCli("", "-e", program);
		assertThat(ran).contains("(97 92 55296 98)").contains("(56320)");
		String dump = runCli("", "-e", program, "--dump-ir");
		// One top-level form per line, in source order, after the definitions the
		// splice put ahead of them.
		List<String> lines = dump.lines().toList();
		assertThat(lines.get(0)).startsWith("(DEFUN CL::%STRING-COMPARE ");
		assertThat(lines.get(lines.size() - 10)).startsWith("(DEFUN STRING< ");
		// The macro's definition is the interpreter's alone, where it stood: a compile
		// consumed it.
		assertThat(lines.get(lines.size() - 9)).isEqualTo("#+rontolisp-interpreter (DEFMACRO INC (V) (LIST '+ V 1))");
		assertThat(lines.get(lines.size() - 8)).startsWith("(DEFUN CLASSIFY ");
		// The macro call site is gone, expanded to the core-form call.
		assertThat(dump).contains("(PRINT (+ 41 1))").doesNotContain("(INC ");
		assertThat(dump.lines().filter((line) -> line.contains("DEEP"))).hasSize(2)
			.noneMatch((line) -> line.contains("#"));
		assertThat(dump).contains("#.(CL:CONCATENATE 'CL:STRING \"a\\\\\" (CL:STRING #\\U+D800) \"b\")")
			.contains("#\\U+DC00");
		// The dump is Common Lisp the CLI reads back: same output as running the source.
		assertThat(runCli("", "-e", dump)).isEqualTo(ran);
		// A spliced library's definition of a function the interpreter answers itself is
		// the compiled backends' alone, and prints behind #-rontolisp-interpreter: the
		// interpreter reading the dump keeps its own make-package and rename-package
		// (natives over its package registry; the spliced ones read %BAKED-PACKAGES%,
		// which only a compile injects), its %do-symbols-list under find-all-symbols,
		// its equalp -- and its class-name, the function a method of the program is
		// defined on, whose marker no interpreter reads. The pushback defuns an
		// unread-char program's reads are rewritten onto are guarded too: the
		// interpreter's are the operators they stand for, whose built-ins park the
		// character (the spliced ones counted it twice in file-position, and parked one
		// on a closed stream). A packed integer vector prints with its width. The dump
		// runs there as the source does. Documented in doc/en/compiling/ir-dump.md.
		String splicing = """
				(make-package "A98Q" :use '("COMMON-LISP"))
				(rename-package "A98Q" "A98R")
				(print (package-name (find-package "A98R")))
				(print (find-all-symbols "CADDR"))
				(print (equalp "a" "A"))
				(defclass a99c () ())
				(defmethod class-name ((c a99c)) :mine)
				(print (list (class-name (make-instance 'a99c)) (class-name (find-class 'a99c))))
				(let ((s (make-string-input-stream "abc")))
				  (read-char s)
				  (unread-char #\\a s)
				  (print (list (file-position s) (listen s) (peek-char nil s) (read-char s)
				               (multiple-value-list (read-line s))))
				  (close s)
				  (print (list (handler-case (unread-char #\\a s) (stream-error () :closed))
				               (handler-case (listen s) (stream-error () :closed)))))
				(print (let ((v (copy-seq #8@(1 2 300)))) (setf (aref v 0) 999) (list v (array-element-type #32@(1)))))
				""";
		String splicingRan = runCli("", "-e", splicing);
		assertThat(splicingRan).contains("\"A98R\"")
			.contains("(CADDR)")
			.contains("(:MINE A99C)")
			.contains("(0 T #\\a #\\a (\"bc\" T))")
			.contains("(:CLOSED :CLOSED)")
			.contains("(#(231 2 44) (UNSIGNED-BYTE 32))");
		String splicingDump = runCli("", "-e", splicing, "--dump-ir");
		assertThat(splicingDump).contains("(DEFUN CL::%BAKED-PACKAGE-FIND ")
			.contains("(DEFUN PACKAGE-NAME ")
			.doesNotContain("#-rontolisp-interpreter (DEFUN CL::%BAKED-PACKAGE-FIND ")
			.doesNotContain("#-rontolisp-interpreter (DEFUN PACKAGE-NAME ")
			.contains("\n#-rontolisp-interpreter (DEFUN MAKE-PACKAGE ")
			.contains("\n#-rontolisp-interpreter (DEFUN RENAME-PACKAGE ")
			.contains("\n#-rontolisp-interpreter (DEFUN CL::%DO-SYMBOLS-LIST ")
			.contains("#-rontolisp-interpreter (DEFUN EQUALP ")
			.contains(
					"\n#-rontolisp-interpreter (%PRELUDE-DEFUN 'CLASS-NAME)\n#-rontolisp-interpreter (DEFUN CLASS-NAME ")
			.contains("\n#-rontolisp-interpreter (DEFUN RONTOLISP::%UNREAD-FILE-POSITION ")
			.contains("\n(DEFUN RONTOLISP::%UNREAD-KEY ")
			// A packed integer vector keeps its element type: read back as #(...) it was
			// a general vector, whose store does not wrap.
			.contains("#8@(1 2 44)")
			.contains("#32@(1)");
		assertThat(runCli("", "-e", splicingDump)).isEqualTo(splicingRan);
		// A compile reads the guarded definitions: its dump holds them again.
		assertThat(runCli("", "-e", splicingDump, "--dump-ir")).contains("(DEFUN MAKE-PACKAGE ")
			.contains("(%PRELUDE-DEFUN 'CLASS-NAME)");
		// The program's own definition of such a name is the program's on every path:
		// nothing spliced one, so nothing is guarded.
		String own = "(defun make-package (name) (list :mine name))\n(print (make-package 1))\n";
		String ownDump = runCli("", "-e", own, "--dump-ir");
		assertThat(ownDump).doesNotContain("#-");
		assertThat(runCli("", "-e", ownDump)).isEqualTo(runCli("", "-e", own)).contains("(:MINE 1)");
		// So is a package's own function named like one of the implementation's: the
		// library's definition prints CL:: qualified, the package's as it stands, read
		// back in that package. Qualified too, it replaced the library's under string<.
		String internal = """
				(defpackage :a99own (:use :cl))
				(in-package :a99own)
				(defun %string-compare (a b c d e f g) (declare (ignore b c d e f g)) (list :mine a))
				(define-condition a99oc (error) ())
				(print (list (%string-compare 1 2 3 4 5 6 7) (string< "abc" "abd") (type-of (make-condition 'a99oc))))
				(in-package :cl-user)
				(print (string< "a" "b"))
				""";
		String internalDump = runCli("", "-e", internal, "--dump-ir");
		assertThat(internalDump).contains("(DEFUN CL::%STRING-COMPARE (SA ").contains("\n(DEFUN %STRING-COMPARE (A B ");
		assertThat(runCli("", "-e", internalDump)).isEqualTo(runCli("", "-e", internal))
			.contains("((:MINE 1) 2 A99OC)");
		// What the dump writes into a form is spelled for the package the form is read
		// back in. In one that does not use cl, or shadows a name of it, a lowering's
		// IF and a nil the source spelled cl:nil would be the package's own symbols:
		// the form is not lowered, and nil and the reader's own list print cl:
		// qualified, where the abbreviation 'x stays the reader's own quote. In a
		// package that reads cl's names the lowering stands, and an internal name it
		// quotes ('%readtable under with-standard-io-syntax) prints cl:: qualified, the
		// instance type and not the package's symbol. A cl-user symbol whose name has no
		// bare spelling (the empty name, a name holding a colon) prints as a bare one
		// does, and is spelled with its package there: bare, it read back as the
		// package's own.
		String sections = """
				(defpackage :a99nocl (:use))
				(in-package :a99nocl)
				(cl:defun f (x) (cl:when x (cl:list x cl:nil `(a ,x) (cl:if (cl:and x cl:t) :y :n))))
				(cl:print (f 1))
				(cl:print (cl:let ((quote 6)) quote))
				(cl:print (cl:eq (cl:car '(quote x)) 'quote))
				(cl:defun quote (x) (cl:list :mine x '(quote x) ''x 'cl:quote))
				(cl:print (quote 7))
				(cl:in-package :cl-user)
				(defpackage :a99io (:use :cl))
				(in-package :a99io)
				(print (with-standard-io-syntax (prin1-to-string (when t 'cl:car))))
				(print (list 'cl-user::|| 'cl-user::|a:b|))
				(in-package :cl-user)
				(defpackage :a99sh (:use :cl) (:shadow #:if))
				(in-package :a99sh)
				(defun if (a) (list :mine a))
				(print (list (if 1) (when 2 3) (cl:if nil 4 5)))
				(in-package :cl-user)
				(print (when 6 7))
				""";
		String sectionsRan = runCli("", "-e", sections);
		assertThat(sectionsRan)
			.contains("(1 COMMON-LISP:NIL (A 1) :Y)\n6\nCOMMON-LISP:T\n(:MINE 7 (QUOTE X) 'X COMMON-LISP:QUOTE)\n")
			.contains("((:MINE 1) 3 5)")
			.contains("(COMMON-LISP-USER::|| COMMON-LISP-USER::|a:b|)");
		String sectionsDump = runCli("", "-e", sections, "--dump-ir");
		assertThat(sectionsDump).contains("(CL:LIST X CL:NIL (CL:LIST 'A X) (CL:IF (CL:AND X CL:T) :Y :N))")
			.contains("(CL:LET ((A99NOCL::QUOTE 6)) A99NOCL::QUOTE)")
			.contains("(CL:EQ (CL:CAR '(A99NOCL::QUOTE X)) 'A99NOCL::QUOTE)")
			.contains("(CL:LIST :MINE X '(A99NOCL::QUOTE X) ''X 'CL:QUOTE)")
			.contains("(%OBJ-NEW 'CL::%READTABLE ")
			.contains("(PRINT (LIST 'COMMON-LISP-USER::|| 'COMMON-LISP-USER::|a:b|))")
			.contains("(PRINT (LIST (A99SH::IF 1) (WHEN 2 3) (CL:IF CL:NIL 4 5)))")
			.contains("(PRINT (IF 6 7 NIL))");
		assertThat(runCli("", "-e", sectionsDump)).isEqualTo(sectionsRan);
		// What the macro pass consumes -- a defmacro, at the top level or below it, in
		// the scopes its expander sees, a compiler macro, a (setf macro-function), a
		// parameterized deftype, folded for the compilers -- prints where it stood behind
		// #+rontolisp-interpreter: a compiled program asks tables the pass appends, the
		// interpreter the macros it holds as it runs, so the tables and the spliced
		// reflection over them are the compiled backends' alone, a run-time write of a
		// macro function with them. The dump then answers there what the source answers:
		// macro-function, a macro's own function, compile of a macro's name, a compound
		// type, and the one function per operator fdefinition and symbol-function share.
		// A method combination, which the pass runs and a backend takes a function of,
		// stays its definition: no print spells the function. A class object a read-time
		// evaluation put in a form prints as the evaluation that answers it.
		String macros = """
				(defpackage :a99mp (:use :cl))
				(defmacro a99m (x) `(list :m ,x))
				(define-compiler-macro a99sq (&whole form x) (if (numberp x) (* x x) form))
				(defun a99sq (x) (* x x))
				(deftype a99range (&optional (n (1+ 5))) `(integer 0 ,n))
				(let ((five 5)) (macrolet ((four () 4)) (deftype a99closed () (list 'integer (four) five))))
				(setf (macro-function 'a99alias) (macro-function 'a99m))
				(in-package :a99mp)
				(defmacro twice (x) `(progn ,x ,x))
				(in-package :cl-user)
				(defun a99nested () (list (defmacro a99inner (x) `(list ,x)) (and (macro-function 'a99inner) t)))
				(defun a99install (name value) (setf (macro-function name) value))
				(a99install 'a99written (lambda (form env) (declare (ignore env)) (cons 'list (cdr form))))
				(symbol-macrolet ((a99five 5)) (defmacro a99scoped (x) (list '+ a99five x)))
				(define-method-combination a99comb () ((methods *))
				  `(list ,@(mapcar (lambda (m) `(call-method ,m)) methods)))
				(defgeneric a99g (x) (:method-combination a99comb))
				(defmethod a99g ((x integer)) :int)
				(defmethod a99g ((x number)) :num)
				(defgeneric a99meta (x))
				(defmethod a99meta ((n #.(class-of 1))) (list :integer n))
				(defmethod a99meta (x) :other)
				(print (list (a99m 1) (a99alias 2) (and (macro-function 'a99m) t) (a99sq 3)
				             (and (compiler-macro-function 'a99sq) t) (and (macro-function 'a99mp::twice) t)
				             (a99scoped 1)))
				(print (list (funcall (macro-function 'a99alias) '(a99alias 4) nil) (multiple-value-list (compile 'a99m))
				             (macroexpand-1 (list 'a99mp::twice 5)) (macroexpand-1 (list 'a99written 6))))
				(print (list (typep 3 '(a99range 5)) (typep 9 '(a99range 5)) (typep 5 'a99closed) (a99nested)
				             (eq (fdefinition 'unless) (symbol-function (intern "UNLESS"))) (a99g 1)
				             (a99meta 7) (a99meta "s")))
				""";
		String macrosRan = runCli("", "-e", macros);
		assertThat(macrosRan).isEqualTo("""
				((:M 1) (:M 2) T 9 T T 6)
				((LIST :M 4) (A99M NIL NIL) (PROGN 5 5) (LIST 6))
				(T NIL T (A99INNER T) T (:INT :NUM) (:INTEGER 7) :OTHER)
				""");
		String macrosDump = runCli("", "-e", macros, "--dump-ir");
		assertThat(macrosDump).contains("\n#+rontolisp-interpreter (DEFMACRO A99M (X) (LIST 'LIST ':M X))\n")
			.contains("\n#+rontolisp-interpreter (DEFINE-COMPILER-MACRO A99SQ (&WHOLE FORM X) ")
			// the folded definition for the compilers, then the one that stands where
			// the forms are read in order
			.contains("\n(DEFTYPE A99RANGE NIL '(INTEGER 0 6))\n"
					+ "#+rontolisp-interpreter (DEFTYPE A99RANGE (&OPTIONAL (N (1+ 5))) (LIST 'INTEGER 0 N))\n")
			.contains("\n#+rontolisp-interpreter (SETF (MACRO-FUNCTION 'A99ALIAS) (MACRO-FUNCTION 'A99M))\n")
			.contains("\n(IN-PACKAGE :A99MP)\n#+rontolisp-interpreter (DEFMACRO TWICE (X) (LIST 'PROGN X X))\n")
			.contains("\n#+rontolisp-interpreter (DEFMACRO A99INNER (X) (LIST 'LIST X))\n(DEFUN A99NESTED ")
			.contains("\n#+rontolisp-interpreter (SYMBOL-MACROLET ((A99FIVE 5)) "
					+ "(DEFMACRO A99SCOPED (X) (LIST '+ A99FIVE X)))\n")
			.contains("\n#-rontolisp-interpreter (DEFUN MACRO-FUNCTION (SYMBOL &OPTIONAL ENVIRONMENT) ")
			.contains("\n#-rontolisp-interpreter (DEFUN MACROEXPAND-1 (FORM &OPTIONAL ENVIRONMENT) ")
			.contains("\n#-rontolisp-interpreter (DEFUN COMPILER-MACRO-FUNCTION (NAME &OPTIONAL ENVIRONMENT) ")
			.contains("\n#-rontolisp-interpreter (DEFUN CL::%SET-MACRO-FUNCTION ")
			.contains("\n#-rontolisp-interpreter (DEFUN CL::%OPERATOR-FUNCTION ")
			.contains("\n(DEFINE-METHOD-COMBINATION A99COMB NIL ((METHODS *)) ")
			.doesNotContain("%DEFINE-METHOD-COMBINATION")
			.contains("\n(DEFMETHOD A99META ((N #.(CL:FIND-CLASS 'CL-USER::INTEGER))) (LIST :INTEGER N))\n");
		assertThat(runCli("", "-e", macrosDump)).isEqualTo(macrosRan);
		// A compile reads none of the definitions and every table: its dump of the dump
		// holds the tables, the program's own there, and no macro to carry.
		assertThat(runCli("", "-e", macrosDump, "--dump-ir")).contains("\n(DEFUN MACRO-FUNCTION (SYMBOL &OPTIONAL ")
			.contains("(DEFTYPE A99RANGE NIL '(INTEGER 0 6))")
			.doesNotContain("(DEFMACRO ")
			.doesNotContain("rontolisp-interpreter (DEFUN MACRO");
		// A package the compile's image made by running code rides the dump as its
		// marker, and the program's own make-package of it answers it the first time
		// there, as a compiled one does.
		String image = """
				(eval-when (:compile-toplevel :load-toplevel :execute)
				  (defvar *a99image* (make-package :a99image :use '(:cl))))
				(defmacro a99mint (name) `',(intern (symbol-name name) *a99image*))
				(print (list (a99mint hello) (handler-case (make-package :a99image) (package-error () :exists))))
				""";
		String imageDump = runCli("", "-e", image, "--dump-ir");
		assertThat(imageDump).contains("\n(%IMAGE-PACKAGES (\"A99IMAGE\" ");
		assertThat(runCli("", "-e", imageDump)).isEqualTo(runCli("", "-e", image))
			.isEqualTo("(A99IMAGE::HELLO :EXISTS)\n");
		// A compile reads a dump as its program, and of a program that leaves cl-user it
		// reads a one-argument intern or find-symbol for the current package. The calls
		// a dump holds are the ones the compile it dumps was handed -- a library's
		// interning a spelling it baked, the program's own under cl-user. A compile
		// leaves a library's definition of an implementation name whole (%baked-symbols,
		// by which a package made at run time finds what the ones it uses export), and
		// any other form holding such a call prints twice: for a compile over
		// %home-spelling, which it takes for that call, and for the interpreter as it
		// stands, whose own call reads the current package as the source's did. Read for
		// the current package, a run-time read under a package of the program's own
		// interned the baked names there and found no symbol. And a form is lowered as
		// its consumer lowers it, cl's names bare: behind a cl:if, the dump's
		// multiple-value-list read no second value. Compiled from the dump the program
		// answers what it answers compiled from the source.
		String verbatim = """
				(defpackage :a99lib (:use :cl) (:export #:lib-out))
				(defpackage :a99v (:use :cl :a99lib))
				(defvar || 7)
				(print (multiple-value-list (find-symbol "")))
				(print (multiple-value-list (cl:if t (floor 7 2) 1)))
				(in-package :a99v)
				(print (let ((s (read-from-string "foo"))) (list s (package-name (symbol-package s)) (eq s 'foo))))
				(print (eval (read-from-string "'lib-out")))
				(print (multiple-value-list (find-symbol "CAR")))
				(print (multiple-value-list (find-symbol "LIB-OUT" (make-package :a99rt :use '(:a99lib)))))
				""";
		String verbatimRan = runCli("", "-e", verbatim);
		assertThat(verbatimRan.lines().map(String::strip).filter((line) -> !line.isEmpty())).containsExactly(
				"(|| :INTERNAL)", "(3 1)", "(FOO \"A99V\" T)", "LIB-OUT", "(CAR :INHERITED)", "(LIB-OUT :INHERITED)");
		String verbatimDump = runCli("", "-e", verbatim, "--dump-ir");
		assertThat(verbatimDump).contains("\n(DEFUN CL::%BAKED-SYMBOLS ")
			.contains("\n#-rontolisp-interpreter (PRINT (LET (")
			.contains("\n#+rontolisp-interpreter (PRINT (LET (")
			.contains("(VALUES (FIND-SYMBOL (%HOME-SPELLING \"\")) (%FIND-SYMBOL-STATUS \"\"))")
			.contains("(VALUES (FIND-SYMBOL \"\") (%FIND-SYMBOL-STATUS \"\"))")
			.doesNotContain("CL:IF");
		assertThat(runCli("", "-e", verbatimDump)).isEqualTo(verbatimRan);
		assertThat(runOnTheJvm(verbatimDump)).isEqualTo(runOnTheJvm(verbatim));
		assertThat(runOnTheJvm(verbatim).lines().map(String::strip).filter((line) -> !line.isEmpty()))
			.containsExactlyElementsOf(
					verbatimRan.lines().map(String::strip).filter((line) -> !line.isEmpty()).toList());
		// A node the literal data of a form reaches twice -- a #n= label of the source,
		// a macro splicing one constant into two places -- is one object, and prints
		// under a label the reader reads back as one: a list, an array, an instance, a
		// tail. A circle closes on its label; printed as a tree it was no Lisp at all.
		// A node two FORMS reach -- a top-level progn of two definitions sharing a
		// label, which the front end splits -- is read from a table a form ahead of
		// them defines where it is read, a circle between the two included.
		String labelled = """
				(defstruct a99pt x)
				(defmacro a99both (x) `(list ',x ',x))
				(defun a99tail () '#1=(p q . #1#))
				(print (let ((a '(#2=(x) #2# . #2#))) (list (eq (car a) (cadr a)) (eq (car a) (cddr a)))))
				(print (let ((a '#3=(x #3#))) (eq a (cadr a))))
				(print (let ((a '(#4=#(1 2) #4# #5=#S(a99pt :x 1) #5#)))
				         (list (eq (car a) (cadr a)) (eq (caddr a) (cadddr a)))))
				(print (let ((v (a99both (m)))) (eq (car v) (cadr v))))
				(print (list (eq (a99tail) (cddr (a99tail))) (nth 5 (a99tail))))
				(print (let ((a '#6=#(x #6#))) (eq a (aref a 1))))
				(progn
				  (defun a99f () '(#7=(s) 1))
				  (defun a99g () '(2 . #7#)))
				(print (list (eq (car (a99f)) (cdr (a99g))) (progn (setf (car (car (a99f))) 'w) (cdr (a99g)))))
				(progn
				  (defun a99k () '#8=(a #9=(b #8#)))
				  (defun a99l () '#9#))
				(print (list (eq (cadr (a99l)) (a99k)) (eq (cadr (a99k)) (a99l))))
				""";
		String labelledRan = runCli("", "-e", labelled);
		assertThat(labelledRan.lines().map(String::strip).filter((line) -> !line.isEmpty())).containsExactly("(T T)",
				"T", "(T T)", "T", "(T Q)", "T", "(T (W))", "(T T)");
		String labelledDump = runCli("", "-e", labelled, "--dump-ir");
		assertThat(labelledDump).contains("(DEFUN A99TAIL NIL '#1=(P Q . #1#))")
			.contains("(LET ((A '(#1=(X) #1# . #1#)))")
			.contains("(LET ((A '#1=(X #1#)))")
			.contains("'(#1=#(1 2) #1# #2=#S(A99PT :X 1) #2#)")
			.contains("(LIST '#1=(M) '#1#)")
			.contains("'#1=#(X #1#)")
			.contains("\n(CL:EVAL-WHEN (:COMPILE-TOPLEVEL :EXECUTE) (CL:DEFPARAMETER RONTOLISP::%IR-SHARED-0 '((S))))\n"
					+ "(DEFUN A99F NIL '(#.(NTH 0 RONTOLISP::%IR-SHARED-0) 1))\n"
					+ "(DEFUN A99G NIL '(2 . #.(NTH 0 RONTOLISP::%IR-SHARED-0)))\n")
			.contains("(CL:DEFPARAMETER RONTOLISP::%IR-SHARED-1 '(#1=(A #2=(B #1#)) #2#))")
			.contains("(DEFUN A99L NIL '#.(NTH 1 RONTOLISP::%IR-SHARED-1))")
			.doesNotContain("circular literal");
		assertThat(runCli("", "-e", labelledDump)).isEqualTo(labelledRan);
		assertThat(runOnTheJvm(labelledDump)).isEqualTo(runOnTheJvm(labelled));
		// An object a macro splices is dumped by its make-load-form method. The creation
		// form quotes the tag of the object's class, which prints so a front end tells it
		// for a tag again -- barred whole, the tag of a class of another package read as
		// a cl-user symbol holding a colon, which names no type -- and the
		// load-time-value two places hold is one evaluation, under a label.
		String loadForms = """
				(defclass a99box () ((name :initarg :name :reader a99box-name) (cache :initarg :cache)))
				(defmethod make-load-form ((b a99box) &optional env)
				  (declare (ignore env))
				  (list 'make-instance ''a99box :name (a99box-name b)))
				(defparameter *a99box* (make-instance 'a99box :name "dumped" :cache (make-hash-table)))
				(defpackage :a99mlf (:use :cl) (:shadow #:cons))
				(in-package :a99mlf)
				(defclass spot () ((x :initarg :x :reader spot-x) (box :initarg :box :reader spot-box)))
				(defmethod make-load-form ((s spot) &optional env)
				  (make-load-form-saving-slots s :environment env))
				(defmacro splice-spot () (make-instance 'spot :x 42 :box cl-user::*a99box*))
				(print (list (spot-x (splice-spot)) (cl-user::a99box-name (spot-box (splice-spot)))
				             (eq (spot-box (splice-spot)) (spot-box (splice-spot)))))
				""";
		String loadFormsRan = runCli("", "-e", loadForms);
		assertThat(loadFormsRan.strip()).isEqualTo("(42 \"dumped\" T)");
		String loadFormsDump = runCli("", "-e", loadForms, "--dump-ir");
		assertThat(loadFormsDump).contains("|%class-|A99MLF::SPOT").contains("#1=(CL:LOAD-TIME-VALUE ").contains("#1#");
		assertThat(runCli("", "-e", loadFormsDump)).isEqualTo(loadFormsRan);
		assertThat(runOnTheJvm(loadFormsDump)).isEqualTo(runOnTheJvm(loadForms));
	}

	@Test
	void dumpIrPrintsTheIrOfTheCompileItsFlagsName() throws Exception {
		// The front end reads with the target's features and lowers for it, so the dump
		// is a compile's: -o names it and is never written; without -o a flag only a
		// .wasm output takes names a .wasm compile, and no flag a .class compile.
		String program = "#+rontolisp-jvm (print :jvm) #+rontolisp-wasm (print :wasm)"
				+ " #+rontolisp-reactor (print :reactor) #+rontolisp-servlet (print :servlet)";
		assertThat(runCli("", "-e", program, "--dump-ir")).isEqualTo("(PRINT :JVM)\n");
		Path wasm = this.tempDir.resolve("out.wasm");
		assertThat(runCli("", "-e", program, "--dump-ir", "-o", wasm.toString())).isEqualTo("(PRINT :WASM)\n");
		assertThat(wasm).doesNotExist();
		assertThat(runCli("", "-e", program, "--dump-ir", "-o", this.tempDir.resolve("app.war").toString()))
			.isEqualTo("(PRINT :JVM)\n(PRINT :SERVLET)\n");
		assertThat(runCli("", "-e", program, "--dump-ir", "--no-wasi")).isEqualTo("(PRINT :WASM)\n(PRINT :REACTOR)\n");
		// The compile's refusals are the dump's.
		assertThatThrownBy(() -> runCli("", "-e", program, "--dump-ir", "-o", "out.class", "--host-fetch"))
			.isInstanceOf(UnsupportedOperationException.class)
			.hasMessageContaining("--host-fetch requires a .wasm output");
		// A Java class with no main is a reactor of its public static methods on the
		// --no-wasi target alone, which every other target refuses.
		Path calc = this.tempDir.resolve("Calc.java");
		Files.writeString(calc, "public class Calc { public static int add(int a, int b) { return a + b; } }\n");
		assertThat(runCli("", calc.toString(), "--dump-ir", "--no-wasi"))
			.contains("(RONTOLISP:WASM-EXPORT '|Calc.add(int,int)| :AS \"add\"");
		assertThatThrownBy(() -> runCli("", calc.toString(), "--dump-ir"))
			.hasMessageContaining("no main method found in Calc");
	}

	@Test
	void dumpIrDumpsTheLoweredSchemeForms() throws Exception {
		// The scheme frontend lowers to the same core forms; the dump proves the lowering
		// is visible through the same flag -- and the dump still runs, scheme output and
		// all, re-read as Common Lisp. string<? splices string<, whose definition of the
		// implementation-internal %string-compare prints CL:: qualified: read back, it
		// is the implementation's own, which neither the interpreter nor a compile's
		// front end refuses as a cl-user program's. display brings no pretty printer.
		Path program = this.tempDir.resolve("prog.scm");
		Files.writeString(program,
				"(define (square x) (* x x))\n(display (square 7))\n(display (string<? \"a\" \"b\"))\n(newline)\n");
		String dump = runCli("", program.toString(), "--dump-ir");
		assertThat(dump).contains("|square|")
			.doesNotContain("DEFINE (", "%PP-")
			.contains("(DEFUN CL::%STRING-COMPARE ");
		assertThat(runCli("", "-e", dump, "--source-language", "common-lisp")).isEqualTo("49#t\n");
		// A compile's front end takes it too.
		assertThat(runCli("", "-e", dump, "--source-language", "common-lisp", "--dump-ir", "--no-gc"))
			.contains("(DEFUN CL::%STRING-COMPARE ");
	}

	@Test
	void dumpIrLowersBuiltinMacroCalls() {
		// The dump is the form AFTER the last expansion too: a built-in macro call the
		// backends would lower at codegen (unless/when/cond/setf) comes out lowered to
		// if/setq -- while quoted data keeps its call shape, and the dump still runs to
		// the same output.
		String program = """
				(print (if t (unless nil (let ((x 1)) (setf x (+ x 1)) x)) 'kept))
				(print '(unless 1 2))
				(defmacro ew-m (form) `(eval-when (:load-toplevel) (progn (eval-when (:load-toplevel) ,form))))
				(ew-m (print 3))
				(print (let () (eval-when (:load-toplevel) 4)))
				(symbol-macrolet ((ew-s 5)) (eval-when (:load-toplevel) (print ew-s)))
				""";
		String ran = runCli("", "-e", program);
		String dump = runCli("", "-e", program, "--dump-ir");
		assertThat(dump).contains("(SETQ").contains("(IF");
		// The quoted call stays a call: quote data is none of the pass's business.
		assertThat(dump).contains("UNLESS 1 2");
		// The first form's unless/when are lowered away from it entirely.
		assertThat(dump.lines().findFirst()).hasValueSatisfying(line -> {
			assertThat(line).contains("(IF").doesNotContain("UNLESS");
		});
		assertThat(runCli("", "-e", dump)).isEqualTo(ran);
	}

	@Test
	void dumpIrLeavesShadowedAndUnlowerableFormsAlone() {
		// A macrolet-local name shadows the built-in of the same name: the dump keeps the
		// local macro's semantics, here its body evaluated twice. A variable that happens
		// to be named after a built-in macro is not a call either. And a call the
		// context-free pass does not lower -- stable-sort, expanded by the interpreter
		// beyond LispMacroExpander's dispatch (the SpecialVarCollector try/catch stance:
		// never throw, leave the form for the consumer) -- dumps as it stands. So does a
		// write of a slot-value place, by setf, a modify macro, a with-slots body or a
		// symbol macro: the pass knows no class, and lowered there the write was the
		// one of a slot no class declares. And a typecase clause of a class the program
		// may extend, which lowered listed the classes the pass knows, none of the
		// program's; a clause of a type no class is under is lowered. All round-trip.
		// (The store into a string's element is below.)
		String program = """
				(defun elapsed (time) (- time 1))
				(defun list-to-a99 (v) v)
				(print (elapsed 3))
				(macrolet ((when (c b) `(progn ,b ,b)))
				  (when t (print 7)))
				(print (stable-sort (list 2 1) #'<))
				(defclass a99s () ((a :initform 1) (l :initform nil) (name :initform "x")))
				(let ((o (make-instance 'a99s)))
				  (setf (slot-value o 'name) "rex")
				  (setf (slot-value o 'a) 2)
				  (incf (slot-value o 'a) 3)
				  (push 7 (slot-value o 'l))
				  (with-slots (a l) o (setf a (+ a 1)) (push 8 l))
				  (symbol-macrolet ((s (slot-value o 'a))) (setf s (+ s 10)))
				  (print (list (slot-value o 'a) (slot-value o 'l) (pop (slot-value o 'l)) (slot-value o 'name))))
				(define-condition a99e (error) ())
				(defstruct a99p x)
				(print (list (typecase (make-condition 'a99e) (warning :w) (error :e) (t :o))
				             (typecase (make-a99p) (structure-object :s) (t :o))
				             (typecase (make-instance 'a99s) (standard-object :so) (t :o))
				             (typecase 1 (integer :i) (t :o))))
				(let ((s "abc") (v (vector 1 2 3)))
				  (setf (elt s 0) #\\z)
				  (setf (aref s 1) #\\y)
				  (setf (row-major-aref v 0) 9)
				  (incf (aref v 1) 5)
				  (setf (aref (list-to-a99 v) 2) 7)
				  (print (list s v)))
				(print (handler-bind ((error (lambda (c) (declare (ignore c)) (store-value 7))))
				         (let ((k "x") (n "5") (a 1) (y "s"))
				           (list (ccase k (7 :seven) (1 :one)) (progn (check-type n integer) n)
				                 (progn (assert (= a 7) (a)) a) (ctypecase y (integer :int))))))
				(setf (fdefinition 'a99car) (fdefinition 'car))
				(defun a99twice (x) (* x 2))
				(define-compiler-macro a99twice (x) `(locally (declare (notinline a99twice)) (a99twice (+ ,x 1))))
				(print (list (a99car '(1 2)) (a99twice 1)))
				(defclass a99gone () ())
				(defun a99forget () (setf (find-class 'a99gone) nil))
				(a99forget)
				(print (find-class 'a99gone nil))
				""";
		String ran = runCli("", "-e", program);
		String dump = runCli("", "-e", program, "--dump-ir");
		assertThat(runCli("", "-e", dump)).isEqualTo(ran)
			.endsWith(
					"7\n7\n(1 2)\n(16 (8 7) 8 \"rex\")\n(:E :S :SO :I)\n(\"zyc\" #(9 7 7))\n(:SEVEN 7 7 :INT)\n(1 4)\nNIL\n");
		assertThat(dump).contains("(PROGN (PRINT 7) (PRINT 7))").contains("STABLE-SORT");
		// (A slot a built-in class declares too, a metaobject's name, is no place of
		// that class: lowered, the write went to its index there.)
		assertThat(dump).contains("(SETF (SLOT-VALUE O 'A) 2)")
			.contains("(SETF (SLOT-VALUE O 'NAME) \"rex\")")
			.doesNotContain("is missing");
		assertThat(dump).contains("(TYPECASE (MAKE-CONDITION 'A99E) (WARNING :W) (ERROR :E) (T :O))")
			.contains("(INTEGERP |__typecase|)")
			.doesNotContain("%class-ERROR");
		// A store into an element of what a variable holds stays as well: only a
		// consumer that has strings gives it the arm that sets the variable. A store
		// into what a call answers has no such arm, and is lowered.
		assertThat(dump).contains("(SETF (ELT S 0) #\\z)")
			.contains("(SETF (AREF S 1) #\\y)")
			.contains("(SETF (AREF V 1) (+ (AREF V 1) 5))")
			.contains("(%ASET (LIST-TO-A99 V) 2 7)");
		// The correctable operators stay whole: the pass's expansion of one signals and
		// offers no store-value, which a consumer's establishes.
		assertThat(dump).contains("(CCASE K (7 :SEVEN) (1 :ONE))")
			.contains("(CHECK-TYPE N INTEGER)")
			.contains("(ASSERT (= A 7) (A))")
			.contains("(CTYPECASE Y (INTEGER :INT))");
		// So do what a consumer reads off the form as written: the name a setf of
		// fdefinition gives a function -- stored through a temporary, a compile of the
		// dump took a call of the name for one of an undefined function -- and the
		// notinline a compiler macro declares around the call it expands into, which a
		// consumer holding the compiler macro expands no further. Whether a name has a
		// class to forget is the program's to say.
		assertThat(dump).contains("(SETF (FDEFINITION 'A99CAR) (FDEFINITION 'CAR))")
			.contains("(SETF (FIND-CLASS 'A99GONE) NIL)")
			.contains("(LOCALLY (DECLARE (NOTINLINE A99TWICE)) (A99TWICE (+ 1 1)))");
		// An argument is an ELEMENT, never a form: the parameter named after the time
		// macro stays the variable, not a time call in the head position of the argument
		// list.
		assertThat(dump).contains("(DEFUN ELAPSED (TIME) (- TIME 1))").contains("(PRINT (ELAPSED 3))");
	}

	@Test
	void imageFunctionsResolveFromAForeignPackageSpelling() {
		// The reader canonicalizes a symbol to pkg::member outside cl-user, while the
		// image's own functions (%princ-piece and family, the names the expansions and
		// a lowered dump carry) are defined under their bare member: the function
		// resolution falls back to it, or every %helper call spelled in another package
		// is unbounded.
		String program = """
				(defpackage :img-fn (:use :cl))
				(in-package :img-fn)
				(print (%princ-piece 5))
				(in-package :cl-user)
				""";
		assertThat(runCli("", "-e", program)).isEqualTo("\"5\"\n");
	}

	@Test
	void dumpIrPrintsNothingButTheDump() {
		// The program never runs, so its own output is absent: the dump is the whole
		// stdout, one form per line.
		String dump = runCli("", "-e", "(progn (print 1) (print 2))", "--dump-ir");
		// The front end splits a top-level progn; whatever it yields, the dump is the
		// whole stdout and nothing ran.
		assertThat(dump).isEqualTo("(PRINT 1)\n(PRINT 2)\n");
	}

}
