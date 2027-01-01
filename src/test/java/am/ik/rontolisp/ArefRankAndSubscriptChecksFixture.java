package am.ik.rontolisp;

/**
 * An {@code aref} over an array of another rank, or over a subscript that is no integer,
 * against the interpreter: the access is a {@code type-error} -- {@code AREF}'s
 * {@code INTEGER} one over the subscript, or one over the array whose expected type is
 * the array of the rank the subscripts spell ({@code VECTOR} for one, {@code (ARRAY *
 * (* *))} for two). A compiled integer tree's aref read the flat storage of a rank-2
 * array as if it were rank 1 and checked a non-integer subscript only against the bound,
 * and a wasm rank mismatch trapped where a handler should have taken it; a rank mismatch
 * was a {@code program-error} interpreted and a {@code simple-error} compiled, and a
 * compiled call checked the rank before it evaluated the subscripts. The last rows are a
 * read and a store of whatever a parameter holds: a general vector with storage of its
 * own, which wasm reads and stores inline, and everything that arm hands on -- a fill
 * pointer, a view, a packed vector, a string, a subscript out of range, wide or no
 * integer, another rank, no array -- and a store whose value form leaves the block around
 * it, which wasm answered nil for, or never returned from inside a loop. The stores go on
 * into the packed arrays: each width keeps a value's low bits and answers what it stored,
 * and the rank, the value and the bound are refused in that order. Then the same read,
 * store, push and length of a vector whose storage, dimension or header was replaced
 * under it -- a push that grows, an {@code adjust-array} in place, to a view and back, a
 * full view that grows -- since the cell of a wasm vector names its storage and an access
 * trusts it. Last, the same reads and stores of an array a declaration pins -- with nil
 * allowed in its place, as the Java front end declares an array variable, and a general
 * array's elements integers -- which report what the undeclared ones do, nil included,
 * after the subscript and the value are evaluated; and those of an adjustable,
 * fill-pointered or displaced array a non-simple declaration of a packed element type
 * names, which wasm read as the packed vector the element type is packed in, and trapped.
 * Shared by the backend suites, so every backend at every optimize level is held to one
 * expected text.
 */
public final class ArefRankAndSubscriptChecksFixture {

	private ArefRankAndSubscriptChecksFixture() {
	}

	/**
	 * The integer-tree reads, under handlers (WASM compiles it in EH mode): one report
	 * per line.
	 */
	public static final String SOURCE = """
			(defvar *ar-m* (make-array '(2 2) :initial-element 1))
			(defvar *ar-m8* (make-array '(2 2) :element-type '(unsigned-byte 8) :initial-element 1))
			(defvar *ar-md* (make-array '(2 2) :element-type 'double-float :initial-element 1d0))
			(defvar *ar-v* (vector 1 2 3))
			(defvar *ar-v8* (make-array 3 :element-type '(unsigned-byte 8) :initial-contents '(1 2 3)))
			(defmacro ar-report (form)
			  `(handler-case (format t "~a~%" ,form)
			     (error (e) (format t "~a~%" e))))
			(defun ar-twice (v x) (* 2 (aref v x)))
			(defun ar-next (v x) (* 2 (aref v (+ x 1))))
			(defun ar-sum (v) (let ((s 0)) (dotimes (i 2) (setq s (+ s (aref v i)))) s))
			(defun ar-small-p (v) (< (aref v 1) 5))
			(defun ar-read (v x) (aref v x))
			(ar-report (ar-twice *ar-m* 1))
			(ar-report (ar-twice *ar-m8* 1))
			(ar-report (ar-twice *ar-md* 1))
			(ar-report (ar-next *ar-m8* 0))
			(ar-report (ar-sum *ar-m*))
			(ar-report (ar-sum *ar-m8*))
			(ar-report (ar-sum *ar-md*))
			(ar-report (ar-small-p *ar-m8*))
			(ar-report (ar-read *ar-m* 1))
			(ar-report (setf (aref *ar-m* 1) 5))
			(ar-report (ar-twice *ar-v* nil))
			(ar-report (ar-twice *ar-v* 2.0))
			(ar-report (ar-twice *ar-v8* nil))
			(ar-report (ar-twice "abc" 'x))
			(ar-report (ar-twice *ar-v* 1))
			(ar-report (ar-next *ar-v8* 1))
			(ar-report (ar-sum *ar-v8*))""";

	/** What every backend prints for {@link #SOURCE}. */
	public static final String EXPECTED = """
			AREF: The value #2A((1 1) (1 1)) is not of type VECTOR
			AREF: The value #2A((1 1) (1 1)) is not of type VECTOR
			AREF: The value #d((1.0 1.0) (1.0 1.0)) is not of type VECTOR
			AREF: The value #2A((1 1) (1 1)) is not of type VECTOR
			AREF: The value #2A((1 1) (1 1)) is not of type VECTOR
			AREF: The value #2A((1 1) (1 1)) is not of type VECTOR
			AREF: The value #d((1.0 1.0) (1.0 1.0)) is not of type VECTOR
			AREF: The value #2A((1 1) (1 1)) is not of type VECTOR
			AREF: The value #2A((1 1) (1 1)) is not of type VECTOR
			(SETF AREF): The value #2A((1 1) (1 1)) is not of type VECTOR
			AREF: The value NIL is not of type INTEGER
			AREF: The value 2.0 is not of type INTEGER
			AREF: The value NIL is not of type INTEGER
			AREF: The value X is not of type INTEGER
			4
			6
			3""";

	/**
	 * Call-position accesses, stores and {@code #'aref} /
	 * {@code #'array-row-major-index}, under handlers: each report with its expected
	 * type, then the order the argument forms ran in. Every argument form is evaluated
	 * before any check -- a later subscript's and a store's value's included, the rows
	 * before the last -- then each subscript's type, the array's, its rank, a store's
	 * value and the bounds, in that order.
	 */
	public static final String ORDER_SOURCE = """
			(defvar *ao-m* (make-array '(2 2) :initial-element 1))
			(defvar *ao-md* (make-array '(2 2) :element-type 'double-float :initial-element 1d0))
			(defvar *ao-v* (vector 1 2 3))
			(defvar *ao-v8* (make-array 3 :element-type '(unsigned-byte 8) :initial-contents '(1 2 3)))
			(defvar *ao-log* nil)
			(defun ao-note (x) (push x *ao-log*) x)
			(defun ao-boom () (error "boom"))
			(defmacro ao-check (form)
			  `(handler-case (format t "~s~%" ,form)
			     (type-error (e) (format t "~a | ~s~%" e (type-error-expected-type e)))
			     (error (e) (format t "~a~%" e))))
			(ao-check (aref *ao-m* 1))
			(ao-check (aref *ao-m*))
			(ao-check (aref *ao-v* 0 0 0))
			(ao-check (aref *ao-v8* 0 0))
			(ao-check (aref "abc" 0 0))
			(ao-check (aref *ao-md* 0))
			(ao-check (aref *ao-md* 0 0 0))
			(ao-check (aref *ao-m* nil))
			(ao-check (aref *ao-v* 0 'x))
			(ao-check (aref 5 nil))
			(ao-check (aref *ao-m* (ao-boom)))
			(ao-check (aref *ao-v* 0 (ao-boom)))
			(ao-check (aref *ao-m* (ao-note 7)))
			(ao-check (setf (aref *ao-m* 1) 5))
			(ao-check (setf (aref *ao-v8* 0 0) 5))
			(ao-check (setf (aref *ao-md* 0) "x"))
			(ao-check (setf (aref *ao-md* 0 0 0) 2d0))
			(ao-check (setf (aref (copy-seq "abc") 0 0) #\\x))
			(ao-check (setf (aref *ao-m* nil) 5))
			(ao-check (setf (aref *ao-m* 0) (ao-boom)))
			(ao-check (setf (aref *ao-m* (ao-note 8) 0 0) (ao-note 9)))
			(ao-check (funcall #'aref *ao-m* 1))
			(ao-check (funcall #'aref *ao-m* nil))
			(ao-check (funcall #'aref 5 nil))
			(ao-check (funcall #'array-row-major-index *ao-m* 1))
			(ao-check (funcall #'array-row-major-index *ao-m* nil))
			(ao-check (reverse *ao-log*))
			(ao-check (list (aref *ao-m* 1 1) (aref *ao-v8* 2) (aref *ao-md* 1 1) (funcall #'aref *ao-m* 1 0)))
			(defvar *ao-fp* (make-array 4 :fill-pointer 2 :adjustable t :initial-element 0))
			(defvar *ao-dv* (make-array 2 :displaced-to *ao-v* :displaced-index-offset 1))
			(defvar *ao-big* (expt 2 70))
			(defun ao-get (v i) (aref v i))
			(defun ao-put (v i x) (setf (aref v i) x) (list (aref v i) (length v)))
			(defun ao-exit (v) (block nil (setf (aref v 0) (return :exited)) :stored))
			(defun ao-loop-exit (v) (dotimes (i 3 :done) (setf (aref v i) (if (= i 1) (return v) :set))))
			(ao-check (list (ao-get *ao-v* 2) (ao-get *ao-fp* 3) (ao-get *ao-dv* 1) (ao-get *ao-v8* 0) (ao-get "abc" 1)))
			(ao-check (ao-get *ao-v* 3))
			(ao-check (ao-get *ao-v* -1))
			(ao-check (ao-get *ao-v* *ao-big*))
			(ao-check (ao-get *ao-v* 'x))
			(ao-check (ao-get *ao-fp* 4))
			(ao-check (ao-get *ao-dv* 2))
			(ao-check (ao-get *ao-m* 0))
			(ao-check (ao-get 5 0))
			(ao-check (list (ao-put (vector 1 2 3) 1 :x) (ao-put *ao-fp* 3 :y) (ao-put *ao-dv* 1 :z) *ao-v*))
			(ao-check (ao-put (vector 1 2 3) 3 :x))
			(ao-check (ao-put (vector 1 2 3) 1.5 :x))
			(ao-check (ao-put *ao-m* 0 :x))
			(ao-check (list (ao-exit (vector 1 2 3)) (ao-loop-exit (vector 1 2 3))))
			(defun ao-set (v i x) (list (setf (aref v i) x) v))
			(defun ao-of (type size) (make-array size :element-type type :initial-element (if (consp type) 0 (coerce 0 type))))
			(ao-check (list (ao-set (ao-of '(unsigned-byte 8) 2) 0 300) (ao-set (ao-of '(unsigned-byte 16) 2) 1 70000)
			                (ao-set (ao-of '(unsigned-byte 32) 2) 0 4000000000) (ao-set (ao-of '(unsigned-byte 32) 2) 1 5000000000)
			                (ao-set (ao-of '(unsigned-byte 32) 2) 0 (+ *ao-big* 5))))
			(ao-check (list (ao-set (ao-of 'double-float 2) 0 1/2) (ao-set (ao-of 'double-float 2) 1 2d0)
			                (ao-set (ao-of 'single-float 2) 1 0.1d0)))
			(ao-check (ao-set (ao-of 'double-float '(2 2)) 7 "x"))
			(ao-check (ao-set (ao-of 'double-float 2) 2 "x"))
			(ao-check (ao-set (ao-of 'double-float 2) 2 1))
			(ao-check (ao-set (ao-of 'single-float 2) *ao-big* 1f0))
			(ao-check (ao-set (ao-of '(unsigned-byte 8) 2) 2 7))
			(ao-check (ao-set (ao-of '(unsigned-byte 32) 2) *ao-big* 7))
			(ao-check (ao-set nil 0 7))
			(defvar *ao-g* (make-array 2 :adjustable t :fill-pointer 0))
			(defvar *ao-a* (make-array 3 :adjustable t :initial-contents '(1 2 3)))
			(defvar *ao-t* (vector 10 20 30 40))
			(defvar *ao-b* (make-array 2 :adjustable t :initial-element 7))
			(defvar *ao-d* (make-array 2 :displaced-to *ao-t* :fill-pointer 2 :adjustable t))
			(defun ao-push (v x) (vector-push-extend x v))
			(defun ao-len (v) (declare (type (vector t) v)) (length v))
			(ao-check (list (ao-push *ao-g* :a) (ao-push *ao-g* :b) (ao-get *ao-g* 1) (ao-push *ao-g* :c) (ao-push *ao-g* :d)
			                (ao-push *ao-g* :e) (ao-put *ao-g* 0 :y) (ao-put *ao-g* 4 :z) (row-major-aref *ao-g* 0)
			                (ao-get *ao-g* 7) (ao-len *ao-g*) *ao-g*))
			(ao-check (ao-get *ao-g* 8))
			(ao-check (list (ao-get *ao-a* 2) (eq *ao-a* (adjust-array *ao-a* 5 :initial-element 0)) (ao-put *ao-a* 4 :w)
			                (eq *ao-a* (adjust-array *ao-a* 2)) (ao-len *ao-a*) *ao-a*))
			(ao-check (ao-get *ao-a* 2))
			(ao-check (ao-put *ao-a* 4 :x))
			(ao-check (list (ao-get *ao-b* 1) (eq *ao-b* (adjust-array *ao-b* 3 :displaced-to *ao-t* :displaced-index-offset 1))
			                (ao-get *ao-b* 2) (ao-put *ao-b* 0 :v) (ao-len *ao-b*) *ao-t*))
			(ao-check (ao-get *ao-b* 3))
			(ao-check (list (eq *ao-b* (adjust-array *ao-b* 2)) (ao-put *ao-b* 1 :u) *ao-b* *ao-t*))
			(ao-check (list (ao-push *ao-d* :p) (ao-get *ao-d* 2) (ao-put *ao-d* 0 :q) (ao-len *ao-d*) *ao-d* *ao-t*))
			(ao-check (list (ao-len *ao-v*) (ao-len *ao-fp*) (ao-push *ao-fp* :r) (ao-len *ao-fp*)))
			(ao-check (ao-push *ao-v* 4))
			(ao-check (ao-push 5 4))
			(defvar *ao-w* (vector 1 2 3))
			(defun ao-dget (v i) (declare (type (or null simple-vector) v)) (aref v i))
			(defun ao-dput (v i x) (declare (type (or null simple-vector) v)) (setf (aref v i) x) (list (aref v i) (length v)))
			(defun ao-dsum (v i) (declare (type (or null (simple-array (signed-byte 64) (*))) v)) (+ (aref v i) 1))
			(defun ao-d8 (v i) (declare (type (or null (simple-array (unsigned-byte 8) (*))) v)) (+ (aref v i) 1))
			(defun ao-d8len (v) (declare (type (or null (simple-array (unsigned-byte 8) (*))) v)) (length v))
			(ao-check (list (ao-dget *ao-w* 2) (ao-dput (vector 1 2 3) 1 :x) (ao-dsum (vector 1 2 3) 2) (ao-d8 *ao-v8* 2)
			                (ao-d8len nil)))
			(ao-check (ao-dget *ao-w* 3))
			(ao-check (ao-dget *ao-w* *ao-big*))
			(ao-check (ao-dget *ao-w* 'x))
			(ao-check (ao-dget nil 0))
			(ao-check (ao-dput nil (ao-note 10) (ao-note 11)))
			(ao-check (ao-dput (vector 1 2 3) 3 :x))
			(ao-check (ao-dsum nil 0))
			(ao-check (ao-dsum (vector 1 2 3) 3))
			(ao-check (ao-d8 nil (ao-note 12)))
			(ao-check (ao-d8 *ao-v8* -1))
			(defun ao-d8put (v i x)
			  (declare (type (or null (simple-array (unsigned-byte 8) (*))) v) (type (signed-byte 32) i))
			  (setf (aref v (+ i 1)) x)
			  v)
			(ao-check (ao-d8put (make-array 3 :element-type '(unsigned-byte 8)) 1 7))
			(ao-check (ao-d8put (make-array 3 :element-type '(unsigned-byte 8)) 2 7))
			(ao-check (ao-d8put (make-array 3 :element-type '(unsigned-byte 8)) -2 7))
			(ao-check (ao-d8put nil (ao-note 13) (ao-note 14)))
			(defun ao-dtput (v i x)
			  (declare (type (or null (vector t)) v) (type (signed-byte 32) i))
			  (setf (aref v (+ i 1)) x)
			  v)
			(ao-check (list (ao-dtput (vector 1 2 3) 1 7) (ao-dtput (make-array 3 :fill-pointer 2 :initial-element 0) 0 7)))
			(ao-check (ao-dtput (vector 1 2 3) 2 7))
			(ao-check (ao-dtput (vector 1 2 3) -2 7))
			(ao-check (ao-dtput (vector 1 2 3) 2147483647 7))
			(ao-check (ao-dtput nil (ao-note 15) (ao-note 16)))
			(defstruct ao-s (b nil :type (vector (unsigned-byte 16))))
			(defun ao-nv (v i x)
			  (declare (type (vector (unsigned-byte 8)) v) (type (signed-byte 32) i))
			  (setf (aref v (+ i 1)) x)
			  (list (aref v i) (+ (aref v (+ i 1)) 1) (length v)))
			(defun ao-nf (v i x)
			  (declare (type (array double-float (*)) v))
			  (setf (aref v i) x)
			  (list (aref v i) (+ (aref v 0) 1d0) (length v)))
			(defun ao-n32 (v) (+ (aref (the (vector (unsigned-byte 32)) v) 1) 1))
			(defun ao-n16 (s) (list (aref (ao-s-b s) 1) (length (ao-s-b s))))
			(ao-check (list (ao-nv (make-array 3 :element-type '(unsigned-byte 8) :initial-element 3 :adjustable t :fill-pointer 2) 0 7)
			                (ao-nv (make-array 3 :element-type '(unsigned-byte 8) :initial-element 3) 1 7)
			                (ao-nf (make-array 3 :element-type 'double-float :initial-element 3d0 :adjustable t) 1 2d0)
			                (ao-nf (make-array 3 :element-type 'double-float
			                                     :displaced-to (make-array 4 :element-type 'double-float :initial-element 1d0)
			                                     :displaced-index-offset 1)
			                       0 2d0)
			                (ao-n32 (make-array 2 :element-type '(unsigned-byte 32) :initial-element 9 :adjustable t))
			                (ao-n16 (make-ao-s :b (make-array 3 :element-type '(unsigned-byte 16) :initial-element 5 :fill-pointer 2)))))
			(ao-check (setf (aref *ao-v* 'x) (ao-note 17)))
			(ao-check (setf (aref *ao-m* 'x (ao-note 18)) (ao-note 19)))
			(ao-check (aref *ao-m* 'x (ao-note 20)))
			(ao-check (setf (row-major-aref *ao-v* 'x) (ao-note 21)))
			(defun ao-nput (v i x) (setf (aref v i) (ao-note x)) v)
			(defun ao-dnput (v i x) (declare (type (or null simple-vector) v)) (setf (aref v i) (+ (ao-note x) 0)) v)
			(defun ao-d8nput (v i x)
			  (declare (type (or null (simple-array (unsigned-byte 8) (*))) v))
			  (setf (aref v i) (ao-note x))
			  v)
			(ao-check (ao-nput (vector 1 2 3) 'x 22))
			(ao-check (ao-nput *ao-v8* 'x 23))
			(ao-check (ao-nput (make-array 2 :element-type 'double-float) 'x 24))
			(ao-check (ao-dnput (vector 1 2 3) 'x 25))
			(ao-check (ao-dnput (vector 1 2 3) 'x 'y))
			(ao-check (ao-d8nput *ao-v8* 'x 26))
			(ao-check (reverse *ao-log*))""";

	/** What every backend prints for {@link #ORDER_SOURCE}. */
	public static final String ORDER_EXPECTED = """
			AREF: The value #2A((1 1) (1 1)) is not of type VECTOR | VECTOR
			AREF: The value #2A((1 1) (1 1)) is not of type (ARRAY * NIL) | (ARRAY * NIL)
			AREF: The value #(1 2 3) is not of type (ARRAY * (* * *)) | (ARRAY * (* * *))
			AREF: The value #(1 2 3) is not of type (ARRAY * (* *)) | (ARRAY * (* *))
			AREF: The value "abc" is not of type (ARRAY * (* *)) | (ARRAY * (* *))
			AREF: The value #d((1.0 1.0) (1.0 1.0)) is not of type VECTOR | VECTOR
			AREF: The value #d((1.0 1.0) (1.0 1.0)) is not of type (ARRAY * (* * *)) | (ARRAY * (* * *))
			AREF: The value NIL is not of type INTEGER | INTEGER
			AREF: The value X is not of type INTEGER | INTEGER
			AREF: The value NIL is not of type INTEGER | INTEGER
			boom
			boom
			AREF: The value #2A((1 1) (1 1)) is not of type VECTOR | VECTOR
			(SETF AREF): The value #2A((1 1) (1 1)) is not of type VECTOR | VECTOR
			(SETF AREF): The value #(1 2 3) is not of type (ARRAY * (* *)) | (ARRAY * (* *))
			(SETF AREF): The value #d((1.0 1.0) (1.0 1.0)) is not of type VECTOR | VECTOR
			(SETF AREF): The value #d((1.0 1.0) (1.0 1.0)) is not of type (ARRAY * (* * *)) | (ARRAY * (* * *))
			(SETF AREF): The value "abc" is not of type (ARRAY * (* *)) | (ARRAY * (* *))
			(SETF AREF): The value NIL is not of type INTEGER | INTEGER
			boom
			(SETF AREF): The value #2A((1 1) (1 1)) is not of type (ARRAY * (* * *)) | (ARRAY * (* * *))
			AREF: The value #2A((1 1) (1 1)) is not of type VECTOR | VECTOR
			AREF: The value NIL is not of type INTEGER | INTEGER
			AREF: The value NIL is not of type INTEGER | INTEGER
			ARRAY-ROW-MAJOR-INDEX: The value #2A((1 1) (1 1)) is not of type VECTOR | VECTOR
			ARRAY-ROW-MAJOR-INDEX: The value NIL is not of type INTEGER | INTEGER
			(7 8 9)
			(1 3 1.0 1)
			(3 0 3 1 #\\b)
			AREF: The value 3 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			AREF: The value -1 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			AREF: The value 1180591620717411303424 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			AREF: The value X is not of type INTEGER | INTEGER
			AREF: The value 4 is not of type (INTEGER 0 (4)) | (INTEGER 0 (4))
			AREF: The value 2 is not of type (INTEGER 0 (2)) | (INTEGER 0 (2))
			AREF: The value #2A((1 1) (1 1)) is not of type VECTOR | VECTOR
			AREF: The value 5 is not of type ARRAY | ARRAY
			((:X 3) (:Y 2) (:Z 2) #(1 2 :Z))
			(SETF AREF): The value 3 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			(SETF AREF): The value 1.5 is not of type INTEGER | INTEGER
			(SETF AREF): The value #2A((1 1) (1 1)) is not of type VECTOR | VECTOR
			(:EXITED #(:SET 2 3))
			((44 #(44 0)) (4464 #(0 4464)) (4000000000 #(4000000000 0)) (705032704 #(0 705032704)) (5 #(5 0)))
			((0.5 #d(0.5 0.0)) (2.0 #d(0.0 2.0)) (0.10000000149011612 #f(0.0 0.1)))
			(SETF AREF): The value #d((0.0 0.0) (0.0 0.0)) is not of type VECTOR | VECTOR
			(SETF AREF): The value "x" is not of type REAL | REAL
			(SETF AREF): The value 2 is not of type (INTEGER 0 (2)) | (INTEGER 0 (2))
			(SETF AREF): The value 1180591620717411303424 is not of type (INTEGER 0 (2)) | (INTEGER 0 (2))
			(SETF AREF): The value 2 is not of type (INTEGER 0 (2)) | (INTEGER 0 (2))
			(SETF AREF): The value 1180591620717411303424 is not of type (INTEGER 0 (2)) | (INTEGER 0 (2))
			(SETF AREF): The value NIL is not of type ARRAY | ARRAY
			(0 1 :B 2 3 4 (:Y 5) (:Z 5) :Y NIL 5 #(:Y :B :C :D :Z))
			AREF: The value 8 is not of type (INTEGER 0 (8)) | (INTEGER 0 (8))
			(3 T (:W 5) T 2 #(1 2))
			AREF: The value 2 is not of type (INTEGER 0 (2)) | (INTEGER 0 (2))
			(SETF AREF): The value 4 is not of type (INTEGER 0 (2)) | (INTEGER 0 (2))
			(7 T 40 (:V 3) 3 #(10 :V 30 40))
			AREF: The value 3 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			(T (:U 2) #(:V :U) #(10 :V 30 40))
			(2 :P (:Q 3) 3 #(:Q :V :P) #(10 :V 30 40))
			(3 2 2 3)
			VECTOR-PUSH-EXTEND: The value #(1 2 :Z) is not of type (AND VECTOR (SATISFIES ARRAY-HAS-FILL-POINTER-P)) | (AND VECTOR (SATISFIES ARRAY-HAS-FILL-POINTER-P))
			VECTOR-PUSH-EXTEND: The value 5 is not of type ARRAY | ARRAY
			(3 (:X 3) 4 4 0)
			AREF: The value 3 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			AREF: The value 1180591620717411303424 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			AREF: The value X is not of type INTEGER | INTEGER
			AREF: The value NIL is not of type ARRAY | ARRAY
			(SETF AREF): The value NIL is not of type ARRAY | ARRAY
			(SETF AREF): The value 3 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			AREF: The value NIL is not of type ARRAY | ARRAY
			AREF: The value 3 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			AREF: The value NIL is not of type ARRAY | ARRAY
			AREF: The value -1 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			#(0 0 7)
			(SETF AREF): The value 3 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			(SETF AREF): The value -1 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			(SETF AREF): The value NIL is not of type ARRAY | ARRAY
			(#(1 2 7) #(0 7))
			(SETF AREF): The value 3 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			(SETF AREF): The value -1 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			(SETF AREF): The value 2147483648 is not of type (INTEGER 0 (3)) | (INTEGER 0 (3))
			(SETF AREF): The value NIL is not of type ARRAY | ARRAY
			((3 8 2) (3 8 3) (2.0 4.0 3) (2.0 3.0 3) 10 (5 2))
			(SETF AREF): The value X is not of type INTEGER | INTEGER
			(SETF AREF): The value X is not of type INTEGER | INTEGER
			AREF: The value X is not of type INTEGER | INTEGER
			(SETF ROW-MAJOR-AREF): The value X is not of type INTEGER | INTEGER
			(SETF AREF): The value X is not of type INTEGER | INTEGER
			(SETF AREF): The value X is not of type INTEGER | INTEGER
			(SETF AREF): The value X is not of type INTEGER | INTEGER
			(SETF AREF): The value X is not of type INTEGER | INTEGER
			+: The value Y is not of type NUMBER | NUMBER
			(SETF AREF): The value X is not of type INTEGER | INTEGER
			(7 8 9 10 11 12 13 14 15 16 17 18 19 20 21 22 23 24 25 Y 26)""";

}
