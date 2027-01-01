package am.ik.rontolisp.clojure;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceLocation;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * Namespace forms of the Clojure lowering: ns/require/use/import, the loading of project
 * namespaces from the source path ({@link ClojureSourcePath}) and the libraries that are
 * lowerings ({@code clojure.string}, {@code clojure.set}, {@code clojure.test}). Which
 * var a name names is the hub's ({@link ClojureLowering#resolveVar}); this slice wires
 * the aliases and refers it reads.
 *
 * <p>
 * One slice of {@link ClojureLowering}: every method takes the hub as its first argument
 * and re-enters it for subforms.
 */
final class ClojureNamespaceLowering {

	private ClojureNamespaceLowering() {
	}

	/**
	 * A known-namespace call: the vars {@code ns} resolution already vetted, over the
	 * call's own items (whose head is ignored). {@code clojure.string} lowers to the core
	 * string operations, {@code clojure.set} to the set runtime.
	 */
	static LispVal namespaceCall(ClojureLowering ctx, ClojureLowering.VarRef ref, List<LispVal> items,
			@Nullable LispVal form) {
		if (ref.ns().equals(ClojureTestLowering.NAMESPACE)) {
			return ClojureTestLowering.testCall(ctx, ref.var(), items, form);
		}
		if (ref.ns().equals(ClojureSetLowering.NAMESPACE)) {
			return ClojureSetLowering.setCall(ctx, ref.var(), items);
		}
		if (ref.ns().equals(ClojureEdnLowering.NAMESPACE)) {
			return ClojureEdnLowering.ednCall(ctx, ref.var(), items);
		}
		if (ref.ns().equals(ClojureRingLowering.NAMESPACE)) {
			return ClojureRingLowering.ringCall(ctx, ref.var(), items);
		}
		if (ClojureKernelLowering.isKernelNamespace(ref.ns())) {
			return ClojureKernelLowering.kernelCall(ctx, ref.ns(), ref.var(), items);
		}
		if (ref.ns().equals(ClojureWasmLowering.NAMESPACE)) {
			return ClojureWasmLowering.call(ctx, ref.var(), items, form);
		}
		if (ref.ns().equals(ClojureWitLowering.NAMESPACE)) {
			return ClojureWitLowering.call(ctx, ref.var(), items, form);
		}
		return ClojureStringLowering.stringCall(ctx, ref.var(), items);
	}

	/**
	 * A known-namespace var as a function value: {@code clojure.string} lowers through
	 * the call lowering per arity, {@code clojure.set} names its runtime entry.
	 */
	static LispVal namespaceValue(ClojureLowering ctx, ClojureLowering.VarRef ref) {
		if (ref.ns().equals(ClojureTestLowering.NAMESPACE)) {
			return ClojureTestLowering.testValue(ctx, ref.var());
		}
		if (ref.ns().equals(ClojureSetLowering.NAMESPACE)) {
			return ClojureSetLowering.setValue(ref.var());
		}
		if (ref.ns().equals(ClojureEdnLowering.NAMESPACE)) {
			return ClojureEdnLowering.ednValue(ref.var());
		}
		if (ref.ns().equals(ClojureRingLowering.NAMESPACE)) {
			return ClojureRingLowering.ringValue(ref.var());
		}
		if (ClojureKernelLowering.isKernelNamespace(ref.ns())) {
			return ClojureKernelLowering.kernelValue(ctx, ref.ns(), ref.var());
		}
		if (ref.ns().equals(ClojureWasmLowering.NAMESPACE)) {
			return ClojureWasmLowering.value(ref.var());
		}
		if (ref.ns().equals(ClojureWitLowering.NAMESPACE)) {
			return ClojureWitLowering.value(ref.var());
		}
		return ClojureStringLowering.stringValue(ctx, ref.var());
	}

	/**
	 * The {@code clojure.java.io/reader} of a path before the namespace shipped as
	 * Clojure source: an {@code open} of the path, a stream producer the reader wrappers
	 * still recognize.
	 */
	static final String READER = "RONTOLISP::%CLOJURE-READER";

	/**
	 * The namespaces whose vars lower to core forms: {@code clojure.string},
	 * {@code clojure.set}, {@code clojure.edn}, {@code clojure.test}, the Ring adapter
	 * {@code ring.adapter.rontolisp}, the kernels of the built-in namespaces
	 * ({@link ClojureKernelLowering}), and the host boundary's {@code rontolisp.wasm} and
	 * {@code rontolisp.wit}.
	 */
	static boolean isKnownNamespace(String ns) {
		return ns.equals("clojure.string") || ns.equals(ClojureSetLowering.NAMESPACE)
				|| ns.equals(ClojureEdnLowering.NAMESPACE) || ns.equals(ClojureTestLowering.NAMESPACE)
				|| ns.equals(ClojureRingLowering.NAMESPACE) || ClojureKernelLowering.isKernelNamespace(ns)
				|| ns.equals(ClojureWasmLowering.NAMESPACE) || ns.equals(ClojureWitLowering.NAMESPACE);
	}

	/** Whether the namespace exports the var as a lowering. */
	static boolean isKnownVar(String ns, String var) {
		return ns.equals("clojure.string") && STRING_VARS.contains(var)
				|| ns.equals(ClojureSetLowering.NAMESPACE) && ClojureSetLowering.VARS.contains(var)
				|| ns.equals(ClojureEdnLowering.NAMESPACE) && ClojureEdnLowering.VARS.contains(var)
				|| ns.equals(ClojureTestLowering.NAMESPACE) && ClojureTestLowering.VARS.contains(var)
				|| ns.equals(ClojureRingLowering.NAMESPACE) && ClojureRingLowering.VARS.contains(var)
				|| ClojureKernelLowering.isKernelVar(ns, var)
				|| ns.equals(ClojureWasmLowering.NAMESPACE) && ClojureWasmLowering.VARS.contains(var)
				|| ns.equals(ClojureWitLowering.NAMESPACE) && ClojureWitLowering.VARS.contains(var);
	}

	/**
	 * The vars a namespace refers in full: per namespace, so {@code :refer :all} stays
	 * exact.
	 */
	static Set<String> varsOf(String ns) {
		if (ns.equals(ClojureTestLowering.NAMESPACE)) {
			return ClojureTestLowering.VARS;
		}
		if (ns.equals(ClojureSetLowering.NAMESPACE)) {
			return ClojureSetLowering.VARS;
		}
		if (ns.equals(ClojureEdnLowering.NAMESPACE)) {
			return ClojureEdnLowering.VARS;
		}
		if (ns.equals(ClojureRingLowering.NAMESPACE)) {
			return ClojureRingLowering.VARS;
		}
		Set<String> kernels = ClojureKernelLowering.varsOf(ns);
		if (kernels != null) {
			return kernels;
		}
		if (ns.equals(ClojureWasmLowering.NAMESPACE)) {
			return ClojureWasmLowering.VARS;
		}
		if (ns.equals(ClojureWitLowering.NAMESPACE)) {
			return ClojureWitLowering.VARS;
		}
		return STRING_VARS;
	}

	/** The {@code clojure.string} vars this front end implements. */
	static final Set<String> STRING_VARS = Set.of("join", "split", "split-lines", "upper-case", "lower-case",
			"capitalize", "trim", "triml", "trimr", "trim-newline", "blank?", "starts-with?", "ends-with?", "includes?",
			"index-of", "last-index-of", "replace", "replace-first", "escape", "re-quote-replacement", "reverse");

	/**
	 * The {@code java.lang} half of the oracle's fixed default-import list (not every
	 * {@code java.lang} class -- {@code AutoCloseable}, {@code Record} and {@code Module}
	 * are unresolved there too).
	 */
	private static final Set<String> JAVA_LANG = Set.of("AbstractMethodError", "Appendable", "ArithmeticException",
			"ArrayIndexOutOfBoundsException", "ArrayStoreException", "AssertionError", "Boolean", "Byte", "Character",
			"CharSequence", "Class", "ClassCastException", "ClassCircularityError", "ClassFormatError", "ClassLoader",
			"ClassNotFoundException", "CloneNotSupportedException", "Cloneable", "Comparable", "Deprecated", "Double",
			"Enum", "EnumConstantNotPresentException", "Error", "Exception", "ExceptionInInitializerError", "Float",
			"IllegalAccessError", "IllegalAccessException", "IllegalArgumentException", "IllegalMonitorStateException",
			"IllegalStateException", "IllegalThreadStateException", "IncompatibleClassChangeError",
			"IndexOutOfBoundsException", "InheritableThreadLocal", "InstantiationError", "InstantiationException",
			"Integer", "InternalError", "InterruptedException", "Iterable", "LinkageError", "Long", "Math",
			"NegativeArraySizeException", "NoClassDefFoundError", "NoSuchFieldError", "NoSuchFieldException",
			"NoSuchMethodError", "NoSuchMethodException", "NullPointerException", "Number", "NumberFormatException",
			"Object", "OutOfMemoryError", "Override", "Package", "Process", "ProcessBuilder", "Readable", "Runnable",
			"Runtime", "RuntimeException", "RuntimePermission", "SecurityException", "SecurityManager", "Short",
			"StackOverflowError", "StackTraceElement", "StrictMath", "String", "StringBuffer", "StringBuilder",
			"StringIndexOutOfBoundsException", "SuppressWarnings", "System", "Thread", "ThreadDeath", "ThreadGroup",
			"ThreadLocal", "Throwable", "TypeNotPresentException", "UnknownError", "UnsatisfiedLinkError",
			"UnsupportedClassVersionError", "UnsupportedOperationException", "VerifyError", "VirtualMachineError",
			"Void");

	/**
	 * The classes a simple name resolves to without an import, simple name to FQN: the
	 * oracle's {@code (ns-imports 'user)} (clj 1.12.6) -- {@link #JAVA_LANG} plus
	 * {@code Callable}, {@code BigInteger} and {@code BigDecimal}; its
	 * {@code clojure.lang.Compiler} is no class here.
	 */
	static final Map<String, String> DEFAULT_IMPORTS = defaultImports();

	private static Map<String, String> defaultImports() {
		Map<String, String> imports = new java.util.HashMap<>();
		for (String name : JAVA_LANG) {
			imports.put(name, "java.lang." + name);
		}
		imports.put("Callable", "java.util.concurrent.Callable");
		imports.put("BigInteger", "java.math.BigInteger");
		imports.put("BigDecimal", "java.math.BigDecimal");
		return Map.copyOf(imports);
	}

	/**
	 * Whether a core name is visible: everything outside a
	 * {@code (:refer-clojure :only [...])} set, minus a {@code :exclude} set. An
	 * invisible name is not a builtin, so a user definition of it wins.
	 */
	static boolean coreAllowed(ClojureLowering ctx, String name) {
		ClojureNsState here = ctx.ns();
		if (here.referClojureOnly != null && !here.referClojureOnly.contains(name)) {
			return false;
		}
		return !here.referClojureExclude.contains(name);
	}

	/**
	 * One {@code (ns name doc? attr-map? clause...)} form: switches to the namespace
	 * (creating it, and marking it loaded like the oracle's {@code ns}, so a later
	 * {@code require} of it reads no file), wires the {@code :require} / {@code :use}
	 * aliases and refers -- loading each project namespace they name -- the
	 * {@code :import} class names and the {@code :refer-clojure} filter, and defines
	 * nothing itself. Returns the required namespaces' init calls, which run here, in
	 * program order. Metadata, the docstring and the attr map are ignored, like the
	 * declaration itself.
	 */
	static List<LispVal> processNs(ClojureLowering ctx, LispVal form) {
		List<LispVal> items = ClojureLowerUtil.items(form);
		if (items == null || items.size() < 2) {
			throw new LispReadException("ns takes a name: " + form.print());
		}
		if (!(ClojureLowerUtil.stripMeta(items.get(1)) instanceof LispSymbol name)) {
			throw new LispReadException("ns takes a name, not " + items.get(1).print());
		}
		ctx.currentNs = name.name();
		ctx.createdNamespaces.add(name.name());
		// *ns* switches before the clauses load anything, like the oracle's ns
		List<LispVal> calls = new ArrayList<>();
		calls.add(ctx.nsSwitch(name.name()));
		calls.addAll(nsClauses(ctx, items));
		if (ctx.clojureScript) {
			// a ClojureScript port refers cljs.core as a Clojure namespace refers
			// clojure.core
			ClojureScriptPort.referCore(ctx);
		}
		// loaded once its clauses ran, like the oracle's ns: a require of it from a
		// namespace its own clauses load is a cycle, not a no-op
		ctx.loadedNamespaces.add(name.name());
		return calls;
	}

	/**
	 * The aliases, refers, imports or core names of a namespace are about to change.
	 */
	private static void aboutToChange(ClojureLowering ctx, String ns) {
		if (ctx.late != null) {
			ctx.late.changing(ns);
		}
	}

	private static List<LispVal> nsClauses(ClojureLowering ctx, List<LispVal> items) {
		List<LispVal> calls = new ArrayList<>();
		for (int i = 2; i < items.size(); i++) {
			LispVal clause = items.get(i);
			if (clause instanceof LispString) {
				continue; // the docstring
			}
			List<LispVal> parts = ClojureLowerUtil.items(clause);
			if (parts == null || parts.isEmpty()) {
				continue;
			}
			if (!(parts.get(0) instanceof LispSymbol head) || !head.name().startsWith(":")) {
				continue; // metadata and anything else that declares nothing
			}
			switch (head.name()) {
				case ":require" -> calls.addAll(requireSpecs(ctx, parts.subList(1, parts.size()), false));
				case ":require-macros" ->
					calls.addAll(ClojureScriptPort.requireMacros(ctx, parts.subList(1, parts.size())));
				case ":use" -> calls.addAll(requireSpecs(ctx, parts.subList(1, parts.size()), true));
				case ":import" -> importSpecs(ctx, parts.subList(1, parts.size()));
				case ":refer-clojure" -> referClojure(ctx, parts.subList(1, parts.size()));
				case ":load" -> calls.addAll(loadForms(ctx, parts.subList(1, parts.size())));
				case ":gen-class" -> {
					// a class is generated only by an AOT compile, which this front end
					// has no use for: the clause (and its options) declares nothing
				}
				default -> throw new LispReadException("ns clause " + head.name() + " is not supported yet");
			}
		}
		return calls;
	}

	/**
	 * {@code (in-ns 'name)}: switches to the namespace (creating it, but not marking it
	 * loaded -- the oracle's {@code in-ns} loads nothing), so the definitions and the
	 * {@code ::}-keywords below it belong there, and {@code *ns*} to it where it runs,
	 * answering nil (the oracle's answers the namespace). A quoted symbol, a bare symbol
	 * or a string names it directly (never evaluated); anything else leaves it alone.
	 */
	static LispVal inNsOf(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() == 2, "in-ns takes a namespace");
		String name = inNsName(items.get(1));
		if (name == null) {
			return ClojureLowering.NIL_CONST;
		}
		ctx.currentNs = name;
		ctx.createdNamespaces.add(name);
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"), ctx.nsSwitch(name), ClojureLowering.NIL_CONST);
	}

	/**
	 * The namespace an {@code in-ns} argument names: a quoted symbol, a bare symbol or a
	 * string, never evaluated; null for anything else.
	 */
	static @Nullable String inNsName(LispVal arg) {
		if (arg instanceof LispSymbol sym) {
			return sym.name();
		}
		if (arg instanceof LispString text) {
			return text.value();
		}
		List<LispVal> quoted = ClojureLowerUtil.items(arg);
		if (quoted != null && quoted.size() == 2 && ClojureLowerUtil.isSymbolNamed(quoted.get(0), "quote")
				&& quoted.get(1) instanceof LispSymbol sym) {
			return sym.name();
		}
		return null;
	}

	/**
	 * The libspecs of a {@code :require} (or {@code :use}, which refers everything by
	 * default): {@code [ns :as alias :refer [vars]/:all]} vectors, bare library symbols
	 * and prefix lists -- each either bare or quoted ({@code 'spec}, the oracle's
	 * bare-{@code require} spelling; the {@code ns} clauses quote implicitly, so both
	 * paths share this parser). An unquoted vector spec stays accepted too (a lenient
	 * superset: the oracle rejects it with a {@code ClassNotFoundException}). A
	 * {@code :reload} flag re-runs every project namespace the call names,
	 * {@code :reload-all} with every transitive dependency first, like the oracle;
	 * {@code :verbose} is skipped, like every other bare flag. Returns the namespaces'
	 * init calls, in libspec order.
	 */
	static List<LispVal> requireSpecs(ClojureLowering ctx, List<LispVal> specs, boolean referAll) {
		ClojureLowering.LoadMode mode = ClojureLowering.LoadMode.GUARDED;
		for (LispVal spec : specs) {
			LispVal unwrapped = unwrapQuote(spec);
			if (unwrapped instanceof LispSymbol flag && flag.name().startsWith(":")) {
				if (flag.name().equals(":reload-all")) {
					mode = ClojureLowering.LoadMode.RELOAD_ALL;
				}
				else if (flag.name().equals(":reload") && mode == ClojureLowering.LoadMode.GUARDED) {
					mode = ClojureLowering.LoadMode.RELOAD;
				}
			}
		}
		List<LispVal> calls = new ArrayList<>();
		for (LispVal spec : specs) {
			LispVal unwrapped = unwrapQuote(spec);
			if (unwrapped instanceof LispSymbol flag && flag.name().startsWith(":")) {
				continue; // :reload, :reload-all, :verbose and friends name no library
			}
			if (unwrapped instanceof LispSymbol bare) {
				// a bare symbol names one library, like the oracle (a prefix
				// takes the list form below): (:use clojure.test) refers it all
				LispVal call = requireOne(ctx, null, List.of(bare), referAll, spec, mode);
				if (call != null) {
					calls.add(call);
				}
				continue;
			}
			if (!ClojureBindingLowering.isVectorDatum(unwrapped)) {
				// a prefix list: (prefix member...) names prefix.member...
				// libraries -- quoted ('(prefix ...), the oracle's bare-require
				// spelling) or bare (the unquoted-vector leniency extended, shared
				// with the ns clauses which quote implicitly). Each member (bare
				// or quoted) is a symbol or a [...] vector resolved under the
				// prefix through requireOne.
				List<LispVal> prefixParts = ClojureLowerUtil.items(unwrapped);
				if (prefixParts == null || prefixParts.isEmpty()
						|| !(prefixParts.get(0) instanceof LispSymbol prefixName)
						|| prefixName.name().startsWith(":")) {
					throw new LispReadException("require takes library specs, not " + spec.print());
				}
				if (prefixParts.size() < 2) {
					// (prefix) names the prefix library itself, like a bare symbol.
					LispVal prefixCall = requireOne(ctx, null, prefixParts, referAll, spec, mode);
					if (prefixCall != null) {
						calls.add(prefixCall);
					}
					continue;
				}
				prefixMembers(ctx, prefixName.name(), prefixParts.subList(1, prefixParts.size()), referAll, spec, mode,
						calls);
				continue;
			}
			List<LispVal> parts = ClojureLowerUtil.items(unwrapped);
			if (parts == null || parts.size() < 2 || !(parts.get(1) instanceof LispSymbol prefixName)) {
				throw new LispReadException("require takes library specs, not " + spec.print());
			}
			if (parts.size() > 2 && !(parts.get(2) instanceof LispSymbol option && option.name().startsWith(":"))) {
				// the oracle's libspec?: a vector whose second element is a keyword (or
				// absent) names one library, any other is a prefix list --
				// [clojure.tools.analyzer [utils :refer [...]] [ast :as ast]]
				prefixMembers(ctx, prefixName.name(), parts.subList(2, parts.size()), referAll, spec, mode, calls);
				continue;
			}
			LispVal call = requireOne(ctx, null, parts.subList(1, parts.size()), referAll, spec, mode);
			if (call != null) {
				calls.add(call);
			}
		}
		return calls;
	}

	/**
	 * The members of a prefix list, each a symbol or a {@code [sub ...]} vector (bare or
	 * quoted) naming {@code prefix.sub}, loaded and wired in order into CALLS.
	 */
	private static void prefixMembers(ClojureLowering ctx, String prefix, List<LispVal> members, boolean referAll,
			LispVal spec, ClojureLowering.LoadMode mode, List<LispVal> calls) {
		for (LispVal member : members) {
			LispVal sub = unwrapQuote(member);
			if (sub instanceof LispSymbol sym) {
				LispVal subCall = requireOne(ctx, prefix, List.of(sym), referAll, spec, mode);
				if (subCall != null) {
					calls.add(subCall);
				}
				continue;
			}
			List<LispVal> subParts = ClojureLowerUtil.items(sub);
			if (subParts == null || subParts.isEmpty() || !ClojureBindingLowering.isVectorDatum(sub)
					|| subParts.size() < 2 || !(subParts.get(1) instanceof LispSymbol)) {
				throw new LispReadException("require takes library specs, not " + spec.print());
			}
			LispVal subCall = requireOne(ctx, prefix, subParts.subList(1, subParts.size()), referAll, spec, mode);
			if (subCall != null) {
				calls.add(subCall);
			}
		}
	}

	/**
	 * One libspec: the namespace loaded (a known library is a lowering, a project
	 * namespace its file, once per program read), then its {@code :as} alias and its
	 * refers wired into the current namespace. Like the oracle's {@code load-lib}, names
	 * are referred only by {@code use} or a {@code :refer} option -- a {@code require}
	 * with a bare {@code :only} or {@code :exclude} refers nothing -- and {@code :only}
	 * narrows the refer-all default of {@code use}, {@code :exclude} subtracting either
	 * way. Returns the namespace's init call in the call's load mode, or null when it has
	 * nothing to run.
	 */
	static @Nullable LispVal requireOne(ClojureLowering ctx, @Nullable String prefix, List<LispVal> parts, boolean use,
			LispVal spec, ClojureLowering.LoadMode mode) {
		String ns = ((LispSymbol) parts.get(0)).name();
		if (prefix != null) {
			ns = prefix + "." + ns;
		}
		String alias = null;
		String asAlias = null;
		boolean all = use;
		boolean refer = use;
		List<String> only = null;
		Set<String> exclude = new HashSet<>();
		Map<String, String> rename = Map.of();
		for (int i = 1; i < parts.size(); i += 2) {
			if (i + 1 >= parts.size() || !(parts.get(i) instanceof LispSymbol opt)) {
				throw new LispReadException("require takes option/value pairs, not " + spec.print());
			}
			LispVal arg = parts.get(i + 1);
			switch (opt.name()) {
				case ":as" -> {
					if (!(arg instanceof LispSymbol named)) {
						throw new LispReadException(":as takes an alias, not " + arg.print());
					}
					alias = named.name();
				}
				case ":as-alias" -> {
					if (!(arg instanceof LispSymbol named)) {
						throw new LispReadException(":as-alias takes an alias, not " + arg.print());
					}
					asAlias = named.name();
				}
				case ":refer" -> {
					refer = true;
					if (arg instanceof LispSymbol every && every.name().equals(":all")) {
						all = true;
					}
					else {
						only = referNames(arg, spec);
					}
				}
				case ":only" -> only = referNames(arg, spec);
				case ":exclude" -> exclude.addAll(referNames(arg, spec));
				case ":rename" -> rename = renameMap(arg, spec);
				// ClojureScript-only options a portable libspec carries: the oracle
				// accepts and ignores them, so `:refer-macros` refers nothing
				case ":include-macros", ":refer-macros" -> {
				}
				default -> throw new LispReadException("require option " + opt.name() + " is not supported yet");
			}
		}
		if (alias != null || asAlias != null || refer) {
			aboutToChange(ctx, ctx.currentNs);
		}
		if (asAlias != null && alias == null && !refer) {
			// an alias for the namespace's name alone: nothing is loaded or created
			ctx.ns().aliases.put(asAlias, ns);
			return null;
		}
		if (ns.equals(ClojureCoreNames.NAMESPACE)) {
			requireCore(ctx, alias, asAlias, !refer ? List.of() : only != null ? only : all ? null : List.of(), exclude,
					rename);
			return null;
		}
		boolean library = isKnownNamespace(ns);
		if (ClojureBuiltinNamespaces.isInternal(ns)) {
			// the lowering loads it for itself where it needs it
			throw new LispReadException(ns + " is the lowering's own namespace, no user surface");
		}
		if (ClojureKernelLowering.isKernelNamespace(ns)) {
			// the kernels are the built-in namespaces' own, no user surface
			String owner = ctx.loadingNamespaces.peek();
			if (owner == null || !ctx.builtinNamespaces.contains(owner)) {
				throw new LispReadException(ClojureKernelLowering.refusal(ns));
			}
			ctx.ns().aliases.putIfAbsent(ns, ns);
		}
		else if (library) {
			ctx.ns().aliases.putIfAbsent(ns, ns); // the fully-qualified spelling always
													// resolves
			ctx.requiredLibraries.add(ns);
		}
		else {
			if (ClojureBuiltinNamespaces.isLanguage(ns) && !ClojureBuiltinNamespaces.isShipped(ns)) {
				// the language's own libraries are lowerings or built-in files, never
				// project files; a contrib clojure.* library is found like any other
				String why = ClojureBuiltinNamespaces.languageNotShipped(ns);
				throw new LispReadException(why != null ? why : "unknown namespace: " + ns);
			}
			if (ctx.defersMissingLibraries && isMissing(ctx, ns)) {
				// reached only when the code around it runs: the oracle's load fails
				// there, so a program that never runs it, or catches it, keeps going
				return missingLibrary(ns);
			}
			// a dependency edge for :reload-all: the file being lowered owns it
			// (the innermost file on the loading stack), or the entry program's
			// namespace at its own top level
			String owner = !ctx.loadingNamespaces.isEmpty() ? ctx.loadingNamespaces.peek() : ctx.currentNs;
			if (!owner.equals(ns)) {
				ctx.namespaceDeps.computeIfAbsent(owner, k -> new LinkedHashSet<>()).add(ns);
			}
			if (ctx.late != null) {
				// the oracle loaded it before the program
				loadMapped(ctx, ns);
			}
			try {
				loadNamespace(ctx, ns);
			}
			catch (NeedsJvm ex) {
				if (!ctx.defersMissingLibraries) {
					throw ex;
				}
				return ClojureRefusals.refusal(ClojureRefusals.UNSUPPORTED_OPERATION, LispString.literal(ex.reason()));
			}
			if ((alias != null || refer) && !ctx.createdNamespaces.contains(ns)) {
				// the file defined no such namespace (its forms went into the
				// requiring one, like the oracle's load)
				throw new LispReadException(
						"namespace '" + ns + "' not found after loading '" + rootResource(ns) + "'");
			}
		}
		if (alias != null) {
			ctx.ns().aliases.put(alias, ns);
		}
		if (asAlias != null) {
			ctx.ns().aliases.put(asAlias, ns);
		}
		if (!refer) {
			return ctx.requireCall(ns, mode);
		}
		if (only != null) {
			for (String var : only) {
				if (!exclude.contains(var)) {
					checkReferable(ctx, ns, var, library);
					ctx.ns().refers.put(rename.getOrDefault(var, var), new ClojureLowering.VarRef(ns, var));
				}
			}
		}
		else if (all) {
			List<String> vars = new ArrayList<>(library ? varsOf(ns) : publicVarsOf(ctx, ns));
			if (!library && ctx.builtinNamespaces.contains(ns)) {
				// a part's vars too, which load where a name first reaches one
				vars.addAll(ClojureBuiltinNamespaces.partVars(ns));
			}
			for (String var : vars) {
				if (!exclude.contains(var)) {
					ctx.ns().refers.put(rename.getOrDefault(var, var), new ClojureLowering.VarRef(ns, var));
				}
			}
		}
		return ctx.requireCall(ns, mode);
	}

	/**
	 * A libspec of {@code clojure.core}, which the oracle loaded before any program
	 * (malli's and cuerdas' {@code [clojure.core :as c]}): nothing loads, the alias
	 * spells core names ({@link ClojureLowering#coreSpelling}), and each referred name
	 * reaches its core var again through the {@code :refer-clojure :rename} table, past a
	 * {@code :refer-clojure} filter that left it out.
	 * @param ctx the hub
	 * @param alias the {@code :as} alias, or null
	 * @param asAlias the {@code :as-alias} alias, or null
	 * @param referred the names {@code :refer} lists, every core name for null
	 * ({@code :refer :all}, {@code use})
	 * @param exclude what {@code :exclude} leaves out
	 * @param rename what {@code :rename} spells a referred name as
	 */
	private static void requireCore(ClojureLowering ctx, @Nullable String alias, @Nullable String asAlias,
			@Nullable List<String> referred, Set<String> exclude, Map<String, String> rename) {
		if (alias != null) {
			ctx.ns().aliases.put(alias, ClojureCoreNames.NAMESPACE);
		}
		if (asAlias != null) {
			ctx.ns().aliases.put(asAlias, ClojureCoreNames.NAMESPACE);
		}
		Iterable<String> names = referred != null ? referred : new java.util.TreeSet<>(ClojureCoreNames.NAMES);
		for (String var : names) {
			if (exclude.contains(var)) {
				continue;
			}
			if (!ClojureCoreNames.contains(var)) {
				throw new LispReadException(var + " does not exist");
			}
			ctx.ns().coreRenames.put(rename.getOrDefault(var, var), var);
		}
	}

	/**
	 * Refuses a refer of a name the namespace does not export: a known library's unknown
	 * var by name, a project namespace's missing or private var with the oracle's words.
	 */
	static void checkReferable(ClojureLowering ctx, String ns, String var, boolean library) {
		refuseLeftOut(ctx, ns, var);
		ctx.loadPartOf(ns, var);
		if (library) {
			if (!isKnownVar(ns, var)) {
				throw new LispReadException("unknown name: " + ns + "/" + var);
			}
			return;
		}
		ClojureNsState state = ctx.namespaces.get(ns);
		Boolean isPrivate = state == null ? null : state.interns.get(var);
		if (isPrivate == null) {
			throw new LispReadException(var + " does not exist");
		}
		if (isPrivate) {
			throw new LispReadException(var + " is not public");
		}
	}

	/**
	 * What {@code use} and {@code :refer :all} bring in from a project namespace: every
	 * public var it interns ({@code def}, {@code defn}, {@code defmacro},
	 * {@code defmulti}, a protocol and its methods, record constructors, {@code deftest},
	 * ...), in definition order; private vars stay out, like the oracle's
	 * {@code ns-publics}.
	 */
	static List<String> publicVarsOf(ClojureLowering ctx, String ns) {
		ClojureNsState state = ctx.namespaces.get(ns);
		List<String> out = new ArrayList<>();
		if (state != null) {
			for (Map.Entry<String, Boolean> intern : state.interns.entrySet()) {
				if (!intern.getValue()) {
					out.add(intern.getKey());
				}
			}
		}
		return out;
	}

	/**
	 * Whether a namespace is neither loaded nor loading and no root of the source path
	 * holds its file: what a {@code require} of it fails on ({@link #loadNamespace}).
	 */
	private static boolean isMissing(ClojureLowering ctx, String ns) {
		return !ctx.loadedNamespaces.contains(ns) && !ctx.loadingNamespaces.contains(ns)
				&& ClojureBuiltinNamespaces.notShipped(ns) == null && ctx.sourcePath.find(ns) == null;
	}

	/**
	 * The oracle's failure to load a namespace no root holds, where the load runs: its
	 * {@code FileNotFoundException}, in its words.
	 */
	private static LispVal missingLibrary(String ns) {
		String base = ClojureSourcePath.scriptBaseOf(ns);
		return ClojureRefusals.refusal(ClojureRefusals.FILE_NOT_FOUND, LispString
			.literal("Could not locate " + base + "__init.class, " + base + ".clj or " + base + ".cljc on classpath."));
	}

	/**
	 * What analyzes a form as the program lowers, for the macros that rewrite one
	 * ({@code clojure.core.async}'s {@code go}): it makes a class of its own and calls
	 * classes of the jars it depends on, neither of which a native image does
	 * ({@link ClojureFiles#loadsClasses()}).
	 */
	private static final String ANALYZER = "clojure.tools.analyzer.jvm";

	/**
	 * A load that reached {@link #ANALYZER} in a process that cannot run it: the failure
	 * of the {@code require} outside every library, whose position it takes
	 * ({@link ClojureLowering#positioned}), not of the library's form it came through.
	 */
	static final class NeedsJvm extends LispReadException {

		private final List<String> chain;

		/**
		 * A load refused.
		 * @param chain the namespaces, each loading the next, down to the analyzer
		 */
		private NeedsJvm(List<String> chain) {
			super(chain.get(0) + " needs java -jar rontolisp-exec.jar, not the native binary: it "
					+ chain.stream().skip(1).map(ns -> "requires " + ns + ", which ").collect(Collectors.joining())
					+ "loads and defines Java classes while the program lowers");
			this.chain = chain;
		}

		private NeedsJvm requiredBy(String ns) {
			List<String> longer = new ArrayList<>(this.chain);
			longer.add(0, ns);
			return new NeedsJvm(longer);
		}

	}

	/** The oracle's root resource of a namespace: {@code /demo/cyc_a}. */
	static String rootResource(String ns) {
		return "/" + ClojureSourcePath.scriptBaseOf(ns);
	}

	/**
	 * Loads a project namespace once per program read: nothing when it is already loaded
	 * (an {@code ns} form of the program, or an earlier {@code require}), else its file
	 * from the source path -- definitions ahead of the requiring form, statements into
	 * the namespace's init, whose flag and driver are emitted here -- lowered in place. A
	 * namespace already loading is the oracle's cyclic-load refusal; one no root holds is
	 * named with the roots searched.
	 */
	static void loadNamespace(ClojureLowering ctx, String ns) {
		if (ctx.loadedNamespaces.contains(ns)) {
			return;
		}
		if (ctx.loadingNamespaces.contains(ns)) {
			// the oracle's chain: the new request, then the pending loads innermost
			// first, the repeated one bracketed at both ends
			List<String> chain = new ArrayList<>();
			chain.add(ns);
			chain.addAll(ctx.loadingNamespaces);
			StringBuilder text = new StringBuilder();
			for (String pending : chain) {
				if (!text.isEmpty()) {
					text.append("->");
				}
				String resource = rootResource(pending);
				text.append(pending.equals(ns) ? "[ " + resource + " ]" : resource);
			}
			throw new LispReadException("Cyclic load dependency: " + text);
		}
		ClojureSourcePath.Found found = ctx.sourcePath.find(ns);
		if (found == null) {
			String notShipped = ClojureBuiltinNamespaces.notShipped(ns);
			if (notShipped != null) {
				throw new LispReadException(notShipped);
			}
			String base = ClojureSourcePath.scriptBaseOf(ns);
			throw new LispReadException("Could not locate " + base + ".clj or " + base + ".cljc on the source path"
					+ ctx.sourcePath.describeRoots());
		}
		if (found.builtin()) {
			String hostOnly = ctx.hostTarget ? null : ClojureBuiltinNamespaces.hostOnly(ns);
			if (hostOnly != null) {
				throw new LispReadException(hostOnly);
			}
			ctx.builtinNamespaces.add(ns);
			// rontolisp.http-urls defines nothing: its load is the program's choice to
			// read http: and https: URLs through its fetch
			ctx.readsHttpUrls |= ns.equals(ClojureIoLowering.HTTP_URLS);
		}
		if (ns.equals(ANALYZER) && !ctx.files.loadsClasses()) {
			throw new NeedsJvm(List.of(ns));
		}
		try {
			ctx.loadFile(ns, found);
		}
		catch (NeedsJvm ex) {
			// its ns form marked it loaded, which would answer the next require of it
			ctx.loadedNamespaces.remove(ns);
			throw ex.requiredBy(ns);
		}
		ctx.emitNamespaceInit(ns);
	}

	/**
	 * Loads a shipped namespace the oracle loads before the program
	 * ({@link ClojureBuiltinNamespaces#isStartup}) where a qualified name first reaches
	 * it: its definitions ahead ({@link ClojureLowering#loadAhead}), its init (if any)
	 * run there behind its loaded flag.
	 * @param ctx the hub
	 * @param ns the namespace
	 */
	static void preload(ClojureLowering ctx, String ns) {
		ctx.loadAhead(ns, () -> {
			loadNamespace(ctx, ns);
			LispVal init = ctx.requireCall(ns, ClojureLowering.LoadMode.GUARDED);
			if (init != null) {
				ctx.hoisted.add(init);
			}
		});
	}

	/**
	 * A refer of the current namespace into a known library ({@code clojure.string},
	 * ...): the var it lowers through, or null (no refer, or a project var's, which
	 * resolves as a var instead).
	 */
	static ClojureLowering.@Nullable VarRef libraryRefer(ClojureLowering ctx, String name) {
		ClojureLowering.VarRef referred = ctx.ns().refers.get(name);
		return referred != null && isKnownNamespace(referred.ns()) ? referred : null;
	}

	/**
	 * Refuses a qualified name whose head names a project namespace but whose var it does
	 * not define, with the oracle's words ({@code No such var: l/nope}) -- such a name is
	 * never a class.
	 */
	static void refuseMissingVar(ClojureLowering ctx, String name) {
		int slash = ClojureLowering.qualifierSlash(name);
		String ns = slash > 0 ? ctx.projectNamespaceOf(name.substring(0, slash)) : null;
		if (ns != null && ctx.lookupVar(name) == null) {
			refuseLeftOut(ctx, ns, name.substring(slash + 1));
			throw new LispReadException("No such var: " + name);
		}
	}

	/**
	 * Refuses by name a var the oracle's namespace has and the built-in one leaves out
	 * ({@code ring.util.response/file-response}), when the namespace was loaded from the
	 * built-in file.
	 */
	static void refuseLeftOut(ClojureLowering ctx, String ns, String var) {
		String why = ctx.builtinNamespaces.contains(ns) ? ClojureBuiltinNamespaces.leftOut(ns, var)
				: ClojureWitLowering.refusalOf(ctx, ns, var);
		if (why != null) {
			throw new LispReadException(why);
		}
	}

	/**
	 * The symbol a datum names literally: a quoted symbol's name, or null for any other
	 * datum (a computed one).
	 * @param datum the datum
	 * @return the name, or null
	 */
	static @Nullable String literalSymbol(LispVal datum) {
		List<LispVal> quoted = ClojureLowerUtil.items(ClojureLowerUtil.stripMeta(datum));
		if (quoted != null && quoted.size() == 2 && ClojureLowerUtil.isSymbolNamed(quoted.get(0), "quote")
				&& ClojureLowerUtil.stripMeta(quoted.get(1)) instanceof LispSymbol target
				&& !target.name().startsWith(":")) {
			return target.name();
		}
		return null;
	}

	/**
	 * The namespace a mapping or wiring designator names literally: a quoted symbol's
	 * name, a string literal's text, or the current namespace for {@code *ns*} -- null
	 * for anything computed, which only the run time sees.
	 * @param ctx the hub
	 * @param designator the designator datum
	 * @return the namespace name, or null
	 */
	static @Nullable String namespaceDesignator(ClojureLowering ctx, LispVal designator) {
		LispVal bare = ClojureLowerUtil.stripMeta(designator);
		if (bare instanceof LispSymbol sym && sym.name().equals("*ns*")) {
			return ctx.currentNs;
		}
		if (bare instanceof LispString text) {
			return text.value();
		}
		return literalSymbol(designator);
	}

	/**
	 * {@code ns-publics}, {@code ns-interns}, {@code ns-map}, {@code ns-refers},
	 * {@code ns-aliases} and {@code ns-imports} of a literal namespace: the map the
	 * lowering knows -- interns (public ones for {@code ns-publics}), refers, the
	 * referred core vars (for {@code ns-map}) and imports -- with var values and
	 * namespace objects. Anything computed refuses at run time, and an unknown namespace
	 * is the oracle's failure.
	 * @param ctx the hub
	 * @param name the mapping verb
	 * @param designator the namespace designator datum
	 * @return the lowered map
	 */
	static LispVal mappingsOf(ClojureLowering ctx, String name, LispVal designator) {
		String target = namespaceDesignator(ctx, designator);
		if (target == null) {
			return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-NS-COMPUTED-HERE"),
					LispString.literal(name), ctx.lower(designator));
		}
		return mappingsOfNamed(ctx, name, target, true);
	}

	/**
	 * A mapping verb's answer over the namespace of a name, as {@link #mappingsOf} lowers
	 * a literal one: for the program, where a large map builds in chunks no method
	 * outgrows, or for the macro-time image alone, which evaluates the one form and keeps
	 * nothing of it in the program.
	 * @param ctx the hub
	 * @param name the mapping verb
	 * @param target the namespace's name
	 * @param inProgram whether the form joins the program
	 * @return the lowered map
	 */
	static LispVal mappingsOfNamed(ClojureLowering ctx, String name, String target, boolean inProgram) {
		if (!ctx.knowsNamespace(target) && !isKnownNamespace(target) && !target.equals(ClojureCoreNames.NAMESPACE)) {
			return ClojureRefusals.refusal(ClojureRefusals.EXCEPTION,
					LispString.literal("No namespace: " + target + " found"));
		}
		loadMapped(ctx, target);
		String outer = ctx.currentNs;
		ctx.currentNs = target;
		try {
			List<LispVal> pairs = new ArrayList<>();
			switch (name) {
				case "ns-publics" -> internPairs(ctx, target, true, pairs);
				case "ns-interns" -> internPairs(ctx, target, false, pairs);
				case "ns-map" -> {
					internPairs(ctx, target, false, pairs);
					referPairs(ctx, target, pairs);
					corePairs(ctx, target, pairs);
					importPairs(ctx, target, pairs);
				}
				case "ns-refers" -> referPairs(ctx, target, pairs);
				case "ns-aliases" -> aliasPairs(ctx, target, pairs);
				default -> importPairs(ctx, target, pairs);
			}
			return inProgram ? mapsOf(ctx, pairs) : ClojureCollectionLowering.mapBuild(pairs);
		}
		finally {
			ctx.currentNs = outer;
		}
	}

	/**
	 * What the parts of a mapping verb's answer over a namespace are made of, in the
	 * order they merge -- a later part's entry over an earlier one's, as a later pair of
	 * one construction ({@link #mappingsOfNamed}): a string for a part that every
	 * namespace answering the same string holds alike, and null for the namespace's own,
	 * which only {@link #mappingsState} tells. {@code ns-map} is three parts -- the
	 * interns and refers, the referred core vars under the namespace's
	 * {@code refer-clojure} filter less those it names something of its own (several
	 * hundred, the same for nearly every namespace), the imports -- and any other verb
	 * one. The macro-time image builds a shared part once ({@code build-ns-map} of
	 * tools.analyzer.jvm asks for every namespace's mapping).
	 * @param ctx the hub
	 * @param name the mapping verb
	 * @param target the namespace's name
	 * @return each part's state, or null for a part that is the namespace's own
	 */
	static List<@Nullable String> mappingParts(ClojureLowering ctx, String name, String target) {
		List<@Nullable String> parts = new ArrayList<>();
		parts.add(null);
		if (!name.equals("ns-map") || !ctx.knowsNamespace(target) && !isKnownNamespace(target)
				&& !target.equals(ClojureCoreNames.NAMESPACE)) {
			return parts;
		}
		ClojureNsState ns = ctx.namespaces.get(target);
		StringBuilder core = new StringBuilder("core").append(ctx.rootSetters ? 's' : '-')
			.append(ctx.threadBinders ? 'b' : '-');
		StringBuilder imports = new StringBuilder("imports");
		if (ns != null) {
			for (Map.Entry<String, String> rename : new java.util.TreeMap<>(ns.coreRenames).entrySet()) {
				core.append('\0').append(rename.getKey()).append('=').append(rename.getValue());
			}
			core.append('\1');
			if (ns.referClojureOnly != null) {
				core.append('o').append(String.join("\0", new java.util.TreeSet<>(ns.referClojureOnly)));
			}
			core.append('\1').append(String.join("\0", new java.util.TreeSet<>(ns.referClojureExclude)));
			core.append('\1').append(String.join("\0", replacedCoreNames(ns)));
			for (Map.Entry<String, String> imported : new java.util.TreeMap<>(ns.classNames).entrySet()) {
				imports.append('\0').append(imported.getKey()).append('=').append(imported.getValue());
			}
		}
		parts.add(core.toString());
		parts.add(imports.toString());
		return parts;
	}

	/**
	 * One part of a mapping verb's answer over the namespace of a name
	 * ({@link #mappingParts}), for the macro-time image alone: its entries as one map,
	 * the oracle's {@code No namespace: n found} for a namespace that does not exist.
	 * @param ctx the hub
	 * @param name the mapping verb
	 * @param target the namespace's name
	 * @param part the part's index among {@link #mappingParts}
	 * @return the lowered map
	 */
	static LispVal mappingPartOfNamed(ClojureLowering ctx, String name, String target, int part) {
		if (!name.equals("ns-map") || !ctx.knowsNamespace(target) && !isKnownNamespace(target)
				&& !target.equals(ClojureCoreNames.NAMESPACE)) {
			return mappingsOfNamed(ctx, name, target, false);
		}
		loadMapped(ctx, target);
		String outer = ctx.currentNs;
		ctx.currentNs = target;
		try {
			List<LispVal> pairs = new ArrayList<>();
			switch (part) {
				case 0 -> {
					internPairs(ctx, target, false, pairs);
					referPairs(ctx, target, pairs);
				}
				case 1 -> corePairs(ctx, target, pairs);
				default -> importPairs(ctx, target, pairs);
			}
			return ClojureCollectionLowering.mapBuild(pairs);
		}
		finally {
			ctx.currentNs = outer;
		}
	}

	/**
	 * Loads a startup namespace a mapping verb names where it is first reached, like a
	 * qualified name reaching one: its definitions are the program's, so a mapping the
	 * macro-time image asks for loads it before the mapping lowers as a macro body's.
	 * @param ctx the hub
	 * @param target the namespace's name
	 */
	static void loadMapped(ClojureLowering ctx, String target) {
		if (ClojureBuiltinNamespaces.isStartup(target) && !ctx.loadedNamespaces.contains(target)) {
			preload(ctx, target);
		}
	}

	/**
	 * What a mapping verb's answer over a namespace is made of, as one string: whether
	 * the namespace exists and is loaded, its interns, refers, aliases, imports and core
	 * filter, and of every var it maps the kind, the definition count and the metadata
	 * generation its site carries -- a var is one object per name, so an answer built
	 * under an equal string holds the same vars under the same names, each as its newest
	 * site left it. The macro-time image keeps an answer by this string
	 * ({@code build-ns-map} of tools.analyzer.jvm asks for every namespace's mapping
	 * after each expansion).
	 * @param ctx the hub
	 * @param target the namespace's name
	 * @return the state
	 */
	static String mappingsState(ClojureLowering ctx, String target) {
		StringBuilder state = new StringBuilder();
		state.append(ctx.knowsNamespace(target) ? 'k' : '-')
			.append(ctx.loadedNamespaces.contains(target) ? 'l' : '-')
			.append(ctx.rootSetters ? 's' : '-')
			.append(ctx.threadBinders ? 'b' : '-');
		ClojureNsState ns = ctx.namespaces.get(target);
		if (ns == null) {
			return state.toString();
		}
		for (Map.Entry<String, Boolean> intern : ns.interns.entrySet()) {
			state.append('\0').append(intern.getKey()).append(intern.getValue() ? '-' : '+');
			varState(ctx, ClojureLowering.varKey(target, intern.getKey()), state);
		}
		state.append('\1');
		for (Map.Entry<String, ClojureLowering.VarRef> refer : new java.util.TreeMap<>(ns.refers).entrySet()) {
			ClojureLowering.VarRef var = refer.getValue();
			state.append('\0').append(refer.getKey()).append('=').append(var.ns()).append('/').append(var.var());
			varState(ctx, ClojureLowering.varKey(var.ns(), var.var()), state);
		}
		state.append('\1');
		for (Map<String, String> names : List.of(ns.aliases, ns.classNames, ns.coreRenames)) {
			for (Map.Entry<String, String> named : new java.util.TreeMap<>(names).entrySet()) {
				state.append('\0').append(named.getKey()).append('=').append(named.getValue());
			}
			state.append('\1');
		}
		if (ns.referClojureOnly != null) {
			state.append('o').append(String.join("\0", new java.util.TreeSet<>(ns.referClojureOnly)));
		}
		state.append('\1').append(String.join("\0", new java.util.TreeSet<>(ns.referClojureExclude)));
		return state.toString();
	}

	/** What a site of the var carries beyond its name, appended to STATE. */
	static void varState(ClojureLowering ctx, String key, StringBuilder state) {
		ClojureVarLowering.VarMeta meta = ctx.varMetas.get(key);
		state.append(':')
			.append(ctx.globals.get(key))
			.append(ctx.defnCounts.getOrDefault(key, 0))
			.append(ctx.globalDirectFuns.contains(key) ? 'd' : '-')
			.append(ctx.dynamicVars.contains(key) ? 'y' : '-')
			.append(meta == null ? 0 : meta.generation());
	}

	/**
	 * PAIRS as a map: directly, or -- past 120 pairs -- bounded by construction, each
	 * 60-pair chunk a top-level defun of its own merged at run time, so no method
	 * outgrows the backends' size limits (a clojure.core mapping is several hundred
	 * pairs).
	 * @param ctx the hub
	 * @param pairs the alternating keys and values
	 * @return the lowered map
	 */
	private static LispVal mapsOf(ClojureLowering ctx, List<LispVal> pairs) {
		if (pairs.size() <= 240) {
			return ClojureCollectionLowering.mapBuild(pairs);
		}
		List<LispVal> calls = new ArrayList<>();
		for (int i = 0; i < pairs.size(); i += 120) {
			LispSymbol chunk = ctx.freshTemp();
			LispVal defun = ClojureLowerUtil.list(ClojureLowerUtil.sym("defun"), chunk, ClojureLowerUtil.list(),
					ClojureCollectionLowering
						.mapBuild(new ArrayList<>(pairs.subList(i, Math.min(i + 120, pairs.size())))));
			ctx.hoisted.add(defun);
			if (ctx.macroEvaluator != null) {
				// a macro body reading the mapping calls the chunk while it expands
				// (tools.reader's resolve-symbol under its syntax-quote macro)
				ctx.macroEvaluator.define(defun);
			}
			calls.add(ClojureLowerUtil.list(chunk));
		}
		List<LispVal> merge = new ArrayList<>();
		merge.add(new LispSymbol("RONTOLISP::%CLOJURE-NS-MAP-MERGE"));
		merge.addAll(calls);
		return ClojureLowerUtil.list(merge);
	}

	/** The interned vars of TARGET in PAIRS: public ones only when PUBLICS. */
	private static void internPairs(ClojureLowering ctx, String target, boolean publics, List<LispVal> pairs) {
		if (target.equals(ClojureCoreNames.NAMESPACE)) {
			// every core var the subset implements (an unimplemented one
			// resolves to nil, like resolve of it, and stays out)
			for (String var : new java.util.TreeSet<>(ClojureCoreNames.NAMES)) {
				LispVal value = mappedCoreVar(ctx, var);
				if (value != ClojureLowering.NIL_CONST) {
					pairs.add(quotedSymbol(ctx, var));
					pairs.add(value);
				}
			}
			return;
		}
		if (isKnownNamespace(target)) {
			for (String var : new java.util.TreeSet<>(varsOf(target))) {
				pairs.add(quotedSymbol(ctx, var));
				pairs.add(namespaceValue(ctx, new ClojureLowering.VarRef(target, var)));
			}
			return;
		}
		ClojureNsState state = ctx.namespaces.get(target);
		if (state == null) {
			return;
		}
		for (Map.Entry<String, Boolean> intern : state.interns.entrySet()) {
			if (!publics || !intern.getValue()) {
				pairs.add(quotedSymbol(ctx, intern.getKey()));
				pairs.add(ClojureVarLowering.resolved(ctx, intern.getKey()));
			}
		}
	}

	/** The referred vars of TARGET in PAIRS. */
	private static void referPairs(ClojureLowering ctx, String target, List<LispVal> pairs) {
		ClojureNsState state = ctx.namespaces.get(target);
		if (state == null) {
			return;
		}
		for (String name : new java.util.TreeSet<>(state.refers.keySet())) {
			pairs.add(quotedSymbol(ctx, name));
			pairs.add(ClojureVarLowering.resolved(ctx, name));
		}
	}

	/**
	 * The referred core vars of TARGET in PAIRS, under its refer-clojure filter: a name
	 * the namespace interns or refers is that var's alone ({@link #replacedCoreNames}).
	 */
	private static void corePairs(ClojureLowering ctx, String target, List<LispVal> pairs) {
		ClojureNsState state = ctx.namespaces.get(target);
		Set<String> replaced = state == null ? Set.of() : replacedCoreNames(state);
		for (String var : new java.util.TreeSet<>(ClojureCoreNames.NAMES)) {
			if (!coreAllowed(ctx, var) || replaced.contains(var)) {
				continue;
			}
			LispVal value = mappedCoreVar(ctx, var);
			if (value != ClojureLowering.NIL_CONST) {
				pairs.add(quotedSymbol(ctx, var));
				pairs.add(value);
			}
		}
		if (state != null) {
			for (Map.Entry<String, String> rename : new java.util.TreeMap<>(state.coreRenames).entrySet()) {
				if (replaced.contains(rename.getKey())) {
					continue;
				}
				LispVal value = mappedCoreVar(ctx, rename.getValue());
				if (value != ClojureLowering.NIL_CONST) {
					pairs.add(quotedSymbol(ctx, rename.getKey()));
					pairs.add(value);
				}
			}
		}
	}

	/**
	 * The names a namespace would refer a core var under and maps to a var of its own
	 * instead, interned or referred: the oracle replaces the core refer, with a warning.
	 * @param state the namespace
	 * @return the names, sorted
	 */
	private static Set<String> replacedCoreNames(ClojureNsState state) {
		Set<String> names = new java.util.TreeSet<>();
		for (Set<String> own : List.of(state.interns.keySet(), state.refers.keySet())) {
			for (String name : own) {
				if (ClojureCoreNames.contains(name) || state.coreRenames.containsKey(name)) {
					names.add(name);
				}
			}
		}
		return names;
	}

	/**
	 * The var of a core name as a mapping lists it, noted as such, or nil for a name the
	 * subset does not implement. Its root is the lowering's own value, so a verb's among
	 * them is no name the program spells: reading a mapping makes no program lower at run
	 * time ({@link ClojureRunTime#reachesAny}; {@code eval}, {@code require},
	 * {@code ns-map} ...), and turns on none of what a verb the program names asks of the
	 * whole program ({@link ClojureLowering#unasked}; {@code alter-var-root},
	 * {@code with-bindings*}, {@code bound-fn*} ...).
	 */
	private static LispVal mappedCoreVar(ClojureLowering ctx, String name) {
		LispVal var = ctx.unasked(() -> ClojureVarLowering.resolved(ctx, ClojureCoreNames.PREFIX + name));
		if (var != ClojureLowering.NIL_CONST) {
			ctx.mappedCoreVars.add(var);
		}
		return var;
	}

	/**
	 * The imported classes of TARGET in PAIRS, each its class value: the explicit imports
	 * over the default ones they shadow.
	 */
	private static void importPairs(ClojureLowering ctx, String target, List<LispVal> pairs) {
		Map<String, String> imports = new java.util.TreeMap<>(DEFAULT_IMPORTS);
		ClojureNsState state = ctx.namespaces.get(target);
		if (state != null) {
			imports.putAll(state.classNames);
		}
		for (Map.Entry<String, String> imported : imports.entrySet()) {
			pairs.add(quotedSymbol(ctx, imported.getKey()));
			// the class value, as the oracle maps an import to its Class
			ctx.noteClassValue(imported.getValue());
			pairs.add(ClojureInteropLowering.classValueForm(imported.getValue()));
		}
	}

	/**
	 * The aliases of TARGET in PAIRS: each alias to its namespace object. A known
	 * library's own name, which the table holds beside its aliases, is none.
	 */
	private static void aliasPairs(ClojureLowering ctx, String target, List<LispVal> pairs) {
		ClojureNsState state = ctx.namespaces.get(target);
		if (state == null) {
			return;
		}
		for (Map.Entry<String, String> alias : new java.util.TreeMap<>(state.aliases).entrySet()) {
			if (alias.getKey().equals(alias.getValue()) && isKnownNamespace(alias.getValue())) {
				continue;
			}
			pairs.add(quotedSymbol(ctx, alias.getKey()));
			pairs.add(ClojureCoreSpecials.namespaceObject(alias.getValue()));
		}
	}

	/** NAME as a quoted symbol lowered where it is read, like user code reads it. */
	private static LispVal quotedSymbol(ClojureLowering ctx, String name) {
		return ctx.lower(ClojureLowerUtil.list(new LispSymbol("quote"), new LispSymbol(name)));
	}

	/**
	 * {@code (refer ns & filters)}: the namespace loaded and its vars referred into the
	 * current one -- bare, every public one (like {@code use} without an alias);
	 * {@code :only}, {@code :exclude} and {@code :rename} narrow -- answering nil.
	 * Anything computed refuses at run time.
	 * @param ctx the hub
	 * @param deferMissing whether a missing library fails where the call runs (in a body)
	 * rather than where it lowers
	 * @param items the call, head included
	 * @return the lowered call
	 */
	static LispVal referOf(ClojureLowering ctx, boolean deferMissing, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() >= 2, "refer takes a namespace");
		String ns = literalSymbol(items.get(1));
		if (ns == null) {
			return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-REFER-HERE"), ctx.lower(items.get(1)),
					ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), ctx.lowers(items, 2)));
		}
		List<LispVal> parts = new ArrayList<>();
		parts.add(new LispSymbol(ns));
		parts.addAll(items.subList(2, items.size()));
		boolean outer = ctx.defersMissingLibraries;
		ctx.defersMissingLibraries = deferMissing;
		try {
			LispVal call = requireOne(ctx, null, parts, true, items.get(1), ClojureLowering.LoadMode.GUARDED);
			return call == null ? ClojureLowering.NIL_CONST
					: ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"), call, ClojureLowering.NIL_CONST);
		}
		finally {
			ctx.defersMissingLibraries = outer;
		}
	}

	/**
	 * {@code (alias alias-sym ns-sym)}: the alias wired into the current namespace for
	 * the forms below, answering nil. Anything computed refuses at run time.
	 * @param ctx the hub
	 * @param items the call, head included
	 * @return the lowered call
	 */
	static LispVal aliasOf(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() == 3, "alias takes an alias and a namespace");
		String alias = literalSymbol(items.get(1));
		String ns = literalSymbol(items.get(2));
		if (alias == null || ns == null) {
			return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-ALIAS-HERE"), ctx.lower(items.get(1)),
					ctx.lower(items.get(2)));
		}
		aboutToChange(ctx, ctx.currentNs);
		ctx.ns().aliases.put(alias, ns);
		return ClojureLowering.NIL_CONST;
	}

	/**
	 * {@code (ns-unmap ns sym)}: the mapping forgotten where the program lowers -- an
	 * intern, a refer, or a referred core var -- answering nil. Anything computed refuses
	 * at run time.
	 * @param ctx the hub
	 * @param items the call, head included
	 * @return the lowered call
	 */
	static LispVal unmapOf(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() == 3, "ns-unmap takes a namespace and a symbol");
		String ns = namespaceDesignator(ctx, items.get(1));
		String name = literalSymbol(items.get(2));
		if (ns == null || name == null) {
			return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-NS-UNMAP-HERE"), ctx.lower(items.get(1)),
					ctx.lower(items.get(2)));
		}
		aboutToChange(ctx, ns);
		ClojureNsState state = ctx.namespaces.get(ns);
		if (state != null) {
			state.interns.remove(name);
			state.refers.remove(name);
			state.coreRenames.remove(name);
			if (ClojureCoreNames.contains(name)) {
				state.referClojureExclude.add(name);
			}
		}
		else if (ClojureCoreNames.contains(name)) {
			ctx.namespaces.computeIfAbsent(ns, ignored -> new ClojureNsState()).referClojureExclude.add(name);
		}
		return ClojureLowering.NIL_CONST;
	}

	/**
	 * {@code (ns-unalias ns alias)}: the alias forgotten where the program lowers,
	 * answering nil. Anything computed refuses at run time.
	 * @param ctx the hub
	 * @param items the call, head included
	 * @return the lowered call
	 */
	static LispVal unaliasOf(ClojureLowering ctx, List<LispVal> items) {
		ClojureLowerUtil.isTrue(items.size() == 3, "ns-unalias takes a namespace and an alias");
		String ns = namespaceDesignator(ctx, items.get(1));
		String alias = literalSymbol(items.get(2));
		if (ns == null || alias == null) {
			return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-NS-UNALIAS-HERE"), ctx.lower(items.get(1)),
					ctx.lower(items.get(2)));
		}
		aboutToChange(ctx, ns);
		ClojureNsState state = ctx.namespaces.get(ns);
		if (state != null) {
			state.aliases.remove(alias);
		}
		return ClojureLowering.NIL_CONST;
	}

	/**
	 * The text of the file a literal {@code load-file} path names: a path of the file
	 * system, relative to the working directory, as the oracle's
	 * {@code Compiler/loadFile} opens it -- whatever namespace the call stands in.
	 * @param ctx the hub
	 * @param path the path
	 * @return the file's text
	 */
	static String fileTextOf(ClojureLowering ctx, String path) {
		String text = ctx.files.read(ctx.files.resolve(null, path));
		if (text == null) {
			// the oracle's FileInputStream refusal
			throw new LispReadException(path + " (No such file or directory)");
		}
		return text;
	}

	static List<String> referNames(LispVal arg, LispVal spec) {
		// a quoted filter evaluates to the vector or map, like the oracle's
		List<LispVal> elements = ClojureLowerUtil.items(unwrapQuote(arg));
		if (elements == null || elements.isEmpty()) {
			throw new LispReadException("a :refer/:only/:exclude takes a vector of names, not " + spec.print());
		}
		// a vector, or a list like the oracle's (reader) spelling
		int from = elements.get(0) == ClojureReader.VECTOR ? 1 : 0;
		List<String> names = new ArrayList<>();
		for (LispVal element : elements.subList(from, elements.size())) {
			if (!(element instanceof LispSymbol named) || named.name().startsWith(":")) {
				throw new LispReadException("a :refer/:only/:exclude takes a vector of names, not " + spec.print());
			}
			names.add(named.name());
		}
		return names;
	}

	/**
	 * The class specs of an {@code :import}: bare classes and {@code (package ...)}
	 * lists.
	 */
	static void importSpecs(ClojureLowering ctx, List<LispVal> specs) {
		aboutToChange(ctx, ctx.currentNs);
		for (LispVal spec : specs) {
			LispVal unwrapped = unwrapQuote(spec);
			if (unwrapped instanceof LispSymbol single) {
				importClass(ctx, single.name());
				continue;
			}
			List<LispVal> parts = ClojureLowerUtil.items(unwrapped);
			// a [pkg Class ...] vector leads with the reader's marker, a (pkg Class ...)
			// list does not
			int head = parts != null && !parts.isEmpty() && parts.get(0) == ClojureReader.VECTOR ? 1 : 0;
			if (parts == null || parts.size() <= head || !(parts.get(head) instanceof LispSymbol pack)) {
				throw new LispReadException("import takes class names, not " + spec.print());
			}
			for (int i = head + 1; i < parts.size(); i++) {
				if (!(parts.get(i) instanceof LispSymbol named)) {
					throw new LispReadException("import takes class names, not " + spec.print());
				}
				importClass(ctx, pack.name() + "." + named.name());
			}
		}
	}

	static void importClass(ClojureLowering ctx, String fqn) {
		int dot = fqn.lastIndexOf('.');
		ctx.ns().classNames.put(dot < 0 ? fqn : fqn.substring(dot + 1), fqn);
		// where no host is, a dependency's class read as Clojure loads here, so an
		// instance call below on a receiver hinted with it finds the type's interface
		ClojurePortableClasses.loaded(ctx, fqn);
	}

	/**
	 * The options of a {@code (:refer-clojure ...)} clause: {@code :only},
	 * {@code :exclude}.
	 */
	static void referClojure(ClojureLowering ctx, List<LispVal> opts) {
		aboutToChange(ctx, ctx.currentNs);
		Map<String, String> rename = Map.of();
		for (int i = 0; i < opts.size(); i += 2) {
			if (i + 1 >= opts.size() || !(opts.get(i) instanceof LispSymbol opt)) {
				throw new LispReadException(":refer-clojure takes option/value pairs");
			}
			switch (opt.name()) {
				case ":only" -> ctx.ns().referClojureOnly = new HashSet<>(referNames(opts.get(i + 1), opts.get(i + 1)));
				case ":exclude" -> ctx.ns().referClojureExclude.addAll(referNames(opts.get(i + 1), opts.get(i + 1)));
				case ":rename" -> rename = renameMap(opts.get(i + 1), opts.get(i + 1));
				default -> throw new LispReadException(":refer-clojure option " + opt.name() + " is not supported yet");
			}
		}
		// a renamed core var is referred under its new name only; a name the clause
		// leaves out of the core renames nothing
		for (Map.Entry<String, String> entry : rename.entrySet()) {
			if (coreAllowed(ctx, entry.getKey())) {
				ctx.ns().referClojureExclude.add(entry.getKey());
				ctx.ns().coreRenames.put(entry.getValue(), entry.getKey());
			}
		}
	}

	/**
	 * The {@code :rename {old new}} map of a libspec or a {@code :refer-clojure} clause,
	 * as old name to new name.
	 */
	static Map<String, String> renameMap(LispVal arg, LispVal spec) {
		// a quoted filter evaluates to the map, like the oracle's
		List<LispVal> entries = ClojureLowerUtil.items(unwrapQuote(arg));
		if (entries == null || entries.isEmpty() || !ClojureLowerUtil.isSymbolNamed(entries.get(0), "%hash-map")
				|| entries.size() % 2 == 0) {
			throw new LispReadException(":rename takes a map of names, not " + spec.print());
		}
		Map<String, String> renames = new LinkedHashMap<>();
		for (int i = 1; i < entries.size(); i += 2) {
			if (!(entries.get(i) instanceof LispSymbol from) || !(entries.get(i + 1) instanceof LispSymbol to)
					|| from.name().startsWith(":") || to.name().startsWith(":")) {
				throw new LispReadException(":rename takes a map of names, not " + spec.print());
			}
			renames.put(from.name(), to.name());
		}
		return renames;
	}

	/**
	 * The files of a {@code (load "path" ...)} call or a {@code (:load "path" ...)} ns
	 * clause: each lowered in place (once per program read, like a namespace file) and
	 * run unconditionally where the call stands, in the current namespace -- the file
	 * evaluates there and its own {@code in-ns} does not outlive it. A path is a string
	 * literal: the file is read while the program lowers.
	 * @return the calls that run the files' statements, in order
	 */
	static List<LispVal> loadForms(ClojureLowering ctx, List<LispVal> paths) {
		List<LispVal> calls = new ArrayList<>();
		for (LispVal arg : paths) {
			if (!(arg instanceof LispString path)) {
				throw new LispReadException("load takes string literal paths: " + arg.print());
			}
			LispVal call = loadOne(ctx, path.value());
			if (call != null) {
				calls.add(call);
			}
		}
		return calls;
	}

	/**
	 * {@code load} as a value: paths arrive evaluated, so they load where a lowering runs
	 * as the program runs and refuse where none does; of none, nil, like the call of
	 * none.
	 * @return the value form
	 */
	static LispVal loadValue() {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), new LispSymbol("RONTOLISP::%CLOJURE-LOAD-V"));
	}

	/**
	 * A {@code load} call of a computed path: the paths evaluated and handed to the
	 * run-time library's load, which lowers the call over them where a lowering runs as
	 * the program runs and refuses where none does.
	 * @param ctx the hub
	 * @param items the call, head included
	 * @return the lowered call, or null when every path is a string literal
	 */
	static @Nullable LispVal computedLoadOf(ClojureLowering ctx, List<LispVal> items) {
		for (LispVal path : items.subList(1, items.size())) {
			if (!(path instanceof LispString)) {
				return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-LOAD-HERE"),
						ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), ctx.lowers(items, 1)));
			}
		}
		return null;
	}

	/**
	 * One {@code load}: a path with a leading slash is root-relative, any other is
	 * relative to the directory of the current namespace's file, like the oracle's.
	 */
	private static @Nullable LispVal loadOne(ClojureLowering ctx, String path) {
		String relative;
		if (path.startsWith("/")) {
			relative = path.substring(1);
		}
		else {
			String own = ClojureSourcePath.resourceOf(ctx.currentNs);
			relative = own.substring(0, own.lastIndexOf('/') + 1) + path;
		}
		String unit = "load:" + ctx.currentNs + ":" + relative;
		if (!ctx.loadedNamespaces.contains(unit)) {
			if (ctx.loadingNamespaces.contains(unit)) {
				throw new LispReadException("Cyclic load dependency: /" + relative);
			}
			// the oracle's RT.load: the .clj under any root, then the .cljc
			ClojureSourcePath.Found found = ctx.sourcePath.findFile(relative + ".clj");
			if (found == null) {
				found = ctx.sourcePath.findFile(relative + ".cljc");
			}
			if (found == null) {
				throw new LispReadException("Could not locate " + relative + ".clj or " + relative
						+ ".cljc on the source path" + ctx.sourcePath.describeRoots());
			}
			ctx.unitFiles.put(unit, found.resource());
			ctx.loadFile(unit, found);
			ctx.emitNamespaceInit(unit);
		}
		return ctx.requireCall(unit, ClojureLowering.LoadMode.RELOAD);
	}

	/**
	 * The libspecs of a top-level {@code require} / {@code use} / {@code import} call.
	 */
	static List<LispVal> specsOf(List<LispVal> items, String what) {
		ClojureLowerUtil.isTrue(items.size() >= 2, what + " takes library specs");
		return items.subList(1, items.size());
	}

	/**
	 * Whether a {@code require} or {@code use} call computes a spec, as the oracle
	 * evaluates every argument of the function: an unquoted symbol naming a local or a
	 * var, or an unquoted list calling a local, a var, a {@code clojure.core} name or any
	 * qualified name (no prefix list's head has a namespace: spec.alpha's gen requires
	 * {@code (c/symbol ns)} through an alias of {@code clojure.core}). A bare symbol
	 * naming nothing, a bare vector and a bare prefix list stay the specs the leniency
	 * reads ({@link #unwrapQuote}); until 2026-10-29 a local's name was read as a
	 * library's ({@code (let [n 'clojure.set] (require n))} looked for {@code n}).
	 * @param ctx the hub
	 * @param items the call, head included
	 * @return {@code true} when the call loads at run time
	 */
	static boolean computesSpecs(ClojureLowering ctx, List<LispVal> items) {
		for (LispVal spec : items.subList(1, items.size())) {
			LispVal bare = ClojureLowerUtil.stripMeta(spec);
			if (bare != unwrapQuote(bare)) {
				continue;
			}
			if (bare instanceof LispSymbol symbol && !symbol.name().startsWith(":") && ctx.known(symbol.name())) {
				return true;
			}
			List<LispVal> parts = ClojureLowerUtil.items(bare);
			if (parts != null && !parts.isEmpty() && !ClojureBindingLowering.isVectorDatum(bare)
					&& parts.get(0) instanceof LispSymbol head
					&& (ctx.known(head.name()) || ClojureCoreNames.contains(head.name())
							|| ClojureLowering.qualifierSlash(head.name()) >= 0)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * A {@code require} or {@code use} of computed specs: every argument evaluated and
	 * handed to the run-time library's load, which lowers the call over the values where
	 * a lowering runs as the program runs and refuses where none does.
	 * @param ctx the hub
	 * @param what {@code require} or {@code use}
	 * @param items the call, head included
	 * @return the lowered call
	 */
	static LispVal computedLoad(ClojureLowering ctx, String what, List<LispVal> items) {
		return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-LOAD-LIBS-V"), LispString.literal(what),
				ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), ctx.lowers(items, 1)));
	}

	/**
	 * A libspec unquoted: {@code 'spec} and {@code spec} spell the same library, whether
	 * the spec is a bare symbol, a {@code [...]} vector or a prefix list -- the oracle
	 * quotes every bare-{@code require} spec, while the {@code ns} clauses quote
	 * implicitly. Unquoted vector specs stay accepted too (a lenient superset: the oracle
	 * rejects them with a {@code ClassNotFoundException}).
	 */
	static LispVal unwrapQuote(LispVal spec) {
		List<LispVal> parts = ClojureLowerUtil.items(spec);
		if (parts != null && parts.size() == 2 && ClojureLowerUtil.isSymbolNamed(parts.get(0), "quote")) {
			return parts.get(1);
		}
		return spec;
	}

	/**
	 * A slash name resolved through the aliases: {@code s/join} with {@code s} for
	 * {@code clojure.string}, or the fully-qualified {@code clojure.string/join}. Null
	 * when the head is no alias and no known namespace, so the call keeps falling through
	 * to interop and the unknown-name refusal.
	 */
	static ClojureLowering.@Nullable VarRef resolveQualified(ClojureLowering ctx, String name) {
		int slash = name.indexOf('/');
		if (slash <= 0) {
			return null;
		}
		String head = name.substring(0, slash);
		String tail = name.substring(slash + 1);
		if (tail.isEmpty() || tail.indexOf('/') >= 0) {
			return null;
		}
		String ns = ctx.ns().aliases.get(head);
		if (ns == null && isKnownNamespace(head) && resolvesWithoutRequire(ctx, head)) {
			// a fully-qualified name reaches an oracle-boot-loaded namespace
			// (string, edn), one of our own (the ring adapter, the kernels,
			// wasm/wit), or one the program required anywhere (a loaded
			// namespace is globally visible, like the oracle's); any other
			// known namespace (an unrequired set, test) falls through to the
			// oracle's class lookup failure, like an unloaded file namespace
			// (g12)
			ns = head;
		}
		if (ns == null) {
			return null;
		}
		if (!isKnownVar(ns, tail)) {
			if (isKnownNamespace(ns)) {
				throw new LispReadException("unknown name: " + ns + "/" + tail);
			}
			return null;
		}
		return new ClojureLowering.VarRef(ns, tail);
	}

	/**
	 * Whether a fully-qualified name reaches a known namespace with no alias: an
	 * oracle-boot-loaded one, one of our own (which have no oracle behavior to match), or
	 * one the program required anywhere -- a loaded namespace is globally visible, like
	 * the oracle's, so a require in another namespace (or an earlier top-level datum)
	 * counts.
	 */
	static boolean resolvesWithoutRequire(ClojureLowering ctx, String head) {
		return ClojureBuiltinNamespaces.isBootLoaded(head) || !ClojureBuiltinNamespaces.isLanguage(head)
				|| ctx.requiredLibraries.contains(head);
	}

	/** A class name resolved: dotted as written, imported, or a default import. */
	static String resolveClass(ClojureLowering ctx, String name) {
		if (name.indexOf('.') >= 0) {
			return name;
		}
		String imported = ctx.ns().classNames.get(name);
		if (imported != null) {
			return imported;
		}
		return DEFAULT_IMPORTS.getOrDefault(name, name);
	}

	/**
	 * Whether the slash form's head names a class: imported, a default import, dotted or
	 * capitalized.
	 */
	static boolean isClasslike(ClojureLowering ctx, String head) {
		return ctx.ns().classNames.containsKey(head) || DEFAULT_IMPORTS.containsKey(head) || head.indexOf('.') >= 0
				|| (!head.isEmpty() && Character.isUpperCase(head.charAt(0)));
	}

	// atoms and quotes

}
