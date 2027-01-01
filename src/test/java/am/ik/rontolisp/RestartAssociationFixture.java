package am.ik.rontolisp;

/**
 * Restarts told apart by their condition, their test and what they ask for, on the
 * interpreter and every compiled backend. SBCL 2.2.9 answers the same.
 */
public final class RestartAssociationFixture {

	private RestartAssociationFixture() {
	}

	/** A condition whose making signals another, under the handlers there are. */
	public static final String DEFINITION = """
			(define-condition made-of-another (error) ((x :initform (signal "another"))))
			""";

	/**
	 * {@code with-condition-restarts}, a {@code restart-case} over a signal, one over the
	 * signal of {@link #DEFINITION}'s, a {@code :test} that refuses, and an
	 * {@code :interactive} function.
	 */
	public static final String FORM = """
			(let ((mine (make-condition 'simple-error)) (other (make-condition 'simple-error)))
			  (flet ((found (c) (if (find-restart 'r c) t nil)))
			    (list (restart-case
			              (with-condition-restarts mine (list (find-restart 'r))
			                (list (found mine) (found other)))
			            (r () nil))
			          (handler-bind ((error (lambda (c) (invoke-restart 'r (found c) (found other)))))
			            (restart-case (error mine) (r (&rest found) found)))
			          (handler-bind ((made-of-another (lambda (c) (invoke-restart 'r (found c) (found other)))))
			            (restart-case (cerror "go on" 'made-of-another) (r (&rest found) found)))
			          (restart-case (invoke-restart-interactively 'r)
			            (r (&rest a) :test (lambda (c) c) (list :refused a))
			            (r (a) :interactive (lambda () (list 1)) a)))))""";

	/** What {@link #FORM} answers. */
	public static final String EXPECTED = "((T NIL) (T NIL) (T NIL) 1)";

	/**
	 * Restarts asked for by their name alone: a program that gets hold of none keeps no
	 * more of one than its name and what invokes it. SBCL words the {@code control-error}
	 * of one that is not active its own way.
	 */
	public static final String BY_NAME = """
			(flet ((tried (f) (handler-case (funcall f) (control-error (c) (princ-to-string c)))))
			  (list (tried (lambda () (invoke-restart 'none 1))) (tried #'muffle-warning)
			        (continue) (use-value 1) (store-value 2)
			        (restart-case (use-value 1) (skip () nil) (use-value (v) (list :used v)))
			        (restart-case (store-value 1 nil) (skip () nil) (store-value (v) (list :stored v)))
			        (restart-case (invoke-restart 'skip 1 2) (skip (&rest v) v) (continue () nil))
			        (restart-case (continue) (skip () nil) (continue () :continued))
			        (restart-bind ((skip (lambda (v) (list :bound v)))) (invoke-restart 'skip 3))
			        (handler-bind ((warning #'muffle-warning)) (warn "w"))))""";

	/** What {@link #BY_NAME} answers. */
	public static final String BY_NAME_EXPECTED = "(\"No active restart: NONE\" \"No active restart: MUFFLE-WARNING\""
			+ " NIL NIL NIL (:USED 1) (:STORED 1) (1 2) :CONTINUED (:BOUND 3) NIL)";

}
