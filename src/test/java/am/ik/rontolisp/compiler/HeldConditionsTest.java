package am.ik.rontolisp.compiler;

import java.util.List;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class HeldConditionsTest {

	/** {@code <c>} stands for the marked variable. */
	@ParameterizedTest
	@ValueSource(strings = {
			// A handler's variable.
			"(handler-case (f) (error (c) (print c) (error <c>)) (warning (w) (signal <w>)))",
			"(handler-case (f) (error (c) (cerror \"go on\" <c>)) (:no-error (c) (error c)))",
			"(handler-bind ((error (lambda (c) (when (p c) (error <c>))))) (f))",
			"(handler-bind ((error #'(lambda (c) (signal <c>))) (warning #'g)) (f))",
			// In what the handler holds, and beside another one's.
			"(defun g () (handler-case (f) (error (c) (lambda () (error <c>)))))",
			"(handler-case (f) (error (c) (handler-case (g) (error (d) (if (p) (error <c>) (error <d>))))))",
			"(handler-case (handler-case (f) (error (c) (error <c>))) (error (c) (error <c>)))",
			// Another value may be in it.
			"(handler-case (f) (error (c) (setq c 1) (error c)))",
			"(handler-case (f) (error (c) (let ((c \"text\")) (error c))))",
			"(handler-case (f) (error (c) (mapc (lambda (c) (error c)) l)))",
			"(defvar *c* nil) (handler-case (f) (error (*c*) (g) (error *c*)))",
			// Not what a handler is called with.
			"(defun h (c) (error c)) (handler-bind ((error #'h)) (f))", "(restart-case (f) (use-value (c) (error c)))",
			"(let ((c (make-condition type))) (handler-case (error c) (error () nil)))",
			// A warn asks for a warning, and arguments are for a string.
			"(handler-case (f) (error (c) (warn c) (error c 1)))",
			// Data and names.
			"(handler-case (f) (error (c) (print '(error c)) (g :error c) (let ((error c)) error)))" })
	void aHandlersVariableNothingChangesIsMarkedWhereItIsSignalled(String program) {
		List<LispVal> marked = HeldConditions
			.process(LispReader.readAllFromString(program.replaceAll("<(\\w)>", "$1")));
		assertThat(marked).extracting(LispVal::print)
			.isEqualTo(LispReader.readAllFromString(program.replaceAll("<(\\w)>", "(the rontolisp::%condition $1)"))
				.stream()
				.map(LispVal::print)
				.toList());
	}

}
