package am.ik.rontolisp.maven;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;

/**
 * One program's compile by the rontolisp native binary, a process of its own, in the
 * place of the compile in the JVM running the build -- the command line a user types,
 * {@code rontolisp app/Main.java -o out.wasm ...}, which compiles to the same bytes
 * without a JIT compiler's warm-up: less than half the processor time of a large
 * program's compile.
 * <p>
 * What the process says on its standard error is what the compile in the JVM tells the
 * build: a line {@code rontolisp: ...} is a notice, {@code progress: ...} the stage the
 * compile is in and {@code detail: ...} what a stage made, both as they are written; the
 * line naming the file of the full warning list is kept for the caller to word, the lines
 * from the last {@code error: } on are the failure of a process that ends with another
 * status than 0, and every other line is a warning's.
 * <p>
 * A compile the binary cannot be given, cannot start or does not end as a compile ends is
 * no failure of the build: {@link #compile} answers {@code null} and says why, and the
 * caller compiles in the JVM as if there were no binary.
 */
final class BinaryCompile {

	/** What starts a notice among the lines the binary writes. */
	private static final String NOTICE = "rontolisp: ";

	/** What starts a line on the stage of the compile, under {@code --progress}. */
	static final String PROGRESS = "progress: ";

	/** What starts a line on what a stage found or made. */
	static final String DETAIL = "detail: ";

	/** What starts the failure of a compile among the lines the binary writes. */
	private static final String FAILURE = "error: ";

	/** The line the binary names the file of the full warning list with. */
	private static final String FULL_LIST = "warning: the full list is in ";

	private final Path binary;

	private final List<String> options;

	private final List<String> flags;

	private final Map<String, String> environment;

	private final Consumer<String> notices;

	private final Consumer<String> warnings;

	private final Consumer<String> declined;

	/**
	 * @param binary the native binary, of the build of the rontolisp the plugin holds
	 * @param options what sizes and configures the binary's own run, ahead of its
	 * arguments ({@code -Xmx4g}, {@code -Drontolisp.startup-image=all})
	 * @param flags the compile's flags, as the command line spells them
	 * @param environment variables the process is given beside the build's own
	 * @param notices what a notice is told
	 * @param warnings what each line of a warning is told
	 * @param declined what is told why a compile is left to the JVM
	 */
	BinaryCompile(Path binary, List<String> options, List<String> flags, Map<String, String> environment,
			Consumer<String> notices, Consumer<String> warnings, Consumer<String> declined) {
		this.binary = binary;
		this.options = List.copyOf(options);
		this.flags = List.copyOf(flags);
		this.environment = Map.copyOf(environment);
		this.notices = notices;
		this.warnings = warnings;
		this.declined = declined;
	}

	/**
	 * @return the native binary
	 */
	Path path() {
		return this.binary;
	}

	/**
	 * @param line a line of settings, as a debug log shows them
	 * @return the line with the user and the password of a URL in it left out
	 */
	static String withoutCredentials(String line) {
		return line.replaceAll("://[^/@\\s]*@", "://***@");
	}

	/**
	 * Compiles a program to an output.
	 * @param entry the file the program starts at
	 * @param roots the source path, absolute, in the order it is searched
	 * @param output the module
	 * @param warningsFile where the full warning list is written
	 * @param listener who is told the stages of the compile, or {@code null}
	 * @return whether the compile left statements out of the warnings it told, so that
	 * the full list is the file's; {@code null} where the binary did not compile, and the
	 * caller does
	 * @throws CompileFailure where the compile failed, with what it said
	 */
	@Nullable Boolean compile(Path entry, List<String> roots, Path output, Path warningsFile,
			@Nullable CompileListener listener) {
		String unfit = unfit(roots, output);
		if (unfit != null) {
			this.declined.accept(unfit);
			return null;
		}
		List<String> command = new ArrayList<>();
		command.add(this.binary.toString());
		command.addAll(this.options);
		command.add(entry.toString());
		command.addAll(List.of("-o", output.toString()));
		command.addAll(this.flags);
		if (!roots.isEmpty()) {
			command.addAll(List.of("--java-source-path", String.join(File.pathSeparator, roots)));
		}
		command.addAll(List.of("--warnings-file", warningsFile.toString()));
		Consumer<String> details = listener == null ? null : listener.details();
		if (listener != null) {
			command.add(details == null ? "--progress" : "--progress=details");
		}
		if (details != null) {
			details.accept("running " + withoutCredentials(String.join(" ", command)));
		}
		ProcessBuilder builder = new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.INHERIT);
		builder.environment().putAll(this.environment);
		Process process;
		try {
			process = builder.start();
		}
		catch (IOException ex) {
			this.declined.accept("cannot run " + this.binary + ": " + ex.getMessage());
			return null;
		}
		// a build that ends while the binary compiles takes it along
		Thread ending = new Thread(process::destroyForcibly, "rontolisp-binary-ending");
		Runtime.getRuntime().addShutdownHook(ending);
		boolean omitted = false;
		List<String> failure = new ArrayList<>();
		int status;
		try (BufferedReader lines = process.errorReader(StandardCharsets.UTF_8)) {
			process.getOutputStream().close();
			for (String line; (line = lines.readLine()) != null;) {
				if (line.startsWith(FAILURE)) {
					// a line of this start before the last is a line of the compile's
					tell(failure);
					failure.clear();
					failure.add(line);
				}
				else if (!failure.isEmpty()) {
					failure.add(line);
				}
				else if (line.equals(FULL_LIST + warningsFile)) {
					omitted = true;
				}
				else if (listener != null && line.startsWith(PROGRESS)) {
					listener.progress(line.substring(PROGRESS.length()));
				}
				else if (details != null && line.startsWith(DETAIL)) {
					details.accept(line.substring(DETAIL.length()));
				}
				else {
					tell(List.of(line));
				}
			}
			status = process.waitFor();
		}
		catch (IOException ex) {
			process.destroyForcibly();
			this.declined.accept("what " + this.binary + " says cannot be read: " + ex.getMessage());
			return null;
		}
		catch (InterruptedException ex) {
			process.destroyForcibly();
			Thread.currentThread().interrupt();
			throw new CompileFailure("interrupted while " + this.binary + " compiles");
		}
		finally {
			try {
				Runtime.getRuntime().removeShutdownHook(ending);
			}
			catch (IllegalStateException ex) {
				// the build is ending, and the hook ends the process
			}
		}
		if (status == 0) {
			tell(failure);
			return omitted;
		}
		if (failure.isEmpty()) {
			// no compile ends so: the process was ended, or ran out of memory
			this.declined.accept(this.binary + " ended with status " + status + " and no error of the compile");
			return null;
		}
		throw new CompileFailure(String.join("\n", failure).substring(FAILURE.length()));
	}

	/**
	 * Why the command line cannot say this compile as the compile in the JVM is given it,
	 * or {@code null} where it can: the command line takes the backend from the output's
	 * extension, and its source path is one argument, its entries apart by the path
	 * separator, each named once.
	 */
	private static @Nullable String unfit(List<String> roots, Path output) {
		if (!output.toString().endsWith(".wasm")) {
			return "the output " + output + " is no .wasm file by its name";
		}
		for (String root : roots) {
			if (root.contains(File.pathSeparator) || !root.equals(root.strip())) {
				return "the source path entry " + root + " cannot be written on a command line";
			}
		}
		if (new HashSet<>(roots).size() != roots.size()) {
			return "the source path names an entry twice";
		}
		return null;
	}

	/** Tells lines the binary wrote: a notice, or a line of a warning. */
	private void tell(List<String> lines) {
		for (String line : lines) {
			if (line.startsWith(NOTICE)) {
				this.notices.accept(line.substring(NOTICE.length()));
			}
			else if (!line.isEmpty()) {
				this.warnings.accept(line);
			}
		}
	}

	/** A compile by the binary that failed as a compile fails: what it said. */
	static final class CompileFailure extends RuntimeException {

		private static final long serialVersionUID = 1L;

		CompileFailure(String message) {
			super(message);
		}

	}

}
