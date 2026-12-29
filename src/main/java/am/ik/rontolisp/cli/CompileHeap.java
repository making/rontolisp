package am.ik.rontolisp.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * A compile's heap in the native binary: what it starts from and when it grows.
 *
 * <p>
 * G1, the Linux binary's collector unless it is built {@code -P!native-g1}, grows its
 * heap while collecting takes more than a thirteenth of the time, up to 80% of the
 * machine's memory. A compile's pauses copy what it has just built and are as long in a
 * larger heap: it took two to three times the memory it takes under {@link #TIME_RATIO},
 * where the heap grows for what it holds, and no less time. The floor gives such a heap,
 * and the serial collector's, which stays a little above what is live, room to allocate
 * in between two collections.
 *
 * <p>
 * Both are options of the binary's start only, so a compile ({@code -o}) runs the binary
 * again with them: the process image replaced, the same process with the arguments and
 * the environment it had. Only on Linux, where {@code /proc/self/cmdline} holds the
 * argument vector the start read its options from. An option the command line gives
 * counts. A run of a program, the REPL and a JVM keep the heap they had
 * ({@code .kb/native-binary-heap.md}).
 */
final class CompileHeap {

	/** The variable the binary runs again with, which it is not run again under. */
	static final String MARKER = "RONTOLISP_COMPILE_HEAP";

	/** The floor, or half of the most the heap may grow to where that is less. */
	static final long FLOOR = 1L << 30;

	/**
	 * The compile's time to the collector's from which G1 grows the heap: one to one. 0
	 * grows it as the default, 12, does.
	 */
	static final int TIME_RATIO = 1;

	private static final Path ARGUMENT_VECTOR = Path.of("/proc/self/cmdline");

	private CompileHeap() {
	}

	/**
	 * Runs the binary again with a compile's heap where this is a compile by the native
	 * binary that has not been, and returns otherwise.
	 * @param args the arguments main was given
	 */
	static void size(String[] args) {
		if (!"runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode")) || System.getenv(MARKER) != null
				|| !compiles(args)) {
			return;
		}
		List<String> vector = argumentVector();
		if (vector != null && !vector.isEmpty()) {
			exec(again(vector, Runtime.getRuntime().maxMemory(), collectsWithG1()).toArray(String[]::new));
		}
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
	 * The argument vector a compile runs again with: the heap's options ahead of the
	 * command line's own, the last of two that say one thing being the one that counts.
	 * @param vector the process's arguments, its name first
	 * @param most the most the heap may grow to, in bytes
	 * @param g1 whether G1 collects it
	 * @return the vector
	 */
	static List<String> again(List<String> vector, long most, boolean g1) {
		List<String> again = new ArrayList<>(vector.size() + 2);
		again.add(vector.get(0));
		again.add("-XX:MinHeapSize=" + Math.min(FLOOR, most / 2));
		if (g1) {
			again.add("-XX:GCTimeRatio=" + TIME_RATIO);
		}
		again.addAll(vector.subList(1, vector.size()));
		return again;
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
	 * Whether the binary's collector is G1, whose options no other binary takes: the
	 * native image's substitution. On a JVM no, which {@link #size} does not reach.
	 * @return whether it is
	 */
	static boolean collectsWithG1() {
		return false;
	}

	/**
	 * Replaces the process image with the binary's own, run with the vector and the
	 * environment with {@link #MARKER} added: the native image's substitution. On a JVM
	 * nothing, which {@link #size} does not reach.
	 * @param vector the arguments, the process's name first
	 */
	static void exec(String[] vector) {
	}

}
