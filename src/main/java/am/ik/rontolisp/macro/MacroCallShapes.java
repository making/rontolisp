package am.ik.rontolisp.macro;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.SpecialDeclarations;
import org.jspecify.annotations.Nullable;

/**
 * The argument counts of the macros and special operators a form handed to {@code eval}
 * can name, as the syntax line of each in the CLHS dictionary has them: a form with any
 * other count is a {@code program-error} worded as a function's
 * ({@code PUSH expects 2 arguments, got 1}), its arguments unevaluated. So is a form of
 * the right count with an argument that is not what its operator takes there
 * ({@link Pieces}). The interpreter judges a form by this table as it expands it, the
 * compiled backends where they compile it ({@code eval.UserMacroExpander},
 * {@code compiler.BuiltinCallArity}), and a compiled {@code _eval} through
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

	/**
	 * What is wrong with a form: the condition it signals.
	 *
	 * @param className the condition's class: a {@code program-error}, but for the ones
	 * SBCL has a {@code simple-error} for (the name a global definition is given, an
	 * entry of a {@code with-slots}, what a {@code defsetf} is made of) and a
	 * {@code type-error} for (a dotted list among the keys of a {@code case}, in a
	 * declaration, of slots or of an {@code assert}'s places, a {@code formatter} of no
	 * string)
	 * @param text the report
	 * @param datum what is of the wrong type, of a {@code type-error}, else null
	 * @param expected the type it is not of, of a {@code type-error}, else null
	 * @param met whether a compiled {@code _eval} meets the datum where it takes the form
	 * apart, and need not judge the form to signal
	 */
	public record Problem(String className, String text, @Nullable LispVal datum, @Nullable String expected,
			boolean met) {

		private static Problem program(String text) {
			return new Problem(ClosRegistry.PROGRAM_ERROR_CLASS_NAME, text, null, null, false);
		}

		private static Problem simple(String text) {
			return new Problem(ClosRegistry.SIMPLE_ERROR_CLASS_NAME, text, null, null, false);
		}

		private static Problem type(LispVal datum, String expected, boolean met) {
			return new Problem(ClosRegistry.TYPE_ERROR_CLASS_NAME,
					"The value " + datum.print() + " is not of type " + expected, datum, expected, met);
		}

		private static Problem dotted(LispVal end) {
			return type(end, LIST, true);
		}

	}

	private static final String LIST = "LIST";

	/** The operators whose last arguments are a body that declarations can head. */
	private static final Set<String> DECLARING = Set.of(LispNames.DEFUN, LispNames.DESTRUCTURING_BIND, LispNames.DO,
			LispNames.DO_ALL_SYMBOLS, LispNames.DO_EXTERNAL_SYMBOLS, LispNames.DO_STAR, LispNames.DO_SYMBOLS,
			LispNames.DOLIST, LispNames.DOTIMES, LispNames.FLET, LispNames.LABELS, LispNames.LAMBDA, LispNames.LET,
			LispNames.LET_STAR, LispNames.LOCALLY, LispNames.MACROLET, LispNames.MULTIPLE_VALUE_BIND, LispNames.PROG,
			LispNames.PROG_STAR, LispNames.SYMBOL_MACROLET, LispNames.WITH_INPUT_FROM_STRING, LispNames.WITH_OPEN_FILE,
			LispNames.WITH_OPEN_STREAM, LispNames.WITH_OUTPUT_TO_STRING);

	/**
	 * What the names, places, bindings, clauses, lambda lists or definitions among an
	 * operator's arguments are. A dotted list is no binding, clause or definition.
	 */
	public enum Pieces {

		/** The first argument is {@code (variable ...)}. */
		SPEC("%EVAL-SPEC-P"),
		/** The first argument is {@code (variable form ...)}. */
		ITERATION("%EVAL-ITERATION-P"),
		/** The first argument is {@code (variable form &key index start end)}. */
		INPUT_STRING("%EVAL-INPUT-STRING-P"),
		/** The first argument is {@code (variable &optional form &key element-type)}. */
		OUTPUT_STRING("%EVAL-OUTPUT-STRING-P"),
		/** The first argument is {@code (form form &key type identity)}. */
		PRINTED_OBJECT("%EVAL-PRINTED-OBJECT-P"),
		/** The first argument is a list. */
		SITUATIONS("%EVAL-SITUATIONS-P"),
		/** The first argument lists variables. */
		VARIABLES("%EVAL-VARIABLES-P"),
		/** The first argument lists variables and lists headed by one. */
		BINDINGS(LispNames.EVAL_BINDINGS_P),
		/** The same, and the second argument is a list. */
		STEPPED_BINDINGS("%EVAL-STEPPED-BINDINGS-P"),
		/** The first argument lists lists of a name and what it names. */
		DEFINITIONS("%EVAL-DEFINITIONS-P"),
		/** The same, and nothing else. */
		EXPANSIONS("%EVAL-EXPANSIONS-P"),
		/** The first argument lists slots, and lists of a variable and a slot. */
		SLOTS("%EVAL-SLOTS-P"),
		/** The first argument lists lists of a variable and an accessor. */
		ACCESSORS("%EVAL-ACCESSORS-P"),
		/** The first argument lists lists of a name, a symbol, and what it names. */
		NAMINGS("%EVAL-NAMINGS-P"),
		/** The first argument is a list of a symbol and what it names. */
		NAMED_SPEC("%EVAL-NAMED-SPEC-P"),
		/** The first argument lists functions, the name and the lambda list of each. */
		FUNCTIONS("%EVAL-FUNCTIONS-P"),
		/** The first argument lists macros. */
		MACROS("%EVAL-MACROS-P"),
		/** Every argument past the first is a clause, a list that is not empty. */
		KEYED_CLAUSES(LispNames.EVAL_KEYED_CLAUSES_P),
		/** The same, each headed by a key or a list of them. */
		CASES(LispNames.EVAL_KEYED_CLAUSES_P),
		/**
		 * Every argument past the first is {@code (type lambda-list ...)}, of one
		 * variable at most but for {@code :no-error}.
		 */
		HANDLERS("%EVAL-HANDLERS-P"),
		/** Every argument past the first is {@code (symbol lambda-list ...)}. */
		RESTARTS("%EVAL-RESTARTS-P"),
		/** Every argument is a clause. */
		CLAUSES(null),
		/** Every other argument is a variable. */
		ASSIGNMENTS("%EVAL-ASSIGNMENTS-P"),
		/** Every other argument is a place, a variable or a list headed by a symbol. */
		STORES(null, true),
		/** The first argument is a place. */
		FIRST_PLACE("%EVAL-FIRST-PLACE-P", true),
		/** The second argument is a place. */
		SECOND_PLACE("%EVAL-SECOND-PLACE-P", true),
		/** Every argument is a place. */
		PLACES("%EVAL-PLACES-P", true),
		/** Every argument but the last is a place. */
		SHIFTED_PLACES("%EVAL-SHIFTED-PLACES-P", true),
		/** The second argument is a list. */
		CORRECTED_PLACES("%EVAL-CORRECTED-PLACES-P"),
		/** The first argument is a string. */
		CONTROL("%EVAL-CONTROL-P"),
		/** The first argument is a symbol. */
		NAME("%EVAL-NAME-P"),
		/** The first argument is a variable. */
		VARIABLE("%EVAL-VARIABLE-NAME-P"),
		/** The first argument is the variable a global definition defines. */
		DEFINED_VARIABLE("%EVAL-DEFINED-VARIABLE-P"),
		/**
		 * The first argument is the name of the function a global definition defines, the
		 * second its lambda list.
		 */
		DEFINED_FUNCTION(null),
		/** The same, the lambda list without defaults and ahead of options. */
		DEFINED_GENERIC(null),
		/** The first argument is the name of a function a method can be of. */
		DEFINED_METHOD(null),
		/**
		 * The first argument is the symbol of a method combination, ahead of its form.
		 */
		DEFINED_METHOD_COMBINATION(null),
		/** The first argument is the symbol of a macro, the second its lambda list. */
		DEFINED_MACRO("%EVAL-DEFINED-MACRO-P"),
		/** The same, the name a function's. */
		DEFINED_COMPILER_MACRO("%EVAL-DEFINED-COMPILER-MACRO-P"),
		/**
		 * The first argument is a symbol, the second another, or a macro's lambda list
		 * ahead of a list of variables.
		 */
		DEFINED_STORE("%EVAL-DEFINED-STORE-P"),
		/** The first argument is the name of a structure or a list headed by it. */
		DEFINED_STRUCT(null),
		/** The first argument is a lambda list. */
		LAMBDA_LIST(null),
		/** The first argument is the lambda list of a macro. */
		PATTERN("%EVAL-PATTERN-P");

		private final @Nullable String predicate;

		private final boolean places;

		Pieces(@Nullable String predicate) {
			this(predicate, false);
		}

		Pieces(@Nullable String predicate, boolean places) {
			this.predicate = predicate;
			this.places = places;
		}

		/**
		 * {@return the predicate of {@code eval-macros.lisp} over the arguments, or null
		 * for an operator {@code _eval} has an arm for or whose expansion is judged}
		 */
		@Nullable String predicate() {
			return this.predicate;
		}

		private @Nullable Problem problem(LispCons form) {
			LispVal arguments = form.cdr();
			LispVal first = arguments instanceof LispCons cell ? cell.car() : LispNil.INSTANCE;
			LispVal rest = arguments instanceof LispCons cell ? cell.cdr() : LispNil.INSTANCE;
			LispVal second = rest instanceof LispCons cell ? cell.car() : LispNil.INSTANCE;
			boolean fits = switch (this) {
				case SPEC -> isClause(first) && isVariable(((LispCons) first).car());
				case ITERATION -> isDefinition(first) && isVariable(((LispCons) first).car());
				case INPUT_STRING -> isDefinition(first) && isVariable(((LispCons) first).car())
						&& areOptions(first, ":INDEX", ":START", ":END");
				case OUTPUT_STRING -> isClause(first) && isVariable(((LispCons) first).car())
						&& areOptions(first, LispNames.ELEMENT_TYPE_KEYWORD);
				case PRINTED_OBJECT -> isDefinition(first) && areOptions(first, ":TYPE", ":IDENTITY");
				case SITUATIONS -> isList(first);
				case VARIABLES -> every(first, Pieces::isVariable);
				case BINDINGS -> every(first, Pieces::isBinding);
				case STEPPED_BINDINGS -> every(first, Pieces::isBinding) && isList(second);
				case DEFINITIONS -> every(first, Pieces::isDefinition);
				case EXPANSIONS -> every(first, Pieces::isExpansion);
				case NAMINGS -> every(first, Pieces::isNaming);
				case NAMED_SPEC -> isNaming(first);
				case FUNCTIONS ->
					every(first, piece -> isDefinition(piece) && isSymbol(functionName(((LispCons) piece).car())));
				case MACROS -> true;
				case CASES, KEYED_CLAUSES -> every(rest, Pieces::isClause);
				case HANDLERS -> every(rest, Pieces::isHandler);
				case RESTARTS -> true;
				case CLAUSES -> every(arguments, Pieces::isClause);
				case ASSIGNMENTS -> everyOther(arguments, Pieces::isVariable);
				case STORES -> everyOther(arguments, Pieces::isPlace);
				case FIRST_PLACE -> isPlace(first);
				case SECOND_PLACE -> isPlace(second);
				case PLACES -> every(arguments, Pieces::isPlace);
				case SHIFTED_PLACES -> {
					LispVal cursor = arguments;
					while (cursor instanceof LispCons cell && cell.cdr() instanceof LispCons && isPlace(cell.car())) {
						cursor = cell.cdr();
					}
					yield !(cursor instanceof LispCons cell && cell.cdr() instanceof LispCons);
				}
				case NAME -> isSymbol(first);
				case VARIABLE -> isVariable(first);
				case SLOTS, ACCESSORS, CORRECTED_PLACES, CONTROL, DEFINED_VARIABLE, DEFINED_FUNCTION, DEFINED_GENERIC,
						DEFINED_METHOD, DEFINED_METHOD_COMBINATION, DEFINED_MACRO, DEFINED_COMPILER_MACRO,
						DEFINED_STORE, DEFINED_STRUCT, LAMBDA_LIST, PATTERN ->
					true;
			};
			if (!fits) {
				return misshapen(form);
			}
			return switch (this) {
				case SLOTS -> slots(form, first, Pieces::isSlot);
				case ACCESSORS -> slots(form, first, Pieces::isExpansion);
				case CORRECTED_PLACES -> isList(second) ? null : Problem.type(LispTrees.listEnd(second), LIST, false);
				case CONTROL -> first instanceof LispString ? null : Problem.type(first, LispNames.STRING, false);
				case DEFINED_VARIABLE -> isVariable(first) ? null : misnamed(first);
				case DEFINED_FUNCTION ->
					functionName(first) instanceof LispSymbol ? lambdaList(second, false) : misnamed(first);
				case DEFINED_GENERIC -> {
					Problem problem = functionName(first) instanceof LispSymbol ? operator(form, first)
							: misnamed(first);
					yield problem == null ? generic(form, rest) : problem;
				}
				case DEFINED_METHOD -> operator(form, first);
				case DEFINED_METHOD_COMBINATION -> combination(form);
				case DEFINED_MACRO -> first instanceof LispSymbol ? lambdaList(second, true) : misnamed(first);
				case DEFINED_COMPILER_MACRO ->
					functionName(first) instanceof LispSymbol ? lambdaList(second, true) : misnamed(first);
				case DEFINED_STORE -> first instanceof LispSymbol ? store(arguments, second, rest) : misnamed(first);
				case DEFINED_STRUCT ->
					isSymbol(first) || isClause(first) && isSymbol(((LispCons) first).car()) ? null : misnamed(first);
				case LAMBDA_LIST -> lambdaList(first, false);
				case PATTERN -> lambdaList(first, true);
				case CASES -> dottedKeys(rest);
				case FUNCTIONS -> lambdaLists(form, first, piece -> true, false);
				case MACROS -> lambdaLists(form, first, Pieces::isNaming, true);
				case HANDLERS -> lambdaLists(form, rest, piece -> true, false);
				case RESTARTS -> lambdaLists(form, rest, Pieces::isNaming, false);
				default -> null;
			};
		}

		private Problem misshapen(LispCons form) {
			return this.places ? Problem.program(LispMacroExpander.NO_PLACE_MESSAGE)
					: misshapen(((LispSymbol) form.car()).name());
		}

		private static Problem misshapen(String operator) {
			return Problem.program(operator + ": malformed binding or clause");
		}

		private static Problem misnamed(LispVal name) {
			return Problem.simple("Malformed name: " + name.print());
		}

		/**
		 * What is wrong with a generic function, or a method of one, of the name of a
		 * standard macro or special operator (CLHS {@code defgeneric}): the operator
		 * takes every call of the name.
		 */
		private static @Nullable Problem operator(LispCons form, LispVal name) {
			return name instanceof LispSymbol symbol && PackageRegistry.isStandardOperatorName(symbol.name()) ? Problem
				.program(
						((LispSymbol) form.car()).name() + ": " + name.print() + " names a macro or a special operator")
					: null;
		}

		/** What is wrong with the slots, or accessors, of variables. */
		private @Nullable Problem slots(LispCons form, LispVal slots, Predicate<LispVal> test) {
			if (!isList(slots)) {
				return Problem.dotted(LispTrees.listEnd(slots));
			}
			for (LispVal cursor = slots; cursor instanceof LispCons cell; cursor = cell.cdr()) {
				if (!test.test(cell.car())) {
					return Problem.simple("Malformed slot entry: " + cell.car().print());
				}
			}
			return every(slots, Pieces::isBinding) ? null : misshapen(form);
		}

		/**
		 * What is wrong with what a {@code defsetf} is made of.
		 * @param arguments its arguments, headed by the name
		 * @param update the second of them, a symbol or a lambda list
		 * @param rest the arguments from the second on, the store variables behind it
		 */
		private static @Nullable Problem store(LispVal arguments, LispVal update, LispVal rest) {
			if (update instanceof LispSymbol || update instanceof LispTrue) {
				return null;
			}
			if ((update instanceof LispCons || update instanceof LispNil) && rest instanceof LispCons cell
					&& cell.cdr() instanceof LispCons stores
					&& (stores.car() instanceof LispCons || stores.car() instanceof LispNil)) {
				Problem problem = lambdaList(update, true);
				return problem == null ? lambdaList(stores.car(), false) : problem;
			}
			return Problem.simple("Malformed defsetf: " + arguments.print());
		}

		private static @Nullable Problem lambdaList(LispVal list, boolean macro) {
			return (list instanceof LispCons || list instanceof LispNil) && isLambdaList(list, macro) ? null
					: Problem.program("Malformed lambda list: " + list.print());
		}

		/**
		 * What is wrong with a generic function's lambda list and options (CLHS
		 * {@code defgeneric}): an option but {@code :method} and {@code declare} written
		 * twice, an unknown one, an argument precedence order that is not each required
		 * parameter once.
		 * @param form the definition
		 * @param rest its arguments from the lambda list on
		 */
		private static @Nullable Problem generic(LispCons form, LispVal rest) {
			String operator = ((LispSymbol) form.car()).name();
			if (!(rest instanceof LispCons shape)) {
				return Problem.program(ClosRegistry.arityMessage(operator, 2, UNBOUNDED, form.properLength() - 1));
			}
			Problem problem = genericLambdaList(shape.car());
			Set<String> written = new HashSet<>();
			LispVal cursor = shape.cdr();
			for (; problem == null && cursor instanceof LispCons cell; cursor = cell.cdr()) {
				String key = isClause(cell.car()) && ((LispCons) cell.car()).car() instanceof LispSymbol option
						? option.unqualifiedName() : "";
				problem = switch (key) {
					case ":METHOD", LispNames.DECLARE -> null;
					case ":ARGUMENT-PRECEDENCE-ORDER", ":DOCUMENTATION", ":GENERIC-FUNCTION-CLASS", ":METHOD-CLASS",
							":METHOD-COMBINATION" ->
						!written.add(key)
								? Problem.program(operator + ": the option " + key + " appears more than once")
								: option(operator, key, (LispCons) cell.car(), shape.car());
					default -> Problem.program(operator + " option is not supported: " + cell.car().print());
				};
			}
			return problem;
		}

		private static @Nullable Problem option(String operator, String key, LispCons option, LispVal lambdaList) {
			List<LispVal> values = option.toList().subList(1, option.toList().size());
			boolean fits = switch (key) {
				case ":ARGUMENT-PRECEDENCE-ORDER" -> {
					Set<LispVal> required = new HashSet<>();
					for (LispVal cursor = lambdaList; cursor instanceof LispCons cell
							&& !((LispSymbol) cell.car()).isLambdaListKeyword(); cursor = cell.cdr()) {
						required.add(cell.car());
					}
					yield values.size() == required.size() && new HashSet<>(values).equals(required);
				}
				case ":METHOD-COMBINATION" -> !values.isEmpty() && values.get(0) instanceof LispSymbol;
				default -> values.size() == 1;
			};
			return fits ? null : Problem.program(operator + ": malformed option: " + option.print());
		}

		/** What is wrong with a method combination's short form or its long one. */
		private static @Nullable Problem combination(LispCons form) {
			try {
				MethodCombinations.expander(form);
				return null;
			}
			catch (IllegalArgumentException malformed) {
				return Problem.program(Objects.requireNonNull(malformed.getMessage()));
			}
		}

		/** What is wrong with a lambda list whose parameters take no default. */
		private static @Nullable Problem genericLambdaList(LispVal list) {
			Problem problem = lambdaList(list, false);
			for (LispVal cursor = list; problem == null && cursor instanceof LispCons cell; cursor = cell.cdr()) {
				if (cell.car() instanceof LispCons parameter && parameter.cdr() instanceof LispCons
						|| cell.car() instanceof LispSymbol keyword && LispNames.LAMBDA_AUX.equals(keyword.name())) {
					problem = Problem.program("Malformed lambda list of a generic function: " + list.print());
				}
			}
			return problem;
		}

		/** What is wrong with definitions, the lambda list the second element of each. */
		private @Nullable Problem lambdaLists(LispCons form, LispVal definitions, Predicate<LispVal> test,
				boolean macro) {
			LispVal cursor = definitions;
			while (cursor instanceof LispCons cell && test.test(cell.car())) {
				LispCons function = (LispCons) ((LispCons) cell.car()).cdr();
				Problem problem = lambdaList(function.car(), macro);
				if (problem == null && this == FUNCTIONS) {
					problem = body(function.cdr(), ((LispSymbol) form.car()).name());
				}
				if (problem != null) {
					return problem;
				}
				cursor = cell.cdr();
			}
			return cursor instanceof LispNil ? null : misshapen(form);
		}

		/** What is wrong with the keys of a {@code case}'s clauses. */
		private static @Nullable Problem dottedKeys(LispVal clauses) {
			for (LispVal cursor = clauses; cursor instanceof LispCons cell; cursor = cell.cdr()) {
				if (((LispCons) cell.car()).car() instanceof LispCons keys && !keys.isProperList()) {
					return Problem.dotted(LispTrees.listEnd(keys));
				}
			}
			return null;
		}

		/** What is wrong with the declarations among the forms of a body. */
		private static @Nullable Problem body(LispVal forms, String operator) {
			Problem problem = null;
			for (LispVal cursor = forms; problem == null && cursor instanceof LispCons cell; cursor = cell.cdr()) {
				if (SpecialDeclarations.isDeclaration(cell.car())) {
					problem = declared(((LispCons) cell.car()).cdr(), operator);
				}
			}
			return problem;
		}

		/**
		 * What is wrong with the specifiers of a declaration, of which a {@code special}
		 * one alone is read.
		 * @param operator the operator that binds the names, or null for a
		 * {@code declaim}, which passes over what is no variable
		 */
		private static @Nullable Problem declared(LispVal specifiers, @Nullable String operator) {
			LispVal cursor = specifiers;
			for (; cursor instanceof LispCons cell; cursor = cell.cdr()) {
				if (cell.car() instanceof LispCons specifier && specifier.car() instanceof LispSymbol identifier
						&& LispNames.SPECIAL.equals(identifier.name())) {
					LispVal names = specifier.cdr();
					while (names instanceof LispCons name && (operator == null || isVariable(name.car()))) {
						names = name.cdr();
					}
					if (operator != null && names instanceof LispCons) {
						return misshapen(operator);
					}
					if (!(names instanceof LispNil)) {
						return Problem.dotted(names);
					}
				}
			}
			return cursor instanceof LispNil ? null : Problem.dotted(cursor);
		}

		private static boolean every(LispVal pieces, Predicate<LispVal> test) {
			LispVal cursor = pieces;
			while (cursor instanceof LispCons cell && test.test(cell.car())) {
				cursor = cell.cdr();
			}
			return cursor instanceof LispNil;
		}

		private static boolean everyOther(LispVal arguments, Predicate<LispVal> test) {
			LispVal cursor = arguments;
			while (cursor instanceof LispCons cell && test.test(cell.car())) {
				cursor = cell.cdr() instanceof LispCons value ? value.cdr() : LispNil.INSTANCE;
			}
			return !(cursor instanceof LispCons);
		}

		private static boolean isVariable(LispVal form) {
			return form instanceof LispSymbol symbol && !symbol.isKeyword();
		}

		private static boolean isSymbol(LispVal form) {
			return form instanceof LispSymbol || form instanceof LispNil || form instanceof LispTrue;
		}

		private static boolean isPlace(LispVal form) {
			return isVariable(form instanceof LispCons cell ? cell.car() : form);
		}

		private static boolean isBinding(LispVal form) {
			return form instanceof LispCons cell ? isVariable(cell.car()) && cell.isProperList() : isVariable(form);
		}

		private static boolean isDefinition(LispVal form) {
			return isClause(form) && ((LispCons) form).cdr() instanceof LispCons;
		}

		private static boolean isNaming(LispVal form) {
			return isDefinition(form) && isSymbol(((LispCons) form).car());
		}

		/** A definition with nothing behind what the name names. */
		private static boolean isExpansion(LispVal form) {
			return isDefinition(form) && ((LispCons) ((LispCons) form).cdr()).cdr() instanceof LispNil;
		}

		private static boolean isSlot(LispVal form) {
			return isSymbol(form)
					|| isExpansion(form) && isNaming(form) && isSymbol(((LispCons) ((LispCons) form).cdr()).car());
		}

		private static boolean isHandler(LispVal form) {
			return isDefinition(form)
					&& (((LispCons) form).car() instanceof LispSymbol type && ":NO-ERROR".equals(type.name())
							|| !(((LispCons) ((LispCons) form).cdr()).car() instanceof LispCons variables
									&& variables.cdr() instanceof LispCons));
		}

		/** Whether what follows two elements of a list is pairs of a key and a form. */
		private static boolean areOptions(LispVal list, String... keys) {
			LispVal cursor = ((LispCons) list).cdr() instanceof LispCons second ? second.cdr() : LispNil.INSTANCE;
			while (cursor instanceof LispCons cell && cell.cdr() instanceof LispCons value
					&& cell.car() instanceof LispSymbol key && List.of(keys).contains(key.name())) {
				cursor = value.cdr();
			}
			return cursor instanceof LispNil;
		}

		private static boolean isClause(LispVal form) {
			return form instanceof LispCons cell && cell.isProperList();
		}

		private static boolean isList(LispVal form) {
			return form instanceof LispNil || isClause(form);
		}

		/** The symbol of a {@code (setf symbol)}, any other name itself. */
		private static LispVal functionName(LispVal name) {
			return name instanceof LispCons setf && setf.car() instanceof LispSymbol operator
					&& LispNames.SETF.equals(operator.name()) && setf.cdr() instanceof LispCons place
					&& place.cdr() instanceof LispNil && isSymbol(place.car()) ? place.car() : name;
		}

		/**
		 * Whether a list is one of variables, with lists among them past a lambda-list
		 * keyword whose parameters can have a default. A macro's holds lambda lists for
		 * parameters too, and can end in a variable.
		 */
		private static boolean isLambdaList(LispVal list, boolean macro) {
			boolean defaults = false;
			LispVal cursor = list;
			for (; cursor instanceof LispCons cell; cursor = cell.cdr()) {
				LispVal parameter = cell.car();
				if (!isVariable(parameter) && !(defaults && parameter instanceof LispCons)
						&& !(macro && (parameter instanceof LispNil || parameter instanceof LispCons)
								&& isLambdaList(parameter, true))) {
					return false;
				}
				defaults = defaults
						|| parameter instanceof LispSymbol keyword && (LispNames.LAMBDA_OPTIONAL.equals(keyword.name())
								|| LispNames.LAMBDA_KEY.equals(keyword.name())
								|| LispNames.LAMBDA_AUX.equals(keyword.name()));
			}
			return cursor instanceof LispNil || macro && isVariable(cursor);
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
	 * What is wrong with a form whose count its operator takes: a name, a place, a
	 * binding, a clause, a lambda list, a declaration or a definition that is none.
	 * @param form the form
	 * @return the problem, or null for a form of the right shape
	 */
	public static @Nullable Problem misshapen(LispCons form) {
		if (!(form.car() instanceof LispSymbol operator)) {
			return null;
		}
		String name = operator.name();
		Pieces pieces = PIECES.get(name);
		Problem problem = pieces == null ? null : pieces.problem(form);
		if (problem == null && DECLARING.contains(name) && form.cdr() instanceof LispCons first) {
			problem = Pieces.body(LispNames.LOCALLY.equals(name) ? first : first.cdr(), name);
		}
		return LispNames.DECLAIM.equals(name) ? Pieces.declared(form.cdr(), null) : problem;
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
	 * What is wrong with a form's arguments, of whichever kind.
	 * @param form the form
	 * @return the problem, or null for a form its operator takes and one of an operator
	 * with no row
	 */
	public static @Nullable Problem malformed(LispCons form) {
		String problem = problem(form);
		return problem == null ? misshapen(form) : Problem.program(problem);
	}

	private static Map<String, Pieces> buildPieces() {
		Map<String, Pieces> pieces = new HashMap<>();
		pieces(pieces, Pieces.SPEC, LispNames.DO_ALL_SYMBOLS, LispNames.DO_EXTERNAL_SYMBOLS, LispNames.DO_SYMBOLS);
		pieces(pieces, Pieces.ITERATION, LispNames.DOLIST, LispNames.DOTIMES, LispNames.WITH_OPEN_FILE,
				LispNames.WITH_OPEN_STREAM);
		pieces(pieces, Pieces.INPUT_STRING, LispNames.WITH_INPUT_FROM_STRING);
		pieces(pieces, Pieces.OUTPUT_STRING, LispNames.WITH_OUTPUT_TO_STRING);
		pieces(pieces, Pieces.PRINTED_OBJECT, LispNames.PRINT_UNREADABLE_OBJECT);
		pieces(pieces, Pieces.SITUATIONS, LispNames.EVAL_WHEN);
		pieces(pieces, Pieces.VARIABLES, LispNames.MULTIPLE_VALUE_BIND, LispNames.MULTIPLE_VALUE_SETQ);
		pieces(pieces, Pieces.BINDINGS, LispNames.LET, LispNames.LET_STAR, LispNames.PROG, LispNames.PROG_STAR);
		pieces(pieces, Pieces.STEPPED_BINDINGS, LispNames.DO, LispNames.DO_STAR);
		pieces(pieces, Pieces.DEFINITIONS, LispNames.HANDLER_BIND);
		pieces(pieces, Pieces.EXPANSIONS, LispNames.SYMBOL_MACROLET);
		pieces(pieces, Pieces.SLOTS, LispNames.WITH_SLOTS);
		pieces(pieces, Pieces.ACCESSORS, LispNames.WITH_ACCESSORS);
		pieces(pieces, Pieces.NAMINGS, LispNames.RESTART_BIND);
		pieces(pieces, Pieces.NAMED_SPEC, LispNames.WITH_HASH_TABLE_ITERATOR, LispNames.WITH_PACKAGE_ITERATOR,
				LispNames.WITH_SIMPLE_RESTART);
		pieces(pieces, Pieces.FUNCTIONS, LispNames.FLET, LispNames.LABELS);
		pieces(pieces, Pieces.MACROS, LispNames.MACROLET);
		pieces(pieces, Pieces.CASES, LispNames.CASE, LispNames.CCASE, LispNames.ECASE);
		pieces(pieces, Pieces.KEYED_CLAUSES, LispNames.CTYPECASE, LispNames.ETYPECASE, LispNames.TYPECASE);
		pieces(pieces, Pieces.HANDLERS, LispNames.HANDLER_CASE);
		pieces(pieces, Pieces.RESTARTS, LispNames.RESTART_CASE);
		pieces(pieces, Pieces.CLAUSES, LispNames.COND);
		pieces(pieces, Pieces.ASSIGNMENTS, LispNames.PSETQ, LispNames.SETQ);
		pieces(pieces, Pieces.STORES, LispNames.PSETF, LispNames.SETF);
		pieces(pieces, Pieces.FIRST_PLACE, LispNames.DECF, LispNames.INCF, LispNames.POP, LispNames.REMF);
		pieces(pieces, Pieces.SECOND_PLACE, LispNames.PUSH, LispNames.PUSHNEW);
		pieces(pieces, Pieces.PLACES, LispNames.ROTATEF);
		pieces(pieces, Pieces.SHIFTED_PLACES, LispNames.SHIFTF);
		pieces(pieces, Pieces.CORRECTED_PLACES, LispNames.ASSERT);
		pieces(pieces, Pieces.CONTROL, LispNames.FORMATTER);
		pieces(pieces, Pieces.NAME, LispNames.BLOCK, LispNames.RETURN_FROM);
		pieces(pieces, Pieces.VARIABLE, LispNames.DEFINE_SYMBOL_MACRO);
		pieces(pieces, Pieces.DEFINED_VARIABLE, LispNames.DEFCONSTANT, LispNames.DEFPARAMETER, LispNames.DEFVAR);
		pieces(pieces, Pieces.DEFINED_FUNCTION, LispNames.DEFUN);
		pieces(pieces, Pieces.DEFINED_GENERIC, LispNames.DEFGENERIC);
		pieces(pieces, Pieces.DEFINED_METHOD, LispNames.DEFMETHOD);
		pieces(pieces, Pieces.DEFINED_METHOD_COMBINATION, LispNames.DEFINE_METHOD_COMBINATION);
		pieces(pieces, Pieces.DEFINED_MACRO, LispNames.DEFINE_MODIFY_MACRO, LispNames.DEFINE_SETF_EXPANDER,
				LispNames.DEFMACRO, LispNames.DEFTYPE);
		pieces(pieces, Pieces.DEFINED_COMPILER_MACRO, LispNames.DEFINE_COMPILER_MACRO);
		pieces(pieces, Pieces.DEFINED_STORE, LispNames.DEFSETF);
		pieces(pieces, Pieces.DEFINED_STRUCT, LispNames.DEFSTRUCT);
		pieces(pieces, Pieces.LAMBDA_LIST, LispNames.LAMBDA);
		pieces(pieces, Pieces.PATTERN, LispNames.DESTRUCTURING_BIND);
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
				LispNames.MULTIPLE_VALUE_LIST, LispNames.POP, LispNames.STEP, LispNames.TIME);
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
				LispNames.SHIFTF, LispNames.WITH_ACCESSORS, LispNames.WITH_CONDITION_RESTARTS, LispNames.WITH_SLOTS);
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
