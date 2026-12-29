package am.ik.rontolisp.compiler;

import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.SequencedMap;
import java.util.Set;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.UiopExports;
import am.ik.rontolisp.macro.EvalMacroRows;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SymbolCensus;

/**
 * The string literals a program makes symbols of: a text it reads forms out of, and the
 * name an {@code intern} or a {@code find-symbol} is given.
 */
final class HeldText {

	/** {@code uiop}'s {@code load}: a string it is handed names a file. */
	static final String UIOP_LOAD = "LOAD*";

	/**
	 * The functions of {@code uiop} that evaluate a form or the forms of a text they are
	 * handed.
	 */
	static final Set<String> UIOP_EVALUATORS = Set.of(LispNames.EVAL_INPUT, "EVAL-THUNK", "STANDARD-EVAL-THUNK",
			"LOAD-FROM-STRING", UIOP_LOAD);

	/**
	 * Those that evaluate a designator which is a lambda expression, or the text of one.
	 */
	static final Set<String> UIOP_CALLERS = Set.of("ENSURE-FUNCTION", "CALL-FUNCTION", "CALL-FUNCTIONS");

	/** What {@link #names} looks for a literal behind. */
	private static final String[] TAKES_TEXT = Stream
		.of(Set.of(LispNames.READ_FROM_STRING, LispNames.INTERN, LispNames.FIND_SYMBOL), UIOP_EVALUATORS, UIOP_CALLERS)
		.flatMap(Set::stream)
		.toArray(String[]::new);

	private HeldText() {
	}

	/**
	 * Whether a function of {@code uiop}'s evaluates the forms of a string it is handed,
	 * which is no file's name then and no function's.
	 * @param function the function's name in its package
	 * @param handed the string
	 * @return whether it does
	 */
	static boolean evaluates(String function, LispString handed) {
		return UIOP_EVALUATORS.contains(function) && !UIOP_LOAD.equals(function)
				|| UIOP_CALLERS.contains(function) && handed.value().indexOf('(') >= 0;
	}

	/**
	 * The names the literals spell: those of the symbols in a text, and the one that is
	 * interned or looked up, qualified by the literal package it is given. A call in
	 * quoted data counts as one in code.
	 * @param program the resolved top-level forms
	 * @return the names, as read in no package, each with the place of the first form
	 * that holds it
	 */
	static SequencedMap<String, Integer> names(List<LispVal> program) {
		SequencedMap<String, Integer> names = new LinkedHashMap<>();
		BitSet holding = SymbolCensus.of(program).placesHolding(TAKES_TEXT);
		for (int i = holding.nextSetBit(0); i >= 0; i = holding.nextSetBit(i + 1)) {
			int place = i;
			LispTrees.anyCons(program.get(i), call -> {
				if (call.car() instanceof LispSymbol operator && call.cdr() instanceof LispCons arguments
						&& arguments.car() instanceof LispString literal) {
					if (LispNames.INTERN.equals(operator.name()) || LispNames.FIND_SYMBOL.equals(operator.name())) {
						String name = lookedUp(literal.value(), arguments.cdr());
						if (name != null) {
							names.putIfAbsent(name, place);
						}
					}
					else if (reads(operator, literal)) {
						EvalMacroRows.heldForms(literal.value()).forEach(form -> LispTrees.anyDatumNode(form, node -> {
							if (node instanceof LispSymbol symbol) {
								names.putIfAbsent(symbol.name(), place);
							}
							return false;
						}));
					}
				}
				return false;
			});
		}
		return names;
	}

	private static boolean reads(LispSymbol operator, LispString handed) {
		PackageRegistry.QualifiedName name = operator.qualifiedName();
		return name == null ? LispNames.READ_FROM_STRING.equals(operator.name())
				: UiopExports.isUiopFamily(name.pkg()) && evaluates(name.member(), handed);
	}

	// Null where the package is computed; the current one is none.
	private static @Nullable String lookedUp(String name, LispVal arguments) {
		if (!(arguments instanceof LispCons rest)
				|| rest.car() instanceof LispSymbol variable && LispNames.PACKAGE_VAR.equals(variable.name())) {
			return name;
		}
		String pkg = LispMacroExpander.literalStringDesignator(rest.car());
		return pkg == null ? null : PackageRegistry.qualifyInternal(pkg, name);
	}

}
