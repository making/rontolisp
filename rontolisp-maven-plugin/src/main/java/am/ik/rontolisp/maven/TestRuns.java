package am.ik.rontolisp.maven;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import am.ik.rontolisp.cli.ProgressLines;
import am.ik.rontolisp.cli.RontoLispCli;
import com.sun.management.HotSpotDiagnosticMXBean;
import org.jspecify.annotations.Nullable;

/**
 * The runs of {@code rontolisp test} a project's tests are -- the whole of what the
 * {@code test} goal does, with no Maven type in sight.
 * <p>
 * Each run is the command line a user types, in a process of its own whose working
 * directory is the project's, as surefire forks one: the interpreter's is
 * {@code rontolisp test}, a compiled backend's is the same command with {@code -o} and
 * then the artifact on {@code java} or {@code wasmtime run}. The tests of a Java project
 * are one run a backend, every test file of the tree in one program; a Lisp project's
 * rove files are a run each, as {@code rontolisp test} takes one rove target.
 */
public final class TestRuns {

	/** What a backend is called in the {@code backends} parameter. */
	public enum Backend {

		/** The interpreter: {@code rontolisp test}. */
		INTERPRETER("the interpreter"),

		/** A class on the JVM: {@code -o Tests.class}, then {@code java}. */
		JVM("the JVM"),

		/** A WASI Preview 1 module: {@code -o tests.wasm}, then {@code wasmtime run}. */
		WASM("WASM Preview 1"),

		/** A WASI 0.3 component: {@code --component}, then {@code wasmtime run}. */
		COMPONENT("the WASI 0.3 component");

		private final String description;

		Backend(String description) {
			this.description = description;
		}

		/**
		 * @param name a backend's name, in any case
		 * @return the backend
		 * @throws IllegalArgumentException for a name of none
		 */
		public static Backend parse(String name) {
			for (Backend backend : values()) {
				if (backend.name().equalsIgnoreCase(name.trim())) {
					return backend;
				}
			}
			throw new IllegalArgumentException(
					"backends: no backend '" + name.trim() + "': interpreter, jvm, wasm or component");
		}

		@Override
		public String toString() {
			return this.description;
		}

	}

	/** surefire's default includes: the test classes a JDK run of the project runs. */
	public static final List<String> JAVA_INCLUDES = List.of("**/Test*.java", "**/*Test.java", "**/*Tests.java",
			"**/*TestCase.java");

	/** surefire's default excludes. */
	public static final List<String> JAVA_EXCLUDES = List.of("**/*$*");

	/** Every file of a Lisp tree; a file is a test file when it defines a test. */
	public static final List<String> LISP_INCLUDES = List.of("**/*.lisp");

	/** A rove test defined in a file, by either of its names. */
	private static final Pattern DEFTEST = Pattern.compile("\\(\\s*(rove:)?deftest\\s", Pattern.CASE_INSENSITIVE);

	/** A test a Java run reports as failed or in error. */
	private static final Pattern JAVA_PROBLEM = Pattern.compile("^(?!Tests run:)(.+) <<< (FAILURE|ERROR)!$");

	/** A test rove's summary lists as failed. */
	private static final Pattern ROVE_FAILED = Pattern.compile("^    - (.+)$");

	/** The name of the class a JVM run compiles to. */
	private static final String CLASS_NAME = "RontolispTests";

	/**
	 * What the sources a program is read from hold at most, in bytes of their files and
	 * jars, for its compile to end before the code of the JIT's top tier has paid for
	 * being made: JUnit, Mockito and a small library are fewer, Spring is more.
	 */
	private static final long FEW_SOURCES = 4_000_000;

	/**
	 * The jars of AssertJ and of what it needs, which a program reads only where its
	 * AssertJ is the project's own.
	 */
	private static final Pattern ASSERTJ = Pattern.compile("(assertj-core|byte-buddy)-.*");

	private final Path baseDirectory;

	private final Path outputDirectory;

	private final String optimize;

	private final Consumer<String> log;

	private final @Nullable Consumer<String> details;

	/**
	 * @param baseDirectory the project's directory, where every process runs
	 * @param outputDirectory where the compiled runs are written
	 * @param optimize the level a compiled backend's run is compiled at
	 * ({@code --optimize})
	 * @param log what is told each line a run prints, and what the run is doing
	 * @param details what is told the command lines and what each stage of a compile made
	 * ({@code --progress=details}), or {@code null} where nobody asks for it
	 */
	public TestRuns(Path baseDirectory, Path outputDirectory, String optimize, Consumer<String> log,
			@Nullable Consumer<String> details) {
		this.baseDirectory = baseDirectory;
		this.outputDirectory = outputDirectory;
		this.optimize = optimize;
		this.log = log;
		this.details = details;
	}

	/**
	 * The test files of a tree: its files whose paths below it match an include and no
	 * exclude, in the order of their paths.
	 * @param tree the tree, which may not exist
	 * @param includes Ant-style patterns ({@code **}{@code /*Test.java})
	 * @param excludes Ant-style patterns
	 * @return the files
	 * @throws IOException if the tree cannot be read
	 */
	public static List<Path> select(Path tree, List<String> includes, List<String> excludes) throws IOException {
		if (!Files.isDirectory(tree)) {
			return List.of();
		}
		List<Pattern> included = includes.stream().map(TestRuns::glob).toList();
		List<Pattern> excluded = excludes.stream().map(TestRuns::glob).toList();
		try (Stream<Path> files = Files.walk(tree)) {
			return files.filter(Files::isRegularFile).filter(file -> {
				String path = tree.relativize(file).toString().replace(File.separatorChar, '/');
				return included.stream().anyMatch(pattern -> pattern.matcher(path).matches())
						&& excluded.stream().noneMatch(pattern -> pattern.matcher(path).matches());
			}).sorted(Comparator.comparing(Path::toString)).toList();
		}
	}

	/**
	 * The rove test files among some files: those defining a test.
	 * @param files the files
	 * @return the ones whose text holds a {@code deftest}
	 * @throws IOException if a file cannot be read
	 */
	public static List<Path> roveFiles(List<Path> files) throws IOException {
		List<Path> tests = new ArrayList<>();
		for (Path file : files) {
			if (file.toString().endsWith(".lisp")
					&& DEFTEST.matcher(Files.readString(file, StandardCharsets.UTF_8)).find()) {
				tests.add(file);
			}
		}
		return tests;
	}

	/**
	 * An Ant-style pattern as a regular expression over a path with {@code /}: a
	 * {@code **}{@code /} is any number of directories, none included, a {@code *} a
	 * name's part, a {@code ?} one of its characters.
	 */
	static Pattern glob(String pattern) {
		String normalized = pattern.trim().replace('\\', '/');
		StringBuilder regex = new StringBuilder();
		for (int i = 0; i < normalized.length(); i++) {
			char c = normalized.charAt(i);
			if (normalized.startsWith("**/", i)) {
				regex.append("(?:.*/)?");
				i += 2;
			}
			else if (normalized.startsWith("**", i)) {
				regex.append(".*");
				i++;
			}
			else if (c == '*') {
				regex.append("[^/]*");
			}
			else if (c == '?') {
				regex.append("[^/]");
			}
			else {
				regex.append(Pattern.quote(String.valueOf(c)));
			}
		}
		return Pattern.compile(regex.toString());
	}

	/**
	 * Runs the tests of Java files, all in one program, on a backend.
	 * @param files the test files, of one tree
	 * @param sourcePath the program's source path: the directories and jars the code
	 * under test and JUnit Jupiter are read from
	 * @param backend the backend
	 * @param ownAssertj whether AssertJ is read from the source path as the project's own
	 * ({@code --assertj-from-source-path}) rather than answered by the Java subset's part
	 * of it
	 * @param parameters whether the parameters keep their names
	 * ({@code --java-parameters})
	 * @return the failure, or {@code null} where every test passed
	 * @throws IOException if a process cannot be started
	 * @throws InterruptedException if interrupted while a process runs
	 */
	public @Nullable String java(List<Path> files, List<Path> sourcePath, Backend backend, boolean ownAssertj,
			boolean parameters) throws IOException, InterruptedException {
		List<String> command = new ArrayList<>(List.of("--java-source-path", joined(sourcePath)));
		if (ownAssertj) {
			command.add("--assertj-from-source-path");
		}
		if (parameters) {
			command.add("--java-parameters");
		}
		for (Path file : files) {
			command.add(file.toString());
		}
		return run(command, compileOptions(sourcePath, ownAssertj, System.getenv()),
				this.outputDirectory.resolve("java"), backend, JAVA_PROBLEM, false);
	}

	/**
	 * The options of the JVM that compiles a program: the JIT's first tier alone where
	 * the sources are few, a quarter less of the time and of the CPU a quarter is left.
	 * What the environment says of the tiers stands: an option of the command line would
	 * win over it.
	 * @param sourcePath the directories and jars the program is read from
	 * @param ownAssertj whether AssertJ is read from them
	 * @param environment the environment the JVM is started in
	 * @return the options
	 * @throws IOException if a directory cannot be read
	 */
	static List<String> compileOptions(List<Path> sourcePath, boolean ownAssertj, Map<String, String> environment)
			throws IOException {
		boolean said = Stream.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS")
			.anyMatch(name -> environment.getOrDefault(name, "").contains("Tiered"));
		if (said || !isVmOption("TieredStopAtLevel")) {
			return List.of();
		}
		long bytes = 0;
		for (Path root : sourcePath) {
			try (Stream<Path> files = Files.exists(root) ? Files.walk(root) : Stream.empty()) {
				bytes += files.map(Path::toFile)
					.filter(file -> file.getName().matches(".*\\.(java|jar)"))
					.filter(file -> ownAssertj || !ASSERTJ.matcher(file.getName()).matches())
					.mapToLong(File::length)
					.sum();
			}
		}
		return bytes <= FEW_SOURCES ? List.of("-XX:TieredStopAtLevel=1") : List.of();
	}

	/** Whether the JVM of this build, which every run is started with, has an option. */
	private static boolean isVmOption(String name) {
		HotSpotDiagnosticMXBean vm = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
		try {
			return vm != null && vm.getVMOption(name) != null;
		}
		catch (IllegalArgumentException ex) {
			return false;
		}
	}

	/**
	 * Runs the tests of a rove file on a backend.
	 * @param file the file
	 * @param tree the tree it is of, which names the directory of its compiled run
	 * @param systemPath the directories searched for a system's {@code .asd}
	 * @param dists the dists {@code ql:quickload} may download from beside quicklisp
	 * @param backend the backend
	 * @return the failure, or {@code null} where every test passed
	 * @throws IOException if a process cannot be started
	 * @throws InterruptedException if interrupted while a process runs
	 */
	public @Nullable String lisp(Path file, Path tree, List<Path> systemPath, List<String> dists, Backend backend)
			throws IOException, InterruptedException {
		List<String> command = new ArrayList<>(List.of(file.toString()));
		if (!systemPath.isEmpty()) {
			command.addAll(List.of("--system-path", joined(systemPath)));
		}
		for (String dist : dists) {
			command.addAll(List.of("--dist", dist));
		}
		String relative = tree.relativize(file).toString().replace(File.separatorChar, '/');
		return run(command, List.of(),
				this.outputDirectory.resolve("lisp").resolve(relative.replaceFirst("\\.lisp$", "")), backend,
				ROVE_FAILED, true);
	}

	/**
	 * {@code rontolisp test} with the arguments, on a backend: the run itself, or its
	 * compile into the directory, in a JVM of the options, and then the artifact.
	 * @return the failure, or {@code null} where the run ended with 0
	 */
	private @Nullable String run(List<String> arguments, List<String> compileOptions, Path directory, Backend backend,
			Pattern problem, boolean summary) throws IOException, InterruptedException {
		String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
		List<String> command = new ArrayList<>(List.of(java));
		if (backend != Backend.INTERPRETER) {
			command.addAll(compileOptions);
		}
		command.addAll(List.of("-cp", rontolispJar(), RontoLispCli.class.getName(), "test"));
		command.addAll(arguments);
		@Nullable List<String> artifact = null;
		Path compiled = null;
		if (backend != Backend.INTERPRETER) {
			Path output = directory.resolve(backend.name().toLowerCase(Locale.ROOT));
			Files.createDirectories(output);
			compiled = output.resolve(backend == Backend.JVM ? CLASS_NAME + ".class" : "tests.wasm");
			command.addAll(List.of("-o", compiled.toString(), "--optimize=" + this.optimize,
					this.details == null ? "--progress" : "--progress=details"));
			if (backend == Backend.COMPONENT) {
				command.add("--component");
			}
			artifact = backend == Backend.JVM ? List.of(java, "-cp", output.toString(), CLASS_NAME)
					: wasmtime(backend, compiled);
		}
		Ended ended = compiled == null ? ran("reading and running the tests", command, problem, summary)
				: compiled(command, compiled, problem, summary);
		if (ended.status() == 0 && artifact != null) {
			ended = ran("running the tests", artifact, problem, summary);
		}
		if (ended.status() == 0) {
			return null;
		}
		String what = ended.problems().isEmpty()
				? (ended.errors().isEmpty() ? "it exited " + ended.status() : String.join("\n", ended.errors()))
				: "failed: " + String.join(", ", ended.problems());
		return "rontolisp test on " + backend + ": " + what;
	}

	/**
	 * What runs a compiled module: the directory a {@code @TempDir} is made in is
	 * preopened, and a component is given the {@code wasi:http} that one whose tests send
	 * requests imports.
	 */
	private static List<String> wasmtime(Backend backend, Path compiled) {
		List<String> command = new ArrayList<>(List.of("wasmtime", "run"));
		if (backend == Backend.COMPONENT) {
			command.addAll(List.of("-S", "http=y"));
		}
		if (Files.isDirectory(Path.of("/tmp"))) {
			command.addAll(List.of("--dir", "/tmp::/tmp"));
		}
		command.add(compiled.toString());
		return command;
	}

	/** What a process said and how it ended. */
	private record Ended(int status, List<String> problems, List<String> errors) {
	}

	/** Compiles the tests to an artifact, telling the stages of the compile. */
	private Ended compiled(List<String> command, Path artifact, Pattern problem, boolean summary)
			throws IOException, InterruptedException {
		long started = System.nanoTime();
		String shown = artifact.startsWith(this.baseDirectory) ? this.baseDirectory.relativize(artifact).toString()
				: artifact.toString();
		this.log.accept("  compiling the tests to " + shown);
		Ended ended = ended(command, problem, summary, true);
		if (ended.status() == 0) {
			this.log.accept("  compiled the tests to " + shown + ": " + WasmProgram.size(artifact) + " in "
					+ ProgressLines.time(System.nanoTime() - started));
		}
		return ended;
	}

	/** Runs the tests, telling how long they run. */
	private Ended ran(String stage, List<String> command, Pattern problem, boolean summary)
			throws IOException, InterruptedException {
		try (ProgressLines progress = new ProgressLines(line -> this.log.accept("  " + line), null)) {
			progress.stage(stage);
			Ended ended = ended(command, problem, summary, false);
			progress.done();
			return ended;
		}
	}

	/**
	 * Runs a process in the project's directory, telling each line it prints: of a
	 * compile, the stage it is in ({@code --progress}) as the build says one.
	 */
	private Ended ended(List<String> command, Pattern problem, boolean summary, boolean compile)
			throws IOException, InterruptedException {
		if (this.details != null) {
			this.details.accept("running " + BinaryCompile.withoutCredentials(String.join(" ", command)));
		}
		Process process;
		try {
			process = new ProcessBuilder(command).directory(this.baseDirectory.toFile())
				.redirectErrorStream(true)
				.start();
		}
		catch (IOException ex) {
			throw new IOException("cannot run " + command.get(0) + ": " + ex.getMessage(), ex);
		}
		process.getOutputStream().close();
		List<String> problems = new ArrayList<>();
		List<String> errors = new ArrayList<>();
		boolean summarized = !summary;
		try (BufferedReader lines = process.inputReader(StandardCharsets.UTF_8)) {
			for (String line; (line = lines.readLine()) != null;) {
				if (compile && line.startsWith(BinaryCompile.PROGRESS)) {
					this.log.accept("  " + line.substring(BinaryCompile.PROGRESS.length()));
					continue;
				}
				if (compile && this.details != null && line.startsWith(BinaryCompile.DETAIL)) {
					this.details.accept("  " + line.substring(BinaryCompile.DETAIL.length()));
					continue;
				}
				this.log.accept(line);
				summarized |= line.equals("Summary:");
				Matcher matched = problem.matcher(line);
				if (summarized && matched.matches()) {
					problems.add(matched.group(1));
				}
				if (line.startsWith("error: ") || line.startsWith("rontolisp: ")) {
					errors.add(line);
				}
			}
		}
		return new Ended(process.waitFor(), problems, errors);
	}

	private static String joined(List<Path> paths) {
		return String.join(File.pathSeparator, paths.stream().map(Path::toString).toList());
	}

	/** The rontolisp this plugin runs, whose command line each run is. */
	private static String rontolispJar() {
		try {
			return Path.of(RontoLispCli.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
		}
		catch (URISyntaxException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
