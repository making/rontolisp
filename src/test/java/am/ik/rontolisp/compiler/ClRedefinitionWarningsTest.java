package am.ik.rontolisp.compiler;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import am.ik.rontolisp.ImplementationNames;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.codegen.jvm.JvmLispCompiler;
import am.ik.rontolisp.codegen.wasm.WasmLispCompiler;
import am.ik.rontolisp.eval.LispEvaluator;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The cross-backend pin for {@code (defun <cl-function> ...)}: the interpreter calls the
 * definition, the compile backends emit the standard operator, and -- the point of
 * {@link ClRedefinitionWarnings} -- they now SAY so. CL leaves the consequences undefined
 * (CLHS 11.1.2.1.2), so the defect being closed here is the silence, not the divergence.
 */
class ClRedefinitionWarningsTest {

	private static final String REDEFINES_RANDOM = """
			(defun random (&rest args) (declare (ignore args)) 42)
			(print (random 1000))
			(print (random 1000))
			""";

	private static List<LispVal> read(String source) {
		return LispReader.readAllFromString(source);
	}

	// The compile-time warnings of one compile, which both backends write to stderr
	// through CompileWarnings.
	private static String compileCapturingErr(Consumer<List<LispVal>> compile, String source) {
		ByteArrayOutputStream err = new ByteArrayOutputStream();
		PrintStream oldErr = System.err;
		System.setErr(new PrintStream(err));
		try {
			compile.accept(read(source));
		}
		finally {
			System.setErr(oldErr);
		}
		return err.toString();
	}

	@Test
	void theInterpreterCallsTheDefinitionAndTheCompileBackendsSayTheyDoNot() {
		// The interpreter resolves the call through the function cell, so 42 wins there
		// -- that half is unchanged, and is what makes the silence on the other two a
		// defect worth a diagnostic.
		LispEvaluator evaluator = new LispEvaluator(new PrintStream(new ByteArrayOutputStream()));
		LispVal last = null;
		for (LispVal expr : read(REDEFINES_RANDOM)) {
			last = evaluator.eval(expr);
		}
		assertThat(last).isEqualTo(new LispInteger(42));

		// Both compile backends name the operator, the file position of the FIRST call
		// site, and the way out -- once, however many call sites there are.
		String jvm = compileCapturingErr(program -> new JvmLispCompiler("Test").compile(program), REDEFINES_RANDOM);
		String wasm = compileCapturingErr(program -> new WasmLispCompiler().compile(program), REDEFINES_RANDOM);
		for (String warnings : List.of(jvm, wasm)) {
			assertThat(warnings).contains("redefines the COMMON-LISP function RANDOM")
				.contains("#'RANDOM function value still names it")
				.contains("CLHS 11.1.2.1.2");
			assertThat(warnings.lines().filter(line -> line.contains("redefines the COMMON-LISP")).count())
				.as("one warning per name, not per call site")
				.isEqualTo(1);
		}
	}

	@Test
	void aDefunSiteAndATopLevelSiteStillWarnOnce() {
		// The wasm top level compiles in contexts of its own; the names already reported
		// are the compilation's, not a context's. Read as the program's own file, so the
		// two sites' lines differ by position and cannot collapse into one.
		String source = """
				(defun random (&rest args) (declare (ignore args)) 42)
				(defun roll () (random 1000))
				(print (roll))
				(print (random 1000))
				""";
		String jvm = compileProgramFileCapturingErr(program -> new JvmLispCompiler("Test").compile(program),
				Features.JVM, source);
		String wasm = compileProgramFileCapturingErr(program -> new WasmLispCompiler().compile(program), Features.WASM,
				source);
		for (String warnings : List.of(jvm, wasm)) {
			assertThat(warnings.lines().filter(line -> line.contains("redefines the COMMON-LISP")).count())
				.as("one warning per name: %s", warnings)
				.isEqualTo(1);
			assertThat(warnings).contains("p.lisp:2:");
		}
	}

	// compileCapturingErr over the read the source-language seam makes of a program file
	// p.lisp, with the positions a warning is placed at recorded.
	private static String compileProgramFileCapturingErr(Consumer<List<LispVal>> compile, Features features,
			String source) {
		SourceProvenance.startRecording();
		try {
			return compileCapturingErr(ignored -> compile.accept(SourceProvenance
				.readingProgramSource(() -> LispReader.readAllFromString(source, features, "p.lisp"))), source);
		}
		finally {
			SourceProvenance.stopRecording();
		}
	}

	@Test
	void aClUserDefinitionOfAnImplementationInternalIsRefusedOnEveryPath() {
		// cl-user spells the name bare, as the implementation does: on the compile paths
		// its calls and the expansions' (string= coerces through %string) would meet,
		// silently or in a broken module. Every path refuses it alike, the interpreter
		// included, before anything runs; a package of the program's own takes it.
		// So is a name only a backend's dispatcher claims (%check-string: the JVM
		// type-checked its argument, wasm answered it) or only a bundled library defines
		// (bit-and calls the prelude's %bit-check-2).
		for (String definition : List.of("(defun %string (x) x)",
				"(rontolisp:wasm-import '%string :from \"host\" :as \"string\" :params '(:int) :returns :int)",
				"(progn (defmacro %remf-tail (x) x))", "(defun %check-string (x y) (list x y))",
				"(defun %bit-check-2 (name a b) (list name a b))")) {
			String source = definition + "\n(print (string= 'abc \"ABC\"))\n";
			LispEvaluator evaluator = new LispEvaluator(new PrintStream(new ByteArrayOutputStream()));
			assertThatThrownBy(() -> {
				for (LispVal expr : read(source)) {
					evaluator.eval(expr);
				}
			}).as(definition).hasMessageContaining("an implementation-internal name");
			assertThatThrownBy(
					() -> am.ik.rontolisp.cli.CompileFrontendAccess.corpus(source, Features.JVM, false, false))
				.as(definition)
				.hasMessageContaining("an implementation-internal name")
				.hasMessageContaining("define it in a package of your own");
			// The CLI's front end asks it of what the load inliner read, ahead of the
			// ASDF
			// runtime it splices (which defines such names itself).
			assertThatThrownBy(
					() -> am.ik.rontolisp.cli.CompileFrontendAccess.withSystemPath(source, List.of(), false, false))
				.as(definition)
				.hasMessageContaining("an implementation-internal name");
		}
		// There it is the package's own symbol on the interpreter too, read ahead of the
		// definition as the compile paths' whole-program resolution reads it, and the
		// library's expansions keep calling cl's (string= coerces through %string).
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		LispEvaluator evaluator = new LispEvaluator(new PrintStream(out, true));
		evaluator.evalSource("""
				(defpackage :own-internal (:use :cl))
				(in-package :own-internal)
				(defun ahead (x) (%string x))
				(defun %string (x) (list x))
				(print (list (ahead 1) (string= 'abc "ABC")))
				""", null);
		// A form at a time, as the REPL reads, from its definition on.
		LispVal last = null;
		for (LispVal expr : read("""
				(defun %string-compare (&rest arguments) arguments)
				(list (%string-compare 1) (string< "abc" "abd"))
				""")) {
			last = evaluator.eval(expr);
		}
		assertThat(out.toString().strip()).isEqualTo("((1) T)");
		assertThat(last == null ? null : last.print()).isEqualTo("((1) 2)");
		// The refused names are the implementation's: every % name its Java declares as a
		// constant or its bundled Lisp defines outside a package of its own, no more.
		Set<String> census = implementationNameCensus();
		assertThat(census.stream().filter(name -> !ImplementationNames.contains(name)).sorted().toList())
			.as("spelled by the implementation but not in ImplementationNames")
			.isEmpty();
		assertThat(ImplementationNames.beyondClInternals()
			.stream()
			.filter(name -> !census.contains(name) || PackageRegistry.isClInternal(name))
			.sorted()
			.toList()).as("in ImplementationNames but no longer spelled, or a cl internal").isEmpty();
	}

	private static final Pattern NAME_CONSTANT = Pattern.compile("static final String \\w+ = \"(%[^\"\\s]*)\";");

	private static final Pattern FUNCTION_DEFINITION = Pattern.compile(
			"\\((?:defun|rontolisp:async-defun|defmacro|defgeneric|defmethod)\\s+(%[^\\s()]+)",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern IN_PACKAGE = Pattern.compile("^\\s*\\(in-package\\s+[#:\"]*([^)\\s\"]+)",
			Pattern.CASE_INSENSITIVE);

	// The % names the main sources spell: a String constant's (a whole upper-case name,
	// not a prefix), and a function definition's in Java-embedded Lisp (a .formatted
	// text block spells % as %%; a template's <name> or %s is no name) or in a bundled
	// .lisp file outside a package of its own. Comment lines are skipped.
	private static Set<String> implementationNameCensus() {
		Set<String> names = new TreeSet<>();
		try (Stream<Path> files = Files.walk(Path.of("src/main"))) {
			for (Path file : files.filter(Files::isRegularFile).toList()) {
				String name = file.getFileName().toString();
				boolean java = name.endsWith(".java");
				if (!java && !name.endsWith(".lisp")) {
					continue;
				}
				String text = Files.readString(file);
				if (java) {
					Matcher constant = NAME_CONSTANT.matcher(text);
					while (constant.find()) {
						String spelled = constant.group(1);
						if (spelled.equals(spelled.toUpperCase(Locale.ROOT)) && !spelled.endsWith("-")) {
							names.add(spelled);
						}
					}
				}
				boolean own = false;
				for (String line : text.lines().toList()) {
					String trimmed = line.strip();
					Matcher inPackage = IN_PACKAGE.matcher(line);
					if (!java && inPackage.find()) {
						own = !List.of("CL-USER", "COMMON-LISP-USER", "CL", "COMMON-LISP")
							.contains(inPackage.group(1).toUpperCase(Locale.ROOT));
					}
					if (own || trimmed.startsWith(";") || trimmed.startsWith("*") || trimmed.startsWith("//")
							|| trimmed.startsWith("/*")) {
						continue;
					}
					Matcher definition = FUNCTION_DEFINITION.matcher(line);
					while (definition.find()) {
						String spelled = definition.group(1).toUpperCase(Locale.ROOT);
						if (java && spelled.startsWith("%%")) {
							spelled = spelled.substring(1);
						}
						if (!spelled.equals("%S") && !spelled.substring(1).matches(".*([<>$]|%S$).*")) {
							names.add(spelled);
						}
					}
				}
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return names;
	}

	@Test
	void theScalarBackendReportsItToo() {
		// --no-gc has its own dispatcher and its own reachability walk: a (defun sqrt
		// ...) is never even enqueued there, because every (sqrt ...) call site
		// compiles to the built-in -- which is precisely the override to report, so the
		// warning is armed against the DEFINED names rather than the reachable ones.
		String source = """
				(defun sqrt (x) (* x 2))
				(defun twice (x) (sqrt x))
				(rontolisp:wasm-export 'twice :params '(:long) :returns :long)
				""";
		assertThat(compileCapturingErr(program -> am.ik.rontolisp.codegen.wasm.NoGcWasmCompiler.builder()
			.optimize(OptimizeLevel.NONE)
			.build()
			.compile(program), source)).contains("redefines the COMMON-LISP function SQRT");
	}

	@Test
	void aNameTheBackendDoesNotInterceptIsNotReported() {
		// The warning is armed before the operator dispatch and disarmed by the
		// ordinary call path, so it fires only where an interception really overrode a
		// definition. A defun of a name outside the cl package is nobody's business,
		// and a cl name reached through the ordinary path (the shape wait.lisp's `sleep`
		// and compile-runtime.lisp's `compile` rely on) must stay silent -- otherwise
		// every program splicing those libraries would be told its own runtime is
		// wrong.
		String ownName = """
				(defun my-random (n) (* n 2))
				(print (my-random 21))
				""";
		assertThat(compileCapturingErr(program -> new JvmLispCompiler("Test").compile(program), ownName))
			.doesNotContain("redefines the COMMON-LISP");
		assertThat(compileCapturingErr(program -> new WasmLispCompiler().compile(program), ownName))
			.doesNotContain("redefines the COMMON-LISP");

		// A definition that is never CALLED overrode nothing, so there is nothing to
		// report either.
		String definedButUnused = "(defun random (&rest args) (declare (ignore args)) 42)\n(print 1)\n";
		assertThat(compileCapturingErr(program -> new JvmLispCompiler("Test").compile(program), definedButUnused))
			.doesNotContain("redefines the COMMON-LISP");
		assertThat(compileCapturingErr(program -> new WasmLispCompiler().compile(program), definedButUnused))
			.doesNotContain("redefines the COMMON-LISP");
	}

}
