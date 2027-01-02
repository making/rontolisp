package am.ik.rontolisp.macro;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SequencedSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.ReaderSymbols;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * The run-time half of the built-in macros for a compiled {@code eval}
 * ({@code eval-macros.lisp}, {@code .kb/eval-runtime.md}): a program gets the rows its
 * forms can reach, the definitions those rows need, and the dispatch {@code _eval}'s
 * unknown-operator path and {@code _store}'s unknown-place path call through the
 * registry. Which rows a program can reach is {@code EvalReferences}' scan; a row a
 * selected row expands to comes along here.
 */
public final class EvalMacroRows {

	private static final String ROW_PREFIX = "%EVAL-ROW-";

	/**
	 * The rows of the core macros {@code _eval} has arms for, which only a program
	 * calling {@code macroexpand} at run time carries ({@link #macroexpandOperators}):
	 * their names stay out of {@link #ROW_OPERATORS} so no other program gets them.
	 */
	private static final String MACROEXPAND_PREFIX = "%EVAL-MX-ROW-";

	/**
	 * The rows that stand in for those of {@link #ROW_PREFIX} in a program that uses the
	 * restart system.
	 */
	private static final String CORRECTABLE_PREFIX = "%EVAL-CORRECTABLE-";

	/**
	 * The rows that stand in for those of {@link #ROW_PREFIX} in a program that carries
	 * {@link LispNames#EVAL_SPECIAL_LET}: they hand it the declarations it looks for.
	 */
	private static final String SCOPED_PREFIX = "%EVAL-SCOPED-";

	/**
	 * The row that stands in for that of {@link #ROW_PREFIX} in a program whose data
	 * spells {@link LispNames#IGNORED_VALUES}: {@code multiple-value-call}'s.
	 */
	private static final String EXPANDED_PREFIX = "%EVAL-EXPANDED-";

	/**
	 * The row of {@code %obj-new} in a program calling
	 * {@code make-load-form-saving-slots}, whose answer is one.
	 */
	private static final String SAVED_ROW = "%EVAL-SAVED-" + LispNames.OBJ_NEW;

	/** The same beside the {@link #ROW_PREFIX} one. */
	private static final String SAVED_OR_MADE_ROW = "%EVAL-SAVED-OR-MADE-" + LispNames.OBJ_NEW;

	/**
	 * What {@code make-load-form-saving-slots} calls in such a program with the object it
	 * was handed.
	 */
	public static final String EVAL_SAVED_LAYOUT = "%EVAL-SAVED-LAYOUT";

	private static final String PLACE_PREFIX = "%EVAL-PLACE-";

	private static final String COUNTED = "%EVAL-COUNTED";

	private static final String MISCOUNTED = "%EVAL-MISCOUNTED";

	private static final String SHAPED = "%EVAL-SHAPED";

	private static final String PAIRED = "%EVAL-PAIRED";

	private static final String EXPAND_ONCE = "%EVAL-EXPAND-ONCE";

	private static final String IMPROPER = "%EVAL-IMPROPER";

	private static final String SPREAD = "%EVAL-SPREAD";

	private static final String SOFT_PREFIX = "%EVAL-SOFT-";

	/** The definitions selecting {@code _store}'s walk and car/cdr arms. */
	public static final String EVAL_STORE_ARMS_POSITION = "%EVAL-STORE-ARMS-POSITION";

	public static final String EVAL_STORE_ARMS_COMPOSITION = "%EVAL-STORE-ARMS-COMPOSITION";

	/**
	 * The helper the indexed {@code with-input-from-string} row calls for the stream's
	 * position. Selected only where an evaluated form can carry an {@code :index}, so a
	 * program whose text holds no {@code file-position} keeps its runtime out.
	 */
	public static final String EVAL_WIFS_INDEX = "%EVAL-WIFS-INDEX";

	/**
	 * The helper the indexed {@code with-input-from-string} row calls to run the body's
	 * thunk and store the index place's thunk, then close the stream.
	 */
	public static final String EVAL_WIFS_INDEXED = "%EVAL-WIFS-INDEXED";

	/**
	 * What {@code _eval} and {@code _store} call, on the JVM through the registry: the
	 * dispatches over the table and the functions of it their own arms ask. The runtime
	 * holds these names itself, so no form of a program that carries one spells it.
	 */
	public static final List<String> ENTRIES = List.of(LispNames.EVAL_EXPANSION, LispNames.EVAL_PLACE_EXPANSION,
			LispNames.EVAL_SPECIAL_LET, LispNames.EVAL_SPECIAL_LAMBDA, LispNames.EVAL_DEFUN_LAMBDA,
			LispNames.EVAL_MALFORMED, LispNames.EVAL_BINDINGS_P, LispNames.EVAL_KEYED_CLAUSES_P, LispNames.EVAL_PAIRS_P,
			LispNames.EVAL_JUDGED_LAMBDA, LispNames.EVAL_DEFINED_NAME, LispNames.EVAL_DOTTED,
			LispNames.EVAL_ORDERED_STORE, LispNames.EVAL_RUN_TIME_MACRO, LispNames.EVAL_MACRO_PLACE,
			LispNames.EVAL_SETF_FORM, LispNames.EVAL_SETF_NAME, LispNames.EVAL_NO_SETF, LispNames.EVAL_FUNCTION_NAMED,
			LispNames.EVAL_LOCAL_SETF_FORM, LispNames.EVAL_FUNCTION_NAMED_IN, EVAL_STORE_ARMS_POSITION,
			EVAL_STORE_ARMS_COMPOSITION, EVAL_WIFS_INDEX, EVAL_WIFS_INDEXED);

	private static final Map<String, LispVal> DEFINITIONS = load();

	private static final SequencedSet<String> ROW_OPERATORS = operatorsOf(ROW_PREFIX);

	private static final SequencedSet<String> MACROEXPAND_OPERATORS = operatorsOf(MACROEXPAND_PREFIX);

	private static final SequencedSet<String> CORRECTABLE_OPERATORS = operatorsOf(CORRECTABLE_PREFIX);

	/** In the order {@link #select} emits their rows. */
	private static final SequencedSet<String> SCOPED_OPERATORS = operatorsOf(SCOPED_PREFIX);

	private static final SequencedSet<String> PLACE_OPERATORS = operatorsOf(PLACE_PREFIX);

	/**
	 * The walks a word of a {@code loop} needs, which its clause parser does not bring: a
	 * package walk reaches the whole package table, so only a program spelling one
	 * carries it.
	 */
	private static final Map<String, String> LOOP_WORD_WALKS = Map.of("SYMBOL", "%EVAL-SYMBOLS-OF", "SYMBOLS",
			"%EVAL-SYMBOLS-OF", "EXTERNAL-SYMBOL", "%EVAL-EXTERNAL-SYMBOLS-OF", "EXTERNAL-SYMBOLS",
			"%EVAL-EXTERNAL-SYMBOLS-OF", "PRESENT-SYMBOL", "%EVAL-PRESENT-SYMBOLS-OF", "PRESENT-SYMBOLS",
			"%EVAL-PRESENT-SYMBOLS-OF");

	/** The operators of {@code _eval}'s own arms that read an argument. */
	public static final List<String> ARMS_READING_ONE = List.of(LispNames.QUOTE, LispNames.IF, LispNames.LET,
			LispNames.LAMBDA, LispNames.DEFUN, LispNames.FUNCTION, LispNames.WHEN, LispNames.UNLESS, LispNames.WHILE);

	/** Those of them that read a second one. */
	public static final List<String> ARMS_READING_TWO = List.of(LispNames.IF, LispNames.DEFUN);

	/** The operators of {@code _eval}'s own arms that take any number of arguments. */
	private static final Set<String> VARIADIC_ARMS = Set.of(LispNames.PROGN, LispNames.COND, LispNames.AND,
			LispNames.OR);

	/** The operators that store in a place, which a call of a macro can be. */
	private static final Set<String> STORING_OPERATORS = Set.of(LispNames.SETF, LispNames.PSETF, LispNames.PUSH,
			LispNames.PUSHNEW, LispNames.POP, LispNames.INCF, LispNames.DECF, LispNames.MODIFY_INTERNAL, LispNames.REMF,
			LispNames.ROTATEF, LispNames.SHIFTF);

	/** The operators that assign variables, which symbol macros can be, and no place. */
	private static final Set<String> ASSIGNING_OPERATORS = Set.of(LispNames.SETQ, LispNames.PSETQ,
			LispNames.MULTIPLE_VALUE_SETQ);

	/** The operators that define symbol macros. */
	private static final Set<String> SYMBOL_MACRO_DEFINERS = Set.of(LispNames.SYMBOL_MACROLET,
			LispNames.DEFINE_SYMBOL_MACRO, LispNames.WITH_ACCESSORS);

	/**
	 * The rows that evaluate a place's argument forms once to read the place and store
	 * it: where a macro call can be one, they are handed its expansion.
	 */
	private static final Set<String> UPDATING_OPERATORS = Set.of(LispNames.PUSH, LispNames.PUSHNEW, LispNames.POP,
			LispNames.INCF, LispNames.DECF, LispNames.MODIFY_INTERNAL, LispNames.REMF, LispNames.ROTATEF,
			LispNames.SHIFTF);

	/**
	 * The places that hold what a name names: a form spelling one reads it more often
	 * than it stores one, so the row comes only beside a storing operator.
	 */
	private static final Set<String> NAME_PLACES = Set.of(LispNames.SYMBOL_VALUE, LispNames.SYMBOL_FUNCTION,
			LispNames.FDEFINITION, LispNames.MACRO_FUNCTION);

	/**
	 * The places whose row comes only where a form stores in one: a form spelling the
	 * operator mostly calls it.
	 */
	private static final Set<String> STORED_PLACES = Set.of(LispNames.SUBSEQ, LispNames.APPLY, LispNames.FILL_POINTER,
			LispNames.FIND_CLASS, LispNames.COMPILER_MACRO_FUNCTION, LispNames.CLASS_NAME, LispNames.DOCUMENTATION,
			LispNames.LDB, LispNames.MASK_FIELD);

	/**
	 * The standard places neither a row nor {@code _store} has whose {@code (setf name)}
	 * function the prelude brings to a program that spells them.
	 */
	private static final Set<String> FUNCTION_PLACES = Set.of(LispNames.BIT, LispNames.SBIT, LispNames.SYMBOL_PLIST,
			LispNames.READTABLE_CASE);

	/** The accessors of {@code _store}'s own arms beside {@code c[ad]+r}. */
	private static final Set<String> ARM_PLACES = Set.of(LispNames.CAR, LispNames.CDR, LispNames.NTH, LispNames.FIRST,
			LispNames.SECOND, LispNames.THIRD, LispNames.FOURTH, LispNames.FIFTH, LispNames.SIXTH, LispNames.SEVENTH,
			LispNames.EIGHTH, LispNames.NINTH, LispNames.TENTH);

	/** The places {@code _store}'s walk arm handles. */
	private static final Set<String> POSITION_STORE_PLACES = Set.of(LispNames.NTH, LispNames.FIRST, LispNames.SECOND,
			LispNames.THIRD, LispNames.FOURTH, LispNames.FIFTH, LispNames.SIXTH, LispNames.SEVENTH, LispNames.EIGHTH,
			LispNames.NINTH, LispNames.TENTH);

	private static final String ANY_AREF = "%EVAL-STORE-ANY-AREF";

	/**
	 * The definitions that stand in for others where a form stores in a byte or through
	 * an {@code apply}.
	 */
	private static final Map<String, String> NESTED_STAND_INS = Map.of("%EVAL-ONCE-PLACE", "%EVAL-NESTED-ONCE-PLACE",
			"%EVAL-ARGUMENTS-OF", "%EVAL-NESTED-ARGUMENTS-OF");

	/** The one where a form stores in an array of a rank other than 1 and 2. */
	private static final Map<String, String> RANK_STAND_INS = Map.of("%EVAL-STORE-AREF", ANY_AREF);

	private static final String VALUES_STORES = "%EVAL-VALUES-STORES";

	private static final String EXPAND_PLACES = "%EVAL-EXPAND-PLACES";

	private static final String EXPAND_PLACES_SM = "%EVAL-EXPAND-PLACES-SM";

	private static final String EXPAND_PAIRS = "%EVAL-EXPAND-PAIRS";

	private static final String ORDERED_PAIRS = "%EVAL-ORDERED-PAIRS";

	private static final String ORDERED_PAIRS_ENV = "%EVAL-ORDERED-PAIRS-ENV";

	private static final String EXPAND_PLACES_THROUGH = "%EVAL-EXPAND-PLACES-THROUGH";

	private static final String STORES_THROUGH = "%EVAL-STORES-THROUGH";

	/**
	 * What {@code get-setf-expansion} answers where a form can store through a setf
	 * expander, {@code (place env)}: the prelude's own knows a variable and a function.
	 */
	public static final String EVAL_SETF_EXPANSION = "%EVAL-SETF-EXPANSION";

	/**
	 * The definitions that stand in for others where a setf expander can define a place.
	 */
	private static final Map<String, String> EXPANDER_STAND_INS = Map.of("%EVAL-UPDATE-PLACE",
			"%EVAL-WRITTEN-UPDATE-PLACE", "%EVAL-UPDATE-PLACES", "%EVAL-WRITTEN-UPDATE-PLACES", "%EVAL-ROW-PSETF",
			"%EVAL-WRITTEN-PSETF");

	/** {@code (%eval-where FLAG then else)}, one of the two in a program's table. */
	private static final String WHERE = "%EVAL-WHERE";

	private EvalMacroRows() {
	}

	/**
	 * Whether a form of one of the operators establishes a restart, or handles with one.
	 * @param operators the operators a program's forms spell
	 * @return whether it uses the restart system
	 */
	public static boolean establishesRestarts(Collection<String> operators) {
		return operators.stream().anyMatch(LispMacroExpander.RESTART_SYSTEM_MACROS::contains);
	}

	/**
	 * The walk a word among a {@code loop}'s clauses needs, which {@link #select} takes
	 * among the operators.
	 * @param word the word's name, without a package
	 * @return the name of the walk's definition, or null for a word that needs none
	 */
	public static @Nullable String loopWordWalk(String word) {
		return LOOP_WORD_WALKS.get(word);
	}

	/**
	 * The words of a {@code loop}'s clauses that walk a package, after {@code being}.
	 * @return the words' names, without a package
	 */
	public static Set<String> packageWalkWords() {
		return LOOP_WORD_WALKS.keySet();
	}

	/**
	 * What a program's forms ask of {@code _eval} beside the rows of the operators they
	 * spell.
	 *
	 * @param specialLet whether a {@code let} has to ask whether it binds a special,
	 * which a run-time {@code defvar} or {@code declaim} always makes so
	 * @param specialLambda whether a {@code lambda} has to ask whether a parameter is
	 * special, which a {@code let} around its body then binds
	 * @param malformed whether a form can have arguments its operator does not take,
	 * which is then a {@code program-error} ({@link MacroCallShapes})
	 * @param dotted whether a form can be a dotted list, which is a {@code type-error}
	 * for every operator but a macro
	 * @param ordersStores whether a {@code setf} can tell that its value is evaluated
	 * ahead of the arguments of its place ({@link #storesOutOfOrder})
	 * @param declaredPlaces whether a form stores in a place inside a {@code the}, whose
	 * row expands to it as a macro call does
	 * @param writesMacros whether the program's code writes a macro function when it
	 * runs, which {@code _eval} then asks for; an eval'd {@code defmacro} always does
	 * @param restarts whether the program's code uses the restart system, or a form can
	 * ({@link #establishesRestarts})
	 * @param storedPlaces the operators of the places a form stores in
	 * ({@link Stores#operators})
	 * @param storesAnywhere whether a form can store in a place of any other operator the
	 * forms spell
	 * @param definesSetf whether a form can define a {@code (setf name)} function
	 * @param namesFunctions whether a form can be a {@code function} of what is neither a
	 * symbol nor a lambda expression ({@link #namesNoSymbol})
	 * @param localSetf whether a form can bind a local {@code (setf name)} function
	 * @param indexedStringInput whether an evaluated form can be an indexed
	 * {@code with-input-from-string}, whose row asks the stream's {@code file-position}
	 * @param savesObjects whether the program calls {@code make-load-form-saving-slots}
	 * @param places the definitions of symbol macros and setf expanders the program hands
	 * {@code _eval} when it runs
	 * @param innerPlaces whether a place a store goes back through can stand for another,
	 * as a macro call, a symbol macro or a {@code the} does ({@link Stores#inner})
	 * @param expandsSetf whether an expander, or the program's code, calls
	 * {@code get-setf-expansion}
	 */
	public record Needs(boolean specialLet, boolean specialLambda, boolean malformed, boolean dotted,
			boolean ordersStores, boolean declaredPlaces, boolean writesMacros, boolean restarts,
			Set<String> storedPlaces, boolean storesAnywhere, boolean definesSetf, boolean namesFunctions,
			boolean localSetf, boolean indexedStringInput, boolean savesObjects, List<LispCons> places,
			boolean innerPlaces, boolean expandsSetf) {

		private boolean defines(String definer) {
			return this.places.stream()
				.anyMatch(place -> place.car() instanceof LispSymbol head && definer.equals(head.unqualifiedName()));
		}

		private boolean storesIn(String operator) {
			return this.storesAnywhere || this.storedPlaces.contains(operator);
		}

		/**
		 * Whether a store can be of a place only a {@code (setf name)} function holds.
		 */
		private boolean storesByFunction() {
			return this.storesAnywhere || this.storedPlaces.contains(LispNames.APPLY)
					|| this.storedPlaces.stream().anyMatch(name -> !knownPlace(name));
		}

	}

	private static boolean knownPlace(String operator) {
		return PLACE_OPERATORS.contains(operator) || ARM_PLACES.contains(operator) || ANY_AREF.equals(operator)
				|| FUNCTION_PLACES.contains(operator) || LispNames.isCarCdrComposition(operator)
				|| LispNames.THE.equals(operator) || LispNames.VALUES.equals(operator);
	}

	/**
	 * What forms of a program's data store in, as far as the data says.
	 */
	public static final class Stores {

		private final Set<String> operators = new TreeSet<>();

		private final Set<String> variables = new TreeSet<>();

		private boolean anywhere;

		private boolean anyVariable;

		/** The operators of the places inside those that store through one. */
		private final Set<String> innerOperators = new TreeSet<>();

		/** The variables that are one. */
		private final Set<String> innerVariables = new TreeSet<>();

		/**
		 * The operators of the places, and of the places inside those that store through
		 * one.
		 * @return their names, to be changed
		 */
		public Set<String> operators() {
			return this.operators;
		}

		/**
		 * Whether a form can store in a place of any operator the forms spell.
		 * @return whether a place is not in the data as a store of it
		 */
		public boolean anywhere() {
			return this.anywhere;
		}

		/** Counts a storing operator apart from the place it stores in. */
		public void addAnywhere() {
			this.anywhere = true;
		}

		/** Counts an assigning operator apart from the variable it assigns. */
		public void addAnyVariable() {
			this.anyVariable = true;
		}

		/**
		 * Adds what other forms store in.
		 * @param other their stores
		 */
		public void addAll(Stores other) {
			this.operators.addAll(other.operators);
			this.variables.addAll(other.variables);
			this.innerOperators.addAll(other.innerOperators);
			this.innerVariables.addAll(other.innerVariables);
			this.anywhere = this.anywhere || other.anywhere;
			this.anyVariable = this.anyVariable || other.anyVariable;
		}

		/**
		 * Adds the places the variables stand for that are symbol macros, and counts a
		 * place a macro makes as any.
		 * @param symbolMacros the expansions the data gives a name
		 * @param unseen whether a form can define a symbol macro that is not among them
		 * @param macro whether an operator is a macro of a form
		 * @return whether a variable can be a symbol macro
		 */
		public boolean expand(Map<String, List<LispVal>> symbolMacros, boolean unseen, Predicate<String> macro) {
			if (this.anyVariable) {
				this.variables.addAll(symbolMacros.keySet());
			}
			Set<String> expanded = new TreeSet<>();
			boolean grew = true;
			while (grew) {
				grew = false;
				for (String name : List.copyOf(this.variables)) {
					List<LispVal> expansions = symbolMacros.get(name);
					if (expansions != null && expanded.add(name)) {
						expansions.forEach(this::add);
						grew = true;
					}
				}
			}
			boolean unknown = unseen && (this.anyVariable || !this.variables.isEmpty());
			this.anywhere = this.anywhere || unknown || this.operators.stream().anyMatch(macro);
			return unknown || !expanded.isEmpty();
		}

		/**
		 * Whether a place inside another can stand for a third, where the data has the
		 * stores whole.
		 * @param symbolMacro whether a variable can be a symbol macro
		 * @param macro whether an operator is a macro of a form
		 * @return whether one can
		 */
		public boolean inner(Predicate<String> symbolMacro, Predicate<String> macro) {
			return this.innerVariables.stream().anyMatch(symbolMacro)
					|| this.innerOperators.stream().anyMatch(name -> LispNames.THE.equals(name) || macro.test(name));
		}

		private void addInner(LispVal place) {
			if (place instanceof LispSymbol variable) {
				this.innerVariables.add(variable.name());
			}
			else if (place instanceof LispCons access && access.car() instanceof LispSymbol operator) {
				this.innerOperators.add(operator.name());
			}
			add(place);
		}

		private void add(LispVal place) {
			if (place instanceof LispSymbol variable) {
				this.variables.add(variable.name());
				return;
			}
			if (!(place instanceof LispCons access && access.car() instanceof LispSymbol operator
					&& access.isProperList())) {
				return;
			}
			this.operators.add(operator.name());
			List<LispVal> parts = access.toList();
			switch (operator.name()) {
				case LispNames.VALUES -> parts.subList(1, parts.size()).forEach(this::addInner);
				case LispNames.THE -> {
					if (parts.size() > 2) {
						add(parts.get(2));
					}
				}
				case LispNames.LDB, LispNames.MASK_FIELD -> {
					if (parts.size() > 2) {
						addInner(parts.get(2));
					}
				}
				case LispNames.GETF -> {
					if (parts.size() > 1) {
						addInner(parts.get(1));
					}
				}
				case LispNames.AREF -> {
					if (parts.size() != 3 && parts.size() != 4) {
						this.operators.add(ANY_AREF);
					}
				}
				default -> {
				}
			}
		}

	}

	/**
	 * Adds the places a form stores in.
	 * @param form the form
	 * @param stored receives those of an operator that stores in any program
	 * @param corrected receives those a {@code store-value} restart of a correctable
	 * operator stores in, which a program without restarts never does
	 */
	public static void stores(LispCons form, Stores stored, Stores corrected) {
		if (!(form.car() instanceof LispSymbol operator)) {
			return;
		}
		String name = operator.name();
		boolean assigns = ASSIGNING_OPERATORS.contains(name);
		if (!assigns && !STORING_OPERATORS.contains(name) && !AssignedVariables.corrects(name)
				&& !LispNames.WITH_INPUT_FROM_STRING.equals(name) || !form.isProperList()) {
			return;
		}
		if (STORING_OPERATORS.contains(name)) {
			AssignedVariables.places(name, form.toList()).forEach(stored::add);
		}
		else if (assigns) {
			AssignedVariables.places(name, form.toList()).forEach(place -> {
				if (place instanceof LispSymbol) {
					stored.add(place);
				}
			});
		}
		else if (AssignedVariables.corrects(name)) {
			AssignedVariables.places(name, form.toList()).forEach(corrected::add);
		}
		else {
			// The :index place stores the stream's position when the body exits normally.
			List<LispVal> parts = form.toList();
			if (parts.size() > 1 && parts.get(1) instanceof LispCons spec && spec.isProperList()) {
				List<LispVal> specParts = spec.toList();
				for (int i = 2; i + 1 < specParts.size(); i += 2) {
					if (specParts.get(i) instanceof LispSymbol key && ":INDEX".equals(key.name())) {
						stored.add(specParts.get(i + 1));
					}
				}
			}
		}
	}

	/**
	 * Adds the symbol macros a form defines, a {@code with-accessors}' among them.
	 * @param form the form
	 * @param symbolMacros receives the expansions by name
	 */
	public static void symbolMacros(LispCons form, Map<String, List<LispVal>> symbolMacros) {
		if (!(form.car() instanceof LispSymbol operator && form.cdr() instanceof LispCons rest)) {
			return;
		}
		boolean accessors = LispNames.WITH_ACCESSORS.equals(operator.name());
		if (LispNames.DEFINE_SYMBOL_MACRO.equals(operator.name())) {
			symbolMacro(rest, false, symbolMacros);
		}
		else if (accessors || LispNames.SYMBOL_MACROLET.equals(operator.name())) {
			for (LispVal cursor = rest.car(); cursor instanceof LispCons cell; cursor = cell.cdr()) {
				if (cell.car() instanceof LispCons binding) {
					symbolMacro(binding, accessors, symbolMacros);
				}
			}
		}
	}

	/**
	 * Adds the names of the macros a form defines.
	 * @param form the form
	 * @param macros receives the names
	 */
	public static void macros(LispCons form, Set<String> macros) {
		if (!(form.car() instanceof LispSymbol operator && form.cdr() instanceof LispCons rest)) {
			return;
		}
		if (LispNames.DEFMACRO.equals(operator.name()) && rest.car() instanceof LispSymbol name) {
			macros.add(name.name());
		}
		else if (LispNames.MACROLET.equals(operator.name())) {
			for (LispVal cursor = rest.car(); cursor instanceof LispCons cell; cursor = cell.cdr()) {
				if (cell.car() instanceof LispCons definition && definition.car() instanceof LispSymbol name) {
					macros.add(name.name());
				}
			}
		}
	}

	private static void symbolMacro(LispCons binding, boolean accessor, Map<String, List<LispVal>> symbolMacros) {
		if (binding.car() instanceof LispSymbol name && binding.cdr() instanceof LispCons expansion) {
			symbolMacros.computeIfAbsent(name.name(), key -> new ArrayList<>())
				.add(accessor ? list(expansion.car(), LispNil.INSTANCE) : expansion.car());
		}
	}

	/**
	 * Whether a form is a {@code function} of what is neither a symbol nor a lambda
	 * expression, a {@code (setf name)} among them.
	 * @param form the form
	 * @return whether {@code _eval}'s own arm has no function for it
	 */
	public static boolean namesNoSymbol(LispCons form) {
		return form.car() instanceof LispSymbol operator && LispNames.FUNCTION.equals(operator.name())
				&& form.cdr() instanceof LispCons rest && rest.cdr() instanceof LispNil
				&& !(rest.car() instanceof LispSymbol) && !(rest.car() instanceof LispCons lambda
						&& lambda.car() instanceof LispSymbol head && LispNames.LAMBDA.equals(head.name()));
	}

	/**
	 * Whether evaluating the value of a {@code setf} form ahead of the arguments of its
	 * place, as {@code _eval} does, can show: CLHS 5.1.1.1 has the arguments first. A
	 * dotted place shows too, as the type-error the reordering makes of its arguments.
	 * @param form the form
	 * @return whether the order can show
	 */
	public static boolean storesOutOfOrder(LispCons form) {
		if (!(form.car() instanceof LispSymbol operator) || !LispNames.SETF.equals(operator.name())) {
			return false;
		}
		for (LispVal rest = form.cdr(); rest instanceof LispCons place
				&& place.cdr() instanceof LispCons value; rest = value.cdr()) {
			if (isDotted(place.car())) {
				return true;
			}
			LispVal arguments = place.car() instanceof LispCons access ? access.cdr() : LispNil.INSTANCE;
			boolean valueStores = !LispMacroExpander.storesNothing(value.car());
			boolean valueVaries = !LispMacroExpander.isOrderFreeConstant(value.car());
			for (; arguments instanceof LispCons cell; arguments = cell.cdr()) {
				if (valueStores && !LispMacroExpander.isOrderFreeConstant(cell.car())
						|| valueVaries && !LispMacroExpander.storesNothing(cell.car())) {
					return true;
				}
			}
		}
		return false;
	}

	/** Whether a place, or one a store into it goes back through, is a dotted list. */
	private static boolean isDotted(LispVal place) {
		return place instanceof LispCons access && (!access.isProperList()
				|| LispMacroExpander.subplaces(access).stream().anyMatch(EvalMacroRows::isDotted));
	}

	/**
	 * What a selection brings into a program.
	 *
	 * @param forms the definitions and the generated dispatches, the variables first
	 * @param macroDispatch the dispatch over the rows of the program's own macros, which
	 * has to stand where the program's packages exist: null with no such macro
	 * @param quoted every symbol the selected definitions quote: what their expansions
	 * call, which the operator gates have to see
	 */
	public record Selection(List<LispVal> forms, @Nullable LispVal macroDispatch, Set<String> quoted) {

	}

	/**
	 * Whether a form spelling {@code name} needs the table.
	 * @param name a standard operator's name, or {@link LispNames#IGNORED_VALUES}
	 * @return true when a row or a place row holds it, or one stands in for another where
	 * it is spelled
	 */
	public static boolean holds(String name) {
		return ROW_OPERATORS.contains(name) || PLACE_OPERATORS.contains(name) || LispNames.IGNORED_VALUES.equals(name);
	}

	/**
	 * Whether {@code name} is a macro or a special operator {@code _eval} runs, by an arm
	 * or a row.
	 * @param name a standard operator's name
	 * @return true for one that is no function
	 */
	public static boolean runs(String name) {
		return ROW_OPERATORS.contains(name) || VARIADIC_ARMS.contains(name) || MacroCallShapes.of(name) != null;
	}

	/**
	 * The forms a text the program holds is read as, up to the first that cannot be, each
	 * a tree ({@link LispTrees#shieldCircles}).
	 * @param text the text a {@code read-from-string} takes
	 * @return the forms
	 */
	public static List<LispVal> heldForms(String text) {
		return LispReader.readPrefixFromString(text, Features.INTERPRETER, null)
			.forms()
			.stream()
			.map(LispTrees::shieldCircles)
			.toList();
	}

	/**
	 * Whether a form headed by {@code name} stores in a place, by a row or, for
	 * {@code setf}, by {@code _eval} itself.
	 * @param name a standard operator's name
	 * @return true for an operator whose place can be a call of a macro
	 */
	public static boolean stores(String name) {
		return STORING_OPERATORS.contains(name);
	}

	/**
	 * Whether a form headed by {@code name} assigns variables, and stores where one is a
	 * symbol macro.
	 * @param name a standard operator's name
	 * @return true for an operator that assigns variables alone
	 */
	public static boolean assigns(String name) {
		return ASSIGNING_OPERATORS.contains(name);
	}

	/**
	 * Whether a form headed by {@code name} defines symbol macros
	 * ({@link #symbolMacros}).
	 * @param name a standard operator's name
	 * @return true for an operator that does
	 */
	public static boolean definesSymbolMacros(String name) {
		return SYMBOL_MACRO_DEFINERS.contains(name);
	}

	/**
	 * Every operator the table holds, for a program whose forms can name anything,
	 * {@code defun} and every {@link #loopWordWalk walk} among them. The internal names
	 * {@code macroexpand-1} answers are not: the data of a program that expands a literal
	 * form spells them, and no text it reads.
	 * @return the operators
	 */
	public static Set<String> operators() {
		Set<String> all = new TreeSet<>(ROW_OPERATORS);
		all.removeIf(PackageRegistry::isClInternal);
		all.addAll(PLACE_OPERATORS);
		all.add(LispNames.DEFUN);
		all.addAll(LOOP_WORD_WALKS.values());
		return all;
	}

	/**
	 * The core macros a program calling {@code macroexpand} or {@code macroexpand-1} on a
	 * computed form carries rows for: the expansions {@code _eval}'s arms answer to.
	 * @return the operator names
	 */
	public static Set<String> macroexpandOperators() {
		return new TreeSet<>(MACROEXPAND_OPERATORS);
	}

	/**
	 * Whether a top-level definition is the table's, which the library tree-shaker may
	 * drop once no {@code eval} is left to reach it.
	 * @param name a defined name
	 * @return true for a definition of {@code eval-macros.lisp} or a generated dispatch
	 */
	public static boolean defines(String name) {
		return DEFINITIONS.containsKey(name) || LispNames.EVAL_EXPANSION.equals(name)
				|| LispNames.EVAL_PLACE_EXPANSION.equals(name) || LispNames.EVAL_GLOBAL_EXPANSION.equals(name)
				|| LispNames.EVAL_DOTTED.equals(name) || EVAL_WIFS_INDEX.equals(name) || EVAL_WIFS_INDEXED.equals(name);
	}

	/**
	 * The row of a macro of the program's.
	 *
	 * @param definition the name of the definition holding it: {@code (row args env)}
	 * answers the expansion
	 * @param tailAfter {@link UserMacroRows#tailAfter}
	 */
	public record UserRow(String definition, int tailAfter) {
	}

	/**
	 * The rows of {@code operators}, what they need, and the dispatches over them, with
	 * the rows of the program's own macros in the dispatch ahead of the built-ins'.
	 * @param operators the operators a program's forms spell, {@code defun} among them
	 * @param needs what the forms ask of {@code _eval} beside them
	 * @param userRows the macros whose rows the program carries, by name
	 * @return the selection, empty when nothing is selected
	 */
	public static Selection select(Collection<String> operators, Needs needs, Map<String, UserRow> userRows) {
		Set<String> selected = new LinkedHashSet<>();
		Set<String> quoted = new TreeSet<>();
		Deque<String> queue = new ArrayDeque<>();
		Table table = new Table();
		Set<String> correctable = needs.restarts() ? CORRECTABLE_OPERATORS : Set.of();
		boolean stores = operators.stream()
			.anyMatch(name -> STORING_OPERATORS.contains(name) || correctable.contains(name));
		for (String operator : operators) {
			if (ROW_OPERATORS.contains(operator)) {
				queue.add(ROW_PREFIX + operator);
			}
			if (MACROEXPAND_OPERATORS.contains(operator)) {
				queue.add(MACROEXPAND_PREFIX + operator);
			}
			if (correctable.contains(operator)) {
				queue.add(CORRECTABLE_PREFIX + operator);
			}
			if (PLACE_OPERATORS.contains(operator) && (STORED_PLACES.contains(operator)
					? stores && needs.storesIn(operator) : stores || !NAME_PLACES.contains(operator))) {
				queue.add(PLACE_PREFIX + operator);
			}
			if (LOOP_WORD_WALKS.containsValue(operator)) {
				queue.add(operator);
			}
		}
		if (operators.contains(LispNames.IGNORED_VALUES)) {
			queue.add(EXPANDED_PREFIX + LispNames.MULTIPLE_VALUE_CALL);
		}
		String savedRow = operators.contains(LispNames.OBJ_NEW) ? SAVED_OR_MADE_ROW : SAVED_ROW;
		if (needs.savesObjects()) {
			queue.addAll(List.of(savedRow, EVAL_SAVED_LAYOUT));
		}
		if (needs.specialLet() || needs.specialLambda() || operators.contains(LispNames.DEFVAR)
				|| operators.contains(LispNames.DEFPARAMETER) || operators.contains(LispNames.DECLAIM)) {
			queue.add(LispNames.EVAL_SPECIAL_LET);
		}
		if (needs.specialLambda()) {
			queue.add(LispNames.EVAL_SPECIAL_LAMBDA);
		}
		if (operators.contains(LispNames.DEFUN) && operators.contains(LispNames.RETURN_FROM)) {
			queue.add(LispNames.EVAL_DEFUN_LAMBDA);
		}
		if (needs.malformed()) {
			queue.addAll(List.of(LispNames.EVAL_MALFORMED, LispNames.EVAL_BINDINGS_P, LispNames.EVAL_KEYED_CLAUSES_P,
					LispNames.EVAL_PAIRS_P, LispNames.EVAL_JUDGED_LAMBDA, LispNames.EVAL_DEFINED_NAME));
		}
		if (needs.dotted()) {
			queue.add(IMPROPER);
			if (!userRows.isEmpty()) {
				queue.add(SPREAD);
			}
		}
		for (LispCons place : needs.places()) {
			LispTrees.anyCons(place, call -> {
				if (call.car() instanceof LispSymbol head && DEFINITIONS.containsKey(head.unqualifiedName())) {
					queue.add(head.unqualifiedName());
				}
				return false;
			});
		}
		boolean writesExpanders = operators.contains(LispNames.DEFSETF)
				|| operators.contains(LispNames.DEFINE_SETF_EXPANDER)
				|| needs.defines(LispNames.EVAL_DEFINE_SETF_EXPANDER);
		boolean through = stores && (writesExpanders || needs.innerPlaces());
		if (writesExpanders) {
			table.standIns().putAll(EXPANDER_STAND_INS);
			table.flag(":EXPANDERS", true);
			table.flag(":GETF", needs.storesIn(LispNames.GETF) || operators.contains(LispNames.GETF));
			table.flag(":BYTES", Stream.of(LispNames.LDB, LispNames.MASK_FIELD)
				.anyMatch(name -> needs.storesIn(name) || operators.contains(name)));
			table.flag(":APPLY", needs.storesIn(LispNames.APPLY) || operators.contains(LispNames.APPLY));
			if (needs.expandsSetf()) {
				queue.add(EVAL_SETF_EXPANSION);
			}
		}
		boolean ordersStores = needs.ordersStores() || through;
		if (ordersStores) {
			queue.add(ORDERED_PAIRS);
		}
		boolean symbolMacros = operators.contains(LispNames.SYMBOL_MACROLET)
				|| operators.contains(LispNames.DEFINE_SYMBOL_MACRO)
				|| needs.defines(LispNames.EVAL_DEFINE_SYMBOL_MACRO);
		if (ordersStores && symbolMacros && !through) {
			queue.add(ORDERED_PAIRS_ENV);
		}
		boolean storesValues = stores && needs.storedPlaces().contains(LispNames.VALUES);
		if (storesValues) {
			queue.add(VALUES_STORES);
		}
		table.flag(":SYMBOL-MACROS", symbolMacros);
		table.flag(":VALUES", storesValues);
		table.flag(":ASSIGNS-PLACES", symbolMacros && storesValues);
		if (stores && needs.storesByFunction() || needs.namesFunctions()) {
			queue.add(LispNames.EVAL_NO_SETF);
			if (needs.definesSetf()) {
				queue.add(LispNames.EVAL_SETF_NAME);
			}
		}
		if (needs.namesFunctions()) {
			queue.add(LispNames.EVAL_FUNCTION_NAMED);
		}
		if (needs.localSetf()) {
			queue.add(LispNames.EVAL_LOCAL_SETF);
			queue.add(LispNames.EVAL_LOCAL_SETF_FORM);
			queue.add(LispNames.EVAL_FUNCTION_NAMED_IN);
		}
		if (needs.writesMacros() || operators.contains(LispNames.DEFMACRO)
				|| operators.contains(LispNames.DEFINE_MODIFY_MACRO)
				|| stores && operators.contains(LispNames.MACRO_FUNCTION)) {
			queue.add(LispNames.EVAL_RUN_TIME_MACRO);
		}
		// The arms of _store's own places come where a form can store in one.
		Set<String> stored = stores ? needs.storedPlaces() : Set.of();
		boolean allArms = stores && (needs.storesAnywhere() || stored.stream().anyMatch(name -> !knownPlace(name)));
		if (allArms || stored.stream().anyMatch(POSITION_STORE_PLACES::contains)) {
			queue.add(EVAL_STORE_ARMS_POSITION);
		}
		if (allArms || stored.stream()
			.anyMatch(name -> LispNames.CAR.equals(name) || LispNames.CDR.equals(name) || LispNames.REST.equals(name)
					|| LispNames.isCarCdrComposition(name))) {
			queue.add(EVAL_STORE_ARMS_COMPOSITION);
		}
		drain(queue, selected, quoted, table);
		if (selected.stream().anyMatch(name -> name.startsWith("%EVAL-LOOP"))) {
			// The loop rows store their hidden variables as (nth k %eval-loop).
			queue.add(EVAL_STORE_ARMS_POSITION);
			drain(queue, selected, quoted, table);
		}
		if (symbolMacros && selected.contains(ROW_PREFIX + LispNames.PSETQ)) {
			// A variable of it that is a symbol macro is a place.
			queue.add(ROW_PREFIX + LispNames.PSETF);
			drain(queue, selected, quoted, table);
		}
		if (Stream.of(LispNames.APPLY, LispNames.LDB, LispNames.MASK_FIELD)
			.anyMatch(place -> selected.contains(PLACE_PREFIX + place))) {
			table.standIns().putAll(NESTED_STAND_INS);
		}
		if (selected.contains(PLACE_PREFIX + LispNames.APPLY) || needs.storesIn(ANY_AREF)) {
			table.standIns().putAll(RANK_STAND_INS);
		}
		boolean macros = !userRows.isEmpty() || selected.contains(LispNames.EVAL_RUN_TIME_MACRO)
				|| selected.contains(LispNames.EVAL_ROW_MACROLET);
		if (needs.dotted() && macros) {
			queue.add(EXPAND_ONCE);
			drain(queue, selected, quoted, table);
		}
		boolean macroPlaces = stores && (macros || needs.declaredPlaces());
		boolean updates = UPDATING_OPERATORS.stream().anyMatch(name -> selected.contains(ROW_PREFIX + name));
		boolean parallel = selected.contains(ROW_PREFIX + LispNames.PSETF);
		String expandPlaces = null;
		if (through) {
			table.flag(":EXPANDS", macroPlaces || symbolMacros);
			queue.add(STORES_THROUGH);
			expandPlaces = macroPlaces || symbolMacros ? EXPAND_PLACES_THROUGH : null;
		}
		else if (stores && symbolMacros) {
			expandPlaces = EXPAND_PLACES_SM;
		}
		else if (macroPlaces) {
			expandPlaces = EXPAND_PLACES;
		}
		if (expandPlaces != null && (updates || parallel && (through || symbolMacros))) {
			queue.add(expandPlaces);
		}
		if (macroPlaces) {
			queue.add(LispNames.EVAL_MACRO_PLACE);
			if (ordersStores && !through) {
				queue.add(EXPAND_PAIRS);
			}
		}
		drain(queue, selected, quoted, table);
		if (selected.contains(LispNames.EVAL_SPECIAL_LET)) {
			for (String operator : SCOPED_OPERATORS) {
				if (selected.contains(ROW_PREFIX + operator)) {
					queue.add(SCOPED_PREFIX + operator);
				}
			}
			drain(queue, selected, quoted, table);
		}
		if (needs.malformed()) {
			for (String operator : selectedOperators(selected, ROW_PREFIX)) {
				String predicate = piecesPredicate(operator);
				if (predicate != null) {
					queue.add(SHAPED);
					queue.add(predicate);
				}
			}
			drain(queue, selected, quoted, table);
		}
		List<LispVal> forms = new ArrayList<>();
		for (String name : selected) {
			if (isVariable(definition(name))) {
				forms.add(definition(name));
			}
		}
		for (String name : selected) {
			if (!isVariable(definition(name))) {
				forms.add(table.definition(name));
			}
		}
		Map<String, String> rows = new TreeMap<>();
		for (String operator : selectedOperators(selected, ROW_PREFIX)) {
			rows.put(operator,
					Stream.of(CORRECTABLE_PREFIX, SCOPED_PREFIX, EXPANDED_PREFIX)
						.map(prefix -> prefix + operator)
						.filter(selected::contains)
						.findFirst()
						.orElse(ROW_PREFIX + operator));
		}
		for (String operator : selectedOperators(selected, MACROEXPAND_PREFIX)) {
			rows.put(operator, MACROEXPAND_PREFIX + operator);
		}
		if (needs.savesObjects()) {
			rows.put(LispNames.OBJ_NEW, savedRow);
		}
		if (symbolMacros) {
			rows.computeIfPresent(LispNames.PSETQ, (name, row) -> ROW_PREFIX + LispNames.PSETF);
		}
		Map<String, String> expandedPlaces = new HashMap<>();
		if (expandPlaces != null) {
			for (String operator : UPDATING_OPERATORS) {
				expandedPlaces.put(operator, expandPlaces);
			}
			if (through || symbolMacros) {
				expandedPlaces.put(LispNames.PSETF, expandPlaces);
			}
			if (symbolMacros) {
				expandedPlaces.put(LispNames.PSETQ, expandPlaces);
			}
		}
		LispVal macroDispatch = null;
		if (!userRows.isEmpty()) {
			macroDispatch = expansion(rows, userRows, expandedPlaces, needs.malformed(), needs.dotted());
		}
		else if (!rows.isEmpty()) {
			forms.add(expansion(rows, userRows, expandedPlaces, needs.malformed(), needs.dotted() && macros));
		}
		if (needs.dotted()) {
			forms.add(dotted(macros, rows));
		}
		if (ordersStores || storesValues) {
			forms.add(orderedStore(through, ordersStores, macroPlaces && ordersStores, storesValues, symbolMacros));
		}
		if (selected.contains(EXPAND_ONCE)) {
			forms.add(globalExpansion(selected.contains(LispNames.EVAL_RUN_TIME_MACRO),
					!rows.isEmpty() || !userRows.isEmpty()));
		}
		List<String> places = selectedOperators(selected, PLACE_PREFIX);
		if (!places.isEmpty()) {
			forms.add(placeExpansion(places));
		}
		if (needs.indexedStringInput() && selected.contains(ROW_PREFIX + LispNames.WITH_INPUT_FROM_STRING)) {
			LispSymbol stream = new LispSymbol("STREAM");
			LispSymbol bodyThunk = new LispSymbol("BODY");
			LispSymbol storeThunk = new LispSymbol("STORE");
			forms.add(list(new LispSymbol(LispNames.DEFUN), new LispSymbol(EVAL_WIFS_INDEX), list(stream),
					list(new LispSymbol(LispNames.FILE_POSITION), stream)));
			forms.add(list(new LispSymbol(LispNames.DEFUN), new LispSymbol(EVAL_WIFS_INDEXED),
					list(bodyThunk, storeThunk, stream),
					list(new LispSymbol(LispNames.UNWIND_PROTECT),
							list(new LispSymbol(LispNames.MULTIPLE_VALUE_PROG1),
									list(new LispSymbol(LispNames.FUNCALL), bodyThunk),
									list(new LispSymbol(LispNames.FUNCALL), storeThunk)),
							list(new LispSymbol(LispNames.CLOSE), stream))));
		}
		return new Selection(List.copyOf(forms), macroDispatch, Set.copyOf(quoted));
	}

	/**
	 * The definitions as one program has them: one stands in for another, and each
	 * {@code (%eval-where FLAG then else)} is one of its two forms.
	 *
	 * @param standIns the names of the definitions that stand in, by the name they have
	 * @param flags the flags that are on
	 */
	private record Table(Map<String, String> standIns, Set<String> flags) {

		Table() {
			this(new HashMap<>(), new TreeSet<>());
		}

		void flag(String flag, boolean on) {
			if (on) {
				this.flags.add(flag);
			}
		}

		LispVal definition(String name) {
			String standIn = this.standIns.get(name);
			return standIn == null ? resolved(EvalMacroRows.definition(name))
					: renamed(resolved(EvalMacroRows.definition(standIn)), name);
		}

		private LispVal resolved(LispVal form) {
			if (!(form instanceof LispCons cons)) {
				return form;
			}
			if (cons.car() instanceof LispSymbol head && WHERE.equals(head.name())) {
				List<LispVal> parts = cons.toList();
				return resolved(parts.get(this.flags.contains(((LispSymbol) parts.get(1)).name()) ? 2 : 3));
			}
			LispVal car = resolved(cons.car());
			LispVal cdr = resolved(cons.cdr());
			return car == cons.car() && cdr == cons.cdr() ? form : new LispCons(car, cdr);
		}

	}

	private static void drain(Deque<String> queue, Set<String> selected, Set<String> quoted, Table table) {
		while (!queue.isEmpty()) {
			String name = queue.poll();
			if (selected.add(name)) {
				walk(table.definition(name), false, name.startsWith(SOFT_PREFIX), queue, quoted);
			}
		}
	}

	/**
	 * Follows a definition: any symbol naming a definition is a reference to it, and a
	 * symbol in quoted data, which is what an expansion is built of, a reference to that
	 * operator's row. A soft definition's data references nothing: it names a row only
	 * for a form spelling what that row serves.
	 */
	private static void walk(LispVal form, boolean inQuote, boolean soft, Deque<String> queue, Set<String> quoted) {
		if (form instanceof LispSymbol symbol) {
			if (DEFINITIONS.containsKey(symbol.name())) {
				queue.add(symbol.name());
			}
			if (inQuote) {
				quoted.add(symbol.name());
				if (ROW_OPERATORS.contains(symbol.name())) {
					queue.add(ROW_PREFIX + symbol.name());
				}
			}
			return;
		}
		LispVal cursor = form;
		if (cursor instanceof LispCons head && head.car() instanceof LispSymbol operator
				&& LispNames.QUOTE.equals(operator.name())) {
			if (!soft) {
				walk(head.cdr(), true, false, queue, quoted);
			}
			return;
		}
		while (cursor instanceof LispCons cons) {
			walk(cons.car(), inQuote, soft, queue, quoted);
			cursor = cons.cdr();
		}
	}

	private static List<String> selectedOperators(Set<String> selected, String prefix) {
		List<String> operators = new ArrayList<>();
		for (String name : selected) {
			if (name.startsWith(prefix)) {
				operators.add(name.substring(prefix.length()));
			}
		}
		operators.sort(null);
		return operators;
	}

	/**
	 * {@code (defun %eval-expansion (op form env) (if (%symbol-is op 'NAME) (row (cdr
	 * form) env) ... form))}. A chain the compilers turn into a search. Where a dotted
	 * form reaches it, asked for a macro's, the rows of the built-ins are behind
	 * {@code (if (%eval-tail form) form ...)}.
	 * @param builtIns the definition holding the row of each built-in
	 * @param expandedPlaces what expands the arguments of the rows that read and store a
	 * place, where one can be a macro call or a symbol macro
	 * @param counted whether the arguments of a built-in are judged
	 * @param dottedMacros whether a dotted form is asked for a macro's expansion
	 */
	private static LispVal expansion(Map<String, String> builtIns, Map<String, UserRow> userRows,
			Map<String, String> expandedPlaces, boolean counted, boolean dottedMacros) {
		LispSymbol op = new LispSymbol("%EVAL-OP");
		LispSymbol form = new LispSymbol("%EVAL-FORM");
		LispSymbol env = new LispSymbol("%EVAL-ENV");
		Map<String, String> rows = new LinkedHashMap<>();
		userRows.forEach((name, row) -> rows.put(name, row.definition()));
		builtIns.forEach(rows::putIfAbsent);
		Function<LispSymbol, LispVal> row = name -> {
			UserRow userRow = userRows.get(name.name());
			boolean judged = userRow == null ? counted : dottedMacros;
			LispVal arguments = !judged ? list(new LispSymbol(LispNames.CDR), form)
					: userRow == null ? judgedArguments(name.name(), form) : spreadArguments(userRow, form);
			String expand = expandedPlaces.get(name.name());
			LispVal passed = expand == null ? arguments : list(new LispSymbol(expand), arguments, env);
			return list(new LispSymbol(Objects.requireNonNull(rows.get(name.name()))), passed, env);
		};
		LispVal chain;
		if (dottedMacros) {
			List<String> others = rows.keySet().stream().filter(name -> !userRows.containsKey(name)).toList();
			chain = LispMacroExpander.nameChain(op, List.copyOf(userRows.keySet()), row,
					list(new LispSymbol(LispNames.IF), list(new LispSymbol(LispNames.EVAL_TAIL), form), form,
							LispMacroExpander.nameChain(op, others, row, form)));
		}
		else {
			chain = LispMacroExpander.nameChain(op, List.copyOf(rows.keySet()), row, form);
		}
		return list(new LispSymbol(LispNames.DEFUN), new LispSymbol(LispNames.EVAL_EXPANSION), list(op, form, env),
				chain);
	}

	/**
	 * {@link LispNames#EVAL_DOTTED}: what a macro makes of a dotted form of its, the
	 * answer of a package directive's own check, and the signal of any other form.
	 * @param macros whether a form can be a call of a macro of the program's or of a form
	 * it evaluates
	 * @param rows the definition holding the row of each built-in
	 */
	private static LispVal dotted(boolean macros, Map<String, String> rows) {
		LispSymbol form = new LispSymbol("%EVAL-FORM");
		LispSymbol env = new LispSymbol("%EVAL-ENV");
		LispSymbol written = new LispSymbol("%EVAL-WRITTEN");
		LispVal operator = list(new LispSymbol(LispNames.CAR), form);
		LispVal body = list(new LispSymbol(IMPROPER), form);
		if (rows.containsKey(LispNames.IN_PACKAGE)) {
			body = list(new LispSymbol(LispNames.IF),
					list(new LispSymbol(LispNames.EQ_GENERAL), operator,
							list(ReaderSymbols.QUOTE, new LispSymbol(LispNames.IN_PACKAGE))),
					list(new LispSymbol(MISCOUNTED), form, new LispString(""), new LispInteger(1),
							new LispString("a non-list")),
					body);
		}
		String definer = rows.get(LispNames.DEFPACKAGE);
		if (definer != null) {
			body = list(new LispSymbol(LispNames.IF),
					list(new LispSymbol(LispNames.EQ_GENERAL), operator,
							list(ReaderSymbols.QUOTE, new LispSymbol(LispNames.DEFPACKAGE))),
					list(new LispSymbol(definer), list(new LispSymbol(LispNames.CDR), form), env), body);
		}
		if (macros) {
			body = list(new LispSymbol(LispNames.LET),
					list(list(written, list(new LispSymbol(EXPAND_ONCE), form, env))),
					list(new LispSymbol(LispNames.IF), isForm(written, form), body, written));
		}
		return list(new LispSymbol(LispNames.DEFUN), new LispSymbol(LispNames.EVAL_DOTTED), list(form, env), body);
	}

	/**
	 * {@link LispNames#EVAL_ORDERED_STORE}:
	 * {@code (defun %eval-ordered-store (form env) (if (eq (car form) 'setf) (%eval-ordered-pairs (cdr form)) nil))},
	 * {@code %eval-values-stores} asked first where one can store in a
	 * {@code (values ...)}; {@code %eval-stores-through} alone where a form can store
	 * through a setf expander or a place inside another that stands for a third.
	 */
	private static LispVal orderedStore(boolean through, boolean ordersStores, boolean macroPlaces,
			boolean storesValues, boolean symbolMacros) {
		LispSymbol form = new LispSymbol("%EVAL-FORM");
		LispSymbol env = new LispSymbol("%EVAL-ENV");
		LispVal pairs = list(new LispSymbol(LispNames.CDR), form);
		LispVal store = list(ReaderSymbols.QUOTE, new LispSymbol(LispNames.SETF));
		LispVal expandedPairs = macroPlaces ? list(new LispSymbol(EXPAND_PAIRS), pairs, env) : pairs;
		LispVal orderedPairs = symbolMacros ? list(new LispSymbol(ORDERED_PAIRS_ENV), expandedPairs, env)
				: list(new LispSymbol(ORDERED_PAIRS), expandedPairs);
		LispVal ordered = !ordersStores ? list(new LispSymbol(VALUES_STORES), pairs) : orderedPairs;
		if (ordersStores && storesValues) {
			ordered = list(new LispSymbol(LispNames.OR), list(new LispSymbol(VALUES_STORES), pairs), ordered);
		}
		if (through) {
			ordered = list(new LispSymbol(STORES_THROUGH), pairs, env);
		}
		LispVal stores = symbolMacros
				? list(new LispSymbol(LispNames.MEMBER), list(new LispSymbol(LispNames.CAR), form),
						list(ReaderSymbols.QUOTE, list(new LispSymbol(LispNames.SETF), new LispSymbol(LispNames.SETQ))))
				: list(new LispSymbol(LispNames.EQ_GENERAL), list(new LispSymbol(LispNames.CAR), form), store);
		return list(new LispSymbol(LispNames.DEFUN), new LispSymbol(LispNames.EVAL_ORDERED_STORE), list(form, env),
				list(new LispSymbol(LispNames.IF), stores, ordered, LispNil.INSTANCE));
	}

	/**
	 * The arguments of a form of {@code operator}, or the signal its count or its shape
	 * makes.
	 */
	private static LispVal judgedArguments(String operator, LispSymbol form) {
		String predicate = piecesPredicate(operator);
		LispVal arguments = countedArguments(operator, form);
		return predicate == null ? arguments
				: list(new LispSymbol(SHAPED), form, list(new LispSymbol(predicate), arguments));
	}

	/** The arguments of a call of a macro of the program's, a dotted one judged. */
	private static LispVal spreadArguments(UserRow row, LispSymbol form) {
		return list(new LispSymbol(SPREAD), form,
				row.tailAfter() < 0 ? LispNil.INSTANCE : new LispInteger(row.tailAfter()));
	}

	private static @Nullable String piecesPredicate(String operator) {
		MacroCallShapes.Pieces pieces = MacroCallShapes.pieces(operator);
		return pieces == null ? null : pieces.predicate();
	}

	/**
	 * The arguments of a form of {@code operator}, or the signal its count makes. The row
	 * of a package directive judges its own ({@code eval-macros.lisp}): a dotted
	 * {@code defpackage} is a type-error there.
	 */
	private static LispVal countedArguments(String operator, LispSymbol form) {
		MacroCallShapes.Shape shape = LispNames.DEFPACKAGE.equals(operator) || LispNames.IN_PACKAGE.equals(operator)
				? null : MacroCallShapes.of(operator);
		if (shape == null) {
			return list(new LispSymbol(LispNames.CDR), form);
		}
		return shape.pairs() ? list(new LispSymbol(PAIRED), form)
				: list(new LispSymbol(COUNTED), form, new LispInteger(shape.min()),
						shape.max() == MacroCallShapes.UNBOUNDED ? LispNil.INSTANCE : new LispInteger(shape.max()));
	}

	/**
	 * {@link LispNames#EVAL_GLOBAL_EXPANSION}: a macro written when the program ran, then
	 * the table's.
	 */
	private static LispVal globalExpansion(boolean runTimeMacros, boolean table) {
		LispSymbol op = new LispSymbol("%EVAL-OP");
		LispSymbol form = new LispSymbol("%EVAL-FORM");
		LispSymbol env = new LispSymbol("%EVAL-ENV");
		LispSymbol written = new LispSymbol("%EVAL-WRITTEN");
		LispVal expansion = table ? list(new LispSymbol(LispNames.EVAL_EXPANSION), op, form, env) : form;
		LispVal body = runTimeMacros ? list(new LispSymbol(LispNames.LET),
				list(list(written, list(new LispSymbol(LispNames.EVAL_RUN_TIME_MACRO), op, form, env))),
				list(new LispSymbol(LispNames.IF), isForm(written, form), expansion, written)) : expansion;
		return list(new LispSymbol(LispNames.DEFUN), new LispSymbol(LispNames.EVAL_GLOBAL_EXPANSION),
				list(op, form, env), body);
	}

	/**
	 * {@code (defun %eval-place-expansion (op args value) (if (%symbol-is op 'NAME) (row
	 * args value) ... nil))}.
	 */
	private static LispVal placeExpansion(List<String> operators) {
		LispSymbol op = new LispSymbol("%EVAL-OP");
		LispSymbol args = new LispSymbol("%EVAL-ARGS");
		LispSymbol value = new LispSymbol("%EVAL-VALUE");
		LispVal chain = LispMacroExpander.nameChain(op, operators,
				(name) -> list(new LispSymbol(PLACE_PREFIX + name.name()), args, value), LispNil.INSTANCE);
		return list(new LispSymbol(LispNames.DEFUN), new LispSymbol(LispNames.EVAL_PLACE_EXPANSION),
				list(op, args, value), chain);
	}

	/**
	 * Whether an expansion is the form itself, a list: asked as a cons, which compares by
	 * identity alone.
	 */
	private static LispVal isForm(LispSymbol expansion, LispSymbol form) {
		return list(new LispSymbol(LispNames.AND), list(new LispSymbol(LispNames.CONSP), expansion),
				list(new LispSymbol(LispNames.EQ_GENERAL), expansion, form));
	}

	private static LispVal list(LispVal... elements) {
		LispVal list = LispNil.INSTANCE;
		for (int i = elements.length - 1; i >= 0; i--) {
			list = new LispCons(elements[i], list);
		}
		return list;
	}

	/** A definition of a function under another name. */
	private static LispVal renamed(LispVal definition, String name) {
		LispCons defun = (LispCons) definition;
		return new LispCons(defun.car(), new LispCons(new LispSymbol(name), ((LispCons) defun.cdr()).cdr()));
	}

	private static LispVal definition(String name) {
		return Objects.requireNonNull(DEFINITIONS.get(name), name);
	}

	private static boolean isVariable(LispVal definition) {
		return definition instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.DEFVAR.equals(head.name());
	}

	/** The operators with a definition of a prefix, sorted. */
	private static SequencedSet<String> operatorsOf(String prefix) {
		SequencedSet<String> operators = new TreeSet<>();
		for (String name : DEFINITIONS.keySet()) {
			if (name.startsWith(prefix)) {
				operators.add(name.substring(prefix.length()));
			}
		}
		return Collections.unmodifiableSequencedSet(operators);
	}

	private static Map<String, LispVal> load() {
		Map<String, LispVal> definitions = new LinkedHashMap<>();
		for (LispVal form : LispReader.readAllFromString(readSource())) {
			LispCons definition = (LispCons) form;
			LispCons rest = (LispCons) definition.cdr();
			definitions.put(((LispSymbol) rest.car()).name(), form);
		}
		return definitions;
	}

	private static String readSource() {
		try (InputStream in = EvalMacroRows.class.getResourceAsStream("eval-macros.lisp")) {
			if (in == null) {
				throw new IllegalStateException("eval-macros.lisp is missing from the classpath");
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
