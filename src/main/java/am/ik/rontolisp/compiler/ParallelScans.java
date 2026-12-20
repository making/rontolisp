package am.ik.rontolisp.compiler;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs a group of independent read-only scans on several threads.
 * <p>
 * Every scan is given by its ordinal and writes only its own result slot; the caller
 * takes the results in ordinal order, and the earliest ordinal's failure is rethrown, so
 * the answer is what one thread gives whatever threads and order ran the scans. Where
 * threads cannot be made (a Web Image without them), the calling thread runs the rest
 * itself with the same answer.
 */
public final class ParallelScans {

	/** The most threads a group uses. */
	private static final int MAX_THREADS = 8;

	/**
	 * The threads' stacks: the compile's own depth ceiling (`.kb/interpreter-stack.md`).
	 */
	private static final long STACK_BYTES = 16L << 20;

	private ParallelScans() {
	}

	/**
	 * One scan of the group.
	 */
	@FunctionalInterface
	public interface Task {

		/**
		 * @return the scan's answer
		 */
		Object run() throws Exception;

	}

	/** Programs below this many top-level forms run the scans on one thread. */
	public static final int PARALLEL_FORMS = 512;

	/**
	 * Runs the scans, each on whatever thread takes its ordinal.
	 * @param size the program's size in top-level forms: below {@link #PARALLEL_FORMS}
	 * the threads do not pay and the calling thread runs all
	 * @param tasks the scans, in their order
	 * @return each scan's answer, in ordinal order
	 */
	public static Object[] run(int size, Task... tasks) {
		Object[] results = new Object[tasks.length];
		if (tasks.length == 0) {
			return results;
		}
		int threads = Math.min(tasks.length, Math.min(MAX_THREADS, Runtime.getRuntime().availableProcessors()));
		if (threads <= 1 || size < PARALLEL_FORMS) {
			for (int i = 0; i < tasks.length; i++) {
				try {
					results[i] = tasks[i].run();
				}
				catch (Throwable ex) {
					throw rethrow(ex);
				}
			}
			return results;
		}
		Throwable[] thrown = new Throwable[tasks.length];
		AtomicInteger next = new AtomicInteger();
		Thread[] workers = new Thread[threads - 1];
		int started = 0;
		try {
			for (int k = 0; k < workers.length; k++) {
				workers[k] = new Thread(null, () -> drain(tasks, results, thrown, next), "rontolisp-scan-" + k,
						STACK_BYTES);
				workers[k].start();
				started++;
			}
		}
		catch (Throwable ex) {
			// no threads here: the rest runs on this thread, the started ones finish
			// theirs
		}
		drain(tasks, results, thrown, next);
		boolean interrupted = false;
		for (int k = 0; k < started; k++) {
			while (true) {
				try {
					workers[k].join();
					break;
				}
				catch (InterruptedException ex) {
					interrupted = true;
				}
			}
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}
		// The earliest ordinal's failure first, as one thread would have thrown it.
		for (Throwable ex : thrown) {
			if (ex instanceof Error error) {
				throw error;
			}
			if (ex instanceof RuntimeException runtime) {
				throw runtime;
			}
			if (ex != null) {
				throw new IllegalStateException(ex);
			}
		}
		return results;
	}

	private static void drain(Task[] tasks, Object[] results, Throwable[] thrown, AtomicInteger next) {
		while (true) {
			int i = next.getAndIncrement();
			if (i >= tasks.length) {
				return;
			}
			try {
				results[i] = tasks[i].run();
			}
			catch (Throwable ex) {
				thrown[i] = ex;
			}
		}
	}

	private static RuntimeException rethrow(Throwable ex) {
		if (ex instanceof Error error) {
			throw error;
		}
		if (ex instanceof RuntimeException runtime) {
			return runtime;
		}
		return new IllegalStateException(ex);
	}

}
