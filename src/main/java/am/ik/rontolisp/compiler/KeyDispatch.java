package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * A dispatch of a variable's value over integer keys, as the compilers see it: the
 * else-chain {@code (if (eql v K1) A1 (if (eql v K2) A2 ... MISS))} a {@code case} over
 * integers, a Java {@code switch} and the Java front end's tables over class objects and
 * uses spell, an arm's test an {@code or} of such tests where several keys share it --
 * {@code (let ((g (eql v K1))) (if g g (eql v K2)))}, the {@code or}'s expansion. The AST
 * keeps the chain -- every pass reads ordinary {@code if}s -- and a backend that
 * recognises it here may select the arm by a table over the keys instead of a test per
 * key ({@code .kb/optimize-dead-code-elimination.md}, "A chain over integer keys").
 * <p>
 * The chain's tests run in order and stop at the first match, and none has an effect, so
 * a key an earlier arm already tests is dead in a later one and is dropped -- an arm left
 * with no key is never selected and is dropped with it; the rest may be tested in any
 * order.
 *
 * @param subject the variable every test reads
 * @param keys each arm's keys, the chain's order, no key in two arms
 * @param arms the form each arm answers, parallel to {@code keys}
 * @param miss the form a value matching no key answers
 * @param levels how many {@code if}s of the chain the dispatch stands for
 * @param tests how many key tests the chain spells, the dead ones counted
 */
public record KeyDispatch(LispSymbol subject, List<long[]> keys, List<LispVal> arms, LispVal miss, int levels,
		int tests) {

	/**
	 * The dispatch {@code form} heads, or null when its test is no key test of a
	 * variable.
	 * @param form an {@code if} form
	 * @return the dispatch, at least one arm
	 */
	public static @Nullable KeyDispatch match(LispCons form) {
		LispSymbol subject = null;
		List<long[]> keys = new ArrayList<>();
		List<LispVal> arms = new ArrayList<>();
		Set<Long> seen = new HashSet<>();
		int levels = 0;
		int tests = 0;
		LispVal cur = form;
		while (cur instanceof LispCons cons && cons.car() instanceof LispSymbol head && LispNames.IF.equals(head.name())
				&& cons.isProperList()) {
			List<LispVal> parts = cons.toList();
			if (parts.size() < 3 || parts.size() > 4) {
				break;
			}
			List<Long> tested = new ArrayList<>();
			LispSymbol variable = testedKeys(parts.get(1), subject, tested);
			if (variable == null) {
				break;
			}
			subject = variable;
			levels++;
			tests += tested.size();
			List<Long> live = new ArrayList<>();
			for (long key : tested) {
				if (seen.add(key)) {
					live.add(key);
				}
			}
			if (!live.isEmpty()) {
				long[] own = new long[live.size()];
				for (int i = 0; i < own.length; i++) {
					own[i] = live.get(i);
				}
				keys.add(own);
				arms.add(parts.get(2));
			}
			cur = parts.size() > 3 ? parts.get(3) : LispNil.INSTANCE;
		}
		return subject == null || arms.isEmpty() ? null : new KeyDispatch(subject, keys, arms, cur, levels, tests);
	}

	/**
	 * The variable a test compares with integer keys, adding the keys to {@code into}:
	 * {@code (eql v K)}, {@code (eq v K)} (one predicate, {@code .kb/eq-numbers.md}), the
	 * key first or quoted alike, or an {@code or} of such tests of one variable --
	 * spelled {@code (or ..)} or expanded. Null, {@code into} in any state, for any other
	 * test, or one of another variable than {@code subject} when given.
	 */
	private static @Nullable LispSymbol testedKeys(LispVal test, @Nullable LispSymbol subject, List<Long> into) {
		if (!(test instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			return null;
		}
		List<LispVal> parts = cons.toList();
		switch (head.name()) {
			case LispNames.EQL, LispNames.EQ_GENERAL -> {
				if (parts.size() != 3) {
					return null;
				}
				Long key = key(parts.get(2));
				LispVal variable = parts.get(1);
				if (key == null) {
					key = key(parts.get(1));
					variable = parts.get(2);
				}
				if (key == null || !(variable instanceof LispSymbol v) || v.isKeyword()
						|| subject != null && !subject.name().equals(v.name())) {
					return null;
				}
				into.add(key);
				return v;
			}
			case LispNames.OR -> {
				LispSymbol variable = subject;
				for (LispVal each : parts.subList(1, parts.size())) {
					variable = testedKeys(each, variable, into);
					if (variable == null) {
						return null;
					}
				}
				return variable;
			}
			case LispNames.LET -> {
				// (let ((g FIRST)) (if g g REST)): the or's expansion, g no subject
				if (parts.size() != 3 || !(parts.get(1) instanceof LispCons bindings) || !bindings.isProperList()
						|| bindings.toList().size() != 1 || !(bindings.car() instanceof LispCons binding)
						|| !binding.isProperList() || binding.toList().size() != 2
						|| !(binding.car() instanceof LispSymbol g) || !(parts.get(2) instanceof LispCons body)
						|| !body.isProperList() || body.toList().size() != 4
						|| !(body.car() instanceof LispSymbol ifHead) || !LispNames.IF.equals(ifHead.name())
						|| !g.equals(body.toList().get(1)) || !g.equals(body.toList().get(2))) {
					return null;
				}
				LispSymbol variable = testedKeys(binding.toList().get(1), subject, into);
				if (variable == null || variable.name().equals(g.name())) {
					return null;
				}
				return testedKeys(body.toList().get(3), variable, into);
			}
			default -> {
				return null;
			}
		}
	}

	/** The integer a key operand spells, bare or quoted, or null. */
	private static @Nullable Long key(LispVal operand) {
		LispVal value = operand;
		if (operand instanceof LispCons quote && quote.car() instanceof LispSymbol head
				&& LispNames.QUOTE.equals(head.name()) && quote.isProperList() && quote.toList().size() == 2) {
			value = quote.toList().get(1);
		}
		return value instanceof LispInteger integer ? integer.value() : null;
	}

}
