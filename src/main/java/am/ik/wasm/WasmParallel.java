package am.ik.wasm;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

import org.jspecify.annotations.Nullable;

/**
 * Runs the per-function work of a wasm pass on several threads.
 * <p>
 * The items are the defined functions, by ordinal. Each writes only the result slot of
 * its own ordinal, or the accumulator of the contiguous range it is in, and the pass
 * combines the slots afterwards in ordinal order. What the pass answers is therefore what
 * one thread answers, whatever number of threads ran it.
 * <p>
 * On a JVM the threads join in one after another ({@link #ALONE_MILLIS}): most of what a
 * pass does it does before its code is compiled for good.
 */
final class WasmParallel {

	/** The most threads a pass uses. */
	static final int MAX_THREADS = 8;

	/**
	 * The threads' stacks: the compile's own depth ceiling (.kb/interpreter-stack.md),
	 * whatever the stack of the thread that calls a pass.
	 */
	private static final long STACK_BYTES = 16L << 20;

	/** The items a thread takes at once. */
	private static final int RUN = 8;

	/**
	 * How long the threads at work are alone with it before the next one joins in: none
	 * in a native image. What a JVM has not compiled for good yet counts its steps in
	 * memory the threads share, and eight of them are done with it no sooner than one,
	 * for four times the CPU.
	 */
	private static final long ALONE_MILLIS = System.getProperty("org.graalvm.nativeimage.imagecode") == null ? 50 : 0;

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
	 * Runs {@code task} for every ordinal in {@code [0, count)}. A thread takes a few
	 * items at a time: a program's long functions stand together. Waits for every thread
	 * and rethrows the earliest item's failure.
	 * @param count the items
	 * @param threads the threads to spread them over ({@link #threads()} in a compile)
	 * @param task the work of one item
	 */
	static void forEach(int count, int threads, IntConsumer task) {
		int t = rangeCount(count, threads);
		AtomicInteger next = new AtomicInteger();
		int[] failed = new int[t];
		@Nullable Throwable[] thrown = new Throwable[t];
		forRanges(t, t, (slot, from, to) -> {
			int i = 0;
			try {
				for (int run = next.getAndAdd(RUN); run < count; run = next.getAndAdd(RUN)) {
					for (i = run; i < Math.min(run + RUN, count); i++) {
						task.accept(i);
					}
				}
			}
			catch (Throwable ex) {
				failed[slot] = i;
				thrown[slot] = ex;
			}
		});
		int first = -1;
		for (int k = 0; k < t; k++) {
			if (thrown[k] != null && (first < 0 || failed[k] < failed[first])) {
				first = k;
			}
		}
		if (first >= 0) {
			rethrow(thrown[first]);
		}
	}

	/**
	 * Runs {@code task} once for each of {@link #rangeCount} ranges of {@code [0, count)}
	 * on as many threads at the most, or the only one on the calling thread. Waits for
	 * every range and rethrows the earliest range's failure.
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
		AtomicInteger next = new AtomicInteger();
		Runnable work = () -> {
			for (int slot = next.getAndIncrement(); slot < t; slot = next.getAndIncrement()) {
				try {
					task.run(slot, rangeStart(slot, count, t), rangeStart(slot + 1, count, t));
				}
				catch (Throwable ex) {
					thrown[slot] = ex;
				}
			}
		};
		List<Thread> workers = new ArrayList<>(t);
		boolean interrupted = false;
		while (workers.size() < t && next.get() < t) {
			Thread worker = new Thread(null, work, "rontolisp-wasm-" + workers.size(), STACK_BYTES);
			workers.add(worker);
			worker.start();
			interrupted |= ALONE_MILLIS > 0 && interrupted(() -> workers.get(0).join(ALONE_MILLIS));
		}
		for (Thread worker : workers) {
			while (interrupted(worker::join)) {
				interrupted = true;
			}
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}
		// The earliest range's failure first, as one thread would have thrown it.
		for (Throwable ex : thrown) {
			rethrow(ex);
		}
	}

	/** A wait for a thread. */
	@FunctionalInterface
	private interface Wait {

		void run() throws InterruptedException;

	}

	// Waits; whether the wait was cut short.
	private static boolean interrupted(Wait wait) {
		try {
			wait.run();
			return false;
		}
		catch (InterruptedException ex) {
			return true;
		}
	}

	private static void rethrow(@Nullable Throwable ex) {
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

	private static int rangeStart(int k, int count, int t) {
		return (int) ((long) k * count / t);
	}

}
