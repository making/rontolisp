package am.ik.rontolisp.e2e;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.stream.Stream;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.cli.CompileFrontendAccess;
import am.ik.rontolisp.cli.JvmSourceCompiler;
import am.ik.rontolisp.cli.RontoLispCli;
import am.ik.rontolisp.codegen.jvm.JvmLinkage;
import am.ik.rontolisp.codegen.wasm.WasmLispCompiler;
import am.ik.rontolisp.eval.LispEvaluator;
import am.ik.rontolisp.eval.SourceLanguage;
import am.ik.rontolisp.eval.SourceStandards;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.testsupport.CliStack;
import am.ik.rontolisp.testsupport.HostWasmtime;
import am.ik.rontolisp.testsupport.ThreadStdio;
import am.ik.rontolisp.testsupport.YamlResources;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DynamicContainer;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.junit.jupiter.api.DynamicContainer.dynamicContainer;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

/**
 * Runs the corpus of the EXPERIMENTAL Clojure front end ({@code clojure-spec.yaml}) on
 * the interpreter, the JVM, wasm and the component, and requires the same output of all
 * four -- except the cases a leg skips. The {@code ci-spec.yaml} idea: the cases are
 * concatenated into ONE {@code .clj} program per backend (they share global state and run
 * in order) and the output is sliced back per case, so a failure names its case and its
 * backend.
 *
 * <p>
 * A case with a {@code skip:} map ({@code clojure-http-spec.yaml}'s shape: leg key to
 * reason) does not run on those legs -- a per-backend difference the front end keeps
 * (futures and promises refuse the call where no thread exists), pinned for the skipping
 * legs where the deviation already is. A skipped case must be self-contained: the other
 * legs never see the names it defines. The leg {@code native} is the native binary's
 * interpreter, which {@link ClojureNativeLoweringE2eTest} runs the corpus on: it skips
 * what an image cannot do.
 *
 * <p>
 * A case with a {@code host:} reason reaches a lowering verb over computed arguments as
 * the program runs -- alone, or beside the corpus's run-time expansions, which reach
 * every macro body -- which makes the JVM class it is compiled into a host carrying its
 * image and the compiler ({@code .kb/jvm-run-time-lowering.md}): one such case would make
 * the whole corpus a host and leave the ordinary class untested. The JVM leg keeps these
 * cases out of its corpus (which it refuses as a host) and concatenates them into a host
 * program of their own, compiled by the command line to a class and to a jar, each run as
 * a process with nothing but its own output on the class path. A host case must be
 * self-contained.
 *
 * <p>
 * Unlike {@code CiSpecE2eTest} this needs no native binary: every leg goes through the
 * same front end the CLI runs ({@code SourceLanguage.CLOJURE}, {@code JvmSourceCompiler},
 * {@code CompileFrontendAccess}), in process, so it is part of {@code ./mvnw test}. The
 * two wasm legs need a {@code wasmtime} on {@code PATH} and are skipped without one.
 */
@Execution(ExecutionMode.CONCURRENT)
class ClojureSpecE2eTest {

	private static final String SPEC_RESOURCE = "/clojure-spec.yaml";

	record Case(String name, String source, String expected, @Nullable Map<String, String> skip,
			@Nullable String host) {

		boolean runsOn(String leg) {
			return this.skip == null || !this.skip.containsKey(leg);
		}

		// A host case runs on the JVM leg in the host program, outside the corpus.
		boolean inCorpusOf(String leg) {
			return runsOn(leg) && (this.host == null || !leg.equals("jvm"));
		}

		List<String> expectedLines() {
			return splitLines(this.expected);
		}

	}

	record Spec(List<Case> cases) {

		List<Case> on(String leg) {
			return this.cases.stream().filter(c -> c.inCorpusOf(leg)).toList();
		}

		// The interpreter's cases but for what an image cannot do.
		List<Case> onNativeInterpreter() {
			return on("interpreter").stream().filter(c -> c.runsOn("native")).toList();
		}

		List<Case> jvmHosts() {
			return this.cases.stream().filter(c -> c.runsOn("jvm") && !c.inCorpusOf("jvm")).toList();
		}

		String program(String leg) {
			return program(on(leg));
		}

		static String program(List<Case> cases) {
			StringBuilder program = new StringBuilder();
			for (Case c : cases) {
				program.append(c.source());
			}
			return program.toString();
		}

	}

	@TempDir
	static Path workDir;

	@TestFactory
	Stream<DynamicNode> e2e() throws Exception {
		Spec spec = loadSpec();
		boolean wasm = HostWasmtime.isAvailable();
		Callable<String> interpreter = started(() -> interpret(spec.program("interpreter")));
		Callable<String> jvm = started(() -> runOnJvm(spec.program("jvm")));
		List<Case> hosts = spec.jvmHosts();
		Callable<List<String>> hostRuns = hosts.isEmpty() ? null : started(() -> runHosts(Spec.program(hosts)));
		Callable<String> wasmPreview1 = wasm ? started(() -> runOnWasm(spec.program("wasm"), false)) : null;
		Callable<String> wasmComponent = wasm ? started(() -> runOnWasm(spec.program("wasm_component"), true)) : null;
		List<DynamicNode> backends = new ArrayList<>();
		backends.add(backend("INTERPRETER", spec.on("interpreter"), interpreter, List.of()));
		backends.add(backend("JVM", spec.on("jvm"), jvm,
				hostRuns == null ? List.of()
						: List.of(backend("HOST_CLASS", hosts, () -> hostRuns.call().get(0), List.of()),
								backend("HOST_JAR", hosts, () -> hostRuns.call().get(1), List.of()))));
		backends.add(wasmBackend("WASM", spec.on("wasm"), wasmPreview1));
		backends.add(wasmBackend("WASM_COMPONENT", spec.on("wasm_component"), wasmComponent));
		return backends.stream();
	}

	/**
	 * The host cases' program compiled by the command line to a class and to a jar, each
	 * run as a process of its own with nothing but its own output on the class path: the
	 * class carries the compiler it hands the lowering verbs to.
	 * @return the class's output and the jar's
	 */
	private static List<String> runHosts(String program) throws Exception {
		Path dir = Files.createTempDirectory(workDir, "host");
		Path source = dir.resolve("host.clj");
		Files.writeString(source, program);
		Path classes = dir.resolve("classes");
		Path jar = dir.resolve("host.jar");
		CliStack.call("clojure-spec-host", () -> {
			for (Path output : List.of(classes.resolve("Host.class"), jar)) {
				new RontoLispCli(InputStream.nullInputStream(), System.out)
					.run(new String[] { source.toString(), "-o", output.toString() });
			}
			return null;
		});
		if (!Files.exists(classes.resolve("am/ik/rontolisp/cli/JvmRunTimeLowering.class"))) {
			throw new IllegalStateException("the host: cases compiled as an ordinary class: drop the mark of "
					+ "each that no longer lowers at run time");
		}
		String java = ProcessHandle.current().info().command().orElse("java");
		return List.of(exec(dir, java, "-cp", classes.toString(), "Host"), exec(dir, java, "-jar", jar.toString()));
	}

	private static String exec(Path dir, String... command) throws Exception {
		Path errors = Files.createTempFile(dir, "stderr", ".txt");
		Process process = new ProcessBuilder(command).directory(dir.toFile()).redirectError(errors.toFile()).start();
		process.getOutputStream().close();
		String stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor(300, java.util.concurrent.TimeUnit.SECONDS)).as("%s timed out", List.of(command))
			.isTrue();
		assertThat(process.exitValue()).as("%s: %s", List.of(command), Files.readString(errors)).isZero();
		return stdout;
	}

	// run is null when there is no wasmtime to run it on.
	private static DynamicContainer wasmBackend(String leg, List<Case> cases, @Nullable Callable<String> run) {
		if (run == null) {
			return dynamicContainer(leg,
					Stream.of(dynamicTest("(skipped)", () -> abort("no usable wasmtime on PATH"))));
		}
		return backend(leg, cases, run, List.of());
	}

	// Starts run on a thread of its own and answers its result, rethrowing what it threw.
	private static <T> Callable<T> started(Callable<T> run) {
		FutureTask<T> task = new FutureTask<>(run);
		Thread.ofPlatform().name("clojure-spec-corpus").start(task);
		return () -> {
			try {
				return task.get();
			}
			catch (ExecutionException ex) {
				if (ex.getCause() instanceof Exception cause) {
					throw cause;
				}
				if (ex.getCause() instanceof Error cause) {
					throw cause;
				}
				throw ex;
			}
		};
	}

	// alone: the leg's containers of the cases it runs outside its corpus program
	static DynamicContainer backend(String leg, List<Case> cases, Callable<String> run, List<DynamicNode> alone) {
		List<DynamicNode> tests = new ArrayList<>(alone);
		List<String> actual;
		try {
			actual = splitLines(run.call()).stream().map(ClojureSpecE2eTest::normalizeTestLocation).toList();
		}
		catch (Exception | StackOverflowError ex) {
			tests.add(dynamicTest("(execution failed)", () -> fail(leg + ": " + ex, ex)));
			return dynamicContainer(leg, tests.stream());
		}
		int expectedTotal = cases.stream().mapToInt(c -> c.expectedLines().size()).sum();
		tests.add(dynamicTest("total-line-count",
				() -> assertThat(actual).as("%s produced a different number of output lines than the spec", leg)
					.hasSize(expectedTotal)));
		int offset = 0;
		for (Case c : cases) {
			List<String> expected = c.expectedLines();
			int start = Math.min(offset, actual.size());
			List<String> slice = actual.subList(start, Math.min(offset + expected.size(), actual.size()));
			offset += expected.size();
			tests.add(dynamicTest(c.name(),
					() -> assertThat(slice)
						.as("case '%s' on %s%n--- source ---%n%s--- end source ---", c.name(), leg, c.source())
						.containsExactlyElementsOf(expected)));
		}
		return dynamicContainer(leg, tests.stream());
	}

	private static String interpret(String program) throws Exception {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		CliStack.call("clojure-spec", () -> {
			LispEvaluator evaluator = new LispEvaluator(new PrintStream(out, true, StandardCharsets.UTF_8));
			// the whole program as the command line runs it: a program lowering as it
			// runs keeps its lowering for the run
			for (LispVal form : evaluator.clojureProgram(SourceLanguage.CLOJURE.readClojure(program,
					Features.INTERPRETER, "spec.clj", SourceStandards.DEFAULT, null))) {
				evaluator.eval(form);
			}
			return null;
		});
		return out.toString(StandardCharsets.UTF_8);
	}

	private static String runOnJvm(String program) throws Exception {
		String name = "ClojureSpec";
		JvmSourceCompiler.Result compiled = new JvmSourceCompiler(name).sourceLanguage("clojure")
			.compile(program, null);
		byte[] classBytes = compiled.classBytes();
		// The part classes a program past one class's pool joins travel as runtime
		// classes.
		Map<String, byte[]> parts = new HashMap<>();
		compiled.runtimeClasses()
			.forEach((path, bytes) -> parts.put(path.substring(0, path.length() - ".class".length()).replace('/', '.'),
					bytes));
		ClassLoader loader = new ClassLoader(ClojureSpecE2eTest.class.getClassLoader()) {
			@Override
			protected Class<?> findClass(String n) throws ClassNotFoundException {
				if (n.equals(name)) {
					return defineClass(n, classBytes, 0, classBytes.length);
				}
				byte[] part = parts.get(n);
				if (part != null) {
					return defineClass(n, part, 0, part.length);
				}
				return super.findClass(n);
			}
		};
		Class<?> corpus = loader.loadClass(name);
		// One case naming a lowering verb over computed arguments makes the whole
		// corpus a host: the library unstripped, threads mode, no raw globals.
		if (Stream.of(corpus.getDeclaredMethods()).anyMatch(m -> m.getName().equals(JvmLinkage.IMAGE_METHOD))) {
			throw new IllegalStateException("the JVM corpus compiled as a host class: mark the case that lowers "
					+ "at run time host: so the JVM leg runs it in the host program");
		}
		Method main = corpus.getMethod("main", String[].class);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (var _ = ThreadStdio.out(out)) {
			CliStack.call("clojure-spec", () -> main.invoke(null, (Object) new String[0]));
		}
		return out.toString(StandardCharsets.UTF_8);
	}

	private static String runOnWasm(String program, boolean component) throws Exception {
		CompileFrontendAccess.Program frontend = CompileFrontendAccess.clojure(program, true, component);
		byte[] module = WasmLispCompiler.builder()
			.component(component)
			.runtimeFeatures(frontend.features().names())
			.build()
			.compile(frontend.forms());
		String name = "clojure-spec" + (component ? "-component" : "");
		Path path = workDir.resolve(name + ".wasm");
		Files.write(path, module);
		Path outFile = Files.createTempFile(workDir, name, ".out");
		Path errFile = Files.createTempFile(workDir, name, ".err");
		try {
			Process process = new ProcessBuilder("wasmtime", "run", "--dir", "/tmp", path.toString())
				.redirectOutput(outFile.toFile())
				.redirectError(errFile.toFile())
				.start();
			if (!process.waitFor(300, java.util.concurrent.TimeUnit.SECONDS)) {
				process.destroyForcibly().waitFor();
				throw new IllegalStateException("wasmtime command timed out: " + path);
			}
			String stderr = Files.readString(errFile, StandardCharsets.UTF_8);
			assertThat(process.exitValue()).as("wasmtime exit code: %s", stderr).isZero();
			return Files.readString(outFile, StandardCharsets.UTF_8);
		}
		finally {
			Files.deleteIfExists(outFile);
			Files.deleteIfExists(errFile);
		}
	}

	static Spec loadSpec() throws IOException {
		try (InputStream in = ClojureSpecE2eTest.class.getResourceAsStream(SPEC_RESOURCE)) {
			if (in == null) {
				throw new IOException("missing test resource: " + SPEC_RESOURCE);
			}
			return YamlResources.mapper()
				.readValue(YamlResources.safeReader(new String(in.readAllBytes(), StandardCharsets.UTF_8)), Spec.class);
		}
	}

	/**
	 * A {@code clojure.test} report line with its {@code (file:line)} suffix spelled
	 * {@code (spec.clj:N)}: the position is a lower-time constant (identical on every
	 * backend by construction, and pinned in {@code ClojureLoweringTest}), while its file
	 * differs per leg and its line moves with every case above it in the concatenated
	 * program.
	 */
	static String normalizeTestLocation(String line) {
		return TEST_LOCATION.matcher(line).replaceAll("$1(spec.clj:N)");
	}

	private static final java.util.regex.Pattern TEST_LOCATION = java.util.regex.Pattern
		.compile("^((?:FAIL|ERROR) in \\([^)]*\\) )\\((?:[^()\\s:]+\\.clj|NO_SOURCE_FILE):\\d+\\)$");

	private static List<String> splitLines(String text) {
		if (text.isEmpty()) {
			return List.of();
		}
		List<String> lines = new ArrayList<>(List.of(text.split("\n", -1)));
		if (lines.get(lines.size() - 1).isEmpty()) {
			lines.remove(lines.size() - 1);
		}
		return lines;
	}

}
