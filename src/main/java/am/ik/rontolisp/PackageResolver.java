package am.ik.rontolisp;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

/**
 * Resolves package-qualified and unqualified symbols against a {@link PackageRegistry}
 * and enforces the package discipline, as a read/compile-time pass that runs before the
 * evaluator and the compilers. It tracks the current package (driven by
 * {@code in-package} directives) and rewrites each top-level form into a canonical shape:
 *
 * <ul>
 * <li>{@code cl} standard symbols and {@code cl-user} user symbols become bare names (so
 * the existing evaluator/compilers handle them unchanged);</li>
 * <li>symbols of non-default packages become qualified names: {@code pkg:name} for an
 * external symbol (e.g. {@code rontolisp:version}), {@code pkg::name} for an internal one
 * (e.g. {@code rontolisp::%json-parse}), so the canonical form re-resolves to
 * itself;</li>
 * <li>{@code *package*} stays the bare {@code cl} variable it is: its value is READ AT
 * RUN TIME on every backend, as Common Lisp's dynamic {@code *package*} is (the runtime
 * value is the package keyword {@code find-package} answers);</li>
 * <li>{@code (in-package P)} is consumed and replaced by the runtime assignment
 * {@code (setq *package* :P)}, which keeps the run-time value in step with the
 * resolution-time state this pass tracks;</li>
 * <li>{@code (defpackage NAME (:use ...) (:export ...))} registers a new package and is
 * likewise consumed and replaced by a quoted package symbol.</li>
 * </ul>
 *
 * Mirroring Common Lisp, a single-colon qualifier only reaches external (exported)
 * symbols; internal symbols require the double colon. The other hard error is an
 * unqualified {@code cl} symbol used in a package that does not use {@code cl} (such as
 * {@code rontolisp}). The instance keeps the current-package state across calls, so a
 * REPL session keeps {@code in-package} in effect across inputs.
 *
 * <p>
 * A thread may hold a current package of its own ({@link #bindThreadPackage}): an
 * editor's request names the package it reads and runs in, and two requests run at once
 * in two packages; a {@code make-thread} body, an async body and a served request start
 * from the package of what spawned them. The thread reading the program shares the one
 * state. The instance is a monitor: a resolution walk keeps transient state in fields, so
 * two threads resolving at once take turns.
 */
public final class PackageResolver {

	private final PackageRegistry registry;

	private volatile String currentPackage = LispNames.CL_USER_PKG;

	/**
	 * The stack of packages saved by a {@code %push-package} marker (and around a runtime
	 * {@code load}), restored by the matching {@code %pop-package}, and by the
	 * interpreter around a program's own binding of {@code *package*}. Keeps a loaded
	 * file's internal {@code in-package} from leaking past the load, mirroring Common
	 * Lisp binding {@code *package*} for the duration of {@code load} (see
	 * {@link #pushPackage}).
	 */
	private final Deque<String> packageStack = new ArrayDeque<>();

	/**
	 * The current package and saved-package stack of a thread {@link #bindThreadPackage}
	 * bound, which every read and write of the state on that thread goes to.
	 */
	private static final class ThreadPackage {

		String current;

		final Deque<String> stack = new ArrayDeque<>();

		ThreadPackage(String current) {
			this.current = current;
		}

	}

	private final ThreadLocal<@Nullable ThreadPackage> threadPackage = new ThreadLocal<>();

	/** How many bindings are live on any thread: zero keeps the reads off the local. */
	private final java.util.concurrent.atomic.AtomicInteger threadBindings = new java.util.concurrent.atomic.AtomicInteger();

	/**
	 * Whether resolution is inside a {@code defmacro}/{@code macrolet} definition, where
	 * quoted data comes from backquote templates and its symbols are resolved against the
	 * defining package (see {@link #resolveCons}).
	 */
	private boolean inMacroDefinition = false;

	/**
	 * Whether resolution is inside the options of a {@code wasm-export}/
	 * {@code wasm-import} directive, whose quoted values are HOST-facing data (an export
	 * field name, a WIT type) rather than package-scoped symbols -- so the
	 * quoted-lone-symbol resolution in {@link #resolveCons} must not touch them.
	 */
	private boolean inHostFacingData = false;

	/**
	 * Whether resolution is on behalf of the runtime {@code intern}, whose name is
	 * VERBATIM: the reader's case-fold retries in {@link #resolveQualified} and
	 * {@link #resolveUnqualified} (an upcased source spelling reaching a lower-kebab
	 * wit-import member) must not apply, or an interned {@code "Abc"} would fold onto a
	 * recorded {@code abc} -- the case-sensitive Scheme symbols live in one package.
	 */
	private boolean exactCase = false;

	/**
	 * Whether resolution reads something other than the program's source: the printer's
	 * accessibility probe ({@link #printsBare}), or a helper the implementation evaluates
	 * on the program's behalf ({@link #resolveHelper}). Like the exact-case resolution of
	 * the runtime {@code intern} and {@code find-symbol}, it mints nothing (see
	 * {@link #mint}).
	 */
	private boolean probing = false;

	/** Whether the form being resolved is data, not source ({@link #resolveDatum}). */
	private boolean resolvingDatum = false;

	/**
	 * Whether the walk spells the implementation's names only
	 * ({@link #readImplementationNames}).
	 */
	private boolean implementationNamesOnly = false;

	/**
	 * Whether the source being read is one the implementation has in the place of a
	 * system or of a component of one ({@link #readingSubstitute}).
	 */
	private boolean substitute = false;

	/**
	 * What the nodes a walk met so far became, under the package they were read in: a
	 * name reads as another symbol under another package. A quoted {@code #n=} label is
	 * one object in every quote of its form, and a macro's constant in every quote of its
	 * program (CLHS 2.4.8.15, 3.2.4.4); one {@code load-time-value} occurrence spliced
	 * into two places stays one form, which the compilers' hoist gives one slot (the one
	 * form {@code LoadFormSubstituter} writes for an object a form holds twice is one
	 * object). It lives while {@link #copiesHeld} is above zero: a call of
	 * {@link #resolve}, or a whole program, since the compile path has flattened a
	 * top-level {@code progn} by then.
	 */
	private static final class Copies {

		private final Map<LispVal, LispVal> quoted = new IdentityHashMap<>();

		private final Map<LispCons, LispVal> loadTimeValues = new IdentityHashMap<>();

		private @Nullable String pkg;

		private Copies under(String current) {
			if (!current.equals(this.pkg)) {
				clear();
				this.pkg = current;
			}
			return this;
		}

		private void clear() {
			this.quoted.clear();
			this.loadTimeValues.clear();
		}

	}

	private final Copies resolvedCopies = new Copies();

	/** Those of {@link #readImplementationNames}, whose copies are not resolved. */
	private final Copies implementationReadCopies = new Copies();

	private int copiesHeld;

	/**
	 * Whether a name this resolver mints while reading source joins the member table of
	 * its home package -- CL's reader interning what it reads (see {@link #mint}). Set
	 * for the resolver of a live image ({@link #recordingReadSymbols}): the interpreter
	 * and the compile paths' macro-time evaluator. A backend's whole-program resolution
	 * records nothing it reads: its registry becomes the tables a compiled program
	 * carries; what a program that asks read reaches it from the macro-time evaluator
	 * ({@link #wholeReadSymbolsMarker}), and what it reads itself only tells it which
	 * packages that marker covers ({@link #knowsEveryMember}).
	 */
	private boolean recordsReadSymbols = false;

	/**
	 * What the program's whole {@link #wholeReadSymbolsMarker} lists, by package, while
	 * {@link #resolveProgram} resolves the program carrying one; null for a program
	 * without one. The macro-time reader read every form of the program's own, so a name
	 * this pass mints that the marker does not list came from source that reader did not
	 * record ({@link #unlistedReads}).
	 */
	private @Nullable Map<String, Set<String>> wholeRead;

	/**
	 * The members of {@code PackageRegistry.recordedMembers} that code interned here, by
	 * package, and no source this resolver read names: see
	 * {@link #wholeReadSymbolsMarker}.
	 */
	private final Map<String, Set<String>> internedByCode = new HashMap<>();

	/**
	 * The packages in which this pass minted a name the whole marker does not list, each
	 * with the first such name: source the macro-time reader did not record (a library
	 * spliced as the implementation's) read into them, so what they hold is not known
	 * here ({@link #knowsEveryMember}).
	 */
	private final Map<String, String> unlistedReads = new HashMap<>();

	/**
	 * The members an {@code :import-from} / {@code :shadowing-import-from} clause took
	 * from a source package that does not declare them -- a name this image only read
	 * there, or one an unsealed source is taken to have -- by source package, until
	 * {@link #importedReadSymbolsMarker} hands them over; null when nobody asks
	 * ({@link #notingImportedReadSymbols}).
	 */
	private @Nullable Map<String, Set<String>> importedReadSymbols;

	/**
	 * The external set each package was DECLARED with -- its {@code defpackage}
	 * {@code :export} clause, or the set the registry seeded a built-in package with --
	 * captured the first time a runtime {@code export}/{@code unexport} directive touches
	 * that package.
	 * <p>
	 * A symbol IS its canonical spelling here, so the spelling has to be a property of
	 * the SYMBOL and not of a package state that changes underneath it: an
	 * {@code export}/{@code unexport} changes ACCESSIBILITY (which colon a reference may
	 * use, and what a {@code use-package} inherits) and never identity. Without this,
	 * exporting re-keyed the symbol -- a {@code defun} made before the export kept
	 * {@code pkg::name} while every later {@code pkg:name} call site named a symbol
	 * nothing defined. A package the directives never touch has no entry and reads its
	 * live external set, so the {@code defpackage}-only corpus resolves byte-identically.
	 * @see #spellsExternal
	 */
	private final Map<String, Set<String>> declaredExternals = new HashMap<>();

	/**
	 * See {@link #definedClInternals}: a whole program's, or what the interpreter noted
	 * so far ({@link #noteDefinedClInternals}).
	 */
	private Map<String, Set<String>> definedClInternals = new HashMap<>();

	/**
	 * The nicknames the program being resolved gives a package in a {@code defpackage} or
	 * a literal {@code uiop:add-package-local-nickname}, wherever they stand: a
	 * designator spelling one of them means what the current package says when the form
	 * RUNS, so {@link #resolveProgram} folds nothing over it.
	 */
	private Set<String> programLocalNicknames = Set.of();

	/** Whether the program being resolved adds a nickname it computes at run time. */
	private boolean programComputesLocalNicknames;

	/** The lookup {@link #localNicknameDesignatorSite} is resolving as written. */
	private @Nullable LispVal literalDesignatorArm;

	/**
	 * Whether {@code cl-user} ever had a nickname of its own
	 * ({@link #addLocalNicknameIn}).
	 */
	private boolean clUserNicknamed;

	/** {@link #clUserWidenedAt}. */
	private int clUserWidenedAt = -1;

	/** Whether {@link #useGrayNames} had {@code cl-user} use the names. */
	private boolean grayNamesUsed;

	/** The Gray stream names the program defines in {@code cl-user} as its own. */
	private final Set<String> ownGrayNames = new java.util.TreeSet<>();

	/**
	 * The packages the registry seeds out of which the program's source took a symbol
	 * homed elsewhere ({@link #reExportersNamed}).
	 */
	private final Set<String> reExportersRead = new HashSet<>();

	/**
	 * The seeded packages whose internal name a string of the source spells as a token of
	 * its own ({@link #internalNamePackages}), noted as {@link #resolveProgram} reads the
	 * forms: a string a compiler expansion makes later is no source string.
	 */
	private final Set<String> internalNamePackagesRead = new HashSet<>();

	/**
	 * The built-in packages a token of some source string qualifies
	 * ({@link #stringNamedPackages}).
	 */
	private final Set<String> stringNamedPackagesRead = new HashSet<>();

	/**
	 * Creates a resolver with a fresh registry of the built-in packages.
	 */
	public PackageResolver() {
		this(new PackageRegistry());
	}

	/**
	 * Creates a resolver over the given registry.
	 * @param registry the package registry
	 */
	public PackageResolver(PackageRegistry registry) {
		this.registry = registry;
	}

	/**
	 * Makes this resolver the reader of a live image: from now on a name it mints while
	 * reading source -- a symbol its package did not provide yet -- is recorded as a
	 * member of that package, as CL's reader interns what it reads. {@code find-symbol}
	 * then answers a symbol that was only read (plump's matcher DSL dispatches on one),
	 * and the enumerations and the package operators' conflict checks see it too.
	 * @return this resolver
	 */
	public PackageResolver recordingReadSymbols() {
		this.recordsReadSymbols = true;
		return this;
	}

	/**
	 * Makes this resolver note the members an import clause takes from a source package
	 * that does not declare them, for {@link #importedReadSymbolsMarker}: the compile
	 * paths' macro-time evaluator, whose reads the compilers' resolver does not see
	 * ({@code .kb/packages.md}, "The compile image's packages").
	 */
	public synchronized void notingImportedReadSymbols() {
		this.importedReadSymbols = new java.util.TreeMap<>();
	}

	/**
	 * Makes this resolver define a literal {@code defpackage} below the top level as it
	 * reads the form, which it still answers verbatim: the compile paths' macro-time
	 * evaluator, whose reads of the forms after it have to know the package the
	 * compilers' resolver defines there ({@link #resolveProgram}).
	 */
	public synchronized void definingNestedPackages() {
		this.definesNestedPackages = true;
	}

	/**
	 * Tells this resolver the program whose forms it is to resolve one at a time, before
	 * their macros expand: the compile paths' macro-time evaluator, which leaves a
	 * directive naming a package the program makes at run time to the compilers' resolver
	 * ({@link #leftToTheFunction}).
	 * @param program the top-level forms
	 */
	public synchronized void readingAhead(List<LispVal> program) {
		this.programAhead = program;
	}

	/**
	 * Returns whether the CURRENT package (as tracked across the forms resolved so far)
	 * reads the bare canonical name of a {@code cl} or {@code cl-user} symbol as some
	 * other symbol: one it shadows, owns ({@link #claimDefinedClExtensionName}), imports
	 * or inherits from another used package, or takes for its own. What
	 * {@link #emittedSpelling} asks, so the compilers' own resolution pass does not
	 * re-capture it as that other symbol.
	 * @param name the bare symbol name
	 * @return {@code true} when the bare name no longer reads as itself here
	 */
	public synchronized boolean currentPackageRereadsClName(String name) {
		LispPackage current = this.registry.find(current());
		if (current == null) {
			return false;
		}
		if (current.shadows(name)) {
			return true;
		}
		if (isTOrNil(name)) {
			return tOrNilIn(current(), name, false) instanceof LispSymbol;
		}
		boolean savedProbing = this.probing;
		this.probing = true;
		try {
			return !resolveUnqualified(name).name().equals(name);
		}
		finally {
			this.probing = savedProbing;
		}
	}

	/**
	 * Resolves every form of a program in order, keeping {@code in-package} state across
	 * forms.
	 * @param program the top-level forms
	 * @return the resolved forms
	 */
	public synchronized List<LispVal> resolveProgram(List<LispVal> program) {
		notePackageMutations(program);
		this.definedClInternals = definedClInternals(program);
		this.readings.forget();
		Set<String> nicknames = new HashSet<>();
		boolean[] computed = new boolean[1];
		for (LispVal form : program) {
			collectLocalNicknameNames(form, nicknames, computed);
		}
		this.programLocalNicknames = nicknames;
		this.programComputesLocalNicknames = computed[0];
		this.wholeRead = wholeReadSymbols(program);
		this.unlistedReads.clear();
		this.inProgramResolution = true;
		this.copiesHeld++;
		try {
			List<LispVal> out = new ArrayList<>(program.size());
			for (LispVal form : program) {
				out.add(resolve(form));
				if (this.clUserWidenedAt < 0 && !clUserIsPristine()) {
					this.clUserWidenedAt = out.size() - 1;
				}
			}
			noteInternalNamePackages(out);
			return out;
		}
		finally {
			this.inProgramResolution = false;
			releaseDatumCopies();
		}
	}

	/**
	 * The {@code cl} implementation-internal names the program defines at top level as a
	 * function or macro, or binds to a host import, each with the packages (as
	 * {@code in-package} spells them) it does so in. The operator of that name is one a
	 * built-in lowering emits, and cxml's {@code (defun %error ...)} is the package's own
	 * function: read as {@code cl}'s, its calls compile to the operator and the
	 * definition is never reached.
	 */
	private Map<String, Set<String>> definedClInternals(List<LispVal> program) {
		Map<String, Set<String>> defined = new HashMap<>();
		Deque<String> packages = new ArrayDeque<>(List.of(current()));
		for (LispVal form : program) {
			collectDefinedClInternals(form, packages, PackageRegistry::isClInternal,
					definition -> defined.computeIfAbsent(definition.name(), key -> new HashSet<>())
						.add(definition.pkg()));
		}
		return defined;
	}

	/**
	 * Notes the {@code cl} implementation-internal names the given top-level forms
	 * define, as {@link #resolveProgram} notes a whole program's: from now on the name
	 * read in the package defining it is that package's own symbol. The interpreter's
	 * resolution a form at a time, which notes each file's forms read ahead and every
	 * form again as it runs ({@code .kb/packages.md}). A definition in {@code cl-user} is
	 * left to {@link #clUserInternalDefinitionRefusal}.
	 * @param forms top-level forms as read, starting in the current package
	 */
	public synchronized void noteDefinedClInternals(List<LispVal> forms) {
		Deque<String> packages = new ArrayDeque<>(List.of(current()));
		for (LispVal form : forms) {
			collectDefinedClInternals(form, packages, PackageRegistry::isClInternal, definition -> {
				if (!definedInClUser(definition)) {
					this.definedClInternals.computeIfAbsent(definition.name(), key -> new HashSet<>())
						.add(definition.pkg());
					this.readings.forget();
				}
			});
		}
	}

	/**
	 * Says of each top-level form of a program not yet resolved whether it defines an
	 * implementation-internal name ({@link ImplementationNames}) in a package of the
	 * program's own: under an {@code in-package} of one, the name is that package's
	 * function, as {@link #resolveProgram} reads it, and no library's definition of the
	 * implementation's ({@link #qualifyClInternalDefinitions}).
	 * @param program the top-level forms, starting in the current package
	 * @return one answer a form, in order
	 */
	public synchronized List<Boolean> definesItsOwnClInternal(List<LispVal> program) {
		Deque<String> packages = new ArrayDeque<>(List.of(current()));
		List<Boolean> answers = new ArrayList<>(program.size());
		for (LispVal form : program) {
			boolean[] own = new boolean[1];
			collectDefinedClInternals(form, packages, ImplementationNames::contains,
					definition -> own[0] |= !definedInClUser(definition));
			answers.add(own[0]);
		}
		return answers;
	}

	/**
	 * Whether the current package reads a name as {@code cl}'s wherever {@code cl-user}
	 * does: it is {@code cl-user}, or uses {@code cl} and shadows nothing. A form printed
	 * to be read back there may spell {@code if} and {@code nil} bare; anywhere else a
	 * bare spelling may be the package's own symbol ({@link #spellingClNames}).
	 * @return whether it does
	 */
	public synchronized boolean readsClNamesAsClUserDoes() {
		String pkg = current();
		if (LispNames.CL_USER_PKG.equals(this.registry.canonicalName(pkg))) {
			return true;
		}
		String found = findPackageName(pkg);
		return found != null && this.registry.contains(found)
				&& this.registry.get(found).useList().contains(LispNames.CL_PKG)
				&& this.registry.get(found).shadows().isEmpty();
	}

	/**
	 * Whether the current package is {@code cl-user}.
	 * @return whether it is
	 */
	public synchronized boolean inClUser() {
		return LispNames.CL_USER_PKG.equals(this.registry.canonicalName(current()));
	}

	private static final LispSymbol CL_NIL_SPELLED = new LispSymbol(LispNames.CL_PKG + ":NIL");

	private static final LispSymbol CL_T_SPELLED = new LispSymbol(LispNames.CL_PKG + ":T");

	/**
	 * A form as it prints to be read back in the current package where that does not read
	 * {@code cl}'s names as {@code cl-user} does ({@link #readsClNamesAsClUserDoes}):
	 * what the source did not spell is spelled {@code cl:}-qualified -- the constants
	 * {@code nil} and {@code t}, which a token of that name would not be there, and the
	 * symbols the reader or a rewrite wrote ({@link ReaderSymbols}: a backquote's
	 * {@code list}, a rewrite's {@code let}), which the resolver knows by identity and a
	 * reader of the printed form cannot. A quote or {@code #'} the reader wrote stays, to
	 * be abbreviated: the reader writes its own again
	 * ({@link RenderCycleGuard#readBack(Supplier, ReadBackLabels)}).
	 * @param form the form
	 * @return the form, rebuilt where a spelling changes
	 */
	public static LispVal spellingClNames(LispVal form) {
		return spellingClNames(form, new IdentityHashMap<>());
	}

	// (A cell two places of the form share is rebuilt once: a load-time-value form in two
	// places is one evaluation, and stays one cell.)
	private static LispVal spellingClNames(LispVal form, Map<LispCons, LispVal> rebuilds) {
		if (form instanceof LispNil) {
			return CL_NIL_SPELLED;
		}
		if (form instanceof LispTrue) {
			return CL_T_SPELLED;
		}
		if (form instanceof LispSymbol symbol) {
			return ReaderSymbols.contains(symbol) ? new LispSymbol(LispNames.CL_PKG + ":" + symbol.name()) : symbol;
		}
		if (!(form instanceof LispCons cons)) {
			return form;
		}
		LispVal known = rebuilds.get(cons);
		if (known != null) {
			return known;
		}
		boolean abbreviated = (cons.car() == ReaderSymbols.QUOTE || cons.car() == ReaderSymbols.FUNCTION)
				&& cons.cdr() instanceof LispCons only && only.cdr() instanceof LispNil;
		List<LispVal> elements = new ArrayList<>();
		LispVal tail = cons;
		boolean changed = false;
		for (boolean first = true; tail instanceof LispCons cell; tail = cell.cdr(), first = false) {
			LispVal element = first && abbreviated ? cell.car() : spellingClNames(cell.car(), rebuilds);
			changed |= element != cell.car();
			elements.add(element);
		}
		// A dotted tail is an element too; the end of a proper list is structure.
		LispVal end = tail instanceof LispNil ? tail : spellingClNames(tail, rebuilds);
		LispVal rebuilt = form;
		if (changed || end != tail) {
			rebuilt = end;
			for (int i = elements.size() - 1; i >= 0; i--) {
				rebuilt = new LispCons(elements.get(i), rebuilt);
			}
		}
		rebuilds.put(cons, rebuilt);
		return rebuilt;
	}

	/**
	 * A form as its consumer's lowering reads it in a package that reads {@code cl}'s
	 * names as {@code cl-user} does ({@link #readsClNamesAsClUserDoes}): a name
	 * {@code cl} exports that the form spells with the package ({@code cl:if}, which a
	 * pass writes so and a program may) is the bare one there, and {@code cl:nil} and
	 * {@code cl:t} the constants. A lowering that runs ahead of resolution tells an
	 * operator by its bare name: left qualified, a {@code cl:if} was a call to it of a
	 * function it did not know, whose branches it did not read. A name of {@code cl}'s
	 * that yields to a package's own ({@code while}) keeps its package: bare, it may be
	 * the package's.
	 * @param form the form
	 * @return the form, rebuilt where a spelling changes
	 */
	public static LispVal bareClNames(LispVal form) {
		return LispTrees.rewriteDatumSymbols(form, symbol -> {
			PackageRegistry.QualifiedName name = symbol.qualifiedName();
			if (name == null || !(LispNames.CL_PKG.equals(name.pkg()) || "COMMON-LISP".equals(name.pkg()))
					|| !PackageRegistry.isClMemberName(name.member())
					|| PackageRegistry.isClExtensionName(name.member())) {
				return symbol;
			}
			return switch (name.member()) {
				case "NIL" -> LispNil.INSTANCE;
				case "T" -> LispTrue.INSTANCE;
				default -> new LispSymbol(name.member());
			};
		});
	}

	/**
	 * A lowered form as it prints to be read back in a package of the program's own: an
	 * implementation-internal name the lowering wrote into quoted data ({@code '%stream},
	 * {@code '%readtable}) is spelled {@code cl::}, or the reader there reads the
	 * package's own symbol, which names no instance type. In operator position the name
	 * resolves to the implementation's anyway. What the lowering wrote is what was not in
	 * the form before it, by identity.
	 * @param before the form before its lowering
	 * @param lowered the lowered form
	 * @return the lowered form, rebuilt where a spelling changes
	 */
	public static LispVal qualifyingWrittenInternals(LispVal before, LispVal lowered) {
		if (before == lowered) {
			return lowered;
		}
		Set<LispVal> spelled = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		collectSymbols(before, spelled);
		return qualifyingWrittenInternals(lowered, spelled, false);
	}

	private static void collectSymbols(LispVal form, Set<LispVal> into) {
		while (form instanceof LispCons cons) {
			collectSymbols(cons.car(), into);
			form = cons.cdr();
		}
		if (form instanceof LispSymbol) {
			into.add(form);
		}
	}

	private static LispVal qualifyingWrittenInternals(LispVal form, Set<LispVal> spelled, boolean quoted) {
		if (form instanceof LispSymbol symbol) {
			return quoted && !spelled.contains(symbol) && symbol.name().startsWith("%")
					&& symbol.qualifiedName() == null ? clInternalSymbol(symbol) : symbol;
		}
		if (!(form instanceof LispCons cons)) {
			return form;
		}
		boolean quote = !quoted && cons.car() instanceof LispSymbol head && LispNames.QUOTE.equals(head.name())
				&& cons.cdr() instanceof LispCons only && only.cdr() instanceof LispNil;
		List<LispVal> elements = new ArrayList<>();
		LispVal tail = cons;
		boolean changed = false;
		for (boolean first = true; tail instanceof LispCons cell; tail = cell.cdr(), first = false) {
			LispVal element = (first && quote) ? cell.car()
					: qualifyingWrittenInternals(cell.car(), spelled, quoted || quote);
			changed |= element != cell.car();
			elements.add(element);
		}
		LispVal end = tail instanceof LispNil ? tail : qualifyingWrittenInternals(tail, spelled, quoted);
		if (!changed && end == tail) {
			return form;
		}
		LispVal rebuilt = end;
		for (int i = elements.size() - 1; i >= 0; i--) {
			rebuilt = new LispCons(elements.get(i), rebuilt);
		}
		return rebuilt;
	}

	private boolean definedInClUser(InternalDefinition definition) {
		return isClUser(definition.pkg());
	}

	/**
	 * Whether the source text spells a {@code cl} implementation-internal name at all:
	 * every one starts with {@code %}, so one pass over the text finds it. A source that
	 * does not defines none, and the interpreter skips its read ahead.
	 * @param source the program text
	 * @return {@code true} when a token of the text names one
	 */
	public static boolean mentionsClInternal(String source) {
		for (int at = source.indexOf('%'); at >= 0; at = source.indexOf('%', at + 1)) {
			int end = at + 1;
			while (end < source.length() && !isTokenEnd(source.charAt(end))) {
				end++;
			}
			if (PackageRegistry.isClInternal(source.substring(at, end).toUpperCase(java.util.Locale.ROOT))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether {@link #useGrayNames} may have an answer for the source text: a token of it
	 * ends in a Gray stream name, whatever stands in front of the name there. The
	 * interpreter skips its read ahead for any other source.
	 * @param source the program text
	 * @return {@code true} when a token of the text ends in such a name
	 */
	public static boolean mentionsGrayName(String source) {
		for (int dash = source.indexOf('-'); dash >= 0; dash = source.indexOf('-', dash + 1)) {
			for (String word : GRAY_FIRST_WORDS) {
				int start = dash - word.length();
				if (!source.regionMatches(true, start, word, 0, word.length())) {
					continue;
				}
				int end = dash + 1;
				while (end < source.length() && !isTokenEnd(source.charAt(end))) {
					end++;
				}
				if (PackageRegistry.grayNames()
					.contains(source.substring(start, end).toUpperCase(java.util.Locale.ROOT))) {
					return true;
				}
			}
		}
		return false;
	}

	private void noteReExporterRead(String pkg) {
		if (this.inProgramResolution && PackageRegistry.isBuiltinPackageName(pkg)) {
			this.reExportersRead.add(pkg);
		}
	}

	/**
	 * The packages the registry seeds out of which the program takes a symbol homed
	 * elsewhere ({@code uiop:getenv}, {@code c2cl:car}, {@code sb-gray:stream-listen}):
	 * by a qualified token or an {@code :import-from} of its source, or in a string that
	 * holds such a token or ends in the package's qualifier. A string spelling an
	 * internal name of one ({@code asdf::author}) names it too: a run-time read answers
	 * the held symbol ({@code LispMacroExpander.injectReadHome}). Read after
	 * {@link #resolveProgram}, over the RESOLVED program.
	 * @param resolvedProgram the resolved top-level forms
	 * @return the canonical names, sorted
	 */
	public synchronized Set<String> reExportersNamed(List<LispVal> resolvedProgram) {
		Set<String> named = new java.util.TreeSet<>(this.reExportersRead);
		named.addAll(this.internalNamePackagesRead);
		Predicate<LispVal> notes = atom -> {
			if (atom instanceof LispString text) {
				addReExportersIn(text.value(), named);
			}
			return false;
		};
		for (LispVal form : resolvedProgram) {
			if (!LispTrees.plainlyNone(form, atom -> notes.test(atom) || LispTrees.holdsData(atom))) {
				LispTrees.anyDatumNode(form, notes);
			}
		}
		return named;
	}

	/**
	 * The seeded packages whose internal name a string of the program spells
	 * ({@code "asdf::author"}): a run-time read under a package answers the symbol the
	 * program holds, which the permissive spelling of a seeded package does not.
	 * @param resolvedProgram the resolved top-level forms
	 * @return the canonical names, sorted
	 */
	public synchronized Set<String> internalNamePackages(List<LispVal> resolvedProgram) {
		return new java.util.TreeSet<>(this.internalNamePackagesRead);
	}

	/**
	 * Notes the packages the source strings name by a qualified token. What a definition
	 * of the bundled Lisp documents or reports is no string of the program: no token of
	 * it is read.
	 */
	private void noteInternalNamePackages(List<LispVal> program) {
		Predicate<LispVal> notes = atom -> {
			if (atom instanceof LispString text) {
				noteStringNames(text.value());
			}
			return false;
		};
		for (LispVal form : program) {
			if (!ImplementationNames.isBundledDefinition(form)
					&& !LispTrees.plainlyNone(form, atom -> notes.test(atom) || LispTrees.holdsData(atom))) {
				LispTrees.anyDatumNode(form, notes);
			}
		}
	}

	/** Notes the packages a string's qualified tokens name. */
	private void noteStringNames(String text) {
		int colon = text.indexOf(':');
		while (colon >= 0) {
			int start = colon;
			while (start > 0 && !isTokenEnd(text.charAt(start - 1))) {
				start--;
			}
			boolean internal = text.startsWith("::", colon);
			int member = internal ? colon + 2 : colon + 1;
			int end = member;
			while (end < text.length() && text.charAt(end) != ':' && !isTokenEnd(text.charAt(end))) {
				end++;
			}
			String pkg = findGlobalPackageName(text.substring(start, colon).toUpperCase(java.util.Locale.ROOT));
			LispPackage found = pkg != null && PackageRegistry.isBuiltinPackageName(pkg) ? this.registry.find(pkg)
					: null;
			if (found != null) {
				this.stringNamedPackagesRead.add(found.name());
				if (internal && start == 0 && end == text.length() && member < text.length()) {
					String name = text.substring(member, end).toUpperCase(java.util.Locale.ROOT);
					if (found.owns(name) && !found.exports(name)) {
						this.internalNamePackagesRead.add(found.name());
					}
				}
			}
			colon = text.indexOf(':', end);
		}
	}

	/**
	 * The built-in packages a token of some source string qualifies
	 * ({@link #stringNamedPackages}), noted as {@link #resolveProgram} reads the forms.
	 * @param resolvedProgram the resolved top-level forms
	 * @return the canonical names, sorted
	 */
	public synchronized Set<String> stringNamedPackages(List<LispVal> resolvedProgram) {
		return new java.util.TreeSet<>(this.stringNamedPackagesRead);
	}

	private void addReExportersIn(String text, Set<String> named) {
		int colon = text.indexOf(':');
		while (colon >= 0) {
			int start = colon;
			while (start > 0 && !isTokenEnd(text.charAt(start - 1))) {
				start--;
			}
			boolean internal = text.startsWith("::", colon);
			int member = internal ? colon + 2 : colon + 1;
			int end = member;
			while (end < text.length() && text.charAt(end) != ':' && !isTokenEnd(text.charAt(end))) {
				end++;
			}
			String pkg = findGlobalPackageName(text.substring(start, colon).toUpperCase(java.util.Locale.ROOT));
			LispPackage found = pkg != null && PackageRegistry.isBuiltinPackageName(pkg) ? this.registry.find(pkg)
					: null;
			String name = text.substring(member, end).toUpperCase(java.util.Locale.ROOT);
			if (found != null && !found.imports().isEmpty()
					&& (member == text.length() || found.imports().containsKey(name))) {
				named.add(found.name());
			}
			colon = text.indexOf(':', end);
		}
	}

	/** What every Gray stream name starts with, up to its first hyphen. */
	private static final List<String> GRAY_FIRST_WORDS = List.of("STREAM", "FUNDAMENTAL");

	/** The Gray stream names, spelled as the symbols they are, in name order. */
	private static final List<String> GRAY_SYMBOLS = PackageRegistry.grayNames()
		.stream()
		.sorted()
		.map(name -> PackageRegistry.qualify(LispNames.RONTOLISP_PKG, name))
		.toList();

	private static boolean isTokenEnd(char c) {
		return Character.isWhitespace(c) || "()'\"`,;|".indexOf(c) >= 0;
	}

	/**
	 * A top-level definition of a {@code cl} implementation-internal name.
	 *
	 * @param form the defining form
	 * @param operator the defining operator's member name
	 * @param name the name defined
	 * @param pkg the package it is defined in, as {@code in-package} spells it
	 */
	private record InternalDefinition(LispCons form, String operator, String name, String pkg) {
	}

	/**
	 * A refusal of a program's top-level form.
	 *
	 * @param form the form refused
	 * @param message what to say
	 */
	public record Refusal(LispVal form, String message) {
	}

	/**
	 * Hands {@code sink} the top-level definitions {@code form} makes of a name
	 * {@code internal} answers for, each in the package current there.
	 */
	private static void collectDefinedClInternals(LispVal form, Deque<String> packages, Predicate<String> internal,
			Consumer<InternalDefinition> sink) {
		eachTopLevelForm(form, packages, member -> {
			if (!(member instanceof LispCons cons && cons.car() instanceof LispSymbol op
					&& cons.cdr() instanceof LispCons rest)) {
				return;
			}
			String operator = operatorMember(op);
			switch (operator) {
				case LispNames.DEFUN, LispNames.DEFMACRO, LispNames.DEFGENERIC, LispNames.DEFMETHOD,
						LispNames.WASM_IMPORT -> {
					LispVal name = LispNames.WASM_IMPORT.equals(operator) ? quotedDatum(rest.car()) : rest.car();
					if (name instanceof LispSymbol symbol && internal.test(symbol.name())) {
						sink.accept(new InternalDefinition(cons, operator, symbol.name(), packages.element()));
					}
				}
				default -> {
				}
			}
		});
	}

	/** The datum of a {@code quote} form, or null for any other. */
	private static @Nullable LispVal quotedDatum(LispVal form) {
		return form instanceof LispCons quoted && quoted.car() instanceof LispSymbol q
				&& LispNames.QUOTE.equals(q.name()) && quoted.cdr() instanceof LispCons rest ? rest.car() : null;
	}

	/**
	 * Hands {@code sink} each top-level form of {@code form}, a member of a {@code progn}
	 * or an {@code eval-when} alone, with the package current there on top of
	 * {@code packages}: an {@code in-package} replaces it, and the load inliner's package
	 * markers save and restore it around a loaded file.
	 */
	private static void eachTopLevelForm(LispVal form, Deque<String> packages, Consumer<LispVal> sink) {
		if (!(form instanceof LispCons cons && cons.car() instanceof LispSymbol op)) {
			sink.accept(form);
			return;
		}
		switch (operatorMember(op)) {
			case LispNames.PUSH_PACKAGE -> packages.push(packages.element());
			case LispNames.POP_PACKAGE -> {
				if (packages.size() > 1) {
					packages.pop();
				}
			}
			case LispNames.IN_PACKAGE -> {
				if (cons.cdr() instanceof LispCons rest
						&& (rest.car() instanceof LispSymbol || rest.car() instanceof LispString)) {
					packages.pop();
					packages.push(packageDesignator(LispNames.IN_PACKAGE, rest.car()));
				}
			}
			case LispNames.PROGN, LispNames.EVAL_WHEN -> {
				for (LispVal node = cons.cdr(); node instanceof LispCons cell; node = cell.cdr()) {
					eachTopLevelForm(cell.car(), packages, sink);
				}
			}
			default -> sink.accept(form);
		}
	}

	private static final Set<String> PACKAGE_DEFINERS = Set.of(LispNames.DEFPACKAGE, LispNames.DEFINE_PACKAGE);

	/** The operators that define a function, a macro or a type under a name. */
	private static final Set<String> FUNCTION_AND_TYPE_DEFINERS = Set.of(LispNames.DEFUN, LispNames.ASYNC_DEFUN,
			LispNames.DEFMACRO, LispNames.DEFCLASS, LispNames.DEFSTRUCT, LispNames.DEFINE_CONDITION, LispNames.DEFTYPE,
			LispNames.WASM_IMPORT);

	/**
	 * Gives {@code cl-user} the Gray stream names the program spells there: SBCL's
	 * {@code cl-user} uses {@code sb-gray}, so that
	 * {@code (defclass s (fundamental-stream) ())} names the protocol's class. It comes
	 * to use the package in a program that spells one of the names in it, in code or in
	 * data or as the string {@code find-symbol} takes, and in no other: the reader and
	 * the printer of a program whose {@code cl-user} uses {@code cl} alone ask it nothing
	 * ({@code .kb/packages.md}, "The Gray stream names in cl-user"). A name the program
	 * defines there as a function, a macro or a type is its own and shadowed, where SBCL
	 * refuses the definition; a method or a {@code defgeneric} is the protocol's. A
	 * compile path asks of the whole program at once, the interpreter of the forms it
	 * reads ahead and of each form as it runs.
	 * @param forms top-level forms as read, starting in the current package
	 * @return the directives that tell another resolver so: the {@code use-package}, the
	 * first time a name asks for it, and a {@code shadow} of the program's own names;
	 * empty for a program that has no other
	 */
	public synchronized List<LispVal> useGrayNames(List<LispVal> forms) {
		Set<String> spelled = new HashSet<>();
		Deque<String> packages = new ArrayDeque<>(List.of(current()));
		for (LispVal form : forms) {
			eachTopLevelForm(form, packages, member -> collectGrayNames(member, packages.element(), spelled));
		}
		spelled.removeAll(this.ownGrayNames);
		if (!this.grayNamesUsed && spelled.isEmpty()) {
			return List.of();
		}
		List<LispVal> directives = new ArrayList<>();
		if (!this.grayNamesUsed) {
			this.grayNamesUsed = true;
			usePackage(List.of(LispNames.SB_GRAY_PKG), LispNames.CL_USER_PKG);
			directives.add(clUserDirective(LispNames.USE_PACKAGE, List.of(LispNames.SB_GRAY_PKG)));
		}
		LispPackage clUser = this.registry.get(LispNames.CL_USER_PKG);
		List<String> shadowed = this.ownGrayNames.stream().filter(name -> !clUser.shadows(name)).toList();
		if (!shadowed.isEmpty()) {
			shadowSymbols(shadowed, LispNames.CL_USER_PKG);
			directives.add(clUserDirective(LispNames.SHADOW, shadowed));
		}
		return directives;
	}

	private static LispVal clUserDirective(String operator, List<String> names) {
		return properList(List.of(new LispSymbol(operator), properList(List.of(ReaderSymbols.QUOTE, strings(names))),
				new LispString(LispNames.CL_USER_PKG)));
	}

	// The Gray stream names of cl-user a form spells, and the program's own among them.
	// The names a defpackage spells are strings to it, whatever package they read in.
	private void collectGrayNames(LispVal form, String pkg, Set<String> spelled) {
		if (LispTrees.plainlyNone(form, atom -> grayName(atom) != null || LispTrees.holdsData(atom))
				|| form instanceof LispCons cons && cons.car() instanceof LispSymbol op
						&& PACKAGE_DEFINERS.contains(operatorMember(op))) {
			return;
		}
		boolean inClUser = isClUser(pkg);
		LispTrees.anyDatumNode(form, node -> {
			addGrayName(node, inClUser, spelled);
			if (node instanceof LispCons cons && cons.car() instanceof LispSymbol op
					&& FUNCTION_AND_TYPE_DEFINERS.contains(operatorMember(op)) && cons.cdr() instanceof LispCons rest) {
				LispVal quoted = quotedDatum(rest.car());
				LispVal header = quoted != null ? quoted : rest.car();
				addGrayName(header instanceof LispCons options ? options.car() : header, inClUser, this.ownGrayNames);
			}
			return false;
		});
	}

	private void addGrayName(LispVal atom, boolean inClUser, Set<String> names) {
		String name = grayName(atom);
		if (name == null) {
			return;
		}
		PackageRegistry.QualifiedName written = atom instanceof LispSymbol symbol ? symbol.qualifiedName() : null;
		if (written == null ? inClUser : isClUser(written.pkg())) {
			names.add(name);
		}
	}

	/** The Gray stream name a symbol or a string is, in whatever package, or null. */
	private static @Nullable String grayName(LispVal atom) {
		String name = switch (atom) {
			case LispSymbol symbol -> symbol.unqualifiedName();
			case LispString string -> string.value();
			default -> null;
		};
		return name != null && PackageRegistry.grayNames().contains(name) ? name : null;
	}

	private boolean isClUser(String pkg) {
		return LispNames.CL_USER_PKG.equals(this.registry.canonicalName(pkg));
	}

	/**
	 * The refusal of a top-level definition the program's source makes, in
	 * {@code cl-user}, of an implementation-internal name ({@link ImplementationNames}: a
	 * {@code cl} internal, or a {@code %} name a backend or a bundled library defines or
	 * calls bare) -- or {@code null}. There the program's symbol IS the implementation's:
	 * {@code cl-user} spells its symbols bare, as {@code cl} does, so no path can give
	 * the program a symbol of its own, as {@link #definedClInternals} does in a package
	 * of the program's own. Asked of the program's source only (the interpreter's
	 * top-level forms, the compile paths' loaded program): the libraries spliced later
	 * define some of these names in {@code cl-user} themselves.
	 * @param forms top-level forms as read, starting in the current package
	 * @return the refusal, whose message names the definition and the way out
	 */
	public synchronized @Nullable Refusal clUserInternalDefinitionRefusal(List<LispVal> forms) {
		List<InternalDefinition> found = new ArrayList<>();
		Deque<String> packages = new ArrayDeque<>(List.of(current()));
		for (LispVal form : forms) {
			collectDefinedClInternals(form, packages, ImplementationNames::contains, found::add);
		}
		for (InternalDefinition definition : found) {
			if (definedInClUser(definition)) {
				String spelled = LispNames.WASM_IMPORT.equals(definition.operator())
						? "rontolisp:wasm-import '" + definition.name()
						: definition.operator().toLowerCase(java.util.Locale.ROOT) + " " + definition.name();
				return new Refusal(definition.form(), "(" + spelled + " ...) in COMMON-LISP-USER names an"
						+ " implementation-internal name the implementation calls itself: rename it, or define it in a"
						+ " package of your own");
			}
		}
		return null;
	}

	/**
	 * The resolved top-level form with each definition it makes of an
	 * implementation-internal name ({@link ImplementationNames}) spelled
	 * {@code CL::NAME}, for a program printed to be read back ({@code --dump-ir}). A bare
	 * internal name in a resolved form is the implementation's, and its definition there
	 * is a spliced library's (the program's own in {@code cl-user} is refused, in a
	 * package of its own is {@code PKG::NAME}): read back unqualified it is a
	 * {@code cl-user} definition {@link #clUserInternalDefinitionRefusal} refuses;
	 * qualified it names the implementation's symbol, which that raw-form scan leaves
	 * alone and resolution reads as the same bare name.
	 * @param form a resolved top-level form
	 * @return the form, rebuilt where a definition's name is qualified
	 */
	public static LispVal qualifyClInternalDefinitions(LispVal form) {
		if (!(form instanceof LispCons cons && cons.car() instanceof LispSymbol op
				&& cons.cdr() instanceof LispCons rest)) {
			return form;
		}
		String member = operatorMember(op);
		switch (member) {
			case LispNames.PROGN, LispNames.EVAL_WHEN -> {
				List<LispVal> members = new ArrayList<>();
				boolean changed = false;
				for (LispVal node = rest; node instanceof LispCons cell; node = cell.cdr()) {
					LispVal qualified = qualifyClInternalDefinitions(cell.car());
					changed |= qualified != cell.car();
					members.add(qualified);
				}
				if (!changed) {
					return form;
				}
				LispVal rebuilt = LispNil.INSTANCE;
				for (int i = members.size() - 1; i >= 0; i--) {
					rebuilt = new LispCons(members.get(i), rebuilt);
				}
				return new LispCons(op, rebuilt);
			}
			case LispNames.DEFUN, LispNames.DEFMACRO, LispNames.DEFGENERIC, LispNames.DEFMETHOD -> {
				return rest.car() instanceof LispSymbol name && ImplementationNames.contains(name.name())
						? new LispCons(op, new LispCons(clInternalSymbol(name), rest.cdr())) : form;
			}
			case LispNames.WASM_IMPORT -> {
				return rest.car() instanceof LispCons quoted && quoted.car() instanceof LispSymbol q
						&& LispNames.QUOTE.equals(q.name()) && quoted.cdr() instanceof LispCons quotedRest
						&& quotedRest.car() instanceof LispSymbol name && ImplementationNames.contains(name.name())
								? new LispCons(op,
										new LispCons(
												new LispCons(q, new LispCons(clInternalSymbol(name), quotedRest.cdr())),
												rest.cdr()))
								: form;
			}
			default -> {
				return form;
			}
		}
	}

	private static LispSymbol clInternalSymbol(LispSymbol name) {
		return new LispSymbol(PackageRegistry.qualifyInternal(LispNames.CL_PKG, name.name()));
	}

	/** Whether the current package defines the {@code cl} internal name itself. */
	private boolean currentDefinesClInternal(String name) {
		Set<String> packages = this.definedClInternals.get(name);
		if (packages == null) {
			return false;
		}
		String pkg = current();
		return packages.stream().anyMatch(spelled -> this.registry.canonicalName(spelled).equals(pkg));
	}

	/**
	 * Whether the program can create, delete or rename packages at run time -- a call or
	 * {@code #'name} reference to {@code make-package}, {@code delete-package} or
	 * {@code rename-package} outside quoted data. While set, a literal
	 * {@code (find-package X)} over an unknown package stays a call: the package may come
	 * into being later. The backends read this after {@link #resolveProgram} for the same
	 * gate over their lowerings.
	 * @return {@code true} when the last resolved program can mutate packages
	 */
	public boolean runtimePackagesMutable() {
		return this.runtimePackagesMutable;
	}

	/**
	 * Whether the program can delete a package -- a call or {@code #'name} reference to
	 * {@code delete-package} outside quoted data. A package the program defines is then
	 * one its run time may take away: a literal {@code (find-package X)} of it stays a
	 * call, and a {@code defpackage} below the top level runs where it stands, which
	 * brings a deleted one back.
	 * @return {@code true} when the last resolved program can delete packages
	 */
	public boolean programDeletesPackages() {
		return this.programDeletesPackages;
	}

	/**
	 * The names of the packages the last resolved program defined, the ones a compiled
	 * {@code delete-package} may delete: every registered package but the built-in and
	 * pre-seeded ones, which the interpreter refuses to delete too.
	 * @return the names, sorted
	 */
	public synchronized List<String> programPackageNames() {
		Set<String> names = new java.util.TreeSet<>();
		for (String canonical : this.registry.designatorTable().values()) {
			if (!PackageRegistry.isBuiltinPackageName(canonical)) {
				names.add(packageKeywordName(canonical));
			}
		}
		return List.copyOf(names);
	}

	/**
	 * The registered name a package designator names, nickname or own name.
	 * @param designator the package designator
	 * @return its canonical name
	 */
	public synchronized String canonicalPackageName(String designator) {
		return this.registry.canonicalName(designator);
	}

	/**
	 * The name a package's value keyword carries: the registered name as written, and
	 * {@code KEYWORD} for the pseudo-package.
	 */
	private static String packageKeywordName(String canonical) {
		return "keyword".equals(canonical) ? "KEYWORD" : canonical;
	}

	/**
	 * Whether the registry holds a package no compile starts with: one a
	 * {@code defpackage} of the program made.
	 * @return {@code true} when a package is the program's own
	 */
	public synchronized boolean definesPackages() {
		for (String name : this.registry.designatorTable().values()) {
			if (!PackageRegistry.isBuiltinPackageName(name)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the program {@link #resolveProgram} last resolved can give a package a
	 * nickname of its own, and so what it asks at run time may depend on them.
	 * @return {@code true} when the last resolved program names a local nickname
	 */
	public boolean programHasLocalNicknames() {
		return this.programComputesLocalNicknames || !this.programLocalNicknames.isEmpty();
	}

	/**
	 * The nicknames a form gives a package: {@code literal} gains those it spells, and
	 * {@code computed[0]} is set for an add whose nickname only the run time knows (a
	 * computed argument, or the operator as a value).
	 */
	private static void collectLocalNicknameNames(LispVal form, Set<String> literal, boolean[] computed) {
		if (form instanceof LispSymbol sym) {
			computed[0] |= sym.name().endsWith(LispNames.ADD_PACKAGE_LOCAL_NICKNAME);
			return;
		}
		if (!(form instanceof LispCons cons)) {
			return;
		}
		if (cons.car() instanceof LispSymbol head) {
			if (LispNames.isQuote(head)) {
				return;
			}
			String member = operatorMember(head);
			if (LispNames.DEFPACKAGE.equals(member) || LispNames.DEFINE_PACKAGE.equals(member)) {
				collectClauseNicknames(cons, literal);
				return;
			}
			if (LispNames.ADD_PACKAGE_LOCAL_NICKNAME.equals(member)) {
				String nickname = cons.cdr() instanceof LispCons args ? literalDesignator(args.car()) : null;
				if (nickname == null) {
					computed[0] = true;
				}
				else {
					literal.add(nickname);
				}
				return;
			}
		}
		else {
			collectLocalNicknameNames(cons.car(), literal, computed);
		}
		for (LispVal tail = cons.cdr(); tail instanceof LispCons cell; tail = cell.cdr()) {
			collectLocalNicknameNames(cell.car(), literal, computed);
		}
	}

	/** The {@code :local-nicknames} nicknames of a {@code defpackage} form. */
	private static void collectClauseNicknames(LispCons defpackage, Set<String> literal) {
		for (LispVal tail = defpackage.cdr(); tail instanceof LispCons cell; tail = cell.cdr()) {
			if (cell.car() instanceof LispCons clause && clause.car() instanceof LispSymbol keyword
					&& LispNames.LOCAL_NICKNAMES_KEYWORD.equals(keyword.name())) {
				for (LispVal rows = clause.cdr(); rows instanceof LispCons row; rows = row.cdr()) {
					if (row.car() instanceof LispCons pair && isDesignator(pair.car())) {
						literal.add(designator(LispNames.LOCAL_NICKNAMES_KEYWORD, "a package name", pair.car()));
					}
				}
			}
		}
	}

	/** Whether {@link #designator} accepts the value. */
	private static boolean isDesignator(LispVal value) {
		return value instanceof LispSymbol || value instanceof LispString || value instanceof LispChar
				|| value instanceof LispNil || value instanceof LispTrue;
	}

	/**
	 * Whether a literal designator may mean a package's own nickname when the form
	 * holding it runs. {@code cl}, {@code common-lisp} and {@code keyword} never do.
	 * @param designator the package name as given
	 * @return whether some package of the last resolved program may have it as a nickname
	 */
	public boolean mayBeLocalNickname(String designator) {
		return !isReservedNickname(designator)
				&& (this.programComputesLocalNicknames || this.programLocalNicknames.contains(designator));
	}

	private boolean runtimePackagesMutable;

	private boolean programDeletesPackages;

	private @Nullable List<LispVal> programAhead;

	private boolean definesNestedPackages;

	private boolean inProgramResolution;

	// A reference to a runtime package-mutating operator -- a call head or a #'name
	// value, anywhere outside quoted data (a defun of the same name counts: it is
	// still a program that spells the operator, and staying dynamic there is only
	// less folding, never a wrong answer).
	private void notePackageMutations(List<LispVal> program) {
		boolean[] found = new boolean[2];
		for (LispVal form : program) {
			// a delete-package tells both
			if (anySymbol(form, false, (sym, inQuote) -> {
				found[0] = found[0] || mutatesPackages(sym, inQuote);
				found[1] = found[1] || !inQuote && LispNames.DELETE_PACKAGE.equals(operatorMember(sym));
				return found[1];
			})) {
				break;
			}
		}
		this.runtimePackagesMutable = found[0];
		this.programDeletesPackages = found[1];
	}

	private static boolean referencesRuntimePackageMutation(LispVal form, boolean quoted) {
		return anySymbol(form, quoted, PackageResolver::mutatesPackages);
	}

	/**
	 * {@link #runtimePackagesMutable} of the program read ahead, asked when a directive
	 * names a package that does not exist: an operator a macro's template quotes counts,
	 * and the compilers' resolver, which sees the expansion, has the last word.
	 */
	private boolean programAheadMutatesPackages() {
		return this.programAhead != null && this.programAhead.stream()
			.anyMatch(form -> anySymbol(form, false, (sym, inQuote) -> mutatesPackages(sym, false)));
	}

	private static boolean mutatesPackages(LispSymbol sym, boolean inQuote) {
		// %defpackage-run in any position: eval's defpackage row quotes it.
		if (LispNames.DEFPACKAGE_RUN_INTERNAL.equals(sym.name())) {
			return true;
		}
		if (inQuote) {
			return false;
		}
		String member = operatorMember(sym);
		return LispNames.MAKE_PACKAGE.equals(member) || LispNames.DELETE_PACKAGE.equals(member)
				|| LispNames.RENAME_PACKAGE.equals(member);
	}

	// Whether a symbol of the form answers the test, told whether it stands in quoted
	// data. A defpackage's clauses are names, not calls: an exported make-package
	// (contextl's cxcl re-exports every cl external) makes no package at run time.
	private static boolean anySymbol(LispVal form, boolean quoted,
			java.util.function.BiPredicate<LispSymbol, Boolean> test) {
		// The cdr spine is walked in a loop: a frame per element would make the stack
		// ceiling the program's longest list.
		LispVal node = form;
		boolean inQuote = quoted;
		while (true) {
			switch (node) {
				case LispSymbol sym -> {
					return test.test(sym, inQuote);
				}
				case LispCons cons -> {
					boolean quoteHead = cons.car() instanceof LispSymbol head
							&& (LispNames.isQuote(head) || LispNames.DEFPACKAGE.equals(operatorMember(head)));
					if (anySymbol(cons.car(), inQuote, test)) {
						return true;
					}
					node = cons.cdr();
					inQuote = inQuote || quoteHead;
				}
				default -> {
					return false;
				}
			}
		}
	}

	/**
	 * Resolves a form of the implementation's own -- a helper it reads and evaluates on
	 * the program's behalf, such as a printer closure or an inspector query -- in
	 * {@code cl-user}, whatever package is current, minting nothing: a helper's names
	 * (its lambda's parameters) are not symbols the program read, so no package records
	 * them.
	 * @param form the helper form
	 * @return the resolved form
	 */
	public synchronized LispVal resolveHelper(LispVal form) {
		Object previous = bindThreadPackage(LispNames.CL_USER_PKG);
		try {
			return resolveUnrecorded(form);
		}
		finally {
			unbindThreadPackage(previous);
		}
	}

	/**
	 * Resolves a form the program holds as data -- what {@code eval} and {@code compile}
	 * are handed -- rather than source just read. Its symbols are symbols already, in the
	 * canonical shape: a bare one names {@code cl}'s or {@code cl-user}'s symbol under
	 * ANY current package, which a read would take for the current package's own wherever
	 * it does not read the name as that symbol ({@code (eval '(cl:car x))} under a
	 * package that uses no {@code cl} or shadows {@code car}). What it is a directive of
	 * still takes effect.
	 * @param form the form
	 * @return the resolved form
	 */
	public synchronized LispVal resolveDatum(LispVal form) {
		boolean saved = this.resolvingDatum;
		this.resolvingDatum = true;
		try {
			return resolve(form);
		}
		finally {
			this.resolvingDatum = saved;
		}
	}

	/**
	 * Resolves a form of the implementation's own source -- a library the compile path
	 * splices in front of the program -- against the current package state, minting
	 * nothing: its names (its lexicals) are not symbols the program read, so a package
	 * the program uses later still lends its own symbol of the same name.
	 * @param form the implementation form
	 * @return the resolved form
	 */
	public synchronized LispVal resolveUnrecorded(LispVal form) {
		boolean savedProbing = this.probing;
		this.probing = true;
		try {
			return resolve(form);
		}
		finally {
			this.probing = savedProbing;
		}
	}

	/**
	 * Says whether the forms resolved from now on are a source the implementation has in
	 * the place of a system, or of a component of one. It spells the packages its names
	 * belong to and selects none, so what it leaves bare -- its lexicals -- reads into
	 * {@code cl-user}, where the source it stands for reads nothing: those names are not
	 * recorded there, neither found by {@code find-symbol} nor in the way of a
	 * {@code use-package}. What it reads into any other package is recorded as ever.
	 * @param substitute whether the forms to come are such a source
	 * @return whether the ones before were
	 */
	public synchronized boolean readingSubstitute(boolean substitute) {
		boolean before = this.substitute;
		this.substitute = substitute;
		return before;
	}

	/**
	 * Resolves a single top-level form against the current package state.
	 * @param form the form to resolve
	 * @return the resolved form
	 */
	public synchronized LispVal resolve(LispVal form) {
		this.copiesHeld++;
		try {
			return resolveTopLevelForm(form);
		}
		finally {
			releaseDatumCopies();
		}
	}

	/**
	 * Keeps what the quoted nodes became across every later call, for a caller resolving
	 * one program a form at a time on a resolver of its own.
	 */
	public synchronized void holdDatumCopies() {
		this.copiesHeld++;
	}

	private void releaseDatumCopies() {
		if (--this.copiesHeld == 0) {
			this.resolvedCopies.clear();
			this.implementationReadCopies.clear();
		}
	}

	/** The copies of the walk running now, for the current package. */
	private Copies copies() {
		return (this.implementationNamesOnly ? this.implementationReadCopies : this.resolvedCopies).under(current());
	}

	private LispVal resolveTopLevelForm(LispVal form) {
		// A token first reads through the current package's own nicknames, what the
		// reader does before it looks anything else up. What is not a token stays as it
		// is: a datum's symbols are symbols already, and the implementation's forms name
		// the packages they mean.
		if (!this.resolvingDatum && !this.probing) {
			form = readLocalNicknames(form);
		}
		if (form instanceof LispCons cons && cons.car() instanceof LispSymbol op) {
			String member = operatorMember(op);
			if (LispNames.IN_PACKAGE.equals(member)) {
				return resolveInPackage(cons);
			}
			if (LispNames.DEFPACKAGE.equals(member)) {
				return resolveDefpackage(cons);
			}
			// A literal top-level (uiop:define-package ...) / (mgl-pax:define-package
			// ...) is defpackage in the variant's clothing and is consumed exactly like
			// one: dbi's package headers and trivial-utf-8's opening form. The variant's
			// extra tolerance (redefining an existing package) and its extra clauses
			// (:use-reexport, :mix, ...) error loudly in resolveDefpackage until a
			// consumer needs them -- deny by default, like the rest of this subset.
			if (LispNames.DEFINE_PACKAGE.equals(member) && isDefinePackageOperator(op)) {
				return resolveDefpackage(cons, true);
			}
			// mgl-pax:defsection AUTOEXPORTS: each (SYMBOL LOCATIVE) entry of a section
			// body is exported from the current package at load time (mgl-pax's
			// documented default), and trivial-utf-8 has no other export mechanism --
			// its whole public API is exported by its @reference section. Which symbols
			// are external is a read/compile-time notion here, so the entries are
			// consumed into the export set on THIS pass; the form itself still resolves
			// and expands below (the stub macro defines the section variable).
			if ("DEFSECTION".equals(member) && isMglPaxOperator(op)) {
				consumeDefsectionExports(cons);
			}
			// A literal top-level call of a package function is consumed like in-package:
			// a package's use list, external symbols, imports and shadowing symbols are
			// read/compile-time notions here, so the call has to take effect on THIS
			// pass for the forms that follow -- and consuming it is what makes it work
			// on the compiled backends, which have no registry at runtime. A computed
			// argument leaves a runtime call (interpreter only), and so does a function
			// of the package's own under the name.
			if (isLiteralPackageCall(cons) && !callsOwnFunction(cons)) {
				LispVal consumed = switch (member) {
					case LispNames.USE_PACKAGE -> tryConsumeUsePackage(cons);
					case LispNames.UNUSE_PACKAGE -> tryConsumeUnusePackage(cons);
					case LispNames.EXPORT -> tryConsumeExport(cons, true);
					case LispNames.UNEXPORT -> tryConsumeExport(cons, false);
					case LispNames.IMPORT -> tryConsumeImport(cons, false);
					case LispNames.SHADOWING_IMPORT -> tryConsumeImport(cons, true);
					case LispNames.SHADOW -> tryConsumeShadow(cons);
					default -> tryConsumeUnintern(cons);
				};
				if (consumed != null) {
					return consumed;
				}
			}
			if (LispNames.OWN_SYMBOL.equals(member) && cons.cdr() instanceof LispCons nameCell
					&& nameCell.car() instanceof LispString name) {
				claimClExtensionName(name.value());
				return quotedSymbol(current());
			}
			if (LispNames.READ_SYMBOLS.equals(member)) {
				recordReadSymbols(cons);
				return quotedSymbol(current());
			}
			if (LispNames.IMAGE_PACKAGES.equals(member)) {
				applyImagePackages(cons);
				return quotedSymbol(current());
			}
			if (LispNames.PUSH_PACKAGE.equals(member)) {
				// The save needs no runtime counterpart: the run-time *package* already
				// holds the package this pass has current, and the restore below
				// re-assigns it explicitly.
				pushPackage();
				return quotedSymbol(current());
			}
			if (LispNames.POP_PACKAGE.equals(member)) {
				popPackage();
				return packageAssignment(current());
			}
			// The ASDF provenance brackets are consumed here too, so a marker never
			// survives into a backend as a call to an undefined %END-SYSTEM in whatever
			// package the spliced file selected. Unlike the package markers they carry no
			// state: the pruner reads them from the UNRESOLVED program (which is
			// index-aligned with the resolved copy) and drops them from its output.
			// The load-context brackets are consumed here for the same reason. They are
			// LOWERED (to assignments of *load-pathname*/*load-truename*) before this
			// pass runs, and only when the program reads either variable
			// (LispMacroExpander.lowerLoadContextMarkers); what reaches here is a
			// bracket that pass dropped -- or, in the CLI, one the macro expander
			// re-emitted verbatim on its way to that lowering.
			// The ASDF component brackets likewise: the compilers lower them before this
			// pass (compiler.SplicedComponentGroups), so what reaches here is a bracket
			// on its way to that lowering -- the macro-time evaluator's resolve, which
			// must neither replay nor rename it. The registry marks are lowered at the
			// end of the splice; the resolve ahead of that asks about definitions only.
			if (LispNames.BEGIN_SYSTEM.equals(member) || LispNames.END_SYSTEM.equals(member)
					|| LispNames.BEGIN_FILE.equals(member) || LispNames.END_FILE.equals(member)
					|| LispNames.ASDF_COMPONENT.equals(member) || LispNames.ASDF_COMPONENT_END.equals(member)
					|| LispNames.ASDF_SYSTEM_OP.equals(member) || LispNames.ASDF_REGISTRY_MARK.equals(member)
					|| LispNames.ASDF_FEATURES.equals(member)) {
				return quotedSymbol(current());
			}
			// The bundled-defstruct bookkeeping marker SURVIVES resolution -- unlike the
			// system brackets it carries a payload a later pass still needs: the pruner
			// splices the generated defuns ahead of its pruning, and
			// LispMacroExpander.expandTopLevelDefinitions consumes the marker to re-run
			// the expansion's registration side effects. The head stays verbatim; the
			// payload resolves like the top-level defstruct it stands for.
			if (LispNames.STRUCT_DEFINITION.equals(member) && cons.cdr() instanceof LispCons payloadCell) {
				return new LispCons(cons.car(), new LispCons(resolve(payloadCell.car()), LispNil.INSTANCE));
			}
			// A literal top-level (uiop:add-package-local-nickname 'nick 'pkg [scope])
			// is consumed like a defpackage clause: the forms after it read through the
			// nickname, on THIS pass. The compile paths' forms all read before any of
			// them runs, so the call also leaves the entry the run-time table gets when
			// it would have run. A computed call stays a call.
			if (LispNames.ADD_PACKAGE_LOCAL_NICKNAME.equals(member) && isUiopOperator(op)) {
				LispVal consumed = tryConsumeAddLocalNickname(cons);
				if (consumed != null) {
					return consumed;
				}
			}
			// (uiop:remove-package-local-nickname 'nick [scope]) is its undo, consumed
			// the same way.
			if (LispNames.REMOVE_PACKAGE_LOCAL_NICKNAME.equals(member) && isUiopOperator(op)) {
				LispVal consumed = tryConsumeRemoveLocalNickname(cons);
				if (consumed != null) {
					return consumed;
				}
			}
		}
		return resolveForm(form);
	}

	private boolean isUiopOperator(LispSymbol op) {
		PackageRegistry.QualifiedName qn = op.qualifiedName();
		return qn != null && UiopExports.isUiopFamily(this.registry.canonicalName(qn.pkg()));
	}

	/**
	 * Whether {@code op} is the {@code define-package} of one of the two packages that
	 * define the variant: {@code uiop} or {@code mgl-pax} (nickname {@code pax}). A bare
	 * one is a user symbol, except in a package that uses one of them.
	 */
	private boolean isDefinePackageOperator(LispSymbol op) {
		PackageRegistry.QualifiedName qn = implementationReading(op).qualifiedName();
		if (qn == null) {
			return false;
		}
		String pkg = this.registry.canonicalName(qn.pkg());
		return UiopExports.isUiopFamily(pkg) || LispNames.MGL_PAX_PKG.equals(pkg);
	}

	private boolean isMglPaxOperator(LispSymbol op) {
		PackageRegistry.QualifiedName qn = op.qualifiedName();
		return qn != null && LispNames.MGL_PAX_PKG.equals(this.registry.canonicalName(qn.pkg()));
	}

	/**
	 * Exports the entries of a literal top-level {@code (pax:defsection NAME (:title
	 * ...) "docs..." (SYMBOL LOCATIVE) ...)} from the current package: every body list
	 * whose head is a non-keyword symbol names an entry (section references included,
	 * like real mgl-pax); docstrings and keyword-led option lists are not entries.
	 */
	private void consumeDefsectionExports(LispCons cons) {
		List<LispVal> parts = cons.toList();
		List<String> names = new ArrayList<>();
		for (LispVal part : parts.subList(Math.min(2, parts.size()), parts.size())) {
			if (part instanceof LispCons entry && entry.car() instanceof LispSymbol entrySym && !entrySym.isKeyword()) {
				// The entry is read under the current package: a bare name is that
				// package's symbol, the spelling the reader would have given it.
				names.add(entrySym.qualifiedName() != null || entrySym.name().startsWith("#:") ? entrySym.name()
						: internSpellingOnly(entrySym.name()));
			}
		}
		if (!names.isEmpty()) {
			exportSymbols(names, current(), true);
		}
	}

	/**
	 * Consumes a literal {@code (uiop:add-package-local-nickname 'nick 'pkg [scope])}
	 * call: the scope package (the current one by default) gets the nickname, and the
	 * form becomes the scope package -- the function's return value -- or, in a compiled
	 * program, the table entry that stands for the call. Returns null when an argument is
	 * not a literal designator, or names a package only the run time can make: a call.
	 */
	private @Nullable LispVal tryConsumeAddLocalNickname(LispCons cons) {
		List<LispVal> parts = cons.toList();
		if (parts.size() < 3 || parts.size() > 4) {
			return null;
		}
		String nickname = literalDesignator(parts.get(1));
		String actual = literalDesignator(parts.get(2));
		String scope = parts.size() == 4 ? literalDesignator(parts.get(3)) : current();
		if (nickname == null || actual == null || scope == null) {
			return null;
		}
		if (leftToTheFunction(List.of(scope, actual))) {
			return null;
		}
		String pkg = addLocalNickname(nickname, actual, scope);
		if (this.inProgramResolution) {
			return nicknameEntry(pkg, nickname, this.registry.localNicknames(pkg).get(nickname));
		}
		return quotedSymbol(":" + packageKeywordName(pkg));
	}

	/**
	 * Consumes a literal {@code (uiop:remove-package-local-nickname 'nick [scope])} call:
	 * the scope package (the current one by default) loses the nickname, and the form
	 * becomes t or nil -- the function's return value -- or, in a compiled program, the
	 * table entry that stands for the call. Returns null when an argument is not a
	 * literal designator, or names a package only the run time can make: a call.
	 */
	private @Nullable LispVal tryConsumeRemoveLocalNickname(LispCons cons) {
		List<LispVal> parts = cons.toList();
		if (parts.size() < 2 || parts.size() > 3) {
			return null;
		}
		String nickname = literalDesignator(parts.get(1));
		String scope = parts.size() == 3 ? literalDesignator(parts.get(2)) : current();
		if (nickname == null || scope == null) {
			return null;
		}
		if (leftToTheFunction(List.of(scope))) {
			return null;
		}
		String pkg = findPackageName(scope);
		boolean removed = removeLocalNickname(nickname, scope);
		if (this.inProgramResolution) {
			return nicknameEntry(java.util.Objects.requireNonNull(pkg), nickname, null);
		}
		return removed ? LispTrue.INSTANCE : LispNil.INSTANCE;
	}

	/**
	 * {@code (%local-nickname-put "PACKAGE" "NICKNAME" "TARGET")}, or with a nil target
	 * the removal: what a literal directive leaves in a compiled program, for the table
	 * its run-time lookups read.
	 */
	private static LispVal nicknameEntry(String pkg, String nickname, @Nullable String target) {
		return new LispCons(new LispSymbol(LispNames.LOCAL_NICKNAME_PUT_INTERNAL),
				new LispCons(new LispString(packageKeywordName(pkg)), new LispCons(new LispString(nickname),
						new LispCons(target == null ? LispNil.INSTANCE : new LispString(target), LispNil.INSTANCE))));
	}

	/**
	 * {@code (%local-nickname-define "PACKAGE" '(("NICKNAME" . "TARGET") ...))}: what a
	 * {@code defpackage} leaves in a compiled program whose package has nicknames, or had
	 * some before this definition took them away.
	 */
	private static LispVal nicknameDefinition(String pkg, Map<String, String> table) {
		LispVal rows = LispNil.INSTANCE;
		List<Map.Entry<String, String>> entries = new ArrayList<>(table.entrySet());
		for (int i = entries.size() - 1; i >= 0; i--) {
			rows = new LispCons(
					new LispCons(new LispString(entries.get(i).getKey()), new LispString(entries.get(i).getValue())),
					rows);
		}
		return new LispCons(new LispSymbol(LispNames.LOCAL_NICKNAME_DEFINE_INTERNAL),
				new LispCons(new LispString(packageKeywordName(pkg)), new LispCons(
						new LispCons(ReaderSymbols.QUOTE, new LispCons(rows, LispNil.INSTANCE)), LispNil.INSTANCE)));
	}

	/**
	 * Consumes a literal top-level {@code (use-package PACKAGES [PACKAGE])} call: widens
	 * the use list of the target package (the current one by default) and returns
	 * {@code t}, the standard function's return value. Returns null when an argument is
	 * not a literal designator -- a runtime call only the interpreter can serve.
	 */
	private @Nullable LispVal tryConsumeUsePackage(LispCons cons) {
		List<LispVal> parts = cons.toList();
		if (parts.size() < 2 || parts.size() > 3) {
			// Not consumable, and not this pass's error to raise: the arity belongs to
			// the FUNCTION, which signals a catchable program-error.
			return null;
		}
		List<String> used = literalDesignatorList(parts.get(1));
		String target = current();
		if (parts.size() == 3) {
			target = literalDesignator(parts.get(2));
		}
		if (used == null || target == null || leftToTheFunction(used) || leftToTheFunction(List.of(target))) {
			return null;
		}
		usePackage(used, target);
		return LispTrue.INSTANCE;
	}

	/**
	 * Whether a package directive is a call for its function to answer: one that names a
	 * package that does not exist, held by the program as data or in a compiled program
	 * that can make the package at run time. The function signals the
	 * {@code package-error} a handler catches where the package does not exist then
	 * either; any other directive of the source ends the read.
	 */
	private boolean leftToTheFunction(List<String> packages) {
		return packages.stream().anyMatch(name -> findPackageName(name) == null)
				&& (this.resolvingDatum || this.runtimePackagesMutable || programAheadMutatesPackages());
	}

	/**
	 * Consumes a literal top-level {@code (unuse-package PACKAGES [PACKAGE])} call: the
	 * named packages leave the target's use list and the form becomes {@code t}, the
	 * standard function's return value. Returns null when an argument is not a literal
	 * designator -- a runtime call the interpreter (and the compiled backends' prelude
	 * defun) serve instead.
	 */
	private @Nullable LispVal tryConsumeUnusePackage(LispCons cons) {
		List<LispVal> parts = cons.toList();
		if (parts.size() < 2 || parts.size() > 3) {
			// Not consumable, and not this pass's error to raise: the arity belongs to
			// the FUNCTION, which signals a catchable program-error -- what
			// (signals-error (unuse-package) program-error) asks for.
			return null;
		}
		List<String> used = literalDesignatorList(parts.get(1));
		String target = current();
		if (parts.size() == 3) {
			target = literalDesignator(parts.get(2));
		}
		if (used == null || target == null || leftToTheFunction(used) || leftToTheFunction(List.of(target))) {
			return null;
		}
		unusePackage(used, target);
		return LispTrue.INSTANCE;
	}

	/**
	 * Consumes a literal top-level {@code (export SYMBOLS [PACKAGE])} -- or its
	 * {@code unexport} inverse -- call: rewrites the target package's external set and
	 * returns {@code t}, the standard functions' return value. Returns null when an
	 * argument is not literal (a runtime call only the interpreter can serve).
	 */
	private @Nullable LispVal tryConsumeExport(LispCons cons, boolean export) {
		List<LispVal> parts = cons.toList();
		if (parts.size() < 2 || parts.size() > 3) {
			return null;
		}
		String target = current();
		if (parts.size() == 3) {
			target = literalDesignator(parts.get(2));
		}
		if (target == null || leftToTheFunction(List.of(target))) {
			return null;
		}
		List<String> names = literalSymbolSpellings(parts.get(1), target);
		if (names == null) {
			return null;
		}
		exportSymbols(names, target, export);
		return LispTrue.INSTANCE;
	}

	/**
	 * The symbol spellings a literal SYMBOL-list argument of {@code export} /
	 * {@code unexport} / {@code import} names -- a quoted symbol or a quoted list of them
	 * -- resolved the way the reader resolved them: a bare symbol is the CURRENT
	 * package's (its accessible symbol of that name, or a fresh own one), a qualified one
	 * is what it spells. A keyword, an uninterned symbol or a string is not a symbol of
	 * any package; it names the target's own symbol, the permissive reading the
	 * name-based export always had. Null when the argument is not literal (a runtime call
	 * only the interpreter can serve) or no list of symbols (the function signals).
	 */
	private @Nullable List<String> literalSymbolSpellings(LispVal arg, String targetPackage) {
		LispVal datum = arg;
		if (arg instanceof LispCons cons && cons.car() instanceof LispSymbol q && LispNames.QUOTE.equals(q.name())
				&& cons.cdr() instanceof LispCons rest && rest.cdr() instanceof LispNil) {
			datum = rest.car();
		}
		else if (!(arg instanceof LispString)) {
			return null;
		}
		if (datum instanceof LispCons list && !list.isProperList()) {
			return null;
		}
		// NIL here is the empty list of symbols; only as an element is it the symbol.
		List<LispVal> elements = datum instanceof LispNil ? List.of()
				: datum instanceof LispCons list ? list.toList() : List.of(datum);
		String target = designatedPackage(targetPackage);
		List<String> spellings = new ArrayList<>(elements.size());
		for (LispVal element : elements) {
			switch (element) {
				case LispString str -> spellings.add(ownSpellingOf(target, str.value()));
				case LispSymbol sym when sym.isKeyword() ->
					spellings.add(ownSpellingOf(target, sym.name().substring(1)));
				case LispSymbol sym when sym.name().startsWith("#:") ->
					spellings.add(ownSpellingOf(target, sym.name().substring(2)));
				case LispSymbol sym -> {
					PackageRegistry.QualifiedName qualified = sym.qualifiedName();
					if (!this.resolvingDatum && qualified != null && findGlobalPackageName(qualified.pkg()) == null) {
						// The source names a symbol of a package it cannot read one in.
						throw new LispPackageException("No such package: " + qualified.pkg());
					}
					spellings.add(qualified != null ? sym.name() : internSpellingOnly(sym.name()));
				}
				case LispTrue ignored -> spellings.add("T");
				case LispNil ignored -> spellings.add("NIL");
				default -> {
					return null;
				}
			}
		}
		return spellings;
	}

	/** The spelling of a package's own symbol, the package given as a designator. */
	private String ownSpellingOf(String pkg, String name) {
		return LispNames.CL_USER_PKG.equals(pkg) || LispNames.CL_PKG.equals(pkg) ? LispSymbol.clUserSpelling(name)
				: PackageRegistry.qualifyInternal(pkg, name);
	}

	/**
	 * Makes the named symbols external (or, with {@code export} false, internal again) in
	 * the target package -- the shared machinery behind the
	 * {@code export}/{@code unexport} directives and their interpreter-side runtime
	 * functions. A name the package does not define but INHERITS through its use list is
	 * re-exported through the same import redirect {@code defpackage}'s {@code :export}
	 * clause records, so the exported symbol stays the used package's one rather than a
	 * fresh symbol of the same name.
	 * <p>
	 * The symbol has to be accessible in the target (CLHS: a {@code package-error}
	 * otherwise): one the package owns is, whether or not the member table knows it yet
	 * -- a backend's resolution records no symbol it only READ (see
	 * {@link #recordsReadSymbols}) -- so a symbol homed in the target is taken on its
	 * spelling alone, and it is symbols homed ELSEWHERE that must be imported or
	 * inherited. Two name conflicts signal the same way: a different symbol of that name
	 * already accessible in the target, and a package USING the target that has its own
	 * symbol of that name present (not shadowing). Every such failure is a
	 * {@link RuntimePackageException}, which the runtime functions turn into a catchable
	 * {@code package-error}.
	 * @param names the symbol spellings to export ({@code pkg::name} / {@code pkg:name},
	 * or a bare name for a {@code cl}/{@code cl-user} symbol; a plain STRING names the
	 * target's own symbol)
	 * @param targetPackage the package whose external set changes
	 * @param export true to export, false to unexport
	 * @throws RuntimePackageException when a symbol is not accessible in the target or
	 * the export creates a name conflict
	 */
	public synchronized void exportSymbols(List<String> names, String targetPackage, boolean export) {
		String target = operandPackage(targetPackage);
		String operator = export ? LispNames.EXPORT : LispNames.UNEXPORT;
		if ("keyword".equals(target)) {
			for (String spelled : names) {
				if (!target.equals(homeOf(spelled))) {
					throw notAccessible(operator, spelled, target);
				}
			}
			return;
		}
		LispPackage pkg = this.registry.get(target);
		// Pin the spelling before the accessibility changes: from here on the package's
		// symbols keep the colon they were declared with, whichever way the external set
		// moves (see declaredExternals).
		this.declaredExternals.putIfAbsent(target, Set.copyOf(pkg.externals()));
		this.readings.forget();
		Set<String> externals = new HashSet<>(pkg.externals());
		Set<String> owned = new HashSet<>(pkg.symbols());
		Map<String, String> imports = new HashMap<>(pkg.imports());
		for (String spelled : names) {
			SymbolId id = symbolId(spelled);
			String name = id.name();
			boolean foreign = id.home() != null && !id.home().equals(target);
			Accessible accessible = accessibleIn(target, name, s -> false);
			if (foreign && (accessible == null || !sameSymbol(accessible.spelling(), id))) {
				if (accessible == null) {
					throw notAccessible(operator, spelled, target);
				}
				throw new RuntimePackageException(
						operator + ": the symbol " + spelled + " conflicts with " + accessible.spelling()
								+ ", which is accessible in package " + target.toUpperCase(java.util.Locale.ROOT),
						target);
			}
			if (!export) {
				// unexport leaves the symbol PRESENT, just no longer external; an
				// inherited one is not the target's to unexport and is left alone (SBCL).
				if (accessible == null || !LispNames.STATUS_INHERITED.equals(accessible.status())) {
					externals.remove(name);
				}
				continue;
			}
			SymbolId exported = new SymbolId(target, name);
			if (accessible != null && LispNames.STATUS_INHERITED.equals(accessible.status())) {
				// An inherited symbol becomes present (an import redirect to its home)
				// before it is exported -- in CL the very same symbol object, so a user
				// of the target inherits the home's symbol, not a fresh one.
				exported = symbolId(accessible.spelling());
				imports.put(name, java.util.Objects.requireNonNull(exported.home()));
			}
			else if (accessible != null && imports.containsKey(name)) {
				exported = symbolId(accessible.spelling());
			}
			for (String user : this.registry.designatorTable().values()) {
				if (user.equals(target) || !this.registry.contains(user)) {
					continue;
				}
				LispPackage using = this.registry.get(user);
				if (!using.uses(target) || using.shadows(name)) {
					continue;
				}
				Accessible present = presentIn(user, name);
				if (present != null && !sameSymbol(present.spelling(), exported)) {
					throw new RuntimePackageException(
							operator + ": the symbol " + spelled + " conflicts with " + present.spelling()
									+ ", which is present in package " + user.toUpperCase(java.util.Locale.ROOT)
									+ ", a user of " + target.toUpperCase(java.util.Locale.ROOT),
							target);
				}
			}
			externals.add(name);
			owned.add(name);
			this.registry.rehome(target, name);
		}
		this.registry.define(new LispPackage(pkg.name(), pkg.useList(), Set.copyOf(owned), Set.copyOf(externals),
				Map.copyOf(imports), pkg.shadows()));
	}

	private static RuntimePackageException notAccessible(String operator, String spelled, String target) {
		return new RuntimePackageException(operator + ": the symbol " + spelled + " is not accessible in package "
				+ target.toUpperCase(java.util.Locale.ROOT), target);
	}

	/**
	 * The package an operator changes or uses, by its canonical name, with the
	 * {@code keyword} pseudo-package among them: every operator below has an answer for
	 * it. It holds a symbol of every name, all external, and keeps no table, so nothing
	 * an operator does to it changes it.
	 * @throws LispPackageException when the designator names no package
	 */
	private String operandPackage(String designator) {
		String pkg = findPackageName(designator);
		if (pkg == null) {
			throw new LispPackageException("No such package: " + designator);
		}
		return pkg;
	}

	/**
	 * A symbol's identity for the package operators: its home package (the canonical
	 * registered name; {@code keyword}; null for an uninterned symbol) and its member
	 * name. Two spellings of one symbol ({@code pkg:name} and {@code pkg::name}) have the
	 * same id, which is what the conflict checks compare.
	 */
	private record SymbolId(@Nullable String home, String name) {
	}

	private SymbolId symbolId(String spelling) {
		return new SymbolId(homeOf(spelling), LispSymbol.memberName(spelling));
	}

	private boolean sameSymbol(String spelling, SymbolId id) {
		SymbolId other = symbolId(spelling);
		return other.name().equals(id.name()) && java.util.Objects.equals(other.home(), id.home());
	}

	/**
	 * The home package a spelling names, before any {@code unintern} is considered: the
	 * qualifier of a qualified spelling (resolved to the registered name when the
	 * registry knows it), {@code keyword} for a keyword, {@code cl} for a standard name
	 * (the exported-only ones included), {@code cl-user} for any other bare name, one of
	 * the implementation's included, null for an uninterned ({@code #:}) symbol.
	 */
	private @Nullable String homeOf(String spelling) {
		if (spelling.startsWith("#:")) {
			return null;
		}
		if (spelling.startsWith(":")) {
			return "keyword";
		}
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(spelling);
		if (qn != null) {
			String found = findGlobalPackageName(qn.pkg());
			return found != null ? found : qn.pkg();
		}
		if (PackageRegistry.isClMemberName(spelling)) {
			String cl = findGlobalPackageName(LispNames.CL_PKG);
			return cl != null ? cl : LispNames.CL_PKG;
		}
		String clUser = findGlobalPackageName(LispNames.CL_USER_PKG);
		return clUser != null ? clUser : LispNames.CL_USER_PKG;
	}

	/**
	 * Imports the given symbols into the target package -- the {@code import} function
	 * and the {@code defpackage} {@code :import-from} clause's runtime twin. An import
	 * records a redirect from the member name to the symbol's home, so a bare reference
	 * in the target resolves to the home's spelling. A different symbol of the same name
	 * already PRESENT in the target (owned or imported, not merely inherited) is a name
	 * conflict and signals; the target's own symbol is a no-op, as in CL.
	 * @param spellings the symbol spellings to import
	 * @param targetPackage the package that gains the redirects
	 * @throws RuntimePackageException on a name conflict
	 */
	public synchronized void importSymbols(List<String> spellings, String targetPackage) {
		importInto(spellings, targetPackage, false);
	}

	/**
	 * What {@link #importSymbols} refuses one of the symbols for: a different symbol of
	 * the same name present in the target package.
	 * @param spelled the symbol's spelling
	 * @param targetPackage the package that is to gain the symbol
	 * @return the refusal, or null where the symbol can be imported
	 */
	public synchronized @Nullable RuntimePackageException importConflict(String spelled, String targetPackage) {
		String target = operandPackage(targetPackage);
		Accessible present = "keyword".equals(target) ? null : presentConflict(symbolId(spelled), target);
		return present == null ? null : importRefusal(spelled, present, target);
	}

	/** The symbol present in the target under the name of {@code id}, where another. */
	private @Nullable Accessible presentConflict(SymbolId id, String target) {
		Accessible present = presentIn(target, id.name());
		boolean own = id.home() == null || id.home().equals(target);
		return present != null && !sameSymbol(present.spelling(), own ? new SymbolId(target, id.name()) : id) ? present
				: null;
	}

	private static RuntimePackageException importRefusal(String spelled, Accessible present, String target) {
		return new RuntimePackageException(LispNames.IMPORT + ": the symbol " + spelled + " conflicts with "
				+ present.spelling() + ", which is present in package " + target.toUpperCase(java.util.Locale.ROOT),
				target);
	}

	/**
	 * Imports the given symbols into the target package SHADOWINGLY (the
	 * {@code shadowing-import} function): a present symbol of the same name is uninterned
	 * first -- an own one loses its home -- and each imported name joins the package's
	 * shadowing symbols, so it stays the accessible one whatever the use list later
	 * brings in.
	 * @param spellings the symbol spellings to import
	 * @param targetPackage the package that gains the redirects
	 */
	public synchronized void shadowingImportSymbols(List<String> spellings, String targetPackage) {
		importInto(spellings, targetPackage, true);
	}

	private void importInto(List<String> spellings, String targetPackage, boolean shadowing) {
		String target = operandPackage(targetPackage);
		if ("keyword".equals(target)) {
			return;
		}
		LispPackage pkg = this.registry.get(target);
		Set<String> owned = new HashSet<>(pkg.symbols());
		Set<String> externals = new HashSet<>(pkg.externals());
		Map<String, String> imports = new HashMap<>(pkg.imports());
		Set<String> shadows = new HashSet<>(pkg.shadows());
		for (String spelled : spellings) {
			SymbolId id = symbolId(spelled);
			String name = id.name();
			boolean own = id.home() == null || id.home().equals(target);
			Accessible present = presentConflict(id, target);
			if (present != null) {
				if (!shadowing) {
					throw importRefusal(spelled, present, target);
				}
				// shadowing-import uninterns the present symbol: an own one loses its
				// home, an imported one just its redirect; either way it stops being
				// external.
				if (!imports.containsKey(name)) {
					this.registry.markUnhomed(target, name);
				}
				owned.remove(name);
				imports.remove(name);
				externals.remove(name);
			}
			if (own) {
				// The package's own symbol (or an uninterned one, which CL homes here:
				// a spelling cannot change its home, so it becomes an own symbol).
				owned.add(name);
				this.registry.rehome(target, name);
			}
			else {
				String home = java.util.Objects.requireNonNull(id.home());
				// A symbol its home uninterned is no longer reachable through that home's
				// table, which may hold another symbol of the name by now (parenscript's
				// re-export: shadowing-import cl's symbol into the home, then the old one
				// into the next package); the redirect keeps the old spelling.
				imports.put(name, this.registry.isUnhomed(home, name) ? home : trueHome(home, name));
			}
			if (shadowing) {
				shadows.add(name);
			}
		}
		this.registry.define(new LispPackage(pkg.name(), pkg.useList(), Set.copyOf(owned), Set.copyOf(externals),
				Map.copyOf(imports), Set.copyOf(shadows)));
	}

	/**
	 * Makes the named symbols shadowing symbols of the target package (the {@code shadow}
	 * function): a name already present (owned or imported) is marked as is, any other is
	 * interned as a fresh own symbol first.
	 * @param names the symbol names
	 * @param targetPackage the package whose shadowing set grows
	 */
	public synchronized void shadowSymbols(List<String> names, String targetPackage) {
		String target = operandPackage(targetPackage);
		if ("keyword".equals(target)) {
			return;
		}
		LispPackage pkg = this.registry.get(target);
		Set<String> owned = new HashSet<>(pkg.symbols());
		Set<String> shadows = new HashSet<>(pkg.shadows());
		for (String name : names) {
			if (!pkg.imports().containsKey(name)) {
				if (!owned.contains(name) || this.registry.isUnhomed(target, name)) {
					this.registry.markRecorded(target, name);
				}
				owned.add(name);
				this.registry.rehome(target, name);
			}
			shadows.add(name);
		}
		this.registry.define(new LispPackage(pkg.name(), pkg.useList(), Set.copyOf(owned), pkg.externals(),
				pkg.imports(), Set.copyOf(shadows)));
	}

	/**
	 * Removes a symbol from the target package's member table (the {@code unintern}
	 * function): the package's own symbol loses its home
	 * ({@link PackageRegistry#markUnhomed}), an imported one only its redirect; either
	 * way it stops being external and shadowing. A symbol not present in the target --
	 * inherited, or homed elsewhere and not imported -- is left alone and answers false.
	 * Uninterning a shadowing symbol that hid two DIFFERENT inherited symbols of that
	 * name would leave a name conflict, so it signals instead and changes nothing. A
	 * keyword is present in {@code KEYWORD} and answers true, but stays: the next read
	 * would make it again.
	 * @param spelling the symbol spelling
	 * @param targetPackage the package to remove it from
	 * @return whether the symbol was present and has been removed
	 * @throws RuntimePackageException when the removal would uncover a name conflict
	 */
	public synchronized boolean uninternSymbol(String spelling, String targetPackage) {
		String target = operandPackage(targetPackage);
		SymbolId id = symbolId(spelling);
		if ("keyword".equals(target)) {
			return target.equals(id.home());
		}
		LispPackage pkg = this.registry.get(target);
		String name = id.name();
		String importHome = pkg.imports().get(name);
		boolean present;
		if (importHome != null) {
			present = id.home() != null && sameSymbol(homeSpelling(importHome, name), id);
		}
		else {
			// The package's own symbol, whether or not the table records it (a read-time
			// symbol is present in CL too).
			present = id.home() != null && id.home().equals(target) && !this.registry.isUnhomed(target, name);
		}
		if (!present) {
			return false;
		}
		if (pkg.shadows(name)) {
			Set<String> uncovered = new LinkedHashSet<>();
			for (String used : pkg.useList()) {
				Accessible inherited = inheritedFrom(used, name);
				if (inherited != null) {
					SymbolId candidate = symbolId(inherited.spelling());
					uncovered.add(candidate.home() + "::" + candidate.name());
				}
			}
			if (uncovered.size() > 1) {
				throw new RuntimePackageException(LispNames.UNINTERN + ": uninterning " + spelling + " from package "
						+ target.toUpperCase(java.util.Locale.ROOT) + " would leave a name conflict between "
						+ String.join(" and ", uncovered), target);
			}
		}
		Set<String> owned = new HashSet<>(pkg.symbols());
		Set<String> externals = new HashSet<>(pkg.externals());
		Map<String, String> imports = new HashMap<>(pkg.imports());
		Set<String> shadows = new HashSet<>(pkg.shadows());
		owned.remove(name);
		externals.remove(name);
		imports.remove(name);
		shadows.remove(name);
		if (importHome == null) {
			this.registry.markUnhomed(target, name);
			this.registry.unrecord(target, name);
		}
		this.registry.define(new LispPackage(pkg.name(), pkg.useList(), Set.copyOf(owned), Set.copyOf(externals),
				Map.copyOf(imports), Set.copyOf(shadows)));
		return true;
	}

	/**
	 * The shadowing symbols of a package (the {@code package-shadowing-symbols}
	 * function), as canonical spellings in name order: the {@code defpackage}
	 * {@code :shadow} / {@code :shadowing-import-from} names and the runtime
	 * {@code shadow} / {@code shadowing-import} ones, each spelled as the symbol the
	 * package makes accessible under it.
	 * @param packageDesignator the package name as given (any case, nickname allowed)
	 * @return the shadowing symbols' spellings
	 * @throws LispPackageException when no such package exists
	 */
	public synchronized List<String> shadowingSymbols(String packageDesignator) {
		String pkg = findPackageName(packageDesignator);
		if (pkg == null) {
			throw new LispPackageException("No such package: " + packageDesignator);
		}
		return shadowingSymbolsOf(pkg);
	}

	private List<String> shadowingSymbolsOf(String pkg) {
		if ("keyword".equals(pkg)) {
			return List.of();
		}
		LispPackage p = this.registry.get(pkg);
		List<String> names = new ArrayList<>(p.shadows());
		java.util.Collections.sort(names);
		List<String> out = new ArrayList<>(names.size());
		for (String name : names) {
			String home = p.imports().get(name);
			out.add(home != null ? homeSpelling(home, name) : ownSpelling(pkg, name));
		}
		return out;
	}

	/**
	 * Consumes a literal top-level {@code (import SYMBOLS [PACKAGE])} call: records the
	 * import redirects in the target package and returns {@code t}, the standard
	 * function's return value. Returns null when an argument is not literal (a runtime
	 * call only the interpreter can serve).
	 */
	private @Nullable LispVal tryConsumeImport(LispCons cons, boolean shadowing) {
		List<LispVal> parts = cons.toList();
		if (parts.size() < 2 || parts.size() > 3) {
			return null;
		}
		String target = current();
		if (parts.size() == 3) {
			target = literalDesignator(parts.get(2));
		}
		if (target == null || leftToTheFunction(List.of(target))) {
			return null;
		}
		List<String> names = literalSymbolSpellings(parts.get(1), target);
		if (names == null) {
			return null;
		}
		importInto(names, target, shadowing);
		return LispTrue.INSTANCE;
	}

	/**
	 * Consumes a literal top-level {@code (shadow NAMES [PACKAGE])} call: the names
	 * become shadowing symbols of the target package and the form becomes {@code t}, the
	 * standard function's return value. Returns null when an argument designates no
	 * string (the function signals) or names no package yet.
	 */
	private @Nullable LispVal tryConsumeShadow(LispCons cons) {
		List<LispVal> parts = cons.toList();
		if (parts.size() < 2 || parts.size() > 3) {
			return null;
		}
		List<String> names = literalNames(parts.get(1));
		String target = parts.size() == 3 ? literalDesignator(parts.get(2)) : current();
		if (names == null || target == null || leftToTheFunction(List.of(target))) {
			return null;
		}
		// The names are read before the call runs: its symbols join the current package.
		resolveForm(parts.get(1));
		shadowSymbols(names, target);
		return LispTrue.INSTANCE;
	}

	/**
	 * Consumes a literal top-level {@code (unintern SYMBOL [PACKAGE])} call: the form
	 * becomes {@code t}, or {@code nil} when the symbol was not present in the target
	 * package. Returns null when an argument is no symbol (the function signals) or names
	 * no package yet.
	 */
	private @Nullable LispVal tryConsumeUnintern(LispCons cons) {
		List<LispVal> parts = cons.toList();
		if (parts.size() < 2 || parts.size() > 3) {
			return null;
		}
		String target = parts.size() == 3 ? literalDesignator(parts.get(2)) : current();
		if (target == null || leftToTheFunction(List.of(target))) {
			return null;
		}
		LispVal read = resolveForm(parts.get(1));
		String symbol = switch (read instanceof LispCons quote ? ((LispCons) quote.cdr()).car() : read) {
			case LispSymbol sym -> sym.name();
			case LispTrue ignored -> "T";
			case LispNil ignored -> "NIL";
			default -> null;
		};
		if (symbol == null) {
			return null;
		}
		return uninternSymbol(symbol, target) ? LispTrue.INSTANCE : LispNil.INSTANCE;
	}

	/**
	 * The names a literal designator of a list of string designators gives. Null when an
	 * element designates no string, or the list is dotted.
	 */
	private static @Nullable List<String> literalNames(LispVal arg) {
		LispVal datum = arg instanceof LispCons quote ? ((LispCons) quote.cdr()).car() : arg;
		if (datum instanceof LispCons list && !list.isProperList()) {
			return null;
		}
		List<LispVal> elements = datum instanceof LispNil ? List.of()
				: datum instanceof LispCons list ? list.toList() : List.of(datum);
		List<String> names = new ArrayList<>(elements.size());
		for (LispVal element : elements) {
			switch (element) {
				case LispSymbol sym -> names.add(sym.memberName());
				case LispString str -> names.add(str.value());
				case LispChar ch -> names.add(ch.display());
				case LispTrue ignored -> names.add("T");
				case LispNil ignored -> names.add("NIL");
				default -> {
					return null;
				}
			}
		}
		return names;
	}

	/**
	 * A literal package-designator LIST: a single designator, or a quoted list of them
	 * ({@code (use-package '(:a :b))} -- {@code use-package} takes a designator or a list
	 * of designators). Null when any element is not literal, or the list is dotted.
	 */
	private static @Nullable List<String> literalDesignatorList(LispVal arg) {
		LispVal datum = LispNil.INSTANCE;
		if (arg instanceof LispCons cons && cons.car() instanceof LispSymbol q && LispNames.QUOTE.equals(q.name())
				&& cons.cdr() instanceof LispCons rest && rest.cdr() instanceof LispNil) {
			// Only a QUOTED list is a designator list; an unquoted one is a call that
			// computes the argument, which this pass cannot see through.
			datum = rest.car();
		}
		if (datum instanceof LispCons list) {
			if (!list.isProperList()) {
				return null;
			}
			List<String> names = new ArrayList<>();
			for (LispVal element : list.toList()) {
				// The elements of a QUOTED list are data: a bare symbol names a package
				// there, so re-wrap it as the quoted shape literalDesignator accepts.
				String name = literalDesignator(element instanceof LispSymbol sym && !sym.isKeyword()
						? new LispCons(ReaderSymbols.QUOTE, new LispCons(sym, LispNil.INSTANCE)) : element);
				if (name == null) {
					return null;
				}
				names.add(name);
			}
			return names;
		}
		String single = literalDesignator(arg);
		return single == null ? null : List.of(single);
	}

	/**
	 * Adds the named packages to the use list of the target package -- the shared
	 * machinery behind the {@code use-package} directive and its interpreter-side runtime
	 * function. Only EXTERNAL symbols of a used package become visible unqualified (see
	 * {@link #resolveUnqualified}), and a package that is already used is a no-op, as in
	 * Common Lisp. A package that uses itself inherits nothing by it, and neither does
	 * one that uses {@code KEYWORD}, which holds no table of its symbols.
	 * @param used the package names to use (any case, nicknames allowed)
	 * @param targetPackage the package whose use list grows
	 * @throws RuntimePackageException when {@code KEYWORD} is to use a package (CLHS: it
	 * cannot be supplied): it holds a symbol of every name, so any name conflicts
	 */
	public synchronized void usePackage(List<String> used, String targetPackage) {
		String target = operandPackage(targetPackage);
		List<String> canonicals = used.stream().map(this::operandPackage).toList();
		if ("keyword".equals(target)) {
			if (!canonicals.isEmpty()) {
				throw new RuntimePackageException(LispNames.USE_PACKAGE + ": KEYWORD cannot use a package", target);
			}
			return;
		}
		LispPackage pkg = this.registry.get(target);
		List<String> useList = new ArrayList<>(pkg.useList());
		for (String canonical : canonicals) {
			for (String use : withImpliedUses(canonical)) {
				if (!useList.contains(use)) {
					useList.add(use);
				}
			}
		}
		// The use useGrayNames makes ahead of the program's own yields to them: the first
		// package of the list that exports a name wins.
		if (LispNames.CL_USER_PKG.equals(target) && useList.remove(LispNames.SB_GRAY_PKG)) {
			useList.add(LispNames.SB_GRAY_PKG);
		}
		this.registry.define(new LispPackage(pkg.name(), List.copyOf(useList), pkg.symbols(), pkg.externals(),
				pkg.imports(), pkg.shadows()));
	}

	/**
	 * Removes the named packages from the use list of the target package -- the
	 * {@code unuse-package} mirror of {@link #usePackage}, shared by the directive and
	 * its runtime function. A package that is not used is a no-op, as in Common Lisp; an
	 * unknown designator signals, like every other package operator here.
	 * @param used the package names to stop using (any case, nicknames allowed)
	 * @param targetPackage the package whose use list shrinks
	 */
	public synchronized void unusePackage(List<String> used, String targetPackage) {
		String target = operandPackage(targetPackage);
		List<String> canonicals = used.stream().map(this::operandPackage).toList();
		if ("keyword".equals(target)) {
			return;
		}
		LispPackage pkg = this.registry.get(target);
		List<String> useList = new ArrayList<>(pkg.useList());
		for (String canonical : canonicals) {
			// The implied uses go with the package that implied them (a use of
			// closer-common-lisp brought cl along), so the removal drops the same set
			// the addition added.
			useList.removeAll(withImpliedUses(canonical));
		}
		this.registry.define(new LispPackage(pkg.name(), List.copyOf(useList), pkg.symbols(), pkg.externals(),
				pkg.imports(), pkg.shadows()));
	}

	/**
	 * The use-list entries a use of the given package implies, the package itself first.
	 * {@code closer-common-lisp} is a flat re-export of the WHOLE {@code cl} package
	 * (overlaid with {@code closer-mop}), so using it must make the cl symbols visible
	 * unqualified exactly as {@code (:use :cl)} would -- and cl visibility is judged by a
	 * DIRECT use ({@link #currentUsesCl}, {@link #resolveQualified}'s inherited-cl
	 * branch), so the implication is recorded in the use list itself.
	 */
	private static List<String> withImpliedUses(String canonical) {
		if (LispNames.CLOSER_COMMON_LISP_PKG.equals(canonical)) {
			return List.of(canonical, LispNames.CL_PKG);
		}
		return List.of(canonical);
	}

	/** A literal package designator: a string, keyword/#: symbol, or quoted symbol. */
	private static @Nullable String literalDesignator(LispVal arg) {
		LispVal datum = arg;
		if (arg instanceof LispCons cons && cons.car() instanceof LispSymbol q && LispNames.QUOTE.equals(q.name())
				&& cons.cdr() instanceof LispCons rest && rest.cdr() instanceof LispNil) {
			datum = rest.car();
		}
		return switch (datum) {
			case LispString str -> str.value();
			case LispSymbol sym -> sym.name().startsWith("#:") ? sym.name().substring(2)
					: sym.name().startsWith(":") ? sym.name().substring(1) : datum == arg ? null : sym.memberName();
			default -> null;
		};
	}

	/**
	 * Whether a form is a call of a package function -- {@code use-package},
	 * {@code unuse-package}, {@code export}, {@code unexport}, {@code import},
	 * {@code shadowing-import}, {@code shadow} or {@code unintern} -- that computes no
	 * argument: what the resolver consumes at top level, unless the package has a
	 * function of its own under the name ({@link #callsOwnFunction}). One that computes
	 * an argument is a call like any other.
	 * @param form the form
	 * @return whether it is
	 */
	public static boolean isLiteralPackageCall(LispVal form) {
		if (!(form instanceof LispCons call && call.car() instanceof LispSymbol op && isPackageFunction(op)
				&& call.isProperList())) {
			return false;
		}
		for (LispVal tail = call.cdr(); tail instanceof LispCons cell; tail = cell.cdr()) {
			if (!isLiteral(cell.car())) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Whether a form is a call of a package function ({@link #isLiteralPackageCall}) that
	 * {@link #isLiteralPackageCall} does not take: one that computes an argument.
	 * @param form the form
	 * @return whether it is
	 */
	public static boolean isComputedPackageCall(LispVal form) {
		return form instanceof LispCons call && call.car() instanceof LispSymbol op && isPackageFunction(op)
				&& call.isProperList() && !isLiteralPackageCall(form);
	}

	private static boolean isPackageFunction(LispSymbol op) {
		return switch (operatorMember(op)) {
			case LispNames.USE_PACKAGE, LispNames.UNUSE_PACKAGE, LispNames.EXPORT, LispNames.UNEXPORT, LispNames.IMPORT,
					LispNames.SHADOWING_IMPORT, LispNames.SHADOW, LispNames.UNINTERN ->
				true;
			default -> false;
		};
	}

	/**
	 * Whether an argument evaluates to itself or is quoted. What a {@code #.} marker
	 * stands for is computed until the marker is resolved.
	 */
	private static boolean isLiteral(LispVal argument) {
		return switch (argument) {
			case LispCons quote -> quote.car() instanceof LispSymbol op && LispNames.QUOTE.equals(op.name())
					&& quote.cdr() instanceof LispCons datum && datum.cdr() instanceof LispNil
					&& !(datum.car() instanceof LispCons marker && marker.car() instanceof LispSymbol head
							&& LispNames.READ_EVAL.equals(head.name()));
			case LispSymbol sym -> sym.isKeyword() || sym.name().startsWith("#:");
			default -> true;
		};
	}

	/**
	 * Whether a call of a package function's name ({@link #isLiteralPackageCall}) calls
	 * another function here: the package has its own under the name, or uses no
	 * {@code cl} to read {@code cl}'s.
	 * @param form a form as read, or a datum's in {@link #resolveDatum}
	 * @return whether it does
	 */
	public synchronized boolean callsOwnFunction(LispVal form) {
		if (!(form instanceof LispCons call && call.car() instanceof LispSymbol op && isPackageFunction(op))) {
			return false;
		}
		PackageRegistry.QualifiedName written = op.qualifiedName();
		if (written == null && this.resolvingDatum) {
			// What an eval is handed has been read: a bare symbol is cl's.
			return false;
		}
		String member = operatorMember(op);
		LispPackage read = this.registry.find(written == null ? current() : this.registry.canonicalName(written.pkg()));
		if (read != null && read.shadows(member) && !read.imports().containsKey(member)) {
			// cl-user's own is spelled like cl's.
			return true;
		}
		boolean savedProbing = this.probing;
		this.probing = true;
		try {
			return !(resolveSymbolName(op) instanceof LispSymbol symbol && symbol.name().equals(member));
		}
		catch (LispPackageException ex) {
			// The call's own resolution reports it.
			return true;
		}
		finally {
			this.probing = savedProbing;
		}
	}

	/**
	 * Whether every argument of a form is a literal package designator: what makes a
	 * {@code uiop:add-package-local-nickname} or
	 * {@code uiop:remove-package-local-nickname} call a directive.
	 * @param form the call
	 * @return {@code true} when the resolver consumes the call at top level
	 */
	public static boolean hasLiteralDesignators(LispCons form) {
		for (LispVal tail = form.cdr(); tail instanceof LispCons cell; tail = cell.cdr()) {
			if (literalDesignator(cell.car()) == null) {
				return false;
			}
		}
		return true;
	}

	/**
	 * The current package name, as tracked across the forms resolved so far.
	 * @return the current package name
	 */
	public String currentPackageName() {
		return current();
	}

	/**
	 * Sets the current package to the given (canonicalized) name -- what the interpreter
	 * makes of an assignment of {@code *package*}, and of a binding of it once
	 * {@link #pushPackage} has saved the one it leaves, so a macro-time
	 * {@code (intern ...)} under the binding homes where CL would.
	 * @param name the package name (any case, nickname allowed)
	 */
	public synchronized void setCurrentPackage(String name) {
		String canonical = this.registry.canonicalName(PackageRegistry.canonicalBuiltinName(name));
		setCurrent(canonical);
	}

	/**
	 * Saves the current package on the internal stack. Called by the runtime {@code load}
	 * machinery (and via the {@code %push-package} marker on the compile path) before
	 * descending into a loaded file, so the file's internal {@code in-package} is scoped
	 * to the load and does not leak to the caller -- mirroring Common Lisp binding
	 * {@code *package*} for the duration of {@code load} -- and by the interpreter where
	 * a program binds {@code *package*} itself.
	 */
	public synchronized void pushPackage() {
		stack().addLast(current());
	}

	/**
	 * Restores the package saved by the matching {@link #pushPackage}. A pop without a
	 * prior push leaves the current package unchanged (defensive: the marker pairs are
	 * always balanced in practice).
	 */
	public synchronized void popPackage() {
		if (!stack().isEmpty()) {
			setCurrent(stack().removeLast());
		}
	}

	/**
	 * How many packages {@link #pushPackage} has saved and no {@link #popPackage} has
	 * restored yet.
	 * @return the depth of the saved-package stack
	 */
	public synchronized int packageStackDepth() {
		return stack().size();
	}

	/**
	 * Puts the saved-package stack and the current package back to what they were: what
	 * an evaluation that could not run its own restores (a stack overflow) leaves for the
	 * caller to undo.
	 * @param depth the depth {@link #packageStackDepth} answered then
	 * @param current the current package name then
	 */
	public synchronized void restorePackageState(int depth, String current) {
		while (stack().size() > depth) {
			stack().removeLast();
		}
		setCurrent(current);
	}

	/**
	 * Pops saved packages down to {@code depth} the way {@link #popPackage} does -- each
	 * pop puts back the package it saved -- and leaves the current package alone when no
	 * push is left over: what an in-program {@code handler-case} catch restores after a
	 * stack overflow, so an {@code in-package} the protected form ran stands.
	 * @param depth the saved-package stack depth to return to
	 */
	public synchronized void restorePackageStack(int depth) {
		while (stack().size() > depth) {
			setCurrent(stack().removeLast());
		}
	}

	/**
	 * Gives the calling thread a current package and a saved-package stack of its own
	 * until {@link #unbindThreadPackage}: what it resolves reads that package, an
	 * {@code in-package} it runs moves only that package, and another thread keeps its
	 * own -- an editor's requests, each naming the package it runs in, run at once.
	 * @param name the package (any case, nickname allowed), which must exist
	 * @return the binding the new one shadows, which {@link #unbindThreadPackage} puts
	 * back
	 * @throws LispPackageException when no such package exists
	 */
	public synchronized @Nullable Object bindThreadPackage(String name) {
		String pkg = findGlobalPackageName(name);
		if (pkg == null || "keyword".equals(pkg)) {
			throw new LispPackageException("No such package: " + name);
		}
		ThreadPackage previous = this.threadPackage.get();
		this.threadPackage.set(new ThreadPackage(pkg));
		if (previous == null) {
			this.threadBindings.incrementAndGet();
		}
		return previous;
	}

	/**
	 * Ends the calling thread's {@link #bindThreadPackage} binding, putting back the one
	 * it shadowed.
	 * @param previous what {@link #bindThreadPackage} answered
	 */
	public void unbindThreadPackage(@Nullable Object previous) {
		if (previous instanceof ThreadPackage outer) {
			this.threadPackage.set(outer);
			return;
		}
		if (this.threadPackage.get() != null) {
			this.threadPackage.remove();
			this.threadBindings.decrementAndGet();
		}
	}

	/** The current package: the calling thread's binding, else the shared one. */
	private String current() {
		if (this.threadBindings.get() != 0) {
			ThreadPackage bound = this.threadPackage.get();
			if (bound != null) {
				return bound.current;
			}
		}
		return this.currentPackage;
	}

	private void setCurrent(String name) {
		if (this.threadBindings.get() != 0) {
			ThreadPackage bound = this.threadPackage.get();
			if (bound != null) {
				bound.current = name;
				return;
			}
		}
		this.currentPackage = name;
	}

	private Deque<String> stack() {
		if (this.threadBindings.get() != 0) {
			ThreadPackage bound = this.threadPackage.get();
			if (bound != null) {
				return bound.stack;
			}
		}
		return this.packageStack;
	}

	private LispVal resolveInPackage(LispCons cons) {
		int length = cons.properLength();
		if (length != 2) {
			String wrong = (length < 0
					? LispNames.IN_PACKAGE + ClosRegistry.ARITY_VERB + ClosRegistry.arityExpectation(1, false)
							+ ClosRegistry.ARITY_MESSAGE_INFIX + "a non-list"
					: ClosRegistry.arityMessage(LispNames.IN_PACKAGE, 1, 1, length - 1));
			throw LispPackageException.programError(wrong);
		}
		List<LispVal> parts = cons.toList();
		String name = operandPackage(packageDesignator(LispNames.IN_PACKAGE, parts.get(1)));
		setCurrent(name);
		return packageAssignment("keyword".equals(name) ? "KEYWORD" : name);
	}

	/**
	 * The runtime half of a package switch: {@code (setq *package* :NAME)}. Common Lisp's
	 * {@code *package*} is a dynamic variable read when a form RUNS, so a defun that
	 * reads it (rove's {@code set-test}, alexandria's {@code maybe-intern}) must see the
	 * package current at CALL time, not the one this pass had current when the defun was
	 * resolved. Every top-level {@code in-package} (and the {@code %pop-package} restore
	 * of a spliced load) therefore assigns the run-time variable too; top-level forms run
	 * in resolution order, so the two states agree at every top-level point. The value is
	 * the package KEYWORD -- the same object {@code find-package} answers, so
	 * {@code (eq *package* (find-package ...))} holds and a hash keyed on packages works.
	 * The compile paths inject the {@code (defvar *package* :cl-user)} default only when
	 * the program READS the variable, and drop these assignments otherwise
	 * ({@code LispMacroExpander.injectMvSpillGlobal}); the interpreter's {@code setq} of
	 * {@code *package*} writes straight through to this resolver's current package.
	 */
	private static LispVal packageAssignment(String name) {
		return new LispCons(new LispSymbol(LispNames.SETQ), new LispCons(new LispSymbol(LispNames.PACKAGE_VAR),
				new LispCons(new LispSymbol(":" + name), LispNil.INSTANCE)));
	}

	/**
	 * Defines a package from a literal, top-level {@code (defpackage NAME
	 * (:use ...) (:export ...))} directive -- or, when one of that name already exists,
	 * MODIFIES it, merging the clauses into what is there (CLHS 11.1.2.1). Exported names
	 * become owned and external; symbols interned later (defuns under
	 * {@code (in-package NAME)}, free variables) are internal. Without a {@code :use}
	 * clause nothing is visible unqualified (like SBCL), so {@code (:use :cl)} must be
	 * spelled out. {@code :nicknames} registers alternate package names,
	 * {@code :import-from} maps the named symbols to their source package (resolution is
	 * textual, so an imported name simply resolves to the source package's canonical
	 * spelling), and {@code :documentation}/{@code :size} are accepted and ignored.
	 * {@code :shadow} records the named symbols so their unqualified uses inside the
	 * package resolve package-locally (see {@link #resolveUnqualified}).
	 * {@code :shadowing-import-from} (and any other clause) is an error.
	 */
	// The package a designator the program spelled names: the current package's own
	// nickname first, as find-package reads one, else the registered spelling.
	private String designatedPackage(String designator) {
		String local = this.registry.localNicknames(current()).get(designator);
		return local != null ? local : this.registry.canonicalName(designator);
	}

	// Whether the named package provides (owns or exports) the given symbol name --
	// the :import-from fold's oracle. cl is answered by the static symbol set, so
	// car/cdr compositions count too.
	private boolean sourceProvides(String packageName, String symbolName) {
		if (LispNames.CL_PKG.equals(packageName)) {
			return PackageRegistry.isClSymbol(symbolName);
		}
		LispPackage pkg = this.registry.get(packageName);
		return pkg.owns(symbolName) || pkg.exports(symbolName);
	}

	private LispVal resolveDefpackage(LispCons cons) {
		return resolveDefpackage(cons, false);
	}

	/**
	 * A literal {@code defpackage} below the top level of a program being compiled: the
	 * package is known when the program compiles, so it is defined then, as a top-level
	 * one is, and its spellings resolve in the forms after it (SBCL's {@code load} of the
	 * source reads them after the form ran; ANSI's {@code set-up-packages}). Where it
	 * stands the form answers the package -- or, in a program that can delete a package
	 * of its own, runs the definition again ({@code %defpackage-run}), which brings a
	 * deleted package back. A definition the compile path refuses is left to that run,
	 * which signals what the interpreter signals.
	 */
	private LispVal definedBelowTheTopLevel(LispCons cons) {
		LispVal value = null;
		String name = null;
		try {
			value = resolveDefpackage(cons);
			name = designator(LispNames.DEFPACKAGE, "a package name", cons.toList().get(1));
		}
		catch (LispPackageException ex) {
			// Left to the run below.
		}
		if (value != null && name != null && !this.programDeletesPackages) {
			LispVal pkg = new LispSymbol(":" + packageKeywordName(name));
			// A definition with local nicknames is the table entry that carries them.
			return SourceProvenance.inherit(cons,
					value instanceof LispSymbol ? value : new LispCons(new LispSymbol(LispNames.PROGN),
							new LispCons(value, new LispCons(pkg, LispNil.INSTANCE))));
		}
		List<LispVal> data = new ArrayList<>();
		for (LispVal part : cons.toList().subList(1, cons.toList().size())) {
			data.add(definitionDatum(part));
		}
		return SourceProvenance.inherit(cons,
				new LispCons(new LispSymbol(LispNames.DEFPACKAGE_RUN_INTERNAL),
						new LispCons(
								new LispCons(ReaderSymbols.QUOTE, new LispCons(properList(data), LispNil.INSTANCE)),
								LispNil.INSTANCE)));
	}

	// A defpackage's name or option as %defpackage-run reads it: every designator a
	// string, so the datum spells no symbol of the program's.
	private static LispVal definitionDatum(LispVal part) {
		if (part instanceof LispCons option && option.car() instanceof LispSymbol keyword && keyword.isKeyword()) {
			List<LispVal> out = new ArrayList<>();
			out.add(keyword);
			for (LispVal arg : option.toList().subList(1, option.toList().size())) {
				out.add(definitionDatum(arg));
			}
			return properList(out);
		}
		if (part instanceof LispSymbol || part instanceof LispString || part instanceof LispChar
				|| part instanceof LispNil || part instanceof LispTrue) {
			try {
				return new LispString(designator(LispNames.DEFPACKAGE, "a name", part));
			}
			catch (LispPackageException ex) {
				return part;
			}
		}
		return part;
	}

	/**
	 * Resolves a {@code defpackage} -- or, with {@code definePackageVariant} true, a
	 * consumed {@code uiop:define-package}/{@code mgl-pax:define-package} -- form. The
	 * variant additionally accepts {@code :use-reexport}, {@code :mix}, {@code :reexport}
	 * and {@code :mix-reexport}; its other extra clauses stay unsupported until a
	 * consumer needs them.
	 */
	private LispVal resolveDefpackage(LispCons cons, boolean definePackageVariant) {
		if (!(cons.cdr() instanceof LispCons packageArgs)) {
			String wrong = (cons.cdr() instanceof LispNil ? ClosRegistry.arityMessage(LispNames.DEFPACKAGE, 1, -1, 0)
					: LispNames.DEFPACKAGE + ClosRegistry.ARITY_VERB + ClosRegistry.arityExpectation(1, true)
							+ ClosRegistry.ARITY_MESSAGE_INFIX + "a non-list");
			throw LispPackageException.programError(wrong);
		}
		List<LispVal> parts = cons.toList();
		String name = designator(LispNames.DEFPACKAGE, "a package name", parts.get(1));
		validateDefpackageShape(packageArgs.cdr(), definePackageVariant);
		// CLHS 11.1.2.1: defpackage over an EXISTING package modifies it -- the new
		// definition is merged into what is already there rather than replacing it or
		// signalling. That is what lets a library declare a package rontolisp has
		// pre-seeded (upstream cl+ssl's own (defpackage :cl+ssl ...) over the seeded
		// CL+SSL, .kb/cffi.md) and what makes a file re-read in one session idempotent.
		// A name that is a NICKNAME of some other package is still refused: adjusting
		// through it would silently apply the definition to a package of a different
		// name.
		LispPackage existing = null;
		if (this.registry.contains(name)) {
			if (!this.registry.canonicalName(name).equals(name)) {
				throw DefpackageException.packageError("Package already exists: " + name, name);
			}
			existing = this.registry.get(name);
		}
		List<String> useList = existing == null ? new ArrayList<>() : new ArrayList<>(existing.useList());
		Set<String> exports = existing == null ? new HashSet<>() : new HashSet<>(existing.externals());
		List<String> nicknames = new ArrayList<>();
		Map<String, String> imports = existing == null ? new HashMap<>() : new HashMap<>(existing.imports());
		Map<String, String> shadowingImports = new HashMap<>();
		Set<String> shadows = existing == null ? new HashSet<>() : new HashSet<>(existing.shadows());
		Set<String> interned = new HashSet<>();
		List<List<LispVal>> localNicknames = new ArrayList<>();
		List<String> mixed = new ArrayList<>();
		for (LispVal clause : parts.subList(2, parts.size())) {
			if (!(clause instanceof LispCons clauseCons) || !(clauseCons.car() instanceof LispSymbol keyword)
					|| !keyword.isKeyword()) {
				throw new LispPackageException(
						LispNames.DEFPACKAGE + " expects (:use ...) / (:export ...) clauses, got " + clause.print());
			}
			List<LispVal> args = clauseCons.toList();
			switch (keyword.name()) {
				case LispNames.USE_KEYWORD -> {
					for (LispVal arg : args.subList(1, args.size())) {
						String named = designator(LispNames.USE_KEYWORD, "a package name", arg);
						String used = findPackageName(named);
						if (used == null) {
							throw DefpackageException.packageError("No such package: " + named, named);
						}
						for (String use : withImpliedUses(used)) {
							if (!useList.contains(use)) {
								useList.add(use);
							}
						}
					}
				}
				case LispNames.EXPORT_KEYWORD -> {
					for (LispVal arg : args.subList(1, args.size())) {
						exports.add(designator(LispNames.EXPORT_KEYWORD, "a symbol name", arg));
					}
				}
				case ":USE-REEXPORT" -> {
					// define-package only (dbi's package header): use the packages AND
					// re-export their external symbols. The exports ride the same
					// import-redirect the export-of-an-inherited-name pass below records,
					// so each re-exported name stays the used package's symbol.
					for (LispVal arg : args.subList(1, args.size())) {
						String used = designatedPackage(designator(":use-reexport", "a package name", arg));
						if (!this.registry.contains(used)) {
							throw DefpackageException.packageError("No such package: " + used, used);
						}
						for (String use : withImpliedUses(used)) {
							if (!useList.contains(use)) {
								useList.add(use);
							}
						}
						exports.addAll(this.registry.get(used).externals());
					}
				}
				// define-package only (coalton's package headers): :mix takes the
				// external
				// symbols of the packages without using them, an earlier package winning
				// a name two share (uiop's ensure-mix); :reexport exports them; and
				// :mix-reexport does both. The members are imported below, once every
				// shadow is known.
				case ":MIX", ":REEXPORT", ":MIX-REEXPORT" -> {
					for (LispVal arg : args.subList(1, args.size())) {
						String from = designatedPackage(designator(keyword.name(), "a package name", arg));
						// The package itself (generic-cl.sequence mixes its own name in):
						// uiop creates it first, and taking its own symbols changes
						// nothing.
						if (from.equals(name)) {
							continue;
						}
						if (!this.registry.contains(from)) {
							throw DefpackageException.packageError("No such package: " + from, from);
						}
						if (!":REEXPORT".equals(keyword.name())) {
							mixed.add(from);
						}
						if (!":MIX".equals(keyword.name())) {
							exports.addAll(this.registry.get(from).externals());
						}
					}
				}
				case LispNames.NICKNAMES_KEYWORD -> {
					for (LispVal arg : args.subList(1, args.size())) {
						String nickname = designator(LispNames.NICKNAMES_KEYWORD, "a package name", arg);
						// A nickname this same package already answers to is a
						// re-declaration, not a collision (a modifying defpackage
						// repeats its own :nicknames clause).
						if (this.registry.contains(nickname) && !this.registry.canonicalName(nickname).equals(name)) {
							throw DefpackageException.packageError("Package already exists: " + nickname, name);
						}
						nicknames.add(nickname);
					}
				}
				case LispNames.LOCAL_NICKNAMES_KEYWORD -> {
					// (:local-nicknames (nickname actual-package)...): they take effect
					// once the package exists, since one may name the package itself.
					for (LispVal arg : args.subList(1, args.size())) {
						if (!(arg instanceof LispCons pair) || pair.toList().size() != 2) {
							throw DefpackageException.programError(LispNames.LOCAL_NICKNAMES_KEYWORD
									+ " expects (nickname actual-package) pairs, got " + arg.print());
						}
						localNicknames.add(pair.toList());
					}
				}
				case LispNames.IMPORT_FROM_KEYWORD -> collectImportFrom(LispNames.IMPORT_FROM_KEYWORD, args, imports);
				// (:shadowing-import-from PKG name...): the import map is the FIRST
				// thing resolveUnqualified consults -- before the shadow set, the cl
				// symbol table and the use list -- so a recorded import already has
				// exactly the always-wins precedence CL gives a shadowing import. The
				// clauses share one collector; shadowing entries are merged LAST, so
				// they beat a plain :import-from of the same name (dbd-postgres takes
				// database-error-message/-code from cl-postgres-error over the ones its
				// use list inherits from dbi.error).
				case ":SHADOWING-IMPORT-FROM" -> collectImportFrom(":shadowing-import-from", args, shadowingImports);
				// (:intern name...): the names become the package's OWN symbols
				// without being external -- the pkg::name spelling reaches them and
				// pkg:name does not. Resolution here is textual, so owning a name is
				// exactly what the clause has to record.
				case ":INTERN" -> {
					for (LispVal arg : args.subList(1, args.size())) {
						interned.add(designator(":intern", "a symbol name", arg));
					}
				}
				// Metadata: accepted for portability, not recorded anywhere.
				case ":DOCUMENTATION", ":SIZE" -> {
				}
				case ":SHADOW" -> {
					// (:shadow name...): inside this package the names always resolve to
					// the package's own symbols, so a library can redefine a cl name
					// (cl-ppcre shadows digit-char-p and defconstant).
					for (LispVal arg : args.subList(1, args.size())) {
						String shadowed = designator(":shadow", "a symbol name", arg);
						// The designator reads upcased while a shadowed CL name's folded
						// references are lowercase ((:shadow #:defconstant) must catch
						// the bare defconstant the reader folds); non-CL names stay as
						// spelled, matching their equally-upcased references.
						String shadowedLower = shadowed.toLowerCase(java.util.Locale.ROOT);
						shadows.add(PackageRegistry.isClSymbol(shadowedLower) ? shadowedLower : shadowed);
					}
				}
				default -> throw DefpackageException
					.programError("Unsupported " + LispNames.DEFPACKAGE + " clause: " + keyword.name());
			}
		}
		// Shadowing imports win over plain imports of the same name (their whole
		// point) -- and they are shadowing symbols, so package-shadowing-symbols lists
		// them (the import map is consulted before the shadow set, so resolution does
		// not change).
		imports.putAll(shadowingImports);
		shadows.addAll(shadowingImports.keySet());
		for (String from : mixed) {
			for (String member : this.registry.get(from).externals()) {
				if (!shadows.contains(member)) {
					imports.putIfAbsent(member, trueHome(from, member));
				}
			}
		}
		// An :export of a name the package does not define but INHERITS through its use
		// list is a re-export of the used package's symbol -- in Common Lisp the very
		// same symbol object, so postmodern's (:use :s-sql) + (:export #:sql) exports
		// S-SQL:SQL rather than minting a POSTMODERN:SQL of its own. Resolution here is
		// textual, so record it as an import: both resolveUnqualified and
		// resolveQualified already redirect through that map to the source package.
		// A standard name is no exception: (:use :cl) + (:export #:car) exports CL's CAR.
		// Inside the package resolveUnqualified's isClSymbol branch already yields the
		// bare name, but pkg:car (resolveQualified) and a package inheriting it
		// (usedExport) only see this map. cl is asked first, as resolveUnqualified asks
		// it before the use list; a name an EXISTING package already owns stays its own
		// (a pre-seeded linalg:sin is not cl's).
		// A cl extension name (while) is the package's own unless another used package
		// exports it (PackageRegistry.isClExtensionName).
		boolean usesCl = useList.contains(LispNames.CL_PKG);
		for (String exported : exports) {
			if (shadows.contains(exported) || imports.containsKey(exported)) {
				continue;
			}
			if (usesCl && this.registry.get(LispNames.CL_PKG).exports(exported)
					&& !PackageRegistry.isClExtensionName(exported)) {
				if (existing == null || !existing.owns(exported)) {
					imports.put(exported, LispNames.CL_PKG);
				}
				continue;
			}
			for (String used : useList) {
				if (!LispNames.CL_PKG.equals(used) && isExternal(used, exported)) {
					imports.put(exported, trueHome(used, exported));
					break;
				}
			}
		}
		// CLHS defpackage: :intern runs AFTER :use, and "finds or creates" -- a name some
		// used package exports is found there (inherited), not minted as an own symbol.
		interned.removeIf(internedName -> useList.stream().anyMatch(used -> inheritedFrom(used, internedName) != null));
		Set<String> owned = new HashSet<>(exports);
		owned.addAll(shadows);
		owned.addAll(interned);
		if (existing != null) {
			owned.addAll(existing.symbols());
		}
		this.registry.define(new LispPackage(name, List.copyOf(useList), Set.copyOf(owned), Set.copyOf(exports),
				Map.copyOf(imports), Set.copyOf(shadows)));
		for (String nickname : nicknames) {
			this.registry.defineNickname(nickname, name);
		}
		// Unlike the rest of a definition over an existing package, its local nicknames
		// replace the package's, a definition without the clause included (SBCL).
		boolean hadLocalNicknames = !this.registry.localNicknames(name).isEmpty();
		this.registry.clearLocalNicknames(name);
		for (List<LispVal> pair : localNicknames) {
			try {
				addLocalNicknameIn(name, designator(LispNames.LOCAL_NICKNAMES_KEYWORD, "a package name", pair.get(0)),
						designator(LispNames.LOCAL_NICKNAMES_KEYWORD, "a package name", pair.get(1)));
			}
			catch (RuntimePackageException ex) {
				throw DefpackageException
					.packageError(java.util.Objects.requireNonNullElse(ex.getMessage(), LispNames.DEFPACKAGE), name);
			}
		}
		// Tier (see .kb/packages.md, "Runtime tier"): a defpackage the COMPILE path
		// resolves mints a read/compile-time package, because the backends bake its
		// spellings and deleting or renaming it would orphan them. The interpreter
		// resolves against the LIVE registry -- there is nothing baked -- so its
		// defpackage products join the runtime tier and delete-package/rename-package
		// accept them, which is what a program that defines a package, uses it and
		// tears it down again expects. A defpackage MODIFYING an existing package keeps
		// whatever tier that package already had.
		if (!this.inProgramResolution && existing == null) {
			this.registry.markRuntimePackage(name);
		}
		if (existing == null) {
			this.registry.markSealed(name);
		}
		if (this.inProgramResolution && (hadLocalNicknames || !localNicknames.isEmpty())) {
			return nicknameDefinition(name, this.registry.localNicknames(name));
		}
		// The value is the package, which at run time is its keyword -- the same object
		// make-package and find-package answer, so the three compare eq.
		return new LispSymbol(":" + packageKeywordName(name));
	}

	/**
	 * The {@code defpackage} checks CLHS puts on the FORM, before any package is looked
	 * up (SBCL makes them at macroexpansion): every option is a known keyword clause,
	 * {@code :size} and {@code :documentation} appear at most once with one argument, and
	 * the names of {@code :shadow}, {@code :shadowing-import-from}, {@code :import-from}
	 * and {@code :intern} are pairwise disjoint, as are those of {@code :intern} and
	 * {@code :export}. Each violation is a {@code program-error}; a clause or option list
	 * ended by a dotted tail (SBCL's {@code LIST} type-error) carries the tail.
	 */
	private static void validateDefpackageShape(LispVal options, boolean definePackageVariant) {
		Map<String, Set<String>> names = new HashMap<>();
		Set<String> singletons = new HashSet<>();
		for (LispVal cursor = options;;) {
			if (cursor instanceof LispNil) {
				break;
			}
			if (!(cursor instanceof LispCons optionCell)) {
				throw LispPackageException
					.notAList("(" + LispNames.DEFPACKAGE + " ...) option list must be a proper list", cursor);
			}
			LispVal clause = optionCell.car();
			cursor = optionCell.cdr();
			if (!(clause instanceof LispCons clauseCons) || !(clauseCons.car() instanceof LispSymbol keyword)
					|| !keyword.isKeyword()) {
				throw DefpackageException.programError(
						LispNames.DEFPACKAGE + " expects (:use ...) / (:export ...) clauses, got " + clause.print());
			}
			String option = keyword.name();
			if (":SIZE".equals(option) || ":DOCUMENTATION".equals(option)) {
				if (!singletons.add(option)) {
					throw DefpackageException
						.programError(LispNames.DEFPACKAGE + ": can't specify " + option + " more than once");
				}
				if (clauseCons.properLength() != 2) {
					throw DefpackageException.programError(
							LispNames.DEFPACKAGE + ": " + option + " expects a single argument, got " + clause.print());
				}
				continue;
			}
			if (clauseCons.properLength() < 0) {
				throw LispPackageException.notAList(
						LispNames.DEFPACKAGE + " clause " + option + " must be a proper list",
						LispTrees.listEnd(clauseCons));
			}
			List<LispVal> args = clauseCons.toList();
			switch (option) {
				case ":SHADOW", ":INTERN", LispNames.EXPORT_KEYWORD -> collectNames(names, option, args, 1);
				case LispNames.IMPORT_FROM_KEYWORD, ":SHADOWING-IMPORT-FROM" -> collectNames(names, option, args, 2);
				case LispNames.USE_KEYWORD, LispNames.NICKNAMES_KEYWORD, LispNames.LOCAL_NICKNAMES_KEYWORD -> {
				}
				case ":USE-REEXPORT", ":MIX", ":REEXPORT", ":MIX-REEXPORT" -> {
					if (!definePackageVariant) {
						throw DefpackageException
							.programError("Unsupported " + LispNames.DEFPACKAGE + " clause: " + option);
					}
				}
				default -> throw DefpackageException
					.programError("Unsupported " + LispNames.DEFPACKAGE + " clause: " + option);
			}
		}
		String[][] disjoint = { { ":SHADOW", ":SHADOWING-IMPORT-FROM" }, { ":SHADOW", LispNames.IMPORT_FROM_KEYWORD },
				{ ":SHADOW", ":INTERN" }, { ":SHADOWING-IMPORT-FROM", LispNames.IMPORT_FROM_KEYWORD },
				{ ":SHADOWING-IMPORT-FROM", ":INTERN" }, { LispNames.IMPORT_FROM_KEYWORD, ":INTERN" },
				{ ":INTERN", LispNames.EXPORT_KEYWORD } };
		for (String[] pair : disjoint) {
			Set<String> common = new java.util.TreeSet<>(names.getOrDefault(pair[0], Set.of()));
			common.retainAll(names.getOrDefault(pair[1], Set.of()));
			if (!common.isEmpty()) {
				throw DefpackageException.programError(LispNames.DEFPACKAGE + ": parameters " + pair[0] + " and "
						+ pair[1] + " must be disjoint but have common elements " + common);
			}
		}
	}

	// The symbol names of one clause (from argument index `from`), keyed by option.
	private static void collectNames(Map<String, Set<String>> names, String option, List<LispVal> args, int from) {
		Set<String> into = names.computeIfAbsent(option, k -> new HashSet<>());
		for (LispVal arg : args.subList(Math.min(from, args.size()), args.size())) {
			into.add(designator(option.toLowerCase(java.util.Locale.ROOT), "a symbol name", arg));
		}
	}

	private static String packageDesignator(String context, LispVal designator) {
		return designator(context, "a package name", designator);
	}

	/**
	 * Collects an {@code (:import-from PKG name...)} / {@code (:shadowing-import-from
	 * PKG name...)} clause's names into {@code target} as import redirects to the source
	 * package.
	 */
	private void collectImportFrom(String clauseName, List<LispVal> args, Map<String, String> target) {
		if (args.size() < 2) {
			throw new LispPackageException(clauseName + " expects a package name");
		}
		String source = designatedPackage(designator(clauseName, "a package name", args.get(1)));
		if (!this.registry.contains(source)) {
			throw DefpackageException.packageError("No such package: " + source, source);
		}
		for (LispVal arg : args.subList(2, args.size())) {
			String member = designator(clauseName, "a symbol name", arg);
			// The upcase reader premise upcases the designator while a built-in source
			// package's canonical spellings are lowercase: fold when the lowercase
			// spelling is the one the source actually provides ((:import-from #:cl
			// #:car) imports car).
			String lower = member.toLowerCase(java.util.Locale.ROOT);
			if (!member.equals(lower) && sourceProvides(source, lower) && !sourceProvides(source, member)) {
				member = lower;
			}
			// Only a SEALED source answers "no such symbol": one source was read into
			// may hold names the reader interned and the table never saw.
			Accessible accessible = accessibleIn(source, member, spelling -> false);
			if (this.registry.isSealed(source) && accessible == null) {
				throw DefpackageException.missingSymbol(clauseName + ": no symbol named " + member + " in " + source,
						source, member);
			}
			String home = trueHome(source, member);
			if (this.registry.get(source).imports().containsKey(member)) {
				noteReExporterRead(source);
			}
			// A package this image made (runtime tier here) is one the compilers'
			// resolver
			// may hold sealed, having read none of what this image read into it.
			if (this.importedReadSymbols != null && home.equals(source) && this.registry.isRuntimePackage(source)
					&& (accessible == null || this.registry.isRecorded(source, member))) {
				this.importedReadSymbols.computeIfAbsent(source, k -> new java.util.TreeSet<>()).add(member);
			}
			target.put(member, home);
		}
	}

	/**
	 * Gives a package a nickname of its own for another package: the {@code defpackage}
	 * {@code :local-nicknames} clause and {@code uiop:add-package-local-nickname}. Inside
	 * that package the nickname is the first thing a package designator or a qualified
	 * token is read as, so it may be named like any other package.
	 * @param nickname the nickname, compared verbatim
	 * @param actual the target package as given
	 * @param scope the package getting the nickname as given
	 * @return the canonical name of the package that got it
	 * @throws RuntimePackageException when a designator names no package or the package
	 * cannot have that nickname
	 */
	public synchronized String addLocalNickname(String nickname, String actual, String scope) {
		String pkg = findPackageName(scope);
		if (pkg == null || "keyword".equals(pkg)) {
			throw new RuntimePackageException("No such package: " + scope, scope);
		}
		addLocalNicknameIn(pkg, nickname, actual);
		return pkg;
	}

	/**
	 * {@link #addLocalNickname} in a package given by its canonical name. A target is a
	 * global name, read through nobody's nicknames, and the refusals are SBCL's.
	 */
	private void addLocalNicknameIn(String pkg, String nickname, String actual) {
		String target = findGlobalPackageName(actual);
		if (target == null) {
			throw new RuntimePackageException("No such package: " + actual, actual);
		}
		String targetName = target.toUpperCase(java.util.Locale.ROOT);
		if (isReservedNickname(nickname)) {
			throw new RuntimePackageException(
					"Attempt to use " + nickname + " as a package local nickname (for " + targetName + ").",
					targetName);
		}
		String pkgName = pkg.toUpperCase(java.util.Locale.ROOT);
		if (nickname.equals(pkgName)) {
			throw new RuntimePackageException("Attempt to use " + nickname + " as a package local nickname (for "
					+ targetName + ") in package named globally " + nickname + ".", pkgName);
		}
		String existing = this.registry.localNicknames(pkg).get(nickname);
		if (existing != null && !existing.equals(target)) {
			throw new RuntimePackageException(
					"Cannot add " + nickname + " as local nickname for " + targetName + " in " + pkgName
							+ ": already nickname for " + existing.toUpperCase(java.util.Locale.ROOT) + ".",
					targetName);
		}
		this.registry.putLocalNickname(pkg, nickname, target);
		if (LispNames.CL_USER_PKG.equals(pkg)) {
			this.clUserNicknamed = true;
		}
	}

	/** The nicknames no package can have (SBCL's refusal). */
	private static boolean isReservedNickname(String nickname) {
		return LispNames.CL_PKG.equals(nickname) || "COMMON-LISP".equals(nickname) || "KEYWORD".equals(nickname);
	}

	/**
	 * Takes a nickname of its own away from a package:
	 * {@code uiop:remove-package-local-nickname}.
	 * @param nickname the nickname, compared verbatim
	 * @param scope the package as given
	 * @return {@code true} when the package had the nickname
	 * @throws RuntimePackageException when the scope names no package
	 */
	public synchronized boolean removeLocalNickname(String nickname, String scope) {
		String pkg = findPackageName(scope);
		if (pkg == null) {
			throw new RuntimePackageException("No such package: " + scope, scope);
		}
		return this.registry.putLocalNickname(pkg, nickname, null);
	}

	/**
	 * A package's own nicknames, in nickname order, each with the package it names as the
	 * name of that package's keyword.
	 * @param scope the package as given
	 * @return nickname to upcased target name
	 * @throws RuntimePackageException when the scope names no package
	 */
	public synchronized Map<String, String> localNicknames(String scope) {
		String pkg = findPackageName(scope);
		if (pkg == null) {
			throw new RuntimePackageException("No such package: " + scope, scope);
		}
		Map<String, String> out = new java.util.LinkedHashMap<>();
		this.registry.localNicknames(pkg).forEach(out::put);
		return out;
	}

	/**
	 * Reads a form the way the reader reads source with the current package current:
	 * every qualified token whose qualifier is one of the package's own nicknames comes
	 * back qualified by the package it names. Nothing else changes, cons identity
	 * included. A result that is read again reads the same, since a target that is itself
	 * one of the nicknames takes {@link PackageRegistry#GLOBAL_QUALIFIER}.
	 * @param form the form as read
	 * @return the form with its qualifiers read
	 */
	public synchronized LispVal readLocalNicknames(LispVal form) {
		Map<String, String> table = this.registry.localNicknames(current());
		return table.isEmpty() ? form : readThrough(form, table);
	}

	private static LispVal readThrough(LispVal form, Map<String, String> table) {
		return LispTrees.rewriteDatumSymbols(form, sym -> {
			String read = localNicknameSpelling(sym.name(), table);
			return read == null ? sym : new LispSymbol(read);
		});
	}

	/** The spelling a qualified token reads as, or null when no nickname applies. */
	private static @Nullable String localNicknameSpelling(String name, Map<String, String> table) {
		int colon = name.indexOf(':');
		if (colon <= 0 || name.startsWith("#:")) {
			return null;
		}
		String target = table.get(name.substring(0, colon));
		if (target == null) {
			return null;
		}
		if ("keyword".equals(target)) {
			return ":" + LispSymbol.memberName(name);
		}
		String spelled = target + name.substring(colon);
		return table.containsKey(target) ? PackageRegistry.GLOBAL_QUALIFIER + spelled : spelled;
	}

	/**
	 * The spelling a resolved symbol takes in a form the next pass reads again in the
	 * current package, so that it reads as the same symbol: a canonical bare name is
	 * {@code cl}'s or {@code cl-user}'s, which the package may read as another (see
	 * {@link #currentPackageRereadsClName}), and a qualifier may be one of the package's
	 * own nicknames ({@link PackageRegistry#GLOBAL_QUALIFIER}).
	 * @param symbol the resolved symbol
	 * @return the spelling to emit
	 */
	public synchronized String emittedSpelling(LispSymbol symbol) {
		String name = symbol.name();
		if (symbol.isKeyword() || name.startsWith("#:") || ReaderSymbols.contains(symbol)
				|| name.startsWith(LispLayout.STRUCT_TAG_PREFIX) || name.startsWith(LispLayout.CLASS_TAG_PREFIX)) {
			return name;
		}
		int colon = name.indexOf(':');
		if (colon > 0) {
			return this.registry.localNicknames(current()).containsKey(name.substring(0, colon))
					? PackageRegistry.GLOBAL_QUALIFIER + name : name;
		}
		if (!currentPackageRereadsClName(name)) {
			return name;
		}
		return PackageRegistry.isClSymbol(name) ? PackageRegistry.qualify(LispNames.CL_PKG, name)
				: PackageRegistry.qualifyInternal(LispNames.CL_USER_PKG, name);
	}

	/**
	 * The text of a symbol that keeps its qualifier in the current package: SBCL prints
	 * the package's own nickname for its home when it has one, the first in nickname
	 * order, so that what is printed reads back.
	 * @param text the {@code prin1} text, {@code HOME:NAME} or {@code HOME::NAME}
	 * @param colon the index of the qualifier's first colon
	 * @return the text to print
	 */
	public synchronized String printedQualifier(String text, int colon) {
		SortedMap<String, String> table = this.registry.localNicknames(current());
		if (table.isEmpty()) {
			return text;
		}
		String home = findGlobalPackageName(text.substring(0, colon));
		for (Map.Entry<String, String> entry : table.entrySet()) {
			if (entry.getValue().equals(home)) {
				return new LispSymbol(entry.getKey()).print() + text.substring(colon);
			}
		}
		return text;
	}

	/**
	 * Reads a form as far as a pass that runs ahead of the resolution has to tell its
	 * tokens, which matches the implementation's names by their spelling: one that names
	 * a symbol of a library's package comes back spelled as that symbol
	 * ({@code json-parse} in a package that uses {@code rontolisp}), and so does one that
	 * spells a standard name the current package reads as another symbol ({@code boundp}
	 * where it is shadowed). Every other token stays as read, and so does what
	 * {@link #resolve} leaves verbatim -- a package definition's clauses, a WIT
	 * directive's arguments, a wasm directive's options. Nothing is minted, and a result
	 * that is read again reads the same.
	 * @param form the form as read, no {@link #isReadPackageDirective package directive}
	 * @return the form, itself when it holds no such token
	 */
	public synchronized LispVal readImplementationNames(LispVal form) {
		boolean saved = this.implementationNamesOnly;
		this.implementationNamesOnly = true;
		try {
			return resolveForm(form);
		}
		finally {
			this.implementationNamesOnly = saved;
		}
	}

	/**
	 * Follows a top-level form's effect on what a token read after it is
	 * ({@link #readsClTOrNil}, {@link #readImplementationNames},
	 * {@link #readLocalNicknames}), in a resolver that reads nothing else, ahead of every
	 * pass: the compile paths' read, which reads a form before the forms ahead of it ran.
	 * It knows the packages the program's literal definitions and directives make, as
	 * spelled. A package it has no definition of -- a macro's, or one whose clauses it
	 * cannot read -- reads {@code cl}'s names, what every pass took them for before the
	 * read could tell; an {@code in-package} of it makes it up so. The resolvers after
	 * the read decide such a token from what they know, so only what this one is sure of
	 * may differ from that.
	 * @param form the top-level form
	 */
	public synchronized void followReadPackageDirective(LispVal form) {
		if (!isReadPackageDirective(form) || callsOwnFunction(form)) {
			return;
		}
		LispCons cons = (LispCons) form;
		LispSymbol op = (LispSymbol) cons.car();
		String member = operatorMember(op);
		if (LispNames.PROGN.equals(member) || LispNames.EVAL_WHEN.equals(member)) {
			for (LispVal part : topLevelMembers(cons, member)) {
				followReadPackageDirective(part);
			}
			return;
		}
		try {
			if (LispNames.IN_PACKAGE.equals(member) && cons.cdr() instanceof LispCons args) {
				makeUpPackage(designator(LispNames.IN_PACKAGE, "a package name", args.car()));
			}
			else if (LispNames.DEFPACKAGE.equals(member) || LispNames.DEFINE_PACKAGE.equals(member)) {
				cons = overKnownPackages(cons);
			}
			resolve(cons);
		}
		catch (RuntimeException ignored) {
			// The pass that reads the whole form reports what is wrong with it.
		}
	}

	/**
	 * Whether a top-level form can change what a token after it reads as
	 * ({@link #followReadPackageDirective}): a package definition, a selection of one, a
	 * directive over a package's symbols or its local nicknames, or a {@code progn} or
	 * {@code eval-when} holding one. A program none of whose forms is one reads every
	 * token in {@code cl-user}.
	 * @param form the top-level form
	 * @return whether the form is such a directive
	 */
	public static boolean isReadPackageDirective(LispVal form) {
		if (!(form instanceof LispCons cons && cons.car() instanceof LispSymbol op && cons.isProperList())) {
			return false;
		}
		String member = operatorMember(op);
		return switch (member) {
			case LispNames.PROGN, LispNames.EVAL_WHEN ->
				topLevelMembers(cons, member).stream().anyMatch(PackageResolver::isReadPackageDirective);
			// uiop's or mgl-pax's, whichever nickname qualifies it: the resolution asks.
			case LispNames.DEFINE_PACKAGE, LispNames.ADD_PACKAGE_LOCAL_NICKNAME,
					LispNames.REMOVE_PACKAGE_LOCAL_NICKNAME ->
				op.qualifiedName() != null;
			case LispNames.IN_PACKAGE, LispNames.DEFPACKAGE, LispNames.PUSH_PACKAGE, LispNames.POP_PACKAGE -> true;
			default -> isLiteralPackageCall(cons);
		};
	}

	/**
	 * The members of a top-level {@code progn} or {@code eval-when}, top-level forms too.
	 */
	private static List<LispVal> topLevelMembers(LispCons form, String member) {
		List<LispVal> parts = form.toList();
		return parts.subList(Math.min(parts.size(), LispNames.PROGN.equals(member) ? 1 : 2), parts.size());
	}

	/**
	 * Makes up the package a designator names when nothing has defined it yet: one that
	 * reads {@code cl}'s names.
	 */
	private void makeUpPackage(String designator) {
		if (findPackageName(designator) == null) {
			this.registry.define(new LispPackage(designator, List.of(LispNames.CL_PKG), Set.of(), Set.of()));
		}
	}

	/**
	 * A package definition as far as it can be read while a package it names has no
	 * definition yet -- a macro's, or one a WIT interface names: it uses {@code cl} in
	 * that one's place and imports nothing from it, and the package a local nickname
	 * names is made up.
	 */
	private LispCons overKnownPackages(LispCons definition) {
		List<LispVal> parts = new ArrayList<>();
		for (LispVal part : definition.toList()) {
			if (!(part instanceof LispCons clause && clause.car() instanceof LispSymbol keyword)) {
				parts.add(part);
				continue;
			}
			List<LispVal> args = clause.toList();
			switch (keyword.name()) {
				case LispNames.USE_KEYWORD -> {
					List<LispVal> known = new ArrayList<>(args);
					if (known.removeIf(arg -> arg != keyword && !namesKnownPackage(arg))) {
						known.add(new LispString(LispNames.CL_PKG));
					}
					parts.add(LispCons.rebuiltList(clause, known));
				}
				case LispNames.IMPORT_FROM_KEYWORD, ":SHADOWING-IMPORT-FROM" -> {
					if (args.size() > 1 && namesKnownPackage(args.get(1))) {
						parts.add(part);
					}
				}
				case LispNames.LOCAL_NICKNAMES_KEYWORD -> {
					for (LispVal pair : args.subList(1, args.size())) {
						if (pair instanceof LispCons nickname && nickname.cdr() instanceof LispCons target) {
							makeUpPackage(
									designator(LispNames.LOCAL_NICKNAMES_KEYWORD, "a package name", target.car()));
						}
					}
					parts.add(part);
				}
				default -> parts.add(part);
			}
		}
		return (LispCons) LispCons.rebuiltList(definition, parts);
	}

	private boolean namesKnownPackage(LispVal designator) {
		return findPackageName(designator(LispNames.USE_KEYWORD, "a package name", designator)) != null;
	}

	/**
	 * Creates a runtime-tier package (the {@code make-package} operator): an empty
	 * package with the given use list and nicknames, registered under the upcased name
	 * (the reader-canonical rule -- a runtime name behaves like a read one). The
	 * {@code :use} entries must name packages the registry already knows; a name or
	 * nickname colliding with any registered designator is refused, like
	 * {@code defpackage}'s.
	 * @param name the package name as given (any case)
	 * @param use the use-list entries as given (any case, nicknames allowed)
	 * @param nicknames the nicknames as given (any case)
	 * @return the canonical (upcased) package name
	 * @throws PackageNameTakenException when the name exists and is not the compile
	 * image's to answer once, or a nickname collides
	 * @throws RuntimePackageException when a use entry is unknown
	 */
	public synchronized String createRuntimePackage(String name, java.util.List<String> use,
			java.util.List<String> nicknames) {
		String canonical = name.toUpperCase(java.util.Locale.ROOT);
		if (canonical.isEmpty()) {
			throw new RuntimePackageException("MAKE-PACKAGE expects a package name", name);
		}
		if (namesPackage(canonical)) {
			// A package the compile image made by running this call, taken over from
			// that image's marker by a program read back in order: the call answers it
			// the first time it runs, as the compiled make-package does off the baked
			// table (.kb/packages.md, "The compile image's packages").
			if (this.registry.takeImagePackage(canonical)) {
				return canonical;
			}
			throw new PackageNameTakenException("MAKE-PACKAGE: package already exists: " + canonical, name);
		}
		java.util.List<String> useList = new java.util.ArrayList<>();
		for (String entry : use) {
			String used = findPackageName(entry);
			if (used == null) {
				throw new RuntimePackageException("MAKE-PACKAGE: no such package: " + entry, entry);
			}
			for (String implied : withImpliedUses(used)) {
				if (!useList.contains(implied)) {
					useList.add(implied);
				}
			}
		}
		java.util.List<String> canonicalNicknames = new java.util.ArrayList<>();
		for (String nickname : nicknames) {
			String nick = nickname.toUpperCase(java.util.Locale.ROOT);
			if (namesPackage(nick)) {
				throw new PackageNameTakenException("MAKE-PACKAGE: package already exists: " + nick, nickname);
			}
			canonicalNicknames.add(nick);
		}
		this.registry
			.define(new LispPackage(canonical, java.util.List.copyOf(useList), java.util.Set.of(), java.util.Set.of()));
		for (String nick : canonicalNicknames) {
			this.registry.defineNickname(nick, canonical);
		}
		this.registry.markRuntimePackage(canonical);
		this.registry.markSealed(canonical);
		return canonical;
	}

	/** Whether an upcased name is some package's already, {@code KEYWORD}'s included. */
	private boolean namesPackage(String upcased) {
		return "KEYWORD".equals(upcased) || this.registry.contains(upcased);
	}

	/**
	 * Deletes a runtime-tier package (the {@code delete-package} operator): the
	 * registration and its nicknames are dropped. Read/compile-time packages (built-ins
	 * and {@code defpackage} products) are immutable -- every backend resolved against
	 * them -- and an unknown designator names nothing to delete.
	 * @param designator the package designator as given (any case, nickname allowed)
	 * @return the deleted canonical package name
	 * @throws RuntimePackageException when no package answers or it is not runtime-tier
	 */
	public synchronized String deleteRuntimePackage(String designator) {
		String pkg = findPackageName(designator);
		if (pkg == null) {
			throw new RuntimePackageException("DELETE-PACKAGE: no such package: " + designator, designator);
		}
		String canonical = pkg;
		if (!this.registry.isRuntimePackage(canonical)) {
			throw new RuntimePackageException("DELETE-PACKAGE: cannot delete read/compile-time package: "
					+ canonical.toUpperCase(java.util.Locale.ROOT), designator);
		}
		this.registry.remove(canonical);
		return canonical;
	}

	/**
	 * Renames a runtime-tier package (the {@code rename-package} operator), replacing its
	 * nicknames with {@code newNicknames} (Common Lisp's replace rule -- the old
	 * nicknames are dropped even when the new list is empty).
	 * @param designator the package designator as given (any case, nickname allowed)
	 * @param newName the new package name as given (any case)
	 * @param newNicknames the replacement nicknames as given (any case)
	 * @return the new canonical package name
	 * @throws RuntimePackageException when no package answers, it is not runtime-tier, or
	 * the new name (or a nickname) collides with a different package
	 */
	public synchronized String renameRuntimePackage(String designator, String newName,
			java.util.List<String> newNicknames) {
		String pkg = findPackageName(designator);
		if (pkg == null) {
			throw new RuntimePackageException("RENAME-PACKAGE: no such package: " + designator, designator);
		}
		String canonical = pkg;
		if (!this.registry.isRuntimePackage(canonical)) {
			throw new RuntimePackageException("RENAME-PACKAGE: cannot rename read/compile-time package: "
					+ canonical.toUpperCase(java.util.Locale.ROOT), designator);
		}
		String renamed = newName.toUpperCase(java.util.Locale.ROOT);
		if (renamed.isEmpty()) {
			throw new RuntimePackageException("RENAME-PACKAGE expects a new package name", newName);
		}
		if (!renamed.equals(canonical) && namesPackage(renamed)) {
			throw new RuntimePackageException("RENAME-PACKAGE: package already exists: " + renamed, newName);
		}
		java.util.List<String> canonicalNicknames = new java.util.ArrayList<>();
		for (String nickname : newNicknames) {
			String nick = nickname.toUpperCase(java.util.Locale.ROOT);
			String target = this.registry.canonicalName(nick);
			if (namesPackage(nick) && !target.equals(canonical)) {
				throw new RuntimePackageException("RENAME-PACKAGE: package already exists: " + nick, nickname);
			}
			canonicalNicknames.add(nick);
		}
		this.registry.rename(canonical, renamed, canonicalNicknames);
		return renamed;
	}

	/**
	 * The nickname strings of a designated package (the {@code package-nicknames}
	 * operator), in a deterministic order.
	 * @param designator the package designator as given (any case, nickname allowed)
	 * @return the nicknames as spelled at registration
	 * @throws RuntimePackageException when no package answers
	 */
	public synchronized java.util.List<String> runtimePackageNicknames(String designator) {
		String pkg = findPackageName(designator);
		if (pkg == null) {
			throw new RuntimePackageException("PACKAGE-NICKNAMES: no such package: " + designator, designator);
		}
		return this.registry.nicknamesFor(pkg);
	}

	/**
	 * What {@code package-nicknames} answers: the registry's nicknames, except for the
	 * two standard packages. The standard's nickname of each is what the registry calls
	 * its name ({@code .kb/packages.md}).
	 * @param designator a package name or nickname
	 * @return the nicknames
	 */
	public synchronized java.util.List<String> standardPackageNicknames(String designator) {
		java.util.List<String> nicknames = runtimePackageNicknames(designator);
		String pkg = findPackageName(designator);
		return LispNames.CL_PKG.equals(pkg) || LispNames.CL_USER_PKG.equals(pkg) ? java.util.List.of(pkg) : nicknames;
	}

	private static String designator(String context, String kind, LispVal designator) {
		return switch (designator) {
			// A symbol designates its symbol-name: a keyword (:cl-user), an uninterned
			// symbol (#:cl-user, the common defpackage idiom), a bare symbol (cl-user)
			// or a qualified one ((:shadow cl:let) names "LET", not the symbol).
			case LispSymbol sym -> sym.memberName();
			// nil and t are symbols as well (contextl's cxcl exports every
			// closer-common-lisp external, these two among them).
			case LispNil nil -> "NIL";
			case LispTrue t -> "T";
			case LispString str -> str.value();
			// A CHARACTER is a string designator too (CLHS glossary), so #\A names the
			// package -- or the symbol -- "A"; the defpackage tests spell every clause
			// that way at least once.
			case LispChar ch -> ch.display();
			default -> throw new LispPackageException(context + " expects " + kind + ", got " + designator.print(),
					designator);
		};
	}

	private LispVal resolveForm(LispVal form) {
		return switch (form) {
			case LispSymbol sym -> resolveSymbol(sym);
			case LispCons cons -> {
				if (this.implementationNamesOnly) {
					yield resolveCons(cons);
				}
				claimDefinedClExtensionName(cons);
				yield withDefstructInternPackage(cons, resolveCons(cons));
			}
			// A literal evaluates to itself, so what it holds is data like a quote's,
			// read
			// in the current package: its type name (what makes #S(PT :X 1) in a package
			// find that package's (defstruct pt ...)) and every symbol inside.
			case LispStructLiteral literal -> resolvesQuotedData() ? resolveQuotedData(literal) : literal;
			case LispArray array -> resolvesQuotedData() ? resolveQuotedData(array) : array;
			case LispCircularLiteral literal -> resolvesQuotedData() ? resolveQuotedData(literal) : literal;
			default -> form;
		};
	}

	/** Everything but the options of a wasm directive ({@link #inHostFacingData}). */
	private boolean resolvesQuotedData() {
		return this.inMacroDefinition || !this.inHostFacingData;
	}

	/**
	 * Makes the current package own a {@code cl} extension name ({@code while},
	 * {@link PackageRegistry#isClExtensionName}) the form defines unqualified as a global
	 * macro or function. Where the standard has no such {@code cl} symbol the reader
	 * interns the package's own (arnesi's and fset's unexported {@code defmacro while}),
	 * so from the definition on the package's symbol wins over {@code cl}'s, as an
	 * exported one does; a reference read before the definition stays {@code cl}'s.
	 * {@code cl-user} keeps {@code cl}'s.
	 */
	private void claimDefinedClExtensionName(LispCons cons) {
		if (!this.probing && cons.car() instanceof LispSymbol op
				&& (LispNames.DEFMACRO.equals(operatorMember(op)) || LispNames.DEFUN.equals(operatorMember(op)))
				&& cons.cdr() instanceof LispCons nameCell && nameCell.car() instanceof LispSymbol name) {
			claimClExtensionName(name.name());
		}
	}

	/**
	 * Makes the current package own the unqualified {@code name} when it is a {@code cl}
	 * extension name that would read as {@code cl}'s there (see
	 * {@link #claimDefinedClExtensionName}).
	 * @param name the name as read
	 */
	private void claimClExtensionName(String name) {
		String pkg = current();
		// Only where the name would read as cl's: not a shadowed, imported or inherited
		// symbol of the name, nor one the package owns already.
		if (!PackageRegistry.isClExtensionName(name) || LispNames.CL_PKG.equals(pkg)
				|| LispNames.CL_USER_PKG.equals(pkg) || !currentUsesCl()
				|| !resolveUnqualified(name).name().equals(name)) {
			return;
		}
		this.registry.get(pkg).addSymbol(name);
		this.registry.rehome(pkg, name);
	}

	/**
	 * Marks a {@code defstruct} whose derived names belong to a package other than its
	 * name's. CL interns the derived constructor, predicate, copier and accessor names in
	 * the package current at the form, while the expansion runs after resolution and only
	 * sees the resolved name: a name inherited or imported from another package
	 * ({@code optima}'s {@code (defstruct and-pattern)}, the name exported by
	 * {@code optima.core}) put {@code and-pattern-p} there, where no call site of the
	 * defining package looked, and so did a name written qualified. The header gains
	 * {@code (:%intern-package "CURRENT")} ({@link LispNames#DEFSTRUCT_INTERN_PACKAGE})
	 * unless it already names a package, as the bundled libraries' do: they are written
	 * in {@code cl-user} and call {@code bordeaux-threads::lock-...}.
	 */
	private LispVal withDefstructInternPackage(LispCons original, LispVal resolved) {
		if (!(original.car() instanceof LispSymbol op) || !LispNames.DEFSTRUCT.equals(operatorMember(op))
				|| !(resolved instanceof LispCons out)) {
			return resolved;
		}
		return defstructInternedIn(out, current());
	}

	/**
	 * A resolved {@code defstruct} whose derived names belong in {@code pkg}: the form
	 * itself when they land there anyway, or when its header already names a package.
	 * Resolution marks the forms it sees; an interpreted macro's expansion is not
	 * resolved again, so the evaluator asks for its own, as the call site's package
	 * decides.
	 * @param resolved the resolved form
	 * @param pkg the canonical name of the package current at the form
	 * @return the form to expand
	 */
	public LispCons defstructInternedIn(LispCons resolved, String pkg) {
		if (!(resolved.cdr() instanceof LispCons nameCell)) {
			return resolved;
		}
		LispVal nameOrHeader = nameCell.car();
		LispVal name = nameOrHeader instanceof LispCons given ? given.car() : nameOrHeader;
		if (!(name instanceof LispSymbol nameSym) || namesInternPackage(nameOrHeader)) {
			return resolved;
		}
		PackageRegistry.QualifiedName qn = nameSym.qualifiedName();
		if ((qn == null ? LispNames.CL_USER_PKG : qn.pkg()).equals(pkg)) {
			return resolved;
		}
		LispVal option = new LispCons(new LispSymbol(LispNames.DEFSTRUCT_INTERN_PACKAGE),
				new LispCons(new LispString(pkg), LispNil.INSTANCE));
		LispVal header = nameOrHeader instanceof LispCons given
				? LispCons.rebuiltList(given, appended(given.toList(), option))
				: new LispCons(nameSym, new LispCons(option, LispNil.INSTANCE));
		return SourceProvenance.inherit(resolved,
				LispCons.rebuilt(resolved, resolved.car(), LispCons.rebuilt(nameCell, header, nameCell.cdr())));
	}

	private static boolean namesInternPackage(LispVal nameOrHeader) {
		if (nameOrHeader instanceof LispCons header && header.isProperList()) {
			for (LispVal option : header.toList()) {
				if (option instanceof LispCons cons && cons.car() instanceof LispSymbol head
						&& LispNames.DEFSTRUCT_INTERN_PACKAGE.equals(head.name())) {
					return true;
				}
			}
		}
		return false;
	}

	private static List<LispVal> appended(List<LispVal> list, LispVal element) {
		List<LispVal> out = new ArrayList<>(list);
		out.add(element);
		return out;
	}

	/**
	 * Resolves a {@code case}/{@code ecase}/{@code ccase} clause head: a lone symbol key
	 * through {@link #resolveSymbol} and a key LIST element-wise the same way (non-symbol
	 * keys -- numbers, characters, keywords -- stay as read).
	 */
	private LispVal resolveCaseKeys(LispVal key) {
		if (key instanceof LispSymbol keySym) {
			return resolveSymbol(keySym);
		}
		if (key instanceof LispCons keyList) {
			List<LispVal> resolved = new ArrayList<>();
			LispVal tail = keyList;
			while (tail instanceof LispCons cell) {
				resolved.add(cell.car() instanceof LispSymbol el ? resolveSymbol(el) : cell.car());
				tail = cell.cdr();
			}
			if (tail instanceof LispNil) {
				return SourceProvenance.inherit(keyList, LispCons.rebuiltList(keyList, resolved));
			}
			// A dotted list stays one for the operator to refuse.
			LispVal keys = tail;
			for (int i = resolved.size() - 1; i >= 0; i--) {
				keys = new LispCons(resolved.get(i), keys);
			}
			return SourceProvenance.inherit(keyList, keys);
		}
		return key;
	}

	private LispVal resolveCons(LispCons cons) {
		if (this.copiesHeld > 0 && !this.inMacroDefinition && !this.resolvingDatum && !this.probing
				&& cons.car() instanceof LispSymbol head && LispNames.LOAD_TIME_VALUE.equals(operatorMember(head))) {
			LispVal known = copies().loadTimeValues.get(cons);
			if (known == null) {
				known = resolveOperatorForm(cons);
				copies().loadTimeValues.put(cons, known);
			}
			return known;
		}
		return resolveOperatorForm(cons);
	}

	/**
	 * Whether a form's head is {@code cl}'s {@code quote} here: the reader's own, or a
	 * token that reads as it. In a package that shadows the name or uses no {@code cl} a
	 * token {@code quote} is the package's symbol, and the form a call of it.
	 */
	private boolean readsAsClQuote(LispSymbol head) {
		if (head == ReaderSymbols.QUOTE) {
			return true;
		}
		if (!LispNames.QUOTE.equals(operatorMember(head))) {
			return false;
		}
		boolean savedProbing = this.probing;
		this.probing = true;
		try {
			return resolveSymbolName(head) instanceof LispSymbol read && LispNames.QUOTE.equals(read.name());
		}
		catch (LispPackageException ex) {
			// The resolution of the symbol reports it.
			return false;
		}
		finally {
			this.probing = savedProbing;
		}
	}

	private LispVal resolveOperatorForm(LispCons cons) {
		if (cons.car() instanceof LispSymbol op && readsAsClQuote(op) && cons.cdr() instanceof LispCons datumCons
				&& datumCons.cdr() instanceof LispNil) {
			// Only the well-formed (quote DATUM) shape is the special form; a
			// one-element (quote) or longer list is data in some other position -- a
			// lambda list or let binding whose variable is NAMED quote (s-sql's :copy
			// op binds a `quote` group via split-on-keywords) -- and falls through to
			// the generic walk.
			LispVal datum = datumCons.car();
			// (quote DATUM): the operator is cl's, and every SYMBOL inside the datum
			// resolves against the current package -- exactly what Common Lisp's reader
			// does when it interns the datum's symbols at read time. That covers the
			// backquote templates of a defmacro/macrolet (the reader has already
			// expanded every backquote level into list/cons/quote calls by now), a
			// '%indicator in a defun body (ironclad's defdigest writes plist entries
			// under template-resolved indicators that digestp reads back via a body
			// quote), and a quoted DATA TABLE whose symbols name functions or macros:
			// postmodern's *result-styles* is a defparameter list of (:rows
			// list-row-reader all-rows) triples that its `query` macro splices into the
			// expansion, so ALL-ROWS has to be the same POSTMODERN::ALL-ROWS the
			// defmacro registers. The one exemption is host-facing data (a WIT type, an
			// export field name), which never names a Lisp symbol.
			if (resolvesQuotedData()) {
				datum = resolveQuotedData(datum);
			}
			// Identity-preserving when neither the datum nor the operator's spelling
			// changed (see the generic walk below for why that matters).
			if (datum == datumCons.car() && (LispNames.QUOTE.equals(op.name()) || this.implementationNamesOnly)) {
				return cons;
			}
			return SourceProvenance.inherit(cons,
					new LispCons(ReaderSymbols.QUOTE, new LispCons(datum, LispNil.INSTANCE)));
		}
		if (cons.car() instanceof LispSymbol rawOp && LispNames.DEFPACKAGE.equals(operatorMember(rawOp))) {
			// resolveCons only sees non-top-level forms (resolve() consumes the
			// top-level directive), so this defpackage runs when its enclosing form
			// runs: the interpreter registers it then, in the RUNTIME tier, and the
			// clauses are literal data that must reach that registration as written --
			// hence verbatim, with no walk into them. The compile path defines it now.
			if (this.inMacroDefinition || this.resolvingDatum || this.probing || this.implementationNamesOnly) {
				return cons;
			}
			if (this.inProgramResolution) {
				return definedBelowTheTopLevel(cons);
			}
			if (this.definesNestedPackages) {
				try {
					resolveDefpackage(cons);
				}
				catch (LispPackageException ex) {
					// The compilers' resolver leaves it to the run time.
				}
			}
			return cons;
		}
		if (cons.car() instanceof LispSymbol macroOp && (LispNames.DEFMACRO.equals(operatorMember(macroOp))
				|| LispNames.DEFINE_COMPILER_MACRO.equals(operatorMember(macroOp))
				|| LispNames.DEFINE_SETF_EXPANDER.equals(operatorMember(macroOp))
				|| LispNames.DEFSETF.equals(operatorMember(macroOp)))) {
			// The whole definition is template context (see the quote case above): a
			// define-compiler-macro / define-setf-expander / defsetf body builds forms
			// with backquote just like a defmacro, so its template symbols (the function
			// the rewritten call names, an internal helper the store form calls) belong
			// to the defining package, not the call site's.
			boolean saved = this.inMacroDefinition;
			this.inMacroDefinition = true;
			try {
				return resolveElements(cons, resolveForm(cons.car()));
			}
			finally {
				this.inMacroDefinition = saved;
			}
		}
		if (cons.car() instanceof LispSymbol macroletOp && LispNames.MACROLET.equals(operatorMember(macroletOp))
				&& cons.cdr() instanceof LispCons defsCell) {
			// (macrolet ((name lambda-list body...)...) body...): the local
			// definitions are template context, the outer body is ordinary code.
			boolean saved = this.inMacroDefinition;
			this.inMacroDefinition = true;
			LispVal defs;
			try {
				defs = NamePositions.map(defsCell.car(), NamePositions.Kind.FUNCTIONS, this::resolveForm);
			}
			finally {
				this.inMacroDefinition = saved;
			}
			return SourceProvenance.inherit(cons,
					LispCons.rebuilt(cons, resolveForm(cons.car()), LispCons.rebuilt(defsCell, defs,
							NamePositions.map(defsCell.cdr(), NamePositions.Kind.LIST, this::resolveForm))));
		}
		if (cons.car() instanceof LispSymbol caseOp
				&& (LispNames.CASE.equals(operatorMember(caseOp)) || LispNames.ECASE.equals(operatorMember(caseOp))
						|| LispNames.CCASE.equals(operatorMember(caseOp)))
				&& cons.cdr() instanceof LispCons caseRest && cons.isProperList()) {
			// (case KEYFORM (KEYS body...)...): the KEYS are unevaluated data. A clause
			// head spelled `quote` is a KEY like any other -- NOT the quote special form
			// -- so the clause body must still resolve as code (s-sql's
			// expand-table-name dispatches on `(case (car name) (quote (concatenate
			// ...)))`; the generic walk would treat that clause as quoted data and leave
			// its variable references unresolved). Keys resolve like quoted data: a lone
			// symbol through resolveSymbol (so it stays eql to a data symbol), and a key
			// LIST element-wise the same way (sxql's define-op dispatches (ecase
			// struct-type ((unary-op ...) ...)) where struct-type holds the imported
			// SXQL/SQL-TYPE:UNARY-OP; an unresolved key list never matches it).
			List<LispVal> resolvedParts = new ArrayList<>();
			resolvedParts.add(resolveForm(cons.car()));
			resolvedParts.add(resolveForm(caseRest.car()));
			LispVal clauses = caseRest.cdr();
			while (clauses instanceof LispCons clauseCell) {
				if (clauseCell.car() instanceof LispCons clauseCons && clauseCons.isProperList()) {
					List<LispVal> newClause = new ArrayList<>();
					LispVal key = clauseCons.car();
					newClause.add(resolveCaseKeys(key));
					LispVal body = clauseCons.cdr();
					while (body instanceof LispCons bodyCell) {
						newClause.add(resolveForm(bodyCell.car()));
						body = bodyCell.cdr();
					}
					resolvedParts
						.add(SourceProvenance.inherit(clauseCons, LispCons.rebuiltList(clauseCons, newClause)));
				}
				else {
					resolvedParts.add(resolveForm(clauseCell.car()));
				}
				clauses = clauseCell.cdr();
			}
			return SourceProvenance.inherit(cons, LispCons.rebuiltList(cons, resolvedParts));
		}
		if (cons.car() instanceof LispSymbol findPkgOp && LispNames.FIND_PACKAGE.equals(operatorMember(findPkgOp))
				&& cons.cdr() instanceof LispCons argCell && argCell.cdr() instanceof LispNil) {
			// (find-package LITERAL) folds here, the one place with the registry: the
			// "package value" is the upcased canonical name as a keyword (nil when
			// unknown), so a literal call answers identically on every backend -- the
			// compiled runtimes have no package registry. A computed designator stays a
			// call, which only the interpreter can serve.
			String designator = literalDesignator(argCell.car());
			// A lone form resolved outside resolveProgram (the interpreter resolves each
			// top-level form just before evaluating it) folds nothing: the call has the
			// live registry and the package current when it runs. Nor does a name the
			// program gives a package as its own nickname, which means what the package
			// current when the call runs says.
			if (designator != null && this.inProgramResolution && !mayBeLocalNickname(designator)) {
				String found = findGlobalPackageName(designator);
				// ... unless the program can create packages at run time: an unknown
				// name may come into being later, so the call stays a call and the
				// backends answer it from their baked table plus the runtime table.
				// A KNOWN name still folds -- read/compile-time packages are
				// immutable at run time, so the answer cannot change -- unless the
				// program can delete one of its own.
				boolean mutable = this.runtimePackagesMutable || referencesRuntimePackageMutation(cons, false);
				boolean deletable = this.programDeletesPackages && found != null && !"keyword".equals(found)
						&& !PackageRegistry.isBuiltinPackageName(found);
				if (found != null ? !deletable : !mutable) {
					return SourceProvenance.inherit(cons,
							found == null ? LispNil.INSTANCE : quotedSymbol(":" + packageKeywordName(found)));
				}
			}
		}
		if (this.inProgramResolution && cons.car() instanceof LispSymbol inPackageOp
				&& LispNames.IN_PACKAGE.equals(operatorMember(inPackageOp))
				&& cons.cdr() instanceof LispCons packageCell && packageCell.cdr() instanceof LispNil) {
			// An in-package that is not a top-level form switches when it runs, and reads
			// nothing differently: (setq *package* (or (find-package "P") <no such
			// package>)).
			String designator = designator(LispNames.IN_PACKAGE, "a package name", packageCell.car());
			LispVal missing = new LispCons(new LispSymbol(LispNames.PACKAGE_ERROR_INTERNAL),
					new LispCons(new LispString(designator),
							new LispCons(new LispString("No such package: " + designator), LispNil.INSTANCE)));
			LispVal found = new LispCons(new LispSymbol(LispNames.FIND_PACKAGE),
					new LispCons(new LispString(designator), LispNil.INSTANCE));
			return SourceProvenance.inherit(cons,
					new LispCons(new LispSymbol(LispNames.SETQ),
							new LispCons(new LispSymbol(LispNames.PACKAGE_VAR),
									new LispCons(
											new LispCons(new LispSymbol(LispNames.OR),
													new LispCons(resolveForm(found),
															new LispCons(missing, LispNil.INSTANCE))),
											LispNil.INSTANCE))));
		}
		if (this.inProgramResolution && cons != this.literalDesignatorArm && programHasLocalNicknames()
				&& cons.car() instanceof LispSymbol designatorOp) {
			LispVal site = localNicknameDesignatorSite(cons, designatorOp);
			if (site != null) {
				return site;
			}
		}
		LispVal car = resolveForm(cons.car());
		if (car instanceof LispSymbol op) {
			PackageRegistry.QualifiedName qn = op.qualifiedName();
			if (qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg())) {
				if (LispNames.WASM_IMPORT.equals(qn.member()) || LispNames.WASM_EXPORT.equals(qn.member())) {
					return resolveWasmDirective(op, cons);
				}
				if (LispNames.WIT_EXPORT.equals(qn.member()) || LispNames.WIT_IMPORT.equals(qn.member())
						|| LispNames.COMPONENT_IMPORT.equals(qn.member())) {
					// Every argument is data the directive reads itself (a WIT file path,
					// the :world / :interface / :package keywords and names in the WIT's
					// own spelling), so nothing inside resolves as a Lisp variable or
					// function. A wit-import is consumed by WitImportInliner before this
					// resolver runs on the compile path; the interpreter evaluates it as
					// a
					// special form, and in both cases the names it BINDS are canonical
					// already.
					return SourceProvenance.inherit(cons, LispCons.rebuilt(cons, op, cons.cdr()));
				}
			}
		}
		return resolveElements(cons, car);
	}

	/**
	 * Resolves the arguments of a form one by one. A list among them that is no form -- a
	 * lambda list, a binding, a clause -- resolves name by name and form by form: headed
	 * by a variable named like an operator, it is no form of that operator.
	 * @param cons the form
	 * @param car its operator, resolved
	 * @return the resolved form
	 */
	private LispVal resolveElements(LispCons cons, LispVal car) {
		String operator = cons.car() instanceof LispSymbol head && NamePositions.heldBy(operatorMember(head))
				? operatorMember(head) : null;
		// Walk the argument tail ELEMENT-WISE, never re-reading a tail as a form of its
		// own: a variable named `quote` followed by exactly one argument -- s-sql's
		// :copy op binds a `quote` group, so its body has (when quote (sql-expand
		// ...)) -- would otherwise make the tail look like (quote DATUM) and leave the
		// following argument unresolved.
		List<LispVal> rest = new ArrayList<>();
		boolean changed = car != cons.car();
		LispVal tail = cons.cdr();
		while (tail instanceof LispCons tailCons) {
			LispVal part = tailCons.car();
			LispVal element = operator != null && part instanceof LispCons
					? NamePositions.map(part, NamePositions.at(operator, cons, rest.size() + 1), this::resolveForm)
					: resolveForm(part);
			changed |= element != part;
			rest.add(element);
			tail = tailCons.cdr();
		}
		LispVal result = tail instanceof LispNil ? LispNil.INSTANCE : resolveForm(tail);
		changed |= result != tail;
		// A form nothing resolved differently is handed back AS IT WAS READ, cons
		// identity included: this resolver runs over every form of every program, and
		// SourceProvenance keys a form's source position on that identity, so rebuilding
		// an unchanged form would erase the position of the entire program in the one
		// case (a file with no package qualification anywhere) where every position is
		// otherwise known. It also stops the pass allocating a copy of the whole AST for
		// nothing.
		if (!changed) {
			return cons;
		}
		for (int i = rest.size() - 1; i >= 0; i--) {
			result = new LispCons(rest.get(i), result);
		}
		// The other half of the rule: a form something DID resolve differently is a
		// genuine REWRITE, and every cons from here down to that symbol is a fresh key
		// in the identity-keyed table. The rewritten form stands for the same source
		// text, so it takes the original's position. Otherwise every form of every file
		// that says (in-package :foo) and then names anything qualified -- the whole of
		// every quickloaded library -- reports with no position at all.
		return SourceProvenance.inherit(cons, new LispCons(car, result));
	}

	/**
	 * A compiled lookup with a literal package designator folds over the package table,
	 * which knows no package's own nicknames. So one whose designator may be such a
	 * nickname asks the table of them when it runs, and takes the package value
	 * {@code find-package} answers if it is one in the package current then:
	 * {@code (if (%local-nickname-find "N") (op ... (find-package "N")) (op ... "N"))}.
	 * Null for any other form.
	 */
	private @Nullable LispVal localNicknameDesignatorSite(LispCons cons, LispSymbol op) {
		String member = operatorMember(op);
		int position = LispNames.FIND_SYMBOL.equals(member) || LispNames.INTERN.equals(member) ? 2
				: LispNames.PACKAGE_USE_LIST.equals(member) || LispNames.PACKAGE_USED_BY_LIST.equals(member) ? 1 : 0;
		if (position == 0 || !cons.isProperList()) {
			return null;
		}
		List<LispVal> parts = new ArrayList<>(cons.toList());
		if (parts.size() <= position) {
			return null;
		}
		LispVal arg = parts.get(position);
		String designator = literalDesignator(arg);
		if (designator == null || !mayBeLocalNickname(designator)) {
			return null;
		}
		parts.set(position, new LispCons(new LispSymbol(LispNames.FIND_PACKAGE), new LispCons(arg, LispNil.INSTANCE)));
		LispVal computed = resolveForm(LispCons.rebuiltList(cons, parts));
		LispVal saved = this.literalDesignatorArm;
		this.literalDesignatorArm = cons;
		try {
			LispVal literal = resolveCons(cons);
			LispVal test = new LispCons(new LispSymbol(LispNames.LOCAL_NICKNAME_FIND_INTERNAL),
					new LispCons(new LispString(designator), LispNil.INSTANCE));
			return SourceProvenance.inherit(cons, new LispCons(new LispSymbol(LispNames.IF),
					new LispCons(test, new LispCons(computed, new LispCons(literal, LispNil.INSTANCE)))));
		}
		finally {
			this.literalDesignatorArm = saved;
		}
	}

	/**
	 * Resolves a {@code rontolisp:wasm-import}/{@code rontolisp:wasm-export} directive.
	 * The quoted first argument names a Lisp function -- the synthetic defun an import
	 * creates, or the existing defun an export wraps -- so unlike ordinary quoted data it
	 * is package-scoped and resolves like a defun name against the current package (a
	 * canonical qualified name re-resolves to itself). The remaining options resolve
	 * normally: the {@code :params} keyword list and a lenient quoted-symbol {@code :as}
	 * alias stay untouched under the quote exemption.
	 */
	private LispVal resolveWasmDirective(LispSymbol op, LispCons cons) {
		// Only the FIRST argument names a Lisp function; everything after it is
		// host-facing data (the export field name, the WIT parameter types), so its
		// quoted symbols stay verbatim.
		boolean saved = this.inHostFacingData;
		try {
			if (cons.cdr() instanceof LispCons nameCell) {
				LispVal nameArg = nameCell.car();
				LispVal resolvedName;
				if (nameArg instanceof LispCons quoted && quoted.car() instanceof LispSymbol quoteOp
						&& readsAsClQuote(quoteOp) && quoted.cdr() instanceof LispCons datumCell
						&& datumCell.car() instanceof LispSymbol nameSym && !nameSym.isKeyword()) {
					resolvedName = SourceProvenance.inherit(quoted,
							new LispCons(ReaderSymbols.QUOTE, new LispCons(resolveSymbol(nameSym), LispNil.INSTANCE)));
				}
				else {
					resolvedName = resolveForm(nameArg);
				}
				this.inHostFacingData = true;
				return SourceProvenance.inherit(cons, LispCons.rebuilt(cons, op,
						LispCons.rebuilt(nameCell, resolvedName, resolveForm(nameCell.cdr()))));
			}
			this.inHostFacingData = true;
			return SourceProvenance.inherit(cons, LispCons.rebuilt(cons, op, resolveForm(cons.cdr())));
		}
		finally {
			this.inHostFacingData = saved;
		}
	}

	// Resolves every symbol inside a quoted datum. A datum whose symbols all resolve to
	// themselves is EVERY quoted list of an ordinary cl-user file, and it comes back as
	// the same object: rebuilding one used to make its (quote ...) form -- and every
	// ancestor of that -- a fresh cons the provenance table has never seen.
	private LispVal resolveQuotedData(LispVal datum) {
		if (this.copiesHeld == 0) {
			return LispTrees.rewriteDatumSymbols(datum, this::resolveSymbol);
		}
		return LispTrees.rewriteDatumSymbols(datum, this::resolveSymbol, copies().quoted);
	}

	private LispVal resolveSymbol(LispSymbol sym) {
		if (sym.isKeyword() || ReaderSymbols.contains(sym)) {
			return sym;
		}
		if (this.implementationNamesOnly) {
			return implementationReading(sym);
		}
		boolean noted = !this.recordsReadSymbols && !this.exactCase && !this.probing && !this.resolvingDatum;
		if (noted) {
			String reading = readings().get(sym.name());
			if (reading != null) {
				return reading.equals(sym.name()) ? sym : new LispSymbol(reading);
			}
		}
		LispVal resolved = resolveSymbolName(sym);
		if (noted && resolved instanceof LispSymbol out) {
			readings().put(sym.name(), out.name());
		}
		// A name that resolves to itself hands back the symbol AS READ. Symbols carry no
		// identity in this implementation (there is no intern table -- see
		// .kb/symbol-runtime-api.md), so a fresh copy is indistinguishable in behavior;
		// what it is NOT indistinguishable in is the cons rebuild it forces on the
		// enclosing form, which erases that form's SourceProvenance position.
		return resolved instanceof LispSymbol out && out.name().equals(sym.name()) ? sym : resolved;
	}

	/**
	 * What a token reads as where only the implementation's names are told
	 * ({@link #readImplementationNames}): the symbol of a library's package it names, or
	 * the symbol the current package has in the place of the standard one it spells. Any
	 * other token, one that spells a library's package itself among them, stays.
	 */
	private LispSymbol implementationReading(LispSymbol sym) {
		PackageRegistry.QualifiedName written = sym.qualifiedName();
		if (written != null && PackageRegistry.isBuiltinPackageName(written.pkg())) {
			return sym;
		}
		String name = sym.name();
		Map<String, String> known = this.implementationReadings.current();
		String reading = known.get(name);
		if (reading == null) {
			reading = readsAsImplementationName(sym, written == null);
			known.put(name, reading);
		}
		return reading.equals(name) ? sym : new LispSymbol(reading);
	}

	private String readsAsImplementationName(LispSymbol sym, boolean bare) {
		boolean savedProbing = this.probing;
		this.probing = true;
		try {
			LispVal resolved = resolveSymbolName(sym);
			PackageRegistry.QualifiedName home = resolved instanceof LispSymbol read ? read.qualifiedName() : null;
			if (home != null && !LispNames.CL_USER_PKG.equals(home.pkg())
					&& (PackageRegistry.isBuiltinPackageName(home.pkg())
							|| bare && PackageRegistry.isClSymbol(sym.name()))) {
				return ((LispSymbol) resolved).name();
			}
		}
		catch (LispPackageException ex) {
			// The resolution reports it.
		}
		finally {
			this.probing = savedProbing;
		}
		return sym.name();
	}

	/**
	 * What the names read in one package resolved to while the registry stays as it is: a
	 * program spells each of its names many times over, and most of them no package
	 * provides, which is told by every used package in three spellings. Not where a name
	 * read is recorded, or probed.
	 */
	private final class Readings {

		private Map<String, String> names = new HashMap<>();

		private long at = -1;

		private String pkg = "";

		private Map<String, String> current() {
			long changes = PackageResolver.this.registry.changes();
			String current = PackageResolver.this.current();
			if (changes != this.at || !current.equals(this.pkg)) {
				this.at = changes;
				this.pkg = current;
				this.names = new HashMap<>();
			}
			return this.names;
		}

		private void forget() {
			this.at = -1;
		}

	}

	private final Readings readings = new Readings();

	/** The same under {@link #implementationNamesOnly}. */
	private final Readings implementationReadings = new Readings();

	private Map<String, String> readings() {
		return this.readings.current();
	}

	private LispVal resolveSymbolName(LispSymbol sym) {
		if (sym.isKeyword() || ReaderSymbols.contains(sym)) {
			return sym;
		}
		// An uninterned symbol (#:foo, or a gensym-produced #:g1) belongs to no
		// package; it passes through like a keyword.
		if (sym.name().startsWith("#:")) {
			return sym;
		}
		// An instance tag ('%struct-PKG::NAME, baked into defstruct-generated defun
		// bodies; '%class-PKG::NAME, in the (%obj-new ...) a make-load-form-saving-slots
		// answers for a literal instance) is an internal token over an ALREADY-canonical
		// type name, not a package-scoped symbol -- its embedded :: must not read as a
		// package qualifier. It reaches this pass when generated forms ride through a
		// re-resolution: the pruner's bundled-defstruct early splice, a backend's resolve
		// of what the macro-time pass emitted.
		if (sym.name().startsWith(LispLayout.STRUCT_TAG_PREFIX) || sym.name().startsWith(LispLayout.CLASS_TAG_PREFIX)) {
			return sym;
		}
		String name = sym.name();
		PackageRegistry.QualifiedName qn = sym.qualifiedName();
		if (qn != null) {
			return isMintedFromCanonical(name, qn) ? sym : resolveQualified(qn);
		}
		// A definition in the datum can make a package own cl's while, which stands for
		// the package's symbol from there on (claimDefinedClExtensionName).
		if (this.resolvingDatum && !PackageRegistry.isClExtensionName(name)) {
			return sym;
		}
		if (isTOrNil(name)) {
			return tOrNilIn(current(), name, true);
		}
		return resolveUnqualified(name);
	}

	/**
	 * Whether a qualified name is one the compiler minted ({@link MintedName}) from a
	 * canonical one. It keeps its spelling, one colon where its owner is exported, and is
	 * no symbol of the package's. A program may write a name of that shape, which a
	 * nickname or an export resolves as it does any other.
	 */
	private boolean isMintedFromCanonical(String name, PackageRegistry.QualifiedName qn) {
		LispPackage home = MintedName.isMinted(name) ? this.registry.find(qn.pkg()) : null;
		return home != null && home.name().equals(qn.pkg()) && !home.exports(qn.member());
	}

	private LispVal resolveQualified(PackageRegistry.QualifiedName qn) {
		if (PackageRegistry.CURRENT_PACKAGE_QUALIFIER.equals(qn.pkg())) {
			// |a:b|: a bare token whose name holds a colon
			return resolveUnqualified(qn.member());
		}
		String pkg = this.registry.canonicalName(qn.pkg());
		String member = qn.member();
		if (!this.registry.contains(pkg)) {
			throw new LispPackageException("No such package: " + pkg);
		}
		// The reader upcases user spellings while a package's canonical members may be
		// lowercase (a wit-import package's defuns derive from the WIT's lower-kebab
		// names): retry the lowercase spelling before judging externality.
		String lower = member.toLowerCase(java.util.Locale.ROOT);
		if (!this.exactCase && !lower.equals(member) && !providesMember(pkg, member) && providesMember(pkg, lower)
				&& !this.registry.isRecorded(pkg, lower)) {
			member = lower;
		}
		// A single colon only reaches external (exported) symbols, like Common Lisp; a
		// double colon reaches (and interns) any symbol.
		if (!qn.internal() && !isExternal(pkg, member)) {
			throw new LispPackageException("The symbol " + member + " is not external in the " + pkg + " package (use "
					+ PackageRegistry.qualifyInternal(pkg, member) + ")");
		}
		if (isTOrNil(member)) {
			return tOrNilIn(pkg, member, true);
		}
		// A symbol imported via :import-from lives in its source package; resolution is
		// textual, so redirect to the source package's canonical spelling.
		String importSource = this.registry.get(pkg).imports().get(member);
		if (importSource != null) {
			noteReExporterRead(pkg);
			pkg = importSource;
		}
		// In CL, pkg::name reaches any symbol ACCESSIBLE in pkg -- including one
		// inherited from cl -- so `cl-postgres::write-string` IS `cl:write-string`
		// (s-sql's to-s-sql-string spells it that way). A member the package neither
		// owns, exports, shadows, nor imports, but inherits from a used cl, resolves
		// to the bare canonical CL name instead of minting a distinct internal symbol.
		// A cl name of cl-user is spelled bare below.
		if (!LispNames.CL_PKG.equals(pkg) && this.registry.contains(pkg)) {
			LispPackage p = this.registry.get(pkg);
			if (!LispNames.CL_USER_PKG.equals(pkg) && p.uses(LispNames.CL_PKG) && !p.owns(member) && !p.exports(member)
					&& !p.shadows(member) && PackageRegistry.isClSymbol(member)) {
				return new LispSymbol(member);
			}
			// Likewise one inherited from another used package: clsql-sys::class-slots IS
			// the closer-mop symbol the package uses.
			if (!providesMember(pkg, member) && !p.shadows(member)) {
				for (String used : p.useList()) {
					LispSymbol viaUsed = LispNames.CL_PKG.equals(used) ? null : usedExport(used, member);
					if (viaUsed != null) {
						return viaUsed;
					}
				}
			}
		}
		// cl and cl-user are normalized to bare names; other packages keep the qualified
		// canonical name.
		if (LispNames.CL_PKG.equals(pkg)) {
			return new LispSymbol(LispSymbol.clUserSpelling(member));
		}
		return providesMember(pkg, member) ? canonical(pkg, member) : mint(pkg, member);
	}

	// Whether the package provides (owns, exports or imports) the member under this
	// exact spelling -- the case-fold retry's oracle in resolveQualified. The one an
	// import names does, KEYWORD and one that is gone included.
	private boolean providesMember(String pkg, String member) {
		LispPackage p = this.registry.find(pkg);
		return p == null || p.owns(member) || p.exports(member) || p.imports().containsKey(member);
	}

	/**
	 * Whether a package makes the name accessible to its users. {@code KEYWORD}, which
	 * keeps no table, and a package a use list names though it is gone
	 * ({@link PackageRegistry#find}) make none.
	 */
	private boolean isExternal(String pkg, String member) {
		LispPackage p = this.registry.find(pkg);
		return p != null && p.exports(member);
	}

	/**
	 * Whether the symbol is SPELLED with one colon -- the identity question, decided by
	 * the package's DECLARED external set rather than by its current accessibility. The
	 * two differ only once a runtime {@code export}/{@code unexport} directive has moved
	 * the external set of that package (see {@link #declaredExternals}).
	 */
	private boolean spellsExternal(String pkg, String member) {
		Set<String> declared = this.declaredExternals.get(pkg);
		return (declared != null ? declared : this.registry.externalsOf(pkg)).contains(member);
	}

	/**
	 * The spelling a bare {@code member} read with {@code pkg} current resolves to: CL's
	 * {@code intern} of a synthesized name, which finds an accessible symbol (inherited,
	 * imported, the package's own) before making one. A macro expansion that SYNTHESIZES
	 * names (the only one is {@code defstruct}: its constructor, predicate, copier and
	 * accessors are derived from the struct name, not written down) must ask, because the
	 * name it defines has to be the string a call site in that package resolves to.
	 * Reading it wrong is not a package error but an undefined function: an interpreted
	 * {@code (quri:uri-p x)} looked for {@code QURI.URI:URI-P} while the
	 * {@code defstruct} had defined {@code QURI.URI::URI-P}. A name only {@code cl}
	 * provides stays the package's own symbol, as it was: defining it would be a
	 * redefinition of a standard operator. Nothing is minted.
	 * @param pkg the canonical package name the name is interned in
	 * @param member the unqualified symbol name
	 * @return the canonical spelling
	 */
	public synchronized String internedSpelling(String pkg, String member) {
		if (!this.registry.contains(pkg)) {
			return PackageRegistry.qualifyInternal(pkg, member);
		}
		Object previous = bindThreadPackage(pkg);
		boolean savedProbing = this.probing;
		this.probing = true;
		try {
			String resolved = resolveUnqualified(member).name();
			if (LispNames.CL_USER_PKG.equals(pkg) || PackageRegistry.splitQualified(resolved) != null) {
				return resolved;
			}
		}
		finally {
			this.probing = savedProbing;
			unbindThreadPackage(previous);
		}
		return canonical(pkg, member).name();
	}

	/**
	 * Whether a bare token named {@code T} or {@code NIL} is {@code cl}'s constant in the
	 * current package. The reader folds such a token to the constant exactly where this
	 * holds; any other it leaves a symbol, which this pass reads as the package's own or
	 * inherited one ({@code .kb/packages.md}, "T and NIL in a package that does not read
	 * them as cl's"). What the interpreter's source read asks, a form being read after
	 * the forms before it ran.
	 * @param name {@code T} or {@code NIL}
	 * @return whether the token reads as {@code cl}'s constant
	 */
	public synchronized boolean readsClTOrNil(String name) {
		return !(tOrNilIn(current(), name, false) instanceof LispSymbol);
	}

	/**
	 * Whether a symbol name is one of the two names the reader folds to a constant.
	 * @param name the member name
	 * @return whether it is {@code T} or {@code NIL}
	 */
	public static boolean isTOrNil(String name) {
		return "NIL".equals(name) || "T".equals(name);
	}

	/**
	 * What a token named {@code T} or {@code NIL} reads as in {@code pkg}, found as CL's
	 * reader finds a name: a symbol the package imports ({@code cl}'s is the constant),
	 * the package's own where it shadows the name, {@code cl}'s constant where it uses
	 * {@code cl}, else its own symbol or the one a used package exports ({@code cl}'s,
	 * re-exported, is the constant), else a symbol of its own made for the read. Neither
	 * name is in {@link PackageRegistry#isClSymbol}, so {@link #resolveUnqualified} would
	 * read them as a cl-using package's own.
	 * @param pkg the canonical package name
	 * @param name {@code T} or {@code NIL}
	 * @param read whether a symbol made for the read joins the package ({@link #mint}),
	 * not only spelled
	 * @return the constant, or the symbol
	 */
	private LispVal tOrNilIn(String pkg, String name, boolean read) {
		LispVal constant = "NIL".equals(name) ? LispNil.INSTANCE : LispTrue.INSTANCE;
		if ("keyword".equals(pkg)) {
			return new LispSymbol(":" + name);
		}
		LispPackage p = this.registry.get(pkg);
		if (p == null || LispNames.CL_PKG.equals(pkg)) {
			return constant;
		}
		String importSource = p.imports().get(name);
		if (importSource != null) {
			return LispNames.CL_PKG.equals(importSource) ? constant : canonical(importSource, name);
		}
		if (p.shadows(name)) {
			return canonical(pkg, name);
		}
		if (p.uses(LispNames.CL_PKG)) {
			return constant;
		}
		if (p.owns(name) && !this.registry.isUnhomed(pkg, name)) {
			return canonical(pkg, name);
		}
		for (String used : p.useList()) {
			LispSymbol viaUsed = usedExport(used, name);
			if (viaUsed != null) {
				return viaUsed.name().equals(name) ? constant : viaUsed;
			}
		}
		return read ? mint(pkg, name) : canonical(pkg, name);
	}

	private LispSymbol resolveUnqualified(String name) {
		// *package* is an ordinary cl variable here -- read at RUN time, never folded to
		// the package this pass has current (see packageAssignment) -- so it takes the
		// generic cl-symbol path below: bare when the current package uses cl, else that
		// package's own symbol, as every unqualified cl name is there.
		if ("keyword".equals(current())) {
			return canonical(current(), name);
		}
		LispPackage current = this.registry.get(current());
		// A symbol imported via :import-from resolves to its source package's canonical
		// spelling. Checked before the cl branch so (:import-from :cl :car) works in a
		// package that does not use cl.
		String importSource = current.imports().get(name);
		if (importSource != null) {
			if (LispNames.CL_PKG.equals(importSource)) {
				return new LispSymbol(name);
			}
			return canonical(importSource, name);
		}
		// A shadowed name always resolves to the current package's own symbol, never to
		// the cl (or any used package's) symbol of the same name. Checked before the cl
		// branch: shadowing a cl name is the whole point of the :shadow clause.
		if (current.shadows(name)) {
			return canonical(current(), name);
		}
		if (currentDefinesClInternal(name)) {
			return mint(current(), name);
		}
		if (PackageRegistry.isClSymbol(name)) {
			if (PackageRegistry.isClExtensionName(name)) {
				// cl's while yields to the package's own symbol and to another used
				// package's (PackageRegistry.isClExtensionName).
				if (current.owns(name) && !this.registry.isUnhomed(current(), name)) {
					return canonical(current(), name);
				}
				for (String used : current.useList()) {
					LispSymbol viaUsed = LispNames.CL_PKG.equals(used) ? null : usedExport(used, name);
					if (viaUsed != null) {
						return viaUsed;
					}
				}
			}
			// An implementation-internal name a package does not define itself
			// (currentDefinesClInternal) is one symbol whatever package reads it: an
			// expansion may land in any, one using no cl included. Its home is cl-user,
			// which has it from the read on.
			if (PackageRegistry.isClInternal(name)) {
				return mint(LispNames.CL_USER_PKG, name);
			}
			if (currentUsesCl() || PackageRegistry.isClLambdaListKeyword(name)) {
				return new LispSymbol(name);
			}
			// A package that does not use cl may still inherit a symbol of this name
			// from a package it uses: cl's re-exported, or that package's own.
			for (String used : current.useList()) {
				LispSymbol viaUsed = usedExport(used, name);
				if (viaUsed != null) {
					return viaUsed;
				}
			}
			// Otherwise the name is not cl's here: the reader interns it in the current
			// package, like any other unknown name below. This pass cannot tell a typo
			// from a parameter, a package's own definition or a loop keyword: which
			// position a form is in is only known once its macros are expanded, and this
			// pass runs ahead of that. Where the name turns out to name nothing, its
			// report says what to write (PackageRegistry.standardNameAdvice).
			return mint(current(), name);
		}
		if (current.owns(name)) {
			return canonical(current(), name);
		}
		for (String used : current.useList()) {
			if (LispNames.CL_PKG.equals(used)) {
				continue;
			}
			// Using a package makes only its external (exported) symbols accessible,
			// like Common Lisp; internal symbols still require the double colon.
			LispSymbol viaUsed = usedExport(used, name);
			if (viaUsed != null) {
				return viaUsed;
			}
		}
		// The reader upcases user spellings, but a wit-import package's members are
		// lower-kebab WIT labels (create-shader, not CREATE-SHADER), so a bare reference
		// under (in-package :gl) retries its lowercase spelling against the current
		// package and the use list before being interned as a fresh symbol.
		// Both retries reach DECLARED members only: a name the runtime intern minted is
		// verbatim and never a reader-case mismatch (PackageRegistry.isRecorded).
		String lower = name.toLowerCase(java.util.Locale.ROOT);
		if (!this.exactCase && !lower.equals(name)) {
			if ((current.owns(lower) || current.exports(lower)) && !this.registry.isRecorded(current(), lower)) {
				return canonical(current(), lower);
			}
			for (String used : current.useList()) {
				if (foldsCase(used) && !this.registry.isRecorded(used, lower)) {
					LispSymbol viaUsed = usedExport(used, lower);
					if (viaUsed != null) {
						return viaUsed;
					}
				}
			}
		}
		// The mirror image: `name` itself already arrives lower-kebab, from AST someone
		// injected rather than from source text, while the surrounding package was
		// declared with an ordinary hand-written `defpackage` whose `:export` clause IS
		// read through the normal upcasing reader (gl.lisp exports CREATE-SHADER). The
		// lower-kebab retry above never fires there -- lower.equals(name) is already
		// true -- so without this the definition resolves to the internal, lowercase
		// GL::create-shader while every call site resolves to the external
		// GL:CREATE-SHADER: the function compiles under one name and is called under
		// another (undefined-function, silently downgraded to a WASM call-time-error
		// stub that traps at runtime instead of failing to compile).
		//
		// It is a safety net, NOT the wit-import path: a package-less binding is named
		// the READER's spelling of its WIT label by WitImportDirective itself
		// (.kb/wit.md). Reconciling the two spellings here can only work for a name the
		// package DECLARES, and gl.lisp's unexported `fail` declared none -- it matched
		// neither retry, and the whole error path behind it was tree-shaken out of every
		// browser demo without a word.
		String upper = name.toUpperCase(java.util.Locale.ROOT);
		if (!this.exactCase && !upper.equals(name)) {
			if ((current.owns(upper) || current.exports(upper)) && !this.registry.isRecorded(current(), upper)) {
				return canonical(current(), upper);
			}
			for (String used : current.useList()) {
				if (foldsCase(used) && !this.registry.isRecorded(used, upper)) {
					LispSymbol viaUsed = usedExport(used, upper);
					if (viaUsed != null) {
						return viaUsed;
					}
				}
			}
		}
		// Unknown symbol: a user definition or forward reference in the current package.
		return mint(current(), name);
	}

	/**
	 * Whether a name in another case than a used package's reads as its symbol.
	 * {@code cl} answers for its names itself, and {@code |stream-listen|} is no Gray
	 * stream name in a {@code cl-user} that came to use them ({@link #useGrayNames}).
	 */
	private static boolean foldsCase(String used) {
		return !LispNames.CL_PKG.equals(used) && !LispNames.SB_GRAY_PKG.equals(used);
	}

	/**
	 * The symbol source names when it spells a name the package does not provide yet: the
	 * reader interning it there. The package is no longer sealed (see
	 * {@code PackageRegistry.sealed}), and a resolver {@link #recordingReadSymbols
	 * recording read symbols} records the name in the member table, so a symbol that was
	 * only read is a member from then on -- except a standard name {@code cl} exports
	 * without implementing, which a package using {@code cl} reads as its own symbol (see
	 * {@link #resolveUnqualified}) while {@code find-symbol} keeps answering the
	 * inherited one, as CL does. The exact-case resolution of the runtime {@code intern}
	 * (which records what it interns itself) and {@code find-symbol}, the printer's probe
	 * and the implementation's helper forms ({@link #probing}) mint nothing, and a source
	 * the implementation has in a system's place records nothing in {@code cl-user}
	 * ({@link #readingSubstitute}).
	 */
	private LispSymbol mint(String pkg, String name) {
		LispSymbol symbol = canonical(pkg, name);
		if (!this.exactCase && !this.probing) {
			this.registry.unseal(pkg);
			if (this.recordsReadSymbols && !(PackageRegistry.isClMemberName(name) && packageUsesCl(pkg))) {
				if (!this.substitute || !LispNames.CL_USER_PKG.equals(pkg)) {
					recordInterned(symbol.name(), false);
				}
			}
			else if (this.wholeRead != null && !this.recordsReadSymbols) {
				noteUnlistedRead(pkg, name);
			}
		}
		return symbol;
	}

	/**
	 * The whole marker of a program ({@link #wholeReadSymbolsMarker}) as the names it
	 * lists by package, or null when the program carries none.
	 */
	private static @Nullable Map<String, Set<String>> wholeReadSymbols(List<LispVal> program) {
		for (int i = program.size() - 1; i >= 0; i--) {
			if (program.get(i) instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& LispNames.READ_SYMBOLS.equals(operatorMember(head)) && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispTrue) {
				Map<String, Set<String>> listed = new HashMap<>();
				for (LispVal cursor = rest.cdr(); cursor instanceof LispCons cell; cursor = cell.cdr()) {
					List<LispVal> cells = ((LispCons) cell.car()).toList();
					Set<String> names = new HashSet<>();
					cells.subList(1, cells.size()).forEach(member -> names.add(((LispString) member).value()));
					listed.put(((LispString) cells.get(0)).value(), names);
				}
				return listed;
			}
		}
		return null;
	}

	/**
	 * Notes a name this pass minted in a package of the program's own that the whole
	 * marker does not list. A standard name a package using {@code cl} reads as its own
	 * is one no reader records ({@link #mint}), one the package declares travels in its
	 * {@code defpackage}, and one the implementation wrote into the form
	 * ({@link #isWrittenByAPass}) is no symbol of the package.
	 */
	private void noteUnlistedRead(String pkg, String name) {
		Map<String, Set<String>> listed = this.wholeRead;
		String home = this.registry.canonicalName(pkg);
		if (listed == null || isWrittenByAPass(name) || PackageRegistry.isBuiltinPackageName(home)
				|| this.unlistedReads.containsKey(home) || !this.registry.contains(home)
				|| this.registry.get(home).owns(name) || PackageRegistry.isClMemberName(name) && packageUsesCl(home)) {
			return;
		}
		Set<String> names = listed.get(home);
		if (names == null || !names.contains(name)) {
			this.unlistedReads.put(home, name);
			if (Boolean.getBoolean("rontolisp.debug.unlisted-reads")) {
				System.err.println("unlisted read: " + home + " " + name);
			}
		}
	}

	/**
	 * Whether a name no reader read is one a pass of the compile path, or an expansion a
	 * macro made, wrote into the form: a {@code %} name ({@code CurrentPackageIntern}'s),
	 * or a temporary, {@code __} and a lower-case letter ({@code __format_arg0},
	 * {@code __ll_cell_A}).
	 */
	private static boolean isWrittenByAPass(String name) {
		return name.startsWith("%")
				|| name.startsWith("__") && name.length() > 2 && Character.isLowerCase(name.charAt(2));
	}

	/**
	 * Whether everything a package of the program's own holds is known here: the program
	 * carries the whole marker of what its macro-time reader read, and this pass minted
	 * no name in the package that the marker does not list. A compiled lookup then
	 * answers nil for a name the package's row does not hold, where it otherwise builds
	 * the symbol ({@link #bakedAccessRows(boolean, WholeRows, Set, Predicate)}). It does
	 * not tell of a package the registry seeds: the implementation's own source reads
	 * into it. Read AFTER {@link #resolveProgram}.
	 * @param canonical the canonical package name
	 * @return whether a name absent from the registry is absent from the package
	 */
	public synchronized boolean knowsEveryMember(String canonical) {
		return knowsWhatWasRead() && this.registry.contains(canonical)
				&& !PackageRegistry.isBuiltinPackageName(canonical) && !this.unlistedReads.containsKey(canonical);
	}

	/**
	 * Whether the program this resolver resolved carried the whole marker of what its
	 * macro-time reader read ({@link #wholeReadSymbolsMarker}), so that some package may
	 * be known whole ({@link #knowsEveryMember}).
	 * @return whether the names the program read reached this resolver
	 */
	public synchronized boolean knowsWhatWasRead() {
		return this.wholeRead != null;
	}

	/**
	 * The canonical spelling of an EXPORTED member of a used package, or null when the
	 * package does not export it. A re-exported member (recorded in the package's import
	 * map: a {@code defpackage} {@code :export} of a used package's symbol, or the
	 * {@code closer-common-lisp} overlay) redirects to its HOME package -- resolution is
	 * textual, so spelling it under the re-exporting package would name a different
	 * function.
	 */
	private @Nullable LispSymbol usedExport(String used, String name) {
		if (!isExternal(used, name)) {
			return null;
		}
		String home = this.registry.get(used).imports().get(name);
		if (home == null) {
			return canonical(used, name);
		}
		if (LispNames.CL_PKG.equals(home)) {
			return new LispSymbol(name);
		}
		return canonical(home, name);
	}

	/**
	 * The package a member actually lives in, following the source package's own import
	 * map: a package that provides a name only as a redirect (a re-export chain, or the
	 * {@code closer-common-lisp} overlay) is not the member's home, and recording it
	 * would spell references under a package that names no definition. Every recorded
	 * import already points at a true home (this method guards each recording site), so a
	 * single hop suffices.
	 * @param source the package the member was named through
	 * @param member the unqualified symbol name
	 * @return the member's home package
	 */
	private String trueHome(String source, String member) {
		LispPackage pkg = this.registry.find(source);
		if (pkg == null) {
			return source;
		}
		String home = pkg.imports().get(member);
		if (home != null) {
			return home;
		}
		// A name the source package only INHERITS through its use list: CL's import
		// works on any ACCESSIBLE symbol (find-symbol semantics), so an (:import-from
		// #:mito.class #:table-column-references-column) -- where mito.class merely
		// uses mito.class.column and does not re-export the name -- must reach the
		// exporting package's symbol, not mint a mito.class-internal one.
		if (!pkg.symbols().contains(member) && !PackageRegistry.isClSymbol(member)) {
			for (String used : pkg.useList()) {
				if (!LispNames.CL_PKG.equals(used) && !used.equals(source) && isExternal(used, member)) {
					return trueHome(used, member);
				}
			}
		}
		return source;
	}

	private boolean currentUsesCl() {
		return packageUsesCl(current());
	}

	private boolean packageUsesCl(String pkg) {
		LispPackage p = this.registry.find(pkg);
		return LispNames.CL_PKG.equals(pkg) || p != null && p.uses(LispNames.CL_PKG);
	}

	/**
	 * The canonical spelling of a resolved symbol: bare for {@code cl-user}, a keyword
	 * for {@code KEYWORD}, and qualified otherwise -- single colon for an external
	 * symbol, double colon for an internal one (so the canonical form re-resolves to
	 * itself). "External" here is the DECLARED external set ({@link #spellsExternal}): a
	 * symbol keeps one spelling for the whole program, whichever way a runtime
	 * {@code export}/{@code unexport} later moves the package's accessibility.
	 */
	private LispSymbol canonical(String pkg, String name) {
		if (LispNames.CL_USER_PKG.equals(pkg)) {
			return new LispSymbol(LispSymbol.clUserSpelling(name));
		}
		if ("keyword".equals(pkg)) {
			return new LispSymbol(":" + name);
		}
		if (spellsExternal(pkg, name)) {
			return new LispSymbol(PackageRegistry.qualify(pkg, name));
		}
		return new LispSymbol(PackageRegistry.qualifyInternal(pkg, name));
	}

	/**
	 * The spelling {@code intern} gives a bare name in the current package (CL's
	 * {@code *package*} semantics): an accessible symbol keeps its canonical home
	 * spelling (bare for {@code cl}/{@code cl-user} symbols, qualified otherwise); an
	 * unknown name is interned into the current package. This is what makes a macro-time
	 * {@code (intern (concatenate ...))} under {@code (in-package p)} name the same
	 * function as a literal {@code defun} in that file.
	 * <p>
	 * A name that is ALREADY a package-qualified canonical spelling ({@code PKG:NAME} /
	 * {@code PKG::NAME} for a package the registry knows) names the symbol it spells --
	 * it is not a fresh symbol of that whole string in the current package. A symbol IS
	 * its canonical spelling here, so a runtime string that carries a qualifier (the type
	 * name {@code type-of} peels off a {@code %class-} tag, say) round-trips instead of
	 * coming back doubly qualified as {@code APP::LIB:WIDGET}; that is also what the
	 * package-blind {@code intern} of the compile paths does.
	 * @param name the bare name to intern
	 * @return the canonical spelling for the current package
	 */
	public synchronized String internSpelling(String name) {
		return internSpelling(name, false);
	}

	/**
	 * As {@link #internSpelling(String)}, and with {@code record} true the runtime
	 * {@code intern} itself: a name the current package did not make accessible is
	 * RECORDED as its own symbol ({@link #recordInterned}), so {@code find-symbol}
	 * answers it from then on. A spelling computed for any other purpose (the
	 * {@code find-symbol} probe, a printer question) passes false and leaves the member
	 * table alone.
	 * @param name the bare name to intern
	 * @param record whether to record a freshly minted name in its package
	 * @return the canonical spelling for the current package
	 */
	public synchronized String internSpelling(String name, boolean record) {
		String spelling = internSpellingOnly(name);
		if (record) {
			recordInterned(spelling, true);
		}
		return spelling;
	}

	/**
	 * The spelling a runtime read gives a symbol token: the token interned in the current
	 * package, recorded like {@code intern}'s ({@link #internSpelling(String, boolean)})
	 * -- CL's reader interns in {@code *package*} as it reads. A keyword and an
	 * uninterned {@code #:name} pass through as {@link #resolve} passes them, and so does
	 * a token qualified by a package the registry does not know, which the runtime read
	 * keeps as written.
	 * @param name the token's name as read
	 * @return the canonical spelling for the current package
	 */
	public synchronized String readSpelling(String name) {
		return readSpelling(name, true);
	}

	private String readSpelling(String name, boolean record) {
		if (name.startsWith(":") || name.startsWith("#:")) {
			return name;
		}
		if (name.startsWith(PackageRegistry.CURRENT_PACKAGE_QUALIFIER)) {
			return internSpelling(name, record);
		}
		String read = localNicknameSpelling(name, this.registry.localNicknames(current()));
		if (read != null) {
			return read.startsWith(":") ? read : internSpelling(read, record);
		}
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(name);
		if (qn != null && !this.registry.contains(this.registry.canonicalName(qn.pkg()))) {
			return name;
		}
		return internSpelling(name, record);
	}

	private String internSpellingOnly(String name) {
		boolean savedExactCase = this.exactCase;
		this.exactCase = true;
		try {
			return internSpellingExact(name);
		}
		finally {
			this.exactCase = savedExactCase;
		}
	}

	private String internSpellingExact(String name) {
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(name);
		boolean member = false;
		if (qn != null && PackageRegistry.CURRENT_PACKAGE_QUALIFIER.equals(qn.pkg())) {
			// A run-time read's |a:b|: a bare token whose name holds a colon
			name = qn.member();
			qn = null;
			member = true;
		}
		if (qn != null) {
			String pkg = this.registry.canonicalName(qn.pkg());
			if (this.registry.contains(pkg)) {
				try {
					LispVal resolved = resolveQualified(qn);
					if (resolved instanceof LispSymbol sym) {
						return sym.name();
					}
					if (resolved instanceof LispNil || resolved instanceof LispTrue) {
						return resolved.print();
					}
				}
				catch (LispPackageException ignored) {
					// A single-colon spelling of a symbol the package does not export:
					// intern is not the reader, so it interns rather than refusing.
				}
				if (LispNames.CL_PKG.equals(pkg)) {
					return LispSymbol.clUserSpelling(qn.member());
				}
				return canonical(pkg, qn.member()).name();
			}
		}
		if ("keyword".equals(current())) {
			// (let ((*package* (find-package :keyword))) (read-from-string "foo")): the
			// package keeps no table, and every name in it is its keyword.
			return ":" + name;
		}
		if (isTOrNil(name)) {
			// What the reader reads the token as: cl's constant, spelled bare.
			return tOrNilIn(current(), name, true) instanceof LispSymbol sym ? sym.name() : name;
		}
		String spelling = resolveUnqualified(name).name();
		// The one-argument intern takes any other name holding a colon as spelled, as
		// the compiled backends' does: the implementation's own Lisp interns a canonical
		// spelling that way, ":KW" a keyword (.kb/symbol-runtime-api.md).
		return member || name.indexOf(':') < 0 || LispSymbol.framedClUserMember(spelling) == null ? spelling : name;
	}

	/**
	 * The member-table write of the runtime {@code intern} and of a reading resolver's
	 * {@link #mint}: the home package of the spelling now OWNS the member name, unless it
	 * already provides it (an own or imported symbol; a name {@code unintern} took out is
	 * homed again). The package's own symbols are the member table (see
	 * {@link LispPackage}), which is what lets {@code find-symbol} answer nil before an
	 * intern or a read and the symbol after, and {@code do-symbols} enumerate what a
	 * program interned or read. A backend's whole-program resolution records no read
	 * symbol (see {@link #recordsReadSymbols}).
	 * @param spelling the canonical spelling {@code intern} answered, or the reader
	 * minted
	 * @param byCode whether code that ran interned it, and no source names it here
	 */
	private void recordInterned(String spelling, boolean byCode) {
		if (spelling.startsWith(":") || spelling.startsWith("#:")) {
			return;
		}
		String home = homeOf(spelling);
		if (home == null) {
			return;
		}
		String pkg = this.registry.canonicalName(home);
		if (!this.registry.contains(pkg)) {
			return;
		}
		String member = LispSymbol.memberName(spelling);
		boolean added = recordMember(pkg, member);
		if (!byCode) {
			Set<String> names = this.internedByCode.get(pkg);
			if (names != null) {
				names.remove(member);
			}
		}
		else if (added) {
			this.internedByCode.computeIfAbsent(pkg, key -> new HashSet<>()).add(member);
		}
	}

	private boolean recordMember(String pkg, String member) {
		LispPackage p = this.registry.get(pkg);
		if (p.imports().containsKey(member)) {
			return false;
		}
		if (p.owns(member) && !this.registry.isUnhomed(pkg, member)) {
			return false;
		}
		p.addSymbol(member);
		this.registry.rehome(pkg, member);
		this.registry.markRecorded(pkg, member);
		return true;
	}

	/**
	 * What this resolver has recorded so far, as a {@link #readSymbolsMarker} said to be
	 * the whole of what its reader read:
	 * {@code (%read-symbols t (PACKAGE MEMBER...)...)}, never null. A resolver that takes
	 * it in knows what each package of the program's own holds
	 * ({@link #knowsEveryMember}); the markers of the import clauses are parts.
	 *
	 * <p>
	 * A name only code interned here -- a macro's expander, at macro time -- is one of
	 * this image's, which the compiled program starts without: it is listed where the
	 * program holds a symbol of that name.
	 * @param held whether a symbol of the name stands in the program
	 * @return the marker
	 */
	public synchronized LispVal wholeReadSymbolsMarker(Predicate<String> held) {
		Map<String, Set<String>> members = this.registry.recordedMembers();
		this.internedByCode.forEach((pkg, interned) -> {
			Set<String> names = members.get(pkg);
			if (names != null) {
				names.removeIf(name -> interned.contains(name) && !held.test(name));
				if (names.isEmpty()) {
					members.remove(pkg);
				}
			}
		});
		LispVal marker = readSymbolsMarker(members);
		LispVal rows = marker instanceof LispCons cons ? cons.cdr() : LispNil.INSTANCE;
		return new LispCons(new LispSymbol(LispNames.READ_SYMBOLS), new LispCons(LispTrue.INSTANCE, rows));
	}

	/**
	 * What the import clauses resolved since the last call took from a package this image
	 * made that does not declare it ({@link #notingImportedReadSymbols}), as a
	 * {@link #readSymbolsMarker}: the compilers' resolver records those members, so its
	 * {@code :import-from} check finds what this image found, though it never read the
	 * form that interned the name -- a {@code defmacro} the macro pass consumed, a macro
	 * body, a compile-time-only form.
	 * @return the marker, or null when no import took such a member
	 */
	public synchronized @Nullable LispVal importedReadSymbolsMarker() {
		if (this.importedReadSymbols == null || this.importedReadSymbols.isEmpty()) {
			return null;
		}
		LispVal marker = readSymbolsMarker(this.importedReadSymbols);
		this.importedReadSymbols.clear();
		return marker;
	}

	/**
	 * Members by package as the {@code (%read-symbols (PACKAGE MEMBER...)...)} marker
	 * ({@link LispNames#READ_SYMBOLS}) another resolver takes them in from: how a compile
	 * path's macro-time reader hands the names it read to the compilers' resolution pass.
	 * The members are named apart from the package, because a spelling need not parse
	 * back ({@code |A:b|}), and as strings, because the passes in between scan symbols.
	 * @return the marker, or null when there are none
	 */
	private static @Nullable LispVal readSymbolsMarker(Map<String, Set<String>> members) {
		List<LispVal> marker = new ArrayList<>();
		marker.add(new LispSymbol(LispNames.READ_SYMBOLS));
		members.forEach((pkg, names) -> {
			List<LispVal> row = new ArrayList<>();
			row.add(new LispString(pkg));
			names.forEach(member -> row.add(new LispString(member)));
			marker.add(properList(row));
		});
		return marker.size() == 1 ? null : properList(marker);
	}

	private static LispVal properList(List<LispVal> elements) {
		LispVal list = LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			list = new LispCons(elements.get(i), list);
		}
		return list;
	}

	/**
	 * The named packages as this resolver's registry holds them now, as the
	 * {@code (%image-packages ROW...)} marker ({@link LispNames#IMAGE_PACKAGES}): how a
	 * compile path's macro-time evaluator hands what its code did to its packages -- made
	 * one, exported into one -- to the compilers' resolution pass, which sees no
	 * directive doing it ({@code .kb/packages.md}, "The compile image's packages"). A row
	 * is {@code (NAME (USE...) (NICKNAME...) (MEMBER...) (EXTERNAL...)
	 * (SPELLED-EXTERNAL...) ((MEMBER HOME)...) (SHADOW...) (RECORDED...) SEALED)}: the
	 * members by name, the spelled externals the set the members' spelling follows
	 * ({@link #spellsExternal}), the imports to their homes, the recorded members those a
	 * runtime {@code intern} minted.
	 * @param names the canonical package names
	 * @return the marker, or null when none of the names is registered
	 */
	public synchronized @Nullable LispVal imagePackagesMarker(java.util.Collection<String> names) {
		List<LispVal> marker = new ArrayList<>();
		marker.add(new LispSymbol(LispNames.IMAGE_PACKAGES));
		Map<String, Set<String>> recorded = this.registry.recordedMembers();
		for (String name : names) {
			if (!this.registry.contains(name)) {
				continue;
			}
			LispPackage pkg = this.registry.get(name);
			Set<String> spelled = this.declaredExternals.getOrDefault(pkg.name(), pkg.externals());
			List<LispVal> imports = new ArrayList<>();
			new java.util.TreeMap<>(pkg.imports()).forEach(
					(member, home) -> imports.add(properList(List.of(new LispString(member), new LispString(home)))));
			marker.add(properList(List.of(new LispString(pkg.name()), strings(pkg.useList()),
					strings(this.registry.nicknamesFor(pkg.name())), strings(new java.util.TreeSet<>(pkg.symbols())),
					strings(new java.util.TreeSet<>(pkg.externals())), strings(new java.util.TreeSet<>(spelled)),
					properList(imports), strings(new java.util.TreeSet<>(pkg.shadows())),
					strings(recorded.getOrDefault(pkg.name(), Set.of())),
					this.registry.isSealed(pkg.name()) ? LispTrue.INSTANCE : LispNil.INSTANCE)));
		}
		return marker.size() == 1 ? null : properList(marker);
	}

	private static LispVal strings(java.util.Collection<String> values) {
		List<LispVal> elements = new ArrayList<>(values.size());
		values.forEach(value -> elements.add(new LispString(value)));
		return properList(elements);
	}

	private static List<String> strings(LispVal list) {
		List<String> values = new ArrayList<>();
		for (LispVal cursor = list; cursor instanceof LispCons cell; cursor = cell.cdr()) {
			values.add(((LispString) cell.car()).value());
		}
		return values;
	}

	/**
	 * Takes in an {@link #imagePackagesMarker}: each package becomes what the compile
	 * image holds, its members spelled as the image spells them. One not registered here
	 * is one the image made by running code ({@link PackageRegistry#markImagePackage}); a
	 * registered one keeps what this pass minted in it. A name that is another package's
	 * nickname here is left alone. Where the program says all that was read
	 * ({@link #wholeReadSymbolsMarker}), an internal member code interned that it does
	 * not list is left out: the program starts without it.
	 */
	private void applyImagePackages(LispCons marker) {
		for (LispVal rows = marker.cdr(); rows instanceof LispCons cell; rows = cell.cdr()) {
			List<LispVal> row = ((LispCons) cell.car()).toList();
			String name = ((LispString) row.get(0)).value();
			if (!this.registry.canonicalName(name).equals(name)) {
				continue;
			}
			LispPackage existing = this.registry.contains(name) ? this.registry.get(name) : null;
			Set<String> owned = new HashSet<>(strings(row.get(3)));
			Set<String> recorded = new HashSet<>(strings(row.get(8)));
			if (this.wholeRead != null) {
				Set<String> unlisted = new HashSet<>(recorded);
				unlisted.removeAll(this.wholeRead.getOrDefault(name, Set.of()));
				unlisted.removeAll(strings(row.get(4)));
				owned.removeAll(unlisted);
				recorded.removeAll(unlisted);
			}
			if (existing != null) {
				owned.addAll(existing.symbols());
			}
			Map<String, String> imports = new HashMap<>();
			for (LispVal entries = row.get(6); entries instanceof LispCons entry; entries = entry.cdr()) {
				List<String> pair = strings(entry.car());
				imports.put(pair.get(0), pair.get(1));
			}
			this.registry.define(new LispPackage(name, strings(row.get(1)), owned, Set.copyOf(strings(row.get(4))),
					Map.copyOf(imports), Set.copyOf(strings(row.get(7)))));
			for (String nickname : strings(row.get(2))) {
				if (!this.registry.contains(nickname)) {
					this.registry.defineNickname(nickname, name);
				}
			}
			this.declaredExternals.put(name, Set.copyOf(strings(row.get(5))));
			this.readings.forget();
			for (String member : recorded) {
				this.registry.markRecorded(name, member);
			}
			if (existing == null) {
				this.registry.markImagePackage(name);
				if (!(row.get(9) instanceof LispNil)) {
					this.registry.markSealed(name);
				}
			}
		}
	}

	/**
	 * A count that changes whenever a package is registered, replaced, removed, renamed
	 * or nicknamed ({@link PackageRegistry#modifications}).
	 * @return the count
	 */
	public synchronized long packageModifications() {
		return this.registry.modifications();
	}

	/**
	 * The registered packages by canonical name ({@link PackageRegistry#packageRecords}).
	 * @return a copy of the table
	 */
	public synchronized Map<String, LispPackage> packageRecords() {
		return this.registry.packageRecords();
	}

	/**
	 * Takes in a {@link #readSymbolsMarker}. A package this resolver does not have (one
	 * only the macro-time evaluator made) contributes nothing.
	 */
	private void recordReadSymbols(LispCons marker) {
		List<LispVal> rows = marker.toList();
		for (LispVal row : rows.subList(1, rows.size())) {
			if (!(row instanceof LispCons)) {
				// The flag of a whole marker (wholeReadSymbolsMarker).
				continue;
			}
			List<LispVal> cells = ((LispCons) row).toList();
			String pkg = ((LispString) cells.get(0)).value();
			if (this.registry.contains(pkg)) {
				for (LispVal member : cells.subList(1, cells.size())) {
					recordMember(pkg, ((LispString) member).value());
				}
			}
		}
	}

	/**
	 * The symbol a package makes accessible under a name, with its accessibility status
	 * -- the single lookup behind {@code find-symbol}, its status value, the
	 * {@code do-symbols} enumeration and the package operators' conflict checks, so they
	 * cannot disagree.
	 *
	 * @param spelling the symbol's canonical spelling
	 * @param status {@code :internal}, {@code :external} or {@code :inherited} (the
	 * {@code LispNames.STATUS_*} spellings)
	 */
	public record Accessible(String spelling, String status) {
	}

	/**
	 * The symbol a designated package makes accessible under a name, or null when the
	 * package does not provide it. In order: the {@code keyword} pseudo-package builds
	 * the keyword; {@code cl} answers every standard name (the exported-only ones
	 * included, CLHS 11.1.2.1) plus whatever was interned into it; any other package
	 * answers a PRESENT symbol first -- an import redirect (spelled at its home), an own
	 * symbol (the member table, or a name {@code definedProbe} finds in the image: a
	 * definition IS an interning) -- and then an INHERITED one, the first used package in
	 * use order that exports the name, spelled at its home. A name {@code unintern} took
	 * out of the package is not its own any more, so only the inherited arm can answer
	 * it.
	 * @param pkgDesignator the package name as given (any case, nickname allowed)
	 * @param member the verbatim symbol name
	 * @param definedProbe whether a canonical spelling names a definition in the image
	 * (the interpreter's global namespaces; a constant false when there is no image)
	 * @return the accessible symbol and its status, or null
	 * @throws LispPackageException when no such package exists
	 */
	public synchronized @Nullable Accessible accessible(String pkgDesignator, String member,
			Predicate<String> definedProbe) {
		String pkg = findPackageName(pkgDesignator);
		if (pkg == null) {
			throw new LispPackageException("No such package: " + pkgDesignator);
		}
		return accessibleIn(pkg, member, definedProbe);
	}

	private @Nullable Accessible accessibleIn(String pkg, String member, Predicate<String> definedProbe) {
		if ("keyword".equals(pkg)) {
			return new Accessible(":" + member, LispNames.STATUS_EXTERNAL);
		}
		LispPackage p = this.registry.find(pkg);
		if (p == null) {
			return null;
		}
		boolean unhomed = this.registry.isUnhomed(pkg, member);
		if (LispNames.CL_PKG.equals(pkg)) {
			if (PackageRegistry.isClMemberName(member)) {
				return new Accessible(member, LispNames.STATUS_EXTERNAL);
			}
			return !unhomed && p.owns(member) ? new Accessible(canonical(pkg, member).name(), LispNames.STATUS_INTERNAL)
					: null;
		}
		Accessible present = presentIn(pkg, member);
		if (present != null) {
			return present;
		}
		if (PackageRegistry.isClExtensionName(member)) {
			for (String used : p.useList()) {
				Accessible inherited = LispNames.CL_PKG.equals(used) ? null : inheritedFrom(used, member);
				if (inherited != null) {
					return inherited;
				}
			}
		}
		if (!unhomed) {
			boolean clUser = LispNames.CL_USER_PKG.equals(pkg);
			if (clUser && PackageRegistry.isClMemberName(member)) {
				// A standard name reaches cl-user through its use of cl.
				return new Accessible(member, LispNames.STATUS_INHERITED);
			}
			String defined = clUser ? LispSymbol.clUserSpelling(member) : PackageRegistry.qualifyInternal(pkg, member);
			// A bare name of the implementation's is cl-user's where the program read it,
			// not because the image defines it.
			if (!(clUser && ImplementationNames.contains(member)) && definedProbe.test(defined)) {
				return new Accessible(defined, LispNames.STATUS_INTERNAL);
			}
		}
		for (String used : p.useList()) {
			Accessible inherited = inheritedFrom(used, member);
			if (inherited != null) {
				return inherited;
			}
		}
		return null;
	}

	/**
	 * The symbol PRESENT in a package under a name -- an import redirect or an own member
	 * (the table, minus what {@code unintern} took out) -- or null. Inherited symbols and
	 * image definitions are not present; this is the conflict checks' view.
	 */
	private @Nullable Accessible presentIn(String pkg, String member) {
		LispPackage p = this.registry.find(pkg);
		if (p == null) {
			return null;
		}
		String status = p.exports(member) ? LispNames.STATUS_EXTERNAL : LispNames.STATUS_INTERNAL;
		String importHome = p.imports().get(member);
		if (importHome != null) {
			return new Accessible(homeSpelling(importHome, member), status);
		}
		if (p.owns(member) && !this.registry.isUnhomed(pkg, member)) {
			return new Accessible(ownSpelling(pkg, member), status);
		}
		return null;
	}

	/**
	 * The symbol a package EXPORTS under a name, as the packages using it inherit it, or
	 * null: for {@code cl} the standard externals (bare), for any other package its
	 * external set, a re-export redirected to its home ({@link #usedExport}). A used
	 * package deleted since contributes nothing.
	 */
	private @Nullable Accessible inheritedFrom(String used, String member) {
		if (LispNames.CL_PKG.equals(used)) {
			return isExternal(used, member) && PackageRegistry.isClMemberName(member)
					? new Accessible(member, LispNames.STATUS_INHERITED) : null;
		}
		LispSymbol viaUsed = usedExport(used, member);
		return viaUsed == null ? null : new Accessible(viaUsed.name(), LispNames.STATUS_INHERITED);
	}

	/** The spelling of a package's OWN member: bare in cl-user, qualified elsewhere. */
	private String ownSpelling(String pkg, String member) {
		return canonical(pkg, member).name();
	}

	/**
	 * The spelling of a symbol homed in {@code home}: bare for a {@code cl} / {@code
	 * cl-user} home, a keyword for the keyword package, qualified otherwise.
	 */
	private String homeSpelling(String home, String member) {
		if (LispNames.CL_PKG.equals(home)) {
			return LispSymbol.clUserSpelling(member);
		}
		return canonical(home, member).name();
	}

	/**
	 * Every symbol accessible in a designated package with its status, in spelling order:
	 * the present ones (imports at their home spelling, then the own members the table
	 * holds), then the ones inherited through the use list -- a used package's externals,
	 * each spelled at its home, skipping any name the package already has present (a
	 * shadowing symbol, or the same symbol reached twice). The {@code do-symbols} /
	 * {@code with-package-iterator} universe; every entry is what {@link #accessible}
	 * answers for its name, so the two cannot disagree.
	 * @param packageDesignator the package name as given (any case, nickname allowed)
	 * @return the accessible symbols with their statuses
	 * @throws LispPackageException when no such package exists
	 */
	public synchronized List<Accessible> accessibleEntries(String packageDesignator) {
		String pkg = findPackageName(packageDesignator);
		if (pkg == null) {
			throw new LispPackageException("No such package: " + packageDesignator);
		}
		return accessibleEntriesOf(pkg);
	}

	private List<Accessible> accessibleEntriesOf(String pkg) {
		LispPackage p = this.registry.find(pkg);
		if (p == null) {
			// Findable but unregistered: the keyword pseudo-package (its "symbols"
			// are the keywords, enumerated nowhere).
			return List.of();
		}
		Map<String, Accessible> bySpelling = new java.util.TreeMap<>();
		Set<String> presentNames = new HashSet<>();
		if (LispNames.CL_PKG.equals(pkg)) {
			for (String name : p.symbols()) {
				if (this.registry.isUnhomed(pkg, name)) {
					continue;
				}
				String spelling = PackageRegistry.isClMemberName(name) ? name : canonical(pkg, name).name();
				bySpelling.put(spelling, new Accessible(spelling,
						p.exports(name) ? LispNames.STATUS_EXTERNAL : LispNames.STATUS_INTERNAL));
			}
			return new ArrayList<>(bySpelling.values());
		}
		for (String name : p.imports().keySet()) {
			Accessible present = presentIn(pkg, name);
			if (present != null) {
				bySpelling.put(present.spelling(), present);
				presentNames.add(name);
			}
		}
		for (String name : p.symbols()) {
			if (presentNames.contains(name)) {
				continue;
			}
			Accessible present = presentIn(pkg, name);
			if (present != null) {
				bySpelling.put(present.spelling(), present);
				presentNames.add(name);
			}
		}
		for (String used : p.useList()) {
			LispPackage source = this.registry.find(used);
			if (source == null) {
				// KEYWORD, or one that is gone: contributes nothing.
				continue;
			}
			for (String name : source.externals()) {
				if (presentNames.contains(name)) {
					continue;
				}
				Accessible inherited = inheritedFrom(used, name);
				if (inherited != null && PackageRegistry.isClExtensionName(name)) {
					// Whichever used package's symbol wins (accessibleIn), not each.
					inherited = accessibleIn(pkg, name, s -> false);
				}
				if (inherited != null) {
					bySpelling.putIfAbsent(inherited.spelling(), inherited);
				}
			}
		}
		return new ArrayList<>(bySpelling.values());
	}

	/**
	 * The external symbols of a designated package, as canonically spelled symbols in a
	 * stable (sorted) order -- the {@code do-external-symbols} iteration source. A
	 * re-exported symbol (an import redirect, or an {@code :export} of an inherited name)
	 * is spelled at its HOME, as {@code find-symbol} answers it.
	 * @param packageDesignator the package name as given (any case, nickname allowed)
	 * @return the external symbols, canonically spelled
	 * @throws LispPackageException when no such package exists
	 */
	public synchronized java.util.List<LispSymbol> externalSymbols(String packageDesignator) {
		java.util.List<LispSymbol> out = new java.util.ArrayList<>();
		for (Accessible entry : accessibleEntries(packageDesignator)) {
			if (LispNames.STATUS_EXTERNAL.equals(entry.status())) {
				out.add(new LispSymbol(entry.spelling()));
			}
		}
		return out;
	}

	/**
	 * The symbols ACCESSIBLE in a designated package -- the ones it owns (external and
	 * internal alike), the ones it imports, and the external symbols of every package it
	 * uses -- as canonically spelled symbols in a stable (sorted) order, the
	 * {@code do-symbols} iteration source.
	 *
	 * <p>
	 * Every symbol is spelled the way code spells it -- at its HOME: a
	 * {@code (do-symbols (s :my-pkg))} over a package that uses {@code cl} yields
	 * {@code CAR}, not {@code MY-PKG::CAR} and not {@code cl:CAR}; a shadowing import
	 * yields the imported package's symbol. That is what makes an enumerated symbol
	 * {@code eq} to what {@code find-symbol} answers for its name. A name accessible
	 * along two routes is listed once (see {@link #accessibleEntries}).
	 * @param packageDesignator the package name as given (any case, nickname allowed)
	 * @return the accessible symbols, canonically spelled
	 * @throws LispPackageException when no such package exists
	 */
	public synchronized java.util.List<LispSymbol> accessibleSymbols(String packageDesignator) {
		java.util.List<LispSymbol> out = new java.util.ArrayList<>();
		for (Accessible entry : accessibleEntries(packageDesignator)) {
			out.add(new LispSymbol(entry.spelling()));
		}
		return out;
	}

	/**
	 * What {@code (find-symbol name pkg)} answers on the read/compile-time registry --
	 * {@link #accessible} without an image probe -- or null when the package does not
	 * provide the name or does not exist. The compiled backends' literal
	 * {@code find-symbol} / {@code intern} fold.
	 * @param pkgDesignator the package name as given (any case, nickname allowed)
	 * @param member the verbatim symbol name
	 * @return the accessible symbol and its status, or null
	 */
	public synchronized @Nullable Accessible bakedAccessible(String pkgDesignator, String member) {
		String pkg = findGlobalPackageName(pkgDesignator);
		return pkg == null ? null : accessibleIn(pkg, member, s -> false);
	}

	/**
	 * One package's row of {@link #bakedAccessRows(boolean, WholeRows, Set, Predicate)}.
	 *
	 * @param name the upcased canonical package name (the name of the keyword
	 * {@code find-package} answers)
	 * @param builtin whether the package is one the registry seeds
	 * @param present the names the package answers ITSELF, as {@code (name spelling
	 * status)} triples: the ones whose answer differs from what the runtime finds without
	 * them -- the inherited one its uses give, a standard name through {@code cl}, or the
	 * spelling a compiled lookup builds when nothing answers
	 * @param uses the upcased used packages whose exports it inherits, in use order
	 * ({@code cl} left out)
	 * @param exports what the package's users inherit from it, as {@code (name spelling)}
	 * pairs ({@code cl} symbols left out)
	 * @param whole whether the row holds everything the package has, so that a name
	 * nothing answers is not in it ({@link #knowsEveryMember})
	 */
	public record AccessRow(String name, boolean builtin, List<List<String>> present, List<String> uses,
			List<List<String>> exports, boolean whole) {
	}

	/**
	 * What a row of {@link #bakedAccessRows(boolean, WholeRows, Set, Predicate)} holds
	 * for a package whose every member is known ({@link #knowsEveryMember}), so that a
	 * compiled lookup answers nil for a name the package does not have.
	 */
	public enum WholeRows {

		/** No package is taken to be known whole: a name nothing answers is built. */
		NONE,

		/** The row lists every name the package has present. */
		ROWS,

		/**
		 * The program carries the accessible symbols of every package, in the
		 * {@code %baked-packages%} table, and the lookup reads them: the row lists only
		 * what that reading answers otherwise ({@link #columnAnswers}).
		 */
		COLUMNS

	}

	/**
	 * What a used package exports to its users: the names homed elsewhere than
	 * {@code cl}, name to spelling at the true home, in name order, and the standard
	 * names it passes on.
	 */
	private record ExportRow(Map<String, String> exports, Set<String> standard) {
	}

	/**
	 * {@link #bakedAccessRows(boolean, WholeRows, Set, Predicate)} with no package known
	 * whole.
	 * @param standardNames whether the runtime answers a standard name through a use of
	 * {@code cl} from the table of the standard names
	 * @return the rows by upcased package name, in name order
	 */
	public synchronized Map<String, AccessRow> bakedAccessRows(boolean standardNames) {
		return bakedAccessRows(standardNames, WholeRows.NONE, Set.of(), row -> false);
	}

	/**
	 * The rows a compiled program consults when a {@code find-symbol} / {@code intern} it
	 * cannot fold -- a computed name or package designator -- asks a read/compile-time
	 * package for a name the package does not own: every symbol it reaches through an
	 * import, a re-export or a {@code :use} of a package other than {@code cl}, plus
	 * every present symbol that answers differently from the spelling such a lookup
	 * builds when nothing answers ({@link #permissiveAnswer}: an export of a package the
	 * program defines, a shadowing member, an internal member of a pre-seeded one). The
	 * lookup is {@link #accessible}'s, split so the runtime can run it: a row's
	 * {@code present} triples first, then the {@code exports} of each of its {@code uses}
	 * in order, then -- when {@code standardNames} and the package uses {@code cl} -- the
	 * table of the standard names, which the lookup asks after the row. A symbol homed in
	 * {@code cl} is left out of every export row: with the table, a package that uses
	 * {@code cl} reaches it there and any other package that reaches one carries it as a
	 * present entry; without it, such a lookup keeps building the permissive spelling.
	 * Packages with nothing to answer have no row. Read AFTER {@link #resolveProgram}.
	 *
	 * <p>
	 * A package known whole ({@link #knowsEveryMember}) that the program asks whether it
	 * has a symbol has a row under {@link WholeRows#ROWS} or {@link WholeRows#COLUMNS},
	 * marked {@link AccessRow#whole}: nothing is built for a name it does not answer, so
	 * the row holds every present name -- {@code ownSpellings} among them, the symbols no
	 * reader read -- or, where the lookup reads the package's accessible symbols, the
	 * ones that reading answers otherwise. No reading tells {@code cl-user} to be known
	 * whole -- the implementation's own source reads into it -- so that the program asks
	 * it is enough: its row then holds what the program's source read there and
	 * {@code ownSpellings}, and a name the implementation alone reads is not
	 * {@code cl-user}'s. The accessible symbols a program carries are the whole of a
	 * package the registry seeds too, which has such a row under
	 * {@link WholeRows#COLUMNS}.
	 * @param standardNames whether the runtime answers a standard name through a use of
	 * {@code cl} from the table of the standard names
	 * @param wholeRows what the row of a package known whole holds
	 * @param ownSpellings canonical spellings of symbols the program makes without
	 * reading them: a name a definition derives, a literal name it interns
	 * @param asked whether the program asks the package of a row, by its upcased name,
	 * whether it has a symbol
	 * @return the rows by upcased package name, in name order
	 */
	public synchronized Map<String, AccessRow> bakedAccessRows(boolean standardNames, WholeRows wholeRows,
			Set<String> ownSpellings, Predicate<String> asked) {
		Map<String, ExportRow> exportRows = new HashMap<>();
		Map<String, AccessRow> rows = new java.util.TreeMap<>();
		Set<String> exporters = new java.util.TreeSet<>();
		Set<String> standard = Set.copyOf(PackageRegistry.standardNames());
		Map<String, List<String>> ownByPackage = new HashMap<>();
		if (wholeRows != WholeRows.NONE) {
			for (String spelling : new java.util.TreeSet<>(ownSpellings)) {
				String home = homeOf(spelling);
				if (home != null) {
					ownByPackage.computeIfAbsent(home, key -> new ArrayList<>()).add(spelling);
				}
			}
		}
		for (String canonical : new java.util.TreeSet<>(this.registry.designatorTable().values())) {
			if (LispNames.CL_PKG.equals(canonical) || "keyword".equals(canonical)
					|| !this.registry.contains(canonical)) {
				continue;
			}
			LispPackage p = this.registry.get(canonical);
			String upper = packageKeywordName(canonical);
			boolean usesCl = standardNames && p.useList().contains(LispNames.CL_PKG);
			List<String> uses = new ArrayList<>();
			List<Map<String, String>> inherited = new ArrayList<>();
			Set<String> names = new java.util.TreeSet<>(p.imports().keySet());
			names.addAll(p.symbols());
			for (String used : p.useList()) {
				if (!LispNames.CL_PKG.equals(used) && this.registry.contains(used)) {
					ExportRow exports = exportRows.computeIfAbsent(used, this::exportRow);
					if (!exports.exports().isEmpty()) {
						uses.add(used);
						inherited.add(exports.exports());
						names.addAll(exports.exports().keySet());
					}
					if (standardNames && !usesCl) {
						// A standard name a used package re-exports reaches this one,
						// which the table cannot answer for: it travels as a present
						// entry.
						names.addAll(exports.standard());
					}
				}
			}
			boolean known = knowsEveryMember(canonical)
					|| knowsWhatWasRead() && (LispNames.CL_USER_PKG.equals(canonical)
							|| wholeRows == WholeRows.COLUMNS && PackageRegistry.isBuiltinPackageName(canonical));
			boolean whole = wholeRows != WholeRows.NONE && known && asked.test(upper)
					&& names.stream().allMatch(name -> packsAsAccessEntry(canonical, name));
			Map<String, Accessible> column = whole && wholeRows == WholeRows.COLUMNS ? columnAnswers(canonical, upper)
					: null;
			List<List<String>> present = new ArrayList<>();
			for (String name : names) {
				Accessible answer = accessibleIn(canonical, name, s -> false);
				if (answer == null) {
					continue;
				}
				String viaUses = null;
				for (Map<String, String> exports : inherited) {
					viaUses = exports.get(name);
					if (viaUses != null) {
						break;
					}
				}
				boolean found;
				if (column != null) {
					// What the runtime answers without an entry: the package's accessible
					// symbols as the lookup reads them, else a standard name through cl.
					Accessible read = column.get(name);
					found = answer.equals(read != null ? read : usesCl && standard.contains(name)
							? new Accessible(name, LispNames.STATUS_INHERITED) : null);
				}
				else if (standardNames) {
					// What the runtime answers without an entry: a used package's
					// export, else a standard name through cl, else the build -- which a
					// package known whole does not have.
					found = answer.equals(viaUses != null ? new Accessible(viaUses, LispNames.STATUS_INHERITED)
							: usesCl && standard.contains(name) ? new Accessible(name, LispNames.STATUS_INHERITED)
									: whole ? null : permissiveAnswer(canonical, upper, name));
				}
				else {
					found = viaUses != null
							? answer.spelling().equals(viaUses) && LispNames.STATUS_INHERITED.equals(answer.status())
							: answer.spelling().equals(name) && PackageRegistry.isClMemberName(name)
									|| !whole && answer.equals(permissiveAnswer(canonical, upper, name));
				}
				if (!found) {
					present.add(List.of(name, answer.spelling(), answer.status()));
				}
			}
			if (whole) {
				// The symbols the program makes without reading them are the package's
				// own, where it has no symbol of the name yet.
				for (String spelling : ownByPackage.getOrDefault(canonical, List.of())) {
					String name = LispSymbol.memberName(spelling);
					if (spelling.endsWith(name) && accessibleIn(canonical, name, s -> false) == null) {
						present.add(List.of(name, spelling, LispNames.STATUS_INTERNAL));
					}
				}
			}
			boolean usesTravel = column == null;
			if (!present.isEmpty() || usesTravel && !uses.isEmpty() || whole) {
				rows.put(upper, new AccessRow(upper, PackageRegistry.isBuiltinPackageName(canonical),
						List.copyOf(present), usesTravel ? List.copyOf(uses) : List.of(), List.of(), whole));
				if (usesTravel) {
					exporters.addAll(uses);
				}
			}
		}
		for (String used : exporters) {
			String upper = packageKeywordName(used);
			List<List<String>> exports = new ArrayList<>();
			exportRows.computeIfAbsent(used, this::exportRow)
				.exports()
				.forEach((name, spelling) -> exports.add(List.of(name, spelling)));
			AccessRow row = rows.get(upper);
			rows.put(upper,
					row == null
							? new AccessRow(upper, PackageRegistry.isBuiltinPackageName(used), List.of(), List.of(),
									List.copyOf(exports), false)
							: new AccessRow(upper, row.builtin(), row.present(), row.uses(), List.copyOf(exports),
									row.whole()));
		}
		return rows;
	}

	/**
	 * Whether the answer a package gives for a name packs as an entry of a
	 * {@code %baked-access%} row: its spelling is a prefix and the name, and holds no
	 * control character, which ends an entry there. A package with one that does not is
	 * not taken to be known whole, since the entry would be left out.
	 */
	private boolean packsAsAccessEntry(String canonical, String name) {
		Accessible answer = accessibleIn(canonical, name, s -> false);
		return answer == null
				|| answer.spelling().endsWith(name) && answer.spelling().chars().noneMatch(ch -> ch < ' ');
	}

	/**
	 * What a compiled lookup answers from the accessible symbols of a package known
	 * whole, as it reads them from the package's {@code %baked-packages%} row: by name,
	 * each spelling that holds a colon or names an external symbol, the first of a name
	 * in the row's order -- external where the row's external symbols hold the name,
	 * internal where the spelling starts with the package's own name, inherited
	 * otherwise. Any other spelling with no colon is {@code cl}'s or {@code cl-user}'s,
	 * which the reading leaves to the table of the standard names and to the row. The
	 * reading itself is {@code LispMacroExpander}'s {@code %baked-access-column}; the two
	 * must agree, since a row holds exactly what this does not answer as
	 * {@link #accessible} does.
	 */
	private Map<String, Accessible> columnAnswers(String canonical, String upper) {
		List<Accessible> entries = accessibleEntriesOf(canonical);
		Set<String> externals = new HashSet<>();
		for (Accessible entry : entries) {
			if (LispNames.STATUS_EXTERNAL.equals(entry.status())) {
				externals.add(LispSymbol.memberName(entry.spelling()));
			}
		}
		String own = upper + ":";
		Map<String, Accessible> answers = new HashMap<>();
		for (Accessible entry : entries) {
			String spelling = entry.spelling();
			String name = LispSymbol.memberName(spelling);
			boolean external = externals.contains(name);
			if (external || spelling.indexOf(':') >= 0) {
				answers.putIfAbsent(name, new Accessible(spelling, external ? LispNames.STATUS_EXTERNAL
						: spelling.startsWith(own) ? LispNames.STATUS_INTERNAL : LispNames.STATUS_INHERITED));
			}
		}
		return answers;
	}

	/**
	 * What a package exports to its users -- {@link #inheritedFrom}'s answers -- split
	 * into the symbols homed elsewhere than {@code cl} and the standard names.
	 */
	private ExportRow exportRow(String used) {
		Map<String, String> out = new java.util.LinkedHashMap<>();
		Set<String> standard = new java.util.TreeSet<>();
		for (String name : new java.util.TreeSet<>(this.registry.get(used).externals())) {
			LispSymbol spelling = usedExport(used, name);
			if (spelling == null) {
				continue;
			}
			if (spelling.name().equals(name) && PackageRegistry.isClMemberName(name)) {
				standard.add(name);
			}
			else {
				out.put(name, spelling.name());
			}
		}
		return new ExportRow(out, standard);
	}

	/**
	 * Whether a package reaches the standard names through a use of {@code cl} -- what
	 * decides whether a lookup in it with a computed name needs the table of them.
	 * @param pkgDesignator the package name as given
	 * @return whether the package exists and uses {@code cl}
	 */
	public synchronized boolean usesCl(String pkgDesignator) {
		String pkg = findGlobalPackageName(pkgDesignator);
		return pkg != null && this.registry.contains(pkg)
				&& this.registry.get(pkg).useList().contains(LispNames.CL_PKG);
	}

	/**
	 * The answer a compiled {@code find-symbol} builds when no table row answers: the
	 * bare internal name in {@code cl-user}, the internal {@code PKG::NAME} in a package
	 * the program defines (an export of it answers from its row), the single-colon
	 * external spelling in a pre-seeded package (whose rows a computed lookup does not
	 * carry).
	 */
	private static Accessible permissiveAnswer(String canonical, String upper, String name) {
		if (LispNames.CL_USER_PKG.equals(canonical)) {
			return new Accessible(LispSymbol.clUserSpelling(name), LispNames.STATUS_INTERNAL);
		}
		return PackageRegistry.isBuiltinPackageName(canonical)
				? new Accessible(upper + ":" + name, LispNames.STATUS_EXTERNAL)
				: new Accessible(upper + "::" + name, LispNames.STATUS_INTERNAL);
	}

	/**
	 * {@link #internSpelling(String)} against an EXPLICIT package instead of the current
	 * one, backing the two-argument {@code (intern name package)}. The {@code keyword}
	 * pseudo-package answers with the {@code :}-prefixed spelling directly, since it has
	 * no registration to intern into.
	 * @param packageDesignator the package to intern into
	 * @param name the bare name to intern
	 * @return the canonical spelling for that package
	 * @throws LispPackageException if no such package exists
	 */
	public synchronized String internSpellingIn(String packageDesignator, String name) {
		return internSpellingIn(packageDesignator, name, false);
	}

	/**
	 * As {@link #internSpellingIn(String, String)}, recording a freshly minted name in
	 * the designated package when {@code record} is true (see
	 * {@link #internSpelling(String, boolean)}).
	 * @param packageDesignator the package to intern into
	 * @param name the bare name to intern
	 * @param record whether to record a freshly minted name in its package
	 * @return the canonical spelling for that package
	 * @throws LispPackageException if no such package exists
	 */
	public synchronized String internSpellingIn(String packageDesignator, String name, boolean record) {
		String pkg = findPackageName(packageDesignator);
		if (pkg == null) {
			throw new LispPackageException("No such package: " + packageDesignator);
		}
		if ("keyword".equals(pkg)) {
			return ":" + name;
		}
		// The name is the member's whole name, so a colon in it is a constituent, never a
		// package marker: spelled as a run-time read spells |a:b|. The one-argument
		// intern keeps taking such a name as spelled (internSpellingExact).
		String member = name.indexOf(':') >= 0 ? PackageRegistry.currentPackageSpelling(name) : name;
		String saved = current();
		setCurrent(pkg);
		try {
			return internSpelling(member, record);
		}
		finally {
			setCurrent(saved);
		}
	}

	/**
	 * The canonical registered name of a runtime package designator, or null when no such
	 * package exists. The {@code keyword} pseudo-package answers as {@code "keyword"}
	 * even though it is not a registration (its "symbols" are the keywords). This backs
	 * the runtime {@code find-package}: rontolisp has no package objects, so a "package"
	 * at runtime is its canonical name (as a keyword) and {@code eq} compares those by
	 * name.
	 * @param designator the package name as given (any case, nickname allowed)
	 * @return the canonical registered name, or null
	 */
	public synchronized @Nullable String findPackageName(String designator) {
		String local = this.registry.localNicknames(current()).get(designator);
		return local != null ? local : findGlobalPackageName(designator);
	}

	/**
	 * {@link #findPackageName} past the current package's own nicknames: for a name that
	 * is a package's name already, such as a symbol's qualifier, and for what the compile
	 * paths ask when the current package is merely the program's last.
	 * @param designator the package name as given (any case, global nickname allowed)
	 * @return the canonical registered name, or null
	 */
	public synchronized @Nullable String findGlobalPackageName(String designator) {
		if (designator.isEmpty()) {
			return null;
		}
		if ("KEYWORD".equals(designator) || "keyword".equals(designator)) {
			return "keyword";
		}
		String canonical = this.registry.canonicalName(PackageRegistry.canonicalBuiltinName(designator));
		if (this.registry.contains(canonical)) {
			return this.registry.canonicalName(canonical);
		}
		return null;
	}

	/**
	 * The table a compiled backend bakes in so a COMPUTED {@code (find-package x)} can be
	 * answered without a registry: every designator that names a package (canonical names
	 * and nicknames, upcased) mapped to the upcased canonical name the "package value"
	 * keyword is built from. Read AFTER {@link #resolveProgram}, so it covers every
	 * {@code defpackage} in the program. The interpreter does not use it -- it keeps the
	 * live registry and therefore also sees packages created after compilation would have
	 * frozen this snapshot.
	 * @return the designator-to-package-name table, in a deterministic order
	 */
	public synchronized Map<String, String> runtimePackageTable() {
		Map<String, String> table = new java.util.TreeMap<>();
		Map<String, String> designators = new java.util.HashMap<>(this.registry.designatorTable());
		// The keyword pseudo-package is not a registration (its "symbols" are the
		// keywords), so findPackageName special-cases it and so must this table.
		designators.put("keyword", "keyword");
		designators.put("KEYWORD", "keyword");
		designators.forEach((designator, canonical) -> table.put(designator, packageKeywordName(canonical)));
		return table;
	}

	/**
	 * The table a compiled backend bakes in so {@code list-all-packages},
	 * {@code package-use-list} and {@code package-used-by-list} can be answered without a
	 * registry: every registered package's UPCASED canonical name mapped to the upcased
	 * canonical names of the packages it uses. Read AFTER {@link #resolveProgram}, so it
	 * covers every {@code defpackage} in the program; the interpreter does not use it --
	 * it keeps the live registry. The {@code keyword} pseudo-package is a member here for
	 * the same reason it is in {@link #runtimePackageTable}: {@code find-package} answers
	 * for it, so the listing must contain it.
	 * @return the package-to-use-list table, in a deterministic order
	 */
	public synchronized Map<String, List<String>> runtimePackageUseTable() {
		Map<String, List<String>> table = new java.util.TreeMap<>();
		for (String canonical : new java.util.TreeSet<>(this.registry.designatorTable().values())) {
			LispPackage pkg = this.registry.get(canonical);
			List<String> used = new ArrayList<>();
			if (pkg != null) {
				used.addAll(pkg.useList());
			}
			table.put(packageKeywordName(canonical), List.copyOf(used));
		}
		table.putIfAbsent("KEYWORD", List.of());
		return table;
	}

	/**
	 * One entry of {@link #runtimeBakedPackages}: everything a compiled program needs to
	 * answer the runtime package API without a registry.
	 *
	 * @param name the upcased canonical package name
	 * @param use the upcased canonical names of the used packages
	 * @param nicknames the nickname strings
	 * @param accessible the canonically spelled accessible symbols (the
	 * {@code do-symbols} universe of this package)
	 * @param externals the canonically spelled external symbols (the
	 * {@code do-external-symbols} universe)
	 * @param imports the recorded import redirects as {@code (member, home)} pairs
	 * (member verbatim, home upcased) -- what spells an enumerated re-export at its true
	 * home
	 * @param shadows the canonically spelled shadowing symbols (the
	 * {@code package-shadowing-symbols} answer)
	 * @param madeInImage whether the compile image made the package by running code
	 * ({@link PackageRegistry#isImagePackage}), which the program's {@code make-package}
	 * of that name answers once
	 */
	public record BakedPackage(String name, java.util.List<String> use, java.util.List<String> nicknames,
			java.util.List<LispSymbol> accessible, java.util.List<LispSymbol> externals,
			java.util.List<java.util.List<String>> imports, java.util.List<LispSymbol> shadows, boolean madeInImage) {
	}

	/**
	 * The table a compiled backend injects as {@code %baked-packages%} when the program
	 * can create, enumerate or nickname packages at run time: one entry per registered
	 * package (plus the {@code keyword} pseudo-package), in a deterministic order. Read
	 * AFTER {@link #resolveProgram}, like {@link #runtimePackageUseTable}. The
	 * interpreter does not use it -- it keeps the live registry.
	 * @return the baked package entries
	 */
	public synchronized java.util.List<BakedPackage> runtimeBakedPackages() {
		java.util.List<BakedPackage> out = new java.util.ArrayList<>();
		for (String canonical : new java.util.TreeSet<>(this.registry.designatorTable().values())) {
			String name = packageKeywordName(canonical);
			java.util.List<String> used = new java.util.ArrayList<>();
			LispPackage pkg = null;
			try {
				pkg = this.registry.get(canonical);
			}
			catch (LispPackageException ignored) {
				// A nickname-only designator value cannot happen (values are
				// canonical names), but stay total: the entry keeps empty lists.
			}
			if (pkg != null) {
				used.addAll(pkg.useList());
			}
			java.util.List<LispSymbol> accessible;
			java.util.List<LispSymbol> externals;
			java.util.List<LispSymbol> shadows = new java.util.ArrayList<>();
			try {
				accessible = new java.util.ArrayList<>();
				externals = new java.util.ArrayList<>();
				for (Accessible entry : accessibleEntriesOf(canonical)) {
					accessible.add(new LispSymbol(entry.spelling()));
					if (LispNames.STATUS_EXTERNAL.equals(entry.status())) {
						externals.add(new LispSymbol(entry.spelling()));
					}
				}
				for (String spelling : shadowingSymbolsOf(canonical)) {
					shadows.add(new LispSymbol(spelling));
				}
			}
			catch (LispPackageException ignored) {
				accessible = java.util.List.of();
				externals = java.util.List.of();
			}
			java.util.List<String> nicknames = pkg == null ? java.util.List.of()
					: this.registry.nicknamesFor(canonical);
			java.util.List<java.util.List<String>> imports = new java.util.ArrayList<>();
			if (pkg != null) {
				new java.util.TreeMap<>(pkg.imports())
					.forEach((member, home) -> imports.add(java.util.List.of(member, home)));
			}
			out.add(new BakedPackage(name, java.util.List.copyOf(used), nicknames, accessible, externals,
					java.util.List.copyOf(imports), java.util.List.copyOf(shadows),
					this.registry.isImagePackage(canonical)));
		}
		if (out.stream().noneMatch(entry -> "KEYWORD".equals(entry.name()))) {
			out.add(new BakedPackage("KEYWORD", java.util.List.of(), java.util.List.of(), java.util.List.of(),
					java.util.List.of(), java.util.List.of(), java.util.List.of(), false));
		}
		return out;
	}

	/**
	 * The canonical name of the package a symbol lives in: the qualifier of a qualified
	 * spelling, {@code "keyword"} for a keyword, {@code cl} for a standard symbol,
	 * {@code cl-user} otherwise; null for an uninterned ({@code #:}) symbol. The runtime
	 * {@code symbol-package} answer, kept consistent with {@link #findPackageName} so the
	 * two are {@code eq}-comparable (ironclad's {@code massage-symbol} pattern).
	 * @param symbolName the stored symbol name
	 * @return the canonical package name, or null
	 */
	public synchronized @Nullable String symbolPackageName(String symbolName) {
		String home = homeOf(symbolName);
		if (home == null || "keyword".equals(home)) {
			return home;
		}
		// A symbol unintern took out of its home package has none (CL's symbol-package
		// nil), until an intern of the name homes it again.
		String registered = this.registry.canonicalName(home);
		if (this.registry.isUnhomed(registered, LispSymbol.memberName(symbolName))) {
			return null;
		}
		return home;
	}

	/**
	 * The canonical spelling {@code (find-symbol name pkg)} yields, or null when the
	 * package does not provide the name -- {@link #accessible} without an image probe.
	 * @param pkgDesignator the package name as given
	 * @param member the verbatim symbol name
	 * @return the canonical spelling, or null
	 */
	public synchronized @Nullable String memberSpelling(String pkgDesignator, String member) {
		Accessible found = accessible(pkgDesignator, member, s -> false);
		return found == null ? null : found.spelling();
	}

	/**
	 * The accessibility status {@code (find-symbol name pkg)} answers as its SECOND
	 * value: {@code :external}, {@code :internal}, {@code :inherited}, or null when the
	 * package does not provide the name -- the status half of {@link #accessible}, so the
	 * pair is null together (CL's own invariant).
	 * @param pkgDesignator the package name as given
	 * @param member the verbatim symbol name
	 * @return the status keyword spelling (with its leading colon), or null
	 */
	public synchronized @Nullable String memberStatus(String pkgDesignator, String member) {
		Accessible found = accessible(pkgDesignator, member, s -> false);
		return found == null ? null : found.status();
	}

	private static String operatorMember(LispSymbol op) {
		PackageRegistry.QualifiedName qn = op.qualifiedName();
		return qn == null ? op.name() : qn.member();
	}

	private static LispVal quotedSymbol(String name) {
		return new LispCons(ReaderSymbols.QUOTE, new LispCons(new LispSymbol(name), LispNil.INSTANCE));
	}

	/**
	 * Whether the symbol spelled {@code symbolName} prints WITHOUT its package qualifier
	 * in the current package -- CLHS 22.1.3.3.1: no qualifier when the symbol is
	 * accessible in {@code *package*} (its own, inherited through {@code :use} as an
	 * external, or imported), {@code pkg:name} / {@code pkg::name} otherwise. Decided
	 * exactly as a reference is resolved: the symbol is accessible when an unqualified
	 * reference to its name in the current package resolves to it. The interpreter's
	 * printer asks this against the LIVE registry ({@code LispEvaluator},
	 * {@code %symbol-print-bare-p}); the compile paths bake the same answers into a
	 * {@link SymbolPrintTable}. A bare spelling asks the same question of a {@code cl} or
	 * {@code cl-user} symbol: the package may read that name as something else.
	 * @param symbolName the stored (canonical) symbol name
	 * @return {@code true} when the symbol prints without a qualifier; also for a keyword
	 * or an uninterned symbol, which prints as it is
	 */
	public synchronized boolean printsBare(String symbolName) {
		if (symbolName.startsWith(":") || symbolName.startsWith("#:")) {
			return true;
		}
		if (symbolName.isEmpty()) {
			return printsBare(LispSymbol.CL_USER_EMPTY_NAME);
		}
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(symbolName);
		if (qn != null && this.registry.canonicalName(qn.pkg()).equals(current())) {
			return true;
		}
		boolean savedProbing = this.probing;
		this.probing = true;
		try {
			if (resolveUnqualified(qn == null ? symbolName : qn.member()).name().equals(symbolName)) {
				return true;
			}
			// A standard name with no operator behind it, nil and t among them, is no cl
			// symbol to the resolver but still the one a package using cl inherits. A
			// shadow or an import has already answered above.
			LispPackage here = this.registry.get(current());
			return qn == null && currentUsesCl() && PackageRegistry.isClMemberName(symbolName)
					&& !PackageRegistry.isClSymbol(symbolName) && !here.shadows(symbolName)
					&& !here.imports().containsKey(symbolName);
		}
		catch (LispPackageException ex) {
			return false;
		}
		finally {
			this.probing = savedProbing;
		}
	}

	/**
	 * What the symbol spelled bare prints in front of its name in the current package:
	 * nothing where the package reads the name as this symbol, else the qualifier of its
	 * home, {@code cl} or {@code cl-user}. SBCL's spellings, the packages' names. An
	 * instance's tag has no home, so it stays as it is, like a spelling holding a colon.
	 * @param bareName the stored symbol name, carrying no qualifier
	 * @return the prefix, or {@code null} when it prints bare
	 */
	public synchronized @Nullable String bareSymbolPrefix(String bareName) {
		if (LispSymbol.framedClUserMember(bareName) != null) {
			return printsBare(bareName) ? null : SymbolPrintTable.CL_USER_PREFIX;
		}
		if (bareName.startsWith(LispLayout.CLASS_TAG_PREFIX) || bareName.startsWith(LispLayout.STRUCT_TAG_PREFIX)
				|| PackageRegistry.splitQualified(bareName) != null || printsBare(bareName)) {
			return null;
		}
		return PackageRegistry.isClMemberName(bareName) ? SymbolPrintTable.CL_PREFIX : SymbolPrintTable.CL_USER_PREFIX;
	}

	/**
	 * Whether the current package is {@code cl-user} as the registry seeded it -- using
	 * only {@code cl}, importing nothing -- so that no qualified symbol can be accessible
	 * in it and the printer's raw conversion is already exact. The fast path of the
	 * printer-control renderer ({@code %print-package-raw-p}).
	 * @return {@code true} when the raw conversion needs no accessibility check
	 */
	public synchronized boolean currentPackageIsPristineClUser() {
		return LispNames.CL_USER_PKG.equals(current()) && clUserIsPristine();
	}

	/**
	 * Whether {@code cl-user} is as the registry seeded it: using only {@code cl},
	 * importing and shadowing nothing, with no nickname of its own.
	 * @return {@code true} when no qualified symbol can be accessible in it
	 */
	public synchronized boolean clUserIsPristine() {
		LispPackage clUser = this.registry.get(LispNames.CL_USER_PKG);
		return clUser != null && clUser.useList().equals(List.of(LispNames.CL_PKG)) && clUser.imports().isEmpty()
				&& clUser.shadows().isEmpty() && !this.clUserNicknamed;
	}

	/**
	 * Whether {@code cl-user} is as the registry seeded it but for the Gray stream names
	 * {@link #useGrayNames} gave it.
	 * @return whether no other package's symbol is accessible in it
	 */
	public synchronized boolean clUserUsesGrayNamesAlone() {
		LispPackage clUser = this.registry.get(LispNames.CL_USER_PKG);
		return clUser.useList().equals(List.of(LispNames.CL_PKG, LispNames.SB_GRAY_PKG)) && clUser.imports().isEmpty()
				&& !this.clUserNicknamed;
	}

	/**
	 * The Gray stream names {@code cl-user} reads as the protocol's: those the program
	 * has not made its own.
	 * @return the symbols, by spelling, in name order
	 */
	public synchronized List<String> grayNamesOfClUser() {
		LispPackage clUser = this.registry.get(LispNames.CL_USER_PKG);
		return GRAY_SYMBOLS.stream().filter(symbol -> !clUser.owns(LispSymbol.memberName(symbol))).toList();
	}

	/**
	 * Which form of the program {@link #resolveProgram} resolved left {@code cl-user} for
	 * the first time other than the registry seeded it ({@link #clUserIsPristine}).
	 * @return the form's index in the resolved program, or -1 where none did
	 */
	public synchronized int clUserWidenedAt() {
		return this.clUserWidenedAt;
	}

	/**
	 * What {@code cl-user} reads without a qualifier besides its own symbols and
	 * {@code cl}'s: what the printer of a program that is in no other package asks.
	 *
	 * @param used the packages {@code cl-user} uses besides {@code cl}, as a symbol's
	 * qualifier spells them: their external symbols print bare. None where {@code extra}
	 * holds every symbol that prints bare
	 * @param extra the symbols that print bare although that rule says otherwise,
	 * imported or another package's that a used one exports
	 * @param excluded those that do not although it says they do, shadowed or named like
	 * a symbol {@code cl-user} reads first
	 */
	public record WidenedClUser(List<String> used, List<String> extra, List<String> excluded) {

		/** How many symbols are asked for one by one, and before the rule. */
		public static final int LISTED = 8;

	}

	/**
	 * {@link WidenedClUser} for a program in which nothing but {@code cl-user} is ever
	 * current. Read after {@link #resolveProgram}, over the RESOLVED program, as
	 * {@link #symbolPrintTable} is, whose rule and corrections these are; the corrections
	 * hold the symbols the program can print alone.
	 * @param resolvedProgram the resolved top-level forms
	 * @param unspelledNames whether the program can print a name no quoted datum of it
	 * spells: any symbol it names, an import, and one a used package of its own exports
	 * @return the answers, or {@code null} where the program can print no symbol
	 * {@code cl-user} has come to read
	 */
	public synchronized @Nullable WidenedClUser widenedClUser(List<LispVal> resolvedProgram, boolean unspelledNames) {
		LispPackage clUser = this.registry.get(LispNames.CL_USER_PKG);
		if (clUser == null) {
			return null;
		}
		// No symbol is spelled sb-gray's: the Gray stream names are rontolisp's.
		List<String> used = clUser.useList()
			.stream()
			.filter(name -> !LispNames.CL_PKG.equals(name) && !LispNames.SB_GRAY_PKG.equals(name))
			.toList();
		Set<String> symbols = new LinkedHashSet<>();
		for (LispVal form : resolvedProgram) {
			collectPrintableQualifiedSymbols(form, symbols);
			if (unspelledNames) {
				collectQualifiedSymbols(form, symbols);
			}
		}
		String savedPackage = current();
		boolean savedProbing = this.probing;
		this.probing = true;
		setCurrent(LispNames.CL_USER_PKG);
		try {
			if (unspelledNames) {
				// A built-in package exports too many of another's for a list.
				Stream<String> exported = used.stream()
					.filter(name -> !PackageRegistry.isBuiltinPackageName(name))
					.map(this.registry::get)
					.filter(Objects::nonNull)
					.flatMap(pkg -> pkg.externals().stream());
				Stream.concat(clUser.imports().keySet().stream(), exported)
					.sorted()
					.forEach(name -> collectQualifiedSymbols(resolveUnqualified(name), symbols));
				if (clUser.uses(LispNames.SB_GRAY_PKG)) {
					symbols.addAll(GRAY_SYMBOLS);
				}
			}
			List<String> bare = new ArrayList<>();
			List<String> extra = new ArrayList<>();
			List<String> excluded = new ArrayList<>();
			for (String symbol : symbols) {
				PackageRegistry.QualifiedName qn = Objects.requireNonNull(PackageRegistry.splitQualified(symbol));
				String home = this.registry.canonicalName(qn.pkg());
				if (LispNames.CL_USER_PKG.equals(home)) {
					continue;
				}
				boolean rule = !qn.internal() && used.contains(home);
				boolean truth = printsBare(symbol);
				if (truth) {
					bare.add(symbol);
				}
				if (rule != truth) {
					(truth ? extra : excluded).add(symbol);
				}
			}
			if (bare.isEmpty() && (used.isEmpty() || !unspelledNames)) {
				return null;
			}
			return !unspelledNames && bare.size() <= WidenedClUser.LISTED
					? new WidenedClUser(List.of(), List.copyOf(bare), List.of())
					: new WidenedClUser(used, List.copyOf(extra), List.copyOf(excluded));
		}
		finally {
			setCurrent(savedPackage);
			this.probing = savedProbing;
		}
	}

	/**
	 * The {@link SymbolPrintTable} a compiled backend bakes in so its printer can drop
	 * the qualifier of an accessible symbol without a registry. Read AFTER
	 * {@link #resolveProgram}, over the RESOLVED program: the correction lists are
	 * computed for every package-qualified symbol that occurs in it -- in quoted data,
	 * where the program can print no other name -- and for every one its string literals
	 * spell, against every registered package it can make current, by asking
	 * {@link #printsBare} the same question the interpreter asks at print time -- so the
	 * two agree on every symbol the program spells, and a symbol interned at run time
	 * under another name follows the structural rule alone.
	 * @param resolvedProgram the resolved top-level forms
	 * @param packages the packages the program can make current
	 * @param held the names the string literals the program reads or interns spell, as
	 * read in no package, each with the packages that are current no more by then
	 * @return the table, in a deterministic order
	 */
	public synchronized SymbolPrintTable symbolPrintTable(List<LispVal> resolvedProgram, CurrentPackages packages,
			Map<String, Set<String>> held) {
		java.util.Set<String> occurring = new java.util.LinkedHashSet<>();
		// Nil and t reach the printer from anywhere, spelled or not.
		java.util.Set<String> printableBare = new java.util.LinkedHashSet<>(List.of("NIL", "T"));
		for (LispVal form : resolvedProgram) {
			if (packages.unspelledNames()) {
				collectQualifiedSymbols(form, occurring);
			}
			else {
				collectPrintableQualifiedSymbols(form, occurring);
			}
			collectPrintableBareSymbols(form, printableBare, !packages.unspelledNames());
		}
		if (packages.unspelledNames() && this.registry.designatorTable().containsKey(LispNames.SB_GRAY_PKG)) {
			occurring.addAll(GRAY_SYMBOLS);
		}
		boolean runtimePackages = (packages.any() || packages.evaluated()) && this.runtimePackagesMutable;
		List<String> clPackages = new ArrayList<>();
		List<String> noClPackages = new ArrayList<>();
		if (packages.named().contains(CurrentPackages.KEYWORD)) {
			noClPackages.add(CurrentPackages.KEYWORD);
		}
		java.util.SequencedMap<String, List<String>> rows = new java.util.LinkedHashMap<>();
		java.util.SequencedMap<String, List<String>> extra = new java.util.LinkedHashMap<>();
		java.util.SequencedMap<String, List<String>> excluded = new java.util.LinkedHashMap<>();
		java.util.SequencedMap<String, List<String>> bareExtra = new java.util.LinkedHashMap<>();
		java.util.SequencedMap<String, List<String>> bareExcluded = new java.util.LinkedHashMap<>();
		String savedPackage = current();
		try {
			List<String> reachable = new ArrayList<>();
			for (String pkg : new java.util.TreeSet<>(this.registry.designatorTable().values())) {
				LispPackage registered = this.registry.get(pkg);
				String key = pkg;
				if (registered == null || !packages.canBe(pkg)) {
					continue;
				}
				reachable.add(pkg);
				setCurrent(pkg);
				if (readsStandardNames(pkg, registered)) {
					clPackages.add(key);
				}
				else if (packages.named().contains(key) || !PackageRegistry.isBuiltinPackageName(pkg)) {
					noClPackages.add(key);
				}
			}
			boolean readsNoCl = runtimePackages || !noClPackages.isEmpty();
			boolean standardNames = !noClPackages.isEmpty() && packages.unspelledNames();
			java.util.SequencedMap<LispSymbol, Set<String>> read = readSymbols(held, reachable);
			Set<String> clUserSymbols = new LinkedHashSet<>(printableBare);
			// A symbol that prints in cl-user alone needs no telling, nor does one where
			// every name is told cl's or cl-user's.
			if (!standardNames && !runtimePackages) {
				read.forEach((symbol, under) -> {
					if (!Set.of(LispNames.CL_USER_PKG).equals(under)) {
						collectBareSymbols(symbol, clUserSymbols);
					}
				});
			}
			clUserSymbols.removeIf(PackageRegistry::isClMemberName);
			for (String pkg : reachable) {
				LispPackage registered = this.registry.get(pkg);
				if (registered == null) {
					continue;
				}
				List<String> row = new ArrayList<>();
				row.add(pkg);
				for (String used : registered.useList()) {
					if (!LispNames.CL_PKG.equals(used) && !LispNames.SB_GRAY_PKG.equals(used)) {
						row.add(used);
					}
				}
				String key = pkg;
				if (row.size() > 1) {
					rows.put(key, List.copyOf(row));
				}
				setCurrent(pkg);
				List<LispSymbol> readHere = read.entrySet()
					.stream()
					.filter(entry -> entry.getValue().contains(pkg))
					.map(Map.Entry::getKey)
					.toList();
				Set<String> symbols = readHere.isEmpty() ? occurring : new LinkedHashSet<>(occurring);
				readHere.forEach(symbol -> collectQualifiedSymbols(symbol, symbols));
				List<String> extraHere = new ArrayList<>();
				List<String> excludedHere = new ArrayList<>();
				for (String symbol : symbols) {
					PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(symbol);
					if (qn == null) {
						continue;
					}
					String home = this.registry.canonicalName(qn.pkg());
					boolean rule = home.equals(pkg) || (!qn.internal() && row.contains(home));
					boolean truth = printsBare(symbol);
					if (truth && !rule) {
						extraHere.add(symbol);
					}
					else if (rule && !truth) {
						excludedHere.add(symbol);
					}
				}
				if (!extraHere.isEmpty()) {
					extra.put(key, List.copyOf(extraHere));
				}
				if (!excludedHere.isEmpty()) {
					excluded.put(key, List.copyOf(excludedHere));
				}
				boolean readsCl = clPackages.contains(key);
				// Nothing asks what a standard name reads in a built-in package the
				// program never names.
				boolean unasked = !readsNoCl && !readsCl;
				// What a package may read differently from the rule: a spelled symbol, a
				// standard name it imports or shadows, and, past cl's own users, any
				// standard name another package hands it.
				java.util.Set<String> candidates = new java.util.LinkedHashSet<>(printableBare);
				java.util.stream.Stream.concat(registered.imports().keySet().stream(), registered.shadows().stream())
					.filter(PackageRegistry::isClMemberName)
					.sorted()
					.forEach(candidates::add);
				if (!packageUsesCl(pkg) && !registered.useList().isEmpty()) {
					candidates.addAll(PackageRegistry.standardNames());
				}
				if (!packages.unspelledNames()) {
					candidates
						.removeIf(name -> !printableBare.contains(name) && !LispLayout.OPAQUE_NAMES.contains(name));
				}
				readHere.forEach(symbol -> collectBareSymbols(symbol, candidates));
				List<String> bareExtraHere = new ArrayList<>();
				List<String> bareExcludedHere = new ArrayList<>();
				for (String name : candidates) {
					boolean clUserSymbol = !PackageRegistry.isClMemberName(name);
					if (unasked && !clUserSymbol) {
						continue;
					}
					boolean rule = clUserSymbol ? LispNames.CL_USER_PKG.equals(pkg)
							: readsCl || PackageRegistry.isClLambdaListKeyword(name);
					// cl-user's name holding a colon or starting with a double quote is
					// asked by its own spelling
					boolean truth = printsBare(clUserSymbol && !name.isEmpty() && LispSymbol.needsClUserFrame(name)
							? LispSymbol.clUserSpelling(name) : name);
					if (truth && !rule) {
						bareExtraHere.add(name);
					}
					else if (rule && !truth) {
						bareExcludedHere.add(name);
					}
				}
				if (!bareExtraHere.isEmpty()) {
					bareExtra.put(key, List.copyOf(bareExtraHere));
				}
				if (!bareExcludedHere.isEmpty()) {
					bareExcluded.put(key, List.copyOf(bareExcludedHere));
				}
			}
			clPackages.remove(LispNames.CL_USER_PKG);
			return new SymbolPrintTable(rows, extra, excluded, clUserIsPristine(),
					readsNoCl ? List.copyOf(clPackages) : List.of(), List.copyOf(noClPackages), runtimePackages,
					standardNames, readsNoCl && !standardNames ? printableStandardSymbols(resolvedProgram) : List.of(),
					List.copyOf(clUserSymbols), bareExtra, bareExcluded);
		}
		finally {
			setCurrent(savedPackage);
		}
	}

	/**
	 * The symbols the names are in each of the packages that can be current when they are
	 * read, with those each can print under. A symbol internal to the package that reads
	 * it is left out: the rule has it right in every package that does not read it too.
	 * @param names the names, each with the packages that are current no more by then
	 */
	private java.util.SequencedMap<LispSymbol, Set<String>> readSymbols(Map<String, Set<String>> names,
			List<String> packages) {
		java.util.SequencedMap<LispSymbol, Set<String>> symbols = new java.util.LinkedHashMap<>();
		boolean savedProbing = this.probing;
		this.probing = true;
		try {
			names.forEach((name, left) -> {
				List<String> under = packages.stream().filter(pkg -> !left.contains(pkg)).toList();
				for (String pkg : under) {
					setCurrent(pkg);
					LispSymbol symbol = new LispSymbol(readSpelling(name, false));
					PackageRegistry.QualifiedName qn = symbol.qualifiedName();
					if (qn == null || !qn.internal() || !this.registry.canonicalName(qn.pkg()).equals(pkg)
							|| LispSymbol.framedClUserMember(symbol.name()) != null) {
						symbols.computeIfAbsent(symbol, key -> new HashSet<>()).addAll(under);
					}
				}
			});
		}
		finally {
			this.probing = savedProbing;
		}
		return symbols;
	}

	/**
	 * The standard names a program that prints no name it does not spell can print; a
	 * stream's rendering spells its own.
	 */
	private static List<String> printableStandardSymbols(List<LispVal> resolvedProgram) {
		java.util.Set<String> names = new java.util.LinkedHashSet<>(List.of("NIL", "T", "STREAM"));
		for (LispVal form : resolvedProgram) {
			collectPrintableBareSymbols(form, names, true);
		}
		return names.stream().filter(PackageRegistry::isClMemberName).toList();
	}

	/**
	 * Whether the current package, {@code pkg}, reads the standard names as {@code cl}'s:
	 * it uses {@code cl}, or a package that re-exports most of them
	 * ({@code closer-common-lisp}, {@code clim-lisp}). The name a package reads otherwise
	 * is a correction, if the program can print it.
	 */
	private boolean readsStandardNames(String pkg, LispPackage registered) {
		if (packageUsesCl(pkg)) {
			return true;
		}
		if (registered.useList().isEmpty()) {
			return false;
		}
		List<String> names = PackageRegistry.standardNames();
		return names.stream().filter(this::printsBare).count() * 2 > names.size();
	}

	/**
	 * Every bare symbol the printer can meet from this form
	 * ({@link #forEachPrintableDatum}).
	 */
	private static void collectPrintableBareSymbols(LispVal form, java.util.Set<String> into, boolean printed) {
		forEachPrintableDatum(form, printed, datum -> collectBareSymbols(datum, into));
	}

	/**
	 * Hands on every datum of the form the printer can meet the symbols of: quoted data,
	 * a literal, and the name of a structure, class or condition, whose instances print
	 * it.
	 * @param printed whether a datum a call only compares with is left out: no such call
	 * hands it on, so a printed name is spelled elsewhere too
	 */
	private static void forEachPrintableDatum(LispVal form, boolean printed, Consumer<LispVal> data) {
		if (!(form instanceof LispCons cons)) {
			if (form instanceof LispArray || form instanceof LispStructLiteral || form instanceof LispCircularLiteral) {
				data.accept(form);
			}
			return;
		}
		if (cons.car() instanceof LispSymbol op && cons.cdr() instanceof LispCons rest) {
			switch (op.name()) {
				case LispNames.QUOTE -> {
					data.accept(rest.car());
					return;
				}
				case LispNames.DEFSTRUCT, LispNames.DEFCLASS, LispNames.DEFINE_CONDITION ->
					data.accept(rest.car() instanceof LispCons options ? options.car() : rest.car());
				case LispNames.EQ, LispNames.EQL, LispNames.EQUAL, LispNames.TYPEP, LispNames.OBJ_IS -> {
					if (printed) {
						for (LispVal cur = rest; cur instanceof LispCons cell; cur = cell.cdr()) {
							if (!(cell.car() instanceof LispCons quote && quote.car() instanceof LispSymbol head
									&& LispNames.QUOTE.equals(head.name()))) {
								forEachPrintableDatum(cell.car(), true, data);
							}
						}
						return;
					}
				}
				default -> {
				}
			}
		}
		for (LispVal cur = form; cur instanceof LispCons cell; cur = cell.cdr()) {
			forEachPrintableDatum(cell.car(), printed, data);
		}
	}

	/**
	 * Every package-qualified symbol the printer can meet from this form, in a program
	 * that prints no name it does not spell.
	 */
	private static void collectPrintableQualifiedSymbols(LispVal form, java.util.Set<String> into) {
		forEachPrintableDatum(form, true, datum -> LispTrees.anyDatumNode(datum, node -> {
			if (node instanceof LispSymbol) {
				collectQualifiedSymbols(node, into);
			}
			return false;
		}));
	}

	private static void collectBareSymbols(LispVal datum, java.util.Set<String> into) {
		LispTrees.anyDatumNode(datum, node -> {
			if (node instanceof LispSymbol sym) {
				String name = sym.name();
				String framed = LispSymbol.framedClUserMember(name);
				if (framed != null) {
					into.add(framed);
				}
				else if (!sym.isKeyword() && !name.startsWith("#:") && !PackageRegistry.isClInternal(name)
						&& PackageRegistry.splitQualified(name) == null) {
					into.add(name);
				}
			}
			return false;
		});
	}

	/**
	 * Every package-qualified symbol spelled anywhere in the form (quoted data included).
	 */
	private static void collectQualifiedSymbols(LispVal form, java.util.Set<String> into) {
		if (form instanceof LispSymbol sym) {
			if (!sym.isKeyword() && !sym.name().startsWith("#:") && sym.qualifiedName() != null) {
				into.add(sym.name());
			}
			return;
		}
		for (LispVal cur = form; cur instanceof LispCons cell; cur = cell.cdr()) {
			collectQualifiedSymbols(cell.car(), into);
			if (!(cell.cdr() instanceof LispCons) && !(cell.cdr() instanceof LispNil)) {
				collectQualifiedSymbols(cell.cdr(), into);
			}
		}
	}

}
