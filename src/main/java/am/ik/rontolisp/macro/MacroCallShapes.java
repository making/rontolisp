package am.ik.rontolisp.macro;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * The argument counts of the macros and special operators a form handed to {@code eval}
 * can name, as the syntax line of each in the CLHS dictionary has them: a form with any
 * other count is a {@code program-error} worded as a function's
 * ({@code PUSH expects 2 arguments, got 1}), its arguments unevaluated. The interpreter
 * judges a form by this table as it expands it, the compiled backends where they compile
 * it ({@code compiler.BuiltinCallArity}), and a compiled {@code _eval} through
 * {@link EvalMacroRows}.
 *
 * <p>
 * An operator whose surplus every backend drops ({@code quote}, {@code if},
 * {@code return}) has no upper bound here, and one that takes any count has no row.
 */
public final class MacroCallShapes {

	/** {@link Shape#max} of an operator that takes any number past its minimum. */
	public static final int UNBOUNDED = -1;

	private static final Map<String, Shape> SHAPES = buildShapes();

	private static final Map<String, Pieces> PIECES = buildPieces();

	private MacroCallShapes() {
	}

	/**
	 * The counts of one operator.
	 *
	 * @param min the fewest arguments
	 * @param max the most, or {@link #UNBOUNDED}
	 * @param pairs whether they come in pairs, which then is all that is judged
	 */
	public record Shape(int min, int max, boolean pairs) {

		boolean accepts(int count) {
			return this.pairs ? count % 2 == 0 : count >= this.min && (this.max == UNBOUNDED || count <= this.max);
		}

	}

	/** What the bindings, clauses or definitions among an operator's arguments are. */
	public enum Pieces {

		/** The first argument is {@code (variable form [result])}. */
		ITERATION("%EVAL-ITERATION-P"),
		/** The first argument lists variables. */
		VARIABLES("%EVAL-VARIABLES-P"),
		/** The first argument lists variables and lists headed by one. */
		BINDINGS("%EVAL-BINDINGS-P"),
		/** The same, and the second argument is a list. */
		STEPPED_BINDINGS("%EVAL-STEPPED-BINDINGS-P"),
		/** The first argument lists lists of a name and what it names. */
		DEFINITIONS("%EVAL-DEFINITIONS-P"),
		/** Every argument past the first is a clause, a list that is not empty. */
		KEYED_CLAUSES("%EVAL-KEYED-CLAUSES-P"),
		/** Every argument is a clause. */
		CLAUSES(null),
		/** Every other argument is a variable. */
		ASSIGNMENTS("%EVAL-ASSIGNMENTS-P");

		private final @Nullable String predicate;

		Pieces(@Nullable String predicate) {
			this.predicate = predicate;
		}

		/**
		 * {@return the predicate of {@code eval-macros.lisp} over the arguments, or null
		 * for an operator {@code _eval} has an arm for}
		 */
		@Nullable String predicate() {
			return this.predicate;
		}

		private boolean fits(LispCons form) {
			LispVal arguments = form.cdr();
			LispVal first = arguments instanceof LispCons cell ? cell.car() : LispNil.INSTANCE;
			LispVal rest = arguments instanceof LispCons cell ? cell.cdr() : LispNil.INSTANCE;
			return switch (this) {
				case ITERATION ->
					first instanceof LispCons cell && cell.cdr() instanceof LispCons && isVariable(cell.car());
				case VARIABLES -> every(first, Pieces::isVariable);
				case BINDINGS -> every(first, Pieces::isBinding);
				case STEPPED_BINDINGS ->
					every(first, Pieces::isBinding) && (!(rest instanceof LispCons cell) || isList(cell.car()));
				case DEFINITIONS ->
					every(first, piece -> piece instanceof LispCons cell && cell.cdr() instanceof LispCons);
				case KEYED_CLAUSES -> every(rest, LispCons.class::isInstance);
				case CLAUSES -> every(arguments, LispCons.class::isInstance);
				case ASSIGNMENTS -> {
					boolean fits = true;
					for (LispVal cursor = arguments; cursor instanceof LispCons pair; cursor = pair
						.cdr() instanceof LispCons value ? value.cdr() : LispNil.INSTANCE) {
						fits = fits && isVariable(pair.car());
					}
					yield fits;
				}
			};
		}

		private static boolean every(LispVal pieces, Predicate<LispVal> test) {
			LispVal cursor = pieces;
			while (cursor instanceof LispCons cell && test.test(cell.car())) {
				cursor = cell.cdr();
			}
			return cursor instanceof LispNil;
		}

		private static boolean isVariable(LispVal form) {
			return form instanceof LispSymbol;
		}

		private static boolean isBinding(LispVal form) {
			return form instanceof LispCons cell ? isVariable(cell.car()) && isList(cell.cdr()) : isVariable(form);
		}

		private static boolean isList(LispVal form) {
			return form instanceof LispCons || form instanceof LispNil;
		}

	}

	/**
	 * {@return what the pieces of an operator's arguments are, or null for one that has
	 * none}
	 * @param name the operator's name
	 */
	static @Nullable Pieces pieces(String name) {
		return PIECES.get(name);
	}

	/**
	 * What is wrong with a form whose count its operator takes: a binding, a clause or a
	 * local definition that is none.
	 * @param form the form
	 * @return the report, or null for a form of the right shape
	 */
	public static @Nullable String misshapen(LispCons form) {
		if (!(form.car() instanceof LispSymbol operator)) {
			return null;
		}
		Pieces pieces = PIECES.get(operator.name());
		return pieces == null || pieces.fits(form) ? null : operator.name() + ": malformed binding or clause";
	}

	/**
	 * {@return the counts of an operator, or null for one with no row}
	 * @param name the operator's name
	 */
	public static @Nullable Shape of(String name) {
		return SHAPES.get(name);
	}

	/**
	 * What is wrong with a form's argument count.
	 * @param form the form
	 * @return the report, or null for a count its operator takes, an operator with no row
	 * and an improper list
	 */
	public static @Nullable String problem(LispCons form) {
		Shape shape = form.car() instanceof LispSymbol operator ? SHAPES.get(operator.name()) : null;
		if (shape == null) {
			return null;
		}
		String name = ((LispSymbol) form.car()).name();
		int count = form.properLength() - 1;
		if (count < 0 || shape.accepts(count)) {
			return null;
		}
		return shape.pairs() ? name + ClosRegistry.ARITY_VERB + "an even number of arguments, got " + count
				: ClosRegistry.arityMessage(name, shape.min(), shape.max(), count);
	}

	/**
	 * Whether a form assigns to something neither a symbol nor headed by one.
	 * @param form the form
	 * @return whether a place of it is none
	 */
	public static boolean storesInNoPlace(LispCons form) {
		if (!(form.car() instanceof LispSymbol operator)) {
			return false;
		}
		int first;
		int step;
		switch (operator.name()) {
			case LispNames.SETF, LispNames.PSETF -> {
				first = 1;
				step = 2;
			}
			case LispNames.PUSH, LispNames.PUSHNEW -> {
				first = 2;
				step = 0;
			}
			case LispNames.POP, LispNames.INCF, LispNames.DECF, LispNames.REMF -> {
				first = 1;
				step = 0;
			}
			default -> {
				return false;
			}
		}
		int index = 0;
		for (LispVal cursor = form; cursor instanceof LispCons cell; cursor = cell.cdr(), index++) {
			if (index == first) {
				if (!isPlace(cell.car())) {
					return true;
				}
				if (step == 0) {
					return false;
				}
				first += step;
			}
		}
		return false;
	}

	private static boolean isPlace(LispVal form) {
		return form instanceof LispSymbol || form instanceof LispCons cons && cons.car() instanceof LispSymbol;
	}

	private static Map<String, Pieces> buildPieces() {
		Map<String, Pieces> pieces = new HashMap<>();
		pieces(pieces, Pieces.ITERATION, LispNames.DOLIST, LispNames.DOTIMES);
		pieces(pieces, Pieces.VARIABLES, LispNames.MULTIPLE_VALUE_BIND, LispNames.MULTIPLE_VALUE_SETQ);
		pieces(pieces, Pieces.BINDINGS, LispNames.LET, LispNames.LET_STAR, LispNames.PROG, LispNames.PROG_STAR);
		pieces(pieces, Pieces.STEPPED_BINDINGS, LispNames.DO, LispNames.DO_STAR);
		pieces(pieces, Pieces.DEFINITIONS, LispNames.FLET, LispNames.HANDLER_BIND, LispNames.LABELS, LispNames.MACROLET,
				LispNames.SYMBOL_MACROLET);
		pieces(pieces, Pieces.KEYED_CLAUSES, LispNames.CASE, LispNames.CCASE, LispNames.ECASE, LispNames.HANDLER_CASE,
				LispNames.TYPECASE, LispNames.CTYPECASE, LispNames.ETYPECASE);
		pieces(pieces, Pieces.CLAUSES, LispNames.COND);
		pieces(pieces, Pieces.ASSIGNMENTS, LispNames.PSETQ, LispNames.SETQ);
		return Map.copyOf(pieces);
	}

	private static void pieces(Map<String, Pieces> pieces, Pieces kind, String... names) {
		for (String name : names) {
			pieces.put(name, kind);
		}
	}

	private static Map<String, Shape> buildShapes() {
		Map<String, Shape> shapes = new HashMap<>();
		range(shapes, 1, 1, LispNames.FORMATTER, LispNames.FUNCTION, LispNames.GO, LispNames.IN_PACKAGE,
				LispNames.MULTIPLE_VALUE_LIST, LispNames.POP, LispNames.TIME);
		range(shapes, 1, 2, LispNames.DECF, LispNames.INCF, LispNames.LOAD_TIME_VALUE, LispNames.RETURN_FROM,
				LispNames.THROW);
		range(shapes, 1, 3, LispNames.DEFVAR);
		range(shapes, 2, 2, LispNames.DEFINE_SYMBOL_MACRO, LispNames.MULTIPLE_VALUE_SETQ, LispNames.NTH_VALUE,
				LispNames.PUSH, LispNames.REMF, LispNames.THE);
		range(shapes, 2, 3, LispNames.CHECK_TYPE, LispNames.DEFCONSTANT, LispNames.DEFPARAMETER);
		range(shapes, 3, 4, LispNames.DEFINE_MODIFY_MACRO);
		range(shapes, 1, UNBOUNDED, LispNames.ASSERT, LispNames.BLOCK, LispNames.CASE, LispNames.CATCH, LispNames.CCASE,
				LispNames.CTYPECASE, LispNames.DEFPACKAGE, LispNames.DO_ALL_SYMBOLS, LispNames.DO_EXTERNAL_SYMBOLS,
				LispNames.DO_SYMBOLS, LispNames.DOLIST, LispNames.DOTIMES, LispNames.ECASE, LispNames.ETYPECASE,
				LispNames.EVAL_WHEN, LispNames.FLET, LispNames.HANDLER_BIND, LispNames.HANDLER_CASE, LispNames.LABELS,
				LispNames.LAMBDA, LispNames.LET, LispNames.LET_STAR, LispNames.MACROLET, LispNames.MULTIPLE_VALUE_CALL,
				LispNames.MULTIPLE_VALUE_PROG1, LispNames.PRINT_UNREADABLE_OBJECT, LispNames.PROG, LispNames.PROG_STAR,
				LispNames.PROG1, LispNames.QUOTE, LispNames.RESTART_BIND, LispNames.RESTART_CASE,
				LispNames.SYMBOL_MACROLET, LispNames.TYPECASE, LispNames.UNLESS, LispNames.UNWIND_PROTECT,
				LispNames.WHEN, LispNames.WHILE, LispNames.WITH_COMPILATION_UNIT, LispNames.WITH_HASH_TABLE_ITERATOR,
				LispNames.WITH_INPUT_FROM_STRING, LispNames.WITH_OPEN_FILE, LispNames.WITH_OPEN_STREAM,
				LispNames.WITH_OUTPUT_TO_STRING, LispNames.WITH_PACKAGE_ITERATOR, LispNames.WITH_SIMPLE_RESTART);
		range(shapes, 2, UNBOUNDED, LispNames.DEFINE_COMPILER_MACRO, LispNames.DEFINE_SETF_EXPANDER, LispNames.DEFMACRO,
				LispNames.DEFSETF, LispNames.DEFUN, LispNames.DESTRUCTURING_BIND, LispNames.DO, LispNames.DO_STAR,
				LispNames.IF, LispNames.MULTIPLE_VALUE_BIND, LispNames.PROG2, LispNames.PROGV, LispNames.PUSHNEW,
				LispNames.SHIFTF, LispNames.WITH_ACCESSORS, LispNames.WITH_SLOTS);
		for (String name : new String[] { LispNames.PSETF, LispNames.PSETQ, LispNames.SETF, LispNames.SETQ }) {
			shapes.put(name, new Shape(0, UNBOUNDED, true));
		}
		return Map.copyOf(shapes);
	}

	private static void range(Map<String, Shape> shapes, int min, int max, String... names) {
		for (String name : names) {
			shapes.put(name, new Shape(min, max, false));
		}
	}

}
