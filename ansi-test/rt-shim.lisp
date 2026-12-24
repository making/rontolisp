;;; A minimal stand-in for the suite's own RT framework (rt.lsp).
;;;
;;; rt.lsp itself is not loaded: it keeps its test database in structures with
;;; (:conc-name nil), compiles every test through COMPILE, and drives the run from
;;; DO-TESTS -- machinery that measures rt.lsp rather than the chapters. What the
;;; chapters actually need from it is DEFTEST plus the handful of specials the aux
;;; layer reads at macroexpansion time, and that is what this file defines. Each test
;;; runs where it is defined, and prints one result line the driver counts.
;;;
;;; The packages are the suite's: rt-package.lsp's REGRESSION-TEST exports what a test
;;; file names, and cl-test-package.lsp's CL-TEST, which this file leaves current, uses
;;; it and shadows the two macros ansi-aux-macros.lsp redefines. A test names CL-TEST
;;; (`CL-TEST::X`, (find-package "CL-TEST")), so a chapter read in any other package
;;; compares symbols of two packages. The *ANSI-...* names are the compile-path driver's.

(defpackage "REGRESSION-TEST"
  (:use "COMMON-LISP")
  (:nicknames "RTEST" "RT")
  (:export "DEFTEST" "DEFNOTE" "DISABLE-NOTE" "MY-AREF" "*COMPILE-TESTS*"
           "*DO-TESTS-WHEN-DEFINED*" "*TEST*" "*CATCH-ERRORS*" "*PASSED-TESTS*"
           "*FAILED-TESTS*" "*EXPECTED-FAILURES*" "*ANSI-FORM*" "*ANSI-SKIP*"
           "*ANSI-RESUME*"))
(defpackage "CL-TEST"
  (:use "COMMON-LISP" "REGRESSION-TEST")
  (:shadow "HANDLER-CASE" "HANDLER-BIND")
  (:export "RANDOM-FROM-SEQ" "RANDOM-CASE" "COIN" "RANDOM-PERMUTE" "*UNIVERSE*"
           "*MINI-UNIVERSE*" "*CL-SYMBOLS*" "SIGNALS-ERROR" "TYPEF"))

(in-package "REGRESSION-TEST")

;;; Read by ansi-aux at macroexpansion time (SIGNALS-ERROR consults *compile-tests*
;;; to decide between COMPILE+FUNCALL and EVAL); an unbound one costs every test in
;;; the file that uses the macro.
(defvar *compile-tests* nil)
(defvar *expanded-eval* nil)
(defvar *catch-errors* t)
(defvar *test* nil)
(defvar *do-tests-when-defined* nil)
(defvar *notes* nil)
(defvar *passed-tests* nil)
(defvar *failed-tests* nil)
(defvar *expected-failures* nil)
(defvar *print-circle-on-failure* nil)
(defvar *optimization-settings* '((safety 3)))

(defun my-aref (a &rest args) (apply #'aref a args))

(defun my-row-major-aref (a index) (row-major-aref a index))

;;; notes.lsp attaches notes to tests; a note only ever decides whether RT skips a
;;; test, which this driver does not do, so recording the name is enough.
(defun defnote (name contents &optional disabled)
  (declare (ignore contents disabled))
  name)

(defun disable-note (name) name)

(defun %ansi-clip (x)
  (let ((s (format nil "~s" x)))
    (if (> (length s) 160) (concatenate 'string (subseq s 0 160) "...") s)))

;;; RT compares the values a test returned with EQUALP-WITH-CASE, not EQUALP, and the
;;; difference decides results: EQUALP would call 1 and 1.0 equal, and "abc" and "ABC"
;;; equal, so a wrong-type or wrong-case answer would be scored as a pass. This is
;;; rt.lsp's function, minus the rank-0 array case the suite says it does not handle.
(defun %ansi-equal-with-case (x y)
  (cond ((eq x y) t)
        ((consp x) (and (consp y)
                        (%ansi-equal-with-case (car x) (car y))
                        (%ansi-equal-with-case (cdr x) (cdr y))))
        ((stringp x) (and (stringp y) (string= x y)))
        ((vectorp x)
         (and (vectorp y) (eql (length x) (length y))
              (let ((ok t))
                (dotimes (i (length x) ok)
                  (unless (%ansi-equal-with-case (aref x i) (aref y i)) (setq ok nil))))))
        ((arrayp x)
         (and (arrayp y) (equal (array-dimensions x) (array-dimensions y))
              (let ((n (reduce #'* (array-dimensions x))) (ok t))
                (dotimes (i n ok)
                  (unless (%ansi-equal-with-case (row-major-aref x i) (row-major-aref y i))
                    (setq ok nil))))))
        ((pathnamep x) (equal x y))
        (t (eql x y))))

;;; The compile-path driver (AnsiCompiledChapterRunner) runs a chapter as one program and
;;; sets *ANSI-FORM* to the index of the form running. A test whose form ended an
;;; earlier run is named in *ANSI-SKIP* and does not run again, nor does a test before
;;; *ANSI-RESUME*, which an earlier run already reported; the driver reports both.
(defvar *ansi-form* nil)
(defvar *ansi-skip* nil)
(defvar *ansi-resume* nil)

(defun %ansi-run-test (name thunk expected)
  (unless (or (member *ansi-form* *ansi-skip*)
              (and *ansi-resume* (< *ansi-form* *ansi-resume*)))
    (let ((r (handler-case (funcall thunk)
               (error (c) (list '%ansi-error (format nil "~a" c))))))
      (cond ((and (consp r) (eq (car r) '%ansi-error))
             (format t "ERROR ~a ~a~%" name (cadr r)))
            ((%ansi-equal-with-case r expected) (format t "PASS ~a~%" name))
            (t (format t "FAIL ~a got ~a want ~a~%" name (%ansi-clip r) (%ansi-clip expected)))))))

;;; Properties (:NOTES, :DESCRIPTION) may stand between the name and the form.
(defmacro deftest (name &rest body)
  (loop while (keywordp (car body))
        do (setq body (cddr body)))
  (list '%ansi-run-test
        (list 'quote name)
        (list 'lambda '() (list 'multiple-value-list (car body)))
        (list 'quote (cdr body))))

(in-package "CL-TEST")
