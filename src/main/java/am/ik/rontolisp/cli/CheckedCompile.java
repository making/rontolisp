package am.ik.rontolisp.cli;

import java.util.Objects;
import java.util.function.Supplier;

import am.ik.rontolisp.compiler.CompileProgress;
import am.ik.rontolisp.compiler.CompileWarnings;
import am.ik.rontolisp.macro.LispMacroExpander;
import org.jspecify.annotations.Nullable;

/**
 * The two compiles of a program whose source has definitions nothing live names
 * ({@link CompileFrontend.Result#whole}): one of the program without them, which ships,
 * and one of the whole program, for what it says -- the error or the warnings of a
 * definition, which only compiling it tells. The program with nothing dead in it is
 * compiled once and never gets here.
 */
final class CheckedCompile {

	private CheckedCompile() {
	}

	/**
	 * Compiles both programs at once, the whole one on a thread of its own
	 * ({@link ForkedCompile}). A failure of the whole program is the program's, whatever
	 * became of the other compile, and the lines printed and counted are the whole
	 * program's.
	 * @param <T> what the compile that ships produces
	 * @param shipped compiles the program that ships
	 * @param whole compiles the whole program
	 * @param stackBytes this thread's stack, for the same depth ceiling
	 * @return what {@code shipped} produced
	 */
	static <T> T of(Supplier<T> shipped, Supplier<?> whole, long stackBytes) {
		ForkedCompile<Attempt<Object>> check = ForkedCompile.start("rontolisp-compile-whole", stackBytes,
				() -> Attempt.of(whole));
		Attempt<T> made = Attempt.of(shipped);
		CompileProgress.stage("checking the definitions nothing uses");
		Attempt<Object> checked = check.join();
		if (checked.thrown() instanceof RuntimeException failure) {
			check.adoptFailure(failure);
		}
		checked.speak();
		return made.beside(checked);
	}

	/**
	 * Compiles one program after the other on this thread, the whole one first: where
	 * there is no other thread (the browser), or one backend for both (a test's).
	 * @param <T> what the compile that ships produces
	 * @param shipped compiles the program that ships, as if no other compile ran
	 * @param whole compiles the whole program
	 * @return what {@code shipped} produced
	 */
	static <T> T inTurn(Supplier<T> shipped, Supplier<?> whole) {
		Attempt<Object> checked = LispMacroExpander.forkNameCounters().run(() -> Attempt.of(whole));
		checked.speak();
		return Attempt.of(shipped).beside(checked);
	}

	/**
	 * What a compile made or what it threw, and the lines it would have printed.
	 *
	 * @param <T> what the compile produces
	 * @param made what it produced, or {@code null}
	 * @param thrown what it threw, or {@code null}
	 * @param lines its lines, held
	 */
	private record Attempt<T>(@Nullable T made, @Nullable Throwable thrown, CompileWarnings.Held lines) {

		static <T> Attempt<T> of(Supplier<? extends T> compile) {
			CompileWarnings.Held lines = CompileWarnings.hold();
			try (lines) {
				return new Attempt<>(compile.get(), null, lines);
			}
			catch (RuntimeException | Error ex) {
				return new Attempt<>(null, ex, lines);
			}
		}

		/** Prints and counts the lines, and throws what was thrown. */
		void speak() {
			this.lines.release();
			orThrow();
		}

		/**
		 * What the compile that ships made. A function only it finds undefined is a
		 * definition the tree-shaker dropped and a call reaches: that is printed too.
		 */
		T beside(Attempt<?> whole) {
			this.lines.releaseUndefinedFunctionsBeside(whole.lines);
			return orThrow();
		}

		private T orThrow() {
			if (this.thrown instanceof RuntimeException failure) {
				throw failure;
			}
			if (this.thrown != null) {
				throw (Error) this.thrown;
			}
			return Objects.requireNonNull(this.made);
		}

	}

}
