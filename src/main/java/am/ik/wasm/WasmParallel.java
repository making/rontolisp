package am.ik.wasm;

import java.util.function.IntConsumer;

/**
 * Runs the per-function work of a wasm pass on several threads.
 * <p>
 * A pass splits its items (the defined functions, by ordinal) into contiguous ranges and
 * gives each range to one thread; each item writes only the result slot of its own
 * ordinal (or the range's own accumulator), and the pass combines the slots afterwards in
 * ordinal order. What the pass answers is therefore what one thread answers, whatever
 * number of threads ran it.
 */
final class WasmParallel {

	/** The most threads a pass uses. */
	static final int MAX_THREADS = 8;

	/**
	 * The threads' stacks: the compile's own depth ceiling (.kb/interpreter-stack.md).
	 */
	private static final long STACK_BYTES = 16L << 20;

	private WasmParallel() {
	}

	/**
	 * The work of one range of items ({@link #forRanges}).
	 */
	@FunctionalInterface
	interface RangeTask {

		/**
		 * @param slot the range's number, from 0
		 * @param from the first item of the range
		 * @param to one past its last item
		 */
		void run(int slot, int from, int to);

	}

	/**
	 * The threads a pass may use: at most {@link #MAX_THREADS}, never more than the
	 * processors available.
	 * @return the thread count
	 */
	static int threads() {
		return Math.max(1, Math.min(MAX_THREADS, Runtime.getRuntime().availableProcessors()));
	}

	/**
	 * The ranges {@code count} items are spread over on {@code threads} threads.
	 * @param count the items
	 * @param threads the threads wanted
	 * @return the number of ranges, at least 1
	 */
	static int rangeCount(int count, int threads) {
		return Math.max(1, Math.min(threads, count));
	}

	/**
	 * Runs {@code task} for every ordinal in {@code [0, count)} on {@link #rangeCount}
	 * ranges, the calling thread taking the first.
	 * @param count the items
	 * @param threads the threads to spread them over ({@link #threads()} in a compile)
	 * @param task the work of one item
	 */
	static void forEach(int count, int threads, IntConsumer task) {
		forRanges(count, threads, (slot, from, to) -> {
			for (int i = from; i < to; i++) {
				task.accept(i);
			}
		});
	}

	/**
	 * Runs {@code task} once for each of {@link #rangeCount} ranges of {@code [0, count)}
	 * on its own thread, the calling thread taking range 0. Waits for every range and
	 * rethrows the earliest range's failure.
	 * @param count the items
	 * @param threads the threads to spread them over
	 * @param task the work of one range
	 */
	static void forRanges(int count, int threads, RangeTask task) {
		int t = rangeCount(count, threads);
		if (t <= 1) {
			if (count > 0) {
				task.run(0, 0, count);
			}
			return;
		}
		Throwable[] thrown = new Throwable[t];
		Thread[] workers = new Thread[t - 1];
		for (int k = 1; k < t; k++) {
			int from = rangeStart(k, count, t);
			int to = rangeStart(k + 1, count, t);
			int slot = k;
			workers[k - 1] = new Thread(null, () -> {
				try {
					task.run(slot, from, to);
				}
				catch (Throwable ex) {
					thrown[slot] = ex;
				}
			}, "rontolisp-wasm-" + k, STACK_BYTES);
			workers[k - 1].start();
		}
		try {
			task.run(0, 0, rangeStart(1, count, t));
		}
		catch (Throwable ex) {
			thrown[0] = ex;
		}
		boolean interrupted = false;
		for (Thread worker : workers) {
			while (true) {
				try {
					worker.join();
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
		// The earliest range's failure first, as one thread would have thrown it.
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
	}

	private static int rangeStart(int k, int count, int t) {
		return (int) ((long) k * count / t);
	}

}
