package am.ik.rontolisp;

import java.util.Map;

/**
 * Programs that signal an UNCAUGHT {@code (error <computed type> initargs...)} and catch
 * nothing anywhere. The compile paths lower such a call to the shared
 * {@code %error-runtime} dispatch, whose per-class helper reads every initarg slot out of
 * the call's plist; the report must still name the initargs the call PASSED, and a
 * {@code :format-control} only when the call passed one -- the text the literal call, and
 * the interpreter, print, which for a control that is neither a string nor a function is
 * the condition's own, a list one included. What designates no condition reports its
 * {@code type-error}. A {@code cerror} is that call behind its control, these programs
 * establishing no restart. Shared by the backend suites, so every backend is held to one
 * expected line; the {@code ci-spec.yaml} standalone
 * {@code uncaught-computed-condition-type-report} case pins the first program on the
 * native binary.
 */
public final class ComputedConditionTypeReportFixture {

	private ComputedConditionTypeReportFixture() {
	}

	/** Each program, mapped to its first line of standard error on every backend. */
	public static final Map<String, String> PROGRAMS = Map.of("""
			(defun uc-boom (ty) (error ty :code 42))
			(uc-boom 'parse-error)
			""", "Unhandled condition: Condition (PARSE-ERROR :CODE 42) was signalled.", """
			(defun uc-boom (ty) (error ty :datum 1 :expected-type 'string))
			(uc-boom 'type-error)
			""", "Unhandled condition: The value 1 is not of type STRING", """
			(define-condition uc-two-slots (error) ((a :initarg :a) (b :initarg :b)))
			(defun uc-boom (ty) (error ty :b 42))
			(uc-boom 'uc-two-slots)
			""", "Unhandled condition: Condition (UC-TWO-SLOTS :B 42) was signalled.", """
			(defun uc-boom (ty) (error ty :format-control "given ~a" :format-arguments (list 1)))
			(uc-boom 'simple-error)
			""", "Unhandled condition: given 1", """
			(defun uc-boom (ty) (error ty :format-control '(1 2)))
			(uc-boom 'simple-error)
			""", "Unhandled condition: #<SIMPLE-ERROR :FORMAT-CONTROL (1 2) :FORMAT-ARGUMENTS NIL>", """
			(define-condition uc-reported (error) ((text :initarg :text :reader uc-reported-text))
			  (:report (lambda (c s) (format s "reported: ~a" (uc-reported-text c)))))
			(defun uc-boom (ty) (error ty :text "pw"))
			(uc-boom 'uc-reported)
			""", "Unhandled condition: reported: pw", """
			(defun uc-boom (ty) (error ty))
			(uc-boom 'parse-error)
			""", "Unhandled condition: Condition (PARSE-ERROR) was signalled.", """
			(defun uc-boom (ty) (error ty :code 42))
			(uc-boom 'uc-no-such-class)
			""", "Unhandled condition: The value UC-NO-SUCH-CLASS is not of type CONDITION", """
			(defun uc-boom (ty) (error ty :code 42))
			(uc-boom 5)
			""", "Unhandled condition: The value 5 is not of type CONDITION", """
			(defvar *uc-evaluated* nil)
			(defun uc-boom (ty)
			  (cerror (progn (push :control *uc-evaluated*) "Go on.") ty :after *uc-evaluated*))
			(uc-boom 'parse-error)
			""", "Unhandled condition: Condition (PARSE-ERROR :AFTER (:CONTROL)) was signalled.");

}
