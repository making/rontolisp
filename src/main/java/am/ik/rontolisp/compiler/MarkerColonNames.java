package am.ik.rontolisp.compiler;

import java.util.List;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;

/**
 * Whether a program can hold a keyword or uninterned symbol whose NAME starts with a
 * colon ({@code :|:x|} spelled {@code ::x}, {@code #:|:x|} spelled {@code #::x}): the
 * gate of the compiled princ arm that keeps that colon, where the general member scan
 * ("after the first colon, and a second one right behind it") would take it for a package
 * qualifier's second colon. Such a name comes from a literal, a run-time read, or an
 * operator that names a symbol by a string; every other program's printer stays as it
 * was.
 */
public final class MarkerColonNames {

	/** The operators that make a symbol from a computed name. */
	private static final Set<String> NAMING_OPERATORS = Set.of(LispNames.READ, LispNames.READ_FROM_STRING,
			LispNames.LOAD, LispNames.MAKE_SYMBOL, LispNames.COPY_SYMBOL, LispNames.GENSYM, LispNames.INTERN);

	private MarkerColonNames() {
	}

	/**
	 * Whether the program may hold such a symbol at run time.
	 * @param program the program, after the compile-path front end
	 * @return whether the princ arm is needed
	 */
	public static boolean mayHold(List<LispVal> program) {
		for (LispVal form : program) {
			if (mayHold(form)) {
				return true;
			}
		}
		return false;
	}

	private static boolean mayHold(LispVal form) {
		while (form instanceof LispCons cons) {
			if (mayHold(cons.car())) {
				return true;
			}
			form = cons.cdr();
		}
		if (form instanceof LispSymbol sym) {
			String name = sym.name();
			return NAMING_OPERATORS.contains(name) || name.startsWith("::") || name.startsWith("#::");
		}
		return false;
	}

}
