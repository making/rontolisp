package am.ik.rontolisp;

/**
 * How many values a form answers where an earlier form published extra ones
 * ({@code .kb/multiple-values.md}): an argument, a {@code let} initform, a form before
 * the last, a {@code setq}, a test, a loop body and a callback are single-value contexts,
 * a tail that is one value answers one, an exit, a symbol macro, a restart's clause and
 * {@code setf} of a {@code values} place answer them all, and no value at all is no
 * value. The expected text is SBCL's. Shared by the backend suites;
 * {@code ci-spec.yaml}'s {@code multiple-values-single-value-contexts} runs the same
 * program on the native binary.
 */
public final class MultipleValueContextsFixture {

	private MultipleValueContextsFixture() {
	}

	/** The program. */
	public static final String SOURCE = """
			; The %mv-spill channel is exact: an argument, a let initform, a form
			; before the last, a setq, a test and a loop body are single-value
			; contexts, so what a (values ...) published there never reaches a
			; consumer; a tail that is one value answers one however many a call
			; before it published; and no value at all is no value, however it
			; travels (SBCL agrees on every line).
			(defvar ci-svc-q nil)
			;; A producer in a macro's expansion, or in the value of an exit that is no tail of
			;; the block it leaves, answers both values too.
			(defvar ci-svc-h (make-hash-table))
			(setf (gethash :a ci-svc-h) 1)
			(defmacro ci-svc-m () '(gethash :a ci-svc-h))
			(defmacro ci-svc-p (&rest forms)
			  `(print (list ,@(mapcar (lambda (form) `(multiple-value-list ,form)) forms))))
			(defun ci-svc-early (k)
			  (when k (return-from ci-svc-early (gethash k ci-svc-h)))
			  0)
			(defun ci-svc-map (l)
			  (mapc (lambda (k) (return-from ci-svc-map (gethash k ci-svc-h))) l)
			  0)
			(ci-svc-p (block b (tagbody (return-from b (gethash :a ci-svc-h))))
			          (block b (tagbody (return-from b (floor 7 2))))
			          (block b (tagbody top (let ((x 1)) x (return-from b (gethash :a ci-svc-h))) (go top)))
			          (dolist (x '(1)) (return (gethash :a ci-svc-h)))
			          (dotimes (x 1) (return (gethash :a ci-svc-h)))
			          (do ((x 0 (1+ x))) ((> x 1)) (return (gethash :a ci-svc-h)))
			          (loop for x in '(1) do (return (gethash :a ci-svc-h)))
			          (loop for x in '(:a) return (gethash x ci-svc-h))
			          (prog () (return (floor 7 2)))
			          (catch 'c (tagbody (throw 'c (gethash :a ci-svc-h))))
			          (ci-svc-early :a)
			          (ci-svc-map '(:a))
			          (macrolet ((m () '(floor 7 2))) (m))
			          (ci-svc-m)
			          (let ((x 1)) x (ci-svc-m))
			          (block b (return-from b (ci-svc-m))))
			(defun ci-svc-floor () (floor 7 2))
			(defun ci-svc-none () (values))
			(defun ci-svc-inc (x) (+ x 1))
			(defun ci-svc-two () (values 5 6))
			(defun ci-svc-two1 (x) (values x 6))
			(defun ci-svc-let () (let ((x (values 1 2))) x))
			(defun ci-svc-progn () (progn (values 1 2) 3))
			(defun ci-svc-setq () (setq ci-svc-q (values 1 2)))
			(defun ci-svc-if () (if (values t 2) t nil))
			(defun ci-svc-or () (or (values nil 2) nil))
			(defun ci-svc-dotimes () (dotimes (i 2) (ci-svc-two)))
			(defun ci-svc-dolist () (let ((r nil)) (dolist (x '(1 2) r) (setq r (ci-svc-two)))))
			(defun ci-svc-cond () (cond ((values 1 2))))
			(defun ci-svc-case (x) (case x (1 (values 1 2))))
			(defun ci-svc-lambda () (funcall (lambda (x) (* x (values 2 3))) 5))
			(defun ci-svc-mapcar () (mapcar #'ci-svc-two1 '(1)))
			(defun ci-svc-sort () (sort (list 3 1 2) (lambda (a b) (values (< a b) 9))))
			(defun ci-svc-prog1 () (prog1 (values 1 2) (ci-svc-two)))
			(defun ci-svc-mvp1 () (multiple-value-prog1 (ci-svc-none) (ci-svc-two)))
			(defun ci-svc-handler () (handler-case (values 1 2) (error () nil)))
			(defun ci-svc-flet () (flet ((inner (x) (+ x 1))) (inner (values 1 2))))
			(print (multiple-value-list (+ 1 (values 5 6))))
			(print (multiple-value-list (list (ci-svc-floor))))
			(print (multiple-value-list (ci-svc-inc (values 1 2))))
			(print (multiple-value-list (funcall #'+ (values 5 6) 1)))
			(print (multiple-value-list (car (list (values 5 6)))))
			(print (multiple-value-list (ci-svc-flet)))
			(print (multiple-value-list (let ((x (values 1 2))) x)))
			(print (multiple-value-list (progn (values 1 2) 3)))
			(print (multiple-value-list (ci-svc-let)))
			(print (multiple-value-list (ci-svc-progn)))
			(print (multiple-value-list (ci-svc-setq)))
			(print (multiple-value-list (ci-svc-if)))
			(print (multiple-value-list (ci-svc-or)))
			(print (multiple-value-list (ci-svc-dotimes)))
			(print (multiple-value-list (ci-svc-dolist)))
			(print (multiple-value-list (ci-svc-cond)))
			(print (multiple-value-list (ci-svc-case 1)))
			(print (multiple-value-list (ci-svc-case 2)))
			(print (multiple-value-list (ci-svc-lambda)))
			(print (multiple-value-list (ci-svc-mapcar)))
			(print (multiple-value-list (ci-svc-sort)))
			(print (multiple-value-list (ci-svc-prog1)))
			(print (multiple-value-list (ci-svc-handler)))
			(print (multiple-value-list (ci-svc-none)))
			(print (multiple-value-list (funcall #'values)))
			(print (multiple-value-list (apply #'values '())))
			(print (multiple-value-list (funcall #'values 1 2)))
			(print (multiple-value-list (values-list nil)))
			(print (multiple-value-list (ci-svc-mvp1)))
			(print (multiple-value-list (eval '(values 1 2))))
			(print (multiple-value-list (eval '(values))))
			(print (multiple-value-call #'list (values) (ci-svc-none) 1))
			(print (multiple-value-call #'list (values 1 2) (ci-svc-none) (ci-svc-two)))
			(multiple-value-bind (a b) (ci-svc-none) (print (list a b)))
			(print (multiple-value-list (multiple-value-prog1 (values 1 2) (ci-svc-two))))
			; A block answers through an exit fired anywhere inside it: the values
			; published just before a return / return-from / throw travel out
			; (ironclad's generate-key-pair binds three of them from a loop's finally).
			(multiple-value-bind (p q) (loop for a = 3 for b = 5 until t finally (return (values a b)))
			  (print (list p q)))
			(print (multiple-value-list (block b (return-from b (values 1 2)))))
			(print (multiple-value-list (catch 'c (throw 'c (values 1 2)))))
			(print (multiple-value-list (dolist (x '(1 2)) (when (= x 2) (return (values x 9))))))
			; An operator that answers one value hands on nothing a form before it
			; published, as a consumer's producer or as a tail: prints those that do.
			(defmacro ci-svc-extra (&rest forms)
			  `(print (append ,@(mapcar (lambda (form)
			                              `(let ((p (multiple-value-list (progn (values 8 9) ,form)))
			                                     (f (multiple-value-list (funcall (lambda () (values 8 9) ,form)))))
			                                 (if (or (cdr p) (cdr f)) (list ',(if (consp form) (car form) form)) nil)))
			                            forms))))
			(define-symbol-macro ci-svc-gs (values 1 2))
			(ci-svc-extra (cadr '(1 2)) (cddr '(1 2)) (caddr '(1 2 3)) (cdddr '(1 2 3)) (caar '((1)))
			              (complement #'car) (documentation 'car 'function) (format nil "abc")
			              (make-condition 'error) (make-sequence 'list 1) (slot-exists-p 1 'a) (typep 1 'integer)
			              (concatenate 'string "ab" "cd") (string-upcase "abc") (subseq "abc" 1)
			              (dotimes (i 1) (values 8 9) (return)) (block b (values 8 9) (return-from b))
			              (restart-bind ((r (lambda () 1))) (values 8 9) 3)
			              (with-output-to-string (s (make-array 0 :element-type 'character :fill-pointer t :adjustable t))
			                (values 8 9) 3)
			              (list ci-svc-gs) (symbol-macrolet ((s (values 1 2))) (list s))
			              (with-accessors ((s ci-svc-two1)) 1 (list s)) (eval '(when (values t 2))))
			; A symbol macro's expansion, a restart's clause, setf of a values place, a
			; symbol loop and time answer every value.
			(ci-svc-p ci-svc-gs (funcall (lambda () ci-svc-gs)) (symbol-macrolet ((s (values 1 2))) s)
			          (with-accessors ((s ci-svc-two1)) 1 s)
			          (restart-case (invoke-restart 'r 1) (r (x) (values x 2)))
			          (with-simple-restart (r "r") (invoke-restart 'r))
			          (let (a b) (setf (values a b) (floor 7 2))) (setf (values) (floor 7 2))
			          (do-external-symbols (s :cl-user (values 1 2))) (do-all-symbols (s) (return (values 2 (symbolp s))))
			          (with-output-to-string (*standard-output* (make-array 0 :element-type 'character :fill-pointer t :adjustable t))
			            (let ((*trace-output* *standard-output*)) (time (floor 7 2)))))
			; A key or a variable named as an exit is none.
			(print (list (case 'throw ((return throw) 1) (t 2)) (let ((return 5)) (list return))
			             (funcall (lambda (throw a) (list throw a)) 3 4)
			             (multiple-value-bind (return z) (values 5 6) (list return z))
			             (prog (return) (setq return 3) (return return))))
			""";

	/** What {@link #SOURCE} prints, one line per {@code print}. */
	public static final String EXPECTED = """
			((1 T) (3 1) (1 T) (1 T) (1 T) (1 T) (1 T) (1 T) (3 1) (1 T) (1 T) (1 T) (3 1) (1 T) (1 T) (1 T))
			(6)
			((3))
			(2)
			(6)
			(5)
			(2)
			(1)
			(3)
			(1)
			(3)
			(1)
			(T)
			(NIL)
			(NIL)
			(5)
			(1)
			(1 2)
			(NIL)
			(10)
			((1))
			((1 2 3))
			(1)
			(1 2)
			NIL
			NIL
			NIL
			(1 2)
			NIL
			NIL
			(1 2)
			NIL
			(1)
			(1 2 5 6)
			(NIL NIL)
			(1 2)
			(3 5)
			(1 2)
			(1 2)
			(2 9)
			NIL
			((1 2) (1 2) (1 2) (1 6) (1 2) (NIL T) (3 1) NIL (1 2) (2 T) (3 1))
			(1 (5) (3 4) (5 6) 3)""";

}
