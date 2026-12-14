package am.ik.rontolisp.e2e;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import am.ik.maven.ConfigurationNode;
import am.ik.maven.Dependency;
import am.ik.maven.Exclusion;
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
 * brings them, under the exclusions of the way to it. Every other dependency of scope
 * {@code compile}, {@code provided} or {@code system} is a library resolved by Maven's
 * rules, with the exclusions it was declared with and those of the modules' dependencies
 * above it. The project's {@code src/main/resources} goes first on the source path, as
 * the plugin puts {@code target/classes} first. The pom may have a parent, read as Maven
 * reads it (Spring Boot's {@code spring-boot-starter-parent} from the local repository or
 * Central).
 * <p>
 * A module's own {@code provided} dependencies (the nullness annotations) are what javac
 * needs to compile its sources -- a JDK leg does -- and on no source path: the front end
 * drops an annotation whose type it does not have, as javac does reading a class file,
 * and a project depending on the module's jar compiles without them.
 *
 * @param sources the project's {@code src/main/java}
 * @param sourcePath the source path's directories, in order: the project's resources,
 * then each module's sources and resources
 * @param libraries the other libraries, each with its exclusions
 * @param provided what the modules' sources compile against beside those, for a JDK leg's
 * javac
 * @param parameters whether javac compiles {@code src/main/java} with {@code -parameters}
 * ({@link #parameters(MavenProject, Path)}), which the plugin passes on as
 * {@code --java-parameters}
 * @param springBoot the project's {@code groupId:artifactId} where its build runs Spring
 * Boot's {@code process-aot}, which writes the generated sources under that name; else
 * {@code null}
 */
record ExampleProject(Path sources, List<Path> sourcePath, List<Dependency> libraries, List<String> provided,
		boolean parameters, @Nullable String springBoot) {

	private static final Path ROOT = Path.of("").toAbsolutePath();

	private static final Set<String> DIRECT_SCOPES = Set.of("compile", "provided", "system");

	private static final String COMPILER_PLUGIN = "org.apache.maven.plugins:maven-compiler-plugin";

	private static final String SPRING_BOOT_PLUGIN = "org.springframework.boot:spring-boot-maven-plugin";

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
	 * Reads a project's {@code pom.xml}, its parent as Maven reads one.
	 * @param directory the project's directory
	 * @return the project
	 */
	static ExampleProject read(Path directory) {
		return read(directory, null);
	}

	private static ExampleProject read(Path directory, @Nullable String profile) {
		Path project = directory.toAbsolutePath();
		MavenResolver maven = ExamplesE2eTest.mavenResolver();
		List<Path> sourcePath = new ArrayList<>(existing(project.resolve("src/main/resources")));
		List<Dependency> libraries = new ArrayList<>();
		List<String> provided = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		// a module's dependencies, with the exclusions of the way to the module
		record Below(List<Dependency> dependencies, Set<Exclusion> excluded) {
		}
		Deque<Below> pending = new ArrayDeque<>();
		MavenProject root = model(maven, project, profile);
		pending.add(new Below(root.dependencies(), Set.of()));
		boolean direct = true;
		while (!pending.isEmpty()) {
			Below below = pending.removeFirst();
			for (Dependency dependency : below.dependencies()) {
				String scope = dependency.scope().isEmpty() ? "compile" : dependency.scope();
				if (direct ? !DIRECT_SCOPES.contains(scope) : !scope.equals("compile") || dependency.isOptional()) {
					continue;
				}
				if (below.excluded().stream().anyMatch(exclusion -> exclusion.matches(dependency.artifact()))) {
					continue;
				}
				String key = dependency.artifact().groupId() + ":" + dependency.artifact().artifactId();
				if (!seen.add(key)) {
					continue;
				}
				String version = dependency.artifact().version();
				Set<Exclusion> excluded = new LinkedHashSet<>(below.excluded());
				excluded.addAll(dependency.exclusions());
				Path module = ROOT.resolve(dependency.artifact().artifactId());
				Path modulePom = module.resolve("pom.xml");
				String moduleCoordinates = Files.isRegularFile(modulePom) ? coordinatesOf(modulePom) : "";
				if (moduleCoordinates.startsWith(key + ":")) {
					if (!moduleCoordinates.equals(key + ":" + version)) {
						throw new IllegalStateException(project + "/pom.xml asks " + key + ":" + version
								+ ", and this repository's module is " + moduleCoordinates);
					}
					// a starter is a module with no sources
					sourcePath.addAll(existing(module.resolve("src/main/java")));
					sourcePath.addAll(existing(module.resolve("src/main/resources")));
					MavenProject model = model(maven, module, null);
					pending.add(new Below(model.dependencies(), excluded));
					provided.addAll(provided(model));
				}
				else {
					libraries.add(new Dependency(dependency.artifact(), dependency.type(), "compile", null,
							List.copyOf(excluded)));
				}
			}
			direct = false;
		}
		Path pom = project.resolve("pom.xml");
		return new ExampleProject(project.resolve("src/main/java"), sourcePath, List.copyOf(libraries),
				List.copyOf(provided), parameters(root, pom), springBoot(root, pom));
	}

	/**
	 * The other libraries as {@code --java-source-dep} takes them,
	 * {@code groupId:artifactId:version}: a coordinate cannot carry an exclusion, so a
	 * library declared with one is refused here rather than resolved with what it
	 * excludes.
	 * @return the coordinates
	 */
	List<String> coordinates() {
		List<String> coordinates = new ArrayList<>();
		for (Dependency library : this.libraries) {
			if (!library.exclusions().isEmpty()) {
				throw new IllegalStateException(library.artifact() + " is declared with exclusions "
						+ library.exclusions() + ", which --java-source-dep cannot carry: resolve the libraries");
			}
			coordinates.add(library.artifact().groupId() + ":" + library.artifact().artifactId() + ":"
					+ library.artifact().version());
		}
		return coordinates;
	}

	/**
	 * Whether javac compiles {@code src/main/java} with {@code -parameters}, as the Maven
	 * plugin's {@code JavacParameters} reads it: {@code maven-compiler-plugin}'s
	 * configuration -- of the build's plugin, else of the managed one, which configures
	 * the plugin the lifecycle binds (Spring Boot's parent sets {@code <parameters>}
	 * there) --, its {@code default-compile} execution's over its own; else the
	 * {@code maven.compiler.parameters} property the pom sets.
	 */
	private static boolean parameters(MavenProject model, Path pom) {
		Boolean found = null;
		MavenProject.Plugin compiler = plugin(model.plugins(), COMPILER_PLUGIN);
		if (compiler == null) {
			compiler = plugin(model.pluginManagement(), COMPILER_PLUGIN);
		}
		if (compiler != null) {
			found = parametersIn(compiler.configuration());
			for (MavenProject.Execution execution : compiler.executions()) {
				if ("default-compile".equals(execution.id())) {
					Boolean own = parametersIn(execution.configuration());
					found = (own != null) ? own : found;
				}
			}
		}
		return (found != null) ? found : property(pom, "maven.compiler.parameters").equals("true");
	}

	/** What a compiler's configuration says of {@code -parameters}, or {@code null}. */
	private static @Nullable Boolean parametersIn(@Nullable ConfigurationNode configuration) {
		if (configuration == null) {
			return null;
		}
		ConfigurationNode argument = configuration.child("compilerArgument");
		if (argument != null && argument.value() != null
				&& List.of(Objects.requireNonNull(argument.value()).strip().split("\\s+")).contains("-parameters")) {
			return true;
		}
		ConfigurationNode arguments = configuration.child("compilerArgs");
		if (arguments != null && arguments.children()
			.stream()
			.anyMatch(each -> each.value() != null
					&& Objects.requireNonNull(each.value()).strip().equals("-parameters"))) {
			return true;
		}
		ConfigurationNode parameters = configuration.child("parameters");
		return (parameters == null || parameters.value() == null) ? null
				: Boolean.parseBoolean(Objects.requireNonNull(parameters.value()).strip());
	}

	/**
	 * The project's {@code groupId:artifactId} where a build plugin runs Spring Boot's
	 * {@code process-aot}, or {@code null}.
	 */
	private static @Nullable String springBoot(MavenProject model, Path pom) {
		MavenProject.Plugin boot = plugin(model.plugins(), SPRING_BOOT_PLUGIN);
		if (boot == null
				|| boot.executions().stream().noneMatch(execution -> execution.goals().contains("process-aot"))) {
			return null;
		}
		Element project = document(pom);
		String group = child(project, "groupId");
		if (group.isEmpty()) {
			for (Node node = project.getFirstChild(); node != null; node = node.getNextSibling()) {
				if (node instanceof Element element && element.getTagName().equals("parent")) {
					group = child(element, "groupId");
				}
			}
		}
		return group + ":" + child(project, "artifactId");
	}

	private static MavenProject.@Nullable Plugin plugin(List<MavenProject.Plugin> plugins, String key) {
		for (MavenProject.Plugin plugin : plugins) {
			if (key.equals(plugin.groupId() + ":" + plugin.artifactId())) {
				return plugin;
			}
		}
		return null;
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
		for (String coordinate : coordinates()) {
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
		Element project = document(pom);
		return child(project, "groupId") + ":" + child(project, "artifactId") + ":" + child(project, "version");
	}

	// A property the pom's own properties set, or "".
	private static String property(Path pom, String name) {
		for (Node node = document(pom).getFirstChild(); node != null; node = node.getNextSibling()) {
			if (node instanceof Element element && element.getTagName().equals("properties")) {
				return child(element, name);
			}
		}
		return "";
	}

	private static Element document(Path pom) {
		try {
			return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(pom.toFile()).getDocumentElement();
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
