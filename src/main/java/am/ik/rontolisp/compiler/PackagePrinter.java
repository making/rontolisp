package am.ik.rontolisp.compiler;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import am.ik.rontolisp.CurrentPackages;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.SymbolPrintTable;
import am.ik.rontolisp.macro.LispMacroExpander;

/**
 * The printer of a program whose symbols print by the current package and nothing else
 * ({@code .kb/pretty-printer.md}): the emitted raw {@code prin1} drops a qualifier, or
 * puts one in front of a symbol spelled bare, where the program's answers say so, and the
 * text walk a program with a printer control of its own prints through is left out.
 *
 * <p>
 * The raw text of a symbol is its identity too ({@code symbol-package} reads its package
 * off it) and what the reports of the implementation spell, so the raw {@code prin1} asks
 * only while a printing operator converts.
 * <ul>
 * <li>Where a package other than {@code cl-user} can be current,
 * {@link LispNames#PRINT_PACKAGE_VAR} holds the current one meanwhile. The raw
 * {@code prin1} compares it with the qualifier: a package's own symbols print bare. What
 * the {@link SymbolPrintTable} says beside that is
 * {@link LispNames#PRINT_BARE_P_INTERNAL} and {@link LispNames#PRINT_PREFIX_INTERNAL},
 * each left out where it has nothing to say. Such a program came with the walk, and keeps
 * it where the raw {@code prin1} cannot know the answer ({@link #withoutTheWalk}).</li>
 * <li>A program that is in {@code cl-user} alone and has widened it, by
 * {@code use-package}, {@code import} or the like, has the one answer
 * {@link LispNames#PRINT_BARE_P_INTERNAL} of what {@code cl-user} reads, and
 * {@link LispNames#PRINT_ASKING_VAR} says when. Where it carries the walk, for a printer
 * control, the walk asks the function itself and the raw {@code prin1} is as ever. One
 * that can print no symbol {@code cl-user} has come to read is left as it is.</li>
 * </ul>
 */
public final class PackagePrinter {

	private static final LispSymbol SYMBOL = new LispSymbol("%PB-SYMBOL");

	private static final LispSymbol OWN = new LispSymbol("%PB-OWN");

	private static final LispSymbol QUALIFIER = new LispSymbol("%PB-QUALIFIER");

	private static final LispSymbol VALUE = new LispSymbol("%PC-X");

	private static final LispSymbol ESCAPE = new LispSymbol("%PC-ESC");

	private static final LispSymbol ASKING = new LispSymbol(LispNames.PRINT_ASKING_VAR);

	private static final LispSymbol PACKAGE = new LispSymbol(LispNames.PRINT_PACKAGE_VAR);

	private static final LispSymbol WIDENED = new LispSymbol(LispNames.PRINT_WIDENED_VAR);

	/** What the two flags hold for true: a program need not have {@code t} for it. */
	private static final LispVal ON = new LispInteger(1);

	/** How many symbols and qualifiers are asked for one by one. */
	private static final int LISTED = PackageResolver.WidenedClUser.LISTED;

	/** The top-level definitions that run nothing of the program where they stand. */
	private static final Set<String> DEFINITIONS = Set.of(LispNames.DEFUN, LispNames.DEFMACRO, LispNames.DEFSTRUCT,
			LispNames.DEFCLASS, LispNames.DEFINE_CONDITION, LispNames.DEFGENERIC, LispNames.DEFMETHOD,
			LispNames.DEFTYPE, LispNames.DEFSETF, LispNames.DECLAIM, LispNames.QUOTE);

	private static final Set<String> FUNCTIONS = Set.of(LispNames.DEFUN, LispNames.DEFGENERIC, LispNames.DEFMETHOD);

	private static final Set<String> INITIALIZATIONS = Set.of(LispNames.INITIALIZE_INSTANCE,
			LispNames.SHARED_INITIALIZE);

	private PackagePrinter() {
	}

	/**
	 * Gives a program the printer of its packages, where it needs one and no walk. Asked
	 * right after {@link PackageResolver#resolveProgram}.
	 * @param program the resolved top-level forms
	 * @param resolver the resolver holding the final registry
	 * @param threads whether another thread can print meanwhile
	 * @return the program, with the printer's definitions prepended when it needs them
	 */
	public static List<LispVal> inject(List<LispVal> program, PackageResolver resolver, boolean threads) {
		if (!LispMacroExpander.reachesPrin1FromTheSurface(program)) {
			return program;
		}
		boolean walks = LispMacroExpander.carriesPrintCased(program);
		if (walks && LispMacroExpander.printsUnderAPackage(program)) {
			return withoutTheWalk(program, resolver, threads);
		}
		// A library function's own mention of *package* brings no walk, and finds cl-user
		// in it.
		return !walks && CurrentPackageScan.leavesClUser(program) ? program
				: inClUser(program, resolver.clUserWidenedAt(), resolver, walks, threads);
	}

	/**
	 * A program that carries the walk and can be in a package other than {@code cl-user},
	 * or reads {@code *package*}. The walk stays where the program prints through it for
	 * another reason, and where the raw {@code prin1} cannot know the answer: it may run
	 * no conversion of its own, which the members of a package made at run time and the
	 * nickname a qualifier becomes take, and it asks nothing of {@code nil} and the name
	 * of a stream, which are qualified in a package that does not read them as
	 * {@code cl}'s.
	 */
	private static List<LispVal> withoutTheWalk(List<LispVal> program, PackageResolver resolver, boolean threads) {
		if (LispMacroExpander.walksForAPrinterControl(program) || resolver.programHasLocalNicknames()) {
			return program;
		}
		CurrentPackages packages = CurrentPackageScan.of(program);
		SymbolPrintTable table = CurrentPackageScan.symbolPrintTable(program, packages, resolver);
		if (table.readsNoCl() || !table.spelledUpperCase()
				|| table.bareExcluded()
					.values()
					.stream()
					.flatMap(List::stream)
					.anyMatch(PackagePrinter::writtenUnasked)) {
			return program;
		}
		List<LispVal> printing = new ArrayList<>(program.size());
		int widenedAt = resolver.clUserWidenedAt();
		int widened = -1;
		for (int i = 0; i < program.size(); i++) {
			if (i == widenedAt) {
				widened = printing.size();
			}
			if (!LispMacroExpander.isPrintCasedRendererDefun(program.get(i))) {
				printing.add(program.get(i));
			}
		}
		if (packages.clUserAlone() && table.bareExcluded().isEmpty()) {
			return inClUser(printing, widened, resolver, false, threads);
		}
		List<LispVal> out = new ArrayList<>(printing.size() + 6);
		addConversions(out, PACKAGE, new LispSymbol(LispNames.PACKAGE_VAR), threads);
		if (threads) {
			out.add(defun(LispNames.PRINT_CURRENT_INTERNAL, LispNil.INSTANCE, PACKAGE));
		}
		addBareP(out, table);
		addPrefix(out, table);
		out.addAll(printing);
		return out;
	}

	private static List<LispVal> inClUser(List<LispVal> program, int widenedAt, PackageResolver resolver, boolean walks,
			boolean threads) {
		PackageResolver.WidenedClUser clUser = widenedAt < 0 ? null
				: resolver.widenedClUser(program, CurrentPackageScan.of(program).unspelledNames());
		if (clUser == null) {
			return program;
		}
		// A symbol printed ahead of the form that widens cl-user keeps its qualifier.
		List<LispVal> ahead = program.subList(0, widenedAt);
		Map<String, List<LispVal>> functions = functions(ahead);
		boolean staged = ahead.stream().anyMatch(form -> canPrint(form, functions));
		List<LispVal> out = new ArrayList<>(program.size() + 6);
		LispVal answer = answer(clUser);
		if (staged) {
			out.add(list(LispNames.DEFVAR, WIDENED, LispNil.INSTANCE));
			answer = list(LispNames.IF, WIDENED, answer, LispNil.INSTANCE);
		}
		if (!walks) {
			answer = list(LispNames.IF, ASKING, answer, LispNil.INSTANCE);
			addConversions(out, ASKING, ON, threads);
		}
		// The raw prin1 spells the qualifier out for an answer that asks for it alone.
		out.add(defun(LispNames.PRINT_BARE_P_INTERNAL,
				walks || !clUser.used().isEmpty() ? list(SYMBOL, QUALIFIER) : list(SYMBOL), answer));
		out.addAll(program.subList(0, widenedAt + 1));
		if (staged) {
			out.add(list(LispNames.SETQ, WIDENED, ON));
		}
		out.addAll(program.subList(widenedAt + 1, program.size()));
		return out;
	}

	/**
	 * Whether the emitted raw {@code prin1} of a program asks which symbols print bare.
	 * @param definedFunction whether the program defines the named function
	 * @return whether it does
	 */
	public static boolean rawPrin1Asks(Predicate<String> definedFunction) {
		return definedFunction.test(LispNames.PRINT_ASK_INTERNAL);
	}

	/**
	 * The variable a printing operator gives {@link #asking} while the raw {@code prin1}
	 * converts, where {@link #rawPrin1Asks}.
	 * @param definedVariable whether the program defines the named variable
	 * @return its name
	 */
	public static String askingVariable(Predicate<String> definedVariable) {
		return definedVariable.test(LispNames.PRINT_PACKAGE_VAR) ? LispNames.PRINT_PACKAGE_VAR
				: LispNames.PRINT_ASKING_VAR;
	}

	/**
	 * What {@link #askingVariable} holds while the raw {@code prin1} converts.
	 * @param variable the variable's name
	 * @return the form
	 */
	public static LispVal asking(String variable) {
		return LispNames.PRINT_PACKAGE_VAR.equals(variable) ? new LispSymbol(LispNames.PACKAGE_VAR) : ON;
	}

	// The variable that says a printing operator converts, the function giving it a value
	// and the renderer the operators are rewritten onto.
	private static void addConversions(List<LispVal> out, LispSymbol variable, LispVal asking, boolean threads) {
		out.add(list(LispNames.DEFVAR, variable, LispNil.INSTANCE));
		out.add(defun(LispNames.PRINT_ASK_INTERNAL, list(VALUE),
				list(LispNames.PROG1, variable, list(LispNames.SETQ, variable, VALUE))));
		LispVal text = list(LispNames.PRIN1_TO_STRING_RAW, VALUE);
		// The conversion runs nothing that could leave it with the flag on.
		LispVal converting = threads ? list(LispNames.LET, list(list(variable, asking)), text)
				: list(LispNames.PROGN, list(LispNames.SETQ, variable, asking),
						list(LispNames.PROG1, text, list(LispNames.SETQ, variable, LispNil.INSTANCE)));
		out.add(defun(LispNames.PRINT_CASED_INTERNAL, list(VALUE, ESCAPE),
				list(LispNames.IF, ESCAPE, converting, list(LispNames.PRINC_TO_STRING_RAW, VALUE))));
	}

	// The corrections, then the rule: a symbol of the package's own, or an external one
	// of a package it uses.
	private static void addBareP(List<LispVal> out, SymbolPrintTable table) {
		SequencedMap<String, List<String>> uses = new LinkedHashMap<>();
		table.rows().forEach((name, row) -> {
			if (row.size() > 1) {
				uses.put(name, row.subList(1, row.size()));
			}
		});
		if (uses.isEmpty() && table.extra().isEmpty() && table.excluded().isEmpty()) {
			return;
		}
		LispVal rule = OWN;
		if (!uses.isEmpty()) {
			rule = list(LispNames.IF, OWN, OWN, list(LispNames.IF, QUALIFIER,
					ifListed(uses, QUALIFIER, LispString::new, SYMBOL, LispNil.INSTANCE), LispNil.INSTANCE));
		}
		LispVal answer = ifListed(table.extra(), SYMBOL, LispSymbol::new, SYMBOL,
				ifListed(table.excluded(), SYMBOL, LispSymbol::new, LispNil.INSTANCE, rule));
		out.add(defun(LispNames.PRINT_BARE_P_INTERNAL,
				uses.isEmpty() ? list(SYMBOL, OWN) : list(SYMBOL, OWN, QUALIFIER), answer));
	}

	// The corrections, then the rule: a cl-user symbol outside cl-user.
	private static void addPrefix(List<LispVal> out, SymbolPrintTable table) {
		LispVal clPrefix = new LispString(SymbolPrintTable.CL_PREFIX);
		LispVal clUserPrefix = new LispString(SymbolPrintTable.CL_USER_PREFIX);
		Set<String> clUserSymbols = Set.copyOf(table.clUserSymbols());
		LispVal answer = LispNil.INSTANCE;
		if (!table.clUserSymbols().isEmpty()) {
			answer = list(LispNames.IF, list(LispNames.EQ_GENERAL, PACKAGE, packageValue(LispNames.CL_USER_PKG)),
					answer, ifOneOf(table.clUserSymbols().stream().map(LispSymbol::clUserSpelling).toList(),
							clUserPrefix, answer));
		}
		SequencedMap<String, List<String>> excludedCl = new LinkedHashMap<>();
		SequencedMap<String, List<String>> excludedClUser = new LinkedHashMap<>();
		table.bareExcluded().forEach((name, symbols) -> {
			for (String symbol : symbols) {
				(clUserSymbols.contains(symbol) ? excludedClUser : excludedCl)
					.computeIfAbsent(name, key -> new ArrayList<>())
					.add(symbol);
			}
		});
		answer = ifListed(excludedCl, SYMBOL, PackagePrinter::bareSymbol, clPrefix, answer);
		answer = ifListed(excludedClUser, SYMBOL, PackagePrinter::bareSymbol, clUserPrefix, answer);
		answer = ifListed(table.bareExtra(), SYMBOL, PackagePrinter::bareSymbol, LispNil.INSTANCE, answer);
		if (answer != LispNil.INSTANCE) {
			out.add(defun(LispNames.PRINT_PREFIX_INTERNAL, list(SYMBOL),
					list(LispNames.IF, PACKAGE, answer, LispNil.INSTANCE)));
		}
	}

	// The names the raw prin1 writes and asks nothing of.
	private static boolean writtenUnasked(String name) {
		return "NIL".equals(name) || "T".equals(name) || LispLayout.OPAQUE_NAMES.contains(name);
	}

	private static LispSymbol bareSymbol(String name) {
		return new LispSymbol(LispSymbol.clUserSpelling(name));
	}

	private static LispSymbol packageValue(String name) {
		return new LispSymbol(":" + name);
	}

	// (if <the item is in the current package's list> then otherwise)
	private static LispVal ifListed(SequencedMap<String, List<String>> lists, LispSymbol item,
			Function<String, LispVal> datum, LispVal then, LispVal otherwise) {
		if (lists.isEmpty()) {
			return otherwise;
		}
		boolean strings = item == QUALIFIER;
		if (lists.values().stream().mapToInt(List::size).sum() <= LISTED) {
			LispVal found = LispNil.INSTANCE;
			for (Map.Entry<String, List<String>> entry : lists.reversed().entrySet()) {
				LispVal listed = LispNil.INSTANCE;
				for (String value : entry.getValue().reversed()) {
					LispVal same = strings ? list(LispNames.STRING_EQ, item, datum.apply(value))
							: list(LispNames.EQ_GENERAL, item, list(LispNames.UNSPELLED_QUOTE, datum.apply(value)));
					listed = listed == LispNil.INSTANCE ? same : list(LispNames.IF, same, ON, listed);
				}
				found = list(LispNames.IF, list(LispNames.EQ_GENERAL, PACKAGE, packageValue(entry.getKey())), listed,
						found);
			}
			return list(LispNames.IF, found, then, otherwise);
		}
		List<LispVal> rows = new ArrayList<>(lists.size());
		lists.forEach((name, values) -> {
			List<LispVal> row = new ArrayList<>(values.size() + 1);
			row.add(packageValue(name));
			values.forEach(value -> row.add(datum.apply(value)));
			rows.add(list(row.toArray(LispVal[]::new)));
		});
		LispVal list = list(LispNames.CDR,
				list(LispNames.ASSOC, PACKAGE, list(LispNames.UNSPELLED_QUOTE, list(rows.toArray(LispVal[]::new)))));
		LispVal found = strings
				? list(LispNames.MEMBER, item, list, new LispSymbol(":TEST"),
						list(LispNames.FUNCTION, new LispSymbol(LispNames.STRING_EQ)))
				: list(LispNames.MEMBER, item, list);
		return list(LispNames.IF, found, then, otherwise);
	}

	// The corrections, then the rule: an external symbol of a package cl-user uses. The
	// symbol is its own true.
	private static LispVal answer(PackageResolver.WidenedClUser clUser) {
		LispVal rule = LispNil.INSTANCE;
		for (String used : clUser.used().reversed()) {
			rule = list(LispNames.IF, list(LispNames.STRING_EQ, QUALIFIER, new LispString(used)), SYMBOL, rule);
		}
		if (!clUser.used().isEmpty()) {
			rule = list(LispNames.IF, QUALIFIER, rule, LispNil.INSTANCE);
		}
		return ifOneOf(clUser.extra(), SYMBOL, ifOneOf(clUser.excluded(), LispNil.INSTANCE, rule));
	}

	private static LispVal ifOneOf(List<String> symbols, LispVal then, LispVal otherwise) {
		if (symbols.size() > LISTED) {
			LispVal list = list(symbols.stream().map(LispSymbol::new).toArray(LispVal[]::new));
			return list(LispNames.IF, list(LispNames.MEMBER, SYMBOL, list(LispNames.UNSPELLED_QUOTE, list)), then,
					otherwise);
		}
		LispVal form = otherwise;
		for (String symbol : symbols.reversed()) {
			form = list(LispNames.IF,
					list(LispNames.EQ_GENERAL, SYMBOL, list(LispNames.UNSPELLED_QUOTE, new LispSymbol(symbol))), then,
					form);
		}
		return form;
	}

	private static boolean canPrint(LispVal form, Map<String, List<LispVal>> functions) {
		if (!(form instanceof LispCons cons)) {
			return false;
		}
		if (!(cons.car() instanceof LispSymbol op)) {
			return true;
		}
		if (DEFINITIONS.contains(op.name())) {
			return false;
		}
		return switch (op.name()) {
			case LispNames.PROGN,
					LispNames.EVAL_WHEN ->
				cons.cdr() instanceof LispCons body && body.toList()
					.stream()
					.skip(LispNames.PROGN.equals(op.name()) ? 0 : 1)
					.anyMatch(part -> canPrint(part, functions));
			case LispNames.DEFVAR, LispNames.DEFPARAMETER, LispNames.DEFCONSTANT, LispNames.SETQ ->
				reachesPrin1(form, functions);
			default -> true;
		};
	}

	// Whether the form names a printing operator, or a function that does, and so on.
	private static boolean reachesPrin1(LispVal form, Map<String, List<LispVal>> functions) {
		Deque<LispVal> pending = new ArrayDeque<>(List.of(form));
		Set<String> seen = new HashSet<>();
		while (!pending.isEmpty()) {
			LispVal next = pending.pop();
			if (LispMacroExpander.reachesPrin1FromTheSurface(List.of(next))) {
				return true;
			}
			LispTrees.anyDatumNode(next, node -> {
				if (node instanceof LispSymbol symbol && seen.add(symbol.name())) {
					pending.addAll(functions.getOrDefault(symbol.name(), List.of()));
				}
				return false;
			});
		}
		return false;
	}

	// The definitions of each function among the forms, the initialization methods as
	// make-instance's.
	private static Map<String, List<LispVal>> functions(List<LispVal> forms) {
		Map<String, List<LispVal>> functions = new HashMap<>();
		for (LispVal form : forms) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol op && FUNCTIONS.contains(op.name())
					&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol symbol) {
				String name = INITIALIZATIONS.contains(symbol.name()) ? LispNames.MAKE_INSTANCE : symbol.name();
				functions.computeIfAbsent(name, key -> new ArrayList<>()).add(form);
			}
		}
		return functions;
	}

	private static LispVal defun(String name, LispVal parameters, LispVal body) {
		return list(LispNames.DEFUN, new LispSymbol(name), parameters, body);
	}

	private static LispVal list(String operator, LispVal... arguments) {
		return new LispCons(new LispSymbol(operator), list(arguments));
	}

	private static LispVal list(LispVal... elements) {
		LispVal list = LispNil.INSTANCE;
		for (int i = elements.length - 1; i >= 0; i--) {
			list = new LispCons(elements[i], list);
		}
		return list;
	}

}
