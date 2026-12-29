package am.ik.rontolisp.macro;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageResolver;
import org.jspecify.annotations.Nullable;

/**
 * The read/compile-time registry's answer to "which symbol does this package make
 * accessible under this name", as the compiled backends' {@code find-symbol} /
 * {@code intern} lowerings consult it: folded at compile time for a literal name and
 * package designator, read from the {@code %baked-access%} rows at run time otherwise
 * ({@link LispMacroExpander#injectBakedAccess}). Built once per compile from the
 * resolver's final registry.
 */
public final class BakedSymbolAccess {

	/** No registry: every lowering keeps the spelling build. */
	public static final BakedSymbolAccess NONE = new BakedSymbolAccess(null);

	private final @Nullable PackageResolver resolver;

	/** The rows, without and with the standard names, each computed on first use. */
	private final Map<Boolean, Map<String, PackageResolver.AccessRow>> rows = new java.util.HashMap<>();

	/** The row names {@link LispMacroExpander#injectBakedAccess} put in the program. */
	private Set<String> served = Set.of();

	/** The rows {@link LispMacroExpander#injectBakedAccess} put in, or null before it. */
	private @Nullable Map<String, PackageResolver.AccessRow> servedRows;

	/** The served rows of the packages known whole. */
	private Set<String> whole = Set.of();

	/** Whether a miss in a row known whole answers its table ({@link #answersTables}). */
	private boolean answersTables;

	/**
	 * Whether {@code %symbol-cell} answers both values of a call ({@link #answersCells}).
	 */
	private boolean answersCells;

	/** The spellings the program's sites intern by a literal name ({@link #interned}). */
	private Set<String> interned = Set.of();

	/** The packages {@link #readsReExportsOf} says. */
	private Set<String> reExporters = Set.of();

	/** What {@link #readsAs} says. */
	private List<ReExport> reExports = List.of();

	/** The seeded packages whose internal name a string of the program spells. */
	private Set<String> internalNames = Set.of();

	/** Whether the compile is one of several linked at run time ({@link #linked}). */
	private boolean linked;

	private BakedSymbolAccess(@Nullable PackageResolver resolver) {
		this.resolver = resolver;
	}

	/**
	 * The access view of a resolver that has resolved the whole program.
	 * @param resolver the resolver holding the final registry
	 * @return the access view
	 */
	public static BakedSymbolAccess of(PackageResolver resolver) {
		return new BakedSymbolAccess(resolver);
	}

	/**
	 * Says the program is one class of several linked at run time (a JVM host or a
	 * fragment of it): no package is known whole there, since each class read a part of
	 * what the packages hold, and the lookups the classes share keep one shape.
	 * @return this view
	 */
	public BakedSymbolAccess linked() {
		this.linked = true;
		return this;
	}

	/**
	 * What {@code (find-symbol name pkg)} answers on the registry, or null.
	 * @param pkg the literal package designator
	 * @param name the literal name
	 * @return the accessible symbol and its status, or null
	 */
	PackageResolver.@Nullable Accessible answer(String pkg, String name) {
		return this.resolver == null ? null : this.resolver.bakedAccessible(pkg, name);
	}

	/**
	 * The row name of a literal package designator ({@code (string (find-package pkg))}),
	 * or null when no package answers to it.
	 * @param pkg the literal package designator
	 * @return the canonical name, or null
	 */
	@Nullable String rowName(String pkg) {
		return this.resolver == null ? null : this.resolver.findGlobalPackageName(pkg);
	}

	/**
	 * The row name of a literal package designator naming a package the program defines
	 * (not one the registry seeds), whose name nothing answers is the INTERNAL symbol
	 * {@code PKG::NAME} -- exact for a literal name, which the registry answers at
	 * compile time -- or null.
	 * @param pkg the literal package designator
	 * @return the canonical name, or null
	 */
	@Nullable String programPackage(String pkg) {
		String canonical = this.resolver == null ? null : this.resolver.findGlobalPackageName(pkg);
		return canonical == null || am.ik.rontolisp.PackageRegistry.isBuiltinPackageName(canonical) ? null : canonical;
	}

	/**
	 * {@link #programPackage} for a COMPUTED name, which the run time answers: only when
	 * the package's row travels or the package answers no name itself (an export, an
	 * import, a use), so a name the build spells {@code PKG::NAME} is one it does not
	 * export. A row a site the scan missed left behind keeps the external build.
	 * @param pkg the literal package designator
	 * @return the canonical name, or null
	 */
	@Nullable String internalBuild(String pkg) {
		String row = programPackage(pkg);
		Map<String, PackageResolver.AccessRow> all = this.servedRows != null ? this.servedRows : rows(false);
		return row == null || this.served.contains(row) || !answersItself(all.get(row)) ? row : null;
	}

	/**
	 * Whether what a literal package designator names is known only when the program
	 * runs: the program can make, delete or rename packages, a package has a nickname of
	 * that name for itself, or classes linked later bring packages of their own.
	 * @param pkg the literal package designator
	 * @return whether the registry's answer may not be the run's
	 */
	boolean runDecides(String pkg) {
		return this.linked || this.resolver == null || this.resolver.runtimePackagesMutable()
				|| this.resolver.mayBeLocalNickname(pkg);
	}

	/**
	 * What the baked package table says of every package.
	 * @return the packages, in the order of their rows
	 */
	List<PackageResolver.BakedPackage> packages() {
		return this.resolver == null ? List.of() : this.resolver.runtimeBakedPackages();
	}

	/**
	 * The packages the program defined.
	 * @return the upcased names, sorted
	 */
	List<String> programPackageNames() {
		return this.resolver == null ? List.of() : this.resolver.programPackageNames();
	}

	/** Whether a row answers any name itself (not only a used package's exports). */
	static boolean answersItself(PackageResolver.@Nullable AccessRow row) {
		return row != null && (!row.present().isEmpty() || !row.uses().isEmpty());
	}

	/**
	 * Every package designator mapped to the upcased canonical name of the package it
	 * names.
	 * @return the designator table
	 */
	Map<String, String> designators() {
		return this.resolver == null ? Map.of() : this.resolver.runtimePackageTable();
	}

	/**
	 * Every package's row, computed on first use.
	 * @param standardNames whether the runtime answers the standard names through a use
	 * of {@code cl} ({@link PackageResolver#bakedAccessRows})
	 * @return the rows by upcased package name
	 */
	synchronized Map<String, PackageResolver.AccessRow> rows(boolean standardNames) {
		PackageResolver registry = this.resolver;
		return this.rows.computeIfAbsent(standardNames,
				standard -> registry == null ? Map.of() : registry.bakedAccessRows(standard));
	}

	/**
	 * Every package's row where the packages known whole have one that holds everything
	 * they have
	 * ({@link PackageResolver#bakedAccessRows(boolean, PackageResolver.WholeRows, Set, Predicate)}).
	 * @param standardNames whether the runtime answers the standard names through a use
	 * of {@code cl}
	 * @param wholeRows what the row of a package known whole holds
	 * @param ownSpellings canonical spellings of symbols the program makes without
	 * reading them
	 * @param asked whether a site asks the package of a row whether it has a symbol
	 * @return the rows by upcased package name
	 */
	synchronized Map<String, PackageResolver.AccessRow> rows(boolean standardNames, PackageResolver.WholeRows wholeRows,
			Set<String> ownSpellings, Predicate<String> asked) {
		return this.resolver == null ? Map.of()
				: this.resolver.bakedAccessRows(standardNames, wholeRows, ownSpellings, asked);
	}

	/**
	 * Whether the names the program read reached the resolver, so that some package may
	 * be known whole.
	 * @return whether a row may hold everything its package has
	 */
	boolean knowsWhatWasRead() {
		return !this.linked && this.resolver != null && this.resolver.knowsWhatWasRead();
	}

	/**
	 * Whether a literal package designator names a package known whole
	 * ({@link PackageResolver#knowsEveryMember}).
	 * @param pkg the literal package designator
	 * @return whether a name the registry does not answer is one the package lacks
	 */
	boolean knowsEveryMember(String pkg) {
		PackageResolver registry = this.resolver;
		String canonical = registry == null ? null : registry.findGlobalPackageName(pkg);
		return !this.linked && registry != null && canonical != null && registry.knowsEveryMember(canonical);
	}

	/**
	 * Whether the program carries the row of a package known whole: a lookup in it
	 * answers nil for a name the row does not hold, and an intern adds the name to it.
	 * @param rowName the upcased package name
	 * @return whether the row was injected as the whole of its package
	 */
	boolean whole(String rowName) {
		return this.whole.contains(rowName);
	}

	/**
	 * Whether the program's {@code %baked-access} answers a miss in a row known whole
	 * with the row's table: every reader tells a hit by {@code consp}, and
	 * {@code %symbol-cell} takes a third argument, true for a {@code find-symbol}.
	 * @return whether some served row is the whole of its package
	 */
	boolean answersTables() {
		return this.answersTables;
	}

	/**
	 * Whether the program's {@code %symbol-cell} is the whole answer of a
	 * {@code find-symbol} / {@code intern} with a computed package designator. Where the
	 * program can make packages when it runs, a member table is asked first.
	 * @return whether such a call is one {@code %symbol-cell}
	 */
	public boolean answersCells() {
		return this.answersCells;
	}

	/**
	 * Whether the program carries {@code cl-user}'s row as the whole of the package: a
	 * {@code find-symbol} there answers nil for a name the row does not hold, and a
	 * one-argument {@code intern} adds the name it interns.
	 * @return whether {@code cl-user} is known whole
	 */
	public boolean clUserWhole() {
		return this.whole.contains(CL_USER_ROW);
	}

	/** The name of {@code cl-user}'s row. */
	static final String CL_USER_ROW = am.ik.rontolisp.LispNames.CL_USER_PKG.toUpperCase(java.util.Locale.ROOT);

	/**
	 * Whether a literal package designator names a package that reaches the standard
	 * names through a use of {@code cl}.
	 * @param pkg the literal package designator
	 * @return whether the package uses {@code cl}
	 */
	boolean usesCl(String pkg) {
		return this.resolver != null && this.resolver.usesCl(pkg);
	}

	/**
	 * Whether the program carries the row of a package, so a lookup in it with a computed
	 * name goes through {@code %baked-access}.
	 * @param rowName the upcased package name
	 * @return whether the row was injected
	 */
	boolean serves(String rowName) {
		return this.served.contains(rowName);
	}

	/**
	 * The packages {@link PackageResolver#reExportersNamed} answers for the program.
	 * @param program the resolved top-level forms
	 * @return the canonical names, sorted
	 */
	Set<String> reExportersNamed(List<LispVal> program) {
		return this.resolver == null ? Set.of() : this.resolver.reExportersNamed(program);
	}

	/**
	 * The seeded packages whose internal name a string of the program spells
	 * ({@link PackageResolver#internalNamePackages}).
	 * @param program the resolved top-level forms
	 * @return the canonical names, sorted
	 */
	Set<String> internalNamePackages(List<LispVal> program) {
		return this.resolver == null ? Set.of() : this.resolver.internalNamePackages(program);
	}

	/**
	 * The built-in packages a token of some string of the program qualifies
	 * ({@link PackageResolver#stringNamedPackages}).
	 * @param program the resolved top-level forms
	 * @return the canonical names, sorted
	 */
	Set<String> stringNamedPackages(List<LispVal> program) {
		return this.resolver == null ? Set.of() : this.resolver.stringNamedPackages(program);
	}

	/**
	 * Notes the seeded packages whose internal name a string of the program spells.
	 * @param packages names of {@link #internalNamePackages}
	 */
	void readsInternalNamesOf(Set<String> packages) {
		this.internalNames = packages;
	}

	/**
	 * The seeded packages of {@link #readsInternalNamesOf}.
	 * @return the canonical names
	 */
	Set<String> internalNames() {
		return this.internalNames;
	}

	/**
	 * Says the program's reader looks a token's name up in the package its qualifier
	 * names, and may meet one of these: each then has a row, of the symbols it passes on
	 * that the program holds.
	 * @param packages names of {@link #reExportersNamed}
	 */
	void readsReExportsOf(Set<String> packages) {
		this.reExporters = packages;
	}

	/**
	 * The packages of {@link #readsReExportsOf}.
	 * @return the canonical names
	 */
	Set<String> reExporters() {
		return this.reExporters;
	}

	/**
	 * A symbol a package the registry seeds passes on from another:
	 * {@code uiop/os:getenv}, which {@code uiop:getenv} is.
	 *
	 * @param qualifier a name of the package that passes it on, or a nickname
	 * @param member the symbol's name there
	 * @param symbol its canonical spelling
	 */
	public record ReExport(String qualifier, String member, String symbol) {
	}

	/**
	 * Says what the program's reader, which looks no package up, answers for a token of
	 * another spelling.
	 * @param reExports the symbols, those of a qualifier behind each other
	 */
	void readsAs(List<ReExport> reExports) {
		this.reExports = reExports;
	}

	/**
	 * The symbols of {@link #readsAs}, for the emitted readers.
	 * @return the symbols, those of a qualifier behind each other
	 */
	public List<ReExport> reExports() {
		return this.reExports;
	}

	/**
	 * Notes the spellings the program's sites intern by a literal name.
	 * @param spellings the {@code PKG::NAME} spellings
	 */
	void interned(Set<String> spellings) {
		this.interned = Set.copyOf(spellings);
	}

	/**
	 * Whether a literal name is one a package the registry seeds lacks: what the program
	 * read reached the resolver, nothing answers there, and no site interns the name.
	 * @param pkg the literal package designator
	 * @param name the literal name
	 * @return whether a {@code find-symbol} answers nil
	 */
	boolean seededLacks(String pkg, String name) {
		String row = rowName(pkg);
		return row != null && knowsWhatWasRead() && am.ik.rontolisp.PackageRegistry.isBuiltinPackageName(row)
				&& answer(pkg, name) == null && !this.interned.contains(row + "::" + name);
	}

	void served(Set<String> rowNames, Map<String, PackageResolver.AccessRow> rows, boolean answersTables,
			boolean symbolCell) {
		this.served = Set.copyOf(rowNames);
		this.answersTables = answersTables;
		this.answersCells = symbolCell && this.resolver != null && !this.resolver.runtimePackagesMutable();
		this.servedRows = rows;
		Set<String> known = new java.util.TreeSet<>();
		for (String name : rowNames) {
			PackageResolver.AccessRow row = rows.get(name);
			if (row != null && row.whole()) {
				known.add(name);
			}
		}
		this.whole = known;
	}

}
