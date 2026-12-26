package am.ik.rontolisp.testsupport;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs a compile with its {@code System.err} captured and fails on any
 * {@code warning: ... is undefined} line -- per THREAD ({@link ThreadStdio}), so several
 * compiles may run at once and each still sees only its own warnings.
 *
 * <p>
 * <b>A test that prints a compile warning must assert on it.</b> When the corpus lost its
 * {@code TokenizersLibrary} splice, the WASM guard compiled fifteen undefined-call
 * warnings to standard output and PASSED -- the program was broken, the breakage was on
 * the console, and nobody reads the output of a green test. Warnings reach
 * {@code System.err} whether a backend buffers them per attempt or prints them straight
 * through ({@code compiler/CompileWarnings}), so capturing that stream catches both. A
 * compile runs on the thread that called it, or on one it starts and waits for
 * ({@code cli/WasmSourceCompiler}), which writes where its creator does.
 */
public final class UndefinedWarnings {

	private static final Pattern UNDEFINED_VARIABLE = Pattern.compile("warning: the variable (\\S+) is undefined;");

	private UndefinedWarnings() {
	}

	/**
	 * Runs {@code compile} with this thread's {@code System.err} captured, echoes what it
	 * printed, and asserts that none of it is an undefined-function warning. A read of a
	 * name nothing defines that the compiled source itself spells
	 * ({@code the variable NAME is undefined}) is the program's own: the corpus reads
	 * such names on purpose to show the run-time {@code unbound-variable}. A name only a
	 * splice reaches still fails.
	 * @param <T> the compile's result type
	 * @param source the program text the compile was read from
	 * @param compile the compile to run
	 * @return whatever it produced
	 */
	public static <T> T forbid(String source, Supplier<T> compile) {
		ByteArrayOutputStream captured = new ByteArrayOutputStream();
		T result;
		try (var _ = ThreadStdio.err(captured)) {
			result = compile.get();
		}
		finally {
			System.err.print(captured.toString(Charset.defaultCharset()));
		}
		String text = source.toUpperCase(Locale.ROOT);
		assertThat(captured.toString(Charset.defaultCharset())
			.lines()
			.filter(line -> line.contains("warning: ") && line.contains("is undefined"))
			.filter(line -> !readBySource(line, text))
			.toList())
			.as("undefined-function warnings from the compile: a name the program reaches is not "
					+ "being spliced, so the pass pipeline is wrong")
			.isEmpty();
		return result;
	}

	private static boolean readBySource(String line, String upperSource) {
		Matcher variable = UNDEFINED_VARIABLE.matcher(line);
		// The name as a whole token of the source, not a substring of a longer one.
		return variable.find()
				&& Pattern.compile("(?<![^\\s()'`,])" + Pattern.quote(variable.group(1)) + "(?![^\\s()'`,])")
					.matcher(upperSource)
					.find();
	}

}
