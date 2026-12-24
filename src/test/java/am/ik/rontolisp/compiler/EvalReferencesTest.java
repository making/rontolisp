package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.SymbolCensus;
import am.ik.rontolisp.macro.UserMacroRows;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EvalReferencesTest {

	private static Set<String> definitions(String source) {
		Set<String> names = new TreeSet<>();
		for (LispVal form : EvalReferences.process(LispReader.readAllFromString(source))) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& LispNames.DEFUN.equals(head.name()) && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name) {
				names.add(name.name());
			}
		}
		return names;
	}

	private static Set<String> references(String source) {
		Set<String> names = new TreeSet<>();
		for (LispVal form : EvalReferences.process(LispReader.readAllFromString(source))) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& LispNames.FUNCTION.equals(head.name()) && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name) {
				names.add(name.name());
			}
		}
		return names;
	}

	/** The names the pass puts at the head of a program: referenced or quoted. */
	private static Set<String> named(String source, Set<String> library) {
		Set<String> names = new TreeSet<>();
		List<LispVal> program = LispReader.readAllFromString(source);
		for (LispVal form : EvalReferences.process(program, UserMacroRows.NONE, library)) {
			if (program.contains(form) || !(form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& cons.cdr() instanceof LispCons rest)) {
				continue;
			}
			if (LispNames.FUNCTION.equals(head.name()) && rest.car() instanceof LispSymbol name) {
				names.add(name.name());
			}
			for (LispVal quoted = LispNames.QUOTE.equals(head.name()) ? rest.car()
					: null; quoted instanceof LispCons cell; quoted = cell.cdr()) {
				names.add(((LispSymbol) cell.car()).name());
			}
		}
		return names;
	}

	@Test
	void aProgramWhoseFormsSpellNoMacroCarriesNoTable() {
		List<LispVal> program = LispReader.readAllFromString("(print (eval '(+ 1 2)))");
		assertThat(EvalReferences.process(program)).isSameAs(program);
		// A string spelling a built-in is no name where nothing turns a string into one.
		program = LispReader.readAllFromString("(print \"make-hash-table\")");
		assertThat(EvalReferences.process(program)).isSameAs(program);
	}

	@Test
	void aBuiltInAStringSpellsBesideANameProducerIsReferenced() {
		assertThat(references("(funcall (read-from-string \"make-hash-table\") :test 'eql)"))
			.containsExactly("MAKE-HASH-TABLE");
		// intern keeps a string's case, so "aref" names |aref|, no built-in.
		assertThat(references("(funcall (intern \"MAKE-ARRAY\") 2) (print \"aref\")")).containsExactly("MAKE-ARRAY");
		// The text read-from-string reads is read token by token.
		assertThat(references("(eval (read-from-string \"(cl:make-hash-table :test 'eql)\"))"))
			.contains("MAKE-HASH-TABLE");
		// make-hash-table reads its :test only beside the helper a reference selects, so
		// a form spelling it as data, and any form read at run time, references it too.
		assertThat(references("(eval '(make-hash-table :test 'eq))")).containsExactly("MAKE-HASH-TABLE");
		assertThat(references("(eval (read))")).contains("MAKE-HASH-TABLE", "MAKE-ARRAY", "READ-LINE", "COMPILE");
		// A quoted symbol in the data is the function a funcall of the form is handed.
		assertThat(references("(eval '(list (funcall 'typep 1 'integer) (mapcar 'coerce l '(float))))"))
			.containsExactly("COERCE", "TYPEP");
		// make-array takes what follows its dimensions on the same terms.
		assertThat(references("(eval '(make-array 2 :element-type 'bit))")).containsExactly("MAKE-ARRAY");
		assertThat(references("(eval '(make-array 2))")).isEmpty();
		// The runtimes only a reference injects, where an eval can run the form: the
		// situations of an eval-when call nothing, and a coerce names nothing.
		assertThat(references("(eval '(list (find-class 'integer) (compile nil f)))")).containsExactly("COMPILE",
				"FIND-CLASS");
		assertThat(references("(eval '(eval-when (compile load eval) 1))")).isEmpty();
		assertThat(references("(coerce x 'list) (print '(find-class compile))")).isEmpty();
		assertThat(references("(%begin-system) (print '(find-class x)) (%end-system) (eval '(car x))")).isEmpty();
	}

	@Test
	void aFormReadAtRunTimeNamesTheLibraryFunctionsButTheCostlyOnes() {
		Set<String> library = Set.of("STRING<", "MAKE-PATHNAME");
		List<LispVal> program = LispReader.readAllFromString("(eval (read))");
		assertThat(EvalReferences.process(program, UserMacroRows.NONE, library).toString()).contains("STRING<")
			.doesNotContain("MAKE-PATHNAME");
		program = LispReader.readAllFromString("(print (eval '(+ 1 2)))");
		assertThat(EvalReferences.process(program, UserMacroRows.NONE, library)).isSameAs(program);
	}

	@Test
	void aFormReadFromTextTheProgramHoldsNamesWhatTheTextSpells() {
		Set<String> library = Set.of("STRING<", "SUBST", "MAKE-PATHNAME");
		String read = "(print (eval (read-from-string \"(list (string< a b) (make-pathname :name c) *print-base*"
				+ " (dolist (x l) x) (make-condition 'simple-error) (find-class 'integer))\")))";
		assertThat(named(read, library)).containsExactly("*PRINT-BASE*", "FIND-CLASS", "MAKE-CONDITION",
				"MAKE-PATHNAME", "SIMPLE-ERROR", "STRING<");
		assertThat(definitions(read)).contains("%EVAL-ROW-DOLIST").doesNotContain("%EVAL-ROW-HANDLER-CASE");
		// A symbol built from a string the program holds is that name, case and all.
		assertThat(
				named("(print (eval (list (intern \"SUBST\") 1 2 (find-symbol \"L\" :p) (make-symbol \"string<\"))))",
						library))
			.containsExactly("SUBST");
		// Text or a name the compile does not see, a reader taken as a value, text that
		// itself reads or builds a name, and text with an escape can name anything.
		for (String anything : List.of("(defun f (s) (eval (read-from-string s)))",
				"(defun f (s) (eval (list (intern s))))", "(eval (funcall #'read-from-string \"(list)\"))",
				"(eval (read-from-string \"(list)\" t nil :start 1))", "(eval (read-from-string \"(eval (read))\"))",
				"(eval (read-from-string \"(funcall (intern s))\"))", "(eval (list (intern \"READ\")))",
				"(eval (read-from-string \"(|LIST|)\"))", "(eval '(intern \"LIST\"))",
				// A walk over a package, a function a control string names, and a
				// program that cuts its text into tokens its own way.
				"(eval (read-from-string \"(do-symbols (s p) (eval (list s)))\"))",
				"(eval (read-from-string \"(loop for s being the symbols of p collect s)\"))",
				"(eval (read-from-string \"(format nil \\\"~/f/\\\" 1)\"))",
				"(set-macro-character #\\[ #'f) (eval (read-from-string \"(list)\"))")) {
			assertThat(definitions(anything)).as(anything).contains("%EVAL-ROW-HANDLER-CASE");
		}
		// What follows the text is still code.
		assertThat(definitions("(eval (read-from-string \"(list)\" nil (read)))")).contains("%EVAL-ROW-HANDLER-CASE");
		// A character's name is no symbol, a keyword names no operator, and a token that
		// is no name is none.
		assertThat(definitions("(eval (read-from-string \"(list #\\\\a :dolist a: :: #: c::: ::d #\\\\: 1.5 #)\"))"))
			.isEmpty();
		// Text the program never evaluates spells nothing.
		assertThat(definitions("(print (read-from-string \"(dolist (x l) x)\"))")).isEmpty();
	}

	@Test
	void aMacroBringsItsRowAndWhatItExpandsTo() {
		assertThat(definitions("(eval '(prog2 1 2 3))")).contains(LispNames.EVAL_EXPANSION, "%EVAL-ROW-PROG2",
				"%EVAL-ROW-PROG1");
		assertThat(definitions("(eval (list 'incf 'x))")).contains("%EVAL-ROW-INCF");
		assertThat(definitions("(eval '(push (pop a) (car b)))")).contains("%EVAL-ROW-PUSH", "%EVAL-ROW-POP");
		// eval named as a value evaluates as a call of it does.
		assertThat(definitions("(funcall (symbol-function 'eval) '(push 1 x))")).contains("%EVAL-ROW-PUSH");
		assertThat(definitions("(eval '(check-type x symbol))")).contains("%EVAL-ROW-CHECK-TYPE")
			.doesNotContain("%EVAL-CORRECTABLE-CHECK-TYPE");
		assertThat(definitions("(handler-bind () (eval '(check-type x symbol)))"))
			.contains("%EVAL-CORRECTABLE-CHECK-TYPE")
			.doesNotContain("%EVAL-CORRECTABLE-ASSERT");
		assertThat(definitions("(compile nil '(lambda () (let* ((a 1)) a)))")).contains("%EVAL-ROW-LET*");
		// The macro functions the program writes when it runs are asked for where it can.
		assertThat(definitions("(eval (list 'defmacro 'm '(x) 'x))")).contains("%EVAL-ROW-DEFMACRO",
				LispNames.EVAL_RUN_TIME_MACRO);
		assertThat(definitions("(defun w (n f) (setf (macro-function n) f)) (eval '(+ 1 2))"))
			.containsExactlyInAnyOrder(LispNames.EVAL_RUN_TIME_MACRO, "W");
		assertThat(definitions("(eval '(incf (aref v 0)))")).doesNotContain(LispNames.EVAL_RUN_TIME_MACRO,
				LispNames.EVAL_MACRO_PLACE);
		// A loop's package walk reaches the package table, so only its word brings it.
		// The clause parser binds no name the prelude is selected by: a parameter named
		// read brought the reader.
		String loop = "(eval '(loop for x in '(1) collect x))";
		assertThat(definitions(loop)).contains("%EVAL-ROW-LOOP").doesNotContain("%EVAL-SYMBOLS-OF");
		assertThat(SymbolCensus.of(EvalReferences.process(LispReader.readAllFromString(loop))).holds(LispNames.READ))
			.isFalse();
		for (String walk : List.of("(eval '(loop for s being each present-symbol collect s))",
				"(eval '(loop :for s :being :each :present-symbol :collect s))")) {
			assertThat(definitions(walk)).as(walk)
				.contains("%EVAL-PRESENT-SYMBOLS-OF")
				.doesNotContain("%EVAL-SYMBOLS-OF", "%EVAL-ROW-WITH-PACKAGE-ITERATOR");
		}
	}

	@Test
	void aPlaceIsAMacroCallOnlyWhereAFormCanStoreInOne() {
		assertThat(definitions("(eval '(macrolet ((m (x) x)) (setf (m c) 1)))"))
			.contains(LispNames.EVAL_MACRO_PLACE, LispNames.EVAL_GLOBAL_EXPANSION)
			.doesNotContain("%EVAL-EXPAND-PLACES");
		assertThat(definitions("(eval '(macrolet ((m (x) x)) (incf (m c))))")).contains("%EVAL-EXPAND-PLACES");
		assertThat(definitions("(eval '(macrolet ((m (x) x)) (m c)))")).doesNotContain(LispNames.EVAL_MACRO_PLACE);
		// A form names the function of a name more often than it stores one.
		assertThat(definitions("(eval '(symbol-function 'f))")).isEmpty();
		assertThat(definitions("(eval '(setf (symbol-function 'f) g))")).contains("%EVAL-PLACE-SYMBOL-FUNCTION");
	}

	@Test
	void aMacroBelowTheTopLevelIsNamedByDataOrByAFormReadAtRunTime() {
		assertThat(evaluated("(defun f () (m 1))").canName("M", false)).isFalse();
		assertThat(evaluated("(defun f () '(m 1))").canName("M", false)).isFalse();
		assertThat(evaluated("(eval '(progn (m 1)))").canName("P::M", false)).isTrue();
		assertThat(evaluated("(eval '(n 1))").canName("M", false)).isFalse();
		// The template of a macro says eval as data.
		assertThat(evaluated("(defmacro run (x) (list 'eval (list 'list ''m x)))").canName("M", false)).isTrue();
		// A form that is read names any macro but a system's.
		assertThat(evaluated("(eval (read))").canName("M", false)).isTrue();
		assertThat(evaluated("(eval (read))").canName("M", true)).isFalse();
	}

	private static EvalReferences.EvaluatedNames evaluated(String source) {
		return new EvalReferences.EvaluatedNames(LispReader.readAllFromString(source));
	}

	@Test
	void aMacroOfTheProgramIsCarriedWhenAFormSpellsItOrIsReadAtRunTime() {
		UserMacroRows macros = new UserMacroRows() {
			public Set<String> names() {
				return Set.of("M", "N", "LIB", "APP::M");
			}

			public Set<String> programNames() {
				return Set.of("M", "N", "APP::M");
			}

			public LispVal row(String name, String rowName) {
				return LispReader.readAllFromString("(defun " + rowName + " (args env) (list 'n args))").get(0);
			}

			public LispVal trailing(LispVal form) {
				return form;
			}
		};
		// m's row spells n, so n comes along; a library's lib is no spelling of the
		// program's, and another package's m is another macro.
		assertThat(rows("(eval (list 'm 1))", macros)).containsExactly("%EVAL-USER-ROW-0", "%EVAL-USER-ROW-1");
		assertThat(rows("(defpackage :app (:use :cl)) (in-package :app) (eval (list 'm 1))", macros))
			.containsExactly("%EVAL-USER-ROW-0", "%EVAL-USER-ROW-1", "%EVAL-USER-ROW-2");
		assertThat(rows("(eval (read))", macros)).containsExactly("%EVAL-USER-ROW-0", "%EVAL-USER-ROW-1",
				"%EVAL-USER-ROW-2");
	}

	private static List<String> rows(String source, UserMacroRows macros) {
		List<String> rows = new ArrayList<>();
		for (LispVal form : EvalReferences.process(LispReader.readAllFromString(source), macros, Set.of())) {
			if (form instanceof LispCons cons && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name && name.name().startsWith("%EVAL-USER-ROW-")) {
				rows.add(name.name());
			}
		}
		return rows;
	}

	@Test
	void anIterationReachesTheCatchOfABlockOnlyWhenItsFormsSpellAnExit() {
		assertThat(definitions("(eval '(dolist (x '(1)) x))")).contains("%EVAL-ROW-DOLIST")
			.doesNotContain("%EVAL-ROW-BLOCK", "%EVAL-CATCH");
		assertThat(definitions("(eval '(dolist (x '(1)) (return x)))")).contains("%EVAL-ROW-RETURN", "%EVAL-CATCH");
	}

	@Test
	void aLetAsksWhetherItBindsASpecialOnlyWhenItCanBindOne() {
		assertThat(definitions("(eval '(let ((x 1)) x))")).isEmpty();
		assertThat(definitions("(eval '(let ((*x* 1)) *x*))")).contains(LispNames.EVAL_SPECIAL_LET);
		assertThat(definitions("(defvar y 1) (eval '(let ((y 2)) y))")).contains(LispNames.EVAL_SPECIAL_LET);
		assertThat(definitions("(eval '(defvar *x* 1))")).contains(LispNames.EVAL_SPECIAL_LET);
	}

	@Test
	void aFormReadAtRunTimeCanReachTheWholeTable() {
		assertThat(definitions("(eval (read))")).contains(LispNames.EVAL_EXPANSION, LispNames.EVAL_PLACE_EXPANSION,
				LispNames.EVAL_SPECIAL_LET, LispNames.EVAL_ROW_FLET, "%EVAL-ROW-HANDLER-CASE");
		assertThat(definitions("(eval (read-preserving-whitespace s))")).contains("%EVAL-ROW-HANDLER-CASE");
		assertThat(definitions("(eval (read-delimited-list c s))")).contains("%EVAL-ROW-HANDLER-CASE");
		assertThat(definitions("(coerce (read) 'list)")).isEmpty();
	}

}
