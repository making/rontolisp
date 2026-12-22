package am.ik.rontolisp.eval;

import java.math.BigInteger;
import java.util.IdentityHashMap;
import java.util.List;

import am.ik.rontolisp.LispBigInteger;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * The integers a start-up run where its program is compiled made of its clock's readings
 * by integer operations alone, each with the operations that made it
 * ({@link StartupImage}, {@code .kb/startup-image.md}, "The run"): what a module makes
 * again of its own reading as it starts, where both runs of the clock check made the
 * value at a place by the same operations.
 *
 * <p>
 * An integer is known here by the object it is, never by its number: a reading is a new
 * object each time the clock is read, and an operation of the list
 * ({@link StartupBuiltins#deriving}) given one of these objects answers a new one. So an
 * object keeps what made it wherever the program moves it -- a variable, an argument, a
 * field -- and a value that passed through anything else (a text, a table, a float, a
 * packed vector) is no such object. The operations are total over the integers: a
 * division's divisor, a shift's count and a field's width are constants, so the
 * expression signals at no reading. Another numeric built-in or a comparison
 * ({@link StartupBuiltins#comparing}), and an operation of the list given operands it
 * does not take so, marks the objects it is given as compared -- what the program asked
 * of a value may have decided what it did, which no expression of the reading says -- and
 * answers none of them.
 */
final class ClockDerivation {

	/** The operations of one expression at most, as a tree: a longer one is no value. */
	private static final int MAX_SIZE = 256;

	/** The bits a shift's count or a field's width has at most. */
	private static final long MAX_BITS = 1024;

	/**
	 * How many integers a run keeps the making of: a reading, or what an operation
	 * answers, past them is a plain integer, which no place is made again from.
	 */
	private static final int LIMIT = 100_000;

	private static final Object[] NONE = new Object[0];

	/** What made an integer: a reading of a clock, or an operation over operands. */
	static final class Node {

		/** The operation's name, or {@code null} for a reading. */
		private final @Nullable String operator;

		/** Of a reading, whether the monotonic clock's. */
		private final boolean monotonic;

		/** Each operand: a {@link Node}, or the integer it was (a constant). */
		private final Object[] operands;

		/** How many readings, constants and operations the expression is, as a tree. */
		private final int size;

		/** Whether a comparison or another numeric built-in was given the integer. */
		private boolean compared;

		private Node(@Nullable String operator, boolean monotonic, Object[] operands, int size) {
			this.operator = operator;
			this.monotonic = monotonic;
			this.operands = operands;
			this.size = size;
		}

		/**
		 * Whether another run's node is the same expression: the same operations over the
		 * same constants and the readings of the same clocks.
		 * @param other the other run's node
		 * @return whether the two are one expression
		 */
		boolean same(Node other) {
			if (!java.util.Objects.equals(this.operator, other.operator) || this.monotonic != other.monotonic
					|| this.operands.length != other.operands.length) {
				return false;
			}
			for (int i = 0; i < this.operands.length; i++) {
				Object mine = this.operands[i];
				Object theirs = other.operands[i];
				if (mine instanceof Node node ? !(theirs instanceof Node mate && node.same(mate))
						: theirs instanceof Node || !integer(mine).equals(integer(theirs))) {
					return false;
				}
			}
			return true;
		}

		/**
		 * Whether the start-up compared the integer or one it is made of.
		 * @return whether a comparison or another numeric built-in was given one
		 */
		boolean compared() {
			if (this.compared) {
				return true;
			}
			for (Object operand : this.operands) {
				if (operand instanceof Node node && node.compared()) {
					return true;
				}
			}
			return false;
		}

		/**
		 * The clock every reading of the expression is of.
		 * @return whether the monotonic clock's, or {@code null} where it reads both
		 */
		@Nullable Boolean clock() {
			if (this.operator == null) {
				return this.monotonic;
			}
			Boolean clock = null;
			for (Object operand : this.operands) {
				if (operand instanceof Node node) {
					Boolean of = node.clock();
					if (of == null || clock != null && !clock.equals(of)) {
						return null;
					}
					clock = of;
				}
			}
			return clock;
		}

		/**
		 * The expression's value at a reading, over the integers.
		 * @param reading the reading, nanoseconds
		 * @return the value
		 */
		BigInteger value(long reading) {
			String operation = this.operator;
			if (operation == null) {
				return BigInteger.valueOf(reading);
			}
			BigInteger[] values = new BigInteger[this.operands.length];
			for (int i = 0; i < values.length; i++) {
				values[i] = this.operands[i] instanceof Node node ? node.value(reading) : integer(this.operands[i]);
			}
			BigInteger first = values[0];
			return switch (operation) {
				case LispNames.ADD -> folded(values, BigInteger::add);
				case LispNames.MUL -> folded(values, BigInteger::multiply);
				case LispNames.SUB -> values.length == 1 ? first.negate() : folded(values, BigInteger::subtract);
				case LispNames.ONE_PLUS -> first.add(BigInteger.ONE);
				case LispNames.ONE_MINUS -> first.subtract(BigInteger.ONE);
				case LispNames.LOGAND -> folded(values, BigInteger::and);
				case LispNames.LOGIOR -> folded(values, BigInteger::or);
				case LispNames.LOGXOR -> folded(values, BigInteger::xor);
				case LispNames.LOGNOT -> first.not();
				case LispNames.MAX -> folded(values, BigInteger::max);
				case LispNames.MIN -> folded(values, BigInteger::min);
				case LispNames.ABS -> first.abs();
				case LispNames.ASH -> values[1].signum() >= 0 ? first.shiftLeft(values[1].intValue())
						: first.shiftRight(-values[1].intValue());
				case LispNames.MASK_SIGNED_FIELD -> {
					int width = first.intValue();
					BigInteger low = values[1].and(BigInteger.ONE.shiftLeft(width).subtract(BigInteger.ONE));
					yield low.testBit(width - 1) ? low.subtract(BigInteger.ONE.shiftLeft(width)) : low;
				}
				case LispNames.TRUNCATE -> first.divide(values[1]);
				case LispNames.REM -> first.remainder(values[1]);
				case LispNames.FLOOR -> floor(first, values[1]);
				case LispNames.MOD -> first.subtract(values[1].multiply(floor(first, values[1])));
				default -> throw new IllegalStateException(operation);
			};
		}

		/**
		 * The expression as a form of the program.
		 * @param reading the form of the clock's reading, nanoseconds
		 * @return the form
		 */
		LispVal form(LispVal reading) {
			if (this.operator == null) {
				return reading;
			}
			LispVal form = LispNil.INSTANCE;
			for (int i = this.operands.length - 1; i >= 0; i--) {
				form = new LispCons(
						this.operands[i] instanceof Node node ? node.form(reading) : (LispVal) this.operands[i], form);
			}
			return new LispCons(new LispSymbol(this.operator), form);
		}

		/**
		 * The expression said, the reading as {@code reading}.
		 * @return the text
		 */
		String said() {
			return form(new LispSymbol("reading")).print();
		}

		private static BigInteger folded(BigInteger[] values, java.util.function.BinaryOperator<BigInteger> operation) {
			BigInteger value = values[0];
			for (int i = 1; i < values.length; i++) {
				value = operation.apply(value, values[i]);
			}
			return value;
		}

		private static BigInteger floor(BigInteger dividend, BigInteger divisor) {
			BigInteger[] parts = dividend.divideAndRemainder(divisor);
			return parts[1].signum() != 0 && parts[1].signum() != divisor.signum() ? parts[0].subtract(BigInteger.ONE)
					: parts[0];
		}

	}

	/** What made each integer the run keeps as made of a reading, by the object. */
	private final IdentityHashMap<LispInteger, Node> nodes = new IdentityHashMap<>();

	/**
	 * The numbers of those integers but zero, in an open table whose empty places are
	 * zero: an integer whose number is none of them is none of them, told without its
	 * identity's hash.
	 */
	private long[] numbers = new long[64];

	private int held;

	private boolean zero;

	/**
	 * A reading of a clock: a new integer, known as the reading.
	 * @param monotonic whether the monotonic clock's
	 * @param nanos the reading
	 * @return the integer
	 */
	LispInteger reading(boolean monotonic, long nanos) {
		return made(nanos, new Node(null, monotonic, NONE, 1));
	}

	/**
	 * What made an integer, where it is one this run made of a reading.
	 * @param value a value of the heap
	 * @return what made it, or {@code null}
	 */
	@Nullable Node of(@Nullable LispVal value) {
		return value instanceof LispInteger integer && numbered(integer.value()) ? this.nodes.get(integer) : null;
	}

	/**
	 * What an operation of the list answers: given an integer made of a reading and
	 * operands it takes so, a new integer made of them; given such an integer otherwise,
	 * its own answer, the integers given it compared.
	 * @param operator the operation's name
	 * @param arguments what it was given
	 * @param result what it answered
	 * @return the answer
	 */
	LispVal derived(String operator, List<LispVal> arguments, LispVal result) {
		if (this.nodes.isEmpty() || !given(arguments)) {
			return result;
		}
		Object[] operands = result instanceof LispInteger ? operands(operator, arguments) : null;
		if (operands == null) {
			return compared(arguments, result);
		}
		int size = 1;
		for (Object operand : operands) {
			size += operand instanceof Node node ? node.size : 1;
		}
		long value = ((LispInteger) result).value();
		return size > MAX_SIZE ? new LispInteger(value) : made(value, new Node(operator, false, operands, size));
	}

	/**
	 * What a comparison or another numeric built-in answers: its own answer -- never an
	 * integer made of a reading, though it be one it was given -- and the integers given
	 * it compared.
	 * @param arguments what it was given
	 * @param result what it answered
	 * @return the answer
	 */
	LispVal compared(List<LispVal> arguments, LispVal result) {
		if (this.nodes.isEmpty()) {
			return result;
		}
		if (arguments instanceof ArgList evaluated) {
			for (LispVal argument : evaluated.values()) {
				Node node = of(argument);
				if (node != null) {
					node.compared = true;
				}
			}
		}
		else {
			for (int i = 0; i < arguments.size(); i++) {
				Node node = of(arguments.get(i));
				if (node != null) {
					node.compared = true;
				}
			}
		}
		return of(result) != null ? new LispInteger(((LispInteger) result).value()) : result;
	}

	/**
	 * Whether an operation was given an integer made of a reading. A compiled call's
	 * arguments are read off the array they were evaluated into ({@link ArgList}): a
	 * start-up run asks this of every call of an integer operation or a comparison (98
	 * million in the Spring Boot example's), and the list's own calls were a share of it.
	 */
	private boolean given(List<LispVal> arguments) {
		if (arguments instanceof ArgList evaluated) {
			for (LispVal argument : evaluated.values()) {
				if (of(argument) != null) {
					return true;
				}
			}
			return false;
		}
		for (int i = 0; i < arguments.size(); i++) {
			if (of(arguments.get(i)) != null) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The operands of an operation given an integer made of a reading, or {@code null}
	 * where it is given what makes no expression: no integer, a divisor, a count or a
	 * width that is no constant within its bounds.
	 */
	private Object @Nullable [] operands(String operator, List<LispVal> arguments) {
		Object[] operands = new Object[arguments.size()];
		for (int i = 0; i < operands.length; i++) {
			LispVal argument = arguments.get(i);
			Node node = of(argument);
			if (node == null && !(argument instanceof LispInteger) && !(argument instanceof LispBigInteger)) {
				return null;
			}
			operands[i] = node != null ? node : argument;
		}
		boolean taken = switch (operator) {
			case LispNames.FLOOR, LispNames.TRUNCATE, LispNames.MOD, LispNames.REM ->
				operands.length == 2 && !(operands[1] instanceof Node) && integer(operands[1]).signum() != 0;
			case LispNames.ASH -> operands.length == 2 && bits(operands[1], -MAX_BITS);
			case LispNames.MASK_SIGNED_FIELD -> operands.length == 2 && bits(operands[0], 1);
			case LispNames.ONE_PLUS, LispNames.ONE_MINUS, LispNames.LOGNOT, LispNames.ABS -> operands.length == 1;
			default -> true;
		};
		return taken ? operands : null;
	}

	private static boolean bits(Object operand, long least) {
		return operand instanceof LispInteger count && count.value() >= least && count.value() <= MAX_BITS;
	}

	private static BigInteger integer(Object constant) {
		return constant instanceof LispInteger integer ? BigInteger.valueOf(integer.value())
				: ((LispBigInteger) constant).value();
	}

	private LispInteger made(long value, Node node) {
		LispInteger made = new LispInteger(value);
		if (this.nodes.size() < LIMIT) {
			this.nodes.put(made, node);
			number(value);
		}
		return made;
	}

	private boolean numbered(long value) {
		if (value == 0) {
			return this.zero;
		}
		long[] table = this.numbers;
		for (int at = place(value, table.length);; at = (at + 1) & (table.length - 1)) {
			long there = table[at];
			if (there == value) {
				return true;
			}
			if (there == 0) {
				return false;
			}
		}
	}

	private void number(long value) {
		if (value == 0) {
			this.zero = true;
			return;
		}
		if (numbered(value)) {
			return;
		}
		if (++this.held * 2 > this.numbers.length) {
			long[] old = this.numbers;
			this.numbers = new long[old.length * 2];
			for (long there : old) {
				if (there != 0) {
					put(there);
				}
			}
		}
		put(value);
	}

	private void put(long value) {
		long[] table = this.numbers;
		int at = place(value, table.length);
		while (table[at] != 0) {
			at = (at + 1) & (table.length - 1);
		}
		table[at] = value;
	}

	private static int place(long value, int length) {
		return (int) ((value * 0x9E3779B97F4A7C15L) >>> 40) & (length - 1);
	}

	/**
	 * The integers of the heap the two runs of a clock check made of their readings by
	 * one expression, among those two runs left apart.
	 * @param first what made the first run's integer, or {@code null}
	 * @param second what made the second run's
	 * @param firstValue the first run's integer
	 * @param secondValue the second run's
	 * @param firstReadings the first run's readings, epoch then monotonic
	 * @param secondReadings the second run's
	 * @return the expression, or {@code null} where the two are not one expression of one
	 * clock that nothing compared and that is each run's value at its reading
	 */
	static @Nullable Node agreed(@Nullable Node first, @Nullable Node second, long firstValue, long secondValue,
			long[] firstReadings, long[] secondReadings) {
		if (first == null || second == null || !first.same(second) || first.compared() || second.compared()) {
			return null;
		}
		Boolean clock = first.clock();
		if (clock == null) {
			return null;
		}
		// a module with one clock reads it by either name
		int at = clock && firstReadings.length > 1 ? 1 : 0;
		return first.value(firstReadings[at]).equals(BigInteger.valueOf(firstValue))
				&& second.value(secondReadings[at]).equals(BigInteger.valueOf(secondValue)) ? first : null;
	}

}
