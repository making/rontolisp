package am.ik.rontolisp.testsupport;

/**
 * The declared-float program pinned identically on the JVM and both WASM backends
 * ({@code .kb/declarations-type-checks.md}; {@code .kb/jvm-double-arithmetic.md},
 * "Declared floats"; {@code .kb/wasm-unboxed-locals.md}, "Declared floats"). Every
 * declaration is true, so every answer is the interpreter's.
 */
public final class DeclaredFloatProgram {

	private DeclaredFloatProgram() {
	}

	/**
	 * Acc's declared parameters and accumulators answer what uacc's undeclared ones do;
	 * neg keeps the sign of zero through negation and the one-operand forms, nan and inf
	 * the IEEE comparisons and arithmetic; contagion folds ratios, bignums and an exact
	 * prefix as the undeclared operators do. A captured, a special, a shadowed and a
	 * handler-case-assigned declared name keep the boxed binding; a handler-case clause's
	 * variable is no outer binding of its name. Escapes-p and mandel are the benchmark's
	 * kernel; pass reads its parameter only boxed; mixed adds an integer counter and a
	 * bignum; free declares an outer binding, lambda a lambda's parameter, optional an
	 * optional one; compare compares a double with a double and with a rational exactly.
	 * The top-level lets repeat the shapes where a declared binding is an ordinary one.
	 */
	public static final String PROGRAM = """
			(defun df-acc (a b)
			  (declare (type double-float a b))
			  (let ((acc 0.0d0) (tmp 0.0d0))
			    (declare (type double-float acc tmp))
			    (dotimes (i 5)
			      (setq tmp (* a b))
			      (setq acc (+ acc tmp (- a b) (/ a b) (mod a b))))
			    acc))
			(defun df-uacc (a b)
			  (let ((acc 0.0d0) (tmp 0.0d0))
			    (dotimes (i 5)
			      (setq tmp (* a b))
			      (setq acc (+ acc tmp (- a b) (/ a b) (mod a b))))
			    acc))
			(print (df-acc 3.5d0 -1.25d0))
			(print (= (df-acc 3.5d0 -1.25d0) (df-uacc 3.5d0 -1.25d0)))
			(defun df-neg (z) (declare (type double-float z)) (list (- z) (- (- z)) (+ z) (* z) (/ (- 4.0d0 z))))
			(print (df-neg 0.0d0))
			(print (df-neg -0.0d0))
			(defun df-nan (nan)
			  (declare (type double-float nan))
			  (let ((c 0))
			    (if (< nan 1.0d0) (setq c 1) (setq c 2))
			    (list c (>= nan 0.0d0) (= nan nan) (> nan nan) (<= nan 1.0d0) (< 1.0d0 nan))))
			(print (df-nan (/ 0.0d0 0.0d0)))
			(defun df-inf (x)
			  (declare (type double-float x))
			  (let ((y (* x 1d308 10)) (z (- (* x 1d308 10))))
			    (declare (type double-float y z))
			    (list y z (+ y z) (< z y) (= y y) (/ 1.0d0 y) (* 0.0d0 y))))
			(print (df-inf 1.0d0))
			(defun df-contagion (x)
			  (declare (type double-float x))
			  (list (+ x 1/2) (+ x 200000000000000000000) (* x 4) (+ 1/3 2/3 x) (+ 1/3 x) (- 9007199254740993 x)
			        (/ x 3) (/ 1 x) (* 2 3 x) (+ x 9007199254740993)))
			(print (df-contagion 1.5d0))
			(print (df-contagion 0.0d0))
			(defun df-capture (x)
			  (declare (type double-float x))
			  (let ((s x))
			    (declare (type double-float s))
			    (let ((fn (lambda () s)))
			      (setq s (+ s 1.0d0))
			      (funcall fn))))
			(print (df-capture 2.0d0))
			(defvar *df-special* 1.5d0)
			(defun df-special-read () *df-special*)
			(defun df-special ()
			  (let ((*df-special* 2.5d0))
			    (declare (type double-float *df-special*))
			    (+ (df-special-read) *df-special*)))
			(print (df-special))
			(defun df-shadow ()
			  (let ((v 1.0d0) (w 3.0d0))
			    (declare (type double-float v w))
			    (list (let ((v "str")) (length v)) (* v 2) ((lambda (w) (length w)) "abcd") (+ w 1)
			          (let ((v 7)) (+ v 1)) (+ v w))))
			(print (df-shadow))
			(defun df-let-star ()
			  (let* ((p 1.5d0) (q (+ p 1.0d0)))
			    (declare (type double-float p q))
			    (+ p q)))
			(print (df-let-star))
			(defun df-setq ()
			  (let ((m 2.0d0) (n 0.0d0))
			    (declare (type double-float m n))
			    (list (setq m 4.5d0 n (* m 2.0d0)) m n (setq n (- n m)) (* n m))))
			(print (df-setq))
			(defun df-return ()
			  (let ((acc 1.0d0))
			    (declare (type double-float acc))
			    (dotimes (i 10 acc) (when (> acc 5.0d0) (return acc)) (setq acc (* acc 2.0d0)))))
			(print (df-return))
			(defun df-region ()
			  (let ((acc 0.0d0))
			    (declare (type double-float acc))
			    (handler-case (progn (setq acc 5.5d0) (error "boom")) (error (e) acc))))
			(print (df-region))
			(defun df-incf ()
			  (let ((acc 1.0d0))
			    (declare (type double-float acc))
			    (incf acc 1.5d0)
			    (setf acc (* acc 2.0d0))
			    (decf acc 0.5d0)
			    acc))
			(print (df-incf))
			(defun df-single () (let ((r 0.5d0)) (declare (type single-float r)) (* r 2)))
			(print (df-single))
			(defun df-round (k)
			  (declare (type double-float k))
			  (list (round (* k 2)) (sqrt (* k k)) (floor k) (abs (- k)) (max k 1.0d0) (min k 1.0d0)))
			(print (df-round 2.5d0))
			(defun df-hc-shadow ()
			  (let ((d 1.0d0))
			    (declare (type double-float d))
			    (setq d 2.0d0)
			    (list (+ d d) (handler-case (error "boom") (error (d) (format nil "~a" d))))))
			(print (df-hc-shadow))
			(defun df-escapes-p (cr ci limit)
			  (declare (type double-float cr ci) (type fixnum limit))
			  (let ((zr 0.0d0) (zi 0.0d0))
			    (declare (type double-float zr zi))
			    (dotimes (i limit nil)
			      (let ((zr2 (* zr zr)) (zi2 (* zi zi)))
			        (declare (type double-float zr2 zi2))
			        (when (> (+ zr2 zi2) 4.0d0) (return t))
			        (setq zi (+ (* 2.0d0 zr zi) ci))
			        (setq zr (+ (- zr2 zi2) cr))))))
			(defun df-mandel (n)
			  (let ((inside 0))
			    (dotimes (y n inside)
			      (dotimes (x n)
			        (let ((cr (- (/ (* 3.0d0 x) n) 2.0d0)) (ci (- (/ (* 3.0d0 y) n) 1.5d0)))
			          (declare (type double-float cr ci))
			          (unless (df-escapes-p cr ci 50) (setq inside (+ inside 1))))))))
			(print (df-mandel 24))
			(defun df-pass (x) (declare (type double-float x)) (list x (list x) (cons x x)))
			(print (df-pass 1.25d0))
			(defun df-mixed (x n)
			  (declare (type double-float x))
			  (let ((s 0.0d0))
			    (declare (type double-float s))
			    (dotimes (i n) (setq s (+ s (* x i) (/ i 2))))
			    (list s (+ s n) (* s (expt 2 70)) (< s n))))
			(print (df-mixed 0.5d0 7))
			(defun df-free (a)
			  (let ((b (* a 2)))
			    (locally (declare (type double-float a))
			      (list (+ a b) (* a a)))))
			(print (df-free 1.5d0))
			(defun df-lambda (k) (mapcar (lambda (x) (declare (type double-float x)) (* x k)) (list 1.0d0 2.5d0)))
			(print (df-lambda 2))
			(defun df-optional (x &optional (y 2.0d0)) (declare (type double-float x y)) (+ x y))
			(print (list (df-optional 1.0d0) (df-optional 1.0d0 0.5d0)))
			(defun df-compare (a b)
			  (declare (type double-float a b))
			  (list (= a b) (< a b) (> a b) (<= a b) (>= a b) (= a 1) (< a 1/3) (= (+ a b) 0)))
			(print (df-compare 0.0d0 -0.0d0))
			(print (df-compare 1.0d0 2.0d0))
			(defun df-nested (a b c)
			  (declare (type double-float a b c))
			  (/ (+ (* a b) (- c (* a 2))) (- (* b b) (* 4 a c))))
			(print (df-nested 1.0d0 3.0d0 0.5d0))
			(defun df-wide (x)
			  (declare (type double-float x))
			  (let ((y (+ x (expt 2 60))))
			    (declare (type double-float y))
			    (list y (- y x) (= y (float (expt 2 60) 1.0d0)))))
			(print (df-wide 0.25d0))
			(let ((z 0.0d0))
			  (declare (type double-float z))
			  (print (- z)))
			(let ((nan (/ 0.0d0 0.0d0)) (c 0))
			  (declare (type double-float nan))
			  (if (< nan 1.0d0) (setq c 1) (setq c 2))
			  (print (list c (>= nan 0.0d0) (= nan nan))))
			(let ((x 1.5d0))
			  (declare (type double-float x))
			  (print (list (+ x 1/2) (+ x 200000000000000000000) (* x 4))))
			(print (let ((*df-special* 3.5d0)) (declare (type double-float *df-special*)) (df-special-read)))
			(let ((v 1.0d0) (w 3.0d0))
			  (declare (type double-float v w))
			  (let ((v "str")) (print (length v)))
			  (print ((lambda (w) (length w)) "abcd"))
			  (print (list v w)))
			(let* ((p 1.5d0) (q (+ p 1.0d0)))
			  (declare (type double-float p q))
			  (print (+ p q)))
			(let ((m 2.0d0) (n 0.0d0))
			  (declare (type double-float m n))
			  (print (list (setq m 4.5d0 n (* m 2.0d0)) m)))
			(let ((acc 1.0d0))
			  (declare (type double-float acc))
			  (print (dotimes (i 10 acc) (when (> acc 5.0d0) (return acc)) (setq acc (* acc 2.0d0)))))
			(let ((acc 0.0d0))
			  (declare (type double-float acc))
			  (print (handler-case (progn (setq acc 5.5d0) (error "boom")) (error (e) acc))))
			(let ((acc 1.0d0) (r 0.5d0) (k 2.5d0))
			  (declare (type double-float acc k) (type single-float r))
			  (incf acc 1.5d0)
			  (setf acc (* acc 2.0d0))
			  (print (list acc (* r 2) (round (* k 2)) (sqrt (* k k)))))
			""";

	/** The interpreter's answers. */
	public static final String EXPECTED = """
			-13.375
			T
			(-0.0 0.0 0.0 0.0 0.25)
			(0.0 -0.0 -0.0 -0.0 0.25)
			(2 NIL NIL NIL NIL NIL)
			(Infinity -Infinity NaN T T 0.0 NaN)
			(2.0 2.0e20 6.0 2.5 1.8333333333333333 9.00719925474099e15 0.5 0.6666666666666666 9.0 9.007199254740994e15)
			(0.5 2.0e20 0.0 1.0 0.3333333333333333 9.007199254740992e15 0.0 Infinity 0.0 9.007199254740992e15)
			3.0
			5.0
			(3 2.0 4 4.0 8 4.0)
			4.0
			(9.0 4.5 9.0 4.5 20.25)
			8.0
			5.5
			4.5
			1.0
			(5 2.5 2 2.5 2.5 1.0)
			(4.0 "boom")
			109
			(1.25 (1.25) (1.25 . 1.25))
			(21.0 28.0 2.4792424035065637e22 NIL)
			(4.5 2.25)
			(2.0 5.0)
			(3.0 1.5)
			(T NIL NIL T T NIL T T)
			(NIL T NIL T NIL T NIL NIL)
			0.21428571428571427
			(1.152921504606847e18 1.152921504606847e18 T)
			-0.0
			(2 NIL NIL)
			(2.0 2.0e20 6.0)
			3.5
			3
			4
			(1.0 3.0)
			4.0
			(9.0 4.5)
			8.0
			5.5
			(5.0 1.0 5 2.5)""";

}
