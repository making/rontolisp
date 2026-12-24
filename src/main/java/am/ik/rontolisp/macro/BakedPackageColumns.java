package am.ik.rontolisp.macro;

import java.util.HashSet;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * The accessible and the external symbols a compiled program reads of its
 * {@code %baked-packages%} table, by row. A package walk is a call of
 * {@code %do-symbols-list}, which unpacks one column of one row: a walk that names its
 * package reads that column alone, and only one whose package the run decides may read
 * any row's.
 */
final class BakedPackageColumns {

	private final BakedSymbolAccess access;

	/** The rows whose accessible symbols a walk names. */
	private final Set<String> accessible = new HashSet<>();

	/** The rows whose external symbols a walk names. */
	private final Set<String> externals = new HashSet<>();

	private boolean everyAccessible;

	private boolean everyExternals;

	/**
	 * Creates the columns of a program without walks.
	 * @param access the registry's view of the packages
	 * @param everyAccessible whether a definition reads any package's accessible symbols
	 * @param everyExternals whether a definition reads any package's external symbols
	 */
	BakedPackageColumns(BakedSymbolAccess access, boolean everyAccessible, boolean everyExternals) {
		this.access = access;
		this.everyAccessible = everyAccessible;
		this.everyExternals = everyExternals;
	}

	/**
	 * Adds what a walk reads. One that may read any row's accessible symbols takes every
	 * row's externals along, which tell a lookup what is external.
	 * @param designator the literal package designator, or null where the walk names none
	 * @param externalsOnly whether it lists the external symbols
	 */
	void walk(@Nullable String designator, boolean externalsOnly) {
		if (designator == null || this.access.runDecides(designator)) {
			this.everyExternals = true;
			this.everyAccessible |= !externalsOnly;
			return;
		}
		// No row for a name no package has: the walk signals it.
		String row = this.access.rowName(designator);
		if (row != null) {
			(externalsOnly ? this.externals : this.accessible).add(row);
		}
	}

	/**
	 * Whether every row holds both.
	 * @return whether a lookup may read any package's symbols there
	 */
	boolean every() {
		return this.everyAccessible && this.everyExternals;
	}

	/**
	 * Whether a row must hold the accessible symbols.
	 * @param row the upcased package name
	 * @return whether the program reads them
	 */
	boolean accessible(String row) {
		return this.everyAccessible || this.accessible.contains(row);
	}

	/**
	 * Whether a row must hold the external symbols.
	 * @param row the upcased package name
	 * @return whether the program reads them
	 */
	boolean externals(String row) {
		return this.everyExternals || this.externals.contains(row);
	}

}
