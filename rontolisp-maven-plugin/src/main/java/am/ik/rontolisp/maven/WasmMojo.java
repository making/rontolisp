package am.ik.rontolisp.maven;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import am.ik.rontolisp.Version;
import am.ik.rontolisp.cli.WasmSourceCompiler;
import am.ik.rontolisp.codegen.wasm.WasmReportLocations;
import am.ik.rontolisp.compiler.HostBoundary;
import am.ik.rontolisp.compiler.OptimizeLevel;
import am.ik.rontolisp.eval.StartupImage;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.plugin.AbstractMojo;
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
import org.eclipse.aether.resolution.ArtifactRequest;
import org.eclipse.aether.resolution.ArtifactResolutionException;
import org.jspecify.annotations.Nullable;

/**
 * Compiles the program {@code src/main/java} holds, from its main class, to a
 * {@code .wasm} module or component (or a native executable), through the front end for
 * an experimental subset of the Java language -- the compile {@code rontolisp
 * app/Main.java -o out.wasm} runs, in process. With no main class the program is the
 * classes {@code @WitExport} marks in {@code src/main/java}, found as the compile finds
 * them: a component exporting their worlds.
 * <p>
 * <strong>Bound to {@code package}</strong>: {@code src/main/java} still compiles with
 * javac and its tests still run in surefire, so the same sources run on a JDK; the module
 * is one more artifact of the build, beside the jar.
 * <p>
 * The front end reads source, so a library the program uses is read from its sources jar,
 * as {@code --java-source-dep} reads one: each compile, provided and system dependency's,
 * asked of the project's repositories, after {@link #javaSourcePath}'s entries. A
 * dependency that has none is a warning, and a class of it the program reaches is refused
 * by name, as the command line refuses it. The resources the program reads
 * ({@code Main.class.getResourceAsStream("app.properties")}) are those of
 * {@link #classesDirectory}, where the resources plugin has copied (and filtered) the
 * project's resource directories, searched ahead of everything else on the source path --
 * javac's class path order. Where the build's {@code process-aot} goal ran Spring's AOT
 * engine -- this plugin's, or Spring Boot's own for a Spring Boot application --, the
 * sources and the reachability metadata it generated come next, so the program starts
 * from them. Every parameter is a CLI flag under its camel-cased name.
 */
@Mojo(name = "wasm", defaultPhase = LifecyclePhase.PACKAGE, threadSafe = true,
		requiresDependencyResolution = ResolutionScope.COMPILE)
public class WasmMojo extends AbstractMojo {

	/** The scopes javac compiles {@code src/main/java} against. */
	private static final Set<String> SOURCE_SCOPES = Set.of(Artifact.SCOPE_COMPILE, Artifact.SCOPE_PROVIDED,
			Artifact.SCOPE_SYSTEM);

	/** Skips the goal. */
	@Parameter(property = "rontolisp.skip", defaultValue = "false")
	private boolean skip;

	/**
	 * The binary name of the class the program starts at ({@code app.Main} is the file
	 * {@code app/Main.java} under {@link #sourceDirectory}). Unset, the program has no
	 * {@code main}: its entry points are the {@code @WitExport} classes of
	 * {@link #sourceDirectory}, which a component ({@link #component}) exports.
	 */
	@Parameter(property = "rontolisp.mainClass")
	private @Nullable String mainClass;

	/** The root of the source tree the program is read from. */
	@Parameter(defaultValue = "${project.build.sourceDirectory}", required = true)
	private @Nullable File sourceDirectory;

	/**
	 * The directory the project's resources are read from, the class path's first entry:
	 * {@code target/classes}, where {@code process-resources} has copied them (filtering,
	 * includes and excludes applied) beside the classes javac wrote. It is searched ahead
	 * of {@link #javaSourcePath} and the dependencies, and left out when it does not
	 * exist.
	 */
	@Parameter(defaultValue = "${project.build.outputDirectory}")
	private @Nullable File classesDirectory;

	/**
	 * The output: {@code ${project.build.directory}/${project.build.finalName}.wasm} by
	 * default, without the {@code .wasm} under {@code native}.
	 */
	@Parameter(property = "rontolisp.outputFile")
	private @Nullable File outputFile;

	@Parameter(defaultValue = "${project.build.directory}", readonly = true, required = true)
	private @Nullable File buildDirectory;

	@Parameter(defaultValue = "${project.build.finalName}", readonly = true, required = true)
	private @Nullable String finalName;

	/** {@code --component}: a WASI 0.3 component. */
	@Parameter(property = "rontolisp.component", defaultValue = "false")
	private boolean component;

	/** {@code --no-wasi}: a reactor module that imports no WASI. */
	@Parameter(property = "rontolisp.noWasi", defaultValue = "false")
	private boolean noWasi;

	/**
	 * {@code --optimize}: {@code default}, {@code size}, {@code closed} or {@code off}.
	 */
	@Parameter(property = "rontolisp.optimize", defaultValue = "default")
	private String optimize = "default";

	/** {@code --simd}: native v128 kernels. */
	@Parameter(property = "rontolisp.simd", defaultValue = "false")
	private boolean simd;

	/** {@code --host-random}: {@code random_get} from a host import. */
	@Parameter(property = "rontolisp.hostRandom", defaultValue = "false")
	private boolean hostRandom;

	/** {@code --host-output}: standard output and error to a host import. */
	@Parameter(property = "rontolisp.hostOutput", defaultValue = "false")
	private boolean hostOutput;

	/** {@code --host-fetch}: fetches through a host import. */
	@Parameter(property = "rontolisp.hostFetch", defaultValue = "false")
	private boolean hostFetch;

	/**
	 * {@code --host-sockets}: sockets through the host's, on a {@code --no-wasi} module.
	 */
	@Parameter(property = "rontolisp.hostSockets", defaultValue = "false")
	private boolean hostSockets;

	/** {@code --host-timer}: the host waits for the module, through JSPI. */
	@Parameter(property = "rontolisp.hostTimer", defaultValue = "false")
	private boolean hostTimer;

	/**
	 * {@code --wasi-logging}: a Java program's log records to the host's wasi:logging.
	 */
	@Parameter(property = "rontolisp.wasiLogging", defaultValue = "false")
	private boolean wasiLogging;

	/** {@code --reentrant}: overlapped JSPI calls. */
	@Parameter(property = "rontolisp.reentrant", defaultValue = "false")
	private boolean reentrant;

	/** {@code --host-boundary}: the {@code --no-wasi} module's body boundary. */
	@Parameter(property = "rontolisp.hostBoundary")
	private @Nullable String hostBoundary;

	/** {@code --report-locations}: the location lines of the uncaught report. */
	@Parameter(property = "rontolisp.reportLocations")
	private @Nullable String reportLocations;

	/** {@code --emit-wit}: the component's world beside the output. */
	@Parameter(property = "rontolisp.emitWit", defaultValue = "false")
	private boolean emitWit;

	/** {@code --emit-js-glue}: the host glue beside the output. */
	@Parameter(property = "rontolisp.emitJsGlue", defaultValue = "false")
	private boolean emitJsGlue;

	/**
	 * {@code --emit-worker-entry}: the Cloudflare Worker's {@code index.js} beside the
	 * glue, written only where none is there (implies {@link #emitJsGlue}).
	 */
	@Parameter(property = "rontolisp.emitWorkerEntry", defaultValue = "false")
	private boolean emitWorkerEntry;

	/**
	 * How much of its host a Java program's start-up may take where the program is
	 * compiled ({@code -Drontolisp.startup-image}), which a {@link #noWasi} module or a
	 * {@link #component} at {@code closed} can have: {@code auto} (unset, the rule) ends
	 * a start-up at a question of the environment, the arguments, the files or the zone
	 * and keeps the clock only where a second run shows the image does not depend on it;
	 * {@code config} answers the environment, the arguments, the files and the zone as a
	 * host granting nothing does (the build's), and declines a clock-dependent image with
	 * a warning naming where; {@code all} as {@code config} but keeps a clock-dependent
	 * image with a warning, whatever its module's size, compiled once; {@code off} leaves
	 * every start-up to its module. {@code true} and {@code false} are aliases of
	 * {@code all} and {@code off}.
	 */
	@Parameter(property = "rontolisp.startupImage")
	private @Nullable String startupImage;

	/**
	 * The build's clock, {@code project.build.outputTimestamp}: what a Java program's
	 * start-up that runs where the program is compiled ({@link #startupImage}) reads as
	 * the time, as {@code SOURCE_DATE_EPOCH} sets it for the command line, so that two
	 * builds of one source are one module. Unset (or one character, Maven's "not
	 * reproducible"), the environment's {@code SOURCE_DATE_EPOCH}, and the machine's
	 * clock where that is not set either.
	 */
	@Parameter(defaultValue = "${project.build.outputTimestamp}")
	private @Nullable String outputTimestamp;

	/**
	 * {@code --native}: a native executable, the module precompiled into a runner.
	 * {@code <native>}: the field cannot carry a keyword's name.
	 */
	@Parameter(alias = "native", property = "rontolisp.native", defaultValue = "false")
	private boolean nativeExecutable;

	/** {@code --native-target}: the executable's platform, the host's by default. */
	@Parameter(property = "rontolisp.nativeTarget")
	private @Nullable String nativeTarget;

	/** {@code --native-cpu}: the executable's CPU level, {@code baseline} by default. */
	@Parameter(property = "rontolisp.nativeCpu")
	private @Nullable String nativeCpu;

	/** {@code --dynamic}: late binding. */
	@Parameter(property = "rontolisp.dynamic", defaultValue = "false")
	private boolean dynamic;

	/** {@code --no-prune}: keep every spliced library definition. */
	@Parameter(property = "rontolisp.noPrune", defaultValue = "false")
	private boolean noPrune;

	/** {@code --warnings-as-errors}: fail the build on a warning about the program. */
	@Parameter(property = "rontolisp.warningsAsErrors", defaultValue = "false")
	private boolean warningsAsErrors;

	/**
	 * {@code --java-parameters}: the program's parameters keep their names, as javac's
	 * {@code -parameters} keeps them. Unset, what the project's
	 * {@code maven-compiler-plugin} compiles {@code src/main/java} with: on where its
	 * {@code <parameters>} is {@code true} or {@code -parameters} is among its
	 * {@code <compilerArgs>}, as Spring Boot's parent POM sets.
	 */
	@Parameter(property = "rontolisp.javaParameters")
	private @Nullable Boolean javaParameters;

	/**
	 * {@code --java-reflection-report}: a Java program reports each reflection question
	 * it asks of a class whose members it does not keep, once per class and question, on
	 * the standard error where the program runs.
	 */
	@Parameter(property = "rontolisp.reflectionReport", defaultValue = "false")
	private boolean reflectionReport;

	/**
	 * {@code --java-source-path}: directories and sources jars the program's libraries
	 * are read from, searched before the dependencies' sources jars.
	 */
	@Parameter
	private List<File> javaSourcePath = new ArrayList<>();

	/**
	 * {@code --java-metadata-repository}: the shared repository of GraalVM reachability
	 * metadata, read for the dependencies whose sources jars are on the source path -- a
	 * version of {@code org.graalvm.buildtools:graalvm-reachability-metadata}, whose
	 * {@code repository} zip is resolved from the project's repositories, or a directory
	 * or zip of it. None by default: the metadata a dependency's jar and the project's
	 * resources hold is read whatever this is.
	 */
	@Parameter(property = "rontolisp.metadataRepository")
	private @Nullable String metadataRepository;

	/**
	 * The coordinates of the dependencies on the source path,
	 * {@code group:artifact:version} each, which the metadata repository is asked for:
	 * noted while the source path is made.
	 */
	private final List<String> dependencies = new ArrayList<>();

	@Parameter(defaultValue = "${project}", readonly = true, required = true)
	private @Nullable MavenProject project;

	@Parameter(defaultValue = "${repositorySystemSession}", readonly = true, required = true)
	private @Nullable RepositorySystemSession repositorySession;

	@Component
	private @Nullable RepositorySystem repositorySystem;

	@Override
	public void execute() throws MojoExecutionException, MojoFailureException {
		if (this.skip) {
			getLog().info("Skipping rontolisp compilation (rontolisp.skip)");
			return;
		}
		if (!this.nativeExecutable && (this.nativeTarget != null || this.nativeCpu != null)) {
			throw new MojoFailureException(
					"nativeTarget and nativeCpu describe a native executable, so they need <native>true</native>");
		}
		File output = output();
		String repository = metadataRepository();
		WasmProgram program = new WasmProgram(required(this.sourceDirectory, "sourceDirectory").toPath(),
				this.mainClass, output.toPath(),
				required(this.buildDirectory, "buildDirectory").toPath()
					.resolve("rontolisp")
					.resolve(output.getName() + ".status"),
				sourcePath(), configuration(),
				compiler -> configure(compiler.javaMetadataRepository(repository, this.dependencies)));
		boolean compiled;
		try {
			compiled = program.compile();
		}
		catch (IOException ex) {
			throw new MojoExecutionException("rontolisp compilation failed: " + ex.getMessage(), ex);
		}
		catch (RuntimeException ex) {
			// The rontolisp diagnostic verbatim: it carries file:line:column, so an IDE
			// can jump to it.
			throw new MojoFailureException(
					ex.getMessage() == null ? ex.getClass().getName() : Objects.requireNonNull(ex.getMessage()), ex);
		}
		getLog().info(compiled ? "Compiled "
				+ (this.mainClass == null ? "the @WitExport classes of " + this.sourceDirectory : this.mainClass)
				+ " to " + output : "Nothing to compile - " + output + " is up to date");
		if (compiled && program.omittedStatements() > 0 && program.warningsFile() != null) {
			getLog().warn("the full list is in " + shown(program.warningsFile()));
		}
	}

	/**
	 * The program's source path, in the class path's order: {@link #classesDirectory}
	 * (the project's resources), what {@code process-aot} generated,
	 * {@link #javaSourcePath}, then the sources jar of each dependency javac compiles
	 * against. Not a dependency's test or optional ones, which Maven leaves out of that
	 * class path.
	 */
	private List<Path> sourcePath() {
		List<Path> roots = new ArrayList<>();
		if (this.classesDirectory != null && this.classesDirectory.isDirectory()) {
			roots.add(this.classesDirectory.toPath());
		}
		MavenProject project = required(this.project, "project");
		for (Path generated : ProcessAotMojo.generated(project)) {
			if (java.nio.file.Files.isDirectory(generated)) {
				roots.add(generated);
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
				this.dependencies
					.add(artifact.getGroupId() + ":" + artifact.getArtifactId() + ":" + artifact.getVersion());
			}
			catch (ArtifactResolutionException ex) {
				// javac needs only the class file, and the program may never reach a
				// class of it: one it does is refused there, by name
				getLog().warn("no sources jar for " + artifact.getId()
						+ ": its classes are not there for the program to compile (" + ex.getMessage() + ")");
			}
		}
		return roots;
	}

	/**
	 * The shared repository of reachability metadata {@link #metadataRepository} names: a
	 * directory or a zip as it is, else the release's {@code repository} zip of that
	 * version, resolved from the project's repositories; {@code null} for none.
	 */
	private @Nullable String metadataRepository() throws MojoExecutionException {
		if (this.metadataRepository == null || this.metadataRepository.isBlank()) {
			return null;
		}
		File given = new File(this.metadataRepository.strip());
		if (given.exists()) {
			return given.getAbsolutePath();
		}
		ArtifactRequest request = new ArtifactRequest(
				new DefaultArtifact("org.graalvm.buildtools", "graalvm-reachability-metadata", "repository", "zip",
						this.metadataRepository.strip()),
				required(this.project, "project").getRemoteProjectRepositories(), null);
		try {
			return required(this.repositorySystem, "repositorySystem")
				.resolveArtifact(required(this.repositorySession, "repositorySession"), request)
				.getArtifact()
				.getFile()
				.getAbsolutePath();
		}
		catch (ArtifactResolutionException ex) {
			throw new MojoExecutionException(
					"metadataRepository " + this.metadataRepository + " is no directory, no zip and no version of"
							+ " org.graalvm.buildtools:graalvm-reachability-metadata that resolves: " + ex.getMessage(),
					ex);
		}
	}

	private File output() {
		if (this.outputFile != null) {
			return this.outputFile;
		}
		return new File(required(this.buildDirectory, "buildDirectory"),
				required(this.finalName, "finalName") + (this.nativeExecutable ? "" : ".wasm"));
	}

	private void configure(WasmSourceCompiler compiler) {
		compiler.component(this.component)
			.noWasi(this.noWasi)
			.optimize(OptimizeLevel.parse(this.optimize))
			.simd(this.simd)
			.hostRandom(this.hostRandom)
			.hostOutput(this.hostOutput)
			.hostFetch(this.hostFetch)
			.hostSockets(this.hostSockets)
			.hostTimer(this.hostTimer)
			.wasiLogging(this.wasiLogging)
			.reentrant(this.reentrant)
			.hostBoundary(this.hostBoundary == null ? null : HostBoundary.parse(this.hostBoundary))
			.reportLocations(this.reportLocations == null ? null : WasmReportLocations.parse(this.reportLocations))
			.emitWit(this.emitWit)
			.emitJsGlue(this.emitJsGlue)
			.emitWorkerEntry(this.emitWorkerEntry)
			.startupImage(this.startupImage == null || this.startupImage.isBlank() ? null
					: StartupImage.Level.parse(this.startupImage))
			.sourceDateEpoch(OutputTimestamp.epochSeconds(this.outputTimestamp))
			.notices(getLog()::info)
			.warnings(this::logWarning)
			.dynamic(this.dynamic)
			.noPrune(this.noPrune)
			.warningsAsErrors(this.warningsAsErrors)
			.javaParameters(javaParameters())
			.javaReflectionReport(this.reflectionReport);
		if (this.nativeExecutable) {
			compiler.nativeExecutable(this.nativeTarget, this.nativeCpu);
		}
	}

	/** A compile warning as Maven's {@code [WARNING]} lines, one per line of its text. */
	private void logWarning(String text) {
		for (String line : text.split("\n", -1)) {
			if (!line.isEmpty()) {
				getLog().warn(line);
			}
		}
	}

	/** A path below the project as the build words it, or as it is elsewhere. */
	private String shown(Path path) {
		if (this.project != null && this.project.getBasedir() != null) {
			Path base = this.project.getBasedir().toPath().toAbsolutePath().normalize();
			Path absolute = path.toAbsolutePath().normalize();
			if (absolute.startsWith(base)) {
				return base.relativize(absolute).toString().replace(File.separatorChar, '/');
			}
		}
		return path.toString();
	}

	/** {@link #javaParameters}, or what the compiler plugin says. */
	private boolean javaParameters() {
		return this.javaParameters != null ? this.javaParameters
				: JavacParameters.of(required(this.project, "project"), "default-compile");
	}

	/**
	 * What the output depends on besides the sources, one line, for the staleness check:
	 * the compiler that built it too, so a new SNAPSHOT of it rebuilds.
	 */
	private String configuration() {
		return String.join(" ", List.of("rontolisp=" + Version.getVersion() + "@" + Version.getGitCommit(),
				"mainClass=" + this.mainClass, "component=" + this.component, "noWasi=" + this.noWasi,
				"optimize=" + this.optimize, "simd=" + this.simd, "hostRandom=" + this.hostRandom,
				"hostOutput=" + this.hostOutput, "hostFetch=" + this.hostFetch, "hostSockets=" + this.hostSockets,
				"hostTimer=" + this.hostTimer, "wasiLogging=" + this.wasiLogging, "reentrant=" + this.reentrant,
				"hostBoundary=" + this.hostBoundary, "reportLocations=" + this.reportLocations,
				"emitWit=" + this.emitWit, "emitJsGlue=" + this.emitJsGlue, "emitWorkerEntry=" + this.emitWorkerEntry,
				"startupImage=" + this.startupImage, "outputTimestamp=" + this.outputTimestamp,
				"native=" + this.nativeExecutable, "nativeTarget=" + this.nativeTarget, "nativeCpu=" + this.nativeCpu,
				"dynamic=" + this.dynamic, "noPrune=" + this.noPrune, "warningsAsErrors=" + this.warningsAsErrors,
				"metadataRepository=" + this.metadataRepository, "javaParameters=" + javaParameters(),
				"reflectionReport=" + this.reflectionReport));
	}

	private static <T> T required(@Nullable T value, String name) {
		return Objects.requireNonNull(value, name + " is required");
	}

}
