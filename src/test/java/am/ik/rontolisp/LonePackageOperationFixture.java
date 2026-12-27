package am.ik.rontolisp;

import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Programs whose ONLY package operation is one of {@code delete-package}, {@code shadow},
 * {@code shadowing-import} or {@code unintern}, one that walks, asks about and changes a
 * package that does not exist, or {@code KEYWORD}, and three over run-time packages: the
 * checks and the answers of the operators, {@code KEYWORD}, a package itself, one that is
 * gone and top-level directives among their operands; the iterator; and the member table
 * with what a package inherits from {@code cl}, a {@code defpackage} package and another
 * run-time one ({@code NIL} among the names), looked up and printed. Then the programs
 * that print by the current package: two that stay in a {@code cl-user} they widen, which
 * prints what it has come to read bare; and two in packages of their own with no printer
 * control, named in the program and computed ones. The prelude defuns behind them reach
 * helpers -- the {@code %baked-packages%} table, the {@code string<} the runtime
 * {@code list-all-packages} lowering sorts with -- that used to arrive only with some
 * OTHER package operation, so each program is compiled on its own. A designator naming no
 * package signals the same {@code package-error} everywhere, and an operand of the wrong
 * type or a dotted list the same {@code type-error}. Shared by the backend suites, so
 * every backend is held to one expected text; the {@code ci-spec.yaml} standalone
 * {@code lone-*} cases pin the same programs on the native binary.
 */
public final class LonePackageOperationFixture {

	private LonePackageOperationFixture() {
	}

	private static final Map<String, String> OPERATIONS = Map.of("""
			(print (handler-case (delete-package "CI-LONE-NOPE")
			         (package-error (c) (list (package-error-package c) (princ-to-string c)))))
			(print (if (member :cl (list-all-packages)) t nil))
			""", """
			("CI-LONE-NOPE" "DELETE-PACKAGE: no such package: CI-LONE-NOPE")
			T""", """
			(print (list (shadow 'ci-lone-foo) (shadow 'ci-lone-foo :keyword)))
			(print (handler-case (shadow 'ci-lone-foo "CI-LONE-NOPE")
			         (package-error (c) (list (package-error-package c) (princ-to-string c)))))
			(dolist (names '(42 ("A" 42) ("A" . "B")))
			  (print (handler-case (shadow names) (type-error (c) (type-error-datum c)))))
			""", """
			(T T)
			("CI-LONE-NOPE" "SHADOW: no such package: CI-LONE-NOPE")
			42
			42
			"B\"""", """
			(print (list (shadowing-import 'ci-lone-foo) (shadowing-import 'ci-lone-foo :keyword)))
			(print (handler-case (shadowing-import 'ci-lone-foo "CI-LONE-NOPE")
			         (package-error (c) (list (package-error-package c) (princ-to-string c)))))
			(dolist (symbols '(42 (ci-lone-foo . "B")))
			  (print (handler-case (shadowing-import symbols) (type-error (c) (type-error-datum c)))))
			""", """
			(T T)
			("CI-LONE-NOPE" "SHADOWING-IMPORT: no such package: CI-LONE-NOPE")
			42
			"B\"""", """
			(print (list (unintern 'car) (unintern :ci-lone-foo :keyword) (unintern 'car :keyword)))
			(print (handler-case (unintern 'car "CI-LONE-NOPE")
			         (package-error (c) (list (package-error-package c) (princ-to-string c)))))
			(dolist (symbol '(42 "CAR" (car)))
			  (print (handler-case (unintern symbol "CI-LONE-NOPE") (type-error (c) (type-error-datum c)))))
			""", """
			(NIL T NIL)
			("CI-LONE-NOPE" "UNINTERN: no such package: CI-LONE-NOPE")
			42
			"CAR"
			(CAR)""", """
			(defvar *nope* "ci-lone-nope")
			(defvar *key* :keyword)
			(defmacro ci-perr (form)
			  `(print (handler-case ,form
			            (package-error (c) (list (package-error-package c) (princ-to-string c))))))
			(ci-perr (do-symbols (s "CI-LONE-NOPE") s))
			(ci-perr (do-external-symbols (s *nope*) s))
			(ci-perr (loop for s being the symbols of :ci-lone-nope collect s))
			(ci-perr (loop for s being the present-symbols of *nope* collect s))
			(ci-perr (with-package-iterator (next (list :cl *nope*) :external) (next)))
			(ci-perr (apropos-list "CAR" *nope*))
			(ci-perr (package-use-list "CI-LONE-NOPE"))
			(ci-perr (package-used-by-list *nope*))
			(ci-perr (package-name *nope*))
			(ci-perr (package-shadowing-symbols *nope*))
			(ci-perr (export 'ci-lone-a "CI-LONE-NOPE"))
			(ci-perr (unexport nil *nope*))
			(ci-perr (import '(ci-lone-a) :ci-lone-nope))
			(ci-perr (use-package (list :cl *nope*)))
			(ci-perr (unuse-package "CI-LONE-NOPE" *nope*))
			(ci-perr (funcall #'import 'ci-lone-a nil))
			(ci-perr (eval '(use-package "CI-LONE-NOPE")))
			(ci-perr (use-package :cl *key*))
			(defmacro ci-terr (form)
			  `(print (handler-case ,form
			            (type-error (c) (list (type-error-datum c) (type-error-expected-type c))))))
			(ci-terr (export 42 *nope*))
			(ci-terr (unexport '(ci-lone-a . ci-lone-b)))
			(ci-terr (import (cons 'ci-lone-a 42) *key*))
			(ci-terr (funcall #'import 42))
			(ci-terr (use-package 42))
			(ci-terr (use-package '(:cl . :keyword) *key*))
			(ci-terr (unuse-package '(:cl . :keyword)))
			(ci-terr (eval '(in-package 42)))
			(print (list (export 'ci-lone-a :cl-user) (use-package '(:cl) *package*) (use-package :cl-user *package*)
			             (export :ci-lone-b *key*) (import 'ci-lone-c *key*) (unuse-package :cl *key*)))
			""", """
			("CI-LONE-NOPE" "DO-SYMBOLS: no such package: CI-LONE-NOPE")
			("ci-lone-nope" "DO-EXTERNAL-SYMBOLS: no such package: ci-lone-nope")
			(:CI-LONE-NOPE "LOOP: no such package: CI-LONE-NOPE")
			("ci-lone-nope" "WITH-PACKAGE-ITERATOR: no such package: ci-lone-nope")
			("ci-lone-nope" "WITH-PACKAGE-ITERATOR: no such package: ci-lone-nope")
			("ci-lone-nope" "APROPOS-LIST: no such package: ci-lone-nope")
			("CI-LONE-NOPE" "PACKAGE-USE-LIST: no such package: CI-LONE-NOPE")
			("ci-lone-nope" "PACKAGE-USED-BY-LIST: no such package: ci-lone-nope")
			("ci-lone-nope" "PACKAGE-NAME: no such package: ci-lone-nope")
			("ci-lone-nope" "PACKAGE-SHADOWING-SYMBOLS: no such package: ci-lone-nope")
			("CI-LONE-NOPE" "EXPORT: no such package: CI-LONE-NOPE")
			("ci-lone-nope" "UNEXPORT: no such package: ci-lone-nope")
			(:CI-LONE-NOPE "IMPORT: no such package: CI-LONE-NOPE")
			("ci-lone-nope" "USE-PACKAGE: no such package: ci-lone-nope")
			("ci-lone-nope" "UNUSE-PACKAGE: no such package: ci-lone-nope")
			(NIL "IMPORT: no such package: NIL")
			("CI-LONE-NOPE" "USE-PACKAGE: no such package: CI-LONE-NOPE")
			(:KEYWORD "USE-PACKAGE: KEYWORD cannot use a package")
			(42 SYMBOL)
			(CI-LONE-B LIST)
			(42 LIST)
			(42 SYMBOL)
			(42 (OR STRING SYMBOL CHARACTER))
			(:KEYWORD LIST)
			(:KEYWORD LIST)
			(42 (OR STRING SYMBOL CHARACTER))
			(T T T T T T)""",
			"""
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
					(print (perr (lambda () (import 'ci-chk-a "CI-CHK-NOPE"))))
					(print (perr (lambda () (use-package '("CI-CHK-T2" "CI-CHK-NOPE") "CI-CHK-T1"))))
					(print (perr (lambda () (use-package "CI-CHK-NOPE" "CI-CHK-B"))))
					(print (perr (lambda () (unuse-package "CI-CHK-NOPE" "CI-CHK-T2"))))
					(print (list (use-package "COMMON-LISP" "CI-CHK-T2") (package-use-list "CI-CHK-T1") (package-use-list "CI-CHK-T2")))
					(print (list (unuse-package "COMMON-LISP" "CI-CHK-T2") (package-use-list "CI-CHK-T2")))
					(print (list (export 'ci-chk-a) (use-package "CI-CHK-T1")))
					(dolist (thunk (list (lambda () (make-package "CI-CHK-Z" :use '("CI-CHK-T1" "CI-CHK-NOPE")))
					                     (lambda () (rename-package "CI-CHK-NOPE" "CI-CHK-Z"))
					                     (lambda () (package-nicknames :ci-chk-nope))))
					  (print (handler-case (funcall thunk)
					           (package-error (c) (list (package-error-package c) (princ-to-string c))))))
					(print (find-package "CI-CHK-Z"))
					(defvar *k* :keyword)
					(make-package "CI-CHK-Q" :use nil)
					(print (list (export :ci-chk-k1 *k*) (unexport :ci-chk-k1 *k*) (import 'ci-chk-k2 *k*) (shadow "CI-CHK-K3" *k*)
					             (shadowing-import 'ci-chk-k4 *k*) (unintern :ci-chk-k1 *k*) (unintern 'ci-chk-k5 *k*) (unuse-package :cl *k*)
					             (use-package *k* "CI-CHK-Q") (unuse-package *k* "CI-CHK-Q")))
					(print (list (perr (lambda () (export 'ci-chk-k6 *k*))) (perr (lambda () (use-package :cl *k*)))))
					(let* ((c (make-package "CI-CHK-C" :use nil)) (d (make-package "CI-CHK-D" :use nil))
					       (s (intern "S" c)) (u (intern "U" c)) (acc nil))
					  (import s d)
					  (delete-package c)
					  (print (list (import u d) (shadowing-import u d) (eq (find-symbol "S" d) s) (eq (find-symbol "U" d) u)
					               (export s d) (unintern s d) (use-package d d) (eq (intern "U" d) u)))
					  (do-symbols (x d) (push x acc))
					  (print (equal acc (list u)))
					  (print (let ((*package* d))
					           (delete-package d)
					           (list (perr (lambda () (shadow "X"))) (perr (lambda () (intern "X")))))))
					(make-package "CI-CHK-U" :use nil)
					(use-package :cl "CI-CHK-U")
					(import '(ci-chk-l1 ci-chk-l2) "CI-CHK-U")
					(shadowing-import 'ci-chk-l3 "CI-CHK-U")
					(export 'ci-chk-l1 "CI-CHK-U")
					(use-package "CI-CHK-U")
					(unuse-package "CI-CHK-U")
					(print (mapcar (lambda (operator)
					                 (mapcar (lambda (operand)
					                           (handler-case (funcall operator operand "CI-CHK-U") (type-error (c) (type-error-datum c))))
					                         '(42 (:cl . "B"))))
					               (list #'export #'unexport #'import #'shadow #'shadowing-import #'use-package #'unuse-package #'unintern)))
					(print (handler-case (eval '(defpackage 42)) (type-error (c) (type-error-datum c))))
					(print (mapcar (lambda (n) (multiple-value-list (find-symbol n "CI-CHK-U")))
					               '("CI-CHK-L1" "CI-CHK-L2" "CI-CHK-L3" "CAR")))
					""",
			"""
					:PERR
					:PERR
					:PERR
					T
					T
					:PERR
					T
					:PERR
					T
					T
					:PERR
					:PERR
					:PERR
					:PERR
					(T NIL (:CI-CHK-T1 :CL))
					(T (:CI-CHK-T1))
					(T T)
					("CI-CHK-NOPE" "MAKE-PACKAGE: no such package: CI-CHK-NOPE")
					("CI-CHK-NOPE" "RENAME-PACKAGE: no such package: CI-CHK-NOPE")
					(:CI-CHK-NOPE "PACKAGE-NICKNAMES: no such package: CI-CHK-NOPE")
					NIL
					(T T T T T T NIL T T T)
					(:PERR :PERR)
					(T T T T T T T T)
					T
					(:PERR :PERR)
					((42 "B") (42 "B") (42 "B") (42 "B") (42 "B") (42 "B") (42 "B") (42 (:CL . "B")))
					42
					((CI-CHK-L1 :EXTERNAL) (CI-CHK-L2 :INTERNAL) (CI-CHK-L3 :INTERNAL) (CAR :INHERITED))""",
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
					:PERR""",
			"""
					(defpackage :ci-mt-src (:use) (:export #:out) (:intern #:hidden))
					(let ((p (make-package "CI-MT1" :use nil)))
					  (print (multiple-value-list (find-symbol "FOO" p)))
					  (print (multiple-value-list (intern "FOO" p)))
					  (print (multiple-value-list (intern "FOO" p)))
					  (print (eq (intern "FOO" p) (find-symbol "FOO" p)))
					  (print (symbol-package (find-symbol "FOO" p)))
					  (print (export (intern "FOO" p) p))
					  (print (multiple-value-list (find-symbol "FOO" p)))
					  (let ((c (make-package "CI-MT2" :use '(:cl :ci-mt-src "CI-MT1"))))
					    (dolist (n '("CAR" "NIL" "OUT" "FOO" "HIDDEN"))
					      (print (append (multiple-value-list (find-symbol n c)) (multiple-value-list (intern n c))
					                     (multiple-value-list (find-symbol n c)))))
					    (print (list (eq (intern "NIL" c) nil) (find-symbol "NIL" p)))
					    (let ((*package* c))
					      (print (list 'car nil 'ci-mt-src:out (find-symbol "FOO" p) (find-symbol "HIDDEN" c) 'ci-mt-spelled
					                   (intern (string-upcase "ci-mt-computed") :cl-user) (intern (string-upcase "cdddr") :cl-user))))
					    (shadow '("FOO" "CAR") c)
					    (print (multiple-value-list (find-symbol "FOO" c)))
					    (print (sort (package-shadowing-symbols c) #'string<))
					    (let ((*package* c)) (print (list 'car (find-symbol "CAR" c) 'cdr)))
					    (print (unintern (find-symbol "FOO" c) c))
					    (print (multiple-value-list (find-symbol "FOO" c)))
					    (print (delete-package c)))
					  (let ((q (make-package "CI-MT3" :use nil)))
					    (print (use-package p q))
					    (print (find-symbol "FOO" q))
					    (print (unuse-package p q))
					    (print (find-symbol "FOO" q))
					    (print (shadowing-import (intern "BAR" p) q))
					    (print (multiple-value-list (find-symbol "BAR" q)))
					    (let (acc) (do-symbols (s q) (push s acc)) (print acc))
					    (intern "BAZ" q)
					    (let (acc)
					      (with-package-iterator (next q :internal :external :inherited)
					        (loop (multiple-value-bind (more sym status pkg) (next)
					                (unless more (return))
					                (push (list sym status pkg) acc))))
					      (print (sort acc #'string< :key (lambda (e) (symbol-name (car e))))))
					    (print (delete-package q)))
					  (print (delete-package p)))
					""",
			"""
					(NIL NIL)
					(CI-MT1::FOO NIL)
					(CI-MT1::FOO :INTERNAL)
					T
					:CI-MT1
					T
					(CI-MT1::FOO :EXTERNAL)
					(CAR :INHERITED CAR :INHERITED CAR :INHERITED)
					(NIL :INHERITED NIL :INHERITED NIL :INHERITED)
					(CI-MT-SRC:OUT :INHERITED CI-MT-SRC:OUT :INHERITED CI-MT-SRC:OUT :INHERITED)
					(CI-MT1::FOO :INHERITED CI-MT1::FOO :INHERITED CI-MT1::FOO :INHERITED)
					(NIL NIL CI-MT2::HIDDEN NIL CI-MT2::HIDDEN :INTERNAL)
					(T NIL)
					(CAR NIL OUT FOO HIDDEN COMMON-LISP-USER::CI-MT-SPELLED COMMON-LISP-USER::CI-MT-COMPUTED CDDDR)
					(CI-MT2::FOO :INTERNAL)
					(CI-MT2::CAR CI-MT2::FOO)
					(COMMON-LISP:CAR CAR CDR)
					T
					(CI-MT1::FOO :INHERITED)
					T
					T
					CI-MT1::FOO
					T
					NIL
					T
					(CI-MT1::BAR :INTERNAL)
					(CI-MT1::BAR)
					((CI-MT1::BAR :INTERNAL :CI-MT3) (CI-MT3::BAZ :INTERNAL :CI-MT3))
					T
					T""");

	private static final Map<String, String> PRINTERS = Map.of(
			"""
					(defpackage :ci-up-a (:use :cl) (:export #:foo #:bar #:point #:shape #:oops #:|low|))
					(defpackage :ci-up-b (:use :cl) (:export #:baz #:foo #:zap))
					(defpackage :ci-up-c (:use :cl :ci-up-b) (:export #:baz #:zap))
					(print '(ci-up-a:foo ci-up-b:baz))
					(shadowing-import 'ci-up-b::bar)
					(use-package '(:ci-up-a :ci-up-c))
					(import 'ci-up-b::quux)
					(print 'foo)
					(print (list 'foo 'bar 'ci-up-a:bar 'ci-up-a::own 'baz 'quux 'ci-up-b:foo (cons 'foo 'baz) :foo '|low| #(foo "CI-UP-A:FOO")))
					(defstruct point x y)
					(defclass shape () ((side :initarg :side)))
					(define-condition oops (error) ((why :initarg :why)))
					(print (list (make-point :x 'foo :y '#'baz) (type-of (make-condition 'oops :why 1))))
					(defmethod print-object ((x shape) stream)
					  (print-unreadable-object (x stream :type t) (prin1 (slot-value x 'side) stream)))
					(print (list (make-instance 'shape :side 'foo) (make-point :x 'ci-up-a:bar)))
					(format t "~S ~A ~S~%" 'foo 'foo (list (prin1-to-string 'foo) (write-to-string 'baz)))
					(print (handler-case (error "bad ~S" 'foo) (error (c) (princ-to-string c))))
					(print (list (symbol-package 'foo) (symbol-name 'foo) (eq (intern "FOO" :ci-up-a) 'foo) (special-operator-p 'foo)))
					(print (cons (intern "ZAP" :ci-up-b) (mapcar (lambda (name) (intern name :ci-up-a)) '("FOO" "BAR" "OWN" "low"))))
					(print (read-from-string "(foo ci-up-a:foo ci-up-a:bar ci-up-b:baz quux)"))
					;; An array of another rank keeps the qualifiers (.kb/pretty-printer.md, "One shared renderer").
					(print (make-array '(1 2) :initial-element 'foo))
					""",
			"""
					(CI-UP-A:FOO CI-UP-B:BAZ)
					FOO
					(FOO BAR CI-UP-A:BAR CI-UP-A::OWN BAZ QUUX CI-UP-B:FOO (FOO . BAZ) :FOO |low| #(FOO "CI-UP-A:FOO"))
					(#S(POINT :X FOO :Y #'BAZ) OOPS)
					(#<SHAPE FOO> #S(POINT :X CI-UP-A:BAR :Y NIL))
					FOO FOO ("FOO" "BAZ")
					"bad FOO"
					(:CI-UP-A "FOO" T NIL)
					(ZAP FOO CI-UP-A:BAR CI-UP-A::OWN |low|)
					(FOO FOO CI-UP-A:BAR BAZ QUUX)
					#2A((CI-UP-A:FOO CI-UP-A:FOO))""", """
					(defpackage :ci-up-w (:use :cl) (:export #:foo #:bar #:point))
					(defun show (x) (write x) (terpri))
					(defvar *shown* (show 'ci-up-w:foo))
					(use-package :ci-up-w)
					(defstruct point x)
					(write 'foo) (terpri)
					(write '(foo ci-up-w::own #(bar))) (terpri)
					(let ((*print-case* :downcase)) (print (list 'foo 'ci-up-w::own (make-point :x 'bar))))
					(print (write-to-string 'foo :case :capitalize))
					(princ 'foo) (terpri)
					""", """
					CI-UP-W:FOO
					FOO
					(FOO CI-UP-W::OWN #(BAR))
					(foo ci-up-w::own #S(point :x bar))
					"Foo"
					FOO""",
			"""
					(defpackage :ci-pp-lib (:use :cl) (:export #:foo #:bar #:baz #:item #:|low|) (:intern #:hid))
					(defpackage :ci-pp-mid (:use :cl :ci-pp-lib) (:export #:foo #:mine))
					(defpackage :ci-pp-app (:use :cl :ci-pp-mid) (:import-from :ci-pp-lib #:bar #:hid #:item) (:shadow #:list #:mine))
					(print '(ci-pp-lib:foo ci-pp-lib::hid early car))
					(defstruct ci-pp-user u)
					(defvar *early* 'early)
					(defun show (x) (print x))
					(in-package :ci-pp-app)
					(defstruct point x y)
					(defstruct item z)
					(defclass shape () ((side :initarg :side :reader side)))
					(defmethod print-object ((x shape) stream)
					  (print-unreadable-object (x stream :type t) (prin1 (side x) stream)))
					(print (cl:list 'own 'foo 'ci-pp-lib:foo 'bar 'ci-pp-lib::hid 'ci-pp-lib:baz 'ci-pp-lib::deep 'mine 'ci-pp-mid:mine
					                'list 'cl:list 'car nil t :key '#:gen 'cl-user::early))
					(print '('own #'foo (nested (ci-pp-lib:baz . own)) #(own ci-pp-lib::z "own" #\\a)))
					(print (cl:list (make-point :x 'own :y '(foo)) (make-item :z 'ci-pp-lib::z) (cl-user::make-ci-pp-user :u 'own)))
					(print (cl:list (make-instance 'shape :side 'bar) cl-user::*early*))
					(let ((c (cl:list 'own 'foo))) (setf (cdr (cdr c)) c) (print c))
					(let ((c (cl:list 'own 'foo))) (setf (car (cdr c)) c) (print c))
					;; An array of another rank keeps the qualifiers (.kb/pretty-printer.md, "One shared renderer").
					(print (cl:list 'own (make-array '(1 1) :initial-element 'own) 'own))
					(format t "~S ~A ~S ~S~%" 'own 'ci-pp-lib::z 'hid (cl:list (prin1-to-string 'own) (princ-to-string 'own)))
					(prin1 (cl:list 'own (symbol-name 'own) (string 'own))) (terpri)
					(princ '(own ci-pp-lib::z cl-user::early)) (terpri)
					(print '(|mixed Case| ci-pp-lib:|low| |a:b| || cl-user::|a:b| cl-user::|| cl-user::|"q|))
					(cl-user::show '(own hid ci-pp-lib:baz))
					(let ((*package* (find-package :ci-pp-lib))) (cl-user::show '(own hid ci-pp-lib:baz car cl-user::early)))
					(let ((*package* (find-package :ci-pp-mid))) (cl-user::show '(own foo ci-pp-lib:baz ci-pp-mid:mine list)))
					(print 'own)
					(in-package :cl-user)
					(show '(ci-pp-app::own ci-pp-lib:foo early ci-pp-app::list car))
					""",
			"""
					(CI-PP-LIB:FOO CI-PP-LIB::HID EARLY CAR)
					(OWN FOO FOO BAR HID CI-PP-LIB:BAZ CI-PP-LIB::DEEP MINE CI-PP-MID:MINE LIST COMMON-LISP:LIST CAR NIL T :KEY #:GEN COMMON-LISP-USER::EARLY)
					('OWN #'FOO (NESTED (CI-PP-LIB:BAZ . OWN)) #(OWN CI-PP-LIB::Z "own" #\\a))
					(#S(POINT :X OWN :Y (FOO)) #S(ITEM :Z CI-PP-LIB::Z) #S(COMMON-LISP-USER::CI-PP-USER :U OWN))
					(#<SHAPE BAR> COMMON-LISP-USER::EARLY)
					(OWN FOO . #)
					(OWN #)
					(OWN #2A((CI-PP-APP::OWN)) OWN)
					OWN Z HID ("OWN" "OWN")
					(OWN "OWN" "OWN")
					(OWN Z EARLY)
					(|mixed Case| CI-PP-LIB:|low| |a:b| || COMMON-LISP-USER::|a:b| COMMON-LISP-USER::|| COMMON-LISP-USER::|"q|)
					(OWN HID CI-PP-LIB:BAZ)
					(CI-PP-APP::OWN HID BAZ CAR COMMON-LISP-USER::EARLY)
					(CI-PP-APP::OWN FOO BAZ MINE CI-PP-APP::LIST)
					OWN
					(CI-PP-APP::OWN CI-PP-LIB:FOO EARLY CI-PP-APP::LIST CAR)""",
			"""
					(defpackage :ci-pc-lib (:use :cl) (:export #:thing #:other) (:intern #:hidden))
					(defpackage :ci-pc-mid (:use :cl :ci-pc-lib) (:export #:thing))
					(defpackage :ci-pc-app (:use :cl :ci-pc-mid) (:import-from :ci-pc-lib #:hidden))
					(defpackage :ci-pc-own (:use :cl :ci-pc-lib) (:shadow #:thing #:car))
					(defun try (name x)
					  (let ((*package* (find-package name))) (format t "~S~%" x)))
					(dolist (name '("CI-PC-APP" "CI-PC-LIB" "CI-PC-OWN" "CL-USER"))
					  (try name '(ci-pc-app::own ci-pc-lib:thing ci-pc-lib::hidden ci-pc-lib:other ci-pc-own::thing ci-pc-own::car car spelled nil t :k)))
					;; What is no package names none (SBCL rejects the binding).
					(print (stringp (let ((*package* 42)) (prin1-to-string 'ci-pc-app::own))))
					(in-package :ci-pc-app)
					(define-condition trouble (error) ((why :initarg :why :reader why))
					  (:report (lambda (c stream) (format stream "trouble: ~S" (why c)))))
					(print (handler-case (error 'trouble :why '(own ci-pc-lib:other)) (error (c) (list (type-of c) (princ-to-string c)))))
					(print (handler-case (error "bad ~S" 'own) (error (c) (princ-to-string c))))
					(print (list (intern "NEW") (intern "NEW" :ci-pc-lib) (intern "THING" :ci-pc-lib) (intern "OTHER" :ci-pc-lib)))
					(print (list (symbol-package 'own) (symbol-package 'thing) (eq (intern "OWN") 'own)))
					(print (read-from-string "(own thing ci-pc-lib:other ci-pc-lib::made cl-user::spelled)"))
					""",
			"""
					(OWN THING HIDDEN CI-PC-LIB:OTHER CI-PC-OWN::THING CI-PC-OWN::CAR CAR COMMON-LISP-USER::SPELLED NIL T :K)
					(CI-PC-APP::OWN THING HIDDEN OTHER CI-PC-OWN::THING CI-PC-OWN::CAR CAR COMMON-LISP-USER::SPELLED NIL T :K)
					(CI-PC-APP::OWN CI-PC-LIB:THING CI-PC-LIB::HIDDEN OTHER THING CAR COMMON-LISP:CAR COMMON-LISP-USER::SPELLED NIL T :K)
					(CI-PC-APP::OWN CI-PC-LIB:THING CI-PC-LIB::HIDDEN CI-PC-LIB:OTHER CI-PC-OWN::THING CI-PC-OWN::CAR CAR SPELLED NIL T :K)
					T
					(TROUBLE "trouble: (OWN CI-PC-LIB:OTHER)")
					"bad OWN"
					(NEW CI-PC-LIB::NEW THING CI-PC-LIB:OTHER)
					(:CI-PC-APP :CI-PC-LIB T)
					(OWN THING CI-PC-LIB:OTHER CI-PC-LIB::MADE COMMON-LISP-USER::SPELLED)""");

	/** Each program, mapped to the output it prints on every backend. */
	public static final Map<String, String> PROGRAMS = Stream.of(OPERATIONS, PRINTERS)
		.flatMap(programs -> programs.entrySet().stream())
		.collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));

}
