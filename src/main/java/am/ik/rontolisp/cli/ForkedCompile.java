package am.ik.rontolisp.cli;

import java.util.function.Supplier;

import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.CompileWarnings;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.NameCounter;
import org.jspecify.annotations.Nullable;

/**
 * A compile on a thread of its own beside the one on this thread, started with what the
 * compile path keeps per thread forked from this thread's: the source positions
 * ({@link SourceProvenance#fork}), the test of which warnings count
 * ({@link CompileWarnings#fork}) and the counters the expander numbers the names it
 * generates by ({@link LispMacroExpander#forkNameCounters}). The two compiles share their
 * input and no state either writes, so each answers what it would have answered on this
 * thread.
 *
 * @param <T> what the compile produces
 */
final class ForkedCompile<T extends @Nullable Object> {

	private final SourceProvenance.Fork positions;

	private final SizedThread.Started<T> started;

	private ForkedCompile(SourceProvenance.Fork positions, SizedThread.Started<T> started) {
		this.positions = positions;
		this.started = started;
	}

	/**
	 * Starts a compile on a thread of its own.
	 * @param <T> what the compile produces
	 * @param name the thread's name
	 * @param stackBytes its stack: this thread's, for the same depth ceiling
	 * @param compile the compile
	 * @return the started compile
	 */
	static <T extends @Nullable Object> ForkedCompile<T> start(String name, long stackBytes, Supplier<T> compile) {
		SourceProvenance.Fork positions = SourceProvenance.fork();
		CompileWarnings.Fork warnings = CompileWarnings.fork();
		NameCounter.Fork names = LispMacroExpander.forkNameCounters();
		return new ForkedCompile<>(positions,
				SizedThread.start(name, stackBytes, () -> positions.run(() -> warnings.run(() -> names.run(compile)))));
	}

	/**
	 * Waits for the compile: what it produced, or what it threw rethrown here.
	 * @return what it produced
	 */
	T join() {
		return this.started.join();
	}

	/**
	 * Places a failure of the compile on this thread, where the compile boundary reports
	 * it ({@link SourceProvenance.Fork#adoptFailure}).
	 * @param failure what the compile threw
	 */
	void adoptFailure(RuntimeException failure) {
		this.positions.adoptFailure(failure);
	}

}
