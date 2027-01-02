package am.ik.rontolisp.eval;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import am.ik.rontolisp.ClosRegistry;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInstance;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.compiler.BoundaryType;
import am.ik.rontolisp.compiler.BuiltinFunctionWrappers;
import am.ik.rontolisp.compiler.ClackEnv;
import am.ik.rontolisp.compiler.EvalReferences;
import am.ik.rontolisp.compiler.FunctionDesignators;
import am.ik.rontolisp.compiler.NameTemplates;
import am.ik.rontolisp.compiler.RuntimeNameProducers;
import am.ik.rontolisp.compiler.SplicedComponentGroups;
import am.ik.rontolisp.macro.EvalMacroRows;
import am.ik.rontolisp.macro.FormatRenderer;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.MopProtocol;
import am.ik.rontolisp.macro.SlotProtocol;
import am.ik.rontolisp.macro.SymbolCensus;
import am.ik.rontolisp.macro.UserMacroRows;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispPackageException;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispStructLiteral;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.PackageResolver;
import org.jspecify.annotations.Nullable;

/**
 * The compile-path tree-shaker: an AST-level pre-pass that drops the definitions no live
 * form of the program reaches. Three sources are in scope: what a pre-pass splices of
 * rontolisp's own Lisp, known by name ({@link BundledDefinitions}); an ASDF system, a
 * built-in one's shim included, that {@code LoadInliner} spliced and marks with
 * {@code %begin-system} brackets; and what the program defines itself
 * ({@link OwnDefinitions}). The last goes from the program that ships alone
 * ({@link Pruned#live}): what a dead definition of the source has to say, an error or a
 * warning, a compile of the whole one says ({@link Pruned#whole}). The splices are
 * <em>whole</em> (linalg.lisp alone is ~100 defuns of which a typical program calls a
 * handful; cl-ppcre is ~300 definitions), and the {@code --optimize} bytecode shakers can
 * only trim after the complete class/module has been serialized once -- and cannot reach
 * a dead Lisp defun at all, since every one of them is reachable from the funcall
 * dispatcher. That is how the ci-spec corpus class approached the JVM 65535 constant-pool
 * ceiling ({@code .kb/library-defun-pruning.md}). Pruning before Pass 1 keeps the pool
 * (and the un-optimized artifact) small for every program.
 *
 * <p>
 * Reachability is deliberately over-approximate ("carve-out" semantics):
 * <ul>
 * <li>a reference is ANY occurrence of a definition's name anywhere in a kept form --
 * operator position, argument position, inside {@code quote}d data, inside
 * {@code (function ...)}. The one position that is NOT an occurrence is a DEFINING one: a
 * {@code defclass}/{@code define-condition} header is walked by position, so the class
 * name and its slots' reader/writer/accessor names do not read as calls to the
 * {@code defun}s that happen to share them (see
 * {@code collectClassDefinitionReferences});</li>
 * <li>a string literal is a reference to the bundled definition it spells
 * ({@link #namesInText}), and to a third-party one whose canonical or member name is its
 * WHOLE content, once a live form can make a name of a string ({@link Reach}):
 * {@code (intern "linalg:norm")}, {@code read-from-string} and
 * {@code (find-symbol "FOO" :pkg)}, folded at codegen time -- after this pass -- keep
 * their target, the {@code "read"} of a program that makes no name is data. The rule for
 * text is deliberately NOT extended to third-party names: measured over the vendored
 * trees its only hits there are docstring coincidences. In rontolisp's own Lisp a string
 * names nothing ({@link Prunable#inOwnLisp});</li>
 * <li>a third-party definition is additionally referenced by an uninterned {@code '#:foo}
 * designator with its member name;</li>
 * <li>a class is also referenced by a symbol that is no class's name and has its member,
 * the way {@link ClosRegistry#findClass} finds one named without its package; not in
 * rontolisp's own Lisp, which names a class in full;</li>
 * <li>a shim's definition and one of the program's are also referenced by a walk of a
 * package that hands out its name ({@code do-external-symbols};
 * {@link PackageWalks});</li>
 * <li>a library's {@code deftype} is also referenced by a live form that asks about a
 * type it does not show, once one can make a name of data ({@link ComputedTypes});</li>
 * <li>the fixpoint starts from every top-level form that is no candidate and follows
 * references transitively through the kept definitions;</li>
 * <li>a reference a later expansion or a backend makes out of thin air is an edge of the
 * name that makes it ({@code LATE_CALLEES}: {@code (setf (vec:aref ...))} calls
 * {@code vec:aset}, usocket's {@code with-*} built-in macros the shim's functions, a
 * {@code (:metaclass ...)} option the metaobject protocol's generics);</li>
 * <li>the program's own definitions are candidates under the third-party rules, all of
 * them roots once a live form can make a name out of data
 * ({@link OwnDefinitions#arriveFrom});</li>
 * <li>the pass bails (prunes nothing) when a live form names a runtime
 * {@code load}/{@code require} -- loaded code can call anything by name. The CLI
 * additionally skips the pass under {@code --dynamic} (late binding can resolve any name
 * at runtime) and {@code --no-prune}.</li>
 * </ul>
 *
 * The documented limitation of the carve-out: a program that forges a library function's
 * qualified name at runtime from computed strings and invokes it through the eval family
 * ({@code eval}/{@code apply}/computed {@code fboundp}) gets the ordinary "undefined
 * function" error for a pruned function; compile with {@code --dynamic} (or
 * {@code --no-prune}) to keep every library definition.
 *
 * <p>
 * Analysis runs on a {@link PackageResolver#resolveProgram(List) resolved} copy of the
 * program (index-aligned 1:1) so user-source spellings ({@code in-package}, nicknames,
 * bare exported names) -- and the definition names themselves -- read as the canonical
 * ones; forms are removed from the pre-resolution list, so surviving forms stay
 * byte-identical (the resolver fixed-point invariants of the library sources are
 * untouched). The one structural change is that a top-level {@code progn}/{@code
 * eval-when} a macro produced is spliced first, which every backend does anyway as the
 * first step of {@code compile()}. The interpreter path is unaffected: it lazy-loads
 * libraries whole at runtime, where nothing is pruned.
 */
public final class LibraryDefunPruner {

	private LibraryDefunPruner() {
	}

	/**
	 * A pruned program.
	 *
	 * @param whole the top-level forms without the library definitions nothing reaches,
	 * each definition of the program's own taken for live
	 * @param live those without the program's own dead definitions either, and what only
	 * they reach; {@code null} where it has none
	 */
	public record Pruned(List<LispVal> whole, @Nullable List<LispVal> live) {

		/** The program without anything dead, its own definitions included. */
		public List<LispVal> reached() {
			return this.live != null ? this.live : this.whole;
		}

	}

	/**
	 * Drops the definitions unreachable from the program. Both of the answer's programs
	 * are the program unchanged when nothing can be pruned (no definition, or a live form
	 * names {@code load} or {@code require}).
	 * @param program the top-level forms, after load inlining, user-macro expansion and
	 * every library splice pre-pass
	 * @return the program with unreachable definitions removed
	 */
	public static Pruned prune(List<LispVal> program) {
		return prune(program, null);
	}

	/**
	 * What nothing live reaches of the program and of the systems it loads, dropped ahead
	 * of the library splices: each splices what the program names, and an evaluator's
	 * references are every function there is, so a dead definition would put them in the
	 * program as roots. The bundled libraries' definitions are {@link #prune(List)}'s,
	 * and so is what this cannot judge: a shim, whose definitions the splices look for,
	 * and a system's {@code defstruct}.
	 * @param program the top-level forms, after load inlining and user-macro expansion
	 * @param macros the macros the expansion consumed: an evaluator can run one, and what
	 * its expander calls is spelled nowhere else
	 * @return the program without them, its system brackets kept
	 */
	public static Pruned pruneAhead(List<LispVal> program, UserMacroRows macros) {
		return prune(program, macros);
	}

	private static Pruned prune(List<LispVal> program, @Nullable UserMacroRows macros) {
		boolean ahead = macros != null;
		// A macro-produced top-level (progn (defun ...) ...) hides its definitions from
		// this pass -- definitionName returns null for a progn, so the whole block is a
		// root. Every backend flattens progn/locally/eval-when as the first step of
		// compile(), so flattening here only makes the pruner see the same top level the
		// backends do. A program with nothing to splice comes back unchanged.
		List<LispVal> flattened = LispMacroExpander.flattenTopLevel(program);
		List<LispVal> forms = flattened;
		Provenance provenance = Provenance.scan(forms);
		Predicate<String> bundled = ahead ? name -> false : BundledDefinitions::defines;
		if (!provenance.hasSystems() && !hasBundledDefinition(forms, bundled) && !hasBundledDefstruct(forms)
				&& forms.stream().noneMatch(OwnDefinitions::isDefinition)) {
			// Nothing this pass could remove. Return the caller's list, not the flattened
			// copy.
			return new Pruned(program, null);
		}
		// A runtime load/require (a non-literal one the LoadInliner could not inline)
		// can call any function by name, so reachability is unknowable: keep everything
		// except the markers, which are this pass's own bookkeeping. One in a dead
		// definition loads nothing, so the live forms are asked, below.
		List<LispVal> whole = ahead ? program : provenance.withoutMarkers(forms);
		// Analyze a resolved copy (index-aligned 1:1 with the original) so user-source
		// spellings match the definitions' canonical names. A resolution error is not
		// this pass's to report: the compiler runs the identical resolution first thing.
		PackageResolver resolver = new PackageResolver();
		List<LispVal> resolved;
		List<LispVal> rows = macros == null ? List.of() : EvalReferences.macroRows(forms, macros);
		try {
			resolved = resolver
				.resolveProgram(rows.isEmpty() ? forms : Stream.concat(forms.stream(), rows.stream()).toList());
			rows = List.copyOf(resolved.subList(forms.size(), resolved.size()));
			resolved = resolved.subList(0, forms.size());
		}
		catch (LispPackageException ex) {
			return new Pruned(whole, null);
		}
		// A BUNDLED library's defstruct is expanded into its generated defuns HERE,
		// before reachability, so each one prunes individually -- as a whole form it
		// would be a root, and a root that spells every accessor. A %struct-definition
		// marker rides in the stream in its place: the compilers consume it to re-run
		// the expansion's registration side effects (setf places, the struct
		// layout/predicate registrations) against their own state. Third-party
		// defstructs stay on the Candidates keyed-unit path (their defmethod
		// specializer gate reads the un-expanded form), and user defstructs stay on the
		// compilers' expansion (which alone has the program's export oracle at the
		// right time).
		BundledStructs structs = ahead ? null : BundledStructs.expand(forms, resolved, provenance, resolver);
		if (structs != null) {
			forms = structs.forms();
			resolved = structs.resolved();
			provenance = Provenance.scan(forms);
			Set<String> generated = structs.definedNames();
			bundled = bundled.or(generated::contains);
		}
		// Stage A of the bzip2-tree elimination: fold case/ecase arms no possible
		// subject value can reach OUT of third-party definitions, BEFORE reference
		// collection -- a folded arm's references never anchor a definition. Runs only
		// under this pass's own guards (not --dynamic/--no-prune, no surviving runtime
		// load), which are exactly the carve-outs its own soundness needs.
		if (!ahead && provenance.hasSystems()) {
			ConstantCaseArmPruner.Result folded = ConstantCaseArmPruner.fold(forms, resolved,
					provenance::isPrunableSystem);
			forms = folded.forms();
			resolved = folded.resolved();
		}
		// Definition names come from the RESOLVED copy: a bundled library form is a
		// resolver fixed point and reads the same either way, but a third-party
		// (defun scan ...) under (in-package :cl-ppcre) is only CL-PPCRE:SCAN there --
		// which is also the spelling every reference to it resolves to.
		Map<String, List<Integer>> defsByName = new HashMap<>();
		Map<Integer, List<String>> keysByIndex = new HashMap<>();
		Set<String> thirdParty = new HashSet<>();
		Map<String, List<String>> classesByMember = new HashMap<>();
		Set<String> protocolHeads = ahead ? Set.of() : BundledDefinitions.protocolHeads(resolved);
		List<LispVal> analyzed = resolved;
		Provenance origins = provenance;
		OwnDefinitions ownDefinitions = OwnDefinitions.of(resolved,
				i -> !origins.isMarker(i) && !origins.insideSystem(i), bundled);
		// The forms the third-party rules cover: a system's, and the program's own.
		IntPredicate traced = i -> origins.isPrunableSystem(i) && !(ahead && origins.isShim(i))
				|| ownDefinitions.holds(i);
		Candidates closCandidates = Candidates.collect(resolved,
				i -> traced.test(i)
						|| !protocolHeads.isEmpty() && protocolHeads.contains(BundledDefinitions.head(analyzed.get(i))),
				i -> ahead || ownDefinitions.holds(i), ahead);
		for (int i = 0; i < resolved.size(); i++) {
			List<String> keys;
			String name = BundledDefinitions.definitionName(resolved.get(i));
			List<String> printerKeys = structs == null ? null : structs.printerKeysAt(i);
			if (printerKeys != null) {
				// A bundled struct's generated print-object method: keyed under the
				// struct's CONSTRUCTORS, so it lives exactly when an instance of that
				// struct can exist. Without it the method is a nameless root and anchors
				// its printer defun -- and through it the accessors it reads -- in every
				// program that splices the library, whether or not it ever builds one.
				keys = printerKeys;
			}
			else if (name != null) {
				boolean byThirdPartyRules = traced.test(i);
				if (!byThirdPartyRules && !bundled.test(name)) {
					continue;
				}
				if (byThirdPartyRules) {
					if (!hasPrunableInitform(resolved.get(i))) {
						continue;
					}
					thirdParty.add(name);
				}
				// A generated %setf- writer of a bundled typed-vector struct is also
				// keyed under its accessor: (setf (acc x) v) and #'(setf acc) spell only
				// ACC textually -- the %setf-acc call is synthesized after this pass.
				keys = structs != null ? structs.keysFor(name) : List.of(name);
			}
			else {
				List<String> conditionKeys = traced.test(i) ? null : bundledConditionKeys(resolved.get(i), bundled);
				if (conditionKeys != null) {
					keys = conditionKeys;
				}
				else {
					keys = closCandidates.keysAt(i);
					if (keys == null) {
						continue;
					}
					if (ownDefinitions.holds(i)) {
						keys = Stream.concat(keys.stream(), OwnDefinitions.writerNames(resolved.get(i)).stream())
							.toList();
					}
					thirdParty.addAll(keys);
				}
			}
			for (String key : keys) {
				defsByName.computeIfAbsent(key, k -> new ArrayList<>()).add(i);
			}
			keysByIndex.put(i, keys);
			List<String> classNames = LispMacroExpander.classDefinedNames(resolved.get(i));
			if (classNames != null) {
				classesByMember.computeIfAbsent(LispSymbol.memberName(classNames.get(0)), k -> new ArrayList<>())
					.addAll(PackageRegistry.spellings(classNames.get(0)));
			}
		}
		if (defsByName.isEmpty() && closCandidates.methodGates().isEmpty()) {
			return new Pruned(whole, null);
		}
		Set<String> exact = new HashSet<>(defsByName.keySet());
		for (MethodGates gates : closCandidates.methodGates().values()) {
			exact.addAll(gates.allGateNames());
			thirdParty.addAll(gates.genericNames());
		}
		Prunable prunable = Prunable.of(exact, bundled, thirdParty, classesByMember, NameTemplates.of(resolved));
		// A candidate outside a third-party system is rontolisp's own Lisp, or the
		// program's. The table of the systems is made for the program.
		Prunable inOwnLisp = prunable.inOwnLisp();
		IntFunction<Prunable> namesAt = i -> {
			if (AsdfRuntimeLibrary.isRegistry(analyzed.get(i))) {
				return AsdfRuntimeLibrary.registersFunctionNames(analyzed.get(i)) ? prunable : inOwnLisp;
			}
			return origins.isShim(i) || !origins.isPrunableSystem(i) && !ownDefinitions.holds(i)
					&& (keysByIndex.containsKey(i) && LispMacroExpander.deftypeDefinedNames(analyzed.get(i)) == null
							|| closCandidates.methodGates().containsKey(i)) ? inOwnLisp : prunable;
		};
		// Fixpoint from the roots (every top-level form that is not a prunable
		// definition): a definition is kept iff its name is referenced from a kept form,
		// transitively; a defmethod is kept iff its gates are satisfied (see
		// MethodGates).
		Map<String, List<Integer>> methodsByGateName = new HashMap<>();
		for (Map.Entry<Integer, MethodGates> method : closCandidates.methodGates().entrySet()) {
			for (String gateName : method.getValue().allGateNames()) {
				methodsByGateName.computeIfAbsent(gateName, k -> new ArrayList<>()).add(method.getKey());
			}
		}
		Reach reach = new Reach();
		if (ahead) {
			// What reads a text or interns a name may be in a library still to come.
			reach.nameByAnyString();
		}
		Set<String> live = reach.live;
		References roots = new References();
		Set<Integer> scanned = new HashSet<>();
		Set<Integer> keptMethods = new HashSet<>();
		// Stage B state: typecase arms gated on an instantiator (see GatedArm).
		Map<String, List<GatedArm>> armsByGate = new HashMap<>();
		List<GatedArm> allArms = new ArrayList<>();
		Map<String, List<String>> instantiatorGates = closCandidates.instantiatorGates();
		List<GatedArm> rootArms = new ArrayList<>();
		for (int i = 0; i < resolved.size(); i++) {
			// A %struct-definition marker is this pass's own bookkeeping: it spells the
			// struct's slot names and initforms, and scanning it would anchor exactly
			// the generated defuns the expansion made prunable. It is kept in the
			// output (the compilers consume it) but contributes no references.
			if (!keysByIndex.containsKey(i) && !closCandidates.methodGates().containsKey(i) && !provenance.isMarker(i)
					&& !isDeclamation(resolved.get(i)) && !isComponentImport(resolved.get(i))
					&& LispMacroExpander.structDefinitionPayload(resolved.get(i)) == null) {
				GateContext ctx = gateContext(i, provenance, instantiatorGates);
				roots.addAll(referencesOf(resolved.get(i), namesAt.apply(i), ctx));
				if (ctx != null) {
					rootArms.addAll(ctx.collected);
				}
			}
		}
		// %make-broadcast-stream is reached from a call the expression compilers
		// SYNTHESIZE (LispMacroExpander.expandMakeBroadcastStream) and from the
		// #'make-broadcast-stream wrapper they inject, so the reference this walk looks
		// for does not exist yet; %write-to-string-keyed is reached from the
		// #'write-to-string wrapper alone. Root each on the same surface form
		// LispPreludeLibrary selects it by, or the tree-shaker drops the very entry that
		// pass just spliced.
		// uiop:with-temporary-file's two expansion callees are the same case: the macro
		// expands inside the expression compilers, after this walk, as
		// print-unreadable-object does onto %printed-type-name.
		// %stream-target is the same case twice over: both compile-path stream seams
		// insert the call inside the expression compilers, and gray.lisp's dispatch
		// helpers -- which call it -- are spliced after this walk.
		// %print-cased is reached from the printing operators, rewritten onto it inside
		// the expression compilers as well; its case-fold and re-basing leaves are
		// reached from the walk's %pc-fold / %pc-radixed primitives, lowered there too
		// (LispMacroExpander.expandPrintCasedLeaf), and %decimal-text from ~D's
		// %decimal-piece / %decimal-princ (expandDecimalLeaf). Its readable half is
		// reached from the %pc-raw / %pc-leaf / %pc-instance-check leaves and
		// print-unreadable-object (LispMacroExpander.expandPrintReadableLeaf).
		// %make-array-et is reached from make-array's runtime-:element-type lowering,
		// which also runs inside the expression compilers.
		// %call-with-input / %call-with-output are reached from uiop:with-input's /
		// uiop:with-output's expansions the same way.
		//
		// The surface facts are read off the LIVE forms, not the whole spliced program:
		// a library splices whole, so a dead library defun spelling, say,
		// *error-output* would otherwise root %stream-target -- whose computed funcall
		// then switches the JVM eval runtime on -- in a program that can never build a
		// stream (every lowered Scheme program did: 74 KB of class for a lone display).
		// Each check is monotonic in the forms it reads, so a fixpoint over the walk
		// below is exact: see rootSynthesized.
		reach.addAll(roots);
		// A component bracket is lowered by the backends to calls of the ASDF runtime.
		if (forms.stream().anyMatch(SplicedComponentGroups::isComponentMarker)) {
			reach.addAll(SplicedComponentGroups.LOWERING_TARGETS);
		}
		registerArms(rootArms, Set.of(), armsByGate, allArms, reach);
		// A defmethod with no gate at all (an ungated method on a protocol name with no
		// prunable specializer) is a root: kept and scanned like any other root form.
		for (Map.Entry<Integer, MethodGates> method : closCandidates.methodGates().entrySet()) {
			if (method.getValue().satisfiedBy(live) && keptMethods.add(method.getKey())) {
				enqueueReferences(resolved.get(method.getKey()), namesAt.apply(method.getKey()), reach, Set.of(),
						gateContext(method.getKey(), provenance, instantiatorGates), armsByGate, allArms);
			}
		}
		// the synthesized entries rooted so far: a fact the live forms showed stays shown
		Set<String> rooted = new HashSet<>();
		// The live forms' facts are read once and grow as forms go live (rootSynthesized)
		LispPreludeLibrary.Spellings spelled = LispPreludeLibrary.Spellings.among(SymbolCensus.of(resolved), true);
		LateHelpers helpers = LateHelpers.of(resolved, defsByName.keySet());
		PackageWalks walks = new PackageWalks(
				keysByIndex.entrySet()
					.stream()
					.filter(definition -> origins.isShim(definition.getKey())
							|| ownDefinitions.holds(definition.getKey()))
					.flatMap(definition -> definition.getValue().stream())
					.collect(Collectors.toSet()),
				defsByName.keySet()
					.stream()
					.filter(name -> thirdParty.contains(name) && !isRuntimePackage(name))
					.collect(Collectors.groupingBy(name -> {
						PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(name);
						return qualified == null ? "" : canonicalOrElse(resolver, qualified.pkg());
					}, Collectors.toSet())),
				resolver);
		ComputedTypes computedTypes = new ComputedTypes(closCandidates.types(), resolved);
		List<LispVal> stood = forms;
		Supplier<List<LispVal>> surviving = () -> {
			List<LispVal> out = new ArrayList<>(stood.size());
			boolean rewritten = survivors(stood, analyzed, origins, ahead, keysByIndex, live, closCandidates,
					keptMethods, traced, allArms, out);
			return out.size() != stood.size() || rewritten ? out : ahead || stood == flattened ? program : stood;
		};
		// Every definition of the program a root, its methods whatever they specialize
		// on.
		Runnable rootOwn = () -> ownDefinitions.forEach(index -> {
			reach.addAll(keysByIndex.getOrDefault(index, List.of()));
			if (closCandidates.methodGates().containsKey(index) && keptMethods.add(index)) {
				enqueueReferences(analyzed.get(index), prunable, reach);
			}
		});
		// Two answers of one walk: what is reached without the program's own dead
		// definitions, then what with them.
		List<LispVal> reached = null;
		boolean[] walkedLive = new boolean[resolved.size()];
		boolean grows = true;
		while (grows) {
			while (!reach.queue.isEmpty()) {
				String name = reach.queue.remove();
				List<Integer> indexes = defsByName.get(name);
				if (indexes != null) {
					for (int index : indexes) {
						if (scanned.add(index)) {
							// A kept form's references go live -- except a CLOS
							// definition's OWN keys: its header spells its class name and
							// accessors, and counting those as references would satisfy
							// its
							// own instantiator gate (an accessor-kept class would read as
							// instantiable). References BETWEEN forms (a superclass list,
							// an
							// :include parent, a specializer) are not the form's own keys
							// and still count.
							List<String> ownKeys = closCandidates.keysAt(index);
							enqueueReferences(resolved.get(index), namesAt.apply(index), reach,
									ownKeys == null ? Set.of() : Set.copyOf(ownKeys),
									gateContext(index, provenance, instantiatorGates), armsByGate, allArms);
						}
					}
				}
				List<Integer> gated = methodsByGateName.get(name);
				if (gated != null) {
					for (int index : gated) {
						MethodGates gates = closCandidates.methodGates().get(index);
						if (gates != null && !keptMethods.contains(index) && gates.satisfiedBy(live)) {
							keptMethods.add(index);
							enqueueReferences(resolved.get(index), namesAt.apply(index), reach, Set.of(),
									gateContext(index, provenance, instantiatorGates), armsByGate, allArms);
						}
					}
				}
				List<GatedArm> armsOpened = armsByGate.get(name);
				if (armsOpened != null) {
					for (GatedArm arm : armsOpened) {
						openArm(arm, reach);
					}
				}
			}
			List<LispVal> newForms = newlyLive(resolved, keysByIndex, closCandidates, provenance, scanned, keptMethods,
					walkedLive);
			if (!rows.isEmpty() && runsForms(SymbolCensus.apart(newForms))) {
				rows.forEach(row -> enqueueReferences(row, prunable, reach));
				newForms.addAll(rows);
				rows = List.of();
			}
			spelled.add(newForms);
			if (spelled.spellsMember(LispNames.LOAD, LispNames.REQUIRE)) {
				return new Pruned(whole, reached);
			}
			grows = !ahead && rootSynthesized(newForms, reach, rooted, spelled, helpers);
			Set<String> arriving = walks.reachedBy(newForms);
			SymbolCensus census = SymbolCensus.apart(newForms);
			Set<String> literals = new HashSet<>();
			if (ownDefinitions.arriveFrom(census, literals, ahead)) {
				rootOwn.run();
				grows = true;
			}
			reach.nameByStrings(census, literals, prunable.templates());
			for (String literal : literals) {
				addAll(prunable.thirdPartyByMember().get(LispSymbol.memberName(literal)), arriving);
				References named = new References();
				collectReferences(new LispString(literal), prunable, named);
				arriving.addAll(named.byString);
			}
			computedTypes.scan(newForms);
			if (reach.anyString) {
				arriving.addAll(computedTypes.asked());
			}
			reach.addAll(arriving);
			grows |= !reach.queue.isEmpty();
			if (!grows && reached == null && ownDefinitions
				.anyIndex(index -> isDead(index, keysByIndex, live, closCandidates, keptMethods))) {
				reached = surviving.get();
				rootOwn.run();
				grows = true;
			}
		}
		return new Pruned(surviving.get(), reached);
	}

	private static boolean isDead(int index, Map<Integer, List<String>> keysByIndex, Set<String> live,
			Candidates closCandidates, Set<Integer> keptMethods) {
		List<String> keys = keysByIndex.get(index);
		return keys != null ? keys.stream().noneMatch(live::contains)
				: closCandidates.methodGates().containsKey(index) && !keptMethods.contains(index);
	}

	/**
	 * Adds the forms of the program that stay, given what is live.
	 * @param out receives them
	 * @return whether one of them is not the form that stood there
	 */
	private static boolean survivors(List<LispVal> forms, List<LispVal> resolved, Provenance provenance, boolean ahead,
			Map<Integer, List<String>> keysByIndex, Set<String> live, Candidates closCandidates,
			Set<Integer> keptMethods, IntPredicate traced, List<GatedArm> allArms, List<LispVal> out) {
		// An arm still closed at the end never runs (no instantiator of its head is
		// live): delete it from its surviving form, because its body may name pruned
		// definitions that would no longer compile.
		Map<Integer, List<LispCons>> closedArmsByForm = new HashMap<>();
		for (GatedArm arm : allArms) {
			if (!arm.open) {
				closedArmsByForm.computeIfAbsent(arm.formIndex, k -> new ArrayList<>()).add(arm.clause);
			}
		}
		boolean rewritten = false;
		for (int i = 0; i < forms.size(); i++) {
			if (provenance.isMarker(i)) {
				if (ahead) {
					out.add(forms.get(i));
				}
				continue;
			}
			if (isDead(i, keysByIndex, live, closCandidates, keptMethods)) {
				// A DROPPED third-party defstruct leaves its %struct-definition marker
				// behind (no generated defuns -- the struct is dead): the compilers'
				// re-resolution replays the pruned program in a fresh registry, and the
				// defpackage forms the pruner always keeps may import the struct's SLOT
				// names (quri.uri.http imports quri.uri's scheme/port) -- names only the
				// defstruct's evaluation would have interned. Resolving the marker's
				// payload mints them exactly as evaluating the defstruct would have,
				// while expandTopLevelDefinitions re-runs only the registration side
				// effects (the generated forms are discarded) and the emitted program is
				// byte-identical to dropping the form outright.
				if (traced.test(i) && forms.get(i) instanceof LispCons original
						&& LispMacroExpander.defstructDefinedNames(original) != null) {
					out.add(LispMacroExpander.structDefinitionMarker(original));
					rewritten = true;
				}
				continue;
			}
			List<LispCons> closedArms = closedArmsByForm.get(i);
			if (closedArms == null) {
				out.add(forms.get(i));
			}
			else {
				Set<LispCons> dead = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
				dead.addAll(closedArms);
				out.add(ConstantCaseArmPruner.FormRewriter.withoutArmsParallel(forms.get(i), resolved.get(i), dead));
				rewritten = true;
			}
		}
		return rewritten;
	}

	/**
	 * The prelude entries reached only from calls the expression compilers synthesize
	 * after this pass (see the comment at the walk's roots): each is selected by a
	 * surface fact of the program ({@link LispPreludeLibrary#referencedBySurfaceForm}).
	 */
	private static final List<String> SYNTHESIZED_ENTRIES = List.of(LispNames.MAKE_BROADCAST_STREAM_INTERNAL,
			LispNames.TEMP_FILE_NAME, LispNames.DESCRIBE_OBJECT_DEFAULT_INTERNAL, LispNames.DELETE_FILE_IF_EXISTS,
			LispNames.STREAM_TARGET, LispNames.PRINT_CASED_INTERNAL, LispNames.PRINT_CASE_FOLD_INTERNAL,
			LispNames.PRINT_RADIXED_INTERNAL, LispNames.DECIMAL_TEXT_INTERNAL, LispNames.PRINT_NOT_READABLE_INTERNAL,
			LispNames.PRINT_READABLE_RAW_INTERNAL, LispNames.PRINT_READABLE_LEAF_INTERNAL,
			LispNames.PRINT_READABLE_INSTANCE_INTERNAL, LispNames.MAKE_ARRAY_ET_INTERNAL,
			LispNames.MAKE_ARRAY_ET_FP_INTERNAL, LispNames.SIZED_SEQUENCE_INTERNAL,
			LispNames.SYMBOL_IN_PACKAGE_INTERNAL, LispNames.MAKE_HASH_TABLE_BY_TEST_INTERNAL,
			LispNames.FUNCTION_NAME_INTERNAL, LispNames.FDEFINITION_INTERNAL, LispNames.FMAKUNBOUND_INTERNAL,
			LispNames.RUNTIME_PACKAGES_INTERNAL, LispNames.DO_SYMBOLS_LIST_INTERNAL,
			LispNames.PACKAGE_SYMBOLS_WHERE_INTERNAL, LispNames.RUNTIME_MEMBER_FIND_INTERNAL,
			LispNames.RUNTIME_MEMBER_STATUS_INTERNAL, LispNames.RUNTIME_MEMBER_INTERN_INTERNAL,
			LispNames.RUNTIME_PACKAGE_READS_P_INTERNAL, LispNames.RUNTIME_PACKAGE_OP_INTERNAL,
			LispNames.RUNTIME_EXPORT_OP_INTERNAL, LispNames.REQUIRE_PACKAGES_INTERNAL,
			LispNames.REQUIRE_SYMBOLS_INTERNAL, LispNames.USE_PACKAGE_INTERNAL,
			LispNames.PACKAGE_ITERATOR_ENTRIES_INTERNAL, LispNames.NO_SUCH_PACKAGE_INTERNAL,
			LispNames.CALL_WITH_INPUT_INTERNAL, LispNames.CALL_WITH_OUTPUT_INTERNAL,
			LispNames.FILE_STREAM_REGISTER_INTERNAL, LispNames.FILE_STREAM_RETYPE_INTERNAL,
			LispNames.OPEN_ELEMENT_ENTRY_INTERNAL, LispNames.FILE_STREAM_ELEMENT_TYPE_INTERNAL,
			LispNames.FILE_STREAM_FORGET_INTERNAL, LispNames.WIDE_READ_BYTE_INTERNAL,
			LispNames.WIDE_WRITE_BYTE_INTERNAL, LispNames.WIDE_ELEMENTS_INTERNAL,
			LispNames.WIDE_POSITION_OCTETS_INTERNAL, LispNames.CHARACTER_STREAM_P_INTERNAL,
			LispNames.CHECK_SEQUENCE_BOUNDS_INTERNAL, LispNames.WRITE_TO_STRING_KEYED_INTERNAL,
			LispNames.READ_FROM_STRING_FULL_INTERNAL, LispNames.READ_LINE_FULL_INTERNAL, LispNames.LOAD_SOURCE_INTERNAL,
			LispNames.READ_SUPPRESSED_INTERNAL, LispNames.READ_GUARDED_INTERNAL, LispNames.RD_EVALUATE_INTERNAL,
			LispNames.RD_EVALUATE_END_INTERNAL, LispNames.RT_PLAIN_P_INTERNAL, LispNames.RTR_READ_FROM_STRING,
			LispNames.RTR_END_OF, LispNames.STRING_LT, LispNames.MACRO_FUNCTION, LispNames.OPERATOR_FUNCTION_INTERNAL,
			LispNames.SET_MACRO_FUNCTION, LispNames.UNBIND_MACRO_INTERNAL, LispNames.SET_COMPILER_MACRO_FUNCTION,
			LispNames.WRITE, LispNames.FORMAT_DESTINATION_INTERNAL, LispNames.FORMAT_WRITE_INTERNAL,
			LispNames.PRINTED_TYPE_NAME_INTERNAL, LispNames.CHECK_FILE_STREAM_INTERNAL,
			LispNames.PHYSICAL_NAMESTRING_INTERNAL, LispNames.LOGICAL_PATHNAME_P_INTERNAL,
			LispNames.FILE_PATH_NAMESTRING_INTERNAL, LispNames.DEFAULTED_PATH_INTERNAL, LispNames.TRACE_LIST_INTERNAL,
			LispNames.TRACE_ON_INTERNAL, LispNames.TRACE_OFF_INTERNAL, LispNames.TRACE_OFF_ALL_INTERNAL,
			LispNames.TRACE_REFUSE_INTERNAL, LispNames.TRACE_DEFINED_INTERNAL, LispNames.PROCLAIM_CHECK_INTERNAL,
			LispNames.RANDOM_IN_INTERNAL);

	/**
	 * Roots every synthesized-call entry whose surface fact the forms kept SO FAR show,
	 * and answers whether one was added (the walk then runs again). Read off the live
	 * forms only -- the roots, the scanned definitions and the kept methods -- because a
	 * dead library definition's spelling says nothing about what the program can do.
	 * Every check is "some form spells X", monotonic in the forms, so iterating to the
	 * fixpoint roots exactly what a check over the final live set would. {@code spelled}
	 * keeps what the earlier rounds' live forms showed: this round hands it only the
	 * forms gone live since, so each walk of the program reads each form once.
	 * @param newForms the forms gone live since the last round, which {@code spelled}
	 * holds already
	 * @param spelled the live forms' facts so far
	 * @param helpers the definitions a backend chooses by their presence
	 */
	private static boolean rootSynthesized(List<LispVal> newForms, Reach reach, Set<String> rooted,
			LispPreludeLibrary.Spellings spelled, LateHelpers helpers) {
		boolean added = reach.addAll(helpers.reachedBy(newForms));
		// The run-time macro table is reached from _eval alone, by name.
		if (spelled.spellsMember(LispNames.EVAL, LispNames.COMPILE, LispNames.COERCE)) {
			added |= reach.addAll(EvalMacroRows.ENTRIES);
		}
		// one walk gathers the names every entry's fact asks of the live forms; a
		// (setf name) function is reached by that list, not by its own name
		for (List<String> entries : List.of(SYNTHESIZED_ENTRIES, LispPreludeLibrary.SETF_FUNCTIONS)) {
			for (String synthesized : entries) {
				// The surface check first: definedName answers only for an entry the
				// prelude defines.
				if (!rooted.contains(synthesized) && LispPreludeLibrary.referencedBySurfaceForm(synthesized, spelled)) {
					rooted.add(synthesized);
					added |= reach.add(LispPreludeLibrary.definedName(synthesized));
				}
			}
		}
		return added;
	}

	/**
	 * The forms gone live since the last round: the roots, the scanned definitions and
	 * the kept methods.
	 * @param walkedLive per form index: answered already
	 */
	private static List<LispVal> newlyLive(List<LispVal> resolved, Map<Integer, List<String>> keysByIndex,
			Candidates closCandidates, Provenance provenance, Set<Integer> scanned, Set<Integer> keptMethods,
			boolean[] walkedLive) {
		List<LispVal> newForms = new ArrayList<>();
		for (int i = 0; i < resolved.size(); i++) {
			boolean root = !keysByIndex.containsKey(i) && !closCandidates.methodGates().containsKey(i)
					&& !provenance.isMarker(i);
			if ((root || scanned.contains(i) || keptMethods.contains(i)) && !walkedLive[i]) {
				walkedLive[i] = true;
				newForms.add(resolved.get(i));
			}
		}
		return newForms;
	}

	/** Whether a form can run one the program holds as data, or reads. */
	private static boolean runsForms(SymbolCensus census) {
		return census.holdsMember(LispNames.EVAL, LispNames.COMPILE, LispNames.COERCE)
				|| EvalReferences.readsNames(census);
	}

	/**
	 * The definitions no call of the program spells and a backend chooses by their being
	 * there: dropped while a live form needs them, they would turn an answer into another
	 * with no undefined function to say so.
	 *
	 * @param values the defuns the function value of a stream operator calls
	 * ({@link BuiltinFunctionWrappers#valueHelpers}), of those the program defines
	 * @param strings whether an operator of the program makes a symbol of a string
	 * @param layout whether the program defines the pretty printer, which the renderer
	 * calls for a control string's pretty directives
	 */
	private record LateHelpers(Set<String> values, boolean strings, boolean layout) {

		static LateHelpers of(List<LispVal> resolved, Set<String> defined) {
			Set<String> values = BuiltinFunctionWrappers.valueHelpers(Set.of(LispNames.READ_CONDITION_NAMES));
			values.retainAll(defined);
			return new LateHelpers(values,
					!values.isEmpty() && RuntimeNameProducers.anySymbolBuilder(SymbolCensus.of(resolved)),
					defined.contains(FormatRenderer.PRETTY_LAYOUT));
		}

		Set<String> reachedBy(List<LispVal> forms) {
			Set<String> reached = new LinkedHashSet<>();
			if (!this.values.isEmpty()) {
				reached
					.addAll(BuiltinFunctionWrappers.valueHelpers(FunctionDesignators.valueNames(forms, this.strings)));
				reached.retainAll(this.values);
			}
			if (this.layout && FormatRenderer.spellsPrettyDirective(forms)) {
				reached.add(FormatRenderer.PRETTY_LAYOUT);
			}
			return reached;
		}
	}

	/**
	 * What the walks of a package's symbols refer to: {@code do-external-symbols},
	 * {@code loop}'s {@code being the symbols} and {@code apropos-list} hand the program
	 * symbols no form spells, which it calls or asks for their class. A walk that says
	 * its package refers to the symbols of that one, any other to every name here.
	 * @param names the names of the shims' definitions; one of a third-party system, or
	 * of rontolisp's libraries beside the program, a walk does not keep
	 * @param byPackage every definition's name by the package it is homed in: a
	 * {@code find-symbol}/{@code intern} of a computed name and a literal package keeps
	 * the definitions of that package alone (a library's dispatch table built by
	 * {@code def-...} macros, looked up by a name spelled in run-time data)
	 * @param packages the program's packages
	 */
	/**
	 * Whether a name is homed in the ASDF or UIOP runtime a program loads systems with:
	 * their own {@code find-symbol} of a computed name must not keep every runtime
	 * definition.
	 */
	private static boolean isRuntimePackage(String name) {
		PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(name);
		if (qualified == null) {
			return false;
		}
		String pkg = qualified.pkg();
		return pkg.equals("ASDF") || pkg.startsWith("ASDF/") || pkg.equals("UIOP") || pkg.startsWith("UIOP/")
				|| pkg.equals("RONTOLISP");
	}

	private static String canonicalOrElse(PackageResolver resolver, String pkg) {
		try {
			return resolver.canonicalPackageName(pkg);
		}
		catch (RuntimeException ex) {
			return pkg;
		}
	}

	private record PackageWalks(Set<String> names, Map<String, Set<String>> byPackage, PackageResolver packages) {

		Set<String> reachedBy(List<LispVal> forms) {
			Set<String> reached = new LinkedHashSet<>();
			if (!this.names.isEmpty() || !this.byPackage.isEmpty()) {
				for (LispVal form : forms) {
					LispTrees.anyCons(form, cell -> {
						reached.addAll(handedOutBy(cell));
						return false;
					});
				}
			}
			return reached;
		}

		/**
		 * Those of the names a package walk hands out that are a shim's or the program's.
		 */
		private Collection<String> retained(Collection<String> handed) {
			Set<String> kept = new LinkedHashSet<>(handed);
			kept.retainAll(this.names);
			return kept;
		}

		/**
		 * The names a walk hands out whose operator, or {@code loop} word, heads the
		 * cell.
		 */
		private Collection<String> handedOutBy(LispCons cell) {
			String head = memberName(cell);
			return switch (head) {
				// (do-symbols (var package result) ...)
				case LispNames.DO_SYMBOLS, LispNames.DO_EXTERNAL_SYMBOLS ->
					retained(symbolsOf(car(tail(car(tail(cell, 1)), 1)), LispNames.DO_EXTERNAL_SYMBOLS.equals(head)));
				case LispNames.DO_ALL_SYMBOLS, LispNames.WITH_PACKAGE_ITERATOR, LispNames.FIND_ALL_SYMBOLS,
						LispNames.APROPOS, LispNames.APROPOS_LIST ->
					this.names;
				// (loop ... being the external-symbols of package ...)
				case "BEING" -> {
					String symbols = memberName(tail(cell, 2));
					if (!EvalMacroRows.packageWalkWords().contains(symbols)) {
						yield Set.of();
					}
					String preposition = memberName(tail(cell, 3));
					boolean said = "OF".equals(preposition) || "IN".equals(preposition);
					yield retained(symbolsOf(said ? car(tail(cell, 4)) : null, symbols.startsWith("EXTERNAL")));
				}
				// (find-symbol computed-name literal-package): any symbol of the package
				// the computed name spells.
				case LispNames.FIND_SYMBOL -> computedLookup(cell);
				default -> Set.of();
			};
		}

		/**
		 * The definitions of the package a computed {@code find-symbol}/{@code intern}
		 * looks in; none for a literal name, which the exact-name rule already counts.
		 */
		private Collection<String> computedLookup(LispCons cell) {
			LispVal name = car(tail(cell, 1));
			if (name == null || name instanceof LispString || name instanceof LispCons quoted
					&& quoted.car() instanceof LispSymbol head && LispNames.isQuote(head)) {
				return Set.of();
			}
			LispVal designator = car(tail(cell, 2));
			String pkg = literalDesignator(designator);
			if (pkg == null && designator instanceof LispCons call && call.car() instanceof LispSymbol op
					&& LispNames.FIND_PACKAGE.equals(op.unqualifiedName())) {
				pkg = literalDesignator(car(call.cdr()));
			}
			if (pkg == null) {
				return Set.of();
			}
			try {
				return this.byPackage.getOrDefault(this.packages.canonicalPackageName(pkg), Set.of());
			}
			catch (LispPackageException ex) {
				return Set.of();
			}
		}

		/**
		 * The symbols of the package a walk says; every name here when it says none this
		 * compile knows.
		 */
		private Collection<String> symbolsOf(@Nullable LispVal designator, boolean external) {
			String name = literalDesignator(designator);
			if (name == null || this.packages.programHasLocalNicknames()) {
				return this.names;
			}
			try {
				return (external ? this.packages.externalSymbols(name) : this.packages.accessibleSymbols(name)).stream()
					.map(LispSymbol::name)
					.toList();
			}
			catch (LispPackageException ex) {
				return this.names;
			}
		}

		private static @Nullable String literalDesignator(@Nullable LispVal designator) {
			if (designator instanceof LispString name) {
				return name.value();
			}
			if (designator instanceof LispCons quote && quote.car() instanceof LispSymbol head
					&& LispNames.isQuote(head)) {
				return car(quote.cdr()) instanceof LispSymbol name ? name.memberName() : null;
			}
			return designator instanceof LispSymbol name && name.isKeyword() ? name.memberName() : null;
		}

		private static @Nullable LispVal tail(@Nullable LispVal list, int index) {
			LispVal rest = list;
			for (int i = 0; i < index && rest instanceof LispCons cell; i++) {
				rest = cell.cdr();
			}
			return rest;
		}

		private static @Nullable LispVal car(@Nullable LispVal list) {
			return list instanceof LispCons cell ? cell.car() : null;
		}

		/** The name of the symbol a list starts with, without its package; else empty. */
		private static String memberName(@Nullable LispVal list) {
			return car(list) instanceof LispSymbol symbol ? symbol.memberName() : "";
		}

	}

	/**
	 * The {@code deftype}s of the libraries whose absence changes an answer, where a run
	 * makes a type's name of data and no form spells it. {@code typep} signals that such
	 * a name is no type's, whether the program holds the definition or not, but
	 * {@code subtypep} answers that it cannot tell of a type without one, and
	 * {@code make-array} makes a general array of it.
	 */
	private static final class ComputedTypes {

		private final Set<String> types;

		private final List<LispVal> program;

		private boolean compared;

		private boolean stored;

		private @Nullable Set<String> elementTypes;

		ComputedTypes(Set<String> types, List<LispVal> program) {
			this.types = types;
			this.program = program;
		}

		void scan(List<LispVal> newForms) {
			if (!this.types.isEmpty() && !this.compared) {
				this.compared = LispMacroExpander.comparesAnyType(newForms);
				this.stored = this.stored || LispMacroExpander.callsMakeArrayWithAnyRuntimeElementType(newForms);
			}
		}

		Set<String> asked() {
			if (this.compared || !this.stored) {
				return this.compared ? this.types : Set.of();
			}
			if (this.elementTypes == null) {
				Set<String> names = new HashSet<>(LispMacroExpander.elementTypeAliases(this.program));
				names.retainAll(this.types);
				this.elementTypes = names;
			}
			return this.elementTypes;
		}

	}

	/** The gate-scan context for a form, or null when arm gating cannot apply to it. */
	private static @Nullable GateContext gateContext(int index, Provenance provenance,
			Map<String, List<String>> instantiatorGates) {
		if (instantiatorGates.isEmpty() || !provenance.isPrunableSystem(index)) {
			return null;
		}
		return new GateContext(index, instantiatorGates);
	}

	private static void registerArms(List<GatedArm> arms, Set<String> excludedOwnKeys,
			Map<String, List<GatedArm>> armsByGate, List<GatedArm> allArms, Reach reach) {
		for (GatedArm arm : arms) {
			arm.refs.removeAll(excludedOwnKeys);
			allArms.add(arm);
			if (arm.gateNames.stream().anyMatch(reach.live::contains)) {
				openArm(arm, reach);
			}
			else {
				for (String gate : arm.gateNames) {
					armsByGate.computeIfAbsent(gate, k -> new ArrayList<>()).add(arm);
				}
			}
		}
	}

	private static void openArm(GatedArm arm, Reach reach) {
		if (arm.open) {
			return;
		}
		arm.open = true;
		reach.addAll(arm.refs);
	}

	private static void enqueueReferences(LispVal form, Prunable prunable, Reach reach) {
		enqueueReferences(form, prunable, reach, Set.of(), null, new HashMap<>(), new ArrayList<>());
	}

	private static void enqueueReferences(LispVal form, Prunable prunable, Reach reach, Set<String> excludedOwnKeys,
			@Nullable GateContext ctx, Map<String, List<GatedArm>> armsByGate, List<GatedArm> allArms) {
		References refs = referencesOf(form, prunable, ctx);
		refs.removeAll(excludedOwnKeys);
		reach.addAll(refs);
		if (ctx != null) {
			registerArms(ctx.collected, excludedOwnKeys, armsByGate, allArms, reach);
		}
	}

	/**
	 * What a top-level form refers to. The record of what a compound type specifier
	 * expands to refers to what the expansion adds to the specifier, whose own names the
	 * form that spells it refers to: any list headed by the name of such a type is
	 * recorded, a call or a binding of that name with its code for the arguments.
	 */
	private static References referencesOf(LispVal form, Prunable prunable, @Nullable GateContext ctx) {
		References refs = new References();
		if (LispMacroExpander.deftypeInstanceDeclamation(form) instanceof LispCons instance
				&& instance.cdr() instanceof LispCons payload) {
			collectReferences(payload.cdr(), prunable, refs, null);
			References spelled = new References();
			collectReferences(payload.car(), prunable, spelled, null);
			refs.removeAll(spelled.bySymbol);
			refs.removeAll(spelled.byString);
			return refs;
		}
		collectReferences(form, prunable, refs, ctx);
		return refs;
	}

	/**
	 * The definitions a form refers to: those its symbols name, and those its strings do,
	 * for which a run has to make a name of a string.
	 */
	private static final class References {

		final Set<String> bySymbol = new LinkedHashSet<>();

		final Set<String> byString = new LinkedHashSet<>();

		void addAll(References references) {
			this.bySymbol.addAll(references.bySymbol);
			this.byString.addAll(references.byString);
		}

		void removeAll(Set<String> names) {
			this.bySymbol.removeAll(names);
			this.byString.removeAll(names);
		}

	}

	/**
	 * The names gone live, and those of them whose definitions are still to be read. One
	 * that only strings spell waits for a live form that can make it of a string: nothing
	 * else leads from a string to a function, and the {@code "read"} of a keyword, of a
	 * method's name or of a message is data.
	 */
	private static final class Reach {

		final Set<String> live = new HashSet<>();

		final Deque<String> queue = new ArrayDeque<>();

		/** The names strings alone spell, while a run cannot make any it is given. */
		private final Set<String> spelled = new LinkedHashSet<>();

		/** The names it can make then: of a literal, or around one. */
		private final List<Pattern> made = new ArrayList<>();

		private boolean anyString;

		boolean add(String name) {
			return this.live.add(name) && this.queue.add(name);
		}

		boolean addAll(Collection<String> names) {
			boolean added = false;
			for (String name : names) {
				added |= add(name);
			}
			return added;
		}

		void addAll(References references) {
			addAll(references.bySymbol);
			if (this.anyString) {
				addAll(references.byString);
			}
			else {
				this.spelled.addAll(references.byString);
			}
		}

		void nameByAnyString() {
			this.anyString = true;
			addAll(this.spelled);
			this.spelled.clear();
		}

		/**
		 * Takes what the forms gone live make of strings. That is any name where one
		 * reads data, builds a symbol of a string this compile does not see, takes the
		 * host's data for a symbol or holds a piece of a control string that calls a
		 * function by its name. An {@code intern} or a {@code find-symbol} of a literal,
		 * or of a string put together around one ({@code clojure.lisp}'s of
		 * {@code c%NAME}), makes no other name.
		 * @param newForms the forms gone live
		 * @param literals receives the literals
		 * @param templates the names put together
		 */
		void nameByStrings(SymbolCensus newForms, Set<String> literals, NameTemplates templates) {
			boolean unseen = RuntimeNameProducers.anySymbolBuilderOfUnseenName(newForms, literals, call -> {
				Pattern template = templates.of(call);
				return template != null && this.made.add(template);
			});
			if (this.anyString) {
				return;
			}
			if (unseen || RuntimeNameProducers.anyNameResolvable(newForms::holds)
					|| FormatRenderer.mayCallByName(newForms.forms())
					|| newForms.holds(BoundaryType.S_EXPR.designator())) {
				nameByAnyString();
				return;
			}
			for (String literal : literals) {
				this.made.add(Pattern.compile(literal, Pattern.LITERAL | Pattern.CASE_INSENSITIVE));
			}
			this.spelled.stream().filter(this::isMade).forEach(this::add);
		}

		private boolean isMade(String name) {
			return this.made.stream()
				.anyMatch(
						names -> names.matcher(name).matches() || names.matcher(LispSymbol.memberName(name)).matches());
		}

	}

	/**
	 * Drops the {@code %begin-system}/{@code %end-system} provenance markers without
	 * pruning anything -- what the CLI runs instead of {@link #prune} under
	 * {@code --dynamic}/{@code --no-prune}, so those escape hatches emit exactly the
	 * artifact they emitted before the markers existed.
	 * @param program the top-level forms, after the splice chain
	 * @return the program with the markers removed (the same list when it has none)
	 */
	public static List<LispVal> stripSystemMarkers(List<LispVal> program) {
		return Provenance.scan(program).withoutMarkers(program);
	}

	/**
	 * Whether any top-level form defines a bundled library name. Bundled library forms
	 * are resolver fixed points, so this pre-check needs no resolution -- it only decides
	 * whether the pass has anything to do at all.
	 */
	private static boolean hasBundledDefinition(List<LispVal> forms, Predicate<String> bundled) {
		for (LispVal form : forms) {
			String name = BundledDefinitions.definitionName(form);
			if (name != null && bundled.test(name)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The packages whose top-level {@code defstruct}s this pass expands ahead of pruning
	 * (see {@link BundledStructs}) -- the bundled prunable libraries that own a package
	 * of their own. Membership is decided by the STRUCT NAME's package, the same
	 * name-not-origin philosophy the defun rule already has (a user defun named
	 * {@code linalg:norm} is prunable today); these packages are the libraries' reserved
	 * namespaces, so a user definition inside one is already library-space.
	 * json/url/prelude define their helpers in {@code rontolisp::}/{@code cl} and have no
	 * defstruct -- extend this set (never widen to {@code RONTOLISP}) if one ever gains a
	 * package and a record.
	 */
	private static final Set<String> BUNDLED_STRUCT_PACKAGES = Set.of(LispNames.TORCH_PKG, LispNames.LINALG_PKG,
			LispNames.VEC_PKG);

	/** The {@code defclass} option that injects the metaobject runtime. */
	private static final String METACLASS_OPTION = ":METACLASS";

	/**
	 * The {@code closer-mop} generics that runtime calls to define a class of a metaclass
	 * and to reach its slots, a {@code setf} function under its place's name. It is
	 * injected behind this pass, so no program spells the calls: they are those its
	 * source defines a system method of, read for the first program that needs them.
	 */
	private static final class MetaobjectGenerics {

		static final Set<String> NAMES = names();

		private static Set<String> names() {
			Set<String> names = new HashSet<>();
			for (List<LispVal> runtime : List.of(MopProtocol.forms(), SlotProtocol.forms())) {
				for (LispVal form : runtime) {
					String generic = Candidates.isOperatorForm(form, LispNames.DEFMETHOD)
							? LispMacroExpander.prunableGenericName(form) : null;
					if (generic != null && generic.startsWith(LispNames.CLOSER_MOP_PKG + ":")) {
						names.add(generic);
					}
				}
			}
			return Set.copyOf(names);
		}

	}

	/**
	 * Whether any top-level form is a bundled-library {@code defstruct} (a defstruct
	 * whose struct name lives in one of {@link #BUNDLED_STRUCT_PACKAGES}). Bundled
	 * library sources are canonical, so like {@link #hasBundledDefinition} this pre-check
	 * needs no resolution.
	 */
	private static boolean hasBundledDefstruct(List<LispVal> forms) {
		for (LispVal form : forms) {
			if (isBundledDefstruct(form)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isBundledDefstruct(LispVal form) {
		LispMacroExpander.StructDefinedNames summary = LispMacroExpander.defstructDefinedNames(form);
		if (summary == null) {
			return false;
		}
		if (BundledDefinitions.definesStruct(summary.structName())) {
			return true;
		}
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(summary.structName());
		return qn != null && BUNDLED_STRUCT_PACKAGES.contains(PackageRegistry.canonicalBuiltinName(qn.pkg()));
	}

	/**
	 * The early splice of the BUNDLED libraries' {@code defstruct}s: each one is expanded
	 * into the generated defuns the compilers would produce anyway
	 * ({@code LispMacroExpander.expandDefstruct} -- a defstruct has no backend codegen at
	 * all, {@code .kb/defstruct.md}), so every constructor, predicate, copier and
	 * accessor becomes an individually prunable definition instead of one unprunable
	 * root. A {@code (%struct-definition (defstruct ...))} marker takes the original
	 * form's place in BOTH the pre-resolution and the resolved list (index-aligned),
	 * because the expansion is not free-standing: the compilers must re-run its
	 * registration side effects against their own {@code structAccessors}/
	 * {@link ClosRegistry} state, and the marker is the bookkeeping that survives the
	 * cons-rebuilding passes in between ({@code expandTopLevelDefinitions} consumes it).
	 * The export oracle is this pass's resolver, which agrees with the compilers' (both
	 * are post-resolution resolvers of the same program), so the regenerated names match
	 * the spliced defuns exactly.
	 *
	 * <p>
	 * A defstruct the expansion cannot take (a malformed form, an {@code :include} parent
	 * outside the expanded set) stays an unexpanded root and the compilers report the
	 * real error. Third-party ({@code %begin-system}-bracketed) defstructs are never
	 * expanded here.
	 *
	 * @param forms the pre-resolution list with each bundled defstruct replaced by marker
	 * + generated defuns
	 * @param resolved the resolved twin, index-aligned
	 * @param definedNames every generated definition name (joins the bundled prunable set
	 * for this run)
	 * @param keyAliases generated {@code %setf-} writer name -> its keep-keys (the
	 * writer's own name plus the accessor whose synthesized call sites spell only the
	 * accessor)
	 * @param printerKeys index into {@code forms} of a generated {@code print-object}
	 * method -> the keep-keys gating it (its struct's constructors)
	 */
	private record BundledStructs(List<LispVal> forms, List<LispVal> resolved, Set<String> definedNames,
			Map<String, List<String>> keyAliases, Map<Integer, List<String>> printerKeys) {

		List<String> keysFor(String name) {
			List<String> aliased = this.keyAliases.get(name);
			return aliased != null ? aliased : List.of(name);
		}

		/**
		 * The keep-keys of the generated {@code print-object} method at this index, or
		 * null when the form is not one. A {@code (:print-object ...)} struct's method
		 * has no definition name of its own, so without this it would be a ROOT -- kept
		 * unconditionally, anchoring the printer defun and every accessor it reads. It is
		 * keyed under the struct's CONSTRUCTORS instead: the method can only ever apply
		 * to an instance, an instance can only come from a constructor call the reference
		 * scan sees, so a struct nothing builds takes its printer with it. Same soundness
		 * argument as {@code Candidates}' defmethod specializer gate, expressed with the
		 * keyed mechanism the bundled path already has.
		 * @param index the index into {@link #forms}
		 * @return the keep-keys, or null
		 */
		@Nullable List<String> printerKeysAt(int index) {
			return this.printerKeys.get(index);
		}

		@Nullable static BundledStructs expand(List<LispVal> forms, List<LispVal> resolved, Provenance provenance,
				PackageResolver resolver) {
			Set<Integer> targets = new HashSet<>();
			for (int i = 0; i < resolved.size(); i++) {
				if (!provenance.isMarker(i) && !provenance.insideSystem(i) && isBundledDefstruct(resolved.get(i))) {
					targets.add(i);
				}
			}
			if (targets.isEmpty()) {
				return null;
			}
			List<LispVal> outForms = new ArrayList<>(forms.size());
			List<LispVal> outResolved = new ArrayList<>(forms.size());
			Set<String> defined = new HashSet<>();
			Map<String, List<String>> aliases = new HashMap<>();
			Map<Integer, List<String>> printers = new HashMap<>();
			Map<String, Integer> accessors = new HashMap<>();
			ClosRegistry registry = new ClosRegistry();
			for (int i = 0; i < forms.size(); i++) {
				if (!targets.contains(i) || !(resolved.get(i) instanceof LispCons resolvedCons)
						|| !(forms.get(i) instanceof LispCons original)) {
					outForms.add(forms.get(i));
					outResolved.add(resolved.get(i));
					continue;
				}
				List<LispVal> generated;
				try {
					generated = LispMacroExpander.expandDefstruct(resolvedCons, accessors, registry,
							resolver::internedSpelling);
				}
				catch (RuntimeException ex) {
					// Not expandable here (e.g. an :include parent this pass has not
					// registered): keep the form as a root; the compilers -- which run
					// the same expansion -- report the real error.
					outForms.add(forms.get(i));
					outResolved.add(resolved.get(i));
					continue;
				}
				outForms.add(LispMacroExpander.structDefinitionMarker(original));
				outResolved.add(LispMacroExpander.structDefinitionMarker(resolvedCons));
				List<String> ctors = constructorNames(resolvedCons, generated);
				for (LispVal g : generated) {
					// The generated forms are canonical, so the same object serves both
					// lists (the resolver is a fixed point on them).
					int index = outForms.size();
					outForms.add(g);
					outResolved.add(g);
					String name = BundledDefinitions.definitionName(g);
					if (name != null) {
						defined.add(name);
						if (name.startsWith("%setf-")) {
							aliases.put(name, List.of(name, name.substring("%setf-".length())));
						}
					}
					else if (!ctors.isEmpty()) {
						// The generated print-object method -- the one nameless form the
						// expansion emits. Gated on the struct's constructors instead of
						// standing as a root; see printerKeysAt.
						printers.put(index, ctors);
					}
				}
			}
			return new BundledStructs(outForms, outResolved, Set.copyOf(defined), Map.copyOf(aliases),
					Map.copyOf(printers));
		}

		/**
		 * The struct's constructor names, in the canonical spelling the expansion just
		 * defined them under: the instantiator summary intersected with the names the
		 * expansion actually generated (which drops the struct name itself -- no defun is
		 * defined under it -- and the spelling the export oracle did not pick).
		 */
		private static List<String> constructorNames(LispCons defstruct, List<LispVal> generated) {
			LispMacroExpander.StructDefinedNames summary = LispMacroExpander.defstructDefinedNames(defstruct);
			if (summary == null) {
				return List.of();
			}
			Set<String> instantiators = Set.copyOf(summary.instantiatorNames());
			List<String> ctors = new ArrayList<>();
			for (LispVal g : generated) {
				String name = BundledDefinitions.definitionName(g);
				if (name != null && instantiators.contains(name)) {
					ctors.add(name);
				}
			}
			return List.copyOf(ctors);
		}
	}

	/**
	 * Whether a third-party definition may be dropped on the strength of its own body. A
	 * {@code defun} always may -- removing it can only ever produce the loud "undefined
	 * function" error the carve-out documents. A {@code defvar}/{@code defparameter}/
	 * {@code defconstant} may only when its initform cannot do anything but compute a
	 * value: dropping the definition drops the initform with it, and a third-party
	 * {@code (defvar *registered* (register-all-types))} whose VALUE nobody reads would
	 * lose the registration silently -- the one way this pass could produce wrong output
	 * instead of a loud error.
	 *
	 * <p>
	 * The judgment is syntactic and denies by default: a literal, a variable read, a
	 * {@code quote}, a readtable the form makes and fills itself, or a call to one of a
	 * small set of allocating/arithmetic operators with pure arguments. Measured over the
	 * vendored trees this keeps a handful of definitions that are in fact pure
	 * ({@code md5::*t*} builds its table with a {@code loop}) and costs none of the large
	 * wins -- the 61 dead {@code defconstant}s of the cl-postgres stack are literal
	 * integers. The bundled libraries keep the unconditional rule they were audited
	 * under.
	 */
	private static boolean hasPrunableInitform(LispVal form) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol op)
				|| !(cons.cdr() instanceof LispCons rest)) {
			return false;
		}
		if (LispNames.DEFUN.equals(op.name()) || LispNames.ASYNC_DEFUN_QUALIFIED.equals(op.name())) {
			return true;
		}
		// (defvar *x*) with no initform defines nothing to run.
		return !(rest.cdr() instanceof LispCons valueCell) || isPureValue(valueCell.car());
	}

	private static boolean isPureValue(LispVal form) {
		if (!(form instanceof LispCons cons)) {
			// A literal, or a symbol read (including nil/t and a keyword).
			return true;
		}
		if (!(cons.car() instanceof LispSymbol op) || !cons.isProperList()) {
			return false;
		}
		if (LispNames.isQuote(op.name()) || LispNames.FUNCTION.equals(op.name())) {
			return true;
		}
		if (LispNames.LET.equals(op.name())) {
			return makesReadtable(cons);
		}
		return PURE_INITFORM_OPERATORS.contains(op.unqualifiedName()) && pureArguments(cons.toList());
	}

	private static boolean pureArguments(List<LispVal> call) {
		for (int i = 1; i < call.size(); i++) {
			if (!isPureValue(call.get(i))) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Whether a {@code let} only makes readtables of its own, and gives those their macro
	 * characters: {@code (let ((rt (copy-readtable nil))) (set-dispatch-macro-character
	 * #\# #\@ #'f rt) rt)}. No reader has them before the variable's value does.
	 */
	private static boolean makesReadtable(LispCons let) {
		List<LispVal> parts = let.toList();
		if (parts.size() < 3 || !(parts.get(1) instanceof LispCons bindings) || !bindings.isProperList()) {
			return false;
		}
		Set<String> made = new HashSet<>();
		for (LispVal binding : bindings.toList()) {
			if (!(binding instanceof LispCons pair) || !pair.isProperList() || pair.toList().size() != 2
					|| !(pair.car() instanceof LispSymbol variable) || !(pair.toList().get(1) instanceof LispCons init)
					|| !init.isProperList() || !(init.car() instanceof LispSymbol copy)
					|| !LispNames.COPY_READTABLE.equals(copy.name()) || init.toList().size() > 2
					|| !pureArguments(init.toList())) {
				return false;
			}
			made.add(variable.name());
		}
		for (LispVal form : parts.subList(2, parts.size())) {
			if (isPureValue(form)) {
				continue;
			}
			if (!(form instanceof LispCons call) || !(call.car() instanceof LispSymbol op) || !call.isProperList()) {
				return false;
			}
			List<LispVal> arguments = call.toList();
			Integer readtable = READTABLE_ARGUMENT.get(op.name());
			if (readtable == null || arguments.size() <= readtable
					|| !(arguments.get(readtable) instanceof LispSymbol changed) || !made.contains(changed.name())
					|| !pureArguments(arguments)) {
				return false;
			}
		}
		return true;
	}

	/** The operators that change a readtable, by the place of the one they change. */
	private static final Map<String, Integer> READTABLE_ARGUMENT = Map.of(LispNames.SET_MACRO_CHARACTER, 4,
			LispNames.MAKE_DISPATCH_MACRO_CHARACTER, 3, LispNames.SET_DISPATCH_MACRO_CHARACTER, 4,
			LispNames.SET_SYNTAX_FROM_CHAR, 3);

	// Operators an initform may call and still be droppable: allocation, arithmetic,
	// comparison and non-destructive readers. Deliberately EXCLUDES anything that could
	// touch state a later form depends on -- setf/push/pushnew, I/O, funcall/apply, and
	// any call to a library-defined function (absent from this set by construction).
	private static final Set<String> PURE_INITFORM_OPERATORS = Set.of("LIST", "LIST*", "CONS", "VECTOR", "MAKE-ARRAY",
			"MAKE-HASH-TABLE", "MAKE-STRING", "MAKE-LIST", "APPEND", "REVERSE", "COPY-LIST", "COPY-SEQ", "COPY-TREE",
			"CONCATENATE", "SUBSEQ", "LENGTH", "IF", "AND", "OR", "NOT", "+", "-", "*", "/", "1+", "1-", "EXPT", "MOD",
			"REM", "FLOOR", "CEILING", "ROUND", "TRUNCATE", "FFLOOR", "FCEILING", "FROUND", "FTRUNCATE", "ABS", "MIN",
			"MAX", "SQRT", "ISQRT", "ASH", "LOGAND", "LOGIOR", "LOGXOR", "LOGNOT", "BYTE", "=", "/=", "<", ">", "<=",
			">=", "EQ", "EQL", "EQUAL", "EQUALP", "CODE-CHAR", "CHAR-CODE", "CHAR-INT", "CHAR", "COERCE", "STRING",
			"%STRING", "SYMBOL-NAME", "%SYMBOL-NAME", "CAR", "CDR", "FIRST", "REST", "NTH", "ELT", "AREF", "GETHASH",
			"NULL", "ZEROP", "PLUSP", "MINUSP");

	/**
	 * Whether the top-level form is what a {@code wit-import} is under
	 * {@code --component}. It binds names and calls none: its strings are the WIT
	 * document, the operations of the canonical ABI and the names it defines. The
	 * {@code "read"} of a stream is no {@code cl:read}: counted as one, it kept the
	 * reader wherever a library of the program spells it.
	 */
	private static boolean isComponentImport(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol op
				&& LispNames.COMPONENT_IMPORT.equals(op.memberName());
	}

	/**
	 * Whether the top-level form is a {@code declaim}, or a {@code proclaim} of a literal
	 * specifier. Both expand to {@code nil} on every backend, so nothing they name can be
	 * called through them -- yet an {@code (inline F)} / {@code (ftype (function ...) F)}
	 * specifier would otherwise anchor F as a root. The form itself STAYS in the program
	 * (a top-level {@code (declaim (special ...))} is read by
	 * {@code SpecialVarCollector}); only its symbol occurrences stop counting as
	 * references. The record of what a compound type specifier expands to is none: a test
	 * of the type calls what the expansion names
	 * ({@link LispMacroExpander#deftypeInstanceDeclamation(LispCons, LispVal)}).
	 */
	private static boolean isDeclamation(LispVal form) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol op)) {
			return false;
		}
		String member = op.unqualifiedName();
		return LispNames.DECLAIM.equals(member) && LispMacroExpander.deftypeDefinedNames(form) == null
				|| LispNames.PROCLAIM.equals(member) && LispMacroExpander.expandProclaim(cons) instanceof LispNil;
	}

	/**
	 * Which ASDF system each top-level form was spliced from, read from the
	 * {@code %begin-system}/{@code %end-system} brackets {@code LoadInliner} emits.
	 * Brackets nest with {@code :depends-on} and the innermost one wins, which is what
	 * tells a built-in system spliced as a dependency (usocket) from the system that
	 * depends on it.
	 *
	 * @param systemAt the innermost enclosing system name per index, {@code null} outside
	 * every bracket
	 * @param marker whether the form at that index is a bracket marker (dropped from the
	 * output)
	 * @param balanced whether every bracket was closed -- when it is not, provenance is
	 * discarded rather than guessed
	 */
	private record Provenance(@Nullable String[] systemAt, boolean[] marker, boolean balanced) {

		static Provenance scan(List<LispVal> forms) {
			String[] systemAt = new String[forms.size()];
			boolean[] marker = new boolean[forms.size()];
			Deque<String> open = new ArrayDeque<>();
			boolean balanced = true;
			for (int i = 0; i < forms.size(); i++) {
				String begun = beginSystemName(forms.get(i));
				if (begun != null) {
					marker[i] = true;
					open.addLast(begun);
					continue;
				}
				if (isOperator(forms.get(i), LispNames.END_SYSTEM)) {
					marker[i] = true;
					if (open.isEmpty()) {
						balanced = false;
					}
					else {
						open.removeLast();
					}
					continue;
				}
				systemAt[i] = open.peekLast();
			}
			return new Provenance(systemAt, marker, balanced && open.isEmpty());
		}

		boolean isMarker(int index) {
			return this.marker[index];
		}

		boolean hasSystems() {
			for (boolean m : this.marker) {
				if (m) {
					return true;
				}
			}
			return false;
		}

		/**
		 * Whether the form at the index was spliced from a system, whose definitions may
		 * be pruned under the third-party rules: one of a library's, or the shim standing
		 * in for a built-in one's ({@link BuiltinSystems}).
		 */
		boolean isPrunableSystem(int index) {
			return this.balanced && this.systemAt[index] != null;
		}

		/** Whether that system is a built-in one, whose definitions are rontolisp's. */
		boolean isShim(int index) {
			String system = this.systemAt[index];
			return system != null && BuiltinSystems.isBuiltin(system);
		}

		/**
		 * Whether the form sits inside ANY system bracket, built-in ones included -- the
		 * guard that keeps the bundled-defstruct early splice off every spliced system's
		 * forms.
		 */
		boolean insideSystem(int index) {
			return this.systemAt[index] != null;
		}

		List<LispVal> withoutMarkers(List<LispVal> forms) {
			if (!hasSystems()) {
				return forms;
			}
			List<LispVal> out = new ArrayList<>(forms.size());
			for (int i = 0; i < forms.size(); i++) {
				if (!this.marker[i]) {
					out.add(forms.get(i));
				}
			}
			return out;
		}

		@Nullable private static String beginSystemName(LispVal form) {
			if (!isOperator(form, LispNames.BEGIN_SYSTEM) || !(form instanceof LispCons cons)
					|| !(cons.cdr() instanceof LispCons rest) || !(rest.car() instanceof LispString name)) {
				return null;
			}
			return name.value();
		}

		private static boolean isOperator(LispVal form, String operator) {
			return form instanceof LispCons cons && cons.car() instanceof LispSymbol op && operator.equals(op.name());
		}
	}

	/**
	 * The type- and CLOS-definition candidates of the third-party trees and of the
	 * bundled libraries that define a protocol
	 * ({@link BundledDefinitions#protocolHeads}): which
	 * {@code defclass}/{@code define-condition}/{@code defstruct}/{@code defgeneric}
	 * forms are keyed (kept iff any defined name is referenced), and which
	 * {@code defmethod} forms are gated (see {@link MethodGates}). A {@code deftype} is
	 * keyed by its name with every form about the same type: the one
	 * {@code UserMacroExpander} writes again behind the program, where no bracket tells
	 * whose it is, and the record of what a compound specifier expands to. Everything the
	 * summaries cannot read stays a root: a malformed form, a {@code defclass} carrying
	 * {@code (:metaclass ...)} (its ensure-class driver runs user {@code :around} code at
	 * load time), a {@code defstruct} whose {@code :include} chain leaves the candidate
	 * set (its inherited accessor names cannot be computed here), and the top-level
	 * {@code let}-over-{@code defmethod} idiom (not a definition form at all --
	 * cl-ppcre's {@code build-replacement-template}; its binding initforms run at load
	 * time).
	 *
	 * @param keyedNames keyed candidate index -> the names any reference to which keeps
	 * the form
	 * @param methodGates defmethod candidate index -> its keep-gates
	 * @param types the names of the {@code deftype}s among the keyed
	 */
	private record Candidates(Map<Integer, List<String>> keyedNames, Map<Integer, MethodGates> methodGates,
			Map<String, List<String>> instantiatorGates, Set<String> types) {

		@Nullable List<String> keysAt(int index) {
			return this.keyedNames.get(index);
		}

		/**
		 * @param owned whether the form at an index is a candidate
		 * @param unseen whether a call of a library's generic is not to be asked for
		 * where the method at an index is defined on one
		 * @param ahead whether the libraries are still to be spliced: the generics of
		 * theirs a method is defined on are called from there, and a {@code defstruct}
		 * and a {@code deftype} stay
		 */
		static Candidates collect(List<LispVal> resolved, IntPredicate owned, IntPredicate unseen, boolean ahead) {
			Map<Integer, List<String>> keyedNames = new HashMap<>();
			Map<Integer, MethodGates> methodGates = new HashMap<>();
			// A program that ENUMERATES subclasses can reach a class no name ever
			// spells: cl-dbi's find-driver matches (c2mop:class-direct-subclasses
			// (find-class 'dbi-driver)) against a forged string and make-instances the
			// metaobject it finds. Name-level reachability is unsound for classes then,
			// so they all stay roots; defstructs (not enumerable) and the method/generic
			// gates keep working.
			boolean subclassEnumeration = SymbolCensus.of(resolved)
				.holdsMember(LispNames.CLASS_DIRECT_SUBCLASSES, LispNames.CLASS_DIRECT_SUBCLASSES_INTERNAL);
			// Sweep 1: the class-shaped definitions, their instantiator gates, and the
			// generics the trees own (a defgeneric present in prunable provenance).
			Map<String, LispMacroExpander.StructDefinedNames> structBySpelling = new HashMap<>();
			Map<Integer, LispMacroExpander.StructDefinedNames> structAt = new HashMap<>();
			Map<String, List<String>> gateBySpelling = new HashMap<>();
			Set<String> ownedGenerics = new HashSet<>();
			for (int i = 0; i < resolved.size(); i++) {
				if (!owned.test(i)) {
					continue;
				}
				LispVal form = resolved.get(i);
				if (isOperatorForm(form, LispNames.DEFSTRUCT)) {
					LispMacroExpander.StructDefinedNames summary = ahead ? null
							: LispMacroExpander.defstructDefinedNames(form);
					if (summary != null) {
						structAt.put(i, summary);
						for (String spelling : PackageRegistry.spellings(summary.structName())) {
							structBySpelling.put(spelling, summary);
							gateBySpelling.put(spelling, summary.instantiatorNames());
						}
					}
				}
				else if (isOperatorForm(form, LispNames.DEFCLASS) || isOperatorForm(form, LispNames.DEFINE_CONDITION)) {
					if (subclassEnumeration || (isOperatorForm(form, LispNames.DEFCLASS)
							&& LispMacroExpander.defclassHasOption(form, METACLASS_OPTION))) {
						continue;
					}
					List<String> names = LispMacroExpander.classDefinedNames(form);
					if (names != null) {
						keyedNames.put(i, names);
						// Instantiating a class spells its NAME (make-instance 'c, a
						// subclass's superclass list, error 'c) -- an accessor reference
						// keeps the form for compilability but proves no instance.
						// classDefinedNames puts the name's spellings first.
						List<String> nameSpellings = PackageRegistry.spellings(names.get(0));
						for (String spelling : nameSpellings) {
							gateBySpelling.put(spelling, nameSpellings);
						}
					}
				}
				else if (isOperatorForm(form, LispNames.DEFGENERIC)) {
					String generic = LispMacroExpander.prunableGenericName(form);
					if (generic != null && !PackageRegistry.isClSymbol(LispSymbol.memberName(generic))) {
						List<String> spellings = PackageRegistry.spellings(generic);
						keyedNames.put(i, spellings);
						ownedGenerics.addAll(spellings);
					}
				}
			}
			Map<Integer, List<String>> typeAt = new HashMap<>();
			Set<String> types = new HashSet<>();
			for (int i = 0; i < resolved.size() && !ahead; i++) {
				List<String> names = LispMacroExpander.deftypeDefinedNames(resolved.get(i));
				if (names != null) {
					typeAt.put(i, names);
					if (owned.test(i) || names.stream().anyMatch(BundledDefinitions::definesType)) {
						types.addAll(names);
					}
				}
			}
			typeAt.values().removeIf(names -> names.stream().noneMatch(types::contains));
			keyedNames.putAll(typeAt);
			// A defstruct whose accessor keys need an :include parent OUTSIDE the
			// candidate set (or a cycle) stays a root -- its inherited accessor names
			// cannot be derived from the forms at hand.
			for (Map.Entry<Integer, LispMacroExpander.StructDefinedNames> struct : structAt.entrySet()) {
				List<String> slotBases = resolveStructSlotBases(struct.getValue(), structBySpelling);
				if (slotBases == null) {
					continue;
				}
				List<String> keys = new ArrayList<>(struct.getValue().definedNames());
				for (String slotBase : slotBases) {
					keys.addAll(struct.getValue().accessorSpellings(slotBase));
				}
				keyedNames.put(struct.getKey(), keys);
			}
			// Sweep 2: the defmethod gates, now that ownership and the class gates are
			// known.
			for (int i = 0; i < resolved.size(); i++) {
				if (!owned.test(i) || !isOperatorForm(resolved.get(i), LispNames.DEFMETHOD)) {
					continue;
				}
				String generic = LispMacroExpander.prunableGenericName(resolved.get(i));
				if (generic == null) {
					continue;
				}
				boolean clProtocolName = PackageRegistry.isClSymbol(LispSymbol.memberName(generic))
						|| unseen.test(i) && isLibraryGeneric(generic);
				List<String> genericGate = clProtocolName ? List.of() : PackageRegistry.spellings(generic);
				// The specializer gate needs the generic's method set to be closed: it
				// holds for a generic the trees own (its defgeneric is a candidate, so a
				// live name keeps a dispatcher even when every method is gated away), for
				// a CL protocol name (the built-in behavior is the dispatcher of last
				// resort) and for one the metaobject runtime calls (it has the system
				// method). A method-only local generic keeps its methods once the name is
				// live, or a live call site would compile against no definition at all.
				List<List<String>> specializerGates = new ArrayList<>();
				if (clProtocolName || isMetaobjectGeneric(generic)
						|| PackageRegistry.spellings(generic).stream().anyMatch(ownedGenerics::contains)) {
					for (String specializer : LispMacroExpander.defmethodSpecializerNames(resolved.get(i))) {
						List<String> gate = gateBySpelling.get(specializer);
						if (gate != null) {
							specializerGates.add(gate);
						}
					}
				}
				methodGates.put(i, new MethodGates(genericGate, List.copyOf(specializerGates)));
			}
			return new Candidates(Map.copyOf(keyedNames), Map.copyOf(methodGates), Map.copyOf(gateBySpelling),
					Set.copyOf(types));
		}

		/**
		 * The struct's full slot-base list -- its {@code :include} ancestors' slots
		 * first, then its own, the same order {@code expandDefstruct} merges -- or null
		 * when the chain leaves the candidate set or cycles.
		 */
		@Nullable private static List<String> resolveStructSlotBases(LispMacroExpander.StructDefinedNames struct,
				Map<String, LispMacroExpander.StructDefinedNames> structBySpelling) {
			List<String> slotBases = new ArrayList<>();
			Set<String> visited = new HashSet<>();
			LispMacroExpander.StructDefinedNames current = struct;
			while (true) {
				if (!visited.add(current.structName())) {
					return null;
				}
				slotBases.addAll(0, current.ownSlotBases());
				String parent = current.includeParent();
				if (parent == null) {
					return slotBases;
				}
				LispMacroExpander.StructDefinedNames parentStruct = PackageRegistry.spellings(parent)
					.stream()
					.map(structBySpelling::get)
					.filter(java.util.Objects::nonNull)
					.findFirst()
					.orElse(null);
				if (parentStruct == null) {
					return null;
				}
				current = parentStruct;
			}
		}

		/** Whether the generic is one of {@link MetaobjectGenerics#NAMES}. */
		private static boolean isMetaobjectGeneric(String generic) {
			PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(generic);
			return qn != null && LispNames.CLOSER_MOP_PKG.equals(qn.pkg())
					&& MetaobjectGenerics.NAMES.contains(PackageRegistry.qualify(qn.pkg(), qn.member()));
		}

		private static boolean isLibraryGeneric(String generic) {
			PackageRegistry.QualifiedName qualified = PackageRegistry.splitQualified(generic);
			return qualified != null && PackageRegistry.isBuiltinPackageName(qualified.pkg());
		}

		private static boolean isOperatorForm(LispVal form, String operator) {
			return form instanceof LispCons cons && cons.car() instanceof LispSymbol op
					&& operator.equals(op.memberName()) && cons.isProperList();
		}

	}

	/**
	 * When a third-party {@code defmethod} is kept. The GENERIC gate: some spelling of
	 * the generic's name is live -- absent for a CL protocol name
	 * ({@code initialize-instance}, {@code print-object}, {@code close}, ...), whose
	 * calls the expansions synthesize with no textual reference. The SPECIALIZER gates,
	 * one per required parameter specializing on a prunable class/condition/defstruct:
	 * some INSTANTIATOR name of that definition is live -- an instance the method could
	 * apply to can only be made through a reference the scan sees (the class name for
	 * {@code make-instance}/{@code error}/a subclass's superclass list, a struct's
	 * constructors), so a definition none of whose instantiators is live has no
	 * instances, and every method specializing on it is unreachable whatever its generic
	 * does. All gates must hold; a method with no gates at all is a root.
	 *
	 * @param genericGate the generic-name spellings, any of which being live satisfies
	 * the gate; empty = no generic gate
	 * @param specializerGates per specialized parameter, the instantiator names any of
	 * which being live satisfies that parameter's gate
	 */
	private record MethodGates(List<String> genericGate, List<List<String>> specializerGates) {

		boolean satisfiedBy(Set<String> live) {
			if (!this.genericGate.isEmpty() && this.genericGate.stream().noneMatch(live::contains)) {
				return false;
			}
			for (List<String> gate : this.specializerGates) {
				if (gate.stream().noneMatch(live::contains)) {
					return false;
				}
			}
			return true;
		}

		List<String> allGateNames() {
			List<String> names = new ArrayList<>(this.genericGate);
			for (List<String> gate : this.specializerGates) {
				names.addAll(gate);
			}
			return names;
		}

		List<String> genericNames() {
			return this.genericGate;
		}
	}

	/**
	 * Stage B of the bzip2-tree elimination: a {@code typecase}/{@code etypecase} arm
	 * (inside a third-party form) whose clause head names a candidate
	 * struct/class/condition contributes its references only once an INSTANTIATOR of that
	 * definition is live -- the same soundness argument as the defmethod specializer
	 * gate: the arm can only run on an instance, an instance can only be made through a
	 * reference the scan sees, and when an instantiator goes live the arm's references
	 * join the fixpoint (monotone). An arm still closed at the end is DELETED from the
	 * surviving form -- it must be, because its body may name pruned definitions
	 * ({@code #'chipz::%bzip2-decompress}) that would no longer compile. Deliberately NOT
	 * extended to {@code case}: a case key is a symbol, and a symbol needs no
	 * instantiator ({@code ConstantCaseArmPruner} is the sound mechanism there).
	 *
	 * @param formIndex the top-level form the arm sits in
	 * @param clause the arm's clause cons, identified by IDENTITY in the resolved tree
	 * @param gateNames the instantiator names of the head's definition, any of which
	 * being live opens the arm
	 * @param refs the references the arm contributes once open
	 */
	private static final class GatedArm {

		final int formIndex;

		final LispCons clause;

		final List<String> gateNames;

		final References refs;

		boolean open;

		GatedArm(int formIndex, LispCons clause, List<String> gateNames, References refs) {
			this.formIndex = formIndex;
			this.clause = clause;
			this.gateNames = gateNames;
			this.refs = refs;
		}

	}

	/** The scan context that turns typecase-arm gating on for a third-party form. */
	private static final class GateContext {

		final int formIndex;

		final Map<String, List<String>> gates;

		final List<GatedArm> collected = new ArrayList<>();

		GateContext(int formIndex, Map<String, List<String>> gates) {
			this.formIndex = formIndex;
			this.gates = gates;
		}

	}

	/**
	 * The name sets the reachability scan matches against, split by how a reference to
	 * them may be spelled.
	 *
	 * @param exact every prunable definition name, matched against a symbol occurrence
	 * verbatim
	 * @param scanned the bundled-library names only -- the original carve-out, where a
	 * string literal that spells the name counts ({@link #namedIn}) -- in the order of
	 * the hash set they were gathered in. It is deliberately not extended to third-party
	 * names: measured over the vendored trees its only hits there are docstring
	 * coincidences ("...use md5sum-string instead..." would keep
	 * {@code md5:md5sum-string} and, transitively, sixteen more definitions), and keeping
	 * it at ~230 names is also what keeps the scan linear
	 * @param scannedQualified whether each of them is package-qualified
	 * @param thirdPartyByMember member name -> the third-party definitions with that
	 * member, for the two spellings that name a symbol without naming its package: an
	 * uninterned {@code '#:foo} designator and a whole string literal
	 * ({@code (find-symbol
	 * "FOO" :pkg)}, which is folded at codegen time, after this pass)
	 * @param classesByMember member name -> the classes with that member, in both
	 * spellings, for the symbol of another package that names one
	 * ({@link ClosRegistry#findClass})
	 * @param templates the names the program's {@code intern}s assemble
	 * @param byString whether a string can name one
	 */
	private record Prunable(Set<String> exact, String[] scanned, boolean[] scannedQualified,
			Map<String, List<String>> thirdPartyByMember, Map<String, List<String>> classesByMember,
			NameTemplates templates, boolean byString) {

		static Prunable of(Set<String> all, Predicate<String> bundled, Set<String> thirdParty,
				Map<String, List<String>> classesByMember, NameTemplates templates) {
			Set<String> scanned = new HashSet<>();
			for (String name : all) {
				if (bundled.test(name)) {
					scanned.add(name);
				}
			}
			Map<String, List<String>> byMember = new HashMap<>();
			for (String name : thirdParty) {
				byMember.computeIfAbsent(LispSymbol.memberName(name), k -> new ArrayList<>()).add(name);
			}
			String[] names = scanned.toArray(new String[0]);
			boolean[] qualified = new boolean[names.length];
			for (int i = 0; i < names.length; i++) {
				qualified[i] = names[i].indexOf(':') >= 0;
			}
			return new Prunable(Set.copyOf(all), names, qualified, byMember, classesByMember, templates, true);
		}

		/**
		 * These as rontolisp's own Lisp names them: a class in full, and nothing by a
		 * string. Its strings that spell a definition are the operator of an error, a
		 * method or a type of another language, a key: none reaches what makes a name of
		 * it ({@code .kb/library-defun-pruning.md}).
		 */
		Prunable inOwnLisp() {
			return new Prunable(this.exact, this.scanned, this.scannedQualified, this.thirdPartyByMember, Map.of(),
					this.templates, false);
		}

		/**
		 * Adds the bundled names an upper-cased string literal spells
		 * ({@link #namesInText}), in their order. A qualified name holds a colon, and an
		 * unqualified one counts only behind an opening parenthesis or a quote: a text
		 * with none of the three -- most of a program's strings -- spells no name, and is
		 * not searched for each.
		 */
		void namedIn(String text, Set<String> out) {
			boolean qualified = text.indexOf(':') >= 0;
			boolean code = text.indexOf('(') >= 0 || text.indexOf('\'') >= 0;
			if (!qualified && !code) {
				return;
			}
			for (int i = 0; i < this.scanned.length; i++) {
				String name = this.scanned[i];
				if ((this.scannedQualified[i] ? qualified : code) && text.contains(name) && namesInText(text, name)) {
					out.add(name);
				}
			}
		}
	}

	/**
	 * The keep-keys of a bundled library's {@code define-condition} -- its class name
	 * spellings and reader names, kept iff one is referenced -- or {@code null} for any
	 * other form. Signalling a condition spells its class name ({@code (error 'c ...)}),
	 * so an unreferenced one has no instance; as a root it made every program that
	 * splices the library able to create conditions, which routes the condition report
	 * runtime into all of them. {@code defclass} stays a root (geom's type model).
	 */
	private static @Nullable List<String> bundledConditionKeys(LispVal form, Predicate<String> bundled) {
		List<String> names = BundledDefinitions.conditionDefinedNames(form);
		return names != null && bundled.test(names.get(0)) ? names : null;
	}

	/**
	 * Collects every reference to a prunable name inside {@code form}: any symbol
	 * occurrence (any position, including quoted data) and, apart, any string literal
	 * that spells a prunable name. A name a later expansion synthesizes -- the
	 * {@code (setf (vec:aref ...))} expansion calls {@code vec:aset}, a usocket macro the
	 * shim's functions -- is added alongside the name that expands into it.
	 */
	private static void collectReferences(LispVal form, Prunable prunable, References out) {
		collectReferences(form, prunable, out, null);
	}

	/**
	 * The definitions a name reaches through code made after this pass: what the
	 * expansion of a macro calls, and what a backend's lowering of an operator calls
	 * where the program carries it. usocket's stand beside its expansions
	 * ({@link LispMacroExpander#usocketExpansionCalls}), the metaobject runtime's are
	 * read off its source ({@link MetaobjectGenerics}).
	 */
	private static final Map<String, List<String>> LATE_CALLEES = lateCallees();

	private static Map<String, List<String>> lateCallees() {
		Map<String, List<String>> callees = UiopLibrary.expansionCallees();
		callees.put(LispNames.VEC_QUALIFIED_AREF, List.of(LispNames.VEC_QUALIFIED_ASET));
		// (torch:no-grad ...) is a let over the variable (expandTorchNoGrad).
		callees.put(LispNames.TORCH_NO_GRAD_QUALIFIED, List.of(LispNames.TORCH_GRAD_ENABLED_QUALIFIED));
		callees.put(LispNames.PPRINT_LOGICAL_BLOCK, List.of(LispNames.PP_START_INTERNAL, LispNames.PP_END_INTERNAL));
		// The renderer's real arms come with the layout
		// (FormatRenderer.definesPrettyLayout).
		callees.put(FormatRenderer.PRETTY_LAYOUT, FormatRenderer.prettyPrinterNames());
		for (String held : List.of(LispNames.WITH_LOCK_HELD_QUALIFIED, LispNames.WITH_RECURSIVE_LOCK_HELD_QUALIFIED)) {
			callees.put(held, LispMacroExpander.LOCK_HELD_CALLS);
		}
		// %warn's report, and the text writers of ClosRegistry.textWriter.
		callees.put(LispNames.WARN, List.of(LispNames.GRAY_WRITE_LINE_DISPATCH));
		for (String writer : List.of(LispNames.PRINT_OBJECT, LispNames.PRINT_UNREADABLE_OBJECT, LispNames.FORMATTER,
				LispNames.FMT_APPLY)) {
			callees.put(writer, List.of(LispNames.GRAY_WRITE_STRING_DISPATCH));
		}
		// The JVM's socket server hands each exchange to the library
		// (JvmHttpHandlerRuntimeBuilder).
		for (String server : List.of(LispNames.HTTP_HANDLER, LispNames.HTTP_SERVER_START)) {
			List<String> called = List.of(internal(ClackEnv.NORMALIZE_SOCKET), internal(ClackEnv.BODY_STREAM));
			callees.put(PackageRegistry.qualify(LispNames.RONTOLISP_PKG, server), called);
			callees.put(internal(server), called);
		}
		return Map.copyOf(callees);
	}

	private static String internal(String member) {
		return PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, member);
	}

	/**
	 * Whether {@code text} (upper-cased, known to contain {@code name}) spells the
	 * bundled definition {@code name}. A qualified name ({@code LINALG:NORM}) is spelled
	 * wherever it occurs and a reader would end it: the {@code LINALG:NORM: } an error
	 * message opens with and {@code LINALG:NORM-OF} are other tokens. An UNQUALIFIED one
	 * is a common word -- {@code READ} sits inside "already", "thread" and every
	 * docstring that says "read" -- so it counts only in the two shapes code text spells
	 * a function in: as a call {@code (name ...)} and as a designator {@code 'name} /
	 * {@code #'name}.
	 */
	private static boolean namesInText(String text, String name) {
		boolean qualified = name.indexOf(':') >= 0;
		for (int at = text.indexOf(name); at >= 0; at = text.indexOf(name, at + 1)) {
			int end = at + name.length();
			if (qualified) {
				if (end == text.length() || !continuesToken(text.charAt(end))) {
					return true;
				}
				continue;
			}
			boolean openedAsCode = at > 0 && (text.charAt(at - 1) == '(' || text.charAt(at - 1) == '\'');
			boolean closed = end == text.length() || Character.isWhitespace(text.charAt(end))
					|| text.charAt(end) == ')';
			if (openedAsCode && closed) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether a character after a name makes it a longer token. Any other ends the name,
	 * the {@code ~} of a format directive among them: {@code (linalg:norm~{ ~a~})} is a
	 * control string that writes code.
	 */
	private static boolean continuesToken(char c) {
		return Character.isLetterOrDigit(c) || "!$%&*+-./:<=>?@^_#\\|".indexOf(c) >= 0;
	}

	private static void collectReferences(LispVal form, Prunable prunable, References out, @Nullable GateContext ctx) {
		while (true) {
			switch (form) {
				case LispSymbol sym -> {
					String name = sym.name();
					if (prunable.exact().contains(name)) {
						out.bySymbol.add(name);
					}
					if (name.startsWith("#:")) {
						// An uninterned symbol is never a variable or a call; it is a
						// string
						// designator on its way to intern/find-symbol/format, and it
						// names no
						// package (cl-postgres writes (intern (string
						// '#:make-ssl-client-stream)
						// :cl+ssl)). Match it by member name against every third-party
						// definition spelled that way. A KEYWORD deliberately does NOT
						// widen
						// like this: in third-party CL a keyword is overwhelmingly data
						// (plist
						// keys, loop keywords, case labels), and allowing it was measured
						// to
						// rescue exactly one definition across the whole vendored corpus
						// while
						// colliding with seven unrelated keywords.
						addAll(prunable.thirdPartyByMember().get(name.substring(2)), out.bySymbol);
					}
					addAll(LATE_CALLEES.get(name), out.bySymbol);
					out.bySymbol.addAll(LispMacroExpander.usocketExpansionCalls(name));
					if (METACLASS_OPTION.equals(name)) {
						out.bySymbol.addAll(MetaobjectGenerics.NAMES);
					}
					// The tag of an instance names its class, in the creation form a
					// make-load-form answered.
					String tagged = LispLayout.printNameOfTag(name);
					List<String> classes = prunable.classesByMember()
						.get(tagged != null ? LispSymbol.memberName(tagged) : sym.unqualifiedName());
					if (classes != null && !classes.contains(name)) {
						out.bySymbol.addAll(classes);
					}
				}
				case LispString str -> {
					// Match case-insensitively: the reader upcases, so a lowercase source
					// string like "linalg:ndim" fed to read-from-string names
					// LINALG:NDIM.
					String value = str.value().toUpperCase(java.util.Locale.ROOT);
					if (prunable.byString()) {
						prunable.namedIn(value, out.byString);
						// A WHOLE string naming a definition, qualified or not: the
						// (find-symbol "NAME" :pkg) / (intern "PKG:NAME") idioms.
						if (prunable.exact().contains(value)) {
							out.byString.add(value);
						}
						addAll(prunable.thirdPartyByMember().get(value), out.byString);
					}
					// A ~/name/ directive inside a FORMAT control is a function reference
					// and
					// the only trace of one: the renderer resolves the name at run time
					// (.kb/format.md), so nothing else in the program mentions it.
					// esrap's
					// parse-error report is built entirely out of ~/esrap:print-terminal/
					// and
					// ~/esrap::print-result/. Matched like the uninterned-designator case
					// above -- the whole spelling and, for a qualified one, the member
					// name.
					// The scanner is the renderer's own, so "the pruner kept this
					// function"
					// and "the renderer's arm that calls it was injected" cannot
					// disagree.
					for (String directive : FormatRenderer.functionDesignatorNames(value)) {
						if (prunable.exact().contains(directive)) {
							out.bySymbol.add(directive);
						}
						String member = LispSymbol.memberName(directive);
						if (prunable.exact().contains(member)) {
							out.bySymbol.add(member);
						}
						addAll(prunable.thirdPartyByMember().get(member), out.bySymbol);
					}
				}
				case LispCons cons when ctx != null && isTypecaseForm(cons) -> {
					List<LispVal> parts = cons.toList();
					// Head and subject scan normally; each clause whose head names a
					// candidate becomes a GatedArm (see the class comment), the rest scan
					// normally. Nested gatable arms inside an arm's body register
					// independently -- an inner arm's own gate still applies even when
					// the
					// outer one opens.
					collectReferences(parts.get(0), prunable, out, ctx);
					if (parts.size() > 1) {
						collectReferences(parts.get(1), prunable, out, ctx);
					}
					for (int i = 2; i < parts.size(); i++) {
						LispVal clause = parts.get(i);
						if (clause instanceof LispCons clauseCons && clauseCons.car() instanceof LispSymbol head
								&& !isTypecaseDefaultHead(head) && ctx.gates.containsKey(head.name())) {
							References armRefs = new References();
							collectReferences(clause, prunable, armRefs, ctx);
							ctx.collected
								.add(new GatedArm(ctx.formIndex, clauseCons, ctx.gates.get(head.name()), armRefs));
						}
						else {
							collectReferences(clause, prunable, out, ctx);
						}
					}
				}
				case LispCons cons when NameTemplates.isNameForgingCall(cons) -> {
					// (intern (concatenate 'string "MAKE-" (symbol-name x) suffix) pkg)
					// --
					// sxql's find-constructor -- assembles a NAME out of literal pieces
					// and
					// computed holes and resolves it at run time. The literal pieces form
					// a
					// template; every third-party member name the template can produce
					// counts as referenced. A piece-less assembly (all holes) stays the
					// documented computed-name carve-out.
					Pattern template = prunable.templates().of(cons);
					if (template != null) {
						for (Map.Entry<String, List<String>> entry : prunable.thirdPartyByMember().entrySet()) {
							if (template.matcher(entry.getKey()).matches()) {
								out.bySymbol.addAll(entry.getValue());
							}
						}
					}
					collectReferences(cons.car(), prunable, out, ctx);
					form = cons.cdr();
					continue;
				}
				case LispCons cons when isStructuralClassForm(cons) ->
					collectClassDefinitionReferences(cons, prunable, out, ctx);
				case LispCons cons -> {
					collectReferences(cons.car(), prunable, out, ctx);
					form = cons.cdr();
					continue;
				}
				default -> {
					if (LispTrees.holdsData(form)) {
						collectDatumReferences(form, prunable, out);
					}
				}
			}
			return;
		}
	}

	/**
	 * Collects what a vector or a structure of the program names: its elements and slot
	 * values as those of a quoted list, and a structure's type, whose definition the
	 * literal is an instance of ({@code #S(point :x 1)}, as read or folded).
	 */
	private static void collectDatumReferences(LispVal datum, Prunable prunable, References out) {
		LispTrees.anyDatumNode(datum, node -> {
			String type = switch (node) {
				case LispStructLiteral literal -> literal.typeName();
				case LispInstance instance -> LispLayout.printNameOfTag(instance.layout().tag());
				default -> null;
			};
			if (type != null && prunable.exact().contains(type)) {
				out.bySymbol.add(type);
			}
			else if (node instanceof LispSymbol || node instanceof LispString) {
				collectReferences(node, prunable, out);
			}
			return false;
		});
	}

	/**
	 * The slot options whose value is a DEFINITION or a constant, never a call: the
	 * reader/writer/accessor names the form itself defines, the {@code :initarg} keyword,
	 * the {@code :allocation} keyword and the docstring (parsed and dropped -- it is
	 * never evaluated, so the string carve-out must not scan it either). Every other
	 * option's value -- {@code :initform} above all, and {@code :type}, whose name is a
	 * TYPE reference and stays one -- scans normally.
	 */
	private static final Set<String> DECLARATIVE_SLOT_OPTIONS = Set.of(":READER", ":WRITER", ":ACCESSOR", ":INITARG",
			":ALLOCATION", ":DOCUMENTATION");

	/**
	 * Whether the form is a {@code defclass}/{@code define-condition} whose header this
	 * pass may walk structurally instead of symbol by symbol. A {@code (:metaclass ...)}
	 * one may not: its unknown slot options are initargs the metaclass protocol
	 * EVALUATES, so nothing in such a form can be assumed declarative.
	 */
	private static boolean isStructuralClassForm(LispCons cons) {
		if (!(cons.car() instanceof LispSymbol op) || !cons.isProperList()) {
			return false;
		}
		String operator = op.unqualifiedName();
		if (!LispNames.DEFCLASS.equals(operator) && !LispNames.DEFINE_CONDITION.equals(operator)) {
			return false;
		}
		return cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol
				&& !LispMacroExpander.defclassHasOption(cons, METACLASS_OPTION);
	}

	/**
	 * The references of a {@code defclass}/{@code define-condition}, walked by POSITION
	 * rather than by symbol occurrence. Lisp-2 keeps the type namespace and the function
	 * namespace apart ({@code .kb/lisp2-namespaces.md}) and this pass's single string key
	 * space cannot, so a class header that spells a name a {@code defun} also carries
	 * used to read as a call to it: {@code (defclass geom:bounds ...)} kept the whole
	 * {@code geom:bounds} measurement chain in every program that spliced geom, including
	 * one that touches no solid. The DEFINING positions -- the class name, the slot
	 * names, the reader/writer/accessor names -- are skipped here; everything that can
	 * hold an expression or a type name (the superclass list, {@code :initform},
	 * {@code :type}, every class option including {@code (:report ...)} and
	 * {@code (:default-initargs ...)}) still scans normally, so a type reference between
	 * two forms keeps its target exactly as before.
	 */
	private static void collectClassDefinitionReferences(LispCons cons, Prunable prunable, References out,
			@Nullable GateContext ctx) {
		List<LispVal> parts = cons.toList();
		// parts.get(0) is the operator and parts.get(1) the class NAME -- a definition in
		// the type namespace, and the occurrence this whole walk exists to not count.
		for (int i = 2; i < parts.size(); i++) {
			if (i == 3) {
				collectSlotSpecReferences(parts.get(3), prunable, out, ctx);
			}
			else {
				collectReferences(parts.get(i), prunable, out, ctx);
			}
		}
	}

	/** The references of a defclass slot-specification list; see the caller. */
	private static void collectSlotSpecReferences(LispVal slots, Prunable prunable, References out,
			@Nullable GateContext ctx) {
		if (!(slots instanceof LispCons slotList) || !slotList.isProperList()) {
			collectReferences(slots, prunable, out, ctx);
			return;
		}
		for (LispVal spec : slotList.toList()) {
			// A bare slot name defines a slot and nothing else.
			if (spec instanceof LispSymbol) {
				continue;
			}
			if (!(spec instanceof LispCons specCons) || !(specCons.car() instanceof LispSymbol)
					|| !specCons.isProperList()) {
				collectReferences(spec, prunable, out, ctx);
				continue;
			}
			List<LispVal> specParts = specCons.toList();
			// (name option value ...) is odd-length; a malformed one scans whole and the
			// expansion reports the real error later.
			if (specParts.size() % 2 == 0) {
				collectReferences(spec, prunable, out, ctx);
				continue;
			}
			for (int i = 1; i + 1 < specParts.size(); i += 2) {
				if (specParts.get(i) instanceof LispSymbol key && DECLARATIVE_SLOT_OPTIONS.contains(key.name())) {
					continue;
				}
				collectReferences(specParts.get(i + 1), prunable, out, ctx);
			}
		}
	}

	private static void addAll(@Nullable List<String> names, Set<String> out) {
		if (names != null) {
			out.addAll(names);
		}
	}

	/** Whether the form is a {@code typecase}/{@code etypecase} whose arms may gate. */
	private static boolean isTypecaseForm(LispCons cons) {
		if (!(cons.car() instanceof LispSymbol op) || !cons.isProperList()) {
			return false;
		}
		String member = op.unqualifiedName();
		return LispNames.TYPECASE.equals(member) || LispNames.ETYPECASE.equals(member)
				|| LispNames.CTYPECASE.equals(member);
	}

	private static boolean isTypecaseDefaultHead(LispSymbol head) {
		String member = head.unqualifiedName();
		return "T".equals(member) || LispNames.OTHERWISE.equals(member);
	}

}
