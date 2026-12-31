package am.ik.rontolisp.eval;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.SourceProvenance;
import am.ik.rontolisp.compiler.RedefinedDefuns;
import am.ik.rontolisp.compiler.WitExportDirective;
import am.ik.rontolisp.macro.CallSiteWalk;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.SymbolCensus;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * The JSON library ({@code rontolisp:json-parse} / {@code rontolisp:json-stringify}, and
 * {@code rontolisp:json-span} / {@code rontolisp:json-value} over a document's bytes),
 * implemented once in rontolisp itself ({@code json.lisp} on the classpath) so a single
 * hand-written parser/serializer runs on every backend. The public functions are not
 * plain {@code defun}s: the library defines the fixed-arity internal (double-colon) entry
 * points {@code rontolisp::%json-parse} (one argument),
 * {@code rontolisp::%json-stringify} (one argument) and {@code rontolisp::%json-span} /
 * {@code %json-span-value} (the document and the list of the path's segments), and the
 * public surface is supplied around them by a dispatcher (interpreter) / call-site
 * rewrite (compile path) -- see {@code .kb/json.md}.
 *
 * <p>
 * Consumers:
 * <ul>
 * <li>the interpreter registers variadic dispatcher functions in {@link LispEvaluator}
 * and lazily evaluates {@link #portableForms()} into the global environment on first
 * use;</li>
 * <li>the compile path ({@code RontoLispCli}, the web playground, and tests that drive
 * the compilers directly) calls {@link #process(List, WitExportDirective.Backend)} after
 * user-macro expansion: when the program references the public functions, call sites are
 * rewritten to the fixed-arity helpers and the library definitions plus one-argument
 * {@code #'}-wrapper defuns are prepended. On a wasm-GC target the helpers are the
 * {@code %json-native-*} entry points over the backend's native codec, and the walk the
 * other backends run is left to the library pruner; everywhere else the native entry
 * points are left out.</li>
 * </ul>
 */
public final class JsonLibrary {

	/** The canonical name of the fixed-arity parse helper. */
	public static final String HELPER_PARSE = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG,
			"%" + LispNames.JSON_PARSE);

	/** The canonical name of the fixed-arity stringify helper. */
	public static final String HELPER_STRINGIFY = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG,
			"%" + LispNames.JSON_STRINGIFY);

	/**
	 * The canonical name of the span helper: the document and the list of the path's
	 * segments.
	 */
	public static final String HELPER_SPAN = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG,
			"%" + LispNames.JSON_SPAN);

	/**
	 * The canonical name of the value helper, {@link #HELPER_SPAN}'s arguments: not
	 * {@code %json-value}, which is the parser's.
	 */
	public static final String HELPER_VALUE = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG,
			"%JSON-SPAN-VALUE");

	/**
	 * The stringify of a transport's own head ({@code http-reactor.lisp}'s envelope),
	 * which holds no instance: json-stringify's walk where the target has no native
	 * codec.
	 */
	static final String HELPER_STRINGIFY_HEAD = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG,
			"%JSON-STRINGIFY-HEAD");

	/**
	 * The wasm-GC entry point of a head's stringify: the native serializer without the
	 * instance's arm, whose reads of slots by a name computed where it runs are a
	 * dispatch over every class of the program (a Spring Worker's 1.47 MB of code).
	 */
	static final String NATIVE_HEAD = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, "%JSON-NATIVE-HEAD");

	/** The wasm-GC parse entry point, over the backend's native parser. */
	static final String NATIVE_PARSE = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, "%JSON-NATIVE-PARSE");

	/** The wasm-GC stringify entry point, over the backend's native serializer. */
	static final String NATIVE_STRINGIFY = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG,
			"%JSON-NATIVE-STRINGIFY");

	/** The wasm-GC span entry point, over the backend's native scan. */
	static final String NATIVE_SPAN = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, "%JSON-NATIVE-SPAN");

	/** The wasm-GC value entry point, over the native scan and parser. */
	static final String NATIVE_VALUE = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, "%JSON-NATIVE-VALUE");

	// What every wasm-GC-only definition's name starts with.
	private static final String NATIVE_PREFIX = PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG,
			"%JSON-NATIVE-");

	// First-class wrappers so #'rontolisp:json-parse / #'rontolisp:json-stringify
	// work in compiled code (call sites are rewritten away, so these are only
	// reached through (function ...) / symbol-function / funcall). Single arity,
	// like the BuiltinFunctionWrappers entries for optional-argument built-ins.
	private static final String WRAPPER_SOURCE = """
			(defun rontolisp:json-parse (s) (rontolisp::%json-parse s))
			(defun rontolisp:json-stringify (v) (rontolisp::%json-stringify v))
			(defun rontolisp:json-span (document &rest path) (rontolisp::%json-span document path))
			(defun rontolisp:json-value (document &rest path) (rontolisp::%json-span-value document path))
			""";

	// The same wrappers over the wasm-GC entry points.
	private static final String NATIVE_WRAPPER_SOURCE = """
			(defun rontolisp:json-parse (s) (rontolisp::%json-native-parse s))
			(defun rontolisp:json-stringify (v) (rontolisp::%json-native-stringify v))
			(defun rontolisp:json-span (document &rest path) (rontolisp::%json-native-span document path))
			(defun rontolisp:json-value (document &rest path) (rontolisp::%json-native-value document path))
			""";

	@Nullable private static volatile List<LispVal> forms;

	@Nullable private static volatile List<LispVal> portableForms;

	/**
	 * The library with instance slot keys read from keyword keys ({@link #BARRED_KEY}).
	 */
	@Nullable private static volatile List<LispVal> barredForms;

	@Nullable private static volatile List<LispVal> barredPortableForms;

	@Nullable private static volatile List<LispVal> wrapperForms;

	@Nullable private static volatile List<LispVal> nativeWrapperForms;

	private JsonLibrary() {
	}

	/**
	 * Returns the parsed library definitions ({@code %json-*} helper defuns). The source
	 * is written in canonical shape (internal {@code rontolisp::%json-*} names, bare
	 * {@code cl} names), so it needs no package resolution and re-resolving it is a
	 * no-op. Parsed once and cached.
	 * @return the library forms
	 */
	public static List<LispVal> forms() {
		List<LispVal> cached = forms;
		if (cached == null) {
			synchronized (JsonLibrary.class) {
				cached = forms;
				if (cached == null) {
					cached = List.copyOf(LispReader.readAllFromString(readSource(), Features.INTERPRETER));
					forms = cached;
				}
			}
		}
		return cached;
	}

	// %obj-print-frame answers a program whose layouts have a slot name that needs |...|
	// bars an instance's slot keys as symbols (LispLayout.Keys): the slot name is the
	// symbol's then.
	private static final String OLD_KEY = "(rontolisp::%json-downcase-key (car names))";

	private static final String BARRED_KEY = "(rontolisp::%json-downcase-key (%symbol-name (car names)))";

	@Nullable private static volatile List<LispVal> oldPortableForms;

	private static List<LispVal> oldPortableForms() {
		List<LispVal> cached = oldPortableForms;
		if (cached == null) {
			cached = forms().stream().filter(form -> !definesNative(form)).toList();
			oldPortableForms = cached;
		}
		return cached;
	}

	private static List<LispVal> barredForms() {
		List<LispVal> cached = barredForms;
		if (cached == null) {
			synchronized (JsonLibrary.class) {
				cached = barredForms;
				if (cached == null) {
					String source = readSource();
					if (!source.contains(OLD_KEY)) {
						throw new IllegalStateException("json.lisp lost its instance key line: " + OLD_KEY);
					}
					cached = List.copyOf(
							LispReader.readAllFromString(source.replace(OLD_KEY, BARRED_KEY), Features.INTERPRETER));
					barredForms = cached;
				}
			}
		}
		return cached;
	}

	private static List<LispVal> barredPortableForms() {
		List<LispVal> cached = barredPortableForms;
		if (cached == null) {
			synchronized (JsonLibrary.class) {
				cached = barredPortableForms;
				if (cached == null) {
					cached = barredForms().stream().filter(form -> !definesNative(form)).toList();
					barredPortableForms = cached;
				}
			}
		}
		return cached;
	}

	// Every form but the wasm-GC entry points, which call what only that backend has:
	// what the interpreter loads and a target without the codec gets. The interpreter's
	// %obj-print-frame always answers symbol keys, so it gets the barred-key forms.
	static List<LispVal> portableForms() {
		List<LispVal> cached = portableForms;
		if (cached == null) {
			synchronized (JsonLibrary.class) {
				cached = portableForms;
				if (cached == null) {
					cached = barredPortableForms();
				}
			}
		}
		return cached;
	}

	private static boolean definesNative(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.DEFUN.equals(head.name()) && cons.cdr() instanceof LispCons nameCell
				&& nameCell.car() instanceof LispSymbol name && name.name().startsWith(NATIVE_PREFIX);
	}

	// Package-private: LibraryDefunPruner keys the wrapper defuns as prunable too.
	static List<LispVal> wrapperForms() {
		List<LispVal> cached = wrapperForms;
		if (cached == null) {
			synchronized (JsonLibrary.class) {
				cached = wrapperForms;
				if (cached == null) {
					cached = List.copyOf(LispReader.readAllFromString(WRAPPER_SOURCE, Features.INTERPRETER));
					wrapperForms = cached;
				}
			}
		}
		return cached;
	}

	private static List<LispVal> nativeWrapperForms() {
		List<LispVal> cached = nativeWrapperForms;
		if (cached == null) {
			synchronized (JsonLibrary.class) {
				cached = nativeWrapperForms;
				if (cached == null) {
					cached = List.copyOf(LispReader.readAllFromString(NATIVE_WRAPPER_SOURCE, Features.INTERPRETER));
					nativeWrapperForms = cached;
				}
			}
		}
		return cached;
	}

	private static String readSource() {
		try (InputStream in = JsonLibrary.class.getResourceAsStream("json.lisp")) {
			if (in == null) {
				throw new IllegalStateException("json.lisp is missing from the classpath");
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/**
	 * {@link #process(List, WitExportDirective.Backend)} for a target without the native
	 * codec: the interpreter's and the JVM's walk.
	 * @param program the top-level forms (after load inlining and user-macro expansion)
	 * @return the program with the JSON library spliced in when used
	 */
	public static List<LispVal> process(List<LispVal> program) {
		return process(program, WitExportDirective.Backend.OTHER);
	}

	/**
	 * The compile-path pre-pass: when the program names one of the library's public
	 * functions, sends its calls to the fixed-arity helpers and prepends the library
	 * definitions and the {@code #'} wrapper defuns. A program that does not use JSON is
	 * returned unchanged. A wasm-GC target ({@code WASM_GC}, {@code WASM_COMPONENT}) gets
	 * the entry points over the backend's native codec and scan.
	 * <p>
	 * A name is told by its spelling, which {@link ImplementationNameRead} gave each one
	 * a package reads as the library's; a call by its place ({@link CallSiteWalk}). A
	 * call of a name the program has a function of its own under stays a call of it.
	 * @param program the top-level forms (after load inlining and user-macro expansion)
	 * @param backend the target
	 * @return the program with the JSON library spliced in when used
	 */
	public static List<LispVal> process(List<LispVal> program, WitExportDirective.Backend backend) {
		SymbolCensus census = SymbolCensus.of(program);
		if (!census.holdsMember(NAMES)) {
			return program;
		}
		Set<String> named = new HashSet<>();
		for (String spelled : census.names()) {
			String name = libraryName(spelled);
			if (name != null) {
				named.add(name);
			}
		}
		OwnFunctions own = OwnFunctions.of(program, census);
		if (own.replaced.containsAll(named)) {
			return program;
		}
		boolean nativeCodec = backend == WitExportDirective.Backend.WASM_GC
				|| backend == WitExportDirective.Backend.WASM_COMPONENT;
		Map<String, String> helpers = new HashMap<>();
		helpers.put(LispNames.JSON_PARSE, nativeCodec ? NATIVE_PARSE : HELPER_PARSE);
		helpers.put(LispNames.JSON_STRINGIFY, nativeCodec ? NATIVE_STRINGIFY : HELPER_STRINGIFY);
		helpers.put(LispNames.JSON_SPAN, nativeCodec ? NATIVE_SPAN : HELPER_SPAN);
		helpers.put(LispNames.JSON_VALUE, nativeCodec ? NATIVE_VALUE : HELPER_VALUE);
		// a head's stringify shares the program's own, instances and all, where the
		// program names json-stringify, so that it may hand the serializer an instance:
		// the arm is linked anyway, and one serializer is smaller than two
		helpers.put(STRINGIFY_HEAD, !nativeCodec ? HELPER_STRINGIFY_HEAD
				: named.contains(LispNames.JSON_STRINGIFY) ? NATIVE_STRINGIFY : NATIVE_HEAD);
		helpers.keySet().removeIf(own::has);
		Calls calls = new Calls(helpers);
		boolean barred = LispPreludeLibrary.definesBarredSlot(census);
		List<LispVal> out = new ArrayList<>(nativeCodec ? (barred ? barredForms() : forms())
				: (barred ? barredPortableForms() : oldPortableForms()));
		for (LispVal wrapper : nativeCodec ? nativeWrapperForms() : wrapperForms()) {
			String name = Objects.requireNonNull(definedName(wrapper));
			if (own.methoded.contains(name)) {
				out.add(LispPreludeLibrary.defaultMethodMarker(PackageRegistry.qualify(LispNames.RONTOLISP_PKG, name)));
			}
			if (!own.replaced.contains(name)) {
				out.add(wrapper);
			}
		}
		out.addAll(census.rewrite(program, form -> CallSiteWalk.walk(form, calls), NAMES));
		return out;
	}

	private static final String STRINGIFY_HEAD = LispSymbol.memberName(HELPER_STRINGIFY_HEAD);

	/** The functions a call of which goes to a helper. */
	private static final String[] NAMES = { LispNames.JSON_PARSE, LispNames.JSON_STRINGIFY, LispNames.JSON_SPAN,
			LispNames.JSON_VALUE, STRINGIFY_HEAD };

	/**
	 * Which of {@link #NAMES} a symbol's name spells, or null. Both colons name the same
	 * symbol; the resolver later rejects a single-colon reference to a non-external
	 * member, not this pre-pass.
	 */
	private static @Nullable String libraryName(String spelled) {
		PackageRegistry.QualifiedName qn = PackageRegistry.splitQualified(spelled);
		return qn != null && LispNames.RONTOLISP_PKG.equals(qn.pkg()) && isName(qn.member()) ? qn.member() : null;
	}

	private static boolean isName(String member) {
		for (String name : NAMES) {
			if (name.equals(member)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The one of {@link #NAMES} a definition of a function defines, or null.
	 */
	private static @Nullable String definedName(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head && DEFINERS.contains(head.name())
				&& cons.cdr() instanceof LispCons nameCell && nameCell.car() instanceof LispSymbol name
						? libraryName(name.name()) : null;
	}

	private static final Set<String> DEFINERS = Set.of(LispNames.DEFUN, LispNames.DEFGENERIC,
			LispNames.ASYNC_DEFUN_QUALIFIED);

	/**
	 * Which of {@link #NAMES} the program has a function of its own under, so that a call
	 * of it stays one.
	 *
	 * @param replaced those a top-level definition takes from the library: a
	 * {@code defun}, a {@code defgeneric}, a structure's function
	 * @param methoded those with a method on them, the library's function the default one
	 * @param rebound those a form of the program gives another function where it runs: a
	 * nested {@code defun}, a write of the function
	 */
	private record OwnFunctions(Set<String> replaced, Set<String> methoded, Set<String> rebound) {

		static OwnFunctions of(List<LispVal> program, SymbolCensus census) {
			List<LispVal> naming = census.formsHolding(0, NAMES);
			Set<String> replaced = structureFunctions(program, census);
			Set<String> rebound = libraryNames(RedefinedDefuns.names(SymbolCensus.apart(naming)));
			for (LispVal form : naming) {
				String name = definedName(form);
				if (name != null) {
					replaced.add(name);
				}
				else {
					collectNestedDefinitions(form, rebound);
				}
			}
			Set<String> methoded = libraryNames(LispPreludeLibrary.methodedNames(naming, true));
			methoded.removeAll(replaced);
			return new OwnFunctions(replaced, methoded, rebound);
		}

		boolean has(String name) {
			return this.replaced.contains(name) || this.methoded.contains(name) || this.rebound.contains(name);
		}

		private static Set<String> libraryNames(Set<String> spelled) {
			Set<String> names = new HashSet<>();
			for (String each : spelled) {
				String name = libraryName(each);
				if (name != null) {
					names.add(name);
				}
			}
			return names;
		}

		private static void collectNestedDefinitions(LispVal form, Set<String> names) {
			for (LispVal rest = form; rest instanceof LispCons cons; rest = cons.cdr()) {
				String name = definedName(cons.car());
				if (name != null) {
					names.add(name);
				}
				collectNestedDefinitions(cons.car(), names);
			}
		}

		/**
		 * The names the structures of the program define a function under.
		 */
		private static Set<String> structureFunctions(List<LispVal> program, SymbolCensus census) {
			Set<String> names = new HashSet<>();
			if (census.holdsMember(LispNames.DEFSTRUCT)) {
				program.forEach(new StructureFunctions(names)::topLevel);
			}
			return names;
		}

	}

	/**
	 * Collects the names of the library the structures' functions have. An accessor's is
	 * made of the structure's and the slot's, and read in the package current there:
	 * {@code (defstruct json value)} in a package that uses {@code rontolisp} defines
	 * {@code json-value}.
	 */
	private static final class StructureFunctions {

		private final Set<String> names;

		private final ImplementationNameRead read = new ImplementationNameRead();

		private final Map<String, LispMacroExpander.StructDefinedNames> structures = new HashMap<>();

		private StructureFunctions(Set<String> names) {
			this.names = names;
		}

		private void topLevel(LispVal form) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol op
					&& (LispNames.PROGN.equals(op.name()) || LispNames.EVAL_WHEN.equals(op.name()))) {
				for (LispVal rest = cons.cdr(); rest instanceof LispCons cell; rest = cell.cdr()) {
					topLevel(cell.car());
				}
				return;
			}
			LispMacroExpander.StructDefinedNames structure = LispMacroExpander.defstructDefinedNames(form);
			if (structure != null) {
				this.structures.put(structure.structName(), structure);
				structure.definedNames().forEach(this::collect);
				Set<String> walked = new HashSet<>();
				for (LispMacroExpander.StructDefinedNames from = structure; from != null
						&& walked.add(from.structName()); from = this.structures.get(from.includeParent())) {
					from.ownSlotBases().forEach(slot -> structure.accessorSpellings(slot).forEach(this::collect));
				}
			}
			this.read.follow(form);
		}

		private void collect(String function) {
			String name = this.read.read(new LispSymbol(function)) instanceof LispSymbol symbol
					? libraryName(symbol.name()) : null;
			if (name != null) {
				this.names.add(name);
			}
		}

	}

	/** Sends each call of a public function to its helper. */
	private static final class Calls implements CallSiteWalk.Rewriter {

		/** The helper of each name that is the library's here. */
		private final Map<String, String> helpers;

		/** The form {@link #call} is taking apart, which the walk offers it again. */
		private @Nullable LispCons entered;

		private Calls(Map<String, String> helpers) {
			this.helpers = helpers;
		}

		@Override
		public @Nullable LispVal call(LispCons form, LispSymbol head) {
			if (form == this.entered) {
				this.entered = null;
				return null;
			}
			if (LispNames.FLET.equals(head.name()) || LispNames.LABELS.equals(head.name())) {
				Map<String, String> outside = new HashMap<>(this.helpers);
				if (form.cdr() instanceof LispCons definitions) {
					for (LispVal rest = definitions.car(); rest instanceof LispCons cell; rest = cell.cdr()) {
						if (cell.car() instanceof LispCons definition && definition.car() instanceof LispSymbol name) {
							outside.remove(libraryName(name.name()));
						}
					}
				}
				if (outside.size() == this.helpers.size()) {
					return null;
				}
				Calls inside = new Calls(outside);
				inside.entered = form;
				return CallSiteWalk.walk(form, inside);
			}
			String name = libraryName(head.name());
			String helper = name == null ? null : this.helpers.get(name);
			if (helper == null || !(form.cdr() instanceof LispCons arguments)) {
				return null;
			}
			boolean path = LispNames.JSON_SPAN.equals(name) || LispNames.JSON_VALUE.equals(name);
			if (!path && !(arguments.cdr() instanceof LispNil)) {
				// A wrong count stays the public call, which each backend compiles to the
				// interpreter's run-time program-error (compiler/BuiltinCallArity).
				return null;
			}
			LispCons walked = (LispCons) CallSiteWalk.arguments(arguments, this);
			// (json-span document segment...) as (helper document (list segment...)): the
			// helpers take the path as one list, so no call site conses a &rest list and
			// the address form's size rides in it as the first segment would.
			return SourceProvenance.inherit(form, new LispCons(new LispSymbol(helper),
					path ? new LispCons(walked.car(),
							new LispCons(new LispCons(new LispSymbol(LispNames.LIST), walked.cdr()), LispNil.INSTANCE))
							: walked));
		}

		@Override
		public LispVal rebuilt(LispCons original, LispVal rebuilt) {
			return SourceProvenance.inherit(original, rebuilt);
		}

	}

}
