package am.ik.rontolisp;

import java.util.Map;

/**
 * Programs whose ONLY package operation is one of {@code delete-package}, {@code shadow},
 * {@code shadowing-import} or {@code unintern} (and one program of the package-error
 * checks on a run-time package). The prelude defuns behind them reach helpers -- the
 * {@code %baked-packages%} table, the {@code string<} the runtime
 * {@code list-all-packages} lowering sorts with -- that used to arrive only with some
 * OTHER package operation, so each program is compiled on its own. A designator naming no
 * package signals the same {@code package-error} everywhere. Shared by the backend
 * suites, so every backend is held to one expected text; the {@code ci-spec.yaml}
 * standalone {@code lone-*} cases pin the same programs on the native binary.
 */
public final class LonePackageOperationFixture {

	private LonePackageOperationFixture() {
	}

	/** Each program, mapped to the output it prints on every backend. */
	public static final Map<String, String> PROGRAMS = Map.of("""
			(print (handler-case (delete-package "CI-LONE-NOPE")
			         (package-error (c) (list (package-error-package c) (princ-to-string c)))))
			(print (if (member :cl (list-all-packages)) t nil))
			""", """
			(:CI-LONE-NOPE "DELETE-PACKAGE: no such package: CI-LONE-NOPE")
			T""", """
			(print (shadow 'ci-lone-foo))
			(print (handler-case (shadow 'ci-lone-foo "CI-LONE-NOPE")
			         (package-error (c) (list (package-error-package c) (princ-to-string c)))))
			""", """
			T
			(:CI-LONE-NOPE "SHADOW: no such package: CI-LONE-NOPE")""", """
			(print (shadowing-import 'ci-lone-foo))
			(print (handler-case (shadowing-import 'ci-lone-foo "CI-LONE-NOPE")
			         (package-error (c) (list (package-error-package c) (princ-to-string c)))))
			""", """
			T
			(:CI-LONE-NOPE "SHADOWING-IMPORT: no such package: CI-LONE-NOPE")""", """
			(print (unintern 'car))
			(print (handler-case (unintern 'car "CI-LONE-NOPE")
			         (package-error (c) (list (package-error-package c) (princ-to-string c)))))
			""", """
			NIL
			(:CI-LONE-NOPE "UNINTERN: no such package: CI-LONE-NOPE")""", """
			(defun perr (thunk) (handler-case (funcall thunk) (package-error () :perr)))
			(print (perr (lambda () (unexport 'ci-chk-a (make-package "CI-CHK-X" :use nil)))))
			(print (perr (lambda () (export 'ci-chk-a (make-package "CI-CHK-Y" :use nil)))))
			(make-package "CI-CHK-T1" :use nil)
			(make-package "CI-CHK-T2" :use '("CI-CHK-T1"))
			(export (intern "X" "CI-CHK-T2") "CI-CHK-T2")
			(print (perr (lambda () (export (intern "X" "CI-CHK-T1") "CI-CHK-T1"))))
			(print (perr (lambda () (export (intern "Y" "CI-CHK-T1") "CI-CHK-T1"))))
			(print (perr (lambda () (unexport (intern "Y" "CI-CHK-T1") "CI-CHK-T1"))))
			(let* ((g1 (make-package "CI-CHK-G1" :use nil))
			       (g2 (make-package "CI-CHK-G2" :use nil))
			       (h (make-package "CI-CHK-H" :use (list g1 g2))))
			  (shadow "FOO" h)
			  (export (intern "FOO" g1) g1)
			  (export (intern "FOO" g2) g2)
			  (print (perr (lambda () (unintern (find-symbol "FOO" h) h))))
			  (print (perr (lambda () (unintern (intern "BAR" h) h)))))
			(defpackage "CI-CHK-A" (:use) (:export "FOO"))
			(defpackage "CI-CHK-B" (:use "CI-CHK-A") (:export "BAR"))
			(print (perr (lambda () (export 'ci-chk-b::bar "CI-CHK-A"))))
			(print (perr (lambda () (export 'ci-chk-a::foo "CI-CHK-B"))))
			(print (perr (lambda () (unexport 'ci-chk-b::bar "CI-CHK-B"))))
			""", """
			:PERR
			:PERR
			:PERR
			T
			T
			:PERR
			T
			:PERR
			T
			T""",
			"""
					(defvar *bad* nil)
					(with-package-iterator (next (list (find-package "COMMON-LISP-USER")) :internal :external :inherited)
					  (loop (multiple-value-bind (more sym access pkg) (next)
					          (unless more (return))
					          (multiple-value-bind (sym2 access2) (find-symbol (symbol-name sym) pkg)
					            (unless (and (eq sym sym2) (eq access access2)) (push sym *bad*))))))
					(print *bad*)
					(print (handler-case (eval '(with-package-iterator (x "COMMON-LISP-USER") 1)) (program-error () :perr)))
					(print (handler-case (eval '(with-package-iterator (x "COMMON-LISP-USER" :bogus) 1)) (program-error () :perr)))
					""",
			"""
					NIL
					:PERR
					:PERR""");

}
