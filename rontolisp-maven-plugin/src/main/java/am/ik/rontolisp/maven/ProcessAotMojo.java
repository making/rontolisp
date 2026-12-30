package am.ik.rontolisp.maven;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import am.ik.rontolisp.cli.ProgressLines;
import am.ik.rontolisp.java.JavaFastClassFiles;
import org.apache.maven.artifact.DependencyResolutionRequiredException;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.jspecify.annotations.Nullable;

/**
 * Runs Spring Framework's AOT engine on the program's main class where the program is
 * built, as Spring Boot's {@code process-aot} runs it for a native image: the class, a
 * configuration ({@code @Configuration}, {@code @ComponentScan}), is registered on a
 * {@code GenericApplicationContext} refreshed for AOT processing on the JDK running
 * Maven, and what component scanning, conditions and bean definitions decide becomes Java
 * source -- an {@code ApplicationContextInitializer} and the bean definitions, made with
 * no reflection -- beside the runtime hints as reachability metadata, under
 * {@code target/spring-aot/main}. The {@code wasm} goal of the same build compiles both
 * with the program, which takes Spring's way in a native image: it answers GraalVM's
 * {@code org.graalvm.nativeimage.imagecode}, so {@code AotDetector} says to use them. The
 * sources are compiled into {@link #classesDirectory} too, so the jar runs from them on a
 * JDK under {@code -Dspring.aot.enabled=true}, and as before without it.
 * <p>
 * The engine runs in a JVM of its own on the project's class path, from a program of this
 * plugin's ({@code SpringAot.java}) that the JDK's source launcher compiles against the
 * project's Spring Framework. A file it writes as it was keeps its time, so a build that
 * changes nothing compiles nothing again.
 */
@Mojo(name = "process-aot", defaultPhase = LifecyclePhase.PREPARE_PACKAGE, threadSafe = true,
		requiresDependencyResolution = ResolutionScope.COMPILE_PLUS_RUNTIME)
public class ProcessAotMojo extends AbstractMojo {

	/**
	 * The key under which the build's project holds the directories of the generated
	 * sources and resources, which the {@code wasm} goal puts on the program's source
	 * path.
	 */
	static final String GENERATED = ProcessAotMojo.class.getName() + ".generated";

	/**
	 * Spring Boot's Maven plugin, whose {@code process-aot} goal a Spring Boot build
	 * runs.
	 */
	private static final String SPRING_BOOT_PLUGIN = "org.springframework.boot:spring-boot-maven-plugin";

	/** The program the JDK's source launcher runs, a resource beside this class. */
	private static final String DRIVER = "SpringAot.java";

	/** Skips the goal. */
	@Parameter(property = "rontolisp.skip", defaultValue = "false")
	private boolean skip;

	/**
	 * The binary name of the program's main class, the configuration its context is
	 * given: the {@code wasm} goal's.
	 */
	@Parameter(property = "rontolisp.mainClass", required = true)
	private @Nullable String mainClass;

	/** Where javac wrote the project's classes, which the generated classes join. */
	@Parameter(defaultValue = "${project.build.outputDirectory}", required = true)
	private @Nullable File classesDirectory;

	/** The generated Java sources. */
	@Parameter(defaultValue = "${project.build.directory}/spring-aot/main/sources", required = true)
	private @Nullable File generatedSources;

	/** The generated resources: the runtime hints, as reachability metadata. */
	@Parameter(defaultValue = "${project.build.directory}/spring-aot/main/resources", required = true)
	private @Nullable File generatedResources;

	/** The generated class files (CGLIB's, of a proxied configuration). */
	@Parameter(defaultValue = "${project.build.directory}/spring-aot/main/classes", required = true)
	private @Nullable File generatedClasses;

	@Parameter(defaultValue = "${project.build.directory}", readonly = true, required = true)
	private @Nullable File buildDirectory;

	@Parameter(defaultValue = "${project}", readonly = true, required = true)
	private @Nullable MavenProject project;

	@Override
	public void execute() throws MojoExecutionException, MojoFailureException {
		if (this.skip) {
			getLog().info("Skipping Spring's AOT processing (rontolisp.skip)");
			return;
		}
		MavenProject project = required(this.project, "project");
		Path work = required(this.buildDirectory, "buildDirectory").toPath().resolve("rontolisp").resolve("aot");
		List<String> classPath = classPath(project);
		Path sources = path(this.generatedSources);
		Path resources = path(this.generatedResources);
		Path classes = path(this.classesDirectory);
		long started = System.nanoTime();
		getLog().info("Running Spring's AOT engine on " + this.mainClass);
		try (ProgressLines progress = new ProgressLines(line -> getLog().info("  " + line), null)) {
			progress.stage("generating the bean definitions");
			String initializer = generate(driver(work), classPath, work.resolve("staging"));
			boolean changed = sync(work.resolve("staging").resolve("sources"), sources);
			sync(work.resolve("staging").resolve("resources"), resources);
			sync(work.resolve("staging").resolve("classes"), path(this.generatedClasses));
			if (changed || !compiled(sources, classes)) {
				progress.stage("compiling the generated sources with javac");
				// the sources name the classes the engine wrote (CGLIB's of a proxied
				// configuration), which join the classes directory after them
				List<String> compileClassPath = new ArrayList<>(List.of(path(this.generatedClasses).toString()));
				compileClassPath.addAll(classPath);
				compile(sources, compileClassPath, classes,
						project.getProperties().getProperty("maven.compiler.release"));
			}
			copy(path(this.generatedClasses), classes);
			progress.done();
			List<Path> generated = files(sources);
			getLog().info("Spring's AOT engine generated " + initializer + " in " + sources + ": " + generated.size()
					+ " sources, " + files(resources).size() + " resources and "
					+ files(path(this.generatedClasses)).size() + " classes in "
					+ ProgressLines.time(System.nanoTime() - started));
			generated.forEach(source -> getLog().debug("  " + sources.relativize(source)));
		}
		catch (IOException ex) {
			throw new MojoExecutionException("Spring's AOT processing failed: " + ex.getMessage(), ex);
		}
		project.setContextValue(GENERATED, List.of(sources, resources));
	}

	/**
	 * The generated sources and resources a {@code process-aot} of the build wrote: this
	 * goal's, or, where the project's {@code spring-boot-maven-plugin} has an execution
	 * of its own {@code process-aot}, the sources that one generates (its
	 * {@code generatedSources}) -- the resources Spring Boot's goal copies into the
	 * classes directory itself, the source path's first entry. None where the build has
	 * neither.
	 */
	@SuppressWarnings("unchecked")
	static List<Path> generated(MavenProject project) {
		Object generated = project.getContextValue(GENERATED);
		if (generated instanceof List<?> directories) {
			return (List<Path>) directories;
		}
		Plugin springBoot = project.getPlugin(SPRING_BOOT_PLUGIN);
		if (springBoot == null) {
			return List.of();
		}
		for (PluginExecution execution : springBoot.getExecutions()) {
			if (execution.getGoals().contains("process-aot")) {
				String sources = configured(execution.getConfiguration());
				if (sources == null) {
					sources = configured(springBoot.getConfiguration());
				}
				Path directory = (sources != null) ? Path.of(sources)
						: Path.of(project.getBuild().getDirectory(), "spring-aot", "main", "sources");
				return List.of(project.getBasedir().toPath().resolve(directory));
			}
		}
		return List.of();
	}

	/**
	 * The {@code generatedSources} a configuration of Spring Boot's goal names, if any.
	 */
	private static @Nullable String configured(@Nullable Object configuration) {
		if (configuration instanceof Xpp3Dom dom) {
			Xpp3Dom sources = dom.getChild("generatedSources");
			if (sources != null && sources.getValue() != null && !sources.getValue().isBlank()) {
				return sources.getValue().strip();
			}
		}
		return null;
	}

	/** The project's compile and runtime class path, javac's and the JVM's. */
	private static List<String> classPath(MavenProject project) throws MojoExecutionException {
		Set<String> entries = new LinkedHashSet<>();
		try {
			entries.addAll(project.getCompileClasspathElements());
			entries.addAll(project.getRuntimeClasspathElements());
		}
		catch (DependencyResolutionRequiredException ex) {
			throw new MojoExecutionException("the class path is not resolved: " + ex.getMessage(), ex);
		}
		return List.copyOf(entries);
	}

	/** {@code SpringAot.java}, written out for the source launcher. */
	private static Path driver(Path work) throws IOException {
		Path driver = work.resolve(DRIVER);
		try (InputStream in = Objects.requireNonNull(ProcessAotMojo.class.getResourceAsStream(DRIVER), DRIVER)) {
			byte[] text = in.readAllBytes();
			if (!Files.isRegularFile(driver) || !Arrays.equals(Files.readAllBytes(driver), text)) {
				Files.createDirectories(work);
				Files.write(driver, text);
			}
		}
		return driver;
	}

	/**
	 * Runs the engine on the class path into {@code staging}, whose directories it
	 * clears.
	 * @return the initializer's name, the last line it printed
	 */
	private String generate(Path driver, List<String> classPath, Path staging)
			throws IOException, MojoFailureException {
		MavenProject project = required(this.project, "project");
		String main = required(this.mainClass, "mainClass");
		List<String> command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
				String.join(File.pathSeparator, classPath), driver.toString(), main,
				staging.resolve("sources").toString(), staging.resolve("resources").toString(),
				staging.resolve("classes").toString(), project.getGroupId(), project.getArtifactId());
		getLog().debug("running " + String.join(" ", command));
		Process process = new ProcessBuilder(command).redirectErrorStream(true)
			.redirectInput(ProcessBuilder.Redirect.from(new File(isWindows() ? "NUL" : "/dev/null")))
			.start();
		// a line is said as it is printed, but for the last so far: the last of all is
		// the
		// initializer's name, or part of what a failure says
		List<String> output = new ArrayList<>();
		try (var lines = process.inputReader(StandardCharsets.UTF_8)) {
			for (String line; (line = lines.readLine()) != null;) {
				if (!output.isEmpty()) {
					getLog().info(output.get(output.size() - 1));
				}
				output.add(line);
			}
		}
		int status;
		try {
			status = process.waitFor();
		}
		catch (InterruptedException ex) {
			process.destroyForcibly();
			Thread.currentThread().interrupt();
			throw new IOException("interrupted", ex);
		}
		if (status != 0 || output.isEmpty()) {
			throw new MojoFailureException(
					"Spring's AOT engine failed on " + main + " (exit " + status + "):\n" + String.join("\n", output));
		}
		return output.get(output.size() - 1);
	}

	/**
	 * Makes {@code target} hold what {@code source} holds: a file whose bytes differ is
	 * written, one no longer there deleted, and one alike left with its time.
	 * @return whether anything changed
	 */
	static boolean sync(Path source, Path target) throws IOException {
		boolean changed = false;
		Set<Path> kept = new java.util.HashSet<>();
		for (Path file : files(source)) {
			Path to = target.resolve(source.relativize(file).toString());
			kept.add(to);
			changed |= write(file, to);
		}
		for (Path file : files(target)) {
			if (!kept.contains(file)) {
				Files.delete(file);
				changed = true;
			}
		}
		return changed;
	}

	/** Copies the files of {@code source} that differ into {@code target}. */
	private static void copy(Path source, Path target) throws IOException {
		for (Path file : files(source)) {
			write(file, target.resolve(source.relativize(file).toString()));
		}
	}

	/**
	 * Writes {@code file}'s bytes to {@code to} where they differ; whether it did. A
	 * CGLIB {@code FastClass} is written with its indexes in one order
	 * ({@link JavaFastClassFiles}), which the engine writes in another on every run, so
	 * one source gives one class file.
	 */
	private static boolean write(Path file, Path to) throws IOException {
		byte[] bytes = Files.readAllBytes(file);
		if (file.getFileName().toString().endsWith(".class")) {
			bytes = JavaFastClassFiles.canonical(bytes);
		}
		if (Files.isRegularFile(to) && Arrays.equals(Files.readAllBytes(to), bytes)) {
			return false;
		}
		Files.createDirectories(Objects.requireNonNull(to.getParent()));
		Files.write(to, bytes);
		return true;
	}

	/** Whether every generated source has its class in {@code classes}. */
	private static boolean compiled(Path sources, Path classes) throws IOException {
		for (Path source : files(sources)) {
			String name = sources.relativize(source).toString();
			if (name.endsWith(".java") && !Files
				.isRegularFile(classes.resolve(name.substring(0, name.length() - ".java".length()) + ".class"))) {
				return false;
			}
		}
		return true;
	}

	/** javac of the generated sources into {@code classes}, on the class path. */
	private static void compile(Path sources, List<String> classPath, Path classes, @Nullable String release)
			throws IOException, MojoFailureException {
		List<String> arguments = new ArrayList<>(List.of("-d", classes.toString(), "-cp",
				String.join(File.pathSeparator, classPath), "-proc:none", "-encoding", "UTF-8"));
		if (release != null && !release.isBlank()) {
			arguments.addAll(List.of("--release", release.strip()));
		}
		files(sources).stream().map(Path::toString).filter(name -> name.endsWith(".java")).forEach(arguments::add);
		JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
		if (javac == null) {
			throw new MojoFailureException(
					"Maven runs on a JRE: the sources Spring's AOT engine generated compile with a JDK's javac");
		}
		if (javac.run(null, null, null, arguments.toArray(String[]::new)) != 0) {
			throw new MojoFailureException(
					"the sources Spring's AOT engine generated in " + sources + " do not compile");
		}
	}

	/**
	 * The regular files below a directory, in the order of their paths; none for none.
	 */
	private static List<Path> files(Path directory) throws IOException {
		if (!Files.isDirectory(directory)) {
			return List.of();
		}
		try (Stream<Path> tree = Files.walk(directory)) {
			return tree.filter(Files::isRegularFile).sorted(Comparator.comparing(Path::toString)).toList();
		}
	}

	private static boolean isWindows() {
		return System.getProperty("os.name", "").startsWith("Windows");
	}

	private static Path path(@Nullable File file) {
		return Objects.requireNonNull(file, "a directory is required").toPath();
	}

	private static <T> T required(@Nullable T value, String name) {
		return Objects.requireNonNull(value, name + " is required");
	}

}
