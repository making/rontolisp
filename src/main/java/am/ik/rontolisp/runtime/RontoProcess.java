package am.ik.rontolisp.runtime;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A program this process started: the one path to a subprocess, behind
 * {@code uiop:launch-program} and so {@code uiop:run-program}. The interpreter holds one
 * in a host object and calls the instance methods; a compiled class calls the static
 * ones, over its own value representation, and this class travels with it
 * ({@code .kb/jvm-export.md}, "What travels"). Neither WASM backend has a process to
 * start: uiop's definitions there signal without reaching this ({@code .kb/uiop.md}).
 *
 * <p>
 * Each of the program's three streams is the null device, this process's own, a file, or
 * a pipe whose other end this process holds ({@link #stream}). Everything else a caller
 * can ask for -- a Lisp stream, a string, {@code :if-output-exists} -- is the Lisp
 * side's, which hands this a file or a pipe for it. An output file is always appended to,
 * so two outputs into one file both arrive whole: superseding it is the Lisp side's too,
 * done before the start.
 */
public final class RontoProcess {

	/**
	 * Mode bit: the program shares this process's standard input. The same bit shifted by
	 * 1 and by 2 is the output's and the error output's.
	 */
	private static final int INHERIT = 1;

	/** Mode bit: the error output goes where the output goes. */
	private static final int ERROR_TO_OUTPUT = 8;

	/** Mode bit: the input is a pipe; shifted like {@link #INHERIT} for the others. */
	private static final int PIPE = 16;

	/**
	 * The separator of {@code argv}: the one character no argument of a C program's
	 * {@code argv} can hold, so joining on it loses nothing.
	 */
	private static final char ARGUMENT_SEPARATOR = '\u0000';

	/** The JVM backend's {@code t}. */
	private static final String T = "T";

	private final Process process;

	private RontoProcess(Process process) {
		this.process = process;
	}

	/**
	 * Starts a program.
	 * @param argv the program and its arguments, joined by a NUL character
	 * @param directory the working directory, or {@code null} for this process's own
	 * @param input the file the program reads, or {@code null}: the null device unless a
	 * mode bit says otherwise
	 * @param output the file the program appends to, or {@code null} likewise
	 * @param errorOutput the file the program appends its errors to, or {@code null}
	 * likewise
	 * @param modes the bits above
	 * @return the running program
	 * @throws IOException when the program cannot be started
	 */
	public static RontoProcess start(String argv, String directory, String input, String output, String errorOutput,
			int modes) throws IOException {
		List<String> command = new ArrayList<>();
		int start = 0;
		for (int i = 0; i <= argv.length(); i++) {
			if (i == argv.length() || argv.charAt(i) == ARGUMENT_SEPARATOR) {
				command.add(argv.substring(start, i));
				start = i + 1;
			}
		}
		ProcessBuilder builder = new ProcessBuilder(command);
		if (directory != null) {
			builder.directory(new File(directory));
		}
		if ((modes & INHERIT) != 0) {
			builder.redirectInput(ProcessBuilder.Redirect.INHERIT);
		}
		else if (input != null) {
			builder.redirectInput(new File(input));
		}
		builder.redirectOutput(redirect(output, modes >> 1));
		if ((modes & ERROR_TO_OUTPUT) != 0) {
			builder.redirectErrorStream(true);
		}
		else {
			builder.redirectError(redirect(errorOutput, modes >> 2));
		}
		Process process = builder.start();
		if (input == null && (modes & (INHERIT | PIPE)) == 0) {
			// No null-device redirect for an input exists: an input pipe closed at once
			// reads as an empty file, on every host.
			process.getOutputStream().close();
		}
		return new RontoProcess(process);
	}

	private static ProcessBuilder.Redirect redirect(String file, int modes) {
		if ((modes & INHERIT) != 0) {
			return ProcessBuilder.Redirect.INHERIT;
		}
		if ((modes & PIPE) != 0) {
			return ProcessBuilder.Redirect.PIPE;
		}
		return file == null ? ProcessBuilder.Redirect.DISCARD : ProcessBuilder.Redirect.appendTo(new File(file));
	}

	/**
	 * This process's end of a stream started as a pipe. Ask once per stream: each answer
	 * buffers on its own.
	 * @param index 0 for the input, 1 for the output, 2 for the error output
	 * @param octets whether it moves octets rather than characters, which are UTF-8
	 * @return a writer or an output stream for the input, a reader or an input stream for
	 * the outputs
	 */
	public Closeable stream(int index, boolean octets) {
		if (index == 0) {
			return octets ? new BufferedOutputStream(this.process.getOutputStream())
					: this.process.outputWriter(StandardCharsets.UTF_8);
		}
		if (octets) {
			InputStream source = index == 1 ? this.process.getInputStream() : this.process.getErrorStream();
			return new BufferedInputStream(source);
		}
		return index == 1 ? this.process.inputReader(StandardCharsets.UTF_8)
				: this.process.errorReader(StandardCharsets.UTF_8);
	}

	/**
	 * Waits for the program to exit.
	 * @return its exit code, 128 plus the signal's number when a signal ended it
	 * @throws InterruptedException when the waiting thread is interrupted
	 */
	public int await() throws InterruptedException {
		return this.process.waitFor();
	}

	/**
	 * Whether the program has yet to exit.
	 * @return {@code true} while it runs
	 */
	public boolean alive() {
		return this.process.isAlive();
	}

	/**
	 * The program's process id.
	 * @return the host's id
	 */
	public long pid() {
		return this.process.pid();
	}

	/**
	 * Asks the program to exit. Through the handle, not {@link Process#destroy}, which
	 * also closes this process's ends of the pipes, output not read yet with them.
	 * @param urgent whether it gets no chance to refuse
	 * @return {@code false} when it had exited already
	 */
	public boolean terminate(boolean urgent) {
		ProcessHandle handle = this.process.toHandle();
		return urgent ? handle.destroyForcibly() : handle.destroy();
	}

	/**
	 * A process-info prints its slots, this among them: what the interpreter prints a
	 * host object as, with no identity hash.
	 */
	@Override
	public String toString() {
		return "#<java " + RontoProcess.class.getName() + ">";
	}

	/**
	 * What a program that cannot be started reports, on every backend that starts one:
	 * the host's own sentence, which names the program and, given one, the directory.
	 * @param ex the failure
	 * @return the message
	 */
	public static String failure(IOException ex) {
		return "LAUNCH-PROGRAM: " + String.valueOf(ex.getMessage()).strip();
	}

	/**
	 * {@code %launch-program} on the JVM backend: each string argument a runtime string
	 * (the text between its surrounding quotes) or {@code null} for nil, already rendered
	 * from a character vector by the class, and {@code modes} a fixnum.
	 * @param argv the joined arguments
	 * @param directory the working directory or nil
	 * @param input the input file or nil
	 * @param output the output file or nil
	 * @param errorOutput the error-output file or nil
	 * @param modes the mode bits
	 * @return the running program
	 */
	public static Object launch(Object argv, Object directory, Object input, Object output, Object errorOutput,
			Object modes) {
		try {
			return start(text(argv), text(directory), text(input), text(output), text(errorOutput),
					((Number) modes).intValue());
		}
		catch (IOException ex) {
			throw new IllegalStateException(failure(ex));
		}
	}

	/**
	 * {@code %process-stream} on the JVM backend: the host stream, which the class then
	 * enters into its stream table.
	 * @param process the program
	 * @param index 0, 1 or 2, a fixnum
	 * @param octets {@code nil} for characters
	 * @return the host stream
	 */
	public static Object streamOf(Object process, Object index, Object octets) {
		return ((RontoProcess) process).stream(((Number) index).intValue(), octets != null);
	}

	/**
	 * {@code %process-wait} on the JVM backend.
	 * @param process the program
	 * @return its exit code, a fixnum, or {@code nil} when the waiting thread was
	 * interrupted, its interrupt status standing
	 */
	// nil is null in the compiled representation, here and below; this package cannot
	// import the annotation that would say so (it would travel with the class).
	@SuppressWarnings("NullAway")
	public static Object waitFor(Object process) {
		try {
			return (long) ((RontoProcess) process).await();
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return null;
		}
	}

	/**
	 * {@code %process-alive-p} on the JVM backend.
	 * @param process the program
	 * @return {@code t} or {@code nil}
	 */
	public static Object aliveP(Object process) {
		return truth(((RontoProcess) process).alive());
	}

	/**
	 * {@code %process-pid} on the JVM backend.
	 * @param process the program
	 * @return its process id, a fixnum
	 */
	public static Object pidOf(Object process) {
		return ((RontoProcess) process).pid();
	}

	/**
	 * {@code %process-terminate} on the JVM backend.
	 * @param process the program
	 * @param urgent {@code nil} to ask, anything else to kill
	 * @return {@code t}, or {@code nil} when it had exited already
	 */
	public static Object terminate(Object process, Object urgent) {
		return truth(((RontoProcess) process).terminate(urgent != null));
	}

	@SuppressWarnings("NullAway")
	private static String text(Object value) {
		if (value == null) {
			return null;
		}
		String quoted = (String) value;
		return quoted.substring(1, quoted.length() - 1);
	}

	@SuppressWarnings("NullAway")
	private static Object truth(boolean value) {
		return value ? T : null;
	}

}
