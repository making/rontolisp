package am.ik.rontolisp.maven;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

import am.ik.artifact.ArtifactCache;
import am.ik.rontolisp.Version;
import am.ik.rontolisp.cli.ProgressLines;
import am.ik.rontolisp.cli.WasmSourceCompiler;
import am.ik.rontolisp.codegen.wasm.WasmReportLocations;
import am.ik.rontolisp.compiler.HostBoundary;
import am.ik.rontolisp.compiler.OptimizeLevel;
import am.ik.rontolisp.eval.StartupImage;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.lifecycle.LifecycleExecutor;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.BuildPluginManager;
import org.apache.maven.plugin.MavenPluginManager;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.logging.Log;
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
 * <p>
 * An execution of this goal that comes right after another in the build -- a project's
 * Cloudflare Worker after its component -- is compiled while the first compiles
 * ({@link #concurrent}, {@link CompileAhead}).
 * <p>
 * Where the rontolisp native binary of the plugin's own build is there for the platform,
 * it compiles, a process of its own, in the place of the JVM running the build
 * ({@link #engine}, {@link CompilerBinary}, {@link BinaryCompile}): the same output for
 * about half the processor time, half of a compile's in the JVM being its JIT compiler's.
 */
@Mojo(name = "wasm", defaultPhase = LifecyclePhase.PACKAGE, threadSafe = true,
		requiresDependencyResolution = ResolutionScope.COMPILE)
public class WasmMojo extends AbstractMojo {

	/** The scopes javac compiles {@code src/main/java} against. */
	private static final Set<String> SOURCE_SCOPES = Set.of(Artifact.SCOPE_COMPILE, Artifact.SCOPE_PROVIDED,
			Artifact.SCOPE_SYSTEM);

	/**
	 * The heap the JVM running the build may take from which an execution is compiled
	 * beside the one before it where {@link #concurrent} is unset: the two compiles of
	 * the largest program measured, a Spring Boot application's component and Worker,
	 * hold some 2.2 GiB each where they hold the most, and end under 6 GiB in six tenths
	 * of the time they take one after the other ({@code .kb/jvm-export.md}, "The plugin's
	 * wasm goal").
	 */
	private static final long CONCURRENT_HEAP_BYTES = 6L << 30;

	/**
	 * The memory of the machine from which two executions are compiled at once by the
	 * native binary where {@link #concurrent} is unset: each binary's heap is bounded by
	 * {@link #binaryHeapBytes}, and a Spring Boot application's compile under 4 GiB of
	 * heap is a process of 3.4 GiB ({@code .kb/jvm-export.md}, "The plugin's wasm goal").
	 */
	private static final long CONCURRENT_MEMORY_BYTES = 12L << 30;

	/** {@link #engine}: the rontolisp of the plugin, in the JVM running the build. */
	private static final String EMBEDDED = "embedded";

	/** {@link #engine}: the rontolisp native binary, a process of its own. */
	private static final String BINARY = "binary";

	/** {@link #engine}: the binary where it is the faster compile, else the JVM. */
	private static final String AUTO = "auto";

	/**
	 * How long a compile in the JVM takes from which {@code auto} downloads the native
	 * binary for the next build: a program of a few seconds gains less than the download
	 * costs, one of a quarter of a minute is compiled in six tenths of the time for three
	 * tenths of the processor time ({@code .kb/jvm-export.md}, "The plugin's wasm goal").
	 */
	private static final long SLOW_COMPILE_SECONDS = 10;

	/**
	 * The collector threads a native binary's compile is given on a machine of more
	 * processors: its heap is of a few GiB, and with the 43 and 11 threads the collector
	 * takes of 64 processors the compile is no shorter for a tenth more processor time
	 * ({@code .kb/jvm-export.md}, "The plugin's wasm goal").
	 */
	private static final int COLLECTOR_THREADS = 8;

	/** Skips the goal. */
	@Parameter(property = "rontolisp.skip", defaultValue = "false")
	private boolean skip;

	/**
	 * Whether the execution of this goal that comes right after this one in the build is
	 * compiled while this one compiles, each on a thread of its own: the two then take
	 * the time of the longer compile and the memory of both, and their outputs are the
	 * same bytes either way. Unset, it is where the JVM running the build may take 6 GiB
	 * of heap or more ({@code -Xmx}), and for two compiles by the native binary
	 * ({@link #engine}) where the machine has 12 GiB of memory or more; {@code false}, on
	 * either of the two executions, compiles one after the other.
	 */
	@Parameter(property = "rontolisp.concurrent")
	private @Nullable Boolean concurrent;

	/**
	 * What compiles the program: {@code embedded}, the rontolisp the plugin holds, in the
	 * JVM running the build; {@code binary}, the rontolisp native binary of the same
	 * build (the same version, commit and sources, asked of the binary), a process of its
	 * own that needs no JIT compiler's warm-up -- {@link #binary}, or the one the
	 * version's release holds for the platform, downloaded once and kept under
	 * {@code ~/.rontolisp/compiler} ({@code RONTOLISP_DIST_HOME}) where its SHA-256 is
	 * the one the plugin's jar publishes ({@link CompilerBinary#PUBLISHED}; a plugin
	 * built elsewhere publishes none and downloads none); {@code auto}, the binary where
	 * {@link #binary} names one, and on Linux, whose binary collects with G1, the one
	 * kept, downloaded once a compile of the output has taken ten seconds in the JVM (the
	 * default). The output is the same bytes whatever compiles. Where there is no binary
	 * of this build -- another platform, an offline build with none kept, a
	 * {@code SNAPSHOT} whose release is of other sources --, where the output is a native
	 * executable or {@link #metadataRepository} is read, and where the binary does not
	 * end as a compile ends, the JVM compiles.
	 */
	@Parameter(property = "rontolisp.engine", defaultValue = AUTO)
	private String engine = AUTO;

	/**
	 * The rontolisp native binary to compile with ({@link #engine}), in the place of the
	 * one the release holds: used where it answers the build of the plugin's rontolisp.
	 */
	@Parameter(property = "rontolisp.binary")
	private @Nullable File binary;

	/**
	 * Where the native binaries of each version are downloaded from ({@link #engine}): a
	 * URL under which {@code <version>/rontolisp-<system>-<architecture>} is the file,
	 * the project's releases by default -- a repository manager's proxy of them, for a
	 * build that reaches no GitHub. A file is run only where its SHA-256 is the one the
	 * plugin publishes, wherever it comes from.
	 */
	@Parameter(property = "rontolisp.binaryReleases", defaultValue = CompilerBinary.RELEASES)
	private String binaryReleases = CompilerBinary.RELEASES;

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
	 * {@code all} and {@code off}. The build warns of a start-up left to its module where
	 * {@code config} or {@code all} is named, with the reason.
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

	/** {@code --no-prune}: keep every definition, reachable or not. */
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

	@Parameter(defaultValue = "${session}", readonly = true, required = true)
	private @Nullable MavenSession session;

	@Parameter(defaultValue = "${mojoExecution}", readonly = true, required = true)
	private @Nullable MojoExecution execution;

	@Component
	private @Nullable LifecycleExecutor lifecycleExecutor;

	@Component
	private @Nullable MavenPluginManager pluginManager;

	@Component
	private @Nullable BuildPluginManager buildPluginManager;

	/**
	 * What a line on the stage of the compile begins with: the execution's id where
	 * another compiles beside it, so that each line says whose it is.
	 */
	private String label = "  ";

	@Override
	public void execute() throws MojoExecutionException, MojoFailureException {
		if (this.skip) {
			getLog().info("Skipping rontolisp compilation (rontolisp.skip)");
			return;
		}
		File output = output();
		CompileAhead ahead = startedAhead(output);
		WasmProgram program = ahead != null ? ahead.program() : program(output);
		boolean beside = startNext(output, program) || ahead != null;
		if (beside) {
			this.label = label();
		}
		if (ahead != null) {
			ahead.log().replay(getLog());
		}
		boolean compiled;
		try {
			compiled = ahead != null ? ahead.await() : program.compile();
			getLog().info(compiled
					? "Compiled " + entryPoint() + " to " + shown(output.toPath()) + ": "
							+ WasmProgram.size(output.toPath()) + " in " + ProgressLines.time(program.took())
					: "Nothing to compile - " + output + " is up to date");
		}
		catch (OutOfMemoryError ex) {
			if (!beside) {
				throw ex;
			}
			throw new MojoExecutionException("rontolisp compilation ran out of heap while two executions compiled"
					+ " at the same time: -Drontolisp.concurrent=false compiles one after the other, and -Xmx in"
					+ " MAVEN_OPTS gives the build more", ex);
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
		if (compiled && program.warningsFile() != null) {
			getLog().warn("the full list is in " + shown(program.warningsFile()));
		}
	}

	/** What the compile starts at, as a line of the build names it. */
	private String entryPoint() {
		return this.mainClass != null ? this.mainClass
				: "the @WitExport classes of " + shown(required(this.sourceDirectory, "sourceDirectory").toPath());
	}

	/** What a line of this execution begins with where another compiles beside it. */
	private String label() {
		return "  [" + required(this.execution, "execution").getExecutionId() + "] ";
	}

	/**
	 * What the build says of a compile while it runs: what it compiles, with which
	 * options and where as it starts, then each stage. The stages of a compile that runs
	 * ahead of its turn are said as they are told, beside those of the one before it, and
	 * the rest of its lines at its turn ({@link BufferedLog}).
	 */
	private CompileListener listener(File output, Path statusFile, List<Path> sourcePath,
			@Nullable BinaryCompile binary) {
		return new CompileListener() {

			@Override
			public void started(String because) {
				Log log = getLog();
				log.info("Compiling " + entryPoint() + " to " + shown(output.toPath()));
				log.info("  options: " + options());
				log.info("  compiler: "
						+ (binary == null ? "rontolisp " + version() + " in this JVM, Java " + Runtime.version()
								: "the rontolisp native binary " + binary.path() + ", " + version()
										+ "; rontolisp.engine=embedded compiles in this JVM"));
				String last = WasmProgram.lastCompile(statusFile);
				if (last != null) {
					log.info("  the last compile took " + last);
				}
				log.debug("compiling because " + BinaryCompile.withoutCredentials(because));
				log.debug("sources: " + WasmMojo.this.sourceDirectory);
				sourcePath.forEach(root -> log.debug("source path: " + root));
				log.debug("configuration: " + BinaryCompile.withoutCredentials(configuration()));
			}

			@Override
			public void progress(String line) {
				if (getLog() instanceof BufferedLog ahead) {
					ahead.sayNow(WasmMojo.this.label + line);
				}
				else {
					getLog().info(WasmMojo.this.label + line);
				}
			}

			@Override
			public @Nullable Consumer<String> details() {
				return getLog().isDebugEnabled() ? line -> getLog().debug(WasmMojo.this.label + line) : null;
			}

		};
	}

	/** The rontolisp the plugin holds: its version and its commit. */
	private static String version() {
		return Version.getVersion() + " (" + Version.getGitCommit() + ")";
	}

	/**
	 * The options in effect as the build says them: the flags as the command line spells
	 * them -- the ones left at their default are left out, but for {@code --optimize} --
	 * and the start-up image's level where it is named or has a say.
	 */
	private String options() {
		List<String> options = flags();
		flag(options, this.nativeExecutable, "--native");
		if (this.nativeTarget != null) {
			options.add("--native-target=" + this.nativeTarget);
		}
		if (this.nativeCpu != null) {
			options.add("--native-cpu=" + this.nativeCpu);
		}
		String level = startupLevel();
		if (level != null || (this.noWasi || this.component) && OptimizeLevel.parse(this.optimize).assumesOneThread()) {
			options.add("startupImage=" + (level != null ? level : "auto"));
		}
		return String.join(" ", options);
	}

	/**
	 * How much of its host the start-up may take, as the build or its JVM's
	 * {@code -Drontolisp.startup-image} names it, or {@code null} where neither does.
	 */
	private @Nullable String startupLevel() {
		String level = this.startupImage == null || this.startupImage.isBlank()
				? System.getProperty(StartupImage.LEVEL_PROPERTY) : this.startupImage;
		return level == null || level.isBlank() ? null : level.strip();
	}

	/**
	 * The compile of an output: the program {@link #sourceDirectory} holds, read with the
	 * project's source path and compiled under this execution's flags.
	 */
	private WasmProgram program(File output) throws MojoExecutionException, MojoFailureException {
		if (!this.nativeExecutable && (this.nativeTarget != null || this.nativeCpu != null)) {
			throw new MojoFailureException(
					"nativeTarget and nativeCpu describe a native executable, so they need <native>true</native>");
		}
		String repository = metadataRepository();
		Path statusFile = required(this.buildDirectory, "buildDirectory").toPath()
			.resolve("rontolisp")
			.resolve(output.getName() + ".status");
		List<Path> sourcePath = sourcePath();
		BinaryCompile binary = binaryCompile(repository, statusFile);
		return new WasmProgram(required(this.sourceDirectory, "sourceDirectory").toPath(), this.mainClass,
				output.toPath(), statusFile, sourcePath, configuration(),
				compiler -> configure(compiler.javaMetadataRepository(repository, this.dependencies)))
			.compiledBy(binary)
			.telling(listener(output, statusFile, sourcePath, binary));
	}

	/**
	 * This execution's compile by the rontolisp native binary ({@link #engine}), or
	 * {@code null} where the JVM compiles: {@code embedded} says so, no binary of the
	 * plugin's build is there, or the compile is one the command line is not given as
	 * {@link #configure} gives it -- a native executable, whose toolchain is the plugin's
	 * rontolisp's, or a metadata repository, read for coordinates only the build knows.
	 */
	private @Nullable BinaryCompile binaryCompile(@Nullable String repository, Path statusFile)
			throws MojoFailureException {
		String engine = this.engine == null ? AUTO : this.engine.strip().toLowerCase(Locale.ROOT);
		if (!Set.of(AUTO, EMBEDDED, BINARY).contains(engine)) {
			throw new MojoFailureException("engine: expected auto, embedded or binary: " + this.engine);
		}
		String unfit = unfit(engine, repository);
		if (unfit != null) {
			getLog().debug("no rontolisp native binary compiles: " + unfit);
			return null;
		}
		CompilerBinary binaries = new CompilerBinary(ArtifactCache.defaultRoot().resolve("compiler"),
				Version.getVersion(), Version.getGitCommit(), Version.getSourceDigest(), line -> getLog().info(line),
				line -> getLog().debug(line));
		Path found;
		if (this.binary != null) {
			found = binaries.given(this.binary.toPath());
		}
		else {
			String asset = CompilerBinary.asset(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
			if (asset == null) {
				getLog().debug("no rontolisp native binary compiles: none is published for this platform");
				return null;
			}
			if (engine.equals(AUTO) && !asset.contains("-linux-")) {
				getLog().debug("no rontolisp native binary compiles: rontolisp.engine=auto takes one on Linux alone"
						+ " (rontolisp.engine=binary takes one here)");
				return null;
			}
			// unasked, a binary is downloaded only for a program whose compile is long
			long seconds = WasmProgram.secondsInTheJvm(statusFile);
			boolean offline = required(this.session, "session").isOffline();
			boolean keptOnly = offline || engine.equals(AUTO) && seconds < SLOW_COMPILE_SECONDS;
			if (keptOnly) {
				getLog().debug("no rontolisp native binary is downloaded: " + (offline ? "the build is offline"
						: "it is once a compile of the output took " + SLOW_COMPILE_SECONDS + " s in the JVM, and "
								+ (seconds < 0 ? "none is on record" : "the last took " + seconds + " s")));
			}
			String published;
			try {
				published = CompilerBinary.published(CompilerBinary.class.getResourceAsStream(CompilerBinary.PUBLISHED))
					.get(asset);
			}
			catch (IOException ex) {
				published = null;
			}
			found = binaries.kept(asset, published, this.binaryReleases, keptOnly);
		}
		if (found == null) {
			return null;
		}
		List<String> options = new ArrayList<>();
		long heap = binaryHeapBytes();
		if (heap > 0) {
			options.add("-Xmx" + (heap >> 20) + "m");
		}
		List<String> collector = List.of("-XX:ParallelGCThreads=" + COLLECTOR_THREADS,
				"-XX:ConcGCThreads=" + COLLECTOR_THREADS / 4);
		if (Runtime.getRuntime().availableProcessors() > COLLECTOR_THREADS && binaries.takes(found, collector)) {
			options.addAll(collector);
		}
		// what the compile reads of this JVM's properties, the binary's reads of its own
		for (String name : new TreeSet<>(System.getProperties().stringPropertyNames())) {
			if (name.startsWith("rontolisp.") && !name.equals(StartupImage.LEVEL_PROPERTY)) {
				options.add("-D" + name + "=" + System.getProperty(name));
			}
		}
		Map<String, String> environment = new LinkedHashMap<>();
		try {
			String level = startupLevel();
			if (level != null) {
				options.add("-D" + StartupImage.LEVEL_PROPERTY + "="
						+ StartupImage.Level.parse(level).name().toLowerCase(Locale.ROOT));
			}
			String epoch = OutputTimestamp.epochSeconds(this.outputTimestamp);
			if (epoch != null) {
				environment.put("SOURCE_DATE_EPOCH", epoch);
			}
		}
		catch (IllegalArgumentException ex) {
			throw new MojoFailureException(String.valueOf(ex.getMessage()), ex);
		}
		return new BinaryCompile(found, options, flags(), environment, line -> getLog().info(line),
				line -> getLog().warn(line), reason -> getLog().warn("compiling in this JVM: " + reason));
	}

	/**
	 * Why no native binary can compile this execution, whichever is there, or
	 * {@code null} where one can.
	 */
	private @Nullable String unfit(String engine, @Nullable String repository) {
		if (engine.equals(EMBEDDED)) {
			return "rontolisp.engine is embedded";
		}
		if (this.nativeExecutable) {
			return "the output is a native executable";
		}
		if (repository != null) {
			return "the metadata repository is read for coordinates only the build knows";
		}
		if (Version.UNKNOWN.equals(Version.getVersion()) || Version.UNKNOWN.equals(Version.getGitCommit())
				|| Version.UNKNOWN.equals(Version.getSourceDigest())) {
			return "the plugin's rontolisp does not know what build it is of";
		}
		return null;
	}

	/**
	 * The flags of this execution as the command line spells them: what
	 * {@link #configure} sets, flag for flag.
	 */
	private List<String> flags() {
		List<String> flags = new ArrayList<>();
		flag(flags, this.component, "--component");
		flag(flags, this.noWasi, "--no-wasi");
		flags.add("--optimize=" + this.optimize);
		flag(flags, this.simd, "--simd");
		flag(flags, this.hostRandom, "--host-random");
		flag(flags, this.hostOutput, "--host-output");
		flag(flags, this.hostFetch, "--host-fetch");
		flag(flags, this.hostSockets, "--host-sockets");
		flag(flags, this.hostTimer, "--host-timer");
		flag(flags, this.wasiLogging, "--wasi-logging");
		flag(flags, this.reentrant, "--reentrant");
		if (this.hostBoundary != null) {
			flags.add("--host-boundary=" + this.hostBoundary);
		}
		if (this.reportLocations != null) {
			flags.add("--report-locations=" + this.reportLocations);
		}
		flag(flags, this.emitWit, "--emit-wit");
		flag(flags, this.emitJsGlue, "--emit-js-glue");
		flag(flags, this.emitWorkerEntry, "--emit-worker-entry");
		flag(flags, this.dynamic, "--dynamic");
		flag(flags, this.noPrune, "--no-prune");
		flag(flags, this.warningsAsErrors, "--warnings-as-errors");
		flag(flags, javaParameters(), "--java-parameters");
		flag(flags, this.reflectionReport, "--java-reflection-report");
		return flags;
	}

	/** Adds a flag that is set, as the command line spells it. */
	static void flag(List<String> flags, boolean set, String flag) {
		if (set) {
			flags.add(flag);
		}
	}

	/**
	 * The most heap a native binary's compile may take: a quarter of the machine's
	 * memory, as a JVM's by default, between 2 and 8 GiB -- the binary's own bound is 80%
	 * of it, and two are compiled at once beside this JVM ({@code .kb/jvm-export.md},
	 * "The plugin's wasm goal"). 0 where the memory is not known: the binary's own bound.
	 */
	private static long binaryHeapBytes() {
		long memory = machineMemoryBytes();
		return memory <= 0 ? 0 : Math.min(Math.max(memory / 4, 2L << 30), 8L << 30);
	}

	/** The memory of the machine, or 0 where the JVM does not say. */
	private static long machineMemoryBytes() {
		return ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean system
				? system.getTotalMemorySize() : 0;
	}

	/**
	 * This execution's compile where the execution before it started it
	 * ({@link #startNext(File)}), or {@code null}. A compile another build left for the
	 * same execution, or one of another output or other flags, is waited for and dropped:
	 * this execution then compiles as if none was started.
	 */
	private @Nullable CompileAhead startedAhead(File output) throws MojoExecutionException {
		CompileAhead ahead = CompileAhead.take(aheadKey());
		if (ahead == null || ahead.of(build(), identity(output))) {
			return ahead;
		}
		getLog().info("Waiting for the compile of this execution an earlier build left running");
		try {
			ahead.ended();
		}
		catch (InterruptedIOException ex) {
			throw new MojoExecutionException("rontolisp compilation failed: " + ex.getMessage(), ex);
		}
		return null;
	}

	/**
	 * Starts the compile of the execution of this goal that comes right after this one in
	 * the build's plan, on a thread of its own, for that execution to take at its turn
	 * ({@link #concurrent}). The mojo of that execution is the one Maven configures for
	 * it, so its compile is the one it runs at its turn; what it says goes to a log kept
	 * for that turn. Where Maven does not give the plan or the mojo, the execution cannot
	 * be prepared or one of the two would write what the other reads or writes
	 * ({@link #startAhead}), nothing is started and the execution compiles at its turn,
	 * failing there if it must.
	 * @param program this execution's compile
	 * @return whether a compile was started
	 */
	private boolean startNext(File output, WasmProgram program) {
		if (Boolean.FALSE.equals(this.concurrent)) {
			return false;
		}
		try {
			MavenSession session = required(this.session, "session");
			MavenPluginManager manager = required(this.pluginManager, "pluginManager");
			MojoExecution next = next(session);
			if (next == null) {
				return false;
			}
			// the plan's descriptor of the plugin is a copy: given the plugin's class
			// loader, the mojo is of this class
			required(this.buildPluginManager, "buildPluginManager").getPluginRealm(session,
					next.getMojoDescriptor().getPluginDescriptor());
			org.apache.maven.plugin.Mojo configured = manager.getConfiguredMojo(org.apache.maven.plugin.Mojo.class,
					session, next);
			boolean started = false;
			try {
				started = configured instanceof WasmMojo mojo && mojo.startAhead(this, output, program.binary() != null,
						() -> manager.releaseMojo(configured, next));
			}
			finally {
				if (!started) {
					manager.releaseMojo(configured, next);
				}
			}
			if (started) {
				getLog().info("Compiling the execution " + next.getExecutionId()
						+ " at the same time (rontolisp.concurrent=false compiles one after the other)");
			}
			return started;
		}
		catch (Exception | LinkageError ex) {
			getLog().debug("the next execution compiles at its turn: " + ex, ex);
			return false;
		}
	}

	/**
	 * Starts this execution's compile before its turn, beside an earlier execution's.
	 * @param earlier the execution it is compiled beside
	 * @param earlierOutput that execution's output
	 * @param earlierByBinary whether the native binary compiles that execution
	 * @param after run when the compile has ended
	 * @return whether it started: not where the goal is skipped, {@link #concurrent} is
	 * {@code false}, a compile of this execution is still there, one of the two would
	 * write what the other reads or writes -- one output for both, an output under the
	 * other's source tree or source path, a Worker's entry for both in one directory --,
	 * which one after the other they do in the build's order, or, {@link #concurrent}
	 * unset, the two would hold more memory than there is: two native binaries more than
	 * the machine's, a compile in the JVM beside another more than the JVM's heap
	 */
	private boolean startAhead(WasmMojo earlier, File earlierOutput, boolean earlierByBinary, Runnable after)
			throws MojoExecutionException, MojoFailureException {
		File output = output();
		if (this.skip || Boolean.FALSE.equals(this.concurrent)) {
			return false;
		}
		String id = required(this.execution, "execution").getExecutionId();
		if (output.getAbsoluteFile().equals(earlierOutput.getAbsoluteFile()) || reads(earlierOutput)
				|| earlier.reads(output) || this.emitWorkerEntry && earlier.emitWorkerEntry && Objects.equals(
						output.getAbsoluteFile().getParentFile(), earlierOutput.getAbsoluteFile().getParentFile())) {
			earlier.getLog()
				.debug("the execution " + id
						+ " compiles at its turn: one of the two writes what the other reads or writes");
			return false;
		}
		BufferedLog log = new BufferedLog(earlier.getLog());
		setLog(log);
		this.label = label();
		WasmProgram program = program(output);
		boolean byBinaries = earlierByBinary && program.binary() != null;
		if (earlier.concurrent == null && (byBinaries ? machineMemoryBytes() < CONCURRENT_MEMORY_BYTES
				: Runtime.getRuntime().maxMemory() < CONCURRENT_HEAP_BYTES)) {
			earlier.getLog()
				.debug("the execution " + id + " compiles at its turn: two at once take "
						+ (byBinaries ? "a machine of " + (CONCURRENT_MEMORY_BYTES >> 30) + " GiB"
								: "a heap of " + (CONCURRENT_HEAP_BYTES >> 30) + " GiB, and this JVM's is of "
										+ (Runtime.getRuntime().maxMemory() >> 20) + " MiB")
						+ " (rontolisp.concurrent=true compiles them at once)");
			return false;
		}
		return CompileAhead.start("rontolisp-wasm-" + id, aheadKey(), build(), identity(output), program, log, () -> {
			if (program.took() > 0) {
				log.sayBefore(this.label + "compiled in " + ProgressLines.time(program.took()));
			}
			after.run();
		});
	}

	/**
	 * Whether a file is among what this execution's compile may read: under its source
	 * tree, its classes directory, what {@code process-aot} generated or an entry of
	 * {@link #javaSourcePath}.
	 */
	private boolean reads(File file) {
		Path path = file.toPath().toAbsolutePath().normalize();
		List<Path> roots = new ArrayList<>(ProcessAotMojo.generated(required(this.project, "project")));
		for (File root : this.javaSourcePath) {
			roots.add(root.toPath());
		}
		if (this.sourceDirectory != null) {
			roots.add(this.sourceDirectory.toPath());
		}
		if (this.classesDirectory != null) {
			roots.add(this.classesDirectory.toPath());
		}
		for (Path root : roots) {
			if (path.startsWith(root.toAbsolutePath().normalize())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The execution that comes right after this one in the plan of the build's goals for
	 * this project, where it is one of this goal of this plugin; else {@code null}.
	 */
	private @Nullable MojoExecution next(MavenSession session) throws Exception {
		MojoExecution current = required(this.execution, "execution");
		List<MojoExecution> plan = required(this.lifecycleExecutor, "lifecycleExecutor")
			.calculateExecutionPlan(session, session.getGoals().toArray(String[]::new))
			.getMojoExecutions();
		for (int i = 0; i + 1 < plan.size(); i++) {
			if (same(plan.get(i), current) && Objects.equals(plan.get(i).getExecutionId(), current.getExecutionId())
					&& Objects.equals(plan.get(i).getLifecyclePhase(), current.getLifecyclePhase())) {
				MojoExecution next = plan.get(i + 1);
				return same(next, current) ? next : null;
			}
		}
		return null;
	}

	/** Whether two executions are of one goal of one plugin. */
	private static boolean same(MojoExecution one, MojoExecution other) {
		return Objects.equals(one.getGroupId(), other.getGroupId())
				&& Objects.equals(one.getArtifactId(), other.getArtifactId())
				&& Objects.equals(one.getGoal(), other.getGoal());
	}

	/**
	 * This execution among the builds' ({@link CompileAhead}): its project and its id.
	 */
	private String aheadKey() {
		return required(this.project, "project").getBasedir().getAbsolutePath() + "#"
				+ required(this.execution, "execution").getExecutionId();
	}

	/** What is one object for this build and another for the next: its request. */
	private Object build() {
		return required(this.session, "session").getRequest();
	}

	/**
	 * What this execution compiles and how, as text: its output, where it reads the
	 * program and the flags.
	 */
	private String identity(File output) {
		return String.join("\n", output.getAbsolutePath(), String.valueOf(this.sourceDirectory),
				String.valueOf(this.classesDirectory), String.valueOf(this.javaSourcePath), configuration());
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
	 * the compiler that built it too -- its commit and the digest of its sources, which a
	 * tree with changes not committed has of its own --, so a new SNAPSHOT of it
	 * rebuilds.
	 */
	private String configuration() {
		return String.join(" ", List.of(
				"rontolisp=" + Version.getVersion() + "@" + Version.getGitCommit() + "/" + Version.getSourceDigest(),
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
