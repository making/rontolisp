package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * A dispatch of a variable's value over integer or over character keys, as the compilers
 * see it: the else-chain {@code (if (eql v K1) A1 (if (eql v K2) A2 ... MISS))} a
 * {@code case} over them, a Java {@code switch} and the Java front end's tables over
 * class objects and uses spell, an arm's test an {@code or} of such tests where several
 * keys share it -- {@code (let ((g (eql v K1))) (if g g (eql v K2)))}, the {@code or}'s
 * expansion. The AST keeps the chain -- every pass reads ordinary {@code if}s -- and a
 * backend that recognises it here may select the arm by a table over the keys instead of
 * a test per key ({@code .kb/optimize-dead-code-elimination.md}, "A chain over integer
 * keys"). No integer is {@code eql} to a character, so a chain ends, for this record,
 * where the keys change from the one to the other.
 * <p>
 * The chain's tests run in order and stop at the first match, and none has an effect, so
 * a key an earlier arm already tests is dead in a later one and is dropped -- an arm left
 * with no key is never selected and is dropped with it; the rest may be tested in any
 * order.
 *
 * @param subject the variable every test reads
 * @param characters whether the keys are characters, each its code
 * @param keys each arm's keys, the chain's order, no key in two arms
 * @param arms the form each arm answers, parallel to {@code keys}
 * @param miss the form a value matching no key answers
 * @param levels how many {@code if}s of the chain the dispatch stands for
 * @param tests how many key tests the chain spells, the dead ones counted
 */
public record KeyDispatch(LispSymbol subject, boolean characters, List<long[]> keys, List<LispVal> arms, LispVal miss,
		int levels, int tests) {

	/**
	 * The dispatch {@code form} heads, or null when its test is no key test of a
	 * variable.
	 * @param form an {@code if} form
	 * @return the dispatch, at least one arm
	 */
	public static @Nullable KeyDispatch match(LispCons form) {
		LispSymbol subject = null;
		boolean characters = false;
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
			List<LispVal> tested = new ArrayList<>();
			LispSymbol variable = testedKeys(parts.get(1), subject, KeyDispatch::key, tested);
			if (variable == null) {
				break;
			}
			boolean kind = subject == null ? tested.get(0) instanceof LispChar : characters;
			if (tested.stream().anyMatch(key -> key instanceof LispChar != kind)) {
				break;
			}
			characters = kind;
			subject = variable;
			levels++;
			tests += tested.size();
			List<Long> live = new ArrayList<>();
			for (LispVal each : tested) {
				long key = each instanceof LispChar character ? character.codePoint() : ((LispInteger) each).value();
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
		return subject == null || arms.isEmpty() ? null
				: new KeyDispatch(subject, characters, keys, arms, cur, levels, tests);
	}

	/**
	 * The variable a test compares with literal symbols, characters, integers and
	 * {@code nil} alone -- what a {@code case} arm of such keys asks -- adding each
	 * literal, as it is spelled, to {@code into}.
	 * @param test the test form
	 * @param into takes the operands
	 * @return the variable, or null, {@code into} in any state, for any other test
	 */
	public static @Nullable LispSymbol testedLiterals(LispVal test, List<LispVal> into) {
		return testedKeys(test, null, operand -> {
			LispVal value = unquoted(operand);
			return key(value) != null || value instanceof LispNil || value instanceof LispTrue
					|| value instanceof LispSymbol symbol && (value != operand || symbol.isKeyword()) ? operand : null;
		}, into);
	}

	/**
	 * The variable a test compares with literals, adding what {@code key} makes of each
	 * to {@code into}: {@code (eql v K)}, {@code (eq v K)} (one predicate,
	 * {@code .kb/eq-numbers.md}), the key first alike, or an {@code or} of such tests of
	 * one variable -- spelled {@code (or ..)} or expanded. Null, {@code into} in any
	 * state, for any other test, or one of another variable than {@code subject} when
	 * given.
	 */
	private static @Nullable LispSymbol testedKeys(LispVal test, @Nullable LispSymbol subject,
			Function<LispVal, @Nullable LispVal> key, List<LispVal> into) {
		if (!(test instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			return null;
		}
		List<LispVal> parts = cons.toList();
		switch (head.name()) {
			case LispNames.EQL, LispNames.EQ_GENERAL -> {
				if (parts.size() != 3) {
					return null;
				}
				LispVal found = key.apply(parts.get(2));
				LispVal variable = parts.get(1);
				if (found == null) {
					found = key.apply(parts.get(1));
					variable = parts.get(2);
				}
				if (found == null || !(variable instanceof LispSymbol v) || v.isKeyword()
						|| subject != null && !subject.name().equals(v.name())) {
					return null;
				}
				into.add(found);
				return v;
			}
			case LispNames.OR -> {
				LispSymbol variable = subject;
				for (LispVal each : parts.subList(1, parts.size())) {
					variable = testedKeys(each, variable, key, into);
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
				LispSymbol variable = testedKeys(binding.toList().get(1), subject, key, into);
				if (variable == null || variable.name().equals(g.name())) {
					return null;
				}
				return testedKeys(body.toList().get(3), variable, key, into);
			}
			default -> {
				return null;
			}
		}
	}

	/** The integer or character a key operand spells, bare or quoted, or null. */
	private static @Nullable LispVal key(LispVal operand) {
		LispVal value = unquoted(operand);
		return value instanceof LispInteger || value instanceof LispChar ? value : null;
	}

	private static LispVal unquoted(LispVal operand) {
		return operand instanceof LispCons quote && quote.car() instanceof LispSymbol head
				&& LispNames.isQuote(head.name()) && quote.isProperList() && quote.toList().size() == 2
						? quote.toList().get(1) : operand;
	}

}
