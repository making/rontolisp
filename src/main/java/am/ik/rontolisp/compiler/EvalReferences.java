package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

import am.ik.rontolisp.AsdfExports;
import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LambdaLists;
import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispCircularLiteral;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInstance;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispStructLiteral;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.MintedName;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.UiopExports;
import am.ik.rontolisp.macro.AssignedVariables;
import am.ik.rontolisp.macro.EvalMacroRows;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.MacroCallShapes;
import am.ik.rontolisp.macro.SymbolCensus;
import am.ik.rontolisp.macro.UserMacroRows;
import org.jspecify.annotations.Nullable;

/**
 * Makes the operators and variables a compiled {@code eval} can reach references of the
 * program, so the one gate each of them already has opens for it.
 *
 * <p>
 * {@code _eval} resolves an operator through the registry of compiled functions and a
 * variable through the global mirror, and the program holds a reference-gated wrapper
 * ({@link BuiltinFunctionWrappers#REFERENCE_GATED_FUNCTIONS}) or a standard variable only
 * when it names one: {@code (eval '(typep 1 'integer))} names {@code typep} as data,
 * which no gate counts, so the call found no function. Every gate does count a
 * {@code #'name}, and every standard variable's gate counts a mention, so this pass adds
 * those at the head of the program, ahead of any {@code in-package}, as forms that run
 * nothing. A built-in macro has no function to reference; the rows of the run-time table
 * ({@link EvalMacroRows}) a form can reach go at the head with them.
 *
 * <p>
 * Two cases, both syntactic like {@link RuntimeNameProducers}:
 * <ul>
 * <li>A program whose forms are its own data references the gated operators that data
 * spells: a quoted symbol, which is how {@code (list 'typep x ''integer)} spells one, and
 * every symbol a quoted list or vector holds, for {@code (cdr (assoc k '((is . typep))))}
 * is as good an operator and {@code (cdr '(is typep x 'integer))} as good a form
 * ({@link Scan#datum}). {@code make-hash-table} counts as one: its wrapper reads a
 * {@code :test} only beside the helper its reference selects.</li>
 * <li>A program that can evaluate a form it reads or builds at run time can reach any
 * name, so it references all of them, but for {@link #NOT_REFERENCED_FOR_READ_FORMS}. A
 * spliced ASDF system does not count here: a library's own {@code eval} of what it reads
 * (a feature probe, a config file) is no reason to put every wrapper in every program
 * using the library, and most such definitions are pruned later. Text the program holds
 * is no such form: a {@code read-from-string} of a string literal reads the names the
 * literal spells, and {@code intern}, {@code find-symbol} and {@code make-symbol} of one
 * build that name, so those names count as the program's data ({@link Scan#held}). The
 * printer's gates, which no operator or variable answers, find what such a text prints
 * and makes current quoted beside them: {@code prin1} and its {@code in-package} forms.
 * What {@code uiop} evaluates counts as what {@code eval} does.</li>
 * <li>A program that can turn a string into a name at run time
 * ({@link RuntimeNameProducers}) references the gated built-ins its strings spell: a
 * string that is the name as {@code intern} takes it, case and all, and each token, case
 * folded, of the text a literal {@code read-from-string} reads. Such a built-in's
 * function value exists only where its gate opens, and the {@code make-hash-table}
 * wrapper honours its {@code :test} only beside the helper a {@code #'make-hash-table}
 * selects. An ungated built-in needs nothing here: the registry's own probes read the
 * string spellings.</li>
 * </ul>
 */
public final class EvalReferences {

	/**
	 * What a form read at run time cannot reach unless the program names it.
	 * {@code sleep}: under {@code --component} its wrapper puts the whole module in async
	 * mode. {@code load}: a reference keeps every library definition from the pruner, so
	 * it comes only with a program whose code calls it, where they are kept already. The
	 * package-qualified operators are out of {@link #GATED_OPERATORS} altogether: the
	 * {@code rontolisp:} natives refuse the compile on the backends without them. The
	 * others are the library functions that would bring the most code for a program that
	 * rarely wants them: the operations on whole bit arrays, calendar time, the operators
	 * that change a package, streams made of streams, pathnames and the file system,
	 * readtables, the pretty printer, {@code compile-file}, and the CLOS protocol.
	 */
	private static final Set<String> NOT_REFERENCED_FOR_READ_FORMS = Set.of(LispNames.SLEEP, LispNames.LOAD, "BIT-AND",
			"BIT-ANDC1", "BIT-ANDC2", "BIT-EQV", "BIT-IOR", "BIT-NAND", "BIT-NOR", "BIT-NOT", "BIT-ORC1", "BIT-ORC2",
			"BIT-XOR", "DECODE-UNIVERSAL-TIME", "ENCODE-UNIVERSAL-TIME", "GET-DECODED-TIME", "DELETE-PACKAGE",
			"FIND-ALL-SYMBOLS", "MAKE-PACKAGE", "RENAME-PACKAGE", "SHADOW", "SHADOWING-IMPORT", "UNINTERN",
			"BROADCAST-STREAM-STREAMS", "CONCATENATED-STREAM-STREAMS", "ECHO-STREAM-INPUT-STREAM",
			"ECHO-STREAM-OUTPUT-STREAM", "MAKE-CONCATENATED-STREAM", "MAKE-ECHO-STREAM", "MAKE-TWO-WAY-STREAM",
			"SYNONYM-STREAM-SYMBOL", "TWO-WAY-STREAM-INPUT-STREAM", "TWO-WAY-STREAM-OUTPUT-STREAM", "DELETE-FILE",
			"DIRECTORY", "DIRECTORY-NAMESTRING", "ENOUGH-NAMESTRING", "ENSURE-DIRECTORIES-EXIST", "FILE-NAMESTRING",
			"HOST-NAMESTRING", "LOAD-LOGICAL-PATHNAME-TRANSLATIONS", "LOGICAL-PATHNAME",
			"LOGICAL-PATHNAME-TRANSLATIONS", "MAKE-PATHNAME", "MERGE-PATHNAMES", "NAMESTRING", "PARSE-NAMESTRING",
			"PATHNAME", "PATHNAME-DEVICE", "PATHNAME-DIRECTORY", "PATHNAME-HOST", "PATHNAME-MATCH-P", "PATHNAME-NAME",
			"PATHNAME-TYPE", "PATHNAME-VERSION", "PROBE-FILE", "RENAME-FILE", "TRANSLATE-LOGICAL-PATHNAME",
			"TRANSLATE-PATHNAME", "TRUENAME", "USER-HOMEDIR-PATHNAME", "WILD-PATHNAME-P", "COPY-READTABLE",
			"GET-DISPATCH-MACRO-CHARACTER", "GET-MACRO-CHARACTER", "MAKE-DISPATCH-MACRO-CHARACTER", "READTABLE-CASE",
			"READTABLEP", "SET-DISPATCH-MACRO-CHARACTER", "SET-MACRO-CHARACTER", "SET-SYNTAX-FROM-CHAR",
			"COPY-PPRINT-DISPATCH", "PPRINT", "PPRINT-DISPATCH", "PPRINT-FILL", "PPRINT-INDENT", "PPRINT-LINEAR",
			"PPRINT-NEWLINE", "PPRINT-TAB", "PPRINT-TABULAR", "SET-PPRINT-DISPATCH", "COMPILE-FILE",
			"COMPILE-FILE-PATHNAME", "INVALID-METHOD-ERROR", "MAKE-INSTANCES-OBSOLETE", "MAKE-LOAD-FORM-SAVING-SLOTS",
			"METHOD-COMBINATION-ERROR");

	private static final Set<String> GATED_OPERATORS = gatedOperators();

	/**
	 * What a string can name beside a run-time name producer: the built-ins whose
	 * function value a gate holds out unless the program names them -- the operators a
	 * form can reach, and the hash-table and array groups.
	 */
	private static final Set<String> STRING_NAMED = stringNamed();

	/**
	 * What runs a definition it is handed, where nothing was precompiled, by evaluating
	 * it. Its forms are the program's own data as those of {@code eval} are, but it is no
	 * reason to count forms it reads: {@code read-from-string} beside a {@code coerce}
	 * says nothing.
	 */
	private static final Set<String> COMPILING_OPERATORS = Set.of(LispNames.COMPILE, LispNames.COERCE);

	/** The operators of the places that store through places inside them. */
	private static final Set<String> INNER_PLACES = Set.of(LispNames.GETF, LispNames.LDB, LispNames.MASK_FIELD,
			LispNames.VALUES);

	/** The heads of the type specifiers a function can be of. */
	private static final Set<String> FUNCTION_TYPES = Set.of(LispNames.FUNCTION, "COMPILED-FUNCTION", LispNames.AND,
			LispNames.OR);

	private static final String SPECIAL = "SPECIAL";

	/** The word a {@code loop}'s walk over a package or a hash table starts with. */
	private static final String BEING = "BEING";

	/**
	 * The runtimes a {@code #'} reference injects ({@code FunctionDesignators}): no gate
	 * holds a wrapper of theirs, and a form naming one finds no function without it.
	 */
	private static final Set<String> INJECTED_BY_REFERENCE = Set.of(LispNames.COMPILE, LispNames.FIND_CLASS);

	/**
	 * What takes text or a name the compile does not read once a form names it: text the
	 * program holds that spells one can name anything.
	 */
	private static final Set<String> TAKES_UNSEEN_TEXT = Set.of(LispNames.LOAD, LispNames.READ,
			LispNames.READ_FROM_STRING, LispNames.READ_PRESERVING_WHITESPACE, LispNames.READ_DELIMITED_LIST,
			LispNames.INTERN, LispNames.FIND_SYMBOL, LispNames.MAKE_SYMBOL, LispNames.SYMBOL_CALL, LispNames.DO_SYMBOLS,
			LispNames.DO_EXTERNAL_SYMBOLS, LispNames.DO_ALL_SYMBOLS, LispNames.FIND_ALL_SYMBOLS, LispNames.APROPOS_LIST,
			LispNames.WITH_PACKAGE_ITERATOR);

	/**
	 * Whether a form can make a name out of text or a package's symbols other than by the
	 * symbol builders ({@link RuntimeNameProducers#anySymbolBuilderOfUnseenName}), asked
	 * where no library is spliced yet: by one of the operators that take it, or in a
	 * function of {@code uiop}, {@code asdf} or {@code ql}, which may read, intern or
	 * evaluate what it is handed.
	 * @param census the forms' names
	 * @return whether one can
	 */
	public static boolean readsNames(SymbolCensus census) {
		return TAKES_UNSEEN_TEXT.stream()
			.filter(name -> !LispNames.INTERN.equals(name) && !LispNames.FIND_SYMBOL.equals(name)
					&& !LispNames.MAKE_SYMBOL.equals(name))
			.anyMatch(census::holdsMember)
				|| census.holdsMember(LispNames.EVAL, LispNames.APROPOS, LispNames.GENTEMP)
				|| holdsWord(census, BEING)
						&& EvalMacroRows.packageWalkWords().stream().anyMatch(word -> holdsWord(census, word))
				|| Stream
					.of(UiopExports.subPackages().stream(), AsdfExports.subPackages().keySet().stream(),
							Stream.of(LispNames.UIOP_PKG, LispNames.ASDF_PKG, LispNames.QL_PKG, LispNames.QL_DIST_PKG))
					.flatMap(packages -> packages)
					.anyMatch(census::holdsPackage);
	}

	/** Whether a word of {@code loop} is spelled, a keyword one or another symbol. */
	private static boolean holdsWord(SymbolCensus census, String word) {
		return census.holdsMember(word, ":" + word);
	}

	/**
	 * What changes how text is cut into tokens: in a program naming one, a string literal
	 * does not say what a read of it names.
	 */
	private static final Set<String> CHANGES_SYNTAX = Set.of(LispNames.SET_MACRO_CHARACTER,
			LispNames.SET_DISPATCH_MACRO_CHARACTER, LispNames.MAKE_DISPATCH_MACRO_CHARACTER,
			LispNames.SET_SYNTAX_FROM_CHAR);

	/** What makes a form of text. */
	private static final Set<String> READERS = Set.of(LispNames.READ, LispNames.READ_FROM_STRING,
			LispNames.READ_PRESERVING_WHITESPACE, LispNames.READ_DELIMITED_LIST);

	/** Where the names an operator binds stand among its arguments. */
	private enum Bound {

		/** A list of names and of lists headed by one. */
		LIST,

		/** The head of the first argument. */
		ONE,

		/** A lambda list. */
		PARAMETERS,

		/** A lambda list behind a name. */
		NAMED_PARAMETERS,

		/** A list of names with a lambda list behind each. */
		DEFINITIONS,

		/** A form, then such names. */
		CLAUSES,

		/** The words of a {@code loop}'s clauses. */
		LOOP

	}

	/**
	 * The operators whose row in {@code eval-macros.lisp} binds through {@code let}, so
	 * through the hook that asks whether a name is special.
	 */
	private static final Map<String, Bound> LET_BINDERS = Map.ofEntries(Map.entry(LispNames.LET, Bound.LIST),
			Map.entry(LispNames.LET_STAR, Bound.LIST), Map.entry(LispNames.DO, Bound.LIST),
			Map.entry(LispNames.DO_STAR, Bound.LIST), Map.entry(LispNames.PROG, Bound.LIST),
			Map.entry(LispNames.PROG_STAR, Bound.LIST), Map.entry(LispNames.MULTIPLE_VALUE_BIND, Bound.LIST),
			Map.entry(LispNames.WITH_INPUT_FROM_STRING, Bound.ONE),
			Map.entry(LispNames.WITH_OUTPUT_TO_STRING, Bound.ONE), Map.entry(LispNames.WITH_OPEN_FILE, Bound.ONE),
			Map.entry(LispNames.WITH_OPEN_STREAM, Bound.ONE), Map.entry(LispNames.DOLIST, Bound.ONE),
			Map.entry(LispNames.DOTIMES, Bound.ONE), Map.entry(LispNames.DO_SYMBOLS, Bound.ONE),
			Map.entry(LispNames.DO_EXTERNAL_SYMBOLS, Bound.ONE), Map.entry(LispNames.DO_ALL_SYMBOLS, Bound.ONE),
			Map.entry(LispNames.DESTRUCTURING_BIND, Bound.PARAMETERS),
			Map.entry(LispNames.DEFMACRO, Bound.NAMED_PARAMETERS),
			Map.entry(LispNames.DEFINE_MODIFY_MACRO, Bound.NAMED_PARAMETERS),
			Map.entry(LispNames.DEFINE_COMPILER_MACRO, Bound.NAMED_PARAMETERS),
			Map.entry(LispNames.MACROLET, Bound.DEFINITIONS), Map.entry(LispNames.RESTART_CASE, Bound.CLAUSES),
			Map.entry(LispNames.LOOP, Bound.LOOP));

	/** Those that bind the parameters of a {@code lambda}. */
	private static final Map<String, Bound> LAMBDA_BINDERS = Map.of(LispNames.LAMBDA, Bound.PARAMETERS, LispNames.DEFUN,
			Bound.NAMED_PARAMETERS, LispNames.FLET, Bound.DEFINITIONS, LispNames.LABELS, Bound.DEFINITIONS,
			LispNames.HANDLER_CASE, Bound.CLAUSES);

	/** The words of a {@code loop} a name it binds follows. */
	private static final Set<String> LOOP_BINDING_WORDS = Set.of("FOR", "AS", "WITH", "AND", "INTO", "USING");

	/** What ends a token of text a {@code read} takes, a string's quote among them. */
	private static final String TOKEN_ENDS = "[\\s\\p{Z}\\p{Cc}()'`,\";]+";

	private static Set<String> gatedOperators() {
		Set<String> gated = new TreeSet<>(BuiltinFunctionWrappers.REFERENCE_GATED_FUNCTIONS);
		gated.addAll(BuiltinFunctionWrappers.COMPLEX_GATED_FUNCTIONS);
		gated.removeIf((name) -> PackageRegistry.splitQualified(name) != null);
		// Its wrapper comes with any hash-table operator, but makes the table its :test
		// asks for -- an eql one with none -- only beside the helper a #'make-hash-table
		// selects; without the reference a form's table is an equal one whatever it asks.
		gated.add(LispNames.MAKE_HASH_TABLE);
		return Set.copyOf(gated);
	}

	private static Set<String> stringNamed() {
		Set<String> named = new TreeSet<>(GATED_OPERATORS);
		named.addAll(BuiltinFunctionWrappers.HASH_FUNCTIONS);
		named.addAll(BuiltinFunctionWrappers.ARRAY_FILL_POINTER_FUNCTIONS);
		named.removeAll(NOT_REFERENCED_FOR_READ_FORMS);
		return Set.copyOf(named);
	}

	private EvalReferences() {
	}

	/**
	 * The program with the references its evaluated forms need at its head.
	 * @param program the program after user-macro expansion, before any library splice,
	 * which has to see the references: a wrapper's body reaches the prelude
	 * @return the program, itself when it evaluates no form or needs no reference
	 */
	public static List<LispVal> process(List<LispVal> program) {
		return process(program, UserMacroRows.NONE, Set.of());
	}

	/**
	 * The program with the references its evaluated forms need at its head, and the
	 * macros of the program they can name at its end.
	 * @param program the program after user-macro expansion, before any library splice,
	 * which has to see the references: a wrapper's body reaches the prelude
	 * @param macros the macros the expansion consumed
	 * @param libraryFunctions the standard functions a library splice defines where the
	 * program names them
	 * @return the program, itself when it evaluates no form or needs no reference
	 */
	public static List<LispVal> process(List<LispVal> program, UserMacroRows macros, Set<String> libraryFunctions) {
		PlaceDefinitions places = PlaceDefinitions.of(program);
		if (!places.isEmpty()) {
			return process(places.others(), macros, places, libraryFunctions);
		}
		return process(program, macros, places, libraryFunctions);
	}

	private static List<LispVal> process(List<LispVal> program, UserMacroRows macros, PlaceDefinitions places,
			Set<String> libraryFunctions) {
		Scan library = new Scan(true);
		Scan user = new Scan(false);
		List<LispVal> userForms = new ArrayList<>();
		scan(program, user, library, userForms);
		boolean runtimeMacroexpand = user.runtimeMacroexpand || library.runtimeMacroexpand;
		Set<String> libraryEvaluated = libraryQuotedNames(program, runtimeMacroexpand);
		SymbolCensus spelledByUser = SymbolCensus.of(userForms);
		Set<String> stringNamed = stringNamed(user, spelledByUser);
		if (stringNamed.contains(LispNames.EVAL)) {
			// A string the program's symbol builder spells as EVAL builds the function
			// that evaluates what a form of the reader carries.
			user.evaluates = true;
		}
		boolean readForms = readForms(user, spelledByUser, program);
		if (!readForms && !runsForms(user, library) && stringNamed.isEmpty() && !runtimeMacroexpand) {
			return program;
		}
		Set<String> spelled = new TreeSet<>(user.spelled);
		spelled.addAll(library.spelled);
		List<LispVal> macroRows = new ArrayList<>();
		Map<String, EvalMacroRows.UserRow> macroRowNames = macroRows(macros, places, readForms, userForms, user,
				libraryEvaluated, macroRows);
		boolean expandsAtRunTime = readForms || runtimeMacroexpand;
		Set<String> rowOperators = new TreeSet<>(expandsAtRunTime ? EvalMacroRows.operators() : spelled);
		if (runtimeMacroexpand) {
			rowOperators.addAll(EvalMacroRows.macroexpandOperators());
		}
		rowOperators.addAll(user.spelled);
		if (user.symbols.contains(LispNames.DEFUN) || library.symbols.contains(LispNames.DEFUN)) {
			rowOperators.add(LispNames.DEFUN);
		}
		if (rowOperators.contains(LispNames.LOOP) && (user.spellsBeing || library.spellsBeing)) {
			rowOperators.addAll(user.walks);
			rowOperators.addAll(library.walks);
		}
		boolean restarts = LispMacroExpander.usesRestartSystem(program)
				|| EvalMacroRows.establishesRestarts(rowOperators);
		EvalMacroRows.Stores stores = user.stores;
		if (restarts) {
			stores.addAll(user.corrections);
		}
		Predicate<String> macro = name -> user.definedMacros.contains(name)
				|| macroRowNames.containsKey(dispatchName(name));
		if (stores.expand(user.symbolMacros, user.definesAnySymbolMacro, macro)) {
			// A setq of a symbol macro is a setf of what it stands for.
			rowOperators.add(LispNames.SETF);
			if (rowOperators.contains(LispNames.MULTIPLE_VALUE_SETQ)) {
				stores.operators().add(LispNames.VALUES);
			}
		}
		if (readForms || stores.anywhere() && user.symbols.contains(LispNames.VALUES)) {
			stores.operators().add(LispNames.VALUES);
		}
		// A place a symbol macro expands may hold arguments of its own: _eval resolves it
		// through the ordered store, which then sees them.
		boolean symbolMacros = rowOperators.contains(LispNames.SYMBOL_MACROLET)
				|| rowOperators.contains(LispNames.DEFINE_SYMBOL_MACRO)
				|| user.places.stream().anyMatch(PlaceDefinitions::ofSymbolMacro);
		boolean declaredPlaces = readForms || stores.operators().contains(LispNames.THE)
				|| stores.anywhere() && user.symbols.contains(LispNames.THE);
		boolean innerPlaces = readForms
				|| stores.inner(name -> user.symbolMacros.containsKey(name) || user.definesAnySymbolMacro, macro)
				|| stores.anywhere() && INNER_PLACES.stream().anyMatch(user.symbols::contains) && (symbolMacros
						|| declaredPlaces || !macroRowNames.isEmpty() || !user.definedMacros.isEmpty());
		removeWritten(program, stores.operators(), user.definesSetf || library.definesSetf);
		List<LispCons> definedPlaces = Stream.concat(user.places.stream(), library.places.stream()).toList();
		EvalMacroRows.Needs needs = new EvalMacroRows.Needs(
				expandsAtRunTime || user.bindsSpecial(library) || library.bindsSpecial(user),
				expandsAtRunTime || user.bindsSpecialParameter(library) || library.bindsSpecialParameter(user),
				expandsAtRunTime || user.malformed, expandsAtRunTime || user.holdsDotted(library, macros.names()),
				expandsAtRunTime || user.ordersStores || symbolMacros, declaredPlaces, writesMacroFunctions(program),
				restarts, stores.operators(), expandsAtRunTime || stores.anywhere(),
				expandsAtRunTime || user.definesSetf, expandsAtRunTime || user.namesFunctions,
				expandsAtRunTime || user.localSetf, expandsAtRunTime || LispMacroExpander.indexesStringInput(program),
				savesObjects(spelledByUser, program), definedPlaces, innerPlaces,
				expandsAtRunTime || user.symbols.contains(LispNames.GET_SETF_EXPANSION)
						|| spelledByUser.holds(LispNames.GET_SETF_EXPANSION)
						|| SymbolCensus.of(List.copyOf(definedPlaces)).holds(LispNames.GET_SETF_EXPANSION));
		EvalMacroRows.Selection rows = EvalMacroRows.select(rowOperators, needs, macroRowNames);
		Set<String> operators = new TreeSet<>(expandsAtRunTime ? GATED_OPERATORS : spelled);
		operators.addAll(rows.quoted());
		operators.retainAll(GATED_OPERATORS);
		if (expandsAtRunTime) {
			operators.removeAll(NOT_REFERENCED_FOR_READ_FORMS);
			if (user.namesLoad) {
				operators.add(LispNames.LOAD);
			}
		}
		operators.addAll(stringNamed);
		Set<String> named = new TreeSet<>();
		if (expandsAtRunTime) {
			operators.addAll(BuiltinFunctionWrappers.WIDENED_BY_REFERENCE);
			operators.addAll(INJECTED_BY_REFERENCE);
			named.addAll(libraryFunctions);
			named.removeAll(NOT_REFERENCED_FOR_READ_FORMS);
			named.addAll(PackageRegistry.standardVariableNames());
			named.add(LispNames.READ_CONDITION_NAMES);
		}
		else {
			operators.addAll(user.widened);
			operators.addAll(library.widened);
			// compile and coerce run a definition, which names neither, and a spliced
			// system's data is not what the program's eval runs.
			for (String name : INJECTED_BY_REFERENCE) {
				if (user.spelled.contains(name) && user.evaluates) {
					operators.add(name);
				}
			}
			// A symbol in the program's data is a mention every other gate counts; a
			// name its text spells is none until it stands here.
			for (String name : user.held) {
				if (libraryFunctions.contains(name) || PackageRegistry.standardVariableNames().contains(name)
						|| ClosRegistry.CONDITION_CLASS_NAMES.contains(name)) {
					named.add(name);
				}
			}
			if (user.printsHeld) {
				named.add(LispNames.PRIN1);
			}
		}
		if (operators.isEmpty() && rows.forms().isEmpty() && rows.macroDispatch() == null && named.isEmpty()) {
			return program;
		}
		List<LispVal> out = new ArrayList<>(program.size() + operators.size() + rows.forms().size() + 1);
		for (String operator : operators) {
			out.add(form(LispNames.FUNCTION, new LispSymbol(operator)));
		}
		if (!named.isEmpty() || !user.heldDirectives.isEmpty()) {
			List<LispVal> names = new ArrayList<>();
			for (String name : named) {
				names.add(new LispSymbol(name));
			}
			names.addAll(user.heldDirectives);
			out.add(form(LispNames.QUOTE, list(names)));
		}
		out.addAll(rows.forms());
		out.addAll(places.isEmpty() ? program : places.program());
		out.addAll(macroRows);
		if (rows.macroDispatch() != null) {
			out.add(macros.trailing(rows.macroDispatch()));
		}
		return out;
	}

	/**
	 * The definitions {@link #process} would add of the program's macros: what an
	 * expander calls, no form of the program spells.
	 * @param program the program after user-macro expansion, before any library splice
	 * @param macros the macros the expansion consumed
	 * @return the definitions, none where the program runs no form
	 */
	public static List<LispVal> macroRows(List<LispVal> program, UserMacroRows macros) {
		return macros.names().isEmpty() ? List.of() : macroRows(program, macros, PlaceDefinitions.of(program));
	}

	/**
	 * Puts what hands a definition of a place to the compiled {@code eval} where the mark
	 * of it stands ({@link LispNames#PLACE_DEFINITION}), when a form the program
	 * evaluates can name the place, and takes every other mark out.
	 * @param program the program as user-macro expansion answered it
	 * @param macros the macros and the places the expansion consumed
	 * @return the program without marks, itself when it holds none
	 */
	public static List<LispVal> placed(List<LispVal> program, UserMacroRows macros) {
		PlaceDefinitions places = PlaceDefinitions.marked(program, macros);
		if (!places.isEmpty()) {
			macroRows(program, macros, places);
		}
		return places.program();
	}

	private static List<LispVal> macroRows(List<LispVal> program, UserMacroRows macros, PlaceDefinitions places) {
		List<LispVal> rows = new ArrayList<>();
		Scan library = new Scan(true);
		Scan user = new Scan(false);
		List<LispVal> userForms = new ArrayList<>();
		List<LispVal> forms = places.others();
		scan(forms, user, library, userForms);
		// This helper runs on the unpruned program ahead of the tree-shaker, where a
		// dead library function's macroexpand call is still present: it must not make
		// every quoted name of every dead library form a row the pruner keeps live.
		// The program's own call does carry them (EvalReferences#process, on the live
		// program, asks with the library's flag too).
		Set<String> libraryEvaluated = libraryQuotedNames(forms, user.runtimeMacroexpand);
		SymbolCensus spelledByUser = SymbolCensus.of(userForms);
		Set<String> stringNamed = stringNamed(user, spelledByUser);
		if (stringNamed.contains(LispNames.EVAL)) {
			user.evaluates = true;
		}
		boolean readForms = readForms(user, spelledByUser, program);
		if (readForms || runsForms(user, library) || !stringNamed.isEmpty()) {
			macroRows(macros, places, readForms, userForms, user, libraryEvaluated, rows);
		}
		return rows;
	}

	private static boolean runsForms(Scan user, Scan library) {
		return user.evaluates || library.evaluates || user.compiles || library.compiles;
	}

	private static Set<String> stringNamed(Scan user, SymbolCensus spelledByUser) {
		return !user.stringNamed.isEmpty() && (RuntimeNameProducers.anyNameResolvable(spelledByUser::holds)
				|| RuntimeNameProducers.anySymbolBuilder(spelledByUser)) ? user.stringNamed : Set.of();
	}

	/**
	 * Walks the program's own forms and those of the systems spliced into it, each into a
	 * scan of its own.
	 */
	private static void scan(List<LispVal> program, Scan user, Scan library, List<LispVal> userForms) {
		int systems = 0;
		for (LispVal form : program) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head) {
				systems += LispNames.BEGIN_SYSTEM.equals(head.name()) ? 1
						: LispNames.END_SYSTEM.equals(head.name()) ? -1 : 0;
			}
			if (systems > 0) {
				library.code(form);
			}
			else {
				user.code(form);
				userForms.add(form);
			}
		}
		if (user.holdsEval && !user.evaluates) {
			user.evaluates = FunctionDesignators.turnsDataIntoCalls(program);
		}
	}

	/**
	 * Whether a program can evaluate a form of an operator: whether it carries its
	 * run-time row ({@link #process}), or reaches the arm of {@code _eval} for it.
	 * @param program the program after user-macro expansion
	 * @param operator the operator
	 * @return whether a form it evaluates can be headed by the operator
	 */
	public static boolean evaluates(List<LispVal> program, String operator) {
		Scan library = new Scan(true);
		Scan user = new Scan(false);
		List<LispVal> userForms = new ArrayList<>();
		scan(program, user, library, userForms);
		return readForms(user, SymbolCensus.of(userForms), program)
				|| (user.evaluates || library.evaluates || user.compiles || library.compiles)
						&& Stream.of(user.spelled, library.spelled, user.symbols, library.symbols)
							.anyMatch(names -> names.contains(operator));
	}

	/**
	 * Whether the program can evaluate a form it reads or builds, when it runs, out of
	 * text the compile does not read. Where it cannot, what the text it holds spells
	 * joins what its data spells.
	 */
	private static boolean readForms(Scan user, SymbolCensus spelledByUser, List<LispVal> program) {
		boolean any = user.loads || user.evaluates && user.reads;
		if (!any && user.evaluates) {
			Set<String> built = new TreeSet<>();
			any = RuntimeNameProducers.anySymbolBuilderOfUnseenName(spelledByUser, built);
			built.forEach(user::holdBuilt);
			any = any || user.reads || user.heldTextIsUnseen(program);
		}
		if (any || !user.evaluates && !user.compiles) {
			user.held.clear();
			user.printsHeld = false;
			user.heldDirectives.clear();
		}
		user.spellHeld();
		return any;
	}

	/**
	 * Whether the program's own forms call {@code make-load-form-saving-slots}, or
	 * {@code make-load-form} where a method of a spliced system may.
	 */
	private static boolean savesObjects(SymbolCensus spelledByUser, List<LispVal> program) {
		return spelledByUser.holds(LispNames.MAKE_LOAD_FORM_SAVING_SLOTS)
				|| spelledByUser.holds(LispNames.MAKE_LOAD_FORM)
						&& SymbolCensus.of(program).holds(LispNames.MAKE_LOAD_FORM_SAVING_SLOTS);
	}

	private static boolean mentions(LispVal form, Set<String> names) {
		if (form instanceof LispSymbol symbol) {
			String name = standardName(symbol);
			return name != null && names.contains(name);
		}
		LispVal cursor = form;
		while (cursor instanceof LispCons cons) {
			if (mentions(cons.car(), names)) {
				return true;
			}
			cursor = cons.cdr();
		}
		return cursor instanceof LispSymbol && mentions(cursor, names);
	}

	/**
	 * The names a form a program evaluates can spell, as the program says them BEFORE its
	 * macros are expanded: what the walk expanding them asks of a macro it finds defined
	 * below the top level. An operator that evaluates counts in a macro's template too.
	 */
	public static final class EvaluatedNames {

		private final boolean evaluates;

		private final boolean any;

		private final Set<String> spelled = new TreeSet<>();

		/**
		 * Reads a program.
		 * @param program the top-level forms as read
		 */
		public EvaluatedNames(List<LispVal> program) {
			Scan library = new Scan(true);
			Scan user = new Scan(false);
			scan(program, user, library, new ArrayList<>());
			this.spelled.addAll(user.symbols);
			this.spelled.addAll(library.symbols);
			boolean eval = user.evaluates || library.evaluates || this.spelled.contains(LispNames.EVAL);
			boolean load = user.loads || user.symbols.contains(LispNames.LOAD);
			this.evaluates = eval || load || user.compiles || library.compiles
					|| COMPILING_OPERATORS.stream().anyMatch(this.spelled::contains);
			Set<String> built = new TreeSet<>();
			boolean unseen = RuntimeNameProducers.anySymbolBuilderOfUnseenName(program, built);
			built.forEach(user::holdBuilt);
			this.any = load || eval && (user.reads || user.symbols.contains(LispNames.READ)
					|| user.symbols.contains(LispNames.READ_FROM_STRING) || unseen);
			this.spelled.addAll(user.held);
		}

		/**
		 * Whether an evaluated form can name a macro: data spells it, or a form of the
		 * program's own is read or built when it runs, which can name any macro but a
		 * spliced system's.
		 * @param macro the macro's name
		 * @param ofSystem whether a spliced system defines it
		 * @return whether one can
		 */
		public boolean canName(String macro, boolean ofSystem) {
			if (!this.evaluates) {
				return false;
			}
			PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(macro);
			String member = qualified == null ? macro : qualified.member();
			return this.any && !ofSystem || this.spelled.stream().anyMatch(name -> {
				PackageRegistry.QualifiedName spelling = PackageRegistry.splitQualified(name);
				return member.equals(spelling == null ? name : spelling.member());
			});
		}

	}

	/**
	 * Takes the operators whose {@code (setf name)} function the program always has out
	 * of those a store has to find one for. One a {@code defun} below the top level makes
	 * too, or a {@code fmakunbound} retires, stays: the run-time function namespace holds
	 * the function, and not at all times.
	 * @param named whether the data names a {@code (setf name)} function, one a
	 * {@code fmakunbound} of a computed name can retire
	 */
	private static void removeWritten(List<LispVal> program, Set<String> stored, boolean named) {
		if (stored.isEmpty() || named && SymbolCensus.of(program).holds(LispNames.FMAKUNBOUND)
				&& RedefinedDefuns.writesComputedNames(program)) {
			return;
		}
		Set<String> conditional = new TreeSet<>();
		program.forEach(form -> conditionalPlaces(form, true, conditional));
		conditional.retainAll(stored);
		program.forEach(form -> removeWritten(form, stored));
		stored.addAll(conditional);
	}

	/**
	 * Collects the operators whose {@code (setf name)} function a {@code defun} below the
	 * top level makes or a {@code fmakunbound} retires.
	 */
	private static void conditionalPlaces(LispVal form, boolean topLevel, Set<String> conditional) {
		if (!(form instanceof LispCons list)) {
			return;
		}
		String operator = list.car() instanceof LispSymbol head ? standardName(head) : null;
		if (LispNames.QUOTE.equals(operator)) {
			return;
		}
		if (list.cdr() instanceof LispCons arguments) {
			LispVal name = LispNames.FMAKUNBOUND.equals(operator) ? Scan.quoted(arguments.car())
					: !topLevel && LispNames.DEFUN.equals(operator) ? arguments.car() : null;
			LispSymbol place = name == null ? null : LambdaLists.setfFunctionPlaceName(name);
			if (place != null) {
				conditional.add(place.name());
			}
		}
		boolean ofTopLevel = topLevel && LispNames.PROGN.equals(operator);
		for (LispVal cursor = list; cursor instanceof LispCons cell; cursor = cell.cdr()) {
			conditionalPlaces(cell.car(), ofTopLevel, conditional);
		}
	}

	/**
	 * Takes the operators whose {@code (setf name)} function a definition makes -- by its
	 * name, or as the accessor of a slot -- out of {@code stored}.
	 */
	private static void removeWritten(LispVal form, Set<String> stored) {
		if (!(form instanceof LispCons definition && definition.car() instanceof LispSymbol definer
				&& definition.cdr() instanceof LispCons rest)) {
			return;
		}
		String operator = standardName(definer);
		if (LispNames.PROGN.equals(operator)) {
			for (LispVal cursor = rest; cursor instanceof LispCons cell; cursor = cell.cdr()) {
				removeWritten(cell.car(), stored);
			}
		}
		else if (LispNames.DEFUN.equals(operator) || LispNames.DEFGENERIC.equals(operator)
				|| LispNames.DEFMETHOD.equals(operator)) {
			LispSymbol place = LambdaLists.setfFunctionPlaceName(rest.car());
			if (place != null) {
				stored.remove(place.name());
			}
		}
		else if ((LispNames.DEFCLASS.equals(operator) || LispNames.DEFINE_CONDITION.equals(operator))
				&& rest.cdr() instanceof LispCons direct && direct.cdr() instanceof LispCons slots) {
			for (LispVal slot = slots.car(); slot instanceof LispCons cell; slot = cell.cdr()) {
				LispVal option = cell.car() instanceof LispCons named ? named.cdr() : LispNil.INSTANCE;
				while (option instanceof LispCons key && key.cdr() instanceof LispCons value) {
					if (key.car() instanceof LispSymbol keyword && ":ACCESSOR".equals(keyword.name())
							&& value.car() instanceof LispSymbol accessor) {
						stored.remove(accessor.name());
					}
					option = value.cdr();
				}
			}
		}
	}

	/**
	 * Whether the program's code writes a macro function when it runs: a {@code defmacro}
	 * below the top level the walk left a definition of, or a
	 * {@code (setf macro-function)}.
	 */
	private static boolean writesMacroFunctions(List<LispVal> program) {
		SymbolCensus spelled = SymbolCensus.of(program);
		return spelled.holds(LispNames.SET_MACRO_FUNCTION)
				|| spelled.holds(LispNames.MACRO_FUNCTION) && LispMacroExpander.usesRuntimeSetfMacroFunction(program);
	}

	/**
	 * Selects the macros of the program a form its {@code eval} runs can name -- every
	 * one of the program's own when the forms are read at run time, else those a quoted
	 * form spells, and those the rows of those spell -- and makes their rows. The
	 * definitions of places are kept by the same rule.
	 * @param userForms the forms {@code user} walked
	 * @param rowDefinitions receives the definitions
	 * @return the dispatch names of the macros by name, and what their rows spell is
	 * added to {@code user}
	 */
	private static Map<String, EvalMacroRows.UserRow> macroRows(UserMacroRows macros, PlaceDefinitions places,
			boolean readForms, List<LispVal> userForms, Scan user, Set<String> libraryEvaluated,
			List<LispVal> rowDefinitions) {
		Map<String, EvalMacroRows.UserRow> byName = new LinkedHashMap<>();
		if (macros.names().isEmpty() && places.isEmpty()) {
			return byName;
		}
		Set<String> candidates = new TreeSet<>(macros.names());
		Set<String> wanted = quotedNames(userForms);
		wanted.addAll(libraryEvaluated);
		if (readForms) {
			wanted.addAll(macros.programNames());
			wanted.addAll(places.programNames());
		}
		Predicate<String> named = name -> wanted.contains(name) || user.symbols.contains(unqualified(name))
				|| user.held.contains(member(name));
		boolean grew = true;
		while (grew) {
			grew = false;
			for (LispVal form : places.keep(named)) {
				user.place(form);
				grew = true;
			}
			for (String name : candidates) {
				if (byName.containsKey(dispatchName(name))) {
					continue;
				}
				if (!named.test(name)) {
					continue;
				}
				String rowName = MintedName.MACRO_ROW.of(name);
				LispVal row = macros.row(name, rowName);
				if (row == null) {
					continue;
				}
				byName.put(dispatchName(name), new EvalMacroRows.UserRow(rowName, macros.tailAfter(name)));
				rowDefinitions.add(row);
				user.code(row);
				grew = true;
			}
		}
		return byName;
	}

	/**
	 * The definitions of places among a program's top-level forms, a global symbol
	 * macro's and a setf expander's, each kept where a form the program evaluates can
	 * name it: the calls that hand them to the compiled {@code eval}, or the marks the
	 * walk left where they stood ({@link #placed}).
	 */
	private static final class PlaceDefinitions {

		/**
		 * One definition.
		 *
		 * @param name what it defines
		 * @param ofSystem whether it is a spliced system's, which a form read at run time
		 * does not name
		 * @param handed answers the forms that hand it to {@code eval}, its call last
		 */
		private record Definition(String name, boolean ofSystem, Supplier<List<LispVal>> handed) {
		}

		private final List<LispVal> program;

		private final Map<LispVal, Definition> definitions = new java.util.IdentityHashMap<>();

		/** What the program has in the place of a form that holds one. */
		private final Map<LispVal, List<LispVal>> kept = new java.util.IdentityHashMap<>();

		private PlaceDefinitions(List<LispVal> program) {
			this.program = program;
		}

		/** The calls a program holds. */
		static PlaceDefinitions of(List<LispVal> program) {
			PlaceDefinitions places = new PlaceDefinitions(program);
			int systems = 0;
			for (LispVal form : program) {
				switch (operator(form)) {
					case LispNames.BEGIN_SYSTEM -> systems++;
					case LispNames.END_SYSTEM -> systems--;
					case LispNames.EVAL_DEFINE_SYMBOL_MACRO, LispNames.EVAL_DEFINE_SETF_EXPANDER -> places.definitions
						.put(form, new Definition(name((LispCons) form), systems > 0, () -> List.of(form)));
					default -> {
					}
				}
			}
			return places;
		}

		/** The marks a program holds. */
		static PlaceDefinitions marked(List<LispVal> program, UserMacroRows macros) {
			PlaceDefinitions places = new PlaceDefinitions(program);
			List<UserMacroRows.Place> held = macros.places();
			if (!held.isEmpty()) {
				for (LispVal form : program) {
					if (LispNames.PLACE_DEFINITION.equals(operator(form))) {
						int number = (int) ((LispInteger) ((LispCons) ((LispCons) form).cdr()).car()).value();
						places.definitions.put(form, new Definition(held.get(number).name(),
								held.get(number).ofSystem(), () -> macros.place(number)));
					}
				}
			}
			return places;
		}

		private static String operator(LispVal form) {
			return form instanceof LispCons cons && cons.car() instanceof LispSymbol head ? head.unqualifiedName() : "";
		}

		boolean isEmpty() {
			return this.definitions.isEmpty();
		}

		/** The program's forms that are none of them. */
		List<LispVal> others() {
			return isEmpty() ? this.program
					: this.program.stream().filter(form -> !this.definitions.containsKey(form)).toList();
		}

		/** The program with those kept. */
		List<LispVal> program() {
			if (isEmpty()) {
				return this.program;
			}
			List<LispVal> forms = new ArrayList<>();
			for (LispVal form : this.program) {
				if (this.definitions.containsKey(form)) {
					forms.addAll(this.kept.getOrDefault(form, List.of()));
				}
				else {
					forms.add(form);
				}
			}
			return forms;
		}

		/** What the program's own define. */
		Set<String> programNames() {
			Set<String> names = new TreeSet<>();
			this.definitions.values().forEach(definition -> {
				if (!definition.ofSystem()) {
					names.add(definition.name());
				}
			});
			return names;
		}

		/** The symbol macro, or the accessor, a call defines. */
		static String name(LispCons call) {
			return ((LispSymbol) Objects.requireNonNull(Scan.quoted(((LispCons) call.cdr()).car()))).name();
		}

		/** Whether a form is the call of a symbol macro's. */
		static boolean ofSymbolMacro(LispVal form) {
			return LispNames.EVAL_DEFINE_SYMBOL_MACRO.equals(operator(form));
		}

		/**
		 * Keeps those of the names, and answers the forms of the ones not kept before.
		 */
		List<LispVal> keep(Predicate<String> named) {
			List<LispVal> added = new ArrayList<>();
			for (LispVal form : this.program) {
				Definition definition = this.definitions.get(form);
				if (definition != null && !this.kept.containsKey(form) && named.test(definition.name())) {
					List<LispVal> handed = definition.handed().get();
					this.kept.put(form, handed);
					added.addAll(handed);
				}
			}
			return added;
		}

	}

	/**
	 * The symbols quoted data spells, each as the package its form stands in reads it.
	 */
	private static Set<String> quotedNames(List<LispVal> forms) {
		PackageResolver packages = new PackageResolver();
		Set<String> names = new TreeSet<>();
		for (LispVal form : forms) {
			packages.followReadPackageDirective(form);
			Scan scan = new Scan(false);
			scan.code(form);
			scan.symbols.forEach(symbol -> names.add(packages.readSpelling(symbol)));
			scan.variables.forEach(symbol -> names.add(packages.readSpelling(symbol)));
		}
		return names;
	}

	/**
	 * The symbols quoted data spells of the spliced systems' live top-level forms, each
	 * as the package its form stands in reads it: with {@code all} every form's, else
	 * only a form's that evaluates or compiles forms ({@code eval}/{@code compile}),
	 * where a library macro its own live function builds or reads at run time is carried
	 * as a row like the program's own ({@link #macroRows}). A program that calls
	 * {@code macroexpand-1} on a form it computes carries every library macro its quoted
	 * data spells: the walker hands it any of them.
	 */
	private static Set<String> libraryQuotedNames(List<LispVal> program, boolean all) {
		PackageResolver packages = new PackageResolver();
		Set<String> names = new TreeSet<>();
		int systems = 0;
		for (LispVal form : program) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head) {
				systems += LispNames.BEGIN_SYSTEM.equals(head.name()) ? 1
						: LispNames.END_SYSTEM.equals(head.name()) ? -1 : 0;
			}
			packages.followReadPackageDirective(form);
			if (systems <= 0) {
				continue;
			}
			Scan scan = new Scan(true);
			scan.code(form);
			if (all || scan.evaluates || scan.compiles) {
				scan.symbols.forEach(symbol -> names.add(packages.readSpelling(symbol)));
			}
		}
		return names;
	}

	/**
	 * The spelling the dispatch compares a name with: a name of {@code cl-user}
	 * qualified.
	 */
	private static String dispatchName(String name) {
		return PackageRegistry.splitQualified(name) == null ? LispNames.CL_USER_PKG + "::" + name : name;
	}

	/** A name without the package a spelling may carry. */
	private static String member(String name) {
		PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(name);
		return qualified == null ? name : qualified.member();
	}

	/** A name without the {@code cl-user} qualifier a spelling may carry. */
	private static String unqualified(String name) {
		PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(name);
		return qualified != null && LispNames.CL_USER_PKG.equals(qualified.pkg()) ? qualified.member() : name;
	}

	private static LispVal form(String operator, LispVal argument) {
		return list(List.of(new LispSymbol(operator), argument));
	}

	private static LispVal list(List<LispVal> elements) {
		LispVal list = LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			list = new LispCons(elements.get(i), list);
		}
		return list;
	}

	/**
	 * The name of the standard operator a symbol spells, or null when it spells none. The
	 * operator a {@code define-modify-macro} macro expands to counts as one: a definition
	 * quotes it in any package.
	 */
	private static @Nullable String standardName(LispSymbol symbol) {
		PackageRegistry.QualifiedName qualified = symbol.qualifiedName();
		if (qualified == null) {
			return symbol.name();
		}
		return LispNames.CL_PKG.equals(qualified.pkg()) || "COMMON-LISP".equals(qualified.pkg())
				|| LispNames.CL_USER_PKG.equals(qualified.pkg()) && LispNames.MODIFY_INTERNAL.equals(qualified.member())
						? qualified.member() : null;
	}

	/** The operators of {@code macroexpand-1}'s answers that stand for a store. */
	private static final Set<String> FOLDED_STORES = Set.of(LispNames.SETF_INTERNAL, LispNames.CHECK_TYPE_INTERNAL,
			LispNames.ASSERT_INTERNAL, LispNames.CCASE_INTERNAL, LispNames.CTYPECASE_INTERNAL);

	private static final class Scan {

		final Set<String> spelled = new TreeSet<>();

		/** Every symbol quoted data spells a call with ({@link #datum}). */
		final Set<String> symbols = new TreeSet<>();

		/**
		 * The other symbols of the forms evaluated where they stand, a variable each or
		 * the word of a clause: what can name a symbol macro.
		 */
		final Set<String> variables = new TreeSet<>();

		/**
		 * The calls that hand {@code eval} a definition of a place, one below the top
		 * level too.
		 */
		final List<LispCons> places = new ArrayList<>();

		/**
		 * The walks ({@link EvalMacroRows#loopWordWalk}) the symbols quoted alone name.
		 * They are the words of a {@code loop} built of its pieces where the data spells
		 * one and {@link #spellsBeing}: a type is named {@code symbol} too.
		 */
		final Set<String> walks = new TreeSet<>();

		/** Whether the data spells {@code being} apart from the word it introduces. */
		boolean spellsBeing;

		/**
		 * The built-ins quoted data calls with more than one argument whose function
		 * value takes them only beside a reference
		 * ({@link BuiltinFunctionWrappers#WIDENED_BY_REFERENCE}).
		 */
		final Set<String> widened = new TreeSet<>();

		/** The built-ins ({@link #STRING_NAMED}) a string spells. */
		final Set<String> stringNamed = new TreeSet<>();

		/**
		 * The names text the program holds spells, without a package: each token of the
		 * string literal a {@code read-from-string} in its code reads, and the string
		 * literal a symbol is built from. A form the program evaluates can hold their
		 * symbols as it holds those of its quoted data, where nothing else it can
		 * evaluate comes from text the compile does not read ({@link #readForms}).
		 */
		final Set<String> held = new TreeSet<>();

		/**
		 * Whether a form of such a text prints as {@code prin1} does
		 * ({@link LispMacroExpander#reachesPrin1FromTheSurface}).
		 */
		boolean printsHeld;

		/** The {@link CurrentPackageScan#directives} of the forms of such a text. */
		final List<LispVal> heldDirectives = new ArrayList<>();

		/** The names the forms of the data headed by a {@link #LET_BINDERS} bind. */
		final Set<String> boundInData = new TreeSet<>();

		/** The names those headed by a {@link #LAMBDA_BINDERS} bind. */
		final Set<String> parametersInData = new TreeSet<>();

		/**
		 * Whether the program's data spells a {@link #LET_BINDERS} apart from what it
		 * binds, or builds a form of one whose names are computed
		 * ({@link #builtBinding}): that form can bind any name the data spells.
		 */
		boolean bindsAnyName;

		/** The same of a {@link #LAMBDA_BINDERS}. */
		boolean bindsAnyParameter;

		/** Whether the data spells a {@link #LAMBDA_BINDERS} at all. */
		boolean makesFunctions;

		/**
		 * Whether the program's data holds a form with an argument count its operator
		 * does not take, or a place that is none ({@link MacroCallShapes}).
		 */
		boolean malformed;

		/** Whether it holds a dotted list one of its operators heads. */
		private boolean dotted;

		/**
		 * The other heads of the dotted lists of the forms evaluated where they stand:
		 * each calls a function unless a form binds the name, as a pattern does.
		 */
		private final Set<String> dottedInForms = new TreeSet<>();

		/** Those of the rest of its dotted lists, mostly a table's keys. */
		private final Set<String> dottedInData = new TreeSet<>();

		/**
		 * Those of them a call of an operator that is not {@code cl}'s is handed, by the
		 * operator: evaluated unless it is a macro.
		 */
		private final Map<String, Set<String>> dottedInCalls = new TreeMap<>();

		/** The operator of the call being walked for {@link #dottedInCalls}. */
		private @Nullable String handedTo;

		/** The functions the code defines. */
		private final Set<String> definedFunctions = new TreeSet<>();

		/**
		 * Whether it holds a store {@link EvalMacroRows#storesOutOfOrder}, or a
		 * {@code setf} apart from what it stores.
		 */
		boolean ordersStores;

		/** What it stores in. */
		final EvalMacroRows.Stores stores = new EvalMacroRows.Stores();

		/**
		 * What its {@code check-type}, {@code assert}, {@code ccase} and
		 * {@code ctypecase} store in, in a program of restarts.
		 */
		final EvalMacroRows.Stores corrections = new EvalMacroRows.Stores();

		/** The expansions of the symbol macros it defines. */
		final Map<String, List<LispVal>> symbolMacros = new TreeMap<>();

		/** Whether it holds an operator that defines one apart from what it defines. */
		boolean definesAnySymbolMacro;

		/** The names of the macros it defines. */
		final Set<String> definedMacros = new TreeSet<>();

		/** Whether it names a {@code (setf name)} function. */
		boolean definesSetf;

		/** Whether it holds one {@link EvalMacroRows#namesNoSymbol}. */
		boolean namesFunctions;

		/** Whether its data binds a local {@code (setf name)} function. */
		boolean localSetf;

		/** The names the program defines, or proclaims, special. */
		final Set<String> declaredSpecial = new TreeSet<>();

		/** The names a {@code (special ...)} of the data names. */
		final Set<String> declaredInData = new TreeSet<>();

		boolean evaluates;

		/** Whether the symbols of the data walked are no spelling ({@link #code}). */
		private boolean quiet;

		/**
		 * Whether the forms are a spliced system's, whose data spells what heads a list
		 * only: with every symbol counted, a list a library's macro helpers search
		 * ({@code (member name '(error cerror))}) put {@code cerror} in every program
		 * loading clack.
		 */
		private final boolean ofSystem;

		/**
		 * Whether a list or a vector of the program's data holds {@code eval}, for a
		 * computed call to take it out of.
		 */
		boolean holdsEval;

		boolean compiles;

		/**
		 * Whether the code calls {@code macroexpand} or {@code macroexpand-1} on a form
		 * whose operator it computes: the compiled runtime answers those from its row
		 * table, so the rows of every built-in macro and of the library macros quoted
		 * data spells are carried.
		 */
		boolean runtimeMacroexpand;

		/** Whether a {@code read} or a {@code read-from-string} takes unseen text. */
		boolean reads;

		/** Whether the program runs forms of text it does not hold. */
		boolean loads;

		/** Whether the program's code calls {@code load}. */
		boolean namesLoad;

		Scan(boolean ofSystem) {
			this.ofSystem = ofSystem;
		}

		/**
		 * Whether a form of the data binds a name that may be special: one defined or
		 * declared so here or in {@code other}, or one with the earmuffs a special a
		 * library spliced later defines by convention.
		 */
		boolean bindsSpecial(Scan other) {
			return names(this.boundInData, this.bindsAnyName).anyMatch(name -> special(name, other))
					|| bindsSpecialParameter(other);
		}

		/**
		 * Whether a function a form of the data makes has such a parameter, or can
		 * declare a name special another form binds.
		 */
		boolean bindsSpecialParameter(Scan other) {
			return names(this.parametersInData, this.bindsAnyParameter).anyMatch(name -> special(name, other))
					|| this.makesFunctions
							&& names(this.boundInData, this.bindsAnyName).anyMatch(this.declaredInData::contains);
		}

		private Stream<String> names(Set<String> bound, boolean any) {
			return any ? Stream.concat(bound.stream(), this.symbols.stream()) : bound.stream();
		}

		private boolean special(String name, Scan other) {
			return this.declaredSpecial.contains(name) || other.declaredSpecial.contains(name)
					|| this.declaredInData.contains(name)
					|| name.length() > 2 && name.startsWith("*") && name.endsWith("*");
		}

		/** Walks code: the head of every list, and the data of a {@code quote}. */
		void code(LispVal form) {
			boolean table = definesMacroTable(form);
			boolean wasQuiet = this.quiet;
			this.quiet = wasQuiet || table;
			try {
				walk(form);
			}
			finally {
				this.quiet = wasQuiet;
			}
		}

		/**
		 * Whether the form is the {@code macro-function} or
		 * {@code compiler-macro-function} the macro pass appends: its quoted table names
		 * every macro of the program, so what it quotes is no spelling of one.
		 */
		private static boolean definesMacroTable(LispVal form) {
			return form instanceof LispCons definition && definition.car() instanceof LispSymbol definer
					&& LispNames.DEFUN.equals(standardName(definer)) && definition.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name && (LispNames.MACRO_FUNCTION.equals(standardName(name))
							|| LispNames.COMPILER_MACRO_FUNCTION.equals(standardName(name)));
		}

		private void walk(LispVal form) {
			if (form instanceof LispString string) {
				nameIn(string.value());
				if (!this.ofSystem && string.value().contains("#.")) {
					holdTokens(string.value());
				}
				return;
			}
			if (LispTrees.holdsData(form)) {
				datum(form);
				return;
			}
			LispVal evaluated = evaluatedLiteral(form);
			if (evaluated != null) {
				this.evaluates = true;
				if (evaluated instanceof LispCons whole) {
					judge(whole, true);
					this.dotted = this.dotted || !whole.isProperList();
				}
				datum(evaluated, false);
				return;
			}
			if (form instanceof LispCons definition && definition.car() instanceof LispSymbol definer
					&& definition.cdr() instanceof LispCons rest) {
				String name = standardName(definer);
				definedSpecial(name, rest);
				if (LispNames.EVAL_DEFINE_SETF_EXPANDER.equals(definer.unqualifiedName())) {
					this.places.add(definition);
				}
				if (LispNames.DEFUN.equals(name) && rest.car() instanceof LispSymbol function) {
					this.definedFunctions.add(function.name());
				}
				if (LispNames.DECLAIM.equals(name)) {
					for (LispVal cursor = rest; cursor instanceof LispCons cons; cursor = cons.cdr()) {
						if (cons.car() instanceof LispCons clause && clause.car() instanceof LispSymbol specifier
								&& SPECIAL.equals(standardName(specifier))) {
							symbolsOf(clause.cdr(), this.declaredSpecial);
						}
					}
				}
			}
			LispVal cursor = form;
			LispCons text = heldText(form);
			if (text != null) {
				holdTokens(((LispString) text.car()).value());
				cursor = text.cdr();
			}
			LispCons bindings = this.ofSystem ? null : builtBinding(form);
			if (bindings != null) {
				cursor = bindings;
			}
			if (listed(form) instanceof LispCons elements && quoted(elements.car()) instanceof LispSymbol operator) {
				judgeBuilt(new LispCons(operator, elements.cdr()));
			}
			else if (lastConsed(form) != null
					&& quoted(((LispCons) ((LispCons) form).cdr()).car()) instanceof LispSymbol operator
					&& !this.ofSystem && endsInAtom(form)) {
				judgeDotted(operator, false);
			}
			while (cursor instanceof LispCons cons) {
				if (cons.car() instanceof LispSymbol head) {
					String name = standardName(head);
					if (LispNames.QUOTE.equals(name) && cons.cdr() instanceof LispCons data) {
						datum(data.car());
						return;
					}
					this.evaluates = this.evaluates || LispNames.EVAL.equals(name);
					this.runtimeMacroexpand = this.runtimeMacroexpand || LispNames.MACROEXPAND.equals(name)
							|| LispNames.MACROEXPAND_1.equals(name);
					this.compiles = this.compiles || name != null && COMPILING_OPERATORS.contains(name)
							&& !(LispNames.COERCE.equals(name) && coercesToData(cons.cdr()));
					this.reads = this.reads || name != null && READERS.contains(name);
					if (LispNames.READ_FROM_STRING.equals(name) && cons.cdr() instanceof LispCons argument
							&& argument.car() instanceof LispString unseen) {
						if (heldText(cons) != null) {
							FunctionDesignators.namesRead(unseen.value()).forEach(this::nameIn);
						}
						else {
							// Not held text (a keyword after the text, or an escape in
							// it): its tokens are held and its forms judged as held
							// text's
							// are.
							holdTokens(unseen.value());
						}
					}
					this.namesLoad = this.namesLoad || LispNames.LOAD.equals(name);
					this.loads = this.loads || this.namesLoad;
					if (name == null) {
						evaluatesByUiop(head, cons.cdr());
					}
				}
				else {
					code(cons.car());
				}
				cursor = cons.cdr();
			}
		}

		/**
		 * Counts a form that hands {@code eval} a definition of a place: the expansion of
		 * a symbol macro as the form it is where the macro stands, a setf expander's
		 * function as the program's code.
		 */
		void place(LispVal form) {
			if (!PlaceDefinitions.ofSymbolMacro(form)) {
				code(form);
				return;
			}
			LispCons call = (LispCons) form;
			this.places.add(call);
			LispVal expansion = Objects.requireNonNull(quoted(((LispCons) ((LispCons) call.cdr()).cdr()).car()));
			this.symbolMacros.computeIfAbsent(PlaceDefinitions.name(call), name -> new ArrayList<>()).add(expansion);
			datum(expansion, false);
		}

		/** Counts the variable a {@code defvar} or a {@code defparameter} defines. */
		private void definedSpecial(@Nullable String definer, LispCons arguments) {
			if ((LispNames.DEFVAR.equals(definer) || LispNames.DEFPARAMETER.equals(definer))
					&& arguments.car() instanceof LispSymbol variable) {
				this.declaredSpecial.add(variable.name());
			}
		}

		/** Adds every symbol a tree holds. */
		private static void symbolsOf(LispVal tree, Set<String> names) {
			LispVal cursor = tree;
			while (cursor instanceof LispCons cons) {
				symbolsOf(cons.car(), names);
				cursor = cons.cdr();
			}
			if (cursor instanceof LispSymbol symbol) {
				names.add(symbol.name());
			}
		}

		/**
		 * Whether the type of a {@code coerce} is a literal that names no function: only
		 * a coerce to a function evaluates what it is handed.
		 */
		private static boolean coercesToData(LispVal arguments) {
			LispVal specifier = arguments instanceof LispCons object && object.cdr() instanceof LispCons type
					? quoted(type.car()) : null;
			if (specifier instanceof LispCons compound) {
				specifier = compound.car();
			}
			String name = specifier instanceof LispSymbol symbol ? standardName(symbol) : null;
			return name != null && PackageRegistry.isClSymbol(name) && !FUNCTION_TYPES.contains(name);
		}

		/** The form of an {@code (eval 'form)}, or null for any other form. */
		private static @Nullable LispVal evaluatedLiteral(LispVal form) {
			return form instanceof LispCons call && call.car() instanceof LispSymbol operator
					&& LispNames.EVAL.equals(standardName(operator)) && call.cdr() instanceof LispCons argument
					&& argument.cdr() instanceof LispNil ? quoted(argument.car()) : null;
		}

		/**
		 * Counts the binding form a call of {@code list} builds of a quoted operator and
		 * what follows it, as a backquote reads: {@code (list 'let (list (list 'x 1)))}.
		 * @return the cell behind the operator, or null for any other form
		 */
		private @Nullable LispCons builtBinding(LispVal form) {
			if (!(listed(form) instanceof LispCons elements && quoted(elements.car()) instanceof LispSymbol operator
					&& elements.cdr() instanceof LispCons bindings)) {
				return null;
			}
			String name = standardName(operator);
			Bound bound = name == null ? null : LET_BINDERS.getOrDefault(name, LAMBDA_BINDERS.get(name));
			if (name == null || bound != Bound.LIST && bound != Bound.ONE && bound != Bound.PARAMETERS) {
				return null;
			}
			named(operator);
			if (quoted(bindings.car()) instanceof LispVal constant) {
				dataBinding(name, new LispCons(constant, LispNil.INSTANCE));
				return bindings;
			}
			Set<String> names = new TreeSet<>();
			boolean known = true;
			if (bound == Bound.ONE) {
				known = builtName(bindings.car(), names);
			}
			else if (!(bindings.car() instanceof LispNil)) {
				LispVal cursor = listed(bindings.car());
				known = cursor != null;
				while (cursor instanceof LispCons cell) {
					known = builtName(cell.car(), names) && known;
					cursor = cell.cdr();
				}
			}
			if (LET_BINDERS.containsKey(name)) {
				this.boundInData.addAll(names);
				this.bindsAnyName = this.bindsAnyName || !known;
			}
			else {
				this.makesFunctions = true;
				this.parametersInData.addAll(names);
				this.bindsAnyParameter = this.bindsAnyParameter || !known;
			}
			return bindings;
		}

		/**
		 * Adds the name of one binding: {@code 'x}, {@code '(x 1)}, {@code (list 'x 1)}.
		 * @return whether the form spells it
		 */
		private static boolean builtName(LispVal binding, Set<String> names) {
			LispVal name = quoted(listed(binding) instanceof LispCons elements ? elements.car() : binding);
			if (name instanceof LispCons pair) {
				name = pair.car();
			}
			if (!(name instanceof LispSymbol symbol)) {
				return false;
			}
			names.add(symbol.name());
			return true;
		}

		/** The arguments of a call of {@code list}, or null for any other form. */
		private static @Nullable LispVal listed(LispVal form) {
			return form instanceof LispCons call && call.car() instanceof LispSymbol operator
					&& LispNames.LIST.equals(standardName(operator)) ? call.cdr() : null;
		}

		/** The last argument of a call of {@code cons} or {@code list*}, or null. */
		private static @Nullable LispVal lastConsed(LispVal form) {
			if (!(form instanceof LispCons call && call.car() instanceof LispSymbol operator
					&& call.cdr() instanceof LispCons arguments)) {
				return null;
			}
			String name = standardName(operator);
			return (LispNames.CONS.equals(name) || LispNames.LIST_STAR.equals(name)) && arguments.isProperList()
					? arguments.toList().getLast() : null;
		}

		/** Whether the value of a form is spelled as an atom or a dotted list. */
		private static boolean endsInAtom(LispVal form) {
			LispVal last = lastConsed(form);
			if (last != null) {
				return endsInAtom(last);
			}
			LispVal datum = quoted(form);
			if (datum == null) {
				return !(form instanceof LispCons || form instanceof LispSymbol || form instanceof LispNil);
			}
			return datum instanceof LispCons list ? !list.isProperList() : !(datum instanceof LispNil);
		}

		/** The datum of a {@code quote}, or null for any other form. */
		private static @Nullable LispVal quoted(LispVal form) {
			return form instanceof LispCons quote && quote.car() instanceof LispSymbol operator
					&& LispNames.QUOTE.equals(standardName(operator)) && quote.cdr() instanceof LispCons datum
							? datum.car() : null;
		}

		/**
		 * The cell of the string literal a call of {@code read-from-string} reads whole:
		 * with no keyword after it a read starts at the text's first character, and with
		 * no escape in it a token is the name it spells. Null for any other form.
		 */
		private static @Nullable LispCons heldText(LispVal form) {
			if (!(form instanceof LispCons call && call.car() instanceof LispSymbol operator
					&& LispNames.READ_FROM_STRING.equals(standardName(operator))
					&& call.cdr() instanceof LispCons argument && argument.car() instanceof LispString text)) {
				return null;
			}
			int following = 0;
			for (LispVal rest = argument.cdr(); rest instanceof LispCons cell; rest = cell.cdr()) {
				following++;
			}
			return following > 2 || !spellsItsNames(text.value()) ? null : argument;
		}

		/** Whether each symbol a read of the text makes is one of its tokens. */
		private static boolean spellsItsNames(String text) {
			for (int i = text.indexOf('\\'); i >= 0; i = text.indexOf('\\', i + 1)) {
				// #\x is a character; any other backslash escapes a symbol's.
				if (i == 0 || text.charAt(i - 1) != '#') {
					return false;
				}
			}
			// ~/name/ in a control string names a function no token spells.
			return text.indexOf('|') < 0 && !text.contains("~/");
		}

		/**
		 * Counts a function of {@code uiop}'s that evaluates what it is handed: quoted
		 * data and a text the program holds are its own, a thunk is called, and anything
		 * else, a file among it, is text the compile does not see. A designator is mostly
		 * a function or a name, so a computed one runs the program's data only.
		 */
		private void evaluatesByUiop(LispSymbol function, LispVal arguments) {
			PackageRegistry.QualifiedName name = function.qualifiedName();
			if (name == null || !UiopExports.isUiopFamily(name.pkg())) {
				return;
			}
			boolean calls = HeldText.UIOP_CALLERS.contains(name.member());
			if (!calls && !HeldText.UIOP_EVALUATORS.contains(name.member())) {
				return;
			}
			LispVal handed = arguments instanceof LispCons first ? first.car() : LispNil.INSTANCE;
			String operator = handed instanceof LispCons form && form.car() instanceof LispSymbol head
					? standardName(head) : null;
			if (handed instanceof LispString text && !HeldText.UIOP_LOAD.equals(name.member())) {
				if (!HeldText.evaluates(name.member(), text)) {
					return;
				}
				this.evaluates = true;
				if (spellsItsNames(text.value())) {
					holdTokens(text.value());
				}
				else {
					this.loads = true;
				}
			}
			else if (calls) {
				this.compiles = true;
			}
			else if (LispNames.QUOTE.equals(operator)) {
				this.evaluates = true;
			}
			else if (!LispNames.FUNCTION.equals(operator) && !LispNames.LAMBDA.equals(operator)) {
				this.loads = true;
			}
		}

		/**
		 * Whether a form evaluated out of the held names can come by a name they do not
		 * spell: a walk over a package's symbols, or text the program's own syntax cuts
		 * otherwise.
		 */
		boolean heldTextIsUnseen(List<LispVal> program) {
			if (this.held.isEmpty()) {
				return false;
			}
			if (this.held.contains(LispNames.LOOP)
					&& this.held.stream().anyMatch(name -> EvalMacroRows.loopWordWalk(name) != null)) {
				return true;
			}
			return program.stream().anyMatch(form -> mentions(form, CHANGES_SYNTAX));
		}

		/**
		 * Holds every name a read of the text can make a symbol of, in upper case as any
		 * readtable case folds a standard name: a token, and what follows a {@code #} and
		 * the character after it ({@code #'f}, {@code #:f}, {@code #.f}). A character's
		 * name and a keyword are no operator's.
		 */
		private void holdTokens(String text) {
			if (!this.ofSystem && text.contains("#.")) {
				// A #. in text the program reads evaluates a form: its tokens count as
				// what the program spells without making the program one that reads
				// unseen text.
				this.evaluates = true;
			}
			List<LispVal> forms = EvalMacroRows.heldForms(text);
			this.printsHeld = this.printsHeld || LispMacroExpander.reachesPrin1FromTheSurface(forms);
			for (LispVal form : forms) {
				this.dotted = this.dotted || form instanceof LispCons whole && !whole.isProperList();
				judgeRead(form, true);
				this.heldDirectives.addAll(CurrentPackageScan.directives(form));
			}
			for (String token : text.split(TOKEN_ENDS)) {
				String upper = token.toUpperCase(Locale.ROOT);
				nameIn(upper);
				String[] parts = upper.split("#+", -1);
				for (int i = 0; i < parts.length; i++) {
					String part = parts[i];
					if (i > 0 && part.startsWith("\\")) {
						continue;
					}
					hold(part);
					if (i > 0 && !part.isEmpty()) {
						nameIn(part.substring(1));
						hold(part.substring(1));
					}
				}
				hold(upper);
			}
		}

		/**
		 * Judges every list of a form read out of a text.
		 * @param evaluated whether it stands outside the form's quoted data
		 */
		private void judgeRead(LispVal form, boolean evaluated) {
			if (!(form instanceof LispCons list)) {
				return;
			}
			judge(list, evaluated);
			boolean inForms = evaluated
					&& !(list.car() instanceof LispSymbol operator && LispNames.QUOTE.equals(standardName(operator)));
			for (LispVal cursor = list; cursor instanceof LispCons cell; cursor = cell.cdr()) {
				judgeRead(cell.car(), inForms);
			}
		}

		/**
		 * Holds the name a string spells as a symbol: what follows its last colon. A name
		 * that takes text the compile does not read reads it.
		 */
		void hold(String spelling) {
			if (spelling.isEmpty() || spelling.startsWith(":")) {
				return;
			}
			String name = spelling.substring(spelling.lastIndexOf(':') + 1);
			if (name.isEmpty()) {
				return;
			}
			this.held.add(name);
			this.reads = this.reads || TAKES_UNSEEN_TEXT.contains(name);
		}

		/** Holds a name the program's code makes a symbol of, apart from any form. */
		void holdBuilt(String spelling) {
			hold(spelling);
			storesApart(spelling.substring(spelling.lastIndexOf(':') + 1));
		}

		/** Counts the held names as what quoted data spells. */
		void spellHeld() {
			for (String name : this.held) {
				LispSymbol symbol = new LispSymbol(name);
				this.symbols.add(name);
				spell(symbol);
				loopWord(symbol);
				if (BuiltinFunctionWrappers.WIDENED_BY_REFERENCE.contains(name)) {
					this.widened.add(name);
				}
			}
			if (this.held.stream().anyMatch(LET_BINDERS::containsKey)) {
				this.boundInData.addAll(this.held);
			}
			if (this.held.stream().anyMatch(LAMBDA_BINDERS::containsKey)) {
				this.makesFunctions = true;
				this.parametersInData.addAll(this.held);
			}
			if (this.held.contains(SPECIAL)) {
				this.declaredInData.addAll(this.held);
			}
			if (this.held.contains(LispNames.SETF)) {
				storesUnseen();
				this.localSetf = this.held.contains(LispNames.FLET) || this.held.contains(LispNames.LABELS)
						|| this.localSetf;
			}
			this.namesFunctions = this.namesFunctions || this.held.contains(LispNames.FUNCTION);
		}

		/**
		 * Counts an operator apart from the place it stores in or the name it defines.
		 */
		private void storesApart(String name) {
			if (LispNames.SETF.equals(name)) {
				storesUnseen();
			}
			else if (EvalMacroRows.stores(name)) {
				this.stores.addAnywhere();
			}
			else if (EvalMacroRows.assigns(name)) {
				this.stores.addAnyVariable();
			}
			else if (EvalMacroRows.definesSymbolMacros(name)) {
				this.definesAnySymbolMacro = true;
			}
			else if (AssignedVariables.corrects(name)) {
				this.corrections.addAnywhere();
			}
		}

		/** Counts a {@code setf} whose place, or whose function's name, is not seen. */
		private void storesUnseen() {
			this.ordersStores = true;
			this.stores.addAnywhere();
			this.definesSetf = true;
		}

		/**
		 * Walks quoted data. The program can take any piece of its own and evaluate that
		 * -- an element, the end of a pair, the tail of a list, what a vector or a slot
		 * holds --, so there every symbol spells an operator and every cell a call. A
		 * spliced system's data spells one with a symbol alone or at the head of a list.
		 */
		void datum(LispVal datum) {
			datum(datum, !this.ofSystem);
		}

		/**
		 * Walks quoted data.
		 * @param anywhere whether a symbol spells a call wherever it stands, or alone and
		 * at the head of a list only, as in a form evaluated as it stands: any other
		 * symbol there is a variable or the word of a clause, but among the arguments of
		 * an operator that is not {@code cl}'s, a macro of which can call what it is
		 * handed
		 */
		private void datum(LispVal datum, boolean anywhere) {
			switch (datum) {
				case LispString string -> {
					nameIn(string.value());
					if (!this.ofSystem && string.value().contains("#.")) {
						holdTokens(string.value());
					}
				}
				case LispSymbol symbol -> {
					// 'eval is the function a funcall or a symbol-function is handed.
					this.evaluates = this.evaluates || LispNames.EVAL.equals(standardName(symbol));
					call(symbol, LispNil.INSTANCE);
					loopWord(symbol);
				}
				case LispCons list -> list(list, anywhere);
				case LispArray array -> {
					for (LispVal element : array.data()) {
						if (element != null) {
							component(element);
						}
					}
				}
				case LispStructLiteral literal -> literal.slotValues().forEach(this::component);
				case LispInstance instance -> {
					for (int i = 0; i < instance.slotCount(); i++) {
						component(instance.slot(i));
					}
				}
				case LispCircularLiteral circle -> LispTrees.anyDatumNode(circle, node -> {
					if (node instanceof LispSymbol) {
						component(node);
					}
					return false;
				});
				default -> {
				}
			}
		}

		/** Walks what a vector or a structure holds. */
		private void component(LispVal value) {
			if (value instanceof LispSymbol symbol && !this.ofSystem) {
				piece(symbol, LispNil.INSTANCE);
			}
			else {
				datum(value);
			}
		}

		private void list(LispCons list, boolean anywhere) {
			LispCons setf = namedStore(list);
			if (setf != null) {
				named((LispSymbol) list.car());
				list(setf, anywhere);
				return;
			}
			if (list.car() instanceof LispSymbol head && list.cdr() instanceof LispCons rest) {
				String name = standardName(head);
				if (name != null && READERS.contains(name)) {
					// A reader handed to a form evaluated at run time reads text the
					// compile does not see (EvalReferences for quoted data).
					this.reads = true;
				}
				if (LispNames.QUOTE.equals(name)) {
					// 'f in a form is the function its funcall or mapcar is handed.
					datum(rest.car());
					if (!list.isProperList()) {
						judge(list, !anywhere);
					}
					return;
				}
				if (LispNames.SETF.equals(name) && rest.car() instanceof LispSymbol && rest.cdr() instanceof LispNil) {
					// (setf name) is a function's name, no assignment.
					this.definesSetf = true;
					return;
				}
				if (!anywhere && !this.ofSystem && callsWhatItIsHanded(name)) {
					if (!list.isProperList()) {
						judge(list, true);
					}
					this.handedTo = head.name();
					list(list, true);
					this.handedTo = null;
					return;
				}
			}
			judge(list, !anywhere);
			LispVal cursor = list;
			while (cursor instanceof LispCons cell) {
				cursor = cell.cdr();
				if (!(cell.car() instanceof LispSymbol symbol)) {
					datum(cell.car(), anywhere);
					continue;
				}
				if (anywhere) {
					piece(symbol, cursor);
					if (cell != list && cursor instanceof LispCons) {
						asks(new LispCons(symbol, cursor));
					}
				}
				else if (cell == list) {
					call(symbol, cursor);
				}
				else if (LispNames.IGNORED_VALUES.equals(symbol.name())) {
					// It stands in a lambda list, and selects the row of the call around.
					named(symbol);
				}
				else {
					this.variables.add(symbol.name());
				}
				if (LispNames.EVAL_WHEN.equals(standardName(symbol)) && cursor instanceof LispCons situations) {
					// (compile load eval) is a list of situations, no call of compile.
					cursor = situations.cdr();
				}
			}
			if (anywhere && cursor instanceof LispSymbol end) {
				piece(end, LispNil.INSTANCE);
			}
		}

		/**
		 * The {@code (setf (accessor argument...) value)} the row of {@code %setf} makes
		 * of the {@code (%setf 'accessor argument... value)} {@code macroexpand-1}
		 * answers, and the form of a correctable operator behind its answer: each stores
		 * in the place it holds. Null for any other list.
		 */
		private static @Nullable LispCons namedStore(LispCons list) {
			if (!(list.car() instanceof LispSymbol head) || !FOLDED_STORES.contains(head.name())) {
				return null;
			}
			try {
				return (LispCons) LispMacroExpander.foldNativeExpansion(list);
			}
			catch (IllegalArgumentException malformed) {
				return null;
			}
		}

		/**
		 * Counts what a form of the program's own asks of {@code _eval} by its shape.
		 * @param evaluated whether it is, or stands in, a form evaluated where it stands
		 */
		private void judge(LispCons form, boolean evaluated) {
			if (this.ofSystem) {
				return;
			}
			if (!form.isProperList()) {
				judgeDotted(form.car(), evaluated);
				return;
			}
			MacroCallShapes.Problem problem = MacroCallShapes.malformed(form);
			this.malformed = this.malformed || problem != null && !problem.met();
			asks(form);
		}

		/**
		 * Counts what a form the program's code builds asks of {@code _eval}. What its
		 * code makes the pieces of is not seen, only how many there are; one of
		 * {@code (list 'setf name)} is the name of a function.
		 * @param form the operator and the code of each argument
		 */
		private void judgeBuilt(LispCons form) {
			if (this.ofSystem) {
				return;
			}
			if (!form.isProperList()) {
				judgeDotted(form.car(), false);
				return;
			}
			boolean named = LispNames.SETF.equals(standardName((LispSymbol) form.car())) && form.properLength() == 2;
			this.malformed = this.malformed || !named && MacroCallShapes.problem(form) != null;
			asks(form);
		}

		/**
		 * Counts what a form, or the tail of a list that can be one, stores and names.
		 */
		private void asks(LispCons form) {
			this.ordersStores = this.ordersStores || EvalMacroRows.storesOutOfOrder(form);
			this.namesFunctions = this.namesFunctions || EvalMacroRows.namesNoSymbol(form);
			EvalMacroRows.stores(form, this.stores, this.corrections);
			EvalMacroRows.symbolMacros(form, this.symbolMacros);
			EvalMacroRows.macros(form, this.definedMacros);
			if (!this.ofSystem && LispMacroExpander.isIndexedWithInputFromString(form)) {
				// The row's expansion stores the place with a setf the data does not
				// spell.
				this.spelled.add(LispNames.SETF);
			}
		}

		/** Counts a dotted list by its head. */
		private void judgeDotted(LispVal head, boolean evaluated) {
			String called;
			if (head instanceof LispSymbol operator) {
				String name = standardName(operator);
				if (name != null && (EvalMacroRows.runs(name) || BuiltinCallArity.of(name) != null)) {
					this.dotted = true;
					return;
				}
				called = operator.name();
			}
			else if (head instanceof LispNil) {
				called = head.print();
			}
			else if (head instanceof LispCons lambda && lambda.car() instanceof LispSymbol operator
					&& LispNames.LAMBDA.equals(standardName(operator))) {
				called = LispNames.LAMBDA;
			}
			else {
				return;
			}
			if (evaluated) {
				this.dottedInForms.add(called);
				return;
			}
			this.dottedInData.add(called);
			if (this.handedTo != null) {
				this.dottedInCalls.computeIfAbsent(this.handedTo, operator -> new TreeSet<>()).add(called);
			}
		}

		/**
		 * Whether a form the program evaluates can be a dotted list.
		 * @param library the scan of the spliced systems
		 * @param macros the names of the program's macros
		 */
		boolean holdsDotted(Scan library, Set<String> macros) {
			return this.dotted || namesOperator(this.dottedInForms)
					|| this.dottedInCalls.entrySet()
						.stream()
						.anyMatch(call -> !macros.contains(call.getKey()) && namesOperator(call.getValue()))
					|| this.dottedInData.stream()
						.anyMatch(name -> this.definedFunctions.contains(name)
								|| library.definedFunctions.contains(name) || macros.contains(name));
		}

		private boolean namesOperator(Set<String> heads) {
			return heads.stream()
				.anyMatch(name -> !this.boundInData.contains(name) && !this.parametersInData.contains(name));
		}

		/** Counts a symbol among others of the program's data, and what follows it. */
		private void piece(LispSymbol symbol, LispVal following) {
			this.holdsEval = this.holdsEval || LispNames.EVAL.equals(standardName(symbol));
			call(symbol, following);
			if (BEING.equals(symbol.memberName())) {
				walkAfterBeing(following);
			}
		}

		/**
		 * Whether the expansion of a call can call a symbol among its arguments: the
		 * operator may name a macro of the program's, or it is the one of {@code cl}'s
		 * that makes a macro of a function's name.
		 */
		private static boolean callsWhatItIsHanded(@Nullable String operator) {
			return operator == null || !PackageRegistry.isClSymbol(operator)
					|| LispNames.DEFINE_MODIFY_MACRO.equals(operator);
		}

		/** Counts a symbol of the data as an operator, whatever it is handed. */
		private void named(LispSymbol operator) {
			if (!this.quiet) {
				this.symbols.add(unqualified(operator.name()));
			}
			spell(operator);
		}

		/** Counts a symbol of the data as the operator of a call. */
		private void call(LispSymbol operator, LispVal arguments) {
			named(operator);
			String name = standardName(operator);
			if (name == null) {
				return;
			}
			if (!(arguments instanceof LispCons rest)) {
				this.bindsAnyName = this.bindsAnyName || !this.ofSystem && LET_BINDERS.containsKey(name);
				if (!this.ofSystem) {
					storesApart(name);
				}
				if (!this.ofSystem && LAMBDA_BINDERS.containsKey(name)) {
					this.makesFunctions = true;
					this.bindsAnyParameter = true;
				}
				return;
			}
			dataBinding(name, rest);
			definedSpecial(name, rest);
			if (SPECIAL.equals(name)) {
				symbolsOf(rest, this.declaredInData);
			}
			if (rest.cdr() instanceof LispCons && BuiltinFunctionWrappers.WIDENED_BY_REFERENCE.contains(name)) {
				this.widened.add(name);
			}
			if (LispNames.LOOP.equals(name)) {
				loopWords(rest);
			}
		}

		/** Counts a symbol quoted alone as a word of a loop built of its pieces. */
		private void loopWord(LispSymbol word) {
			this.spellsBeing = this.spellsBeing || BEING.equals(word.memberName());
			String walk = EvalMacroRows.loopWordWalk(word.memberName());
			if (walk != null) {
				this.walks.add(walk);
			}
		}

		/** Counts the walks a loop's clauses name: {@code being the symbols}. */
		private void loopWords(LispVal clauses) {
			for (LispVal cursor = clauses; cursor instanceof LispCons cell; cursor = cell.cdr()) {
				if (cell.car() instanceof LispSymbol word && BEING.equals(word.memberName())) {
					walkAfterBeing(cell.cdr());
				}
			}
		}

		private void walkAfterBeing(LispVal clause) {
			if (!(clause instanceof LispCons article && article.cdr() instanceof LispCons rest)) {
				this.spellsBeing = true;
			}
			else if (rest.car() instanceof LispSymbol word) {
				// A clause's words are names: loop takes a keyword for one.
				String walk = EvalMacroRows.loopWordWalk(word.memberName());
				if (walk != null) {
					this.spelled.add(walk);
				}
			}
		}

		/** The names a quoted binding form binds. */
		private void dataBinding(String operator, LispCons arguments) {
			Bound inLet = LET_BINDERS.get(operator);
			if (inLet != null) {
				boundNames(inLet, arguments, this.boundInData);
			}
			Bound inLambda = LAMBDA_BINDERS.get(operator);
			if (inLambda != null) {
				this.makesFunctions = true;
				boundNames(inLambda, arguments, this.parametersInData);
				if (!this.ofSystem && (LispNames.FLET.equals(operator) || LispNames.LABELS.equals(operator))
						&& definesSetfFunction(arguments.car())) {
					this.localSetf = true;
				}
			}
		}

		/**
		 * Whether one of an {@code flet}'s or {@code labels}' definitions names a
		 * {@code (setf name)} function.
		 */
		private static boolean definesSetfFunction(LispVal definitions) {
			for (LispVal cursor = definitions; cursor instanceof LispCons cons; cursor = cons.cdr()) {
				if (cons.car() instanceof LispCons definition && definition.car() instanceof LispCons name
						&& name.car() instanceof LispSymbol head && LispNames.SETF.equals(standardName(head))) {
					return true;
				}
			}
			return false;
		}

		/** Default forms count with the names of a lambda list. */
		private static void boundNames(Bound bound, LispCons arguments, Set<String> names) {
			switch (bound) {
				case LIST -> {
					for (LispVal cursor = arguments.car(); cursor instanceof LispCons cons; cursor = cons.cdr()) {
						if ((cons.car() instanceof LispCons pair ? pair.car()
								: cons.car()) instanceof LispSymbol name) {
							names.add(name.name());
						}
					}
				}
				case ONE -> {
					if (arguments.car() instanceof LispCons first && first.car() instanceof LispSymbol name) {
						names.add(name.name());
					}
				}
				case PARAMETERS -> symbolsOf(arguments.car(), names);
				case NAMED_PARAMETERS -> lambdaListBehind(arguments, names);
				case DEFINITIONS -> {
					for (LispVal cursor = arguments.car(); cursor instanceof LispCons cons; cursor = cons.cdr()) {
						lambdaListBehind(cons.car(), names);
					}
				}
				case CLAUSES -> {
					for (LispVal cursor = arguments.cdr(); cursor instanceof LispCons cons; cursor = cons.cdr()) {
						lambdaListBehind(cons.car(), names);
					}
				}
				case LOOP -> {
					for (LispVal cursor = arguments; cursor instanceof LispCons cons; cursor = cons.cdr()) {
						if (cons.car() instanceof LispSymbol word && LOOP_BINDING_WORDS.contains(word.memberName())
								&& cons.cdr() instanceof LispCons following) {
							symbolsOf(following.car(), names);
						}
					}
				}
			}
		}

		private static void lambdaListBehind(LispVal definition, Set<String> names) {
			if (definition instanceof LispCons named && named.cdr() instanceof LispCons lambdaList) {
				symbolsOf(lambdaList.car(), names);
			}
		}

		/**
		 * The built-in a text names as one symbol's spelling, an optional {@code cl:}
		 * qualifier included.
		 */
		private void nameIn(String text) {
			if (text.isEmpty()) {
				return;
			}
			String name = standardName(new LispSymbol(text));
			if (name != null && STRING_NAMED.contains(name)) {
				this.stringNamed.add(name);
			}
		}

		private void spell(LispSymbol symbol) {
			String name = standardName(symbol);
			if (name != null && (GATED_OPERATORS.contains(name) || INJECTED_BY_REFERENCE.contains(name)
					|| EvalMacroRows.holds(name) || EvalMacroRows.stores(name))) {
				this.spelled.add(name);
			}
		}

	}

}
