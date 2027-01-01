package am.ik.rontolisp.eval;

import java.io.OutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

import am.ik.rontolisp.ClConstants;
import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LambdaLists;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.ReaderSymbols;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.SpecialDeclarations;
import am.ik.rontolisp.compiler.EvalReferences;
import am.ik.rontolisp.macro.AssignedVariables;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.CompiledTemplates;
import am.ik.rontolisp.macro.ExpanderDefinition;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.MacroCallShapes;
import am.ik.rontolisp.macro.MethodCombinations;
import am.ik.rontolisp.macro.MopEvalCapture;
import am.ik.rontolisp.macro.SpecialVarCollector;
import am.ik.rontolisp.macro.SplicedForms;
import am.ik.rontolisp.macro.StoredPlaces;
import am.ik.rontolisp.macro.SymbolCensus;
import am.ik.rontolisp.macro.UserMacroRows;
import am.ik.rontolisp.macro.WrittenReports;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispPackage;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.compiler.CompileWarnings;
import am.ik.rontolisp.compiler.OperatorFunctions;
import am.ik.rontolisp.compiler.SplicedComponentGroups;
import am.ik.rontolisp.reader.FeaturePushes;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * Compile-path expansion of user macros defined with {@code defmacro}. Runs in the CLI
 * before the JVM/WASM compilers (after {@link am.ik.rontolisp.cli.LoadInliner} splices
 * {@code load}ed files), mirroring how the compilers never see {@code load}: each
 * top-level {@code (defmacro ...)} is evaluated into an internal {@link LispEvaluator}
 * (which runs the macro bodies at compile time) and removed from the program, and every
 * macro call in the remaining forms is fully expanded. The backends therefore compile
 * only ordinary forms and need no macro support of their own. Top-level {@code defun}s
 * are also registered into the macro-time evaluator (registration only, no body runs) so
 * a macro body can call helper functions defined in the same program. The interpreter
 * does not use this pass; it expands user macros natively at evaluation time.
 */
public final class UserMacroExpander {

	private UserMacroExpander() {
	}

	/**
	 * Expands user macros in the program and removes the {@code defmacro} forms. Returns
	 * the program unchanged when it defines no macros.
	 * @param program the top-level forms
	 * @return the program with macro definitions consumed and macro calls expanded
	 */
	public static List<LispVal> expand(List<LispVal> program) {
		return expand(program, null);
	}

	/**
	 * Expands user macros like {@link #expand(List)}, reading the forms in front of
	 * {@code programHead} -- the libraries a compile path spliced before the program --
	 * as implementation source, whose names no package records.
	 * @param program the top-level forms
	 * @param programHead the program's own first form before any splice, or null
	 * @return the program with macro definitions consumed and macro calls expanded
	 */
	public static List<LispVal> expand(List<LispVal> program, @Nullable LispVal programHead) {
		return expand(program, programHead, Features.INTERPRETER);
	}

	/**
	 * Expands user macros like {@link #expand(List, LispVal)}, with what the command line
	 * declared in the macro-time {@code *features*}, as on the interpreter.
	 * @param program the top-level forms
	 * @param programHead the program's own first form before any splice, or null
	 * @param features the feature set the program was read with
	 * @return the program with macro definitions consumed and macro calls expanded
	 */
	public static List<LispVal> expand(List<LispVal> program, @Nullable LispVal programHead, Features features) {
		return expand(program, programHead, features, null, false);
	}

	/**
	 * Expands user macros like {@link #expand(List, LispVal, Features)}, handing the
	 * program's own macros and places to {@code rows} for a compiled {@code eval} to run,
	 * and carrying each definition of the program's own that the pass consumed where it
	 * stood ({@link ConsumedDefinitions}), ahead of the next form it emits.
	 * @param program the top-level forms
	 * @param programHead the program's own first form before any splice, or null
	 * @param features the feature set the program was read with
	 * @param rows receives the macros and the places the pass consumed, unless it defined
	 * none: the program then holds a mark of each place
	 * ({@link LispNames#PLACE_DEFINITION}), which {@code EvalReferences.placed} takes
	 * out. Null leaves no mark
	 * @param carrying whether the answer carries the consumed definitions: no backend
	 * compiles a program that does, and it holds no mark
	 * @return the program with macro definitions consumed and macro calls expanded
	 */
	public static List<LispVal> expand(List<LispVal> program, @Nullable LispVal programHead, Features features,
			@Nullable Consumer<UserMacroRows> rows, boolean carrying) {
		// Splice top-level (progn ...)/(eval-when ...) first so a defmacro nested in
		// the (eval-when (:compile-toplevel ...) (defmacro ...)) idiom is seen (and
		// nested defuns become top-level for the compilers' Pass 1). The members an
		// eval-when evaluates at compile time are remembered: the macro-time evaluator
		// runs them too (Session#accept). So is the notinline a locally declares, which
		// its members expand no compiler macro under.
		SplicedForms spliced = new SplicedForms();
		List<LispVal> flat = LispMacroExpander.flattenTopLevel(program, spliced);
		// Also activate for macroexpand/macroexpand-1 calls: their literal quoted
		// arguments are folded to the expansion here, even when no macro is defined.
		// Read-eval markers ((%read-eval datum), the shape the marker-mode reader wraps
		// #. in) also activate the pass: they resolve against the macro-time evaluator
		// per top-level form, mirroring the interpreter's loadFile timing.
		// A program that can ask what a package holds activates it for that evaluator's
		// reader, which leaves what it read for the compilers (.kb/packages.md, "What a
		// program read"). So does an eval-when evaluating a member at compile time, as
		// compile-file does: what it makes -- a package -- is there for the forms after
		// it.
		boolean asksWhatWasRead = LispPreludeLibrary.asksWhatWasRead(flat);
		// What activates the pass, each a walk of the program that reads it alone: asked
		// together where the threads pay, and answered as asking one after another.
		if (!spliced.anyEvaluatedAtCompileTime() && !am.ik.rontolisp.compiler.ParallelScans.anyYes(flat.size(),
				() -> flat.stream().anyMatch(UserMacroExpander::onlyDefinesMacros),
				() -> flat.stream().anyMatch(UserMacroExpander::usesNestedDefinition),
				() -> flat.stream().anyMatch(UserMacroExpander::usesNestedMethodCombination),
				() -> flat.stream().anyMatch(UserMacroExpander::writesMacroFunction),
				() -> LispMacroExpander.usesRuntimeSetfCompilerMacroFunction(flat),
				() -> flat.stream().anyMatch(UserMacroExpander::usesMacroexpand),
				() -> flat.stream().anyMatch(UserMacroExpander::usesMacrolet),
				() -> flat.stream().anyMatch(UserMacroExpander::usesNoErrorLambdaList),
				() -> flat.stream().anyMatch(UserMacroExpander::usesSymbolMacrolet), () -> bindsSlotToGlobal(flat),
				() -> flat.stream().anyMatch(UserMacroExpander::usesDefineSymbolMacro),
				() -> flat.stream().anyMatch(UserMacroExpander::usesReadEvalMarker),
				() -> flat.stream().anyMatch(UserMacroExpander::usesComputedDeftype),
				() -> flat.stream().anyMatch(UserMacroExpander::holdsMetaclassDefclass), () -> asksWhatWasRead,
				() -> flat.stream().anyMatch(CompiledAheadForms::spellsCandidate),
				() -> flat.stream().anyMatch(UserMacroExpander::holdsMalformedForm),
				() -> holdsComputedPackageCallInSystem(flat))) {
			return LispMacroExpander.expandSteps(flat);
		}
		Session session = new Session(flat, features);
		if (carrying) {
			session.macroEval.setConsumedDefinitions(new ArrayList<>());
		}
		else if (rows != null && session.aheadForms != null) {
			session.aheadForms.markingPlaces();
		}
		// The walk resolves a flattened form at a time: one program to the labels in it.
		session.macroEval.holdResolverDatumCopies();
		// The forms in front of the program's own first form are the libraries the
		// compile path spliced there: implementation source, read without recording.
		session.programHead = programHead;
		session.implementationPrefix = programHead != null && flat.stream().anyMatch(form -> form == programHead);
		// Each form as it reads at its turn: by the members the flatten split it into, or
		// whole where this evaluator reads it otherwise than the read ahead did.
		for (int i = 0; i < program.size(); i++) {
			LispVal form = program.get(i);
			LispVal read = session.readAtItsTurn(form);
			if (read != form) {
				session.acceptTopLevel(read);
				continue;
			}
			for (LispVal member : spliced.membersOf(flat, i)) {
				session.accept(member, spliced);
			}
		}
		ReaderMacroReads.clear();
		ImplementationNameRead.clear();
		List<LispVal> expanded = session.finish();
		UserMacroRows consumed = session.macroRows();
		if (rows != null && (!session.macroDefinitions.isEmpty() || !consumed.places().isEmpty())) {
			rows.accept(consumed);
		}
		// What the last forms' code did to the packages, for the baked tables.
		session.emitPackages();
		// The code that ran here may have changed a form in place, which what was read of
		// it before does not show.
		SymbolCensus.forget();
		if (asksWhatWasRead) {
			SymbolCensus census = SymbolCensus.of(expanded);
			expanded.add(session.macroEval.wholeReadSymbolsMarker(census::holdsMember));
		}
		return expanded;
	}

	/**
	 * One run of this pass, a top-level form at a time: the macro-time evaluator and what
	 * the forms so far left in it. {@link #expand} runs a whole program through one. The
	 * compile path's read runs each form through a SHALLOW one as it reads it
	 * ({@link ReadTimeImage}), because the readtable the evaluator holds after a form is
	 * the one the next form reads with ({@code .kb/readtables.md}): the same processing,
	 * so the readtable is the one this pass's own evaluator will hold at that form, minus
	 * what only the emitted program needs -- a shallow session expands a form's top-level
	 * macro calls only (what CLHS 3.2.3.1 processes), emits nothing and prints nothing --
	 * and plus a spliced system's defvars, which it evaluates where this pass parks them.
	 */
	static final class Session {

		private final boolean shallow;

		final LispEvaluator macroEval = new LispEvaluator(new PrintStream(OutputStream.nullOutputStream()));

		/**
		 * What this run's {@code #.} markers evaluated to: the forms here are flattened,
		 * and a label's one value may span two of them.
		 */
		private final java.util.Map<LispVal, LispVal> readTimeValues = new java.util.IdentityHashMap<>();

		// A :metaclass defclass evaluated below runs the class-definition protocol in the
		// macro-time evaluator; a build-dao-methods-style (compile nil `(lambda ()
		// ,code))
		// inside a finalize-inheritance hook is intercepted there and its folded method
		// definitions land here (see MopEvalCapture), to be spliced after the defclass as
		// top-level forms the compilers expand statically.
		private final List<LispVal> mopSplice = new ArrayList<>();

		// Every other definition the macro-time evaluator compiles lands here as a
		// registration form (CompiledTemplates); what a form's REPLAY compiled is
		// emitted before the form, so the compiled program's compile answers the same
		// definition with compiled code. One registration per pattern.
		private final List<LispVal> templateCaptures = new ArrayList<>();

		private final Set<String> templateKeys = new java.util.HashSet<>();

		// The literal forms the walk compiles ahead: each site's function joins the
		// program ahead of the form it stood in (emit). None in a shallow session.
		@Nullable private final CompiledAheadForms aheadForms;

		// The emitted program. A form joins it through emit, which hands over first what
		// code did to the packages and the functions of the sites its walk compiled
		// ahead; only finish's tables, written once the forms are in, add to it
		// directly.
		private final List<LispVal> result = new ArrayList<>();

		// The package each form of result is read in, index for index: the macro-time
		// resolver's current package when it was emitted, following the same directives
		// the compilers' resolver follows (LoadFormSubstituter spells a creation form for
		// it).
		private final List<String> resultPackages = new ArrayList<>();

		// Every top-level form as this pass RESOLVED it (canonical spellings), whatever
		// spelling `result` keeps: the compound specifiers headed by a parameterized
		// deftype are found in these (emitDeftypeInstances).
		private final List<LispVal> canonicalForms = new ArrayList<>();

		// The program's global symbol macros so far, by resolved name:
		// define-symbol-macro is a COMPILE-TIME fact here (the backends have no
		// symbol-macro table at run time), so the definition is dropped and each form
		// emitted after it is substituted through it (see emitted). A reference in an
		// earlier form does not see it, the file-compilation order CL guarantees.
		private final java.util.Map<String, LispVal> symbolMacros = new java.util.LinkedHashMap<>();

		// Nesting depth of the (%begin-system "NAME") / (%end-system) provenance
		// brackets LoadInliner puts around every spliced ASDF system. Inside them the
		// pass REPLAYS plain top-level forms into the macro-time evaluator (see
		// replayLibraryTopLevel): in CL, compiling a file requires its DEPENDENCY
		// systems loaded into the compiling image -- fully executed, registries built
		// -- and the macro-time evaluator is that image here. trivia registers its
		// vector matchers with plain top-level set-vector-matcher CALLS whose effect a
		// later match expansion reads; without the replay the pattern lookup misses
		// and the expander degrades to its structure-pattern fallback. User-file forms
		// (depth 0) keep compile-file semantics: only definitions register, and what an
		// eval-when evaluates at compile time runs; nothing else does.
		private int systemDepth;

		// The open (%asdf-component ...) brackets, innermost last: each holds the
		// systemDepth to restore when it closes. A component whose load-op leaves it
		// unread
		// (a test file) is no part of the loaded system: real ASDF never runs its forms
		// while it loads the system, so here they keep compile-file semantics, as a
		// user file's do, and systemDepth is 0 inside it.
		private final java.util.Deque<Integer> openComponents = new java.util.ArrayDeque<>();

		// The program's own top-level defmacro forms by name, last definition winning,
		// and
		// the names among them defined outside every spliced system: what a compiled
		// eval can run (macroRows).
		private final java.util.Map<String, LispCons> macroDefinitions = new java.util.LinkedHashMap<>();

		private final Set<String> programMacros = new java.util.TreeSet<>();

		// The program's own first form, as CompileFrontend saw it before any library
		// splice (the entry file's (%begin-file ...) marker when there is one), or null.
		@Nullable private LispVal programHead;

		// Whether the forms accepted so far precede programHead: the libraries
		// CompileFrontend spliced in front of the program. Their
		// names are implementation names, so the macro-time resolver records none of
		// them -- a bare lexical of theirs (http-server.lisp's OK) read into cl-user
		// would shadow the symbol a later (use-package :rove) lends.
		private boolean implementationPrefix;

		// Whether the finished program is in restart mode, asked when the walk left a
		// store beside a place of a correctable operator.
		private @Nullable Boolean restartMode;

		// The open (%begin-file P T ...) / (%end-file) load-context brackets LoadInliner
		// puts around every spliced file, innermost last, so the closing marker knows
		// whether it has a binding to undo: each holds whether the file binds *features*
		// too. The values themselves live in the macro-time evaluator's dynamic bindings,
		// which restore the enclosing file's for free.
		private final java.util.Deque<Boolean> openFiles = new java.util.ArrayDeque<>();

		// The open system and file brackets together, innermost last, true for a
		// system's: a form in a system's bracket and in none of its files is one of a
		// source the implementation has in their place
		// (PackageResolver.readingSubstitute).
		private final java.util.Deque<Boolean> openSources = new java.util.ArrayDeque<>();

		// The macro-time registry's packages when last looked at, and the count of its
		// modifications then: a package registered anew between two looks was made or
		// changed either by a directive this pass resolved, which the compilers' resolver
		// consumes as well, or by code the macro-time evaluator ran -- make-package, a
		// computed export -- which only this pass saw (changedByCode, until emit hands
		// them over).
		private long seenModifications;

		private final java.util.Map<String, LispPackage> seenPackages = new java.util.HashMap<>();

		private final Set<String> changedByCode = new java.util.TreeSet<>();

		/**
		 * A session that expands top-level macro calls only and emits and prints nothing
		 * ({@link ReadTimeImage}).
		 */
		Session(Features features) {
			this(null, features);
		}

		/**
		 * A session.
		 * @param program the program it runs, or null for a shallow one, which emits
		 * nothing
		 */
		private Session(@Nullable List<LispVal> program, Features features) {
			this.shallow = program == null;
			this.macroEval.setDeclaredFeatures(features.declaredNames());
			this.macroEval.setMopEvalSpliceSink(this.mopSplice);
			this.macroEval.setCompiledTemplateSink(this.templateCaptures);
			this.aheadForms = program == null ? null : new CompiledAheadForms(program, this::recordMacroDefinition);
			if (this.aheadForms != null) {
				this.macroEval.setCompiledAheadForms(this.aheadForms);
			}
			if (program != null) {
				this.macroEval.setPlaceStores(new PlaceStores(program));
				this.macroEval.packageResolver().readingAhead(program);
			}
			this.macroEval.packageResolver().definingNestedPackages();
			this.seenModifications = this.macroEval.packageResolver().packageModifications();
			this.seenPackages.putAll(this.macroEval.packageResolver().packageRecords());
			if (!this.shallow) {
				this.macroEval.packageResolver().notingImportedReadSymbols();
			}
		}

		/**
		 * Takes note of the packages made or changed since the last look: by a directive
		 * this pass resolved, or else by code the macro-time evaluator ran.
		 * @param directive whether what ran since is a directive's resolution
		 */
		private void notePackages(boolean directive) {
			PackageResolver resolver = this.macroEval.packageResolver();
			if (this.shallow || resolver.packageModifications() == this.seenModifications) {
				return;
			}
			java.util.Map<String, LispPackage> packages = resolver.packageRecords();
			packages.forEach((name, pkg) -> {
				if (this.seenPackages.put(name, pkg) != pkg && !directive) {
					this.changedByCode.add(name);
				}
			});
			this.seenPackages.keySet().retainAll(packages.keySet());
			this.changedByCode.retainAll(packages.keySet());
			this.seenModifications = resolver.packageModifications();
		}

		/**
		 * Runs what the macro-time resolver left of a package directive when it could not
		 * consume it -- a call still, of a package that does not exist -- where the
		 * compile image runs a form of its position: at compile time in a compile-time
		 * {@code eval-when} ({@link #evalAtCompileTime}), and in a system the compile
		 * loads ({@link #replayLibraryTopLevel}). A consumed directive left a value, not
		 * a directive.
		 * @param resolved the directive as the macro-time resolver answered it
		 * @param compileTime whether an {@code eval-when} evaluates it at compile time
		 */
		private void runUnconsumedDirective(LispVal resolved, boolean compileTime) {
			if (!isPackageDirective(resolved)) {
				return;
			}
			if (compileTime) {
				evalAtCompileTime(resolved);
			}
			else if (this.systemDepth > 0) {
				replayLibraryTopLevel(resolved);
			}
		}

		/**
		 * Resolves a top-level form through the macro-time resolver, where a package
		 * directive takes effect: what it makes, the compilers' resolver makes from the
		 * emitted form too.
		 * @param implementation whether the form is implementation source
		 * ({@link #implementationPrefix})
		 */
		private LispVal resolveTopLevel(LispVal form, boolean implementation) {
			notePackages(false);
			LispVal resolved = implementation ? this.macroEval.resolveImplementationPackages(form)
					: this.macroEval.resolvePackages(form);
			notePackages(true);
			return resolved;
		}

		/**
		 * Adds the next top-level form to the program, behind what the code the
		 * macro-time evaluator ran did to its packages since the last one: the
		 * {@code (%image-packages ...)} marker of each package it made or changed, as it
		 * holds them now ({@code .kb/packages.md}, "The compile image's packages"). The
		 * form may name a package the code made while expanding it. Behind it, the
		 * members an import clause of the form took that only this evaluator read
		 * ({@link PackageResolver#importedReadSymbolsMarker}).
		 * @param form the form
		 */
		private void emit(LispVal form) {
			emitPackages();
			emitConsumed();
			emitCompiledAhead();
			addResult(form);
		}

		private void addResult(LispVal form) {
			this.result.add(form);
			this.resultPackages.add(this.macroEval.packageResolver().currentPackageName());
		}

		/**
		 * Adds the carriers of the definitions consumed since the last form
		 * ({@link UserMacroExpander#consumed}), ahead of the form that follows them:
		 * behind the packages code made, which one may be spelled in. The definitions of
		 * the libraries the compile path spliced in front of the program are the
		 * implementation's, which every consumer has, and are carried nowhere.
		 */
		private void emitConsumed() {
			List<LispVal> noted = this.macroEval.consumedDefinitions();
			if (noted == null || noted.isEmpty()) {
				return;
			}
			if (!this.implementationPrefix) {
				for (LispVal definition : noted) {
					addResult(ConsumedDefinitions.carrier(definition));
				}
			}
			noted.clear();
		}

		/**
		 * Adds the functions of the sites the walk compiled ahead since the last form
		 * ({@link CompiledAheadForms}), ahead of the form their calls stand in.
		 */
		private void emitCompiledAhead() {
			if (this.aheadForms == null) {
				return;
			}
			for (LispVal definition : this.aheadForms.drain()) {
				this.canonicalForms.add(definition);
				addResult(emitted(definition));
			}
		}

		/** Adds the markers {@link #emit} puts in front of a form, when there are any. */
		void emitPackages() {
			notePackages(false);
			PackageResolver resolver = this.macroEval.packageResolver();
			if (!this.changedByCode.isEmpty()) {
				LispVal marker = resolver.imagePackagesMarker(this.changedByCode);
				this.changedByCode.clear();
				if (marker != null) {
					addResult(marker);
				}
			}
			LispVal imported = resolver.importedReadSymbolsMarker();
			if (imported != null) {
				addResult(imported);
			}
		}

		/**
		 * Processes a top-level form the way {@link #expand} processes one of the forms
		 * it flattened: a {@code progn}/{@code eval-when} is spliced first.
		 * @param form the top-level form
		 */
		void acceptTopLevel(LispVal form) {
			SplicedForms spliced = new SplicedForms();
			for (LispVal member : LispMacroExpander.flattenTopLevel(List.of(form), spliced)) {
				accept(member, spliced);
				// The read-time image runs a computed push onto *features* whatever its
				// situations, as a literal one announces whatever its situations
				// (FeaturePushes), so the forms below read on all four as they do where
				// load runs it.
				if (this.shallow && !spliced.evaluatedAtCompileTime(member) && FeaturePushes.computesAPush(member)) {
					this.macroEval.evalResolved(this.macroEval.resolvePackages(member));
				}
			}
		}

		/**
		 * A form of the program as it reads at its turn, in this evaluator.
		 * @param form the form as the compile path read it ahead of the macros
		 * @return what this evaluator reads where a reader macro function read the form
		 * ({@link #readAgain}), the source's spelling where the macros in front of it
		 * changed what its names read as ({@link ImplementationNameRead#asReadIn}), else
		 * the form
		 */
		private LispVal readAtItsTurn(LispVal form) {
			ReaderMacroReads.Origin origin = ReaderMacroReads.originOf(form);
			LispVal read = origin == null ? form : readAgain(form, origin);
			return read != form ? read : ImplementationNameRead.asReadIn(form, this.macroEval.packageResolver());
		}

		/**
		 * Reads again, in this evaluator and at its turn, a form a reader macro function
		 * read in the read-time image, so this evaluator holds what the read leaves
		 * behind -- coalton's global environment after a {@code coalton-toplevel} -- for
		 * the macros of the forms after it ({@link ReaderMacroReads}). The image's read
		 * stands when this one does not read the same text the same way, no reader macro
		 * function running or the read ending elsewhere: a readtable this pass holds
		 * otherwise (a spliced system's {@code defvar} the image evaluated and this pass
		 * parks) must not change the program.
		 * @param read the form as the image's read answered it
		 * @param origin where it was read
		 * @return the form this read answers, or the image's
		 */
		private LispVal readAgain(LispVal read, ReaderMacroReads.Origin origin) {
			int[] calls = { 0 };
			am.ik.rontolisp.reader.ReadSyntax syntax = this.macroEval.currentReadSyntax(result -> {
				calls[0]++;
				return ReadTimeImage.compilable(result);
			});
			if (syntax == null) {
				return read;
			}
			try {
				SourceLanguage.Forms forms = SourceLanguage
					.readFormsFrom(origin.source(), origin.features(), origin.file(), origin.start())
					.readingTOrNil(this.macroEval.packageResolver()::readsClTOrNil);
				LispVal form = forms.next(syntax);
				return form != null && calls[0] > 0 && forms.position() == origin.end() ? form : read;
			}
			catch (RuntimeException ex) {
				return read;
			}
		}

		/** Opens the bracket of a system, or of a file ({@link #openSources}). */
		private void openSource(boolean system) {
			this.openSources.addLast(system);
			this.macroEval.packageResolver().readingSubstitute(system);
		}

		private void closeSource() {
			this.openSources.pollLast();
			this.macroEval.packageResolver().readingSubstitute(Boolean.TRUE.equals(this.openSources.peekLast()));
		}

		/**
		 * Processes one flattened top-level form.
		 * @param rawForm the form as read
		 * @param spliced what the wrappers around it said of it: whether an
		 * {@code eval-when} evaluates it at compile time, which the macro-time evaluator
		 * then does (CLHS 3.2.3.1), and the functions a {@code locally} declares
		 * {@code notinline}
		 */
		void accept(LispVal rawForm, SplicedForms spliced) {
			LispEvaluator macroEval = this.macroEval;
			boolean compileTime = spliced.evaluatedAtCompileTime(rawForm);
			// The fallback position for anything in this iteration that fails outside
			// expandAll's own hook (a defmacro whose registration signals, a package
			// directive naming a package that does not exist).
			SourceProvenance.enterTopLevelForm(rawForm);
			if (rawForm == this.programHead) {
				emitConsumed();
				this.implementationPrefix = false;
			}
			if (isProvenanceMarker(rawForm, LispNames.BEGIN_SYSTEM)) {
				this.systemDepth++;
				openSource(true);
			}
			else if (isProvenanceMarker(rawForm, LispNames.END_SYSTEM)) {
				this.systemDepth = Math.max(0, this.systemDepth - 1);
				closeSource();
			}
			else if (SplicedComponentGroups.isComponentOpen(rawForm)) {
				this.openComponents.addLast(this.systemDepth);
				if (SplicedComponentGroups.isDeferredComponentMarker(rawForm)) {
					this.systemDepth = 0;
				}
			}
			else if (SplicedComponentGroups.isComponentClose(rawForm) && !this.openComponents.isEmpty()) {
				this.systemDepth = this.openComponents.removeLast();
			}
			// The load context of the spliced file the following forms came from.
			// Establishing it HERE is the point: the bracket lowers to top-level
			// (setq *load-pathname* ...) STATEMENTS, which run long after a #. datum of
			// the same file has been resolved -- so without this a #. reading
			// *load-truename* answered nil on both compile paths while the interpreter,
			// which binds the pair around its read, answered the path
			// (.kb/load-inliner.md). The values are the ones the bracket carries, so the
			// read-time and run-time answers agree by construction. No unwind protection:
			// the macro-time evaluator dies with a failed compile, and the bracket is
			// balanced by construction (LoadInliner emits both halves or neither).
			// *readtable* is bound with them, as load binds it: an in-readtable inside
			// the file is the file's (.kb/readtables.md).
			LispVal[] loadContext = LispMacroExpander.loadContextValues(rawForm);
			if (loadContext != null && loadContext[0] instanceof LispString pathname
					&& loadContext[1] instanceof LispString truename) {
				macroEval.pushLoadContext(pathname.value(), truename.value());
				macroEval.pushReadtableBinding();
				// What an :around-compile hook added around the file: a macro asks here
				// (coalton's parser), where the hook's own binding, in the build image,
				// cannot reach it.
				List<String> hookFeatures = LispMacroExpander.loadContextFeatures(rawForm);
				if (!hookFeatures.isEmpty()) {
					macroEval.pushFeaturesBinding(hookFeatures);
				}
				this.openFiles.addLast(!hookFeatures.isEmpty());
				openSource(false);
			}
			else if (isProvenanceMarker(rawForm, LispNames.END_FILE) && !this.openFiles.isEmpty()) {
				closeSource();
				if (this.openFiles.removeLast()) {
					macroEval.popFeaturesBinding();
				}
				macroEval.popReadtableBinding();
				macroEval.popLoadContext();
			}
			else if (FeaturePushes.isOfAsd(rawForm)) {
				// A .asd the program loads here leaves its features to the macros too.
				macroEval.pushFeatures(FeaturePushes.announced(rawForm));
			}
			// Resolve #. markers first (before package resolution, like the interpreter
			// resolves them just before its top-level form evaluates): each datum runs in
			// the macro-time evaluator, so it sees the defuns/defvars registered by the
			// preceding forms.
			LispVal form = usesReadEvalMarker(rawForm)
					? macroEval.resolveReadTimeEvalInCode(rawForm, this.readTimeValues) : rawForm;
			// What the markers made is the form as CL reads it, and only now can it be
			// seen to be a progn or eval-when: its members are top-level forms, like
			// those of one spelled out, which were flattened before this loop.
			if (form != rawForm) {
				List<LispVal> whole = List.of(form);
				List<LispVal> members = LispMacroExpander.flattenTopLevel(whole, spliced, rawForm);
				if (members != whole) {
					for (LispVal member : members) {
						accept(member, spliced);
					}
					return;
				}
			}
			// A package directive updates the macro evaluator's resolver state (so a
			// defmacro under (in-package P) registers its canonical qualified name and
			// its template symbols resolve against P) and is kept verbatim for the
			// compilers' own resolution pass (which tracks the same state itself).
			if (isPackageDirective(form) && !macroEval.packageResolver().callsOwnFunction(form)) {
				acceptDirective(form, compileTime);
				return;
			}
			// Resolve through the same resolver so macro CALL SITES match the
			// canonical registered names (a defmacro under (in-package P) registers
			// P-qualified).
			LispVal resolved = resolveTopLevel(form, this.implementationPrefix);
			markDeclaredNotinline(spliced.notinlineDeclarations(rawForm), resolved);
			LispVal malformed = malformedDefinition(resolved);
			if (malformed != null) {
				emit(malformed);
				return;
			}
			if (isOperator(resolved, LispNames.DEFMACRO)) {
				macroEval.evalResolved(resolved);
				consumedAsRead(form, macroEval);
				carryMacroDefinition((LispCons) resolved);
				LispVal ownSymbol = ownSymbolMarker(form, resolved);
				if (ownSymbol != null) {
					emit(ownSymbol);
				}
				return;
			}
			if (isOperator(resolved, LispNames.DEFINE_COMPILER_MACRO)) {
				// Register the hint and drop the form: a compiler macro rewrites CALL
				// SITES here (see expandAll), and the backends have no table to consult
				// at runtime. Registration cannot fail the compile -- an unsupported
				// definition is simply not registered.
				macroEval.evalResolved(resolved);
				consumedAsRead(form, macroEval);
				return;
			}
			if (isOperator(resolved, LispNames.DEFINE_MODIFY_MACRO)) {
				// Lower to a defmacro and register it in the macro evaluator, then drop
				// the
				// form: the generated macro is expanded at its call sites like any other
				// user macro (the compilers never see define-modify-macro).
				LispCons macro = asDefmacro((LispCons) resolved);
				macroEval.evalResolved(macro);
				consumedAsRead(form, macroEval);
				carryMacroDefinition(macro);
				return;
			}
			if (isOperator(resolved, LispNames.DEFTYPE) && resolved instanceof LispCons deftype) {
				// A PARAMETERIZED deftype is folded here, the one pass with an evaluator:
				// its body runs with each parameter defaulted (to * unless the lambda
				// list says otherwise) and the result replaces the form as the equivalent
				// zero-parameter deftype -- the shape the compilers' own registry pass
				// understands, so a bare use of the type name (ironclad's
				// simple-octet-vector in an etypecase) resolves on every backend.
				LispVal folded = LispMacroExpander.standardTypeRefusal(deftype) == null ? macroEval.foldDeftype(deftype)
						: null;
				if (folded != null && hasLiteral(folded) && deftype.toList().get(1) instanceof LispSymbol typeName) {
					emit(requalifyShadowedClNames(properList(List.of(new LispSymbol(LispNames.DEFTYPE), typeName,
							LispNil.INSTANCE, properList(List.of(ReaderSymbols.QUOTE, folded)))), macroEval));
					// Behind what it was folded to: read in order, the definition as
					// written is the one that stands.
					consumedAsRead(form, macroEval);
					return;
				}
				emit(form);
				return;
			}
			if (isOperator(resolved, LispNames.DEFINE_SETF_EXPANDER) || isOperator(resolved, LispNames.DEFSETF)) {
				// Register the user setf expansion in the macro evaluator, then drop the
				// form: a (setf (place ...) v) call site is rewritten through it below
				// (the compilers cannot run the expander, and treat the definition as a
				// no-op anyway).
				macroEval.evalResolved(resolved);
				consumedAsRead(form, macroEval);
				if (this.aheadForms != null) {
					this.aheadForms.nextForm(this.systemDepth > 0 || this.implementationPrefix, Set.of());
					this.aheadForms.definePlace((LispCons) resolved, macroEval);
					emitPlaces();
				}
				return;
			}
			// A definition inside an expression (a value form, an ignore-errors body)
			// registers like a top-level one, ahead of the forms around it.
			Set<String> registeredMacros = usesNestedDefinition(resolved)
					? registerNestedDefinitions(resolved, macroEval) : Set.of();
			// A pax:defsection AUTOEXPORTS its entries (PackageResolver consumes them on
			// the resolve above), but the expansion below reduces the form to a defvar,
			// so the COMPILERS' own resolver pass would never see the section again and
			// its registry would miss the exports -- a later single-colon spelling
			// (trivial-utf-8:string-to-utf-8-bytes, uuid's whole surface) then fails
			// "not external". Emit the residue as a literal top-level (export '(...)),
			// which that pass consumes in the section's place.
			LispVal defsectionExport = paxDefsectionExportForm(form);
			if (defsectionExport != null) {
				emit(defsectionExport);
			}
			LispVal expanded = expand(resolved, registeredMacros);
			// A macro may expand into the (rontolisp:async (defun ...)) wrapper; rewrite
			// it here so the definition scanners downstream (WitExportInliner, the
			// library pruner) see the canonical async-defun/async-lambda forms, exactly
			// as they would for code the CLI rewrote before macro expansion.
			expanded = LispMacroExpander.rewriteAsyncSugarForm(expanded);
			expanded = topLevelLocallyAsProgn(expanded);
			// (fboundp 'name) over a name the macro-time evaluator has DEFINED AS A
			// MACRO is a compile-time t: macros do not exist in the compiled program,
			// so the runtime probe would answer nil and take the wrong branch. cffi's
			// functions.lisp guards its fallback %foreign-funcall-varargs defmacro
			// exactly this way -- (eval-when (...) (unless (fboundp '...) (defmacro
			// ...))) -- and the fold is what lets the kept load-toplevel member
			// collapse instead of calling DEFMACRO at run time.
			expanded = foldMacroFboundp(expanded, macroEval);
			// (define-symbol-macro name expansion), possibly wrapped in the
			// progn/eval-when a macro built around it (cffi's defcvar emits exactly
			// that): register it, drop it, and refuse a nested one the way a nested
			// defmacro is refused.
			LispVal harvested = harvestSymbolMacros(expanded, this.symbolMacros, macroEval);
			// A macro expanded into a macro definition -- bare, or nested inside the
			// progn/eval-when it built around it: consume it as well.
			expanded = harvested == null ? null : stripDefmacroDefinitions(harvested, macroEval);
			emitPlaces();
			if (expanded == null) {
				return;
			}
			// A define-method-combination left is below the top level: it runs here as a
			// top-level one does, for the generic functions of this form too.
			if (usesNestedMethodCombination(expanded)) {
				LispVal registered = registerNestedDefinitions(expanded, macroEval,
						UserMacroExpander::isMethodCombinationDefinition, definition -> {
							if (macroEval.consumedDefinitions() == null) {
								emit(emitted(macroEval.methodCombinationMarker(definition)));
							}
						});
				// A run that is printed keeps the definition where it stands, as it
				// keeps one at the top level (stripDefmacroDefinitions): the marker's
				// function is no text.
				if (macroEval.consumedDefinitions() == null) {
					expanded = registered;
				}
			}
			if (!this.shallow) {
				this.canonicalForms.add(expanded);
			}
			// CLHS 3.2.3.1: the members of a top-level progn are top-level forms. Both
			// resolvers consume a package directive only at top level, so a progn a
			// macro expanded into that holds one -- cl-annot's @export is
			// (progn (export 'x) (defun x ...)) -- is processed member by member, and
			// the forms after it resolve against the package state it leaves.
			List<LispVal> members = expanded == resolved ? null : prognMembersWithPackageDirective(expanded);
			if (members != null) {
				for (LispVal member : members) {
					acceptExpansionMember(member, compileTime);
				}
				return;
			}
			// So are those of a progn a macro or a symbol-macrolet left around an
			// eval-when, spliced as the source's are: what the eval-when evaluates at
			// compile time runs now, for the macros after it.
			if (expanded != resolved && holdsEvalWhenMember(expanded)) {
				for (LispVal member : LispMacroExpander.flattenTopLevel(List.of(expanded), spliced, rawForm)) {
					acceptExpansionMember(member, spliced.evaluatedAtCompileTime(member));
				}
				return;
			}
			acceptExpansion(form, resolved, expanded, compileTime, false);
		}

		/**
		 * Marks the calls in a form spliced out of a {@code locally} that declares their
		 * functions {@code notinline}: they expand no compiler macro (CLHS 3.2.2.1.3).
		 * The walk marks those behind a declaration it meets, which the splice took off
		 * this form.
		 * @param declarations the {@code declare} forms as read
		 * @param resolved the form, resolved
		 */
		private void markDeclaredNotinline(List<LispVal> declarations, LispVal resolved) {
			if (declarations.isEmpty() || !this.macroEval.hasCompilerMacros()) {
				return;
			}
			List<LispVal> names = declarations.stream()
				.map(declaration -> resolveTopLevel(declaration, this.implementationPrefix))
				.toList();
			this.macroEval.markNotinlineCalls((LispCons) LispMacroExpander.locallyDeclared(names, resolved));
		}

		private void acceptExpansionMember(LispVal member, boolean compileTime) {
			if (isPackageDirective(member)) {
				acceptDirective(requalifyShadowedClNames(member, this.macroEval), compileTime);
			}
			else {
				acceptExpansion(member, member, member, compileTime, true);
			}
		}

		/**
		 * Takes a package directive, one spelling for this pass's resolver and the
		 * compilers', which read it in the packages as they are ahead of it: what code
		 * did to them goes first, and an expansion's directive is spelled before it runs,
		 * for it may change how the package reads its own operator, as
		 * {@code (use-package :cl)} does. One the resolver could not consume -- an export
		 * from a package the program is yet to make -- is a call, which the compile image
		 * runs where it runs any other form of the position: at compile time in a
		 * compile-time {@code eval-when}, and in a system it loads.
		 * @param form the directive as the current package reads it
		 * @param compileTime whether an {@code eval-when} evaluates it at compile time
		 */
		private void acceptDirective(LispVal form, boolean compileTime) {
			emitPackages();
			runUnconsumedDirective(resolveTopLevel(form, false), compileTime);
			if (!this.shallow) {
				emit(form);
			}
		}

		/**
		 * The rest of {@link #accept} for one expanded top-level form: the compile-file
		 * situations of an expanded eval-when, the macro-time replay, and the emitted
		 * spelling.
		 * @param member whether the form is a member of a progn a macro expanded into,
		 * which has no original spelling to keep
		 */
		private void acceptExpansion(LispVal form, LispVal resolved, LispVal expanded, boolean compileTime,
				boolean member) {
			LispEvaluator macroEval = this.macroEval;
			// Only what the replay below compiles runs again in the program: a compile
			// call a macro's expander made has run its course.
			this.templateCaptures.clear();
			if (isOperator(expanded, LispNames.EVAL_WHEN)) {
				// A macro EXPANDED into an eval-when (source-level top-level eval-whens
				// were flattened before the loop): honor the compile-file situations.
				// :compile-toplevel replays every member into the macro-time evaluator
				// -- lisp-namespace's define-namespace and trivia's defoptimizer build
				// their symbol->function registries this way, and a later match
				// expansion READS them at macro time -- and :load-toplevel keeps the
				// member in the program. A defmacro member is consumed here like a
				// top-level one. The form's own compile-time-too mode carries in: a
				// (defreadtable ...) -- (eval-when (:load-toplevel :execute) ...) -- in
				// an
				// eval-when that evaluates at compile time defines its readtable then.
				processExpandedEvalWhen((LispCons) expanded, compileTime);
				return;
			}
			if (this.systemDepth > 0) {
				replayLibraryTopLevel(expanded);
			}
			else if (compileTime) {
				// A source-level eval-when evaluates this member at compile time: run it
				// in the macro-time evaluator as well, a defvar's value included, so what
				// it installs -- a readtable above all -- is there for the forms after
				// it.
				evalAtCompileTime(expanded);
			}
			else {
				registerMacroTimeDefinitions(expanded, macroEval);
			}
			// A :metaclass defclass just ran in the macro-time evaluator, where a user
			// initialize-instance :around may have INJECTED direct superclasses (mito's
			// dao-table-class pushes dao-class + the auto-pk/timestamp mixins). The
			// compile paths register the class statically from the FORM, so emit the
			// widened spelling the driver-built metaobject actually holds -- layout,
			// ancestors, dispatch and constructor then match the interpreter. The
			// runtime driver call re-runs the :around, whose own contains-checks make
			// the injection idempotent over the widened list.
			expanded = widenMetaclassDefclasses(expanded, macroEval);
			if (this.systemDepth == 0 && !compileTime && isPureConfigSetf(expanded, macroEval)) {
				// A top-level (setf (PLACE ...) V) whose (defun (setf PLACE) ...) writer
				// is
				// a PURE CONFIGURATION SETTER -- its body only assigns special/global
				// variables via side-effect-free computation, and V is itself pure -- is
				// replayed into the macro-time evaluator, so a macro that reads the
				// underlying global at macro-EXPANSION time (e.g. cl-who's
				// with-html-output
				// reading *html-mode*) observes the mutation as a compile-time constant.
				// The
				// form stays in the program so the runtime global tracks it too. The
				// purity walk is conservative (deny by default), so an impure writer or
				// value is never double-run at compile time.
				macroEval.evalResolved(expanded);
			}
			// A form the walk did not touch keeps its ORIGINAL spelling: the resolved
			// canonical form is not always re-resolvable by the compilers' own pass
			// (a cl: symbol canonicalizes to a bare name, which a package that does not
			// use cl reads as its own). An emitted expansion conversely must survive
			// that pass: a bare canonical CL name the current package SHADOWS would
			// re-resolve to the shadowing package's own symbol, so it is re-spelled
			// explicitly cl:-qualified (cl-ppcre's defconstant macro expands to
			// cl:defconstant under a package shadowing defconstant).
			// The walk is identity-preserving (see rebuild), so an untouched form is the
			// SAME object and needs no printing to recognize; the print comparison stays
			// for a walk that rebuilt an equal form (a macro that expands to itself). A
			// form that mentions a symbol macro, or binds one, cannot keep it either: the
			// definition registered the resolved name, which the original spelling need
			// not be (a bare SM under (in-package P), registered P::SM).
			emitCompiledTemplates();
			if (!this.shallow) {
				boolean untouched = !member && (expanded == resolved || expanded.print().equals(resolved.print()));
				emit(untouched && !mentionsSymbolMacro(expanded) && !usesSymbolMacrolet(expanded) ? form
						: emitted(expanded));
			}
			// Drain the definition-time method constructions the form's macro-time
			// evaluation captured (a :metaclass defclass whose finalize-inheritance hook
			// ran a build-dao-methods-style compile): the folded forms join the program
			// right after the defclass, so at run time the driver call has completed --
			// and registered the metaobject -- before they evaluate. Their macro-time
			// evaluation was skipped (the sink swallows it), so they walk through
			// expandAll like any generated expansion.
			if (!this.mopSplice.isEmpty()) {
				for (LispVal spliced : new ArrayList<>(this.mopSplice)) {
					LispVal splicedExpansion = expand(spliced);
					if (!this.shallow) {
						emit(emitted(splicedExpansion));
					}
				}
				this.mopSplice.clear();
			}
		}

		/**
		 * Emits the marks of the definitions of places the form held, ahead of what else
		 * it leaves.
		 */
		private void emitPlaces() {
			if (this.aheadForms != null) {
				this.aheadForms.markPlaces().forEach(this::emit);
			}
		}

		/** What {@link UserMacroRows#place} answers. */
		private List<LispVal> placeForms(CompiledAheadForms ahead, int number) {
			PackageResolver resolver = this.macroEval.packageResolver();
			String current = resolver.currentPackageName();
			resolver.setCurrentPackage(ahead.placePackage(number));
			try {
				LispVal call = ahead.placeCall(number, this.macroEval);
				List<LispVal> forms = new ArrayList<>(ahead.drain());
				if (call != null) {
					forms.add(call);
				}
				forms.replaceAll(form -> settled(emitted(form)));
				return forms;
			}
			finally {
				resolver.setCurrentPackage(current);
			}
		}

		/**
		 * Hands a top-level {@code defmacro}, evaluated, to the compiled {@code eval}
		 * ({@link #runTimeDefinition}).
		 */
		private void carryMacroDefinition(LispCons definition) {
			if (this.aheadForms == null) {
				recordMacroDefinition(definition);
				return;
			}
			this.aheadForms.nextForm(this.systemDepth > 0 || this.implementationPrefix, Set.of());
			LispVal written = runTimeDefinition(definition, this.macroEval);
			if (written != null) {
				emit(emitted(written));
			}
		}

		/** Remembers a top-level {@code defmacro} the program's own forms made. */
		private void recordMacroDefinition(LispVal resolved) {
			if (this.shallow || this.implementationPrefix || !(resolved instanceof LispCons definition)
					|| !(definition.cdr() instanceof LispCons rest) || !(rest.car() instanceof LispSymbol name)) {
				return;
			}
			this.macroDefinitions.put(name.name(), definition);
			if (this.systemDepth == 0) {
				this.programMacros.add(name.name());
			}
			else {
				this.programMacros.remove(name.name());
			}
		}

		/**
		 * The macros the run so far consumed, as a compiled {@code eval} can run them.
		 */
		UserMacroRows macroRows() {
			return new UserMacroRows() {
				@Override
				public Set<String> names() {
					return Set.copyOf(Session.this.macroDefinitions.keySet());
				}

				@Override
				public Set<String> programNames() {
					return Set.copyOf(Session.this.programMacros);
				}

				@Override
				public @Nullable LispVal row(String name, String rowName) {
					LispCons definition = Session.this.macroDefinitions.get(name);
					return definition == null ? null
							: settled(emitted(expand(MacroRow.definition(definition, name, rowName))));
				}

				@Override
				public int tailAfter(String name) {
					LispCons definition = Session.this.macroDefinitions.get(name);
					return definition == null ? -1
							: MacroRow.tailAfter(((LispCons) ((LispCons) definition.cdr()).cdr()).car());
				}

				@Override
				public LispVal trailing(LispVal form) {
					return settled(emitted(form));
				}

				@Override
				public List<Place> places() {
					return Session.this.aheadForms == null ? List.of() : Session.this.aheadForms.places();
				}

				@Override
				public List<LispVal> place(int number) {
					return placeForms(Objects.requireNonNull(Session.this.aheadForms), number);
				}
			};
		}

		/**
		 * The program the forms processed so far make, once the last one is in.
		 * @return the program with macro definitions consumed and macro calls expanded
		 */
		List<LispVal> finish() {
			LispEvaluator macroEval = this.macroEval;
			List<LispVal> result = this.result;
			// CLHS 3.2.4.4, over the WHOLE emitted program: a literal object a macro
			// spliced into its expansion (cffi's parsed foreign type, in every defcfun
			// body) is dumped through its own make-load-form method rather than by
			// structure. Done here rather than per form, because a form reaches `result`
			// by several routes (an expanded eval-when's kept members, a defsection
			// residue) and every one of them can carry such an object; and done in this
			// pass at all because it is the last one holding an evaluator to ask -- the
			// quote compilers see only the creation form. See LoadFormSubstituter and
			// .kb/make-load-form.md.
			// What a form left that emitted nothing: its calls went with it.
			if (this.aheadForms != null) {
				this.aheadForms.drain();
			}
			for (int i = 0; i < result.size(); i++) {
				// The failing position is the form being dumped: a method that signals,
				// or an object whose creation form reaches itself, has no source of its
				// own.
				SourceProvenance.enterTopLevelForm(result.get(i));
				String packageName = this.resultPackages.get(i);
				result.set(i, LoadFormSubstituter.substitute(result.get(i), macroEval, packageName));
				i += emitDumpedAhead(i, packageName);
			}
			emitPackages();
			emitConsumed();
			emitMacroGeneratedDeftypes(macroEval, result);
			emitDeftypeInstances(macroEval, this.canonicalForms, result);
			int tables = result.size();
			emitMacroFunctionTable(macroEval, result);
			emitCompilerMacroFunctionTable(macroEval, result);
			if (macroEval.consumedDefinitions() != null && result.size() > tables) {
				// What a compiled program asks in the place of the definitions carried
				// above: a reader that holds those answers itself.
				result.add(tables, ConsumedDefinitions.announcing(List.copyOf(result.subList(tables, result.size()))));
			}
			result.replaceAll(this::settled);
			return result;
		}

		/**
		 * Adds the functions of the literal forms the load forms of a form's objects hand
		 * {@code eval} (cl-yacc's actions), ahead of it and in its package.
		 * @return how many there are
		 */
		private int emitDumpedAhead(int index, String packageName) {
			List<LispVal> definitions = this.aheadForms == null ? List.of() : this.aheadForms.drain();
			if (!definitions.isEmpty()) {
				PackageResolver resolver = this.macroEval.packageResolver();
				String current = resolver.currentPackageName();
				resolver.setCurrentPackage(packageName);
				try {
					this.canonicalForms.addAll(definitions);
					this.result.addAll(index, definitions.stream().map(this::emitted).toList());
					this.resultPackages.addAll(index, Collections.nCopies(definitions.size(), packageName));
				}
				finally {
					resolver.setCurrentPackage(current);
				}
			}
			return definitions.size();
		}

		/**
		 * A form as the finished program holds it: the places of the correctable
		 * operators carry the stores the walk left in restart mode alone.
		 */
		private LispVal settled(LispVal form) {
			if (this.macroEval.placeStores().count() == 0) {
				return form;
			}
			if (this.restartMode == null) {
				this.restartMode = LispMacroExpander.usesRestartSystem(this.result);
			}
			return this.restartMode ? form : StoredPlaces.without(form);
		}

		/**
		 * A resolved form as the program holds it: with no symbol macro left, a global
		 * one or a {@code symbol-macrolet}'s, so what reads the program from here on
		 * reads a store through one as the store it is
		 * ({@link LispMacroExpander#substituteSymbolMacrolets}). They are substituted
		 * first: an expansion was resolved where it was defined, so a bare CL name in it
		 * must survive the compilers' resolver in the package of the form it lands in.
		 */
		private LispVal emitted(LispVal form) {
			LispVal substituted = form;
			if (mentionsSymbolMacro(form)) {
				substituted = LispMacroExpander.substituteGlobalSymbolMacros(form, this.symbolMacros);
				if (form instanceof LispCons cons) {
					substituted = SourceProvenance.inherit(cons, substituted);
				}
			}
			if (usesSymbolMacrolet(substituted)) {
				substituted = LispMacroExpander.substituteSymbolMacrolets(substituted);
			}
			return requalifyShadowedClNames(substituted, this.macroEval);
		}

		private boolean mentionsSymbolMacro(LispVal form) {
			if (this.symbolMacros.isEmpty()) {
				return false;
			}
			while (form instanceof LispCons cons) {
				if (mentionsSymbolMacro(cons.car())) {
					return true;
				}
				form = cons.cdr();
			}
			return form instanceof LispSymbol sym && this.symbolMacros.containsKey(sym.name());
		}

		private LispVal expand(LispVal form) {
			return expand(form, Set.of());
		}

		// The whole walk, or -- shallow -- the top-level macro calls only. The macros are
		// those registerNestedDefinitions defined.
		private LispVal expand(LispVal form, Set<String> registeredMacros) {
			if (this.aheadForms == null) {
				return expandTopLevel(form, this.macroEval);
			}
			this.aheadForms.nextForm(this.systemDepth > 0 || this.implementationPrefix, registeredMacros);
			return expandCompiling(form, this.macroEval);
		}

		/**
		 * Processes an {@code (eval-when (situations) member...)} produced by a macro
		 * expansion with compile-file semantics: {@code :compile-toplevel} (or old-style
		 * {@code compile}) replays every member into the macro-time evaluator -- the
		 * whole member, not just definitions, because registry-building side effects like
		 * lisp-namespace's {@code (setf (gethash ...))} are exactly what the situation
		 * asks for -- and {@code :load-toplevel} (or {@code load}) keeps the member in
		 * the program. A member that is itself an eval-when recurses; a defmacro member
		 * is consumed. A member the macro-time evaluator cannot run is skipped with a
		 * warning instead of failing the compile (the lazy-defvar precedent): expansions
		 * reading the state it would have built fail later, plain runtime uses are
		 * unaffected. {@code :execute} evaluates at compile time too inside
		 * compile-time-too processing (CLHS 3.2.3.1); inside a spliced system, which is
		 * LOADED into the compiling image, a {@code :load-toplevel} or {@code :execute}
		 * member is replayed like the system's plain forms.
		 * @param compileTimeToo whether the form is processed in compile-time-too mode
		 */
		private void processExpandedEvalWhen(LispCons evalWhen, boolean compileTimeToo) {
			LispEvaluator macroEval = this.macroEval;
			List<LispVal> parts = evalWhen.toList();
			boolean compileTime = false;
			boolean loadTime = false;
			boolean execute = false;
			if (parts.size() >= 2 && parts.get(1) instanceof LispCons situations && situations.isProperList()) {
				for (LispVal situation : situations.toList()) {
					String name = situation instanceof LispSymbol sym ? sym.unqualifiedName() : "";
					compileTime = compileTime || ":COMPILE-TOPLEVEL".equals(name) || "COMPILE".equals(name);
					loadTime = loadTime || ":LOAD-TOPLEVEL".equals(name) || "LOAD".equals(name);
					execute = execute || ":EXECUTE".equals(name) || "EVAL".equals(name);
				}
			}
			boolean evaluated = compileTime || execute && compileTimeToo;
			boolean replayed = !evaluated && this.systemDepth > 0 && (loadTime || execute);
			List<LispVal> members = new ArrayList<>();
			for (int i = 2; i < parts.size(); i++) {
				if (isOperator(parts.get(i), LispNames.PROGN) && ((LispCons) parts.get(i)).isProperList()) {
					flattenProgn((LispCons) parts.get(i), members);
				}
				else {
					members.add(parts.get(i));
				}
			}
			for (LispVal member : members) {
				if (isOperator(member, LispNames.EVAL_WHEN) && member instanceof LispCons nested) {
					processExpandedEvalWhen(nested, evaluated);
					continue;
				}
				if (isOperator(member, LispNames.DEFMACRO)) {
					macroEval.evalResolved(member);
					consumed(member, macroEval);
					continue;
				}
				// A directive kept at top level makes its package for the compilers'
				// resolver too: it is no package only this pass saw. Spelled before it
				// runs, as in acceptDirective.
				LispVal keptDirective = null;
				if (loadTime && isPackageDirective(member)) {
					emitPackages();
					keptDirective = requalifyShadowedClNames(member, macroEval);
				}
				if (evaluated) {
					evalAtCompileTime(member);
				}
				else if (replayed) {
					replayLibraryTopLevel(member);
				}
				else {
					registerMacroTimeDefinitions(member, macroEval);
				}
				if (keptDirective != null) {
					notePackages(true);
				}
				if (loadTime) {
					emitCompiledTemplates();
				}
				this.templateCaptures.clear();
				if (loadTime && !this.shallow) {
					emit(keptDirective != null ? keptDirective : emitted(foldMacroFboundp(member, macroEval)));
				}
			}
		}

		/**
		 * Emits the registrations of the definitions the replay just compiled
		 * ({@link #templateCaptures}), each pattern once, ahead of the form whose replay
		 * compiled them: at run time that form compiles them again.
		 */
		private void emitCompiledTemplates() {
			List<LispVal> captured = List.copyOf(this.templateCaptures);
			this.templateCaptures.clear();
			for (LispVal registration : captured) {
				if (!this.shallow && this.templateKeys.add(CompiledTemplates.key(registration))) {
					emit(emitted(expand(registration)));
				}
			}
			// What expanding them compiled ran at expansion time only.
			this.templateCaptures.clear();
		}

		/**
		 * Evaluates a form an {@code eval-when} evaluates at compile time in the
		 * macro-time evaluator. A form the evaluator cannot run is skipped with a warning
		 * instead of failing the compile (the lazy-defvar precedent): expansions reading
		 * the state it would have built fail later, plain runtime uses are unaffected.
		 */
		private void evalAtCompileTime(LispVal form) {
			// What a define-method-combination this pass ran left for the backend's
			// registry (stripDefmacroDefinitions): the combination is registered here
			// already, and the marker names no function.
			if (isOperator(form, MethodCombinations.MARKER)) {
				return;
			}
			if (isOperator(form, LispNames.PROGN) && form instanceof LispCons cons && cons.isProperList()) {
				cons.toList().stream().skip(1).forEach(this::evalAtCompileTime);
				return;
			}
			try {
				this.macroEval.evalResolved(form);
			}
			catch (RuntimeException ex) {
				warn("WARNING: eval-when (:compile-toplevel) form failed at compile time: " + ex.getMessage());
			}
		}

		/**
		 * Replays a top-level form of a SPLICED SYSTEM into the macro-time evaluator: in
		 * CL, the systems a file depends on are LOADED into the compiling image before
		 * the file compiles, so their registry-building top-level calls have already run
		 * when macro expansion reads the registries (trivia's set-vector-matcher pattern
		 * table). The defvar family keeps the lazy registration (the value expression
		 * runs only if an expansion reads the global, see
		 * {@link #registerMacroTimeDefinitions}); atoms and quoted data have no effect to
		 * replay; everything else evaluates, and a form the macro-time evaluator cannot
		 * run is skipped with a warning instead of failing the compile -- expansions
		 * reading the state it would have built fail later, plain runtime uses are
		 * unaffected. Output the replay writes is discarded (the macro evaluator prints
		 * to a null stream), and the form stays in the program either way.
		 */
		private void replayLibraryTopLevel(LispVal form) {
			// A method-combination marker has nothing to replay (evalAtCompileTime).
			if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol op)
					|| LispNames.QUOTE.equals(op.name()) || isOperator(form, MethodCombinations.MARKER)) {
				return;
			}
			if (isOperator(form, LispNames.PROGN) && cons.isProperList()) {
				for (LispVal member : cons.toList().subList(1, cons.toList().size())) {
					replayLibraryTopLevel(member);
				}
				return;
			}
			// A shallow session evaluates a defvar as loading the system does: parked,
			// the
			// value form's own effect never happens -- cl-syntax's defsyntax is
			// (defvar NAME (defreadtable NAME ...)), and the readtable a later
			// use-syntax finds by name is that effect.
			if (!this.shallow && (isOperator(form, LispNames.DEFVAR) || isOperator(form, LispNames.DEFPARAMETER)
					|| isOperator(form, LispNames.DEFCONSTANT))) {
				this.macroEval.registerLazyGlobal(form);
				return;
			}
			try {
				this.macroEval.evalResolved(form);
			}
			catch (RuntimeException ex) {
				warn("WARNING: library top-level form failed at compile time (skipped): " + ex.getMessage());
			}
		}

		// A diagnostic of the macro-time evaluation; a shallow session's forms are
		// processed again by the pass that reports.
		private void warn(String line) {
			if (!this.shallow) {
				System.err.println(line);
			}
		}

	}

	/**
	 * Expands a top-level form's own macro calls and nothing inside them -- the part of
	 * the walk a top-level form's compile-time effect depends on (CLHS 3.2.3.1): a macro
	 * call at the top is expanded until it is not one, and so is each member of a
	 * {@code progn}, {@code locally} or {@code eval-when} it became.
	 */
	private static LispVal expandTopLevel(LispVal form, LispEvaluator macroEval) {
		form = expandMacroCall(form, macroEval);
		if (!(form instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			return form;
		}
		int from = topLevelMembersFrom(head);
		return from < 0 ? form : expandTopLevelMembers(cons, cons.toList(), from, macroEval, false);
	}

	// A macro call expanded until it is not one; any other form unchanged.
	static LispVal expandMacroCall(LispVal form, LispEvaluator macroEval) {
		form = constantHeadedMacroCall(form, macroEval);
		while (form instanceof LispCons cons && cons.car() instanceof LispSymbol sym
				&& isMacroInWalk(sym.name(), macroEval)) {
			form = foldNativeExpansion(expandUserMacro(cons, macroEval));
		}
		return form;
	}

	// A user macro call's expansion, where a local macro's function quoted into it (ANSI
	// macro-function.7's (list 'quote (macro-function '%m env))) is the code that makes
	// it: a compiled program cannot quote a function. It stands where the call stood: at
	// the call's position (.kb/source-positions.md, "Phase 2"), so code a macro built
	// still reports the line of the call that built it, and under the notinline
	// declarations around it, which a located copy has to be told again.
	private static LispVal expandUserMacro(LispCons call, LispEvaluator macroEval) {
		LispVal expansion = macroEval.expandUserMacro(call);
		LispVal placed = SourceProvenance.inherit(call,
				macroEval.answeredLocalMacroFunctions() ? withMacroFunctionCode(expansion, macroEval) : expansion);
		return placed == expansion ? placed : macroEval.markedLike(call, placed);
	}

	private static LispVal withMacroFunctionCode(LispVal form, LispEvaluator macroEval) {
		if (!(form instanceof LispCons cons)) {
			return form;
		}
		if (cons.car() instanceof LispSymbol head && LispNames.isQuote(head.name())) {
			LispVal code = cons.cdr() instanceof LispCons datum && datum.cdr() instanceof LispNil
					? macroEval.macroFunctionCode(datum.car()) : null;
			return code != null ? code : form;
		}
		List<LispVal> elements = new ArrayList<>();
		boolean changed = false;
		LispVal cursor = form;
		while (cursor instanceof LispCons cell) {
			LispVal element = withMacroFunctionCode(cell.car(), macroEval);
			changed |= element != cell.car();
			elements.add(element);
			cursor = cell.cdr();
		}
		if (!changed) {
			return form;
		}
		LispVal out = cursor;
		for (int i = elements.size() - 1; i >= 0; i--) {
			out = new LispCons(elements.get(i), out);
		}
		return SourceProvenance.inherit(cons, out);
	}

	// Where the members of a top-level form headed by this operator start, or -1 for an
	// operator that has none.
	private static int topLevelMembersFrom(LispSymbol head) {
		String name = head.unqualifiedName();
		return LispNames.PROGN.equals(name) || LispNames.LOCALLY.equals(name) ? 1
				: LispNames.EVAL_WHEN.equals(name) ? 2 : -1;
	}

	/**
	 * Expands the members of a top-level form in order, each a top-level form itself
	 * (CLHS 3.2.3.1): what one defines is there for the macro calls of the next, as it is
	 * for the interpreter, so {@code (progn (defmacro m ...) (m))} a macro expanded into
	 * reaches {@code m}.
	 * @param from the index of the first member
	 * @param whole whether to walk a member whole, or only its top-level macro calls
	 * @return the form, without the members that only defined something
	 */
	private static LispVal expandTopLevelMembers(LispCons cons, List<LispVal> parts, int from, LispEvaluator macroEval,
			boolean whole) {
		List<LispVal> expanded = new ArrayList<>(parts.subList(0, from));
		for (int i = from; i < parts.size(); i++) {
			LispVal member = expandTopLevelMember(parts.get(i), macroEval, whole);
			if (member != null) {
				expanded.add(member);
			}
		}
		return LispCons.rebuiltList(cons, expanded);
	}

	@Nullable private static LispVal expandTopLevelMember(LispVal form, LispEvaluator macroEval, boolean whole) {
		LispVal member = whole ? expandAll(form, macroEval, true) : expandTopLevel(form, macroEval);
		if (isOperator(member, LispNames.DEFINE_SYMBOL_MACRO)) {
			// The Session harvests it for the substitution; a macro in the next member
			// reads it through its &environment.
			macroEval.evalResolved(member);
			return member;
		}
		return stripDefmacroDefinitions(member, macroEval);
	}

	/**
	 * The native form behind {@code macroexpand-1}'s answer for a natively-run CL macro
	 * ({@code LispMacroExpander.foldNativeExpansion}), keeping the position; any other
	 * form unchanged.
	 */
	private static LispVal foldNativeExpansion(LispVal form) {
		LispVal folded = LispMacroExpander.foldNativeExpansion(form);
		return folded == null ? form : SourceProvenance.inherit((LispCons) form, folded);
	}

	/**
	 * Appends the program's own {@code compiler-macro-function} when the program names
	 * the function and defines a compiler macro: the compile path expanded every compiler
	 * macro away, so the answer is a NAME test against the names this pass registered,
	 * answering the {@code %macro-expander-stub} {@code macro-function} answers. In a
	 * program that writes a compiler macro when it runs -- a
	 * {@code (setf compiler-macro-function)}, a {@code define-compiler-macro} its
	 * {@code eval} is handed -- what that wrote is read first. The prelude definition
	 * (what was written, for every other name nil) is suppressed by this one; spelling as
	 * {@link #emitMacroFunctionTable}.
	 */
	private static void emitCompilerMacroFunctionTable(LispEvaluator macroEval, List<LispVal> result) {
		List<String> names = macroEval.compilerMacroNames();
		if (names.isEmpty() || result.stream().noneMatch(form -> mentions(form, LispNames.COMPILER_MACRO_FUNCTION))
				|| result.stream().anyMatch(form -> definesFunction(form, LispNames.COMPILER_MACRO_FUNCTION))) {
			return;
		}
		boolean writes = LispMacroExpander.usesRuntimeSetfCompilerMacroFunction(result)
				|| EvalReferences.evaluates(result, LispNames.DEFINE_COMPILER_MACRO);
		StringBuilder table = new StringBuilder();
		for (String name : names) {
			table.append(table.isEmpty() ? "" : " ")
				.append(PackageRegistry.splitQualified(name) == null ? LispNames.CL_USER_PKG + "::" + name : name);
		}
		String lookup = "(if (member name '(" + table + ")) #'" + LispNames.MACRO_EXPANDER_STUB + " nil)";
		for (LispVal form : LispReader.readAllFromString(
				"(defun " + LispNames.COMPILER_MACRO_FUNCTION + " (name &optional environment) "
						+ (writes ? "(let ((written (assoc name " + LispNames.COMPILER_MACRO_FUNCTION_WRITES
								+ "))) (if written (cdr written) " + lookup + "))" : lookup)
						+ ")",
				Features.INTERPRETER)) {
			result.add(requalifyShadowedClNames(form, macroEval));
		}
	}

	/** Whether the form names {@code name} anywhere (a call, {@code #'} it). */
	private static boolean mentions(LispVal form, String name) {
		while (form instanceof LispCons cons) {
			if (mentions(cons.car(), name)) {
				return true;
			}
			form = cons.cdr();
		}
		return form instanceof LispSymbol sym && name.equals(sym.unqualifiedName());
	}

	/** Whether the top-level form is the program's OWN defun of {@code name}. */
	private static boolean definesFunction(LispVal form, String name) {
		return isOperator(form, LispNames.DEFUN) && form instanceof LispCons cons && cons.cdr() instanceof LispCons rest
				&& rest.car() instanceof LispSymbol defined && name.equals(defined.unqualifiedName());
	}

	/**
	 * Appends the program's own {@code macro-function}, when it asks the question at all:
	 * a compiled program has no macro table left, so the answer is a NAME test, and only
	 * this pass knows which names the program's {@code defmacro}s claimed. The prelude
	 * definition (the built-in table alone) is suppressed by the presence of this one
	 * ({@code LispPreludeLibrary.process} skips an entry the program defines itself); the
	 * shared {@code %macro-fn} it delegates to carries the built-in half.
	 *
	 * <p>
	 * A surviving {@code macroexpand}/{@code macroexpand-1} call counts as asking too:
	 * the prelude bodies of those two consult {@code macro-function} to decide between
	 * answering the form unchanged and signalling, so without the program's own names
	 * they would answer a USER macro call with silence where the built-ins signal. (Only
	 * a COMPUTED argument survives -- a literal one was folded to its expansion above --
	 * which is exactly the case those bodies serve.) So does a site that can reach
	 * {@code %operator-function} ({@link OperatorFunctions#reached}), which asks
	 * {@code macro-function} whether a name {@code fboundp} or {@code symbol-function}
	 * was handed is a macro. What a program writes when it runs, {@code %macro-fn} reads
	 * ahead of the names.
	 *
	 * <p>
	 * Appended, not prepended, and every unqualified name is spelled
	 * {@code cl-user::name}: the backends resolve the program a second time, and this
	 * form has to survive it unchanged. At the END every {@code defpackage} has been
	 * seen, so a qualified name resolves; and {@code cl-user::x} canonicalizes back to
	 * bare {@code X} under ANY current package, where a bare {@code x} would be
	 * re-qualified into the trailing {@code in-package}'s package and stop matching the
	 * table key.
	 */
	private static void emitMacroFunctionTable(LispEvaluator macroEval, List<LispVal> result) {
		List<String> macroNames = macroEval.userMacroNames();
		if (macroNames.isEmpty()
				|| result.stream().noneMatch(UserMacroExpander::usesMacroIntrospection)
						&& !OperatorFunctions.reached(result)
				|| result.stream().anyMatch(UserMacroExpander::definesMacroFunction)) {
			return;
		}
		StringBuilder table = new StringBuilder();
		for (String name : macroNames) {
			table.append(table.isEmpty() ? "" : " ")
				.append(PackageRegistry.splitQualified(name) == null ? LispNames.CL_USER_PKG + "::" + name : name);
		}
		for (LispVal form : LispReader.readAllFromString("(defun " + LispNames.MACRO_FUNCTION
				+ " (symbol &optional environment) (" + LispNames.MACRO_FN_INTERNAL + " symbol '(" + table + ")))",
				Features.INTERPRETER)) {
			result.add(requalifyShadowedClNames(form, macroEval));
		}
	}

	/**
	 * Whether the form names one of the run-time macro-table readers anywhere (a call,
	 * {@code #'} it) -- they share the one answer, so they share the trigger. Among them
	 * is {@code compile}, whose runtime asks {@code macro-function} of a name.
	 */
	private static boolean usesMacroIntrospection(LispVal form) {
		while (form instanceof LispCons cons) {
			if (usesMacroIntrospection(cons.car())) {
				return true;
			}
			form = cons.cdr();
		}
		if (form instanceof LispSymbol sym) {
			String name = sym.unqualifiedName();
			return LispNames.MACRO_FUNCTION.equals(name) || LispNames.MACROEXPAND.equals(name)
					|| LispNames.MACROEXPAND_1.equals(name) || LispNames.COMPILE.equals(name);
		}
		return false;
	}

	/** Whether the top-level form is the program's OWN {@code macro-function} defun. */
	private static boolean definesMacroFunction(LispVal form) {
		return isOperator(form, LispNames.DEFUN) && form instanceof LispCons cons && cons.cdr() instanceof LispCons rest
				&& rest.car() instanceof LispSymbol name && LispNames.MACRO_FUNCTION.equals(name.unqualifiedName());
	}

	/**
	 * Re-emits, as the zero-parameter {@code (deftype name () 'spec)} shape the
	 * compilers' registry pass understands, every {@code deftype} the macro-time
	 * evaluator learned whose type the program's top-level {@code deftype}s do not tell
	 * them, or not the last of the name. Those are the ones below the top level and the
	 * macro-GENERATED ones: alexandria defines its whole {@code positive-integer} /
	 * {@code array-index} family from one {@code macrolet}, so nothing in the emitted
	 * program names them -- and a {@code typecase} clause using one (esrap's lookahead
	 * expression kinds) failed the COMPILE while the interpreter, which evaluates the
	 * macrolet and reaches evalDeftype, resolved it.
	 */
	private static void emitMacroGeneratedDeftypes(LispEvaluator macroEval, List<LispVal> result) {
		java.util.Map<String, String> told = new java.util.HashMap<>();
		for (LispVal form : result) {
			if (isOperator(form, LispNames.DEFTYPE) && form instanceof LispCons cons && cons.isProperList()
					&& cons.toList().size() >= 2 && cons.toList().get(1) instanceof LispSymbol name
					&& LispMacroExpander.deftypeExpansion(cons) instanceof LispVal expansion) {
				told.put(ClosRegistry.normalize(name.name()), expansion.print());
			}
		}
		for (String name : macroEval.deftypeNames()) {
			LispVal expansion = macroEval.findDeftype(name);
			if (expansion != null && hasLiteral(expansion)
					&& !expansion.print().equals(told.get(ClosRegistry.normalize(name)))) {
				result
					.add(requalifyShadowedClNames(
							properList(List.of(new LispSymbol(LispNames.DEFTYPE), new LispSymbol(name),
									LispNil.INSTANCE, properList(List.of(ReaderSymbols.QUOTE, expansion)))),
							macroEval));
			}
		}
	}

	/**
	 * Whether the compilers can write a type down. One that holds an object only an
	 * evaluator has, a function or a hash table, is no literal of a compiled program: it
	 * stays unknown to them, as one whose body needs the running program does.
	 */
	private static boolean hasLiteral(LispVal type) {
		return !LispTrees.anyDatumNode(type, node -> node instanceof am.ik.rontolisp.LispFunction
				|| node instanceof am.ik.rontolisp.LispLambda || node instanceof am.ik.rontolisp.LispHashTable
				|| node instanceof am.ik.rontolisp.LispStream || node instanceof am.ik.rontolisp.LispJavaObject
				|| node instanceof am.ik.rontolisp.LispForeignPointer || node instanceof am.ik.rontolisp.LispFuture
				|| node instanceof am.ik.rontolisp.LispThread || node instanceof am.ik.rontolisp.LispQuantizedMatrix);
	}

	/**
	 * Appends one {@code (declaim (%deftype-instance 'spec 'expansion))} per compound
	 * specifier headed by a parameterized {@code deftype} that the program spells --
	 * {@code (proper-list integer)} -- with the expansion this pass's evaluator computes
	 * by running the deftype's body over the arguments. The compilers have no evaluator,
	 * so this record is how a compound use reaches them; their definition walk registers
	 * it ({@code ClosRegistry.registerDeftypeInstance}). The walk covers every resolved
	 * form but the deftypes themselves (a parameterized body is a template, not a use)
	 * and the clauses of a {@code typecase}, each of which has a type for its head and is
	 * none; every registered deftype's expansion; and each expansion it computes, which
	 * can spell a further instance ({@code (association-list k v)} expands to a
	 * {@code proper-list} one).
	 *
	 * <p>
	 * The record is appended at the END of the program, where the compilers' resolver
	 * reads it under whatever package the program last selected, so every bare symbol is
	 * spelled {@code common-lisp-user::} -- the package whose view a bare canonical
	 * spelling denotes ({@link #contextFreeSpelling}).
	 */
	private static void emitDeftypeInstances(LispEvaluator macroEval, List<LispVal> canonicalForms,
			List<LispVal> result) {
		if (!macroEval.definesParameterizedDeftypes()) {
			return;
		}
		java.util.ArrayDeque<LispVal> pending = new java.util.ArrayDeque<>();
		for (LispVal form : canonicalForms) {
			pending.add(form);
		}
		for (String name : macroEval.deftypeNames()) {
			LispVal expansion = macroEval.findDeftype(name);
			if (expansion != null) {
				pending.add(expansion);
			}
		}
		Set<String> seen = new java.util.HashSet<>();
		while (!pending.isEmpty()) {
			if (!(pending.pop() instanceof LispCons cons) || isOperator(cons, LispNames.DEFTYPE)) {
				continue;
			}
			if (cons.car() instanceof LispSymbol head && cons.isProperList()
					&& macroEval.namesParameterizedDeftype(head.name()) && seen.add(cons.print())) {
				LispVal expansion = macroEval.expandDeftypeSpecifier(cons);
				if (expansion != null && hasLiteral(expansion)) {
					result.add(requalifyShadowedClNames(LispMacroExpander.deftypeInstanceDeclamation(
							(LispCons) contextFreeSpelling(cons), contextFreeSpelling(expansion)), macroEval));
					pending.push(expansion);
				}
			}
			boolean hasClauses = isOperator(cons, LispNames.TYPECASE) || isOperator(cons, LispNames.ETYPECASE)
					|| isOperator(cons, LispNames.CTYPECASE);
			int at = 0;
			for (LispVal cur = cons; cur instanceof LispCons cell; cur = cell.cdr()) {
				if (hasClauses && at++ > 1) {
					for (LispVal part = cell.car(); part instanceof LispCons rest; part = rest.cdr()) {
						pending.push(rest.car());
					}
				}
				else {
					pending.push(cell.car());
				}
			}
		}
	}

	/**
	 * The datum with every bare non-keyword symbol spelled {@code common-lisp-user::}: a
	 * bare canonical spelling names a {@code cl} or {@code cl-user} symbol, and
	 * {@code cl-user}'s view resolves both to that same canonical spelling from under any
	 * package.
	 */
	private static LispVal contextFreeSpelling(LispVal datum) {
		if (datum instanceof LispSymbol sym) {
			String name = sym.name();
			return name.startsWith(":") || name.startsWith("#") || PackageRegistry.splitQualified(name) != null ? sym
					: new LispSymbol(LispNames.CL_USER_PKG + "::" + name);
		}
		if (datum instanceof LispCons cons) {
			return new LispCons(contextFreeSpelling(cons.car()), contextFreeSpelling(cons.cdr()));
		}
		return datum;
	}

	/**
	 * Re-spells every symbol of an expansion that the compilers' resolution pass would
	 * read as some other symbol in the resolver's current package, recursively through
	 * the form ({@link PackageResolver#emittedSpelling}). A canonical bare name is
	 * {@code cl}'s or {@code cl-user}'s, and the package may read it as one it shadows, a
	 * {@code cl} extension name it has come to own ({@code (defmacro while ...)}), its
	 * own where it uses no {@code cl} -- only a {@code cl} symbol the expansion resolved
	 * from a {@code cl:} spelling, or before the package took the name, is spelled bare
	 * there -- or, for a {@code cl-user} symbol a macro of that package names, its own
	 * symbol of the name. {@code cl}'s {@code quote} becomes the reader's own, which
	 * every pass matches by its bare name. A qualifier may be a nickname of the package's
	 * own. A quoted datum is walked too, since the compilers' resolution pass resolves
	 * its symbols as well; an {@code %unspelled-quote} datum is not.
	 */
	static LispVal requalifyShadowedClNames(LispVal form, LispEvaluator macroEval) {
		return LispTrees.rebuildSpine(form, node -> switch (node) {
			case LispSymbol sym -> {
				String emitted = macroEval.emittedSpelling(sym);
				yield emitted.equals(sym.name()) ? sym
						: LispNames.QUOTE.equals(sym.name()) ? ReaderSymbols.QUOTE : new LispSymbol(emitted);
			}
			case LispCons cons when cons.car() instanceof LispSymbol op && LispNames.isQuote(op.name())
					&& !LispNames.QUOTE.equals(op.name()) ->
				cons;
			case LispCons cons -> null;
			default -> node;
		}, car -> requalifyShadowedClNames(car, macroEval),
				// Identity-preserving (.kb/source-positions.md): nearly every cell comes
				// back unchanged, and copying them all dropped the source position of
				// every
				// form a macro call sat in -- the whole defun around it.
				(cell, car, cdr) -> car == cell.car() && cdr == cell.cdr() ? cell
						: SourceProvenance.inherit(cell, new LispCons(car, cdr)));
	}

	/**
	 * Folds {@code (fboundp 'name)} to {@code t} where {@code name} is a user macro the
	 * macro-time evaluator has defined by this point, and collapses the
	 * {@code if}/{@code when}/{@code unless}/{@code not} whose test the fold decided. A
	 * macro is {@code fboundp} in CL and in the interpreter, but it does not exist in the
	 * compiled program at all, so only a compile-time answer can be the right one. Only
	 * the {@code t} direction is decided: a name that is not a macro may still be a
	 * function, which stays a runtime question.
	 *
	 * <p>
	 * A literal {@code (symbol-function 'name)} / {@code (fdefinition 'name)} of a
	 * special operator or a macro, user or built-in, becomes
	 * {@code (%operator-function 'name)} the same way: the backends see no definition of
	 * such a name.
	 */
	private static LispVal foldMacroFboundp(LispVal form, LispEvaluator macroEval) {
		return LispTrees.rebuildSpine(form, node -> foldedMacroFboundpNode(node, macroEval),
				car -> foldMacroFboundp(car, macroEval), (cell, car, cdr) -> {
					if (car == cell.car() && cdr == cell.cdr()) {
						return cell;
					}
					LispCons rebuilt = new LispCons(car, cdr);
					LispVal collapsed = collapseDecidedTest(rebuilt);
					return SourceProvenance.inherit(cell, collapsed != null ? collapsed : rebuilt);
				});
	}

	/**
	 * What a node {@link #foldMacroFboundp} does not walk into becomes -- an atom and a
	 * quoted datum stay, a decided {@code (fboundp 'name)} is {@code t} -- or
	 * {@code null} for an ordinary cell.
	 */
	private static @Nullable LispVal foldedMacroFboundpNode(LispVal form, LispEvaluator macroEval) {
		if (!(form instanceof LispCons cons)) {
			return form;
		}
		if (cons.car() instanceof LispSymbol head && LispNames.isQuote(head.name())) {
			return form;
		}
		if (cons.car() instanceof LispSymbol head && LispNames.SETF.equals(head.unqualifiedName())
				&& cons.isProperList()) {
			return foldSetfValues(cons, macroEval);
		}
		if (cons.car() instanceof LispSymbol op && LispNames.FBOUNDP.equals(op.unqualifiedName())
				&& cons.cdr() instanceof LispCons argCell && argCell.cdr() instanceof LispNil
				&& argCell.car() instanceof LispCons quote && quote.car() instanceof LispSymbol q
				&& LispNames.QUOTE.equals(q.name()) && quote.cdr() instanceof LispCons quotedCell
				&& quotedCell.car() instanceof LispSymbol probed && macroEval.isUserMacro(probed.name())) {
			return SourceProvenance.inherit(cons, LispTrue.INSTANCE);
		}
		if (cons.car() instanceof LispSymbol op
				&& (LispNames.SYMBOL_FUNCTION.equals(op.unqualifiedName())
						|| LispNames.FDEFINITION.equals(op.unqualifiedName()))
				&& cons.cdr() instanceof LispCons argCell && argCell.cdr() instanceof LispNil
				&& argCell.car() instanceof LispCons quote && quote.car() instanceof LispSymbol q
				&& LispNames.QUOTE.equals(q.name()) && quote.cdr() instanceof LispCons quotedCell
				&& quotedCell.car() instanceof LispSymbol named && isOperatorName(named.name(), macroEval)) {
			return SourceProvenance.inherit(cons, OperatorFunctions.call(argCell.car()));
		}
		return null;
	}

	/**
	 * {@link #foldMacroFboundp} over a {@code setf}: its values as any form, and a place
	 * that is {@code (symbol-function ...)} or {@code (fdefinition ...)} kept under its
	 * accessor -- it is stored into, not asked, and {@code (%operator-function 'name)} is
	 * no place. A name that became a macro by then leaves such a place behind (rutils'
	 * {@code abbr} expands to both a {@code macro-function} and an {@code fdefinition}
	 * arm, and the first one ran at compile time).
	 */
	private static LispVal foldSetfValues(LispCons setf, LispEvaluator macroEval) {
		List<LispVal> parts = setf.toList();
		List<LispVal> folded = new ArrayList<>(parts.size());
		folded.add(parts.get(0));
		boolean changed = false;
		for (int i = 1; i < parts.size(); i++) {
			LispVal part = parts.get(i);
			LispVal result;
			if (i % 2 == 1 && part instanceof LispCons place && place.isProperList()
					&& place.car() instanceof LispSymbol accessor
					&& (LispNames.SYMBOL_FUNCTION.equals(accessor.unqualifiedName())
							|| LispNames.FDEFINITION.equals(accessor.unqualifiedName()))) {
				List<LispVal> operands = place.toList();
				List<LispVal> kept = new ArrayList<>(operands.size());
				kept.add(operands.get(0));
				boolean operandChanged = false;
				for (int j = 1; j < operands.size(); j++) {
					LispVal operand = foldMacroFboundp(operands.get(j), macroEval);
					operandChanged |= operand != operands.get(j);
					kept.add(operand);
				}
				result = operandChanged ? LispCons.rebuiltList(place, kept) : place;
			}
			else {
				result = foldMacroFboundp(part, macroEval);
			}
			changed |= result != part;
			folded.add(result);
		}
		return changed ? LispCons.rebuiltList(setf, folded) : setf;
	}

	/**
	 * Whether {@code macro-function} or {@code special-operator-p} answers for the
	 * canonical name on the compile paths: a macro of the program, a built-in one, or an
	 * ANSI special operator.
	 */
	private static boolean isOperatorName(String name, LispEvaluator macroEval) {
		return macroEval.isUserMacro(name) || PackageRegistry.ansiSpecialOperatorNames().contains(name)
				|| PackageRegistry.runtimeMacroNames().contains(name);
	}

	/**
	 * Collapses {@code (if t a b)} / {@code (when t body...)} / {@code (unless t
	 * body...)} / {@code (not t)} whose test {@link #foldMacroFboundp} just decided;
	 * {@code null} when there is nothing to collapse. The
	 * {@code compiler/CompileTimeBoundp} rule, scoped to what the macro fold produces.
	 */
	private static @org.jspecify.annotations.Nullable LispVal collapseDecidedTest(LispCons cons) {
		if (!(cons.car() instanceof LispSymbol head) || !cons.isProperList()) {
			return null;
		}
		List<LispVal> parts = cons.toList();
		if (parts.size() < 2 || !(parts.get(1) instanceof LispTrue)) {
			return null;
		}
		return switch (head.unqualifiedName()) {
			case LispNames.IF -> parts.size() != 3 && parts.size() != 4 ? null : parts.get(2);
			case LispNames.WHEN -> parts.size() == 2 ? LispNil.INSTANCE : parts.size() == 3 ? parts.get(2)
					: new LispCons(new LispSymbol(LispNames.PROGN), properListTail(parts, 2));
			case LispNames.UNLESS -> LispNil.INSTANCE;
			case LispNames.NOT -> parts.size() != 2 ? null : LispNil.INSTANCE;
			default -> null;
		};
	}

	private static LispVal properListTail(List<LispVal> parts, int from) {
		LispVal tail = LispNil.INSTANCE;
		for (int i = parts.size() - 1; i >= from; i--) {
			tail = new LispCons(parts.get(i), tail);
		}
		return tail;
	}

	private static boolean isOperator(LispVal form, String name) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol sym
				&& LispMacroExpander.spellsClName(sym.name(), name);
	}

	/**
	 * The places of the program's setf expanders where the walk stands.
	 */
	private static UserPlaces userPlaces(LispEvaluator macroEval) {
		return new UserPlaces(macroEval, new UserPlaces.Scope() {
			@Override
			public boolean isLocalFunction(String name) {
				return macroEval.shadowedMacros().contains(name);
			}

			@Override
			public boolean isLocalMacro(String name) {
				return macroEval.isLocalMacro(name) && !isLocalFunction(name);
			}

			@Override
			public boolean isMacro(String name) {
				return isMacroInWalk(name, macroEval);
			}

			@Override
			public LispVal expandMacro(LispCons call) {
				return expandUserMacro(call, macroEval);
			}

			@Override
			public @Nullable LispVal symbolMacro(String name) {
				return macroEval.symbolMacroScope().get(name);
			}

			@Override
			public LispVal environment() {
				return macroEval.environmentAt(null);
			}
		});
	}

	/**
	 * Whether any place of a {@code setf}, or any variable of a {@code setq}, stores
	 * through a setf expander of the program.
	 */
	private static boolean hasUserPlace(LispCons setf, LispEvaluator macroEval) {
		if (!macroEval.definesSetfExpander()) {
			return false;
		}
		UserPlaces places = userPlaces(macroEval);
		List<LispVal> parts = setf.toList();
		for (int i = 1; i + 1 < parts.size(); i += 2) {
			if (places.isUserPlace(parts.get(i))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Registers a top-level definition into the macro-time evaluator so later macro
	 * bodies (and later defparameter value expressions) can use it: a {@code defun} (no
	 * body execution), the CLOS definitions (constructor/accessor/method defuns plus the
	 * generic's dispatcher -- cl-who's process-tag chain calls a generic at expansion
	 * time), and {@code defvar}/{@code defparameter}/{@code defconstant} (so an
	 * expansion-time function can READ the global -- cl-who's tree-to-commands chain
	 * reads {@code *html-mode*} and friends). A top-level {@code progn} is walked member
	 * by member (a macrolet whose body defines defuns expands into one, and the compilers
	 * flatten it the same way), evaluating ONLY the definition members. Every form stays
	 * in the program for the compilers' own splice.
	 * <p>
	 * The defvar family is registered LAZILY (see
	 * {@link LispEvaluator#registerLazyGlobal}): the name is proclaimed special at once
	 * but its value expression runs only if an expansion actually reads the global. A
	 * library that builds its tables in a top-level {@code defvar} therefore builds them
	 * once, in the compiled program, instead of once here and once again at run time. A
	 * value expression that cannot evaluate at macro time (e.g. it needs runtime-only
	 * state) is skipped with a warning instead of failing the compile -- macros reading
	 * that global would fail later, plain runtime uses are unaffected.
	 */
	private static void registerMacroTimeDefinitions(LispVal form, LispEvaluator macroEval) {
		if (isOperator(form, LispNames.PROGN) && form instanceof LispCons progn && progn.isProperList()) {
			for (LispVal member : progn.toList().subList(1, progn.toList().size())) {
				registerMacroTimeDefinitions(member, macroEval);
			}
			return;
		}
		// A top-level (let/let* (...) definition...) wraps definitions in a shared
		// lexical environment (s-sql's register-sql-operators closes each
		// expand-sql-op method over its make-expander expander). Replaying the WHOLE
		// let gives the macro-time definitions the same closure. Gated on every body
		// form being a definition, so an unrelated top-level side effect is never
		// double-run; the binding inits do run here as well as at run time, the same
		// scaffolding-only assumption the definition replay itself makes.
		if ((isOperator(form, LispNames.LET) || isOperator(form, LispNames.LET_STAR)) && form instanceof LispCons let
				&& let.isProperList()) {
			List<LispVal> parts = let.toList();
			boolean allDefinitions = parts.size() >= 3;
			for (int i = 2; i < parts.size(); i++) {
				if (!isDefinitionForm(parts.get(i))) {
					allDefinitions = false;
					break;
				}
			}
			if (allDefinitions) {
				replayDefinition(form, macroEval);
			}
			else {
				replayNestedMetaclassDefclasses(form, macroEval);
			}
			return;
		}
		if (isDefinitionForm(form)) {
			replayDefinition(form, macroEval);
			return;
		}
		if (isStaticCompilerMacroWrite(form)) {
			// Installs the compiler macro for the call sites after it, as a
			// define-compiler-macro does; the form stays, so compiler-macro-function
			// answers the function at run time. A compiler macro is a hint: one that
			// cannot be installed here is not honoured.
			try {
				macroEval.evalResolved(form);
			}
			catch (RuntimeException ex) {
				// left uninstalled
			}
			return;
		}
		if (isOperator(form, LispNames.DEFVAR) || isOperator(form, LispNames.DEFPARAMETER)
				|| isOperator(form, LispNames.DEFCONSTANT)) {
			macroEval.registerLazyGlobal(form);
			return;
		}
		replayNestedMetaclassDefclasses(form, macroEval);
	}

	/** A provenance-marker form, matched by member name in any package spelling. */
	private static boolean isProvenanceMarker(LispVal form, String marker) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol sym
				&& marker.equals(sym.unqualifiedName());
	}

	/**
	 * Replays a definition into the macro-time evaluator. A method or generic function
	 * whose lambda list is not congruent with its generic's (CLHS 7.6.4) is refused with
	 * a program-error where the form runs; the compiled program signals that same refusal
	 * at the same form, so here it only leaves the definition out instead of failing the
	 * compile.
	 */
	private static void replayDefinition(LispVal form, LispEvaluator macroEval) {
		try {
			macroEval.evalResolved(form);
		}
		catch (LispEvalException ex) {
			if (!ClosRegistry.PROGRAM_ERROR_CLASS_NAME.equals(ex.conditionClassName())
					|| !(MopEvalCapture.definesMethods(form) || isOperator(form, LispNames.DEFGENERIC))) {
				throw ex;
			}
		}
	}

	/**
	 * Whether the form is {@code (setf (compiler-macro-function 'name) value)} whose
	 * value evaluating has no side effect: a {@code lambda}, a {@code #'} of a name or a
	 * lambda, or nil.
	 */
	private static boolean isStaticCompilerMacroWrite(LispVal form) {
		if (!isOperator(form, LispNames.SETF) || !(form instanceof LispCons cons) || !cons.isProperList()) {
			return false;
		}
		List<LispVal> parts = cons.toList();
		if (parts.size() != 3 || !isOperator(parts.get(1), LispNames.COMPILER_MACRO_FUNCTION)
				|| !(parts.get(1) instanceof LispCons place) || !place.isProperList() || place.toList().size() != 2
				|| !(place.toList().get(1) instanceof LispCons quoted && isOperator(quoted, LispNames.QUOTE)
						&& quoted.cdr() instanceof LispCons quotedTail && quotedTail.car() instanceof LispSymbol)) {
			return false;
		}
		LispVal value = parts.get(2);
		return value instanceof LispNil || isOperator(value, LispNames.LAMBDA) || (isOperator(value, LispNames.FUNCTION)
				&& value instanceof LispCons function && function.cdr() instanceof LispCons functionTail
				&& (functionTail.car() instanceof LispSymbol || isOperator(functionTail.car(), LispNames.LAMBDA)));
	}

	/** A definition form the macro-time evaluator replays; see the caller above. */
	private static boolean isDefinitionForm(LispVal form) {
		return isOperator(form, LispNames.DEFUN) || isOperator(form, LispNames.DEFCLASS)
				|| isOperator(form, LispNames.DEFGENERIC) || isOperator(form, LispNames.DEFMETHOD)
				|| isOperator(form, LispNames.DEFINE_CONDITION) || isOperator(form, LispNames.DEFSTRUCT);
	}

	/**
	 * The {@code (export '(entries...))} residue of a literal top-level
	 * {@code (pax:defsection NAME ...)} -- every body list whose head is a non-keyword
	 * symbol names an entry, the same rule
	 * {@code PackageResolver.consumeDefsectionExports} applies -- or null when the form
	 * is not a pax defsection (the qualifier is required, like the resolver's own
	 * {@code isMglPaxOperator} test) or has no entries. The names keep their source
	 * spelling; the consuming resolver member-strips them itself.
	 */
	@org.jspecify.annotations.Nullable
	private static LispVal paxDefsectionExportForm(LispVal form) {
		if (!(form instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol op)) {
			return null;
		}
		PackageRegistry.QualifiedName qn = op.qualifiedName();
		if (qn == null || !"DEFSECTION".equals(qn.member().toUpperCase(java.util.Locale.ROOT))) {
			return null;
		}
		String pkg = qn.pkg().toUpperCase(java.util.Locale.ROOT);
		if (!"MGL-PAX".equals(pkg) && !"PAX".equals(pkg)) {
			return null;
		}
		List<LispVal> entries = new ArrayList<>();
		List<LispVal> parts = cons.toList();
		for (LispVal part : parts.subList(Math.min(2, parts.size()), parts.size())) {
			if (part instanceof LispCons entry && entry.car() instanceof LispSymbol entrySym && !entrySym.isKeyword()) {
				entries.add(entrySym);
			}
		}
		if (entries.isEmpty()) {
			return null;
		}
		// Spelled out: the section's package may have an export of its own.
		return properList(List.of(new LispSymbol(PackageRegistry.qualify(LispNames.CL_PKG, LispNames.EXPORT)),
				properList(List.of(ReaderSymbols.QUOTE, properList(entries)))));
	}

	/**
	 * Rewrites every {@code :metaclass} defclass in the form -- a bare one, a member of a
	 * {@code progn} a macro expanded into, or one below a conditional or a loop
	 * ({@code .kb/clos.md}, "A class defined below the top level") -- onto the
	 * direct-superclass list its driver-built metaobject holds in the macro-time
	 * evaluator ({@link LispEvaluator#widenedMetaclassDefclassOrNull}); forms without an
	 * injection come back identical.
	 */
	private static LispVal widenMetaclassDefclasses(LispVal form, LispEvaluator macroEval) {
		if (isOperator(form, LispNames.DEFCLASS) && form instanceof LispCons defclass) {
			LispCons widened = macroEval.widenedMetaclassDefclassOrNull(defclass);
			return widened != null ? widened : form;
		}
		if (!(form instanceof LispCons cons) || isOperator(form, LispNames.QUOTE) || !cons.isProperList()
				|| !holdsMetaclassDefclass(form)) {
			return form;
		}
		List<LispVal> parts = cons.toList();
		List<LispVal> out = new ArrayList<>(parts.size());
		boolean changed = false;
		for (LispVal member : parts) {
			LispVal widened = widenMetaclassDefclasses(member, macroEval);
			changed = changed || widened != member;
			out.add(widened);
		}
		return changed ? SourceProvenance.inherit(cons, properList(out)) : form;
	}

	/**
	 * Whether a {@code :metaclass} defclass stands anywhere in the form outside quoted
	 * data.
	 */
	private static boolean holdsMetaclassDefclass(LispVal form) {
		if (!(form instanceof LispCons cons) || isOperator(form, LispNames.QUOTE)) {
			return false;
		}
		if (isMetaclassDefclass(form)) {
			return true;
		}
		for (LispVal cell = cons; cell instanceof LispCons c; cell = c.cdr()) {
			if (holdsMetaclassDefclass(c.car())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Replays each {@code :metaclass} defclass below a top-level form that is no
	 * definition into the macro-time evaluator, in order, so the compile paths register
	 * the class from what its metaclass protocol makes of it, as a top-level one's
	 * ({@link #widenMetaclassDefclasses}): contextl's {@code deflayer} in a {@code loop}
	 * gains its {@code standard-layer-object} superclass there. A definition that cannot
	 * run here keeps the form as written.
	 */
	private static void replayNestedMetaclassDefclasses(LispVal form, LispEvaluator macroEval) {
		if (!(form instanceof LispCons cons) || isOperator(form, LispNames.QUOTE)) {
			return;
		}
		if (isMetaclassDefclass(form)) {
			try {
				macroEval.evalResolved(form);
			}
			catch (RuntimeException ex) {
				// The static registration takes the form as written.
			}
			return;
		}
		for (LispVal cell = cons; cell instanceof LispCons c; cell = c.cdr()) {
			replayNestedMetaclassDefclasses(c.car(), macroEval);
		}
	}

	/**
	 * Whether the top-level form is a {@code defclass} carrying {@code (:metaclass M)} --
	 * which activates the pass even without a defmacro: the class-definition protocol
	 * must run in the macro-time evaluator so a {@code build-dao-methods}-style
	 * {@code compile} inside a {@code finalize-inheritance} hook is intercepted and its
	 * method definitions spliced (see {@code MopEvalCapture}).
	 */
	private static boolean isMetaclassDefclass(LispVal form) {
		return isOperator(form, LispNames.DEFCLASS) && form instanceof LispCons cons && cons.isProperList()
				&& LispMacroExpander.defclassUsesMetaclass(cons);
	}

	/** Whether the form contains a {@code %read-eval} marker symbol anywhere. */
	private static boolean holdsReadEvalMarker(LispVal datum) {
		return LispTrees.anyDatumNode(datum, node -> node instanceof LispSymbol sym
				&& (LispNames.READ_EVAL.equals(sym.name()) || LispNames.READ_EVAL_TEMPLATE.equals(sym.name())));
	}

	private static boolean usesReadEvalMarker(LispVal form) {
		while (true) {
			switch (form) {
				case LispSymbol sym -> {
					return LispNames.READ_EVAL.equals(sym.name()) || LispNames.READ_EVAL_TEMPLATE.equals(sym.name());
				}
				case LispCons cons -> {
					if (usesReadEvalMarker(cons.car())) {
						return true;
					}
					form = cons.cdr();
				}
				case am.ik.rontolisp.LispCircularLiteral literal -> {
					return holdsReadEvalMarker(literal.datum());
				}
				case am.ik.rontolisp.LispArray array -> {
					return holdsReadEvalMarker(array);
				}
				case am.ik.rontolisp.LispStructLiteral literal -> {
					return holdsReadEvalMarker(literal);
				}
				default -> {
					return false;
				}
			}
		}
	}

	// --- Pure-config-setter detection ------------------------------------------------
	//
	// rontolisp expands ALL macros at compile time, so a macro that reads a global at
	// macro-EXPANSION time (cl-who's with-html-output reads *html-mode*) cannot see a
	// runtime (setf (place) ...). The fix is to REPLAY such a top-level setf into the
	// macro-time evaluator -- but only when doing so cannot double-run an external side
	// effect. The walk below is a static purity judgment that replaces the old
	// library-specific data file (macro-time-setf-places.txt): a setf is replayed iff its
	// (defun (setf PLACE) ...) writer is a pure configuration setter and its value is
	// pure.

	// A top-level (setf (PLACE args...) VALUE) is a replayable pure config setter when:
	// the
	// value and any place args are pure expressions, and the user-defined (setf PLACE)
	// writer's body only assigns special/global variables via side-effect-free
	// computation.
	// The bar is asymmetric -- deny by default -- so an impure writer/value is never
	// replayed (a false positive would double-run side effects at compile time); a false
	// negative merely fails to propagate a config change to expansion time.
	private static boolean isPureConfigSetf(LispVal form, LispEvaluator macroEval) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol op)
				|| !LispNames.SETF.equals(op.unqualifiedName()) || !(cons.cdr() instanceof LispCons rest)
				|| !(rest.car() instanceof LispCons place) || !(place.car() instanceof LispSymbol placeOp)
				|| !(rest.cdr() instanceof LispCons valTail) || !(valTail.cdr() instanceof LispNil)) {
			// Only the single place/value shape (setf (PLACE args...) VALUE) is handled;
			// a
			// multi-pair setf or a non-accessor place is left for runtime only.
			return false;
		}
		// The value written and any subforms of the place are evaluated on replay, so
		// they
		// must be pure (no side effect, no mutation).
		if (!isPure(valTail.car(), false, macroEval)) {
			return false;
		}
		for (LispVal arg : cdrList(place)) {
			if (!isPure(arg, false, macroEval)) {
				return false;
			}
		}
		// The (setf PLACE) writer must be a user-defined pure config setter: no writer (a
		// built-in place or none) is not replayable.
		List<LispVal> body = macroEval.setfWriterBody(placeOp.name());
		if (body == null) {
			return false;
		}
		for (LispVal bodyForm : body) {
			if (!isPure(bodyForm, true, macroEval)) {
				return false;
			}
		}
		return true;
	}

	// Whether FORM is a side-effect-free expression. With allowSpecialMutation, a
	// setq/setf of a special/global variable is permitted (the config-setter body);
	// otherwise any assignment is impure. Deny by default: an operator outside the pure
	// allow-list (I/O, destructive ops, incf/push, funcall/apply, error, an unknown or
	// user function, ...) makes the form impure.
	private static boolean isPure(LispVal form, boolean allowSpecialMutation, LispEvaluator macroEval) {
		if (!(form instanceof LispCons cons)) {
			// A number/string/character/keyword literal, nil/t, or a variable read.
			return true;
		}
		if (!cons.isProperList() || !(cons.car() instanceof LispSymbol op)) {
			// A dotted datum, or a computed operator ((lambda ...) / ((f) ...)): reject.
			return false;
		}
		List<LispVal> parts = cons.toList();
		return switch (op.unqualifiedName()) {
			case LispNames.QUOTE, LispNames.UNSPELLED_QUOTE -> true; // quoted literal
																		// data
			case LispNames.BLOCK -> {
				// (block name body...): the name is data, the body is expressions --
				// every defun body is now block-wrapped (named return-from), so the
				// purity walk must see through the wrapper.
				if (parts.size() < 2) {
					yield false;
				}
				for (int i = 2; i < parts.size(); i++) {
					if (!isPure(parts.get(i), allowSpecialMutation, macroEval)) {
						yield false;
					}
				}
				yield true;
			}
			case LispNames.SETQ -> allowSpecialMutation && isPureAssignment(parts, macroEval);
			case LispNames.SETF -> allowSpecialMutation && isPureAssignment(parts, macroEval);
			case LispNames.LET, LispNames.LET_STAR -> isPureLet(parts, allowSpecialMutation, macroEval);
			case LispNames.COND -> isPureCond(parts, allowSpecialMutation, macroEval);
			case LispNames.CASE, LispNames.ECASE, LispNames.CCASE, LispNames.TYPECASE, LispNames.ETYPECASE,
					LispNames.CTYPECASE ->
				isPureCase(parts, allowSpecialMutation, macroEval);
			case LispNames.THE ->
				// (the type value): the type is data; only the value is evaluated.
				parts.size() >= 3 && isPure(parts.get(2), allowSpecialMutation, macroEval);
			default -> {
				if (!PURE_OPERATORS.contains(op.unqualifiedName())) {
					yield false;
				}
				// A pure control form / pure builtin: every argument is an expression.
				for (int i = 1; i < parts.size(); i++) {
					if (!isPure(parts.get(i), allowSpecialMutation, macroEval)) {
						yield false;
					}
				}
				yield true;
			}
		};
	}

	// (setq v1 e1 ...) / (setf p1 e1 ...): every target must be a special/global variable
	// symbol (a non-symbol place is a data-structure mutation; a lexical/unknown target
	// is
	// not config state), and every value must be pure.
	private static boolean isPureAssignment(List<LispVal> parts, LispEvaluator macroEval) {
		if (parts.size() < 3 || (parts.size() - 1) % 2 != 0) {
			return false;
		}
		for (int i = 1; i < parts.size(); i += 2) {
			if (!(parts.get(i) instanceof LispSymbol target) || !macroEval.isGlobalOrSpecialVariable(target.name())
					|| !isPure(parts.get(i + 1), true, macroEval)) {
				return false;
			}
		}
		return true;
	}

	// (let/let* (bindings) body...): bound NAMES are new lexicals (skipped); each init
	// and
	// body form is an expression.
	private static boolean isPureLet(List<LispVal> parts, boolean allowSpecialMutation, LispEvaluator macroEval) {
		if (parts.size() < 2) {
			return false;
		}
		if (parts.get(1) instanceof LispCons bindings) {
			if (!bindings.isProperList()) {
				return false;
			}
			for (LispVal binding : bindings.toList()) {
				if (binding instanceof LispSymbol) {
					continue; // (let (x) ...): bound to nil
				}
				if (!(binding instanceof LispCons pair) || !pair.isProperList()) {
					return false;
				}
				List<LispVal> pairParts = pair.toList();
				for (int i = 1; i < pairParts.size(); i++) {
					if (!isPure(pairParts.get(i), allowSpecialMutation, macroEval)) {
						return false;
					}
				}
			}
		}
		else if (!(parts.get(1) instanceof LispNil)) {
			return false;
		}
		for (int i = 2; i < parts.size(); i++) {
			if (!isPure(parts.get(i), allowSpecialMutation, macroEval)) {
				return false;
			}
		}
		return true;
	}

	// (cond (test body...)...): every subform of every clause is an expression.
	private static boolean isPureCond(List<LispVal> parts, boolean allowSpecialMutation, LispEvaluator macroEval) {
		for (int i = 1; i < parts.size(); i++) {
			if (parts.get(i) instanceof LispNil) {
				continue;
			}
			if (!(parts.get(i) instanceof LispCons clause) || !clause.isProperList()) {
				return false;
			}
			for (LispVal f : clause.toList()) {
				if (!isPure(f, allowSpecialMutation, macroEval)) {
					return false;
				}
			}
		}
		return true;
	}

	// (case/ecase/... keyform (keys body...)...): the keyform and clause bodies are
	// expressions; the keys are unevaluated data (skipped).
	private static boolean isPureCase(List<LispVal> parts, boolean allowSpecialMutation, LispEvaluator macroEval) {
		if (parts.size() < 2 || !isPure(parts.get(1), allowSpecialMutation, macroEval)) {
			return false;
		}
		for (int i = 2; i < parts.size(); i++) {
			if (parts.get(i) instanceof LispNil) {
				continue;
			}
			if (!(parts.get(i) instanceof LispCons clause) || !clause.isProperList()) {
				return false;
			}
			List<LispVal> clauseParts = clause.toList();
			for (int j = 1; j < clauseParts.size(); j++) {
				if (!isPure(clauseParts.get(j), allowSpecialMutation, macroEval)) {
					return false;
				}
			}
		}
		return true;
	}

	private static List<LispVal> cdrList(LispCons cons) {
		return cons.cdr() instanceof LispCons rest && rest.isProperList() ? rest.toList() : List.of();
	}

	// Operators whose every argument is an expression AND which have no side effect: pure
	// control forms and side-effect-free builtins (arithmetic, comparison, logic, type
	// predicates, and non-destructive constructors/readers). An operator absent from this
	// set (and from the structural cases in isPure) is treated as impure. Deliberately
	// EXCLUDES anything that mutates or does I/O: print/format, rplaca/rplacd, aset,
	// push/pop/incf/decf, nconc/nreverse/sort/delete, funcall/apply, error, file/stream
	// ops.
	private static final Set<String> PURE_OPERATORS = Set.of("if", "when", "unless", "and", "or", "not", "progn",
			"prog1", "prog2", "values", "identity", "+", "-", "*", "/", "1+", "1-", "mod", "rem", "abs", "min", "max",
			"expt", "sqrt", "isqrt", "gcd", "lcm", "floor", "ceiling", "round", "truncate", "float", "signum", "=",
			"/=", "<", ">", "<=", ">=", "eq", "eql", "equal", "equalp", "char=", "char<", "char>", "char<=", "char>=",
			"string=", "string<", "string>", "string<=", "string>=", "string-equal", "null", "atom", "consp", "listp",
			"symbolp", "keywordp", "stringp", "numberp", "integerp", "floatp", "characterp", "functionp", "zerop",
			"plusp", "minusp", "evenp", "oddp", "endp", "car", "cdr", "caar", "cadr", "cdar", "cddr", "caddr", "first",
			"second", "third", "fourth", "rest", "last", "nth", "nthcdr", "elt", "length", "list", "list*", "cons",
			"reverse", "append", "member", "assoc", "getf", "position", "find", "string", "symbol-name", "char-code",
			"char-int", "code-char");

	// in-package/defpackage in any package spelling ((cl:in-package ...) included) --
	// the resolver consumes these, so they must be recognized BEFORE resolution to be
	// kept verbatim for the compilers.
	/**
	 * The {@code (%own-symbol "NAME")} marker ({@link LispNames#OWN_SYMBOL}) for a
	 * consumed {@code defmacro} whose unqualified {@code cl} extension name resolved to
	 * another package's symbol: the compilers' resolution pass never sees the definition,
	 * and without the marker it would keep reading the name as {@code cl}'s. Null for any
	 * other definition.
	 */
	private static @Nullable LispVal ownSymbolMarker(LispVal form, LispVal resolved) {
		if (!(form instanceof LispCons cons) || !(cons.cdr() instanceof LispCons nameCell)
				|| !(nameCell.car() instanceof LispSymbol name) || !PackageRegistry.isClExtensionName(name.name())
				|| !(resolved instanceof LispCons out) || !(out.cdr() instanceof LispCons outNameCell)
				|| !(outNameCell.car() instanceof LispSymbol outName) || outName.name().equals(name.name())) {
			return null;
		}
		return properList(List.of(new LispSymbol(LispNames.OWN_SYMBOL), new LispString(name.name())));
	}

	/**
	 * Whether the flattened program holds, between a system's {@code (%begin-system ...)}
	 * and its {@code (%end-system)} where the compile loads it, a top-level call of a
	 * package function that computes an argument
	 * ({@link PackageResolver#isComputedPackageCall}). The compile image runs such a call
	 * where it runs any form of the position, and the pass must be open for it to run
	 * here ({@link Session#replayLibraryTopLevel}); the component brackets move the
	 * system depth as {@link Session#accept} does.
	 * @param forms the flattened program
	 * @return whether it does
	 */
	static boolean holdsComputedPackageCallInSystem(List<LispVal> forms) {
		int systemDepth = 0;
		java.util.Deque<Integer> openComponents = null;
		for (LispVal form : forms) {
			if (isProvenanceMarker(form, LispNames.BEGIN_SYSTEM)) {
				systemDepth++;
			}
			else if (isProvenanceMarker(form, LispNames.END_SYSTEM)) {
				systemDepth = Math.max(0, systemDepth - 1);
			}
			else if (SplicedComponentGroups.isComponentOpen(form)) {
				if (openComponents == null) {
					openComponents = new java.util.ArrayDeque<>();
				}
				openComponents.addLast(systemDepth);
				if (SplicedComponentGroups.isDeferredComponentMarker(form)) {
					systemDepth = 0;
				}
			}
			else if (SplicedComponentGroups.isComponentClose(form) && openComponents != null
					&& !openComponents.isEmpty()) {
				systemDepth = openComponents.removeLast();
			}
			else if (systemDepth > 0 && PackageResolver.isComputedPackageCall(form)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isPackageDirective(LispVal form) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol sym)) {
			return false;
		}
		String name = sym.name();
		int colon = name.lastIndexOf(':');
		String member = colon >= 0 ? name.substring(colon + 1) : name;
		// A package's own nicknames change how the forms after them read. A computed
		// call is an ordinary call, whose arguments this pass walks.
		if (LispNames.ADD_PACKAGE_LOCAL_NICKNAME.equals(member)
				|| LispNames.REMOVE_PACKAGE_LOCAL_NICKNAME.equals(member)) {
			return PackageResolver.hasLiteralDesignators(cons);
		}
		// So does a literal call of a package function, cl's.
		if (PackageResolver.isLiteralPackageCall(cons)) {
			return member.equals(LispMacroExpander.clOperatorSpelling(sym));
		}
		// The %push-package/%pop-package markers LoadInliner brackets a loaded file with
		// are package directives too: the macro evaluator's resolver must track their
		// save/restore so a defmacro after a load resolves in the caller's package, and
		// they are kept verbatim for the compilers' own resolution pass.
		return LispNames.IN_PACKAGE.equals(member) || LispNames.DEFPACKAGE.equals(member)
				|| LispNames.PUSH_PACKAGE.equals(member) || LispNames.POP_PACKAGE.equals(member);
	}

	/**
	 * The members of a {@code progn}, nested ones flattened, when one of them is a
	 * package directive, or a package directive itself as its one member; null for any
	 * other form.
	 */
	private static @Nullable List<LispVal> prognMembersWithPackageDirective(LispVal form) {
		if (isPackageDirective(form)) {
			return List.of(form);
		}
		if (!isOperator(form, LispNames.PROGN) || !((LispCons) form).isProperList()) {
			return null;
		}
		List<LispVal> members = new ArrayList<>();
		flattenProgn((LispCons) form, members);
		return members.stream().anyMatch(UserMacroExpander::isPackageDirective) ? members : null;
	}

	private static boolean holdsEvalWhenMember(LispVal form) {
		if (!isOperator(form, LispNames.PROGN) || !((LispCons) form).isProperList()) {
			return false;
		}
		List<LispVal> members = new ArrayList<>();
		flattenProgn((LispCons) form, members);
		return members.stream().anyMatch(member -> isOperator(member, LispNames.EVAL_WHEN));
	}

	private static void flattenProgn(LispCons progn, List<LispVal> into) {
		for (LispVal member = progn.cdr(); member instanceof LispCons cell; member = cell.cdr()) {
			if (isOperator(cell.car(), LispNames.PROGN) && ((LispCons) cell.car()).isProperList()) {
				flattenProgn((LispCons) cell.car(), into);
			}
			else {
				into.add(cell.car());
			}
		}
	}

	private static boolean usesMacroexpand(LispVal form) {
		while (form instanceof LispCons cons) {
			if (isOperator(cons, LispNames.MACROEXPAND) || isOperator(cons, LispNames.MACROEXPAND_1)) {
				return true;
			}
			if (usesMacroexpand(cons.car())) {
				return true;
			}
			form = cons.cdr();
		}
		return false;
	}

	// A macrolet anywhere (top level or nested in a body) forces the pass to run so its
	// local macros are expanded away; the compilers have no macrolet support of their
	// own.
	/**
	 * Whether the form holds, at its top level or below it, a {@code deftype} whose body
	 * this pass has to run: one with a lambda list, or whose type specifier the form does
	 * not tell.
	 */
	private static boolean usesComputedDeftype(LispVal form) {
		return isComputedDeftype(form) || holdsBelowTopLevel(form, UserMacroExpander::isComputedDeftype);
	}

	private static boolean isComputedDeftype(LispVal form) {
		return isOperator(form, LispNames.DEFTYPE) && form instanceof LispCons cons && cons.isProperList()
				&& cons.cdr() instanceof LispCons name && name.cdr() instanceof LispCons rest
				&& (rest.car() instanceof LispCons || LispMacroExpander.deftypeExpansion(cons) == null);
	}

	/**
	 * Registers every {@code (define-symbol-macro name expansion)} the form carries at
	 * top level -- directly, or through the {@code progn}/{@code eval-when} nesting a
	 * macro built around it -- and returns the form with those definitions REMOVED. The
	 * compiled program has no symbol-macro table, so the definition cannot survive; its
	 * only effect is on the substitution below. The definition is also replayed into the
	 * macro-time evaluator, so a macro body that reads the name at expansion time sees
	 * the same expansion the emitted code gets.
	 *
	 * <p>
	 * A definition that is NOT top level (inside a {@code let}, a {@code defun} body) is
	 * an error rather than a silent no-op: the reference it means to serve is elsewhere
	 * in the program, and nothing here could scope the substitution to its body. One that
	 * repeats the definition in force changes nothing and answers its name (global-vars
	 * defines the symbol macro at top level, for the compiler, and again where it binds
	 * the variable).
	 * @param form the expanded top-level form
	 * @param into the definitions, by resolved name, to add to
	 * @param macroEval the macro-time evaluator
	 * @return the form with the definitions removed, or {@code null} when the form WAS
	 * the definition
	 */
	@Nullable private static LispVal harvestSymbolMacros(LispVal form, java.util.Map<String, LispVal> into,
			LispEvaluator macroEval) {
		LispVal stripped = stripSymbolMacroDefinitions(form, into, macroEval);
		if (stripped != null && usesDefineSymbolMacro(stripped)) {
			stripped = withoutRepeatedSymbolMacros(stripped, into);
		}
		if (nestedDefineSymbolMacro(stripped)) {
			throw new IllegalArgumentException(
					LispNames.DEFINE_SYMBOL_MACRO + " must be a top-level form: " + form.print());
		}
		return stripped;
	}

	/**
	 * Notes a definition the pass consumed as the source wrote it, where the run carries
	 * those ({@link ConsumedDefinitions}): read back where it stood, the spelling it was
	 * read in is the one that names the same symbols.
	 * @param definition the definition as read
	 * @param macroEval the macro-time evaluator
	 */
	private static void consumedAsRead(LispVal definition, LispEvaluator macroEval) {
		List<LispVal> noted = macroEval.consumedDefinitions();
		if (noted != null) {
			noted.add(definition);
		}
	}

	/**
	 * Notes a definition the pass consumed that it resolved or a macro built, where the
	 * run carries those ({@link ConsumedDefinitions}): spelled as an emitted expansion
	 * is, for the package current where it stood ({@link #requalifyShadowedClNames}).
	 * @param definition the resolved definition
	 * @param macroEval the macro-time evaluator
	 */
	static void consumed(LispVal definition, LispEvaluator macroEval) {
		List<LispVal> noted = macroEval.consumedDefinitions();
		if (noted != null) {
			noted.add(requalifyShadowedClNames(definition, macroEval));
		}
	}

	/**
	 * Consumes every macro definition of a top-level form -- a {@code defmacro} a macro
	 * EXPANSION produced or a {@code (setf (macro-function ...) ...)}, bare or nested in
	 * the {@code progn}/{@code eval-when} a macro wrapped around it -- into the
	 * macro-time evaluator, the only macro table the compile paths have, and removes it
	 * from the form; null when nothing is left to emit.
	 *
	 * <p>
	 * A {@code progn} at top level processes its members as top-level forms (CLHS
	 * 3.2.3.1), so a macro that defines a macro alongside something else is an ordinary
	 * shape, not an edge case: let-plus's {@code define-let+-expansion} expands to
	 * {@code (progn (defmacro NAME ...) (defmethod let+-expansion-for-list ...))}, which
	 * is what every {@code let+} form in array-operations resolves through. Macros do not
	 * exist in a compiled program, so a definition left in place compiles to a call of
	 * the undefined function {@code DEFMACRO} -- and the macro it should have defined is
	 * missing from expansion time as well, so its call sites compile to their own
	 * call-time errors.
	 * @param form the expanded top-level form
	 * @param macroEval the macro-time evaluator the definitions are replayed into
	 * @return the form without its macro definitions, or null when it was only those
	 */
	@Nullable private static LispVal stripDefmacroDefinitions(LispVal form, LispEvaluator macroEval) {
		if (!(form instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			return form;
		}
		String name = head.unqualifiedName();
		if (LispNames.DEFINE_METHOD_COMBINATION.equals(name)) {
			// It runs here, where dispatchers run its function; the backend's registry
			// takes the function from what is left of the form. That holds a function of
			// this image, which nothing printed can spell: a run that carries the
			// consumed definitions is printed, so there the form stays the definition,
			// and every reader of the program defines the combination from it.
			macroEval.evalResolved(cons);
			return macroEval.consumedDefinitions() != null ? cons : macroEval.methodCombinationMarker(cons);
		}
		if (LispNames.DEFMACRO.equals(name) || isExpansionTimeDefinition(cons)) {
			LispCons definition = inside(cons, macroEval);
			macroEval.evalResolved(definition == cons ? asDefmacro(cons) : definition);
			consumed(definition, macroEval);
			return runTimeDefinition(cons, macroEval);
		}
		if (LispMacroExpander.isSetfMacroFunctionForm(cons)) {
			if (cons.toList().size() > 3) {
				return stripDefmacroDefinitions(LispMacroExpander.splitSetfPairs(cons), macroEval);
			}
			LispCons definition = inside(cons, macroEval);
			replayMacroDefinitions(definition, macroEval);
			consumed(definition, macroEval);
			return null;
		}
		// A top-level (let/let* (...) (defmacro ...)) defines a macro CLOSED OVER the
		// bindings -- anaphora's (with-unique-names (s-indicator current-s-indicator)
		// (defmacro symbolic ...)), the shape every let-plus and array-operations form
		// resolves through. Replaying the whole let gives the macro-time definition the
		// same closure, and the binding inits (gensym calls here) run once, at macro
		// time. Gated on the body being macro definitions only -- plus a quoted value,
		// which has no effect at top level -- so an unrelated top-level side effect is
		// never swallowed. A flet/labels around the macros is the same shape over local
		// functions: fiveam's def-special-environment expands to
		// (flet () (defmacro ...) ... 'name).
		if (LispNames.LET.equals(name) || LispNames.LET_STAR.equals(name) || LispNames.FLET.equals(name)
				|| LispNames.LABELS.equals(name)) {
			List<LispVal> parts = cons.toList();
			if (!bodyOnlyDefinesMacros(parts)) {
				return form;
			}
			LispCons definitions = inside(cons, macroEval);
			replayMacroDefinitions(definitions, macroEval);
			List<LispVal> combinations = new ArrayList<>(List.of(new LispSymbol(LispNames.PROGN)));
			addMethodCombinationMarkers(parts, macroEval, combinations);
			if (combinations.size() == 1) {
				consumed(definitions, macroEval);
				return runTimeDefinition(cons, macroEval);
			}
			// (a run that is printed keeps the form, as it keeps a method combination at
			// the top level: every reader defines what it holds from it)
			if (macroEval.consumedDefinitions() != null) {
				return cons;
			}
			LispVal written = runTimeDefinition(cons, macroEval);
			if (written != null) {
				combinations.add(written);
			}
			return properList(combinations);
		}
		if (!LispNames.PROGN.equals(name) && !LispNames.EVAL_WHEN.equals(name)) {
			return form;
		}
		// eval-when keeps its situation list in place; progn has no header member.
		int firstMember = LispNames.EVAL_WHEN.equals(name) ? 2 : 1;
		List<LispVal> parts = cons.toList();
		List<LispVal> kept = new ArrayList<>(parts.subList(0, Math.min(firstMember, parts.size())));
		boolean changed = false;
		for (int i = firstMember; i < parts.size(); i++) {
			LispVal member = stripDefmacroDefinitions(parts.get(i), macroEval);
			changed = changed || member != parts.get(i);
			if (member != null) {
				kept.add(member);
			}
		}
		if (!changed && parts.size() > firstMember) {
			return form;
		}
		return kept.size() > firstMember ? properList(kept) : null;
	}

	/**
	 * A macro's expansion with each {@code locally} in a top-level position as the
	 * {@code progn} it is there (CLHS 3.2.3.1): its members are top-level forms, its
	 * declarations no-ops downstream, as {@code flattenTopLevel} treats one the source
	 * wrote. hu.dwim.def's {@code (def macro ...)} expands to
	 * {@code (locally (declare ...) (defmacro ...))}.
	 */
	private static LispVal topLevelLocallyAsProgn(LispVal form) {
		if (!(form instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			return form;
		}
		String name = head.unqualifiedName();
		boolean locally = LispNames.LOCALLY.equals(name);
		boolean evalWhen = LispNames.EVAL_WHEN.equals(name);
		if (!locally && !evalWhen && !LispNames.PROGN.equals(name)) {
			return form;
		}
		List<LispVal> parts = cons.toList();
		int firstMember = evalWhen ? 2 : 1;
		List<LispVal> members = new ArrayList<>(parts.subList(0, Math.min(firstMember, parts.size())));
		boolean changed = locally;
		if (locally) {
			members.set(0, new LispSymbol(LispNames.PROGN));
		}
		for (int i = firstMember; i < parts.size(); i++) {
			if (locally && isOperator(parts.get(i), LispNames.DECLARE)) {
				continue;
			}
			LispVal member = topLevelLocallyAsProgn(parts.get(i));
			changed = changed || member != parts.get(i);
			members.add(member);
		}
		return changed ? SourceProvenance.inherit(cons, properList(members)) : form;
	}

	// What only rewrites call sites and places here, so it does not exist in the
	// program. nibbles' define-storer expands to (progn (defun ...) (defsetf ...)).
	private static boolean isExpansionTimeDefinition(LispVal form) {
		return isOperator(form, LispNames.DEFINE_COMPILER_MACRO) || isOperator(form, LispNames.DEFINE_MODIFY_MACRO)
				|| isOperator(form, LispNames.DEFINE_METHOD_COMBINATION)
				|| isOperator(form, LispNames.DEFINE_SETF_EXPANDER) || isOperator(form, LispNames.DEFSETF);
	}

	private static boolean isMacroDefinition(LispVal form) {
		return isOperator(form, LispNames.DEFMACRO) || isExpansionTimeDefinition(form)
				|| (LispMacroExpander.isSetfMacroFunctionForm(form) && ((LispCons) form).toList().size() == 3);
	}

	// Whether the body of a let or flet is macro definitions and nothing else that has an
	// effect, a form binding something around nothing else among them: the form is
	// consumed whole, closures and all.
	private static boolean bodyOnlyDefinesMacros(List<LispVal> binderParts) {
		if (binderParts.size() < 3 || !onlyDefinesMacros(binderParts.get(2))) {
			return false;
		}
		for (int i = 3; i < binderParts.size(); i++) {
			if (!onlyDefinesMacros(binderParts.get(i)) && !isOperator(binderParts.get(i), LispNames.QUOTE)) {
				return false;
			}
		}
		return true;
	}

	private static boolean onlyDefinesMacros(LispVal form) {
		return isMacroDefinition(form) || isBinder(form) && form instanceof LispCons binder && binder.isProperList()
				&& bodyOnlyDefinesMacros(binder.toList());
	}

	// The marker of each method combination a let or flet of definitions defines.
	private static void addMethodCombinationMarkers(List<LispVal> binderParts, LispEvaluator macroEval,
			List<LispVal> markers) {
		for (LispVal member : binderParts.subList(2, binderParts.size())) {
			if (isMethodCombinationDefinition(member)) {
				markers.add(macroEval.methodCombinationMarker((LispCons) member));
			}
			else if (isBinder(member)) {
				addMethodCombinationMarkers(((LispCons) member).toList(), macroEval, markers);
			}
		}
	}

	/**
	 * What of a form of macro definitions at top level the program runs: where a form it
	 * evaluates can name one of the macros, the definition of that macro, as one below
	 * the top level ({@link CompiledAheadForms#defineNestedMacro}). One with nothing
	 * around it takes no run, for the compiled {@code eval} holds it as a row -- unless
	 * the program wrote the macro's function before, which comes ahead of a row.
	 * @param form the definitions, consumed
	 * @param macroEval the macro-time evaluator, in the scope the form stands in
	 * @return the walked form, or null where no such form names a macro of it
	 */
	private static @Nullable LispVal runTimeDefinition(LispCons form, LispEvaluator macroEval) {
		CompiledAheadForms ahead = macroEval.compiledAheadForms();
		if (ahead == null) {
			return null;
		}
		if (definesMacro(form) && ahead.binders().isEmpty() && !ahead.writesMacro(form)) {
			ahead.topLevelMacro(asDefmacro(form));
			return null;
		}
		if (isSetfDefinition(form) && ahead.binders().isEmpty()) {
			ahead.definePlace(form, macroEval);
			return null;
		}
		LispCons evaluated = evaluatedDefinitions(form, ahead);
		return evaluated == null ? null : expandAll(evaluated, macroEval);
	}

	// The definitions of a form of nothing else whose macro an evaluated form can name.
	private static @Nullable LispCons evaluatedDefinitions(LispCons form, CompiledAheadForms ahead) {
		if (definesMacro(form)) {
			return ahead.evaluatesRegistered(form) ? form : null;
		}
		if (isSetfDefinition(form)) {
			return ahead.evaluatesPlace(form) ? form : null;
		}
		if (!isBinder(form)) {
			return null;
		}
		List<LispVal> parts = form.toList();
		List<LispVal> kept = new ArrayList<>(parts.subList(0, 2));
		for (LispVal member : parts.subList(2, parts.size())) {
			if (member instanceof LispCons definition
					&& evaluatedDefinitions(definition, ahead) instanceof LispCons evaluated) {
				kept.add(evaluated);
			}
		}
		return kept.size() == 2 ? null : (LispCons) LispCons.rebuiltList(form, kept);
	}

	/**
	 * Rebuilds a let or flet around its bound part, walking the body. At top level a body
	 * of macro definitions stays as it is, because {@link #stripDefmacroDefinitions}
	 * replays the form and the macro-time evaluator expands it as it runs; any other body
	 * is ordinary code, a {@code (setf (macro-function ...))} in it included.
	 */
	private static LispVal rebuildBinder(LispCons cons, List<LispVal> parts, LispVal bound, LispEvaluator macroEval,
			boolean topLevel) {
		if (!topLevel) {
			return rebuildBody(cons, parts, bound, macroEval);
		}
		List<LispVal> expanded = new ArrayList<>(parts);
		for (int i = 2; i < expanded.size(); i++) {
			if (expanded.get(i) instanceof LispCons member) {
				// What expandAll keeps track of: the macro call is where a warning or a
				// failure of its expansion is placed.
				LispCons enclosing = SourceProvenance.enterForm(member);
				try {
					expanded.set(i, expandMacroCall(member, macroEval));
				}
				catch (RuntimeException ex) {
					throw SourceProvenance.noteFailure(member, ex);
				}
				finally {
					SourceProvenance.leaveForm(enclosing);
				}
			}
		}
		if (!bodyOnlyDefinesMacros(expanded)) {
			return rebuildBody(cons, expanded, bound, macroEval);
		}
		expanded.set(1, bound);
		return LispCons.rebuiltList(cons, expanded);
	}

	/**
	 * {@link #expandTopLevelMembers} of the body of a {@code symbol-macrolet}, which is
	 * in the scope of a definition there.
	 */
	private static LispVal expandTopLevelBody(LispCons binder, List<LispVal> parts, LispEvaluator macroEval) {
		CompiledAheadForms ahead = Objects.requireNonNull(macroEval.compiledAheadForms());
		ahead.enterBinder(binder);
		try {
			return expandTopLevelMembers(binder, parts, 2, macroEval, true);
		}
		finally {
			ahead.leaveBinder();
		}
	}

	/**
	 * {@link #rebuild} of a binding form around its body: what the form binds is in the
	 * scope of a definition the walk registers there.
	 */
	private static LispVal rebuildBody(LispCons binder, List<LispVal> parts, LispVal bound, LispEvaluator macroEval) {
		CompiledAheadForms ahead = macroEval.compiledAheadForms();
		if (ahead == null || !isBinder(binder)) {
			return rebuild(binder, parts, 2, macroEval, bound);
		}
		ahead.enterBinder(binder);
		try {
			return rebuild(binder, parts, 2, macroEval, bound);
		}
		finally {
			ahead.leaveBinder();
		}
	}

	/**
	 * Replays a form that defines macros into the macro-time evaluator. A failure fails
	 * the compile, naming the form: unlike the replay of a registry-building call, which
	 * is skipped with a warning, the form is dropped and no run of the program can make
	 * up for it, so every call site of its macro would compile to an undefined function.
	 */
	private static void replayMacroDefinitions(LispCons form, LispEvaluator macroEval) {
		try {
			macroEval.evalResolved(form);
		}
		catch (LispEvalException ex) {
			throw new LispEvalException("cannot evaluate at compile time: " + form.print() + ": " + ex.getMessage());
		}
	}

	/**
	 * The removal half of {@link #harvestSymbolMacros}, recursing through
	 * progn/eval-when.
	 */
	@Nullable private static LispVal stripSymbolMacroDefinitions(LispVal form, java.util.Map<String, LispVal> into,
			LispEvaluator macroEval) {
		if (!(form instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol head)) {
			return form;
		}
		String name = head.unqualifiedName();
		if (LispNames.DEFINE_SYMBOL_MACRO.equals(name)) {
			LispSymbol defined = LispMacroExpander.defineSymbolMacroName(cons);
			into.put(defined.name(), cons.toList().get(2));
			macroEval.evalResolved(cons);
			consumed(cons, macroEval);
			if (macroEval.compiledAheadForms() instanceof CompiledAheadForms ahead) {
				ahead.definePlace(cons, macroEval);
			}
			return null;
		}
		if (!LispNames.PROGN.equals(name) && !LispNames.EVAL_WHEN.equals(name)) {
			return form;
		}
		// eval-when keeps its situation list in place; progn has no header member.
		int firstMember = LispNames.EVAL_WHEN.equals(name) ? 2 : 1;
		List<LispVal> parts = cons.toList();
		List<LispVal> kept = new ArrayList<>(parts.subList(0, Math.min(firstMember, parts.size())));
		boolean changed = false;
		for (int i = firstMember; i < parts.size(); i++) {
			LispVal member = stripSymbolMacroDefinitions(parts.get(i), into, macroEval);
			changed = changed || member != parts.get(i);
			if (member != null) {
				kept.add(member);
			}
		}
		return changed ? properList(kept) : form;
	}

	/**
	 * A form in which every {@code define-symbol-macro} that says again what its name is
	 * known to stand for is the name it answers.
	 */
	private static LispVal withoutRepeatedSymbolMacros(LispVal form, java.util.Map<String, LispVal> known) {
		return CallSiteWalk.walk(form, (call, head) -> {
			if (LispNames.MACROLET.equals(head.unqualifiedName())) {
				return call;
			}
			if (!LispNames.DEFINE_SYMBOL_MACRO.equals(head.unqualifiedName())) {
				return null;
			}
			LispSymbol defined = LispMacroExpander.defineSymbolMacroName(call);
			LispVal expansion = known.get(defined.name());
			return expansion != null && expansion.print().equals(call.toList().get(2).print())
					? properList(List.of(new LispSymbol(LispNames.QUOTE), defined)) : call;
		});
	}

	/**
	 * Whether a {@code define-symbol-macro} form survives anywhere the compilers would
	 * reach: as code, which quoted data, a variable of that name ahead of a lambda list
	 * or a binding, and the definition bodies that never run ({@code defmacro}/
	 * {@code macrolet} templates) are none of.
	 */
	private static boolean nestedDefineSymbolMacro(@Nullable LispVal form) {
		if (form == null || !usesDefineSymbolMacro(form)) {
			return false;
		}
		boolean[] nested = { false };
		CallSiteWalk.walk(form, (call, head) -> {
			String name = head.unqualifiedName();
			nested[0] = nested[0] || LispNames.DEFINE_SYMBOL_MACRO.equals(name);
			return nested[0] || LispNames.MACROLET.equals(name) ? call : null;
		});
		return nested[0];
	}

	/** Whether the form mentions {@code define-symbol-macro} anywhere. */
	private static boolean usesDefineSymbolMacro(LispVal form) {
		while (true) {
			switch (form) {
				case LispSymbol sym -> {
					return LispNames.DEFINE_SYMBOL_MACRO.equals(sym.unqualifiedName());
				}
				case LispCons cons -> {
					if (usesDefineSymbolMacro(cons.car())) {
						return true;
					}
					form = cons.cdr();
				}
				default -> {
					return false;
				}
			}
		}
	}

	// A (setf (macro-function ...) ...) anywhere: what closes over one at top level is
	// consumed by this pass, and its value form walks with the code around it elsewhere.
	private static boolean writesMacroFunction(LispVal form) {
		while (form instanceof LispCons cons) {
			if (LispMacroExpander.isSetfMacroFunctionForm(cons) || writesMacroFunction(cons.car())) {
				return true;
			}
			form = cons.cdr();
		}
		return false;
	}

	// A definition this pass registers wherever it stands: a defsetf, a
	// define-setf-expander, a macro's. An argument of a macro not expanded yet may be a
	// binding headed by a variable of that name, so one that names no place, or says
	// nothing of it, is left for the walk to report.
	private static boolean isNestedDefinition(LispVal form) {
		return definesMacro(form) || isSetfDefinition(form) && ((LispCons) form).cdr() instanceof LispCons place
				&& place.car() instanceof LispSymbol && place.cdr() instanceof LispCons;
	}

	private static boolean definesMacro(LispVal form) {
		return isOperator(form, LispNames.DEFMACRO) || isOperator(form, LispNames.DEFINE_MODIFY_MACRO);
	}

	/**
	 * A definition as the {@code defmacro} it is: what a {@code define-modify-macro}
	 * expands to, where the form stands, and any other form itself.
	 */
	static LispCons asDefmacro(LispCons definition) {
		return isOperator(definition, LispNames.DEFINE_MODIFY_MACRO)
				? (LispCons) SourceProvenance.inherit(definition, LispMacroExpander.expandDefineModifyMacro(definition))
				: definition;
	}

	private static boolean isSetfDefinition(LispVal form) {
		return isOperator(form, LispNames.DEFSETF) || isOperator(form, LispNames.DEFINE_SETF_EXPANDER);
	}

	private static boolean isMethodCombinationDefinition(LispVal form) {
		return isOperator(form, LispNames.DEFINE_METHOD_COMBINATION);
	}

	private static boolean usesNestedDefinition(LispVal form) {
		return holdsBelowTopLevel(form, inner -> definesMacro(inner) || isSetfDefinition(inner));
	}

	private static boolean usesNestedMethodCombination(LispVal form) {
		return holdsBelowTopLevel(form, UserMacroExpander::isMethodCombinationDefinition);
	}

	// Whether such a definition stands below the top level of the form, as code: a lambda
	// list or a binding headed by a variable named like the definer is none.
	private static boolean holdsBelowTopLevel(LispVal form, Predicate<LispVal> definition) {
		return spelledBelowTopLevel(form, definition)
				&& CallSiteWalk.anyCall(form, (call, head) -> call != form && definition.test(call));
	}

	private static boolean spelledBelowTopLevel(LispVal form, Predicate<LispVal> definition) {
		for (LispVal node = form; node instanceof LispCons cell; node = cell.cdr()) {
			if (cell.car() instanceof LispCons inner
					&& (definition.test(inner) || spelledBelowTopLevel(inner, definition))) {
				return true;
			}
		}
		return false;
	}

	// Registers each nested definition at macro time and answers the macros among them;
	// the walk answers its name where it stands as code (expandAll).
	private static Set<String> registerNestedDefinitions(LispVal form, LispEvaluator macroEval) {
		Set<String> macros = new java.util.HashSet<>();
		registerNestedDefinitions(form, macroEval, UserMacroExpander::isNestedDefinition, definition -> {
			if (definesMacro(definition) && definition.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name) {
				macros.add(name.name());
			}
		});
		return macros;
	}

	/**
	 * Registers each definition below the top level of {@code form} at macro time, as a
	 * top-level one is. A {@code define-method-combination}, asked for once the form is
	 * expanded, is replaced with the quoted name it answers. Any other stays, for the
	 * walk to answer its name where it stands as code ({@link #expandAll}): a macro of
	 * the program it is an argument of may read it as data, or expand around it into a
	 * top-level {@code let} that closes over it, whose replay registers it again with the
	 * binding. Each is replayed inside what its expander sees: the {@code let}s around
	 * it, each binding whose init is a constant kept, so the expander reads what a
	 * lexical the definition closes over holds at the start -- a binding the program
	 * changes later, or computes, is not replayed --, the symbol macros, the local macros
	 * and the local functions, one of which that needs the running program fails the call
	 * of the macro. A definition the replay refuses stays the compilers'.
	 * @param form the form
	 * @param macroEval the macro-time evaluator
	 * @param isDefinition the definitions to register
	 * @param taken takes each definition registered
	 * @return the rewritten form, or {@code form} itself
	 */
	private static LispVal registerNestedDefinitions(LispVal form, LispEvaluator macroEval,
			Predicate<LispVal> isDefinition, Consumer<LispCons> taken) {
		return CallSiteWalk.walk(form, new NestedDefinitions(form, List.of(), null, macroEval, isDefinition, taken));
	}

	/**
	 * Registers the definitions it meets as code.
	 *
	 * @param top the form walked, no nested definition itself
	 * @param binders the binding forms around what is walked, outermost first
	 * @param opening the form being taken apart, where it binds functions: around its
	 * body, and the functions of a {@code labels}
	 * @param macroEval the macro-time evaluator
	 * @param isDefinition the definitions to register
	 * @param taken takes each definition registered
	 */
	private record NestedDefinitions(LispVal top, List<LispCons> binders, @Nullable LispCons opening,
			LispEvaluator macroEval, Predicate<LispVal> isDefinition,
			Consumer<LispCons> taken) implements CallSiteWalk.Rewriter {

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			if (form != this.top && this.isDefinition.test(form) && form.cdr() instanceof LispCons nameCell) {
				return registered(form, nameCell.car());
			}
			return !isBinder(form) && CallSiteWalk.boundVariables(form).isEmpty() ? null
					: CallSiteWalk.parts(form, bindsFunctions(form) ? in(this.binders, form) : in(with(form), null));
		}

		@Override
		public CallSiteWalk.Rewriter binding(List<LispVal> names) {
			return this.opening == null ? this : in(with(this.opening), null);
		}

		@Override
		public CallSiteWalk.Rewriter localFunction(String definer, LispCons definition) {
			return in(with(asLambda(definition)), null);
		}

		private NestedDefinitions in(List<LispCons> binders, @Nullable LispCons opening) {
			return new NestedDefinitions(this.top, binders, opening, this.macroEval, this.isDefinition, this.taken);
		}

		private List<LispCons> with(LispCons binder) {
			List<LispCons> inner = new ArrayList<>(this.binders);
			inner.add(binder);
			return inner;
		}

		@Override
		public LispVal rebuilt(LispCons original, LispVal rebuilt) {
			return SourceProvenance.inherit(original, rebuilt);
		}

		private LispVal registered(LispCons definition, LispVal name) {
			if (malformedDefinition(definition) != null) {
				// Left for the walk, which answers the signal of its condition.
				return definition;
			}
			LispCons replay = inside(this.binders, definition, this.macroEval);
			try {
				this.macroEval.evalResolved(replay);
			}
			catch (RuntimeException ex) {
				if (!definesMacro(definition)) {
					throw ex;
				}
				// Left to the compilers, as before.
				return definition;
			}
			this.taken.accept(definition);
			if (isMethodCombinationDefinition(definition)) {
				return properList(List.of(ReaderSymbols.QUOTE, name));
			}
			consumed(replay, this.macroEval);
			return definition;
		}

	}

	// A form a definition is replayed inside.
	private static boolean isBinder(LispVal form) {
		return isOperator(form, LispNames.LET) || isOperator(form, LispNames.LET_STAR)
				|| isOperator(form, LispNames.SYMBOL_MACROLET) || bindsFunctions(form);
	}

	// The function a flet or a labels defines, as a form binding its parameters.
	static LispCons asLambda(LispCons definition) {
		return new LispCons(new LispSymbol(LispNames.LAMBDA), definition.cdr());
	}

	private static boolean bindsFunctions(LispVal form) {
		return isOperator(form, LispNames.FLET) || isOperator(form, LispNames.LABELS)
				|| isOperator(form, LispNames.MACROLET);
	}

	/**
	 * A definition inside what its expander sees of the binding forms the walk is in.
	 * @param definition the definition, or a {@code let} or {@code flet} of definitions
	 * @param macroEval the macro-time evaluator
	 * @return the form to evaluate, the definition itself with nothing around it
	 */
	static LispCons inside(LispCons definition, LispEvaluator macroEval) {
		CompiledAheadForms ahead = macroEval.compiledAheadForms();
		return ahead == null ? definition : inside(ahead.binders(), definition, macroEval);
	}

	/**
	 * A definition inside what its expander sees of the binding forms around it (CLHS
	 * {@code defmacro}): the symbol macros, the local macros, the local functions and, of
	 * a {@code let}, each binding whose init is a constant and whose variable the body
	 * never assigns. A name bound to anything else, by a {@code let} or any other form,
	 * hides those further out, so an expander reading it fails rather than takes one of
	 * them.
	 * @param binders the binding forms, outermost first
	 * @param definition the definition
	 * @param macroEval the macro-time evaluator, which expands what the body calls
	 * @return the form to evaluate, the definition itself with nothing around it
	 */
	private static LispCons inside(List<LispCons> binders, LispCons definition, LispEvaluator macroEval) {
		Set<String> hidden = new java.util.HashSet<>();
		LispCons form = definition;
		for (LispCons binder : binders.reversed()) {
			if (!isBinder(binder)) {
				hidden.addAll(CallSiteWalk.boundVariables(binder));
				continue;
			}
			if (!(binder.cdr() instanceof LispCons bindings)) {
				continue;
			}
			LispVal head = binder.car();
			LispVal bound = bindings.car();
			if (!bindsFunctions(binder)) {
				boolean symbolMacros = isOperator(binder, LispNames.SYMBOL_MACROLET);
				Set<String> dropped = new java.util.HashSet<>(hidden);
				if (!symbolMacros) {
					head = new LispSymbol(LispNames.LET_STAR);
					if (bindsConstant(bound)) {
						assignedNames(
								LispMacroExpander.substituteSymbolMacrolets(
										new LispCons(new LispSymbol(LispNames.PROGN), bindings.cdr())),
								macroEval, dropped);
					}
				}
				List<LispVal> kept = new ArrayList<>();
				for (LispVal node = bound; node instanceof LispCons cell; node = cell.cdr()) {
					if (!dropped.contains(bindingName(cell.car())) && (symbolMacros || isConstantBinding(cell.car()))) {
						kept.add(cell.car());
					}
					else {
						hidden.add(bindingName(cell.car()));
					}
				}
				if (kept.isEmpty()) {
					continue;
				}
				bound = properList(kept);
			}
			form = (LispCons) properList(List.of(head, bound, form));
		}
		return form;
	}

	private static boolean bindsConstant(LispVal bindings) {
		for (LispVal node = bindings; node instanceof LispCons cell; node = cell.cdr()) {
			if (isConstantBinding(cell.car())) {
				return true;
			}
		}
		return false;
	}

	// Whether the init of a let's binding is a constant: a self-evaluating atom, a quoted
	// datum, or none.
	private static boolean isConstantBinding(LispVal binding) {
		return binding instanceof LispSymbol || binding instanceof LispCons pair && pair.car() instanceof LispSymbol
				&& (!(pair.cdr() instanceof LispCons init) || isConstantInit(init.car()));
	}

	// Every variable an assignment form of the form stores into, scope-blind. A macro
	// call is read by its expansion. What is quoted, a macro's template among it, assigns
	// nothing, but a macrolet's macros are not the walk's yet: every name their
	// definitions hold counts.
	private static void assignedNames(LispVal form, LispEvaluator macroEval, Set<String> out) {
		if (!(form instanceof LispCons cons)) {
			return;
		}
		if (cons.car() instanceof LispSymbol head) {
			if (LispNames.isQuote(head.name())) {
				return;
			}
			if (cons.isProperList() && isMacroInWalk(head.name(), macroEval)) {
				assignedNames(expansionToRead(cons, macroEval), macroEval, out);
				return;
			}
			if (isOperator(cons, LispNames.MACROLET) && cons.cdr() instanceof LispCons definitions) {
				symbolNames(definitions.car(), out);
			}
			if (cons.isProperList() && AssignedVariables.writes(head.name(), false)) {
				AssignedVariables.places(head.name(), cons.toList())
					.forEach(place -> AssignedVariables.collectPlace(place, out));
			}
		}
		for (LispVal node = cons; node instanceof LispCons cell; node = cell.cdr()) {
			assignedNames(cell.car(), macroEval, out);
		}
	}

	// The expansion of a call the walk has yet to come to, which is where a failure is
	// reported: here the arguments stand for an expansion that fails.
	private static LispVal expansionToRead(LispCons call, LispEvaluator macroEval) {
		try {
			return expandUserMacro(call, macroEval);
		}
		catch (RuntimeException ex) {
			return call.cdr();
		}
	}

	private static void symbolNames(LispVal form, Set<String> out) {
		for (LispVal node = form; node instanceof LispCons cell; node = cell.cdr()) {
			if (cell.car() instanceof LispSymbol symbol) {
				out.add(symbol.name());
			}
			else {
				symbolNames(cell.car(), out);
			}
		}
	}

	private static boolean isConstantInit(LispVal init) {
		if (init instanceof LispCons quoted) {
			return quoted.car() instanceof LispSymbol head && LispNames.isQuote(head.name());
		}
		return !(init instanceof LispSymbol sym) || sym.isKeyword();
	}

	private static boolean usesMacrolet(LispVal form) {
		while (form instanceof LispCons cons) {
			if (isOperator(cons, LispNames.MACROLET)) {
				return true;
			}
			if (usesMacrolet(cons.car())) {
				return true;
			}
			form = cons.cdr();
		}
		return false;
	}

	// A symbol-macrolet anywhere but in quoted data: what emitted leaves none of.
	private static boolean usesSymbolMacrolet(LispVal form) {
		while (form instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol head) {
				if (LispNames.isQuote(head)) {
					return false;
				}
				if (isOperator(cons, LispNames.SYMBOL_MACROLET)) {
					return true;
				}
			}
			else if (usesSymbolMacrolet(cons.car())) {
				return true;
			}
			form = cons.cdr();
		}
		return false;
	}

	// A with-slots or a with-accessors of a name that may be a constant's or a special
	// variable's, which the walk refuses (refusedSymbolMacro).
	private static boolean bindsSlotToGlobal(List<LispVal> flat) {
		Set<String> names = new java.util.HashSet<>();
		for (LispVal form : flat) {
			if (bindsSlotToGlobal(form, names)) {
				return true;
			}
		}
		return !names.isEmpty() && (!Collections.disjoint(names, SpecialVarCollector.collect(flat))
				|| !Collections.disjoint(names, SpecialVarCollector.collectConstants(flat)));
	}

	// Whether one is a global variable's by its spelling; the others go to names.
	private static boolean bindsSlotToGlobal(LispVal form, Set<String> names) {
		for (; form instanceof LispCons cons; form = cons.cdr()) {
			if (isOperator(cons, LispNames.QUOTE)) {
				return false;
			}
			if ((isOperator(cons, LispNames.WITH_SLOTS) || isOperator(cons, LispNames.WITH_ACCESSORS))
					&& cons.cdr() instanceof LispCons rest) {
				for (LispVal tail = rest.car(); tail instanceof LispCons cell; tail = cell.cdr()) {
					LispVal name = cell.car() instanceof LispCons binding ? binding.car() : cell.car();
					if (!(name instanceof LispSymbol symbol) || symbol.isKeyword()
							|| ClConstants.isSpelling(symbol.name()) || symbol.unqualifiedName().startsWith("*")) {
						return true;
					}
					names.add(symbol.name());
				}
			}
			if (bindsSlotToGlobal(cons.car(), names)) {
				return true;
			}
		}
		return false;
	}

	// A handler-case whose :no-error lambda list the walk rewrites
	// (LispMacroExpander.expandNoErrorLambdaList).
	private static boolean usesNoErrorLambdaList(LispVal form) {
		while (form instanceof LispCons cons) {
			if (isOperator(cons, LispNames.HANDLER_CASE) && LispMacroExpander.expandNoErrorLambdaList(cons) != null) {
				return true;
			}
			if (usesNoErrorLambdaList(cons.car())) {
				return true;
			}
			form = cons.cdr();
		}
		return false;
	}

	/**
	 * Recursively expands every user macro call in the form. The walk is aware of the
	 * special-form shapes whose subforms are not expressions (binding lists, parameter
	 * lists, case keys), so a macro name reused there is left alone.
	 */
	static LispVal expandAll(LispVal form, LispEvaluator macroEval) {
		return expandAll(form, macroEval, false);
	}

	private static LispVal expandAll(LispVal form, LispEvaluator macroEval, boolean topLevel) {
		// The innermost located form the walk is in: a warning a macro signals while it
		// expands is placed -- and judged for --warnings-as-errors -- there, the macro
		// call itself when it was read, the located form around it when a macro built it.
		LispCons enclosing = form instanceof LispCons cons ? SourceProvenance.enterForm(cons) : null;
		try {
			return expandAllLocated(form, macroEval, topLevel);
		}
		catch (RuntimeException ex) {
			// A macro body that signals, or a malformed call the expansion casts and
			// fails on, has no position of its own: the exception comes from the
			// macro-time evaluator, whose forms were built by the macro. The innermost
			// frame here that IS a read cons names the call site.
			throw SourceProvenance.noteFailure(form, ex);
		}
		finally {
			if (form instanceof LispCons) {
				SourceProvenance.leaveForm(enclosing);
			}
		}
	}

	/**
	 * {@link #expandAll} for a top-level form of the program being compiled: a warning
	 * that reaches its report while the form's macros expand -- no handler muffled it --
	 * is a compile-time warning at the enclosing located form rather than a line on
	 * {@code *error-output*}, so {@code --warnings-as-errors} counts it by the rule every
	 * compiler warning follows (the program's own source counts, a library's does not). A
	 * {@code style-warning} is reported there too and never counts, as in SBCL's
	 * {@code compile-file}.
	 */
	private static LispVal expandCompiling(LispVal form, LispEvaluator macroEval) {
		return macroEval.reportingWarningsTo(UserMacroExpander::reportMacroTimeWarning,
				() -> expandAll(form, macroEval, true));
	}

	private static void reportMacroTimeWarning(String text, boolean styleWarning) {
		if (styleWarning) {
			CompileWarnings.styleWarning(null, text);
		}
		else {
			CompileWarnings.warn(null, text);
		}
	}

	private static LispVal expandAllLocated(LispVal form, LispEvaluator macroEval, boolean topLevel) {
		form = constantHeadedMacroCall(form, macroEval);
		// Expand head-position user macros repeatedly; the expansion may itself be a
		// macro call (or an atom, which needs no further walking).
		while (form instanceof LispCons cons && cons.car() instanceof LispSymbol sym
				&& isMacroInWalk(sym.name(), macroEval)) {
			form = expandUserMacro(cons, macroEval);
		}
		// What a walker emitted for a natively-run CL macro (macroexpand-1's answer)
		// becomes the native form again before any pass looks for the native head.
		form = foldNativeExpansion(form);
		// Then the operator's compiler macro, at most ONCE: the standard shape rewrites a
		// call into a call of the SAME function with a better argument (cl-ppcre's
		// literal regex becomes a load-time-value scanner), so re-applying would either
		// spin or depend on the macro declining the second time. Declining is signalled
		// by returning the form itself; a user macro of the same name has already won
		// above, as CL requires.
		if (form instanceof LispCons call && call.car() instanceof LispSymbol op && call.isProperList()
				&& macroEval.hasCompilerMacro(op.name()) && !macroEval.shadowedMacros().contains(op.name())) {
			LispVal expansion = macroEval.expandCompilerMacro(call);
			if (expansion != form) {
				form = SourceProvenance.inherit(call, expansion);
				while (form instanceof LispCons cons && cons.car() instanceof LispSymbol sym
						&& isMacroInWalk(sym.name(), macroEval)) {
					form = expandUserMacro(cons, macroEval);
				}
			}
		}
		if (!(form instanceof LispCons cons)) {
			return form;
		}
		PlaceStores stores = macroEval.placeStores();
		int left = stores.count();
		LispVal walked;
		CompiledAheadForms ahead = macroEval.compiledAheadForms();
		if (ahead == null || CallSiteWalk.boundVariables(cons).isEmpty()) {
			walked = expandSubforms(cons, macroEval, topLevel);
		}
		else {
			ahead.enterBinder(cons);
			try {
				walked = expandSubforms(cons, macroEval, topLevel);
			}
			finally {
				ahead.leaveBinder();
			}
		}
		if (walked != cons && holdsTags(cons)) {
			walked = withStatementsKept(cons, walked);
		}
		// A store left beside a place is no rewrite of the text around it.
		return stores.count() == left ? walked : SourceProvenance.inherit(cons, walked);
	}

	/** Whether the body of the form is a {@code tagbody}'s. */
	private static boolean holdsTags(LispCons form) {
		return form.car() instanceof LispSymbol operator && switch (operator.name()) {
			case LispNames.TAGBODY, LispNames.PROG, LispNames.PROG_STAR, LispNames.DO, LispNames.DO_STAR,
					LispNames.DOLIST, LispNames.DOTIMES, LispNames.DO_SYMBOLS, LispNames.DO_EXTERNAL_SYMBOLS,
					LispNames.DO_ALL_SYMBOLS ->
				true;
			default -> false;
		};
	}

	/**
	 * The walked form with each statement still one. Which elements of a {@code tagbody}
	 * are tags is read off the form as written (CLHS tagbody): an atom a macro answered
	 * in the place of its call is evaluated, and no tag of its name.
	 * @param form the form as written, whose body holds tags
	 * @param walked what its walk made of it
	 * @return the walked form
	 */
	private static LispVal withStatementsKept(LispCons form, LispVal walked) {
		if (!(walked instanceof LispCons cons) || cons.properLength() != form.properLength()) {
			return walked;
		}
		List<LispVal> written = form.toList();
		List<LispVal> parts = cons.toList();
		List<LispVal> kept = new ArrayList<>(parts);
		for (int i = 1; i < parts.size(); i++) {
			if (written.get(i) instanceof LispCons
					&& (parts.get(i) instanceof LispSymbol || parts.get(i) instanceof LispInteger)) {
				kept.set(i, properList(List.of(new LispSymbol(LispNames.PROGN), parts.get(i))));
			}
		}
		return kept.equals(parts) ? walked : LispCons.rebuiltList(cons, kept);
	}

	/**
	 * The signal a macro or special form with arguments it does not take is replaced by,
	 * so the program compiles and the form signals where it runs
	 * ({@link MacroCallShapes}), or null for any other form. A {@code function} and a
	 * {@code (setf name)} are left to the compilers: the walk meets the type specifier
	 * and the function name spelled as they are too. The lambda expression a
	 * {@code function} names or a call is headed by is the whole form's.
	 */
	private static @Nullable LispVal malformedForm(LispCons form) {
		LispCons judged = form;
		if (isOperator(form, LispNames.FUNCTION)) {
			if (!(form.cdr() instanceof LispCons named && isOperator(named.car(), LispNames.LAMBDA))) {
				return null;
			}
			judged = (LispCons) named.car();
		}
		else if (isOperator(form.car(), LispNames.LAMBDA)) {
			judged = (LispCons) form.car();
		}
		if (isOperator(judged, LispNames.SETF) && judged.properLength() == 2) {
			return null;
		}
		MacroCallShapes.Problem problem = MacroCallShapes.malformed(judged);
		return problem == null ? null : problemForm(form, problem);
	}

	/**
	 * {@link #malformedForm} of a definition this pass evaluates or folds, or null for
	 * any other form.
	 */
	private static @Nullable LispVal malformedDefinition(LispVal form) {
		return form instanceof LispCons definition && definition.isProperList() && (isOperator(form, LispNames.DEFMACRO)
				|| isOperator(form, LispNames.DEFTYPE) || isExpansionTimeDefinition(form)) ? malformedForm(definition)
						: null;
	}

	/**
	 * The signal of a malformed form's condition, which the compile paths warn about.
	 * @param form the form, whose position the signal inherits
	 * @param problem what is wrong with it
	 * @return the signalling form
	 */
	private static LispVal problemForm(LispCons form, MacroCallShapes.Problem problem) {
		if (ClosRegistry.PROGRAM_ERROR_CLASS_NAME.equals(problem.className())) {
			return LispMacroExpander.programErrorForm(form, problem.text());
		}
		LispVal signal = problem.datum() instanceof LispVal datum
				? properList(List.of(new LispSymbol(LispNames.OPERAND_TYPE_ERROR_INTERNAL),
						properList(List.of(ReaderSymbols.QUOTE, datum)), LispNil.INSTANCE,
						properList(List.of(ReaderSymbols.QUOTE,
								new LispSymbol(Objects.requireNonNull(problem.expected()))))))
				: properList(
						List.of(new LispSymbol(LispNames.ERROR), new LispString("~A"), new LispString(problem.text())));
		return SourceProvenance.inherit(form, properList(List.of(new LispSymbol(LispNames.COMPILE_WARNING_INTERNAL),
				new LispString(problem.text() + "; compiled as a call-time error"), signal)));
	}

	/**
	 * Whether a list of the form outside its quoted data is one {@link #malformedForm}
	 * answers.
	 */
	private static boolean holdsMalformedForm(LispVal form) {
		if (!(form instanceof LispCons list) || isOperator(form, LispNames.QUOTE)) {
			return false;
		}
		if (malformedForm(list) != null) {
			return true;
		}
		LispVal cursor = list;
		while (cursor instanceof LispCons cell) {
			if (holdsMalformedForm(cell.car())) {
				return true;
			}
			cursor = cell.cdr();
		}
		return false;
	}

	/**
	 * The definition of an expander ({@link ExpanderDefinition}) with its code walked:
	 * the local macros around the definition are in its scope.
	 * @return the definition, or null for any other form
	 */
	private static @Nullable LispCons walkedDefinition(LispCons form, LispEvaluator macroEval) {
		ExpanderDefinition definition = ExpanderDefinition.of(form);
		if (definition != null && definesMacro(form)) {
			definition = ExpanderDefinition.of(asDefmacro(form));
		}
		if (definition == null) {
			return null;
		}
		java.util.Map<String, LispVal> scope = macroEval.symbolMacroScope();
		macroEval.symbolMacroScope(LispMacroExpander.symbolMacrosWithoutAll(scope, definition.variables()));
		try {
			return definition.mapCode(code -> expandAll(code, macroEval));
		}
		finally {
			macroEval.symbolMacroScope(scope);
		}
	}

	/**
	 * Defines at macro time the type of a {@code deftype} the walk meets, one a macro
	 * wrote or one below the top level, inside what its expander sees of the scopes
	 * around it ({@link #inside}). The form stays where it stands, a no-op to the
	 * compilers, which take a type the form does not tell from what
	 * {@link Session#finish} appends. One whose body needs the running program names no
	 * type there.
	 */
	private static void defineType(LispCons definition, LispEvaluator macroEval) {
		try {
			macroEval.evalResolved(inside(definition, macroEval));
			if (((LispCons) definition.cdr()).car() instanceof LispSymbol name) {
				macroEval.findDeftype(name.name());
			}
		}
		catch (RuntimeException ex) {
			// Left to the compilers, as a macro definition is.
		}
	}

	/**
	 * The form a call of {@code macroexpand} or {@code macroexpand-1} the walk answers
	 * expands: a literal one, but a symbol read through a computed environment.
	 * @param form a form
	 * @return the literal, or null for any other form
	 */
	static @Nullable LispVal expandedLiteral(LispVal form) {
		if (!isOperator(form, LispNames.MACROEXPAND) && !isOperator(form, LispNames.MACROEXPAND_1)
				|| !((LispCons) form).isProperList()) {
			return null;
		}
		List<LispVal> parts = ((LispCons) form).toList();
		return (parts.size() == 2 || parts.size() == 3) && parts.get(1) instanceof LispCons quoted
				&& quoted.car() instanceof LispSymbol qs && LispNames.QUOTE.equals(qs.name())
				&& quoted.cdr() instanceof LispCons datum
				&& !(datum.car() instanceof LispSymbol && parts.size() == 3 && !(parts.get(2) instanceof LispNil))
						? datum.car() : null;
	}

	/**
	 * What a call {@link #expandedLiteral} has the form of answers.
	 * @param call the call
	 * @param literal the form it expands
	 * @param macroEval the macro-time evaluator
	 * @return the expansion, the literal itself where it is no macro call
	 */
	static LispVal expansionOfLiteral(LispCons call, LispVal literal, LispEvaluator macroEval) {
		return isOperator(call, LispNames.MACROEXPAND) ? macroEval.macroexpand(literal)
				: macroEval.macroexpand1(literal);
	}

	/** Walks what a form holds that is no macro call. */
	private static LispVal expandSubforms(LispCons cons, LispEvaluator macroEval, boolean topLevel) {
		if (cons.car() instanceof LispSymbol sym) {
			CompiledAheadForms ahead = macroEval.compiledAheadForms();
			LispVal malformedDefinition = topLevel ? null : malformedDefinition(cons);
			if (malformedDefinition != null) {
				return malformedDefinition;
			}
			if (!topLevel && (ahead == null || definesMacro(cons))) {
				// The walk has the macro, and the form answers its name. In what the
				// interpreter walks to run it, the definition stands and runs.
				LispVal defined = ahead != null ? ahead.defineNestedMacro(cons, macroEval)
						: walkedDefinition(cons, macroEval);
				if (defined != null) {
					return defined;
				}
			}
			if (!topLevel && ahead != null && isSetfDefinition(cons) && cons.cdr() instanceof LispCons nameCell) {
				// A setf expander's answers it too; a macro may have built one here.
				if (!(nameCell.car() instanceof LispSymbol name) || !macroEval.hasSetfExpander(name.name())) {
					LispCons definition = inside(cons, macroEval);
					macroEval.evalResolved(definition);
					consumed(definition, macroEval);
				}
				return nameCell.car() instanceof LispSymbol name ? ahead.defineNestedPlace(cons, name, macroEval)
						: SourceProvenance.inherit(cons, properList(List.of(ReaderSymbols.QUOTE, nameCell.car())));
			}
			if (LispNames.isQuote(sym.name()) || LispNames.DEFMACRO.equals(sym.name())
					|| LispNames.DECLARE.equals(sym.name()) || LispNames.DECLAIM.equals(sym.name())
					|| isExpansionTimeDefinition(cons)) {
				// A declaration's type specifier is no call, whatever macro shares its
				// name
				// (serapeum's ->).
				return cons;
			}
			if (!cons.isProperList()) {
				// An improper list is never a call form; the legitimate appearances
				// are data patterns (a loop destructuring pattern like
				// (value . remaining)) whose elements are plain variables.
				return cons;
			}
			LispVal malformed = malformedForm(cons);
			if (malformed != null) {
				return malformed;
			}
			if (ahead != null && !ahead.inSite() && LispNames.DEFTYPE.equals(sym.name())) {
				defineType(cons, macroEval);
			}
			macroEval.markNotinlineCalls(cons);
			List<LispVal> parts = cons.toList();
			if (LispNames.FUNCTION.equals(sym.name()) && parts.size() == 2 && parts.get(1) instanceof LispCons
					&& !isOperator(parts.get(1), LispNames.LAMBDA)) {
				// A (setf name), or what names no function: no form.
				return cons;
			}
			// A literal form handed to eval or compile that the compiled eval cannot run
			// is compiled with the program (CompiledAheadForms).
			if (ahead != null && (LispNames.EVAL.equals(sym.name()) || LispNames.COMPILE.equals(sym.name()))) {
				LispVal compiled = ahead.rewrite(cons, parts, macroEval);
				if (compiled != null) {
					return compiled;
				}
			}
			if (!macroEval.symbolMacroScope().isEmpty()) {
				LispVal scoped = expandBinderOfSymbolMacroName(cons, parts, sym.name(), macroEval);
				if (scoped != null) {
					return scoped;
				}
			}
			int members = topLevel ? topLevelMembersFrom(sym) : -1;
			if (members >= 0) {
				return expandTopLevelMembers(cons, parts, members, macroEval, true);
			}
			switch (sym.name()) {
				case LispNames.LET, LispNames.LET_STAR:
					return rebuildBinder(cons, parts, expandBindings(parts.get(1), macroEval), macroEval, topLevel);
				case LispNames.FLET, LispNames.LABELS: {
					// (flet ((name lambda-list body...)...) body...): the definition
					// names and lambda lists stay, definition bodies and the body are
					// expressions.
					if (parts.size() < 2) {
						return cons; // malformed; the expansion reports it
					}
					if (!(parts.get(1) instanceof LispCons defsCons)) {
						return rebuildBinder(cons, parts, parts.get(1), macroEval, topLevel);
					}
					List<LispVal> newDefs = new ArrayList<>();
					java.util.Map<String, LispVal> scope = macroEval.symbolMacroScope();
					// A local function shadows a macro of its name in the body, and for
					// labels in the definitions too.
					java.util.Set<String> shadowed = macroEval.shadowedMacros();
					java.util.Set<String> inner = withShadowedMacros(shadowed, CallSiteWalk.definedNames(defsCons),
							macroEval);
					boolean recursive = LispNames.LABELS.equals(sym.name());
					macroEval.shadowedMacros(recursive ? inner : shadowed);
					try {
						for (LispVal def : defsCons.toList()) {
							if (def instanceof LispCons defCons && defCons.isProperList()
									&& defCons.toList().size() >= 2) {
								List<LispVal> dp = defCons.toList();
								List<LispVal> newDef = new ArrayList<>();
								newDef.add(dp.get(0));
								macroEval.markNotinlineCalls(defCons);
								macroEval.symbolMacroScope(symbolMacrosWithoutParameters(scope, dp.get(1)));
								if (ahead != null) {
									ahead.enterFunction(recursive ? cons : null, defCons);
								}
								try {
									newDef.add(expandLambdaList(dp.get(1), false, macroEval));
									for (int i = 2; i < dp.size(); i++) {
										newDef.add(expandAll(dp.get(i), macroEval));
									}
								}
								finally {
									if (ahead != null) {
										ahead.leaveFunction(recursive);
									}
									macroEval.symbolMacroScope(scope);
								}
								newDefs.add(properList(newDef));
							}
							else {
								newDefs.add(def);
							}
						}
						macroEval.shadowedMacros(inner);
						return rebuildBinder(cons, parts, properList(newDefs), macroEval, topLevel);
					}
					finally {
						macroEval.shadowedMacros(shadowed);
					}
				}
				case LispNames.MACROLET: {
					// (macrolet ((name lambda-list body...)...) body...): register the
					// local macros for the extent of the body walk, expand the body with
					// them active, and drop the macrolet (its definitions are consumed
					// here,
					// like defmacro). Lexically correct: the locals are removed again
					// after
					// the body, so they do not leak to sibling forms.
					if (parts.size() < 2 || !(parts.get(1) instanceof LispCons || parts.get(1) instanceof LispNil)) {
						return cons; // malformed; leave for the interpreter/compiler to
										// report
					}
					return expandMacrolet(cons, parts, macroEval, topLevel);
				}
				case LispNames.SYMBOL_MACROLET: {
					// (symbol-macrolet ((name expansion)...) body...): the binding names
					// stay; the expansion forms and the body are expressions -- user
					// macros
					// inside BOTH must be gone before the backends run the substitution
					// (the compilers have no macro table to expand a call the
					// substitution
					// splices in). A macro in either sees the names through its
					// &environment. At top level the body's forms are top-level forms
					// (CLHS 3.2.3.1): the substitution runs here, leaving the progn the
					// flattening splices.
					if (parts.size() < 2) {
						return cons; // malformed; the expansion reports it
					}
					LispVal refusal = refusedSymbolMacro(cons, parts, 2, macroEval);
					if (refusal != null) {
						return refusal;
					}
					java.util.Map<String, LispVal> outer = macroEval.symbolMacroScope();
					macroEval.symbolMacroScope(symbolMacrosWith(outer, parts.get(1)));
					// An expansion naming a user setf place is that place to a setf of
					// the name, its expander taking precedence over its macro (CLHS
					// 5.1.2.7): it stays as written, the substitution runs here, and what
					// the body became is walked again -- anaphora's slet, whose IT is
					// an internal-symbol-macrolet place.
					boolean placesAsWritten = bindsUserSetfPlace(parts.get(1), macroEval);
					LispVal substituted;
					try {
						LispVal bindings = placesAsWritten ? parts.get(1) : expandBindings(parts.get(1), macroEval);
						if (!topLevel && !placesAsWritten) {
							return rebuildBody(cons, parts, bindings, macroEval);
						}
						List<LispVal> bound = new ArrayList<>(parts);
						bound.set(1, bindings);
						LispVal walked = topLevel ? expandTopLevelBody(cons, bound, macroEval)
								: rebuildBody(cons, bound, bindings, macroEval);
						substituted = SourceProvenance.inherit(cons,
								topLevel ? LispMacroExpander.expandTopLevelSymbolMacrolet((LispCons) walked)
										: LispMacroExpander.expandSymbolMacrolet((LispCons) walked));
						if (!placesAsWritten) {
							return substituted;
						}
					}
					finally {
						macroEval.symbolMacroScope(outer);
					}
					return expandAll(substituted, macroEval, topLevel);
				}
				case LispNames.STEP:
					// The form itself, a top-level form where the step is one: no later
					// walk meets the macro.
					return expandAll(LispMacroExpander.expandStep(cons), macroEval, topLevel);
				case LispNames.MULTIPLE_VALUE_SETQ: {
					// (multiple-value-setq (vars...) values-form): the variable list
					// stays,
					// the values form is an expression. A variable that is a symbol macro
					// naming a user setf place makes it a setf (CLHS).
					if (parts.size() < 2) {
						return cons; // malformed; the expansion reports it
					}
					if (macroEval.definesSetfExpander() && parts.size() == 3 && parts.get(1) instanceof LispCons vars
							&& vars.isProperList()
							&& vars.toList().stream().anyMatch(userPlaces(macroEval)::isUserPlace)) {
						LispVal place = new LispCons(new LispSymbol(LispNames.VALUES), vars);
						LispVal setf = properList(List.of(new LispSymbol(LispNames.SETF), place, parts.get(2)));
						return expandAll(properList(List.of(new LispSymbol(LispNames.VALUES), setf)), macroEval);
					}
					return rebuild(cons, parts, 2, macroEval, parts.get(1));
				}
				case LispNames.WITH_SLOTS, LispNames.WITH_ACCESSORS: {
					LispVal refusal = refusedSymbolMacro(cons, parts, 3, macroEval);
					if (refusal != null) {
						return refusal;
					}
					// A variable of a user setf place becomes the symbol macro it is,
					// which the walk reads.
					if (LispNames.WITH_ACCESSORS.equals(sym.name()) && namesUserAccessor(parts, macroEval)
							&& LispMacroExpander.expandForWalker(cons) instanceof LispVal slots) {
						return expandAll(slots, macroEval);
					}
					return expandParts(cons, macroEval);
				}
				case LispNames.HANDLER_CASE: {
					LispVal noError = LispMacroExpander.expandNoErrorLambdaList(cons);
					return noError != null ? expandAll(noError, macroEval) : expandParts(cons, macroEval);
				}
				case LispNames.MACROEXPAND, LispNames.MACROEXPAND_1: {
					// Fold a literal quoted argument to its expansion at compile time
					// (the only form the compilers can support: the macro table does not
					// exist at runtime). A computed argument is left as-is and reaches
					// the prelude identity defun, which answers it unchanged with
					// expanded-p nil. The optional second argument is CL's
					// macro-expansion environment: at run time it is nil whatever the
					// form spells, so the fold applies to both call shapes -- but for a
					// symbol read through a computed environment, whose answer is the
					// environment's (a helper a macro hands its &environment to), and
					// which the prelude defun answers unchanged at run time.
					LispVal target = expandedLiteral(cons);
					if (target != null) {
						LispVal expanded = expansionOfLiteral(cons, target, macroEval);
						// CL's expanded-p rides along as a literal second value (both
						// expanders answer the SAME reference when nothing expanded), so
						// the fold answers what the interpreter answers -- and a literal
						// values form is exactly what a consumer's lowering recognizes.
						return properList(List.of(new LispSymbol(LispNames.VALUES),
								properList(List.of(ReaderSymbols.QUOTE, expanded)),
								expanded == target ? LispNil.INSTANCE : LispTrue.INSTANCE));
					}
					return rebuild(cons, parts, 1, macroEval);
				}
				case LispNames.GET_SETF_EXPANSION: {
					// Folded like macroexpand over a quoted place whose expansion is not
					// the generic one, which is all a compiled program can give: the setf
					// expanders do not exist at run time.
					if ((parts.size() == 2 || parts.size() == 3 && parts.get(2) instanceof LispNil)
							&& parts.get(1) instanceof LispCons quoted && quoted.car() instanceof LispSymbol qs
							&& LispNames.QUOTE.equals(qs.name()) && quoted.cdr() instanceof LispCons datum) {
						List<LispVal> five = macroEval.setfExpansionValues(datum.car(), LispNil.INSTANCE);
						if (five != null) {
							List<LispVal> values = new ArrayList<>(List.of(new LispSymbol(LispNames.VALUES)));
							five.forEach(value -> values.add(properList(List.of(ReaderSymbols.QUOTE, value))));
							return properList(values);
						}
					}
					return rebuild(cons, parts, 1, macroEval);
				}
				case LispNames.CASE, LispNames.ECASE, LispNames.CCASE, LispNames.TYPECASE, LispNames.ETYPECASE,
						LispNames.CTYPECASE: {
					// (case keyform (keys body...)...): keys are unevaluated data. The
					// keyform of ccase and ctypecase is a place their restart stores
					// into.
					LispVal userPlace = userPlaces(macroEval).expansion(cons);
					if (userPlace != null) {
						macroEval.placeStores().left();
						return expandAll(userPlace, macroEval);
					}
					List<LispVal> newParts = new ArrayList<>();
					newParts.add(parts.get(0));
					newParts.add(LispNames.CCASE.equals(sym.name()) || LispNames.CTYPECASE.equals(sym.name())
							? expandStoredPlace(parts.get(1), macroEval) : expandAll(parts.get(1), macroEval));
					for (int i = 2; i < parts.size(); i++) {
						if (parts.get(i) instanceof LispCons clause) {
							List<LispVal> clauseParts = clause.toList();
							List<LispVal> newClause = new ArrayList<>();
							newClause.add(clauseParts.get(0));
							for (int j = 1; j < clauseParts.size(); j++) {
								newClause.add(expandAll(clauseParts.get(j), macroEval));
							}
							newParts.add(LispCons.rebuiltList(clause, newClause));
						}
						else {
							newParts.add(parts.get(i));
						}
					}
					return LispCons.rebuiltList(cons, newParts);
				}
				case LispNames.CHECK_TYPE:
					// (check-type place type [string]): the type is data.
					return parts.size() < 3 ? cons : WrittenReports.keeping(cons, rebuild(cons, parts, 3, macroEval,
							expandStoredPlace(parts.get(1), macroEval), parts.get(2)));
				case LispNames.ASSERT: {
					// (assert test [(place...) [datum argument...]]): the list of places
					// is no call.
					if (parts.size() < 3 || !(parts.get(2) instanceof LispCons places) || !places.isProperList()) {
						return WrittenReports.keeping(cons, rebuild(cons, parts, 1, macroEval));
					}
					LispVal test = expandAll(parts.get(1), macroEval);
					List<LispVal> stored = new ArrayList<>();
					for (LispVal place : places.toList()) {
						stored.add(expandStoredPlace(place, macroEval));
					}
					return WrittenReports.keeping(cons,
							rebuild(cons, parts, 3, macroEval, test, LispCons.rebuiltList(places, stored)));
				}
				case LispNames.SETF: {
					if (LispMacroExpander.isSetfMacroFunctionForm(cons)) {
						// A write at top level is a macro definition, not an expression:
						// leave it verbatim for stripDefmacroDefinitions and for the
						// macro-time evaluator, which expands its value as it runs.
						// Anywhere else the program runs it, and the macro-time evaluator
						// only if the form replays (a compile-time eval-when), so its
						// subforms are expressions of the code around them, and so are
						// the
						// other pairs of a setf.
						if (parts.size() > 3) {
							return expandAll(LispMacroExpander.splitSetfPairs(cons), macroEval, topLevel);
						}
						return topLevel ? cons : rebuild(cons, parts, 1, macroEval);
					}
					if (hasUserPlace(cons, macroEval)) {
						// The place's accessor may ALSO carry a compiler macro, and
						// walking first would rewrite the place into a call of another
						// name -- the user setf expander, which is keyed on the accessor
						// name, would then miss it and the place reach the compilers
						// unwritable (cffi's mem-ref: an open-coding compiler macro AND a
						// define-setf-expander on the same name). Expand the setf first
						// and walk its expansion, which is no longer a setf of that
						// place.
						return expandAll(macroEval.expandSetf(cons, userPlaces(macroEval)), macroEval);
					}
					// Otherwise walk the subforms first: a place that only BECOMES a user
					// setf-expander place through a compiler macro is caught below.
					markPlaces(cons, macroEval);
					LispVal walked = rebuild(cons, parts, 1, macroEval);
					if (walked instanceof LispCons wc && hasUserPlace(wc, macroEval)) {
						return expandAll(macroEval.expandSetf(wc, userPlaces(macroEval)), macroEval);
					}
					return walked;
				}
				case LispNames.SETQ, LispNames.PSETQ:
					// Of a symbol macro naming a user setf place, a setf of it (CLHS
					// setq).
					return hasUserPlace(cons, macroEval) ? expandAll(new LispCons(
							new LispSymbol(LispNames.SETQ.equals(sym.name()) ? LispNames.SETF : LispNames.PSETF),
							cons.cdr()), macroEval) : rebuild(cons, parts, 1, macroEval);
				case LispNames.INCF, LispNames.DECF, LispNames.PUSH, LispNames.PUSHNEW, LispNames.POP, LispNames.REMF,
						LispNames.PSETF, LispNames.ROTATEF, LispNames.SHIFTF: {
					// Over a user setf place, the expansion through the place's setf
					// expansion, which reads it by the access form (the compilers have no
					// expander to ask); an ordinary place is left for the compiler's own.
					LispVal userPlace = userPlaces(macroEval).expansion(cons);
					if (userPlace != null) {
						return expandAll(userPlace, macroEval);
					}
					markPlaces(cons, macroEval);
					return rebuild(cons, parts, 1, macroEval);
				}
				case LispNames.MODIFY_INTERNAL: {
					LispVal userPlace = userPlaces(macroEval).expansion(cons);
					if (userPlace != null) {
						return expandAll(userPlace, macroEval);
					}
					// The place is expanded first: a macro call in it is no subform to
					// evaluate once, and a symbol macro no variable.
					List<LispVal> placed = new ArrayList<>(parts);
					placed.set(1, withoutSymbolMacros(expandAll(parts.get(1), macroEval), macroEval));
					return expandAll(LispMacroExpander.expandModify((LispCons) properList(placed)), macroEval);
				}
				default: {
					LispCons modification = LispMacroExpander.uiopModification(cons);
					if (modification != null) {
						return SourceProvenance.inherit(cons, expandAll(modification, macroEval));
					}
					return expandParts(cons, macroEval);
				}
			}
		}
		// Non-symbol head, e.g. ((lambda (x) ...) arg...).
		requireProperCallForm(cons);
		LispVal malformed = malformedForm(cons);
		return malformed != null ? malformed : expandParts(cons, macroEval);
	}

	/**
	 * Keeps the compiler macros out of the places a form writes
	 * ({@link LispEvaluator#markPlace}), a call in a place's own operands aside. One that
	 * makes a user setf-expander place of its call is that place's (cffi's
	 * {@code mem-aref}).
	 */
	private static void markPlaces(LispCons form, LispEvaluator macroEval) {
		if (macroEval.hasCompilerMacros()) {
			UserPlaces.writtenPlaces(form).forEach(place -> markPlace(place, macroEval));
		}
	}

	private static void markPlace(LispVal place, LispEvaluator macroEval) {
		if (!(place instanceof LispCons call) || !(call.car() instanceof LispSymbol op) || !call.isProperList()) {
			return;
		}
		if (!macroEval.hasCompilerMacro(op.name())) {
			LispMacroExpander.subplaces(call).forEach(subplace -> markPlace(subplace, macroEval));
		}
		else if (!userPlaces(macroEval).isUserPlace(macroEval.expandCompilerMacro(call))) {
			macroEval.markPlace(call);
		}
	}

	/** A walked place with the symbol macros in scope it names replaced. */
	private static LispVal withoutSymbolMacros(LispVal place, LispEvaluator macroEval) {
		java.util.Map<String, LispVal> macros = macroEval.symbolMacroScope();
		if (macros.isEmpty() || !SymbolCensus.apart(List.of(place)).holdsAny(macros::containsKey)) {
			return place;
		}
		java.util.Map<String, LispVal> walked = new java.util.HashMap<>();
		macros.forEach((name, expansion) -> walked.put(name, expandAll(expansion, macroEval)));
		return LispMacroExpander.substituteGlobalSymbolMacros(place, walked);
	}

	/** Walks what a form holds by the shape every call-site walk knows. */
	private static LispVal expandParts(LispCons form, LispEvaluator macroEval) {
		return CallSiteWalk.parts(form, new Parts(form, macroEval.shadowedMacros(), macroEval));
	}

	/**
	 * The rewriter of {@link #expandParts}: each part that is code expands on its own.
	 *
	 * @param form the form walked
	 * @param shadowed the macros a local function shadows where the part stands
	 * @param macroEval the macro-time evaluator
	 */
	private record Parts(LispCons form, java.util.Set<String> shadowed,
			LispEvaluator macroEval) implements CallSiteWalk.Rewriter {

		@Override
		public LispVal call(LispCons part, LispSymbol head) {
			return other(part);
		}

		@Override
		public LispVal other(LispCons part) {
			java.util.Set<String> outer = this.macroEval.shadowedMacros();
			this.macroEval.shadowedMacros(this.shadowed);
			try {
				return expandAll(part, this.macroEval);
			}
			finally {
				this.macroEval.shadowedMacros(outer);
			}
		}

		@Override
		public CallSiteWalk.Rewriter binding(List<LispVal> names) {
			return new Parts(this.form, withShadowedMacros(this.shadowed, names, this.macroEval), this.macroEval);
		}

		@Override
		public LispVal rebuilt(LispCons original, LispVal rebuilt) {
			return original == this.form ? rebuilt : SourceProvenance.inherit(original, rebuilt);
		}

	}

	/**
	 * Walks a place that a {@code store-value} restart stores into. A user setf place --
	 * as written, or as a compiler macro made it -- carries the store its expander makes
	 * ({@link StoredPlaces}): the expander is gone where the operator is expanded.
	 */
	private static LispVal expandStoredPlace(LispVal place, LispEvaluator macroEval) {
		LispVal walked = expandAll(place, macroEval);
		if (!macroEval.definesSetfExpander()) {
			return walked;
		}
		UserPlaces places = userPlaces(macroEval);
		LispVal written = places.isUserPlace(place) ? place : walked;
		if (written == walked && !places.isUserPlace(walked) || !macroEval.placeStores().wanted()) {
			return walked;
		}
		macroEval.placeStores().left();
		LispSymbol value = macroEval.freshSetfTemp("value");
		LispVal store = expandAll(properList(List.of(new LispSymbol(LispNames.SETF), written, value)), macroEval);
		return StoredPlaces.carrying(walked, value, store);
	}

	/**
	 * Walks a form binding a variable named like a symbol macro in scope, so a macro's
	 * {@code &environment} no longer sees that name inside the binder's scope. The same
	 * binders and the same scoping as the substitution walk
	 * ({@code LispMacroExpander.substituteSymbolMacros}), which rewrites what this one
	 * only has to let a macro read; everything else about each form is the ordinary walk
	 * of {@link #expandAllLocated}.
	 * @return the walked form, or null when the form binds no such name and the ordinary
	 * walk applies as it is
	 */
	@Nullable private static LispVal expandBinderOfSymbolMacroName(LispCons cons, List<LispVal> parts, String operator,
			LispEvaluator macroEval) {
		java.util.Map<String, LispVal> scope = macroEval.symbolMacroScope();
		try {
			switch (operator) {
				case LispNames.LET, LispNames.LET_STAR, LispNames.DO, LispNames.DO_STAR:
					return parts.size() < 2 ? null : expandBindingsBinder(cons, parts, operator, scope, macroEval);
				case LispNames.LAMBDA, LispNames.ASYNC_LAMBDA:
					return parts.size() < 2 ? null : expandAgainWithoutParameters(cons, parts.get(1), scope, macroEval);
				case LispNames.DEFUN, LispNames.ASYNC_DEFUN:
					return parts.size() < 3 ? null : expandAgainWithoutParameters(cons, parts.get(2), scope, macroEval);
				case LispNames.DEFMETHOD: {
					int llIndex = am.ik.rontolisp.macro.MethodCombinations.methodLambdaListIndex(parts);
					return parts.size() <= llIndex ? null
							: expandAgainWithoutParameters(cons, parts.get(llIndex), scope, macroEval);
				}
				case LispNames.DOLIST, LispNames.DOTIMES, LispNames.WITH_OPEN_FILE, LispNames.WITH_OPEN_STREAM,
						LispNames.WITH_OUTPUT_TO_STRING, LispNames.WITH_INPUT_FROM_STRING: {
					// (operator (var form...) body...): the forms are outer scope, but
					// for
					// dolist/dotimes's result, which sees the variable.
					if (parts.size() < 2 || !(parts.get(1) instanceof LispCons spec) || !spec.isProperList()
							|| !(spec.car() instanceof LispSymbol var) || !scope.containsKey(var.name())) {
						return null;
					}
					java.util.Map<String, LispVal> inner = LispMacroExpander.symbolMacrosWithoutAll(scope,
							java.util.Set.of(var.name()));
					boolean resultInScope = LispNames.DOLIST.equals(operator) || LispNames.DOTIMES.equals(operator);
					List<LispVal> specParts = spec.toList();
					List<LispVal> newSpec = new ArrayList<>();
					newSpec.add(var);
					for (int i = 1; i < specParts.size(); i++) {
						macroEval.symbolMacroScope(resultInScope && i > 1 ? inner : scope);
						newSpec.add(expandAll(specParts.get(i), macroEval));
					}
					macroEval.symbolMacroScope(inner);
					return rebuild(cons, parts, 2, macroEval, LispCons.rebuiltList(spec, newSpec));
				}
				case LispNames.MULTIPLE_VALUE_BIND, LispNames.WITH_SLOTS, LispNames.WITH_ACCESSORS,
						LispNames.DESTRUCTURING_BIND: {
					// (operator names form body...): the form is outer scope.
					if (parts.size() < 3) {
						return null;
					}
					boolean pattern = LispNames.DESTRUCTURING_BIND.equals(operator);
					java.util.Set<String> names = new java.util.HashSet<>();
					if (pattern) {
						LambdaLists.collectDestructured(parts.get(1), names);
					}
					else {
						LispMacroExpander.collectLambdaListNames(parts.get(1), names);
					}
					java.util.Map<String, LispVal> inner = LispMacroExpander.symbolMacrosWithoutAll(scope, names);
					if (inner == scope) {
						return null;
					}
					LispVal form = expandAll(parts.get(2), macroEval);
					macroEval.symbolMacroScope(inner);
					LispVal names1 = pattern ? expandLambdaList(parts.get(1), true, macroEval) : parts.get(1);
					return rebuild(cons, parts, 3, macroEval, names1, form);
				}
				case LispNames.HANDLER_CASE, LispNames.RESTART_CASE: {
					// (operator form (type (var) body...)...): the form is outer scope, a
					// clause's names its own.
					List<LispVal> out = new ArrayList<>();
					out.add(parts.get(0));
					boolean binds = false;
					for (int i = 2; i < parts.size() && !binds; i++) {
						binds = symbolMacrosWithoutClauseNames(scope, parts.get(i)) != scope;
					}
					if (!binds) {
						return null;
					}
					out.add(expandAll(parts.get(1), macroEval));
					for (int i = 2; i < parts.size(); i++) {
						macroEval.symbolMacroScope(symbolMacrosWithoutClauseNames(scope, parts.get(i)));
						out.add(expandFunctionClause(parts.get(i), macroEval));
						macroEval.symbolMacroScope(scope);
					}
					return LispCons.rebuiltList(cons, out);
				}
				case LispNames.LOOP:
					// Its binders have no stable surface shape, as for the substitution.
					return expandAll(LispMacroExpander.expandLoop(cons), macroEval);
				case LispNames.PROG:
					return expandAll(LispMacroExpander.expandProg(cons, false), macroEval);
				case LispNames.PROG_STAR:
					return expandAll(LispMacroExpander.expandProg(cons, true), macroEval);
				default:
					return null;
			}
		}
		finally {
			macroEval.symbolMacroScope(scope);
		}
	}

	/**
	 * A {@code let}/{@code let*}/{@code do}/{@code do*} binding a symbol macro's name:
	 * each init sees the scope before the binding form ({@code let}) or the names bound
	 * before it (the sequential ones), a step and the body see every name.
	 */
	@Nullable private static LispVal expandBindingsBinder(LispCons cons, List<LispVal> parts, String operator,
			java.util.Map<String, LispVal> scope, LispEvaluator macroEval) {
		if (!(parts.get(1) instanceof LispCons bindings) || !bindings.isProperList()) {
			return null;
		}
		java.util.Set<String> names = new java.util.HashSet<>();
		for (LispVal binding : bindings.toList()) {
			names.add(bindingName(binding));
		}
		java.util.Map<String, LispVal> inner = LispMacroExpander.symbolMacrosWithoutAll(scope, names);
		if (inner == scope) {
			return null;
		}
		boolean sequential = LispNames.LET_STAR.equals(operator) || LispNames.DO_STAR.equals(operator);
		java.util.Map<String, LispVal> initScope = scope;
		List<LispVal> newBindings = new ArrayList<>();
		for (LispVal binding : bindings.toList()) {
			if (binding instanceof LispCons bindingCons && bindingCons.isProperList()) {
				List<LispVal> pair = bindingCons.toList();
				List<LispVal> newPair = new ArrayList<>();
				newPair.add(pair.get(0));
				for (int i = 1; i < pair.size(); i++) {
					macroEval.symbolMacroScope(i == 1 ? initScope : inner);
					newPair.add(expandAll(pair.get(i), macroEval));
				}
				newBindings.add(LispCons.rebuiltList(bindingCons, newPair));
			}
			else {
				newBindings.add(binding);
			}
			if (sequential) {
				initScope = LispMacroExpander.symbolMacrosWithoutAll(initScope, java.util.Set.of(bindingName(binding)));
			}
		}
		macroEval.symbolMacroScope(inner);
		return rebuildBody(cons, parts, LispCons.rebuiltList(bindings, newBindings), macroEval);
	}

	/** The variable a {@code let}/{@code do} binding binds; empty when malformed. */
	private static String bindingName(LispVal binding) {
		LispVal name = binding instanceof LispCons pair ? pair.car() : binding;
		return name instanceof LispSymbol symbol ? symbol.name() : "";
	}

	/**
	 * The ordinary walk of a function-like form, in the scope its parameters leave: the
	 * walk comes back here, finds nothing left to shadow and takes its ordinary case.
	 */
	@Nullable private static LispVal expandAgainWithoutParameters(LispCons cons, LispVal lambdaList,
			java.util.Map<String, LispVal> scope, LispEvaluator macroEval) {
		java.util.Map<String, LispVal> inner = symbolMacrosWithoutParameters(scope, lambdaList);
		if (inner == scope) {
			return null;
		}
		macroEval.symbolMacroScope(inner);
		return expandAllLocated(cons, macroEval, false);
	}

	private static java.util.Map<String, LispVal> symbolMacrosWithoutParameters(java.util.Map<String, LispVal> scope,
			LispVal lambdaList) {
		if (scope.isEmpty()) {
			return scope;
		}
		java.util.Set<String> names = new java.util.HashSet<>();
		LispMacroExpander.collectLambdaListNames(lambdaList, names);
		return LispMacroExpander.symbolMacrosWithoutAll(scope, names);
	}

	private static java.util.Map<String, LispVal> symbolMacrosWithoutClauseNames(java.util.Map<String, LispVal> scope,
			LispVal clause) {
		return clause instanceof LispCons cons && cons.isProperList() && cons.toList().size() >= 2
				? symbolMacrosWithoutParameters(scope, cons.toList().get(1)) : scope;
	}

	/**
	 * The scope inside a {@code symbol-macrolet}: its bindings over the outer ones, each
	 * expansion the very object the binding holds (a macro may write into it). A
	 * malformed entry is left for the expansion to report.
	 */
	private static java.util.Map<String, LispVal> symbolMacrosWith(java.util.Map<String, LispVal> outer,
			LispVal bindings) {
		java.util.Map<String, LispVal> inner = new java.util.LinkedHashMap<>(outer);
		if (bindings instanceof LispCons bindingsCons && bindingsCons.isProperList()) {
			for (LispVal entry : bindingsCons.toList()) {
				if (entry instanceof LispCons pair && pair.isProperList() && pair.toList().size() == 2
						&& pair.car() instanceof LispSymbol name) {
					inner.put(name.name(), pair.toList().get(1));
				}
			}
		}
		return inner;
	}

	/**
	 * The {@code program-error} that a {@code symbol-macrolet}, a {@code with-slots} or a
	 * {@code with-accessors} of a name that can have no symbol macro is (CLHS): a
	 * constant or special variable's, or one the body's declarations make special.
	 * @param body the index of the body's first form in {@code parts}
	 * @return the signal, or null where every name can have one
	 */
	private static @Nullable LispVal refusedSymbolMacro(LispCons cons, List<LispVal> parts, int body,
			LispEvaluator macroEval) {
		if (parts.size() < body) {
			return null; // malformed; the expansion reports it
		}
		Set<String> declared = SpecialDeclarations.leading(parts.subList(body, parts.size()), false);
		for (LispVal tail = parts.get(1); tail instanceof LispCons cell; tail = cell.cdr()) {
			LispVal name = cell.car() instanceof LispCons binding ? binding.car() : cell.car();
			if (name instanceof LispSymbol symbol && declared.contains(symbol.name())
					|| macroEval.isGlobalVariable(name)) {
				return LispMacroExpander.programErrorForm(cons,
						"No symbol macro can be the special or constant " + name.print());
			}
		}
		return null;
	}

	// Expands a macrolet: installs each local macro into the macro-time evaluator, walks
	// the body with them active (so calls to the locals expand), restores the previous
	// bindings, and returns the expanded body as a (progn ...) so the macrolet wrapper is
	// dropped, or as what a locally of it becomes when its scope has to hold a
	// declaration heading it. The compilers never see macrolet; the interpreter handles
	// it natively. Its body at top level is top-level forms (CLHS 3.2.3.1).
	private static LispVal expandMacrolet(LispCons cons, List<LispVal> parts, LispEvaluator macroEval,
			boolean topLevel) {
		return macroEval.withLocalMacros(() -> expandMacroletBody(cons, parts, macroEval, topLevel));
	}

	private static LispVal expandMacroletBody(LispCons cons, List<LispVal> parts, LispEvaluator macroEval,
			boolean topLevel) {
		List<LispVal> defs = parts.get(1) instanceof LispCons defsCons ? defsCons.toList() : List.of();
		java.util.LinkedHashMap<String, Object> saved = new java.util.LinkedHashMap<>();
		for (LispVal def : defs) {
			if (def instanceof LispCons defCons && defCons.isProperList()) {
				List<LispVal> dp = defCons.toList();
				if (dp.size() >= 2 && macroletName(dp.get(0)) instanceof LispSymbol name) {
					dp = seeingSymbolMacros(dp, macroEval);
					Object previous = macroEval.pushLocalMacro(name, dp.get(1), dp.subList(2, dp.size()));
					// Only remember the binding present before this macrolet (a duplicate
					// name pushed twice must still restore to the outermost prior value).
					if (!saved.containsKey(name.name())) {
						saved.put(name.name(), previous);
					}
				}
			}
		}
		// A local macro shadows the local function of its name in turn.
		java.util.Set<String> shadowed = macroEval.shadowedMacros();
		if (!shadowed.isEmpty()) {
			java.util.Set<String> inner = new java.util.HashSet<>(shadowed);
			inner.removeAll(saved.keySet());
			macroEval.shadowedMacros(inner);
		}
		CompiledAheadForms ahead = macroEval.compiledAheadForms();
		if (ahead != null) {
			ahead.enterBinder(cons);
		}
		try {
			List<LispVal> body = new ArrayList<>();
			body.add(new LispSymbol(LispNames.PROGN));
			for (int i = 2; i < parts.size(); i++) {
				LispVal member = topLevel ? expandTopLevelMember(parts.get(i), macroEval, true)
						: expandAll(parts.get(i), macroEval);
				if (member != null) {
					body.add(member);
				}
			}
			if (body.size() == 1) {
				return parts.size() > 2 ? properList(body) : LispNil.INSTANCE;
			}
			if (!topLevel && !SpecialDeclarations.hoisted(body.subList(1, body.size()), false).isEmpty()) {
				body.set(0, new LispSymbol(LispNames.LOCALLY));
				return LispMacroExpander.expandLocally((LispCons) properList(body));
			}
			if (body.size() == 2) {
				return body.get(1);
			}
			return properList(body);
		}
		finally {
			if (ahead != null) {
				ahead.leaveBinder();
			}
			macroEval.shadowedMacros(shadowed);
			for (java.util.Map.Entry<String, Object> entry : saved.entrySet()) {
				macroEval.popLocalMacro(entry.getKey(), entry.getValue());
			}
		}
	}

	/**
	 * A local macro's definition with the symbol macros around the {@code macrolet} in
	 * effect in its body and its parameters' defaults (CLHS {@code macrolet}), but for
	 * those a parameter shadows and the global ones, which its function sees anyway.
	 * @param definition the {@code (name lambda-list form...)}
	 * @param macroEval the macro-time evaluator
	 * @return the definition, itself when it mentions no such name and no macro of the
	 * program, whose expansion could
	 */
	private static List<LispVal> seeingSymbolMacros(List<LispVal> definition, LispEvaluator macroEval) {
		java.util.Map<String, LispVal> global = macroEval.globalSymbolMacroScope();
		if (macroEval.symbolMacroScope() == global) {
			return definition;
		}
		Set<String> variables = new java.util.HashSet<>();
		LambdaLists.collectDestructured(definition.get(1), variables);
		java.util.Map<String, LispVal> scope = new java.util.LinkedHashMap<>(
				LispMacroExpander.symbolMacrosWithoutAll(macroEval.symbolMacroScope(), variables));
		scope.entrySet().removeIf(entry -> global.get(entry.getKey()) == entry.getValue());
		if (!LispTrees.anyDatumNode(properList(definition.subList(1, definition.size())),
				node -> node instanceof LispSymbol symbol
						&& (scope.containsKey(symbol.name()) || macroEval.isUserMacro(symbol.name())))) {
			return definition;
		}
		List<LispVal> bindings = new ArrayList<>();
		scope.forEach((name, expansion) -> bindings.add(properList(List.of(new LispSymbol(name), expansion))));
		List<LispVal> head = List.of(new LispSymbol(LispNames.SYMBOL_MACROLET), properList(bindings));
		LispVal lambdaList = LambdaLists.mapDefaults(definition.get(1), true, form -> {
			List<LispVal> inner = new ArrayList<>(head);
			inner.add(form);
			return properList(inner);
		});
		List<LispVal> closed = new ArrayList<>(List.of(definition.get(0), lambdaList));
		int body = 2;
		while (body < definition.size() - 1 && (definition.get(body) instanceof LispString
				|| isOperator(definition.get(body), LispNames.DECLARE))) {
			closed.add(definition.get(body++));
		}
		List<LispVal> inner = new ArrayList<>(head);
		inner.addAll(definition.subList(body, definition.size()));
		closed.add(properList(inner));
		return closed;
	}

	/**
	 * The name a {@code macrolet} definition binds: a symbol, or {@code nil} / {@code t},
	 * which CLHS 11.1.2.1.2.1 lets a local macro name and which read as no symbol.
	 * @param name the definition's name
	 * @return the name as a symbol, or null for anything else
	 */
	static @Nullable LispSymbol macroletName(LispVal name) {
		return name instanceof LispSymbol symbol ? symbol : name instanceof LispNil ? new LispSymbol("NIL")
				: name instanceof LispTrue ? new LispSymbol("T") : null;
	}

	// A call headed by nil or t that a local macro of that name answers, headed by the
	// name's symbol; any other form as it is.
	private static LispVal constantHeadedMacroCall(LispVal form, LispEvaluator macroEval) {
		if (form instanceof LispCons cons && (cons.car() instanceof LispNil || cons.car() instanceof LispTrue)) {
			LispSymbol name = macroletName(cons.car());
			if (name != null && isMacroInWalk(name.name(), macroEval)) {
				return SourceProvenance.inherit(cons, new LispCons(name, cons.cdr()));
			}
		}
		return form;
	}

	// Whether the walk expands a call of this name: a macro no local function shadows.
	private static boolean isMacroInWalk(String name, LispEvaluator macroEval) {
		return macroEval.isUserMacro(name) && !macroEval.shadowedMacros().contains(name);
	}

	// The shadowed macros plus those of the functions bound, the same set when they name
	// none: a compiler macro counts and so does a setf expander, and a (setf name) writer
	// shadows nothing.
	private static java.util.Set<String> withShadowedMacros(java.util.Set<String> shadowed, List<LispVal> functions,
			LispEvaluator macroEval) {
		java.util.Set<String> names = null;
		for (LispVal function : functions) {
			if (function instanceof LispSymbol sym && (macroEval.isUserMacro(sym.name())
					|| macroEval.hasCompilerMacro(sym.name()) || macroEval.hasSetfExpander(sym.name()))) {
				names = names != null ? names : new java.util.HashSet<>(shadowed);
				names.add(sym.name());
			}
		}
		return names != null ? names : shadowed;
	}

	// A dotted tail is only meaningful as data (inside quote); rebuilding a call form
	// through toList() would silently drop it, so reject it here instead.
	private static void requireProperCallForm(LispCons cons) {
		if (!cons.isProperList()) {
			throw new LispEvalException("Improper list in call position: " + cons.print());
		}
	}

	// Rebuilds a form keeping parts[0] and the given fixed subforms verbatim, walking
	// parts[from..] as expressions. Identity-preserving: a form containing no macro call
	// is handed back as `original`, so its SourceProvenance position -- and the position
	// of every subform of the defun that merely CONTAINS a macro call somewhere -- is not
	// erased by the walk (LispCons.rebuilt).
	private static LispVal rebuild(LispCons original, List<LispVal> parts, int from, LispEvaluator macroEval,
			LispVal... fixed) {
		List<LispVal> newParts = new ArrayList<>();
		newParts.add(parts.get(0));
		newParts.addAll(List.of(fixed));
		for (int i = from; i < parts.size(); i++) {
			newParts.add(expandAll(parts.get(i), macroEval));
		}
		return LispCons.rebuiltList(original, newParts);
	}

	/**
	 * Expands a {@code (name lambda-list form...)} clause, whose name (a
	 * {@code handler-case}'s type) and lambda list's names are data.
	 */
	private static LispVal expandFunctionClause(LispVal clause, LispEvaluator macroEval) {
		if (!(clause instanceof LispCons cons) || !cons.isProperList() || !(cons.cdr() instanceof LispCons)) {
			return clause;
		}
		List<LispVal> parts = cons.toList();
		return rebuild(cons, parts, 2, macroEval, expandLambdaList(parts.get(1), false, macroEval));
	}

	/**
	 * Expands the default forms of a lambda list ({@link LambdaLists#mapDefaults}). The
	 * same object when nothing expanded.
	 * @param lambdaList the lambda list
	 * @param destructuring whether a list in a required position is a nested pattern
	 * (walked the same way) rather than a defmethod's {@code (var specializer)}
	 * @param macroEval the macro-time evaluator
	 * @return the lambda list with its defaults expanded
	 */
	private static LispVal expandLambdaList(LispVal lambdaList, boolean destructuring, LispEvaluator macroEval) {
		return LambdaLists.mapDefaults(lambdaList, destructuring, form -> expandAll(form, macroEval));
	}

	// Whether a symbol-macrolet binding's expansion is a place stored through a setf
	// expander of the program.
	private static boolean bindsUserSetfPlace(LispVal bindings, LispEvaluator macroEval) {
		if (!macroEval.definesSetfExpander()) {
			return false;
		}
		UserPlaces places = userPlaces(macroEval);
		for (LispVal cursor = bindings; cursor instanceof LispCons cell; cursor = cell.cdr()) {
			if (cell.car() instanceof LispCons binding && binding.cdr() instanceof LispCons expansion
					&& expansion.car() instanceof LispCons place && places.isUserPlace(place)) {
				return true;
			}
		}
		return false;
	}

	// Whether an accessor of a with-accessors has a setf expander of the program.
	private static boolean namesUserAccessor(List<LispVal> parts, LispEvaluator macroEval) {
		if (!macroEval.definesSetfExpander() || parts.size() < 3 || !(parts.get(1) instanceof LispCons entries)
				|| !entries.isProperList()) {
			return false;
		}
		UserPlaces places = userPlaces(macroEval);
		return entries.toList()
			.stream()
			.anyMatch(entry -> entry instanceof LispCons pair && pair.cdr() instanceof LispCons accessor
					&& accessor.car() instanceof LispSymbol && places.isUserPlace(accessor));
	}

	// Expands the init/step forms of a let/do binding list, keeping the bound names.
	private static LispVal expandBindings(LispVal bindings, LispEvaluator macroEval) {
		if (!(bindings instanceof LispCons bindingsCons)) {
			return bindings;
		}
		List<LispVal> newBindings = new ArrayList<>();
		for (LispVal binding : bindingsCons.toList()) {
			if (binding instanceof LispCons bindingCons) {
				List<LispVal> pair = bindingCons.toList();
				List<LispVal> newPair = new ArrayList<>();
				newPair.add(pair.get(0));
				for (int i = 1; i < pair.size(); i++) {
					newPair.add(expandAll(pair.get(i), macroEval));
				}
				newBindings.add(LispCons.rebuiltList(bindingCons, newPair));
			}
			else {
				newBindings.add(binding);
			}
		}
		return LispCons.rebuiltList(bindingsCons, newBindings);
	}

	private static LispVal properList(List<LispVal> elements) {
		LispVal result = LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			result = new LispCons(elements.get(i), result);
		}
		return result;
	}

}
