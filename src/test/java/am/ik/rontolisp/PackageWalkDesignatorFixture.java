package am.ik.rontolisp;

import java.util.Map;

/**
 * A symbol a package walk produces -- {@code do-external-symbols}, {@code apropos-list}
 * -- calls the function it names, though the program never spells that name as a value:
 * an exported defun only ever called directly, one taken as a value, and one taken as a
 * value only inside a function nothing calls. The compile paths' name registry answers
 * the names the baked package universes carry, not only the literals the program emits.
 * The walk also answers names past the lengths a packed universe spells in one byte, and
 * past ASCII. And every other way a symbol comes to a call, one program each
 * ({@link #ARRIVALS}). Shared by the backend suites, so every backend is held to one
 * expected text.
 */
public final class PackageWalkDesignatorFixture {

	private PackageWalkDesignatorFixture() {
	}

	/** The program. */
	public static final String PROGRAM = """
			(defpackage :pwd (:use :cl) (:export #:pwd-call-only #:pwd-valued #:pwd-dead-valued))
			(defpackage :pwd-names (:use) (:export #:LONG-a #:LONG-b #:|é-🎉| #:|é-🎊|))
			(in-package :pwd)
			(defun pwd-call-only (x) (list :call-only x))
			(defun pwd-valued (x) (list :valued x))
			(defun pwd-dead-valued (x) (list :dead-valued x))
			(defun pwd-nobody () #'pwd-dead-valued)
			(defparameter *pwd-keep* (list #'pwd-valued))
			(print (pwd-call-only 0))
			(let ((names nil))
			  (do-external-symbols (s :pwd) (push s names))
			  (dolist (s (sort names #'string< :key #'symbol-name))
			    (print (funcall s 1))))
			(print (mapcar (lambda (s) (funcall s 2)) (apropos-list "CALL-ONLY" :pwd)))
			(print (mapcar (lambda (s) (funcall s 3)) (apropos-list "DEAD" :pwd)))
			(let ((names nil))
			  (do-external-symbols (s :pwd-names) (push (symbol-name s) names))
			  (print (sort names #'string<)))
			""".replace("LONG", "x".repeat(90));

	/** What {@link #PROGRAM} prints on every backend. */
	public static final String EXPECTED = """
			(:CALL-ONLY 0)
			(:CALL-ONLY 1)
			(:DEAD-VALUED 1)
			(:VALUED 1)
			((:CALL-ONLY 2))
			((:DEAD-VALUED 3))
			("LONG-A" "LONG-B" "é-🎉" "é-🎊")""".replace("LONG", "X".repeat(90));

	private static final String MY_EVEN = "(defun my-even (x) (= 0 (mod x 2)))\n";

	/**
	 * Programs in which a symbol comes to a call, mapped to what each prints on every
	 * backend. Whether one can, the wasm backend answers for the module as a whole, so
	 * the way under test is the only one in its program.
	 */
	public static final Map<String, String> ARRIVALS = Map.ofEntries(
			Map.entry("(print (find-if (read-from-string \"evenp\") '(1 2 3)))", "2"),
			Map.entry(MY_EVEN + "(print (funcall (find-symbol \"MY-EVEN\") 4))", "T"),
			// a walk that names its package, beside lookups the run hands one
			Map.entry("""
					(defpackage :walked (:use :cl) (:export #:shout))
					(defpackage :asked (:use :walked) (:export #:hum))
					(defun walked:shout (x) (list :shout x))
					(defun ask (name package) (multiple-value-list (find-symbol name package)))
					(print (loop :for s :being :each :external-symbol :of :walked :collect (funcall s 1)))
					(print (list (ask "SHOUT" :asked) (ask "HUM" :asked) (ask "HUM" :walked) (ask "CAR" :walked)))
					""", """
					((:SHOUT 1))
					((WALKED:SHOUT :INHERITED) (ASKED:HUM :EXTERNAL) (NIL NIL) (CAR :INHERITED))"""),
			// what the packages' table answers where nothing walks it: a shadowing
			// symbol, and a name the run computes, looked up in the package and in one
			// made at run time that uses it
			Map.entry("""
					(defpackage :own (:use :cl) (:shadow #:describe))
					(defun own::describe (x) (list :own x))
					(print (mapcar (lambda (s) (funcall s 1)) (package-shadowing-symbols :own)))
					""", "((:OWN 1))"), Map.entry("""
					(defpackage :lender (:use :cl) (:export #:shout))
					(defun lender:shout (x) (list :shout x))
					(make-package :borrower :use '(:lender))
					(defun call (name package) (funcall (find-symbol (string-upcase name) package) 1))
					(print (mapcar (lambda (p) (call "shout" p)) '(:lender :borrower)))
					""", "((:SHOUT 1) (:SHOUT 1))"),
			// a parameter: by position, by default, by keyword
			Map.entry(MY_EVEN + """
					(labels ((walk (f l) (if (funcall f (car l)) (car l) (walk f (cdr l)))))
					  (print (walk 'my-even '(1 2 3))))
					""", "2"), Map.entry(MY_EVEN + """
					(defun pick (l &optional (test 'my-even)) (find-if test l))
					(print (pick '(1 2 3)))
					""", "2"), Map.entry(MY_EVEN + """
					(defun pick (l &key (test #'numberp)) (find-if test l))
					(print (pick '(1 2 3) :test 'my-even))
					""", "2"),
			// a parameter of a lambda in a variable; where the lambda leaves by the value
			// of
			// an assignment, past a binding of the name that is only called; and where it
			// leaves by a binding written like a call
			Map.entry(MY_EVEN + """
					(let ((f (lambda (l &key (test #'numberp)) (find-if test l))))
					  (print (funcall f '(1 2 3) :test 'my-even)))
					""", "2"), Map.entry(MY_EVEN + """
					(defun two ()
					  (let ((f (lambda (g) (funcall g 3)))) (print (funcall f #'numberp)))
					  (let* ((f (lambda (g) (funcall g 4))) (h (setq f (lambda (g) (funcall g 3)))))
					    (print (mapcar h '(my-even)))))
					(two)
					""", "T\n(NIL)"), Map.entry(MY_EVEN + """
					(let ((f (lambda (g) (funcall g 3))))
					  (let ((funcall f)) (print (mapcar funcall '(my-even)))))
					""", "(NIL)"),
			// a variable assigned in a closure
			Map.entry(MY_EVEN + """
					(let ((f #'numberp))
					  (mapc (lambda (g) (setq f g)) '(my-even))
					  (print (funcall f 3)))
					""", "NIL"),
			// what a function value is called with
			Map.entry("(print (funcall #'find-if 'evenp '(1 2 3)))", "2"),
			Map.entry(MY_EVEN + "(print (apply #'find-if (list 'my-even '(1 2 3))))", "2"),
			// the rest list, written before a keyword is read out of it
			Map.entry("""
					(defun f (&rest args &key (a (setf (cadr args) 'evenp)) b) (list a (funcall b 2)))
					(print (f :b #'oddp))
					""", "(EVENP T)"), Map.entry("""
					(defun f (&rest args)
					  (setf (cadr args) 'evenp)
					  (destructuring-bind (&key test) args (funcall test 2)))
					(print (f :test #'oddp))
					""", "T"),
			// what the runtime keeps and calls later
			Map.entry("""
					(defun note (c) (declare (ignore c)) (print :noted))
					(defun try (h) (handler-case (handler-bind ((error h)) (error "x")) (error () :caught)))
					(print (try 'note))
					""", ":NOTED\n:CAUGHT"), Map.entry("""
					(defun twice (x) (list x x))
					(defun again (f) (restart-bind ((again f)) (invoke-restart 'again 7)))
					(print (again 'twice))
					""", "(7 7)"), Map.entry("""
					(defun show (k v) (print (list k v)))
					(defun each (f) (let ((h (make-hash-table))) (setf (gethash :a h) 1) (maphash f h)))
					(each 'show)
					""", "(:A 1)"),
			// what a readtable keeps: a name the program quotes; one it reads, by way of
			// another readtable
			Map.entry("""
					(defun bang (s c) (declare (ignore c)) (list :bang (read s t nil t)))
					(let ((*readtable* (copy-readtable nil)))
					  (set-macro-character #\\! 'bang)
					  (print (read-from-string "!x")))
					""", "(:BANG X)"), Map.entry("""
					(defun bang (s c) (declare (ignore c)) (list :bang (read s t nil t)))
					(defun mark (s c n) (declare (ignore c)) (list n (read s t nil t)))
					(defvar *names* (read-from-string "(bang mark)"))
					(let ((*readtable* (copy-readtable nil)) (other (copy-readtable nil)))
					  (set-macro-character #\\! (first *names*) nil other)
					  (set-dispatch-macro-character #\\# #\\? (second *names*) other)
					  (set-macro-character #\\$ (get-macro-character #\\! other))
					  (set-dispatch-macro-character #\\# #\\_ (get-dispatch-macro-character #\\# #\\? other))
					  (print (read-from-string "($x #3_y)")))
					""", "((:BANG X) (3 Y))"));

}
