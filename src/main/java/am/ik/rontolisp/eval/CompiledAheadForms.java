package am.ik.rontolisp.eval;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispBigInteger;
import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispComplex;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispRatio;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.ReaderSymbols;
import am.ik.rontolisp.SourceLocation;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.CompileWarnings;
import am.ik.rontolisp.compiler.EvalReferences;
import am.ik.rontolisp.macro.CompiledAheadSite;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.UserMacroRows;
import org.jspecify.annotations.Nullable;

/**
 * A literal form a compiled program hands {@code eval} that the compiled {@code eval}
 * cannot run, and a literal lambda expression it hands {@code compile}, compiled with the
 * program ({@code .kb/eval-runtime.md}, "Literal forms compiled ahead").
 *
 * <p>
 * The compiled {@code eval} has no object system, knows no macro of the program and binds
 * a run-time lambda's parameters positionally. A quoted form is known when the program
 * compiles, so the walk of {@link UserMacroExpander} compiles one where it stands:
 * {@code (eval 'FORM)} becomes a call of the closed top-level function
 * {@code (defun |%EVAL--ahead<id>| () FORM)}, emitted ahead of the top-level form the
 * call stood in -- the null lexical environment, where a definition is one below the top
 * level -- and {@code (compile name '(lambda ...))} is handed the function such a
 * definition answers. A form the compiled {@code eval} runs as the interpreter does stays
 * its own, so a literal form and one built at run time keep one environment and a
 * malformed form still signals where it runs. Compiled ahead are a form defining what the
 * compiled {@code eval} cannot ({@link #DEFINERS}), one binding parameters with a
 * lambda-list keyword, one calling a macro or a setf expander of the program, and every
 * literal lambda handed to {@code compile}. A form naming an operator the compile paths
 * take only at the top level ({@link #TOP_LEVEL_ONLY}) stays the compiled {@code eval}'s.
 *
 * <p>
 * A compile that fails on what a site became is run again with the site left to the
 * compiled {@code eval} ({@link #compiling}): a pass or a backend marks the failure with
 * the site ({@link CompiledAheadSite}), else the forms of the site place it; a failure
 * nothing places leaves the sites defining a class or a structure first, then every site
 * -- the compile the program had before. The function a {@code defmacro} below the top
 * level leaves for the compiled {@code eval} ({@link #defineNestedMacro}) is tried and
 * left the same way.
 */
public final class CompiledAheadForms {

	/** How many times a compile runs again with fewer sites before it leaves them all. */
	private static final int MAX_ROUNDS = 8;

	/**
	 * Definitions the compiled {@code eval} has no operator for, whose forms the compile
	 * paths take below the top level: a class or a structure is hoisted
	 * ({@code NestedClassDefinitions}), a generic function or a method takes the
	 * closure-over-let path, a macro is defined for the walk of the forms after it.
	 */
	private static final Set<String> DEFINERS = Set.of(LispNames.DEFSTRUCT, LispNames.DEFCLASS,
			LispNames.DEFINE_CONDITION, LispNames.DEFGENERIC, LispNames.DEFMETHOD, LispNames.DEFMACRO,
			LispNames.DEFINE_MODIFY_MACRO, LispNames.PPRINT_LOGICAL_BLOCK);

	/** The definitions that add to the whole program's class and structure tables. */
	private static final Set<String> TABLE_DEFINERS = Set.of(LispNames.DEFSTRUCT, LispNames.DEFCLASS,
			LispNames.DEFINE_CONDITION);

	/**
	 * Operators the compile paths take at the top level only, or not below it the way the
	 * interpreter runs them: a form naming one stays the compiled {@code eval}'s.
	 */
	private static final Set<String> TOP_LEVEL_ONLY = Set.of(LispNames.DEFPACKAGE, LispNames.REQUIRE, LispNames.PROVIDE,
			LispNames.ASDF_DEFSYSTEM, LispNames.QL_DIST_INSTALL_DIST, LispNames.QL_UPDATE_DIST,
			LispNames.DEFINE_SYMBOL_MACRO, LispNames.DEFTYPE, LispNames.DEFINE_COMPILER_MACRO, LispNames.DEFSETF,
			LispNames.DEFINE_SETF_EXPANDER, LispNames.DEFINE_METHOD_COMBINATION);

	/** The definitions of a place. */
	private static final Set<String> SETF_DEFINERS = Set.of(LispNames.DEFSETF, LispNames.DEFINE_SETF_EXPANDER);

	/**
	 * The definitions of a macro, which the walk leaves only where it could not make it.
	 */
	private static final Set<String> MACRO_DEFINERS = Set.of(LispNames.DEFMACRO, LispNames.DEFINE_MODIFY_MACRO);

	/**
	 * The lambda-list keywords a run-time lambda of the compiled {@code eval} ignores.
	 */
	private static final Set<String> LAMBDA_LIST_KEYWORDS = Set.of("&OPTIONAL", "&REST", "&KEY", "&AUX", "&BODY",
			"&ALLOW-OTHER-KEYS", "&WHOLE", "&ENVIRONMENT");

	/** What the id of a macro's function starts with, where a site's is its numbers. */
	private static final String MACRO_ID_PREFIX = "macro ";

	/** What the id of a setf expander's function starts with. */
	private static final String PLACE_ID_PREFIX = "setf ";

	/** The compile run on this thread, while {@link #compiling} runs one. */
	private static final ThreadLocal<@Nullable Attempt> ATTEMPT = new ThreadLocal<>();

	/**
	 * One run of a compile: the sites it leaves to the compiled {@code eval}, and where
	 * the forms of each site it compiled ahead were read.
	 */
	private static final class Attempt {

		private final Set<String> excluded;

		private final boolean excludesAll;

		private final Map<String, Set<SourceLocation>> places = new LinkedHashMap<>();

		// The sites defining a class, a condition or a structure: what they add reaches
		// the whole program's static tables (the classes a slot name has).
		private final Set<String> tableSites = new HashSet<>();

		Attempt(Set<String> excluded, boolean excludesAll) {
			this.excluded = excluded;
			this.excludesAll = excludesAll;
		}

		boolean leaves(String id) {
			return this.excludesAll || this.excluded.contains(id);
		}

	}

	/** The functions waiting to be emitted ahead of the next top-level form. */
	private final List<LispVal> pending = new ArrayList<>();

	/** The definitions of places the walk consumed, each as the walk found it. */
	private final List<PlaceDefinition> places = new ArrayList<>();

	/** How many of {@link #places} have their marks emitted. */
	private int markedPlaces;

	/** Whether the walk leaves marks of them. */
	private boolean marksPlaces;

	/** The count of the sites met so far at each depth of nesting, innermost first. */
	private final Deque<int[]> counts = new ArrayDeque<>();

	/** The id of the site whose form the walk is in at each depth, innermost first. */
	private final Deque<String> enclosingIds = new ArrayDeque<>();

	/** The program as read. */
	private final List<LispVal> program;

	/** What the forms the program evaluates can name, read when a macro first asks. */
	private EvalReferences.@Nullable EvaluatedNames evaluatedNames;

	/** Whether the form the walk is in comes from a spliced system. */
	private boolean inSystem;

	/** The macros the form the walk is in defines that the walk was handed defined. */
	private Set<String> registeredMacros = new HashSet<>();

	/**
	 * The forms binding something around what the walk is in, outermost first: what the
	 * expander of a macro defined there sees.
	 */
	private List<LispCons> binders = new ArrayList<>();

	/** Takes each macro defined at top level with nothing around it. */
	private final Consumer<LispVal> topLevelMacros;

	/** The macros the program writes the function of as it runs, in the walk so far. */
	private final Set<String> writtenMacros = new HashSet<>();

	/**
	 * The accessors a form handed to {@code eval} writes a setf expander of when it runs:
	 * the compiled {@code eval} alone stores in a place one of them heads.
	 */
	private final Set<String> writtenAccessors = new HashSet<>();

	/**
	 * The forms of a walk.
	 * @param program the program as read
	 * @param topLevelMacros takes each {@code defmacro} the walk finds at top level with
	 * nothing around it: one a macro built
	 */
	CompiledAheadForms(List<LispVal> program, Consumer<LispVal> topLevelMacros) {
		this.program = program;
		this.topLevelMacros = topLevelMacros;
		this.counts.push(new int[1]);
	}

	/**
	 * Says of the top-level form the walk takes next what the walk cannot see.
	 * @param inSystem whether a spliced system holds it
	 * @param registeredMacros the macros it defines below its top level that are defined
	 * already ({@code UserMacroExpander.registerNestedDefinitions})
	 */
	void nextForm(boolean inSystem, Set<String> registeredMacros) {
		this.inSystem = inSystem;
		this.registeredMacros = new HashSet<>(registeredMacros);
	}

	/**
	 * Notes that the walk goes into the body of a form binding variables, symbol macros,
	 * functions or local macros.
	 * @param binder the form
	 */
	void enterBinder(LispCons binder) {
		this.binders.add(binder);
	}

	/** Undoes the last {@link #enterBinder}. */
	void leaveBinder() {
		this.binders.removeLast();
	}

	/**
	 * Notes that the walk goes into the definition of a local function: its parameters
	 * are bound there, and in a {@code labels} the functions are too.
	 * @param labels the {@code labels} that defines it, or null for a {@code flet}'s
	 * @param definition the {@code (name lambda-list form...)}
	 */
	void enterFunction(@Nullable LispCons labels, LispCons definition) {
		if (labels != null) {
			enterBinder(labels);
		}
		enterBinder(UserMacroExpander.asLambda(definition));
	}

	/** Undoes the last {@link #enterFunction}, of a {@code labels} or a {@code flet}. */
	void leaveFunction(boolean ofLabels) {
		leaveBinder();
		if (ofLabels) {
			leaveBinder();
		}
	}

	/**
	 * Whether the walk is in the form of a site, which defines what it does as it runs.
	 */
	boolean inSite() {
		return !this.enclosingIds.isEmpty();
	}

	/**
	 * The binding forms around what the walk is in.
	 * @return the forms, outermost first; never to be written
	 */
	List<LispCons> binders() {
		return this.binders;
	}

	/**
	 * Takes a macro defined at top level with nothing around it.
	 * @param definition the {@code defmacro}
	 */
	void topLevelMacro(LispCons definition) {
		this.topLevelMacros.accept(definition);
	}

	/**
	 * Whether the program, up to where the walk is, writes the function of a macro as it
	 * runs.
	 * @param definition a definition of the macro
	 * @return whether it does
	 */
	boolean writesMacro(LispCons definition) {
		return definition.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name
				&& this.writtenMacros.contains(name.name());
	}

	/**
	 * Takes the definition of a macro that is in the macro table already, and says
	 * whether a form the program evaluates can name the macro.
	 * @param definition the {@code defmacro} or {@code define-modify-macro}
	 * @return whether one can
	 */
	boolean evaluatesRegistered(LispCons definition) {
		if (!(definition.cdr() instanceof LispCons rest) || !(rest.car() instanceof LispSymbol name)) {
			return false;
		}
		this.registeredMacros.add(name.name());
		return canBeEvaluated(name.name());
	}

	/**
	 * Runs a compile -- the front end and the backend -- and, when it fails on what a
	 * site became, runs it again with that site left to the compiled {@code eval}: the
	 * sites the failure is marked with ({@link CompiledAheadSite}), else those whose
	 * forms were read where it is placed, else -- once -- the sites defining a class or a
	 * structure, else every site. A compile no site took part in fails as it did. Nested
	 * inside one already running, the outer one runs again.
	 * @param <T> what the compile answers
	 * @param compile the compile
	 * @return what the last run answered
	 */
	public static <T> T compiling(Supplier<T> compile) {
		if (ATTEMPT.get() != null) {
			return compile.get();
		}
		Set<String> excluded = new HashSet<>();
		boolean excludesAll = false;
		boolean leftTables = false;
		try (CompileWarnings.Reruns reruns = CompileWarnings.reruns()) {
			for (int round = 0;; round++) {
				if (round > 0) {
					reruns.again();
				}
				Attempt attempt = new Attempt(Set.copyOf(excluded), excludesAll);
				ATTEMPT.set(attempt);
				try {
					return compile.get();
				}
				catch (RuntimeException ex) {
					if (attempt.places.isEmpty() || excludesAll) {
						throw ex;
					}
					Set<String> culprits = culprits(attempt, ex);
					if (culprits.isEmpty() && !leftTables) {
						// What nothing places may come from a class a site added to the
						// whole program's tables (a slot name every test's slot-value
						// then
						// dispatches over): those sites are left first.
						leftTables = true;
						culprits = new HashSet<>(attempt.tableSites);
					}
					if (culprits.isEmpty() || round + 1 >= MAX_ROUNDS) {
						excludesAll = true;
					}
					else {
						excluded.addAll(culprits);
					}
				}
			}
		}
		finally {
			ATTEMPT.remove();
		}
	}

	/**
	 * The sites of an attempt a failure came from: the ones a pass or a backend marked it
	 * with ({@link CompiledAheadSite}), else those whose forms were read where it is
	 * placed.
	 */
	private static Set<String> culprits(Attempt attempt, RuntimeException ex) {
		Set<String> culprits = new HashSet<>(CompiledAheadSite.sites(ex));
		culprits.retainAll(attempt.places.keySet());
		if (!culprits.isEmpty()) {
			return culprits;
		}
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			SourceLocation location = cause instanceof RuntimeException runtime
					? SourceProvenance.failureLocation(runtime) : null;
			if (location == null) {
				continue;
			}
			attempt.places.forEach((id, places) -> {
				if (places.contains(location)) {
					culprits.add(id);
				}
			});
		}
		return culprits;
	}

	/**
	 * Whether a form a program holds, as read, would have the walk compile something
	 * ahead in a program that sends nothing else through it: a literal form handed to
	 * {@code eval} that defines what the compiled {@code eval} cannot or binds parameters
	 * with a lambda-list keyword, or a literal lambda handed to {@code compile}. What
	 * else the walk compiles ahead needs a macro of the program, which sends it through
	 * the walk anyway.
	 * @param form a top-level form as read
	 * @return whether the walk has something to compile ahead in it
	 */
	static boolean spellsCandidate(LispVal form) {
		return anyCode(form, true, (head, cons) -> {
			List<LispVal> parts = cons.isProperList() ? cons.toList() : List.of();
			if (isOperator(head, LispNames.EVAL) && parts.size() == 2
					&& quotedDatum(parts.get(1)) instanceof LispVal datum && plain(datum)) {
				return definesOrBindsKeywords(datum, true) && !namesAny(datum, TOP_LEVEL_ONLY, true);
			}
			return isOperator(head, LispNames.COMPILE) && parts.size() == 3
					&& quotedDatum(parts.get(2)) instanceof LispCons lambda && isLambdaExpression(lambda, true)
					&& plain(lambda);
		});
	}

	/** Pushes every element of a list. */
	private static void pushElements(LispCons cons, Deque<LispVal> stack) {
		LispVal cell = cons;
		while (cell instanceof LispCons c) {
			stack.push(c.car());
			cell = c.cdr();
		}
	}

	/**
	 * What the walk makes of a call of {@code eval} or {@code compile}: the call of the
	 * function the site became, or null to walk the call as it stands.
	 * @param call the resolved call
	 * @param parts its elements
	 * @param macroEval the macro-time evaluator
	 * @return the form standing for the call, or null
	 */
	@Nullable LispVal rewrite(LispCons call, List<LispVal> parts, LispEvaluator macroEval) {
		// A macrolet's own macros are no part of the null lexical environment, and the
		// walk has them in its macro table.
		if (!(call.car() instanceof LispSymbol head) || macroEval.inLocalMacroScope()) {
			return null;
		}
		if (LispNames.EVAL.equals(head.name()) && parts.size() == 2) {
			LispVal argument = parts.get(1);
			LispVal expanded = UserMacroExpander.expandedLiteral(argument);
			if (expanded != null) {
				return evalExpansion(call,
						UserMacroExpander.expansionOfLiteral((LispCons) argument, expanded, macroEval), macroEval);
			}
			if (quotedDatum(argument) instanceof LispVal datum && plain(datum)) {
				return evalAhead(call, datum, macroEval);
			}
			return null;
		}
		if (LispNames.COMPILE.equals(head.name()) && parts.size() == 3
				&& quotedDatum(parts.get(2)) instanceof LispCons lambda && isLambdaExpression(lambda, false)
				&& plain(lambda)) {
			return compileAhead(call, parts, lambda, macroEval);
		}
		return null;
	}

	/**
	 * {@code (eval (macroexpand-1 'FORM))}, whose expansion the walk makes: the
	 * {@code eval} of the expansion, as the form it stands for where a compiler finds
	 * that by its name ({@link LispMacroExpander#foldNativeExpansion}).
	 */
	private LispVal evalExpansion(LispCons call, LispVal expansion, LispEvaluator macroEval) {
		LispVal folded = LispMacroExpander.foldNativeExpansion(expansion);
		LispVal form = folded != null ? folded : expansion;
		LispVal ahead = plain(form) ? evalAhead(call, form, macroEval) : null;
		return ahead != null ? ahead
				: SourceProvenance.inherit(call, list(call.car(), list(ReaderSymbols.QUOTE, form)));
	}

	/** {@code (eval 'FORM)}: the call of FORM's function, or null to leave it. */
	private @Nullable LispVal evalAhead(LispCons call, LispVal datum, LispEvaluator macroEval) {
		String id = nextId();
		Attempt attempt = ATTEMPT.get();
		if (attempt != null && attempt.leaves(id)) {
			return null;
		}
		anyCode(datum, false, (head, cons) -> {
			if (namedIn(head, SETF_DEFINERS, false) && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol accessor) {
				this.writtenAccessors.add(accessor.name());
			}
			return false;
		});
		if (!compiledAhead(datum, false, macroEval) && !namesSymbolMacro(datum, macroEval)) {
			return null;
		}
		int mark = this.pending.size();
		LispVal walked;
		try {
			walked = walkSite(id, datum, macroEval);
		}
		catch (RuntimeException ex) {
			// What the compile paths cannot walk, the compiled eval runs as it did.
			drop(mark);
			return null;
		}
		if (staysEvaluated(walked)) {
			drop(mark);
			return null;
		}
		return hoist(call, id, walked, datum, macroEval);
	}

	/**
	 * {@code (compile name '(lambda ...))}: with no name, the call of the function
	 * answering what {@code compile} does; with a literal one, the write of its
	 * definition; with a computed one, {@code compile} handed the function.
	 */
	private @Nullable LispVal compileAhead(LispCons call, List<LispVal> parts, LispCons lambda,
			LispEvaluator macroEval) {
		String id = nextId();
		Attempt attempt = ATTEMPT.get();
		if (attempt != null && attempt.leaves(id)) {
			return null;
		}
		int mark = this.pending.size();
		LispVal function = list(new LispSymbol(LispNames.FUNCTION), lambda);
		LispVal walked;
		LispVal name;
		try {
			walked = walkSite(id, function, macroEval);
			name = parts.get(1) instanceof LispNil ? LispNil.INSTANCE
					: UserMacroExpander.expandAll(parts.get(1), macroEval);
		}
		catch (RuntimeException ex) {
			drop(mark);
			return null;
		}
		if (staysEvaluated(walked)) {
			drop(mark);
			return null;
		}
		if (name instanceof LispNil || quotedDatum(name) instanceof LispNil) {
			LispVal body = list(new LispSymbol(LispNames.VALUES), walked, LispNil.INSTANCE, LispNil.INSTANCE);
			return hoist(call, id, body, lambda, macroEval);
		}
		LispVal compiled = hoist(call, id, walked, lambda, macroEval);
		if (quotedDatum(name) != null) {
			// A literal name: what compile does with the function is the write of the
			// name's definition, so the program carries no compile.
			return SourceProvenance.inherit(call,
					list(new LispSymbol(LispNames.PROGN),
							list(new LispSymbol(LispNames.SETF), list(new LispSymbol(LispNames.FDEFINITION), name),
									compiled),
							list(new LispSymbol(LispNames.VALUES), name, LispNil.INSTANCE, LispNil.INSTANCE)));
		}
		return SourceProvenance.inherit(call, list(call.car(), name, compiled));
	}

	/** Whether a walked form is one only the compiled {@code eval} can run. */
	private boolean staysEvaluated(LispVal walked) {
		return namesAny(walked, TOP_LEVEL_ONLY, false) || namesAny(walked, MACRO_DEFINERS, false)
				|| namesAny(walked, this.writtenAccessors, false);
	}

	/**
	 * The walk of a site's form, as the body of a function: the null lexical environment.
	 */
	private LispVal walkSite(String id, LispVal form, LispEvaluator macroEval) {
		java.util.Map<String, LispVal> symbolMacros = macroEval.symbolMacroScope();
		Set<String> shadowed = macroEval.shadowedMacros();
		List<LispCons> around = this.binders;
		this.binders = new ArrayList<>();
		macroEval.symbolMacroScope(macroEval.globalSymbolMacroScope());
		macroEval.shadowedMacros(Set.of());
		this.counts.push(new int[1]);
		this.enclosingIds.push(id);
		try {
			return UserMacroExpander.expandAll(form, macroEval);
		}
		finally {
			this.enclosingIds.pop();
			this.counts.pop();
			this.binders = around;
			macroEval.shadowedMacros(shadowed);
			macroEval.symbolMacroScope(symbolMacros);
		}
	}

	/**
	 * Emits the function of a site ahead of the top-level form and answers its call. The
	 * macro-time evaluator defines it too, so a compile-time {@code eval-when} running
	 * the form calls it, as it would have run the form handed to {@code eval}.
	 */
	private LispVal hoist(LispCons call, String id, LispVal body, LispVal source, LispEvaluator macroEval) {
		LispSymbol name = new LispSymbol(CompiledAheadSite.functionName(id));
		LispCons definition = (LispCons) list(new LispSymbol(LispNames.DEFUN), name, LispNil.INSTANCE, body);
		SourceProvenance.inheritPlaced(call, definition);
		try {
			macroEval.evalResolved(definition);
		}
		catch (RuntimeException ex) {
			// The macro-time evaluator only misses a function a compile-time eval-when
			// would call; the program has it.
		}
		this.pending.add(definition);
		Attempt attempt = ATTEMPT.get();
		if (attempt != null) {
			Set<SourceLocation> places = new HashSet<>();
			addPlace(places, definition);
			addPlaces(places, body);
			addPlaces(places, source);
			attempt.places.put(id, places);
			if (namesAny(body, TABLE_DEFINERS, false)) {
				attempt.tableSites.add(id);
			}
		}
		LispCons replacement = (LispCons) list(name);
		SourceProvenance.inheritPlaced(call, replacement);
		return replacement;
	}

	private static void addPlace(Set<SourceLocation> places, LispVal form) {
		SourceLocation location = SourceProvenance.locate(form);
		if (location != null) {
			places.add(location);
		}
	}

	private static void addPlaces(Set<SourceLocation> places, LispVal form) {
		LispTrees.anyCons(form, cons -> {
			addPlace(places, cons);
			return false;
		});
	}

	/**
	 * The id of the next site: its count among its siblings, behind its enclosing site's.
	 */
	private String nextId() {
		int count = ++this.counts.peek()[0];
		String enclosing = this.enclosingIds.peek();
		return enclosing == null ? Integer.toString(count) : enclosing + "-" + count;
	}

	/**
	 * Forgets the functions emitted since {@code mark}: the site they stood in is left.
	 */
	private void drop(int mark) {
		while (this.pending.size() > mark) {
			this.pending.remove(this.pending.size() - 1);
		}
	}

	/**
	 * The functions emitted since the last call, in the order their sites were met; a
	 * nested site's precedes the site holding it.
	 * @return the definitions
	 */
	List<LispVal> drain() {
		List<LispVal> drained = List.copyOf(this.pending);
		this.pending.clear();
		return drained;
	}

	/**
	 * What the walk makes of a {@code defmacro}, or a {@code define-modify-macro}, below
	 * the top level. One in the form of a site -- a form handed to {@code eval} defines
	 * it -- defines its macro for the walk of the forms after it, as the interpreter's
	 * {@code eval} of it does for the forms it evaluates after, and so does one a macro
	 * built; the macro of any other the walk was handed defined ({@link #nextForm}). The
	 * form answers its name, as {@code defmacro} does. Where a form the program evaluates
	 * can name the macro, the definition runs too, where it stands: it writes the macro
	 * function the compiled {@code eval} expands a call with
	 * ({@code %set-macro-function}), closing over what is bound there.
	 * @param definition the resolved definition
	 * @param macroEval the macro-time evaluator
	 * @return the form standing for the definition, or null to leave it
	 */
	@Nullable LispVal defineNestedMacro(LispCons definition, LispEvaluator macroEval) {
		if (!definition.isProperList() || !(definition.cdr() instanceof LispCons rest)
				|| !(rest.car() instanceof LispSymbol name)) {
			return null;
		}
		if (!this.enclosingIds.isEmpty() || !this.registeredMacros.contains(name.name())) {
			LispCons scoped = UserMacroExpander.inside(definition, macroEval);
			try {
				macroEval.evalResolved(scoped);
			}
			catch (RuntimeException ex) {
				return null;
			}
			UserMacroExpander.consumed(scoped, macroEval);
		}
		LispVal quoted = list(ReaderSymbols.QUOTE, name);
		LispVal function = canBeEvaluated(name.name()) ? nestedMacroFunction(definition, name, macroEval) : null;
		if (function == null) {
			return SourceProvenance.inherit(definition, quoted);
		}
		this.writtenMacros.add(name.name());
		return SourceProvenance.inherit(definition, list(new LispSymbol(LispNames.PROGN),
				list(new LispSymbol(LispNames.SET_MACRO_FUNCTION), quoted, function), quoted));
	}

	private boolean canBeEvaluated(String macro) {
		return evaluatedNames().canName(macro, this.inSystem);
	}

	private EvalReferences.EvaluatedNames evaluatedNames() {
		if (this.evaluatedNames == null) {
			this.evaluatedNames = new EvalReferences.EvaluatedNames(this.program);
		}
		return this.evaluatedNames;
	}

	/**
	 * A definition of a place, a {@code define-symbol-macro}, a {@code defsetf} or a
	 * {@code define-setf-expander}.
	 *
	 * @param form the resolved definition
	 * @param name what it defines
	 * @param ofSystem whether a spliced system holds it
	 * @param packageName the package it stands in
	 */
	private record PlaceDefinition(LispCons form, LispSymbol name, boolean ofSystem, String packageName) {
	}

	/** Has the walk leave a mark of each definition of a place ({@link #markPlaces}). */
	void markingPlaces() {
		this.marksPlaces = true;
	}

	/**
	 * Takes a definition of a place the walk consumed. Which ones a form the program
	 * evaluates can name only the expanded program says ({@code EvalReferences.placed}):
	 * its data may be a macro's.
	 * @param definition the resolved definition
	 * @param macroEval the macro-time evaluator
	 */
	void definePlace(LispCons definition, LispEvaluator macroEval) {
		if (this.marksPlaces && definition.isProperList() && definition.cdr() instanceof LispCons rest
				&& rest.car() instanceof LispSymbol name && rest.cdr() instanceof LispCons) {
			this.places.add(new PlaceDefinition(definition, name, this.inSystem,
					macroEval.packageResolver().currentPackageName()));
		}
	}

	/**
	 * What stands for the definition of a setf expander below the top level: its name, as
	 * the definition answers, and ahead of it, where a form the program evaluates can
	 * name the accessor, the call handing the expander to the compiled {@code eval} when
	 * the definition runs, closing over what is bound there.
	 * @param definition the resolved definition
	 * @param name the accessor
	 * @param macroEval the macro-time evaluator
	 * @return the form
	 */
	LispVal defineNestedPlace(LispCons definition, LispSymbol name, LispEvaluator macroEval) {
		LispVal quoted = list(ReaderSymbols.QUOTE, name);
		LispVal call = this.marksPlaces && canBeEvaluated(name.name()) ? expanderCall(definition, name, macroEval)
				: null;
		return SourceProvenance.inherit(definition,
				call == null ? quoted : list(new LispSymbol(LispNames.PROGN), call, quoted));
	}

	/**
	 * Whether a form the program evaluates can name the accessor of a setf expander.
	 * @param definition the definition
	 * @return whether one can
	 */
	boolean evaluatesPlace(LispCons definition) {
		return this.marksPlaces && definition.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name
				&& canBeEvaluated(name.name());
	}

	private @Nullable LispVal expanderCall(LispCons definition, LispSymbol name, LispEvaluator macroEval) {
		return writtenFunction(PLACE_ID_PREFIX + name.name(), definition,
				() -> UserMacroExpander.expandAll(MacroRow.setfExpander(definition, name), macroEval));
	}

	/**
	 * The marks of the definitions of places taken since the last call, in their order.
	 * @return the top-level forms
	 */
	List<LispVal> markPlaces() {
		List<LispVal> marks = new ArrayList<>();
		for (; this.markedPlaces < this.places.size(); this.markedPlaces++) {
			marks.add(list(new LispSymbol(LispNames.PLACE_DEFINITION), new LispInteger(this.markedPlaces)));
		}
		return marks;
	}

	/**
	 * The definitions of places, each at the number of its mark.
	 * @return the definitions
	 */
	List<UserMacroRows.Place> places() {
		return this.places.stream()
			.map(place -> new UserMacroRows.Place(place.name().name(), place.ofSystem()))
			.toList();
	}

	/**
	 * What hands a definition of a place to the compiled {@code eval}, as a form
	 * evaluated where it stood would have, or null for an expander the walk cannot make a
	 * function of, or a compile failed on before ({@link #compiling}).
	 * @param number the number of the definition
	 * @param macroEval the macro-time evaluator, in the package {@link #placePackage}
	 * answers
	 * @return the call, its function walked
	 */
	@Nullable LispVal placeCall(int number, LispEvaluator macroEval) {
		PlaceDefinition place = this.places.get(number);
		nextForm(place.ofSystem(), Set.of());
		LispVal call = LispNames.DEFINE_SYMBOL_MACRO.equals(((LispSymbol) place.form().car()).unqualifiedName())
				? list(new LispSymbol(LispNames.EVAL_DEFINE_SYMBOL_MACRO), list(ReaderSymbols.QUOTE, place.name()),
						list(ReaderSymbols.QUOTE, place.form().toList().get(2)))
				: expanderCall(place.form(), place.name(), macroEval);
		return call == null ? null : SourceProvenance.inherit(place.form(), call);
	}

	/**
	 * The package a definition of a place stands in.
	 * @param number the number of the definition
	 * @return its name
	 */
	String placePackage(int number) {
		return this.places.get(number).packageName();
	}

	/**
	 * The function of a macro as code of the place its definition stands at, or null
	 * where the walk cannot make one, or a compile failed on it before
	 * ({@link #compiling}): the macro is then the walk's alone.
	 */
	private @Nullable LispVal nestedMacroFunction(LispCons definition, LispSymbol name, LispEvaluator macroEval) {
		List<LispVal> macro = UserMacroExpander.asDefmacro(definition).toList();
		return macro.size() < 3 ? null
				: writtenFunction(MACRO_ID_PREFIX + name.name(), definition,
						() -> UserMacroExpander.expandAll(
								MacroRow.function(macro.get(2), macro.subList(3, macro.size()), name.name()),
								macroEval));
	}

	/** The walked form holding the function of a definition, or null for none. */
	private @Nullable LispVal writtenFunction(String id, LispCons definition, Supplier<LispVal> walk) {
		Attempt attempt = ATTEMPT.get();
		if (attempt != null && attempt.leaves(id)) {
			return null;
		}
		int mark = this.pending.size();
		LispVal function;
		try {
			function = walk.get();
		}
		catch (RuntimeException ex) {
			drop(mark);
			return null;
		}
		if (attempt != null) {
			Set<SourceLocation> places = attempt.places.computeIfAbsent(id, key -> new HashSet<>());
			addPlaces(places, definition);
			addPlaces(places, function);
		}
		return function;
	}

	/** The datum of a {@code (quote X)}, or null for any other form. */
	private static @Nullable LispVal quotedDatum(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.isQuote(LispMacroExpander.clOperatorSpelling(head.name()))
				&& cons.cdr() instanceof LispCons rest && rest.cdr() instanceof LispNil ? rest.car() : null;
	}

	/**
	 * Whether a datum is source the compile paths can compile: conses, symbols, numbers,
	 * strings, characters and vectors of them. An object a macro spliced in, a structure
	 * literal, a circle and a read-time evaluation stay data for the compiled
	 * {@code eval}.
	 */
	private static boolean plain(LispVal datum) {
		return !LispTrees.anyDatumNode(datum,
				node -> !(node instanceof LispCons || node instanceof LispNil || node instanceof LispTrue
						|| node instanceof LispInteger || node instanceof LispBigInteger || node instanceof LispRatio
						|| node instanceof LispDouble || node instanceof LispComplex || node instanceof LispString
						|| node instanceof LispChar || node instanceof LispArray
						|| (node instanceof LispSymbol symbol && !LispNames.READ_EVAL.equals(symbol.name()))));
	}

	/** Whether the list is {@code (lambda lambda-list body...)}. */
	private static boolean isLambdaExpression(LispCons form, boolean asRead) {
		return form.car() instanceof LispSymbol head
				&& (asRead ? isOperator(head, LispNames.LAMBDA) : LispNames.LAMBDA.equals(head.name()))
				&& form.isProperList() && form.cdr() instanceof LispCons rest
				&& (rest.car() instanceof LispCons || rest.car() instanceof LispNil);
	}

	/**
	 * Whether a form, outside its quoted data, defines what the compiled {@code eval}
	 * cannot or binds parameters with a lambda-list keyword.
	 */
	private static boolean definesOrBindsKeywords(LispVal form, boolean asRead) {
		return compiledAhead(form, asRead, null);
	}

	/**
	 * Whether a form handed to {@code eval} is compiled ahead: outside its quoted data it
	 * defines what the compiled {@code eval} cannot ({@link #DEFINERS}), binds parameters
	 * with a lambda-list keyword (in a {@code lambda}, {@code defun}, {@code flet} or
	 * {@code labels}), calls a macro of the program or writes a place through a setf
	 * expander of the program (which the compiled {@code eval} does not have), or hands
	 * {@code eval} such a literal form in turn.
	 * @param macroEval the macro-time evaluator, or null where the program has no macros
	 */
	private static boolean compiledAhead(LispVal form, boolean asRead, @Nullable LispEvaluator macroEval) {
		return anyCode(form, asRead, (head, cons) -> {
			if (namedIn(head, DEFINERS, asRead)) {
				return true;
			}
			if (macroEval != null && (macroEval.isUserMacro(head.name()) || macroEval.hasSetfExpander(head.name()))) {
				return true;
			}
			String op = asRead ? LispMacroExpander.clOperatorSpelling(head.name()) : head.name();
			List<LispVal> parts = cons.isProperList() ? cons.toList() : List.of();
			if (LispNames.EVAL.equals(op)) {
				return parts.size() == 2 && quotedDatum(parts.get(1)) instanceof LispVal datum && plain(datum)
						&& compiledAhead(datum, asRead, macroEval);
			}
			if (LispNames.LAMBDA.equals(op)) {
				return parts.size() >= 2 && hasLambdaListKeyword(parts.get(1));
			}
			if (LispNames.DEFUN.equals(op)) {
				return parts.size() >= 3 && hasLambdaListKeyword(parts.get(2));
			}
			if ((LispNames.FLET.equals(op) || LispNames.LABELS.equals(op)) && parts.size() >= 2
					&& parts.get(1) instanceof LispCons definitions && definitions.isProperList()) {
				for (LispVal definition : definitions.toList()) {
					if (definition instanceof LispCons function && function.cdr() instanceof LispCons rest
							&& hasLambdaListKeyword(rest.car())) {
						return true;
					}
				}
			}
			return false;
		});
	}

	/**
	 * Whether a form, outside its quoted data, names a global symbol macro, which stands
	 * for what it does here until the form runs: none the program evaluates defines one.
	 */
	private boolean namesSymbolMacro(LispVal form, LispEvaluator macroEval) {
		Map<String, LispVal> symbolMacros = macroEval.globalSymbolMacroScope();
		if (symbolMacros.isEmpty()) {
			return false;
		}
		Predicate<LispVal> symbolMacro = value -> value instanceof LispSymbol name
				&& symbolMacros.containsKey(name.name());
		return (symbolMacro.test(form) || anyCode(form, false, (head, cons) -> {
			LispVal cell = cons;
			while (cell instanceof LispCons argument && !symbolMacro.test(argument.car())) {
				cell = argument.cdr();
			}
			return cell instanceof LispCons;
		})) && !canBeEvaluated(LispNames.DEFINE_SYMBOL_MACRO);
	}

	/**
	 * Whether a form, outside its quoted data, is headed anywhere by one of the names.
	 */
	private static boolean namesAny(LispVal form, Set<String> names, boolean asRead) {
		return anyCode(form, asRead, (head, cons) -> namedIn(head, names, asRead));
	}

	private static boolean namedIn(LispSymbol head, Set<String> names, boolean asRead) {
		return names.contains(asRead ? LispMacroExpander.clOperatorSpelling(head.name()) : head.name());
	}

	private static boolean hasLambdaListKeyword(LispVal lambdaList) {
		for (LispVal cell = lambdaList; cell instanceof LispCons c; cell = c.cdr()) {
			if (c.car() instanceof LispSymbol symbol && LAMBDA_LIST_KEYWORDS.contains(asRead(symbol))) {
				return true;
			}
		}
		return false;
	}

	private static String asRead(LispSymbol symbol) {
		return LispMacroExpander.clOperatorSpelling(symbol.name());
	}

	private static boolean isOperator(LispSymbol head, String name) {
		return LispMacroExpander.spellsClName(head.name(), name);
	}

	/** A test of one cons headed by a symbol. */
	@FunctionalInterface
	private interface HeadTest {

		boolean test(LispSymbol head, LispCons cons);

	}

	/**
	 * Whether a cons of the form headed by a symbol passes the test, the elements of a
	 * quoted datum aside. A list the form spells as data in another place -- a case key
	 * -- counts too, which only ever compiles ahead a form the compiled {@code eval}
	 * could have run.
	 */
	private static boolean anyCode(LispVal form, boolean asRead, HeadTest test) {
		Set<LispCons> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
		Deque<LispVal> stack = new ArrayDeque<>();
		stack.push(form);
		while (!stack.isEmpty()) {
			if (!(stack.pop() instanceof LispCons cons) || !seen.add(cons)) {
				continue;
			}
			if (cons.car() instanceof LispSymbol head) {
				String op = asRead ? LispMacroExpander.clOperatorSpelling(head.name()) : head.name();
				if (LispNames.isQuote(op)) {
					continue;
				}
				if (test.test(head, cons)) {
					return true;
				}
			}
			pushElements(cons, stack);
		}
		return false;
	}

	private static LispVal list(LispVal... elements) {
		LispVal result = LispNil.INSTANCE;
		for (int i = elements.length - 1; i >= 0; i--) {
			result = new LispCons(elements[i], result);
		}
		return result;
	}

}
