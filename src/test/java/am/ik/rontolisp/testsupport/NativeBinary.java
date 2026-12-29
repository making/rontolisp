package am.ik.rontolisp.testsupport;

import java.nio.file.Path;
import java.util.List;

/**
 * How a test starts the native binary {@code -Drontolisp.binary=<path>} names: told how
 * much memory the machine has, which bounds its heap.
 *
 * <p>
 * The binary's heap may grow to 80% of the machine's memory, one process's share on a
 * user's machine. The tests run several at once -- every leg of a served program, beside
 * the corpus -- and the collector grows into what it is offered: a compile as fast in 1
 * GB took up to 5.6, the corpus's 8, and CI's 16 GB runner died with no report
 * ({@code .kb/test-execution.md}, "The binary's memory in a test"). A process that needs
 * more than its bound fails its own leg with an {@code OutOfMemoryError} instead.
 *
 * <p>
 * {@code -XX:MaxRAM}, not {@code -Xmx}: a command line that sizes the heap itself turns
 * off the heap's floor, for which a user's compile runs the binary a second time
 * ({@code CompileHeap}), and a test is to compile as a user does.
 */
public final class NativeBinary {

	/**
	 * The megabytes a process that has its test class to itself is told of, a heap of 2
	 * GB: the corpus, the largest program compiled so, takes 3% longer than unbounded.
	 */
	public static final int MEMORY = 2560;

	private NativeBinary() {
	}

	/**
	 * The start of a command line under {@link #MEMORY}.
	 * @param binary the executable
	 * @return the executable and its bound, which the arguments follow
	 */
	public static List<String> command(Path binary) {
		return command(binary, MEMORY);
	}

	/**
	 * The start of a command line.
	 * @param binary the executable
	 * @param megabytes the memory the process takes the machine's for; its heap grows to
	 * 80% of it at most
	 * @return the executable and its bound, which the arguments follow
	 */
	public static List<String> command(Path binary, int megabytes) {
		return List.of(binary.toAbsolutePath().toString(), "-XX:MaxRAM=" + megabytes + "m");
	}

}
