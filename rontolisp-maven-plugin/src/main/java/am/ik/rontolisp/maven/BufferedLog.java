package am.ik.rontolisp.maven;

import java.util.ArrayList;
import java.util.List;

import org.apache.maven.plugin.logging.Log;
import org.jspecify.annotations.Nullable;

/**
 * A log that keeps what it is told, in order, until it is given the log to say it to
 * ({@link #replay}), and from then on says each line there as it is told: what an
 * execution's compile says while it runs before its turn ({@link CompileAhead}), said
 * where Maven reaches the execution, under its header. The stage the compile is in is
 * said as it is told, to the log of the execution before it ({@link #sayNow}): a compile
 * that ran unsaid would leave who waits for it guessing.
 */
final class BufferedLog implements Log {

	private enum Level {

		DEBUG, INFO, WARN, ERROR

	}

	private record Line(Level level, @Nullable CharSequence content, @Nullable Throwable error) {
	}

	private final List<Line> lines = new ArrayList<>();

	/** Where a line is said as it is told: before the turn, for {@link #sayNow} alone. */
	private Log live;

	private boolean replayed;

	/**
	 * @param live the log of the execution compiled beside this one's
	 */
	BufferedLog(Log live) {
		this.live = live;
	}

	/**
	 * Says a line as it is told, whatever is kept.
	 * @param line the line
	 */
	synchronized void sayNow(String line) {
		this.live.info(line);
	}

	/**
	 * Says a line as it is told where the turn has not come, and nothing where it has.
	 * @param line the line
	 */
	synchronized void sayBefore(String line) {
		if (!this.replayed) {
			this.live.info(line);
		}
	}

	/**
	 * Says every line kept so far to a log, in the order it was told, and each line told
	 * from now on.
	 * @param log the log
	 */
	synchronized void replay(Log log) {
		this.live = log;
		this.replayed = true;
		this.lines.forEach(line -> say(line, log));
		this.lines.clear();
	}

	private static void say(Line line, Log log) {
		switch (line.level()) {
			case DEBUG -> say(line, log::debug, log::debug, log::debug);
			case INFO -> say(line, log::info, log::info, log::info);
			case WARN -> say(line, log::warn, log::warn, log::warn);
			case ERROR -> say(line, log::error, log::error, log::error);
		}
	}

	private static void say(Line line, java.util.function.Consumer<CharSequence> content,
			java.util.function.BiConsumer<CharSequence, Throwable> both, java.util.function.Consumer<Throwable> error) {
		if (line.content() != null && line.error() != null) {
			both.accept(line.content(), line.error());
		}
		else if (line.content() != null) {
			content.accept(line.content());
		}
		else if (line.error() != null) {
			error.accept(line.error());
		}
	}

	private synchronized void keep(Level level, @Nullable CharSequence content, @Nullable Throwable error) {
		Line line = new Line(level, content == null ? null : content.toString(), error);
		if (this.replayed) {
			say(line, this.live);
		}
		else {
			this.lines.add(line);
		}
	}

	@Override
	public synchronized boolean isDebugEnabled() {
		return this.live.isDebugEnabled();
	}

	@Override
	public void debug(CharSequence content) {
		keep(Level.DEBUG, content, null);
	}

	@Override
	public void debug(CharSequence content, Throwable error) {
		keep(Level.DEBUG, content, error);
	}

	@Override
	public void debug(Throwable error) {
		keep(Level.DEBUG, null, error);
	}

	@Override
	public boolean isInfoEnabled() {
		return true;
	}

	@Override
	public void info(CharSequence content) {
		keep(Level.INFO, content, null);
	}

	@Override
	public void info(CharSequence content, Throwable error) {
		keep(Level.INFO, content, error);
	}

	@Override
	public void info(Throwable error) {
		keep(Level.INFO, null, error);
	}

	@Override
	public boolean isWarnEnabled() {
		return true;
	}

	@Override
	public void warn(CharSequence content) {
		keep(Level.WARN, content, null);
	}

	@Override
	public void warn(CharSequence content, Throwable error) {
		keep(Level.WARN, content, error);
	}

	@Override
	public void warn(Throwable error) {
		keep(Level.WARN, null, error);
	}

	@Override
	public boolean isErrorEnabled() {
		return true;
	}

	@Override
	public void error(CharSequence content) {
		keep(Level.ERROR, content, null);
	}

	@Override
	public void error(CharSequence content, Throwable error) {
		keep(Level.ERROR, content, error);
	}

	@Override
	public void error(Throwable error) {
		keep(Level.ERROR, null, error);
	}

}
