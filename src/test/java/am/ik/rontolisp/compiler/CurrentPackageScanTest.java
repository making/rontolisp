package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.CurrentPackages;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CurrentPackageScanTest {

	@Test
	void aLiteralValueNamesItsPackageAndAnyOtherWayMakesEveryPackageCurrent() {
		// A resolved program's shapes: a package value is its keyword.
		CurrentPackages named = scan("""
				(setq *package* :app)
				(defvar *saved* *package*)
				(defun f (x &optional (p *package*))
				  (declare (special *package*))
				  (push *package* x)
				  (setf (gethash *package* x) 1)
				  (let* ((y 1) (*package* (quote :keyword)))
				    (let ((*package* *package*)) (print p)))
				  (psetf *package* (or (quote :lib) (%package-error "LIB")))
				  (let ((*package* (if x (load-time-value (quote :a)) (quote :b)))) (g)))
				(defmacro m (x) (list 'let (list (list '*package* x))))
				""");
		assertThat(named)
			.isEqualTo(new CurrentPackages(Set.of("APP", "KEYWORD", "LIB", "A", "B"), false, false, false));
		for (String source : List.of("(setq *package* (f))", "(let ((*package* (find-package x))) (f))",
				"(let (*package*) (f))", "(defun f (*package*) (g))", "(lambda (&key ((:p *package*) (f))) (g))",
				"(flet ((f (*package*) (g))) (f (h)))", "(multiple-value-bind (a *package*) (f) (g))",
				"(multiple-value-setq (a *package*) (f))", "(destructuring-bind (a . *package*) (f) (g))",
				"(do ((*package* (f) (g))) (t))", "(dolist (*package* l) (f))", "(loop for *package* in l do (f))",
				"(loop for (a *package*) in l do (f))", "(handler-case (f) (error (*package*) (g)))",
				"(progv '(*package*) l (f))", "(set '*package* x)", "(setf (symbol-value '*package*) x)",
				"(setf (values a *package*) (f))", "(setf (the t *package*) (f))", "(rotatef a *package*)",
				"(shiftf *package* (f))", "(push x *package*)", "(pop *package*)", "(defparameter *package* (f))",
				"(symbol-macrolet ((p *package*)) (setq p (f)))", "(define-symbol-macro p *package*)")) {
			assertThat(scan(source).any()).as(source).isTrue();
		}
	}

	@Test
	void anEvaluatedFormMakesABuiltInPackageCurrentOnlyWhereTheProgramSpellsTheVariableOrAnInPackage() {
		// In its data, or in the names EvalReferences quotes: those of the text it holds,
		// all where it reads the forms. What a compile or a quoted form reads is not
		// counted there.
		for (String source : List.of("(eval '(setq *package* (f)))", "(eval (list 'setq (intern \"*PACKAGE*\") x))",
				"(eval (read-from-string \"(let ((*package* (f))) (g))\"))", "(eval (read))", "(load x)",
				"(funcall (compile nil (read)))", "(eval '(eval (read)))", "(eval '(load x))")) {
			assertThat(scan(source).any()).as(source).isTrue();
		}
		for (String source : List.of("(print *package*) (eval x)", "(setq *package* :app) (eval '(f *print-base*))",
				"(setq *package* :app) (%begin-system) (defun run (s) (eval (read s)) (load s)) (%end-system)")) {
			CurrentPackages packages = scan(source);
			assertThat(packages.any()).as(source).isFalse();
			assertThat(packages.evaluated()).as(source).isTrue();
		}
		assertThat(scan("(setq *package* (find-package :app)) (print 'x)").evaluated()).isFalse();
		// An in-package names the package it makes current, in the data as in the text;
		// one
		// the program builds can name any. What runs it is given the name.
		String run = "(defun %in-package-run (n) (let ((k (find-package n))) (setq *package* k)))";
		for (String source : List.of("(eval '(in-package :uiop))", "(eval '(progn (f) (in-package #:uiop)))",
				"(f '#(1 (in-package \"UIOP\"))) (eval x)", "(eval (read-from-string \"(in-package uiop)\"))")) {
			assertThat(scan(run + source)).as(source).isEqualTo(new CurrentPackages(Set.of("UIOP"), false, true, true));
		}
		for (String source : List.of("(eval (list 'in-package x))", "(eval '(in-package . x))",
				"(eval (cons (cdr (assoc x '((a . in-package)))) y))", "(eval '(in-package (f)))",
				"(eval (read-from-string \"(eval (list 'in-package x))\"))")) {
			assertThat(scan(run + source).any()).as(source).isTrue();
		}
	}

	@Test
	void aComputedValueIsKeywordOnlyWhereTheProgramHoldsIt() {
		String computed = "(defun f (*package*) (print 'x))";
		assertThat(scan(computed + "(f (quote :keyword))").named()).containsExactly("KEYWORD");
		String lookup = "(defun g (p) (f (find-package p)))";
		for (String source : List.of("(g :keyword)", "(defun h (&optional (p :keyword)) (g p))",
				"(mapc #'g (quote (:cl :keyword)))")) {
			assertThat(scan(computed + lookup + source).named()).as(source).containsExactly("KEYWORD");
			assertThat(scan(computed + source).named()).as(source).isEmpty();
		}
		assertThat(scan(computed + lookup + "(intern x :keyword) (find-symbol x (quote :keyword))"
				+ "(eq (symbol-package x) (quote :keyword)) (cond ((h) :keyword))")
			.named()).isEmpty();
	}

	@Test
	void aNameNoQuotedDatumSpellsNeedsItsMaker() {
		for (String source : List.of("(intern x)", "(read-from-string x)", "(handler-case (f) (error (c) (print c)))",
				"(print (array-element-type x))")) {
			assertThat(scan(source).unspelledNames()).as(source).isTrue();
		}
		assertThat(scan("(print '(car foo)) (intern x :keyword) (print (gensym))").unspelledNames()).isFalse();
	}

	@Test
	void internReadsThePackageOnlyWhereTheProgramCanLeaveClUser() {
		String app = "(defpackage :app (:use :cl))";
		for (String source : List.of("(in-package :app)", "(eval '(in-package :app))",
				"(let ((*package* (find-package :app))) (f))", "(let ((cl:*package* x)) (f))",
				"(progv '(*package*) l (f))", "((lambda (*package*) (f)) x)", "(setq *package* x)",
				"(uiop:with-safe-io-syntax (:package x) (f))", "(let ((*package* :cl-user)) (nowhere:f))")) {
			assertThat(leavesClUser(app + source)).as(source).isTrue();
		}
		for (String source : List.of("(in-package :cl-user)", "(f '(in-package :app))", "(print *package*)",
				"(let ((*package* :cl-user)) (f))", "(let ((*package* *package*)) (f))", "(eval x)",
				"(with-standard-io-syntax (f))")) {
			assertThat(leavesClUser(app + source)).as(source).isFalse();
		}
		// A binding, a case key and quoted data that spell the name are no call of it,
		// nor is a call of a package's own function; a library's definition, as a dump
		// holds one, means the call it makes.
		assertThat(CurrentPackageIntern.rewrite(LispReader.readAllFromString("""
				(let ((intern (list 1))) (case x (intern (find-symbol "A" p)) (t (intern (f 'intern "B")))))
				(defpackage :own (:use :cl) (:shadow #:intern))
				(in-package :own)
				(list (intern "C") #'intern (cl:intern "D"))
				(defun cl::%baked-symbols (x) (cl:intern x))
				""")).stream().map(LispVal::print)).containsExactly("""
				(LET ((INTERN (LIST 1))) (CASE X (INTERN (FIND-SYMBOL "A" P)) \
				(T (CL:LET ((%CURRENT-PACKAGE-INTERN-NAME (F 'INTERN "B"))) (CL:IF (CL:EQ CL:*PACKAGE* :CL-USER) \
				(INTERN %CURRENT-PACKAGE-INTERN-NAME) (INTERN %CURRENT-PACKAGE-INTERN-NAME CL:*PACKAGE*))))))""",
				"(DEFPACKAGE :OWN (:USE :CL) (:SHADOW #:INTERN))", "(IN-PACKAGE :OWN)", """
						(LIST (INTERN "C") #'INTERN \
						(CL:IF (CL:EQ CL:*PACKAGE* :CL-USER) (CL:INTERN "D") (CL:INTERN "D" CL:*PACKAGE*)))""",
				"(DEFUN CL::%BAKED-SYMBOLS (X) (CL:INTERN X))");
		// The default forms of a lambda list are code wherever it stands, and its names
		// are not; so with what a structure's options hold.
		for (String source : List.of("""
				(DESTRUCTURING-BIND ((INTERN X) &OPTIONAL (INTERN (INTERN "A")) \
				&KEY ((:K (FIND-SYMBOL (Y &OPTIONAL (Z (INTERN "A"))))) (LIST (INTERN "A"))) . INTERN) L X)""", """
				(RESTART-CASE (F) (INTERN (INTERN &OPTIONAL (X (INTERN "A") INTERN)) :REPORT "r" (INTERN "A")))""", """
				(HANDLER-CASE (F) (ERROR (INTERN) (INTERN "A")) (:NO-ERROR (INTERN &KEY (X (INTERN "A"))) X))""", """
				(DEFSTRUCT (S (:INCLUDE INTERN (INTERN (INTERN "A") :TYPE SYMBOL)) (:PREDICATE INTERN) \
				(:CONSTRUCTOR INTERN (INTERN &OPTIONAL (X (INTERN "A")) &AUX (Y (INTERN "A")))) \
				(:PRINT-FUNCTION (LAMBDA (INTERN S D) (INTERN "A")))) (U (INTERN "A")))""")) {
			assertThat(CurrentPackageIntern.rewrite(LispReader.readAllFromString(source)).get(0).print())
				.isEqualTo(source.replace("(INTERN \"A\")",
						"(CL:IF (CL:EQ CL:*PACKAGE* :CL-USER) (INTERN \"A\") (INTERN \"A\" CL:*PACKAGE*))"));
		}
	}

	@Test
	void theInternsOfTheImplementationAreToldFromTheProgramsAsADumpSpellsThemToo() {
		// Where cl-user is known whole an intern of the program's adds its name to it. A
		// dump spells one over %home-spelling, as the implementation's are told apart.
		assertThat(CurrentPackageIntern.tellingInternsApart(LispReader.readAllFromString("""
				(defun %baked-access (x) (list (intern (subseq x 1)) (intern x :p)))
				(defun f (x) (list (intern (%home-spelling (g x))) (intern x) (intern "A") (intern x :p)))
				""")).stream().map(LispVal::print)).containsExactly(
				"(DEFUN %BAKED-ACCESS (X) (LIST (INTERN (%HOME-SPELLING (SUBSEQ X 1))) (INTERN X :P)))",
				"(DEFUN F (X) (LIST (INTERN (G X)) (INTERN X) (INTERN \"A\") (INTERN X :P)))");
	}

	@Test
	void aProgramThatPrintsByItsPackagesAloneIsToldWhatPrintsBareAndHasNoWalk() {
		String packages = "(defpackage :lib (:use :cl) (:export #:a #:b)) (defpackage :own (:export #:b #:c))";
		String use = packages + "(use-package :lib)";
		String walk = "(DEFUN %PRINT-CASED (X E) X)";
		// Nothing to tell: a cl-user as it was, none of the symbols it has come to read
		// printed, no prin1, or another package current for a library alone.
		for (String source : List.of(packages + "(print 'lib:a)", use + "(print '(own:c lib::d d))", use + "(princ 'a)",
				use + "(in-package :own) (print 'lib:a)", packages + walk + "(print (list *package* 'lib:a))")) {
			assertThat(printerOf(source)).as(source).isEmpty();
		}
		// The symbols themselves where the program can print no other, whether or not it
		// reads *package*.
		for (String source : List.of("(print '(a own:c))", walk + "(print (list *package* 'a 'own:c))")) {
			assertThat(printerOf(use + source)).as(source)
				.containsExactly("(DEFVAR %PC-ASKING NIL)",
						"(DEFUN %PC-ASK (%PC-X) (PROG1 %PC-ASKING (SETQ %PC-ASKING %PC-X)))", """
								(DEFUN %PRINT-CASED (%PC-X %PC-ESC) (IF %PC-ESC (PROGN (SETQ %PC-ASKING 1) \
								(PROG1 (%PRIN1-TO-STRING %PC-X) (SETQ %PC-ASKING NIL))) (%PRINC-TO-STRING %PC-X)))""",
						"""
								(DEFUN %PC-BARE-P (%PB-SYMBOL) (IF %PC-ASKING \
								(IF (EQ %PB-SYMBOL (%UNSPELLED-QUOTE LIB:A)) %PB-SYMBOL NIL) NIL))""");
		}
		// Else the packages used, the symbols the rule has wrong ahead of them; from the
		// form on that widened cl-user, where one ahead of it prints.
		assertThat(printerOf(packages + """
				(print 'lib:a) (shadowing-import 'own:b) (use-package :lib)
				(defun %print-cased (x e) x) (print (list 'b 'lib:b (intern (f) :lib)))
				""")).containsExactly("(DEFVAR %PC-WIDENED NIL)", """
				(DEFUN %PC-BARE-P (%PB-SYMBOL %PB-QUALIFIER) (IF %PC-WIDENED \
				(IF (EQ %PB-SYMBOL (%UNSPELLED-QUOTE OWN:B)) %PB-SYMBOL \
				(IF (EQ %PB-SYMBOL (%UNSPELLED-QUOTE LIB:B)) NIL \
				(IF %PB-QUALIFIER (IF (STRING= %PB-QUALIFIER "LIB") %PB-SYMBOL NIL) NIL))) NIL))""", walk,
				"(PRINT 'LIB:A) T (SETQ %PC-WIDENED 1) T");
		// A value is asked for by the functions it reaches.
		String functions = "(defun show (x) (print x)) (defun call (f x) (funcall f x)) (defun make () (list 1))";
		assertThat(printerOf(packages + functions + "(defvar *a* (call #'show 'lib:a)) (use-package :lib) (print 'a)"))
			.contains("(DEFVAR %PC-WIDENED NIL)");
		assertThat(printerOf(packages + functions + "(defvar *a* (make)) (use-package :lib) (print 'a)")).hasSize(4)
			.doesNotContain("(DEFVAR %PC-WIDENED NIL)");
		// In a package of its own: the value of *package*, compared with the qualifier,
		// is all where the package uses cl and the program spells no other symbol.
		String app = packages + "(defpackage :app (:use :cl :lib) (:import-from :own #:c) (:shadow #:b #:car))" + walk;
		List<String> asking = List.of("(DEFVAR %PC-PACKAGE NIL)",
				"(DEFUN %PC-ASK (%PC-X) (PROG1 %PC-PACKAGE (SETQ %PC-PACKAGE %PC-X)))", """
						(DEFUN %PRINT-CASED (%PC-X %PC-ESC) (IF %PC-ESC (PROGN (SETQ %PC-PACKAGE *PACKAGE*) \
						(PROG1 (%PRIN1-TO-STRING %PC-X) (SETQ %PC-PACKAGE NIL))) (%PRINC-TO-STRING %PC-X)))""");
		assertThat(printerOf(app + "(in-package :lib) (print '(a d own:c car))")).isEqualTo(asking);
		// Beside it the packages used and the symbols the rule has wrong, compared with
		// where they are few.
		List<String> answers = new ArrayList<>(asking);
		answers.add("""
				(DEFUN %PC-BARE-P (%PB-SYMBOL %PB-OWN %PB-QUALIFIER) \
				(IF (IF (EQ %PC-PACKAGE :APP) (EQ %PB-SYMBOL (%UNSPELLED-QUOTE OWN:C)) NIL) %PB-SYMBOL \
				(IF (IF (EQ %PC-PACKAGE :APP) (EQ %PB-SYMBOL (%UNSPELLED-QUOTE LIB:B)) NIL) NIL \
				(IF %PB-OWN %PB-OWN (IF %PB-QUALIFIER (IF (IF (EQ %PC-PACKAGE :APP) \
				(STRING= %PB-QUALIFIER "LIB") NIL) %PB-SYMBOL NIL) NIL)))))""");
		answers.add("""
				(DEFUN %PC-PREFIX (%PB-SYMBOL) (IF %PC-PACKAGE \
				(IF (IF (EQ %PC-PACKAGE :APP) (EQ %PB-SYMBOL (%UNSPELLED-QUOTE CAR)) NIL) "COMMON-LISP:" \
				(IF (EQ %PC-PACKAGE :CL-USER) NIL \
				(IF (EQ %PB-SYMBOL (%UNSPELLED-QUOTE U)) "COMMON-LISP-USER::" NIL))) NIL))""");
		assertThat(printerOf(app + "(in-package :app) (print '(a own:c b lib:b lib::d cl:car cl-user::u))"))
			.isEqualTo(answers);
		// So with a string literal of the same names: a text, whatever reads it, in data
		// too, and the names interned or looked up. What an unqualified one is, the
		// package
		// current then says: one of cl-user's too where that can be.
		String names = "(a c b lib:b lib::d cl:car cl-user::u)";
		for (String read : List.of("(read-from-string \"" + names + "\")", "(uiop:eval-input \"'" + names + "\")",
				"(funcall (uiop:ensure-function \"(lambda () '" + names + ")\"))",
				"'(read-from-string \"" + names + "\")", """
						(list (intern "A") (intern "C") (find-symbol "B") (find-symbol "B" :lib) (intern "D" '#:lib) \
						(intern "CAR" "CL") (intern "U" :cl-user))""")) {
			String text = "(print " + read + ")";
			for (String source : List.of("(in-package :app)" + text,
					"(in-package :lib) (in-package :cl-user) (in-package :app)" + text)) {
				assertThat(printerOf(app + source)).as(source).isEqualTo(answers);
			}
			for (String source : List.of(text + "(in-package :app)",
					"(in-package :app)" + text + "(in-package :cl-user)",
					"(in-package :app) (defun f () " + text + ") (let ((*package* :cl-user)) (f))",
					"(in-package :app) (defun f () " + text + ") (with-standard-io-syntax (f))")) {
				assertThat(printerOf(app + source)).as(source)
					.anyMatch(form -> form.contains("PC-PREFIX") && form.contains("(%UNSPELLED-QUOTE C)"));
			}
		}
		// The walk stays for a printer control, and where the raw prin1 cannot answer: a
		// package without cl's names, one made at run time, one a computed value can name
		// that is not in upper case, another STREAM than cl's, and a nickname.
		for (String source : List.of("(in-package :app) (print (list *print-base* 'a))",
				"(in-package :own) (cl:print 'b)", "(let ((*package* (make-package \"RUN\"))) (print 'a))",
				"(defpackage \"low\" (:use :cl)) (let ((*package* (f))) (print 'a))",
				"(defpackage :out (:use :cl) (:shadow #:stream)) (in-package :out) (print 'a)",
				"(defpackage :nick (:use :cl) (:local-nicknames (:l :lib))) (in-package :nick) (print 'l:a)")) {
			assertThat(printerOf(app + source)).as(source).containsExactly(walk);
		}
	}

	// What of the program the compile paths make of one defines its printer, and the
	// widening of cl-user with the forms about it.
	private static List<String> printerOf(String program) {
		PackageResolver resolver = new PackageResolver();
		List<LispVal> resolved = resolver.resolveProgram(LispReader.readAllFromString(program));
		List<String> forms = PackagePrinter.inject(resolved, resolver, false).stream().map(LispVal::print).toList();
		List<String> printer = new ArrayList<>(
				forms.stream().filter(form -> form.matches("\\(DEF(VAR|UN) %P(C-|RINT-CASED ).*")).toList());
		int widened = forms.indexOf("(SETQ %PC-WIDENED 1)");
		if (widened >= 0) {
			printer.add(String.join(" ", forms.subList(widened - 2, widened + 2)));
		}
		return printer;
	}

	private static boolean leavesClUser(String program) {
		return CurrentPackageIntern.leavesClUser(LispReader.readAllFromString(program));
	}

	private static CurrentPackages scan(String program) {
		return CurrentPackageScan.of(EvalReferences.process(LispReader.readAllFromString(program)));
	}

}
