package am.ik.rontolisp;

/**
 * User methods on built-ins the interpreter EXPANDS rather than calls ({@code byte-size}
 * into a {@code car}) and on multiple-value producers it lowers by name ({@code floor},
 * {@code gethash}), shared by the backend suites: every backend answers the user method
 * for an instance and the built-in for everything else, in a direct call, a function's
 * tail, a lambda's tail and under a multiple-value consumer, and a methoded reader stays
 * a {@code setf} place. A prelude function ({@code class-name}) is a built-in too, and so
 * are a form a compile folds ({@code documentation}) and the writer of a place
 * ({@code (setf documentation)}), which {@code setf} calls and a macro that updates the
 * place calls with what the methoded reader answered.
 */
public final class MethodedBuiltinFixture {

	private MethodedBuiltinFixture() {
	}

	/** The program. */
	public static final String PROGRAM = """
			(defclass mb-box () ())
			(defun mb-early-floor (x) (floor x))
			(defmethod byte-size ((b mb-box)) 42)
			(defmethod byte-position ((b mb-box)) 43)
			(defmethod floor ((b mb-box) &optional d) (declare (ignore d)) 44)
			(defmethod gethash (k (b mb-box) &optional d) (declare (ignore k d)) 45)
			(defmethod class-name ((b mb-box)) 46)
			(defun mb-early-name (b name) (setf (class-name b) name))
			(defmethod (setf class-name) (name (b mb-box)) (list 47 name))
			(defun mb-early-doc (x type) (documentation x type))
			(defmethod documentation ((b mb-box) type) (list 49 type))
			(defmethod (setf documentation) (text (b mb-box) type) (list 48 text type))
			(defun mb-floor (x) (floor x))
			(defun mb-put (h k v) (setf (gethash k h) v))
			(defvar *mb-table* (make-hash-table))
			(defvar *mb-box* (make-instance 'mb-box))
			(print (list (byte-size *mb-box*) (byte-position *mb-box*) (byte-size (byte 3 4)) (byte-position (byte 3 4))))
			(print (list (floor *mb-box*) (mb-floor *mb-box*) (funcall (lambda (x) (floor x)) *mb-box*)))
			(print (list (multiple-value-list (floor *mb-box*)) (multiple-value-list (mb-floor *mb-box*))))
			(print (list (multiple-value-list (floor 7.5)) (multiple-value-list (mb-floor 7.5))
			             (multiple-value-list (mb-early-floor 7.5))))
			(mb-put *mb-table* :a 1)
			(incf (gethash :a *mb-table*))
			(print (list (gethash :a *mb-table*) (gethash :a *mb-box*) (multiple-value-list (gethash :zz *mb-table*))))
			(print (list (class-name *mb-box*) (class-name (find-class 'mb-box))))
			(print (list (setf (class-name *mb-box*) :a) (mb-early-name *mb-box* :b)
			             (setf (documentation *mb-box* 'function) "c" (documentation 'car 'function) "d")
			             (setf (documentation *mb-box* 'function) "e")
			             (mb-early-name (find-class 'mb-box) 'mb-crate) (class-name (find-class 'mb-box))))
			(print (list (documentation *mb-box* t) (mb-early-doc *mb-box* 'type) (mb-early-doc 'mb-box 'type)
			             (documentation 'mb-box 'type) (funcall #'documentation *mb-box* 'function)
			             (funcall (lambda (x) (documentation x 'variable)) *mb-box*)))
			(print (list (push 1 (documentation *mb-box* t)) (shiftf (documentation *mb-box* t) 1)
			             (incf (getf (documentation *mb-box* 50) 49))))
			""";

	/** What {@link #PROGRAM} prints, one value per line. */
	public static final String EXPECTED = String.join("\n", "(42 43 3 4)", "(44 44 44)", "((44) (44))",
			"((7 0.5) (7 0.5) (7 0.5))", "(2 45 (NIL NIL))", "(46 MB-BOX)",
			"((47 :A) (47 :B) \"d\" (48 \"e\" FUNCTION) MB-CRATE MB-CRATE)",
			"((49 T) (49 TYPE) NIL NIL (49 FUNCTION) (49 VARIABLE))", "((48 (1 49 T) T) (49 T) 51)");

}
