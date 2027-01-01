package am.ik.rontolisp;

/**
 * What {@code subtypep} answers, shared by the backend suites: a row of {@link #PROGRAM}
 * asks each pair of two literal specifiers, which the compile paths fold, and of two
 * computed ones, which ask the run-time half, and prints once what they agree on -- 1 for
 * {@code t t}, 0 for {@code nil t} and {@code ?} for {@code nil nil}. One pair of each
 * answer per kind of specifier; the ci-spec case
 * {@code subtypep-of-literal-and-computed-specifiers} holds the rest.
 */
public final class SubtypepFixture {

	private SubtypepFixture() {
	}

	/** The program. */
	public static final String PROGRAM = """
			(defstruct sf-pt x y)
			(defclass sf-base () ())
			(defclass sf-derived (sf-base) ())
			(deftype sf-num () '(or integer float))
			(deftype sf-upto (n) (list 'integer 0 n))
			(deftype sf-self () 'sf-self)
			(defun sf-code (answer) (cond ((first answer) 1) ((second answer) 0) (t '?)))
			(defun sf-ask (a b) (sf-code (multiple-value-list (subtypep a b))))
			(defmacro sf (&rest pairs)
			  `(let ((literal (list ,@(mapcar (lambda (p)
			                                    `(sf-code (multiple-value-list (subtypep ',(first p) ',(second p)))))
			                                  pairs)))
			         (computed (mapcar (lambda (p) (sf-ask (first p) (second p))) ',pairs)))
			     (print (if (equal literal computed) literal (list literal computed)))))
			(sf (null atom) (list atom) (sf-derived sf-base) (sf-base sf-pt) (sf-pt structure-object) (no-such-type integer)
			    (fixnum sf-self))
			(sf ((unsigned-byte 1) (unsigned-byte 8)) ((signed-byte 8) unsigned-byte) ((real (0) 5) (real 0 5))
			    ((real 0 5) (real (0) 5)) ((integer 2 99) (or (integer 0 1) (integer 100 200))) ((integer 5 3) string))
			(sf ((vector t 3) (array * 1)) ((array t (2 2)) sequence) ((simple-array t (*)) simple-vector)
			    ((vector t 3) (or hash-table sequence)))
			(sf ((cons integer) (cons number)) ((cons number) (cons integer)) ((cons nil) float) (complex (complex *))
			    ((complex rational) (complex integer)))
			(sf ((member :a) (member :a :b)) ((member :a :b) (eql :a)) ((member 1 2) integer) ((not number) (not integer))
			    ((satisfies oddp) number) (rational (or ratio integer)))
			(sf (sf-num number) (sf-num integer) ((sf-upto 5) (sf-upto 9)) ((sf-upto 9) (sf-upto 5)))
			(print (list (sf-ask (type-of (make-array '(2 3))) 'array) (sf-ask (type-of (make-sf-pt)) 'structure-object)
			             (sf-ask (find-class 'sf-derived) (find-class 'sf-base)) (sf-ask (list 'integer 0 5) (list 'integer 0 9))))
			(print (multiple-value-list (funcall #'subtypep 'cons 'list)))
			""";

	/** What {@link #PROGRAM} prints. */
	public static final String EXPECTED = String.join("\n", "(1 0 1 0 1 ? ?)", "(1 0 1 0 ? 1)", "(1 0 1 1)",
			"(1 0 1 1 0)", "(1 0 1 1 ? 1)", "(1 0 1 0)", "(1 1 1 1)", "(T T)");

}
