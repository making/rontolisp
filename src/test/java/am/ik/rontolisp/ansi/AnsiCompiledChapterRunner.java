package am.ik.rontolisp.ansi;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.cli.RontoLispCli;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * Runs ONE chapter of the ANSI test suite as ONE compiled program
 * ({@link CompiledBackend}: wasm-GC or the JVM) and writes the result lines
 * {@link AnsiCompliance.ChapterResult#parse} counts.
 * <p>
 * The compile path takes a program whole, so the interpreter driver's unit -- a form,
 * evaluated on its own under {@code catch (Throwable)} -- has two counterparts here:
 * <ul>
 * <li>A form the compiler refuses refuses the whole program. The refused form is taken
 * out and the chapter compiled again: a {@code deftest} form so lost is a {@code REFUSED}
 * test, any other form a {@code %%%COMPILE} lost form. The compiler reports one refusal
 * per compile, so a chapter costs one compile per refused form; a refusal that names no
 * position, or a wrong one, is found by bisecting the chapter's forms.</li>
 * <li>A form that ends the run (a raw trap or Java exception, a condition no handler
 * takes, a stall) ends every form behind it. A {@code deftest} form so lost is a
 * {@code TRAP} test and is skipped at run time on the next run ({@code *ansi-skip*} in
 * {@code rt-shim.lisp}, read from standard input), so it costs a run, not a compile; any
 * other form is taken out and compiled again as a {@code %%%EVAL} (or, for a stall,
 * {@code %%%HANG}) lost form. The next run resumes at that form ({@code *ansi-resume*}):
 * every form before it runs again, but its tests do not, since the earlier run reported
 * them.</li>
 * </ul>
 * The counted output is each run's up to the form that ended it, then the last run's,
 * then the lines for what was taken out.
 */
public final class AnsiCompiledChapterRunner {

	private static final Pattern LOCATION = Pattern.compile("^(?:error: )?(.*?\\.lisp):(\\d+):(\\d+): (.*)$",
			Pattern.DOTALL);

	private static final long COMPILE_STACK_BYTES = 2L << 30;

	private final Path suite;

	private final String chapter;

	private final String shim;

	private final Path work;

	private final CompiledBackend backend;

	private final long stallNanos;

	private final List<Form> forms = new ArrayList<>();

	/** Forms taken out of the program, with the line that reports each. */
	private final Map<Integer, String> excluded = new TreeMap<>();

	/** Deftest forms skipped at run time, with the line that reports each. */
	private final Map<Integer, String> skipped = new TreeMap<>();

	private final List<String> readFailures = new ArrayList<>();

	/** The form a run resumes at: the tests before it ran in an earlier run. */
	private int resume;

	private int compiles;

	private int runs;

	private AnsiCompiledChapterRunner(Path suite, String chapter, Path shim, Path work, CompiledBackend backend,
			long stallNanos) throws IOException {
		this.suite = suite;
		this.chapter = chapter;
		this.shim = Files.readString(shim, StandardCharsets.UTF_8);
		this.work = work;
		this.backend = backend;
		this.stallNanos = stallNanos;
	}

	/**
	 * Entry point of the child process.
	 * @param args suite directory, chapter name, shim path, scratch directory, backend
	 * @throws Exception when a suite file cannot be read or a run cannot be started
	 */
	public static void main(String[] args) throws Exception {
		PrintStream out = new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true,
				StandardCharsets.UTF_8);
		// The compiler's own warnings go to standard error, which the parent keeps out
		// of the counted output.
		out.print(run(Path.of(args[0]), args[1], Path.of(args[2]), Path.of(args[3]), CompiledBackend.of(args[4])));
		out.flush();
	}

	/**
	 * Measures one chapter.
	 * @param suite the suite directory
	 * @param chapter the chapter name
	 * @param shim the RT shim
	 * @param work the scratch directory the program is written to and run in
	 * @param backend what the chapter is compiled to
	 * @return the result lines
	 * @throws Exception when a suite file cannot be read or a run cannot be started
	 */
	static String run(Path suite, String chapter, Path shim, Path work, CompiledBackend backend) throws Exception {
		return new AnsiCompiledChapterRunner(suite, chapter, shim, work, backend,
				TimeUnit.SECONDS.toNanos(Integer.getInteger("rontolisp.ansi.stall", 45)))
			.run();
	}

	private String run() throws Exception {
		collectForms();
		Files.createDirectories(this.work);
		Files.deleteIfExists(this.work.resolve("trace.log"));
		Path source = this.work.resolve("chapter.lisp");
		Path artifact = this.work.resolve(this.backend.artifact());
		String output = "";
		// The results of the runs a later run resumed from: each kept up to the form
		// that ended it.
		StringBuilder kept = new StringBuilder();
		boolean compiled = false;
		// The form the last refusal's position named, and that refusal. A position can
		// be wrong (a refused LOAD names the form before it), which shows as the same
		// refusal surviving the named form's removal; then the newly named form is
		// checked, and if the refusal does not first appear there, the last one is put
		// back and the form found by bisecting.
		Integer located = null;
		String lastRefusal = null;
		while (true) {
			if (!compiled) {
				Program program = render(Integer.MAX_VALUE);
				Files.writeString(source, program.text(), StandardCharsets.UTF_8);
				String failure = compile(source, artifact);
				if (failure != null) {
					String refusal = stripLocation(failure);
					Integer culprit = program.formAt(failure);
					if (culprit != null && located != null && refusal.equals(lastRefusal)
							&& !firstRefusedAt(culprit, shape(failure), source, artifact)) {
						this.excluded.remove(located);
						culprit = null;
					}
					lastRefusal = refusal;
					located = culprit;
					if (culprit == null) {
						culprit = bisect(failure, source, artifact);
					}
					if (culprit == null || this.excluded.containsKey(culprit)) {
						output = "%%%ABORT the chapter does not compile without its forms: " + oneLine(failure) + "\n";
						break;
					}
					exclude(culprit, "REFUSED", "%%%COMPILE", oneLine(stripLocation(failure)));
					continue;
				}
				compiled = true;
			}
			Run run = execute();
			output = run.output();
			trace("run " + this.runs + ": " + (run.finished() ? "finished"
					: (run.timedOut() ? "stalled" : oneLine(run.reason())) + " after form " + lastMarker(output)));
			if (run.finished()) {
				break;
			}
			Integer last = lastMarker(output);
			if (last == null || this.excluded.containsKey(last) || this.skipped.containsKey(last)) {
				output += "%%%ABORT the run ended before any form: " + oneLine(run.reason()) + "\n";
				break;
			}
			kept.append(output, 0, Math.max(0, output.lastIndexOf("%%%AT " + last + "\n")));
			this.resume = last;
			Form form = this.forms.get(indexOf(last));
			if (run.timedOut()) {
				// A stall costs the form, as on the interpreter (%%%HANG counts as a
				// skipped form there).
				if (form.testName() != null) {
					this.skipped.put(last, "%%%HANG " + last);
				}
				else {
					this.excluded.put(last, "%%%HANG " + last);
					compiled = false;
				}
			}
			else if (form.testName() != null) {
				this.skipped.put(last, "TRAP " + form.testName() + " " + oneLine(run.reason()));
			}
			else {
				this.excluded.put(last, "%%%EVAL " + last + " " + oneLine(run.reason()));
				compiled = false;
			}
		}
		StringBuilder sb = kept.append(output);
		this.readFailures.forEach(line -> sb.append(line).append('\n'));
		this.excluded.values().forEach(line -> sb.append(line).append('\n'));
		this.skipped.values().forEach(line -> sb.append(line).append('\n'));
		sb.append("%%%STATS compiles=").append(this.compiles).append(" runs=").append(this.runs).append('\n');
		return sb.toString();
	}

	private void exclude(int index, String testKind, String formKind, String reason) {
		Form form = this.forms.get(indexOf(index));
		this.excluded.put(index, form.testName() != null ? testKind + " " + form.testName() + " " + reason
				: formKind + " " + index + " " + reason);
	}

	private void collectForms() throws IOException {
		int index = 0;
		for (String rel : AnsiChapterRunner.SuiteLayout.chapterFiles(this.suite, this.chapter)) {
			String source = Files.readString(this.suite.resolve(rel), StandardCharsets.UTF_8);
			for (String text : TopLevelSplitter.split(source)) {
				int idx = index++;
				if (text.regionMatches(true, 0, "(in-package", 0, 11)) {
					// one package for every form, as on the interpreter
					continue;
				}
				LispVal form;
				try {
					form = LispReader.readFirstForm(text, this.backend.features(), rel);
				}
				catch (Throwable t) {
					this.readFailures.add("%%%READ " + idx + " " + oneLine(String.valueOf(t.getMessage())));
					continue;
				}
				this.forms.add(new Form(idx, rel, text, AnsiChapterRunner.deftestName(form), definedVariable(form)));
			}
		}
	}

	private int indexOf(int formIndex) {
		for (int i = 0; i < this.forms.size(); i++) {
			if (this.forms.get(i).index() == formIndex) {
				return i;
			}
		}
		throw new IllegalArgumentException("no form " + formIndex);
	}

	/**
	 * The program: the shim, the run-time skip list, then every form not taken out, each
	 * preceded by its marker, and a stand-in for each variable definition taken out. Only
	 * the first {@code limit} forms still in are rendered.
	 */
	private Program render(int limit) {
		StringBuilder sb = new StringBuilder(this.shim);
		sb.append("""

				(setq *ansi-resume* (parse-integer (read-line *standard-input*)))

				(setq *ansi-skip*
				      (let ((skips nil) (line nil))
				        (loop (setq line (read-line *standard-input* nil nil))
				              (when (or (null line) (string= line "")) (return skips))
				              (push (parse-integer line) skips))))

				(defun %ansi-at (i)
				  (setq *ansi-form* i)
				  (format t "%%%AT ~a~%" i))
				""");
		Map<Integer, Integer> lines = new LinkedHashMap<>();
		String file = null;
		int rendered = 0;
		for (Form form : this.forms) {
			boolean out = this.excluded.containsKey(form.index());
			if (out && form.variable() == null) {
				continue;
			}
			if (!out && rendered++ >= limit) {
				break;
			}
			if (!form.file().equals(file)) {
				file = form.file();
				sb.append("\n(format t \"%%%FILE ").append(file).append("~%\")\n");
			}
			if (out) {
				sb.append("\n(defvar |").append(form.variable()).append("|)\n");
				continue;
			}
			sb.append("\n(%ansi-at ").append(form.index()).append(")\n");
			lines.put(lineOf(sb), form.index());
			sb.append(form.text()).append('\n');
		}
		sb.append("\n(format t \"%%%END~%\")\n");
		return new Program(sb.toString(), lines);
	}

	private static int lineOf(CharSequence text) {
		int line = 1;
		for (int i = 0; i < text.length(); i++) {
			if (text.charAt(i) == '\n') {
				line++;
			}
		}
		return line;
	}

	/**
	 * The form a refusal that names no position is in: the first form whose presence
	 * makes a program of the forms before it refuse the same way.
	 */
	private @Nullable Integer bisect(String failure, Path source, Path artifact) throws Exception {
		String shape = shape(failure);
		int live = (int) this.forms.stream().filter(f -> !this.excluded.containsKey(f.index())).count();
		if (refuses(0, shape, source, artifact)) {
			return null;
		}
		// invariant: the first lo forms compile clean of this refusal, the first hi do
		// not
		int lo = 0;
		int hi = live;
		while (hi - lo > 1) {
			int mid = (lo + hi) >>> 1;
			if (refuses(mid, shape, source, artifact)) {
				hi = mid;
			}
			else {
				lo = mid;
			}
		}
		int seen = 0;
		for (Form form : this.forms) {
			if (!this.excluded.containsKey(form.index()) && ++seen == hi) {
				return form.index();
			}
		}
		return null;
	}

	/** Whether the refusal first appears at form {@code index}, which is still in. */
	private boolean firstRefusedAt(int index, String shape, Path source, Path artifact) throws Exception {
		int position = 0;
		for (Form form : this.forms) {
			if (!this.excluded.containsKey(form.index())) {
				position++;
			}
			if (form.index() == index) {
				break;
			}
		}
		return refuses(position, shape, source, artifact) && !refuses(position - 1, shape, source, artifact);
	}

	/**
	 * Whether the program of the first {@code limit} forms still in refuses the same way.
	 */
	private boolean refuses(int limit, String shape, Path source, Path artifact) throws Exception {
		Files.writeString(source, render(limit).text(), StandardCharsets.UTF_8);
		String f = compile(source, artifact);
		return f != null && shape(f).equals(shape);
	}

	private static String shape(String failure) {
		return stripLocation(failure).replaceAll("[0-9]+", "#");
	}

	private static String stripLocation(String failure) {
		Matcher m = LOCATION.matcher(failure);
		return m.matches() ? m.group(4) : failure;
	}

	/** Compiles in this JVM, whose JIT stays warm across the chapter's compiles. */
	private @Nullable String compile(Path source, Path artifact) throws InterruptedException, IOException {
		this.compiles++;
		Files.deleteIfExists(artifact);
		AtomicReference<@Nullable String> failure = new AtomicReference<>();
		Thread thread = new Thread(null, () -> {
			try {
				RontoLispCli cli = new RontoLispCli(InputStream.nullInputStream(),
						new PrintStream(OutputStream.nullOutputStream(), true, StandardCharsets.UTF_8));
				cli.run(new String[] { source.toString(), "-o", artifact.toString() });
				if (cli.exitCode() != 0) {
					failure.set("exit code " + cli.exitCode());
				}
			}
			catch (Throwable t) {
				failure.set(t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
			}
		}, "ansi-compile", COMPILE_STACK_BYTES);
		thread.start();
		thread.join();
		String f = failure.get();
		if (f == null && !Files.exists(artifact)) {
			f = "the compiler wrote no output";
		}
		trace("compile " + this.compiles + ": " + (f == null ? "ok" : oneLine(f)));
		return f;
	}

	/** What each compile and run answered, for a chapter whose cost is worth reading. */
	private void trace(String line) throws IOException {
		Files.writeString(this.work.resolve("trace.log"), line + "\n", StandardCharsets.UTF_8,
				java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
	}

	private record Run(String output, boolean finished, boolean timedOut, String reason) {
	}

	private Run execute() throws Exception {
		this.runs++;
		// The run's working directory is the scratch directory (wasmtime preopens it):
		// the files and streams chapters write and read files in it, which the
		// interpreter run may too.
		Process process = new ProcessBuilder(this.backend.runCommand()).directory(this.work.toFile()).start();
		try (OutputStream stdin = process.getOutputStream()) {
			stdin.write((this.resume + "\n").getBytes(StandardCharsets.UTF_8));
			for (Integer skip : this.skipped.keySet()) {
				stdin.write((skip + "\n").getBytes(StandardCharsets.UTF_8));
			}
			stdin.write('\n');
		}
		StringBuilder sb = new StringBuilder();
		ByteArrayOutputStream err = new ByteArrayOutputStream();
		AtomicLong lastOutput = new AtomicLong(System.nanoTime());
		Thread drain = Thread.ofVirtual().start(() -> {
			try (InputStream in = process.getInputStream()) {
				byte[] buffer = new byte[8192];
				int n;
				while ((n = in.read(buffer)) > 0) {
					synchronized (sb) {
						sb.append(new String(buffer, 0, n, StandardCharsets.UTF_8));
					}
					lastOutput.set(System.nanoTime());
				}
			}
			catch (IOException ignored) {
				// the process died mid-read; whatever arrived is the record
			}
		});
		Thread drainErr = Thread.ofVirtual().start(() -> {
			try (InputStream in = process.getErrorStream()) {
				in.transferTo(err);
			}
			catch (IOException ignored) {
				// as above
			}
		});
		boolean done;
		while (!(done = process.waitFor(1, TimeUnit.SECONDS))) {
			if (System.nanoTime() - lastOutput.get() > this.stallNanos) {
				break;
			}
		}
		if (!done) {
			process.destroyForcibly();
			process.waitFor();
		}
		drain.join(5000);
		drainErr.join(5000);
		String output;
		synchronized (sb) {
			output = sb.toString();
		}
		boolean finished = done && process.exitValue() == 0 && output.contains("%%%END");
		return new Run(output, finished, !done, reason(err.toString(StandardCharsets.UTF_8)));
	}

	/**
	 * Why the run ended: the program's own {@code Unhandled condition:} line, else
	 * wasmtime's {@code wasm trap:} line or the JVM's uncaught exception, else the last
	 * line of the report that is neither a frame nor a heading.
	 */
	static String reason(String stderr) {
		String condition = null;
		String trap = null;
		String last = null;
		for (String line : stderr.split("\n")) {
			String s = line.strip().replaceFirst("^\\d+:", "").strip();
			if (s.startsWith("Unhandled condition:") && condition == null) {
				condition = s;
			}
			else if (s.contains("wasm trap: ")) {
				trap = s.substring(s.indexOf("wasm trap: "));
			}
			else if (s.startsWith("Exception in thread ") && trap == null) {
				trap = s.replaceFirst("^Exception in thread \"[^\"]*\" ", "");
			}
			else if (!s.isEmpty() && !s.matches("^0x\\p{XDigit}+ - .*") && !s.startsWith("Caused by:")
					&& !s.startsWith("at ") && !s.matches("^\\.\\.\\. \\d+ more$")
					&& !s.startsWith("Error: failed to run main module") && !s.startsWith("failed to invoke")
					&& !s.startsWith("error while executing") && !s.startsWith("note:")) {
				last = s;
			}
		}
		String reason = condition != null ? condition : trap != null ? trap : last;
		return reason == null ? "the run ended without a message" : reason;
	}

	private static @Nullable Integer lastMarker(String output) {
		Integer last = null;
		for (String line : output.split("\n")) {
			String s = line.strip();
			if (s.startsWith("%%%AT ")) {
				last = Integer.valueOf(s.substring(6).strip());
			}
		}
		return last;
	}

	private static String oneLine(String message) {
		String s = message.replace('\n', ' ').replace('\r', ' ');
		return s.length() > 300 ? s.substring(0, 300) : s;
	}

	/**
	 * The variable a {@code defvar}/{@code defparameter}/{@code defconstant} form
	 * defines, or null.
	 */
	private static @Nullable String definedVariable(LispVal form) {
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& List.of("DEFVAR", "DEFPARAMETER", "DEFCONSTANT").contains(head.name())
				&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
			return name.name();
		}
		return null;
	}

	/**
	 * A top-level form of the chapter. {@code variable} is the variable it defines, if
	 * any: such a form taken out leaves {@code (defvar variable)} in its place, so a
	 * later form reading the variable compiles and signals {@code unbound-variable} when
	 * it runs, as it does on the interpreter, instead of being refused in turn.
	 */
	private record Form(int index, String file, String text, @Nullable String testName, @Nullable String variable) {
	}

	private record Program(String text, Map<Integer, Integer> lines) {

		/** The form a located refusal names, or null when it names none of the forms. */
		@Nullable Integer formAt(String failure) {
			Matcher m = LOCATION.matcher(failure);
			if (!m.matches()) {
				return null;
			}
			int line = Integer.parseInt(m.group(2));
			Integer found = null;
			for (Map.Entry<Integer, Integer> e : this.lines.entrySet()) {
				if (e.getKey() <= line) {
					found = e.getValue();
				}
				else {
					break;
				}
			}
			return found;
		}

	}

}
