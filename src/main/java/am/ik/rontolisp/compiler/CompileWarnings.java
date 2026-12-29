package am.ik.rontolisp.compiler;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.SourceLocation;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.macro.LispMacroExpander;
import org.jspecify.annotations.Nullable;

/**
 * Where a backend emits a compile-time WARNING -- a diagnostic that is printed rather
 * than thrown, so it never reaches the compile boundary's failure decoration
 * ({@code RontoLispCli.locateCompileFailure}) -- and where the compile boundary learns
 * how many of them were about the program's own source, which is what
 * {@code --warnings-as-errors} fails the compile on.
 *
 * <p>
 * <b>Three kinds of line.</b> A {@link #warn warning} is about a form of the program: it
 * is placed at that form ({@code file:line:column: warning: ...}) and it may be counted.
 * A {@link #styleWarning style warning} (a {@code style-warning} a macro signalled while
 * it expanded) is placed the same way and never counted. A {@link #note} states what the
 * build did or what the host now owes (the {@code :async t} and {@code --host-fetch}
 * obligations, a missing JDK): it is printed verbatim and never counted, because there is
 * nothing in the source to change.
 *
 * <p>
 * <b>Which warnings count</b> ({@link #startCounting}): those placed in the program's own
 * source -- a unit the source-language seam read
 * ({@link SourceProvenance#programSourceLocation}) -- and not in a file the boundary
 * calls a dependency's (a system a dist installed). A spliced library is read past the
 * seam, so its warnings are printed and never counted; a warning about a form a macro
 * built is placed, and judged, at the innermost located form around it
 * ({@link SourceProvenance#enterForm}).
 *
 * <p>
 * <b>Why this is not just {@code System.err.println}.</b> A backend may compile the same
 * program more than once and keep only the last result: {@code JvmLispCompiler} gates its
 * runtime helper GROUPS on a scan of the source program, checks the prediction against
 * the emitted bytecode, and re-runs the whole compile with the mispredicted group forced
 * on. Every warning of the discarded attempt had already been printed, so one
 * undefined-function call site warned TWICE for one compile. A warning belongs to the
 * attempt that SHIPS, which is only known once the attempt finishes -- so an attempt
 * buffers its warnings here and flushes them (printing and counting) when it is the one
 * that produced the output; a discarded attempt's warnings are neither.
 *
 * <p>
 * <b>Buffering is opt-in, per thread.</b> Without an open attempt {@link #warn} prints
 * straight through, which is what every other caller (the {@code --no-gc} backend, which
 * never re-runs a compile) wants and keeps its output byte-identical; the GC WASM backend
 * re-runs a compile to outline an oversized function and opens attempts like the JVM
 * backend. Within an attempt the lines are deduplicated, so a call site reached twice by
 * one attempt's own passes says it once.
 */
public final class CompileWarnings {

	/**
	 * The lines of the in-flight attempt, each mapped to whether it counts, or
	 * {@code null} when not buffering.
	 */
	private static final ThreadLocal<@Nullable Map<String, Boolean>> PENDING = new ThreadLocal<>();

	/** The count of the compile in flight on this thread, or {@code null}. */
	private static final ThreadLocal<@Nullable Counter> COUNTER = new ThreadLocal<>();

	/** The runs of one compile on this thread ({@link #reruns}), or {@code null}. */
	private static final ThreadLocal<@Nullable Reruns> RERUNS = new ThreadLocal<>();

	/** What this thread's compiles would print, held ({@link #hold}), or {@code null}. */
	private static final ThreadLocal<@Nullable Held> HELD = new ThreadLocal<>();

	/**
	 * Where this thread's compile writes its warnings instead of stderr, or {@code null}.
	 */
	private static final ThreadLocal<@Nullable Consumer<String>> OUTPUT = new ThreadLocal<>();

	/**
	 * Where this thread's compile reports the complete list of its warnings
	 * ({@link #fullWarnings(String, int)}), or {@code null}.
	 */
	private static final ThreadLocal<@Nullable Consumer<FullWarningList>> FULL = new ThreadLocal<>();

	/**
	 * The complete list of a compile's warnings, and how many library statements its
	 * default text counts and leaves out.
	 *
	 * @param text the lines, each ended
	 * @param omittedStatements how many library statements the default text leaves out
	 */
	public record FullWarningList(String text, int omittedStatements) {
	}

	/**
	 * Sends what this thread's compile prints to a sink rather than standard error, until
	 * closed: the plugin's Maven log. Counting is unchanged.
	 */
	public static final class RedirectedOutput implements AutoCloseable {

		private final @Nullable Consumer<String> previous;

		private RedirectedOutput(@Nullable Consumer<String> previous) {
			this.previous = previous;
		}

		@Override
		public void close() {
			if (this.previous == null) {
				OUTPUT.remove();
			}
			else {
				OUTPUT.set(this.previous);
			}
		}

	}

	/**
	 * Reports the complete warning list of this thread's compile to a sink, until closed.
	 */
	public static final class CollectingFullWarnings implements AutoCloseable {

		private final @Nullable Consumer<FullWarningList> previous;

		private CollectingFullWarnings(@Nullable Consumer<FullWarningList> previous) {
			this.previous = previous;
		}

		@Override
		public void close() {
			if (this.previous == null) {
				FULL.remove();
			}
			else {
				FULL.set(this.previous);
			}
		}

	}

	/**
	 * Sends what this thread's compile prints to a sink rather than standard error.
	 * @param sink what each line is told
	 * @return the scope to close
	 */
	public static RedirectedOutput output(Consumer<String> sink) {
		RedirectedOutput scope = new RedirectedOutput(OUTPUT.get());
		OUTPUT.set(sink);
		return scope;
	}

	/**
	 * Reports the complete warning list of this thread's compile to a sink.
	 * @param sink what each complete list is told
	 * @return the scope to close
	 */
	public static CollectingFullWarnings fullWarnings(Consumer<FullWarningList> sink) {
		CollectingFullWarnings scope = new CollectingFullWarnings(FULL.get());
		FULL.set(sink);
		return scope;
	}

	/**
	 * Reports the complete warning list of the compile in flight on this thread, where
	 * one collects it.
	 * @param text the complete list, each line ended
	 * @param omittedStatements how many library statements the default text leaves out
	 */
	public static void fullWarnings(String text, int omittedStatements) {
		Consumer<FullWarningList> sink = FULL.get();
		if (sink != null) {
			sink.accept(new FullWarningList(text, omittedStatements));
		}
	}

	/**
	 * The lines of a compile whose output may yet be thrown away whole: a caller that
	 * compiles one program two ways and ships one module ({@code cli/WasmSourceCompiler},
	 * a start-up run where the program is compiled or left to its module) holds each
	 * compile's lines and releases those of the one it ships.
	 */
	public static final class Held implements AutoCloseable {

		private final Map<String, Boolean> lines = new LinkedHashMap<>();

		private Held() {
		}

		/** Ends the holding; what was held stays, for {@link #release()}. */
		@Override
		public void close() {
			HELD.remove();
		}

		/** Prints and counts what was held, as where it was held. */
		public void release() {
			this.lines.forEach(CompileWarnings::print);
		}

		/**
		 * Prints and counts the undefined functions among what was held that another
		 * compile did not find undefined at the same place.
		 * @param said the other compile's lines
		 */
		public void releaseUndefinedFunctionsBeside(Held said) {
			Set<String> known = new HashSet<>();
			said.lines.keySet().forEach(line -> known.add(undefinedFunction(line)));
			this.lines.forEach((line, counts) -> {
				String undefined = undefinedFunction(line);
				if (!undefined.isEmpty() && !known.contains(undefined)) {
					print(line, counts);
				}
			});
		}

		/** The place and the name an undefined function's line gives; else empty. */
		private static String undefinedFunction(String line) {
			int end = line.indexOf(UNDEFINED);
			return end >= 0 && line.contains(THE_FUNCTION) ? line.substring(0, end) : "";
		}

	}

	/**
	 * The runs of one compile a caller runs again with less of the program
	 * ({@code eval/CompiledAheadForms}): a line an earlier run printed is not printed, or
	 * counted, again by a later one.
	 */
	public static final class Reruns implements AutoCloseable {

		private final java.util.Set<String> printed = new java.util.HashSet<>();

		private boolean again;

		private Reruns() {
		}

		/** Marks the start of a run after the first. */
		public void again() {
			this.again = true;
		}

		@Override
		public void close() {
			RERUNS.remove();
		}

	}

	/** What {@link #startCounting} opened: the dependency test and the count so far. */
	private static final class Counter {

		final Predicate<String> dependency;

		int count;

		Counter(Predicate<String> dependency) {
			this.dependency = dependency;
		}

	}

	private CompileWarnings() {
	}

	/**
	 * Emits a compile-time warning about a form of the program: buffered when an attempt
	 * is open on this thread (see {@link #startAttempt()}), printed to {@code System.err}
	 * otherwise, as {@code file:line:column: warning: text} when the form (or the located
	 * form around it) has a position in a named file.
	 * @param subject the form the warning is about, or {@code null} when it is about no
	 * one form
	 * @param text the warning, without the {@code warning: } label or a position
	 */
	public static void warn(@Nullable LispVal subject, String text) {
		SourceLocation location = SourceProvenance.warningLocation(subject);
		String line = (location == null ? "" : location.prefix()) + "warning: " + text;
		emit(line, counts(subject));
	}

	/**
	 * Emits a style warning about a form of the program -- a {@code style-warning} Lisp
	 * code signalled while a macro expanded -- placed like {@link #warn} and labelled
	 * {@code style-warning: }; never counted, as SBCL's {@code compile-file} leaves
	 * {@code failure-p} alone for one.
	 * @param subject the form the warning is about, or {@code null} when it is about no
	 * one form
	 * @param text the warning, without a label or a position
	 */
	public static void styleWarning(@Nullable LispVal subject, String text) {
		SourceLocation location = SourceProvenance.warningLocation(subject);
		emit((location == null ? "" : location.prefix()) + "style-warning: " + text, false);
	}

	/**
	 * Emits a line that states what the build did or what the host now owes, rather than
	 * something about the program to change: buffered and printed like a warning, never
	 * counted.
	 * @param line the complete line
	 */
	public static void note(String line) {
		emit(line, false);
	}

	/**
	 * Warns about a function name no definition has, which the backend compiles to signal
	 * when it runs.
	 * @param subject the form the warning is about, or {@code null} when it is about no
	 * one form
	 * @param name the function-namespace name
	 * @param consequence what the backend compiled it as
	 */
	public static void warnUndefinedFunction(@Nullable LispVal subject, String name, String consequence) {
		warn(subject, THE_FUNCTION + ClosRegistry.functionNameForReport(name) + UNDEFINED + consequence
				+ PackageRegistry.standardNameAdvice(name));
	}

	private static final String THE_FUNCTION = "the function ";

	private static final String UNDEFINED = " is undefined; ";

	/**
	 * Warns about a read of a variable nothing defines or assigns, which the backend
	 * compiles to signal {@code unbound-variable} when it runs
	 * ({@code ReadBeforeStore.collectUndefined}). Placed at the located form around the
	 * read.
	 * @param name the variable's name
	 */
	public static void warnUndefinedVariable(String name) {
		warn(null, "the variable " + name + " is undefined; compiled as a run-time unbound-variable"
				+ PackageRegistry.standardNameAdvice(name));
	}

	/**
	 * Warns about an expansion-time argument-shape rejection the backend is compiling as
	 * a call-time {@code program-error} ({@code LispMacroExpander.lowerProgramError}, the
	 * undefined-function precedent): the program still fails at that call, so say so at
	 * compile time, where the position is known. A {@code %program-error} whose message
	 * is built at run time is a runtime check, not a static rejection, and warns nothing.
	 * @param form the {@code %program-error} form (carrying the rejected call's position)
	 */
	public static void warnStaticProgramError(LispCons form) {
		String message = LispMacroExpander.staticProgramErrorMessage(form);
		if (message != null) {
			warn(form, message + "; compiled as a call-time program-error");
		}
	}

	/**
	 * Warns as a {@code (%compile-warning "text" form)} says, and answers the form to
	 * compile in its place. Its position is the located form around it.
	 * @param marker the {@code %compile-warning} form
	 * @return its {@code form}
	 */
	public static LispVal warnedForm(LispCons marker) {
		List<LispVal> parts = marker.toList();
		warn(marker, ((LispString) parts.get(1)).value());
		return parts.get(2);
	}

	private static boolean counts(@Nullable LispVal subject) {
		Counter counter = COUNTER.get();
		if (counter == null) {
			return false;
		}
		SourceLocation location = SourceProvenance.programSourceLocation(subject);
		return location != null && (location.file() == null || !counter.dependency.test(location.file()));
	}

	private static void emit(String line, boolean counts) {
		Map<String, Boolean> pending = PENDING.get();
		if (pending == null) {
			print(line, counts);
		}
		else {
			pending.merge(line, counts, Boolean::logicalOr);
		}
	}

	private static void print(String line, boolean counts) {
		Held held = HELD.get();
		if (held != null) {
			held.lines.merge(line, counts, Boolean::logicalOr);
			return;
		}
		Reruns reruns = RERUNS.get();
		if (reruns != null && !reruns.printed.add(line) && reruns.again) {
			return;
		}
		Consumer<String> output = OUTPUT.get();
		if (output != null) {
			output.accept(line);
		}
		else {
			System.err.println(line);
		}
		Counter counter = COUNTER.get();
		if (counts && counter != null) {
			counter.count++;
		}
	}

	/**
	 * Starts holding what this thread's compiles print and count, until
	 * {@link Held#close}: nothing reaches the output but what {@link Held#release} lets
	 * out. Not reentrant.
	 * @return what is held
	 */
	public static Held hold() {
		Held held = new Held();
		HELD.set(held);
		return held;
	}

	/**
	 * Opens the runs of one compile on this thread, which {@link Reruns#close} ends: what
	 * the first printed is printed once.
	 * @return the runs
	 */
	public static Reruns reruns() {
		Reruns reruns = new Reruns();
		RERUNS.set(reruns);
		return reruns;
	}

	/**
	 * Starts counting, on this thread, the warnings about the program's own source that
	 * reach the output -- printed straight through or flushed with the attempt that
	 * shipped. The compile boundary opens it around the whole compile, inside the
	 * {@link SourceProvenance} recording scope the count is judged against, and reads
	 * {@link #counted()} before it writes anything.
	 * @param dependency whether a source file is a dependency's (a system a dist
	 * installed): its warnings are printed and not counted, the way a build tool caps a
	 * registry dependency's lints
	 */
	public static void startCounting(Predicate<String> dependency) {
		COUNTER.set(new Counter(dependency));
	}

	/**
	 * How many counted warnings the compile in flight on this thread has emitted so far;
	 * 0 when nothing is counting.
	 * @return the count
	 */
	public static int counted() {
		Counter counter = COUNTER.get();
		return counter == null ? 0 : counter.count;
	}

	/** Stops counting on this thread, in a {@code finally}. */
	public static void stopCounting() {
		COUNTER.remove();
	}

	/**
	 * This thread's count for a compile another thread runs beside this one's: a warning
	 * there is judged by the same test of what a dependency's file is ({@link Fork#run}),
	 * and what that thread {@link #hold holds} is printed and counted where it is
	 * released.
	 * @return the fork; one of nothing when this thread is not counting
	 */
	public static Fork fork() {
		Counter counter = COUNTER.get();
		return new Fork((counter == null) ? null : counter.dependency);
	}

	/**
	 * A thread's count forked for a compile on another thread ({@link #fork}).
	 */
	public static final class Fork {

		private final @Nullable Predicate<String> dependency;

		private Fork(@Nullable Predicate<String> dependency) {
			this.dependency = dependency;
		}

		/**
		 * Runs work on the current thread judging its warnings as the forking thread
		 * does.
		 * @param <T> what the work produces
		 * @param work the work
		 * @return what it produced
		 */
		public <T extends @Nullable Object> T run(java.util.function.Supplier<T> work) {
			if (this.dependency == null) {
				return work.get();
			}
			COUNTER.set(new Counter(this.dependency));
			try {
				return work.get();
			}
			finally {
				COUNTER.remove();
			}
		}

	}

	/**
	 * Starts buffering the warnings of one compile attempt on this thread, discarding
	 * anything a previous attempt left. Every path out of the attempt must reach
	 * {@link #flushAttempt()} or {@link #discardAttempt()}; a buffer left open would
	 * swallow the warnings of whatever compiles next on this thread. Not reentrant: only
	 * a backend's own top-level compile loop opens one.
	 */
	public static void startAttempt() {
		PENDING.set(new LinkedHashMap<>());
	}

	/**
	 * Prints the attempt's lines, in the order they were first emitted, counts its
	 * counted warnings, and ends it.
	 */
	public static void flushAttempt() {
		Map<String, Boolean> pending = PENDING.get();
		PENDING.remove();
		if (pending != null) {
			pending.forEach(CompileWarnings::print);
		}
	}

	/**
	 * Ends the attempt without printing or counting anything: its output was thrown away,
	 * so its warnings describe a compile that never happened.
	 */
	public static void discardAttempt() {
		PENDING.remove();
	}

	/**
	 * Runs work whose warnings belong to no attempt -- the compile path's read-time image
	 * ({@code eval/ReadTimeImage}), whose forms the macro-time pass processes again and
	 * reports -- so nothing it emits is printed or counted. An attempt open around it is
	 * left as it was.
	 * @param work the work
	 */
	public static void discarding(Runnable work) {
		Map<String, Boolean> open = PENDING.get();
		PENDING.set(new LinkedHashMap<>());
		try {
			work.run();
		}
		finally {
			if (open == null) {
				PENDING.remove();
			}
			else {
				PENDING.set(open);
			}
		}
	}

}
