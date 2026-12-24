package am.ik.rontolisp.eval;

import java.util.List;
import java.util.Locale;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.macro.SymbolCensus;

/**
 * Whether a program references a bundled package, which splices the library that defines
 * it: a symbol qualified by the package anywhere, or one of its exported names bare while
 * {@code (in-package pkg)} is in effect.
 */
final class PackageReferences {

	private PackageReferences() {
	}

	/**
	 * Whether the program references the package.
	 * @param program the top-level forms
	 * @param pkg the canonical package name
	 * @param exported the package's exported names, upper-case
	 * @return whether it does
	 */
	static boolean any(List<LispVal> program, String pkg, List<String> exported) {
		SymbolCensus census = SymbolCensus.of(program);
		if (census.holdsPackage(pkg)) {
			return true;
		}
		if (!census.holdsMember(LispNames.IN_PACKAGE)) {
			return false;
		}
		String current = LispNames.CL_USER_PKG;
		for (LispVal form : program) {
			current = packageAfter(form, current);
			if (pkg.equals(current) && namesBare(form, exported)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the program may reference one of the packages, where the reference depends
	 * on more than {@link #any} asks: a program that may not qualifies no symbol by one
	 * of them, is read in no other package than its first and has no package use another.
	 * @param program the top-level forms
	 * @param pkgs the canonical package names
	 * @return whether it may
	 */
	static boolean possible(List<LispVal> program, String... pkgs) {
		SymbolCensus census = SymbolCensus.of(program);
		for (String pkg : pkgs) {
			if (census.holdsPackage(pkg)) {
				return true;
			}
		}
		return census.holdsMember(LispNames.IN_PACKAGE, LispNames.DEFPACKAGE, LispNames.USE_PACKAGE);
	}

	private static String packageAfter(LispVal form, String current) {
		if (!(form instanceof LispCons cons && cons.car() instanceof LispSymbol op
				&& LispNames.IN_PACKAGE.equals(op.unqualifiedName()) && cons.cdr() instanceof LispCons argument)) {
			return current;
		}
		return PackageRegistry.canonicalBuiltinName(switch (argument.car()) {
			case LispSymbol sym -> sym.isKeyword() ? sym.name().substring(1) : sym.name();
			case LispString str -> str.value();
			default -> current;
		});
	}

	private static boolean namesBare(LispVal form, List<String> exported) {
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (namesBare(cons.car(), exported)) {
				return true;
			}
			rest = cons.cdr();
		}
		return rest instanceof LispSymbol sym && exported.contains(sym.name().toUpperCase(Locale.ROOT));
	}

}
