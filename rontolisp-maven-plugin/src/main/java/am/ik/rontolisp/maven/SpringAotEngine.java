package am.ik.rontolisp.maven;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.logging.Log;

/**
 * Spring Framework's AOT engine in a JVM of its own on the project's class path, run by a
 * program of this plugin's -- a resource beside this class -- that the JDK's source
 * launcher compiles against the project's Spring Framework.
 */
final class SpringAotEngine {

	private SpringAotEngine() {
	}

	/**
	 * Runs a program.
	 * @param program the name of its source file, a resource beside this class
	 * @param work the directory it is written to for the source launcher
	 * @param directory the project's directory, which it runs in
	 * @param classPath the project's class path
	 * @param arguments its arguments
	 * @param what what the engine runs on, which a failure names
	 * @param log what it prints before the last line is told, as it is printed
	 * @return the last line it printed, which is the program's answer
	 * @throws MojoFailureException with what it printed, if it fails
	 */
	static String run(String program, Path work, Path directory, List<String> classPath, List<String> arguments,
			String what, Log log) throws IOException, MojoFailureException {
		List<String> command = new ArrayList<>(
				List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
						String.join(File.pathSeparator, classPath), written(program, work).toString()));
		command.addAll(arguments);
		log.debug("running " + String.join(" ", command));
		Process process = new ProcessBuilder(command).directory(directory.toFile())
			.redirectErrorStream(true)
			.redirectInput(ProcessBuilder.Redirect.from(new File(isWindows() ? "NUL" : "/dev/null")))
			.start();
		// each line is said once the next is printed: the last one is the answer, or part
		// of what a failure says
		List<String> output = new ArrayList<>();
		try (var lines = process.inputReader(StandardCharsets.UTF_8)) {
			for (String line; (line = lines.readLine()) != null;) {
				if (!output.isEmpty()) {
					log.info(output.get(output.size() - 1));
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
					"Spring's AOT engine failed on " + what + " (exit " + status + "):\n" + String.join("\n", output));
		}
		return output.get(output.size() - 1);
	}

	/** The program's source, written out where it is not there as it is. */
	private static Path written(String program, Path work) throws IOException {
		Path file = work.resolve(program);
		try (InputStream in = Objects.requireNonNull(SpringAotEngine.class.getResourceAsStream(program), program)) {
			byte[] text = in.readAllBytes();
			if (!Files.isRegularFile(file) || !Arrays.equals(Files.readAllBytes(file), text)) {
				Files.createDirectories(work);
				Files.write(file, text);
			}
		}
		return file;
	}

	private static boolean isWindows() {
		return System.getProperty("os.name", "").startsWith("Windows");
	}

}
