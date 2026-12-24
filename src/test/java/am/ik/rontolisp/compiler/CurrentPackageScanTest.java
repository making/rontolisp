package am.ik.rontolisp.compiler;

import java.util.List;
import java.util.Set;

import am.ik.rontolisp.CurrentPackages;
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
		assertThat(named).isEqualTo(new CurrentPackages(Set.of("APP", "KEYWORD", "LIB", "A", "B"), false, false));
		for (String source : List.of("(setq *package* (f))", "(let ((*package* (find-package x))) (f))",
				"(let (*package*) (f))", "(defun f (*package*) (g))", "(lambda (&key ((:p *package*) (f))) (g))",
				"(flet ((f (*package*) (g))) (f (h)))", "(multiple-value-bind (a *package*) (f) (g))",
				"(multiple-value-setq (a *package*) (f))", "(destructuring-bind (a . *package*) (f) (g))",
				"(do ((*package* (f) (g))) (t))", "(dolist (*package* l) (f))", "(loop for *package* in l do (f))",
				"(loop for (a *package*) in l do (f))", "(handler-case (f) (error (*package*) (g)))",
				"(progv '(*package*) l (f))", "(set '*package* x)", "(setf (symbol-value '*package*) x)",
				"(setf (values a *package*) (f))", "(setf (the t *package*) (f))", "(rotatef a *package*)",
				"(shiftf *package* (f))", "(push x *package*)", "(pop *package*)", "(defparameter *package* (f))",
				"(symbol-macrolet ((p *package*)) (setq p (f)))", "(define-symbol-macro p *package*)",
				"(print *package*) (eval x)")) {
			assertThat(scan(source).any()).as(source).isTrue();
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

	private static CurrentPackages scan(String program) {
		return CurrentPackageScan.of(LispReader.readAllFromString(program));
	}

}
