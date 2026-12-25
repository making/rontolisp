package am.ik.rontolisp.compiler;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.eval.LispEvaluator;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The catalog invariant: <strong>a CL FUNCTION the evaluator lowers in operator position
 * must have a function VALUE too.</strong> A name with an {@code evalCons} case and no
 * {@code BuiltinFunctionWrappers} entry answered "The function NAME is undefined" for
 * {@code #'name} on every backend -- and the consumer is not only {@code mapcar}: rove's
 * {@code form-inspect} rewrites every non-macro form inside an {@code ok} into
 * {@code (apply #'op args)}, so an assertion merely MENTIONING such a name died as a
 * recorded error, or -- when the name only built an argument, {@code #'vector} being the
 * sighting -- as a silent false assertion with the function under test never called.
 *
 * <p>
 * The sweep is table-driven over {@link PackageRegistry#clFunctionNames()} rather than
 * over a hand-kept list, so a new built-in classified as a CL function fails here until
 * it has a value.
 */
class BuiltinFunctionWrapperCatalogTest {

	/**
	 * The standard generic functions the static subset models with no built-in
	 * definition: each is a value through its synthesized standard methods before the
	 * program defines a method, and stays one after.
	 */
	private static final List<String> STANDARD_GENERICS = List.of(LispNames.PRINT_OBJECT, LispNames.INITIALIZE_INSTANCE,
			LispNames.REINITIALIZE_INSTANCE, LispNames.SHARED_INITIALIZE, LispNames.MAKE_LOAD_FORM);

	@Test
	void everyClFunctionNameHasAFunctionValue() {
		LispEvaluator evaluator = new LispEvaluator(new PrintStream(new ByteArrayOutputStream()));
		List<String> undefined = new ArrayList<>();
		for (String name : PackageRegistry.clFunctionNames()) {
			try {
				evaluator.eval(LispReader.readFromString("(symbol-function '" + name + ")"));
			}
			catch (RuntimeException notAFunction) {
				undefined.add(name + " -- " + notAFunction.getMessage());
			}
		}
		assertThat(undefined).isEmpty();
	}

	@Test
	void aStandardGenericStaysAValueAfterTheProgramDefinesAMethod() {
		// A program method joins the generic the standard methods made; it does not
		// replace the value.
		LispEvaluator evaluator = new LispEvaluator(new PrintStream(new ByteArrayOutputStream()));
		for (var form : LispReader.readAllFromString("""
				(defclass point () ((x :initarg :x :initform 0)))
				(defmethod print-object ((p point) stream) (princ "#<point>" stream))
				(defmethod initialize-instance ((p point) &rest args) p)
				(defmethod reinitialize-instance ((p point) &rest args) p)
				(defmethod shared-initialize ((p point) slots &rest args) p)
				(defmethod make-load-form ((p point) &optional environment) nil)
				""")) {
			evaluator.eval(form);
		}
		for (String name : STANDARD_GENERICS) {
			assertThat(evaluator.eval(LispReader.readFromString("(functionp (symbol-function '" + name + "))")).print())
				.as(name)
				.isEqualTo("T");
		}
	}

	@Test
	void aWrapperNameResolvesToItsCatalogLambda() {
		// The interpreter reads the function value of a lowered-only built-in out of the
		// SAME catalog the compile paths inject, so the four backends cannot answer
		// different arities for one #'name.
		assertThat(BuiltinFunctionWrappers.lambdaFor(LispNames.ELT)).isNotNull();
		assertThat(BuiltinFunctionWrappers.lambdaFor(LispNames.COERCE)).isNotNull();
		assertThat(BuiltinFunctionWrappers.lambdaFor("NO-SUCH-BUILT-IN")).isNull();
		// #'concatenate costs the TOTAL LENGTH, not the sum of the prefixes, on every
		// compile path (.kb/string-accumulate-cost.md): the string arm sizes one
		// make-string and replaces each piece into it, the list arm folds from the RIGHT.
		// The wrapper used to fold pairwise through %string-concat, so (apply
		// #'concatenate 'string lines) over a 12.8 MB tokenizer.json's 495,920 lines cost
		// about 2.7e12 character copies and never returned.
		assertThat(java.util.Objects.requireNonNull(BuiltinFunctionWrappers.lambdaFor(LispNames.CONCATENATE)).print())
			.doesNotContain("%STRING-CONCAT")
			.contains("(MAKE-STRING ", "(REPLACE ", ":FROM-END T");
	}

	@Test
	void aWrapperThatCallsAPreludeHelperIsInjectedFullOnlyBesideIt() {
		// #'make-broadcast-stream / #'write-to-string call a prelude defun the
		// compile paths splice only for a program that can reach it: the full shape is
		// injected exactly where that defun is in the program, the narrow one elsewhere,
		// while the catalog lambda (the interpreter's value) is always the full one.
		assertThat(injected(LispNames.MAKE_BROADCAST_STREAM, Set.of()))
			.isEqualTo("(SETQ MAKE-BROADCAST-STREAM (LAMBDA NIL (%MAKE-STRING-OUTPUT-STREAM)))");
		assertThat(injected(LispNames.MAKE_BROADCAST_STREAM, Set.of(LispNames.MAKE_BROADCAST_STREAM_INTERNAL)))
			.isEqualTo("(SETQ MAKE-BROADCAST-STREAM (LAMBDA (&REST |c|) (%MAKE-BROADCAST-STREAM |c|)))");
		assertThat(injected(LispNames.WRITE_TO_STRING, Set.of()))
			.isEqualTo("(SETQ WRITE-TO-STRING (LAMBDA (|a|) (WRITE-TO-STRING |a|)))");
		assertThat(injected(LispNames.WRITE_TO_STRING, Set.of(LispNames.WRITE_TO_STRING_KEYED_INTERNAL)))
			.isEqualTo("(SETQ WRITE-TO-STRING (LAMBDA (|a| &REST |kw|)"
					+ " (IF |kw| (%WRITE-TO-STRING-KEYED |a| |kw|) (WRITE-TO-STRING |a|))))");
		assertThat(
				java.util.Objects.requireNonNull(BuiltinFunctionWrappers.lambdaFor(LispNames.WRITE_TO_STRING)).print())
			.isEqualTo("(LAMBDA (|a| &REST |kw|) (IF |kw| (%WRITE-TO-STRING-KEYED |a| |kw|) (WRITE-TO-STRING |a|)))");
		assertThat(injected(LispNames.READ_FROM_STRING, Set.of()))
			.isEqualTo("(SETQ READ-FROM-STRING (LAMBDA (|a|) (READ-FROM-STRING |a|)))");
		assertThat(injected(LispNames.READ_FROM_STRING, Set.of(LispNames.READ_FROM_STRING_FULL_INTERNAL)))
			.isEqualTo("(SETQ READ-FROM-STRING (LAMBDA (|s| &REST |r|)"
					+ " (IF |r| (APPLY #'%READ-FROM-STRING-FULL |s| |r|) (READ-FROM-STRING |s|))))");
	}

	@Test
	void aStreamOperatorsWrapperCallsTheGrayDispatchOnlyBesideIt() {
		// A program carrying the Gray dispatch helper gets the wrapper that calls it, so
		// #'read-char handed a Gray instance reaches stream-read-char; any other program
		// keeps the catalog wrapper.
		assertThat(injected(LispNames.READ_CHAR, Set.of()))
			.isEqualTo("(SETQ READ-CHAR (LAMBDA (&OPTIONAL |s| (|e| T) |v| |r|) (READ-CHAR |s| |e| |v|)))");
		assertThat(injected(LispNames.READ_CHAR, Set.of("RONTOLISP::%GRAY-READ-CHAR-DISPATCH")))
			.isEqualTo("(SETQ READ-CHAR (LAMBDA (&OPTIONAL |s| (|e| T) |v| |r|)"
					+ " (RONTOLISP::%GRAY-READ-CHAR-DISPATCH |s| |e| |v|)))");
		assertThat(injected(LispNames.WRITE_STRING, Set.of("RONTOLISP::%GRAY-WRITE-STRING-BOUNDS-DISPATCH")))
			.isEqualTo("(SETQ WRITE-STRING (LAMBDA (|s| &OPTIONAL |st| &REST |kw|)"
					+ " (RONTOLISP::%GRAY-WRITE-STRING-BOUNDS-DISPATCH |s| |st| (GETF |kw| :START 0) (GETF |kw| :END))))");
		assertThat(BuiltinFunctionWrappers.grayDispatchHelpers(LispNames.CAR)).isEmpty();
		// format's t is *standard-output*, read where the program gives it a global;
		// its writers' t is *terminal-io*. The destination is checked once.
		String resolved = "(IF (EQ |dest| T) (SETQ |dest| *STANDARD-OUTPUT*) NIL) (%CHECK-STREAM |dest| ";
		assertThat(values(LispNames.FORMAT, false)).doesNotContain("*STANDARD-OUTPUT*")
			.contains("(WRITE-STRING |__fmt_str| |dest|)")
			.containsOnlyOnce("%CHECK-STREAM");
		assertThat(values(LispNames.FORMAT, true)).contains(resolved)
			.contains("(WRITE-STRING |__fmt_str| |dest|)")
			.containsOnlyOnce("%CHECK-STREAM");
		assertThat(values(LispNames.FORMAT, true, "%GRAY-WRITE-STRING-DISPATCH", "%GRAY-FRESH-LINE-DISPATCH"))
			.contains(resolved)
			.contains("(RONTOLISP::%GRAY-WRITE-STRING-DISPATCH |__fmt_str| |dest|)")
			.contains("(RONTOLISP::%GRAY-FRESH-LINE-DISPATCH |dest|)")
			.containsOnlyOnce("%CHECK-STREAM");
		// close's value is no catalog wrapper: its tail is checked beside the helper too.
		assertThat(values(LispNames.CLOSE, false)).contains("(CLOSE |a0|)")
			.doesNotContain("RONTOLISP::%GRAY-CLOSE-DISPATCH");
		assertThat(values(LispNames.CLOSE, false, "%GRAY-CLOSE-DISPATCH"))
			.contains("(RONTOLISP::%GRAY-CLOSE-DISPATCH |a0|)")
			.contains("(%CHECK-KEYWORDS-ABORT |r| \"CLOSE\")")
			.doesNotContain("(CLOSE |a0|)");
	}

	private static String values(String name, boolean standardOutputBound, String... helpers) {
		Set<String> defined = java.util.Arrays.stream(helpers)
			.map(helper -> "RONTOLISP::" + helper)
			.collect(java.util.stream.Collectors.toSet());
		return injected(name, FunctionValueWrappers.generate(defined, Set.of(), Set.of(), standardOutputBound));
	}

	private static String injected(String name, Set<String> defined) {
		return injected(name, BuiltinFunctionWrappers.generate(defined));
	}

	private static String injected(String name, List<LispVal> wrappers) {
		return wrappers.stream()
			.map(LispVal::print)
			.filter(form -> form.startsWith("(SETQ " + name + " "))
			.findFirst()
			.orElseThrow();
	}

}
