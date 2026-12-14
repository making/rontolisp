package am.ik.rontolisp.e2e;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import am.ik.maven.Artifact;
import am.ik.maven.ConfigurationNode;
import am.ik.maven.Dependency;
import am.ik.maven.MavenProject;
import am.ik.maven.MavenResolutionException;
import am.ik.maven.MavenResolver;
import org.jspecify.annotations.Nullable;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * A Java example that is a Maven project ({@code examples/java/<name>/pom.xml}): the
 * libraries its pom names, handed to the command line in the place of the plugin's
 * resolution, so a test compiles the example with exactly what {@code mvn package}
 * compiles it with, and a version is written in the pom alone.
 * <p>
 * A dependency that is a module of this repository -- a directory at the root named by
 * its artifact id, whose pom has its coordinates -- is read from that directory's
 * {@code src/main/java} and {@code src/main/resources}: develop's sources, not the last
 * deployed SNAPSHOT, and no network. Its own compile dependencies follow it, as Maven
 * brings them. Every other dependency of scope {@code compile}, {@code provided} or
 * {@code system} is a coordinate for {@code --java-source-dep}. The project's resources
 * go first on the source path, as the plugin puts {@code target/classes} first: its pom's
 * resource directories and those {@code build-helper-maven-plugin}'s {@code add-resource}
 * adds, as {@code add-source} adds source directories -- a profile's, a profile on.
 * <p>
 * A build that runs the plugin's {@code runtime-hints} goal has its reachability metadata
 * made as the goal makes it ({@link #runtimeHints(List, Path)}), the plugin's own program
 * run on the project's classes.
 * <p>
 * A module's own {@code provided} dependencies (the nullness annotations) are what javac
 * needs to compile its sources -- a JDK leg does -- and on no source path: the front end
 * drops an annotation whose type it does not have, as javac does reading a class file,
 * and a project depending on the module's jar compiles without them.
 *
 * @param sources the project's {@code src/main/java}
 * @param sourceRoots the project's source directories: {@code sources}, then those
 * {@code add-source} adds
 * @param resources the project's resource directories that exist
 * @param sourcePath the source path's directories, in order: the project's resources,
 * then each module's sources and resources
 * @param coordinates the other libraries, {@code groupId:artifactId:version}
 * @param provided what the modules' sources compile against beside those, for a JDK leg's
 * javac
 * @param parameters whether the pom's {@code maven.compiler.parameters} property is
 * {@code true}: javac's {@code -parameters}, which the plugin passes on as
 * {@code --java-parameters}
 * @param artifact the project's {@code groupId:artifactId:version}
 * @param runtimeHints whether the build runs the plugin's {@code runtime-hints} goal
 */
record ExampleProject(Path sources, List<Path> sourceRoots, List<Path> resources, List<Path> sourcePath,
		List<String> coordinates, List<String> provided, boolean parameters, String artifact, boolean runtimeHints) {

	private static final Path ROOT = Path.of("").toAbsolutePath();

	/** The program of the plugin's {@code runtime-hints} goal, in this checkout. */
	static final Path HINTS_DRIVER = ROOT.resolve(Path.of("rontolisp-maven-plugin", "src", "main", "resources", "am",
			"ik", "rontolisp", "maven", "SpringHints.java"));

	private static final Set<String> DIRECT_SCOPES = Set.of("compile", "provided", "system");

	/**
	 * The project a file of a {@code src/main/java} belongs to.
	 * @param file a source file
	 * @return the project, or empty when the file is no Maven project's
	 */
	static Optional<ExampleProject> containing(Path file) {
		return containing(file, null);
	}

	/**
	 * The project a file of a {@code src/main/java} belongs to, its pom read with a
	 * profile on.
	 * @param file a source file
	 * @param profile the id of a profile of the pom, which the pom activates by the
	 * property of that name ({@code mvn -D<id>} as well as {@code -P<id>}); {@code null}
	 * for none
	 * @return the project, or empty when the file is no Maven project's
	 */
	static Optional<ExampleProject> containing(Path file, @Nullable String profile) {
		for (Path dir = file.toAbsolutePath().getParent(); dir != null; dir = dir.getParent()) {
			if (dir.endsWith(Path.of("src", "main", "java"))) {
				Path project = dir.resolve("../../..").normalize();
				return Files.isRegularFile(project.resolve("pom.xml")) ? Optional.of(read(project, profile))
						: Optional.empty();
			}
		}
		return Optional.empty();
	}

	/**
	 * Reads a project's {@code pom.xml}: a standalone project, with no parent.
	 * @param directory the project's directory
	 * @return the project
	 */
	static ExampleProject read(Path directory) {
		return read(directory, null);
	}

	private static ExampleProject read(Path directory, @Nullable String profile) {
		Path project = directory.toAbsolutePath();
		MavenResolver maven = ExamplesE2eTest.mavenResolver();
		MavenProject pom = model(maven, project, profile);
		List<Path> sourceRoots = new ArrayList<>(List.of(project.resolve("src/main/java")));
		List<Path> resources = new ArrayList<>();
		for (String resource : pom.resourceDirectories()) {
			resources.addAll(existing(project.resolve(resource)));
		}
		boolean runtimeHints = false;
		for (MavenProject.Plugin plugin : pom.plugins()) {
			for (MavenProject.Execution execution : plugin.executions()) {
				if ("build-helper-maven-plugin".equals(plugin.artifactId())) {
					added(execution, "add-source", "sources", null)
						.forEach(source -> sourceRoots.addAll(existing(project.resolve(source))));
					added(execution, "add-resource", "resources", "directory")
						.forEach(resource -> resources.addAll(existing(project.resolve(resource))));
				}
				runtimeHints |= "rontolisp-maven-plugin".equals(plugin.artifactId())
						&& execution.goals().contains("runtime-hints");
			}
		}
		List<Path> sourcePath = new ArrayList<>(resources);
		List<String> coordinates = new ArrayList<>();
		List<String> provided = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		Deque<List<Dependency>> pending = new ArrayDeque<>();
		pending.add(pom.dependencies());
		boolean direct = true;
		while (!pending.isEmpty()) {
			for (Dependency dependency : pending.removeFirst()) {
				String scope = dependency.scope().isEmpty() ? "compile" : dependency.scope();
				if (direct ? !DIRECT_SCOPES.contains(scope) : !scope.equals("compile") || dependency.isOptional()) {
					continue;
				}
				String key = dependency.artifact().groupId() + ":" + dependency.artifact().artifactId();
				if (!seen.add(key)) {
					continue;
				}
				String version = dependency.artifact().version();
				Path module = ROOT.resolve(dependency.artifact().artifactId());
				Path modulePom = module.resolve("pom.xml");
				String moduleCoordinates = Files.isRegularFile(modulePom) ? coordinatesOf(modulePom) : "";
				if (moduleCoordinates.startsWith(key + ":")) {
					if (!moduleCoordinates.equals(key + ":" + version)) {
						throw new IllegalStateException(project + "/pom.xml asks " + key + ":" + version
								+ ", and this repository's module is " + moduleCoordinates);
					}
					sourcePath.add(module.resolve("src/main/java"));
					sourcePath.addAll(existing(module.resolve("src/main/resources")));
					MavenProject model = model(maven, module, null);
					pending.add(model.dependencies());
					provided.addAll(provided(model));
				}
				else {
					coordinates.add(key + ":" + version);
				}
			}
			direct = false;
		}
		return new ExampleProject(project.resolve("src/main/java"), List.copyOf(sourceRoots), List.copyOf(resources),
				sourcePath, List.copyOf(coordinates), List.copyOf(provided),
				property(project.resolve("pom.xml"), "maven.compiler.parameters").equals("true"),
				coordinatesOf(project.resolve("pom.xml")), runtimeHints);
	}

	/**
	 * The directories an execution of {@code build-helper-maven-plugin} adds by a goal:
	 * each child of its configuration's list, or that child's own child of a name.
	 */
	private static List<String> added(MavenProject.Execution execution, String goal, String list,
			@Nullable String child) {
		ConfigurationNode configuration = execution.configuration();
		ConfigurationNode items = (configuration != null) ? configuration.child(list) : null;
		if (!execution.goals().contains(goal) || items == null) {
			return List.of();
		}
		List<String> added = new ArrayList<>();
		for (ConfigurationNode item : items.children()) {
			ConfigurationNode named = (child != null) ? item.child(child) : item;
			if (named != null && named.value() != null) {
				added.add(named.value());
			}
		}
		return added;
	}

	/**
	 * The jars of the project's libraries: what its coordinates bring at run time, and
	 * what the modules compile against.
	 * @return the jars' paths
	 * @throws MavenResolutionException when one cannot be had
	 */
	List<String> jars() throws MavenResolutionException {
		MavenResolver maven = ExamplesE2eTest.mavenResolver();
		List<Dependency> dependencies = new ArrayList<>();
		for (String coordinate : this.coordinates) {
			dependencies.add(Dependency.of(Artifact.parse(coordinate)));
		}
		List<String> jars = new ArrayList<>();
		for (Artifact artifact : maven.resolve(dependencies, List.of()).runtimeClassPath()) {
			jars.add(maven.artifact(artifact).toString());
		}
		for (String coordinate : this.provided) {
			jars.add(maven.artifact(Artifact.parse(coordinate)).toString());
		}
		return jars;
	}

	/**
	 * The reachability metadata the plugin's {@code runtime-hints} goal writes for the
	 * project, made as the goal makes it: the project's resources copied and its sources
	 * compiled by javac into a classes directory -- a module's sources from the source
	 * path, as javac finds them --, and the goal's program run on it.
	 * @param libraries the class path's entries the project compiles and runs against
	 * @param work a directory of the caller's, which gets {@code classes} and
	 * {@code runtime-hints}
	 * @return the directory of the metadata, an entry of the source path after the
	 * project's resources
	 * @throws IOException when javac or the program fails
	 */
	Path runtimeHints(List<String> libraries, Path work) throws IOException {
		Path classes = Files.createDirectories(work.resolve("classes"));
		for (Path resources : this.resources) {
			try (Stream<Path> files = Files.walk(resources)) {
				for (Path file : files.filter(Files::isRegularFile).toList()) {
					Path to = classes.resolve(resources.relativize(file).toString());
					Files.createDirectories(to.getParent());
					Files.copy(file, to, StandardCopyOption.REPLACE_EXISTING);
				}
			}
		}
		String classPath = String.join(File.pathSeparator, libraries);
		List<String> javac = new ArrayList<>(
				List.of(Path.of(System.getProperty("java.home"), "bin", "javac").toString(), "-d", classes.toString(),
						"-proc:none", "-encoding", "UTF-8", "-cp", classPath, "-sourcepath",
						String.join(File.pathSeparator, this.sourcePath.stream().map(Path::toString).toList())));
		if (this.parameters) {
			javac.add("-parameters");
		}
		for (Path root : this.sourceRoots) {
			try (Stream<Path> files = Files.walk(root)) {
				files.filter(file -> file.toString().endsWith(".java"))
					.sorted()
					.forEach(file -> javac.add(file.toString()));
			}
		}
		run(javac);
		String[] artifact = this.artifact.split(":");
		Path hints = work.resolve("runtime-hints");
		run(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
				classes + File.pathSeparator + classPath, HINTS_DRIVER.toString(), classes.toString(), hints.toString(),
				artifact[0], artifact[1]));
		return hints;
	}

	/** Runs a command to its end, failing with what it printed where it fails. */
	private static void run(List<String> command) throws IOException {
		Process process = new ProcessBuilder(command).redirectErrorStream(true)
			.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")))
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		try {
			if (process.waitFor() != 0) {
				throw new IOException(String.join(" ", command) + " failed:\n" + output);
			}
		}
		catch (InterruptedException ex) {
			process.destroyForcibly();
			Thread.currentThread().interrupt();
			throw new IOException("interrupted", ex);
		}
	}

	/**
	 * What a module of this repository compiles its sources against and does not bring:
	 * its {@code provided} dependencies.
	 * @param sources a directory of a source path: a module's {@code src/main/java}, or
	 * any other, which has none
	 * @return their coordinates
	 */
	static List<String> provided(Path sources) {
		Path directory = sources.toAbsolutePath();
		if (!directory.endsWith(Path.of("src", "main", "java"))) {
			return List.of();
		}
		Path module = directory.resolve("../../..").normalize();
		return Files.isRegularFile(module.resolve("pom.xml"))
				? provided(model(ExamplesE2eTest.mavenResolver(), module, null)) : List.of();
	}

	private static List<String> provided(MavenProject module) {
		List<String> provided = new ArrayList<>();
		for (Dependency dependency : module.dependencies()) {
			if (dependency.scope().equals("provided") && !dependency.isOptional()) {
				provided.add(dependency.artifact().groupId() + ":" + dependency.artifact().artifactId() + ":"
						+ dependency.artifact().version());
			}
		}
		return provided;
	}

	/**
	 * The command line's options: {@code --java-source-path}, a {@code --java-source-dep}
	 * a coordinate, and {@code --java-parameters} where the pom compiles with
	 * {@code -parameters}.
	 * @return the options
	 */
	List<String> options() {
		List<String> options = new ArrayList<>();
		if (!this.sourcePath.isEmpty()) {
			options.add("--java-source-path");
			options.add(String.join(File.pathSeparator, this.sourcePath.stream().map(Path::toString).toList()));
		}
		for (String coordinate : this.coordinates) {
			options.add("--java-source-dep");
			options.add(coordinate);
		}
		if (this.parameters) {
			options.add("--java-parameters");
		}
		return options;
	}

	private static MavenProject model(MavenResolver maven, Path directory, @Nullable String profile) {
		Map<String, String> properties = new HashMap<>(Map.of("project.basedir", directory.toString()));
		if (profile != null) {
			properties.put(profile, "true");
		}
		try {
			return maven.project(directory.resolve("pom.xml"), properties);
		}
		catch (MavenResolutionException ex) {
			throw new IllegalStateException(directory + "/pom.xml cannot be read: " + ex.getMessage(), ex);
		}
	}

	// A module's own groupId:artifactId:version: its pom has no parent.
	private static String coordinatesOf(Path pom) {
		try {
			Element project = DocumentBuilderFactory.newInstance()
				.newDocumentBuilder()
				.parse(pom.toFile())
				.getDocumentElement();
			return child(project, "groupId") + ":" + child(project, "artifactId") + ":" + child(project, "version");
		}
		catch (Exception ex) {
			throw new IllegalStateException(pom + " cannot be read: " + ex.getMessage(), ex);
		}
	}

	// A property the pom's own properties set, or "".
	private static String property(Path pom, String name) {
		try {
			Element project = DocumentBuilderFactory.newInstance()
				.newDocumentBuilder()
				.parse(pom.toFile())
				.getDocumentElement();
			for (Node node = project.getFirstChild(); node != null; node = node.getNextSibling()) {
				if (node instanceof Element element && element.getTagName().equals("properties")) {
					return child(element, name);
				}
			}
			return "";
		}
		catch (Exception ex) {
			throw new IllegalStateException(pom + " cannot be read: " + ex.getMessage(), ex);
		}
	}

	private static String child(Element parent, String name) {
		for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
			if (node instanceof Element element && element.getTagName().equals(name)) {
				return element.getTextContent().strip();
			}
		}
		return "";
	}

	private static List<Path> existing(Path directory) {
		return Files.isDirectory(directory) ? List.of(directory) : List.of();
	}

}
