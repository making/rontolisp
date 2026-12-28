package am.ik.rontolisp;

import java.util.Locale;
import java.util.Set;

/**
 * What a compiled program can print its symbols under, and whether it can print a name it
 * does not spell: what {@link PackageResolver#symbolPrintTable} answers for.
 *
 * @param named the upcased names of the packages the program makes current by a literal
 * value, and {@link #KEYWORD} where it holds that package as a value beside a computed
 * one made current. {@code cl-user} is current when a program starts, named or not
 * @param any whether a computed value can make any other package current
 * @param evaluated whether a form the program evaluates can make any other package it
 * defines current, though no built-in one
 * @param unspelledNames whether the printer can meet a name no quoted datum of the
 * program spells
 */
public record CurrentPackages(Set<String> named, boolean any, boolean evaluated, boolean unspelledNames) {

	/** The upcased name of the package no registry holds. */
	public static final String KEYWORD = "KEYWORD";

	/**
	 * Whether the program can make a package current.
	 * @param name the package's canonical name
	 * @return whether it can
	 */
	boolean canBe(String name) {
		String key = name.toUpperCase(Locale.ROOT);
		return this.any || this.evaluated && !PackageRegistry.isBuiltinPackageName(name) || this.named.contains(key)
				|| LispNames.CL_USER_PKG.equals(key);
	}

	/**
	 * Whether no package but {@code cl-user} is ever current.
	 * @return whether the program stays in it
	 */
	public boolean clUserAlone() {
		return !this.any && !this.evaluated && this.named.stream().allMatch(LispNames.CL_USER_PKG::equals);
	}

}
