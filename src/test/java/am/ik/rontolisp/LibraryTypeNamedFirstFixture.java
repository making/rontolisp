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
 * {@code rontolisp:}). The last program names a type of three more libraries and calls no
 * function of theirs.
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
			""", "(NIL :STRING :ERROR T)"));

}
