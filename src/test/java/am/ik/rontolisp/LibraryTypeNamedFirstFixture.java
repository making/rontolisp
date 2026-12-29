package am.ik.rontolisp;

import java.util.List;

/**
 * A type of a library the interpreter loads on first use, named before anything else in
 * the program reached the library, shared by the backend suites. Each program's first
 * Gray reference is a different use of a base class NAME -- {@code find-class},
 * {@code subtypep}, {@code make-instance} with {@code typep}, the superclass of a
 * {@code defclass}, a method specializer -- so no write and no protocol definition comes
 * first. A symbol of the same name in a package of the program's own names no class, and
 * {@code cl-user}'s is the protocol's. sbcl's answers ({@code sb-gray:} for
 * {@code rontolisp:}). The sixth program names a type of three more libraries and calls
 * no function of theirs, the seventh writes definitions on others'. In the last two the
 * form names only a standard type: the library comes with the value the form tests, or
 * with the body a handler stands around. {@link #OBJC_CASES} are the same uses of
 * {@code objc:} names, which a wasm module refuses.
 */
public final class LibraryTypeNamedFirstFixture {

	private LibraryTypeNamedFirstFixture() {
	}

	/**
	 * One program and what it prints.
	 *
	 * @param program the whole program
	 * @param expected its printed output
	 */
	public record Case(String program, String expected) {
	}

	/** The programs. */
	public static final List<Case> CASES = List.of(new Case("""
			(print (list (not (null (find-class 'rontolisp:fundamental-stream nil)))
			             (subtypep 'rontolisp:fundamental-stream 'standard-object)))
			""", "(T T)"), new Case("""
			(print (list (subtypep 'rontolisp:fundamental-stream 'standard-object)
			             (subtypep 'rontolisp:fundamental-character-input-stream 'rontolisp:fundamental-stream)
			             (subtypep 'rontolisp:fundamental-binary-output-stream 'stream)
			             (subtypep 'rontolisp:fundamental-output-stream 'rontolisp:fundamental-input-stream)))
			""", "(T T T NIL)"), new Case("""
			(print (typep (make-instance 'rontolisp:fundamental-character-output-stream)
			              'rontolisp:fundamental-output-stream))
			""", "T"), new Case("""
			(defpackage :gbn (:use :cl))
			(defclass gbn-out (rontolisp:fundamental-character-output-stream)
			  ((chars :initform nil :accessor gbn-chars)))
			(defmethod rontolisp:stream-write-char ((s gbn-out) c) (push c (gbn-chars s)) c)
			(let ((s (make-instance 'gbn-out)))
			  (write-string "ok" s)
			  (print (list (coerce (reverse (gbn-chars s)) 'string)
			               (find-class 'gbn::fundamental-stream nil)
			               (eq (find-class 'fundamental-stream) (find-class 'rontolisp:fundamental-stream)))))
			""", "(\"ok\" NIL T)"), new Case("""
			(defgeneric gbn-kind (s))
			(defmethod gbn-kind ((s rontolisp:fundamental-stream)) :gray)
			(defmethod gbn-kind ((s t)) :other)
			(print (list (gbn-kind 3) (gbn-kind (make-string-output-stream))))
			""", "(:OTHER :OTHER)"), new Case("""
			(print (list (typep 1 'rontolisp:wit-error)
			             (typecase "x" (geom:solid :solid) (string :string))
			             (handler-case (error "x") (usocket:socket-error () :socket) (error () :error))
			             (subtypep 'usocket:timeout-error 'error)))
			""", "(NIL :STRING :ERROR T)"), new Case("""
			(defmethod asdf:explain (operation component) (list :explained operation component))
			(defclass ltf-solid (geom:solid) ())
			(defgeneric ltf-kind (x))
			(defmethod ltf-kind ((x rontolisp:wit-error)) :wit)
			(defmethod ltf-kind ((x t)) :other)
			(print (list (typep (make-instance 'asdf:system) 'asdf:component)
			             (asdf:explain 3 :x)
			             (subtypep 'ltf-solid 'geom:node)
			             (list (ltf-kind 1) (ltf-kind (make-condition 'rontolisp:wit-error)))
			             (typecase :cl (uiop:fatal-condition :fatal) (uiop:package-designator :designator))))
			""", "(T (:EXPLAINED 3 :X) T (:OTHER :WIT) :DESIGNATOR)"), new Case("""
			(print (list (typep (geom:box '(1 2 3)) 'standard-object)
			             (typecase (make-condition 'usocket:timeout-error) (error :error) (t :other))
			             (etypecase (make-condition 'rontolisp:wit-error) (warning :warning) (error :error))
			             (check-type (first (list (make-instance 'asdf:system))) standard-object)))
			""", "(T :ERROR :ERROR NIL)"), new Case("""
			(let ((log nil))
			  (flet ((note (tag) (lambda (c) (declare (ignore c)) (push tag log)))
			         (made (type) (make-condition type)))
			    (handler-case (handler-bind ((error (note :bind))) (error 'usocket:timeout-error))
			      (error () (push :case log)))
			    (handler-bind ((error (note :outer)))
			      (handler-case (asdf:find-system :no-such-system)
			        (error () (push :inner log))))
			    (handler-case (error (made 'rontolisp:wit-error))
			      (rontolisp:wit-error () (push :wit log))))
			  (print (reverse log)))
			""", "(:BIND :CASE :INNER :WIT)"));

	/** The programs over {@code objc:} names, for the interpreter and the JVM. */
	public static final List<Case> OBJC_CASES = List.of(new Case("""
			(print (list (handler-case (progn (defmethod objc:objc-object-destroyed (x y) (list x y)) :defined)
			               (program-error () :incongruent))
			             (typep 1 'objc:objc-object-pointer)))
			""", "(:INCONGRUENT NIL)"), new Case("""
			(print (ctypecase (first (list (make-condition 'objc:ns-error))) (error :error) (t :other)))
			""", ":ERROR"), new Case("""
			(flet ((made (type) (make-condition type)))
			  (print (list (signal (made 'objc:ns-error))
			               (handler-case (error (made 'objc:ns-error))
			                 (objc:objc-exception () :exception)
			                 (error () :error)))))
			""", "(NIL :ERROR)"));

}
