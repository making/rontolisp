package am.ik.rontolisp.maven;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import am.ik.artifact.ArtifactCache;
import am.ik.rontolisp.Version;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Parameter;
import org.jspecify.annotations.Nullable;

/**
 * What the goals that compile a program share: the parameters that say what compiles it,
 * and the rontolisp native binary they find -- under one set of conditions, whichever
 * goal asks ({@link CompilerBinary}).
 */
abstract class AbstractEngineMojo extends AbstractMojo {

	/** {@link #engine}: the rontolisp of the plugin, in a JVM. */
	private static final String EMBEDDED = "embedded";

	/** {@link #engine}: the rontolisp native binary, a process of its own. */
	private static final String BINARY = "binary";

	/** {@link #engine}: the binary where it is the faster compile, else the JVM. */
	private static final String AUTO = "auto";

	/**
	 * How long a compile in the JVM, or a run of tests, takes from which {@code auto}
	 * downloads the native binary for the next build: a program of a few seconds gains
	 * less than the download costs, one of a quarter of a minute is compiled in six
	 * tenths of the time for three tenths of the processor time
	 * ({@code .kb/jvm-export.md}, "The plugin's wasm goal").
	 */
	private static final long SLOW_SECONDS = 10;

	/**
	 * The collector threads a native binary's compile is given on a machine of more
	 * processors: its heap is of a few GiB, and with the 43 and 11 threads the collector
	 * takes of 64 processors the compile is no shorter for a tenth more processor time
	 * ({@code .kb/jvm-export.md}, "The plugin's wasm goal").
	 */
	private static final int COLLECTOR_THREADS = 8;

	/**
	 * What compiles the program, or the tests: {@code embedded}, the rontolisp the plugin
	 * holds, in the JVM running the build ({@code test}: in a JVM of its own);
	 * {@code binary}, the rontolisp native binary of the same build (the same version,
	 * commit and sources, asked of the binary), a process of its own that needs no JIT
	 * compiler's warm-up -- {@link #binary}, or the one the version's release holds for
	 * the platform, downloaded once and kept under {@code ~/.rontolisp/compiler}
	 * ({@code RONTOLISP_DIST_HOME}) where its SHA-256 is the one the plugin's jar
	 * publishes ({@link CompilerBinary#PUBLISHED}; a plugin built elsewhere publishes
	 * none and downloads none); {@code auto}, the binary where {@link #binary} names one,
	 * and on Linux, whose binary collects with G1, the one kept, downloaded once a
	 * compile of the output ({@code test}: any of the project, or a run of its JUnit
	 * tests on the interpreter) has taken ten seconds in the JVM (the default). The
	 * output is the same bytes whatever compiles. Where there is no binary of this build
	 * -- another platform, an offline build with none kept, a {@code SNAPSHOT} whose
	 * release is of other sources --, where the output is a native executable or
	 * {@code metadataRepository} is read, and where the binary does not end as a compile
	 * ends, the JVM compiles.
	 * <p>
	 * JUnit tests on the interpreter, which are not compiled, are run by the binary where
	 * there is one, and rove suites on the interpreter by a JVM. {@code embedded} is for
	 * tests that compute for tens of seconds on a machine with processors to spare, which
	 * a JVM's JIT compiler makes code of. {@code auto} leaves the tests to a JVM where
	 * the environment sets system properties for one
	 * ({@code JAVA_TOOL_OPTIONS=-Dhttps.proxyHost=proxy}).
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

	@Parameter(defaultValue = "${session}", readonly = true, required = true)
	private @Nullable MavenSession session;

	/** The session of the build. */
	final MavenSession session() {
		return Objects.requireNonNull(this.session, "session is required");
	}

	/**
	 * The rontolisp native binary this goal compiles with ({@link #engine}), or
	 * {@code null} where a JVM compiles: {@code embedded} says so, no binary of the
	 * plugin's build is there, or the compile is none a binary makes.
	 * @param unfit why no binary makes it, whichever is there, or {@code null}
	 * @param secondsInTheJvm how long the last took in the JVM, -1 where none is on
	 * record: unasked, a binary is downloaded only for one that is long
	 * @param jvm the JVM that takes the place of a binary, as a line of the build names
	 * it ({@code this JVM})
	 */
	final @Nullable NativeBinary nativeBinary(@Nullable String unfit, long secondsInTheJvm, String jvm)
			throws MojoFailureException {
		String engine = engine();
		if (engine.equals(EMBEDDED)) {
			return none("rontolisp.engine is embedded");
		}
		if (unfit != null) {
			return none(unfit);
		}
		if (List.of(Version.getVersion(), Version.getGitCommit(), Version.getSourceDigest())
			.contains(Version.UNKNOWN)) {
			return none("the plugin's rontolisp does not know what build it is of");
		}
		CompilerBinary binaries = new CompilerBinary(ArtifactCache.defaultRoot().resolve("compiler"),
				Version.getVersion(), Version.getGitCommit(), Version.getSourceDigest(), jvm,
				line -> getLog().info(line), line -> getLog().debug(line));
		Path found;
		if (this.binary != null) {
			found = binaries.given(this.binary.toPath());
		}
		else {
			String asset = CompilerBinary.asset(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
			if (asset == null) {
				return none("none is published for this platform");
			}
			if (engine.equals(AUTO) && !asset.contains("-linux-")) {
				return none("rontolisp.engine=auto takes one on Linux alone (rontolisp.engine=binary takes one here)");
			}
			boolean unasked = engine.equals(AUTO) && secondsInTheJvm < SLOW_SECONDS;
			String published;
			try {
				published = CompilerBinary.published(CompilerBinary.class.getResourceAsStream(CompilerBinary.PUBLISHED))
					.get(asset);
			}
			catch (IOException ex) {
				published = null;
			}
			boolean offline = session().isOffline();
			found = binaries.kept(asset, published, this.binaryReleases, offline || unasked);
			if (found == null && offline) {
				return none("none is kept, and the build is offline");
			}
			if (found == null && unasked) {
				return none("none is downloaded before a compile or a run of tests has taken " + SLOW_SECONDS
						+ " s in the JVM, and "
						+ (secondsInTheJvm < 0 ? "none is on record" : "the last took " + secondsInTheJvm + " s")
						+ " (rontolisp.engine=binary downloads one at once)");
			}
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
		return new NativeBinary(found, options);
	}

	/** Whether the build names the native binary as what compiles, and not the rule. */
	final boolean asksForTheBinary() throws MojoFailureException {
		return engine().equals(BINARY);
	}

	private String engine() throws MojoFailureException {
		String engine = this.engine == null ? AUTO : this.engine.strip().toLowerCase(Locale.ROOT);
		if (!Set.of(AUTO, EMBEDDED, BINARY).contains(engine)) {
			throw new MojoFailureException("engine: expected auto, embedded or binary: " + this.engine);
		}
		return engine;
	}

	/** No binary, and why, which a debugged build logs. */
	private @Nullable NativeBinary none(String why) {
		getLog().debug("no rontolisp native binary: " + why);
		return null;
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
	static long machineMemoryBytes() {
		return ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean system
				? system.getTotalMemorySize() : 0;
	}

}
