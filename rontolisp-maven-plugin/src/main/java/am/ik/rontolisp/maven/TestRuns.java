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

	/** What a run is of, which says how it reports its tests. */
	private enum Tests {

		/** JUnit's: a line for each test that failed, and the sums at the end. */
		JAVA("^(?!Tests run:)(.+) <<< (FAILURE|ERROR)!$",
				"^Tests run: \\d+, Failures: \\d+, Errors: \\d+, Skipped: \\d+$"),

		/** Rove's: a summary at the end, with a line for each test that failed. */
		ROVE("^    - (.+)$", "^Summary:$");

		private final Pattern failed;

		private final Pattern reported;

		Tests(String failed, String reported) {
			this.failed = Pattern.compile(failed);
			this.reported = Pattern.compile(reported);
		}

	}

	/** What starts the line saying why rontolisp made nothing of the tests. */
	private static final String ERROR = "error: ";

	/** The name of the class a JVM run compiles to. */
	private static final String CLASS_NAME = "RontolispTests";

	/**
	 * What the interpreter is given ahead of a run of tests. The stack it has of its own
	 * holds fewer calls than a JDK's thread may of a recursion run once, and by the
	 * native binary, whose frames are larger than those of a JVM's JIT compiler, fewer
	 * than in a JVM.
	 */
	private static final String STACK = "--stack=64";

	/** The variables a JVM reads options from. */
	private static final List<String> JVM_OPTIONS = List.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS");

	/** An option that sets a system property, or a file of options that may. */
	private static final Pattern PROPERTY = Pattern.compile("(^|[\\s\"'])(-D|@)");

	/** What few sources hold at most, in bytes of their files and jars ({@link #few}). */
	private static final long FEW_SOURCES = 4_000_000;

	/**
	 * The jars of AssertJ and of what it needs, which a program reads only where its
	 * AssertJ is the project's own.
	 */
	private static final Pattern ASSERTJ = Pattern.compile("(assertj-core|byte-buddy)-.*");

	/** The JVM a run is in, as a line of the build names it. */
	static final String JVM = "a JVM of its own";

	/**
	 * What has a JVM print what the build reads: in the encoding of the environment, a C
	 * locale's, a letter that is none of ASCII's is a question mark.
	 */
	private static final List<String> UTF_8 = List.of("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8");

	private final Path baseDirectory;

	private final Path outputDirectory;

	private final String optimize;

	private final Consumer<String> log;

	private final @Nullable Consumer<String> details;

	/** The native binary that does what a JVM does otherwise, or {@code null}. */
	private @Nullable NativeBinary binary;

	/** Whether the binary runs the interpreter's tests too, and not only compiles. */
	private boolean interprets;

	/** What is told why a run the binary was given is a JVM's. */
	private Consumer<String> declined = line -> {
	};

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
	 * Has the rontolisp native binary do what a JVM does otherwise: the same artifacts
	 * and the same lines, with no JIT compiler to warm up. What it does not end as a
	 * compile or a run ends is done again in a JVM, as if there were no binary.
	 * @param binary the binary, or {@code null} for a JVM
	 * @param interprets whether it runs the interpreter's tests too, and not only
	 * compiles those of the other backends
	 * @param declined what is told that a JVM takes the binary's place, and why
	 * @return these runs
	 */
	TestRuns by(@Nullable NativeBinary binary, boolean interprets, Consumer<String> declined) {
		this.binary = binary;
		this.interprets = interprets;
		this.declined = declined;
		return this;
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
		return run(command, compileOptions(few(sourcePath, ownAssertj), System.getenv()),
				this.outputDirectory.resolve("java"), backend, Tests.JAVA);
	}

	/**
	 * Whether the sources a program is read from are few: JUnit, Mockito and a small
	 * library, which are read before a JIT compiler has paid for its code. Spring's are
	 * not.
	 * @param sourcePath the directories and jars the program is read from
	 * @param ownAssertj whether AssertJ is read from them
	 * @return whether they are
	 * @throws IOException if a directory cannot be read
	 */
	static boolean few(List<Path> sourcePath, boolean ownAssertj) throws IOException {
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
		return bytes <= FEW_SOURCES;
	}

	/**
	 * The options of the JVM that compiles a program: the JIT's first tier alone where
	 * the sources are few, a quarter less of the time and of the CPU a quarter is left.
	 * What the environment says of the tiers stands: an option of the command line would
	 * win over it.
	 * @param few whether the sources of the program are few
	 * @param environment the environment the JVM is started in
	 * @return the options
	 */
	static List<String> compileOptions(boolean few, Map<String, String> environment) {
		boolean said = JVM_OPTIONS.stream().anyMatch(name -> environment.getOrDefault(name, "").contains("Tiered"));
		return few && !said && isVmOption("TieredStopAtLevel") ? List.of("-XX:TieredStopAtLevel=1") : List.of();
	}

	/**
	 * What sets system properties for every JVM of the environment: tests that reach the
	 * network run by a proxy's, or trust a store's certificates, which the native binary
	 * does not read there.
	 * @param environment the environment the tests run in
	 * @return the variable's name, or {@code null}
	 */
	static @Nullable String settingProperties(Map<String, String> environment) {
		for (String name : JVM_OPTIONS) {
			if (PROPERTY.matcher(environment.getOrDefault(name, "")).find()) {
				return name;
			}
		}
		return null;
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
				Tests.ROVE);
	}

	/**
	 * {@code rontolisp test} with the arguments, on a backend: the run itself, or its
	 * compile into the directory, in a JVM of the options or by the native binary, and
	 * then the artifact.
	 * @return the failure, or {@code null} where the run ended with 0
	 */
	private @Nullable String run(List<String> arguments, List<String> compileOptions, Path directory, Backend backend,
			Tests tests) throws IOException, InterruptedException {
		List<String> test = new ArrayList<>(List.of("test"));
		test.addAll(arguments);
		Ended ended;
		if (backend == Backend.INTERPRETER) {
			NativeBinary interpreter = this.interprets ? this.binary : null;
			this.log.accept("  interpreter: " + NativeBinary.shown(interpreter, "interprets", JVM));
			test.addFirst(STACK);
			long started = System.nanoTime();
			ended = ran("reading and running the tests", interpreter == null ? null : interpreter.command(test),
					inAJvm(List.of(), test), tests);
			if (this.interprets && interpreter == null && ended.reported()) {
				Files.createDirectories(directory);
				WasmProgram.tookInTheJvm(directory.resolve("interpreter.status"), seconds(started));
			}
		}
		else {
			Path output = directory.resolve(backend.name().toLowerCase(Locale.ROOT));
			Files.createDirectories(output);
			Path compiled = output.resolve(backend == Backend.JVM ? CLASS_NAME + ".class" : "tests.wasm");
			test.addAll(List.of("-o", compiled.toString(), "--optimize=" + this.optimize,
					this.details == null ? "--progress" : "--progress=details"));
			if (backend == Backend.COMPONENT) {
				test.add("--component");
			}
			ended = compiled(test, compileOptions, compiled, tests);
			if (ended.status() == 0) {
				ended = ran("running the tests", null, backend == Backend.JVM
						? java(List.of(), output.toString(), CLASS_NAME) : wasmtime(backend, compiled), tests);
			}
		}
		if (ended.status() == 0) {
			return null;
		}
		String what = ended.problems().isEmpty()
				? (ended.errors().isEmpty() ? "it exited " + ended.status() : String.join("\n", ended.errors()))
				: "failed: " + String.join(", ", ended.problems());
		return "rontolisp test on " + backend + ": " + what;
	}

	/** The rontolisp of the plugin with the arguments, in a JVM of the options. */
	private static List<String> inAJvm(List<String> options, List<String> arguments) {
		List<String> command = new ArrayList<>(java(options, rontolispJar(), RontoLispCli.class.getName()));
		command.addAll(arguments);
		return command;
	}

	/** A class run by the JVM the build runs on. */
	private static List<String> java(List<String> options, String classPath, String mainClass) {
		List<String> command = new ArrayList<>();
		command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
		command.addAll(UTF_8);
		command.addAll(options);
		command.addAll(List.of("-cp", classPath, mainClass));
		return command;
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

	/**
	 * What a process said and how it ended.
	 *
	 * @param status its status
	 * @param problems the tests that failed
	 * @param errors why rontolisp made nothing of the tests
	 * @param reported whether it told how the tests went
	 */
	private record Ended(int status, List<String> problems, List<String> errors, boolean reported) {

		/**
		 * Whether it ended as rontolisp ends, and not as a process that was ended or ran
		 * out of memory.
		 */
		boolean asRontolisp() {
			return this.status == 0 || this.status == 2 || this.status == 1
					&& (this.reported || this.errors.stream().anyMatch(line -> line.startsWith(ERROR)));
		}

	}

	/**
	 * Compiles the tests to an artifact, telling the stages of the compile and, where no
	 * native binary was there to make it, noting how long it took in a JVM.
	 */
	private Ended compiled(List<String> test, List<String> options, Path artifact, Tests tests)
			throws IOException, InterruptedException {
		long started = System.nanoTime();
		String shown = artifact.startsWith(this.baseDirectory) ? this.baseDirectory.relativize(artifact).toString()
				: artifact.toString();
		this.log.accept("  compiler: " + NativeBinary.shown(this.binary, "compiles", JVM));
		this.log.accept("  compiling the tests to " + shown);
		Ended ended = ended(this.binary == null ? null : this.binary.command(test), inAJvm(options, test), tests, true);
		long took = System.nanoTime() - started;
		if (ended.status() == 0) {
			if (this.binary == null) {
				WasmProgram.tookInTheJvm(artifact.resolveSibling(artifact.getFileName() + ".status"), seconds(started));
			}
			this.log.accept("  compiled the tests to " + shown + ": " + WasmProgram.size(artifact) + " in "
					+ ProgressLines.time(took));
		}
		return ended;
	}

	/** Runs the tests, telling how long they run. */
	private Ended ran(String stage, @Nullable List<String> byTheBinary, List<String> command, Tests tests)
			throws IOException, InterruptedException {
		try (ProgressLines progress = new ProgressLines(line -> this.log.accept("  " + line), null)) {
			progress.stage(stage);
			Ended ended = ended(byTheBinary, command, tests, false);
			progress.done();
			return ended;
		}
	}

	/**
	 * Runs the native binary where it does what the command does, and the command where
	 * it does not, or where the binary does not start or does not end as rontolisp ends
	 * -- or refuses a rove file, whose macros may call a Java class that a JVM has and
	 * the binary does not hold.
	 */
	private Ended ended(@Nullable List<String> byTheBinary, List<String> command, Tests tests, boolean compile)
			throws IOException, InterruptedException {
		if (byTheBinary != null) {
			String reason;
			try {
				Ended ended = ended(byTheBinary, tests, compile);
				if (ended.status() == 0 || tests == Tests.JAVA && ended.asRontolisp()) {
					return ended;
				}
				reason = byTheBinary.get(0) + (ended.asRontolisp() ? " refused the tests" : " ended with status "
						+ ended.status() + " and no " + (compile ? "error of the compile" : "report of the tests"));
			}
			catch (IOException ex) {
				reason = String.valueOf(ex.getMessage());
			}
			this.declined.accept((compile ? "compiling" : "interpreting") + " in " + JVM + ": " + reason);
		}
		return ended(command, tests, compile);
	}

	/**
	 * Runs a process in the project's directory, telling each line it prints: of a
	 * compile, the stage it is in ({@code --progress}) as the build says one.
	 */
	private Ended ended(List<String> command, Tests tests, boolean compile) throws IOException, InterruptedException {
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
		boolean reported = false;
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
				reported |= tests.reported.matcher(line).matches();
				Matcher failed = tests.failed.matcher(line);
				if (failed.matches() && (reported || tests == Tests.JAVA)) {
					problems.add(failed.group(1));
				}
				if (line.startsWith(ERROR) || line.startsWith("rontolisp: ")) {
					errors.add(line);
				}
			}
		}
		return new Ended(process.waitFor(), problems, errors, reported);
	}

	/** The whole seconds since a time of {@link System#nanoTime()}. */
	private static long seconds(long started) {
		return (System.nanoTime() - started) / 1_000_000_000L;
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
