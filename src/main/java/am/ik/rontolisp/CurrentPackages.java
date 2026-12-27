package am.ik.rontolisp;

import java.util.Set;

/**
 * What a compiled program can print its symbols under, and whether it can print a name it
 * does not spell: what {@link PackageResolver#symbolPrintTable} answers for.
 *
 * @param named the upcased names of the packages the program makes current by a literal
 * value, and {@link #KEYWORD} where it holds that package as a value beside a computed
 * one made current. {@code cl-user} is current when a program starts, named or not
 * @param any whether a computed value can make any other package current
 * @param unspelledNames whether the printer can meet a name no quoted datum of the
 * program spells
 */
public record CurrentPackages(Set<String> named, boolean any, boolean unspelledNames) {

	/** The upcased name of the package no registry holds. */
	public static final String KEYWORD = "KEYWORD";

	/**
	 * Whether no package but {@code cl-user} is ever current.
	 * @return whether the program stays in it
	 */
	public boolean clUserAlone() {
		return !this.any && this.named.stream().allMatch(LispNames.CL_USER_PKG::equals);
	}

}
