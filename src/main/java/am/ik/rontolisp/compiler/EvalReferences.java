package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.macro.EvalMacroRows;
import am.ik.rontolisp.macro.LispMacroExpander;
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
 * spells: the head of a quoted list at any depth, or a quoted symbol, which is how
 * {@code (list 'typep x ''integer)} spells one. {@code make-hash-table} counts as one:
 * its wrapper reads a {@code :test} only beside the helper its reference selects.</li>
 * <li>A program that can evaluate a form it reads or builds at run time can reach any
 * name, so it references all of them, but for {@link #NOT_REFERENCED_FOR_READ_FORMS}. A
 * spliced ASDF system does not count here: a library's own {@code eval} of what it reads
 * (a feature probe, a config file) is no reason to put every wrapper in every program
 * using the library, and most such definitions are pruned later. Text the program holds
 * is no such form: a {@code read-from-string} of a string literal reads the names the
 * literal spells, and {@code intern}, {@code find-symbol} and {@code make-symbol} of one
 * build that name, so those names count as the program's data ({@link Scan#held}).</li>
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
	 * The directives {@code _eval} answers nil for instead of reporting an undefined
	 * function: a file a run-time {@code load} reads may start with them, and packages
	 * are resolved when a program compiles, so they have nothing to do. A program
	 * carrying a directive's row (a package directive's,
	 * {@code EvalMacroRows.DIRECTIVES}, or {@code declaim}'s, which makes a
	 * {@code special} proclamation's names special) runs that instead.
	 */
	public static final List<String> UNPROCESSED_DIRECTIVES = List.of(LispNames.IN_PACKAGE, LispNames.DEFPACKAGE,
			LispNames.DECLAIM);

	/**
	 * What a form read at run time cannot reach unless the program names it.
	 * {@code sleep}: under {@code --component} its wrapper puts the whole module in async
	 * mode. {@code load}: a reference keeps every library definition from the pruner. The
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

	private static final String SPECIAL = "SPECIAL";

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
	 * What changes how text is cut into tokens: in a program naming one, a string literal
	 * does not say what a read of it names.
	 */
	private static final Set<String> CHANGES_SYNTAX = Set.of(LispNames.SET_MACRO_CHARACTER,
			LispNames.SET_DISPATCH_MACRO_CHARACTER, LispNames.MAKE_DISPATCH_MACRO_CHARACTER,
			LispNames.SET_SYNTAX_FROM_CHAR);

	/** What makes a form of text. */
	private static final Set<String> READERS = Set.of(LispNames.READ, LispNames.READ_FROM_STRING,
			LispNames.READ_PRESERVING_WHITESPACE, LispNames.READ_DELIMITED_LIST);

	/** The operators {@link Scan#dataBinding} reads the names a quoted form binds off. */
	private static final Set<String> BINDING_OPERATORS = Set.of(LispNames.LET, LispNames.LET_STAR, LispNames.DO,
			LispNames.DO_STAR, LispNames.PROG, LispNames.PROG_STAR, LispNames.MULTIPLE_VALUE_BIND,
			LispNames.WITH_INPUT_FROM_STRING, LispNames.WITH_OUTPUT_TO_STRING, LispNames.WITH_OPEN_FILE,
			LispNames.WITH_OPEN_STREAM, LispNames.DOLIST, LispNames.DOTIMES);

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
		Scan library = new Scan();
		Scan user = new Scan();
		List<LispVal> userForms = new ArrayList<>();
		scan(program, user, library, userForms);
		SymbolCensus spelledByUser = SymbolCensus.of(userForms);
		boolean readForms = readForms(user, spelledByUser, program);
		Set<String> stringNamed = !user.stringNamed.isEmpty()
				&& (RuntimeNameProducers.anyNameResolvable(spelledByUser::holds)
						|| RuntimeNameProducers.anySymbolBuilder(spelledByUser)) ? user.stringNamed : Set.of();
		if (!readForms && !user.evaluates && !library.evaluates && !user.compiles && !library.compiles
				&& stringNamed.isEmpty()) {
			return program;
		}
		Set<String> spelled = new TreeSet<>(user.spelled);
		spelled.addAll(library.spelled);
		Set<String> rowOperators = spelled;
		if (readForms) {
			rowOperators = new TreeSet<>(EvalMacroRows.operators());
			for (String directive : EvalMacroRows.DIRECTIVES) {
				if (spelled.contains(directive)) {
					rowOperators.add(directive);
				}
			}
		}
		List<LispVal> macroRows = new ArrayList<>();
		Map<String, String> macroRowNames = macroRows(macros, readForms, userForms, user, macroRows);
		rowOperators = new TreeSet<>(rowOperators);
		rowOperators.addAll(user.spelled);
		EvalMacroRows.Selection rows = EvalMacroRows.select(rowOperators,
				readForms || user.bindsSpecial(library) || library.bindsSpecial(user), writesMacroFunctions(program),
				LispMacroExpander.usesRestartSystem(program), macroRowNames);
		Set<String> operators = new TreeSet<>(readForms ? GATED_OPERATORS : spelled);
		operators.addAll(rows.quoted());
		operators.retainAll(GATED_OPERATORS);
		if (readForms) {
			operators.removeAll(NOT_REFERENCED_FOR_READ_FORMS);
		}
		operators.addAll(stringNamed);
		Set<String> named = new TreeSet<>();
		if (readForms) {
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
		}
		if (operators.isEmpty() && rows.forms().isEmpty() && rows.macroDispatch() == null && named.isEmpty()) {
			return program;
		}
		List<LispVal> out = new ArrayList<>(program.size() + operators.size() + rows.forms().size() + 1);
		for (String operator : operators) {
			out.add(form(LispNames.FUNCTION, new LispSymbol(operator)));
		}
		if (!named.isEmpty()) {
			List<LispVal> names = new ArrayList<>();
			for (String name : named) {
				names.add(new LispSymbol(name));
			}
			out.add(form(LispNames.QUOTE, list(names)));
		}
		out.addAll(rows.forms());
		out.addAll(program);
		out.addAll(macroRows);
		if (rows.macroDispatch() != null) {
			out.add(macros.trailing(rows.macroDispatch()));
		}
		return out;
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
	}

	/**
	 * Whether a program carries the run-time row of an operator ({@link #process}).
	 * @param program the program after user-macro expansion
	 * @param operator an operator {@link EvalMacroRows} holds
	 * @return whether a form it evaluates can be headed by the operator
	 */
	public static boolean evaluates(List<LispVal> program, String operator) {
		Scan library = new Scan();
		Scan user = new Scan();
		List<LispVal> userForms = new ArrayList<>();
		scan(program, user, library, userForms);
		return readForms(user, SymbolCensus.of(userForms), program)
				|| (user.evaluates || library.evaluates || user.compiles || library.compiles)
						&& (user.spelled.contains(operator) || library.spelled.contains(operator));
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
			built.forEach(user::hold);
			any = any || user.reads || user.heldTextIsUnseen(program);
		}
		if (any || !user.evaluates) {
			user.held.clear();
		}
		user.spellHeld();
		return any;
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
			Scan user = new Scan(true);
			scan(program, user, library, new ArrayList<>());
			this.spelled.addAll(user.symbols);
			this.spelled.addAll(library.symbols);
			boolean eval = user.evaluates || library.evaluates || this.spelled.contains(LispNames.EVAL);
			boolean load = user.loads || user.symbols.contains(LispNames.LOAD);
			this.evaluates = eval || load || user.compiles || library.compiles
					|| COMPILING_OPERATORS.stream().anyMatch(this.spelled::contains);
			Set<String> built = new TreeSet<>();
			boolean unseen = RuntimeNameProducers.anySymbolBuilderOfUnseenName(program, built);
			built.forEach(user::hold);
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
	 * form spells, and those the rows of those spell -- and makes their rows.
	 * @param userForms the forms {@code user} walked
	 * @param rowDefinitions receives the definitions
	 * @return the dispatch names of the macros by name, and what their rows spell is
	 * added to {@code user}
	 */
	private static Map<String, String> macroRows(UserMacroRows macros, boolean readForms, List<LispVal> userForms,
			Scan user, List<LispVal> rowDefinitions) {
		Map<String, String> byName = new LinkedHashMap<>();
		if (macros.names().isEmpty()) {
			return byName;
		}
		Set<String> candidates = new TreeSet<>(macros.names());
		Set<String> wanted = quotedNames(userForms);
		if (readForms) {
			wanted.addAll(macros.programNames());
		}
		boolean grew = true;
		while (grew) {
			grew = false;
			for (String name : candidates) {
				if (byName.containsKey(dispatchName(name))) {
					continue;
				}
				if (!wanted.contains(name) && !user.symbols.contains(unqualified(name))
						&& !user.held.contains(member(name))) {
					continue;
				}
				LispVal row = macros.row(name, MACRO_ROW_PREFIX + byName.size());
				if (row == null) {
					continue;
				}
				byName.put(dispatchName(name), MACRO_ROW_PREFIX + byName.size());
				rowDefinitions.add(row);
				user.code(row);
				grew = true;
			}
		}
		return byName;
	}

	/**
	 * The symbols quoted data spells, each as the package its form stands in reads it.
	 */
	private static Set<String> quotedNames(List<LispVal> forms) {
		PackageResolver packages = new PackageResolver();
		Set<String> names = new TreeSet<>();
		for (LispVal form : forms) {
			packages.followReadPackageDirective(form);
			Scan scan = new Scan();
			scan.code(form);
			scan.symbols.forEach(symbol -> names.add(packages.readSpelling(symbol)));
		}
		return names;
	}

	private static final String MACRO_ROW_PREFIX = "%EVAL-USER-ROW-";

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

	/** The name of the standard operator a symbol spells, or null when it spells none. */
	private static @Nullable String standardName(LispSymbol symbol) {
		PackageRegistry.QualifiedName qualified = symbol.qualifiedName();
		if (qualified == null) {
			return symbol.name();
		}
		return LispNames.CL_PKG.equals(qualified.pkg()) || "COMMON-LISP".equals(qualified.pkg()) ? qualified.member()
				: null;
	}

	private static final class Scan {

		final Set<String> spelled = new TreeSet<>();

		/** Every symbol quoted data spells alone or at the head of a list. */
		final Set<String> symbols = new TreeSet<>();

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

		/** The names a quoted {@code let} or {@code let*} binds. */
		final Set<String> boundInData = new TreeSet<>();

		/** The names the program's code defines or declares special. */
		final Set<String> declaredSpecial = new TreeSet<>();

		boolean evaluates;

		/** Whether the symbols of the data walked are no spelling ({@link #code}). */
		private boolean quiet;

		/**
		 * Whether a {@code quote} in the data is walked as one in code: the data of a
		 * macro's template is code of its expansion.
		 */
		private final boolean templates;

		boolean compiles;

		/** Whether a {@code read} or a {@code read-from-string} takes unseen text. */
		boolean reads;

		boolean loads;

		Scan() {
			this(false);
		}

		Scan(boolean templates) {
			this.templates = templates;
		}

		/**
		 * Whether a quoted {@code let} binds a name that may be special: one the code
		 * here or in {@code other} defines, or one with the earmuffs a special a library
		 * spliced later defines by convention.
		 */
		boolean bindsSpecial(Scan other) {
			for (String name : this.boundInData) {
				if (this.declaredSpecial.contains(name) || other.declaredSpecial.contains(name)
						|| name.length() > 2 && name.startsWith("*") && name.endsWith("*")) {
					return true;
				}
			}
			return false;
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
				return;
			}
			if (form instanceof LispCons definition && definition.car() instanceof LispSymbol definer
					&& definition.cdr() instanceof LispCons rest) {
				String name = standardName(definer);
				if ((LispNames.DEFVAR.equals(name) || LispNames.DEFPARAMETER.equals(name))
						&& rest.car() instanceof LispSymbol variable) {
					this.declaredSpecial.add(variable.name());
				}
				else if (SPECIAL.equals(name)) {
					LispVal cursor = rest;
					while (cursor instanceof LispCons cons) {
						if (cons.car() instanceof LispSymbol variable) {
							this.declaredSpecial.add(variable.name());
						}
						cursor = cons.cdr();
					}
				}
			}
			LispVal cursor = form;
			LispCons text = heldText(form);
			if (text != null) {
				holdTokens(((LispString) text.car()).value());
				cursor = text.cdr();
			}
			while (cursor instanceof LispCons cons) {
				if (cons.car() instanceof LispSymbol head) {
					String name = standardName(head);
					if (LispNames.QUOTE.equals(name) && cons.cdr() instanceof LispCons quoted) {
						datum(quoted.car());
						return;
					}
					this.evaluates = this.evaluates || LispNames.EVAL.equals(name);
					this.compiles = this.compiles || name != null && COMPILING_OPERATORS.contains(name);
					this.reads = this.reads || name != null && READERS.contains(name);
					if (LispNames.READ_FROM_STRING.equals(name) && cons.cdr() instanceof LispCons argument
							&& argument.car() instanceof LispString unseen) {
						FunctionDesignators.namesRead(unseen.value()).forEach(this::nameIn);
					}
					this.loads = this.loads || LispNames.LOAD.equals(name);
				}
				else {
					code(cons.car());
				}
				cursor = cons.cdr();
			}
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
			String value = text.value();
			for (int i = value.indexOf('\\'); i >= 0; i = value.indexOf('\\', i + 1)) {
				// #\x is a character; any other backslash escapes a symbol's.
				if (i == 0 || value.charAt(i - 1) != '#') {
					return null;
				}
			}
			// ~/name/ in a control string names a function no token spells.
			return following > 2 || value.indexOf('|') >= 0 || value.contains("~/") ? null : argument;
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
			if (this.held.stream().anyMatch(BINDING_OPERATORS::contains)) {
				this.boundInData.addAll(this.held);
			}
		}

		/**
		 * Walks quoted data: a symbol that stands alone or heads a list spells a call.
		 */
		void datum(LispVal datum) {
			if (datum instanceof LispString string) {
				nameIn(string.value());
			}
			else if (datum instanceof LispSymbol symbol) {
				if (!this.quiet) {
					this.symbols.add(unqualified(symbol.name()));
				}
				// 'eval is the function a funcall or a symbol-function is handed.
				this.evaluates = this.evaluates || LispNames.EVAL.equals(standardName(symbol));
				spell(symbol);
				loopWord(symbol);
			}
			else if (datum instanceof LispCons list) {
				if (list.car() instanceof LispSymbol head) {
					if (this.templates && LispNames.QUOTE.equals(standardName(head))
							&& list.cdr() instanceof LispCons quoted) {
						datum(quoted.car());
						return;
					}
					if (!this.quiet) {
						this.symbols.add(unqualified(head.name()));
					}
					String name = standardName(head);
					// (setf name) is a function's name, no assignment.
					if (!(LispNames.SETF.equals(name) && list.cdr() instanceof LispCons place
							&& place.cdr() instanceof LispNil)) {
						spell(head);
					}
					if (list.cdr() instanceof LispCons rest && name != null) {
						dataBinding(name, rest.car());
						if (rest.cdr() instanceof LispCons
								&& BuiltinFunctionWrappers.WIDENED_BY_REFERENCE.contains(name)) {
							this.widened.add(name);
						}
					}
					if (LispNames.LOOP.equals(name)) {
						loopWords(list.cdr());
					}
					if (LispNames.QUOTE.equals(name) && list.cdr() instanceof LispCons quoted
							&& quoted.car() instanceof LispSymbol designator) {
						// 'f in a form is the function its funcall or mapcar is handed.
						datum(designator);
					}
				}
				LispVal cursor = list;
				if (list.car() instanceof LispSymbol head && LispNames.EVAL_WHEN.equals(standardName(head))
						&& list.cdr() instanceof LispCons situations) {
					// (compile load eval) is a list of situations, no call of compile.
					cursor = situations.cdr();
				}
				while (cursor instanceof LispCons cons) {
					if (cons.car() instanceof LispCons || cons.car() instanceof LispArray
							|| cons.car() instanceof LispString) {
						datum(cons.car());
					}
					cursor = cons.cdr();
				}
			}
			else if (datum instanceof LispArray array) {
				for (LispVal element : array.data()) {
					datum(element);
				}
			}
		}

		/**
		 * A word among a quoted {@code loop}'s clauses, or quoted alone as a program
		 * building one with {@code list} spells it, names the walk it needs.
		 */
		private void loopWord(LispSymbol word) {
			PackageRegistry.QualifiedName qualified = word.qualifiedName();
			String walk = EvalMacroRows.loopWordWalk(qualified != null ? qualified.member() : word.name());
			if (walk != null) {
				this.spelled.add(walk);
			}
		}

		private void loopWords(LispVal clauses) {
			LispVal cursor = clauses;
			while (cursor instanceof LispCons cons) {
				if (cons.car() instanceof LispSymbol word) {
					// A clause's words are names: loop takes a keyword for one.
					loopWord(new LispSymbol(word.memberName()));
				}
				cursor = cons.cdr();
			}
		}

		/**
		 * The names a quoted binding form binds: every form whose row in
		 * {@code eval-macros.lisp} binds through {@code let}, so through the hook that
		 * asks whether a name is special.
		 */
		private void dataBinding(String operator, LispVal spec) {
			switch (operator) {
				case LispNames.LET, LispNames.LET_STAR, LispNames.DO, LispNames.DO_STAR, LispNames.PROG,
						LispNames.PROG_STAR, LispNames.MULTIPLE_VALUE_BIND ->
					boundNames(spec);
				case LispNames.WITH_INPUT_FROM_STRING, LispNames.WITH_OUTPUT_TO_STRING, LispNames.WITH_OPEN_FILE,
						LispNames.WITH_OPEN_STREAM, LispNames.DOLIST, LispNames.DOTIMES -> {
					if (spec instanceof LispCons first && first.car() instanceof LispSymbol variable) {
						this.boundInData.add(variable.name());
					}
				}
				default -> {
				}
			}
		}

		private void boundNames(LispVal bindings) {
			LispVal cursor = bindings;
			while (cursor instanceof LispCons cons) {
				LispVal binding = cons.car() instanceof LispCons pair ? pair.car() : cons.car();
				if (binding instanceof LispSymbol name) {
					this.boundInData.add(name.name());
				}
				cursor = cons.cdr();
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
