package am.ik.rontolisp.maven;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import am.ik.rontolisp.cli.ProgressLines;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.DependencyResolutionRequiredException;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Component;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.collection.CollectRequest;
import org.eclipse.aether.graph.Dependency;
import org.eclipse.aether.resolution.ArtifactRequest;
import org.eclipse.aether.resolution.ArtifactResolutionException;
import org.eclipse.aether.resolution.ArtifactResult;
import org.eclipse.aether.resolution.DependencyRequest;
import org.eclipse.aether.resolution.DependencyResolutionException;
import org.jspecify.annotations.Nullable;

/**
 * Runs the project's tests with {@code rontolisp test}, on the program rontolisp makes,
 * as surefire runs them on a JDK: a JDK's green run is no proof of the compiled program.
 * <p>
 * A project with a {@code src/test/lisp} tree is a Lisp project: each of its files that
 * defines a rove test is a run. Any other project's tests are its Java ones, the files of
 * {@code src/test/java} surefire's includes and excludes select, run as one program
 * against JUnit Jupiter compiled from the sources jars of the project's test
 * dependencies. Each run is a process of its own in the project's directory, on each
 * backend {@link #backends} names. The application contexts of Spring's tests are made
 * ready by Spring's AOT engine first, as for a native image's.
 * <p>
 * <strong>Bound to {@code test}</strong>, after surefire. A failed test fails the build
 * with its name; {@code -DskipTests}, {@code -Dmaven.test.skip=true} and
 * {@code -Drontolisp.skip=true} skip the goal.
 */
@Mojo(name = "test", defaultPhase = LifecyclePhase.TEST, threadSafe = true,
		requiresDependencyResolution = ResolutionScope.TEST)
public class TestMojo extends AbstractEngineMojo {

	/** The scopes javac compiles {@code src/test/java} against. */
	private static final Set<String> SOURCE_SCOPES = Set.of(Artifact.SCOPE_COMPILE, Artifact.SCOPE_PROVIDED,
			Artifact.SCOPE_SYSTEM, Artifact.SCOPE_TEST);

	/** How many files of a run are named. */
	private static final int FILES_NAMED = 10;

	/** Skips the goal. */
	@Parameter(property = "rontolisp.skip", defaultValue = "false")
	private boolean skip;

	/** Skips the goal, as it skips surefire. */
	@Parameter(property = "skipTests", defaultValue = "false")
	private boolean skipTests;

	/** Skips the goal, as it skips the tests' compile and surefire. */
	@Parameter(property = "maven.test.skip", defaultValue = "false")
	private boolean mavenTestSkip;

	/**
	 * The backends the tests run on, each a run: {@code interpreter}, {@code jvm},
	 * {@code wasm} (WASI Preview 1) and {@code component} (WASI 0.3); the two last need
	 * {@code wasmtime} on {@code PATH}. The interpreter by default, the quickest: it has
	 * no compile.
	 */
	@Parameter(property = "rontolisp.backends")
	private List<String> backends = new ArrayList<>();

	/**
	 * {@code --optimize}: the level a compiled backend's tests are compiled at --
	 * {@code off}, {@code default}, {@code size} or {@code closed}. {@code off} by
	 * default: a module run once is not worth the time the levels take to make it small.
	 * It is a property of its own, as a level of the program's need not be one its tests
	 * run at: {@code closed} assumes one thread, where a test's client and server are
	 * two.
	 */
	@Parameter(property = "rontolisp.testOptimize", defaultValue = "off")
	private String optimize = "off";

	/** The Java test tree: the source tree of the program the tests are. */
	@Parameter(defaultValue = "${project.build.testSourceDirectory}", required = true)
	private @Nullable File testSourceDirectory;

	/** The Lisp test tree, whose presence makes the project a Lisp one. */
	@Parameter(defaultValue = "${project.basedir}/src/test/lisp", required = true)
	private @Nullable File lispTestSourceDirectory;

	/** The Lisp source set, searched for a system's {@code .asd} with the test tree. */
	@Parameter(defaultValue = "${project.basedir}/src/main/lisp", required = true)
	private @Nullable File lispSourceDirectory;

	/**
	 * The test files of the tree, as surefire's: Ant-style patterns of their paths below
	 * it. surefire's default for Java ({@code **}{@code /Test*.java},
	 * {@code **}{@code /*Test.java}, {@code **}{@code /*Tests.java},
	 * {@code **}{@code /*TestCase.java}), every {@code .lisp} for Lisp.
	 */
	@Parameter
	private List<String> includes = new ArrayList<>();

	/**
	 * The files of the tree left out, as surefire's: {@code **}{@code /*$*} for Java by
	 * default, none for Lisp.
	 */
	@Parameter
	private List<String> excludes = new ArrayList<>();

	/**
	 * {@code --java-source-path}: directories and sources jars searched before the
	 * dependencies' sources jars.
	 */
	@Parameter
	private List<File> javaSourcePath = new ArrayList<>();

	/**
	 * {@code --assertj-from-source-path}: the Java tests' AssertJ is the project's own,
	 * compiled from the sources jar of its dependency as JUnit Jupiter is, instead of the
	 * Java subset's part of it -- every check and every message AssertJ's own, at the
	 * cost of a run several times larger and slower to compile.
	 */
	@Parameter(property = "rontolisp.assertjFromSourcePath", defaultValue = "false")
	private boolean assertjFromSourcePath;

	/**
	 * {@code --java-parameters}: the Java tests' parameters, and those of the code under
	 * test, keep their names, as javac's {@code -parameters} keeps them. Unset, what the
	 * project's {@code maven-compiler-plugin} compiles {@code src/test/java} with.
	 */
	@Parameter(property = "rontolisp.javaParameters")
	private @Nullable Boolean javaParameters;

	/** {@code --system-path}: further directories a Lisp test's systems are found in. */
	@Parameter
	private List<String> systemPath = new ArrayList<>();

	/** {@code --dist}: the dists {@code ql:quickload} may download from. */
	@Parameter
	private List<String> dists = new ArrayList<>();

	@Parameter(defaultValue = "${project.build.directory}/rontolisp/test", readonly = true, required = true)
	private @Nullable File outputDirectory;

	@Parameter(defaultValue = "${project.build.outputDirectory}", readonly = true, required = true)
	private @Nullable File classesDirectory;

	@Parameter(defaultValue = "${project.build.testOutputDirectory}", readonly = true, required = true)
	private @Nullable File testClassesDirectory;

	@Parameter(defaultValue = "${project}", readonly = true, required = true)
	private @Nullable MavenProject project;

	@Parameter(defaultValue = "${repositorySystemSession}", readonly = true, required = true)
	private @Nullable RepositorySystemSession repositorySession;

	@Component
	private @Nullable RepositorySystem repositorySystem;

	/** Whether this run of the goal said that the backend is the default. */
	private boolean defaultSaid;

	@Override
	public void execute() throws MojoExecutionException, MojoFailureException {
		if (this.skip || this.skipTests || this.mavenTestSkip) {
			getLog().info("Tests are skipped (rontolisp test)");
			return;
		}
		List<TestRuns.Backend> chosen = new ArrayList<>();
		try {
			for (String names : this.backends.isEmpty() ? List.of(TestRuns.Backend.INTERPRETER.name())
					: this.backends) {
				for (String name : names.split(",")) {
					if (!name.isBlank()) {
						chosen.add(TestRuns.Backend.parse(name));
					}
				}
			}
		}
		catch (IllegalArgumentException ex) {
			throw new MojoFailureException(ex.getMessage(), ex);
		}
		MavenProject project = required(this.project, "project");
		TestRuns runs = new TestRuns(project.getBasedir().toPath(),
				required(this.outputDirectory, "outputDirectory").toPath(), this.optimize, getLog()::info,
				getLog().isDebugEnabled() ? getLog()::debug : null);
		Path lispTree = required(this.lispTestSourceDirectory, "lispTestSourceDirectory").toPath();
		List<String> failures = new ArrayList<>();
		try {
			if (Files.isDirectory(lispTree)) {
				lisp(runs, lispTree, chosen, failures);
			}
			else {
				java(runs, chosen, failures);
			}
		}
		catch (IOException ex) {
			throw new MojoExecutionException("rontolisp test: " + ex.getMessage(), ex);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new MojoExecutionException("rontolisp test was interrupted", ex);
		}
		if (!failures.isEmpty()) {
			throw new MojoFailureException(String.join("\n", failures));
		}
	}

	private void java(TestRuns runs, List<TestRuns.Backend> backends, List<String> failures)
			throws IOException, InterruptedException, MojoExecutionException, MojoFailureException {
		Path tree = required(this.testSourceDirectory, "testSourceDirectory").toPath();
		List<Path> files = TestRuns.select(tree, this.includes.isEmpty() ? TestRuns.JAVA_INCLUDES : this.includes,
				this.excludes.isEmpty() ? TestRuns.JAVA_EXCLUDES : this.excludes);
		if (files.isEmpty()) {
			getLog().info("No tests to run (rontolisp test).");
			return;
		}
		List<Path> sourcePath = sourcePath(tree, springContexts(tree, files));
		sourcePath.forEach(root -> getLog().debug("source path: " + root));
		String properties = asksForTheBinary() ? null : TestRuns.settingProperties(System.getenv());
		engine(runs, backends, properties == null ? null
				: properties + " sets system properties, which a JVM has and the native binary has not");
		for (TestRuns.Backend backend : backends) {
			started(backend, files.size() + " file" + (files.size() == 1 ? "" : "s") + " of "
					+ required(this.project, "project").getBasedir().toPath().relativize(tree));
			getLog().info("  files: " + named(tree, files));
			String failure = runs.java(files, sourcePath, backend, this.assertjFromSourcePath,
					this.javaParameters != null ? this.javaParameters
							: JavacParameters.of(required(this.project, "project"), "default-testCompile"));
			if (failure != null) {
				failures.add(failure);
			}
		}
	}

	/**
	 * Has the rontolisp native binary do what a JVM does otherwise, where the conditions
	 * of the {@code wasm} goal find one: what took long in a JVM, after which it is
	 * downloaded unasked, is a compile of that goal's or a run of these.
	 * @param interpretedByAJvm why the binary, though it compiles the tests, does not run
	 * the interpreter's, or {@code null} where it runs those too
	 */
	private void engine(TestRuns runs, List<TestRuns.Backend> backends, @Nullable String interpretedByAJvm)
			throws MojoFailureException {
		if (interpretedByAJvm != null && backends.contains(TestRuns.Backend.INTERPRETER)) {
			getLog().debug("a JVM interprets the tests: " + interpretedByAJvm);
		}
		boolean compiles = backends.stream().anyMatch(backend -> backend != TestRuns.Backend.INTERPRETER);
		runs.by(nativeBinary(compiles ? null : interpretedByAJvm,
				WasmProgram
					.longestInTheJvm(Path.of(required(this.project, "project").getBuild().getDirectory(), "rontolisp")),
				TestRuns.JVM), interpretedByAJvm == null, line -> getLog().warn(line));
	}

	/**
	 * Says that a run starts: on which backend, of what. The first run on the default
	 * backend says how to choose another.
	 */
	private void started(TestRuns.Backend backend, String what) {
		getLog().info("rontolisp test on " + backend + ": " + what);
		if (this.backends.isEmpty() && !this.defaultSaid) {
			this.defaultSaid = true;
			getLog().info("  (the default; -Drontolisp.backends=component, wasm or jvm runs them compiled)");
		}
	}

	/** The files of a run, below their tree; of many, the first few. */
	private String named(Path tree, List<Path> files) {
		List<String> names = files.stream().map(file -> tree.relativize(file).toString()).toList();
		if (names.size() <= FILES_NAMED) {
			return String.join(", ", names);
		}
		names.forEach(name -> getLog().debug("  " + name));
		return String.join(", ", names.subList(0, FILES_NAMED)) + " and " + (names.size() - FILES_NAMED) + " more";
	}

	private void lisp(TestRuns runs, Path tree, List<TestRuns.Backend> backends, List<String> failures)
			throws IOException, InterruptedException, MojoFailureException {
		List<Path> files = TestRuns.roveFiles(
				TestRuns.select(tree, this.includes.isEmpty() ? TestRuns.LISP_INCLUDES : this.includes, this.excludes));
		if (files.isEmpty()) {
			getLog().info("No tests to run (rontolisp test).");
			return;
		}
		List<Path> systemPath = new ArrayList<>();
		Path sources = required(this.lispSourceDirectory, "lispSourceDirectory").toPath();
		if (Files.isDirectory(sources)) {
			systemPath.add(sources);
		}
		systemPath.add(tree);
		for (String directory : this.systemPath) {
			systemPath.add(Path.of(directory));
		}
		systemPath.forEach(directory -> getLog().debug("system path: " + directory));
		engine(runs, backends, "a rove file may call Java classes the native binary does not hold");
		for (TestRuns.Backend backend : backends) {
			for (Path file : files) {
				started(backend, required(this.project, "project").getBasedir().toPath().relativize(file).toString());
				String failure = runs.lisp(file, tree, systemPath, this.dists, backend);
				if (failure != null) {
					failures.add(failure);
				}
			}
		}
	}

	/**
	 * The directories of what Spring's AOT engine generates for the application contexts
	 * the tests ask for, in a project whose tests have Spring's TestContext framework: a
	 * compiled program scans no class path for components and makes no class where it
	 * runs, so its contexts are the ones a native image's tests load. What a
	 * {@code process-test-aot} of Spring Boot's plugin wrote in this build is taken --
	 * its resources and classes are among the test classes --, else the engine runs here
	 * ({@code SpringTestAot.java}).
	 */
	private List<Path> springContexts(Path tree, List<Path> files)
			throws IOException, MojoExecutionException, MojoFailureException {
		MavenProject project = required(this.project, "project");
		Path testClasses = required(this.testClassesDirectory, "testClassesDirectory").toPath();
		if (dependency(project, "org.springframework", "spring-test") == null || !Files.isDirectory(testClasses)) {
			return List.of();
		}
		Path generated = ProcessAotMojo.springBoot(project, "process-test-aot", "test");
		if (generated != null && Files.isDirectory(generated)) {
			return List.of(generated);
		}
		Path work = required(this.outputDirectory, "outputDirectory").toPath().resolve("spring-aot");
		List<Path> directories = List.of(work.resolve("sources"), work.resolve("resources"), work.resolve("classes"));
		List<String> arguments = new ArrayList<>(List.of(testClasses.toString()));
		directories.forEach(directory -> arguments.add(directory.toString()));
		arguments.addAll(List.of(project.getGroupId(), project.getArtifactId()));
		for (Path file : files) {
			String name = tree.relativize(file).toString();
			arguments.add(name.substring(0, name.length() - ".java".length()).replace(File.separatorChar, '.'));
		}
		long started = System.nanoTime();
		getLog().info("Running Spring's AOT engine on the application contexts of the tests");
		String classes = SpringAotEngine.run("SpringTestAot.java", work, project.getBasedir().toPath(),
				engineClassPath(project), arguments, "the application contexts of the tests", getLog());
		getLog().info("Spring's AOT engine made the application contexts of " + classes + " test class"
				+ (classes.equals("1") ? "" : "es") + " in " + work + " in "
				+ ProgressLines.time(System.nanoTime() - started));
		return directories.stream().filter(Files::isDirectory).toList();
	}

	/**
	 * The tests' class path, with the launcher of the JUnit Platform, by which Spring's
	 * engine finds the test classes, and JUnit Jupiter's engine where the project leaves
	 * them to surefire, which brings its own.
	 */
	private List<String> engineClassPath(MavenProject project) throws MojoExecutionException {
		List<String> entries;
		try {
			entries = new ArrayList<>(project.getTestClasspathElements());
		}
		catch (DependencyResolutionRequiredException ex) {
			throw new MojoExecutionException("the class path is not resolved: " + ex.getMessage(), ex);
		}
		for (List<String> each : List.of(
				List.of("org.junit.platform", "junit-platform-launcher", "junit-platform-commons"),
				List.of("org.junit.jupiter", "junit-jupiter-engine", "junit-jupiter-api"))) {
			Artifact beside = dependency(project, each.get(0), each.get(2));
			if (beside == null || dependency(project, each.get(0), each.get(1)) != null) {
				continue;
			}
			CollectRequest collected = new CollectRequest(
					new Dependency(new DefaultArtifact(each.get(0), each.get(1), "jar", beside.getVersion()),
							Artifact.SCOPE_RUNTIME),
					project.getRemoteProjectRepositories());
			try {
				for (ArtifactResult found : required(this.repositorySystem, "repositorySystem")
					.resolveDependencies(required(this.repositorySession, "repositorySession"),
							new DependencyRequest(collected, null))
					.getArtifactResults()) {
					if (dependency(project, found.getArtifact().getGroupId(),
							found.getArtifact().getArtifactId()) == null) {
						entries.add(found.getArtifact().getFile().toString());
					}
				}
			}
			catch (DependencyResolutionException ex) {
				throw new MojoExecutionException("cannot resolve " + each.get(0) + ":" + each.get(1) + ":"
						+ beside.getVersion() + ", by which Spring's AOT engine finds the tests: " + ex.getMessage(),
						ex);
			}
		}
		return entries;
	}

	/** The project's dependency of a name, if it has it. */
	private static @Nullable Artifact dependency(MavenProject project, String groupId, String artifactId) {
		for (Artifact artifact : project.getArtifacts()) {
			if (artifact.getGroupId().equals(groupId) && artifact.getArtifactId().equals(artifactId)) {
				return artifact;
			}
		}
		return null;
	}

	/**
	 * The source path of the Java tests, in the order of surefire's class path: the
	 * project's test resources and resources, what Spring's AOT engine generated, the
	 * project's sources, {@link #javaSourcePath}, then the sources jar of each dependency
	 * javac compiles the tests against.
	 */
	private List<Path> sourcePath(Path tree, List<Path> generated) {
		List<Path> roots = new ArrayList<>();
		for (File directory : List.of(required(this.testClassesDirectory, "testClassesDirectory"),
				required(this.classesDirectory, "classesDirectory"))) {
			if (directory.isDirectory()) {
				roots.add(directory.toPath());
			}
		}
		roots.addAll(generated);
		MavenProject project = required(this.project, "project");
		List<String> sourceRoots = new ArrayList<>(project.getCompileSourceRoots());
		sourceRoots.addAll(project.getTestCompileSourceRoots());
		for (String root : sourceRoots) {
			Path path = Path.of(root);
			if (Files.isDirectory(path) && !path.toAbsolutePath().normalize().equals(tree.toAbsolutePath().normalize())
					&& !roots.contains(path)) {
				roots.add(path);
			}
		}
		for (File entry : this.javaSourcePath) {
			roots.add(entry.toPath());
		}
		for (Artifact artifact : project.getArtifacts()) {
			if (!SOURCE_SCOPES.contains(artifact.getScope()) || !artifact.getArtifactHandler().isAddedToClasspath()) {
				continue;
			}
			ArtifactRequest request = new ArtifactRequest(new DefaultArtifact(artifact.getGroupId(),
					artifact.getArtifactId(), "sources", "jar", artifact.getVersion()),
					project.getRemoteProjectRepositories(), null);
			try {
				roots.add(required(this.repositorySystem, "repositorySystem")
					.resolveArtifact(required(this.repositorySession, "repositorySession"), request)
					.getArtifact()
					.getFile()
					.toPath());
			}
			catch (ArtifactResolutionException ex) {
				// javac needs only the class file, and the tests may never reach a class
				// of it: one they do is refused there, by name
				getLog().warn("no sources jar for " + artifact.getId()
						+ ": its classes are not there for the tests to compile (" + ex.getMessage() + ")");
			}
		}
		return roots;
	}

	private static <T> T required(@Nullable T value, String name) {
		return Objects.requireNonNull(value, name + " is required");
	}

}
