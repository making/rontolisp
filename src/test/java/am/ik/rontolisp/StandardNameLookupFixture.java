package am.ik.rontolisp;

/**
 * {@code find-symbol} / {@code intern} / {@code symbol-package} of a STANDARD name the
 * compile paths cannot fold: a computed name in a package that uses {@code cl}
 * ({@code cl-user} included), a computed package designator, the one-argument form whose
 * status a multiple-value consumer reads, and {@code symbol-package} of a bare symbol.
 * The answer is the {@code cl} symbol with CL's status, never one homed in the asking
 * package; a shadowing or imported symbol still answers first, and the car/cdr
 * compositions are standard names too. A name that is none answers what {@code cl-user}
 * holds, and nil where it holds none. Shared by the backend suites, so every backend is
 * held to one expected text (SBCL's output); the {@code ci-spec.yaml} case
 * {@code find-symbol-of-a-computed-standard-name} pins the same program on the native
 * binary.
 */
public final class StandardNameLookupFixture {

	private StandardNameLookupFixture() {
	}

	/** The program. */
	public static final String PROGRAM = """
			(defpackage :stn-a (:use :cl))
			(defpackage :stn-sh (:use :cl) (:shadow #:list) (:export #:list))
			(defpackage :stn-imp (:use) (:import-from :cl #:car))
			(defpackage :stn-g (:use :cl) (:export #:stn-g-fmt #:stn-g-key))
			(defpackage :stn-x (:use) (:export #:rest))
			(defun stn-show (n p) (print (multiple-value-list (find-symbol n p))))
			(defun stn-intern (n p) (print (multiple-value-list (intern n p))))
			(let ((car-name (string-upcase "car")) (list-name (string-upcase "list")))
			  (print (multiple-value-list (find-symbol car-name :stn-a)))
			  (print (multiple-value-list (find-symbol car-name "STN-A")))
			  (print (multiple-value-list (intern car-name :stn-a)))
			  (print (multiple-value-list (find-symbol car-name :cl-user)))
			  (print (multiple-value-list (find-symbol car-name :cl)))
			  (print (multiple-value-list (find-symbol (string-upcase "cadr") :stn-a)))
			  (print (multiple-value-list (find-symbol list-name :stn-sh)))
			  (print (multiple-value-list (find-symbol car-name :stn-imp)))
			  (print (multiple-value-list (find-symbol car-name)))
			  (print (multiple-value-list (intern list-name)))
			  (print (funcall (intern list-name :stn-a) 1 2))
			  (print (eq (find-symbol car-name :stn-a) 'car)))
			(dolist (p (list :stn-a "STN-SH" (find-package :cl-user) "CL"))
			  (stn-show (string-upcase "list") p)
			  (stn-intern (string-upcase "car") p))
			(stn-show (string-upcase "car") 'stn-imp)
			(print (multiple-value-list (find-symbol "CADR" :stn-a)))
			(print (multiple-value-list (find-symbol (string 'cdddr) :stn-a)))
			(print (eq (symbol-package 'car) (find-package :cl)))
			(print (eq (symbol-package (read-from-string "mapcan")) (find-package :cl)))
			(print (eq (symbol-package (intern (string-upcase "cdddr"))) (find-package :cl)))
			(print (eq (symbol-package nil) (find-package :cl)))
			(print (eq (symbol-package 'stn-own) (find-package :cl-user)))
			(print (eq (symbol-package 'stn-sh:list) (find-package :stn-sh)))
			(print (eq (symbol-package :car) (find-package :keyword)))
			(print (let ((f #'find-symbol)) (multiple-value-list (funcall f (string-upcase "cons") :stn-a))))
			(defun stn-name (a b) (concatenate 'string a b))
			(defun stn-find (n p) (multiple-value-list (find-symbol n p)))
			(defstruct stn-pt x)
			;; A name cl-user or cl does not have is nil, whatever spells the name and the package.
			(print (list (multiple-value-list (find-symbol "aBmAchb1c" "COMMON-LISP-USER"))
			             (multiple-value-list (find-symbol (stn-name "STN-NO" "-SUCH")))
			             (multiple-value-list (find-symbol (stn-name "STN-NO" "-SUCH") :cl-user))
			             (stn-find (stn-name "STN-NO" "-SUCH") :cl-user)
			             (stn-find "STN-NO-SUCH" (find-package "COMMON-LISP-USER"))
			             (multiple-value-list (find-symbol (stn-name "STN-NO" "-SUCH") "CL"))
			             (stn-find (stn-name "STN-NO" "-SUCH") :cl)
			             (stn-find (stn-name "STN-NO" "-SUCH") 'common-lisp)
			             (multiple-value-list (funcall #'find-symbol (stn-name "STN-NO" "-SUCH")))))
			;; cl-user has what the source read, what a definition derived and what cl exports.
			(print (list (multiple-value-list (find-symbol (stn-name "STN-" "NAME")))
			             (multiple-value-list (find-symbol (stn-name "MAKE-STN" "-PT")))
			             (stn-find (stn-name "STN-" "OWN") :cl-user)
			             (stn-find (stn-name "CA" "R") "CL-USER")
			             (stn-find (stn-name "CA" "R") "COMMON-LISP")))
			;; ... and what the program interned as it ran: nil before, with a nil status where the
			;; intern made the symbol, internal after, under a literal name too.
			(print (list (multiple-value-list (find-symbol "STN-FRESH"))
			             (multiple-value-list (intern (stn-name "STN-" "FRESH")))
			             (multiple-value-list (find-symbol (stn-name "STN-" "FRESH")))
			             (multiple-value-list (find-symbol "STN-FRESH"))
			             (multiple-value-list (intern (stn-name "STN-" "FRESH")))))
			(print (list (eq (intern (stn-name "STN-" "FRESH2") :cl-user) (find-symbol "STN-FRESH2"))
			             (consp (read-from-string "(stn-fresh3)"))
			             (multiple-value-list (find-symbol "STN-FRESH3" :cl-user))
			             (let ((g (gentemp "STN-G"))) (eq g (find-symbol (symbol-name g))))))
			;; The name is evaluated before the package, and cl answers under each of its names.
			(print (multiple-value-list
			        (let ((i 0) x y)
			          (values (find-symbol (progn (setf x (incf i)) (string '#:car))
			                               (progn (setf y (incf i)) "COMMON-LISP"))
			                  i x y))))
			(in-package :stn-g)
			(defclass stn-g-out (rontolisp:fundamental-character-output-stream)
			  ((text :initform "" :accessor stn-g-text)))
			(defmethod rontolisp:stream-write-char ((stream stn-g-out) char)
			  (setf (stn-g-text stream) (concatenate 'string (stn-g-text stream) (string char))))
			(defun stn-g-fmt (x y)
			  (let ((s (make-instance 'stn-g-out)))
			    (format s "~a/~a" x y)
			    (stn-g-text s)))
			(defmacro stn-g-walked (form) (macroexpand-1 form))
			(defun stn-g-key (args) (stn-g-walked (destructuring-bind (&key a) args a)))
			(in-package :stn-x)
			(cl:defun rest (x) x)
			(cl:in-package :cl-user)
			;; A creation form a make-load-form method answers is spelled for the package the form
			;; sits in: the class it names is cl-user's, not the landing package's, which still
			;; knows every member its source read.
			(defclass stn-ld-c () ((v :initarg :v :accessor stn-ld-v)))
			(defmethod make-load-form ((c stn-ld-c) &optional env)
			  (declare (ignore env))
			  (list 'make-instance ''stn-ld-c :v (stn-ld-v c)))
			(defpackage :stn-ld (:use :cl))
			(in-package :stn-ld)
			(defmacro stn-ld-splice () (make-instance 'cl-user::stn-ld-c :v 7))
			(defun stn-ld-held () (stn-ld-splice))
			(cl:in-package :cl-user)
			;; The temporary of a stream rewrite, or of an expansion a macro made, is no member of the
			;; package; the name its defpackage exports is one.
			(print (list (stn-g:stn-g-fmt (stn-name "STN-" "A") (stn-name "STN-" "B"))
			             (stn-g:stn-g-key '(:a 1))
			             (stn-x:rest 2)
			             (multiple-value-list (find-symbol (stn-name "STN-NO" "-SUCH") :stn-g))
			             (multiple-value-list (find-symbol (stn-name "STN-NO" "-SUCH") :stn-x))
			             (list (stn-ld-v (stn-ld::stn-ld-held))
			                   (multiple-value-list (find-symbol (stn-name "STN-NO" "-SUCH") :stn-ld)))))
			""";

	/** What {@link #PROGRAM} prints on every backend. */
	public static final String EXPECTED = """
			(CAR :INHERITED)
			(CAR :INHERITED)
			(CAR :INHERITED)
			(CAR :INHERITED)
			(CAR :EXTERNAL)
			(CADR :INHERITED)
			(STN-SH:LIST :EXTERNAL)
			(CAR :INTERNAL)
			(CAR :INHERITED)
			(LIST :INHERITED)
			(1 2)
			T
			(LIST :INHERITED)
			(CAR :INHERITED)
			(STN-SH:LIST :EXTERNAL)
			(CAR :INHERITED)
			(LIST :INHERITED)
			(CAR :INHERITED)
			(LIST :EXTERNAL)
			(CAR :EXTERNAL)
			(CAR :INTERNAL)
			(CADR :INHERITED)
			(CDDDR :INHERITED)
			T
			T
			T
			T
			T
			T
			T
			(CONS :INHERITED)
			((NIL NIL) (NIL NIL) (NIL NIL) (NIL NIL) (NIL NIL) (NIL NIL) (NIL NIL) (NIL NIL) (NIL NIL))
			((STN-NAME :INTERNAL) (MAKE-STN-PT :INTERNAL) (STN-OWN :INTERNAL) (CAR :INHERITED) (CAR :EXTERNAL))
			((NIL NIL) (STN-FRESH NIL) (STN-FRESH :INTERNAL) (STN-FRESH :INTERNAL) (STN-FRESH :INTERNAL))
			(T T (STN-FRESH3 :INTERNAL) T)
			(CAR 2 1 2)
			("STN-A/STN-B" 1 2 (NIL NIL) (NIL NIL) (7 (NIL NIL)))""";

}
