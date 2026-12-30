package am.ik.rontolisp.compiler;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

import am.ik.rontolisp.ImplementationNames;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.UiopExports;
import am.ik.rontolisp.macro.FormatRenderer;
import am.ik.rontolisp.macro.PackedSpellings;
import am.ik.rontolisp.macro.SymbolCensus;

/**
 * Whether a program can name a function at run time with a spelling this compile never
 * sees -- the one question behind the compile paths' funcall-dispatch gate
 * ({@code Wasm/JvmLispCompiler.registryFuncIds},
 * {@code .kb/optimize-dead-code-elimination.md}).
 *
 * <p>
 * That gate gives a function a dispatcher case only when the program materializes it as a
 * value or spells its name as a compile-time constant, so {@code --optimize} can drop
 * everything reachable only through the dispatch ladder. It is sound exactly while no
 * operator can conjure a name out of runtime data. This class answers "can one?", and
 * lives in {@code compiler} because BOTH compile backends have to answer it identically:
 * a program that keeps resolving a forged designator on one backend and stops on the
 * other is the divergence one shared answer exists to prevent.
 *
 * <p>
 * <strong>Only the data evaluators hold the gate open.</strong> {@code (eval (read))}
 * calls a function whose name exists only in the input stream, so no probe of the
 * module's own constants can cover it -- every function must stay dispatchable. The
 * symbol BUILDERS ({@code intern}, {@code find-symbol}, {@code make-symbol},
 * {@code symbol-function}, {@code fdefinition}, {@code fboundp},
 * {@code uiop:symbol-call}) used to force the same full bail, and no longer do: a symbol
 * they produce is built FROM A STRING, and any string the program holds is a compile-time
 * constant the {@code registryFuncIds} probes already read -- the name with either number
 * of colons and the bare member, each in symbol, framed-string-literal and keyword
 * spelling. The framed-string and keyword spellings are probed only while a builder from
 * {@link #anySymbolBuilder} is present at all -- without one, no runtime path can turn a
 * string constant into a designator, so a gate-closed program stops paying rows for
 * defuns whose member name merely collides with an unrelated literal. What escapes those
 * probes is a name assembled out of COMPUTED pieces ({@code concatenate} et al.), and
 * that is precisely the carve-out {@code LibraryDefunPruner} has always documented: the
 * forged name gets the ordinary undefined-function error, and {@code --dynamic} restores
 * late binding. Splitting the two classes is what lets a clack Worker module -- whose
 * handler discovery is {@code (find-symbol "RUN" pkg)} over names the module spells --
 * keep its call-only defuns shakeable instead of keeping all of them dispatchable.
 *
 * <p>
 * <strong>Trigger-shaped, not dataflow-shaped, and deliberately so.</strong> The precise
 * question is whether a symbol out of one of these operators can reach a funcall; getting
 * that wrong is a trap at run time rather than a diagnosis, so the rule stays syntactic
 * and over-approximates -- an {@code eval}/{@code read} occurrence counts anywhere,
 * quoted data included (the operator could be extracted out of the data and applied).
 *
 * <p>
 * Run any compile with {@code -Drontolisp.debug.dispatchgate=true} to have the offending
 * operator named.
 */
public final class RuntimeNameProducers {

	private RuntimeNameProducers() {
	}

	/**
	 * Operators that turn data into code: {@code (eval (read))} calls a function whose
	 * name exists only in the input stream. ({@code read}/{@code load} occurrences also
	 * reach the gate through the backends' own {@code usesRead}/{@code usesLoad} flags;
	 * this scan additionally counts them inside quoted data. The wasm backend then counts
	 * a name they make while the module keeps one of them,
	 * {@code WasmLispCompiler.nameProducers}.)
	 *
	 * <p>
	 * {@link FormatRenderer#FUNCTION_DESIGNATOR} is in the set for the same reason it
	 * exists at all: the {@code ~/name/} arm resolves a function out of a CONTROL STRING,
	 * which is runtime data, and the arm is injected precisely when the program can be
	 * seen to render one -- so its presence is the trigger, and the stub a directive-free
	 * program gets instead never fires it.
	 */
	private static final Set<String> EVALUATES_DATA = Set.of(LispNames.EVAL, LispNames.READ, LispNames.READ_FROM_STRING,
			LispNames.LOAD, FormatRenderer.FUNCTION_DESIGNATOR);

	/**
	 * The symbol BUILDERS: the operators that can turn a STRING (or, through
	 * {@code uiop:symbol-call}'s lowering, a KEYWORD) the program holds into a symbol at
	 * run time. Their presence is what makes the framed-string-literal and keyword
	 * spellings of a defun's name reachable as designators, so {@code registryFuncIds}
	 * widens its probes to those spellings exactly when one occurs -- without one, no
	 * runtime path can turn a string constant into a designator, and the
	 * symbol/other-colon/member probes suffice. The list matches the WASM backend's
	 * {@code usesIntern} trigger ({@code intern}, {@code find-symbol},
	 * {@code uiop:symbol-call} -- the operators that wire the {@code _intern} runtime a
	 * string-built designator resolves through), plus {@code make-symbol}: its product
	 * cannot match a registry row on WASM (a fresh, never-canonicalized offset), but the
	 * JVM registry compares string VALUES, so it is kept in the set as the safe
	 * over-approximation -- a kept row costs bytes, a missing one costs a resolution.
	 */
	private static final Set<String> BUILDS_SYMBOLS = Set.of(LispNames.INTERN, LispNames.FIND_SYMBOL,
			LispNames.MAKE_SYMBOL);

	/**
	 * Whether the operator is one of {@link #BUILDS_SYMBOLS} or {@code uiop:symbol-call}.
	 * The uiop one is matched in BOTH spellings ({@code uiop:} and its home
	 * {@code uiop/package:}) because this scan has callers on either side of package
	 * resolution -- {@code GenericDispatchNarrowing} runs before it, the backends' gate
	 * after.
	 */
	private static boolean buildsSymbols(LispSymbol symbol) {
		if (BUILDS_SYMBOLS.contains(symbol.name())) {
			return true;
		}
		PackageRegistry.QualifiedName qn = symbol.qualifiedName();
		return qn != null && UiopExports.denotes(qn.pkg(), qn.member(), LispNames.SYMBOL_CALL);
	}

	/**
	 * Whether the program can resolve a function name this compile never sees spelled
	 * out.
	 * @param program the program, after every AST pass the backend runs before codegen
	 * @return true when the funcall-dispatch gate must keep every function dispatchable
	 */
	public static boolean anyNameResolvable(List<LispVal> program) {
		for (LispVal form : program) {
			if (scan(form)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * {@link #anyNameResolvable(List)} of a program whose names were collected.
	 * @param holds whether a symbol of a name stands anywhere in the program, its quoted
	 * data and the ends of its dotted lists included
	 * @return true when the funcall-dispatch gate must keep every function dispatchable
	 */
	public static boolean anyNameResolvable(Predicate<String> holds) {
		boolean any = false;
		for (String name : EVALUATES_DATA) {
			if (holds.test(name)) {
				report(name);
				any = true;
			}
		}
		return any;
	}

	/**
	 * Whether the program contains a symbol BUILDER, i.e. whether a string or keyword
	 * constant it holds can become a function designator at run time. Decides whether
	 * {@code registryFuncIds} applies its framed-string-literal and keyword probes (both
	 * backends ask, and must agree).
	 *
	 * <p>
	 * One of the compiler's own emissions does not count, because it can be seen -- from
	 * its shape alone -- never to produce a FUNCTION designator, and it rides into every
	 * Worker/serve program whether or not anything in it can build one: the literal call
	 * shape {@code (intern X :keyword)} only produces a KEYWORD, and a keyword can never
	 * name a defun (no registry row's key begins with a colon); it is how the spliced
	 * {@code http-server.lisp} interns the request method and protocol. Only that exact
	 * shape is exempt -- {@code #'intern}, a computed package, an {@code intern} of one
	 * argument, any other spelling still counts -- and the exempted call's arguments are
	 * still scanned.
	 * @param program the program, after every AST pass the backend runs before codegen
	 * @return true when the widened designator-spelling probes apply
	 */
	public static boolean anySymbolBuilder(List<LispVal> program) {
		for (LispVal form : program) {
			if (scanBuilders(form)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * {@link #anySymbolBuilder(List)} of a program whose names were collected: only the
	 * forms that hold a builder's name are read.
	 * @param census the program's census
	 * @return true when the widened designator-spelling probes apply
	 */
	public static boolean anySymbolBuilder(SymbolCensus census) {
		return anySymbolBuilder(census.formsHolding(0, BUILDER_SPELLINGS));
	}

	private static final String[] BUILDER_SPELLINGS = Stream
		.concat(BUILDS_SYMBOLS.stream(), Stream.of(LispNames.SYMBOL_CALL))
		.toArray(String[]::new);

	/**
	 * The functions of {@code uiop} that build the symbol of a string designator over the
	 * builders above. Their definitions are spliced behind the pass that asks for unseen
	 * names, so it has the program's own mention alone; the other questions here see the
	 * spliced definitions.
	 */
	private static final Set<String> UIOP_BUILDERS = Set.of("FIND-SYMBOL*", "INTERN*");

	private static final String[] UNSEEN_BUILDER_SPELLINGS = Stream
		.concat(UIOP_BUILDERS.stream(), Stream.of(BUILDER_SPELLINGS))
		.toArray(String[]::new);

	private static boolean buildsByUiop(LispSymbol symbol) {
		PackageRegistry.QualifiedName qn = symbol.qualifiedName();
		return qn != null && UIOP_BUILDERS.contains(qn.member()) && UiopExports.isUiopFamily(qn.pkg());
	}

	/**
	 * {@link #anySymbolBuilder(SymbolCensus)} for the names this compile does not read: a
	 * call of {@code intern}, {@code find-symbol} or {@code make-symbol} on a string
	 * literal builds the symbol of that string and no other, so it is no builder of an
	 * unseen name; {@code uiop}'s two take a keyword for one. Only a call in the
	 * program's code is one: the same list in quoted data may be taken apart, and the
	 * operator as a value takes any string.
	 * @param census the program's census
	 * @param held receives the strings of the calls that are no builder of an unseen
	 * name, as written
	 * @return true when a symbol can be built from a string the compile does not read
	 */
	public static boolean anySymbolBuilderOfUnseenName(SymbolCensus census, Set<String> held) {
		return anySymbolBuilderOfUnseenName(census, held, call -> false);
	}

	/**
	 * {@link #anySymbolBuilderOfUnseenName(SymbolCensus, Set)} but for the calls the
	 * asker knows the names of.
	 * @param census the program's census
	 * @param held receives the strings of the calls that are no builder of an unseen
	 * name, as written
	 * @param known whether the names a call of {@code intern} or {@code find-symbol} can
	 * build are known
	 * @return true when a symbol can be built from a string nobody has read
	 */
	public static boolean anySymbolBuilderOfUnseenName(SymbolCensus census, Set<String> held,
			Predicate<LispCons> known) {
		return anyUnseenBuilder(census.formsHolding(0, UNSEEN_BUILDER_SPELLINGS), held, known);
	}

	/**
	 * {@link #anySymbolBuilderOfUnseenName(SymbolCensus, Set)} of a program read form by
	 * form.
	 * @param program the top-level forms
	 * @param held receives the strings of the calls that are no builder of an unseen
	 * name, as written
	 * @return true when a symbol can be built from a string the compile does not read
	 */
	public static boolean anySymbolBuilderOfUnseenName(List<LispVal> program, Set<String> held) {
		return anyUnseenBuilder(program, held, call -> false);
	}

	private static boolean anyUnseenBuilder(List<LispVal> forms, Set<String> held, Predicate<LispCons> known) {
		boolean any = false;
		for (LispVal form : forms) {
			any = scanUnseenBuilders(form, false, held, known) || any;
		}
		return any;
	}

	private static boolean scanUnseenBuilders(LispVal val, boolean data, Set<String> held, Predicate<LispCons> known) {
		if (val instanceof LispSymbol sym) {
			return buildsSymbols(sym) || buildsByUiop(sym);
		}
		if (LispTrees.holdsData(val)) {
			return LispTrees.anyDatumNode(val,
					node -> node instanceof LispSymbol sym && (buildsSymbols(sym) || buildsByUiop(sym)));
		}
		LispVal cur = val;
		if (isKeywordPackageIntern(cur)) {
			return scanUnseenBuilders(((LispCons) ((LispCons) cur).cdr()).car(), data, held, known);
		}
		boolean quoted = data;
		boolean any = false;
		if (!data && cur instanceof LispCons call && call.car() instanceof LispSymbol op) {
			if (LispNames.isQuote(op.name())) {
				quoted = true;
			}
			else if (BUILDS_SYMBOLS.contains(op.name()) && call.cdr() instanceof LispCons name
					&& name.car() instanceof LispString literal) {
				held.add(literal.value());
				any = producesNames(literal.value());
				cur = name.cdr();
			}
			else if (TAKES_A_NAME.contains(op.name()) && known.test(call)) {
				cur = call.cdr();
			}
			else if (buildsByUiop(op) && call.cdr() instanceof LispCons name && (name.car() instanceof LispString
					|| name.car() instanceof LispSymbol keyword && keyword.name().startsWith(":"))) {
				String built = name.car() instanceof LispString literal ? literal.value()
						: ((LispSymbol) name.car()).memberName();
				held.add(built);
				any = producesNames(built);
				cur = name.cdr();
			}
		}
		while (cur instanceof LispCons cell) {
			any = scanUnseenBuilders(cell.car(), quoted, held, known) || any;
			cur = cell.cdr();
		}
		return cur instanceof LispSymbol && scanUnseenBuilders(cur, quoted, held, known) || any;
	}

	/** Whether a string is the name of an operator that makes one of data. */
	private static boolean producesNames(String spelling) {
		String name = LispSymbol.memberName(spelling);
		return EVALUATES_DATA.contains(name) || BUILDS_SYMBOLS.contains(name);
	}

	private static boolean scanBuilders(LispVal val) {
		if (val instanceof LispSymbol sym) {
			return buildsSymbols(sym);
		}
		LispVal cur = val;
		if (isKeywordPackageIntern(cur)) {
			// Skip the head; the name argument may still hold a builder of its own.
			return scanBuilders(((LispCons) ((LispCons) cur).cdr()).car());
		}
		while (cur instanceof LispCons cell) {
			if (scanBuilders(cell.car())) {
				return true;
			}
			cur = cell.cdr();
		}
		return cur instanceof LispSymbol && scanBuilders(cur);
	}

	/** Code out of data, which may call anything. */
	private static final Set<String> RUNS_FORMS = Set.of(LispNames.EVAL, LispNames.LOAD);

	/** The operators whose one argument names its symbol, qualifier and all. */
	private static final Set<String> TAKES_A_NAME = Set.of(LispNames.INTERN, LispNames.FIND_SYMBOL);

	/**
	 * Whether a run can hand {@code intern} a package-qualified name as a string spells
	 * it, with one colon or two: {@code (intern s)} or {@code (find-symbol s)} of a
	 * string this compile does not read, or of one holding a colon, either operator as a
	 * value, or code run from data. Given a package, the lowering spells the canonical
	 * name itself (a computed designator of a pre-seeded package apart, whose internal
	 * names {@link DesignatorSpellings} takes always), and so do the implementation's own
	 * definitions.
	 * @param program the program, after every AST pass the backend runs before codegen
	 * @return true when a name of a program's package may arrive with the other number of
	 * colons
	 */
	public static boolean anyNameAsGiven(List<LispVal> program) {
		for (LispVal form : program) {
			if (takesNameAsGiven(form, isImplementationDefun(form))) {
				return true;
			}
		}
		return false;
	}

	private static boolean takesNameAsGiven(LispVal val, boolean spellsCanonically) {
		if (val instanceof LispSymbol sym) {
			return RUNS_FORMS.contains(sym.name()) || !spellsCanonically && TAKES_A_NAME.contains(sym.name());
		}
		LispVal cur = val;
		if (cur instanceof LispCons call && call.car() instanceof LispSymbol op) {
			if (LispNames.UNSPELLED_QUOTE.equals(op.name())) {
				return false; // an operator a message names
			}
			if (TAKES_A_NAME.contains(op.name()) && call.cdr() instanceof LispCons name
					&& (name.cdr() instanceof LispCons
							|| name.car() instanceof LispString str && str.value().indexOf(':') < 0)) {
				// The arguments may still hold a taker of their own.
				cur = name;
			}
		}
		while (cur instanceof LispCons cell) {
			if (takesNameAsGiven(cell.car(), spellsCanonically)) {
				return true;
			}
			cur = cell.cdr();
		}
		return cur instanceof LispSymbol && takesNameAsGiven(cur, spellsCanonically);
	}

	/**
	 * A top-level defun under a name of the implementation's, standard or internal, whose
	 * interns spell canonical names.
	 */
	private static boolean isImplementationDefun(LispVal form) {
		return form instanceof LispCons defun && defun.car() instanceof LispSymbol op
				&& LispNames.DEFUN.equals(op.name()) && defun.cdr() instanceof LispCons rest
				&& rest.car() instanceof LispSymbol name && (PackageRegistry.isClSymbol(name.name())
						|| PackageRegistry.isClInternal(name.name()) || ImplementationNames.contains(name.name()));
	}

	/** The exact two-argument literal shape {@code (intern <x> :keyword)}. */
	private static boolean isKeywordPackageIntern(LispVal val) {
		return val instanceof LispCons call && call.car() instanceof LispSymbol op && LispNames.INTERN.equals(op.name())
				&& call.cdr() instanceof LispCons nameArg && nameArg.cdr() instanceof LispCons pkgArg
				&& pkgArg.cdr() instanceof LispNil && pkgArg.car() instanceof LispSymbol pkg
				&& ":KEYWORD".equals(pkg.name());
	}

	/**
	 * Any occurrence of one of the names anywhere in the form -- operator position,
	 * argument position, {@code #'} reference, quoted data. Position does not narrow it:
	 * a {@code #'eval} handed to a higher-order function evaluates just as much as a call
	 * does.
	 */
	private static boolean scan(LispVal val) {
		if (val instanceof LispSymbol sym) {
			if (EVALUATES_DATA.contains(sym.name())) {
				report(sym.name());
				return true;
			}
			return false;
		}
		LispVal cur = val;
		while (cur instanceof LispCons cell) {
			if (scan(cell.car())) {
				return true;
			}
			cur = cell.cdr();
		}
		return cur instanceof LispSymbol && scan(cur);
	}

	/**
	 * The {@code %} names a program's source writes, without their packages: a function
	 * it defines in a built-in package has a name of the implementation's kind
	 * ({@link ImplementationNames#isInternal}), and the program can read it.
	 * @param source the forms the program's source reads to
	 * @return the names {@link DesignatorSpellings#arrivesUnspelled} takes for a
	 * program's own
	 */
	public static Set<String> writtenInternals(List<LispVal> source) {
		Set<String> written = new HashSet<>();
		for (LispVal form : source) {
			LispTrees.anyDatumNode(form, node -> {
				if (node instanceof LispSymbol symbol && symbol.memberName().startsWith("%")) {
					written.add(symbol.memberName());
				}
				return false;
			});
		}
		return written;
	}

	/**
	 * The symbol spellings a package WALK can hand to a designator -- names the program
	 * holds without ever emitting them as literals. The baked package table
	 * ({@code LispMacroExpander.injectBakedPackageTable}) carries every read/compile-time
	 * package's symbol universe as one packed string, and the walk's decoder
	 * ({@code %split-packed}, behind {@code do-symbols}, {@code find-all-symbols},
	 * {@code apropos-list}, {@code with-package-iterator}, ...) interns each spelling at
	 * run time, so {@code (do-external-symbols (s :pkg) (funcall s))} calls functions
	 * whose names nothing spells. The {@code registryFuncIds} probes read these beside
	 * the spelled literals: every packed spelling and its member name (the walk
	 * recombines a member with its home package, {@code %package-spelling-normalize}).
	 * <p>
	 * Only while the program defines the decoder: without it no universe is ever decoded,
	 * and the table's names stay data. The wasm backend counts them while the module
	 * keeps a function that takes a symbol out of it ({@link #tableReaders}).
	 * @param program the program, after every AST pass the backend runs before codegen
	 * (the baked table included)
	 * @return the spellings, empty when no walk can produce one
	 */
	public static Set<String> packageWalkSpellings(List<LispVal> program) {
		if (!definesDecoder(program)) {
			return Set.of();
		}
		Set<String> spellings = new HashSet<>();
		for (LispVal form : program) {
			if (form instanceof LispCons defvar && defvar.car() instanceof LispSymbol op
					&& LispNames.DEFVAR.equals(op.name()) && defvar.cdr() instanceof LispCons name
					&& name.car() instanceof LispSymbol var && LispNames.BAKED_PACKAGES_INTERNAL.equals(var.name())
					&& name.cdr() instanceof LispCons init) {
				walkTableStrings(init.car(), spellings);
			}
		}
		return spellings;
	}

	/**
	 * The lookups between the packed universes' decoder and who asks for a symbol by
	 * name: each answers its caller what it found.
	 */
	private static final Set<String> TABLE_LOOKUPS = Set.of(LispNames.BAKED_SYMBOLS_INTERNAL,
			LispNames.BAKED_ACCESS_COLUMN_INTERNAL, LispNames.BAKED_TABLE_INTERNAL, LispNames.BAKED_ACCESS_INTERNAL,
			LispNames.RUNTIME_EXTERNAL_FIND_INTERNAL, LispNames.RUNTIME_MEMBER_HIT_INTERNAL);

	/**
	 * What asks one of them and hands no symbol on: the printer, whose answer is text,
	 * with its two questions, and the two that read the package designators.
	 */
	private static final Set<String> TABLE_QUESTIONS = Set.of(LispNames.PRINT_CASED_UNQUALIFIED_INTERNAL,
			LispNames.STANDARD_NAME_P_INTERNAL, LispNames.RUNTIME_PACKAGE_READS_P_INTERNAL,
			LispNames.FIND_PACKAGE_INTERNAL, LispNames.PROGRAM_PACKAGE_P_INTERNAL);

	/**
	 * The functions that take a symbol out of the packed universes, by a walk or by name:
	 * a run has a name of {@link #packageWalkSpellings} once one of them runs. They are
	 * the callers of the decoder, those of a {@link #TABLE_LOOKUPS lookup} in place of
	 * the lookup, so one nothing here knows counts; only a {@link #TABLE_QUESTIONS
	 * question} does not.
	 * @param callers the names of the functions holding a direct call of one
	 * @return the names of the functions, as {@code callers} answers them
	 */
	public static Set<String> tableReaders(Function<String, Set<String>> callers) {
		Set<String> readers = new HashSet<>();
		Set<String> asked = new HashSet<>();
		Deque<String> open = new ArrayDeque<>(Set.of(LispNames.SPLIT_PACKED_INTERNAL));
		while (!open.isEmpty()) {
			for (String caller : callers.apply(open.pop())) {
				if (!TABLE_LOOKUPS.contains(caller)) {
					readers.add(caller);
				}
				else if (asked.add(caller)) {
					open.push(caller);
				}
			}
		}
		readers.removeAll(TABLE_QUESTIONS);
		return readers;
	}

	/** Whether a top-level {@code (defun %split-packed ...)} is in the program. */
	private static boolean definesDecoder(List<LispVal> program) {
		for (LispVal form : program) {
			if (form instanceof LispCons defun && defun.car() instanceof LispSymbol op
					&& LispNames.DEFUN.equals(op.name()) && defun.cdr() instanceof LispCons name
					&& name.car() instanceof LispSymbol sym && LispNames.SPLIT_PACKED_INTERNAL.equals(sym.name())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Every string in the quoted table, decoded where it is packed. A string that is no
	 * packed one (a package name, a nickname) is added as it stands: over-approximating
	 * only arms a row.
	 */
	private static void walkTableStrings(LispVal val, Set<String> spellings) {
		if (val instanceof LispString str) {
			List<String> unpacked = PackedSpellings.unpack(str.value());
			for (String spelling : unpacked == null ? List.of(str.value()) : unpacked) {
				spellings.add(spelling);
				spellings.add(spelling.substring(spelling.lastIndexOf(':') + 1));
			}
			return;
		}
		LispVal cur = val;
		while (cur instanceof LispCons cell) {
			walkTableStrings(cell.car(), spellings);
			cur = cell.cdr();
		}
		if (cur instanceof LispString) {
			walkTableStrings(cur, spellings);
		}
	}

	/**
	 * Names the operator that turned the gate off. The question a user asks when
	 * {@code --optimize} does not shrink a program is "which operator kept every function
	 * dispatchable?", and only the compiler can answer it.
	 */
	private static void report(String name) {
		if (Boolean.getBoolean("rontolisp.debug.dispatchgate")) {
			System.err.println("[dispatch-gate] every function stays dispatchable because of: " + name);
		}
	}

}
