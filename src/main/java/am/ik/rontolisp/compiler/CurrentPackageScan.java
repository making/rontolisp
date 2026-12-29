package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import am.ik.rontolisp.CurrentPackages;
import am.ik.rontolisp.ImplementationNames;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.SymbolPrintTable;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SymbolCensus;

/**
 * The packages a program can make current, read off what it gives {@code *package*}: the
 * printer's table ({@link PackageResolver#symbolPrintTable}) answers for those alone. A
 * literal value names its package. Every other way to give the variable a value -- a
 * computed one, a parameter, its name in quoted data ({@code progv}, {@code set}, a form
 * to evaluate) -- makes any package current: the scan knows a value and a reference, and
 * takes an occurrence that is neither for such a way.
 *
 * <p>
 * An evaluated form that gives the variable a value spells it: in the program's data, or
 * in the names {@link EvalReferences} quotes for the text the program holds and for the
 * forms it reads. So does an evaluated {@code in-package}, whose literal name is a
 * literal value ({@link #directives}). What a {@code compile} or a quoted evaluator reads
 * that pass does not count, so those make any package current too. It leaves out, on
 * purpose, what a spliced system reads and evaluates: that can make a package the program
 * defines current, and a built-in one is missed.
 *
 * <p>
 * {@code KEYWORD}, which no registry holds, is then current only in a program that holds
 * it as a value, or hands an operator its name where a computed name is looked up. Missed
 * is the one {@code symbol-package} answers or a computed string names; a standard symbol
 * prints bare there.
 */
public final class CurrentPackageScan {

	private static final String KEYWORD_VALUE = ":" + CurrentPackages.KEYWORD;

	/**
	 * The operators through which a program reaches a name the implementation chose, or
	 * one out of a code position: no quoted datum holds it. A condition, a class or a
	 * restart prints such names itself.
	 */
	private static final String[] ANSWERS_NAMES = { LispNames.HANDLER_CASE, LispNames.HANDLER_BIND,
			LispNames.IGNORE_ERRORS, LispNames.CELL_ERROR_NAME, LispNames.TYPE_ERROR_EXPECTED_TYPE,
			LispNames.COMPUTE_RESTARTS, LispNames.FIND_RESTART, LispNames.RESTART_NAME, LispNames.FIND_CLASS,
			LispNames.CLASS_OF, LispNames.CLASS_NAME, LispNames.SLOT_DEFINITION_NAME, LispNames.ARRAY_ELEMENT_TYPE,
			LispNames.UPGRADED_ARRAY_ELEMENT_TYPE, LispNames.UPGRADED_COMPLEX_PART_TYPE, LispNames.STREAM_ELEMENT_TYPE,
			LispNames.HASH_TABLE_TEST, LispNames.READTABLE_VAR, LispNames.COPY_READTABLE, LispNames.READ_DELIMITED_LIST,
			LispNames.READ_PRESERVING_WHITESPACE };

	/** What evaluates the forms it is handed. */
	private static final String[] EVALUATORS = { LispNames.EVAL, LispNames.LOAD };

	private CurrentPackageScan() {
	}

	/**
	 * The printer's accessibility table of a program that can print under a package other
	 * than {@code cl-user} ({@code .kb/pretty-printer.md}). Every other program keeps its
	 * raw symbol spellings.
	 * @param program the resolved top-level forms
	 * @param resolver the resolver holding the final registry
	 * @return the table, or null for a program that needs none
	 */
	public static @Nullable SymbolPrintTable symbolPrintTable(List<LispVal> program, PackageResolver resolver) {
		return LispMacroExpander.printsUnderAPackage(program) && LispMacroExpander.usesPrintControls(program)
				&& !LispMacroExpander.answersPrintBareP(program) ? symbolPrintTable(program, of(program), resolver)
						: null;
	}

	/**
	 * The printer's accessibility table of a program, whether or not it needs one.
	 * @param program the resolved top-level forms
	 * @param packages what the program can print under
	 * @param resolver the resolver holding the final registry
	 * @return the table
	 */
	static SymbolPrintTable symbolPrintTable(List<LispVal> program, CurrentPackages packages,
			PackageResolver resolver) {
		// The package current when a literal is read or interned says which symbol a name
		// of it is, so each comes with the packages the program has left for good by
		// then, where it is neither read nor printed.
		Map<String, Integer> held = HeldText.names(program);
		Map<String, Integer> leftAt = held.isEmpty() ? Map.of() : leftAt(program, packages);
		Map<String, Set<String>> names = new LinkedHashMap<>();
		held.forEach((name, place) -> names.put(name,
				leftAt.entrySet()
					.stream()
					.filter(left -> left.getValue() <= place)
					.map(Map.Entry::getKey)
					.collect(Collectors.toSet())));
		return resolver.symbolPrintTable(program, packages, names);
	}

	/**
	 * The packages the program leaves for good, each with the place of the top-level
	 * {@code in-package} that leaves it: nothing else can make the package current again.
	 */
	private static Map<String, Integer> leftAt(List<LispVal> program, CurrentPackages packages) {
		Map<String, Integer> left = new HashMap<>();
		if (packages.any()) {
			return left;
		}
		SymbolCensus census = SymbolCensus.of(program);
		List<LispVal> others = new ArrayList<>();
		String current = LispNames.CL_USER_PKG;
		BitSet naming = census.placesHolding(LispNames.PACKAGE_VAR, LispNames.IN_PACKAGE,
				LispNames.IN_PACKAGE_RUN_INTERNAL);
		for (int i = naming.nextSetBit(0); i >= 0; i = naming.nextSetBit(i + 1)) {
			String entered = LispMacroExpander.packageEntered(program.get(i));
			if (entered == null) {
				others.add(program.get(i));
			}
			else {
				left.put(current, i);
				left.remove(entered);
				current = entered;
			}
		}
		left.keySet().removeAll(new Values(SymbolCensus.apart(others)).named);
		// An evaluated form can enter any package the program defines, and a
		// with-standard-io-syntax is not yet the let of *package* it expands to.
		if (packages.evaluated()) {
			left.keySet().removeIf(pkg -> !PackageRegistry.isBuiltinPackageName(pkg));
		}
		if (census.holdsMember(LispNames.WITH_STANDARD_IO_SYNTAX)) {
			left.remove(LispNames.CL_USER_PKG);
		}
		return left;
	}

	/**
	 * Scans a program.
	 * @param program the resolved top-level forms
	 * @return what it can print under
	 */
	static CurrentPackages of(List<LispVal> program) {
		SymbolCensus census = SymbolCensus.of(program);
		Values values = new Values(census);
		List<LispVal> evaluating = census.formsHolding(0, EVALUATORS);
		values.any |= census.holdsMember(LispNames.COMPILE)
				|| evaluating.stream().anyMatch(CurrentPackageScan::quotesEvaluator);
		boolean looksUp = census.holds(LispNames.FIND_PACKAGE);
		if (values.any
				&& census.formsHolding(0, KEYWORD_VALUE).stream().anyMatch(form -> holdsKeyword(form, looksUp))) {
			values.named.add(CurrentPackages.KEYWORD);
		}
		return new CurrentPackages(values.named, values.any, !evaluating.isEmpty(),
				RuntimeNameProducers.anyNameResolvable(census::holds) || RuntimeNameProducers.anySymbolBuilder(census)
						|| census.holdsMember(ANSWERS_NAMES));
	}

	/**
	 * The {@code in-package} forms a program can evaluate out of a datum, for {@link #of}
	 * to find in its data: each over the name of its package, a string, and the operator
	 * alone where the datum spells it apart from a literal name, as what builds a form
	 * does.
	 * @param datum the datum
	 * @return the forms
	 */
	static List<LispVal> directives(LispVal datum) {
		List<LispVal> directives = new ArrayList<>();
		LispTrees.anyDatumNode(datum, node -> {
			if (node instanceof LispCons cell) {
				if (isInPackage(cell.car())) {
					String name = cell.cdr() instanceof LispCons arguments && arguments.cdr() instanceof LispNil
							? packageName(arguments.car()) : null;
					directives.add(name == null ? cell.car()
							: new LispCons(cell.car(), new LispCons(new LispString(name), LispNil.INSTANCE)));
				}
				if (isInPackage(cell.cdr())) {
					directives.add(cell.cdr());
				}
			}
			return false;
		});
		return directives;
	}

	private static @Nullable String packageName(LispVal designator) {
		return switch (designator) {
			case LispString string -> string.value();
			case LispSymbol symbol -> symbol.memberName();
			default -> null;
		};
	}

	private static boolean isInPackage(LispVal value) {
		return value instanceof LispSymbol symbol
				&& LispMacroExpander.spellsClName(symbol.name(), LispNames.IN_PACKAGE);
	}

	// Whether the form's data evaluates what it may read itself.
	private static boolean quotesEvaluator(LispVal form) {
		return LispTrees.anyCons(form,
				cell -> cell.car() instanceof LispSymbol head && LispNames.QUOTE.equals(head.name())
						&& LispTrees.anyDatumNode(cell.cdr(), node -> node instanceof LispSymbol symbol
								&& Stream.of(EVALUATORS).anyMatch(symbol.unqualifiedName()::equals)));
	}

	/**
	 * Whether a program gives {@code *package*} a package other than {@code cl-user}
	 * where it spells the variable.
	 * @param program the resolved top-level forms
	 * @return whether it does
	 */
	static boolean leavesClUser(List<LispVal> program) {
		Values values = new Values(SymbolCensus.apart(program));
		return values.any || values.named.stream().anyMatch(name -> !LispNames.CL_USER_PKG.equals(name));
	}

	// Whether a form holds the KEYWORD package, a folded (find-package :keyword), as a
	// value: not the one a name is interned in or looked up in, nor one compared with.
	// The
	// keyword itself is its name where the program looks a computed one up and an
	// operator
	// is given it. A clause of a cond answers it in symbol-package's own definition.
	private static boolean holdsKeyword(LispVal form, boolean looksUp) {
		String op = form instanceof LispCons call && call.car() instanceof LispSymbol head ? head.name() : null;
		boolean value = !(LispNames.INTERN.equals(op) || LispNames.FIND_SYMBOL.equals(op)
				|| LispNames.EQ_GENERAL.equals(op) || LispNames.EQL.equals(op));
		for (LispVal node = form; node instanceof LispCons cell; node = cell.cdr()) {
			LispVal part = cell.car();
			if (isKeywordPackage(part) ? value
					: isKeywordName(part) ? value && looksUp && op != null : holdsKeyword(part, looksUp)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isKeywordPackage(LispVal value) {
		return value instanceof LispCons quote && quote.car() instanceof LispSymbol op
				&& LispNames.QUOTE.equals(op.name()) && quote.cdr() instanceof LispCons datum
				&& isKeywordName(datum.car());
	}

	private static boolean isKeywordName(LispVal value) {
		return value instanceof LispSymbol symbol && KEYWORD_VALUE.equals(symbol.name());
	}

	private static boolean isVariable(LispVal value) {
		return value instanceof LispSymbol symbol && LispNames.PACKAGE_VAR.equals(symbol.name());
	}

	/** What {@code *package*} is given, form by form. */
	private static final class Values implements CallSiteWalk.Rewriter {

		private final Set<String> named = new TreeSet<>();

		private boolean any;

		/** The occurrences seen to be a value given, a reference or a declaration. */
		private int known;

		private Values(SymbolCensus census) {
			for (LispVal form : census.formsHolding(0, LispNames.PACKAGE_VAR)) {
				// The value an evaluated in-package gives is the one the form names.
				if (!LispMacroExpander.isDefunOf(form, LispNames.IN_PACKAGE_RUN_INTERNAL)) {
					scan(form);
				}
			}
			if (census.holds(LispNames.IN_PACKAGE_RUN_INTERNAL)) {
				for (LispVal form : census.formsHolding(0, LispNames.IN_PACKAGE)) {
					if (!ImplementationNames.isInternalDefun(form)) {
						directives(form).forEach(this::enter);
					}
				}
			}
		}

		private void enter(LispVal directive) {
			if (directive instanceof LispCons form && form.cdr() instanceof LispCons arguments
					&& arguments.car() instanceof LispString name) {
				this.named.add(PackageRegistry.canonicalBuiltinName(name.value()));
			}
			else {
				this.any = true;
			}
		}

		private void scan(LispVal form) {
			this.known = 0;
			CallSiteWalk.walk(form, this);
			this.any |= occurrences(form) > this.known;
		}

		@Override
		public void variable(LispSymbol symbol) {
			if (isVariable(symbol)) {
				this.known++;
			}
		}

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			List<LispVal> parts = form.toList();
			switch (head.name()) {
				case LispNames.LET, LispNames.LET_STAR, LispNames.PROG, LispNames.PROG_STAR -> {
					// The walk sees the value's own references, not the name it binds.
					if (parts.size() > 1 && parts.get(1) instanceof LispCons bindings && bindings.isProperList()) {
						for (LispVal binding : bindings.toList()) {
							if (binding instanceof LispCons pair && isVariable(pair.car())
									&& pair.cdr() instanceof LispCons value) {
								this.known++;
								give(value.car());
							}
						}
					}
				}
				case LispNames.SETQ, LispNames.SETF, LispNames.PSETQ, LispNames.PSETF -> {
					// The walk takes a place for a reference, here and below.
					for (int i = 1; i + 1 < parts.size(); i += 2) {
						if (isVariable(parts.get(i))) {
							give(parts.get(i + 1));
						}
						else if (parts.get(i) instanceof LispCons place && place.car() instanceof LispSymbol accessor
								&& (LispNames.VALUES.equals(accessor.name())
										|| LispNames.THE.equals(accessor.name()))) {
							this.any |= occurrences(place) > 0;
						}
					}
				}
				case LispNames.PUSH, LispNames.PUSHNEW -> this.any |= parts.size() > 2 && isVariable(parts.get(2));
				case LispNames.DEFVAR, LispNames.DEFPARAMETER ->
					this.any |= parts.size() > 1 && isVariable(parts.get(1));
				case LispNames.SYMBOL_MACROLET -> this.any |= parts.size() > 1 && occurrences(parts.get(1)) > 0;
				case LispNames.LOOP, LispNames.POP, LispNames.INCF, LispNames.DECF, LispNames.REMF, LispNames.ROTATEF,
						LispNames.SHIFTF, LispNames.DEFINE_SYMBOL_MACRO ->
					this.any |= parts.stream().anyMatch(CurrentPackageScan::isVariable);
				case LispNames.DECLARE, LispNames.DECLAIM, LispNames.DEFMACRO, LispNames.DEFINE_COMPILER_MACRO -> {
					// Nothing of it runs in the compiled program.
					this.known += occurrences(form);
					return form;
				}
				default -> {
				}
			}
			return null;
		}

		// A value given: a package value is its name as a keyword, quoted where a literal
		// find-package folded.
		private void give(LispVal value) {
			if (value instanceof LispSymbol symbol && symbol.isKeyword()) {
				this.named.add(symbol.name().substring(1));
			}
			else if (value instanceof LispCons form && form.car() instanceof LispSymbol op
					&& form.cdr() instanceof LispCons rest) {
				switch (op.name()) {
					case LispNames.QUOTE, LispNames.LOAD_TIME_VALUE -> give(rest.car());
					case LispNames.IF, LispNames.OR -> {
						LispVal arms = LispNames.IF.equals(op.name()) ? rest.cdr() : rest;
						for (LispVal arm = arms; arm instanceof LispCons cell; arm = cell.cdr()) {
							give(cell.car());
						}
					}
					// An in-package below the top level signals where there is none.
					case LispNames.PACKAGE_ERROR_INTERNAL -> {
					}
					default -> this.any = true;
				}
			}
			else if (!isVariable(value)) {
				this.any = true;
			}
		}

		private static int occurrences(LispVal form) {
			int found = 0;
			LispVal node = form;
			while (node instanceof LispCons cell) {
				found += occurrences(cell.car());
				node = cell.cdr();
			}
			return isVariable(node) ? found + 1 : found;
		}

	}

}
