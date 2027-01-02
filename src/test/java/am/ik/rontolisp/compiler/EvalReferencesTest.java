package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.MintedName;
import am.ik.rontolisp.macro.SymbolCensus;
import am.ik.rontolisp.macro.UserMacroRows;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EvalReferencesTest {

	/** The functions the program defines, in the order of their definitions. */
	private static Set<String> definitions(String source) {
		Set<String> names = new LinkedHashSet<>();
		List<LispVal> program = LispReader.readAllFromString(source).stream().map(LispTrees::shieldCircles).toList();
		for (LispVal form : EvalReferences.process(program)) {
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
		// The end of a pair and the tail of a list are as good an operator and a form.
		assertThat(references("(eval (cons (cdr '(x . typep)) (cdr '(x make-array 2 :element-type 'bit))))"))
			.containsExactly("MAKE-ARRAY", "TYPEP");
		// The runtimes only a reference injects, where an eval can run the form: the
		// situations of an eval-when call nothing, and a coerce names nothing.
		assertThat(references("(eval '(list (find-class 'integer) (compile nil f)))")).containsExactly("COMPILE",
				"FIND-CLASS");
		assertThat(references("(eval '(eval-when (compile load eval) 1))")).isEmpty();
		assertThat(references("(mapcar #'eval '((eval-when (compile load eval) 1) #'(setf aref) (f (setf aref))))"))
			.isEmpty();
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
		// load costs a program that calls it no more than the function value.
		assertThat(references("(eval (read))")).doesNotContain(LispNames.LOAD);
		assertThat(references("(defun f (x) (load x))")).contains(LispNames.LOAD);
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
		// The printer asks whether a form of the text prints, and in which package.
		assertThat(EvalReferences.process(LispReader.readAllFromString(
				"(eval (read-from-string \"(progn (in-package #:app) (in-package) (format t \\\"~s\\\" 'x))\"))")))
			.extracting(LispVal::print)
			.contains("'(PRIN1 (IN-PACKAGE \"APP\") IN-PACKAGE)");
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
				"(set-macro-character #\\[ #'f) (eval (read-from-string \"(list)\"))",
				// uiop, spliced behind the pass, evaluates what it reads.
				"(uiop:eval-input s)", "(uiop:load* \"f.lisp\")", "(mapcar #'uiop:load-from-string l)",
				"(uiop:eval-thunk \"(|LIST|)\")", "(eval (list (uiop:find-symbol* s :cl)))")) {
			assertThat(definitions(anything)).as(anything).contains("%EVAL-ROW-HANDLER-CASE");
		}
		// What follows the text is still code.
		assertThat(definitions("(eval (read-from-string \"(list)\" nil (read)))")).contains("%EVAL-ROW-HANDLER-CASE");
		// A string literal spelling a #. is text the program evaluates: its operators
		// count though no literal read-from-string argument holds it and the program
		// names no eval. Held names, not every operator: a literal read-from-string of
		// such a text still reads none.
		String sharpDot = """
				(defun rfs-try (s) (read-from-string s))
				(defvar *rfs-text* "#.(make-array 2 :initial-contents '(a b))")
				(print (rfs-try *rfs-text*))
				(defvar *rfs-log* nil)
				(print (rfs-try "#.(progn (push 1 *rfs-log*) 7)"))
				""";
		assertThat(references(sharpDot)).contains("MAKE-ARRAY");
		assertThat(definitions(sharpDot)).contains("%EVAL-ROW-PUSH");
		assertThat(references("""
				(print (read-from-string "#.(string \\"q\\")"))
				""")).isEmpty();
		// A character's name is no symbol, a keyword names no operator, and a token that
		// is no name is none.
		assertThat(definitions("(eval (read-from-string \"(list #\\\\a :dolist a: :: #: c::: ::d #\\\\: 1.5 #)\"))"))
			.isEmpty();
		// Text the program never evaluates spells nothing.
		assertThat(definitions("(print (read-from-string \"(dolist (x l) x)\"))")).isEmpty();
		for (String text : List.of("(uiop:eval-input \"(dolist (x l) x)\")",
				"(uiop:load-from-string \"(dolist (x l) x)\")", "(uiop:standard-eval-thunk \"(dolist (x l) x)\")",
				"(uiop:eval-thunk '(dolist (x l) x))", "(uiop:ensure-function '(lambda (l) (dolist (x l) x)))",
				"(uiop:call-function \"(lambda (l) (dolist (x l) x))\" l)",
				"(eval (list (uiop:find-symbol* :dolist :cl) '(x l)))")) {
			assertThat(definitions(text)).as(text)
				.contains("%EVAL-ROW-DOLIST")
				.doesNotContain("%EVAL-ROW-HANDLER-CASE");
		}
		// A thunk is called and a designator is mostly a name: neither evaluates text.
		assertThat(definitions("(uiop:eval-thunk (lambda () (f '(push 1 l)))) (read)")).isEmpty();
		assertThat(definitions("(uiop:call-function f) (uiop:call-function \"f\") (read)")).isEmpty();
	}

	@Test
	void aMacroBringsItsRowAndWhatItExpandsTo() {
		assertThat(definitions("(eval '(prog2 1 2 3))")).contains(LispNames.EVAL_EXPANSION, "%EVAL-ROW-PROG2",
				"%EVAL-ROW-PROG1");
		assertThat(definitions("(eval (list 'incf 'x))")).contains("%EVAL-ROW-INCF");
		// The operator of a define-modify-macro macro, as a package's code spells it.
		assertThat(definitions("(eval (list 'cl-user::%modify 'x ''+ 1))")).contains("%EVAL-ROW-%MODIFY");
		assertThat(definitions("(eval '(push (pop a) (car b)))")).contains("%EVAL-ROW-PUSH", "%EVAL-ROW-POP");
		// A program can take any piece of its data and evaluate it: an element, the end
		// of
		// a pair, the tail of a list, what a vector or a structure holds.
		for (String data : List.of("'(a push)", "'((:add . push) (:del . pop))", "'(:add push 1 x)",
				"'((a (b #(push))))", "'#1=(a push . #1#)", "#(a push)", "#((push 1 x))",
				"#S(holder :form (push 1 x))")) {
			assertThat(definitions("(eval (f " + data + "))")).as(data).contains("%EVAL-ROW-PUSH");
		}
		// Nothing takes apart a form handed to eval as it stands, but a macro it calls,
		// and a spliced system's data spells what heads a list.
		assertThat(definitions("(eval '(let ((x 1)) (list x push)))")).isEmpty();
		assertThat(definitions("(eval '(macrolet ((m (f x y) (list f x y))) (m push 1 x)))"))
			.contains("%EVAL-ROW-PUSH");
		assertThat(definitions("(%begin-system) (f '(a push)) (%end-system) (eval '(car x))")).isEmpty();
		// eval named as a value evaluates as a call of it does, in a table of the
		// program's where it can call what the table holds.
		assertThat(definitions("(funcall (symbol-function 'eval) '(push 1 x))")).contains("%EVAL-ROW-PUSH");
		assertThat(definitions("(funcall (cdr (assoc k '((run . eval)))) '(push 1 x))")).contains("%EVAL-ROW-PUSH");
		assertThat(definitions("(print '((run . eval))) (print '(push 1 x))")).isEmpty();
		assertThat(definitions("(eval '(check-type x symbol))")).contains("%EVAL-ROW-CHECK-TYPE")
			.doesNotContain("%EVAL-CORRECTABLE-CHECK-TYPE");
		assertThat(definitions("(handler-bind () (eval '(check-type x symbol)))"))
			.contains("%EVAL-CORRECTABLE-CHECK-TYPE")
			.doesNotContain("%EVAL-CORRECTABLE-ASSERT");
		assertThat(definitions("(compile nil '(lambda () (let* ((a 1)) a)))")).contains("%EVAL-ROW-LET*");
		// The call macroexpand-1 makes of a multiple-value-bind is told by its last
		// variable, by a row no other program carries.
		String expanded = "(multiple-value-call #'(lambda (&optional a &rest %ignored-values) a) (f))";
		assertThat(definitions("(mapcar #'eval '(" + expanded + "))")).contains("%EVAL-EXPANDED-MULTIPLE-VALUE-CALL",
				"%EVAL-ROW-MULTIPLE-VALUE-BIND");
		assertThat(definitions("(mapcar #'eval '(" + expanded.replace("%ignored-values", "r") + "))"))
			.contains("%EVAL-ROW-MULTIPLE-VALUE-CALL")
			.doesNotContain("%EVAL-EXPANDED-MULTIPLE-VALUE-CALL");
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
				"(eval '(loop :for s :being :each :present-symbol :collect s))",
				"(eval (cons 'loop '(for s being each present-symbol collect s)))",
				"(eval (list 'loop 'for 's 'being 'each 'present-symbol 'collect 's))")) {
			assertThat(definitions(walk)).as(walk)
				.contains("%EVAL-PRESENT-SYMBOLS-OF")
				.doesNotContain("%EVAL-SYMBOLS-OF", "%EVAL-ROW-WITH-PACKAGE-ITERATOR");
		}
		// The word is one behind a loop's being: symbol is a type too.
		assertThat(definitions("(typep s 'symbol) (typep s '(or symbol string)) " + loop
				+ " (eval '(loop for k being the hash-keys of h collect k))"))
			.doesNotContain("%EVAL-SYMBOLS-OF");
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
		// An operator apart from its place stores in any the data spells.
		assertThat(definitions("(eval '(incf (car (ldb a b))))")).doesNotContain("%EVAL-PLACE-LDB");
		assertThat(definitions("(eval (list 'incf '(ldb (byte 4 4) x)))")).contains("%EVAL-PLACE-LDB");
		assertThat(definitions("(eval (list 'setf '(the fixnum x) 5))")).contains(LispNames.EVAL_MACRO_PLACE);
		// A restart of these stores in the place they name, in a program of restarts.
		String restarts = "(restart-case 1) ";
		for (String form : List.of("(check-type (fill-pointer x) null)", "(ccase (fill-pointer x) (1 2))",
				"(ctypecase (fill-pointer x) (null 1))", "(assert x ((fill-pointer x)))",
				"(check-type (the t (fill-pointer x)) null)")) {
			assertThat(definitions(restarts + "(eval '" + form + ")")).contains("%EVAL-PLACE-FILL-POINTER");
			assertThat(definitions("(eval '" + form + ")")).doesNotContain("%EVAL-PLACE-FILL-POINTER");
		}
		assertThat(definitions(restarts + "(eval (list 'check-type '(fill-pointer x) 'null))"))
			.contains("%EVAL-PLACE-FILL-POINTER");
		// So does a store in a symbol macro, in a macro call, and in the tail of a list.
		for (String form : List.of("(symbol-macrolet ((a (fill-pointer x))) (setq a 1))",
				"(symbol-macrolet ((a b) (b (fill-pointer x))) (multiple-value-setq (c a) (f)))",
				"(progn (define-symbol-macro a (fill-pointer x)) (incf a))",
				"(with-accessors ((a fill-pointer)) x (setf a 1))",
				"(macrolet ((a (x) (list 'fill-pointer x))) (setf (a x) 1))")) {
			assertThat(definitions("(eval '" + form + ")")).contains("%EVAL-PLACE-FILL-POINTER");
		}
		assertThat(definitions("(eval (cdr '(a setf (fill-pointer x) 1)))")).contains("%EVAL-PLACE-FILL-POINTER");
		assertThat(definitions("(eval (list 'progn '(define-symbol-macro a (fill-pointer x)) (list 'setq 'a 1)))"))
			.contains("%EVAL-PLACE-FILL-POINTER");
		assertThat(definitions("(eval (list 'symbol-macrolet '((a (fill-pointer x))) '(incf a)))"))
			.contains("%EVAL-PLACE-FILL-POINTER");
		assertThat(definitions("(eval (list (intern \"INCF\") '(fill-pointer x)))"))
			.contains("%EVAL-PLACE-FILL-POINTER");
		assertThat(definitions("(eval '(symbol-macrolet ((a (fill-pointer x))) (setf b (the fixnum a))))"))
			.doesNotContain("%EVAL-PLACE-FILL-POINTER", LispNames.EVAL_MACRO_PLACE);
		// A place inside another that stands for a third, and one a setf expander
		// defines, are
		// stored in by rows no other program carries.
		for (String form : List.of("(setf (getf (the list x) :a) 1)", "(incf (ldb b (the t x)))",
				"(symbol-macrolet ((a (car x))) (setf (getf a :b) 1))",
				"(macrolet ((m (x) x)) (rotatef (getf (m x) :a) y))")) {
			assertThat(definitions("(eval '" + form + ")")).as(form)
				.contains("%EVAL-STORES-THROUGH")
				.doesNotContain("%EVAL-PLACE-VALUES");
		}
		assertThat(definitions("(eval (list 'setf '(getf (the list x) :a) 1))")).contains("%EVAL-STORES-THROUGH");
		String plain = "(eval (list 'setf '(getf x :a) 1)) (eval '(rotatef (getf x :a) y))";
		assertThat(definitions(plain)).doesNotContain("%EVAL-STORES-THROUGH");
		String gs = "(%eval-define-symbol-macro 'gs '(car x)) ";
		String da = "(%eval-define-setf-expander 'da (lambda (place env) place)) ";
		assertThat(definitions(gs + da + plain)).isEqualTo(definitions(plain));
		assertThat(definitions(gs + "(eval (list 'setf 'gs 1))")).contains(LispNames.EVAL_DEFINE_SYMBOL_MACRO)
			.doesNotContain("%EVAL-STORES-THROUGH");
		assertThat(definitions(da + "(eval (list 'setf '(da 1) 1))"))
			.contains(LispNames.EVAL_DEFINE_SETF_EXPANDER, "%EVAL-STORES-THROUGH", "%EVAL-PLACE-VALUES")
			.doesNotContain("%EVAL-SETF-EXPANSION");
		// The program's own function takes a store, where it always has one.
		String own = "(defun (setf f) (v x) (list v x)) (eval '(setf (f 1) 2))";
		assertThat(definitions(own + " (fboundp '(setf f)) (fmakunbound 'g)")).doesNotContain(LispNames.EVAL_NO_SETF);
		assertThat(definitions(own + " (eval '(defun (setf f) (v x) v))")).doesNotContain(LispNames.EVAL_NO_SETF);
		assertThat(definitions(own + " (defun g () (defun (setf f) (v x) v))")).contains(LispNames.EVAL_NO_SETF);
		assertThat(definitions(own + " (progn (when g (defun (setf f) (v x) v)))")).contains(LispNames.EVAL_NO_SETF);
		assertThat(definitions(own + " (fmakunbound '(setf f))")).contains(LispNames.EVAL_NO_SETF);
		assertThat(definitions(own + " (fmakunbound (car '((setf f))))")).contains(LispNames.EVAL_NO_SETF);
	}

	@Test
	void aMacroBelowTheTopLevelIsNamedByDataOrByAFormReadAtRunTime() {
		assertThat(evaluated("(defun f () (m 1))").canName("M", false)).isFalse();
		assertThat(evaluated("(defun f () '(m 1))").canName("M", false)).isFalse();
		assertThat(evaluated("(eval '(progn (m 1)))").canName("P::M", false)).isTrue();
		assertThat(evaluated("(eval (cdr '(x m 1)))").canName("M", false)).isTrue();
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
				return LispReader
					.readAllFromString("(defun " + new LispSymbol(rowName).print() + " (args env) (list 'n args))")
					.get(0);
			}

			public int tailAfter(String name) {
				return -1;
			}

			public LispVal trailing(LispVal form) {
				return form;
			}

			public List<Place> places() {
				return List.of(new Place("GS", false), new Place("DA", false), new Place("LA", true));
			}

			public List<LispVal> place(int number) {
				return LispReader.readAllFromString(List.of("(%eval-define-symbol-macro 'gs '(da 1))",
						"(%eval-define-setf-expander 'da (lambda (place env) (f place)))",
						"(%eval-define-setf-expander 'la (lambda (place env) place))")
					.get(number));
			}
		};
		// m's row spells n, so n comes along; a library's lib is no spelling of the
		// program's, and another package's m is another macro.
		assertThat(rows("(eval (list 'm 1))", macros)).containsExactly("M", "N");
		assertThat(rows("(defpackage :app (:use :cl)) (in-package :app) (eval (list 'm 1))", macros))
			.containsExactlyInAnyOrder("M", "N", "APP::M");
		assertThat(rows("(eval (read))", macros)).containsExactlyInAnyOrder("M", "N", "APP::M");
		// A definition of a place is handed to eval where it stood, by the same rule: gs
		// stands for a place of da.
		assertThat(placed("(eval '(setf gs 1))", macros)).containsExactly("GS", "DA");
		assertThat(placed("(eval (list 'incf '(da 1)))", macros)).containsExactly("DA");
		assertThat(placed("(eval (list 'incf '(la 1)))", macros)).containsExactly("LA");
		assertThat(placed("(eval (read))", macros)).containsExactly("GS", "DA");
		assertThat(placed("(eval '(setf other 1)) (setf gs 1)", macros)).isEmpty();
		assertThat(placed("(print '(setf gs 1))", macros)).isEmpty();
	}

	/** The places the marks in front of {@code source} hand to eval. */
	private static List<String> placed(String source, UserMacroRows macros) {
		List<LispVal> program = LispReader
			.readAllFromString("(%place-definition 0) (%place-definition 1) " + source + " (%place-definition 2)");
		List<String> places = new ArrayList<>();
		for (LispVal form : EvalReferences.placed(program, macros)) {
			if (!program.contains(form)) {
				LispCons name = (LispCons) ((LispCons) ((LispCons) form).cdr()).car();
				places.add(((LispSymbol) ((LispCons) name.cdr()).car()).name());
			}
		}
		assertThat(EvalReferences.placed(program, macros).toString()).doesNotContain(LispNames.PLACE_DEFINITION);
		return places;
	}

	/** The macros {@code source} is given a row of. */
	private static List<String> rows(String source, UserMacroRows macros) {
		List<String> rows = new ArrayList<>();
		for (LispVal form : EvalReferences.process(LispReader.readAllFromString(source), macros, Set.of())) {
			if (form instanceof LispCons cons && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name
					&& MintedName.MACRO_ROW.ownerOf(name.name()) instanceof String macro) {
				rows.add(macro);
			}
		}
		return rows;
	}

	@Test
	void anIterationReachesTheCatchOfABlockOnlyWhenItsFormsSpellAnExit() {
		assertThat(definitions("(eval '(dolist (x '(1)) x))")).contains("%EVAL-ROW-DOLIST")
			.doesNotContain("%EVAL-ROW-BLOCK", "%EVAL-CATCH");
		assertThat(definitions("(eval '(dolist (x '(1)) (return x)))")).contains("%EVAL-ROW-RETURN", "%EVAL-CATCH");
		assertThat(definitions("(eval '(defun f (x) x))")).isEmpty();
		assertThat(definitions("(eval '(defun f (x) (return-from f x)))")).contains(LispNames.EVAL_DEFUN_LAMBDA,
				"%EVAL-ROW-BLOCK");
	}

	@Test
	void aLetAsksWhetherItBindsASpecialOnlyWhenItCanBindOne() {
		assertThat(definitions("(eval '(let ((x 1)) x))")).isEmpty();
		assertThat(definitions("(eval '(let ((*x* 1)) *x*))")).contains(LispNames.EVAL_SPECIAL_LET);
		assertThat(definitions("(defvar y 1) (eval '(let ((y 2)) y))")).contains(LispNames.EVAL_SPECIAL_LET);
		assertThat(definitions("(eval (cdr '(:bind let ((*x* 1)) *x*)))")).contains(LispNames.EVAL_SPECIAL_LET);
		assertThat(definitions("(eval '(defvar *x* 1))")).contains(LispNames.EVAL_SPECIAL_LET);
		// A let built of its pieces binds the names at their places, or any where one is
		// computed.
		for (String built : List.of("(eval `(let ((*x* ,v)) (f)))", "(eval `(let* ((y 1) *x*) ,@body))",
				"(eval `(multiple-value-bind (y *x*) ,form (f)))", "(eval `(dolist (*x* ',l) (f)))",
				"(eval `(let ((,(car '(y *x*)) 1)) (f)))", "(eval `(let ,(list '(*x* 1)) (f)))",
				"(eval (append '(let) (list (list (list '*x* v)))))", "(eval (list* 'dolist '(*x* l) '((f))))",
				"(eval '(macrolet ((w (v) `(let ((*x* ,v)) (f)))) (w 1)))")) {
			assertThat(definitions(built)).as(built).contains(LispNames.EVAL_SPECIAL_LET);
		}
		for (String built : List.of("(eval `(let ((x ,v) (y (car *x*))) (setq *x* x)))",
				"(eval `(multiple-value-bind (x y) ,form (list x y *x*)))", "(eval `(dolist (y *x* ,r) (f *x*)))",
				"(eval `(let () (f ,v *x*)))")) {
			assertThat(definitions(built)).as(built).doesNotContain(LispNames.EVAL_SPECIAL_LET);
		}
		assertThat(definitions("(%begin-system) (f `(let ((*x* ,v)) (f))) (%end-system) (eval '(car x))")).isEmpty();
		// So does every other form that binds, and a declaration in the data.
		for (String binding : List.of("(destructuring-bind (a (*x* &key b)) l (f))", "(loop for (a *x*) in l do (f))",
				"(loop with a = 1 and *x* = 2 do (f))", "(loop for a in l collect a into *x* finally (f))",
				"(loop for a being the hash-keys of h using (hash-value *x*) do (f))",
				"(do-external-symbols (*x* p) (f))", "(macrolet ((m (*x*) (f))) (m 1))", "(defmacro m (*x*) (f))",
				"(restart-case (g) (r (*x*) (f)))", "(let ((x 1)) (declare (special x)) (f))",
				"(let ((x 1)) (locally (declare (special x)) x))")) {
			assertThat(definitions("(eval '" + binding + ")")).as(binding)
				.contains(LispNames.EVAL_SPECIAL_LET)
				.doesNotContain(LispNames.EVAL_SPECIAL_LAMBDA);
		}
		for (String binding : List.of("(destructuring-bind (a) l *x*)", "(loop for a in *x* do (f a))",
				"(macrolet ((m (a) *x*)) (m 1))", "(restart-case *x* (r (a) *x*))")) {
			assertThat(definitions("(eval '" + binding + ")")).as(binding).doesNotContain(LispNames.EVAL_SPECIAL_LET);
		}
		assertThat(definitions("(declaim (special z)) (eval '(let ((z 1)) (f)))")).contains(LispNames.EVAL_SPECIAL_LET);
		assertThat(definitions("(defun g () (declare (special z)) z) (eval '(let ((z 1)) (g)))"))
			.doesNotContain(LispNames.EVAL_SPECIAL_LET);
	}

	@Test
	void aLambdaAsksWhetherAParameterIsSpecialOnlyWhenOneCanBe() {
		for (String function : List.of("((lambda (*x*) (f)) 1)", "(defun g (a *x*) (f))",
				"(flet ((g (*x*) (f))) (g 1))", "(labels ((g (*x*) (f))) (g 1))",
				"(handler-case (g) (error (*x*) (f)))", "((lambda (x) (declare (special x)) (f)) 1)",
				"(let ((x 1)) (lambda () (declare (special x)) (f x)))")) {
			assertThat(definitions("(eval '" + function + ")")).as(function)
				.contains(LispNames.EVAL_SPECIAL_LAMBDA, LispNames.EVAL_SPECIAL_LET);
		}
		assertThat(definitions("(eval `(lambda (,(car '(y *x*))) (f)))")).contains(LispNames.EVAL_SPECIAL_LAMBDA);
		for (String function : List.of("((lambda (x) *x*) 1)", "(defun g (x) (let ((y *x*)) (f y)))",
				"(handler-case *x* (error (c) c))")) {
			assertThat(definitions("(eval '" + function + ")")).as(function)
				.doesNotContain(LispNames.EVAL_SPECIAL_LAMBDA, LispNames.EVAL_SPECIAL_LET);
		}
		assertThat(definitions("(eval `(lambda (x ,@l) (f 'x)))")).doesNotContain(LispNames.EVAL_SPECIAL_LAMBDA);
	}

	@Test
	void theArgumentsOfAFormAreCountedOnlyWhereOneCanHaveAWrongCount() {
		for (String form : List.of("(push 1)", "(f (pop))", "(setq x)", "(let)", "(push 1 2)", "(setf (car x) 1 5 2)",
				"(lambda (5) x)", "(f (lambda (x . y) x))", "(defun (setf) (x) x)", "(flet ((f (5) 1)) (f 1))",
				"(block 5 1)", "(let ((x 1)) (declare (special 5)) x)", "(eval-when 5 1)", "(with-slots (5) x 1)",
				// A type-error _eval does not meet as it is.
				"(assert x 5)", "(formatter 5)")) {
			// The run-time packages come with a form that can make one, not with the
			// check.
			assertThat(definitions("(eval '" + form + ")")).as(form)
				.contains(LispNames.EVAL_MALFORMED)
				.doesNotContain("%EVAL-ROW-DEFPACKAGE", "%EVAL-ROW-IN-PACKAGE");
		}
		assertThat(definitions("(eval '(push 1)) (eval '(defpackage :p))")).contains(LispNames.EVAL_MALFORMED,
				"%EVAL-ROW-DEFPACKAGE");
		assertThat(definitions("(eval (list 'push x))")).contains(LispNames.EVAL_MALFORMED);
		for (String form : List.of("(push 1 x)", "(setf (car x) 1 (setf f) 2)", "(function (setf f))",
				"(let () (pop x))", "(cond (x (incf y 2)))", "(lambda (x &optional (y 2) &key ((:k k) 1)) y)",
				"(defun (setf f) (v x) v)", "(labels (((setf f) (v &rest x) v)) 1)",
				"(macrolet ((m (a (b) . c) a)) (m 1 (2)))", "(destructuring-bind (a . b) x a)",
				"(with-simple-restart (nil \"x\") (block nil 1))",
				// A type-error as it is.
				"(case x ((1 . 2) 3))", "(with-slots (a . b) x 1)")) {
			assertThat(definitions("(eval '" + form + ")")).as(form).doesNotContain(LispNames.EVAL_MALFORMED);
		}
		// What the program's code makes the pieces of a form of is not seen.
		for (String built : List.of("(list 'push x 'y)", "(list 'let x 1)", "(list 'lambda args 1)",
				"(list 'defun (list 'setf x) args 1)", "(cons 'lambda (cons args body))")) {
			assertThat(definitions("(eval " + built + ")")).as(built).doesNotContain(LispNames.EVAL_MALFORMED);
		}
		assertThat(definitions("(eval (read-from-string \"(push 1)\"))")).contains(LispNames.EVAL_MALFORMED);
		for (String program : List.of("(eval '(progn 1 . 2))", "(eval '(f (g . 1)))", "(eval (cons 'progn 1))",
				"(defun f (x) x) (g '(f . 1)) (eval form)", "(eval (read-from-string \"(let () . 1)\"))")) {
			assertThat(definitions(program)).as(program).contains(LispNames.EVAL_DOTTED);
		}
		for (String program : List.of("(eval '(assoc 'a '((a . 1))))", "(eval '(destructuring-bind (a . b) x a))",
				"(eval '(cdr '(k . 1))) (print '(1 . 2))", "(eval (cons 'progn forms))",
				"(eval (read-from-string \"(cdr '(1 . 2))\"))", "(eval (read-from-string \"'#1=(k . #1#)\"))")) {
			assertThat(definitions(program)).as(program).doesNotContain(LispNames.EVAL_DOTTED);
		}
	}

	@Test
	void aStoreIsReorderedOnlyWhereItsValueCanChangeAPlacesArguments() {
		for (String program : List.of("(eval '(setf (car (f)) (g)))", "(eval '(let () (setf x 1 (aref v i) (incf i))))",
				"(eval '(setf (car (f)) x))", "(eval (list 'setf place 1))",
				"(eval (read-from-string \"(setf (car (f)) (g))\"))")) {
			assertThat(definitions(program)).as(program).contains(LispNames.EVAL_ORDERED_STORE);
		}
		assertThat(
				definitions("(eval '(setf x (f) (car (f)) 1 (car (cdr x)) y (aref v i) (+ i 1) (aref '#(1) 0) (f)))"))
			.doesNotContain(LispNames.EVAL_ORDERED_STORE);
	}

	@Test
	void aFormReadAtRunTimeCanReachTheWholeTable() {
		assertThat(definitions("(eval (read))"))
			.contains(LispNames.EVAL_EXPANSION, LispNames.EVAL_PLACE_EXPANSION, LispNames.EVAL_SPECIAL_LET,
					LispNames.EVAL_SPECIAL_LAMBDA, LispNames.EVAL_DEFUN_LAMBDA, LispNames.EVAL_MALFORMED,
					LispNames.EVAL_ORDERED_STORE, LispNames.EVAL_ROW_FLET, "%EVAL-ROW-HANDLER-CASE",
					"%EVAL-ROW-DEFPACKAGE", "%EVAL-ROW-IN-PACKAGE")
			.doesNotContain("%EVAL-EXPANDED-MULTIPLE-VALUE-CALL");
		// Sorted, whatever the process: a Set.copyOf iterates in an order of its own.
		assertThat(definitions("(eval (read))")).filteredOn(name -> name.startsWith("%EVAL-SCOPED-"))
			.containsExactly("%EVAL-SCOPED-DOLIST", "%EVAL-SCOPED-LET*", "%EVAL-SCOPED-LOCALLY",
					"%EVAL-SCOPED-SYMBOL-MACROLET");
		assertThat(definitions("(eval (read-preserving-whitespace s))")).contains("%EVAL-ROW-HANDLER-CASE");
		assertThat(definitions("(eval (read-delimited-list c s))")).contains("%EVAL-ROW-HANDLER-CASE");
		assertThat(definitions("(coerce (read) 'list)")).isEmpty();
		// A coerce runs the forms of the program's data where it can make a function.
		assertThat(definitions("(coerce x 'list) (coerce x '(vector t)) (print '(push 1 l))")).isEmpty();
		for (String type : List.of("'function", "type", "'(function (t) t)", "'handler")) {
			assertThat(definitions("(coerce x " + type + ") (print '(push 1 l))")).as(type).contains("%EVAL-ROW-PUSH");
		}
	}

}
