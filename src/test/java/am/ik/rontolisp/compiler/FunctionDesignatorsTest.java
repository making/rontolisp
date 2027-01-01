package am.ik.rontolisp.compiler;

import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The compile paths' one spelling of a built-in's function value: every gate that injects
 * a reference-gated wrapper scans for {@code (function name)}, so a quoted designator and
 * a literal {@code (symbol-function 'name)} of such a built-in are rewritten to it before
 * any gate runs.
 */
class FunctionDesignatorsTest {

	@Test
	void aLiteralSymbolFunctionOfAReferenceGatedBuiltinIsItsFunctionForm() {
		assertThat(normalized("(list (symbol-function 'format) (fdefinition 'arrayp) (funcall 'arrayp 1))"))
			.isEqualTo("(LIST #'FORMAT #'ARRAYP (FUNCALL #'ARRAYP 1))");
		// A catalog wrapper is injected whatever the spelling, and a program's own
		// function is not a built-in.
		assertThat(normalized("(list (symbol-function 'car) (symbol-function 'my-fn))"))
			.isEqualTo("(LIST (SYMBOL-FUNCTION 'CAR) (SYMBOL-FUNCTION 'MY-FN))");
	}

	@Test
	void aSymbolFunctionPlaceAndALocalBindingAreLeftAlone() {
		assertThat(normalized("(setf (symbol-function 'format) (symbol-function 'arrayp))"))
			.isEqualTo("(SETF (SYMBOL-FUNCTION 'FORMAT) #'ARRAYP)");
		assertThat(normalized("(psetf (fdefinition 'arrayp) (fdefinition 'format))"))
			.isEqualTo("(PSETF (FDEFINITION 'ARRAYP) #'FORMAT)");
		assertThat(normalized("(flet ((format (x) x)) (symbol-function 'format))"))
			.isEqualTo("(FLET ((FORMAT (X) X)) (SYMBOL-FUNCTION 'FORMAT))");
	}

	@Test
	void aQuotedSetfFunctionNameIsTheWritersInternalName() {
		assertThat(normalized("(list (fdefinition '(setf box)) (fboundp '(setf box)) (fmakunbound '(setf box)))"))
			.isEqualTo("(LIST #'(SETF BOX) (FBOUNDP '|%setf-BOX|) (PROGN (FMAKUNBOUND '|%setf-BOX|) '(SETF BOX)))");
		assertThat(normalized("(setf (fdefinition '(setf box)) #'list)"))
			.isEqualTo("(SETF (FDEFINITION '|%setf-BOX|) #'LIST)");
		// A computed name, and a list that names no function, stay as written.
		assertThat(normalized("(list (fboundp (list 'setf 'box)) (fboundp '(box)))"))
			.isEqualTo("(LIST (FBOUNDP (LIST 'SETF 'BOX)) (FBOUNDP '(BOX)))");
	}

	@Test
	void aGatedBuiltinOnlyDataNamesGetsItsReferenceWhereDataCanBecomeACall() {
		// A computed call can reach a symbol held in quoted data, so the gated aref gets
		// the #'aref every gate reads; the composition cadr gets a wrapper from
		// dataCalledNames instead, and a program that cannot call data, or names no
		// gated built-in in it -- a type or slot name is no function -- comes back as
		// itself.
		for (String source : List.of("(defvar *r* '((aref x) (cadr x) (car x))) (print (funcall (caar *r*) #(1) 0))",
				"(defvar *r* '((x . aref) #(cadr car))) (print (find 1 *l* :key (cdar *r*)))",
				"(defvar *r* #(aref (cadr))) (print (merge 'list *l* *m* (aref *r* 0)))",
				"(defvar *r* '(aref cadr)) (print (funcall #'find 1 *l* :test (car *r*)))")) {
			List<LispVal> program = FunctionDesignators
				.normalizeBuiltinDesignators(LispReader.readAllFromString(source));
			assertThat(program).as(source).hasSize(3);
			assertThat(program.getLast().print()).as(source).isEqualTo("#'AREF");
			assertThat(FunctionDesignators.dataCalledNames(program)).as(source)
				.containsExactlyInAnyOrder("AREF", "CADR");
		}
		for (String unchanged : List.of("(defvar *r* '((aref x) (cadr x))) (print (aref #(1) 0))",
				"(defvar *r* '((aref x))) (print (find 1 *l* :key 'car :test #'eql))",
				"(defvar *r* '((car x))) (print (funcall (caar *r*) (slot-value *r* 'log) (typep 1 'complex)))",
				"(defvar *r* '((car x))) (assert (funcall (caar *r*) *r*) () 'error)")) {
			List<LispVal> read = LispReader.readAllFromString(unchanged);
			assertThat(FunctionDesignators.normalizeBuiltinDesignators(read)).isSameAs(read);
		}
	}

	@Test
	void aBuiltinOnlyDataNamesIsReferencedForTheHelpersItsValueNeeds() {
		// make-hash-table's :test and format's string destination come with a helper a
		// splice selects by the reference; a widened one needs it only for a call that
		// can pass more than one argument.
		assertThat(referenced("(defvar *r* '((:a . make-hash-table) (:b write-to-string)))",
				"(funcall (cdar *r*) :test 'eq)"))
			.containsExactly("#'MAKE-HASH-TABLE", "#'WRITE-TO-STRING");
		assertThat(referenced("(defvar *r* #(format write-to-string))", "(mapcar (aref *r* 1) '(1 2))"))
			.containsExactly("#'FORMAT");
		assertThat(referenced("(defvar *r* '(make-array read-line))", "(apply (car *r*) '(1 :initial-element 2))"))
			.containsExactly("#'MAKE-ARRAY", "#'READ-LINE");
		// No call takes a designator from data; the names are a package's, not a table's.
		assertThat(referenced("(defvar *r* '(make-hash-table format))", "(make-hash-table)", "(print #'make-array)"))
			.isEmpty();
		assertThat(referenced("(export '(make-hash-table format))", "(funcall *f* 1 2)",
				"(defpackage :p (:export quote make-array read-line))"))
			.isEmpty();
		// The (setf name) function of an accessor is a library's too: owed to each one
		// quoted data names where the program builds such a name.
		assertThat(referenced("(defun f (x) (fdefinition (list 'setf x)))", "(print (list (f 'car) (f 'nth)))"))
			.containsExactly("'((SETF NTH) (SETF CAR))");
		assertThat(referenced("(defun f (x) (fdefinition x))", "(print (list (f 'car) (car '(nth))))")).isEmpty();
	}

	private static List<String> referenced(String... forms) {
		List<LispVal> read = LispReader.readAllFromString(String.join(" ", forms));
		List<LispVal> program = FunctionDesignators.referenceForSplices(read, Set.of("CAR", "CDR", "NTH"));
		return program.subList(read.size(), program.size()).stream().map(LispVal::print).toList();
	}

	private static String normalized(String source) {
		List<LispVal> program = FunctionDesignators.normalizeBuiltinDesignators(LispReader.readAllFromString(source));
		return program.getFirst().print();
	}

}
