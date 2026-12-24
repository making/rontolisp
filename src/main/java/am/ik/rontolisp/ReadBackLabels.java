package am.ik.rontolisp;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/**
 * The {@code #n=} labels of one form printed to be read back
 * ({@link RenderCycleGuard#readBack}): the nodes of its literal data reached more than
 * once. A {@code #n=} label of the source (CLHS 2.4.8.15), or a macro splicing one
 * constant into two places, shares a node or closes a circle through it, and the object
 * the program held is one object: printed as a tree it read back as two, and a circle did
 * not print at all. A labelled node prints {@code #n=} ahead of its first rendering and
 * {@code #n#} wherever it is reached again, numbered in the order they print.
 *
 * <p>
 * Only data is counted: what a {@code quote} holds, and an instance, an array or a
 * wrapped circle in code position ({@link LispCircularLiteral}). Code two places of a
 * form share prints twice and reads back as two copies that run alike, but every place of
 * it is a reference of the data it holds, so the count walks code as the printer does, a
 * shared cell again each time. The one form counted is a {@code load-time-value}: it is
 * evaluated once, so the form in two places is one object and two copies of it are two.
 */
public final class ReadBackLabels {

	/** A labelled node's number, 0 until it is first printed. */
	private final Map<LispVal, Integer> numbers;

	private int printed;

	private ReadBackLabels(Map<LispVal, Integer> numbers) {
		this.numbers = numbers;
	}

	/**
	 * Finds the nodes of a form's literal data that are reached more than once.
	 * @param form the form as it is about to print
	 * @return its labels, none of them printed yet
	 */
	public static ReadBackLabels of(LispVal form) {
		Map<LispVal, Integer> reached = new IdentityHashMap<>();
		Map<LispVal, Integer> numbers = new IdentityHashMap<>();
		Deque<LispVal> code = new ArrayDeque<>();
		Deque<LispVal> data = new ArrayDeque<>();
		code.push(form);
		while (!code.isEmpty()) {
			LispVal node = code.pop();
			if (node instanceof LispCons cell) {
				LispVal quoted = quotedDatum(cell);
				if (quoted != null) {
					data.push(quoted);
				}
				else if (isLoadTimeValue(cell) && reached.merge(cell, 1, Integer::sum) > 1) {
					numbers.put(cell, 0);
				}
				else {
					code.push(cell.cdr());
					code.push(cell.car());
				}
			}
			else if (node instanceof LispCircularLiteral || isAggregate(node)) {
				data.push(node);
			}
			while (!data.isEmpty()) {
				LispVal value = LispCircularLiteral.unwrapped(data.pop());
				if (!isAggregate(value)) {
					continue;
				}
				if (reached.merge(value, 1, Integer::sum) == 1) {
					pushChildren(value, data);
				}
				else {
					numbers.put(value, 0);
				}
			}
		}
		return new ReadBackLabels(numbers);
	}

	/**
	 * What a {@code (quote datum)} form holds.
	 * @param cell a cons of code
	 * @return the datum, or {@code null} when the cons is no quote of one datum
	 */
	public static @Nullable LispVal quotedDatum(LispCons cell) {
		return cell.car() instanceof LispSymbol op && LispNames.QUOTE.equals(op.unqualifiedName())
				&& cell.cdr() instanceof LispCons held && held.cdr() instanceof LispNil ? held.car() : null;
	}

	// A (load-time-value form) is evaluated once, and the form two places of a program
	// share is one evaluation: the object a literal holding it twice was dumped as
	// (make-load-form) is one object.
	private static boolean isLoadTimeValue(LispCons cell) {
		return cell.car() instanceof LispSymbol op && LispNames.LOAD_TIME_VALUE.equals(op.unqualifiedName());
	}

	/**
	 * Whether a value has an identity a reader of its printed form gives back: a node a
	 * label can name. A class object needs none: it prints as the evaluation that answers
	 * it, the one object wherever it is read.
	 * @param value the value
	 * @return whether it is such a node
	 */
	public static boolean isAggregate(@Nullable LispVal value) {
		return value instanceof LispCons || value instanceof LispArray || value instanceof LispStructLiteral
				|| value instanceof LispFloatArray || value instanceof LispIntVector
				|| (value instanceof LispInstance instance && !instance.isNamedClass());
	}

	/**
	 * Pushes what a node's rendering renders in turn, its first child on top. A class
	 * object prints as the evaluation that answers it, and reaches nothing.
	 * @param node the node
	 * @param pending the stack
	 */
	public static void pushChildren(LispVal node, Deque<LispVal> pending) {
		switch (node) {
			case LispCons cell -> {
				pending.push(cell.cdr());
				pending.push(cell.car());
			}
			case LispArray array -> {
				LispVal[] elements = array.data();
				for (int i = elements.length - 1; i >= 0; i--) {
					if (elements[i] != null) {
						pending.push(elements[i]);
					}
				}
			}
			case LispInstance instance when instance.rendersItsSlots() -> {
				for (int i = instance.slotCount() - 1; i >= 0; i--) {
					pending.push(instance.slot(i));
				}
			}
			case LispStructLiteral literal -> {
				for (int i = literal.slotValues().size() - 1; i >= 0; i--) {
					pending.push(literal.slotValues().get(i));
				}
			}
			default -> {
			}
		}
	}

	/**
	 * Whether a value prints under a label.
	 * @param value the value
	 * @return whether it is reached more than once
	 */
	boolean names(LispVal value) {
		return this.numbers.containsKey(value);
	}

	/**
	 * What a value's rendering begins with, or is.
	 * @param value the value whose rendering begins
	 * @return {@code null} for a value with no label; {@code #n=}, to stand ahead of the
	 * rendering, the first time a labelled one prints; {@code #n#}, the whole of it, from
	 * then on ({@link #isReference})
	 */
	@Nullable String label(LispVal value) {
		Integer number = this.numbers.get(value);
		if (number == null) {
			return null;
		}
		if (number != 0) {
			return "#" + number + "#";
		}
		this.numbers.put(value, ++this.printed);
		return "#" + this.printed + "=";
	}

	/**
	 * Whether a label stands for the value's whole rendering.
	 * @param label what {@link #label} answered
	 * @return whether it is a reference to a value printed already
	 */
	static boolean isReference(String label) {
		return label.endsWith("#");
	}

}
