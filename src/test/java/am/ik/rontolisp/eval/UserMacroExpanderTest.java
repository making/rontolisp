package am.ik.rontolisp.eval;

import java.util.List;
import java.util.stream.Collectors;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.SymbolCensus;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UserMacroExpanderTest {

	private static String expand(String source) {
		return UserMacroExpander.expand(LispReader.readAllFromString(source))
			.stream()
			.map(LispVal::print)
			.collect(Collectors.joining("\n"));
	}

	@Test
	void programWithoutDefmacroIsReturnedUnchanged() {
		List<LispVal> program = LispReader.readAllFromString("(print (+ 1 2))");
		assertThat(UserMacroExpander.expand(program)).isSameAs(program);
		// Nothing asks what a package holds beyond its externals: an intern answers a
		// symbol whatever the package had.
		for (String asksNothing : List.of("(do-external-symbols (s :cl) (print s))", "(print (intern name :p))",
				"(print 'do-external-symbols)")) {
			List<LispVal> forms = LispReader.readAllFromString(asksNothing);
			assertThat(UserMacroExpander.expand(forms)).isSameAs(forms);
		}
		assertThat(expand("(defmacro m () 'only-read) (print (intern name))")).doesNotContain("%READ-SYMBOLS");
	}

	@ParameterizedTest
	@ValueSource(strings = { "(do-symbols (s :p) (print s))", "(do-all-symbols (s) (print s))",
			"(print (find-all-symbols 'a))", "(print (apropos-list \"A\"))", "(apropos \"A\")",
			"(with-package-iterator (next :p :internal) (print (next)))", "(print (find-symbol \"A\"))",
			"(print (find-symbol name))", "(print (find-symbol \"A\" :p))", "(print (funcall #'find-symbol n :p))",
			"(print (uiop:find-symbol* :a :p nil))", "(print (multiple-value-list (intern name :p)))",
			"(print (multiple-value-list (intern name)))", "(print (loop for s being each symbol in :p collect s))",
			"(print (loop for s being each present-symbol in :p collect s))",
			"(print (uiop:package-definition-form :p))" })
	void aProgramAskingWhatAPackageHoldsCarriesWhatItRead(String asks) {
		// Read in a macro body the backends never see, in a package, by the form that
		// asks; what the compile path spliced in front of the program is no reading, nor
		// is a name cl-user would have from the source the implementation has in a
		// system's place, outside every file of one.
		List<LispVal> spliced = LispReader.readAllFromString("(print 'implementation-name)");
		List<LispVal> program = LispReader.readAllFromString("""
				(defpackage :p (:use :cl))
				(defmacro m () 'in-a-macro-body)
				(defmacro interning (name) (intern "ONLY-THE-EXPANDER" :p) (list 'quote (intern name :p)))
				(print (interning "IN-AN-EXPANSION"))
				(print 'p::in-p)
				(%begin-system "s")
				(print '(in-a-substitute p::of-a-substitute))
				(%begin-file "s.lisp" "s.lisp")
				(print 'in-a-component)
				(%end-file)
				(print 'behind-the-component)
				(%end-system)
				""" + asks);
		List<LispVal> forms = new java.util.ArrayList<>(spliced);
		forms.addAll(program);
		// The marker says it is the whole of what was read: the compilers then know what
		// each package of the program's own holds.
		LispVal marker = UserMacroExpander.expand(forms, program.get(0)).getLast();
		assertThat(marker.print()).startsWith("(%READ-SYMBOLS T ")
			.contains("\"IN-A-MACRO-BODY\"")
			.contains("(\"P\" ")
			.contains("\"IN-P\"")
			.contains("\"IN-A-COMPONENT\"")
			.contains("\"OF-A-SUBSTITUTE\"")
			.contains("\"IN-AN-EXPANSION\"")
			.doesNotContain("ONLY-THE-EXPANDER")
			.doesNotContain("IN-A-SUBSTITUTE")
			.doesNotContain("BEHIND-THE-COMPONENT")
			.doesNotContain("IMPLEMENTATION-NAME")
			.doesNotContain("\"PRINT\"");
	}

	@Test
	void readEvalMarkersResolveAgainstTheMacroTimeEvaluator() {
		// The marker read wraps #. datums; expand() resolves them per top-level form. A
		// progn one completes is spliced after that, so a macro its member defines
		// reaches the next.
		String expanded = UserMacroExpander.expand(LispReader.readAllWithReadEvalMarkers("""
				(print #.(+ 40 2)) (print '(a #.(* 2 3) c))
				(progn . #.(list '(defmacro re-m () 1) '(print (re-m))))
				""", am.ik.rontolisp.reader.Features.JVM))
			.stream()
			.map(LispVal::print)
			.collect(Collectors.joining("\n"));
		assertThat(expanded).isEqualTo("(PRINT 42)\n(PRINT '(A 6 C))\n(PRINT 1)");
	}

	@Test
	void readEvalMarkerDatumSeesPrecedingDefuns() {
		String expanded = UserMacroExpander
			.expand(LispReader.readAllWithReadEvalMarkers("(defun re-h (x) (* x 10)) (print #.(re-h 5))",
					am.ik.rontolisp.reader.Features.JVM))
			.stream()
			.map(LispVal::print)
			.collect(Collectors.joining("\n"));
		assertThat(expanded).isEqualTo("(DEFUN RE-H (X) (* X 10))\n(PRINT 50)");
	}

	@Test
	void defmacroIsConsumedAndCallSitesExpanded() {
		assertThat(expand("""
				(defmacro my-when2 (test &body body) `(if ,test (progn ,@body) nil))
				(print (my-when2 (> 3 1) 10 20))
				""")).isEqualTo("(PRINT (IF (> 3 1) (PROGN 10 20) NIL))");
		// One that makes its call the expansion in place leaves the form the call stood
		// in: what a pass read of that before is not what it spells now.
		List<LispVal> program = LispReader.readAllFromString("""
				(defmacro become (&whole call) (setf (car call) 'became) call)
				(print (become))
				""");
		assertThat(SymbolCensus.of(program).holds("BECAME")).isTrue();
		assertThat(SymbolCensus.of(program.subList(1, 2)).holds("BECAME")).isFalse();
		List<LispVal> expanded = UserMacroExpander.expand(program);
		assertThat(expanded).singleElement().isSameAs(program.getLast());
		assertThat(SymbolCensus.of(expanded).holds("BECAME")).isTrue();
		SymbolCensus.forget();
	}

	@ParameterizedTest
	@ValueSource(strings = { "(cl:defmacro m (x) x)", "(common-lisp:defmacro m (x) x)",
			"(cl:progn (cl:defmacro m (x) x))", "(cl:eval-when (:execute) (cl:defmacro m (x) x))",
			"(cl:defsetf m set-m)", "(cl:define-modify-macro m () cl:1+)", "(cl:define-compiler-macro m (x) x)",
			"(cl:define-setf-expander m (x) x)" })
	void aDefinitionSpelledClActivatesThePass(String definition) {
		// A package using no cl spells them so: until the pass ran the definition reached
		// a backend, whose call of DEFMACRO was an undefined function.
		assertThat(UserMacroExpander.expand(LispReader.readAllFromString(definition))).isEmpty();
	}

	@Test
	void aMacrosFormsSpelledClAreExpandedAndEmittedForTheCompilersRead() {
		// Everything spelled cl:, under a package using no cl, in the shapes the pass
		// emits and appends: its own forms must re-read as cl's through the compilers'
		// resolver. The tables land under the trailing in-package.
		List<LispVal> emitted = UserMacroExpander.expand(LispReader.readAllFromString("""
				(cl:defpackage :ume-nocl (:use))
				(cl:in-package :ume-nocl)
				(cl:deftype pair (cl:&optional x) (cl:list 'cl:cons x x))
				(cl:defmacro m (x) `(cl:car ,x))
				(cl:print (cl:list (m '(1)) (cl:macrolet ((n (y) `(cl:cdr ,y))) (n '(2)))))
				(cl:print (cl:list (cl:typep 1 '(pair cl:integer)) (cl:macro-function 'm)))
				"""));
		List<LispVal> resolved = new am.ik.rontolisp.PackageResolver().resolveProgram(emitted);
		assertThat(resolved.stream().map(LispVal::print).collect(Collectors.joining("\n")))
			.contains("(PRINT (LIST (CAR '(1)) (CDR '(2))))")
			.contains("(DEFTYPE UME-NOCL::PAIR NIL '")
			.contains("(DEFUN MACRO-FUNCTION (")
			.contains("(DECLAIM (")
			.doesNotContain("UME-NOCL::DEFUN")
			.doesNotContain("UME-NOCL::DEFTYPE")
			.doesNotContain("UME-NOCL::DECLAIM");
	}

	@Test
	void anExpansionKeepsItsSymbolsInAPackageThatReadsThemAsOthers() {
		// A macro of cl-user expanded elsewhere: the canonical spelling of its symbols is
		// bare, and a qualifier it spells may be a nickname of the package it lands in.
		// Only what a source form spells reads through the nickname.
		List<LispVal> emitted = UserMacroExpander.expand(LispReader.readAllFromString("""
				(defpackage :ume-target (:use :cl) (:export #:run))
				(defpackage :ume-other (:use :cl) (:export #:run))
				(defun helper () 1)
				(defmacro m () `(list (helper) (ume-target:run) 'helper))
				(defpackage :ume-there (:use :cl) (:local-nicknames (:ume-target :ume-other)))
				(in-package :ume-there)
				(print (cl-user::m))
				(print (ume-target:run))
				"""));
		List<LispVal> resolved = new am.ik.rontolisp.PackageResolver().resolveProgram(emitted);
		assertThat(resolved.stream().map(LispVal::print).toList())
			.contains("(PRINT (LIST (HELPER) (UME-TARGET:RUN) 'HELPER))", "(PRINT (UME-OTHER:RUN))");
	}

	@Test
	void aPackageDirectiveAMacroExpandsToGovernsTheFormsAfterIt() {
		// The call itself, or an argument of it. A package's own macro under a package
		// function's name is no directive. An expansion's directive is cl's there, and
		// in a package that uses no cl, whether it or the code before it changes how the
		// package reads the operator. The compile paths' read, which runs ahead of the
		// macros, takes the names of the forms after one for another package's.
		List<LispVal> emitted = UserMacroExpander
			.expand(ImplementationNameRead.readAhead(LispReader.readAllFromString("""
					(defpackage :ume-shapes (:use :cl) (:export #:area #:side))
					(defmacro define (name) `(defpackage ,name (:use :cl)))
					(defmacro enter (name) `(in-package ,name))
					(define :ume-directive)
					(enter :ume-directive)
					(defmacro here () ''x)
					(print (here))
					(defmacro hide (name) `(shadow ',name))
					(hide #:area)
					(use-package :ume-shapes)
					(print (list 'area 'side))
					(defmacro inner () ''(ume-shapes::radius))
					(import (inner))
					(print 'radius)
					(defpackage :ume-own-export (:use :cl) (:shadow #:export))
					(in-package :ume-own-export)
					(defmacro export (names) `(print ,names))
					(export 'y)
					(in-package :cl-user)
					(defmacro take (name) `(progn (import ',name) (export ',name)))
					(defmacro use (name)
					  `(eval-when (:compile-toplevel :load-toplevel :execute) (use-package ,name)))
					(defmacro leave (name) (export (intern "LEFT")) `(unuse-package ,name))
					(in-package :ume-own-export)
					(cl-user::take ume-shapes:area)
					(defpackage :ume-no-cl (:use))
					(in-package :ume-no-cl)
					(cl-user::take ume-shapes:side)
					(cl-user::use :cl)
					(defmacro there () ''z)
					(print (list (there) 'ume-own-export:area 'ume-no-cl:side))
					(cl-user::leave :cl)
					(cl:print 'car)
					(cl-user::enter :cl-user)
					(progn (defmacro back () ''w) (print (list (back) 'car)))
					""")));
		List<LispVal> resolved = new am.ik.rontolisp.PackageResolver().resolveProgram(emitted);
		assertThat(resolved.stream().map(LispVal::print).toList())
			.contains("(PRINT 'UME-DIRECTIVE::X)", "(PRINT (LIST 'UME-DIRECTIVE::AREA 'UME-SHAPES:SIDE))",
					"(PRINT 'UME-SHAPES::RADIUS)", "(PRINT 'UME-OWN-EXPORT::Y)",
					"(PRINT (LIST 'UME-NO-CL::Z 'UME-SHAPES:AREA 'UME-SHAPES:SIDE))", "(PRINT 'UME-NO-CL::CAR)",
					"(PRINT (LIST 'W 'CAR))")
			.noneMatch(form -> form.startsWith("(UME-"));
	}

	@Test
	void whatTheCompileImageDidToThePackagesReachesTheCompilersResolver() {
		// No macro in the program: a compile-time eval-when opens the pass by itself.
		// Each change reaches the compilers' resolver in front of the form after it, and
		// so does a name only the consumed defmacro interned, for the import of it.
		List<LispVal> emitted = UserMacroExpander.expand(LispReader.readAllFromString("""
				(eval-when (:compile-toplevel :load-toplevel :execute)
				  (unless (find-package :ume-made) (make-package :ume-made :use '(:cl))))
				(print 'ume-made::made)
				(defpackage :ume-exports (:use :cl))
				(eval-when (:compile-toplevel :load-toplevel :execute)
				  (export (intern "COMPUTED" :ume-exports) :ume-exports))
				(print 'ume-exports:computed)
				(defpackage :ume-macro-only (:use :cl))
				(in-package :ume-macro-only)
				(defmacro hidden () 1)
				(in-package :cl-user)
				(defpackage :ume-importer (:use :cl) (:import-from :ume-macro-only #:hidden))
				(print 'ume-importer::hidden)
				"""));
		List<String> resolved = new am.ik.rontolisp.PackageResolver().resolveProgram(emitted)
			.stream()
			.map(LispVal::print)
			.toList();
		assertThat(resolved).contains("(PRINT 'UME-MADE::MADE)", "(PRINT 'UME-EXPORTS::COMPUTED)",
				"(PRINT 'UME-MACRO-ONLY::HIDDEN)");
		assertThat(emitted.stream().filter(form -> form.print().startsWith("(%IMAGE-PACKAGES (\"UME-")).count())
			.isEqualTo(2);
	}

	@Test
	void anExpansionKeepsClsWhileAfterThePackageTakesTheName() {
		// The compilers' resolver re-reads the emitted forms after the %own-symbol claim:
		// cl's while, quoted or not, must still read as cl's there.
		List<LispVal> resolved = new am.ik.rontolisp.PackageResolver()
			.resolveProgram(UserMacroExpander.expand(LispReader.readAllFromString("""
					(defpackage :ume-own-while (:use :cl))
					(in-package :ume-own-while)
					(defmacro while (test &body body) `(list ,test ,@body))
					(print (list (while 1 2) (eq 'while 'cl:while) (cl:while nil)))
					""")));
		assertThat(resolved.get(resolved.size() - 1).print())
			.isEqualTo("(PRINT (LIST (LIST 1 2) (EQ 'UME-OWN-WHILE::WHILE 'WHILE) (WHILE NIL)))");
	}

	@Test
	void macroCallsInsideDefunBodiesAreExpanded() {
		assertThat(expand("""
				(defmacro twice (x) `(* 2 ,x))
				(defun f (n) (twice n))
				""")).isEqualTo("(DEFUN F (N) (* 2 N))");
		// A symbol macro has no other name for a variable to leave behind, in a program
		// of no macro too: what reads the program next goes by the name a form assigns.
		assertThat(expand(
				"(defun f (n) (symbol-macrolet ((m n)) (symbol-macrolet ((k m)) (setq k 1))) '(symbol-macrolet))"))
			.isEqualTo("(DEFUN F (N) (PROGN (PROGN (SETQ N 1))) '(SYMBOL-MACROLET))");
	}

	@Test
	void expansionOfMacroIntoMacroIsFullyExpanded() {
		assertThat(expand("""
				(defmacro inner (x) `(+ ,x 1))
				(defmacro outer (x) `(inner ,x))
				(print (outer 41))
				""")).isEqualTo("(PRINT (+ 41 1))");
	}

	@Test
	void macroBodyMayCallHelperDefun() {
		assertThat(expand("""
				(defun expand-helper (n) (* n 2))
				(defmacro with-doubled (n x) `(+ ,(expand-helper n) ,x))
				(print (with-doubled 5 1))
				""")).isEqualTo("(DEFUN EXPAND-HELPER (N) (* N 2))\n(PRINT (+ 10 1))");
	}

	@Test
	void quotedDataIsNotExpanded() {
		assertThat(expand("""
				(defmacro m (x) `(+ ,x 1))
				(print '(m 1))
				""")).isEqualTo("(PRINT '(M 1))");
	}

	@Test
	void bindingNamesAreNotMistakenForMacroCalls() {
		// A let binding (m 1) binds the variable m; it is not a call of the macro m, nor
		// a
		// prog's (pop 3) a pop of no place, nor what a variable heads a definition.
		assertThat(expand("""
				(defmacro m (x) `(+ ,x 1))
				(print (let ((m (m 1))) m))
				(print (prog ((m (m 2)) (pop 3)) (return (list m pop))))
				(defun f (defsetf m) (cond (m (m 3)) (defsetf)))
				(defun g (define-symbol-macro m) (do ((n m (m n))) (m (m 4)) (print define-symbol-macro)))
				(usocket:with-client-socket (m stream (m 5) 80) (list m stream (m 6)))
				(uiop:with-output (m (m 7)) (princ (m 8) m))
				(with-hash-table-iterator (m (m 9)) (list (m)))
				(defclass c () ((m :initform (m 10) :type (m 11))) (:default-initargs :m (m 12)))
				(loop for x of-type (m 13) in (m 14) and (m y) in (m 15) collect (m 16))
				""")).isEqualTo("""
				(PRINT (LET ((M (+ 1 1))) M))
				(PRINT (PROG ((M (+ 2 1)) (POP 3)) (RETURN (LIST M POP))))
				(DEFUN F (DEFSETF M) (COND (M (+ 3 1)) (DEFSETF)))
				(DEFUN G (DEFINE-SYMBOL-MACRO M) (DO ((N M (+ N 1))) (M (+ 4 1)) (PRINT DEFINE-SYMBOL-MACRO)))
				(USOCKET:WITH-CLIENT-SOCKET (M STREAM (+ 5 1) 80) (LIST M STREAM (+ 6 1)))
				(UIOP/STREAM:WITH-OUTPUT (M (+ 7 1)) (PRINC (+ 8 1) M))
				(WITH-HASH-TABLE-ITERATOR (M (+ 9 1)) (LIST (M)))
				(DEFCLASS C NIL ((M :INITFORM (+ 10 1) :TYPE (M 11))) (:DEFAULT-INITARGS :M (+ 12 1)))
				(LOOP FOR X OF-TYPE (M 13) IN (+ 14 1) AND (M Y) IN (+ 15 1) COLLECT (+ 16 1))""");
	}

	@Test
	void lambdaListNamesStayButDefaultFormsExpand() {
		// A parameter named like the macro is no call; an &optional/&key/&aux default
		// is an expression (lisp-binary's read-bytes method defaults :element-type
		// through quasiquote-2.0's macros).
		assertThat(expand("""
				(defmacro m (x) `(+ ,x 1))
				(defun f (m &optional (o (m 1) o-p) &key ((:k m) (m 2)) &aux (a (m 3)))
				  (funcall (lambda (m &optional (p (m 4))) m) m))
				(flet ((g (&key (q (m 5))) q)) (g))
				(destructuring-bind (a (b &optional (c (m 6)))) (list 1 (list 2)) (list a b c))
				(destructuring-bind (&optional ((a &optional (b (m 7))))) (list (list 1)) (list a b))
				(restart-case (m 8) (m (m &optional (n (m 9))) :report "m" (m 10)))
				(rontolisp:async-lambda (m &optional (p (m 11))) m)
				""")).isEqualTo("""
				(DEFUN F (M &OPTIONAL (O (+ 1 1) O-P) &KEY ((:K M) (+ 2 1)) &AUX (A (+ 3 1))) \
				(FUNCALL (LAMBDA (M &OPTIONAL (P (+ 4 1))) M) M))
				(FLET ((G (&KEY (Q (+ 5 1))) Q)) (G))
				(DESTRUCTURING-BIND (A (B &OPTIONAL (C (+ 6 1)))) (LIST 1 (LIST 2)) (LIST A B C))
				(DESTRUCTURING-BIND (&OPTIONAL ((A &OPTIONAL (B (+ 7 1))))) (LIST (LIST 1)) (LIST A B))
				(RESTART-CASE (+ 8 1) (M (M &OPTIONAL (N (+ 9 1))) :REPORT "m" (+ 10 1)))
				(RONTOLISP:ASYNC-LAMBDA (M &OPTIONAL (P (+ 11 1))) M)""");
	}

	@Test
	void caseKeysAreNotWalked() {
		assertThat(expand("""
				(defmacro m (x) `(+ ,x 1))
				(print (case 'm ((m) (m 1)) (otherwise 0)))
				""")).isEqualTo("(PRINT (CASE 'M ((M) (+ 1 1)) (OTHERWISE 0)))");
	}

	@Test
	void dolistSpecKeepsVariableButExpandsListForm() {
		assertThat(expand("""
				(defmacro m (x) `(list ,x))
				(dolist (m (m 3)) (print m))
				""")).isEqualTo("(DOLIST (M (LIST 3)) (PRINT M))");
	}

	@Test
	void aSplicedSystemReplaysAtMacroTimeButNotAComponentItsLoadLeavesUnrun() {
		// A test file (prove-asdf's load-op only remembers it) is no part of the loaded
		// system: its forms run when a test asks, never while the program compiles.
		assertThat(expand("""
				(%begin-system "lib")
				(defvar *seen* nil)
				(setq *seen* (cons :loaded *seen*))
				(%asdf-component "lib" 0 :deferred)
				(setq *seen* (cons :deferred *seen*))
				(%asdf-component-end)
				(%asdf-component "lib" 1)
				(setq *seen* (cons :component *seen*))
				(%asdf-component-end)
				(%end-system)
				(defmacro seen () (list 'quote *seen*))
				(print (seen))
				""")).isEqualTo("""
				(%BEGIN-SYSTEM "lib")
				(DEFVAR *SEEN* NIL)
				(SETQ *SEEN* (CONS :LOADED *SEEN*))
				(%ASDF-COMPONENT "lib" 0 :DEFERRED)
				(SETQ *SEEN* (CONS :DEFERRED *SEEN*))
				(%ASDF-COMPONENT-END)
				(%ASDF-COMPONENT "lib" 1)
				(SETQ *SEEN* (CONS :COMPONENT *SEEN*))
				(%ASDF-COMPONENT-END)
				(%END-SYSTEM)
				(PRINT '(:COMPONENT :LOADED))""");
		// A computed package call in the system opens the pass by itself: the system's
		// top level runs as the compile loads it, and what it exported is there for the
		// program's own forms. One in a component the load leaves unrun activates
		// nothing.
		List<LispVal> emitted = UserMacroExpander.expand(LispReader.readAllFromString("""
				(%begin-system "sh")
				(defpackage :ume-sh-app (:use :cl))
				(in-package :ume-sh-app)
				(defun run () :run)
				(export (list (intern "RUN")))
				(%end-system)
				(print (ume-sh-app:run))
				"""));
		List<String> resolved = new am.ik.rontolisp.PackageResolver().resolveProgram(emitted)
			.stream()
			.map(LispVal::print)
			.toList();
		assertThat(resolved).contains("(PRINT (UME-SH-APP::RUN))");
		assertThat(emitted.stream().filter(form -> form.print().startsWith("(%IMAGE-PACKAGES (\"UME-SH-APP\"")).count())
			.isEqualTo(1);
		List<LispVal> deferred = LispReader.readAllFromString("""
				(%begin-system "sh")
				(%asdf-component "sh" 0 :deferred)
				(defpackage :ume-sh-test (:use :cl))
				(export (list (intern "RUN")))
				(%asdf-component-end)
				(%end-system)
				""");
		assertThat(UserMacroExpander.expand(deferred)).isSameAs(deferred);
	}

	@Test
	void macroExpandingToDefmacroIsConsumedToo() {
		// Nested backquote is unsupported, so the generated defmacro is built with
		// list/quote instead. The second shape is fiveam's def-special-environment: the
		// definitions inside an flet of the eval-when it expands to, the flet's value
		// after them -- left in place, it compiles to a call of DEFMACRO.
		assertThat(expand("""
				(defmacro def-twice () '(defmacro twice2 (x) (list '* 2 x)))
				(def-twice)
				(print (twice2 21))
				(defmacro def-thrice ()
				  '(eval-when (:compile-toplevel :load-toplevel :execute)
				     (flet () (defmacro thrice (x) (list '* 3 x)) 'thrice)))
				(def-thrice)
				(print (thrice 7))
				""")).isEqualTo("(PRINT (* 2 21))\n(PRINT (* 3 7))");
		// hu.dwim.def's (def macro ...): the definition inside a locally, the package
		// directive beside it a top-level form all the same.
		assertThat(expand("""
				(defmacro def-in-locally ()
				  '(locally (declare (optimize speed))
				     (export 'quadruple)
				     (defmacro quadruple (x) (list '* 4 x))))
				(def-in-locally)
				(print (quadruple 5))
				""")).isEqualTo("(EXPORT 'QUADRUPLE)\n(PRINT (* 4 5))");
		// The members of an expansion are top-level forms in order: the next one reaches
		// the macro, under a macrolet too. One a definition empties emits nothing.
		assertThat(expand("""
				(defmacro def-and-use () '(progn (defmacro five () 5) (print (five))))
				(def-and-use)
				(macrolet ((local () '(defmacro six () 6))) (local) (print (six)))
				(macrolet ((local () '(defmacro seven () 7))) (local))
				(print (seven))
				""")).isEqualTo("(PROGN (PRINT 5))\n(PRINT 6)\n(PRINT 7)");
		assertThat(expand("""
				(macrolet ((local () '(defsetf place set-place))) (local))
				(setf (place) 8)
				""")).contains("(SET-PLACE ").doesNotContain("DEFSETF");
	}

	@Test
	void aDefmacroBelowTheTopLevelRunsOnlyWhereAnEvaluatedFormCanNameItsMacro() {
		// The walk has the macro wherever it stands: its calls are expanded and the form
		// answers the name. What a compiled eval can name defines it when it runs, a
		// function of the code around it.
		String definition = "(defun define (n) (defmacro nested (x) (list '* n x))) (print (nested 5))";
		assertThatThrownBy(() -> expand(definition)).hasMessageContaining("N is unbound");
		String closed = "(defun define () (defmacro nested (x) (list '* 3 x))) (print (nested 5))";
		assertThat(expand(closed)).isEqualTo("(DEFUN DEFINE NIL 'NESTED)\n(PRINT (* 3 5))");
		assertThat(expand(closed + "(eval '(other 1))")).startsWith("(DEFUN DEFINE NIL 'NESTED)\n(PRINT (* 3 5))");
		assertThat(expand(closed + "(eval (list 'nested 1))")).startsWith(
				"(DEFUN DEFINE NIL (PROGN (%SET-MACRO-FUNCTION 'NESTED #'(LAMBDA (%EVAL-USER-FORM %EVAL-USER-ENV)");
		// A define-modify-macro is the defmacro it expands to.
		String modify = "(defun define () (define-modify-macro nested (x) +)) (setq v 1) (nested v 5)";
		assertThat(expand(modify)).isEqualTo("(DEFUN DEFINE NIL 'NESTED)\n(SETQ V 1)\n(SETF V (+ V 5))");
		assertThat(expand(modify + "(eval (list 'nested 1))")).startsWith(
				"(DEFUN DEFINE NIL (PROGN (%SET-MACRO-FUNCTION 'NESTED #'(LAMBDA (%EVAL-USER-FORM %EVAL-USER-ENV)");
		// Binding forms holding nothing else at top level are consumed with it, a
		// compiler macro's too where it is all a program defines.
		String scoped = "(macrolet ((five () 5)) (flet ((h (x) (list '* (five) x))) (defmacro nested (x) (h x))))"
				+ " (print (nested 2))";
		assertThat(expand(scoped)).isEqualTo("(PRINT (* 5 2))");
		assertThat(expand(scoped + "(eval (list 'nested 1))"))
			.startsWith("(FLET ((H (X) (LIST '* 5 X))) (PROGN (%SET-MACRO-FUNCTION 'NESTED #'(LAMBDA (");
		assertThat(expand("(flet ((h (x) (list 'list x))) (define-compiler-macro f (x) (h x))) (print (f 1))"))
			.isEqualTo("(PRINT (LIST 1))");
		// A name the running program binds hides a constant bound further out, from a
		// type's expander too, whose type the compilers then do not know.
		for (String binder : List.of("(defun f (n) %s)", "(defmethod f :after ((n integer)) %s)",
				"(defgeneric f (m) (:method (n) %s))", "(flet ((f (n) %s)) 1)", "(labels ((f (&key n) %s)) 1)",
				"(dolist (n '(5)) %s)", "(do ((n 5 (1+ n))) (nil) %s)", "(loop for (m n) in '((4 5)) do %s)",
				"(multiple-value-bind (m n) (f) %s)", "(handler-case (f) (error (n) %s))",
				"(with-output-to-string (n) %s)")) {
			String around = "(let ((n 3)) " + binder + ")";
			assertThatThrownBy(() -> expand(around.formatted("(defmacro nested (x) (list '* n x))") + "(nested 5)"),
					"%s", binder)
				.hasMessageContaining("N is unbound");
			assertThat(expand(around.formatted("(deftype upto () (list 'integer 0 n))"))).as(binder)
				.doesNotContain("'(INTEGER 0 ");
		}
		assertThat(expand("(let ((n 3)) (dolist (m (list n)) (deftype upto () (list 'integer 0 n))))"))
			.endsWith("(DEFTYPE UPTO NIL '(INTEGER 0 3))");
		// So does a store of the variable, whatever form makes it; a quoted one is none.
		String assigned = "(defmacro store (place) `(setq ,place 4)) (let ((m 1) (n 3)) (defmacro nested (x) (list '* n x)) %s)"
				+ " (nested 5)";
		for (String store : List.of("(setq n 4)", "(incf n)", "(rotatef m n)", "(multiple-value-setq (m n) (f))",
				"(symbol-macrolet ((s n)) (setq s 4))", "(symbol-macrolet ((s n)) (push m s))", "(list (store n))",
				"(macrolet ((local () '(setq n 4))) (local))")) {
			assertThatThrownBy(() -> expand(assigned.formatted(store)), "%s", store)
				.hasMessageContaining("N is unbound");
		}
		assertThat(expand(assigned.formatted("(list '(incf n) '(store n) (store m))"))).endsWith("(* 3 5)");
		// So is one that holds an object no literal spells, bare and over arguments.
		for (String around : List.of("%s", "(let () %s)")) {
			assertThat(expand(around.formatted("(deftype has (&optional (n 3)) (list 'member n #'car))")
					+ around.formatted("(deftype one () (list 'member #'car))")
					+ "(print (list (typep 3 'has) (typep 4 '(has 4)) (typep 5 'one)))"))
				.as(around)
				.doesNotContain("#<");
		}
		// A clause of a typecase is no compound specifier, where its type may be one.
		assertThat(expand("(deftype has (&optional (n 3)) (list 'integer 0 n))"
				+ "(defun f (x) (etypecase x ((has 4) 1) (has (print x))))"))
			.containsOnlyOnce("%DEFTYPE-INSTANCE")
			.endsWith("(DECLAIM (%DEFTYPE-INSTANCE '(CL-USER::HAS 4) '(CL-USER::INTEGER 0 4)))");
		// One a macro of the program built is defined where the walk meets it, over the
		// definition the program had; one it only moved keeps the let around it.
		assertThat(expand("""
				(defmacro built () 1)
				(defmacro define-built (value) `(defmacro built () ,value))
				(defmacro moved (form) `(progn (print :moved) ,(copy-tree form)))
				(when t (define-built 2))
				(let ((n 3)) (print n) (moved (defmacro closed () n)))
				(print (list (built) (closed)))
				""")).isEqualTo("""
				(WHEN T 'BUILT)
				(LET ((N 3)) (PRINT N) (PROGN (PRINT :MOVED) 'CLOSED))
				(PRINT (LIST 2 3))""");
	}

	@Test
	void setfMacroFunctionIsAMacroDefinitionWhereverATopLevelFormLeavesIt() {
		// Consumed like a defmacro: bare, among the members of a progn a macro built
		// (log4cl's forward-macro, what is left of it stays), and closing over a let. A
		// program with no defmacro activates the pass for it, however deep it sits.
		assertThat(expand("""
				(defun twice-form (form) (list '* 2 (second form)))
				(setf (macro-function 'fn-twice) (lambda (form env) (declare (ignore env)) (twice-form form)))
				(print (fn-twice 1))
				(let ((n 3))
				  (setf (macro-function 'closed) (lambda (form env) (declare (ignore form env)) n)))
				(print (closed))
				""")).isEqualTo("(DEFUN TWICE-FORM (FORM) (LIST '* 2 (SECOND FORM)))\n(PRINT (* 2 1))\n(PRINT 3)");
		assertThat(expand("""
				(defmacro forward (name from)
				  `(progn (print :kept)
				          (setf (macro-function ',name) (lambda (&rest args) (apply (macro-function ',from) args)))))
				(defmacro target (x) `(list :target ,x))
				(forward fwd target)
				(setf (macro-function 'fwd2) (macro-function 'fwd) pair 1)
				(print (fwd2 1))
				""")).isEqualTo("(PROGN (PRINT :KEPT))\n(PROGN (SETF PAIR 1))\n(PRINT (LIST :TARGET 1))");
		// Anywhere else the program runs it, its subforms walked with the code around
		// them.
		assertThat(expand("""
				(defmacro one () 1)
				(defun install (f) (setf (macro-function f) (lambda (form env) (one))))
				(let ((n 2)) (setf (macro-function 'mixed) (lambda (form env) n)) (print n))
				""")).contains("(DEFUN INSTALL (F) (SETF (MACRO-FUNCTION F) (LAMBDA (FORM ENV) 1)))")
			.contains("(LET ((N 2)) (SETF (MACRO-FUNCTION 'MIXED) (LAMBDA (FORM ENV) N)) (PRINT N))")
			.contains("(%MACRO-FN SYMBOL '(CL-USER::ONE))");
	}

	@Test
	void setfMacroFunctionTheCompilePathCannotCarryOutIsAnError() {
		// A value form the macro-time evaluator cannot run is named, not skipped: every
		// call site of the macro would otherwise compile to an undefined function.
		assertThatThrownBy(() -> expand("(setf (macro-function 'broken) (no-such-function-here))"))
			.hasMessageContaining("(SETF (MACRO-FUNCTION 'BROKEN) (NO-SUCH-FUNCTION-HERE))")
			.hasMessageContaining("NO-SUCH-FUNCTION-HERE");
		assertThatThrownBy(() -> expand("(setf (macro-function 'broken) 42)"))
			.hasMessageContaining("(SETF (MACRO-FUNCTION 'BROKEN) 42)");
	}

	@Test
	void macroArgumentErrorsSurfaceAtCompileTime() {
		assertThatThrownBy(() -> expand("""
				(defmacro m (a b) `(+ ,a ,b))
				(print (m 1))
				""")).isInstanceOf(LispEvalException.class).hasMessageContaining("expects 2 arguments");
		// A destructuring lambda list refuses a surplus argument the same way.
		assertThatThrownBy(() -> expand("""
				(defmacro m (a &optional b) `(+ ,a ,b))
				(print (m 1 2 3))
				""")).hasMessageContaining("Function expects at most 2 arguments, got 3");
	}

	@Test
	void defstructNamesAreNotMistakenForMacroCallsButSlotDefaultsExpand() {
		// The struct name and slot names stay verbatim even when a user macro shares
		// their name; a slot default is an expression and is expanded, and so are the
		// ones the options hold and a printer's body.
		assertThat(expand("""
				(defmacro pt () '(f))
				(defmacro x (v) `(g ,v))
				(defstruct pt (x 1) (y (x 2)))
				(defstruct x x)
				(defstruct (pq (:include x (x (x 3))) (:constructor mk (x &optional (y (x 4))))
				               (:print-function (lambda (x s d) (x 5)))) y)
				""")).isEqualTo("""
				(DEFSTRUCT PT (X 1) (Y (G 2)))
				(DEFSTRUCT X X)
				(DEFSTRUCT (PQ (:INCLUDE X (X (G 3))) (:CONSTRUCTOR MK (X &OPTIONAL (Y (G 4)))) \
				(:PRINT-FUNCTION (LAMBDA (X S D) (G 5)))) Y)""");
	}

	@Test
	void macroExpandingToDefstructIsKept() {
		assertThat(expand("""
				(defmacro defpair (name) (list 'defstruct name 'left 'right))
				(defpair pair)
				""")).isEqualTo("(DEFSTRUCT PAIR LEFT RIGHT)");
	}

	@Test
	void defmethodLambdaListStaysVerbatimButBodyExpands() {
		// The specializer (x (eql :br)) must not be mistaken for a call of a user
		// macro named eql/x; the body is expressions.
		assertThat(expand("""
				(defmacro x (v) `(g ,v))
				(defmethod f ((x (eql :br)) y &key (z (x 1))) (x y))
				""")).isEqualTo("(DEFMETHOD F ((X (EQL :BR)) Y &KEY (Z (G 1))) (G Y))");
	}

	@Test
	void defclassKeepsNamesAndOptionsButExpandsInitforms() {
		// The rebuilt form prints the empty superclass list as nil (same datum).
		assertThat(expand("""
				(defmacro dflt () '(h))
				(defclass c () ((s :initarg :s :initform (dflt) :accessor c-s)))
				""")).isEqualTo("(DEFCLASS C NIL ((S :INITARG :S :INITFORM (H) :ACCESSOR C-S)))");
	}

	@Test
	void macroBodyMayCallAGenericFunctionAtExpansionTime() {
		// The cl-who pattern: with-html-output's expansion-time chain calls the
		// generic convert-tag-to-string-list; the CLOS definitions register into the
		// macro-time evaluator AND stay in the program for the compilers.
		assertThat(expand("""
				(defgeneric conv (tag))
				(defmethod conv (tag) (list tag :end))
				(defmethod conv ((tag (eql :br))) (list :br-tag))
				(defmacro tag-of (tag) `(list ,@(conv tag)))
				(print (tag-of :p))
				(print (tag-of :br))
				""")).isEqualTo(
				"(DEFGENERIC CONV (TAG))\n(DEFMETHOD CONV (TAG) (LIST TAG :END))\n(DEFMETHOD CONV ((TAG (EQL :BR))) (LIST :BR-TAG))\n(PRINT (LIST :P :END))\n(PRINT (LIST :BR-TAG))");
	}

	// --- macrolet (local macros consumed at compile time) ---

	@Test
	void macroletExpandsLocalMacroCallsAndDropsTheWrapper() {
		// The pass activates on macrolet alone (no defmacro); the macrolet is dropped and
		// its body's local macro calls are expanded. A single body form is returned
		// unwrapped (no needless progn); multiple forms are wrapped in progn.
		assertThat(expand("(macrolet ((sq (x) `(* ,x ,x))) (print (sq 6)))")).isEqualTo("(PRINT (* 6 6))");
		assertThat(expand("(macrolet ((sq (x) `(* ,x ,x))) (print (sq 2)) (print (sq 3)))"))
			.isEqualTo("(PROGN (PRINT (* 2 2)) (PRINT (* 3 3)))");
	}

	@Test
	void macroletIsLexicalAndDoesNotLeakToSiblingForms() {
		// The local macro m is only active inside the macrolet body; the sibling (m 1)
		// stays an ordinary call (m resolves in the function namespace later).
		assertThat(expand("""
				(macrolet ((m (x) `(+ ,x 1))) (print (m 5)))
				(print (m 5))
				""")).isEqualTo("(PRINT (+ 5 1))\n(PRINT (M 5))");
	}

	@Test
	void macroletNestedInADefunBodyIsExpanded() {
		assertThat(expand("""
				(defun f (n) (macrolet ((dbl (x) `(* 2 ,x))) (dbl n)))
				""")).isEqualTo("(DEFUN F (N) (* 2 N))");
	}

	@Test
	void macroletMacroSeesGlobalHelperDefun() {
		assertThat(expand("""
				(defun h (n) (* n 10))
				(macrolet ((m (n) `(+ ,(h n) 1))) (print (m 4)))
				""")).isEqualTo("(DEFUN H (N) (* N 10))\n(PRINT (+ 40 1))");
	}

	// --- macroexpand / macroexpand-1 folding ---

	// The fold answers BOTH of CL's values: the expansion, and the expanded-p flag the
	// interpreter publishes through the spill channel. A literal (values ...) is what a
	// consumer's syntactic lowering recognizes, so the second value survives the
	// compilers.
	@Test
	void macroexpand1WithALiteralQuotedUserMacroCallIsFolded() {
		assertThat(expand("""
				(defmacro my-when2 (test &body body) `(if ,test (progn ,@body) nil))
				(print (macroexpand-1 '(my-when2 a b)))
				""")).isEqualTo("(PRINT (VALUES '(IF A (PROGN B) NIL) T))");
	}

	@Test
	void macroexpandFoldsBuiltinMacrosWithoutAnyDefmacro() {
		// The pass must activate on macroexpand alone (no defmacro in the program).
		assertThat(expand("(print (macroexpand-1 '(unless c x)))")).isEqualTo("(PRINT (VALUES '(IF C NIL X) T))");
		assertThat(expand("(print (macroexpand '(outer 1)))")).isEqualTo("(PRINT (VALUES '(OUTER 1) NIL))");
		// Emitted as code, what it answers for a form the compiler finds by its name is
		// that form again: the scan for restart mode reads the operators.
		assertThat(expand("""
				(defmacro walked (form) (macroexpand-1 form))
				(walked (handler-bind ((error #'h)) (f)))
				(walked (restart-bind ((r #'h :report-function #'g)) (f) (g)))
				(walked (restart-case (f) (r (x) :report "R" (h x)) (s ())))
				(walked (setf (slot-value (f) 'n) (g)))
				(walked (multiple-value-list (f)))
				(walked (multiple-value-bind (a b) (f) (declare (ignore b)) (g a)))
				(walked (nth-value 1 (f)))
				""")).isEqualTo("""
				(HANDLER-BIND ((ERROR #'H)) (F))
				(RESTART-BIND ((R #'H :REPORT-FUNCTION #'G)) (PROGN (F) (G)))
				(RESTART-CASE (F) (R (X) :REPORT "R" (H X)) (S NIL))
				(SETF (SLOT-VALUE (F) 'N) (G))
				(MULTIPLE-VALUE-LIST (F))
				(MULTIPLE-VALUE-BIND (A B) (F) (DECLARE (IGNORE B)) (G A))
				(NTH 1 (MULTIPLE-VALUE-LIST (F)))""");
	}

	@Test
	void macroexpandFoldsToAFixpoint() {
		assertThat(expand("""
				(defmacro inner (x) `(+ ,x 1))
				(defmacro outer (x) `(inner ,x))
				(print (macroexpand '(outer 41)))
				(print (macroexpand-1 '(outer 41)))
				""")).isEqualTo("(PRINT (VALUES '(+ 41 1) T))\n(PRINT (VALUES '(INNER 41) T))");
	}

	@Test
	void macroexpandOfANonMacroFormFoldsToTheFormItself() {
		// Nothing expanded, so expanded-p is nil -- the flag is decided by the expander
		// answering the SAME reference it was handed.
		assertThat(expand("(print (macroexpand-1 '(+ 1 2)))")).isEqualTo("(PRINT (VALUES '(+ 1 2) NIL))");
		assertThat(expand("(print (macroexpand-1 'x))")).isEqualTo("(PRINT (VALUES 'X NIL))");
	}

	@Test
	void macroexpandWithAComputedArgumentIsLeftAlone() {
		// Only a literal quoted argument can be folded; a computed one stays and reaches
		// the prelude identity defun, which answers the form unchanged with expanded-p
		// nil (a compiled program has no macro table left).
		assertThat(expand("(setq f '(when a b))\n(print (macroexpand-1 f))"))
			.isEqualTo("(SETQ F '(WHEN A B))\n(PRINT (MACROEXPAND-1 F))");
	}

	@Test
	void improperCallFormIsLeftVerbatimNotTruncated() {
		// An improper list is never a call form, but it can be legitimate data (a
		// loop destructuring pattern like (value . remaining)), so the walk keeps it
		// verbatim -- the compilers/evaluator still reject a genuine dotted call.
		assertThat(expand("""
				(defmacro twice (x) `(* 2 ,x))
				(print (+ 1 . 2))
				""")).isEqualTo("(PRINT (+ 1 . 2))");
	}

	@Test
	void improperQuotedDataIsLeftAlone() {
		assertThat(expand("""
				(defmacro twice (x) `(* 2 ,x))
				(print (twice (car '((a . 1)))))
				""")).isEqualTo("(PRINT (* 2 (CAR '((A . 1)))))");
	}

	// --- pure-config-setter replay (macro-time (setf (place) ...) auto-detect) ---

	@Test
	void pureConfigSetterIsReplayedSoAMacroSeesTheNewValueAtExpansionTime() {
		// The cl-who (setf (html-mode) :html5) pattern: a (defun (setf mode) ...) whose
		// body only assigns a special variable is a pure config setter, so a top-level
		// (setf (mode) :b) is replayed into the macro-time evaluator and a macro reading
		// the special at expansion time sees :b (not the defvar default :a).
		assertThat(expand("""
				(defvar *mode* :a)
				(defun (setf mode) (v) (setf *mode* v))
				(defmacro current-mode () (list 'quote *mode*))
				(setf (mode) :b)
				(print (current-mode))
				"""))
			.isEqualTo("(DEFVAR *MODE* :A)\n(DEFUN (SETF MODE) (V) (SETF *MODE* V))\n(SETF (MODE) :B)\n(PRINT ':B)");
	}

	@Test
	void configSetterUsingEcaseOverSpecialsIsReplayed() {
		// cl-who's real (setf html-mode) writer dispatches with ecase and assigns several
		// specials per branch; the purity walk must accept that shape.
		assertThat(expand("""
				(defvar *mode* :a)
				(defvar *end* " />")
				(defun (setf mode) (m)
				  (ecase m
				    ((:sgml) (setf *mode* :sgml *end* ">"))
				    ((:xml) (setf *mode* :xml *end* " />"))))
				(defmacro current-end () *end*)
				(setf (mode) :sgml)
				(print (current-end))
				""")).endsWith("(PRINT \">\")");
	}

	@Test
	void impureSetterWithIoIsNotReplayed() {
		// The writer performs I/O (print), so it is NOT a pure config setter: the setf is
		// left for runtime only and the expansion-time read still sees the defvar
		// default.
		assertThat(expand("""
				(defvar *mode* :a)
				(defun (setf mode) (v) (print v) (setf *mode* v))
				(defmacro current-mode () (list 'quote *mode*))
				(setf (mode) :b)
				(print (current-mode))
				""")).endsWith("(PRINT ':A)");
	}

	@Test
	void impureSetfValueIsNotReplayed() {
		// Even with a pure writer, a top-level setf whose VALUE has a side effect is not
		// replayed -- replaying evaluates the value and would double-run the effect.
		assertThat(expand("""
				(defvar *mode* :a)
				(defun (setf mode) (v) (setf *mode* v))
				(defmacro current-mode () (list 'quote *mode*))
				(setf (mode) (progn (print 'x) :b))
				(print (current-mode))
				""")).endsWith("(PRINT ':A)");
	}

	@Test
	void setterMutatingANonSpecialDataStructureIsNotReplayed() {
		// A writer that mutates a data structure (rplaca) rather than a special/global
		// variable is impure config-wise and is not replayed.
		assertThat(expand("""
				(defvar *cell* (list 1))
				(defun (setf head) (v) (rplaca *cell* v))
				(defmacro current-head () (list 'quote (car *cell*)))
				(setf (head) 9)
				(print (current-head))
				""")).endsWith("(PRINT '1)");
	}

	@Test
	void setfOfAnUndefinedWriterIsNotReplayed() {
		// No (defun (setf foo) ...) writer exists: nothing to judge, so no replay (and
		// the
		// setf survives for the compilers/interpreter to reject or handle).
		assertThat(expand("""
				(defmacro m (x) `(+ ,x 1))
				(setf (foo) 3)
				(print (m 1))
				""")).isEqualTo("(SETF (FOO) 3)\n(PRINT (+ 1 1))");
	}

	// --- lazy macro-time globals (defvar value expressions run only if read) ---

	@Test
	void defvarValueExpressionIsNotEvaluatedWhenNoMacroReadsIt() {
		// The init form of *TABLE* would set *WITNESS*; nothing reads *TABLE* at
		// expansion time, so the init never runs and the macro sees *WITNESS* untouched.
		// This is the whole compile-time win: a library's load-time table building stays
		// in the compiled program instead of also running in the macro-time interpreter.
		assertThat(expand("""
				(defvar *witness* :untouched)
				(defvar *table* (progn (setq *witness* :init-ran) 42))
				(defmacro witness () (list 'quote *witness*))
				(print (witness))
				""")).endsWith("(PRINT ':UNTOUCHED)");
	}

	@Test
	void defvarValueExpressionIsEvaluatedWhenAMacroReadsIt() {
		// The converse, and the reason the registration cannot simply be skipped: a macro
		// body reading the global at expansion time still gets the computed value.
		assertThat(expand("""
				(defvar *n* (+ 40 2))
				(defmacro n () *n*)
				(print (n))
				""")).endsWith("(PRINT 42)");
	}

	@Test
	void forcingOneMacroTimeGlobalForcesTheOnesItsValueReads() {
		// A pending value expression that reads another pending global forces it in turn.
		assertThat(expand("""
				(defvar *a* 6)
				(defvar *b* (* *a* 7))
				(defmacro b () *b*)
				(print (b))
				""")).endsWith("(PRINT 42)");
	}

	@Test
	void aSecondDefvarDoesNotReplaceAPendingValueExpression() {
		// defvar is idempotent whether or not the first value expression has been forced
		// yet -- a pending registration counts as bound.
		assertThat(expand("""
				(defvar *x* 1)
				(defvar *x* 2)
				(defmacro x () *x*)
				(print (x))
				""")).endsWith("(PRINT 1)");
	}

	@Test
	void defparameterReplacesAPendingValueExpression() {
		// defparameter always (re)assigns, so its expression supersedes the pending one.
		assertThat(expand("""
				(defvar *x* 1)
				(defparameter *x* 2)
				(defmacro x () *x*)
				(print (x))
				""")).endsWith("(PRINT 2)");
	}

	@Test
	void readEvalMarkerForcesAMacroTimeGlobal() {
		// The #. channel is the second reader of macro-time globals (cl-ppcre's
		// (declare #.*standard-optimize-settings*)), and it forces like a macro body.
		String expanded = UserMacroExpander.expand(LispReader.readAllWithReadEvalMarkers("""
				(defvar *settings* '(speed 3))
				(defmacro m (x) x)
				(print (m '#.*settings*))
				""", am.ik.rontolisp.reader.Features.JVM))
			.stream()
			.map(LispVal::print)
			.collect(Collectors.joining("\n"));
		assertThat(expanded).endsWith("(PRINT '(SPEED 3))");
	}

	@Test
	void aValueExpressionThatCannotEvaluateLeavesTheNameUnbound() {
		// The error contract is unchanged, only relocated: the expression is reported and
		// skipped, and the reading macro sees an unbound variable.
		assertThatThrownBy(() -> expand("""
				(defvar *broken* (no-such-function-here))
				(defmacro use () *broken*)
				(print (use))
				""")).hasMessageContaining("*BROKEN*").hasMessageContaining("unbound");
	}

	@Test
	void aValueExpressionThatCannotEvaluateIsHarmlessWhenNoMacroReadsIt() {
		// ... and a program that never reads it compiles cleanly, where the eager
		// registration used to warn about every such definition.
		assertThat(expand("""
				(defvar *broken* (no-such-function-here))
				(defmacro m (x) `(+ ,x 1))
				(print (m 1))
				""")).endsWith("(PRINT (+ 1 1))");
	}

}
