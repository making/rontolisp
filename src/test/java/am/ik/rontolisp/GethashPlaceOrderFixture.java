package am.ik.rontolisp;

/**
 * A {@code gethash} place evaluates its subforms -- the key, the table and the default --
 * left to right, then the value (CLHS 5.1.1.1), and the default of a write is evaluated
 * though never stored. The interpreter and the JVM never evaluated the default of a
 * {@code setf} (or of an {@code incf} whose new value is a call); Preview 1 and the
 * component evaluated the value before the table and, in a read, the default before the
 * table. The keyword and operand rows after them hold the same order for the other
 * built-ins whose arguments the ANSI suite traces, and the last ones for the places of an
 * indexed element, whose array and subscript variables a value form after them assigns.
 * Shared by the backend suites, so every backend is held to one expected text.
 */
public final class GethashPlaceOrderFixture {

	private GethashPlaceOrderFixture() {
	}

	/**
	 * A traced key, table, default and value, through {@code setf}, a read and macros.
	 */
	public static final String EVALUATION_ORDER = """
			(defvar *gpo-log* nil)
			(defun gpo-tr (x v) (push x *gpo-log*) v)
			(defun gpo-take () (prog1 (format nil "~{~A~}" (reverse *gpo-log*)) (setq *gpo-log* nil)))
			(let ((h (make-hash-table)))
			  (print (list (setf (gethash (gpo-tr "a" 1) (gpo-tr "b" h)) (gpo-tr "c" 2)) (gpo-take)))
			  (print (list (setf (gethash (gpo-tr "a" 1) (gpo-tr "b" h) (gpo-tr "x" 0)) (gpo-tr "c" 3)) (gpo-take)))
			  (print (list (gethash (gpo-tr "a" 1) (gpo-tr "b" h) (gpo-tr "x" 0)) (gpo-take)))
			  (print (list (incf (gethash (gpo-tr "a" 1) (gpo-tr "b" h) (gpo-tr "x" 0)) (gpo-tr "c" 10)) (gpo-take)))
			  (print (list (push (gpo-tr "c" 7) (gethash (gpo-tr "a" 2) (gpo-tr "b" h) (gpo-tr "x" nil))) (gpo-take)))
			  (let ((d 0)) (print (list (setf (gethash 5 h d) (gpo-tr "c" 6)) (gpo-take))))
			  (print (setf (gethash 6 h (gpo-tr "x" 0)) 8)))
			(print (gpo-take))
			(print (let* ((h1 (make-hash-table)) (h2 (make-hash-table)) (h h1))
			         (setf (gethash 1 h) (progn (setq h h2) 2))
			         (list (gethash 1 h1) (gethash 1 h2))))
			(print (let* ((h1 (make-hash-table)) (h2 (make-hash-table)) (h h1))
			         (setf (gethash 1 (progn (setq h h2) h1)) h)
			         (list (eq (gethash 1 h1) h2) (gethash 1 h2))))
			(print (let* ((h1 (make-hash-table)) (h2 (make-hash-table)) (h h1))
			         (gethash 1 h (progn (setq h h2) 3))))
			(print (let* ((h1 (make-hash-table)) (h2 (make-hash-table)) (h h1))
			         (setf (gethash 1 h2) 9)
			         (list (gethash 1 h (progn (setq h h2) 3)) (gethash 1 (progn (setq h h1) h2) (progn (setq h h2) 3)))))
			(print (list (handler-case (setf (gethash 1 (gpo-tr "t" 5)) (gpo-tr "v" 2)) (error () :error)) (gpo-take)))
			(print (list (handler-case (gethash 1 (gpo-tr "t" 5) (gpo-tr "d" 2)) (error () :error)) (gpo-take)))
			(print (let ((h (make-hash-table)) (k 1)) (setf (gethash k h k) (progn (setq k 2) k)) (gethash 1 h)))
			(print (let ((i 0) a b c e) (list (make-array (progn (setf a (incf i)) 5) :initial-element (progn (setf b (incf i)) 'a) :fill-pointer (progn (setf c (incf i)) nil) :element-type (progn (setf e (incf i)) t)) i a b c e)))
			(print (let ((i 0) a b d e) (list (make-array (progn (setf a (incf i)) 5) :element-type (progn (setf b (incf i)) t) :fill-pointer (progn (setf d (incf i)) nil) :initial-element (progn (setf e (incf i)) 'a)) i a b d e)))
			(print (let ((i 0) x y) (list (getf (progn (setf x (incf i)) '(a b)) (progn (setf y (incf i)) 'a)) i x y)))
			(print (let ((i 0) x y z) (list (getf (progn (setf x (incf i)) '(a b)) (progn (setf y (incf i)) 'a) (setf z (incf i))) i x y z)))
			(print (let ((v (vector (list 'a 1)))) (list (setf (getf (aref (gpo-tr "a" v) (gpo-tr "b" 0)) (gpo-tr "c" 'b) (gpo-tr "x" 0)) (gpo-tr "d" 2)) v (gpo-take))))
			(print (let ((i 0) x y z w (a (copy-seq #(a a a a)))) (list (fill (progn (setf x (incf i)) a) (progn (setf y (incf i)) 'z) :end (progn (setf z (incf i)) 3) :start (progn (setf w (incf i)) 1)) i x y z w)))
			(print (let ((i 0) a b c d e f) (list (replace (progn (setf a (incf i)) (list 'a 'b 'c)) (progn (setf b (incf i)) (list 'e 'f)) :end2 (progn (setf c (incf i)) 2) :start2 (progn (setf d (incf i)) 0) :end1 (progn (setf e (incf i)) 3) :start1 (progn (setf f (incf i)) 1)) i a b c d e f)))
			(print (let ((i 0) a b) (list (logbitp (progn (setf a (incf i)) 2) (progn (setf b (incf i)) #b111010)) i a b)))
			(print (let ((i 0) x y) (list (constantp (progn (setf x (incf i)) 1) (progn (setf y (incf i)) nil)) i x y)))
			(defvar *gpo-i* 0)
			(defvar *gpo-v* (vector 1 2 3))
			(defun gpo-step () (incf *gpo-i*) 7)
			(defun gpo-swap () (setq *gpo-v* (vector 7 8)) 9)
			(print (let ((v (vector 0 1 2)) (i 0)) (setf (aref v i) (setq i 2)) v))
			(print (let ((v (vector 0 1 2)) (w *gpo-v*)) (setf (aref v *gpo-i*) (gpo-step) (aref *gpo-v* 0) (gpo-swap)) (list v w *gpo-v*)))
			(print (let* ((v (vector 0 1 2)) (i 0) (w v)) (flet ((f () (incf i) 9) (g () (setq v (vector 5)) 8)) (setf (aref v i) (f) (aref v i) (g))) (list v w)))
			(print (let* ((a (vector 1 2)) (b a) (c (list 3 4)) (d c)) (setf (elt a 0) (progn (setq a (vector 7)) 9) (elt c 0) (progn (setq c (list 5)) 6)) (list a b c d)))
			(print (let* ((s (make-string 2 :initial-element #\\a)) (r s) (u (make-string 2 :initial-element #\\b)) (w u)) (setf (char s 0) (progn (setq s "xy") #\\1) (aref u 0) (progn (setq u "zw") #\\2)) (list s r u w)))
			(print (let ((s "abc")) (setf (aref s 0) (progn (gpo-step) #\\x) (char s 1) (progn (gpo-step) #\\y)) s))
			(print (let ((a (vector 1 2 3)) (i 0) (j 0)) (rotatef (aref a i) (aref a (setq i 2))) (shiftf (aref a j) (aref a (setq j 1)) 9) a))
			(print (let ((a (make-array 3 :element-type '(signed-byte 32) :initial-contents '(1 2 3))) (i 0)) (declare (type (simple-array (signed-byte 32) (3)) a) (type (signed-byte 32) i)) (setf (aref a i) (setf (aref a (setq i 2)) i)) a))
			""";

	/** What {@link #EVALUATION_ORDER} prints, one value per line (SBCL's). */
	public static final String EVALUATION_ORDER_EXPECTED = String.join("\n", "(2 \"abc\")", "(3 \"abxc\")",
			"(3 \"abx\")", "(13 \"abxc\")", "((7) \"cabx\")", "(6 \"c\")", "8", "\"x\"", "(2 NIL)", "(T NIL)", "3",
			"(3 9)", "(:ERROR \"tv\")", "(:ERROR \"td\")", "2", "(#(A A A A A) 4 1 2 3 4)", "(#(A A A A A) 4 1 2 3 4)",
			"(B 2 1 2)", "(B 3 1 2 3)", "(2 #((B 2 A 1)) \"abcxd\")", "(#(A Z Z A) 4 1 2 3 4)",
			"((A E F) 6 1 2 3 4 5 6)", "(NIL 2 1 2)", "(T 2 1 2)", "#(2 1 2)", "(#(7 1 2) #(9 2 3) #(7 8))",
			"(#(5) #(9 8 2))", "(#(7) #(9 2) (5) (6 4))", "(\"xy\" \"1a\" \"zw\" \"2b\")", "\"xyc\"", "#(2 9 1)",
			"#(2 2 2)");

}
