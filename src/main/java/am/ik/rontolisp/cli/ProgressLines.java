package am.ik.rontolisp.cli;

import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import am.ik.rontolisp.compiler.CompileProgress;
import org.jspecify.annotations.Nullable;

/**
 * The progress of a compile as the lines of a log: a stage is one line as it ends, with
 * the time it took ({@code expanding macros: 1.8 s}); one that lasts is said while it
 * runs too, soon after it began ({@code expanding macros ...}) and every 15 seconds from
 * then on ({@code still expanding macros, 30 s so far}), so that whoever waits is never
 * without a word for longer. What says those is a daemon thread of its own, from the
 * construction to {@link #close}. For a log that asks for the details a stage is said as
 * it begins, above what it found and made.
 */
public final class ProgressLines implements CompileProgress.Listener, AutoCloseable {

	/** The shortest stage that is said: a shorter one took 0.0 s. */
	private static final long SAID_FROM = TimeUnit.MILLISECONDS.toNanos(50);

	/** How long a stage runs before it is said to: a shorter one is one line. */
	private static final long ANNOUNCED_AFTER = TimeUnit.SECONDS.toNanos(3);

	/** How often a stage that goes on is said again. */
	private static final long REPEATED_EVERY = TimeUnit.SECONDS.toNanos(15);

	private final Consumer<String> lines;

	private final @Nullable Consumer<String> details;

	/** The stage that runs, or {@code null}. */
	private @Nullable String stage;

	private long started;

	/** How often the stage that runs was said so far. */
	private int said;

	private boolean closed;

	/**
	 * @param lines what a line of a stage is told
	 * @param details what a stage found or made is told, or {@code null} where nobody
	 * asks for it
	 */
	public ProgressLines(Consumer<String> lines, @Nullable Consumer<String> details) {
		this.lines = lines;
		this.details = details;
		Thread clock = new Thread(this::watch, "rontolisp-progress");
		clock.setDaemon(true);
		clock.start();
	}

	@Override
	public synchronized void stage(String name) {
		if (name.equals(this.stage)) {
			return;
		}
		done();
		this.stage = name;
		this.started = System.nanoTime();
		this.said = 0;
		if (this.details != null) {
			announce();
		}
		notifyAll();
	}

	/** Says the stage that runs: that it began, and from then on for how long it has. */
	private void announce() {
		this.lines.accept(this.said == 0 ? this.stage + " ..."
				: "still " + this.stage + ", " + time(this.said * REPEATED_EVERY).replace(".0 s", " s") + " so far");
		this.said++;
	}

	@Override
	public void detail(Supplier<String> text) {
		if (this.details != null) {
			String made = text.get();
			synchronized (this) {
				this.details.accept("  " + made
						+ (this.stage == null ? "" : " (after " + time(System.nanoTime() - this.started) + ")"));
			}
		}
	}

	/**
	 * Ends the stage that runs, as the next stage does. One that took no time to speak of
	 * is not said.
	 */
	public synchronized void done() {
		if (this.stage != null) {
			long took = System.nanoTime() - this.started;
			if (took >= SAID_FROM) {
				this.lines.accept(this.stage + ": " + time(took));
			}
			this.stage = null;
		}
	}

	/**
	 * Says no more. A stage still running was not {@link #done}: what it did failed, and
	 * whoever catches the failure says so.
	 */
	@Override
	public synchronized void close() {
		this.closed = true;
		this.stage = null;
		notifyAll();
	}

	/** Says the stage that runs each time it is due. */
	private synchronized void watch() {
		try {
			while (!this.closed) {
				if (this.stage == null) {
					wait();
					continue;
				}
				long left = this.started + (this.said == 0 ? ANNOUNCED_AFTER : this.said * REPEATED_EVERY)
						- System.nanoTime();
				if (left > 0) {
					TimeUnit.NANOSECONDS.timedWait(this, left);
					continue;
				}
				announce();
			}
		}
		catch (InterruptedException ex) {
			// nobody interrupts it but a process that ends
		}
	}

	/**
	 * A time as a log says it: {@code 0.4 s}, {@code 2 min}, {@code 2 min 41 s}.
	 * @param nanos the nanoseconds
	 * @return the time in words
	 */
	public static String time(long nanos) {
		long tenths = Math.round(nanos / 1e8);
		if (tenths < 600) {
			return String.format(Locale.ROOT, "%d.%d s", tenths / 10, tenths % 10);
		}
		long seconds = Math.round(nanos / 1e9);
		return seconds / 60 + " min" + (seconds % 60 == 0 ? "" : " " + seconds % 60 + " s");
	}

}
