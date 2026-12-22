package am.ik.rontolisp.macro;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

/**
 * What the expander numbers one kind of name it generates by ({@code __flet<N>_f},
 * {@code __mv<N>}, ...): the process's count, or -- on a thread a compile runs on beside
 * another ({@link #fork}) -- that thread's own, continued from where the forking thread's
 * stood. The names of one program are unique, as one thread expands it; a forked thread
 * numbers as the forking thread would have from the fork on, so neither compile's names
 * depend on how the two threads interleave.
 */
public final class NameCounter {

	private final AtomicInteger shared = new AtomicInteger();

	private final ThreadLocal<int @Nullable []> own = new ThreadLocal<>();

	NameCounter() {
	}

	/**
	 * The next number, counted.
	 * @return it
	 */
	int getAndIncrement() {
		int[] own = this.own.get();
		return (own != null) ? own[0]++ : this.shared.getAndIncrement();
	}

	/** Where this thread's count stands. */
	private int current() {
		int[] own = this.own.get();
		return (own != null) ? own[0] : this.shared.get();
	}

	/** Counts numbers this thread hands out to nothing. */
	private void skip(int numbers) {
		int[] own = this.own.get();
		if (own != null) {
			own[0] += numbers;
		}
		else {
			this.shared.addAndGet(numbers);
		}
	}

	/**
	 * Where these counters stand on this thread, for a compile on another
	 * ({@link Fork#run}).
	 * @param counters the counters
	 * @return the fork
	 */
	static Fork fork(NameCounter... counters) {
		int[] next = new int[counters.length];
		for (int i = 0; i < counters.length; i++) {
			next[i] = counters[i].current();
		}
		return new Fork(counters.clone(), next);
	}

	/**
	 * Counters forked from a thread's ({@link NameCounter#fork}).
	 */
	public static final class Fork {

		private final NameCounter[] counters;

		private final int[] next;

		/** How many numbers of each counter the work took, once it has run. */
		private final int[] took;

		private Fork(NameCounter[] counters, int[] next) {
			this.counters = counters;
			this.next = next;
			this.took = new int[counters.length];
		}

		/**
		 * Runs work on the current thread numbering from where the forking thread stood.
		 * Once per fork: the numbers it hands out are the work's.
		 * @param <T> what the work produces
		 * @param work the work
		 * @return what it produced
		 */
		public <T extends @Nullable Object> T run(Supplier<T> work) {
			for (int i = 0; i < this.counters.length; i++) {
				this.counters[i].own.set(new int[] { this.next[i] });
			}
			try {
				return work.get();
			}
			finally {
				for (int i = 0; i < this.counters.length; i++) {
					int[] own = this.counters[i].own.get();
					this.took[i] = (own != null) ? own[0] - this.next[i] : 0;
					this.counters[i].own.remove();
				}
			}
		}

		/**
		 * Counts on the current thread as many numbers as the work took, once it has
		 * ended: this thread's counts then stand where they would had the work run on it,
		 * after what it counted itself meanwhile.
		 */
		public void countHere() {
			for (int i = 0; i < this.counters.length; i++) {
				this.counters[i].skip(this.took[i]);
			}
		}

	}

}
