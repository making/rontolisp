package am.ik.rontolisp.compiler;

import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

/**
 * Where a compile says which of its stages runs, to whoever waits for it: the log of the
 * build it is part of, or standard error under {@code --progress}.
 *
 * <p>
 * A pass says it where it runs -- {@link #stage} as a stage begins, which ends the one
 * before it, and {@link #detail} for what a stage found or made -- and knows neither who
 * listens nor how long anything took: the clock is the listener's. With no listener on
 * the thread ({@link #listen}) both do nothing, and with one the compile makes the same
 * bytes.
 *
 * <p>
 * The listener is one thread's. A compile made on a thread of its own beside this one's
 * (the second module of a program, the check of a whole program) says nothing, and the
 * wait for it is a stage of this one's: what is told is one sequence.
 */
public final class CompileProgress {

	/** Who is told how far a compile is. */
	public interface Listener {

		/**
		 * A stage begins, and the one before it has ended. The stage that runs begun
		 * again is that stage going on.
		 * @param name what the compile does now, as a line of a log says it
		 * ({@code expanding macros})
		 */
		void stage(String name);

		/**
		 * What the stage that runs found or made, for a log that asks for it.
		 * @param text makes the line, where it is wanted
		 */
		void detail(Supplier<String> text);

	}

	/**
	 * Tells a listener how far this thread's compile is, until closed.
	 */
	public static final class Scope implements AutoCloseable {

		private final @Nullable Listener previous;

		private Scope(@Nullable Listener previous) {
			this.previous = previous;
		}

		@Override
		public void close() {
			if (this.previous == null) {
				LISTENER.remove();
			}
			else {
				LISTENER.set(this.previous);
			}
		}

	}

	private static final ThreadLocal<@Nullable Listener> LISTENER = new ThreadLocal<>();

	private CompileProgress() {
	}

	/**
	 * Tells a listener how far this thread's compile is.
	 * @param listener the listener
	 * @return the scope to close
	 */
	public static Scope listen(Listener listener) {
		Scope scope = new Scope(LISTENER.get());
		LISTENER.set(listener);
		return scope;
	}

	/**
	 * A stage of this thread's compile begins, and the one before it has ended.
	 * @param name what the compile does now ({@code expanding macros})
	 */
	public static void stage(String name) {
		Listener listener = LISTENER.get();
		if (listener != null) {
			listener.stage(name);
		}
	}

	/**
	 * What the stage that runs found or made: counts and sizes.
	 * @param text makes the line, where a listener wants it
	 */
	public static void detail(Supplier<String> text) {
		Listener listener = LISTENER.get();
		if (listener != null) {
			listener.detail(text);
		}
	}

}
