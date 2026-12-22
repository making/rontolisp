package am.ik.rontolisp.maven;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import am.ik.rontolisp.cli.WasmSourceCompiler;
import am.ik.rontolisp.compiler.CompileWarnings;
import am.ik.rontolisp.java.JavaFastClassFiles;
import org.jspecify.annotations.Nullable;

/**
 * One program of a source tree compiled to one WebAssembly output -- the whole of what
 * the {@code wasm} goal does, with no Maven type in sight.
 * <p>
 * The program starts at its main class's file, {@code app/Main.java} for
 * {@code app.Main}, and the front end reads every other class it names from the same
 * tree, as {@code rontolisp app/Main.java -o out.wasm} does, and a library's from the
 * source path's directories and jars, as {@code --java-source-path} does. A resource is
 * read the same way. A program with no main class starts at a file of the tree declaring
 * a {@code @WitExport} class, and the front end finds every other such class of the tree,
 * as {@code rontolisp app/Counter.java -o out.wasm --component} does. Which files that
 * is, only the compile knows, so staleness is all-or-nothing over every file of the tree
 * and of a directory on the source path, and every jar on it: the output is rebuilt when
 * a file's content is not the last build's, when a jar is newer than the last build, when
 * one is added or removed, when the configuration changed, or when the output is gone. A
 * file is compared by a digest of its content and not by its time: a generator that runs
 * on every build writes the same files again (Spring Boot's {@code process-aot}, the
 * sources it generates and the classes it compiles them to), and they rebuild nothing --
 * a CGLIB {@code FastClass} it writes with its indexes in another order included.
 */
public final class WasmProgram {

	/** The extension of the file a class is read from. */
	public static final String EXTENSION = ".java";

	/** An annotation {@code @WitExport} written in a file, by either of its names. */
	private static final Pattern WIT_EXPORT = Pattern.compile("@\\s*(am\\.ik\\.rontolisp\\.wit\\.)?WitExport\\b");

	private final Path sourceDirectory;

	private final @Nullable String mainClass;

	private final Path output;

	private final Path statusFile;

	private final List<Path> sourcePath;

	private final String configuration;

	private final Consumer<WasmSourceCompiler> configure;

	/** The native binary the program is compiled by, or {@code null}: by this JVM. */
	private @Nullable BinaryCompile binary;

	/**
	 * Where this build wrote the full warning list, or {@code null} where it left none.
	 */
	private @Nullable Path warnings;

	/**
	 * A compile in the JVM that takes the place of the native binary's is one at a time:
	 * the heap two of them hold is the build's to grant ({@code WasmMojo}), and the
	 * binaries were started without asking it.
	 */
	private static final Object IN_PLACE_OF_A_BINARY = new Object();

	/**
	 * @param sourceDirectory the root of the source tree
	 * @param mainClass the binary name of the class the program starts at, or
	 * {@code null} for a program whose entry points are its {@code @WitExport} classes
	 * @param output the {@code .wasm} file, or under {@code --native} the executable
	 * @param statusFile where the last build's configuration and sources are recorded
	 * @param sourcePath the directories and jars the program's libraries are read from,
	 * in the order they are searched
	 * @param configuration the flags the build compiles with, as text: a change rebuilds
	 * @param configure applies those flags to the compiler
	 */
	public WasmProgram(Path sourceDirectory, @Nullable String mainClass, Path output, Path statusFile,
			List<Path> sourcePath, String configuration, Consumer<WasmSourceCompiler> configure) {
		this.sourceDirectory = sourceDirectory;
		this.mainClass = mainClass;
		this.output = output;
		this.statusFile = statusFile;
		this.sourcePath = List.copyOf(sourcePath);
		this.configuration = configuration;
		this.configure = configure;
	}

	/**
	 * Has the program compiled by the rontolisp native binary, a process of its own, in
	 * the place of this JVM: the same output, with no JIT compiler to warm up. A compile
	 * the binary does not make -- it cannot be given it, does not start, or ends as no
	 * compile ends -- is made here, as if there were no binary.
	 * @param binary the binary's compile, or {@code null} for this JVM's
	 * @return this program
	 */
	WasmProgram compiledBy(@Nullable BinaryCompile binary) {
		this.binary = binary;
		return this;
	}

	/**
	 * @return whether the native binary compiles the program, where it can
	 */
	boolean compiledByBinary() {
		return this.binary != null;
	}

	/**
	 * Compiles the program unless nothing changed since the last build.
	 * @return whether it compiled ({@code false}: the output is up to date)
	 * @throws IOException if the tree cannot be read or the output cannot be written
	 * @throws IllegalArgumentException if the main class names no file of the tree, or an
	 * entry of the source path is no directory or file
	 */
	public boolean compile() throws IOException {
		// Stamped, and the files digested, BEFORE the work: a jar replaced while the
		// compile runs is newer than the stamp, a file edited meanwhile is not what the
		// status says, and the next build compiles again.
		long started = System.currentTimeMillis();
		Path entry = entry();
		List<String> status = new ArrayList<>();
		status.add(this.configuration);
		for (Path source : sources(this.sourceDirectory)) {
			status.add(relative(this.sourceDirectory, source) + " " + digest(source));
		}
		List<String> roots = new ArrayList<>();
		List<Path> jars = new ArrayList<>();
		for (Path root : this.sourcePath) {
			String absolute = root.toAbsolutePath().normalize().toString();
			roots.add(absolute);
			status.add("sourcePath " + absolute);
			if (Files.isDirectory(root)) {
				for (Path source : sources(root)) {
					status.add("  " + relative(root, source) + " " + digest(source));
				}
			}
			else if (Files.isRegularFile(root)) {
				jars.add(root);
			}
			else {
				throw new IllegalArgumentException("javaSourcePath: no such directory or jar: " + root);
			}
		}
		if (upToDate(jars, status)) {
			return false;
		}
		Path warningsFile = warningsFile(this.statusFile);
		Boolean omitted = this.binary == null || !entry.isAbsolute() ? null
				: this.binary.compile(entry, roots, this.output, warningsFile);
		long seconds = -1;
		if (omitted == null && this.binary != null) {
			synchronized (IN_PLACE_OF_A_BINARY) {
				omitted = compiledHere(entry, roots, warningsFile);
			}
		}
		else if (omitted == null) {
			long from = System.nanoTime();
			omitted = compiledHere(entry, roots, warningsFile);
			seconds = (System.nanoTime() - from) / 1_000_000_000L;
		}
		Path statusParent = this.statusFile.getParent();
		if (statusParent != null) {
			Files.createDirectories(statusParent);
		}
		Files.write(this.statusFile, status, StandardCharsets.UTF_8);
		Files.setLastModifiedTime(this.statusFile, FileTime.fromMillis(started));
		if (seconds >= 0) {
			Files.writeString(tookFile(this.statusFile), Long.toString(seconds), StandardCharsets.UTF_8);
		}
		if (omitted) {
			this.warnings = warningsFile;
		}
		else {
			Files.deleteIfExists(warningsFile);
			this.warnings = null;
		}
		return true;
	}

	/**
	 * The compile in this JVM.
	 * @return whether it left library statements out of the warnings it told, the full
	 * list then written to the file
	 */
	private boolean compiledHere(Path entry, List<String> roots, Path warningsFile) throws IOException {
		WasmSourceCompiler compiler = new WasmSourceCompiler();
		Path parent = entry.toAbsolutePath().getParent();
		compiler.baseDir(parent == null ? null : parent.toString());
		compiler.javaSourcePath(roots);
		CompileWarnings.FullWarningList[] full = new CompileWarnings.FullWarningList[1];
		compiler.fullWarnings(report -> full[0] = report);
		this.configure.accept(compiler);
		try {
			compiler.compile(Files.readString(entry, StandardCharsets.UTF_8), entry.toString()).write(this.output);
		}
		catch (UncheckedIOException ex) {
			throw ex.getCause();
		}
		if (full[0] == null || full[0].omittedStatements() == 0) {
			return false;
		}
		Path parentOfWarnings = warningsFile.getParent();
		if (parentOfWarnings != null) {
			Files.createDirectories(parentOfWarnings);
		}
		Files.writeString(warningsFile, Objects.requireNonNull(full[0]).text(), StandardCharsets.UTF_8);
		return true;
	}

	/**
	 * @return where the last compile wrote the complete warning list, or {@code null}
	 * when it was up to date or left no library statement out of the warnings it told
	 */
	public @Nullable Path warningsFile() {
		return this.warnings;
	}

	/**
	 * @return the main class's file, or with none the first file of the tree, in the
	 * order of their paths, that writes {@code @WitExport}
	 * @throws IllegalArgumentException if there is none
	 * @throws IOException if the tree cannot be read
	 */
	public Path entry() throws IOException {
		if (this.mainClass == null) {
			for (Path source : sources(this.sourceDirectory)) {
				if (source.toString().endsWith(EXTENSION)
						&& WIT_EXPORT.matcher(Files.readString(source, StandardCharsets.UTF_8)).find()) {
					return source;
				}
			}
			throw new IllegalArgumentException("mainClass is not set, and no file of " + this.sourceDirectory
					+ " declares a @WitExport class: a program starts at its main class, or with none at the classes"
					+ " @WitExport marks, whose worlds a component exports");
		}
		Path entry = this.sourceDirectory.resolve(this.mainClass.replace('.', '/') + EXTENSION);
		if (!Files.isRegularFile(entry)) {
			throw new IllegalArgumentException("mainClass " + this.mainClass + " names " + entry
					+ ", which does not exist: the program starts at the file its main class's package and name"
					+ " spell under " + this.sourceDirectory);
		}
		return entry;
	}

	private static List<Path> sources(Path directory) throws IOException {
		try (Stream<Path> tree = Files.walk(directory)) {
			return tree.filter(Files::isRegularFile).sorted(Comparator.comparing(Path::toString)).toList();
		}
	}

	/**
	 * Whether the last build compiled this: the same configuration and the same files
	 * with the same contents, which the status says line by line, and no jar newer than
	 * it.
	 */
	private boolean upToDate(List<Path> jars, List<String> status) throws IOException {
		if (!Files.isRegularFile(this.statusFile) || !Files.isRegularFile(this.output)
				|| !Files.readAllLines(this.statusFile, StandardCharsets.UTF_8).equals(status)) {
			return false;
		}
		long stamp = Files.getLastModifiedTime(this.statusFile).toMillis();
		for (Path jar : jars) {
			if (Files.getLastModifiedTime(jar).toMillis() > stamp) {
				return false;
			}
		}
		return true;
	}

	/**
	 * A file's content as the status says it: its SHA-256, in hexadecimal. A class file
	 * is digested as the compile reads it: a CGLIB {@code FastClass}'s indexes in one
	 * order ({@link JavaFastClassFiles}), which its generator writes in another on every
	 * run.
	 */
	private static String digest(Path file) throws IOException {
		byte[] bytes = Files.readAllBytes(file);
		if (file.getFileName().toString().endsWith(".class")) {
			bytes = JavaFastClassFiles.canonical(bytes);
		}
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/**
	 * How long the last compile of an output took in this JVM, where no native binary was
	 * there to compile it: what tells a program worth downloading one for.
	 * @param statusFile the output's status file
	 * @return the seconds, or -1 where no compile in the JVM is on record
	 */
	static long secondsInTheJvm(Path statusFile) {
		try {
			return Long.parseLong(Files.readString(tookFile(statusFile), StandardCharsets.UTF_8).strip());
		}
		catch (IOException | NumberFormatException ex) {
			return -1;
		}
	}

	/** Where a compile in the JVM notes its seconds: {@code <output>.took}. */
	private static Path tookFile(Path statusFile) {
		String name = statusFile.getFileName().toString();
		String base = name.endsWith(".status") ? name.substring(0, name.length() - ".status".length()) : name;
		return statusFile.resolveSibling(base + ".took");
	}

	/** The warnings file beside the status file: {@code <output>.warnings}. */
	private static Path warningsFile(Path statusFile) {
		String name = statusFile.getFileName().toString();
		String base = name.endsWith(".status") ? name.substring(0, name.length() - ".status".length()) : name;
		return statusFile.resolveSibling(base + ".warnings");
	}

	private static String relative(Path directory, Path source) {
		return directory.toAbsolutePath()
			.relativize(source.toAbsolutePath())
			.toString()
			.replace(File.separatorChar, '/');
	}

}
