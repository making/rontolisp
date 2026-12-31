package am.ik.rontolisp.compiler;

import java.util.List;
import java.util.Map;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.LispReader;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the outlining retry loop asks the next compile for: only a budget whose cut
 * differs from the one the measuring compile used, because a compile of the same forms
 * measures the same size (.kb/hot-path-method-size.md).
 */
class AstOutlinerTest {

	private static final int FIRST_TARGET = 6000;

	private static final int FLOOR_TARGET = 2000;

	/** {@code (setq acc (+ acc (car (list k 0))))}: twelve nodes, too small to move. */
	private static String statement(int k) {
		return "(setq acc (+ acc (car (list " + k + " 0))))";
	}

	/** A progn of ten statements: 122 nodes, big enough to move. */
	private static String group(int from) {
		StringBuilder sb = new StringBuilder("(progn");
		for (int k = from; k < from + 10; k++) {
			sb.append(' ').append(statement(k));
		}
		return sb.append(')').toString();
	}

	private static List<LispVal> program(String body) {
		return LispReader.readAllFromString("(defun f (x) " + body + ")");
	}

	/** A call no position of which is cut: its operator is not on the whitelist. */
	private static String opaqueCall(int arguments) {
		StringBuilder sb = new StringBuilder("(opaque");
		for (int k = 0; k < arguments; k++) {
			sb.append(' ').append(statement(k));
		}
		return sb.append(')').toString();
	}

	private static List<LispVal> topProgram(String form) {
		return LispReader.readAllFromString(form);
	}

	/** Eight big case arms under one call: the top-level f64 shape. */
	private static String topCaseForm() {
		StringBuilder sb = new StringBuilder("(print (case k");
		for (int b = 0; b < 8; b++) {
			sb.append(" (").append(b).append(' ').append(group(b * 10)).append(')');
		}
		return sb.append("))").toString();
	}

	@Test
	void aFunctionNoBudgetCanCutIsNeverAskedFor() {
		// No position the walker knows to be evaluated, so the first target cuts nothing
		// -- and the compile that would have learned that is skipped.
		AstOutliner.Result uncut = AstOutliner.outline(program(opaqueCall(300)), Map.of());
		assertThat(uncut.nextBudget("F", 20000, null, FIRST_TARGET, FLOOR_TARGET)).isNull();
	}

	@Test
	void aTighterTargetThatCutsTheSameFormsIsNotAskedFor() {
		// Measured so large that every target's node budget is the pass's minimum: the
		// first cut moves two of the four groups, and no tighter target can differ.
		List<LispVal> program = program(
				"(progn " + group(0) + " " + group(10) + " " + group(20) + " " + group(30) + ")");
		AstOutliner.Result uncut = AstOutliner.outline(program, Map.of());
		AstOutliner.Budget first = uncut.nextBudget("F", 100000, null, FIRST_TARGET, FLOOR_TARGET);
		assertThat(first).isEqualTo(new AstOutliner.Budget(100000, FIRST_TARGET));
		AstOutliner.Result cut = AstOutliner.outline(program, Map.of("F", first));
		assertThat(cut.outlined()).containsExactly("F");
		assertThat(cut.nextBudget("F", 90000, first, FIRST_TARGET, FLOOR_TARGET)).isNull();
	}

	@Test
	void aFlatCondOrListOrAChainOfIfsIsCutIntoAChainOfRuns() {
		// Clauses or arguments each too small to move: the clause or argument list is
		// cut instead, and every piece but the last ends in what calls the next -- a
		// (t ...) clause, a list* tail.
		StringBuilder cond = new StringBuilder("(cond");
		StringBuilder list = new StringBuilder("(list");
		for (int k = 0; k < 100; k++) {
			cond.append(" ((eql x ").append(k).append(") ").append(statement(k)).append(')');
			list.append(" (+ x ").append(statement(k)).append(')');
		}
		String cut = AstOutliner
			.outline(program(cond.append(')').toString()), Map.of("F", new AstOutliner.Budget(12000, FIRST_TARGET)))
			.program()
			.get(0)
			.print();
		assertThat(cut).contains("(T (LET ((|__outlined_").contains("((EQL X 0)").contains("((EQL X 99)");
		cut = AstOutliner
			.outline(program(list.append(')').toString()), Map.of("F", new AstOutliner.Budget(12000, FIRST_TARGET)))
			.program()
			.get(0)
			.print();
		assertThat(cut).startsWith("(DEFUN F (X) (LIST* (+ X (SETQ ACC (+ ACC (CAR (LIST 0 0)))))")
			.contains("(LET ((|__outlined_")
			.contains("(LIST (+ X")
			.contains("(LIST 99 0)")
			.doesNotContain("(LET ((|__outlined_0| (LAMBDA () (+ X");
		// a chain of ifs, each in the else arm of the one before, into runs of half a
		// method and more, not into a closure an arm
		StringBuilder chain = new StringBuilder();
		for (int k = 0; k < 100; k++) {
			chain.append("(if (eql x ").append(k).append(") ").append(statement(k)).append(' ');
		}
		LispVal runs = AstOutliner
			.outline(program(chain.append("nil").append(")".repeat(100)).toString()),
					Map.of("F", new AstOutliner.Budget(12000, FIRST_TARGET)))
			.program()
			.get(0);
		assertThat(lambdas(runs)).isEqualTo(2);
	}

	private static int lambdas(LispVal form) {
		int count = 0;
		LispVal rest = form;
		for (; rest instanceof LispCons cons; rest = cons.cdr()) {
			count += (cons.car() instanceof LispSymbol head && head.name().equals("LAMBDA") ? 1 : 0)
					+ lambdas(cons.car());
		}
		return count;
	}

	@Test
	void aTighterTargetThatCutsMoreIsAskedForAndTheSequenceEndsAtTheFloor() {
		// Ten movable groups: each tighter target moves more of them, until the node
		// budget reaches its own minimum and the last target changes nothing.
		StringBuilder body = new StringBuilder("(progn");
		for (int g = 0; g < 10; g++) {
			body.append(' ').append(group(g * 10));
		}
		List<LispVal> program = program(body.append(')').toString());
		AstOutliner.Budget first = AstOutliner.outline(program, Map.of())
			.nextBudget("F", 12000, null, FIRST_TARGET, FLOOR_TARGET);
		assertThat(first).isEqualTo(new AstOutliner.Budget(12000, 6000));
		AstOutliner.Budget second = AstOutliner.outline(program, Map.of("F", first))
			.nextBudget("F", 9000, first, FIRST_TARGET, FLOOR_TARGET);
		assertThat(second).isEqualTo(new AstOutliner.Budget(12000, 4000));
		AstOutliner.Budget third = AstOutliner.outline(program, Map.of("F", second))
			.nextBudget("F", 8500, second, FIRST_TARGET, FLOOR_TARGET);
		// 2666 bytes is the first target whose node budget is the floor; 1777 is the
		// same floor, so the sequence stops after it.
		assertThat(third).isEqualTo(new AstOutliner.Budget(12000, 2666));
		assertThat(AstOutliner.outline(program, Map.of("F", third))
			.nextBudget("F", 8200, third, FIRST_TARGET, FLOOR_TARGET)).isNull();
	}

	@Test
	void aTopLevelCallReachesTheBranchBuriedUnderIt() {
		// The f64 shape: one top-level (print (case ...)) whose decision tree is one
		// call's argument. The call's arguments are evaluated positions, so the case
		// -- and then its arms -- move into methods of their own.
		List<LispVal> program = topProgram(topCaseForm());
		AstOutliner.Result cut = AstOutliner.outlineTopLevel(program, Map.of(0, new AstOutliner.Budget(70000, 24000)));
		assertThat(cut.outlinedTop()).containsExactly(0);
		String printed = cut.program().get(0).print();
		assertThat(printed).contains("__outlined_").contains("(CASE K");
	}

	@Test
	void aTopLevelFormOfSmallPartsIsLeftWholeUnlessItIsARunOfStatements() {
		// Each argument below the smallest piece worth a method: wrapping one would
		// cost more than it buys, so the call is left whole and no budget asks for a
		// re-compile. A let of small statements has nothing to cut inside either, but its
		// body is a run the tail-spine splitter cuts once the form is a method body of
		// its
		// own (coalton's environment updates, a statement each in one let).
		List<LispVal> program = topProgram("(print (opaque " + statement(0) + " " + statement(1) + "))");
		AstOutliner.Result cut = AstOutliner.outlineTopLevel(program, Map.of(0, new AstOutliner.Budget(70000, 24000)));
		assertThat(cut.outlinedTop()).isEmpty();
		assertThat(cut.nextTopBudget(0, 70000, null, 24000, 8000, 0)).isNull();
		AstOutliner.Result run = AstOutliner.outlineTopLevel(
				topProgram("(let ((acc 0)) " + statement(0) + " " + statement(1) + " (print acc))"),
				Map.of(0, new AstOutliner.Budget(70000, 24000)));
		assertThat(run.outlinedTop()).containsExactly(0);
		assertThat(run.program().get(0).print()).startsWith("(LET ((|__outlined_0| (LAMBDA NIL (LET ((ACC 0))");
		// A vector of elements each its push is such a call, whole while it fits a
		// method alone. One that fits no method is its elements' stores, a run of
		// statements as well: the call's 1,002 nodes of the form's 1,005 are estimated
		// at 69,791 of the 70,000 bytes measured.
		List<LispVal> table = topProgram("(setq v (vector" + " k".repeat(1000) + "))");
		AstOutliner.Result whole = AstOutliner.outlineTopLevel(table, Map.of(0, new AstOutliner.Budget(70000, 24000)));
		assertThat(whole.outlinedTop()).isEmpty();
		assertThat(whole.nextTopBudget(0, 70000, null, 24000, 8000, 0)).isNull();
		assertThat(whole.nextTopBudget(0, 70000, null, 24000, 8000, 69792)).isNull();
		AstOutliner.Budget stores = whole.nextTopBudget(0, 70000, null, 24000, 8000, 69791);
		assertThat(stores).isEqualTo(new AstOutliner.Budget(70000, 24000, 69791));
		assertThat(AstOutliner.outlineTopLevel(table, Map.of(0, stores)).program().get(0).print())
			.startsWith("(SETQ V (LET ((|__outlined_0| (LAMBDA NIL (LET ((|__vector_v| (MAKE-ARRAY 1000)))"
					+ " (%ASET |__vector_v| 0 K) (%ASET |__vector_v| 1 K)")
			.endsWith("(%ASET |__vector_v| 999 K) |__vector_v|)))) (FUNCALL |__outlined_0|)))");
	}

	@Test
	void aTopLevelFormWithALexicalExitIsLeftWhole() {
		// The cut runs after the exit lowering, so a form a go or return-from leaves
		// cannot pay for a fresh lambda around a piece of it: it stays whole and keeps
		// the loud over-limit report it has today.
		StringBuilder sb = new StringBuilder("(block done (progn");
		for (int k = 0; k < 60; k++) {
			sb.append(' ').append(group(k * 10));
		}
		sb.append(" (return-from done 'hit)))");
		List<LispVal> program = topProgram(sb.toString());
		AstOutliner.Result cut = AstOutliner.outlineTopLevel(program, Map.of(0, new AstOutliner.Budget(70000, 24000)));
		assertThat(cut.outlinedTop()).isEmpty();
		assertThat(cut.nextTopBudget(0, 70000, null, 24000, 8000, 0)).isNull();
	}

	@Test
	void aTopLevelQuotedDatumIsNeverReadAsCode() {
		// quote's positions are data however large: denying the head keeps a huge
		// literal from being wrapped into a lambda that would evaluate it.
		StringBuilder sb = new StringBuilder("'(a");
		for (int k = 0; k < 500; k++) {
			sb.append(" (").append(k).append(" . ").append(k + 1).append(')');
		}
		sb.append(')');
		List<LispVal> program = topProgram(sb.toString());
		AstOutliner.Result cut = AstOutliner.outlineTopLevel(program, Map.of(0, new AstOutliner.Budget(70000, 24000)));
		assertThat(cut.outlinedTop()).isEmpty();
		assertThat(cut.nextTopBudget(0, 70000, null, 24000, 8000, 0)).isNull();
	}

	@Test
	void aTopLevelSetfOrBindingValueIsCutButItsPlaceOrVariableIsNot() {
		// (setf place value), (let ((variable value)) ...): the value is evaluated, the
		// place and the variable are not. The value is two uncuttable-but-large calls in
		// a progn, so no cut inside it fits and the whole value moves out; the place and
		// the variable stay exactly where they were.
		String value = "(progn " + opaqueCall(300) + " " + opaqueCall(300) + ")";
		Map.of("(setf (aref arr 0) " + value + ")", "(SETF (AREF ARR 0) (LET ((|__outlined_",
				"(let* ((v " + value + ")) (print v))", "(LET* ((V (LET ((|__outlined_")
			.forEach((form, cutForm) -> {
				AstOutliner.Result cut = AstOutliner.outlineTopLevel(topProgram(form),
						Map.of(0, new AstOutliner.Budget(70000, 24000)));
				assertThat(cut.outlinedTop()).containsExactly(0);
				assertThat(cut.program().get(0).print()).startsWith(cutForm);
			});
	}

}
