package am.ik.rontolisp.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * A compile's heap in the native binary: a floor under the serial collector's.
 *
 * <p>
 * The serial collector keeps its heap a little above what is live, so a compile that
 * allocates tens of gigabytes over a live set of hundreds of megabytes collects the whole
 * heap every few seconds: a quarter to a third of a Spring compile. Under G1, the Linux
 * binary's collector but where it is built {@code -P!native-g1}, the floor was measured
 * to gain nothing. A floor is an option of the binary's start only
 * ({@code -XX:MinHeapSize}), so a compile ({@code -o}) runs the binary again with one --
 * the process image replaced, the same process with the arguments and the environment it
 * had. Only on Linux, where {@code /proc/self/cmdline} holds the argument vector the
 * start read its options from, and not where the command line sizes the heap itself. A
 * run of a program, the REPL and a JVM keep the heap they had
 * ({@code .kb/startup-image.md}, Cost).
 */
final class CompileHeap {

	/** The variable the binary runs again with, which it is not run again under. */
	static final String MARKER = "RONTOLISP_COMPILE_HEAP";

	/** The floor, or a quarter of the most the heap may grow to where that is less. */
	static final long FLOOR = 1L << 30;

	private static final Path ARGUMENT_VECTOR = Path.of("/proc/self/cmdline");

	private CompileHeap() {
	}

	/**
	 * Runs the binary again with the floor where this is a compile by the native binary
	 * that has none, and returns otherwise.
	 * @param args the arguments main was given
	 */
	static void floor(String[] args) {
		if (!"runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode")) || System.getenv(MARKER) != null
				|| !compiles(args)) {
			return;
		}
		List<String> vector = argumentVector();
		if (vector == null || vector.isEmpty() || sizesHeap(vector)) {
			return;
		}
		List<String> again = new ArrayList<>(vector.size() + 1);
		again.add(vector.get(0));
		again.add("-XX:MinHeapSize=" + Math.min(FLOOR, Runtime.getRuntime().maxMemory() / 4));
		again.addAll(vector.subList(1, vector.size()));
		exec(again.toArray(String[]::new));
	}

	/**
	 * Whether a command line compiles: names an output before the program's own
	 * arguments.
	 * @param args the arguments main was given
	 * @return whether it does
	 */
	static boolean compiles(String[] args) {
		for (String arg : args) {
			if ("--".equals(arg)) {
				return false;
			}
			if ("-o".equals(arg) || arg.startsWith("-o=")) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether an argument vector sizes the heap itself.
	 * @param vector the process's arguments, its name first
	 * @return whether one of them does
	 */
	static boolean sizesHeap(List<String> vector) {
		for (String arg : vector) {
			if (arg.startsWith("-Xms") || arg.startsWith("-Xmx") || arg.startsWith("-Xmn")
					|| arg.startsWith("-XX:MinHeapSize=") || arg.startsWith("-XX:MaxHeapSize=")
					|| arg.startsWith("-XX:MaxNewSize=")) {
				return true;
			}
		}
		return false;
	}

	/** The process's argument vector, its name first; null where it cannot be read. */
	private static @Nullable List<String> argumentVector() {
		byte[] raw;
		try {
			raw = Files.readAllBytes(ARGUMENT_VECTOR);
		}
		catch (IOException | SecurityException | UnsupportedOperationException ex) {
			return null;
		}
		List<String> vector = new ArrayList<>();
		int start = 0;
		for (int i = 0; i < raw.length; i++) {
			if (raw[i] == 0) {
				vector.add(new String(raw, start, i - start, StandardCharsets.UTF_8));
				start = i + 1;
			}
		}
		return vector;
	}

	/**
	 * Replaces the process image with the binary's own, run with the vector and the
	 * environment with {@link #MARKER} added: the native image's substitution. On a JVM
	 * nothing, which {@link #floor} does not reach.
	 * @param vector the arguments, the process's name first
	 */
	static void exec(String[] vector) {
	}

}
