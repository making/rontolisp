package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.macro.UserMacroRows;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EvalReferencesTest {

	private static Set<String> definitions(String source) {
		Set<String> names = new TreeSet<>();
		for (LispVal form : EvalReferences.process(LispReader.readAllFromString(source))) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& LispNames.DEFUN.equals(head.name()) && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name) {
				names.add(name.name());
			}
		}
		return names;
	}

	private static Set<String> references(String source) {
		Set<String> names = new TreeSet<>();
		for (LispVal form : EvalReferences.process(LispReader.readAllFromString(source))) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& LispNames.FUNCTION.equals(head.name()) && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name) {
				names.add(name.name());
			}
		}
		return names;
	}

	@Test
	void aProgramWhoseFormsSpellNoMacroCarriesNoTable() {
		List<LispVal> program = LispReader.readAllFromString("(print (eval '(+ 1 2)))");
		assertThat(EvalReferences.process(program)).isSameAs(program);
		// A string spelling a built-in is no name where nothing turns a string into one.
		program = LispReader.readAllFromString("(print \"make-hash-table\")");
		assertThat(EvalReferences.process(program)).isSameAs(program);
	}

	@Test
	void aBuiltInAStringSpellsBesideANameProducerIsReferenced() {
		assertThat(references("(funcall (read-from-string \"make-hash-table\") :test 'eql)"))
			.containsExactly("MAKE-HASH-TABLE");
		// intern keeps a string's case, so "aref" names |aref|, no built-in.
		assertThat(references("(funcall (intern \"MAKE-ARRAY\") 2) (print \"aref\")")).containsExactly("MAKE-ARRAY");
		// The text read-from-string reads is read token by token.
		assertThat(references("(eval (read-from-string \"(cl:make-hash-table :test 'eql)\"))"))
			.contains("MAKE-HASH-TABLE");
		// make-hash-table reads its :test only beside the helper a reference selects, so
		// a form spelling it as data, and any form read at run time, references it too.
		assertThat(references("(eval '(make-hash-table :test 'eq))")).containsExactly("MAKE-HASH-TABLE");
		assertThat(references("(eval (read))")).contains("MAKE-HASH-TABLE");
	}

	@Test
	void aMacroBringsItsRowAndWhatItExpandsTo() {
		assertThat(definitions("(eval '(prog2 1 2 3))")).contains(LispNames.EVAL_EXPANSION, "%EVAL-ROW-PROG2",
				"%EVAL-ROW-PROG1");
		assertThat(definitions("(eval (list 'incf 'x))")).contains("%EVAL-ROW-INCF");
		assertThat(definitions("(compile nil '(lambda () (let* ((a 1)) a)))")).contains("%EVAL-ROW-LET*");
	}

	@Test
	void aMacroOfTheProgramIsCarriedWhenAFormSpellsItOrIsReadAtRunTime() {
		UserMacroRows macros = new UserMacroRows() {
			public Set<String> names() {
				return Set.of("M", "N", "LIB", "APP::M");
			}

			public Set<String> programNames() {
				return Set.of("M", "N", "APP::M");
			}

			public LispVal row(String name, String rowName) {
				return LispReader.readAllFromString("(defun " + rowName + " (args env) (list 'n args))").get(0);
			}

			public LispVal trailing(LispVal form) {
				return form;
			}
		};
		// m's row spells n, so n comes along; a library's lib is no spelling of the
		// program's, and another package's m is another macro.
		assertThat(rows("(eval (list 'm 1))", macros)).containsExactly("%EVAL-USER-ROW-0", "%EVAL-USER-ROW-1");
		assertThat(rows("(defpackage :app (:use :cl)) (in-package :app) (eval (list 'm 1))", macros))
			.containsExactly("%EVAL-USER-ROW-0", "%EVAL-USER-ROW-1", "%EVAL-USER-ROW-2");
		assertThat(rows("(eval (read))", macros)).containsExactly("%EVAL-USER-ROW-0", "%EVAL-USER-ROW-1",
				"%EVAL-USER-ROW-2");
	}

	private static List<String> rows(String source, UserMacroRows macros) {
		List<String> rows = new ArrayList<>();
		for (LispVal form : EvalReferences.process(LispReader.readAllFromString(source), macros)) {
			if (form instanceof LispCons cons && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name && name.name().startsWith("%EVAL-USER-ROW-")) {
				rows.add(name.name());
			}
		}
		return rows;
	}

	@Test
	void anIterationReachesTheCatchOfABlockOnlyWhenItsFormsSpellAnExit() {
		assertThat(definitions("(eval '(dolist (x '(1)) x))")).contains("%EVAL-ROW-DOLIST")
			.doesNotContain("%EVAL-ROW-BLOCK", "%EVAL-CATCH");
		assertThat(definitions("(eval '(dolist (x '(1)) (return x)))")).contains("%EVAL-ROW-RETURN", "%EVAL-CATCH");
	}

	@Test
	void aLetAsksWhetherItBindsASpecialOnlyWhenItCanBindOne() {
		assertThat(definitions("(eval '(let ((x 1)) x))")).isEmpty();
		assertThat(definitions("(eval '(let ((*x* 1)) *x*))")).contains(LispNames.EVAL_SPECIAL_LET);
		assertThat(definitions("(defvar y 1) (eval '(let ((y 2)) y))")).contains(LispNames.EVAL_SPECIAL_LET);
		assertThat(definitions("(eval '(defvar *x* 1))")).contains(LispNames.EVAL_SPECIAL_LET);
	}

	@Test
	void aFormReadAtRunTimeCanReachTheWholeTable() {
		assertThat(definitions("(eval (read))")).contains(LispNames.EVAL_EXPANSION, LispNames.EVAL_PLACE_EXPANSION,
				LispNames.EVAL_SPECIAL_LET, LispNames.EVAL_ROW_FLET, "%EVAL-ROW-HANDLER-CASE");
		assertThat(definitions("(coerce (read) 'list)")).isEmpty();
	}

}
