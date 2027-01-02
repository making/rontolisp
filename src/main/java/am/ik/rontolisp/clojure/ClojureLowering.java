package am.ik.rontolisp.clojure;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceLocation;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * The EXPERIMENTAL Clojure front end's lowering: datums to the Common Lisp core forms the
 * pipeline already consumes. A deliberately small subset, enough to state what a Clojure
 * front end over this pipeline looks like; anything else is refused by name.
 *
 * <p>
 * Binding model: every identifier mangles behind {@link #PREFIX} ({@code c%}), so no user
 * name collides with a core form, a built-in or the reader's markers; a global var's
 * symbol carries its namespace ({@code c%ns/name}, {@code user}'s keeping the bare
 * {@code c%name}), so every namespace has its own vars. {@code defn} is a {@code defun}
 * (the direct call and the tree shaker keep working); a head-position call to a
 * {@code VARIABLE}-kind name (a parameter, a {@code let}/{@code loop} binding, a
 * {@code def}'d variable) is a {@code funcall} of the value cell, while a {@code defn}
 * name stays a direct call; a multi-arity {@code defn} is one {@code defun} per arity
 * plus a dispatch {@code defun} picking by argument count (like {@code case-lambda});
 * {@code declare} registers forward names in the pre-scan and lowers to {@code nil};
 * {@code def} a top-level {@code setq} (inside a body it still sets the global when the
 * body runs); {@code fn} and {@code #(...)} a {@code lambda} (the {@code #(...)}
 * arguments travel as one rest list), a multi-arity {@code fn} a single {@code lambda}
 * over {@code &rest} dispatching per arity, a named {@code fn} a {@code labels}
 * self-binding; {@code let} a {@code let*} (Clojure's let is sequential);
 * {@code loop}/{@code recur} a {@code labels} self call (the interpreter's tail calls
 * make it constant-stack). Binding patterns destructure: a vector pattern binds
 * positionally through the seq view ({@code nth}, {@code &} the rest as a seq,
 * {@code :as} the whole), a map pattern through the table-aware read
 * ({@code :keys}/{@code :syms}/{@code :strs}, explicit locals, {@code :as}, {@code :or}
 * defaults) -- in {@code let}, {@code loop} and {@code fn}/ {@code defn} parameters
 * alike. Threading ({@code ->}/{@code ->>}/{@code as->}) is a pure datum rewrite;
 * {@code doto}/{@code cond->}/{@code cond->>}/ {@code some->}/{@code some->>} thread
 * around one temporary; {@code list*} is a right fold of {@code cons} over the seq view.
 * A multimethod ({@code defmulti}) is a method table plus a dispatcher {@code defun}
 * applying each call's dispatch value to it ({@code defmethod} stores,
 * {@code remove-method} drops, {@code get-method} reads); hierarchies
 * ({@code derive}/{@code underive}/{@code isa?}/{@code parents}/{@code ancestors}/
 * {@code descendants}/{@code make-hierarchy}/{@code prefer-method}, {@code defmulti}
 * {@code :hierarchy}) widen the dispatch through the global hierarchy value or a custom
 * one, while protocols stay refused by name; the imperative loops and comprehensions
 * lower like the rest ({@code doseq} over the seq view answering nil, {@code dotimes}
 * over the integers below a count, {@code for} as a strict list comprehension with
 * {@code :when}/{@code :while}/{@code :let}, plus the strict {@code dorun}/ {@code doall}
 * companions). Collections: a vector literal is a {@code vector} call; a map literal is
 * an {@code equal} hash table built by {@code rontolisp:plist-hash-table} (lists and
 * nested maps key structurally; vectors and tables key by identity, like the runtime),
 * never mutated in place -- every verb that "changes" a map builds a fresh table, which
 * is what keeps the persistent semantics observable; a set literal is the same table with
 * each member stored under itself, wrapped as {@code (:C%SET table)} so a verb can tell a
 * set from a map (the wrapper prints as written, like vectors in CL notation); a seq is a
 * STRICT list view -- lists pass through untouched, vectors and strings coerce, maps
 * contribute one two-vector per entry and sets one member per element (both in the
 * table's walk order, unspecified), nil and the false object are empty, anything else
 * signals -- so {@code first}/{@code rest}/{@code next}/{@code seq}/{@code cons}/
 * {@code concat}/{@code map}/{@code filter}/{@code reduce}/{@code apply}/
 * {@code nth}/{@code take}/{@code drop} all run over every collection while the list path
 * stays a no-copy identity. Laziness is the memoized-thunk wrapper
 * {@code (:C%LAZY cell)}: {@code lazy-seq} builds one over its body (run at most once per
 * object), {@code lazy-cat} nests {@code concat} over per-member wrappers, and
 * {@code repeat}/{@code cycle}/{@code iterate}/{@code repeatedly} build wrapper chains
 * (their finite arities answer strict lists); an end-less {@code range} stays refused by
 * name, and {@code range} with an end builds the strict list. {@code take} steps through
 * one wrapper at a time and
 * {@code drop}/{@code first}/{@code rest}/{@code next}/{@code seq}/
 * {@code cons}/{@code concat}/{@code map}/{@code filter} realize through the same view,
 * so {@code (take 5 (iterate inc 0))} terminates; printing a wrapper (or a list holding a
 * lazy tail) realizes it as it writes, like the oracle (an infinite one prints without
 * end). There is no chunking: every element realizes singly. {@code nth} and {@code quot}
 * as VALUES are correctly-ordered lambdas wrapping the primitive (a bare {@code #'NTH}
 * would have the operands backwards). A keyword {@code :foo} is the list
 * {@code (:C%KEYWORD "foo")} holding its spelling verbatim (case-preserved, so {@code :a}
 * and {@code :A} stay apart and compare unequal);
 * {@code println}/{@code print}/{@code str} spell it with its colon, and a keyword in
 * call position {@code (:k m)} (or with a default {@code (:k m dflt)}) is the same
 * table-aware read {@code get} lowers to. {@code false} is a DISTINCT non-{@code NIL}
 * object -- the value of {@code rontolisp::%clojure-false}, bound before anything else
 * runs, a symbol spelled {@code false} -- so {@code (= false nil)} is false and
 * {@code (nil?
 * false)} is false. It is falsey in every conditional: {@code if}/{@code when}/
 * {@code cond}/{@code and}/{@code or}/{@code not} lower their tests to an explicit
 * null-or-false check, and every boolean-answering builtin ({@code =}, the comparisons,
 * {@code not}, the {@code ?} predicates) answers {@code T} or the false object. Printing
 * spells the three values out: {@code println}/{@code print} show
 * {@code true}/{@code false}/{@code nil}, {@code str} shows {@code true}/{@code false}
 * and {@code ""} for {@code nil}; {@code println}/{@code print} join their parts with a
 * single space (like the oracle) while {@code str} concatenates bare, and
 * {@code pr}/{@code prn}/{@code pr-str} are the readable arms (strings print quoted).
 * Every conversion runs through the spliced {@code clojure.lisp} library
 * ({@code rontolisp::%clojure-str-of} for strings,
 * {@code rontolisp::%clojure-write-datum} straight to the stream for the print family),
 * so collections print in Clojure notation ({@code [1 :a s]}, {@code {:a 1}},
 * {@code #{1}}, {@code (true false nil :k)}) and the print family answers nil, like the
 * oracle. A lowering error names the innermost form's position ({@code file:line:column}
 * when the file is known) through the reader's offsets. Transients edit one copy in place
 * ({@link ClojureTransientLowering}). State is a tagged one-vector cell ({@code atom}
 * builds it, {@code deref} reads it, {@code swap!}/{@code reset!}/
 * {@code compare-and-set!} rewrite it); errors are {@code handler-case} inside
 * {@code unwind-protect} ({@code try}, every catch class catch-all) with {@code throw}
 * over {@code error} -- an exception (an {@code ex-info}, a throwable construction, a
 * caught condition, a host {@code Throwable}) signals as a condition carrying its class,
 * message, data and cause, anything else through its printed rendering; dispatch is a
 * method table plus a dispatcher {@code defun} ({@code defmulti}/{@code defmethod});
 * namespaces wire aliases and refers ({@code clojure.string} over the core string
 * operations, {@code clojure.set} over its spliced runtime, {@code clojure.java.io} for
 * {@code reader} only, a project namespace's file lowered once ahead of the form that
 * requires it); interop lowers to the {@code java:} surface. A {@code defmacro} is a
 * compile-time expander (one lambda over the call's argument list, the same function the
 * runtime table entry holds for {@code macroexpand-1}/{@code macroexpand}) plus
 * datum-to-datum expansion at lower time, so every backend runs expanded code;
 * syntax-quote lowers to {@code quote} with unquote splicing over the mangled namespace
 * ({@code x#} one gensym per expansion); {@code gensym} is the ordinary uninterned
 * symbol. {@code var}/{@code #'} stays refused. The reader spells characters, radix
 * integers and exact {@code M} decimals, and refuses regex literals by name.
 */
public final class ClojureLowering {

	/**
	 * What every mangled identifier starts with. Contains a lowercase letter on purpose.
	 */
	static final String PREFIX = "c%";

	/**
	 * The variable holding the Clojure false value, as spelled in the emitted program --
	 * the distinct-object treatment {@code scheme.lisp}'s {@code #f} uses: a dedicated
	 * object, distinct from {@code NIL}, bound before anything else runs, so no backend
	 * learns a Clojure name.
	 */
	static final String FALSE_VARIABLE = "RONTOLISP::%CLOJURE-FALSE";

	/**
	 * The false value's own spelling: a symbol, so it prints as {@code false} -- the one
	 * {@code java:} passes as Java's false ({@link LispNames#JAVA_FALSE}), so Clojure's
	 * false crosses to Java as the oracle's does.
	 */
	static final String FALSE_VALUE_NAME = LispNames.JAVA_FALSE;

	static final LispVal NIL_CONST = LispNil.INSTANCE;

	static final LispVal TRUE_CONST = LispTrue.INSTANCE;

	/**
	 * The macro runtime's function answering a namespace's macro scope by its name: a
	 * constant in a program, a call back into the lowering in the macro-time evaluator.
	 */
	public static final String MACRO_SCOPE = ClojureMacroLowering.MACRO_SCOPE;

	/**
	 * The hierarchy runtime's search for the method of a dispatch value no row holds
	 * exactly, {@code (c%h-find name methods prefers hier default object dv)}: one
	 * {@code isa?} per row, each a walk of the value's classes where it names one. A
	 * program runs it as it is; the macro-time evaluator keeps its answers.
	 */
	public static final String DISPATCH_FIND = ClojureHierarchyLowering.HIERARCHY_FIND;

	static final LispSymbol AMPERSAND_REST = new LispSymbol("&REST");

	/**
	 * The library string builder behind {@code str}/{@code pr-str} parts, the
	 * {@code clojure.string/join} elements and the multimethod miss messages: the value's
	 * Clojure-notation string, so no backend prints the wrappers.
	 */
	static final LispSymbol CLOJURE_STR_OF = new LispSymbol("RONTOLISP::%CLOJURE-STR-OF");

	/**
	 * The library direct writer behind {@code println}/{@code print}/{@code pr}/
	 * {@code prn} parts: the value in Clojure notation straight to
	 * {@code *standard-output*}, answering nil.
	 */
	static final LispSymbol CLOJURE_WRITE_DATUM = new LispSymbol("RONTOLISP::%CLOJURE-WRITE-DATUM");

	/**
	 * The library string builder behind {@code print-str}/{@code prn-str}/
	 * {@code println-str}: a list of values, a readable flag and a newline flag in, the
	 * printed text out.
	 */
	static final LispSymbol CLOJURE_PRINT_STR = new LispSymbol("RONTOLISP::%CLOJURE-PRINT-STR");

	static final LispSymbol ELSE = new LispSymbol(":else");

	final List<LispVal> forms = new ArrayList<>();

	/**
	 * Every global var defined (or pre-scanned) so far, by var key ({@code ns/name},
	 * {@link #varKey}): a namespace's vars are its own, like the oracle's, so two
	 * namespaces may define one name.
	 */
	final Map<String, Kind> globals = new HashMap<>();

	/**
	 * How many {@code defn}/{@code defn-} definitions each var key has lowered so far. A
	 * redefined {@code defn} gets a fresh internal name per definition (see
	 * {@link #defnSym}), so a {@code (def g f)} between two definitions captures the
	 * definition current at that point while the call sites below each definition call
	 * the newest -- the interpreter and the compiled backends lowering the same names.
	 * Keyed by var key, so every namespace versions its own names; a session keeps the
	 * counts across buffers, like the globals.
	 */
	final Map<String, Integer> defnCounts = new HashMap<>();

	/**
	 * How many definitions of each var key a lowering that pins its calls lowered -- the
	 * whole-program pass of an open program: each version's calls name that version's
	 * cell, so a redefinition that re-points the callers ({@link #repointsRedefinitions})
	 * re-points every one of them.
	 */
	final Map<String, Integer> pinnedDefnCounts = new HashMap<>();

	/**
	 * The metadata each var's newest definition recorded, by var key: what a {@code #'}
	 * site lowered after it answers (see {@link ClojureVarLowering}). A session keeps it
	 * across buffers, like the globals.
	 */
	final Map<String, ClojureVarLowering.VarMeta> varMetas = new HashMap<>();

	/**
	 * The var keys whose value cell may hold the unbound root: a {@code declare}d name
	 * and a value-less {@code def}, pre-scanned and lowered. A {@code defonce} of one
	 * tests the root too, so it binds an unbound var.
	 */
	final Set<String> unboundCapable = new HashSet<>();

	/**
	 * The var keys a read of the value cell was lowered against while the var was only
	 * declared ({@link #noteDeclaredRootRead}): the {@code defn} defining one stores its
	 * function there too.
	 */
	final Set<String> declaredRootReads = new HashSet<>();

	/**
	 * The var keys a file starts with the unbound root in their value cell, in lowering
	 * order (see {@link ClojureVarLowering#unboundRoot}).
	 */
	final Set<String> unboundRoots = new LinkedHashSet<>();

	/**
	 * The var keys the macro-time image's {@code intern} found or made while this
	 * lowering ran (a macro body's inline cache, made while its call site expands): a
	 * name naming none of the program's own vars names one of these, which
	 * {@link #lookupVar} then declares -- interned, unbound when the program starts.
	 */
	final Set<String> macroTimeInterns = new HashSet<>();

	/**
	 * The var keys a valued {@code def} or {@code defonce} lowered above the current
	 * form, in lowering order: their value cell holds a root. A {@code defn} over one
	 * notifies with that root as the replaced one.
	 */
	final Set<String> valuedAbove = new HashSet<>();

	/**
	 * The var keys a {@code declare} lowered above the current form: their value cell
	 * holds the unbound root until a valued definition replaces it. A {@code defn} over
	 * one notifies with the unbound root as the replaced one.
	 */
	final Set<String> declaredAbove = new HashSet<>();

	/**
	 * Whether code this lowering has not seen may still join the program: a session's
	 * later buffers, or what a program lowering at run time ({@link ClojureRunTime})
	 * hands the lowering as it runs. A decision that must hold for code no pre-scan sees
	 * takes its open shape: a protocol's dispatchers walk, a ref tracks its history, a
	 * macro's table holds its expander, a name only declared so far may still be defined.
	 */
	boolean open;

	/**
	 * What a closed pass of a program whose target lowers as the program runs asks of the
	 * forms joining it ({@link #joined}): once they reach a lowering verb the program is
	 * open, and the pass stops at the next namespace or top-level datum it finishes
	 * ({@link #reopenWhereReached}). Null in any other lowering.
	 */
	ClojureRunTime.@Nullable Reach reach;

	/**
	 * A closed pass stopping where its program turned out open ({@link #reach}): what the
	 * pass would lower from here on, the open pass lowers again. No stack: it is no
	 * error.
	 */
	private static final class Reopening extends RuntimeException {

		private static final long serialVersionUID = 1L;

		Reopening() {
			super(null, null, false, false);
		}

	}

	/**
	 * Forms joining the program where they stay: a loaded namespace's definitions and
	 * init, a top-level datum's forms.
	 * @param forms the forms
	 */
	void joined(List<LispVal> forms) {
		if (this.reach != null) {
			this.reach.join(forms);
		}
	}

	/**
	 * Stops a closed pass whose forms so far reach a lowering verb ({@link #reach}),
	 * between two namespaces or top-level datums -- not under a macro body's evaluation,
	 * which could catch the stop and would leave the macro-time image half way.
	 */
	void reopenWhereReached() {
		if (this.reach != null && this.reach.reaches()
				&& (this.macroEvaluator == null || !this.macroEvaluator.evaluating())) {
			throw new Reopening();
		}
	}

	/**
	 * Whether an open program carries every runtime the run-time library reaches from the
	 * start -- the ex-info, hierarchy, protocol and STM runtimes -- rather than the ones
	 * its own forms use: a compiled class's library links what it calls when the class is
	 * compiled, so a value a form lowered as it runs makes (an exception, a protocol's
	 * extension) must find the runtime there. The interpreter resolves a function when it
	 * is called, so a runtime travels with the form that first needs it.
	 */
	boolean carriesRuntimes;

	/**
	 * Whether the datum being lowered lowers after code before it already ran: a
	 * session's buffer, or a form lowered at run time. Nothing lowered before can lower
	 * again, so a miss that would lower a whole program again ({@link #redefMisses})
	 * refuses instead, and what a whole program settles once lowered (an unbound root, a
	 * caught binding, a Java face) settles at the site.
	 */
	boolean incremental;

	/**
	 * Whether this lowering reads a REPL's inputs: {@code *repl*} is true, the REPL's
	 * refers resolve, and an input may read the class of the condition its {@code *e}
	 * holds.
	 */
	boolean repl;

	/**
	 * Whether the program is lowered for a target where the host is: the interpreter and
	 * the JVM, where a {@code java:} member can be called -- and can throw, and take an
	 * exception -- unlike wasm, where {@code java:} is a call-time error. Only such a
	 * program binds a caught host exception ({@link #bindCaught}) and backs its
	 * exceptions with host ones ({@code ClojureStateLowering.exInfoRuntime}); a wasm one
	 * lowers as if no host existed.
	 */
	boolean hostTarget = true;

	/**
	 * The throwable classes the program builds exceptions of (a construction's class,
	 * ex-info's {@code clojure.lang.ExceptionInfo}): what the host exception standing for
	 * one is built as ({@code ClojureStateLowering.hostExceptionOf}).
	 */
	final Set<String> hostExceptionClasses = new LinkedHashSet<>();

	/** The classes of {@link #hostExceptionClasses} the session's builder covers. */
	final Set<String> hostExceptionClassesEmitted = new LinkedHashSet<>();

	/**
	 * Whether every {@code #'} site of a value-cell var registers its root setter: the
	 * program holds an {@code alter-var-root} of a var it does not spell as {@code #'x}
	 * (or takes {@code alter-var-root} as a value), found by the pre-scan or, inside a
	 * macro expansion, by the pass before this one ({@link #rootSetterMiss}).
	 */
	boolean rootSetters;

	/**
	 * Whether this pass met a computed {@code alter-var-root} with {@link #rootSetters}
	 * off: the program lowers again with it on ({@link #lower}).
	 */
	boolean rootSetterMiss;

	/** Whether this pass lowered a value-cell var site without its root setter. */
	boolean unsetVarSites;

	/**
	 * Whether every {@code #'} site of a dynamic var carries its binder, the closure
	 * {@code with-bindings} and a {@code push-thread-bindings} pair bind the var through:
	 * the program names one of them, found by the pre-scan or, inside a required file or
	 * a macro expansion, by the pass before this one ({@link #threadBinderMiss}). A
	 * session carries them always: a later input may bind what an earlier one made.
	 */
	boolean threadBinders;

	/**
	 * Whether this pass met a thread binding with {@link #threadBinders} off after a
	 * dynamic var site went without its binder: the program lowers again with it on.
	 */
	boolean threadBinderMiss;

	/** Whether this pass lowered a dynamic var site without its binder. */
	boolean unboundDynamicSites;

	/**
	 * Whether this pass met a {@code bound-fn} or {@code bound-fn*}: its capture
	 * enumerates the program's dynamic vars, so a pass that declared more of them after
	 * one standing where it is called ({@link #capturedDynamics}) lowers again with the
	 * full set seeded ({@link #lower}).
	 */
	boolean boundFnUsed;

	/**
	 * How many dynamic vars the pass had declared when its first capture standing where
	 * it is called lowered ({@code ClojureStateLowering.captureHere}), or -1 before any.
	 * The set only grows, so every such capture named every dynamic var exactly when the
	 * pass ends with as many. One read through the program's one function
	 * ({@link #frameCaptures}) needs no count.
	 */
	int capturedDynamics = -1;

	/**
	 * The names the lexically enclosing {@code with-local-vars} forms bind, innermost
	 * last: a {@code bound-fn*} captures their cells beside the program's dynamic vars,
	 * and a {@code var} of one reads the local cell. A binding entered dynamically
	 * (through a called function) is not captured, only a lexically enclosing one.
	 */
	final Deque<Set<String>> localVarScopes = new ArrayDeque<>();

	/**
	 * The scopes the enclosing {@code with-local-vars} forms bind their cells in, by
	 * identity: a name whose innermost binding is one of them is the cell itself
	 * ({@link #isOwnLocalVar}), which a local of the same name inside the form is not.
	 */
	final Set<Map<String, Kind>> localVarScopeMaps = Collections.newSetFromMap(new IdentityHashMap<>());

	/**
	 * The lowered {@code with-local-vars} forms answering one of their own cells, by
	 * identity: a function whose body ends in one answers a var no site names
	 * ({@link #freshVarMakers}).
	 */
	final Set<LispVal> freshVarAnswers = Collections.newSetFromMap(new IdentityHashMap<>());

	/**
	 * The functions whose current definition answers a {@code with-local-vars} cell of
	 * its own, by var key (tools.reader's {@code make-var}): a whole program's call names
	 * the definition current where it lowers, so an {@code alter-var-root} of the call's
	 * answer reaches no var a site names ({@link ClojureVarLowering#isFreshVar}).
	 */
	final Set<String> freshVarMakers = new HashSet<>();

	/**
	 * The {@code doto} temporaries holding a var no site names
	 * ({@link ClojureVarLowering#isFreshVar}), whose steps may alter its root.
	 */
	final Set<String> freshVarLocals = new HashSet<>();

	/**
	 * The cell names of the {@code with-local-vars} forms the pre-scan stands in,
	 * innermost last ({@link #mayBeFreshVar}).
	 */
	private final Deque<Set<String>> scannedLocalVars = new ArrayDeque<>();

	/**
	 * Every namespace the lowering has seen, by name; {@link #currentNs} names the one
	 * the forms lower in.
	 */
	final Map<String, ClojureNsState> namespaces = new HashMap<>();

	/**
	 * The namespace the forms lower in, and the one {@code ::}-keywords resolve against:
	 * the file's {@code ns} name (the seam reads the whole file, so the form order
	 * decides), or the session's {@code *ns*} (an {@code ns} or {@code in-ns} buffer
	 * switches it for the buffers below it). The oracle starts a REPL in {@code user}, so
	 * that is the default.
	 */
	String currentNs = "user";

	/**
	 * The root of {@code *file*}: the entry file's path, absolute where the host has a
	 * working directory, or {@code NO_SOURCE_PATH} (a session, a read without a file).
	 */
	String rootFile = ClojureCoreSpecials.NO_SOURCE_PATH;

	/**
	 * The root of {@code *source-path*}: the entry file's name, or
	 * {@code NO_SOURCE_FILE}.
	 */
	String rootSourcePath = ClojureCoreSpecials.NO_SOURCE_FILE;

	/**
	 * The {@code *file*} of the file the forms lower in: the root, or a required
	 * namespace's path below its source root while its file lowers -- what a macro body
	 * reads where it expands.
	 */
	String loadingFile = ClojureCoreSpecials.NO_SOURCE_PATH;

	/** The {@code *source-path*} beside {@link #loadingFile}. */
	String loadingSourcePath = ClojureCoreSpecials.NO_SOURCE_FILE;

	/**
	 * The library namespaces a {@code require} named ({@code clojure.set},
	 * {@code clojure.test}): {@code find-ns} finds them, like the ones the oracle loads
	 * before the program ({@link #STARTUP_NAMESPACES}).
	 */
	final Set<String> requiredLibraries = new HashSet<>();

	/**
	 * The library namespaces {@code clj -M} has loaded before the program runs (the
	 * shipped ones among them, {@link ClojureBuiltinNamespaces#startup}, load on their
	 * first qualified reference here).
	 */
	static final List<String> STARTUP_NAMESPACES = startupNamespaces();

	private static List<String> startupNamespaces() {
		Set<String> names = new java.util.TreeSet<>(
				List.of("clojure.core", "clojure.edn", "clojure.java.io", "clojure.string"));
		names.addAll(ClojureBuiltinNamespaces.startup());
		return List.copyOf(names);
	}

	/**
	 * How deep the lowering is inside top-level datums ({@link #topLevelsOf}): a shipped
	 * startup namespace loads on its first qualified reference only there, where its
	 * definitions have a place ahead of the datum ({@link #hoisted}).
	 */
	private int topLevelDepth;

	/** The top-level datum lowering now ({@link #topLevelsOf}), or null. */
	private @Nullable LispVal topDatum;

	/**
	 * Whether {@code form} is the top-level datum lowering now, rather than a form nested
	 * in it.
	 * @param form the form
	 * @return whether the lowering stands at that datum itself
	 */
	boolean isTopDatum(LispVal form) {
		return this.topLevelDepth > 0 && this.topDatum == form;
	}

	/**
	 * The forms standing at top level inside the top-level datums, by identity: a
	 * top-level macro call's expansion and the members of a {@code do} it is, as the
	 * oracle's {@code eval} takes them ({@link #declareExpansion}). Cleared when the
	 * outermost datum is lowered.
	 */
	private final Set<LispVal> topExpansions = Collections.newSetFromMap(new IdentityHashMap<>());

	/**
	 * Whether a macro call stands at top level: the top-level datum itself, or a form a
	 * top-level expansion holds where the datum would.
	 * @param form the call
	 * @return whether its expansion is pre-scanned
	 */
	boolean standsAtTopLevel(LispVal form) {
		return isTopDatum(form) || this.topLevelDepth > 0 && this.topExpansions.contains(form);
	}

	/**
	 * The pre-scan of a top-level macro call's expansion, run before it lowers: the
	 * definitions it holds -- itself or the members of a {@code do} it is, at any depth
	 * -- declared like a top-level datum's ({@link #declare}), so a member calls a
	 * definition below it and a {@code declare}d name reaches the {@code defn} under it
	 * (aero's {@code usetime}, a {@code (do ~@body)} around its whole implementation).
	 * The file's pre-scan never sees them: what a macro call defines is its expansion's
	 * business. A name a definition above already settled keeps that kind until the
	 * expansion's own definition lowers, so {@code (def p (memoize p))} still reads the
	 * function a {@code defn p} above defined.
	 * @param expansion the expansion
	 */
	void declareExpansion(LispVal expansion) {
		List<LispVal> members = topLevelMembers(expansion);
		this.topExpansions.add(expansion);
		this.topExpansions.addAll(members);
		Map<String, Kind> settled = new HashMap<>(this.globals);
		declare(List.of(expansion));
		for (Map.Entry<String, Kind> before : settled.entrySet()) {
			if (before.getValue() != Kind.DECLARED) {
				this.globals.put(before.getKey(), before.getValue());
			}
		}
	}

	/**
	 * How deep the lowering is inside {@code defmacro} bodies: {@code &env} and
	 * {@code &form} read the specials an expansion binds there.
	 */
	int macroBodyDepth;

	/**
	 * Whether the {@code defmacro} body lowering now read {@code &env} or {@code &form}.
	 */
	boolean macroReadsEnv;

	/**
	 * The macros whose bodies read {@code &env} or {@code &form}, by var key: their
	 * expansions while the program lowers bind both ({@link ClojureMacroLowering}).
	 */
	final Set<String> envMacros = new HashSet<>();

	/**
	 * Whether a {@code require} or {@code use} lowering now stands inside its top-level
	 * datum, where the program reaches it only when that code runs: a namespace the
	 * source path does not hold is then the oracle's failure where it runs, not a
	 * lowering one ({@link ClojureNamespaceLowering#requireOne}).
	 */
	boolean defersMissingLibraries;

	/**
	 * Every namespace an {@code ns} or {@code in-ns} named so far, {@code user} first:
	 * the namespaces {@code run-tests} knows beside the ones that defined a test (the
	 * oracle refuses any other).
	 */
	final Set<String> namespacesSeen = new LinkedHashSet<>(List.of("user"));

	/**
	 * The namespaces an {@code ns} or {@code in-ns} created (the oracle's
	 * {@code find-ns}), {@code user} from the start: a qualified name may reach one by
	 * its full name, without an alias.
	 */
	final Set<String> createdNamespaces = new HashSet<>(Set.of("user"));

	/**
	 * The namespaces loaded so far: an {@code ns} form of the program (the oracle's
	 * {@code ns} marks its namespace loaded), or a file a {@code require} read. A
	 * {@code require} of one reads nothing -- a namespace loads once per program read, so
	 * a second {@code require} keeps every root, like the oracle.
	 */
	final Set<String> loadedNamespaces = new HashSet<>();

	/**
	 * The namespaces whose files ran: what {@code loaded-libs} answers, with the required
	 * libraries and the loaded startup namespaces. An {@code ns} or {@code in-ns} form
	 * alone loads nothing (like the oracle's), only a file a {@code require} read or a
	 * namespace the oracle loads first does.
	 */
	final Set<String> loadedFiles = new HashSet<>();

	/**
	 * The namespaces loaded from a built-in file ({@link ClojureBuiltinNamespaces}): the
	 * only ones that may require {@code rontolisp.internal.ring}, and whose left-out vars
	 * are refused by name.
	 */
	final Set<String> builtinNamespaces = new HashSet<>();

	/**
	 * The namespaces read from a dependency's jar: a text its author released, which no
	 * edit of the program's changes.
	 */
	final Set<String> releasedNamespaces = new HashSet<>();

	/**
	 * The functions of released namespaces whose body waits for the first form naming
	 * them, or null where every body lowers where it stands: a closed pass, a program a
	 * compiler takes, a session.
	 */
	@Nullable ClojureLateBodies late;

	/**
	 * The namespaces read from their ClojureScript port in place of a Clojure file whose
	 * classes cannot load here ({@link ClojureSourcePath.Port}), each with why: a var the
	 * Clojure file has and the port lacks refuses where it is called, not where it is
	 * named ({@link ClojureScriptPort}).
	 */
	final Map<String, ClojureSourcePath.Port> portNamespaces = new HashMap<>();

	/**
	 * Whether the forms lowering are a ClojureScript port's ({@link ClojureScriptPort}):
	 * the {@code cljs.core} names, the {@code js/} globals and the {@code cljs.core}
	 * protocols read as this front end's Clojure.
	 */
	boolean clojureScript;

	/**
	 * The namespaces whose files are lowering, innermost first: a {@code require} of one
	 * of them is the oracle's cyclic-load refusal.
	 */
	final Deque<String> loadingNamespaces = new ArrayDeque<>();

	/**
	 * The file of each loaded namespace and {@code load} unit
	 * ({@link ClojureNamespaceLowering#loadOne}) -- the key its init is stored under --
	 * to its root-relative path ({@code my_app/core.cljc}), the {@code *file*} it loads
	 * under.
	 */
	final Map<String, String> unitFiles = new HashMap<>();

	/**
	 * The root-relative file a namespace or {@code load} unit key was read from.
	 * @param unit the key
	 * @return its path
	 */
	String fileOf(String unit) {
		String file = this.unitFiles.get(unit);
		return file != null ? file : ClojureSourcePath.resourceOf(unit);
	}

	/** Where a project namespace's file is found. */
	ClojureSourcePath sourcePath = new ClojureSourcePath(ClojureFiles.NONE, null);

	/**
	 * The files the program names besides its namespaces: the WIT files
	 * {@code rontolisp.wit} reads.
	 */
	ClojureFiles files = ClojureFiles.NONE;

	/**
	 * The host boundary {@code rontolisp.wasm} and {@code rontolisp.wit} lower against.
	 */
	ClojureBoundary boundary = ClojureBoundary.NONE;

	/** What {@code rontolisp.wasm} declared ({@link ClojureWasmLowering}). */
	final ClojureWasmLowering.State wasm = new ClojureWasmLowering.State();

	/** What {@code rontolisp.wit} declared ({@link ClojureWitLowering}). */
	final ClojureWitLowering.State wit = new ClojureWitLowering.State();

	/**
	 * The forms of the namespaces loaded while the current top-level datum lowers: the
	 * definitions stay top-level (a {@code defn} keeps its direct call and its
	 * tree-shaker visibility there), while a namespace's statements run from its init
	 * when the {@code require} executes (see {@link #namespaceInits}).
	 */
	List<LispVal> hoisted = new ArrayList<>();

	/**
	 * The forms of the namespaces the oracle loads before the program, where they go
	 * ahead of the whole program ({@link #loadAhead}).
	 */
	private final List<LispVal> ahead = new ArrayList<>();

	/** The namespaces {@link #ahead} holds. */
	private final Set<String> aheadNamespaces = new HashSet<>();

	/**
	 * The root of {@code *data-readers*} where the program has data readers and reads at
	 * run time ({@link ClojureDataReaders#noteRuntimeReads}), else null for the empty
	 * map.
	 */
	@Nullable LispVal dataReadersRoot;

	/**
	 * The statements of every project namespace file loaded so far, by namespace, in file
	 * order: everything that must run when the namespace loads --
	 * {@code def}/{@code defonce} setqs, prints, nested require calls, method rows,
	 * arbitrary calls, ... -- while the definitions ({@code defn} and friends, see
	 * {@link #isDefinitionalDatum}) stay top-level. The require site runs these behind
	 * the namespace's loaded flag (see {@link #requireCall}), so a {@code require} inside
	 * a body loads when the body runs, {@code :reload} re-runs them ({@code def} resets,
	 * {@code defonce} keeps), and a namespace two separately lowered files require still
	 * runs once per process.
	 */
	final Map<String, List<LispVal>> namespaceInits = new LinkedHashMap<>();

	/**
	 * The project namespaces each namespace (or the entry program's namespace) requires
	 * directly, in require order: what a {@code :reload-all} re-runs ahead of the
	 * namespace itself, dependencies first.
	 */
	final Map<String, LinkedHashSet<String>> namespaceDeps = new HashMap<>();

	/**
	 * The namespaces whose loaded flag and init were already emitted in this lowering.
	 */
	final Set<String> initEmitted = new HashSet<>();

	/**
	 * Cuts a namespace init into chunks once the chunk's statements pass this many
	 * printed characters. A chunk is one lambda body, and neither the JVM's 64 KB method
	 * limit nor wasm's function-body cap (256 KiB bodies, the top level chunked at 48 KiB
	 * of emitted body) is measured in statements, so a bare statement count cannot bound
	 * them; printed characters track the emitted size closely enough for straight-line
	 * init code that a 16 KiB cut stays far under both. One huge statement still makes
	 * one huge chunk -- the same accepted gap as a defun that is one long run of
	 * statements on wasm.
	 */
	static final int INIT_CHUNK_TARGET_CHARS = 16 * 1024;

	/** The scopes, innermost last; globals live in {@link #globals}. */
	final List<Map<String, Kind>> scopes = new ArrayList<>();

	/**
	 * The class hints of hinted locals ({@code (let [^Runnable r ...])},
	 * {@code (fn [^Runnable r] ...)}), per scope by identity: what a host call's argument
	 * naming the local hints ({@code ClojureInteropLowering.classHint}). An entry dies
	 * with its scope.
	 */
	final Map<Map<String, Kind>, Map<String, String>> localHints = new IdentityHashMap<>();

	/**
	 * The macros defined so far: a user {@code defmacro}'s var key to its expander, a
	 * lowered lambda over the call's argument list (one value) applying each arity's
	 * parameters to the lowered body. Expansion is datum to datum at lower time: the call
	 * site's argument datums travel quoted into one application, the answer decodes back
	 * to a datum and lowers like any other form, so every backend sees only expanded
	 * code.
	 */
	final Map<String, LispVal> macros = new HashMap<>();

	/**
	 * The macro var keys whose {@code defmacro} stood inside a wrapper (a top-level
	 * {@code let}, {@code when}, {@code binding}, {@code letfn} or the like) rather than
	 * at the top level: their expander closes over the wrapper's bindings, so a
	 * lower-time expansion calls the macro-time image's table variable -- the closure the
	 * wrapper's own run made -- instead of re-evaluating the expander datum, which no
	 * binding is in reach of, and a whole program's run-time table arm reads the same
	 * global ({@link ClojureMacroLowering#defmacroForms}).
	 */
	final Set<String> nestedMacros = new HashSet<>();

	/**
	 * Who evaluates one macro application in the macro-time environment, or null when the
	 * driver supplied none. Every production path supplies one (a file read, a session
	 * buffer); without one a macro definition still registers and still emits its runtime
	 * table entry, but a call site cannot expand.
	 */
	@Nullable ClojureMacroEvaluator macroEvaluator;

	/**
	 * The caught classes whose predicates the macro evaluator already holds
	 * ({@link ClojureMacroLowering#handOver}).
	 */
	final Set<String> macroTimeChains = new HashSet<>();

	/**
	 * A {@code defonce}'s lowered form to the store it guards, so the macro evaluator
	 * gets the var's root once, lazily ({@link ClojureMacroLowering#handOver}).
	 */
	final Map<LispVal, LispVal> defonceStores = new IdentityHashMap<>();

	/**
	 * The lowered forms that change what a multimethod or a protocol answers
	 * ({@link #defining}), by identity.
	 */
	private final Set<LispVal> definingForms = Collections.newSetFromMap(new IdentityHashMap<>());

	/**
	 * How deep macro expansion currently nests; over {@link #MAX_MACRO_DEPTH} it ends.
	 */
	int macroDepth;

	/**
	 * The {@code #}-suffixed names the enclosing syntax-quotes bound, innermost last: one
	 * map per syntax-quote node, so {@code ~x#} in an unquote answers the same gensym the
	 * template's {@code x#} does.
	 */
	final List<Map<String, LispSymbol>> syntaxGens = new ArrayList<>();

	int counter;

	/** The enclosing recur targets, innermost last; empty outside any. */
	final Deque<RecurTarget> recurTargets = new ArrayDeque<>();

	/**
	 * The names the enclosing functions' wrong-count refusals give them (the oracle's
	 * class name, demunged, without its generated parts: {@code my.app/f/fn}), innermost
	 * first; empty outside any ({@link ClojureBindingLowering#arityName}).
	 */
	final Deque<String> fnNames = new ArrayDeque<>();

	/**
	 * The value form of the {@code def} being lowered and its var key: a {@code fn} that
	 * IS that form takes the var's name, as the oracle's does ({@code my.app/anon}).
	 */
	@Nullable LispVal defValueForm;

	@Nullable String defValueKey;

	/**
	 * The host class the instance call being lowered casts its receiver to -- the class
	 * its receiver's hint names, against which the oracle's compiler resolved the method
	 * ({@link ClojureInteropLowering#castClass}) -- or null: a value no arm answers is
	 * the oracle's {@code ClassCastException} there, not the reflector's refusal.
	 */
	@Nullable String receiverCast;

	/** The enclosing proxy methods' {@code this}, innermost last; empty outside any. */
	final Deque<ProxyMethod> proxyMethods = new ArrayDeque<>();

	/**
	 * One enclosing proxy method body: a {@code proxy-super} lowers to a call of the
	 * superclass implementation on this object.
	 *
	 * @param self the lowered {@code this} symbol the method body binds
	 */
	static final class ProxyMethod {

		final LispSymbol self;

		ProxyMethod(LispSymbol self) {
			this.self = self;
		}

	}

	/**
	 * Whether the form being lowered sits in the tail position of the innermost enclosing
	 * recur target's body: only there may a {@code recur} lower, like the oracle.
	 * {@link #lower} clears it (a call argument, an init or a test is never tail) and
	 * {@link #lowerTailSlot} keeps it, as a body form does for its last form; a target
	 * body (a clause, a {@code loop}, or a {@code lazy-seq} body for its own zero-arity
	 * target) forces it, and {@code doseq}, {@code dotimes} and {@code try} parts force
	 * it off (their bodies are never tail, and the {@code try} body additionally trips
	 * the barrier below).
	 */
	boolean tailPosition;

	/**
	 * Whether a {@code def} below a top-level datum answers the var it defined, like the
	 * oracle's REPL; a file's nested {@code def} answers the value and builds no var.
	 */
	boolean nestedDefAnswersVar;

	/**
	 * How many {@code try} bodies deep the lowering sits: a {@code recur} with a
	 * {@code try} between it and its target is the oracle's
	 * {@code Cannot recur across try} refusal. Each target captures this depth when
	 * pushed (see {@link #pushRecurTarget}), so a target opened inside the {@code try}
	 * still recurs.
	 */
	int tryDepth;

	/**
	 * One enclosing {@code recur} target: the Common Lisp function a {@code recur} form
	 * calls with its lowered arguments. A {@code loop} pushes its {@code labels} name, a
	 * named {@code fn} or {@code letfn} entry its {@code labels} name, a {@code defn}
	 * clause its dispatch {@code defun} name, a multi-arity {@code fn} clause the shared
	 * dispatch name, a {@code lazy-seq} body a fresh {@code labels} name of arity 0, and
	 * an anonymous {@code fn} (or {@code #(...)}, or a stored method lambda) a fresh
	 * {@code labels} name the form wraps itself in when the target is used. A plain
	 * lambda that is none of these pushes nothing, so a {@code recur} passes through it
	 * to the enclosing target. An inline method's target ({@link #inlineMethod}) leaves
	 * its first parameter, the target object, out of the count.
	 */
	static final class RecurTarget {

		private final String callName;

		private final boolean checked;

		/** How many leading parameters the method supplies itself, not the recur. */
		private final int leading;

		private int arity = -1;

		private boolean variadic;

		private boolean used;

		private @Nullable LispVal firstUse;

		/** The {@link #tryDepth} when this target was pushed. */
		private int depth;

		RecurTarget(String callName, boolean checked) {
			this(callName, checked, 0);
		}

		private RecurTarget(String callName, boolean checked, int leading) {
			this.callName = callName;
			this.checked = checked;
			this.leading = leading;
		}

		/**
		 * The target of an inline {@code deftype}/{@code defrecord}/{@code reify}
		 * method's arity: a {@code recur} passes every parameter but the first
		 * {@code leading} -- the target object, which the method supplies itself, like
		 * the oracle; none when a rest holds every parameter.
		 */
		static RecurTarget inlineMethod(String callName, int leading) {
			return new RecurTarget(callName, true, leading);
		}

		int leading() {
			return this.leading;
		}

		String callName() {
			return this.callName;
		}

		boolean checked() {
			return this.checked;
		}

		int arity() {
			return this.arity;
		}

		boolean variadic() {
			return this.variadic;
		}

		int depth() {
			return this.depth;
		}

		void setArity(int arity, boolean variadic) {
			this.arity = arity;
			this.variadic = variadic;
		}

		boolean used() {
			return this.used;
		}

		void markUsed(LispVal recurForm) {
			if (!this.used) {
				this.used = true;
				this.firstUse = recurForm;
			}
		}

	}

	/**
	 * One recur target pushed with the current {@code try} depth captured, so a
	 * {@code recur} is across a {@code try} exactly when the depth grew since.
	 */
	void pushRecurTarget(RecurTarget target) {
		target.depth = this.tryDepth;
		this.recurTargets.push(target);
	}

	/**
	 * One tail slot lowered, an {@code if} arm or a body's last form: its value is the
	 * enclosing form's, so it keeps the tail position and the dispatch role of that form,
	 * which {@link #lower} clears.
	 */
	LispVal lowerTailSlot(LispVal form) {
		return lowerPositioned(form);
	}

	/**
	 * One body lowered in the target body's tail position: a clause or {@code loop} body
	 * forces the position its last form inherits.
	 */
	LispVal bodyOfTail(List<LispVal> forms) {
		boolean outer = this.tailPosition;
		this.tailPosition = true;
		try {
			return bodyOf(forms);
		}
		finally {
			this.tailPosition = outer;
		}
	}

	LispVal bodyTail(List<LispVal> items, int from) {
		boolean outer = this.tailPosition;
		this.tailPosition = true;
		try {
			return body(items, from);
		}
		finally {
			this.tailPosition = outer;
		}
	}

	/**
	 * One body lowered outside any tail position: a {@code doseq}, {@code dotimes} or
	 * {@code try} part is never tail, so a {@code recur} inside one is refused even in an
	 * enclosing tail.
	 */
	LispVal nonTailBody(List<LispVal> items, int from) {
		boolean outer = this.tailPosition;
		this.tailPosition = false;
		try {
			return body(items, from);
		}
		finally {
			this.tailPosition = outer;
		}
	}

	LispVal nonTailBodyOf(List<LispVal> forms) {
		boolean outer = this.tailPosition;
		this.tailPosition = false;
		try {
			return bodyOf(forms);
		}
		finally {
			this.tailPosition = outer;
		}
	}

	/**
	 * A fresh {@code labels} name for an anonymous recur target: behind the prefix like
	 * every mangled name, so no backend learns a Clojure name.
	 */
	String freshRecurName() {
		return mangle("fn-") + this.counter++;
	}

	/**
	 * One already-lowered lambda wrapped in a {@code labels} self-binding under
	 * {@code callName}, answering the local: the shape a named {@code fn} always takes,
	 * an anonymous one only when a {@code recur} reached it.
	 */
	static LispVal labelsSelfCall(String callName, LispVal lambda) {
		return ClojureBindingLowering.labelsWithHead(callName, List.of(), lambda);
	}

	/** The false value, referenced (never rebuilt) wherever {@code false} lowers. */
	final LispSymbol falseVariable = new LispSymbol(FALSE_VARIABLE);

	/**
	 * The names bound to real functions, per {@link #scopes} level: a head-position call
	 * to one stays a direct call, while any other variable goes through the prelude
	 * dispatcher (its value may hold a collection). Globals live in
	 * {@link #globalDirectFuns}.
	 */
	final List<Set<String>> directScopes = new ArrayList<>();

	/** The globals bound to real functions, by var key, like {@link #directScopes}. */
	final Set<String> globalDirectFuns = new HashSet<>();

	/** Whether the session already emitted the false binding (files always emit it). */
	boolean falseBound;

	/**
	 * Whether the program throws, builds or reads an exception: the exception runtime
	 * (one condition class carrying a class chain, a message, data and a cause) is
	 * spliced in once, behind the false binding.
	 */
	boolean usedExInfo;

	/** Whether the ex-info runtime was already spliced in (files splice it inline). */
	boolean exInfoEmitted;

	/**
	 * The classes a catch tests, by name, to their chains: each needs its predicate
	 * ({@code ClojureThrowables.catchRuntime}), and a program that builds no exception
	 * the exception reader too.
	 */
	final Map<String, List<String>> caughtChains = new LinkedHashMap<>();

	/** The caught classes whose predicates the session already emitted. */
	final Set<String> emittedCatches = new HashSet<>();

	/** Whether the session already emitted the catch runtime's exception reader. */
	boolean catchReaderEmitted;

	/** Whether a {@code catch} clause of any class binds a caught condition. */
	boolean usedCatch;

	/**
	 * Whether {@code class} may read a condition's class: its exception arm survives
	 * where the program defines the exception reader, which a catch then needs.
	 */
	boolean readsConditionClass;

	/** Whether {@code instance?} reads exceptions: the reader always travels. */
	boolean readsExceptionParts;

	/**
	 * Whether the program needs the catch runtime's exception reader: it builds no
	 * exception, and a catch tests a class, {@code instance?} tests one, or {@code class}
	 * can read a caught condition -- in a session any input may, through the {@code *e}
	 * the session records.
	 */
	boolean needsExceptionReader() {
		return !this.usedExInfo && (!this.caughtChains.isEmpty() || this.readsExceptionParts
				|| (this.readsConditionClass && (this.usedCatch || this.repl)));
	}

	/**
	 * Whether the program uses hierarchies (any of {@code derive}/{@code underive}/
	 * {@code isa?}/{@code parents}/{@code ancestors}/{@code descendants}/
	 * {@code make-hierarchy}/{@code prefer-method}, or any {@code defmulti} whose
	 * dispatcher consults them): the hierarchy runtime is spliced in once, behind the
	 * false binding.
	 */
	boolean usedHierarchy;

	/** Whether the hierarchy runtime was already spliced in (files splice it inline). */
	boolean hierarchyEmitted;

	/**
	 * The bases of each class whose chain the program resolved (a construction, a catch,
	 * {@code instance?}, a class spelling in a dispatch or hierarchy position) and of
	 * each of its supers, by name ({@link ClojureClassBases}): the rows {@code isa?},
	 * {@code parents} and {@code ancestors} read off a class keyword once
	 * {@link #usedClassChains} is set.
	 */
	final Map<String, List<String>> classBases = new LinkedHashMap<>();

	/**
	 * Whether a dispatch value or a hierarchy operation spells a class: the hierarchy
	 * runtime then reads {@link #classBases} for a class keyword, like the oracle's
	 * {@code isa?} follows Java inheritance.
	 */
	boolean usedClassChains;

	/**
	 * How many dynamic vars the function answering the thread's bindings as a frame
	 * enumerates in the macro-time image
	 * ({@code ClojureStateLowering.threadBindingFrame}), or -1 while the program calls
	 * none: the program's own is defined when the pass ends, over all of them.
	 */
	int frameCaptures = -1;

	/**
	 * Whether {@code Object} is spelled, or a hierarchy reader can meet a class keyword:
	 * every class {@code class} may answer gets its row ({@link #pendingClassRows}), the
	 * core kinds and the program's types too.
	 */
	boolean allClassRows;

	/**
	 * Whether {@code descendants} is lowered: with {@link #usedClassChains}, a class
	 * keyword is its refusal, an exception of the program's exception runtime.
	 */
	boolean readsDescendants;

	/** Whether the session already emitted the class-chain walk. */
	boolean classChainsEmitted;

	/**
	 * Whether a hierarchy may meet a host class object: the program uses a hierarchy and
	 * names a {@code java:} operator ({@link ClojureHierarchyLowering#namesHost}), so its
	 * class-chain walk asks the host for a class object's supers. Sets
	 * {@link #usedClassChains}.
	 */
	boolean hostClassWalk;

	/**
	 * Whether the forms lowered so far (a session's buffers) named a {@code java:}
	 * operator.
	 */
	boolean namedHost;

	/** Whether the session's emitted class-chain walk is the host class one. */
	boolean hostClassWalkEmitted;

	/**
	 * Whether the program can hold a class value: a class literal, a {@code class} call
	 * or a {@code Class/forName} (a host class object, a designator where no host is).
	 * The hierarchy readers then answer each class of the class table as the value its
	 * name reads as ({@code clojure.lisp}, "Class values"), so {@code (ancestors Long)}
	 * holds {@code Number}.
	 */
	boolean classObjects;

	/** Whether the session's emitted class-chain readers answer class values. */
	boolean classObjectsEmitted;

	/**
	 * The multimethods with a method whose dispatch vector spells a kind's class, which
	 * its row holds as the tag {@code class} answers in a dispatch function.
	 */
	final Set<String> kindElementRows = new HashSet<>();

	/**
	 * The multimethods whose dispatch vector may hold a class value, not its tag: the
	 * dispatch function is no {@code fn} of literals and {@code class} calls
	 * ({@link ClojureDispatchLowering#noteDispatchValue}), or {@code get-method} is
	 * handed one.
	 */
	final Set<String> classValueVectors = new HashSet<>();

	/**
	 * Whether a {@code get-method} over a computed multimethod may hand any of them a
	 * class value.
	 */
	boolean anyClassValueVector;

	/**
	 * Whether a method's dispatch value is computed, so its row may be a class value's.
	 */
	boolean computedRows;

	/** Whether the child of a {@code derive} is computed, so it may be a class value. */
	boolean computedChildren;

	/** Whether the child of a {@code derive} is a class spelling. */
	boolean spelledChildren;

	/**
	 * Whether {@code descendants} may meet the tag of a class the program derived, which
	 * it answers the class value of.
	 */
	boolean readsDerivedClasses() {
		return this.readsDescendants && (this.spelledChildren || this.classObjects && this.computedChildren);
	}

	/**
	 * The {@link #classReadings} the session's emitted hierarchy runtime was made for.
	 */
	private List<Boolean> classReadingsEmitted = List.of();

	/**
	 * Whether the search past an exact miss may meet a class value where a row, or a
	 * derived child, holds the tag of its class: it then reads the value as its tag
	 * ({@link ClojureHierarchyLowering#basicIsaDefun},
	 * {@link ClojureHierarchyLowering#findDefun}). Elsewhere the two never meet, and the
	 * program does not pay for the reading.
	 */
	boolean meetsClassValues() {
		return computesClasses() || this.classObjects && (this.anyClassValueVector && !this.kindElementRows.isEmpty()
				|| this.kindElementRows.stream().anyMatch(this.classValueVectors::contains));
	}

	/**
	 * Whether a class value may key a method's row or be derived, each under its tag: the
	 * program makes class values and computes a dispatch value or a derived child.
	 */
	boolean computesClasses() {
		return this.classObjects && (this.computedRows || this.computedChildren);
	}

	/**
	 * Whether the default dispatch value of a {@code defmulti} is a vector or computed,
	 * so its row's key is the one {@code =} to it.
	 */
	boolean structuralDefaults;

	/**
	 * Whether a preference may be keyed by a structural value (a vector, a class value, a
	 * computed value), whose pair the old {@code equal} lookup does not find: the search
	 * reads the preference table by {@code %clojure-table-key}.
	 */
	boolean structuralPrefers;

	/**
	 * What decides how the search past an exact miss reads a dispatch value and
	 * {@code descendants} a derived child.
	 */
	private List<Boolean> classReadings() {
		return List.of(meetsClassValues(), computesClasses(), this.structuralDefaults, readsDerivedClasses(),
				this.structuralPrefers);
	}

	/**
	 * The catch clauses lowered so far, each to bind the host exception a caught
	 * {@code java:java-exception} stands for ({@link #bindCaught}).
	 */
	final List<CaughtBinding> caughtBindings = new ArrayList<>();

	/**
	 * A catch clause's body and the variable it binds: the clause cell whose car is the
	 * body form.
	 *
	 * @param body the cell holding the clause's body form
	 * @param variable the clause's variable
	 */
	record CaughtBinding(LispCons body, LispSymbol variable) {
	}

	/**
	 * Records a {@code handler-case} clause a {@code catch} (or {@code thrown?}) lowered
	 * to, {@code (type (variable) body)}: a program that names a {@code java:} operator
	 * binds the host exception a caught {@code java:java-exception} stands for, the
	 * oracle's caught object ({@code rontolisp::%clojure-caught}), and one naming none
	 * the condition as before -- no such condition exists there. A file knows which once
	 * it is lowered ({@link #bindCaught}); a session's buffers run as they are lowered,
	 * on the interpreter, where the host is always there, so they bind through it at
	 * once.
	 * @param clause the clause
	 */
	void recordCatch(LispCons clause) {
		LispCons params = (LispCons) clause.cdr();
		LispSymbol variable = (LispSymbol) ((LispCons) params.car()).car();
		CaughtBinding binding = new CaughtBinding((LispCons) params.cdr(), variable);
		if (this.incremental) {
			bindCaught(binding);
		}
		else {
			this.caughtBindings.add(binding);
		}
	}

	/**
	 * Binds each recorded clause's variable through {@code rontolisp::%clojure-caught}
	 * when the program names a {@code java:} operator: the body form becomes
	 * {@code (let ((variable (%clojure-caught variable))) body)}.
	 */
	void bindCaught() {
		if (this.hostTarget && this.namedHost) {
			for (CaughtBinding binding : this.caughtBindings) {
				bindCaught(binding);
			}
		}
		this.caughtBindings.clear();
	}

	private static void bindCaught(CaughtBinding binding) {
		LispSymbol variable = binding.variable();
		binding.body()
			.setCar(ClojureLowerUtil.list(ClojureLowerUtil.sym("let"),
					ClojureLowerUtil.list(List
						.of(ClojureLowerUtil.list(variable, ClojureLowerUtil.list(new LispSymbol(CAUGHT), variable)))),
					binding.body().car()));
	}

	/** The library function a catch binds through ({@link #recordCatch}). */
	static final String CAUGHT = "RONTOLISP::%CLOJURE-CAUGHT";

	/**
	 * The faces of the program's types waiting for the end of the lowering
	 * ({@link ClojureJavaFaces#settle}): registered only where the program names a
	 * {@code java:} operator.
	 */
	final List<ClojureJavaFaces.Pending> javaFaces = new ArrayList<>();

	/**
	 * Turns on {@link #hostClassWalk} once the program uses a hierarchy and the forms
	 * lowered so far name the host.
	 * @param lowered forms just lowered
	 */
	void noteHost(List<LispVal> lowered) {
		this.namedHost = this.namedHost || ClojureHierarchyLowering.namesHost(lowered);
		// where the host is not (wasm) no host class object exists to walk
		if (this.hostTarget && this.usedHierarchy && this.namedHost) {
			this.hostClassWalk = true;
			this.usedClassChains = true;
		}
	}

	/** The class rows the session already emitted, by name. */
	final Set<String> emittedSupers = new HashSet<>();

	/**
	 * Records the rows of a class chain's classes (own name first) and of their supers.
	 * @param chain the chain
	 */
	void recordChain(List<String> chain) {
		this.ownClasses.add(chain.get(0));
		for (String name : chain) {
			recordClass(name);
		}
	}

	/**
	 * Records the row of the class and of each of its supers.
	 * @param name the class's binary name
	 */
	void recordClass(String name) {
		ClojureClassBases.collectBases(name, this.classBases);
	}

	/**
	 * Records a class spelled in a dispatch or hierarchy position, and every class a
	 * value may have without the program naming it whose supers hold it (the runtime
	 * errors', the streams'), so {@code isa?} walks from the class {@code class} answers
	 * to it; {@code Object} records them all. A class of the instants records the ones
	 * below it ({@code Date} a {@code Timestamp}), which no other spelling records.
	 * @param name the class's binary name
	 */
	void recordSpelledClass(String name) {
		recordClass(name);
		this.namedClasses.add(name);
		this.usedClassChains = true;
		if (name.equals(ClojureClassBases.OBJECT) || !ClojureClassBases.isChained(name)
				|| ClojureClassBases.KINDS.stream()
					.anyMatch(kind -> ClojureValueClasses.keywordKinds(kind)
						.stream()
						.anyMatch(one -> one.classes.contains(name)))) {
			this.allClassRows = true;
			return;
		}
		for (String implicit : ClojureClassBases.implicitClasses()) {
			if (implicit.equals(name) || ClojureClassBases.supersOf(implicit).contains(name)) {
				recordClass(implicit);
			}
		}
		for (String subclass : ClojureClassBases.timeValueSubclassesOf(name)) {
			recordClass(subclass);
		}
	}

	/**
	 * The classes the program names, in a dispatch or hierarchy position or as a value: a
	 * class it computes from one walks like the oracle's. The class of a kind's values is
	 * not one as a value, which reads as the kind.
	 */
	private final Set<String> namedClasses = new LinkedHashSet<>();

	/**
	 * The kinds whose values' own class the program spells ({@link #noteSpelledKind}).
	 */
	private final Set<String> spelledKinds = new HashSet<>();

	void noteSpelledKind(String kind) {
		this.spelledKinds.add(kind);
	}

	/** The classes of the exceptions the program constructs, catches or tests for. */
	private final Set<String> ownClasses = new HashSet<>();

	/**
	 * The classes a hierarchy verb may ask a class of the table about, once the program
	 * is whole and hands no other to one ({@link #noteAskedClasses}), or null where any
	 * may be asked about.
	 */
	private @Nullable Set<String> askedClasses;

	/** Every base an emitted class row names. */
	private final Set<String> namedBases = new HashSet<>();

	/** Whether the rows of {@link ClojureClassBases#valueClasses} were emitted. */
	private boolean valueClassRowsEmitted;

	/**
	 * Notes a class the program names as a value.
	 * @param name the class's binary name
	 */
	void noteClassValue(String name) {
		this.classObjects = true;
		if (!ClojureValueClasses.isKindClass(name)) {
			this.namedClasses.add(name);
		}
	}

	/**
	 * Records the classes the program names as values as a hierarchy position spells them
	 * once it stores a row or a derived child for a class value
	 * ({@link #computesClasses}), which may be any of them: {@code isa?} then walks to it
	 * from the class of a value below it. A class no value's class is below is found by
	 * its tag alone.
	 */
	private void recordComputedClasses() {
		if (computesClasses()) {
			this.namedClasses.stream().filter(this::isAboveAValue).toList().forEach(this::recordSpelledClass);
		}
	}

	/** Whether a class another class a value may have is below. */
	private boolean isAboveAValue(String name) {
		Set<String> classes = new HashSet<>(this.ownClasses);
		classes.addAll(ClojureClassBases.NUMBERS);
		classes.addAll(ClojureClassBases.implicitClasses());
		ClojureClassBases.valueClasses().values().forEach(classes::addAll);
		ClojureClassBases.KINDS.forEach(kind -> classes.addAll(ClojureValueClasses.kindBases(kind)));
		this.types.values().forEach(type -> classes.addAll(ClojureProtocolLowering.typeBases(type)));
		return name.equals(ClojureClassBases.OBJECT) || !ClojureClassBases.isTabled(name)
				|| classes.stream().anyMatch(below -> ClojureClassBases.supersOf(below).contains(name))
				|| ClojureClassBases.KINDS.stream().anyMatch(kind -> ClojureValueClasses.kindBases(kind).contains(name))
				|| this.types.values()
					.stream()
					.anyMatch(type -> ClojureProtocolLowering.typeBases(type).contains(name));
	}

	/**
	 * Notes the classes the hierarchy verbs of the lowered program can ask about: the
	 * ones it names and, where it holds class values, a value's own class another's is
	 * below. A program that lowers as it runs, reads the class graph itself
	 * ({@code parents}, {@code supers} ...) or holds a host class object may ask about
	 * any.
	 */
	private void noteAskedClasses() {
		if (this.open || this.hostClassWalk || ClojureHierarchyLowering.readsClassGraph(this.forms)) {
			return;
		}
		Set<String> asked = new HashSet<>(this.namedClasses);
		if (this.classObjects) {
			Set<String> own = new HashSet<>(this.ownClasses);
			ClojureClassBases.valueClasses().values().forEach(own::addAll);
			for (String name : own) {
				ClojureClassBases.supersOf(name).stream().filter(own::contains).forEach(asked::add);
			}
		}
		this.askedClasses = asked;
	}

	/**
	 * Spells each asked class the values of one kind alone have as that kind's keyword,
	 * which {@code class} answers for them in a dispatch function: a
	 * {@code clojure.lang.IPersistentMap} method of a program defining no record is the
	 * row a map's tag finds, and no class is walked for it. A class another asked one
	 * splits the kind with -- neither extends the other, or both are the kind's alone --
	 * keeps its own keyword, so the search meets the two like the oracle's.
	 */
	private void settleSoleKinds() {
		if (this.askedClasses == null || this.classObjects) {
			return;
		}
		Map<String, Set<String>> supers = new LinkedHashMap<>();
		for (String kind : ClojureClassBases.KINDS) {
			Set<String> classes = new HashSet<>();
			for (String base : ClojureValueClasses.kindBases(kind)) {
				classes.add(base);
				classes.addAll(ClojureClassBases.supersOf(base));
			}
			supers.put(kind, classes);
		}
		Set<String> values = new LinkedHashSet<>(ClojureClassBases.NUMBERS);
		ClojureClassBases.valueClasses().values().forEach(values::addAll);
		values.addAll(this.ownClasses);
		for (TypeDef type : this.types.values()) {
			Set<String> classes = new HashSet<>();
			for (String base : ClojureProtocolLowering.typeBases(type)) {
				classes.add(base);
				classes.addAll(ClojureClassBases.supersOf(base));
			}
			supers.put(type.className(), classes);
		}
		for (String value : values) {
			Set<String> classes = new HashSet<>(ClojureClassBases.supersOf(value));
			classes.add(value);
			supers.put(value, classes);
		}
		Map<String, Set<String>> below = new LinkedHashMap<>();
		for (String asked : this.askedClasses) {
			Set<String> having = new LinkedHashSet<>();
			supers.forEach((value, classes) -> {
				if (classes.contains(asked)) {
					having.add(value);
				}
			});
			below.put(asked, having);
		}
		Map<String, String> sole = new LinkedHashMap<>();
		below.forEach((asked, having) -> {
			if (having.size() != 1) {
				return;
			}
			String kind = having.iterator().next();
			if (!ClojureClassBases.KINDS.contains(kind) || this.spelledKinds.contains(kind)) {
				return;
			}
			Set<String> above = ClojureClassBases.supersOf(asked);
			for (Map.Entry<String, Set<String>> other : below.entrySet()) {
				if (!other.getKey().equals(asked) && other.getValue().contains(kind) && !above.contains(other.getKey())
						&& !other.getKey().equals(ClojureClassBases.OBJECT)) {
					return;
				}
			}
			sole.put(asked, kind);
		});
		if (sole.isEmpty()) {
			return;
		}
		this.askedClasses.removeAll(sole.keySet());
		this.forms.forEach(form -> spellKinds(form, sole));
	}

	private static void spellKinds(LispVal form, Map<String, String> sole) {
		LispVal rest = form;
		while (rest instanceof LispCons cons) {
			if (cons.car() == ClojureCollectionLowering.KEYWORD_TAG && cons.cdr() instanceof LispCons spelling
					&& spelling.car() instanceof LispString name && sole.containsKey(name.value())) {
				spelling.setCar(LispString.literal(sole.get(name.value())));
				return;
			}
			spellKinds(cons.car(), sole);
			rest = cons.cdr();
		}
	}

	/**
	 * Whether a class that meets a hierarchy verb has a row when any class has an answer
	 * there: the program asks about the classes it names alone and holds no class value,
	 * which reads as its name's keyword off the table itself.
	 */
	boolean rowsHoldEveryClass() {
		return this.askedClasses != null && !this.classObjects;
	}

	/**
	 * Adds the row of a class: its bases, or where only some classes are asked about
	 * ({@link #askedClasses}) the nearest of those among its supers, and no row when it
	 * has none and is not one itself.
	 */
	private void addRow(String name, List<String> bases, Map<String, List<String>> rows) {
		List<String> kept = this.askedClasses == null ? bases : ClojureClassBases.nearest(bases, this.askedClasses);
		if (this.askedClasses == null || !kept.isEmpty() || this.askedClasses.contains(name)) {
			rows.put(name, kept);
			this.namedBases.addAll(kept);
		}
	}

	/**
	 * The class rows not yet emitted, as {@code (name base ...)} conses, each a class
	 * with known bases, or {@code (name . t)} for a record or deftype (by its class name,
	 * which its class designator spells), whose host classes are no one value here. With
	 * {@link #allClassRows}, every class {@code class} may answer for a value any program
	 * has joins first -- the numbers' and the core kinds' with the bases of their values'
	 * classes ({@link ClojureValueClasses#kindBases}) -- and every class the program
	 * names where no host answers its supers, each with its supers' rows, so
	 * {@code isa?}, {@code parents} and {@code ancestors} walk the oracle's class graph
	 * -- or, in a program that asks about some classes alone ({@link #noteAskedClasses}),
	 * as much of it as answers for those. A class of no bases needs no row where another
	 * names it: the table holds every base ({@code clojure.lisp}, "Class chains").
	 */
	List<LispVal> pendingClassRows() {
		List<String> opaque = new ArrayList<>();
		if (this.allClassRows) {
			ClojureClassBases.NUMBERS.forEach(this::recordClass);
			for (String kind : ClojureClassBases.KINDS) {
				List<String> bases = ClojureValueClasses.kindBases(kind);
				this.classBases.putIfAbsent(kind, bases);
				bases.forEach(this::recordClass);
			}
			if (!this.hostClassWalk) {
				this.namedClasses.forEach(this::recordClass);
			}
			this.types.values().stream().sorted(Comparator.comparing(TypeDef::className)).forEach(type -> {
				List<String> bases = ClojureProtocolLowering.typeBases(type);
				this.classBases.putIfAbsent(type.className(), bases);
				bases.forEach(this::recordClass);
			});
		}
		Map<String, List<String>> fresh = new LinkedHashMap<>();
		this.classBases.forEach((name, bases) -> {
			if (this.emittedSupers.add(name)) {
				addRow(name, bases, fresh);
			}
		});
		List<LispVal> rows = classRows(fresh);
		for (String name : opaque) {
			if (this.emittedSupers.add(name)) {
				rows.add(new LispCons(LispString.literal(name), TRUE_CONST));
			}
		}
		return rows;
	}

	private List<LispVal> classRows(Map<String, List<String>> classes) {
		List<LispVal> rows = new ArrayList<>();
		classes.forEach((name, bases) -> {
			if (bases.isEmpty() && this.namedBases.contains(name)) {
				return;
			}
			List<LispVal> names = new ArrayList<>();
			for (String base : bases) {
				names.add(LispString.literal(base));
			}
			rows.add(new LispCons(LispString.literal(name), ClojureLowerUtil.list(names)));
		});
		return rows;
	}

	/**
	 * The rows of the classes only some programs' values have, by the family of arms that
	 * makes them ({@link ClojureClassBases#valueClasses}): once, with
	 * {@link #allClassRows}, after {@link #pendingClassRows}, whose rows they leave out.
	 * @return the rows of each family that has one, in the families' order
	 */
	Map<ClojureArms.Family, List<LispVal>> pendingValueClassRows() {
		Map<ClojureArms.Family, List<LispVal>> rows = new LinkedHashMap<>();
		if (!this.allClassRows || this.valueClassRowsEmitted) {
			return rows;
		}
		this.valueClassRowsEmitted = true;
		ClojureClassBases.valueClasses().forEach((family, names) -> {
			Map<String, List<String>> classes = new LinkedHashMap<>();
			for (String name : names) {
				ClojureClassBases.collectBases(name, classes);
			}
			classes.keySet().removeAll(this.emittedSupers);
			Map<String, List<String>> kept = new LinkedHashMap<>();
			classes.forEach((name, bases) -> addRow(name, bases, kept));
			kept.values().removeIf(List::isEmpty);
			if (!kept.isEmpty()) {
				rows.put(family, classRows(kept));
			}
		});
		return rows;
	}

	/**
	 * What the form being lowered hands the dispatch value of the {@code defmulti} whose
	 * dispatch function it stands in: a {@code class} call answers a tag only where its
	 * value is the dispatch value or an element of one
	 * ({@link ClojureDispatchLowering#classForm}). {@link #lower} clears it,
	 * {@link #lowerTailSlot} and {@link #lowerPart} keep it.
	 */
	ClojureDispatchLowering.Role dispatchRole = ClojureDispatchLowering.Role.NONE;

	/**
	 * The arguments the call being lowered hands a dispatch role
	 * ({@link ClojureDispatchLowering#handedBy}), or null.
	 */
	ClojureDispatchLowering.@Nullable Handed handed;

	/**
	 * The dispatch-function data of class-calling definitions, by name: a {@code defn}
	 * name maps to its rebuilt {@code (fn ...)} datum, a {@code def} (or {@code defonce})
	 * name to its {@code (fn ...)} value datum (or the datum an alias name points at). A
	 * {@code defmulti} over one of these names re-lowers the recorded datum instead of
	 * calling the definition, and so does a call of one that answers the dispatch value,
	 * so the {@code class} calls that answer there are tags and the program makes no
	 * class value for them ({@link ClojureDispatchLowering.Role}). Only class-calling
	 * definitions are recorded (a redefinition without one drops the name); a
	 * {@code ^:dynamic} name is never recorded, so a {@code binding} rebind still routes
	 * through the value cell, and an open lowering ({@link #open}) records none, so a
	 * later redefinition reaches the dispatch function through the var. Recorded in
	 * definition order, so the oracle's define-before-use order is what resolves. Keyed
	 * by var key, and read only for the current namespace's definitions (a recorded datum
	 * re-lowers where its names resolve).
	 */
	final Map<String, LispVal> classDispatchFns = new HashMap<>();

	/**
	 * The recorded definitions currently being inlined into a {@code defmulti} dispatch
	 * function ({@link #classDispatchFns}): a name already on the stack keeps its direct
	 * call, so a (mutually) recursive definition still terminates the lowering.
	 */
	final Set<String> inliningDispatch = new HashSet<>();

	/**
	 * A protocol the program defines or extends: its var key, its method names, the
	 * method-table global and the {@code Object}-default global. Protocols dispatch over
	 * the {@code C%PROTOCOL-TAG} of the target (the multimethod shape without the
	 * hierarchy search); the table maps a tag to its row (method keyword to lambda), the
	 * default global holds the {@code Object} row consulted on a miss (nil until the
	 * first {@code Object} extension). A protocol declared
	 * {@code :extend-via-metadata true} also has {@code inlineVar}: the table of the
	 * implementations a {@code defrecord}/{@code deftype}/{@code reify} body holds, which
	 * win over the target's metadata, which wins over the extension rows, like the
	 * oracle; null for every other protocol, whose inline rows share the method table.
	 * {@code arities} maps each method to the parameter counts of its signatures, the
	 * target included. {@code reducerRow} is the library function storing a record's,
	 * deftype's or reify's row of {@code clojure.core.protocols}' {@code CollReduce} or
	 * {@code IKVReduce}, which {@code reduce} and {@code reduce-kv} hand such a value to;
	 * null for every other protocol.
	 */
	record ProtocolDef(String key, Set<String> methods, Map<String, Set<Integer>> arities,
			Map<String, List<LispVal>> arglists, LispSymbol methodsVar, LispSymbol defaultVar,
			@Nullable LispSymbol inlineVar, @Nullable String reducerRow) {

		/** The table an inline (body) implementation is stored in. */
		LispSymbol inlineTable() {
			return this.inlineVar != null ? this.inlineVar : this.methodsVar;
		}

	}

	/**
	 * A record or deftype the program defines: whether it is map-like (a record) or
	 * opaque (a deftype), its declared field names, its simple name and its host class
	 * name ({@code my_app.core.Name}: the defining namespace with {@code -} munged to
	 * {@code _}, then the name verbatim, like the oracle's), which a record prints, a
	 * record literal names and its class value designates
	 * ({@link ClojureProtocolLowering#typeTagForm}). {@code mutableFields} are the
	 * deftype fields declared {@code ^:unsynchronized-mutable} or
	 * {@code ^:volatile-mutable}, a subset of {@code fields} in declaration order: they
	 * live in a slot vector behind the public table, so only the type's own inline
	 * methods read or {@code set!} them. {@code inlineMethods} are the protocol methods
	 * its body implements, each as {@link #inlineMethodKey}: the methods of its host
	 * class, which an instance call reaches ({@code (.m r)}), where an
	 * {@code extend-type} row is none. {@code protocols} are the var keys of the
	 * protocols its body names, with methods or none: the interfaces of its host class,
	 * which {@code instance?} tests. {@code interfaces} are the binary names of the
	 * interfaces its class implements directly, in the order first named: the host
	 * interfaces and the program-defined ones its body names, which the class value's
	 * stub declares ({@link ClojureProtocolLowering#typeTagForm}). {@code starDrops} is
	 * -1 for a type a {@code defrecord} or {@code deftype} row defines, whose
	 * constructions call its {@code ->Name}; a type the special form {@code deftype*}
	 * defines ({@link ClojureTypeSpecials}) has its own constructor over every field and
	 * counts here its trailing
	 * {@code __meta}/{@code __extmap}/{@code __hash}/{@code __hasheq} fields, which the
	 * oracle's shorter constructors fill and whose presence gives the class its static
	 * {@code create}.
	 */
	record TypeDef(boolean record, List<String> fields, String simpleName, String className, List<String> mutableFields,
			Set<String> inlineMethods, Set<String> protocols, List<String> interfaces, int starDrops) {

		/** Whether the special form {@code deftype*} defined the type. */
		boolean star() {
			return this.starDrops >= 0;
		}

	}

	/**
	 * An interface a {@code definterface} defines: its binary name
	 * ({@code my_app.core.Name}: the defining namespace with {@code -} munged to
	 * {@code _}, then the name verbatim, like the oracle's, which {@code str} of no value
	 * here spells) and its methods, each to the parameter counts of its signatures, the
	 * target included. A {@code deftype} or {@code reify} body naming it stores its
	 * methods in the type's interface row under the binary name, which {@code instance?}
	 * tests and an instance call dispatches on, like the oracle's class, which no backend
	 * here generates.
	 */
	record DefinedInterface(String binaryName, Map<String, Set<Integer>> methods) {
	}

	/**
	 * One entry of {@link TypeDef#inlineMethods}: the protocol's var key and the method
	 * name.
	 */
	static String inlineMethodKey(String protocolKey, String method) {
		return protocolKey + " " + method;
	}

	/**
	 * The slot forms of the deftype mutable fields in the method being lowered, by field
	 * name ({@code (aref slots i)} over the method's slot-vector temporary). A name is
	 * the field only while its innermost scope kind is {@link Kind#MUTABLE_FIELD}.
	 */
	final Map<String, LispVal> mutableFieldPlaces = new LinkedHashMap<>();

	/**
	 * The protocols defined so far, by var key (the whole-file pre-scan fills it first).
	 */
	final Map<String, ProtocolDef> protocols = new HashMap<>();

	/**
	 * The protocols whose {@code defprotocol} forms this lowering has lowered already, by
	 * var key, to whether the last of them declared {@code :extend-via-metadata} (body
	 * rows in an inline table): a second form of one name re-executes the definition and
	 * keeps the method table, its extensions and the {@code Object} row, while dropping
	 * the body implementations. Kept across a session's buffers.
	 */
	final Map<String, Boolean> loweredProtocols = new LinkedHashMap<>();

	/**
	 * The reify site tags lowered so far for each protocol var key, in lowering order:
	 * the rows a re-executed {@code defprotocol} drops from its method table (a reify has
	 * no type-tags entry to find them by).
	 */
	final Map<String, List<LispVal>> reifyTags = new LinkedHashMap<>();

	/**
	 * The records/deftypes defined so far, by the var key their name would take in the
	 * defining namespace (the whole-file pre-scan fills it first); {@link #typeKeyOf}
	 * resolves a class spelling to one.
	 */
	final Map<String, TypeDef> types = new HashMap<>();

	/**
	 * The interfaces defined so far, by the var key their name takes in the defining
	 * namespace (the whole-file pre-scan fills it first, like the protocols).
	 */
	final Map<String, DefinedInterface> definedInterfaces = new HashMap<>();

	/**
	 * Whether the program uses protocols, records, deftypes or reify: the protocol
	 * runtime (the tag reader) is spliced in once, behind the false binding.
	 */
	boolean usedProtocols;

	/**
	 * Whether the program takes {@code satisfies?}, {@code extends?} or {@code extend} as
	 * a value: the protocol runtime's walk is spliced in once, behind the false binding,
	 * so a value arm consulting the walk past an exact miss finds it even where no head
	 * call walks.
	 */
	boolean usedProtocolValues;

	/** Whether the protocol runtime was already spliced in (files splice it inline). */
	boolean protocolsEmitted;

	/**
	 * The protocols whose dispatchers walk the classes of their target past an exact miss
	 * ({@link ClojureProtocolLowering#dispatcherDefun}), by method-table name, as the
	 * pass before this one learned them ({@link #walkMisses}): a protocol extended to a
	 * class no value's tag names exactly -- a throwable, an interface such as
	 * {@code IRef}, {@code java.util.Date}. A session's dispatchers all walk.
	 */
	final Set<String> walkingProtocols = new HashSet<>();

	/**
	 * The protocols whose dispatchers this pass handed the macro-time evaluator walking
	 * after a walk or guard miss ({@link ClojureProtocolLowering#noteWalk}), by
	 * method-table name.
	 */
	final Set<String> walkingAtMacroTime = new HashSet<>();

	/**
	 * The protocols an extension to a walked class reached after their dispatchers had
	 * lowered without the walk: the lowering starts over with them walking
	 * ({@link #lower}).
	 */
	final Set<String> walkMisses = new LinkedHashSet<>();

	/**
	 * The walked classes the program extends a protocol to, by binary name, each with its
	 * {@code instance?} test over {@link ClojureProtocolLowering#WALK_VALUE}, in the
	 * order spelled: the protocol runtime's walk ({@code C%PROTOCOL-SUPER}) tries them
	 * the oracle's way.
	 */
	final Map<String, LispVal> walkTests = new LinkedHashMap<>();

	/**
	 * The protocols extended to an interface keyed by a core kind
	 * ({@link ClojureProtocolLowering#interfaceWalkKey}), by method-table name, each with
	 * the tests of those interfaces, as the pass before this one learned them
	 * ({@link #guardMisses}): a dispatcher that does not walk asks the walk behind those
	 * tests, which a program storing no row of their families folds away, and behind the
	 * record test where a record implements one ({@link #recordGuards}).
	 */
	final Map<String, Set<String>> interfaceGuards = new LinkedHashMap<>();

	/**
	 * The interface tests an extension added to a protocol whose dispatchers had lowered
	 * without them: the lowering starts over with them ({@link #lower}).
	 */
	final Map<String, Set<String>> guardMisses = new LinkedHashMap<>();

	/**
	 * The protocols extended to an interface every record implements
	 * ({@link ClojureProtocolLowering#noteInterfaceWalk}), by method-table name: once the
	 * program defines a record, their guards ask {@link ClojureProtocolLowering#RECORD_P}
	 * too ({@link ClojureProtocolLowering#noteRecordGuards}).
	 */
	final Set<String> recordGuards = new LinkedHashSet<>();

	/**
	 * The families of the interfaces the program's {@code reify}, {@code deftype} and
	 * {@code defrecord} bodies implement ({@link ClojureInterfaces}): a guarded walk
	 * ({@link #interfaceGuards}) whose tests no such family holds folds away, so the
	 * protocol runtime carries no walk for it.
	 */
	final Set<ClojureArms.Family> implementedFamilies = EnumSet.noneOf(ClojureArms.Family.class);

	/** How many walked classes a session's protocol runtime was last spliced with. */
	int walkTestsEmitted;

	/**
	 * The vars declared {@code ^:dynamic}, by var key: only {@code binding} may rebind
	 * them, and only they (beside {@code *out*}/{@code *in*} and {@code *agent*}, which
	 * the agent runtime binds while a {@code send} runs) may be rebound.
	 */
	final Set<String> dynamicVars = new HashSet<>();

	/**
	 * The {@link #dynamicVars} an earlier pass found, less the ones a form of this one
	 * proclaimed special since ({@link #proclaimsDynamic}).
	 */
	final Set<String> seededDynamicVars = new HashSet<>();

	/**
	 * Notes a {@code ^:dynamic} var a form defines or declares.
	 * @param key the var key
	 * @return whether the form is the first of this pass to
	 */
	boolean proclaimsDynamic(String key) {
		return this.dynamicVars.add(key) | this.seededDynamicVars.remove(key);
	}

	/**
	 * The vars a {@code with-redefs} replaces, by var key, as the pass before this one
	 * learned them ({@link #redefMisses}): a {@code defn} of one keeps its function in
	 * the value cell and every call goes through it, so a replaced root reaches the call
	 * sites, like the oracle's var.
	 */
	final Set<String> redefinable = new HashSet<>();

	/**
	 * The functions a {@code defn} or a {@code defprotocol} defines, pre-scanned or
	 * lowered, that are called directly, by var key: the ones whose root a store replaces
	 * where the lowering {@link #repointsRoots} ({@link ClojureRoots#settable}).
	 */
	final Set<String> settableFunctions = new HashSet<>();

	/**
	 * The simple names every {@code with-redefs} of a lowered file names, at any depth
	 * (the pre-scan): a {@code defn} of such a name in any namespace is redefinable, so a
	 * test file's {@code (with-redefs [alias/f ...])} reaches the namespace it requires
	 * without a second pass. A same-named function elsewhere only calls through its value
	 * cell.
	 */
	final Set<String> redefNames = new HashSet<>();

	/**
	 * The vars a {@code with-redefs} named that their definition had already lowered as a
	 * direct call (a {@code defn} of a namespace loaded before the file naming it was
	 * scanned): the lowering starts over with them redefinable ({@link #lower}).
	 */
	final Set<String> redefMisses = new LinkedHashSet<>();

	/**
	 * Whether a var's calls go through its value cell so {@code with-redefs} can replace
	 * it: the definition of one {@link #replaced} -- but where the lowering
	 * {@link #repointsRoots}, whose stores reach the function cell itself.
	 * @param key the var key
	 * @param nameDatum the definition's name datum, metadata included
	 * @return whether the var is redefinable
	 */
	boolean redefinable(String key, LispVal nameDatum) {
		return !repointsRoots() && replaced(key, nameDatum);
	}

	/**
	 * Whether the lowering knows at the definition that something may replace the var's
	 * root: a name a {@code with-redefs} names, or one the program marks {@code ^:redef}
	 * (the oracle's own opt-out of direct linking).
	 * @param key the var key
	 * @param nameDatum the definition's name datum, metadata included
	 * @return whether it does
	 */
	boolean replaced(String key, LispVal nameDatum) {
		return this.redefinable.contains(key) || this.redefNames.contains(key.substring(key.indexOf('/') + 1))
				|| ClojureLowerUtil.nameHasFlag(nameDatum, ":redef");
	}

	/**
	 * The qualified names the program's quotes spell ({@code 'my.app/f}, a syntax-quote's
	 * {@code `f}, {@code s/fdef}'s registry key): in an open program altering a computed
	 * root ({@link #rootSetters}), a function so named may be the var a lowering verb
	 * resolves as the program runs -- spec.test.alpha's {@code instrument} resolves its
	 * registry's keys and alters their roots -- so it is redefinable ({@link #lower}), as
	 * a function whose var a site takes is.
	 */
	final Set<String> quotedNames = new LinkedHashSet<>();

	/** Records the qualified symbols a quoted datum spells ({@link #quotedNames}). */
	private void noteQuotedNames(LispVal datum) {
		LispVal bare = ClojureLowerUtil.stripMeta(datum);
		if (bare instanceof LispSymbol symbol) {
			if (qualifierSlash(symbol.name()) > 0) {
				this.quotedNames.add(symbol.name());
			}
			return;
		}
		List<LispVal> items = ClojureLowerUtil.items(bare);
		if (items != null) {
			for (LispVal item : items) {
				noteQuotedNames(item);
			}
		}
	}

	/**
	 * The identifiers whose own symbol ({@link ClojureLowerUtil#idSym}) is a special
	 * variable: the stream and agent aliases, and every {@code ^:dynamic} var of
	 * {@code user} (whose var symbol is the bare mangled name). A local of one of these
	 * names binds {@link #localSym}, so it stays lexical like the oracle's instead of
	 * rebinding the special. Filled by the pre-scan of every datum, nested definitions
	 * included: the special proclamation is program-wide, so a var defined below a local
	 * counts. A macro expansion adds none, since a symbol carries no metadata through
	 * one. The names of {@link #shadowedCells} the passes before found join them.
	 */
	final Set<String> shadowedSpecials = new HashSet<>(Set.of("*out*", "*in*", "*agent*"));

	/**
	 * The vars of {@code user} a form defines, reads or stores the root of where a local
	 * of the name stands: the var's symbol is the local's, so the program lowers again
	 * with every local of the name renamed ({@link #localSym}).
	 */
	final Set<String> shadowedCells = new LinkedHashSet<>();

	/**
	 * The vars a {@code defmulti} defined, by var key, until another definition of the
	 * name: a {@code defmulti} of one of them is a no-op, like the oracle's, which
	 * defines only when the var holds no multimethod yet.
	 */
	final Set<String> multimethods = new HashSet<>();

	/**
	 * The lower-time {@code clojure.test/assert-expr} methods, by the assertion head
	 * spelling they match (the symbol as written at the {@code is} call site, like the
	 * oracle's {@code (first form)} dispatch): a {@code defmethod} on
	 * {@code clojure.test/assert-expr} records its method lambda here besides the
	 * run-time table, and an {@code is} over a registered head expands through it at
	 * lower time, like the oracle's macro consulting the multimethod while compiling.
	 */
	final Map<String, LispVal> assertExprMethods = new LinkedHashMap<>();

	/**
	 * The binding-depth counter of a dynamic var: a special beside the var itself, zero
	 * at the root and rebound one deeper by every {@code binding} of the var, so
	 * {@code set!} tests at run time whether the var is thread-bound. Defined beside the
	 * var by every {@code ^:dynamic} definition. The single-{@code %} suffix keeps it
	 * apart from user definitions, like the multi-{@code defn} helpers.
	 * @param key the var key
	 * @return the counter symbol
	 */
	static LispSymbol boundDepthSym(String key) {
		return new LispSymbol(varSym(key).name() + "%bound-depth");
	}

	/**
	 * A {@code let} local bound to a plain value, a construction literal's or another
	 * value no Clojure value Java lacks can be (a literal, a fn form:
	 * {@code ClojureInteropLowering.isPlainForm}): the construction's FQN ({@code null}
	 * for any other), the plain name (for the shadow walk) and the scope depth that owns
	 * it. Only {@code let} records -- its bindings never rebind, unlike {@code loop}
	 * targets; every other binder hides entries through the shadow walk in
	 * {@code ClojureInteropLowering.hostClassOf} instead of recording.
	 */
	record HostClass(@Nullable String fqn, String name, int depth) {
	}

	/**
	 * The visible {@code let}-inferred host classes by mangled name. Entries die with
	 * their {@code let} (the finally there) or when the name rebinds.
	 */
	final Map<String, HostClass> hostClasses = new HashMap<>();

	/**
	 * Whether the program names the acting-agent var ({@code send}/{@code send-off}/
	 * {@code await}, or a read or {@code binding} of {@code *agent*}): the STM runtime
	 * (the agent var) is spliced in once, behind the false binding.
	 */
	boolean usedStm;

	/**
	 * Whether the program names a ref-history verb ({@code ref-history-count},
	 * {@code ref-min-history}, {@code ref-max-history}): every {@code ref} it makes
	 * registers for its history, so the readers find it. Set by the pre-scan ahead of any
	 * lowering, like the redefinition scan.
	 */
	boolean usedRefHistory;

	/** Whether the STM runtime was already spliced in (files splice it inline). */
	boolean stmEmitted;

	/**
	 * Whether the program reads {@code http:} and {@code https:} URLs through
	 * {@code rontolisp:fetch}: it spells one in a form a read opens ({@link #readsUrlOf})
	 * or loads {@code rontolisp.http-urls}. Its fetch is then installed as their
	 * transport before anything runs, behind the false binding
	 * ({@link ClojureIoLowering#installFetch}); any other program names no fetch, which
	 * every transport splice and the Preview 1 refusal read, and refuses such a read by
	 * name.
	 */
	boolean readsHttpUrls;

	/**
	 * The statements keeping the contents of the resources literal names found, by the
	 * URL's spelling ({@link ClojureIoLowering#keptResources}): they run before anything
	 * else, so no thread a request runs on writes the table.
	 */
	final Map<String, LispVal> keptResources = new LinkedHashMap<>();

	/**
	 * Whether a session's buffer already installed the fetch the URLs are read through.
	 */
	boolean httpUrlsEmitted;

	/**
	 * The {@code clojure.core} specials the program reads, binds, assigns or takes the
	 * var of: their definitions (a flag's root, a counter) are spliced in once, behind
	 * the false binding ({@link ClojureCoreSpecials#definitions}).
	 */
	final Set<String> usedSpecials = new LinkedHashSet<>();

	/** The specials whose definitions a session already spliced in. */
	final Set<String> emittedSpecials = new HashSet<>();

	/**
	 * Whether the program uses {@code clojure.test}: the test runtime start (the report
	 * stream, the ex-info reader) runs once, behind the false binding.
	 */
	boolean usedTest;

	/** Whether the test runtime start was already emitted (files emit it inline). */
	boolean testEmitted;

	/**
	 * The {@code (file:line)} of the {@code deftest} being lowered, or null outside one:
	 * what a report names for an assertion the reader never saw (a macro's expansion).
	 */
	@Nullable String testLocation;

	/**
	 * Whether the program expands at run time ({@code macroexpand-1}/{@code macroexpand},
	 * as calls or values): the macro runtime (the scopes, the table lookup and
	 * {@code C%MACROEXPAND-1}/{@code C%MACROEXPAND}) is spliced in once, behind the false
	 * binding. A program only defining macros expands them all while it lowers.
	 */
	boolean expandsAtRunTime;

	/**
	 * Whether a whole program reads a program macro's var root (a deref or call of
	 * {@code #'m}): short of a run-time expansion it carries the part of the macro
	 * runtime the root reads ({@link ClojureMacroLowering#macroRootRuntime}).
	 */
	boolean takesMacroRoots;

	/**
	 * The var keys of the program macros whose var a whole program takes outside every
	 * macro body ({@link #takesMacroRoots}): short of a run-time expansion, the only
	 * macros whose expanders its run time reaches.
	 */
	final Set<String> macroRootsRead = new HashSet<>();

	/**
	 * Whether a whole program's macro body expands, takes a core macro's var root or
	 * destructures ({@link ClojureCoreMacros#need}): the macro-time evaluator holds the
	 * core macros' expanders, and the program loads them once every datum has lowered
	 * only where a program macro's root reaches its bodies as it runs.
	 */
	boolean coreMacrosInBodies;

	/**
	 * A whole program's macro expanders, in definition order: each {@code defmacro}'s
	 * table global holds its index here ({@link ClojureMacroLowering#macroRuntime}).
	 */
	final List<LispVal> macroExpanders = new ArrayList<>();

	/** The var key of each of {@link #macroExpanders}, at its index. */
	final List<String> macroExpanderKeys = new ArrayList<>();

	/**
	 * The var keys a metadata write made macros ({@code ^:macro}, an
	 * {@code alter-meta! ... :macro true} or a {@code .setMacro}), and the kind each had
	 * before, so a later write dropping the flag takes the macro meaning away again. A
	 * {@code defmacro} is no member: its macro-ness is its form.
	 */
	final Set<String> metadataMacros = new LinkedHashSet<>();

	/** The kind of each of {@link #metadataMacros} before its flag made it a macro. */
	final Map<String, Kind> metadataMacroKinds = new LinkedHashMap<>();

	/**
	 * The var-metadata writes the top-level datum lowering now performs on a literal var,
	 * in order: run in the macro-time image once the datum has lowered, so the macro flag
	 * they set (or clear) decides how the forms below it lower, like the oracle's
	 * form-by-form compile.
	 */
	List<MacroFlagWrite> macroFlagWrites = new ArrayList<>();

	/**
	 * One var-metadata write of a datum: the var key, the lowered write (evaluated into
	 * the macro-time image in order) and the var form whose metadata the probe reads.
	 */
	record MacroFlagWrite(String key, LispVal write, LispVal var) {
	}

	/**
	 * The core var forms a namespace's mapping lists ({@code ns-map}, {@code ns-publics}
	 * of {@code clojure.core} ...), by identity: the lowering's own values, so a verb's
	 * among them makes no program lower at run time ({@link ClojureRunTime#reachesAny}).
	 */
	final Set<LispVal> mappedCoreVars = Collections.newSetFromMap(new IdentityHashMap<>());

	/** Whether the macro runtime was already spliced in (files splice it inline). */
	boolean macrosEmitted;

	/**
	 * The macro scopes a session defined last ({@code C%MACRO-SCOPE}), printed, or null
	 * before the macro runtime: a buffer changing them defines them again.
	 */
	@Nullable String macroScopeEmitted;

	/**
	 * Whether the program reads ({@code read-string}, {@code read}, as calls or values):
	 * its record and deftype classes are registered once, behind the false binding, so a
	 * record literal the run-time reader meets builds the record.
	 */
	boolean usedReader;

	/**
	 * What {@code *assert*} holds where the next {@code assert} lowers: the oracle reads
	 * it when the macro expands, so a top-level {@code set!} of it to a literal switches
	 * off (or back on) every {@code assert} lowered after it, and a {@code binding}
	 * around an expanded one changes nothing.
	 */
	boolean assertEnabled = true;

	/**
	 * What {@code *read-eval*} holds where the next {@code #=} lowers: true until a
	 * top-level {@code set!} of it to a literal switches it off (or back on), like the
	 * oracle's reader reading the flag. A {@code binding} around a read changes nothing
	 * here -- the read already happened.
	 */
	boolean readEvalEnabled = true;

	/**
	 * What {@code *unchecked-math*} holds where the next {@code +}, {@code -}, {@code *},
	 * {@code inc} or {@code dec} lowers, as the oracle's compiler reads it when it
	 * compiles the call: false at the start ({@code clojure.main} binds it false), a file
	 * starting with its loader's value and handing that back at its end (the oracle's
	 * {@code load} binds it), a top-level {@code set!} of a literal switching it for the
	 * forms below. Null where the lowering cannot know it -- a top-level {@code set!} of
	 * a computed value, a datum lowered as the program runs -- and those calls read the
	 * flag as they run.
	 */
	@Nullable Boolean uncheckedMath = Boolean.FALSE;

	/**
	 * The classes a session already registered for the run-time reader, by class name: a
	 * later buffer registers only what it adds or redefines (files register every class
	 * at once).
	 */
	final Map<String, TypeDef> readRegistered = new HashMap<>();

	/**
	 * How deep lower-time macro expansion may nest before it ends with an error. Each
	 * level is a recursive expansion (a macro whose expansion calls a macro); a wide
	 * recursion like {@code chain} over many forms nests one level per form, so the bound
	 * sits far above any written macro and only catches the self-recursive one.
	 */
	static final int MAX_MACRO_DEPTH = 128;

	/** The reader the datums came out of, for error positions; null when unknown. */
	@Nullable ClojureReader reader;

	static List<LispVal> lower(List<LispVal> datums) {
		return lower(datums, null, null);
	}

	static List<LispVal> lower(List<LispVal> datums, @Nullable ClojureReader reader) {
		return lower(datums, reader, null);
	}

	static List<LispVal> lower(List<LispVal> datums, @Nullable ClojureReader reader,
			@Nullable ClojureMacroEvaluator macroEvaluator) {
		return lower(datums, reader, macroEvaluator, ClojureFiles.NONE);
	}

	static List<LispVal> lower(List<LispVal> datums, @Nullable ClojureReader reader,
			@Nullable ClojureMacroEvaluator macroEvaluator, ClojureFiles files) {
		return lower(datums, reader, macroEvaluator, files, true);
	}

	static List<LispVal> lower(List<LispVal> datums, @Nullable ClojureReader reader,
			@Nullable ClojureMacroEvaluator macroEvaluator, ClojureFiles files, boolean hostTarget) {
		return lower(datums, reader, macroEvaluator, files, hostTarget, ClojureBoundary.NONE);
	}

	/**
	 * Lowers a whole program. A {@code with-redefs} naming a {@code defn} that an earlier
	 * file lowered as a direct call leaves that var in {@link #redefMisses}: the program
	 * lowers again with those vars redefinable from the start, so every call site reads
	 * the var's value cell (at most once more per such var; a program without one lowers
	 * once). An extension to a walked class of a protocol whose dispatchers lowered
	 * without the walk leaves it in {@link #walkMisses} the same way, so only the
	 * protocols extended to one walk, and a computed {@code alter-var-root} the pre-scan
	 * could not see (a macro expansion's) turns {@link #rootSetters} on. A var of
	 * {@code user} named where a local of its name stands renames the local
	 * ({@link #shadowedCells}). The second pass reuses the first's resolved source path.
	 */
	static List<LispVal> lower(List<LispVal> datums, @Nullable ClojureReader reader,
			@Nullable ClojureMacroEvaluator macroEvaluator, ClojureFiles files, boolean hostTarget,
			ClojureBoundary boundary) {
		return lowerWhole(datums, reader, () -> macroEvaluator, files, hostTarget, boundary, false, false, null)
			.forms();
	}

	/**
	 * A whole program lowered, and the lowering it leaves behind for the program's run
	 * when the program lowers at run time.
	 *
	 * @param forms the core forms
	 * @param runTime the lowering, open for what the program hands it as it runs, or null
	 * when the program never lowers at run time or its target lowers nothing then
	 * @param decisions where a compiled target's open passes began, which its run-time
	 * read starts from, or null where none did
	 */
	record Whole(List<LispVal> forms, @Nullable ClojureLowering runTime, @Nullable ClojureWholeDecisions decisions) {
	}

	/**
	 * {@link #lower(List, ClojureReader, ClojureMacroEvaluator, ClojureFiles, boolean, ClojureBoundary)}
	 * for a target that may lower at run time. A program whose run-time code reaches a
	 * lowering verb over computed arguments ({@link ClojureRunTime#ENTRIES}:
	 * {@code eval}, a computed {@code resolve}, {@code require} ...;
	 * {@link ClojureRunTime#reachesAny}) lowers again, open ({@link #open}): what the
	 * program hands the lowering as it runs joins it like a session's later buffer, so
	 * every decision code not seen yet could miss takes its open shape from the start.
	 * The program itself still lowers whole, so a miss lowers it again as before.
	 *
	 * <p>
	 * A compiled target lowers its program again when its class first runs a verb, and
	 * that read starts where the open passes began ({@link Whole#decisions}): the first
	 * open pass takes a fresh macro evaluator and source path, so nothing an earlier pass
	 * left in either (a macro-time gensym counter, a definition) reaches it, and the
	 * run-time read -- this method from those decisions -- is the same computation from
	 * there, without the closed pass before ({@code .kb/jvm-run-time-lowering.md}, "The
	 * first verb's read").
	 * @param datums the program's datums
	 * @param reader the reader they came out of, for error positions
	 * @param macroEvaluators a new evaluator of one macro application at lower time each
	 * call (or null where macro call sites must fail)
	 * @param files where required namespace files are read from
	 * @param hostTarget whether the target is one where the host is
	 * @param boundary the host boundary
	 * @param runTimeTarget whether the target lowers at run time (the interpreter, a JVM
	 * class)
	 * @param compiledTarget whether the target is a compiled class, which carries every
	 * runtime the library reaches from the start ({@link #carriesRuntimes})
	 * @param start where the open passes began, or null to lower from nothing
	 * @return the forms, and the open lowering where the program lowers at run time
	 */
	static Whole lowerWhole(List<LispVal> datums, @Nullable ClojureReader reader,
			Supplier<@Nullable ClojureMacroEvaluator> macroEvaluators, ClojureFiles files, boolean hostTarget,
			ClojureBoundary boundary, boolean runTimeTarget, boolean compiledTarget,
			@Nullable ClojureWholeDecisions start) {
		Set<String> redefinable = new HashSet<>();
		Set<String> walking = new HashSet<>();
		Map<String, Set<String>> guards = new LinkedHashMap<>();
		ClojureSourcePath sourcePath = null;
		boolean rootSetters = false;
		boolean threadBinders = false;
		boolean open = false;
		Set<String> dynamicSeed = new HashSet<>();
		Set<String> renamedLocals = new LinkedHashSet<>();
		Set<String> inPlace = new HashSet<>();
		ClojureMacroEvaluator macroEvaluator = macroEvaluators.get();
		ClojureWholeDecisions decisions = start;
		if (start != null) {
			redefinable.addAll(start.redefinable());
			walking.addAll(start.walking());
			start.guards().forEach((protocol, tests) -> guards.put(protocol, new LinkedHashSet<>(tests)));
			rootSetters = start.rootSetters();
			threadBinders = start.threadBinders();
			open = start.open();
			dynamicSeed.addAll(start.dynamics());
			renamedLocals.addAll(start.renamedLocals());
		}
		while (true) {
			if (compiledTarget && open && decisions == null) {
				decisions = ClojureWholeDecisions.of(redefinable, walking, guards, rootSetters, threadBinders, open,
						dynamicSeed, renamedLocals);
				macroEvaluator = macroEvaluators.get();
				sourcePath = null;
			}
			ClojureLowering lowering = new ClojureLowering();
			lowering.open = open;
			lowering.carriesRuntimes = open && compiledTarget;
			lowering.late = runTimeTarget && open && !compiledTarget ? new ClojureLateBodies(lowering, inPlace) : null;
			lowering.rootSetters = rootSetters && !lowering.repointsRoots();
			// what runs later may bind any dynamic var through its var object
			lowering.threadBinders = threadBinders || open;
			lowering.redefinable.addAll(redefinable);
			lowering.walkingProtocols.addAll(walking);
			lowering.dynamicVars.addAll(dynamicSeed);
			lowering.seededDynamicVars.addAll(dynamicSeed);
			lowering.shadowedSpecials.addAll(renamedLocals);
			guards.forEach((protocol, tests) -> lowering.interfaceGuards.put(protocol, new LinkedHashSet<>(tests)));
			lowering.reach = runTimeTarget && !open ? new ClojureRunTime.Reach(lowering.mappedCoreVars) : null;
			List<LispVal> forms = null;
			try {
				forms = lowering.lowerProgram(datums, reader, macroEvaluator, files, hostTarget, boundary, sourcePath);
			}
			catch (Reopening reached) {
				// the forms so far reach a lowering verb: the misses so far seed the
				// open pass, which finds the rest
			}
			boolean redefs = redefinable.addAll(lowering.redefMisses);
			boolean walks = walking.addAll(lowering.walkMisses);
			boolean guarded = false;
			for (Map.Entry<String, Set<String>> miss : lowering.guardMisses.entrySet()) {
				guarded |= guards.computeIfAbsent(miss.getKey(), ignored -> new LinkedHashSet<>())
					.addAll(miss.getValue());
			}
			boolean setters = lowering.rootSetterMiss && !rootSetters;
			rootSetters |= lowering.rootSetterMiss;
			boolean binders = lowering.threadBinderMiss && !threadBinders;
			threadBinders |= lowering.threadBinderMiss;
			boolean dynamics = lowering.capturedDynamics >= 0
					&& lowering.dynamicVars.size() != lowering.capturedDynamics
					&& dynamicSeed.addAll(lowering.dynamicVars);
			boolean renames = renamedLocals.addAll(lowering.shadowedCells);
			boolean placed = lowering.late != null && inPlace.addAll(lowering.late.misses());
			boolean opens = forms == null
					|| runTimeTarget && !open && ClojureRunTime.reachesAny(forms, lowering.mappedCoreVars);
			open |= opens;
			// an open program altering a computed root: a function it names as
			// data may be the var a verb resolves as it runs
			boolean named = false;
			if (open && lowering.rootSetters) {
				for (String name : lowering.quotedNames) {
					named |= lowering.globals.get(name) == Kind.FUNCTION && redefinable.add(name);
				}
			}
			if (forms != null && !redefs && !walks && !guarded && !setters && !binders && !dynamics && !renames
					&& !placed && !opens && !named) {
				return new Whole(forms, open ? lowering : null, open ? decisions : null);
			}
			sourcePath = lowering.sourcePath;
		}
	}

	private List<LispVal> lowerProgram(List<LispVal> datums, @Nullable ClojureReader reader,
			@Nullable ClojureMacroEvaluator macroEvaluator, ClojureFiles files, boolean hostTarget,
			ClojureBoundary boundary, @Nullable ClojureSourcePath resolved) {
		ClojureLowering lowering = this;
		lowering.hostTarget = hostTarget;
		lowering.reader = reader;
		lowering.setMacroEvaluator(macroEvaluator);
		lowering.files = files;
		lowering.boundary = boundary;
		if (resolved != null) {
			lowering.sourcePath = resolved;
		}
		else {
			lowering.sourcePath = new ClojureSourcePath(files, reader == null ? null : reader.file());
			lowering.sourcePath.entryNamespace(firstNsName(datums));
		}
		lowering.rootFile = lowering.sourcePath.entryPath();
		lowering.rootSourcePath = lowering.sourcePath.entryName();
		lowering.loadingFile = lowering.rootFile;
		lowering.loadingSourcePath = lowering.rootSourcePath;
		lowering.resolveProject(datums);
		lowering.declare(datums);
		lowering.forms.add(lowering.falseBinding());
		// pass two: lower
		Datums pass = lowering.new Datums(reader, datums);
		int joined = lowering.forms.size();
		for (LispVal datum = pass.next(lowering.forms); datum != null; datum = pass.next(lowering.forms)) {
			for (LispVal member : topLevelMembers(datum)) {
				lowering.forms.addAll(lowering.topLevels(member));
				lowering.joined(lowering.forms.subList(joined, lowering.forms.size()));
				joined = lowering.forms.size();
				lowering.reopenWhereReached();
			}
		}
		lowering.settle();
		LispVal frameCapture = ClojureStateLowering.frameCapture(lowering);
		if (frameCapture != null) {
			// defined ahead of every call of it, over every dynamic var of the program
			lowering.forms.add(1, frameCapture);
			lowering.forms.addAll(1, lowering.hoisted);
			lowering.hoisted.clear();
		}
		if (lowering.takesMacroRoots && lowering.coreMacrosInBodies) {
			// a program macro's root reaches the bodies that use the core macros'
			// expanders as the program runs: they are defined ahead of everything
			ClojureCoreMacros.load(lowering);
			lowering.forms.addAll(1, lowering.hoisted);
			lowering.hoisted.clear();
		}
		// a run-time read asks the data readers first
		lowering.forms.addAll(1, ClojureDataReaders.noteRuntimeReads(lowering));
		// the host boundary: the exports, resolved once every definition has lowered,
		// run last (the interpreter's world check sees every function); the conversion
		// wrappers of the WIT members the program names run first
		lowering.forms.addAll(ClojureWasmLowering.flush(lowering));
		lowering.forms.addAll(1, ClojureWitLowering.referencedWrappers(lowering, lowering.forms));
		// what settling the program reached itself
		lowering.settle();
		if (lowering.carriesRuntimes) {
			lowering.expandsAtRunTime = true;
			lowering.usedHierarchy = true;
			lowering.usedProtocols = true;
			lowering.usedExInfo = true;
			lowering.usedStm = true;
		}
		if (lowering.expandsAtRunTime) {
			// the macro runtime travels with the program, like the false value
			// (an open program's table holds each expander, like a session's: a form
			// lowered as the program runs may define another)
			lowering.forms.addAll(1,
					ClojureMacroLowering.macroRuntime(lowering, lowering.open ? null : lowering.macroExpanders));
		}
		else if (lowering.takesMacroRoots) {
			// a program macro's var root reads only its expander, and only the macros
			// whose var the program takes have their roots read
			lowering.forms.addAll(1, ClojureMacroLowering.macroRootRuntime(lowering.macroExpanders,
					id -> lowering.macroRootsRead.contains(lowering.macroExpanderKeys.get(id))));
		}
		// a hierarchy meets a host class object only where the program names the host
		lowering.noteHost(lowering.forms);
		// and a catch binds a host exception only there
		lowering.bindCaught();
		// and a deftype or reify shows Java its face only there
		ClojureJavaFaces.settle(lowering);
		lowering.recordComputedClasses();
		// descendants of a class keyword is an exception of the program's runtime
		lowering.usedExInfo |= lowering.usedClassChains && lowering.readsDescendants;
		if (lowering.usedHierarchy) {
			lowering.noteAskedClasses();
			lowering.settleSoleKinds();
			// the hierarchy runtime runs before anything else, like the false value
			lowering.forms.addAll(1, ClojureHierarchyLowering.hierarchyRuntime(lowering));
		}
		// a record a later file defines reaches an interface an earlier one extended to
		ClojureProtocolLowering.noteRecordGuards(lowering);
		if (lowering.usedProtocols) {
			// the protocol runtime runs before anything else, like the false value
			lowering.forms.addAll(1, ClojureProtocolLowering.protocolRuntime(lowering));
		}
		if (lowering.usedExInfo) {
			// the ex-info runtime runs before anything else, like the false value
			lowering.forms.addAll(1, ClojureStateLowering.exInfoRuntime(lowering));
		}
		if (!lowering.caughtChains.isEmpty() || lowering.needsExceptionReader()) {
			// the caught classes' predicates, and the exception reader a catch asks
			// even where the program builds no exception
			lowering.forms.addAll(1,
					ClojureThrowables.catchRuntime(lowering.caughtChains.values(), lowering.needsExceptionReader()));
		}
		if (lowering.usedStm) {
			// the STM runtime runs before anything else, like the false value
			lowering.forms.addAll(1, ClojureStateLowering.stmRuntime());
		}
		if (lowering.readsHttpUrls) {
			// the fetch an http: or https: URL is read through is in place before
			// anything reads one, like the false value
			lowering.forms.add(1, ClojureIoLowering.installFetch());
		}
		// the contents of the resources literal names found are kept before anything
		// reads one, like the false value
		lowering.forms.addAll(1, ClojureIoLowering.keptResources(lowering));
		if (lowering.open) {
			// what the program hands the lowering as it runs lowers in the namespace *ns*
			// holds, which a compiled class's hand-off reads
			lowering.usedSpecials.add("*ns*");
		}
		if (!lowering.usedSpecials.isEmpty()) {
			// the specials are special before anything binds them
			lowering.forms.addAll(1, ClojureCoreSpecials.definitions(lowering, lowering.usedSpecials));
		}
		if (lowering.usedTest) {
			// the test runtime starts before anything else, like the false value
			lowering.forms.addAll(1, ClojureTestLowering.testRuntime(lowering));
		}
		if (lowering.usedReader) {
			// every class of the program is readable before anything runs, like
			// the false value: a record literal names one a later file defines too
			LispVal registration = ClojureReadLowering.registration(lowering.types.values());
			if (registration != null) {
				lowering.forms.add(1, registration);
			}
		}
		// every unbound var holds its root before anything runs, like the false value
		lowering.forms.addAll(1, ClojureVarLowering.unboundRootInits(lowering.unboundRoots));
		if (lowering.boundFnUsed && !lowering.dynamicVars.isEmpty()) {
			// a bound-fn capture may run before the def below it declares the
			// var, so every dynamic var's binding-depth counter starts at zero
			// before anything runs; the def's own counter store keeps its value
			List<String> depths = new ArrayList<>(lowering.dynamicVars);
			depths.sort(null);
			List<LispVal> inits = new ArrayList<>();
			for (String key : depths) {
				inits.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), boundDepthSym(key), new LispInteger(0)));
			}
			lowering.forms.addAll(1, inits);
		}
		if (lowering.open) {
			lowering.noteRuntimesEmitted();
		}
		return lowering.forms;
	}

	/**
	 * Records the runtimes a whole open program carries ahead of its forms as emitted,
	 * the way a session records what travelled with its buffers, so a form the program
	 * hands the lowering as it runs ({@link #lowerAtRunTime}) carries only the runtimes
	 * it is the first to need -- a runtime emitted again would start its state over.
	 */
	private void noteRuntimesEmitted() {
		this.falseBound = true;
		if (this.usedHierarchy) {
			this.hierarchyEmitted = true;
			this.classChainsEmitted = this.usedClassChains;
			this.hostClassWalkEmitted = this.hostClassWalk;
			this.classObjectsEmitted = this.classObjects;
			this.classReadingsEmitted = classReadings();
		}
		if (this.usedProtocols) {
			this.protocolsEmitted = true;
			this.walkTestsEmitted = this.walkTests.size();
		}
		if (this.expandsAtRunTime) {
			this.macrosEmitted = true;
			this.macroScopeEmitted = ClojureMacroLowering.macroScopeDefinition(this).print();
		}
		this.exInfoEmitted = this.usedExInfo;
		this.emittedCatches.addAll(this.caughtChains.keySet());
		this.catchReaderEmitted = needsExceptionReader();
		this.stmEmitted = this.usedStm;
		this.httpUrlsEmitted = this.readsHttpUrls;
		this.emittedSpecials.addAll(this.usedSpecials);
		this.testEmitted = this.usedTest;
		if (this.usedReader) {
			for (TypeDef type : this.types.values()) {
				this.readRegistered.put(type.className(), type);
			}
		}
	}

	/**
	 * Lowers one buffer of a session, one entry per top-level datum. No pre-scan can see
	 * the forms still to be typed, so each buffer first declares its own top-level names
	 * into the session's globals -- a later buffer may call what an earlier one defined
	 * -- and then lowers. A buffer that defines and uses a name in the same buffer sees
	 * it too, like a file's own pre-scan.
	 * @param buffer the reader over the typed text
	 * @return the lowered datums, in order
	 */
	/**
	 * Resolves the program's project -- its {@code deps.edn}, its dependencies fetched,
	 * their jars on the program's Java class path -- before anything lowers, so a class
	 * those jars hold is the lowering's too, and a dependency the oracle could not
	 * resolve stops the program before it runs, as the oracle's classpath does. A refusal
	 * names the first datum's position. Once per source path: a session's later buffers
	 * find it resolved (or try again after a failure).
	 * @param datums the datums about to lower
	 */
	void resolveProject(List<LispVal> datums) {
		try {
			this.sourcePath.roots();
			// the oracle merges its data readers as it starts
			this.sourcePath.dataReaders();
		}
		catch (LispReadException ex) {
			throw datums.isEmpty() ? ex : positioned(ex, datums.get(0));
		}
	}

	/**
	 * The datums of one text as pass two lowers them: the first read's, or -- where it
	 * left a tagged literal pending for the data readers
	 * ({@link ClojureReader#PENDING_TAG}), or took {@code #inst} or {@code #uuid} through
	 * the default reader where a data reader of the tag reads it first -- a second
	 * read's, a datum at a time as the lowering goes, like the oracle's {@code load}: its
	 * tagged literals call their reader functions ({@link ClojureDataReaders#read}) while
	 * the lowering stands between the datum above and the one being read, and its
	 * positions are the ones errors name from then on.
	 */
	final class Datums {

		private final List<LispVal> first;

		private final @Nullable ClojureReader second;

		private int index;

		/**
		 * The datums of a text.
		 * @param reader the first read, or null for datums with no reader
		 * @param first its datums, which the pre-scan saw
		 */
		Datums(@Nullable ClojureReader reader, List<LispVal> first) {
			this.first = first;
			if (reader != null && (reader.pendingTags() > 0
					|| reader.defaultTags() > 0 && ClojureLowering.this.sourcePath.dataReaders().takesADefaultTag())) {
				ClojureReader again = reader
					.again((tag, form) -> ClojureDataReaders.read(ClojureLowering.this, tag, form));
				ClojureLowering.this.reader = again;
				this.second = again;
			}
			else {
				this.second = null;
			}
		}

		/**
		 * The next datum. Read again, the forms of a namespace a reader function's
		 * namespace loading hoisted (a shipped one the oracle loads at startup) go where
		 * the forms the datum lowers behind go, and a datum whose first read left what it
		 * defines to the data readers is pre-scanned again. A {@code #=} marker evaluates
		 * where the datum lowers, after the datums above it handed their definitions
		 * over, like the oracle's form-by-form load.
		 * @param loaded where the hoisted forms go
		 * @return the datum, or null at the end of the text
		 */
		@Nullable LispVal next(List<LispVal> loaded) {
			int at = this.index++;
			if (this.second == null) {
				LispVal firstDatum = at < this.first.size() ? this.first.get(at) : null;
				return firstDatum == null ? null : ClojureReadEval.resolve(ClojureLowering.this, firstDatum);
			}
			List<LispVal> outer = ClojureLowering.this.hoisted;
			ClojureLowering.this.hoisted = new ArrayList<>();
			LispVal datum;
			try {
				datum = this.second.readTopLevel();
			}
			finally {
				loaded.addAll(ClojureLowering.this.hoisted);
				ClojureLowering.this.hoisted = outer;
			}
			if (datum != null && at < this.first.size() && pendsADefinition(this.first.get(at))) {
				// what the lowering already said about a name stays, as a session
				// buffer's pre-scan keeps it
				Map<String, Kind> carried = new HashMap<>(ClojureLowering.this.globals);
				declare(List.of(datum));
				ClojureLowering.this.globals.putAll(carried);
			}
			return datum == null ? null : ClojureReadEval.resolve(ClojureLowering.this, datum);
		}

	}

	/**
	 * Whether a first read's datum leaves what it defines to the data readers: the datum
	 * itself is a pending tag, or the name it defines is ({@link #declareOne} skips one).
	 */
	private static boolean pendsADefinition(LispVal first) {
		if (isPendingTag(first)) {
			return true;
		}
		List<LispVal> items = ClojureLowerUtil.items(first);
		return items != null && items.size() >= 2 && isPendingTag(items.get(1));
	}

	/**
	 * Whether a datum is a first read's pending tagged literal, through reader metadata.
	 */
	static boolean isPendingTag(LispVal datum) {
		List<LispVal> items = ClojureLowerUtil.items(ClojureLowerUtil.stripMeta(datum));
		return items != null && !items.isEmpty() && items.get(0) == ClojureReader.PENDING_TAG;
	}

	/**
	 * Refuses a pending tagged literal the lowering meets, which only datums lowered
	 * without their reader carry (nothing could read them again): its tag has no reader
	 * function, like a tag the data readers do not read.
	 * @param items a list datum's items
	 */
	static void refusePendingTag(List<LispVal> items) {
		if (!items.isEmpty() && items.get(0) == ClojureReader.PENDING_TAG && items.size() == 3
				&& items.get(1) instanceof LispSymbol tag) {
			throw new LispReadException("No reader function for tag " + tag.name());
		}
	}

	/**
	 * One buffer of a session, lowered after the buffers before it ran: each datum's
	 * entry runs under the REPL's history ({@code *1}, {@code *e}).
	 * @param buffer the buffer's reader
	 * @param everyDatumEchoes whether an {@code ns} datum's entry echoes its nil too, as
	 * the oracle's nREPL answers a value per form, where the REPL shows nothing
	 * @return one entry per datum, in order, runtimes ahead
	 */
	List<ClojureTopLevel> interact(ClojureReader buffer, boolean everyDatumEchoes) {
		this.open = true;
		this.incremental = true;
		this.repl = true;
		this.threadBinders = true;
		this.reader = buffer;
		return lowerAfterRun(buffer.readAll(), buffer, true, everyDatumEchoes);
	}

	/**
	 * One call of a lowering verb as the program runs, lowered like a session's buffer of
	 * one datum in the namespace the program's {@code *ns*} names: {@code eval}'s form
	 * itself, or {@code (verb 'arg ...)} with each argument as a literal -- the call the
	 * lowering takes while the program lowers, here over the values the program computed.
	 * What the datum defines joins the lowering, so a later call sees it; the runtimes it
	 * is the first to need travel ahead of it.
	 * @param verb the verb ({@code eval}, {@code resolve}, {@code require} ...)
	 * @param args the arguments, as the run-time library holds them
	 * @param namespace the name of the namespace {@code *ns*} holds
	 * @param host the running program's half of the decoding: the metadata of the
	 * arguments' symbols, and the form standing for a value no datum spells
	 * @return the forms to evaluate, in order: the datum's own entry is the one that
	 * echoes, its last form's value the call's; the others are the runtimes and the
	 * definitions travelling ahead of it and what runs after it
	 */
	List<ClojureTopLevel> lowerAtRunTime(String verb, List<LispVal> args, String namespace, ClojureRunTime.Host host) {
		ClojureReader outerReader = this.reader;
		boolean outerIncremental = this.incremental;
		this.reader = null;
		this.incremental = true;
		// and a switch the datum makes stays the lowering's, like a session buffer's
		this.currentNs = namespace;
		// the oracle compiles the datum under the flag the running thread holds, which
		// only the run knows: its arithmetic reads the flag as it runs
		this.uncheckedMath = null;
		try {
			LispVal datum;
			ClojureRunTime.Host outerHost = this.decodingFor;
			this.decodingFor = host;
			try {
				datum = ClojureRunTime.datum(this, verb, args);
			}
			finally {
				this.decodingFor = outerHost;
			}
			return lowerAfterRun(List.of(datum), null, false, false);
		}
		finally {
			this.reader = outerReader;
			this.incremental = outerIncremental;
		}
	}

	/**
	 * The running program's half of decoding a run-time value while
	 * {@link #lowerAtRunTime} decodes its arguments, or null -- at lower time, and while
	 * the datum lowers, where a macro's answer is a macro-time value the macro-time
	 * evaluator answers for.
	 */
	ClojureRunTime.@Nullable Host decodingFor;

	/**
	 * How many times {@link #lowerAfterRun} took datums that may define a name
	 * ({@link ClojureRunTime#lowered}), written under the lowering's lock.
	 */
	volatile int loweredAfterRun;

	/**
	 * Lowers datums after the code before them already ran -- a session's buffer, a call
	 * lowered as the program runs: each declares its top-level names first, keeping what
	 * the lowering already said of a name (a later datum may call what an earlier one
	 * defined), and the runtimes they are the first to need travel ahead of them.
	 * @param datums the datums
	 * @param source the reader they came out of, or null for datums with none
	 * @param history whether each datum's value and exception go to the REPL's history
	 * ({@code *1}, {@code *e}) -- a session's -- or the last form answers it
	 * @param everyDatumEchoes whether, under the history, an {@code ns} datum's entry
	 * echoes its nil too
	 * @return one entry per datum, in order, runtimes ahead
	 */
	private List<ClojureTopLevel> lowerAfterRun(List<LispVal> datums, @Nullable ClojureReader source, boolean history,
			boolean everyDatumEchoes) {
		if (!ClojureRoots.asks(datums)) {
			this.loweredAfterRun++;
		}
		resolveProject(datums);
		// A buffer's pre-scan must not clobber what earlier buffers already
		// defined: its inits evaluate against the OLD binding (e.g. (def p
		// (memoize p)) after a (defn p ...) captures the function cell), while
		// lowering updates in order to the new one.
		Map<String, Kind> carried = new HashMap<>(this.globals);
		declare(datums);
		for (Map.Entry<String, Kind> kept : carried.entrySet()) {
			this.globals.put(kept.getKey(), kept.getValue());
		}
		List<ClojureTopLevel> out = new ArrayList<>();
		Datums pass = new Datums(source, datums);
		while (true) {
			List<LispVal> forms = new ArrayList<>();
			LispVal datum = pass.next(forms);
			if (datum == null) {
				break;
			}
			if (history || this.carriesRuntimes) {
				forms.addAll(topLevels(datum, true));
			}
			else {
				// the definitions the lowering counts on from here on are an entry of
				// their own, which no other call's lowering overtakes (ClojureRunTime)
				TopLevel lowered = topLevel(datum, true);
				forms.addAll(lowered.hoisted());
				if (!forms.isEmpty()) {
					out.add(new ClojureTopLevel(forms, false));
				}
				forms = new ArrayList<>(lowered.own());
			}
			// an ns form shows nothing, also when its requires loaded namespaces
			// (their forms ride with it)
			boolean ns = ClojureLowerUtil.isNsForm(datum);
			SourceLocation at = this.reader == null ? null : this.reader.locate(datum);
			if (history) {
				if (!forms.isEmpty() || !ns || everyDatumEchoes) {
					out.add(new ClojureTopLevel(evaluated(forms, !ns), !ns || everyDatumEchoes, at));
				}
			}
			else {
				// the datum's own entry ends in its value: the oracle's eval of an ns
				// form answers nil, and so does a datum lowering to nothing
				if (ns || forms.isEmpty()) {
					forms.add(NIL_CONST);
				}
				out.add(new ClojureTopLevel(forms, true, at));
			}
		}
		if (!this.hoisted.isEmpty()) {
			// what an earlier datum loaded before it failed
			out.add(0, new ClojureTopLevel(List.copyOf(this.hoisted), false));
			this.hoisted.clear();
		}
		// the contents of the resources its literal names found are kept before the
		// buffer runs
		List<LispVal> kept = ClojureIoLowering.keptResources(this);
		if (!kept.isEmpty()) {
			out.add(0, new ClojureTopLevel(kept, false));
		}
		// the buffer's exports run after it, resolved against everything it defined; the
		// conversion wrappers of the WIT members it names, ahead of it
		List<LispVal> exported = ClojureWasmLowering.flush(this);
		if (!exported.isEmpty()) {
			out.add(new ClojureTopLevel(exported, false));
		}
		List<LispVal> wrappers = ClojureWitLowering.referencedWrappers(this,
				out.stream().flatMap(top -> top.forms().stream()).toList());
		if (!wrappers.isEmpty()) {
			out.add(0, new ClojureTopLevel(wrappers, false));
		}
		// a hierarchy meets a host class object once any buffer named the host
		noteHost(out.stream().flatMap(top -> top.forms().stream()).toList());
		recordComputedClasses();
		// descendants of a class keyword is an exception of the program's runtime
		this.usedExInfo |= this.usedClassChains && this.readsDescendants;
		if (this.usedHierarchy && !this.hierarchyEmitted) {
			// The hierarchy runtime travels ahead of the buffer that first needs
			// it, like the false binding; later buffers reuse it.
			out.add(0, new ClojureTopLevel(ClojureHierarchyLowering.hierarchyRuntime(this), false));
			this.hierarchyEmitted = true;
			this.classChainsEmitted = this.usedClassChains;
			this.hostClassWalkEmitted = this.hostClassWalk;
			this.classObjectsEmitted = this.classObjects;
			this.classReadingsEmitted = classReadings();
		}
		else if (this.usedClassChains) {
			// The class-chain readers join an earlier buffer's hierarchy runtime (their
			// host class versions once a buffer names the host, their class value ones
			// once a buffer spells a class value), and the rows this buffer resolved
			// first join the ones before them.
			List<LispVal> forms = new ArrayList<>();
			if (!this.classChainsEmitted || this.hostClassWalk != this.hostClassWalkEmitted
					|| this.classObjects != this.classObjectsEmitted
					|| !this.classReadingsEmitted.equals(classReadings())) {
				forms.addAll(ClojureHierarchyLowering.joiningClassRuntime(this));
				this.hostClassWalkEmitted = this.hostClassWalk;
				this.classObjectsEmitted = this.classObjects;
				this.classReadingsEmitted = classReadings();
			}
			forms.addAll(ClojureHierarchyLowering.classRowForms(this, this.classChainsEmitted));
			this.classChainsEmitted = true;
			if (!forms.isEmpty()) {
				out.add(0, new ClojureTopLevel(forms, false));
			}
		}
		else if (this.usedHierarchy && !this.classReadingsEmitted.equals(classReadings())) {
			// the search of an earlier buffer's runtime first meets a class value
			out.add(0, new ClojureTopLevel(ClojureHierarchyLowering.joiningClassReadings(this), false));
			this.classReadingsEmitted = classReadings();
		}
		if (this.usedProtocols && (!this.protocolsEmitted || this.walkTests.size() != this.walkTestsEmitted)) {
			// The protocol runtime travels ahead of the buffer that first needs
			// it, like the false binding; later buffers reuse it, and a buffer
			// extending a protocol to a class none before it walked defines it
			// again with that class's test.
			out.add(0, new ClojureTopLevel(ClojureProtocolLowering.protocolRuntime(this), false));
			this.protocolsEmitted = true;
			this.walkTestsEmitted = this.walkTests.size();
		}
		if (this.expandsAtRunTime && !this.macrosEmitted) {
			// The macro runtime travels ahead of the buffer that first needs
			// it, like the false binding; later buffers reuse it.
			out.add(0, new ClojureTopLevel(ClojureMacroLowering.macroRuntime(this, null), false));
			this.macrosEmitted = true;
			this.macroScopeEmitted = ClojureMacroLowering.macroScopeDefinition(this).print();
		}
		else if (this.macrosEmitted) {
			// a buffer defining a macro, an alias or a refer changes the scopes a
			// run-time expansion resolves its head in
			LispVal scopes = ClojureMacroLowering.macroScopeDefinition(this);
			String printed = scopes.print();
			if (!printed.equals(this.macroScopeEmitted)) {
				out.add(0, new ClojureTopLevel(List.of(scopes), false));
				this.macroScopeEmitted = printed;
			}
		}
		if (this.usedExInfo && !this.exInfoEmitted) {
			// The ex-info runtime travels ahead of the buffer that first needs
			// it, like the false binding; later buffers reuse it. Its reader
			// replaces the catch runtime's, should an earlier buffer have carried it.
			out.add(0, new ClojureTopLevel(ClojureStateLowering.exInfoRuntime(this), false));
			this.exInfoEmitted = true;
		}
		else if (this.exInfoEmitted && ClojureStateLowering.hostExceptions(this)
				&& !this.hostExceptionClassesEmitted.containsAll(this.hostExceptionClasses)) {
			// A buffer building an exception of a class the host builder misses yet
			// defines the builder again, ahead of itself.
			out.add(0, new ClojureTopLevel(List.of(ClojureStateLowering.hostExceptionOf(this)), false));
		}
		List<List<String>> freshCatches = new ArrayList<>();
		for (Map.Entry<String, List<String>> caught : this.caughtChains.entrySet()) {
			if (this.emittedCatches.add(caught.getKey())) {
				freshCatches.add(caught.getValue());
			}
		}
		boolean reader = needsExceptionReader() && !this.exInfoEmitted && !this.catchReaderEmitted;
		if (!freshCatches.isEmpty() || reader) {
			// The predicates of the classes this buffer catches first travel ahead
			// of it, with the exception reader while no buffer built an exception
			// (the exception runtime's own reader replaces it once one does).
			out.add(0, new ClojureTopLevel(ClojureThrowables.catchRuntime(freshCatches, reader), false));
			this.catchReaderEmitted |= reader;
		}
		if (this.usedStm && !this.stmEmitted) {
			// The STM runtime travels ahead of the buffer that first needs
			// it, like the false binding; later buffers reuse it.
			out.add(0, new ClojureTopLevel(ClojureStateLowering.stmRuntime(), false));
			this.stmEmitted = true;
		}
		if (this.readsHttpUrls && !this.httpUrlsEmitted) {
			// The fetch an http: or https: URL is read through is installed ahead of
			// the buffer that first reads one, like the false binding.
			out.add(0, new ClojureTopLevel(List.of(ClojureIoLowering.installFetch()), false));
			this.httpUrlsEmitted = true;
		}
		// a run-time read asks the data readers first
		List<LispVal> rootLoaded = ClojureDataReaders.noteRuntimeReads(this);
		if (!rootLoaded.isEmpty()) {
			out.add(0, new ClojureTopLevel(rootLoaded, false));
		}
		Set<String> freshSpecials = new LinkedHashSet<>(this.usedSpecials);
		freshSpecials.removeAll(this.emittedSpecials);
		if (!freshSpecials.isEmpty()) {
			// The specials travel ahead of the buffer that first uses one, like
			// the false binding.
			out.add(0, new ClojureTopLevel(ClojureCoreSpecials.definitions(this, freshSpecials), false));
			this.emittedSpecials.addAll(freshSpecials);
		}
		if (this.usedTest && !this.testEmitted) {
			// The test runtime starts ahead of the buffer that first needs it,
			// like the false binding; later buffers reuse it.
			out.add(0, new ClojureTopLevel(ClojureTestLowering.testRuntime(this), false));
			this.testEmitted = true;
		}
		if (this.usedReader) {
			// The classes this buffer adds or redefines become readable ahead of
			// it, like the false binding; earlier buffers registered theirs.
			List<TypeDef> fresh = new ArrayList<>();
			for (TypeDef type : this.types.values()) {
				if (this.readRegistered.get(type.className()) != type) {
					fresh.add(type);
					this.readRegistered.put(type.className(), type);
				}
			}
			LispVal registration = ClojureReadLowering.registration(fresh);
			if (registration != null) {
				out.add(0, new ClojureTopLevel(List.of(registration), false));
			}
		}
		if (!this.falseBound && !out.isEmpty()) {
			// The session's first forms carry the false binding ahead of themselves,
			// like a file's first form: ahead of the runtimes travelling with the
			// buffer too, since a definition there may read it (a flag special's
			// root is the false object). A buffer that failed to lower binds nothing.
			ClojureTopLevel first = out.get(0);
			List<LispVal> forms = new ArrayList<>();
			forms.add(falseBinding());
			forms.addAll(first.forms());
			out.set(0, new ClojureTopLevel(List.copyOf(forms), first.echoes()));
			this.falseBound = true;
		}
		return out;
	}

	/**
	 * One input's forms the way the oracle's REPL evaluates it: its value recorded as
	 * {@code *1} (the earlier ones moving to {@code *2} and {@code *3}; an {@code ns}
	 * records nil), an exception it throws recorded as {@code *e} on its way to the
	 * report ({@code clojure.lisp}, {@code %clojure-repl-result} and
	 * {@code %clojure-repl-error}). An input lowering to nothing records nothing.
	 * @param forms the input's forms
	 * @param echoes whether its value is shown
	 * @return the one form evaluating them
	 */
	private static List<LispVal> evaluated(List<LispVal> forms, boolean echoes) {
		if (forms.isEmpty()) {
			return forms;
		}
		List<LispVal> body = new ArrayList<>();
		body.add(ClojureLowerUtil.sym("progn"));
		body.addAll(forms);
		if (!echoes) {
			body.add(NIL_CONST);
		}
		LispVal handler = ClojureLowerUtil.list(ClojureLowerUtil.sym("error"), ClojureLowerUtil
			.list(ClojureLowerUtil.sym("function"), new LispSymbol("RONTOLISP::%CLOJURE-REPL-ERROR")));
		return List.of(ClojureLowerUtil.list(ClojureLowerUtil.sym("handler-bind"), ClojureLowerUtil.list(handler),
				ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-REPL-RESULT"), ClojureLowerUtil.list(body))));
	}

	void declare(List<LispVal> datums) {
		if (this.late == null) {
			declareNames(datums);
			return;
		}
		this.late.asking(() -> {
			declareNames(datums);
			return null;
		});
	}

	private void declareNames(List<LispVal> datums) {
		// pass one: every top-level name, so a definition may use one below it; an
		// ns form moves the namespace a record's class name takes, and pass two
		// starts over from the namespace this pass started in
		String ns = this.currentNs;
		for (LispVal datum : datums) {
			for (LispVal member : topLevelMembers(datum)) {
				scanRedefinitions(member);
			}
		}
		try {
			for (LispVal datum : datums) {
				for (LispVal member : topLevelMembers(datum)) {
					try {
						declareOne(member);
						scanDynamicDefinitions(member);
					}
					catch (LispReadException ex) {
						throw positioned(ex, member);
					}
				}
			}
		}
		finally {
			this.currentNs = ns;
		}
	}

	/**
	 * The top-level forms a datum stands for: a {@code do} is the sequence of its
	 * members, which the oracle's compiler evaluates one at a time at top level (its
	 * {@code eval} loops over a top-level {@code do}), so a definition or a var-metadata
	 * write in one member reaches the members below it -- how a reader conditional's
	 * {@code #?(:clj (do ...))} library body defines and then uses its macros. Any other
	 * datum stands for itself.
	 * @param datum the top-level datum
	 * @return its top-level forms, in order
	 */
	private static List<LispVal> topLevelMembers(LispVal datum) {
		List<LispVal> items = ClojureLowerUtil.items(datum);
		if (items == null || items.isEmpty() || !ClojureLowerUtil.isSymbolNamed(items.get(0), "do")) {
			return List.of(datum);
		}
		List<LispVal> members = new ArrayList<>();
		for (LispVal member : items.subList(1, items.size())) {
			members.addAll(topLevelMembers(member));
		}
		return members;
	}

	/**
	 * The cell names a {@code with-local-vars} form binds, or null for any other form.
	 */
	private static @Nullable Set<String> localVarNames(List<LispVal> items) {
		if (items.size() < 3 || !(items.get(0) instanceof LispSymbol head) || !head.name().equals("with-local-vars")
				&& !head.name().equals(ClojureCoreNames.PREFIX + "with-local-vars")) {
			return null;
		}
		List<LispVal> bindings = ClojureLowerUtil.items(items.get(1));
		if (bindings == null || bindings.isEmpty() || bindings.get(0) != ClojureReader.VECTOR) {
			return null;
		}
		Set<String> names = new HashSet<>();
		for (int i = 1; i < bindings.size(); i += 2) {
			if (ClojureLowerUtil.stripMeta(bindings.get(i)) instanceof LispSymbol name) {
				names.add(name.name());
			}
		}
		return names;
	}

	/**
	 * Whether a var expression may answer a var a {@code with-local-vars} form made,
	 * which no site names, as the pre-scan reads it: a cell of a form it stands in, or
	 * the call of a function of the program's -- one answering a cell of its own
	 * (tools.reader's {@code make-var}) is defined in a namespace the file requires,
	 * which no pre-scan has read yet. An {@code alter-var-root} of one is left for the
	 * lowering to decide ({@link ClojureVarLowering#isFreshVar}), which turns
	 * {@link #rootSetters} on where it is none; a {@code clojure.core} call
	 * ({@code resolve}, {@code find-var} ...) answers a var some site may name.
	 */
	private boolean mayBeFreshVar(LispVal datum) {
		LispVal bare = ClojureLowerUtil.stripMeta(datum);
		if (bare instanceof LispSymbol symbol) {
			for (Set<String> cells : this.scannedLocalVars) {
				if (cells.contains(symbol.name())) {
					return true;
				}
			}
			return false;
		}
		List<LispVal> call = ClojureLowerUtil.items(bare);
		if (call == null || call.isEmpty() || !(ClojureLowerUtil.stripMeta(call.get(0)) instanceof LispSymbol head)) {
			return false;
		}
		String name = head.name();
		if (name.startsWith(":") || name.startsWith(".") || name.endsWith(".")
				|| ClojureMacroLowering.isReservedHead(name)) {
			return false;
		}
		return qualifierSlash(name) < 0 ? !ClojureCoreNames.contains(name) : !name.startsWith(ClojureCoreNames.PREFIX);
	}

	/**
	 * Records into {@link #redefNames} the simple name of every var a {@code with-redefs}
	 * or an {@code alter-var-root} of a literal {@code #'x} the datum holds names, at any
	 * depth, and turns {@link #rootSetters} on for any other {@code alter-var-root} but
	 * one of a var a {@code with-local-vars} form made ({@link #mayBeFreshVar}), the
	 * call's own argument or the subject {@code doto} threads into it.
	 */
	private void scanRedefinitions(LispVal datum) {
		if (datum instanceof LispSymbol s && isAlterVarRootName(s.name())) {
			// alter-var-root as a value: its var is computed
			needRootSetters();
			return;
		}
		if (datum instanceof LispSymbol s && isRefHistoryName(s.name())) {
			// a history verb, called or as a value: every ref registers
			this.usedRefHistory = true;
		}
		if (datum instanceof LispSymbol s && ClojureStateLowering.isThreadBindingName(s.name())) {
			// a var it binds may be any dynamic var's site
			needThreadBinders();
			return;
		}
		List<LispVal> items = ClojureLowerUtil.items(datum);
		if (items == null) {
			return;
		}
		if (!items.isEmpty() && items.get(0) instanceof LispSymbol head && isAlterVarRootName(head.name())) {
			String target = items.size() >= 2 ? ClojureVarLowering.literalVarName(items.get(1)) : null;
			if (target != null) {
				int slash = qualifierSlash(target);
				this.redefNames.add(slash < 0 ? target : target.substring(slash + 1));
			}
			else if (items.size() < 2 || !mayBeFreshVar(items.get(1))) {
				needRootSetters();
			}
			for (LispVal item : items.subList(1, items.size())) {
				scanRedefinitions(item);
			}
			return;
		}
		if (items.size() >= 2 && ClojureLowerUtil.isSymbolNamed(items.get(0), "doto") && mayBeFreshVar(items.get(1))) {
			scanRedefinitions(items.get(1));
			for (LispVal step : items.subList(2, items.size())) {
				List<LispVal> call = ClojureLowerUtil.items(step);
				if (call != null && !call.isEmpty() && call.get(0) instanceof LispSymbol head
						&& isAlterVarRootName(head.name())) {
					// the subject is the var: only the step's own arguments are scanned
					for (LispVal argument : call.subList(1, call.size())) {
						scanRedefinitions(argument);
					}
				}
				else {
					scanRedefinitions(step);
				}
			}
			return;
		}
		Set<String> cells = localVarNames(items);
		if (cells != null) {
			this.scannedLocalVars.addLast(cells);
			try {
				for (LispVal item : items) {
					scanRedefinitions(item);
				}
			}
			finally {
				this.scannedLocalVars.removeLast();
			}
			return;
		}
		if (items.size() >= 2 && ClojureLowerUtil.isSymbolNamed(items.get(0), "with-redefs")) {
			List<LispVal> bindings = ClojureLowerUtil.items(items.get(1));
			if (bindings != null && !bindings.isEmpty() && bindings.get(0) == ClojureReader.VECTOR) {
				for (int i = 1; i < bindings.size(); i += 2) {
					if (ClojureLowerUtil.stripMeta(bindings.get(i)) instanceof LispSymbol name) {
						int slash = qualifierSlash(name.name());
						this.redefNames.add(slash < 0 ? name.name() : name.name().substring(slash + 1));
					}
				}
			}
		}
		for (LispVal item : items) {
			scanRedefinitions(item);
		}
	}

	/** Whether a name spells {@code clojure.core/alter-var-root}. */
	static boolean isAlterVarRootName(String name) {
		return name.equals("alter-var-root") || name.equals("clojure.core/alter-var-root");
	}

	/**
	 * Whether a name spells a ref-history verb: what makes every {@code ref} the program
	 * makes register for its history.
	 */
	static boolean isRefHistoryName(String name) {
		return name.equals("ref-history-count") || name.equals("ref-min-history") || name.equals("ref-max-history")
				|| name.equals("clojure.core/ref-history-count") || name.equals("clojure.core/ref-min-history")
				|| name.equals("clojure.core/ref-max-history");
	}

	/**
	 * Turns {@link #rootSetters} on for an {@code alter-var-root} of a computed var; a
	 * value-cell var site this pass already lowered without its setter makes the program
	 * lower again ({@link #rootSetterMiss}). Not where the lowering
	 * {@link #repointsRoots}: the run asks for the setter of the var it computed
	 * ({@link ClojureRoots#settableForm}).
	 */
	void needRootSetters() {
		if (!this.rootSetters && !repointsRoots()) {
			this.rootSetters = true;
			this.rootSetterMiss |= this.unsetVarSites;
		}
	}

	/**
	 * Lowers a core var a namespace mapping lists, leaving what a verb asks of the whole
	 * program as it stood: the root setter of every var site ({@link #rootSetters};
	 * {@code alter-var-root} and {@code with-redefs-fn} as values), the binder of every
	 * dynamic var's ({@link #threadBinders}; {@code with-bindings*}, and the core macros'
	 * namespace a macro's root loads, whose templates spell {@code push-thread-bindings})
	 * and the capture of every dynamic var ({@link #boundFnUsed}; {@code bound-fn*}). The
	 * program asks for one by naming the verb -- a call, a value, its var -- never by
	 * reading a mapping: else one {@code (ns-map *ns*)} makes every function whose var
	 * the program takes redefinable and lowers the program again. A verb taken out of a
	 * mapping finds what the program's own forms turned on, and no more.
	 * @param var lowers the var
	 * @return the lowered var
	 */
	LispVal unasked(Supplier<LispVal> var) {
		boolean setters = this.rootSetters;
		boolean setterMiss = this.rootSetterMiss;
		boolean binders = this.threadBinders;
		boolean binderMiss = this.threadBinderMiss;
		boolean boundFn = this.boundFnUsed;
		int captured = this.capturedDynamics;
		try {
			return var.get();
		}
		finally {
			this.rootSetters = setters;
			this.rootSetterMiss = setterMiss;
			this.threadBinders = binders;
			this.threadBinderMiss = binderMiss;
			this.boundFnUsed = boundFn;
			this.capturedDynamics = captured;
		}
	}

	/**
	 * Turns {@link #threadBinders} on for a thread binding; a dynamic var site this pass
	 * already lowered without its binder makes the program lower again
	 * ({@link #threadBinderMiss}).
	 */
	void needThreadBinders() {
		if (!this.threadBinders) {
			this.threadBinders = true;
			this.threadBinderMiss |= this.unboundDynamicSites;
		}
	}

	/**
	 * Records into {@link #shadowedSpecials} every {@code ^:dynamic} {@code def},
	 * {@code defn} or {@code defonce} of {@code user} the datum holds, at any depth: what
	 * a local of that name must not bind, wherever the definition stands.
	 */
	private void scanDynamicDefinitions(LispVal datum) {
		List<LispVal> items = ClojureLowerUtil.items(datum);
		if (items == null) {
			return;
		}
		if (items.size() >= 2 && items.get(0) instanceof LispSymbol head
				&& (head.name().equals("def") || head.name().equals("defn") || head.name().equals("defn-")
						|| head.name().equals("defonce"))
				&& ClojureLowerUtil.nameIsDynamic(items.get(1))
				&& ClojureLowerUtil.stripMeta(items.get(1)) instanceof LispSymbol nameSym
				&& ownDefName(nameSym.name()) instanceof String name
				&& varSym(varKey(this.currentNs, name)).equals(ClojureLowerUtil.idSym(name))) {
			this.shadowedSpecials.add(name);
		}
		for (LispVal item : items) {
			scanDynamicDefinitions(item);
		}
	}

	void declareOne(LispVal datum) {
		List<LispVal> items = ClojureLowerUtil.items(datum);
		if (items == null || items.size() < 2 || isPendingTag(items.get(1))) {
			// a name a data reader answers is pre-scanned once read again
			return;
		}
		if (items.get(0) instanceof LispSymbol head && scannedMacro(head.name())) {
			// a program macro defined above shadows a definition head like declare
			// or defstruct: what it defines is its expansion's business
			return;
		}
		if (ClojureLowerUtil.isSymbolNamed(items.get(0), "ns")
				&& ClojureLowerUtil.stripMeta(items.get(1)) instanceof LispSymbol name) {
			this.currentNs = name.name();
		}
		else if (ClojureLowerUtil.isSymbolNamed(items.get(0), "in-ns") && items.size() == 2) {
			String switched = ClojureNamespaceLowering.inNsName(items.get(1));
			if (switched != null) {
				this.currentNs = switched;
			}
		}
		else if (ClojureLowerUtil.isSymbolNamed(items.get(0), "def")) {
			String key = preDeclareDef(items.get(1), "def");
			if (key != null && items.size() == 2) {
				this.unboundCapable.add(key);
			}
		}
		else if (ClojureLowerUtil.isSymbolNamed(items.get(0), "defn")
				|| ClojureLowerUtil.isSymbolNamed(items.get(0), "defn-")
				|| ClojureLowerUtil.isSymbolNamed(items.get(0), "definline")) {
			// a ^:dynamic or redefinable defn holds its function in the value cell
			// (like a def), so even a forward call routes through it and sees a
			// binding or a with-redefs; a definline defines the same function, its
			// inline body recorded as a documented no-op
			String key = preDeclareUnlessCoreShadow(items.get(1), "defn", Kind.FUNCTION,
					ClojureLowerUtil.isSymbolNamed(items.get(0), "defn-"));
			if (key != null && (ClojureLowerUtil.nameIsDynamic(items.get(1)) || redefinable(key, items.get(1)))) {
				this.globals.put(key, Kind.VARIABLE);
			}
			else if (key != null) {
				this.settableFunctions.add(key);
			}
		}
		else if (ClojureLowerUtil.isSymbolNamed(items.get(0), "defonce")) {
			preDeclareDef(items.get(1), "defonce");
		}
		else if (ClojureLowerUtil.isSymbolNamed(items.get(0), "defstruct")) {
			preDeclareUnlessCoreShadow(items.get(1), "defstruct", Kind.VARIABLE, false);
		}
		else if (ClojureLowerUtil.isSymbolNamed(items.get(0), "defmulti")) {
			preDeclareUnlessCoreShadow(items.get(1), "defmulti", Kind.FUNCTION, false);
		}
		else if (ClojureLowerUtil.isSymbolNamed(items.get(0), "defprotocol")) {
			ClojureProtocolLowering.declareProtocol(this, items);
		}
		else if (ClojureLowerUtil.isSymbolNamed(items.get(0), "defrecord")
				|| ClojureLowerUtil.isSymbolNamed(items.get(0), "deftype")) {
			ClojureProtocolLowering.declareRecordType(this, items);
		}
		else if (ClojureLowerUtil.isSymbolNamed(items.get(0), "definterface")) {
			ClojureProtocolLowering.declareInterface(this, items);
		}
		else if (ClojureLowerUtil.isSymbolNamed(items.get(0), "defmacro")) {
			// a macro name, so a call above its definition names the missing
			// expander instead of an unknown name; the definition still runs in
			// order, like the oracle's compile (a core-named one stays invisible
			// until then, see pendingCoreMacro); a name the definition refuses
			// registers nothing, so the refusal is what the program reports
			if (!(ClojureLowerUtil.stripMeta(items.get(1)) instanceof LispSymbol name)
					|| !ClojureMacroLowering.isReservedHead(name.name())) {
				preDeclare(items.get(1), "defmacro", Kind.MACRO, false);
			}
		}
		else if (ClojureTestLowering.isDeftestSpelling(items.get(0))) {
			// a clojure.test definition is a zero-argument function: (name) runs
			// the test, like the oracle
			preDeclareUnlessCoreShadow(items.get(1), "deftest", Kind.FUNCTION, false);
		}
		else if (ClojureWasmLowering.isDefimportSpelling(items.get(0))) {
			// a host function is a function var like a defn's, so a call above its
			// declaration lowers to the direct call
			preDeclare(items.get(1), "defimport", Kind.FUNCTION, false);
		}
		else if (ClojureLowerUtil.isSymbolNamed(items.get(0), "declare")) {
			// a forward declaration: later buffers (and later forms) may call
			// what is only defined below; a real definition still wins
			for (int i = 1; i < items.size(); i++) {
				String name = ownDefName(ClojureLowerUtil.plainName(items.get(i), "declare"));
				if (name == null) {
					continue; // another namespace's: the lowering refuses it
				}
				String key = internDeclared(name, ClojureLowerUtil.nameIsPrivate(items.get(i)));
				this.globals.putIfAbsent(key, Kind.DECLARED);
				this.unboundCapable.add(key);
			}
		}
	}

	/**
	 * Whether the pre-scan has met a macro of this unqualified name above the current
	 * form: the current namespace's own, or one it refers.
	 */
	private boolean scannedMacro(String name) {
		if (qualifierSlash(name) >= 0) {
			return false;
		}
		if (this.globals.get(varKey(this.currentNs, name)) == Kind.MACRO) {
			return true;
		}
		VarRef referred = ns().refers.get(name);
		return referred != null && this.globals.get(varKey(referred.ns(), referred.var())) == Kind.MACRO;
	}

	/**
	 * The pre-scan half of a definition: the name interned in the current namespace under
	 * its kind, so a form above the definition (or a later buffer) resolves it.
	 */
	private String preDeclare(LispVal nameDatum, String what, Kind kind, boolean privateHead) {
		return preDeclareName(nameDatum, ClojureLowerUtil.plainName(nameDatum, what), kind, privateHead);
	}

	private String preDeclareName(LispVal nameDatum, String name, Kind kind, boolean privateHead) {
		String key = internName(name, privateHead || ClojureLowerUtil.nameIsPrivate(nameDatum));
		this.globals.put(key, kind);
		return key;
	}

	/**
	 * {@link #preDeclare} unless the name shadows a core var: a use above the definition
	 * keeps the core meaning, like the oracle's form-by-form compile (malli's
	 * {@code (@c k)} in {@code -cached}, above its {@code defn deref}), while a use below
	 * resolves to the definition once lowered. Null when skipped (an explicit
	 * {@code declare} still pre-registers, and a {@code defmacro} stays visible through
	 * {@code pendingCoreMacro}).
	 * @return the var key, or null when the name shadows a core var
	 */
	private @Nullable String preDeclareUnlessCoreShadow(LispVal nameDatum, String what, Kind kind,
			boolean privateHead) {
		String name = ClojureLowerUtil.plainName(nameDatum, what);
		if (ClojureCoreNames.contains(name) && this.globals.get(varKey(this.currentNs, name)) != Kind.DECLARED) {
			return null;
		}
		// a declare above already made the name the program's there, so the uses
		// between it and the definition reach the definition, like any other name's
		// (tools.reader.edn's (declare read) over its excluded clojure.core/read)
		return preDeclare(nameDatum, what, kind, privateHead);
	}

	/**
	 * {@link #preDeclareUnlessCoreShadow} of a {@code def}/{@code defonce} name, read as
	 * {@link #defName} reads it. Null as well for another namespace's name, which the
	 * lowering refuses at its position.
	 */
	private @Nullable String preDeclareDef(LispVal nameDatum, String what) {
		String name = ownDefName(ClojureLowerUtil.plainName(nameDatum, what));
		if (name == null || ClojureCoreNames.contains(name)) {
			return null;
		}
		return preDeclareName(nameDatum, name, Kind.VARIABLE, false);
	}

	/**
	 * The name a {@code def}, {@code defonce} or {@code declare} interns: a symbol
	 * qualified with the current namespace (or an alias of it) names its bare var, as the
	 * oracle's {@code def} takes it -- so the def a syntax-quote template spells defines
	 * the var a later bare use reaches. Any other qualifier is refused with the oracle's
	 * message: an existing var of another namespace, else one that does not exist.
	 * @param nameDatum the name datum
	 * @param what the defining form, for the refusal
	 * @return the bare name
	 */
	String defName(LispVal nameDatum, String what) {
		String written = ClojureLowerUtil.plainName(nameDatum, what);
		String name = ownDefName(written);
		if (name != null) {
			return name;
		}
		int slash = qualifierSlash(written);
		String head = written.substring(0, slash);
		boolean core = ClojureCoreNames.NAMESPACE.equals(head)
				|| ClojureCoreNames.NAMESPACE.equals(ns().aliases.get(head));
		boolean exists = core ? ClojureCoreNames.contains(written.substring(slash + 1)) : lookupVar(written) != null;
		throw new LispReadException(
				exists ? "Can't create defs outside of current ns" : "Can't refer to qualified var that doesn't exist");
	}

	/**
	 * A plain name with the current namespace's qualifier dropped: itself unqualified,
	 * null when another namespace qualifies it.
	 */
	@Nullable String ownDefName(String name) {
		int slash = qualifierSlash(name);
		if (slash < 0) {
			return name;
		}
		String head = name.substring(0, slash);
		return head.equals(this.currentNs) || this.currentNs.equals(ns().aliases.get(head)) ? name.substring(slash + 1)
				: null;
	}

	/**
	 * The first {@code ns} name among a file's datums: the namespace its path is laid out
	 * under, which names its source root.
	 */
	static @Nullable String firstNsName(List<LispVal> datums) {
		for (LispVal datum : datums) {
			List<LispVal> items = ClojureLowerUtil.items(datum);
			if (items != null && items.size() >= 2 && ClojureLowerUtil.isSymbolNamed(items.get(0), "ns")
					&& ClojureLowerUtil.stripMeta(items.get(1)) instanceof LispSymbol name) {
				return name.name();
			}
		}
		return null;
	}

	ClojureLowering() {
		this.scopes.add(new HashMap<>()); // locals; globals live in globals
		this.directScopes.add(new HashSet<>());
	}

	/**
	 * The var key of a name in a namespace: {@code ns/name}, a gensym's by its spelling
	 * ({@link #varName}).
	 */
	static String varKey(String ns, String name) {
		return ns + "/" + varName(name);
	}

	/**
	 * The name of the var a name names: a gensym ({@code #:}-spelled, uninterned, so a
	 * local it binds stays apart from every other name) names the var of its spelling,
	 * like the oracle's gensym, an ordinary symbol -- the one a macro body's
	 * {@code intern} or a {@code def} of it makes.
	 */
	static String varName(String name) {
		return name.startsWith("#:") ? name.substring(2) : name;
	}

	/**
	 * The symbol a var lowers to: behind the prefix and qualified by its namespace --
	 * except {@code user}'s, which keep the bare mangled name, so a program without an
	 * {@code ns} lowers as it always did and a Common Lisp file calls its functions as
	 * {@code c%name}.
	 */
	static LispSymbol varSym(String key) {
		return key.startsWith("user/") ? ClojureLowerUtil.idSym(key.substring("user/".length()))
				: ClojureLowerUtil.idSym(key);
	}

	/**
	 * The function cell of a {@code defn} definition: the bare var symbol for its first
	 * definition, a fresh internal name per redefinition. The single-{@code %} suffix
	 * keeps the versions apart from user definitions (a lone {@code %} no mangled
	 * identifier spells) and from the multi-arity helpers (whose suffix is a count or
	 * {@code *}), so a redefined multi-arity {@code defn} never collides with its own
	 * helpers.
	 * @param key the var key
	 * @param n the 1-based definition number
	 * @return the function-cell symbol of that definition
	 */
	static LispSymbol defnSym(String key, int n) {
		return n <= 1 ? varSym(key) : new LispSymbol(varSym(key).name() + "%def" + n);
	}

	/**
	 * The function cell a {@code defn} name currently names: the latest definition's
	 * symbol once the name is redefined, the bare var symbol otherwise (a forward
	 * reference, a single definition, or any non-{@code defn} function, which never
	 * versions). Where redefinitions re-point the callers
	 * ({@link #repointsRedefinitions}), the cell the calls already name, which every
	 * redefinition points at its function.
	 * @param key the var key
	 * @return the current function-cell symbol
	 */
	LispSymbol currentDefnSym(String key) {
		return defnSym(key, (repointsRedefinitions() ? this.pinnedDefnCounts : this.defnCounts).getOrDefault(key, 0));
	}

	/**
	 * Whether a redefinition re-points the function cells the calls lowered before it
	 * name, so it reaches every caller, as the oracle's calls through the var do: an
	 * incremental lowering (a session's buffer, a datum lowered as the program runs) and
	 * an open program the interpreter runs. On the interpreter a call resolves the cell's
	 * function when it runs, so a call costs what it did; a JVM class that lowers as it
	 * runs ({@link #carriesRuntimes}) calls each function a redefinition may re-point
	 * through the cell its class keeps for it ({@link #define}'s {@code notinline}
	 * declaration).
	 * @return {@code true} where a redefinition re-points its callers
	 */
	boolean repointsRedefinitions() {
		return this.incremental || this.late != null;
	}

	/**
	 * Whether any other replacement of a var's root reaches the function cell its callers
	 * name too ({@link ClojureRoots}), rather than a value cell a definition has to
	 * choose ({@link #redefinable}): a lowering for the interpreter alone that
	 * {@link #repointsRedefinitions} -- an open program it runs, what that lowers as it
	 * runs, a session. A closed program is every target's, and a compiled class calls its
	 * functions as linked.
	 * @return {@code true} where a store of a root re-points its callers
	 */
	boolean repointsRoots() {
		return this.late != null || this.incremental && !this.carriesRuntimes;
	}

	/**
	 * One definition of a {@code defn}-like var (a {@code defn}, a {@code deftest}).
	 *
	 * @param number the 1-based definition number
	 * @param fn the function cell it defines its function under: the bare var symbol for
	 * the first, a fresh one per redefinition ({@link #defnSym}), so the replaced
	 * function is still bound while the definition validates and notifies
	 * @param declared what goes ahead of the definition: where a compiled class lowers as
	 * it runs ({@link #carriesRuntimes}), the {@code notinline} declaration of a function
	 * a later redefinition may re-point, whose calls by name the class then routes
	 * through the function's cell
	 * @param repoints what points the cells earlier calls name at the new function, once
	 * it is defined: none unless the lowering re-points redefinitions
	 */
	record Definition(int number, LispSymbol fn, List<LispVal> declared, List<LispVal> repoints) {
	}

	/**
	 * The next definition of a {@code defn}-like var.
	 * @param key the var key
	 * @return the definition
	 */
	Definition define(String key) {
		int number = this.defnCounts.merge(key, 1, Integer::sum);
		LispSymbol fn = defnSym(key, number);
		boolean pinning = !repointsRedefinitions();
		if (pinning) {
			this.pinnedDefnCounts.put(key, number);
		}
		// the functions a redefinition re-points (repointed): every version a pinning
		// pass defines, and a re-pointing lowering's first definition of a name
		List<LispVal> declared = List.of();
		if (this.carriesRuntimes && (pinning || number == 1)) {
			declared = List.of(ClojureLowerUtil.list(ClojureLowerUtil.sym("declaim"),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("notinline"), fn)));
		}
		List<LispVal> repoints = List.of();
		if (!pinning && number > 1) {
			repoints = repointed(key, ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), fn));
		}
		return new Definition(number, fn, declared, repoints);
	}

	/**
	 * The stores pointing every function cell a call of the var may name -- the bare var
	 * symbol and each version a pinning pass lowered calls of -- at a function, for a
	 * lowering that re-points redefinitions: {@code (setf (symbol-function 'cell) fn)},
	 * where a compiled class lowers as it runs the store of the cell its class keeps
	 * ({@code rontolisp::%run-time-redefine}).
	 * @param key the var key
	 * @param function the lowered function
	 * @return the stores
	 */
	List<LispVal> repointed(String key, LispVal function) {
		List<LispVal> stores = new ArrayList<>();
		int pinned = Math.max(1, this.pinnedDefnCounts.getOrDefault(key, 0));
		for (int version = 1; version <= pinned; version++) {
			LispVal cell = ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), defnSym(key, version));
			stores.add(this.carriesRuntimes
					? ClojureLowerUtil.list(new LispSymbol(LispNames.RUN_TIME_REDEFINE_QUALIFIED), cell, function)
					: ClojureLowerUtil.list(ClojureLowerUtil.sym("setf"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("symbol-function"), cell), function));
		}
		return stores;
	}

	/** The current namespace's state, made on first use. */
	ClojureNsState ns() {
		return this.namespaces.computeIfAbsent(this.currentNs, n -> new ClojureNsState());
	}

	/**
	 * A definition of the name in the current namespace: interned there (private or not),
	 * replacing a refer of the same name -- the oracle warns and replaces.
	 * @param name the plain name
	 * @param isPrivate whether the definition is private
	 * @return its var key
	 */
	String intern(String name, boolean isPrivate) {
		String key = internName(name, isPrivate);
		this.multimethods.remove(key);
		this.freshVarMakers.remove(key);
		this.settableFunctions.remove(key);
		return key;
	}

	/**
	 * A {@code def}'s name interned as a var before its value lowers, like the oracle's
	 * {@code def} interning ahead of compiling the init: what the pre-scan
	 * ({@link #declareOne}) does for a top-level one, for a name nothing binds yet -- no
	 * var, no refer, no core var (a core name keeps its meaning above the definition).
	 * @param name the plain name
	 * @param isPrivate whether the definition is private
	 */
	void preInternDef(String name, boolean isPrivate) {
		if (this.globals.containsKey(varKey(this.currentNs, name)) || ns().refers.containsKey(name)
				|| ClojureCoreNames.contains(name)) {
			return;
		}
		this.globals.put(internName(name, isPrivate), Kind.VARIABLE);
	}

	/** {@link #intern} without ending a multimethod: the pre-scan defines nothing. */
	private String internName(String name, boolean isPrivate) {
		aboutToIntern(name);
		ClojureNsState here = ns();
		here.interns.put(varName(name), isPrivate);
		here.refers.remove(varName(name));
		return varKey(this.currentNs, name);
	}

	/**
	 * A {@code declare} of the name in the current namespace: interned like a definition,
	 * but never changing what a real definition already said about it.
	 * @param name the plain name
	 * @param isPrivate whether the declaration is private
	 * @return its var key
	 */
	String internDeclared(String name, boolean isPrivate) {
		aboutToIntern(name);
		ClojureNsState here = ns();
		here.interns.putIfAbsent(varName(name), isPrivate);
		here.refers.remove(varName(name));
		return varKey(this.currentNs, name);
	}

	/** Registers a record or deftype of the current namespace. */
	void declareType(String name, TypeDef type) {
		aboutToIntern(name);
		this.types.put(varKey(this.currentNs, name), type);
	}

	/** A name of the current namespace is about to be a definition's. */
	private void aboutToIntern(String name) {
		noteShadowedCell(varKey(this.currentNs, name));
		if (this.late != null) {
			this.late.changing(this.currentNs, varName(name));
		}
	}

	/** Whether a namespace's var is private. */
	boolean isPrivateVar(String ns, String name) {
		ClojureNsState state = this.namespaces.get(ns);
		return state != null && Boolean.TRUE.equals(state.interns.get(name));
	}

	/**
	 * Where the namespace part of a qualified name ends: the one {@code /} between a
	 * non-empty namespace and a non-empty name, or -1 for an unqualified name.
	 */
	static int qualifierSlash(String name) {
		int slash = name.indexOf('/');
		if (slash <= 0 || slash == name.length() - 1 || name.indexOf('/', slash + 1) >= 0) {
			return -1;
		}
		return slash;
	}

	/**
	 * The project namespace the head of a qualified name names: an alias of the current
	 * namespace, the current namespace itself, or any namespace an {@code ns} or
	 * {@code in-ns} created, by its full name -- or null (a known library, a class, or
	 * nothing).
	 */
	@Nullable String projectNamespaceOf(String head) {
		String aliased = ns().aliases.get(head);
		if (aliased != null) {
			return ClojureNamespaceLowering.isKnownNamespace(aliased) || aliased.equals(ClojureCoreNames.NAMESPACE)
					? null : aliased;
		}
		if ((head.equals(this.currentNs) || this.createdNamespaces.contains(head))
				&& !ClojureNamespaceLowering.isKnownNamespace(head)) {
			return head;
		}
		if ((ClojureBuiltinNamespaces.isStartup(head) || this.repl && ClojureBuiltinNamespaces.isReplRequire(head)
				&& ClojureBuiltinNamespaces.isShipped(head)) && this.topLevelDepth > 0
				&& !this.loadingNamespaces.contains(head)) {
			// the oracle loaded it before the program (or its REPL before the first
			// input): its first qualified name loads it here, ahead of the datum naming
			// it
			ClojureNamespaceLowering.preload(this, head);
			return this.createdNamespaces.contains(head) ? head : null;
		}
		return null;
	}

	/**
	 * The var key a name names as a global var of a project namespace, with no regard to
	 * locals or privacy: unqualified, an intern of the current namespace, else a refer to
	 * a project var; qualified, the var of the namespace its head names -- either one a
	 * macro body interned ({@link #macroTimeInterns}). Null when it names none (a known
	 * library's var, a builtin, interop, or nothing). The form at hand names the var from
	 * here on, so a body waiting for that lowers now ({@link ClojureLateBodies#named}).
	 */
	@Nullable String lookupVar(String name) {
		String key = varNamed(name);
		if (key != null && this.late != null) {
			this.late.named(key);
		}
		return key;
	}

	/** {@link #lookupVar} for a caller that only asks: no form names the var by it. */
	@Nullable String varNamed(String name) {
		int slash = qualifierSlash(name);
		if (slash < 0) {
			String own = varKey(this.currentNs, name);
			if (this.globals.containsKey(own)) {
				return pendingCoreMacro(own, name) ? null : own;
			}
			VarRef referred = ns().refers.get(varName(name));
			if (referred != null && !ClojureNamespaceLowering.isKnownNamespace(referred.ns())) {
				loadReplRefer(name, referred);
				loadPartOf(referred.ns(), referred.var());
				String key = varKey(referred.ns(), referred.var());
				return this.globals.containsKey(key) && !pendingCoreMacro(key, name) ? key : null;
			}
			return referred == null && declaresMacroTimeIntern(own) ? own : null;
		}
		String target = projectNamespaceOf(name.substring(0, slash));
		if (target == null) {
			return null;
		}
		loadPartOf(target, name.substring(slash + 1));
		String key = varKey(target, name.substring(slash + 1));
		return this.globals.containsKey(key) || declaresMacroTimeIntern(key) ? key : null;
	}

	/**
	 * Whether the var is one a macro body interned ({@link #macroTimeInterns}) and the
	 * program defines nowhere: then declared here, where a name first reaches it -- like
	 * the var an AOT-compiled program's code interns, which holds no root when the
	 * program starts, the value the body put there staying at compile time (the oracle
	 * compiling and running in one process keeps it; specter's inline caches take the
	 * unbound root for a cache to fill). The macro-time image's global of the var holds
	 * that value.
	 * @param key the var key
	 * @return whether the var is declared
	 */
	private boolean declaresMacroTimeIntern(String key) {
		if (!this.macroTimeInterns.contains(key)) {
			return false;
		}
		int slash = key.indexOf('/');
		this.namespaces.computeIfAbsent(key.substring(0, slash), n -> new ClojureNsState()).interns
			.putIfAbsent(key.substring(slash + 1), false);
		this.globals.put(key, Kind.DECLARED);
		if (this.macroEvaluator != null) {
			// the macro-time image runs the program's code over the var's global too
			// (a helper a macro body calls, a body using the macro): it holds the
			// root the body put there, as the oracle's var does while it compiles --
			// ahead of the unbound root, which then leaves the bound global alone
			LispSymbol var = varSym(key);
			this.macroEvaluator.define(ClojureLowerUtil.list(ClojureLowerUtil.sym("unless"),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("boundp"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), var)),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), var,
							ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-VAR-GET"),
									ClojureLowerUtil.list(ClojureLowerUtil.sym("gethash"), LispString.literal(key),
											new LispSymbol("RONTOLISP::%CLOJURE-VAR-TABLE"))))));
		}
		startsUnbound(key);
		return true;
	}

	/**
	 * The var's value cell holds the unbound root when the program starts
	 * ({@link ClojureVarLowering#unboundRoot}): a file's from its start, a session's
	 * buffer from a store ahead of the datum reading it.
	 * @param key the var key
	 */
	void startsUnbound(String key) {
		LispVal root = ClojureVarLowering.unboundRoot(this, key);
		if (root != null) {
			this.hoisted.add(root);
		}
	}

	/**
	 * Whether a name names a var of a built-in namespace's part
	 * ({@link ClojureBuiltinNamespaces#partOf}) as {@link #lookupVar} resolves one,
	 * without loading the part: a call the lowering answers itself needs no definition of
	 * the var, so the part's code stays out of the program.
	 * @param name the name as written
	 * @param ns the part's namespace
	 * @param var the var
	 * @return whether the name names that var
	 */
	boolean namesPartVar(String name, String ns, String var) {
		if (isLocal(name)) {
			return false;
		}
		int slash = qualifierSlash(name);
		boolean names;
		if (slash < 0) {
			VarRef referred = ns().refers.get(name);
			names = !this.globals.containsKey(varKey(this.currentNs, name)) && referred != null
					&& referred.ns().equals(ns) && referred.var().equals(var);
		}
		else {
			// a startup namespace's first qualified name loads it here, as a lookup does
			names = name.substring(slash + 1).equals(var) && ns.equals(projectNamespaceOf(name.substring(0, slash)));
		}
		return names && this.builtinNamespaces.contains(ns);
	}

	/**
	 * Refers into {@code user} what the oracle's REPL refers before the first input
	 * ({@code clojure.main/repl-requires}), loading nothing: a namespace loads where a
	 * name first reaches one of its refers ({@link #loadReplRefer}).
	 */
	void referReplRequires() {
		ClojureNsState user = this.namespaces.computeIfAbsent("user", n -> new ClojureNsState());
		for (Map.Entry<String, List<String>> lib : ClojureBuiltinNamespaces.replRequires().entrySet()) {
			for (String var : lib.getValue()) {
				user.refers.putIfAbsent(var, new VarRef(lib.getKey(), var));
			}
		}
	}

	/**
	 * Loads a namespace the oracle loads before the program where a form first reaches
	 * it: its forms go ahead of the top-level datum at hand, or -- where the interpreter
	 * keeps the lowering for the program's run -- of the whole program, since a datum
	 * lowered as the program runs counts on them whether the form that loaded them ran
	 * yet or not.
	 * @param ns the namespace
	 * @param load loads it, its forms {@link #hoisted}
	 */
	void loadAhead(String ns, Runnable load) {
		if (this.late == null || this.incremental) {
			load.run();
			return;
		}
		List<LispVal> outer = this.hoisted;
		this.hoisted = new ArrayList<>();
		try {
			load.run();
			this.aheadNamespaces.add(ns);
		}
		finally {
			this.ahead.addAll(this.hoisted);
			this.hoisted = outer;
		}
	}

	/**
	 * Puts among the program's forms what does not stay with the datum that reached it:
	 * the namespaces ahead of the program ({@link #loadAhead}) and the bodies lowered
	 * late ({@link ClojureLateBodies#settle}).
	 */
	private void settle() {
		if (this.late != null) {
			this.forms.addAll(1, this.ahead);
			this.ahead.clear();
			this.late.settle(this.forms);
		}
	}

	/**
	 * Loads the namespace of a session's REPL refer ({@link #referReplRequires}) where a
	 * top-level datum first names it, like a namespace the oracle loads before the
	 * program; refuses a refer the namespace leaves out, or of a namespace not shipped,
	 * by name. Nothing for a local of the name, or outside a session.
	 * @param name the unqualified name
	 * @param referred the var it refers
	 */
	private void loadReplRefer(String name, VarRef referred) {
		String ns = referred.ns();
		if (!this.repl || this.topLevelDepth == 0 || !ClojureBuiltinNamespaces.isReplRequire(ns) || isLocal(name)) {
			return;
		}
		String why = ClojureBuiltinNamespaces.replRefusal(ns, referred.var());
		if (why != null) {
			throw new LispReadException(why);
		}
		if (!this.loadedNamespaces.contains(ns) && !this.loadingNamespaces.contains(ns)) {
			ClojureNamespaceLowering.preload(this, ns);
		}
	}

	/**
	 * Loads the shipped namespace defining a {@code clojure.lang} class
	 * ({@link ClojureLangClasses}) where a top-level datum first names the class, dotted
	 * or imported: its definitions ahead of the datum, like a namespace the oracle loads
	 * before the program ({@link #projectNamespaceOf}). Nothing for any other spelling,
	 * or once the namespace is loaded or loading.
	 * @param spelling the class as written
	 */
	void loadLangClass(String spelling) {
		if (ClojureLangClasses.isLangClass(ClojureNamespaceLowering.resolveClass(this, spelling))) {
			loadLangNamespace();
		}
	}

	/**
	 * Loads the shipped namespace of the {@code clojure.lang} classes and statics this
	 * front end defines as Clojure source ({@link ClojureLangClasses}) where a top-level
	 * datum first reaches one. Nothing once it is loaded or loading.
	 */
	void loadLangNamespace() {
		String ns = ClojureLangClasses.NAMESPACE;
		if (this.topLevelDepth > 0 && !this.loadedNamespaces.contains(ns) && !this.loadingNamespaces.contains(ns)) {
			ClojureNamespaceLowering.preload(this, ns);
		}
	}

	/**
	 * Loads the part of a built-in namespace defining the var
	 * ({@link ClojureBuiltinNamespaces#partOf}) where a top-level datum first names it:
	 * its definitions ahead of the datum, its statements (if any) run there once, like a
	 * namespace the oracle loads before the program ({@link #projectNamespaceOf}). The
	 * part lowers inside the namespace, its aliases and its private vars in reach, as
	 * {@code load} would read it. Nothing when the var is defined already, or the
	 * namespace came from a project file.
	 * @param ns the namespace
	 * @param var the var name
	 */
	void loadPartOf(String ns, String var) {
		if (this.topLevelDepth == 0 || !this.builtinNamespaces.contains(ns)
				|| this.globals.containsKey(varKey(ns, var))) {
			return;
		}
		ClojureBuiltinNamespaces.Part part = ClojureBuiltinNamespaces.partOf(ns, var);
		if (part == null) {
			return;
		}
		String unit = "part:" + ns + ":" + part.resource();
		if (this.loadedNamespaces.contains(unit) || this.loadingNamespaces.contains(unit)) {
			return;
		}
		Runnable load = () -> {
			String outerNs = this.currentNs;
			this.currentNs = ns;
			try {
				loadFile(unit, new ClojureSourcePath.Found(part.resource(), part.resource(),
						ClojureBuiltinNamespaces.partSource(part), true));
			}
			finally {
				this.currentNs = outerNs;
			}
			emitNamespaceInit(unit);
			LispVal init = requireCall(unit, LoadMode.GUARDED);
			if (init != null) {
				this.hoisted.add(init);
			}
		};
		if (this.aheadNamespaces.contains(ns)) {
			loadAhead(unit, load);
		}
		else {
			load.run();
		}
	}

	/**
	 * Marks the program as one that reads an {@code http:} or {@code https:} URL
	 * ({@link #readsHttpUrls}) where a read opens a form spelling one: a string literal
	 * spelling such a URL inside it ({@link ClojureIoLowering#spellsHttpUrl}), the first
	 * argument of {@code slurp}, of {@code clojure.java.io}'s {@code reader} and
	 * {@code input-stream} ({@link ClojureIoLowering#readCall}) or the receiver of
	 * {@code .openStream}.
	 * @param opened the form the read opens, as read
	 */
	void readsUrlOf(LispVal opened) {
		if (!this.readsHttpUrls && ClojureIoLowering.spellsHttpUrl(opened)) {
			this.readsHttpUrls = true;
		}
	}

	/**
	 * Whether an unqualified name's var is a macro of a {@code clojure.core} name that
	 * the pre-scan registered but the lowering has not defined yet: invisible until its
	 * definition, so a form above it keeps the core meaning, like the oracle's
	 * form-by-form compile (where the macro's var does not exist yet).
	 */
	boolean pendingCoreMacro(String key, String name) {
		return this.globals.get(key) == Kind.MACRO && !this.macros.containsKey(key) && ClojureCoreNames.contains(name);
	}

	/**
	 * Whether an unqualified name resolves to a {@link #pendingCoreMacro}: the core var
	 * here, a program macro below -- so a syntax-quote spells it
	 * {@code clojure.core/name}, like the oracle's read-time resolution, and its
	 * expansion keeps the core meaning after the macro is defined.
	 */
	boolean shadowedCoreName(String name) {
		if (qualifierSlash(name) >= 0) {
			return false;
		}
		String own = varKey(this.currentNs, name);
		if (this.globals.containsKey(own)) {
			return pendingCoreMacro(own, name);
		}
		VarRef referred = ns().refers.get(name);
		return referred != null && pendingCoreMacro(varKey(referred.ns(), referred.var()), name);
	}

	/**
	 * {@link #lookupVar}, refusing a qualified reference to another namespace's private
	 * var like the oracle's compiler ({@code var: #'ns/name is not public}).
	 */
	@Nullable String resolveVar(String name) {
		String key = lookupVar(name);
		if (key != null && qualifierSlash(name) > 0) {
			int slash = key.indexOf('/');
			String target = key.substring(0, slash);
			if (!target.equals(this.currentNs) && isPrivateVar(target, key.substring(slash + 1))) {
				throw new LispReadException("var: #'" + key + " is not public");
			}
		}
		return key;
	}

	/**
	 * The record or deftype a class spelling names, by var key: the current namespace's
	 * own, an imported or dotted class name matching one's host class name (a
	 * {@code clojure.lang} class of the shipped namespace loaded first,
	 * {@link #loadLangClass}), or -- the flat lowering's leniency, kept -- the only one
	 * of that simple name anywhere outside the internal namespaces. Null when it names
	 * none.
	 */
	@Nullable String typeKeyOf(String name) {
		if (name.indexOf('/') >= 0) {
			return null;
		}
		// a clojure.lang class of the shipped namespace is its deftype once loaded
		loadLangClass(name);
		String own = varKey(this.currentNs, name);
		if (this.types.containsKey(own)) {
			return own;
		}
		String fqn = name.indexOf('.') >= 0 ? name : ns().classNames.get(name);
		if (fqn != null) {
			for (Map.Entry<String, TypeDef> type : this.types.entrySet()) {
				if (type.getValue().className().equals(fqn)) {
					return type.getKey();
				}
			}
			// a host class: dotted, or a name the namespace imports, which no other
			// namespace's type of the simple name captures (rewrite-clj's
			// java.io.PushbackReader beside tools.reader's deftype)
			return null;
		}
		String only = null;
		for (Map.Entry<String, TypeDef> type : this.types.entrySet()) {
			// an internal namespace's deftype (the portable LinkedList) is no program's
			// class: only its own namespace names it
			String typeNs = type.getKey().substring(0, type.getKey().lastIndexOf('/'));
			if (type.getValue().simpleName().equals(name) && !ClojureBuiltinNamespaces.isInternal(typeNs)
					&& !ClojurePortableClasses.isReadingNamespace(typeNs)) {
				if (only != null) {
					return null;
				}
				only = type.getKey();
			}
		}
		return only;
	}

	/** The record or deftype a class spelling names ({@link #typeKeyOf}), or null. */
	@Nullable TypeDef typeDefOf(String name) {
		String key = typeKeyOf(name);
		return key == null ? null : this.types.get(key);
	}

	/** Whether a local binding (a parameter, a {@code let} name, ...) holds the name. */
	boolean isLocal(String name) {
		for (Map<String, Kind> scope : this.scopes) {
			if (scope.containsKey(name)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the name is a {@code with-local-vars} cell in a lexically enclosing scope:
	 * the cell object the local holds, which a {@code bound-fn*} captures and a
	 * {@code var} of the name reads.
	 */
	boolean isLocalVar(String name) {
		for (Set<String> scope : this.localVarScopes) {
			if (scope.contains(name)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the name reads a {@code with-local-vars} cell where the lowering stands:
	 * its innermost binding is the form's own, not a local of the same name inside it.
	 */
	boolean isOwnLocalVar(String name) {
		for (int i = this.scopes.size() - 1; i >= 0; i--) {
			Map<String, Kind> scope = this.scopes.get(i);
			if (scope.containsKey(name)) {
				return this.localVarScopeMaps.contains(scope);
			}
		}
		return false;
	}

	/**
	 * The names of every local in reach where the lowering stands: what a macro call's
	 * {@code &env} holds.
	 * @return the names
	 */
	Set<String> visibleLocals() {
		Set<String> names = new HashSet<>();
		for (Map<String, Kind> scope : this.scopes) {
			names.addAll(scope.keySet());
		}
		return names;
	}

	/**
	 * Whether a local binding is in reach where the lowering stands: a metadata write
	 * with one in reach reads a value only the program has, so it is not run in the
	 * macro-time image.
	 * @return whether some local is visible
	 */
	boolean inLocalScope() {
		for (Map<String, Kind> scope : this.scopes) {
			if (!scope.isEmpty()) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Records a var-metadata write over a literal var, to run in the macro-time image
	 * once the top-level datum has lowered
	 * ({@link ClojureMacroLowering#applyMacroFlagWrites}): what makes a var a macro below
	 * the form.
	 * @param name the name the var form spells, or null for any other reference
	 * @param write the lowered write
	 * @param var the lowered var form
	 */
	void noteMacroFlagWrite(@Nullable String name, LispVal write, LispVal var) {
		if (name == null || this.macroEvaluator == null || inLocalScope()) {
			return;
		}
		String key = lookupVar(name);
		if (key != null) {
			this.macroFlagWrites.add(new MacroFlagWrite(key, write, var));
		}
	}

	/**
	 * The symbol a name reads as: a local's own mangled name, else the var it resolves to
	 * -- a redefined {@code defn}'s current definition (see {@link #currentDefnSym}), so
	 * the call sites below each definition call the newest and a value position captures
	 * the definition current at that point -- else the name mangled as written.
	 */
	LispSymbol symOf(String name) {
		if (isLocal(name)) {
			return localSym(name);
		}
		String key = resolveVar(name);
		if (key != null && this.globals.get(key) == Kind.FUNCTION && this.defnCounts.getOrDefault(key, 0) > 1) {
			return currentDefnSym(key);
		}
		return key != null ? cellSym(key) : ClojureLowerUtil.idSym(name);
	}

	/**
	 * {@link #varSym} where a form in reach of locals names the var.
	 * @param key the var key
	 * @return the symbol
	 */
	LispSymbol cellSym(String key) {
		noteShadowedCell(key);
		return varSym(key);
	}

	/** Notes the var where a local has its symbol ({@link #shadowedCells}). */
	private void noteShadowedCell(String key) {
		if (!this.incremental && key.startsWith("user/")) {
			String name = key.substring("user/".length());
			if (!this.shadowedSpecials.contains(name) && isLocal(name)) {
				this.shadowedCells.add(name);
			}
		}
	}

	/**
	 * The symbol a local of this name binds and reads: its own mangled name, or the name
	 * behind a lone-{@code %} suffix no identifier spells when that name is a special
	 * variable's or a var's the program names in the local's scope
	 * ({@link #shadowedSpecials}), so the local binds lexically and the var stays in
	 * reach. What cannot lower again renames every local but a gensym, which no var's
	 * symbol is ({@link #varName}). Every binding site of a local (parameters,
	 * {@code let}, {@code loop}, destructuring, {@code letfn}, ...) and {@link #symOf} go
	 * through here.
	 * @param name the local's plain name
	 * @return the symbol
	 */
	LispSymbol localSym(String name) {
		if (this.incremental ? !name.startsWith("#:") : this.shadowedSpecials.contains(name)) {
			return new LispSymbol(mangle(name) + "%local");
		}
		return ClojureLowerUtil.idSym(name);
	}

	/**
	 * Whether a variable name holds a real function: the innermost binding decides, like
	 * {@link #known}.
	 */
	boolean isDirectVar(String name) {
		for (int i = this.scopes.size() - 1; i >= 0; i--) {
			if (this.scopes.get(i).containsKey(name)) {
				return this.directScopes.get(i).contains(name);
			}
		}
		// a store of the root may leave a map there where none has to be known ahead
		String key = repointsRoots() ? null : resolveVar(name);
		return key != null && this.globalDirectFuns.contains(key);
	}

	/** Marks the name direct in the innermost scope. */
	void markDirect(String name) {
		this.directScopes.get(this.directScopes.size() - 1).add(name);
	}

	/**
	 * A lowered form that changes what a multimethod or a protocol answers -- a method or
	 * a preference stored or removed, a protocol extended -- noted as a definition of the
	 * datum it stands in, whatever stands around it: a wrapper, or the program macro that
	 * expanded to it ({@link ClojureMacroLowering#handOver}).
	 * @param form the lowered form
	 * @return the form
	 */
	LispVal defining(LispVal form) {
		if (form instanceof LispCons) {
			this.definingForms.add(form);
		}
		return form;
	}

	/** Whether the lowered form is one {@link #defining} noted. */
	boolean isDefining(LispVal form) {
		return this.definingForms.contains(form);
	}

	/**
	 * One top-level datum lowered, behind the forms of every namespace its lowering
	 * loaded: a {@code require} anywhere in it loads the namespace before the datum runs.
	 */
	List<LispVal> topLevels(LispVal form) {
		return topLevels(form, false);
	}

	/**
	 * One top-level datum lowered, with the definitions a REPL echoes answering their
	 * var.
	 * @param form the datum
	 * @param echoVars whether a top-level definition answers the var it defined, like the
	 * oracle's REPL; a file's definition shows nothing
	 * @return its forms, the hoisted definitions first
	 */
	List<LispVal> topLevels(LispVal form, boolean echoVars) {
		TopLevel lowered = topLevel(form, echoVars);
		if (lowered.hoisted().isEmpty()) {
			return lowered.own();
		}
		List<LispVal> all = new ArrayList<>(lowered.hoisted());
		all.addAll(lowered.own());
		return all;
	}

	/**
	 * One top-level datum lowered.
	 *
	 * @param hoisted the definitions going ahead of it: the namespaces its lowering
	 * loaded, the functions it named first, the rows its values store
	 * @param own its own forms
	 */
	private record TopLevel(List<LispVal> hoisted, List<LispVal> own) {
	}

	private TopLevel topLevel(LispVal form, boolean echoVars) {
		List<LispVal> outer = this.hoisted;
		boolean outerEcho = this.nestedDefAnswersVar;
		List<MacroFlagWrite> outerWrites = this.macroFlagWrites;
		this.hoisted = new ArrayList<>();
		this.nestedDefAnswersVar = echoVars;
		this.macroFlagWrites = new ArrayList<>();
		try {
			List<LispVal> own = echoVars ? echoingTopLevelsOf(form) : topLevelsOf(form);
			ClojureMacroLowering.handOver(this, form, own);
			// the datum's var-metadata writes run in the macro-time image now, so a
			// flag they set or clear decides how the datums below it lower
			List<LispVal> flagForms = ClojureMacroLowering.applyMacroFlagWrites(this);
			if (!flagForms.isEmpty()) {
				own = new ArrayList<>(own);
				own.addAll(flagForms);
			}
			return new TopLevel(this.hoisted, own);
		}
		catch (RuntimeException | StackOverflowError ex) {
			// what it loaded is the lowering's from here on, so it is owed to the forms
			// around the datum
			outer.addAll(this.hoisted);
			throw ex;
		}
		finally {
			this.hoisted = outer;
			this.nestedDefAnswersVar = outerEcho;
			this.macroFlagWrites = outerWrites;
		}
	}

	/**
	 * Where a top-level datum of a loaded file stands: what its lowering reads beside the
	 * definitions above it.
	 *
	 * @param unit the file's namespace or {@code load} unit
	 * @param datum the datum
	 * @param reader its reader, which knows its positions
	 * @param ns the namespace it stands in
	 * @param file the file, as {@code *file*} names it
	 * @param sourcePath the file, as {@code *source-path*} names it
	 * @param uncheckedMath {@code *unchecked-math*}, or null where only the run knows it
	 * @param assertEnabled {@code *assert*}
	 * @param readEvalEnabled {@code *read-eval*}
	 * @param clojureScript whether the file is a ClojureScript port
	 */
	record Place(String unit, LispVal datum, @Nullable ClojureReader reader, String ns, String file, String sourcePath,
			@Nullable Boolean uncheckedMath, boolean assertEnabled, boolean readEvalEnabled, boolean clojureScript) {
	}

	/** Where the top-level datum at hand stands. */
	Place place(String unit, LispVal datum) {
		return new Place(unit, datum, this.reader, this.currentNs, this.loadingFile, this.loadingSourcePath,
				this.uncheckedMath, this.assertEnabled, this.readEvalEnabled, this.clojureScript);
	}

	/**
	 * Lowers a part of a top-level datum of a loaded file somewhere else -- in the middle
	 * of another form, after the file, as the program runs -- as it lowers where it
	 * stands: nothing of the form at hand reaches it, and it leaves nothing behind but
	 * what it defines.
	 * @param place where the datum stands
	 * @param build the part's lowering
	 * @return its forms, what it hoisted first
	 */
	List<LispVal> lowerAt(Place place, Supplier<List<LispVal>> build) {
		@Nullable ClojureReader outerReader = this.reader;
		String outerNs = this.currentNs;
		String outerFile = this.loadingFile;
		String outerSourcePath = this.loadingSourcePath;
		@Nullable Boolean outerUnchecked = this.uncheckedMath;
		boolean outerAssert = this.assertEnabled;
		boolean outerReadEval = this.readEvalEnabled;
		boolean outerScript = this.clojureScript;
		LispVal outerDatum = this.topDatum;
		boolean outerDefers = this.defersMissingLibraries;
		boolean outerEcho = this.nestedDefAnswersVar;
		int outerMacroDepth = this.macroDepth;
		int outerBodyDepth = this.macroBodyDepth;
		@Nullable String outerTestLocation = this.testLocation;
		@Nullable String outerCast = this.receiverCast;
		@Nullable LispVal outerDefForm = this.defValueForm;
		@Nullable String outerDefKey = this.defValueKey;
		List<MacroFlagWrite> outerWrites = this.macroFlagWrites;
		List<LispVal> outerHoisted = this.hoisted;
		List<String> outerFnNames = List.copyOf(this.fnNames);
		List<Set<String>> outerLocalVars = List.copyOf(this.localVarScopes);
		Set<String> outerFreshVars = Set.copyOf(this.freshVarLocals);
		Map<String, LispVal> outerFields = new LinkedHashMap<>(this.mutableFieldPlaces);
		Cursor outerCursor = cleanCursor();
		this.reader = place.reader();
		this.currentNs = place.ns();
		this.loadingFile = place.file();
		this.loadingSourcePath = place.sourcePath();
		this.uncheckedMath = place.uncheckedMath();
		this.assertEnabled = place.assertEnabled();
		this.readEvalEnabled = place.readEvalEnabled();
		this.clojureScript = place.clojureScript();
		this.topDatum = place.datum();
		this.defersMissingLibraries = false;
		this.nestedDefAnswersVar = false;
		this.macroDepth = 0;
		this.macroBodyDepth = 0;
		this.testLocation = null;
		this.receiverCast = null;
		this.defValueForm = null;
		this.defValueKey = null;
		this.macroFlagWrites = new ArrayList<>();
		this.hoisted = new ArrayList<>();
		this.fnNames.clear();
		this.localVarScopes.clear();
		this.freshVarLocals.clear();
		this.mutableFieldPlaces.clear();
		this.loadingNamespaces.push(place.unit());
		this.topLevelDepth++;
		try {
			List<LispVal> own = build.get();
			List<LispVal> all = new ArrayList<>(this.hoisted);
			all.addAll(own);
			return all;
		}
		catch (RuntimeException | StackOverflowError ex) {
			outerHoisted.addAll(this.hoisted);
			throw ex;
		}
		finally {
			this.topLevelDepth--;
			this.loadingNamespaces.pop();
			restoreCursor(outerCursor);
			this.mutableFieldPlaces.clear();
			this.mutableFieldPlaces.putAll(outerFields);
			this.freshVarLocals.clear();
			this.freshVarLocals.addAll(outerFreshVars);
			this.localVarScopes.clear();
			this.localVarScopes.addAll(outerLocalVars);
			this.fnNames.clear();
			this.fnNames.addAll(outerFnNames);
			this.hoisted = outerHoisted;
			this.macroFlagWrites = outerWrites;
			this.defValueKey = outerDefKey;
			this.defValueForm = outerDefForm;
			this.receiverCast = outerCast;
			this.testLocation = outerTestLocation;
			this.macroBodyDepth = outerBodyDepth;
			this.macroDepth = outerMacroDepth;
			this.nestedDefAnswersVar = outerEcho;
			this.defersMissingLibraries = outerDefers;
			this.topDatum = outerDatum;
			this.clojureScript = outerScript;
			this.readEvalEnabled = outerReadEval;
			this.assertEnabled = outerAssert;
			this.uncheckedMath = outerUnchecked;
			this.loadingSourcePath = outerSourcePath;
			this.loadingFile = outerFile;
			this.currentNs = outerNs;
			this.reader = outerReader;
		}
	}

	/**
	 * Lowers a project namespace's file in place, both passes: the definitions ahead of
	 * the top-level datum whose {@code require} loaded them ({@link #hoisted}), the
	 * statements into the namespace's init ({@link #namespaceInits}), which the require
	 * site runs behind the loaded flag. The file starts in the requiring namespace, like
	 * the oracle's {@code load} (its own {@code ns} form switches), and lowers from a
	 * clean cursor -- no local, recur target or {@code try} of the requiring form reaches
	 * it -- restored afterwards.
	 * @param ns the namespace being loaded
	 * @param found its file
	 */
	void loadFile(String ns, ClojureSourcePath.Found found) {
		if (found.archived()) {
			this.releasedNamespaces.add(ns);
		}
		ClojureReader fileReader = new ClojureReader(found.text(), found.path());
		List<LispVal> datums = fileReader.readAll();
		@Nullable ClojureReader outerReader = this.reader;
		String outerNs = this.currentNs;
		int outerMacroDepth = this.macroDepth;
		@Nullable String outerTestLocation = this.testLocation;
		boolean outerEcho = this.nestedDefAnswersVar;
		String outerFile = this.loadingFile;
		String outerSourcePath = this.loadingSourcePath;
		// the file starts with its loader's *unchecked-math* and hands it back, like the
		// oracle's load binding it
		Boolean outerUnchecked = this.uncheckedMath;
		boolean outerScript = this.clojureScript;
		ClojureSourcePath.Port port = found.port();
		if (port != null) {
			this.portNamespaces.put(ns, port);
		}
		this.clojureScript = port != null;
		this.unitFiles.put(ns, found.resource());
		this.loadingFile = fileOf(ns);
		this.loadingSourcePath = ClojureSourcePath.lastSegmentOf(this.loadingFile);
		this.nestedDefAnswersVar = false;
		Cursor outerCursor = cleanCursor();
		this.macroDepth = 0;
		this.testLocation = null;
		this.reader = fileReader;
		this.loadingNamespaces.push(ns);
		List<LispVal> loaded = new ArrayList<>();
		List<LispVal> statements = this.namespaceInits.computeIfAbsent(ns, k -> new ArrayList<>());
		try {
			declare(datums);
			Datums pass = new Datums(fileReader, datums);
			for (LispVal datum = pass.next(loaded); datum != null; datum = pass.next(loaded)) {
				for (LispVal member : topLevelMembers(datum)) {
					lowerLoadedDatum(member, loaded, statements);
				}
			}
			this.loadedNamespaces.add(ns);
			if (!ns.startsWith("load:")) {
				this.loadedFiles.add(ns);
			}
		}
		catch (RuntimeException | StackOverflowError ex) {
			// the lowering counts on what lowered above the form that failed: the
			// namespaces the file requires, its own definitions
			this.hoisted.addAll(loaded);
			this.namespaceInits.remove(ns);
			throw ex;
		}
		finally {
			this.loadingNamespaces.pop();
			this.reader = outerReader;
			this.currentNs = outerNs;
			restoreCursor(outerCursor);
			this.macroDepth = outerMacroDepth;
			this.testLocation = outerTestLocation;
			this.nestedDefAnswersVar = outerEcho;
			this.loadingFile = outerFile;
			this.loadingSourcePath = outerSourcePath;
			this.uncheckedMath = outerUnchecked;
			this.clojureScript = outerScript;
		}
		this.hoisted.addAll(loaded);
		joined(loaded);
	}

	/**
	 * One top-level datum of a loaded namespace's file lowered (see {@link #loadFile}): a
	 * {@code def}/{@code defonce} runs when the namespace loads, anything else joins the
	 * init, and the datum's var-metadata writes run in the macro-time image once it
	 * lowered, like {@link #topLevels}.
	 * @param datum the datum
	 * @param loaded where the file's definitions go
	 * @param statements where the namespace's init goes
	 */
	private void lowerLoadedDatum(LispVal datum, List<LispVal> loaded, List<LispVal> statements) {
		if (isInitDef(datum)) {
			// a def/defonce of the namespace runs when the namespace loads
			// (a reload resets a def and keeps a defonce, like the oracle);
			// a dynamic one's declaim and counter ride top-level, where the
			// collectors read them
			int mark = loaded.size();
			// what the value hoists (a reify's rows) lands with the file's
			// definitions, in order -- after the defprotocol whose table the
			// rows store into (camel-snake-kebab's generic-separator)
			List<LispVal> outer = this.hoisted;
			this.hoisted = new ArrayList<>();
			List<LispVal> init;
			List<LispVal> valueHoisted;
			try {
				init = initDefForms(datum, loaded);
			}
			finally {
				valueHoisted = this.hoisted;
				this.hoisted = outer;
			}
			List<LispVal> handed = new ArrayList<>(loaded.subList(mark, loaded.size()));
			handed.addAll(init);
			loaded.addAll(valueHoisted);
			ClojureMacroLowering.handOver(this, datum, handed);
			statements.addAll(init);
			return;
		}
		// like topLevels, but the drained hoisted forms (the namespaces
		// this datum loads) stay top-level while only the datum's own
		// forms join the definitions or the init
		List<LispVal> outer = this.hoisted;
		List<MacroFlagWrite> outerWrites = this.macroFlagWrites;
		this.hoisted = new ArrayList<>();
		this.macroFlagWrites = new ArrayList<>();
		List<LispVal> own;
		try {
			own = topLevelsOf(datum);
			ClojureMacroLowering.handOver(this, datum, own);
			List<LispVal> flagForms = ClojureMacroLowering.applyMacroFlagWrites(this);
			if (!flagForms.isEmpty()) {
				own = new ArrayList<>(own);
				own.addAll(flagForms);
			}
		}
		finally {
			loaded.addAll(this.hoisted);
			this.hoisted = outer;
			this.macroFlagWrites = outerWrites;
		}
		if (isDefinitionalDatum(datum)) {
			// a definition's evaluated var metadata runs with the
			// namespace's statements, where the definition stands
			for (LispVal one : own) {
				(ClojureVarLowering.isMetaStore(one) ? statements : loaded).add(one);
			}
		}
		else {
			statements.addAll(own);
		}
	}

	/**
	 * Where a lowering stands inside the form being lowered: its locals, recur targets,
	 * {@code try} depth, syntax-quotes, dispatch function and proxy methods -- what a
	 * lowering that starts afresh in the middle of another ({@link #loadFile},
	 * {@link #lowerDetached}) must not see, and gives back when it ends.
	 */
	private record Cursor(List<Map<String, Kind>> scopes, List<Set<String>> directScopes,
			List<RecurTarget> recurTargets, List<ProxyMethod> proxyMethods, Map<String, HostClass> hostClasses,
			List<Map<String, LispSymbol>> syntaxGens, Set<String> inliningDispatch, boolean tailPosition, int tryDepth,
			ClojureDispatchLowering.Role dispatchRole, ClojureDispatchLowering.@Nullable Handed handed) {
	}

	/**
	 * Saves the cursor and starts a clean one: one empty scope, nothing else.
	 * @return the saved cursor, for {@link #restoreCursor}
	 */
	private Cursor cleanCursor() {
		Cursor saved = new Cursor(new ArrayList<>(this.scopes), new ArrayList<>(this.directScopes),
				new ArrayList<>(this.recurTargets), new ArrayList<>(this.proxyMethods), new HashMap<>(this.hostClasses),
				new ArrayList<>(this.syntaxGens), new HashSet<>(this.inliningDispatch), this.tailPosition,
				this.tryDepth, this.dispatchRole, this.handed);
		this.scopes.clear();
		this.scopes.add(new HashMap<>());
		this.directScopes.clear();
		this.directScopes.add(new HashSet<>());
		this.recurTargets.clear();
		this.proxyMethods.clear();
		this.hostClasses.clear();
		this.syntaxGens.clear();
		this.inliningDispatch.clear();
		this.tailPosition = false;
		this.tryDepth = 0;
		this.dispatchRole = ClojureDispatchLowering.Role.NONE;
		this.handed = null;
		return saved;
	}

	private void restoreCursor(Cursor saved) {
		this.scopes.clear();
		this.scopes.addAll(saved.scopes());
		this.directScopes.clear();
		this.directScopes.addAll(saved.directScopes());
		this.recurTargets.clear();
		this.recurTargets.addAll(saved.recurTargets());
		this.proxyMethods.clear();
		this.proxyMethods.addAll(saved.proxyMethods());
		this.hostClasses.clear();
		this.hostClasses.putAll(saved.hostClasses());
		this.syntaxGens.clear();
		this.syntaxGens.addAll(saved.syntaxGens());
		this.inliningDispatch.clear();
		this.inliningDispatch.addAll(saved.inliningDispatch());
		this.tailPosition = saved.tailPosition();
		this.tryDepth = saved.tryDepth();
		this.dispatchRole = saved.dispatchRole();
		this.handed = saved.handed();
	}

	/**
	 * One datum lowered as the oracle's {@code eval} compiles it: in the current
	 * namespace, from a clean cursor -- no local, recur target or {@code try} of the form
	 * being lowered reaches it. What it lowers to runs only where it is evaluated (the
	 * macro-time environment); a namespace it loads joins the program as any other load
	 * does (the macro-time environment got its definitions as they lowered), so a later
	 * use in the program finds them.
	 * @param datum the form
	 * @return its lowered form
	 */
	LispVal lowerDetached(LispVal datum) {
		return detached(() -> lower(datum));
	}

	/**
	 * What a lowering builds from a clean cursor, in the current namespace: no local,
	 * recur target or {@code try} of the form being lowered reaches it.
	 * @param build the lowering
	 * @return what it built
	 */
	LispVal detached(Supplier<LispVal> build) {
		Cursor outer = cleanCursor();
		try {
			return build.get();
		}
		finally {
			restoreCursor(outer);
		}
	}

	/**
	 * How one {@code require}/{@code use} call site (or one {@code ns} clause) loads the
	 * namespaces it names: behind the loaded flag, unconditionally ({@code :reload}), or
	 * with every transitive dependency ({@code :reload-all}).
	 */
	enum LoadMode {

		GUARDED, RELOAD, RELOAD_ALL

	}

	/**
	 * The loaded flag of a namespace: a lone {@code %} followed by a letter other than
	 * {@code c} is spelled by no mangled identifier, so it stays apart from user
	 * definitions.
	 * @param ns the namespace
	 * @return the flag symbol
	 */
	static LispSymbol loadedFlagSym(String ns) {
		return new LispSymbol(mangle(ns) + "%loaded");
	}

	/**
	 * The init driver of a namespace: the lambda calling each init chunk in order.
	 * @param ns the namespace
	 * @return the driver symbol
	 */
	static LispSymbol initSym(String ns) {
		return new LispSymbol(mangle(ns) + "%init");
	}

	/**
	 * One init chunk of a namespace.
	 * @param ns the namespace
	 * @param chunk the 1-based chunk number
	 * @return the chunk symbol
	 */
	static LispSymbol initChunkSym(String ns, int chunk) {
		return new LispSymbol(mangle(ns) + "%init-" + chunk);
	}

	/**
	 * Whether a namespace has statements to run when it loads.
	 * @param ns the namespace
	 * @return {@code true} when its init exists and is non-empty
	 */
	boolean hasInit(String ns) {
		List<LispVal> statements = this.namespaceInits.get(ns);
		if (statements == null) {
			return false;
		}
		for (LispVal statement : statements) {
			// a switch of *ns* alone runs nothing anyone could see it from
			if (!ClojureArms.isSwitch(statement)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The run of one namespace at one call site: its init behind its loaded flag
	 * (guarded), unconditionally ({@code :reload}), or with every transitive dependency
	 * first ({@code :reload-all}), marking each one loaded after it runs. A reload
	 * re-runs the statements, so a {@code def} resets where a {@code defonce} keeps its
	 * value, like the oracle. Null when the namespace has nothing to run (a known
	 * library, the entry's own namespace, or a file of definitions only).
	 * @param ns the namespace
	 * @param mode how it loads
	 * @return the call form, or null
	 */
	@Nullable LispVal requireCall(String ns, LoadMode mode) {
		if (!hasInit(ns)) {
			return null;
		}
		LispSymbol flag = loadedFlagSym(ns);
		LispVal run = loading(ns, ClojureLowerUtil.list(ClojureLowerUtil.sym("funcall"), initSym(ns)));
		LispVal mark = ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), flag, TRUE_CONST);
		return switch (mode) {
			case GUARDED -> ClojureLowerUtil.list(ClojureLowerUtil.sym("unless"), flag, run, mark);
			case RELOAD -> ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"), run, mark);
			case RELOAD_ALL -> {
				// each member runs and marks before the next: a later init's own
				// guarded call to an earlier dependency then skips it, like the
				// oracle's single reload-all pass
				List<LispVal> steps = new ArrayList<>();
				for (String member : reloadClosure(ns)) {
					if (hasInit(member)) {
						steps.add(loading(member,
								ClojureLowerUtil.list(ClojureLowerUtil.sym("funcall"), initSym(member))));
						steps.add(
								ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), loadedFlagSym(member), TRUE_CONST));
					}
				}
				yield ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"), steps);
			}
		};
	}

	/**
	 * A namespace's init run where {@code clojure.main}'s {@code load} binds the load's
	 * specials: {@code *ns*} to itself (the file's {@code ns} switches it, and the
	 * requiring namespace is back afterwards), {@code *file*} to the file's path below
	 * its source root and {@code *source-path*} to its name. The pairs are switches
	 * ({@link ClojureArms.Family#NS_SWITCH} and its siblings), so a program reading none
	 * of the three runs the init as before.
	 * @param ns the namespace
	 * @param run the call of its init
	 * @return the call under the bindings
	 */
	private LispVal loading(String ns, LispVal run) {
		String file = fileOf(ns);
		this.usedSpecials.addAll(List.of("*ns*", "*file*", "*source-path*"));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("let"), ClojureLowerUtil.list(
				ClojureLowerUtil.list(ClojureCoreSpecials.NS, ClojureCoreSpecials.NS),
				ClojureLowerUtil.list(ClojureCoreSpecials.FILE, LispString.literal(file)), ClojureLowerUtil
					.list(ClojureCoreSpecials.SOURCE_PATH, LispString.literal(ClojureSourcePath.lastSegmentOf(file)))),
				run);
	}

	/**
	 * The switch of {@code *ns*} to a namespace an {@code ns} or {@code in-ns} names: a
	 * statement ({@link ClojureArms.Family#NS_SWITCH}) a program reading no {@code *ns*}
	 * sheds.
	 * @param ns the namespace
	 * @return the statement
	 */
	LispVal nsSwitch(String ns) {
		this.usedSpecials.add("*ns*");
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), ClojureCoreSpecials.NS,
				ClojureCoreSpecials.namespaceObject(ns));
	}

	/**
	 * The namespaces {@code the-ns} and {@code find-ns} find where they lower: the ones
	 * the program created so far, the libraries it required, the ones the oracle loads
	 * first and the ones its startup creates for the data readers' vars (unloaded), as a
	 * quoted list of names.
	 * @return the lowered list
	 */
	LispVal knownNamespaces() {
		List<LispVal> names = new ArrayList<>();
		for (String name : knownNamespaceNames()) {
			names.add(LispString.literal(name));
		}
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), ClojureLowerUtil.list(names));
	}

	/**
	 * The libraries {@code loaded-libs} answers where it lowers: the namespaces whose
	 * files ran before the call, the libraries the program required and the startup
	 * namespaces that loaded, as a quoted list of names.
	 * @return the lowered list
	 */
	LispVal knownLoadedLibs() {
		List<LispVal> names = new ArrayList<>();
		for (String name : knownLoadedLibNames()) {
			names.add(LispString.literal(name));
		}
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), ClojureLowerUtil.list(names));
	}

	/**
	 * The sorted names {@link #knownLoadedLibs} quotes: the namespaces whose files ran
	 * before the call, the libraries the program required and the startup namespaces that
	 * loaded. Sorted, so a snapshot digest over them is stable.
	 * @return the names
	 */
	Set<String> knownLoadedLibNames() {
		Set<String> loaded = new java.util.TreeSet<>(this.requiredLibraries);
		loaded.addAll(this.loadedFiles);
		for (String ns : STARTUP_NAMESPACES) {
			if (this.loadedNamespaces.contains(ns)) {
				loaded.add(ns);
			}
		}
		return loaded;
	}

	/**
	 * Whether the lowering stands inside top-level datums (rather than a body): what a
	 * {@code load-string} of a literal lowers its datums through.
	 * @return {@code true} at top level
	 */
	boolean atTopLevel() {
		return this.topLevelDepth > 0;
	}

	/**
	 * Whether a namespace exists where a call lowers: one an {@code ns} or {@code in-ns}
	 * created above it, a library the program required, a namespace {@code clj -M} loads
	 * first, or one a data reader names -- what {@code find-ns} finds.
	 * @param ns the namespace's name
	 * @return {@code true} when it exists
	 */
	boolean knowsNamespace(String ns) {
		return knownNamespaceNames().contains(ns);
	}

	Set<String> knownNamespaceNames() {
		Set<String> known = new java.util.TreeSet<>(this.createdNamespaces);
		known.addAll(this.requiredLibraries);
		known.addAll(STARTUP_NAMESPACES);
		for (String var : this.sourcePath.dataReaders().vars().values()) {
			known.add(var.substring(0, var.indexOf('/')));
		}
		return known;
	}

	/**
	 * A namespace with every namespace it requires, transitively, dependencies first and
	 * the namespace itself last, each once.
	 * @param ns the namespace
	 * @return the reload order
	 */
	List<String> reloadClosure(String ns) {
		List<String> out = new ArrayList<>();
		visitReload(ns, new HashSet<>(), out);
		return out;
	}

	private void visitReload(String ns, Set<String> seen, List<String> out) {
		if (!seen.add(ns)) {
			return;
		}
		LinkedHashSet<String> deps = this.namespaceDeps.get(ns);
		if (deps != null) {
			for (String dep : deps) {
				visitReload(dep, seen, out);
			}
		}
		out.add(ns);
	}

	/**
	 * Emits a loaded namespace's run-time definitions once per lowering: the loaded flag
	 * (a {@code defvar}, so a namespace two separately lowered files require still runs
	 * once per process), the init chunks holding its statements, and the driver calling
	 * them in order.
	 * @param ns the namespace just loaded
	 */
	void emitNamespaceInit(String ns) {
		emitInit(ns);
		// the namespace is whole: a closed pass whose program it opens stops here
		reopenWhereReached();
	}

	private void emitInit(String ns) {
		if (!this.initEmitted.add(ns)) {
			return;
		}
		List<LispVal> statements = this.namespaceInits.get(ns);
		if (statements == null || !hasInit(ns)) {
			return;
		}
		List<LispVal> defs = new ArrayList<>();
		defs.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("defvar"), loadedFlagSym(ns), NIL_CONST));
		List<LispVal> chunkSyms = new ArrayList<>();
		List<LispVal> chunk = new ArrayList<>();
		int chars = 0;
		boolean statementInChunk = false;
		for (LispVal statement : statements) {
			// a switch or a fn-class registration weighs nothing and joins the chunk
			// at hand, and the rest weigh what they print without them: a program
			// that sheds them cuts its init where it did before they existed
			if (ClojureArms.weighsNothing(statement)) {
				chunk.add(statement);
				continue;
			}
			int printed = ClojureArms.withoutSwitches(statement).print().length();
			if (statementInChunk && chars + printed > INIT_CHUNK_TARGET_CHARS) {
				chunkSyms.add(closeInitChunk(ns, chunkSyms.size() + 1, chunk, defs));
				chunk = new ArrayList<>();
				chars = 0;
			}
			chunk.add(statement);
			statementInChunk = true;
			chars += printed;
		}
		chunkSyms.add(closeInitChunk(ns, chunkSyms.size() + 1, chunk, defs));
		List<LispVal> calls = new ArrayList<>();
		for (LispVal chunkSym : chunkSyms) {
			calls.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("funcall"), chunkSym));
		}
		defs.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), initSym(ns), lambda0(calls)));
		this.hoisted.addAll(defs);
		joined(defs);
	}

	/**
	 * One init chunk emitted: the chunk symbol holding a lambda over its statements. A
	 * top-level {@code setq} of a lambda (never a {@code defun}, which would hide the
	 * {@code setq}s inside from {@code GlobalVarCollector} and route every call site
	 * through the variable).
	 * @param ns the namespace
	 * @param number the 1-based chunk number
	 * @param chunk its statements
	 * @param defs where the chunk definition goes
	 * @return the chunk symbol
	 */
	private static LispSymbol closeInitChunk(String ns, int number, List<LispVal> chunk, List<LispVal> defs) {
		LispSymbol sym = initChunkSym(ns, number);
		defs.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("setq"), sym, lambda0(chunk)));
		return sym;
	}

	/**
	 * A zero-argument lambda over the body forms.
	 * @param body the body
	 * @return the lambda
	 */
	static LispVal lambda0(List<LispVal> body) {
		List<LispVal> parts = new ArrayList<>();
		parts.add(NIL_CONST);
		parts.addAll(body);
		return ClojureLowerUtil.cons(ClojureLowerUtil.sym("lambda"), parts);
	}

	/**
	 * A top-level proclamation that the names are special: what a {@code ^:dynamic} var
	 * moved into a namespace init keeps at the head, so {@code SpecialVarCollector} still
	 * sees it there.
	 * @param names the variables
	 * @return the declaim form
	 */
	static LispVal declaimSpecial(LispSymbol... names) {
		List<LispVal> clause = new ArrayList<>();
		clause.add(ClojureLowerUtil.sym("special"));
		clause.addAll(List.of(names));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("declaim"), ClojureLowerUtil.list(clause));
	}

	/**
	 * The call forms with a trailing {@code nil}: what a {@code require}/{@code use}
	 * answers, like the oracle.
	 * @param calls the init calls
	 * @return the call forms plus nil
	 */
	static List<LispVal> withNil(List<LispVal> calls) {
		List<LispVal> out = new ArrayList<>(calls);
		out.add(NIL_CONST);
		return out;
	}

	/**
	 * The init calls of a {@code require} or {@code use} form: inside its top-level datum
	 * (a function body, a {@code try}, a {@code when}) a namespace the source path does
	 * not hold fails where the code runs, like the oracle's load, so a program that never
	 * runs it, or catches the failure, still compiles; the datum itself fails while it
	 * lowers.
	 */
	private List<LispVal> requireSpecsWhere(LispVal form, List<LispVal> specs, boolean use) {
		boolean outer = this.defersMissingLibraries;
		this.defersMissingLibraries = form != this.topDatum;
		try {
			return ClojureNamespaceLowering.requireSpecs(this, specs, use);
		}
		finally {
			this.defersMissingLibraries = outer;
		}
	}

	/**
	 * Whether a top-level datum of a loaded file defines (rather than runs): the branches
	 * of {@link #topLevelsOf} that stay top-level ahead of the requiring form -- the
	 * namespace's {@code defun}s and their companions -- while every other datum becomes
	 * a statement of the namespace's init.
	 * @param datum the datum
	 * @return {@code true} for a definition
	 */
	boolean isDefinitionalDatum(LispVal datum) {
		List<LispVal> items = ClojureLowerUtil.items(datum);
		if (items == null || items.isEmpty() || !(items.get(0) instanceof LispSymbol head)) {
			return false;
		}
		String name = head.name();
		return name.equals("defn") || name.equals("defn-") || name.equals("defmulti") || name.equals("defprotocol")
				|| name.equals("defrecord") || name.equals("deftype") || name.equals("defmacro")
				|| name.equals("defstruct") || ClojureTestLowering.isDeftestHead(this, items.get(0));
	}

	/**
	 * Whether a top-level datum of a loaded file is a {@code def}/{@code defonce}: its
	 * setq runs in the namespace's init, while a dynamic one's declaim and counter ride
	 * top-level.
	 * @param datum the datum
	 * @return {@code true} for a def or defonce
	 */
	static boolean isInitDef(LispVal datum) {
		List<LispVal> items = ClojureLowerUtil.items(datum);
		return items != null && !items.isEmpty() && (ClojureLowerUtil.isSymbolNamed(items.get(0), "def")
				|| ClojureLowerUtil.isSymbolNamed(items.get(0), "defonce"));
	}

	/**
	 * A {@code def}/{@code defonce} datum of a loaded file lowered for the namespace's
	 * init: the setq statement, plus any hoisted top-level forms (the declaim and the
	 * binding-depth counter of a dynamic var, which stay at the head where the collectors
	 * read them).
	 * @param datum the datum
	 * @param hoisted where the hoisted forms go
	 * @return the init statements
	 */
	List<LispVal> initDefForms(LispVal datum, List<LispVal> hoisted) {
		try {
			List<LispVal> items = ClojureLowerUtil.items(datum);
			if (items != null && !items.isEmpty() && ClojureLowerUtil.isSymbolNamed(items.get(0), "def")) {
				return ClojureBindingLowering.defForms(this, datum, items, hoisted);
			}
			if (items == null) {
				throw new LispReadException("defonce takes a name and an optional value");
			}
			return List.of(ClojureStateLowering.defonceForm(this, items, hoisted));
		}
		catch (LispReadException ex) {
			throw positioned(ex, datum);
		}
	}

	/**
	 * {@link #topLevelsOf} for a REPL: a definition (def, defn, defn-, defmacro,
	 * defmulti, defonce, defstruct) answers the var it defined, as the oracle prints
	 * {@code #'user/f}. A {@code defonce} over a bound var and a {@code defmulti} over a
	 * multimethod answer nil. A {@code defprotocol} answers its name, a {@code defrecord}
	 * and a {@code deftype} their class name, a {@code declare} the last name's var.
	 */
	private List<LispVal> echoingTopLevelsOf(LispVal form) {
		List<LispVal> items = ClojureLowerUtil.items(form);
		String name = items == null ? null : definedVarName(items);
		if (items != null && name == null) {
			List<LispVal> answered = echoingNameForms(form, items);
			if (answered != null) {
				return answered;
			}
		}
		if (items == null || name == null) {
			return topLevelsOf(form);
		}
		if (ClojureLowerUtil.isSymbolNamed(items.get(0), "defonce")) {
			try {
				return List.of(ClojureStateLowering.defonceEchoing(this, items,
						() -> ClojureVarLowering.definedVar(this, name)));
			}
			catch (LispReadException ex) {
				throw positioned(ex, form);
			}
		}
		if (ClojureLowerUtil.isSymbolNamed(items.get(0), "defmulti")
				&& this.multimethods.contains(varKey(this.currentNs, name))) {
			// the var already holds a multimethod: nothing is defined, the oracle answers
			// nil
			return topLevelsOf(form);
		}
		List<LispVal> forms = new ArrayList<>(topLevelsOf(form));
		forms.add(ClojureVarLowering.definedVar(this, name));
		return forms;
	}

	/**
	 * The echo of a {@code defprotocol}, {@code defrecord}, {@code deftype} or
	 * {@code declare}: the protocol's name, the class name ({@code ns.Name}, the
	 * namespace munged), the var of the last declared name. Null for any other form.
	 */
	private @Nullable List<LispVal> echoingNameForms(LispVal form, List<LispVal> items) {
		if (items.size() < 2 || !(items.get(0) instanceof LispSymbol head)) {
			return null;
		}
		boolean protocol = head.name().equals("defprotocol");
		boolean type = head.name().equals("defrecord") || head.name().equals("deftype");
		boolean declare = head.name().equals("declare");
		if (!(protocol || type || declare)) {
			return null;
		}
		String ns = this.currentNs;
		List<LispVal> forms = new ArrayList<>(topLevelsOf(form));
		try {
			String last = declare ? defName(items.get(items.size() - 1), "declare")
					: ClojureLowerUtil.plainName(items.get(1), head.name());
			if (declare) {
				forms.add(ClojureVarLowering.definedVar(this, last));
			}
			else {
				forms.add(ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"),
						new LispSymbol(protocol ? last : ns.replace('-', '_') + "." + last)));
			}
		}
		catch (LispReadException ex) {
			throw positioned(ex, form);
		}
		return forms;
	}

	private @Nullable String definedVarName(List<LispVal> items) {
		if (items.size() < 2 || !(items.get(0) instanceof LispSymbol head)) {
			return null;
		}
		String op = head.name();
		if (!(op.equals("def") || op.equals("defn") || op.equals("defn-") || op.equals("defmacro")
				|| op.equals("defmulti") || op.equals("defonce") || op.equals("defstruct"))) {
			return null;
		}
		if (!(ClojureLowerUtil.stripMeta(items.get(1)) instanceof LispSymbol name) || name.name().startsWith(":")
				|| name.name().equals("&")) {
			return null;
		}
		return op.equals("def") || op.equals("defonce") ? ownDefName(name.name()) : name.name();
	}

	private List<LispVal> topLevelsOf(LispVal form) {
		this.topLevelDepth++;
		LispVal outerDatum = this.topDatum;
		boolean outerDefers = this.defersMissingLibraries;
		this.topDatum = form;
		this.defersMissingLibraries = false;
		try {
			if (ClojureLowerUtil.isNsForm(form)) {
				// wires the aliases and defines nothing itself; its clauses'
				// require calls run here, in program order
				List<LispVal> calls = ClojureNamespaceLowering.processNs(this, form);
				this.namespacesSeen.add(this.currentNs);
				return calls;
			}
			List<LispVal> items = ClojureLowerUtil.items(form);
			if (items != null && !items.isEmpty() && items.get(0) instanceof LispSymbol head
					&& qualifierSlash(head.name()) < 0 && !ClojureMacroLowering.SPECIAL_FORMS.contains(head.name())
					&& !ClojureMacroLowering.SYNTAX_QUOTE_HEADS.contains(head.name())
					&& (isLocal(head.name()) || resolveVar(head.name()) != null)) {
				// a program definition or local binding shadows the core head, a
				// macro of a core name (an excluded defmulti) included, like lowerRow
				return List.of(lower(form));
			}
			if (items != null && !items.isEmpty() && (ClojureLowerUtil.isSymbolNamed(items.get(0), "defn")
					|| ClojureLowerUtil.isSymbolNamed(items.get(0), "defn-"))) {
				List<LispVal> defuns = new ArrayList<>(ClojureBindingLowering.defuns(this, form, items));
				LispVal registration = ClojureTestLowering.testMetaRegistration(this, form, form, items);
				if (registration != null) {
					defuns.add(registration);
				}
				// a top-level defun is what an export may name itself
				this.wasm.topLevelDefuns
					.add(currentDefnSym(varKey(this.currentNs, ClojureLowerUtil.plainName(items.get(1), "defn")))
						.name());
				return defuns;
			}
			if (items != null && !items.isEmpty() && ClojureLowerUtil.isSymbolNamed(items.get(0), "def")) {
				// a ^:dynamic def contributes its defparameter plus its
				// binding-depth counter as two top-level forms, so both keep
				// their head for SpecialVarCollector
				return ClojureBindingLowering.defForms(this, form, items, null);
			}
			if (items != null && !items.isEmpty() && ClojureLowerUtil.isSymbolNamed(items.get(0), "defmulti")) {
				return ClojureDispatchLowering.defmultiForms(this, form, items);
			}
			if (items != null && !items.isEmpty() && ClojureLowerUtil.isSymbolNamed(items.get(0), "defprotocol")) {
				return ClojureProtocolLowering.defprotocolForms(this, items);
			}
			if (items != null && !items.isEmpty() && (ClojureLowerUtil.isSymbolNamed(items.get(0), "defrecord")
					|| ClojureLowerUtil.isSymbolNamed(items.get(0), "deftype"))) {
				return ClojureProtocolLowering.recordTypeForms(this, items);
			}
			if (items != null && !items.isEmpty() && ClojureLowerUtil.isSymbolNamed(items.get(0), "defmacro")) {
				return ClojureMacroLowering.defmacroForms(this, form, items);
			}
			if (items != null && !items.isEmpty() && ClojureLowerUtil.isSymbolNamed(items.get(0), "defonce")) {
				return List.of(ClojureStateLowering.defonceForm(this, items));
			}
			if (items != null && !items.isEmpty() && ClojureLowerUtil.isSymbolNamed(items.get(0), "defstruct")) {
				return List.of(ClojureStateLowering.defstructForm(this, items));
			}
			if (items != null && !items.isEmpty() && ClojureTestLowering.isDeftestHead(this, items.get(0))) {
				return ClojureTestLowering.deftestForms(this, items, form);
			}
			if (items != null && !items.isEmpty() && ClojureLowerUtil.isSymbolNamed(items.get(0), "set!")) {
				// runs before the next top-level form expands, like the oracle's
				LispVal lowered = lower(form);
				Boolean flag = ClojureProtocolLowering.assertSetTo(this, items);
				if (flag != null) {
					this.assertEnabled = flag;
				}
				Boolean readEval = ClojureReadEval.readEvalSetTo(this, items);
				if (readEval != null) {
					this.readEvalEnabled = readEval;
				}
				if (setsUncheckedMath(items)) {
					this.uncheckedMath = ClojureProtocolLowering.literalFlag(items.get(2));
				}
				return List.of(lowered);
			}
			return List.of(lower(form));
		}
		catch (LispReadException ex) {
			throw positioned(ex, form);
		}
		finally {
			this.topLevelDepth--;
			this.topDatum = outerDatum;
			this.defersMissingLibraries = outerDefers;
			if (this.topLevelDepth == 0) {
				this.topExpansions.clear();
			}
		}
	}

	/**
	 * One datum lowered outside tail position and positioned: a call argument, an init, a
	 * test or any other non-tail slot clears the position, so only the tail slots
	 * (lowered through {@link #lowerTailSlot}) keep it, and the dispatch role, except the
	 * one a call hands this argument ({@link #handed}). A lowering error names the
	 * innermost form's {@code file:line:column} (through the reader's offsets), so
	 * {@code unknown name} and arity errors point at the call. An error that already
	 * carries a position -- a reader error, or one an inner form attached -- passes
	 * through untouched.
	 */
	LispVal lower(LispVal form) {
		boolean outer = this.tailPosition;
		ClojureDispatchLowering.Role outerRole = this.dispatchRole;
		ClojureDispatchLowering.Handed outerHanded = this.handed;
		this.tailPosition = false;
		this.dispatchRole = outerHanded == null ? ClojureDispatchLowering.Role.NONE : outerHanded.roleOf(form);
		this.handed = null;
		try {
			return lowerPositioned(form);
		}
		finally {
			this.tailPosition = outer;
			this.dispatchRole = outerRole;
			this.handed = outerHanded;
		}
	}

	/**
	 * One datum lowered outside tail position whose value the enclosing form answers or
	 * holds as an element -- an argument of {@code or}, a vector literal's element -- so
	 * it keeps that form's dispatch role.
	 */
	LispVal lowerPart(LispVal form) {
		boolean outer = this.tailPosition;
		this.tailPosition = false;
		try {
			return lowerPositioned(form);
		}
		finally {
			this.tailPosition = outer;
		}
	}

	LispVal lowerPositioned(LispVal form) {
		try {
			return lowerInner(form);
		}
		catch (LispReadException ex) {
			throw positioned(ex, form);
		}
	}

	/**
	 * The datum's position, or the error untouched when neither the datum nor the reader
	 * knows one, or when it is the failure of the {@code require} that loads the file the
	 * datum stands in.
	 */
	LispReadException positioned(LispReadException ex, LispVal datum) {
		if (ex.location() != null || this.reader == null
				|| ex instanceof ClojureNamespaceLowering.NeedsJvm && !this.loadingNamespaces.isEmpty()) {
			return ex;
		}
		SourceLocation at = this.reader.locate(datum);
		if (at == null) {
			return ex;
		}
		String message = ex.getMessage();
		return new LispReadException(message != null ? message : ex.toString(), at);
	}

	LispVal lowerInner(LispVal form) {
		if (!(form instanceof LispCons)) {
			return atom(form);
		}
		List<LispVal> items = ClojureLowerUtil.items(form);
		if (items == null) {
			throw new LispReadException("a dotted list is not a Clojure form");
		}
		if (items.isEmpty()) {
			return NIL_CONST;
		}
		if (items.get(0) == ClojureRunTime.EMBEDDED && items.size() == 2) {
			// a run-time value standing in a form as itself: already its core form
			return items.get(1);
		}
		if (items.get(0) == ClojureRoots.SETTABLE && items.size() == 2 && items.get(1) instanceof LispString key) {
			// a var the running program is about to store the root of
			return ClojureRoots.settableForm(this, key.value());
		}
		if (items.get(0) instanceof LispCons metaHead && ClojureInteropLowering.paramTags(metaHead) == null
				&& ClojureLowerUtil.stripMeta(metaHead) instanceof LispSymbol bare) {
			// reader metadata on a head symbol never changes what it names, like the
			// oracle's: (^:once fn* [] ...), which core.async's go templates spell
			return lowerInner(new LispCons(bare, ((LispCons) form).cdr()));
		}
		refusePendingTag(items);
		if (items.get(0) instanceof LispSymbol op) {
			String core = coreSpelling(op.name());
			if (core == null) {
				core = renamedCore(op.name());
			}
			if (core != null) {
				// clojure.core/name: the core meaning whatever the program defines
				// under that name, like the oracle's qualified var
				List<LispVal> coreItems = new ArrayList<>(items);
				coreItems.set(0, new LispSymbol(core));
				return lowerRow(form, coreItems, true);
			}
			// clojure.java.io/resource of a literal name is found while the program
			// lowers, ahead of any lookup of the var, which would load the part of
			// the namespace defining it
			LispVal resource = ClojureIoLowering.literalResource(this, op.name(), items);
			if (resource != null) {
				return resource;
			}
			if (!ClojureMacroLowering.isReservedHead(op.name())) {
				// a program macro wins over every lowering row of its name once
				// defined (a core-named one above its definition is not visible
				// yet, so the row lowers there, like the oracle's per-form compile)
				LispVal macro = ClojureMacroLowering.macroCall(this, form, op.name(), items);
				if (macro != null) {
					return macro;
				}
			}
		}
		return lowerRow(form, items, false);
	}

	/**
	 * The core name a qualified spelling names: {@code clojure.core/name}, or
	 * {@code c/name} through an alias of {@code clojure.core} in the current namespace
	 * (malli's and cuerdas' {@code (:require [clojure.core :as c])}) -- else null. A name
	 * {@code clojure.core} does not define is the oracle's {@code No such var} refusal
	 * either way.
	 */
	@Nullable String coreSpelling(String name) {
		String core = ClojureCoreNames.coreSpelling(name);
		if (core != null) {
			return core;
		}
		int slash = qualifierSlash(name);
		if (slash < 0 || !ClojureCoreNames.NAMESPACE.equals(ns().aliases.get(name.substring(0, slash)))) {
			return null;
		}
		String var = name.substring(slash + 1);
		if (!ClojureCoreNames.contains(var)) {
			throw new LispReadException("No such var: " + name);
		}
		return var;
	}

	/**
	 * The core name a {@code (:refer-clojure :rename {old new})} spelling stands for, or
	 * null: a local or a var of the program under the same name wins, like any refer.
	 */
	@Nullable String renamedCore(String name) {
		Map<String, String> renames = ns().coreRenames;
		if (renames.isEmpty()) {
			return null;
		}
		String core = renames.get(name);
		return core != null && !known(name) ? core : null;
	}

	/**
	 * A {@code defn} in a body ({@code (letfn [...] (defn f ...))}, medley's
	 * {@code map-padded}): its forms -- the defun, or for several arities one defun per
	 * arity and the dispatch defun, plus the defparameters, value-cell store and metadata
	 * store -- behind a progn. Each defun is a nested one, defined when the body runs and
	 * closing over the body's locals, on every backend.
	 */
	LispVal defnInBody(LispVal form, List<LispVal> items) {
		List<LispVal> forms = new ArrayList<>(ClojureBindingLowering.defuns(this, form, items));
		LispVal registration = ClojureTestLowering.testMetaRegistration(this, form, this.topDatum, items);
		if (registration != null) {
			forms.add(registration);
		}
		if (forms.size() == 1) {
			return forms.get(0);
		}
		return ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"), forms);
	}

	/**
	 * A form whose head names no program macro: the lowering rows, then a call.
	 * @param form the form
	 * @param items its items
	 * @param coreOnly whether the head was spelled {@code clojure.core/name}, so no
	 * program definition of the name is consulted
	 * @return the lowered form
	 */
	LispVal lowerRow(LispVal form, List<LispVal> items, boolean coreOnly) {
		LispVal head = items.get(0);
		if (!coreOnly && head instanceof LispSymbol s && qualifierSlash(s.name()) < 0
				&& !ClojureMacroLowering.SPECIAL_FORMS.contains(s.name())
				&& !ClojureMacroLowering.SYNTAX_QUOTE_HEADS.contains(s.name())
				&& (isLocal(s.name()) || resolveVar(s.name()) != null)) {
			// a local binding or program definition shadows every lowering row
			// but the special forms', like the oracle (whose specials never
			// shadow): a parameter named fn is called, never defined through,
			// and a defn of deref replaces the core verb from there on (malli's
			// -proxy-schema and deref)
			return call(form, items, coreOnly);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "quote")) {
			ClojureLowerUtil.isTrue(items.size() == 2, "quote takes one form");
			noteQuotedNames(items.get(1));
			return quoteData(items.get(1));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "def")) {
			return ClojureBindingLowering.def(this, form, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "defonce")) {
			return ClojureStateLowering.defonceForm(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "defstruct")) {
			return ClojureStateLowering.defstructForm(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "struct")) {
			return ClojureStateLowering.structOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "struct-map")) {
			return ClojureStateLowering.structMapOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "defn")) {
			return defnInBody(form, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "defn-")) {
			// private by convention only: metadata never affects dispatch
			return defnInBody(form, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "definline")) {
			// like defn: call-site inlining is a documented no-op (nothing here
			// inlines), so the definition is the function itself
			List<LispVal> defnItems = new ArrayList<>(items);
			defnItems.set(0, new LispSymbol("defn"));
			return defnInBody(form, defnItems);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "defmacro")) {
			// in a body: a single progn, like ever; the expander registers when
			// reached, the table entry runs with the body
			List<LispVal> forms = ClojureMacroLowering.defmacroForms(this, form, items);
			ClojureLowerUtil.isTrue(forms.size() == 1, "a defmacro lowers to one form");
			return forms.get(0);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "fn") || ClojureLowerUtil.isSymbolNamed(head, "fn*")) {
			String defined = form == this.defValueForm ? this.defValueKey : null;
			return capturingMutableFields(() -> ClojureBindingLowering.fn(this, items, defined));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "let")) {
			return ClojureBindingLowering.let(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "loop")) {
			return ClojureBindingLowering.loop(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "letfn")) {
			return ClojureBindingLowering.letfn(this, items);
		}
		// the special forms under let, loop, letfn and case, which their expansions
		// spell (macroexpand of the core macros, an analyzer re-emitting them)
		if (ClojureLowerUtil.isSymbolNamed(head, "let*")) {
			return ClojureBindingLowering.letStar(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "loop*")) {
			return ClojureBindingLowering.loopStar(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "letfn*")) {
			return ClojureBindingLowering.letfnStar(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "case*")) {
			return ClojureControlLowering.caseStar(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "declare")) {
			return ClojureVarLowering.declareForm(this, form, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "->")) {
			return ClojureLoopLowering.threadFirst(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "->>")) {
			return ClojureLoopLowering.threadLast(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "as->")) {
			return ClojureLoopLowering.threadAs(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "doto")) {
			return ClojureLoopLowering.dotoOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "cond->")) {
			return ClojureLoopLowering.condThread(this, items, false);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "cond->>")) {
			return ClojureLoopLowering.condThread(this, items, true);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "some->")) {
			return ClojureLoopLowering.someThread(this, items, false);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "some->>")) {
			return ClojureLoopLowering.someThread(this, items, true);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "list*")) {
			return ClojureLoopLowering.listStar(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "doseq")) {
			return ClojureLoopLowering.doseqOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "dotimes")) {
			return ClojureLoopLowering.dotimesOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "for")) {
			return capturingMutableFields(() -> ClojureLoopLowering.forOf(this, items));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "amap")) {
			return ClojureLoopLowering.amapOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "areduce")) {
			return ClojureLoopLowering.areduceOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "defmulti")) {
			List<LispVal> forms = ClojureDispatchLowering.defmultiForms(this, form, items);
			return forms.size() == 1 ? forms.get(0) : ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"), forms);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "defmethod")) {
			return defining(ClojureDispatchLowering.defmethodForm(this, items));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "remove-method")) {
			return defining(ClojureDispatchLowering.removeMethodOf(this, items));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "get-method")) {
			return ClojureDispatchLowering.getMethodOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "prefer-method")) {
			return defining(ClojureHierarchyLowering.preferMethodOf(this, items));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "derive") || ClojureLowerUtil.isSymbolNamed(head, "underive")
				|| ClojureLowerUtil.isSymbolNamed(head, "isa?") || ClojureLowerUtil.isSymbolNamed(head, "parents")
				|| ClojureLowerUtil.isSymbolNamed(head, "ancestors")
				|| ClojureLowerUtil.isSymbolNamed(head, "descendants")
				|| ClojureLowerUtil.isSymbolNamed(head, "make-hierarchy")) {
			return ClojureHierarchyLowering.hierarchyOp(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "defprotocol")) {
			List<LispVal> forms = ClojureProtocolLowering.defprotocolForms(this, items);
			return forms.size() == 1 ? forms.get(0) : ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"), forms);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "defrecord") || ClojureLowerUtil.isSymbolNamed(head, "deftype")) {
			List<LispVal> forms = ClojureProtocolLowering.recordTypeForms(this, items);
			return forms.size() == 1 ? forms.get(0) : ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"), forms);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "extend-protocol")) {
			return defining(ClojureProtocolLowering.extendProtocolForm(this, items));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "extend-type")) {
			return defining(ClojureProtocolLowering.extendTypeForm(this, items));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "extend")) {
			return defining(ClojureProtocolLowering.extendForm(this, items));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "reify")) {
			return capturingMutableFields(() -> ClojureProtocolLowering.reifyForm(this, items));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "reify*")) {
			return capturingMutableFields(() -> ClojureTypeSpecials.reifyStarOf(this, items));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "deftype*")) {
			return ClojureTypeSpecials.deftypeStarOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "satisfies?")) {
			return ClojureProtocolLowering.satisfiesOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "definterface")) {
			return ClojureProtocolLowering.definterfaceForms(this, form, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "gen-class")
				|| ClojureLowerUtil.isSymbolNamed(head, "gen-interface")) {
			throw new LispReadException("protocols are not supported yet: " + ((LispSymbol) head).name());
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "try")) {
			return ClojureStateLowering.tryOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "throw")) {
			ClojureLowerUtil.isTrue(items.size() == 2, "throw takes one form");
			return ClojureStateLowering.exReaderOf(this, items, ClojureStateLowering.THROW);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "ex-info")) {
			return ClojureStateLowering.exInfoOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "ex-data")) {
			return ClojureStateLowering.exReaderOf(this, items, ClojureStateLowering.EX_DATA);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "ex-message")) {
			return ClojureStateLowering.exReaderOf(this, items, ClojureStateLowering.EX_MESSAGE);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "ex-cause")) {
			return ClojureStateLowering.exReaderOf(this, items, ClojureStateLowering.EX_CAUSE);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "Throwable->map")) {
			return ClojureStateLowering.exReaderOf(this, items, ClojureStateLowering.THROWABLE_TO_MAP);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "atom")) {
			return ClojureStateLowering.atomOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "deref")) {
			return ClojureStateLowering.derefOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "swap!")) {
			return ClojureStateLowering.swapOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "reset!")) {
			return ClojureStateLowering.resetOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "compare-and-set!")) {
			return ClojureStateLowering.compareAndSetOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "volatile!")) {
			ClojureLowerUtil.isTrue(items.size() == 2, "volatile! takes an initial value");
			return ClojureStateLowering.wrapVolatile(lower(items.get(1)));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "ref")) {
			return ClojureStateLowering.refOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "dosync")) {
			return capturingMutableFields(() -> ClojureStateLowering.dosyncOf(this, items));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "sync")) {
			return capturingMutableFields(() -> ClojureStateLowering.syncOf(this, items));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "io!")) {
			return ClojureStateLowering.ioOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "with-loading-context")) {
			return ClojureStateLowering.withLoadingContextOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "alter")) {
			return ClojureStateLowering.alterOf(this, items, "alter");
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "commute")) {
			return ClojureStateLowering.alterOf(this, items, "commute");
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "ref-set")) {
			return ClojureStateLowering.refSetOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "ensure")) {
			return ClojureStateLowering.ensureOf(this, items);
		}
		LispVal agentRow = head instanceof LispSymbol agentHead
				? ClojureStateLowering.agentRow(this, agentHead.name(), items) : null;
		if (agentRow != null) {
			return agentRow;
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "binding")) {
			return ClojureStateLowering.bindingOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "with-bindings")) {
			return ClojureStateLowering.withBindingsOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "bound-fn")) {
			return ClojureStateLowering.boundFnOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "with-local-vars")) {
			return ClojureStateLowering.withLocalVarsOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "pvalues")) {
			return ClojureStateLowering.pvaluesOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "with-precision")) {
			return ClojureDecimalLowering.withPrecisionOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "with-open")) {
			return ClojureStateLowering.withOpenOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "with-out-str")) {
			return ClojureStateLowering.withOutStrOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "with-in-str")) {
			return ClojureStateLowering.withInStrOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "time")) {
			return ClojureStateLowering.timeOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "vreset!")) {
			return ClojureStateLowering.resetOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "vswap!")) {
			return ClojureStateLowering.swapOf(this, items);
		}
		LispVal watchRow = head instanceof LispSymbol watchHead
				? ClojureStateLowering.watchRow(this, watchHead.name(), items) : null;
		if (watchRow != null) {
			return watchRow;
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "swap-vals!") || ClojureLowerUtil.isSymbolNamed(head, "reset-vals!")) {
			return ClojureStateLowering.swapValsOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "comment")) {
			return NIL_CONST;
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "require")) {
			if (ClojureNamespaceLowering.computesSpecs(this, items)) {
				return ClojureNamespaceLowering.computedLoad(this, "require", items);
			}
			List<LispVal> calls = requireSpecsWhere(form, ClojureNamespaceLowering.specsOf(items, "require"), false);
			return calls.isEmpty() ? NIL_CONST : ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"), withNil(calls));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "load")
				&& (coreOnly || !known("load") && ClojureNamespaceLowering.coreAllowed(this, "load"))) {
			LispVal computed = ClojureNamespaceLowering.computedLoadOf(this, items);
			if (computed != null) {
				return computed;
			}
			List<LispVal> calls = ClojureNamespaceLowering.loadForms(this, items.subList(1, items.size()));
			return calls.isEmpty() ? NIL_CONST : ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"), withNil(calls));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "use")) {
			if (ClojureNamespaceLowering.computesSpecs(this, items)) {
				return ClojureNamespaceLowering.computedLoad(this, "use", items);
			}
			List<LispVal> calls = requireSpecsWhere(form, ClojureNamespaceLowering.specsOf(items, "use"), true);
			return calls.isEmpty() ? NIL_CONST : ClojureLowerUtil.cons(ClojureLowerUtil.sym("progn"), withNil(calls));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "refer")) {
			return ClojureNamespaceLowering.referOf(this, form != this.topDatum, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "refer-clojure")) {
			// the standalone form: the same :only/:exclude/:rename wiring the ns
			// (:refer-clojure ...) clause shares, answering nil
			ClojureNamespaceLowering.referClojure(this, items.subList(1, items.size()));
			return NIL_CONST;
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "alias")) {
			return ClojureNamespaceLowering.aliasOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "ns-unmap")) {
			return ClojureNamespaceLowering.unmapOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "ns-unalias")) {
			return ClojureNamespaceLowering.unaliasOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "import")) {
			ClojureNamespaceLowering.importSpecs(this, ClojureNamespaceLowering.specsOf(items, "import"));
			return NIL_CONST;
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "in-ns")) {
			LispVal switched = ClojureNamespaceLowering.inNsOf(this, items);
			this.namespacesSeen.add(this.currentNs);
			return switched;
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "set!")) {
			return ClojureProtocolLowering.setBangOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "memfn")) {
			return ClojureInteropLowering.memfnOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "proxy")) {
			return capturingMutableFields(() -> ClojureInteropLowering.proxyOf(this, items));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "proxy-super")) {
			return ClojureInteropLowering.proxySuperOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "new")) {
			return ClojureInteropLowering.newOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "syntax-quote")) {
			ClojureLowerUtil.isTrue(items.size() == 2, "syntax-quote takes one form");
			return ClojureMacroLowering.syntaxQuote(this, items.get(1));
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "unquote")
				|| ClojureLowerUtil.isSymbolNamed(head, "unquote-splicing")) {
			throw new LispReadException(((LispSymbol) head).name()
					+ " outside syntax-quote: `~` and `~@` only unquote inside a syntax-quote");
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "var")) {
			return ClojureVarLowering.varOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, ClojureLowerUtil.READER_META)) {
			return ClojureCoreLowering.readerMetaOf(this, form);
		}
		if (head instanceof LispCons) {
			LispVal tags = ClojureInteropLowering.paramTags(head);
			if (tags != null && ClojureLowerUtil.stripMeta(head) instanceof LispSymbol member
					&& hostMemberName(member.name())) {
				// (^[types] Class/member args...): the tags name the overload
				LispVal tagged = ClojureInteropLowering.memberCall(this, member.name(), items, tags);
				if (tagged != null) {
					return tagged;
				}
			}
			if (ClojureSeqLowering.isCollectionHead(head)) {
				return ClojureSeqLowering.collectionCall(this, items);
			}
			if (ClojureVarLowering.isVarForm(head)) {
				return ClojureVarLowering.callOf(this, items);
			}
			return computedHeadCall(items);
		}
		if (head == ClojureReader.VECTOR) {
			if (items.size() == 1) {
				// the oracle's reader answers PersistentVector.EMPTY for []: one object
				return ClojureCollectionLowering.EMPTY_VECTOR;
			}
			return ClojureLowerUtil.cons(ClojureLowerUtil.sym("vector"),
					items.stream().skip(1).map(this::lowerPart).toList());
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "%hash-map")) {
			return ClojureCollectionLowering.mapLiteral(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "%hash-set")) {
			return ClojureCollectionLowering.setLiteral(this, items);
		}
		if (head == ClojureReader.REGEX || ClojureLowerUtil.isSymbolNamed(head, "%regex")) {
			return ClojureCollectionLowering.regexForm(items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "%record")) {
			return ClojureProtocolLowering.recordLiteral(this, items);
		}
		if (ClojureDefaultReaders.isMarker(head)) {
			return ClojureDefaultReaders.construction(items);
		}
		if (ClojureDecimalLowering.isMarker(head)) {
			return ClojureDecimalLowering.literal(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "if")) {
			ClojureLowerUtil.isTrue(items.size() == 3 || items.size() == 4,
					"if takes a condition, a then and an optional else");
			LispVal test = lower(items.get(1));
			LispVal then = lowerTailSlot(items.get(2));
			LispVal elseForm = items.size() == 4 ? lowerTailSlot(items.get(3)) : NIL_CONST;
			// a test the lowering knows -- a literal, or a built-in namespace's
			// question about the target (ClojureKernelLowering) -- keeps only its
			// branch, so what the other one names never reaches the program
			if (test == TRUE_CONST) {
				return then;
			}
			if (test == NIL_CONST || test == this.falseVariable) {
				return elseForm;
			}
			return ifFalsey(test, then, elseForm);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "when")) {
			ClojureLowerUtil.isTrue(items.size() >= 3, "when needs a condition and a body");
			LispVal test = lower(items.get(1));
			return ifFalsey(test, body(items, 2), NIL_CONST);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "when-let")) {
			return ClojureSeqLowering.whenLetOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "if-let")) {
			return ClojureSeqLowering.ifLetOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "when-not")) {
			return ClojureSeqLowering.whenNotOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "if-not")) {
			return ClojureSeqLowering.ifNotOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "when-first")) {
			return ClojureSeqLowering.whenFirstOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "cond")) {
			return ClojureSeqLowering.condOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "if-some")) {
			return ClojureSeqLowering.ifSomeOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "when-some")) {
			return ClojureSeqLowering.whenSomeOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "case")) {
			return ClojureControlLowering.caseOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "condp")) {
			return ClojureControlLowering.condpOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "while")) {
			return ClojureControlLowering.whileOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "locking")) {
			return ClojureControlLowering.lockingOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "monitor-enter")) {
			return ClojureControlLowering.monitorEnterOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "monitor-exit")) {
			return ClojureControlLowering.monitorExitOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "with-redefs")) {
			return ClojureVarLowering.withRedefsOf(this, items);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "do")) {
			return body(items, 1);
		}
		if (ClojureLowerUtil.isSymbolNamed(head, "recur")) {
			return ClojureBindingLowering.recurOf(this, form, items);
		}
		return call(form, items, coreOnly);
	}

	/**
	 * One parameter vector lowered: the real lambda-list items, the destructuring
	 * prologue (flat {@code (symbol init)} pairs, sequential) and the shape facts a
	 * dispatch needs. Plain names are registered in {@code scope}; generated temporaries
	 * need no registration (nothing looks them up by name).
	 */
	record Clause(List<LispVal> params, List<LispVal> prologue, LispVal body, boolean variadic, int fixed) {

		LispVal wrapped() {
			if (this.prologue.isEmpty()) {
				return this.body;
			}
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"), ClojureLowerUtil.list(this.prologue), this.body);
		}

	}

	/**
	 * One lambda lowered with its recur targets: the lambda itself, any extra worker
	 * labels entries a used variadic clause needs, and whether any recur reached it. A
	 * used variadic clause splits like the multi-{@code defn} helpers: the worker takes
	 * the rest as an ordinary parameter (so a {@code recur} assigns exactly) while the
	 * head keeps the {@code &rest} shape for normal calls (wrapping, like the oracle).
	 */
	record SplitLambda(LispVal lambda, List<LispVal> workers, boolean used) {
	}

	/** The parameter shape of one clause datum, read without lowering anything. */
	record ParamShape(boolean variadic, int fixed) {
	}

	/**
	 * A call whose head is a compound form: a head that lowers to a function value is
	 * called directly, any other (a call result that may be a set, map, vector or
	 * keyword) goes through the prelude dispatcher like a bound local does.
	 */
	private LispVal computedHeadCall(List<LispVal> items) {
		LispVal fun = this.dispatchRole == ClojureDispatchLowering.Role.ANSWER
				? handing(ClojureDispatchLowering.Handed.function(items.get(0)), () -> lower(items.get(0)))
				: lower(items.get(0));
		List<LispVal> args = lowers(items, 1);
		if (ClojureLowerUtil.yieldsFun(fun)) {
			List<LispVal> call = new ArrayList<>();
			call.add(ClojureLowerUtil.sym("funcall"));
			call.add(fun);
			call.addAll(args);
			return ClojureLowerUtil.list(call);
		}
		return callableApply(fun, ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), args));
	}

	/**
	 * The prelude call behind every runtime-unknown function: real functions and
	 * collection values alike, over the argument-list form.
	 */
	LispVal callableApply(LispVal fun, LispVal argList) {
		return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-CALL"), fun, argList);
	}

	/**
	 * The function form invoked with the argument forms over its bound value: direct for
	 * real functions, through the prelude dispatcher otherwise, so a variable holding a
	 * set, map, vector or keyword still answers.
	 * @param funForm the function form, as bound
	 * @param bound the bound value (a symbol)
	 * @param args the argument forms
	 * @return the invocation
	 */
	LispVal callFun(LispVal funForm, LispVal bound, List<LispVal> args) {
		return callFun(ClojureLowerUtil.yieldsFun(funForm), bound, args);
	}

	/**
	 * {@link #callFun(LispVal, LispVal, List)} with the directness decided by the caller:
	 * a datum-driven {@link ClojureBindingLowering#holdsRealFun} knows a local bound to a
	 * real function, which the lowered symbol alone does not show (and which the scope
	 * cannot be asked about from a generated parameter symbol).
	 * @param real whether the bound value is always a real function
	 * @param bound the bound value (a symbol)
	 * @param args the argument forms
	 * @return the invocation
	 */
	LispVal callFun(boolean real, LispVal bound, List<LispVal> args) {
		if (real) {
			List<LispVal> call = new ArrayList<>();
			call.add(ClojureLowerUtil.sym("funcall"));
			call.add(bound);
			call.addAll(args);
			return ClojureLowerUtil.list(call);
		}
		return callableApply(bound, ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), args));
	}

	/**
	 * The function form applied to an argument-list form over its bound value: CL
	 * {@code apply} for real functions, through the prelude dispatcher otherwise -- the
	 * {@link #callFun} of a computed argument list.
	 * @param funForm the function form, as bound
	 * @param bound the bound value (a symbol)
	 * @param argList the argument-list form
	 * @return the invocation
	 */
	LispVal applyFun(LispVal funForm, LispVal bound, LispVal argList) {
		return applyFun(ClojureLowerUtil.yieldsFun(funForm), bound, argList);
	}

	/**
	 * {@link #applyFun(LispVal, LispVal, LispVal)} with the directness decided by the
	 * caller, like {@link #callFun(boolean, LispVal, List)}.
	 * @param real whether the bound value is always a real function
	 * @param bound the bound value (a symbol)
	 * @param argList the argument-list form
	 * @return the invocation
	 */
	LispVal applyFun(boolean real, LispVal bound, LispVal argList) {
		if (real) {
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("apply"), bound, argList);
		}
		return callableApply(bound, argList);
	}

	/**
	 * A function form a spliced runtime worker funcalls: the form itself when it is a
	 * real function form, else {@code rontolisp::%clojure-as-fn} of it, which answers a
	 * real function as itself and wraps any other value (a set, map, vector, keyword or
	 * var) in the IFn dispatcher. The wrap sits at the call site, never in the worker, so
	 * a program passing only real functions carries no dispatcher (about 26 KB of wasm).
	 * @param fun the lowered function form
	 * @return the form, wrapped when it may hold another value
	 */
	static LispVal realFun(LispVal fun) {
		if (ClojureLowerUtil.yieldsFun(fun)) {
			return fun;
		}
		return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-AS-FN"), fun);
	}

	/**
	 * Binds the false value before anything else runs: a quoted symbol, so every
	 * occurrence spells the same name and {@code eq} holds on every backend.
	 */
	LispVal falseBinding() {
		return falseBindingForm();
	}

	/**
	 * A Clojure conditional over an already-lowered test: falsey when {@code NIL} or the
	 * false object, truthy otherwise. The test runs once, behind a temporary no user
	 * identifier can spell (user names always start with the prefix).
	 * @param test the lowered test
	 * @param whenTrue the lowered then form
	 * @param whenFalse the lowered else form
	 * @return the form
	 */
	LispVal ifFalsey(LispVal test, LispVal whenTrue, LispVal whenFalse) {
		LispSymbol temp = freshTemp();
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("LET"),
				ClojureLowerUtil.list(ClojureLowerUtil.list(temp, test)),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("IF"), isFalsey(temp), whenFalse, whenTrue));
	}

	/** Whether the bound test value is falsey: {@code NIL} or the false object. */
	LispVal isFalsey(LispSymbol temp) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("OR"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("NULL"), temp),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("EQ"), temp, this.falseVariable));
	}

	/**
	 * A temporary no user identifier can spell: user names always start with the prefix.
	 */
	LispSymbol freshTemp() {
		return new LispSymbol("__clojure_" + (this.counter++));
	}

	/**
	 * A boolean-answering builtin's Clojure value: {@code T} or the false object, so
	 * printing spells it out. The raw form answers a Common Lisp boolean and appears
	 * once, so its values run once.
	 * @param raw the raw form
	 * @return the form
	 */
	LispVal booleanAnswer(LispVal raw) {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("IF"), raw, TRUE_CONST, this.falseVariable);
	}

	/** The oracle's message for a class called as a function. */
	private static final String CALLED_CLASS = "class java.lang.Class cannot be cast to class clojure.lang.IFn"
			+ " (java.lang.Class is in module java.base of loader 'bootstrap';"
			+ " clojure.lang.IFn is in unnamed module of loader 'app')";

	/** What a lowering answers in a dispatch role. */
	<T> T inRole(ClojureDispatchLowering.Role role, Supplier<T> lowering) {
		ClojureDispatchLowering.Role outer = this.dispatchRole;
		this.dispatchRole = role;
		try {
			return lowering.get();
		}
		finally {
			this.dispatchRole = outer;
		}
	}

	/**
	 * What a lowering answers while it hands some of the data it lowers a dispatch role.
	 * @param handed the data and their role
	 * @param lowering the lowering
	 * @return its answer
	 */
	<T extends @Nullable LispVal> T handing(ClojureDispatchLowering.Handed handed, Supplier<T> lowering) {
		ClojureDispatchLowering.Handed outer = this.handed;
		this.handed = handed;
		try {
			return lowering.get();
		}
		finally {
			this.handed = outer;
		}
	}

	LispVal call(LispVal form, List<LispVal> items, boolean coreOnly) {
		if (!(items.get(0) instanceof LispSymbol op)) {
			throw new LispReadException("a call's head must be a name: " + items.get(0).print());
		}
		String name = op.name();
		if (name.startsWith(":")) {
			return ClojureCollectionLowering.keywordCall(this, name, items);
		}
		// a program's own definition or local binding shadows the core name, like
		// the oracle (and like the value position below, which already looks the
		// name up first) -- the current namespace's own or referred var, since
		// every namespace has its own; a clojure.core/ spelling consults none
		boolean known = !coreOnly && known(name);
		if (this.clojureScript && !known) {
			// a ClojureScript port's cljs.core/, js/ and Math/ names, and .slice
			LispVal port = ClojureScriptPort.call(this, name, items);
			if (port != null) {
				return port;
			}
		}
		// the re-* names lower beside the big core switch (which stays under the
		// method-size limit): same position, before any qualified name
		// a name excluded by (:refer-clojure ...) is no core call unless spelled
		// clojure.core/name
		boolean core = coreOnly || ClojureNamespaceLowering.coreAllowed(this, name);
		if (!known && ClojureStringLowering.isReName(name) && core) {
			return ClojureStringLowering.reCall(this, name, items);
		}
		LispVal special = null;
		if (!known && core) {
			ClojureDispatchLowering.Handed arguments = ClojureDispatchLowering.handedBy(this.dispatchRole, name, items);
			special = arguments == null ? builtin(name, items) : handing(arguments, () -> builtin(name, items));
		}
		if (special != null) {
			return special;
		}
		ClojureLowerUtil.isTrue(!coreOnly, "unknown name: " + ClojureCoreNames.PREFIX + name);
		VarRef qualified = ClojureNamespaceLowering.resolveQualified(this, name);
		if (qualified != null) {
			return ClojureNamespaceLowering.namespaceCall(this, qualified, items, form);
		}
		if (!known) {
			// a var a ClojureScript port lacks refuses where it is called
			LispVal portless = ClojureScriptPort.missingVarCall(this, name, items);
			if (portless != null) {
				return portless;
			}
			// a qualified name whose head names a project namespace is that
			// namespace's var or nothing: never a class
			ClojureNamespaceLowering.refuseMissingVar(this, name);
			LispVal interop = ClojureInteropLowering.interopCall(this, name, items);
			if (interop != null) {
				return interop;
			}
		}
		VarRef referred = known ? null : ClojureNamespaceLowering.libraryRefer(this, name);
		if (!known && referred == null && ClojureValueClasses.isCalledClass(this, name)) {
			// a class called: the oracle compiles it and fails when the call runs,
			// casting the class to IFn ahead of the arguments (datascript's
			// never-called (clojure.lang.MapEntry k v))
			return ClojureRefusals.refusal(ClojureRefusals.CLASS_CAST, LispString.literal(CALLED_CLASS));
		}
		ClojureLowerUtil.isTrue(known || referred != null, "unknown name: " + name);
		if (referred != null) {
			return ClojureNamespaceLowering.namespaceCall(this, referred, items, form);
		}
		if (this.dispatchRole == ClojureDispatchLowering.Role.ANSWER) {
			// a recorded class-calling definition called for the dispatch value:
			// inlined, its class calls answer tags, so the program makes no class
			// value for it
			LispVal inlined = ClojureDispatchLowering.inlineDispatchCall(this, name, items);
			if (inlined != null) {
				return inlined;
			}
		}
		// a read of an http: or https: URL the program spells names fetch
		ClojureIoLowering.readCall(this, name, items);
		List<LispVal> args = new ArrayList<>();
		for (int i = 1; i < items.size(); i++) {
			args.add(lower(items.get(i)));
		}
		String either = eitherCell(name);
		if (either != null) {
			// a name an open lowering only declared so far may be defined by code
			// not seen yet (a later buffer, a form lowered as the program runs):
			// the call takes its function once one is defined, else its root,
			// whose unbound root signals like the oracle's
			return callableApply(ClojureVarLowering.rootInEither(this, either),
					ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), args));
		}
		if (!isFunction(name)) {
			// a parameter, a let/loop binding or a def'd variable holds the
			// function in the VALUE cell (Lisp-2): a direct call would read the
			// function cell and miss, so call through funcall instead. A defn
			// stays direct; a file's declared-never-defined name calls its
			// unbound root, which signals like the oracle's. A
			// variable whose value may hold a collection goes through the
			// prelude dispatcher instead, which funcalls real functions.
			if (!isDirectVar(name)) {
				noteDeclaredRootRead(name);
				return callableApply(symOf(name), ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), args));
			}
			List<LispVal> funcall = new ArrayList<>();
			funcall.add(ClojureLowerUtil.sym("FUNCALL"));
			funcall.add(symOf(name));
			funcall.addAll(args);
			return ClojureLowerUtil.list(funcall);
		}
		List<LispVal> out = new ArrayList<>();
		out.add(symOf(name));
		out.addAll(args);
		return ClojureLowerUtil.list(out);
	}

	/** The core names, spelled as the Common Lisp operation they lower to. */
	@Nullable LispVal builtin(String name, List<LispVal> items) {
		LispVal xform = ClojureTransducerLowering.xformCall(this, name, items);
		if (xform != null) {
			return xform;
		}
		int n = items.size() - 1;
		switch (name) {
			case "+", "*":
				// g28: under a truthy *unchecked-math* (true or :warn-on-boxed)
				// the sum and product of 64-bit integers wrap mod 2^64, like the
				// oracle's unchecked arithmetic (the SplittableRandom port's mix
				// functions depend on it); the flag down they are the plain
				// verbs. The worker reads the flag when the call runs.
				return uncheckedMath(name, lowers(items, 1));
			case "-":
				// g28: the difference wraps like the sum, of one operand its
				// negation; of no operand the oracle's arity refusal.
				ClojureCoreLowering.arity("-", n, 1, -1);
				return uncheckedMath(name, lowers(items, 1));
			case "/", "max", "min", "rem", "mod", "abs":
				// the decimal-aware helper, the plain operator once the decimal family
				// folds (ClojureDecimalLowering)
				return ClojureDecimalLowering.call(name, lowers(items, 1));
			case "list", "expt":
				return plain(name, items);
			case "EMPTY-NODE":
				// g26: the oracle's persistent-vector node is the empty vector
				// here, so a call reads like one of []
				return ClojureSeqLowering.emptyNodeCall(this, items);
			case "StackTraceElement->vec":
				// g26: the oracle's [class method file line] vector of a host
				// stack-trace element
				return ClojureStateLowering.stackTraceElementVecOf(this, items);
			case "reverse":
				// over the whole-collection view: a vector or string reverses into a
				// list like the oracle, and a lazy seq realizes first
				ClojureLowerUtil.isTrue(n == 1, "reverse takes one collection");
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("reverse"),
						ClojureSeqLowering.seqAllForm(this, lower(items.get(1))));
			case "quot":
				ClojureLowerUtil.isTrue(n == 2, "quot takes two arguments");
				return ClojureDecimalLowering.call("truncate", List.of(lower(items.get(1)), lower(items.get(2))));
			case "nth":
				return ClojureSeqLowering.nthOf(this, items);
			case "and":
				return ClojureSeqLowering.andOf(this, items.subList(1, items.size()));
			case "or":
				return ClojureSeqLowering.orOf(this, items.subList(1, items.size()));
			case "=":
				return booleanAnswer(ClojureCollectionLowering.equalityRaw(this, items));
			case "not=":
				return booleanAnswer(ClojureLowerUtil.list(ClojureLowerUtil.sym("not"),
						ClojureCollectionLowering.equalityRaw(this, items)));
			case "<", ">", "<=", ">=":
				return booleanAnswer(ClojureDecimalLowering.call(name, lowers(items, 1)));
			case "==":
				// numeric equality across categories: CL = (1 = 1.0, 0.0 = -0.0)
				ClojureLowerUtil.isTrue(n >= 1, "== takes at least one argument");
				return booleanAnswer(ClojureDecimalLowering.call("=", lowers(items, 1)));
			case "inc":
				ClojureLowerUtil.isTrue(n == 1, "inc takes one argument");
				return uncheckedMath("+", List.of(lower(items.get(1)), new LispInteger(1)));
			case "inc'":
				// checked inc: integers are bignums here, so this is inc, with
				// the oracle's arity wording
				ClojureCoreLowering.arity("inc'", n, 1, 1);
				return ClojureDecimalLowering.call("+", List.of(lower(items.get(1)), new LispInteger(1)));
			case "dec":
				ClojureLowerUtil.isTrue(n == 1, "dec takes one argument");
				return uncheckedMath("-", List.of(lower(items.get(1)), new LispInteger(1)));
			case "dec'":
				// checked dec: integers are bignums here, so this is dec, with
				// the oracle's arity wording
				ClojureCoreLowering.arity("dec'", n, 1, 1);
				return ClojureDecimalLowering.call("-", List.of(lower(items.get(1)), new LispInteger(1)));
			case "+'":
				// checked +: integers are bignums here, so this is +
				return ClojureDecimalLowering.call("+", lowers(items, 1));
			case "-'":
				// checked -: integers are bignums here, so this is -, of one or
				// more arguments
				ClojureCoreLowering.arity("-'", n, 1, -1);
				return ClojureDecimalLowering.call("-", lowers(items, 1));
			case "*'":
				// checked *: integers are bignums here, so this is *
				return ClojureDecimalLowering.call("*", lowers(items, 1));
			case "not":
				ClojureLowerUtil.isTrue(n == 1, "not takes one argument");
				LispSymbol notTemp = freshTemp();
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("LET"),
						ClojureLowerUtil.list(ClojureLowerUtil.list(notTemp, lower(items.get(1)))),
						booleanAnswer(isFalsey(notTemp)));
			case "str":
				return ClojureStringLowering.strCall(this, items);
			case "pr-str":
				return ClojureStringLowering.prStrCall(this, items);
			case "print-str":
				return ClojureStringLowering.printStrCall(this, items, false, false);
			case "prn-str":
				return ClojureStringLowering.printStrCall(this, items, true, true);
			case "println-str":
				return ClojureStringLowering.printStrCall(this, items, false, true);
			case "println":
				return ClojureStringLowering.printCall(this, items, true);
			case "print":
				return ClojureStringLowering.printCall(this, items, false);
			case "prn":
				return ClojureStringLowering.prCall(this, items, true);
			case "pr":
				return ClojureStringLowering.prCall(this, items, false);
			case "newline":
				// answers nil, like the oracle's (and every print verb's here)
				ClojureLowerUtil.isTrue(n == 0, "newline takes no argument");
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("princ"), LispString.literal("\n")), NIL_CONST);
			case "flush":
				ClojureLowerUtil.isTrue(n == 0, "flush takes no argument");
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"), ClojureLowerUtil
					.list(ClojureLowerUtil.sym("finish-output"), ClojureLowerUtil.sym("*STANDARD-OUTPUT*")), NIL_CONST);
			case "methods":
				return ClojureDispatchLowering.methodsOf(this, items);
			case "count":
				return ClojureCollectionLowering.countOf(this, items);
			case "seq":
				ClojureLowerUtil.isTrue(items.size() == 2, "seq takes one collection");
				return ClojureSeqLowering.seqForm(this, lower(items.get(1)));
			case "first":
				ClojureLowerUtil.isTrue(items.size() == 2, "first takes one collection");
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("car"),
						ClojureSeqLowering.seqForm(this, lower(items.get(1))));
			case "rest":
				ClojureLowerUtil.isTrue(items.size() == 2, name + " takes one collection");
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("cdr"),
						ClojureSeqLowering.seqForm(this, lower(items.get(1))));
			case "next":
				ClojureLowerUtil.isTrue(items.size() == 2, name + " takes one collection");
				return ClojureSeqLowering.nextForm(this, lower(items.get(1)));
			case "cons":
				ClojureLowerUtil.isTrue(items.size() == 3, "cons takes an item and a collection");
				return ClojureLoopLowering.consForm(this, lower(items.get(1)), lower(items.get(2)));
			case "empty?":
				return booleanAnswer(ClojureCollectionLowering.emptyOf(this, items));
			case "nil?":
				return booleanAnswer(plain("null", items));
			case "some?":
				ClojureLowerUtil.isTrue(n == 1, "some? takes one argument");
				return booleanAnswer(ClojureLowerUtil.list(ClojureLowerUtil.sym("not"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), lower(items.get(1)))));
			case "even?":
				return booleanAnswer(plain("evenp", items));
			case "odd?":
				return booleanAnswer(plain("oddp", items));
			case "zero?":
				return booleanAnswer(ClojureDecimalLowering.call("zerop", lowers(items, 1)));
			case "pos?":
				return booleanAnswer(ClojureDecimalLowering.call("plusp", lowers(items, 1)));
			case "neg?":
				return booleanAnswer(ClojureDecimalLowering.call("minusp", lowers(items, 1)));
			case "false?":
				ClojureLowerUtil.isTrue(n == 1, "false? takes one argument");
				return booleanAnswer(
						ClojureLowerUtil.list(ClojureLowerUtil.sym("EQ"), lower(items.get(1)), this.falseVariable));
			case "true?":
				ClojureLowerUtil.isTrue(n == 1, "true? takes one argument");
				return booleanAnswer(
						ClojureLowerUtil.list(ClojureLowerUtil.sym("EQ"), lower(items.get(1)), TRUE_CONST));
			case "boolean?":
				ClojureLowerUtil.isTrue(n == 1, "boolean? takes one argument");
				LispSymbol booleanTemp = freshTemp();
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("LET"),
						ClojureLowerUtil.list(ClojureLowerUtil.list(booleanTemp, lower(items.get(1)))),
						booleanAnswer(ClojureLowerUtil.list(ClojureLowerUtil.sym("OR"),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("EQ"), booleanTemp, TRUE_CONST),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("EQ"), booleanTemp, this.falseVariable))));
			case "vector":
				// (vector) is the oracle's [] constant; a non-empty call builds a fresh
				// one
				return n == 0 ? ClojureCollectionLowering.EMPTY_VECTOR : plain("vector", items);
			case "make-array":
				return ClojureInteropLowering.makeArrayOf(this, items);
			case "aget":
				return ClojureBytesLowering.agetOf(this, items);
			case "aset":
				return ClojureBytesLowering.asetOf(this, items);
			case "alength":
				return ClojureBytesLowering.alengthOf(this, items);
			case "vector?":
				// a string is a CL vector but no Clojure vector, like the oracle
				ClojureLowerUtil.isTrue(n == 1, "vector? takes one argument");
				LispSymbol vectorTemp = freshTemp();
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("LET"),
						ClojureLowerUtil.list(ClojureLowerUtil.list(vectorTemp, lower(items.get(1)))),
						booleanAnswer(vectorRaw(vectorTemp)));
			default:
				return builtinSequences(name, items, n);
		}
	}

	/**
	 * The sequence and collection verbs, sliced out of {@link #builtin}: the dispatcher
	 * had crossed HotSpot's {@code HugeMethodLimit} again, and it runs per call form, so
	 * it must stay JIT-compilable. Null when the name is none of them, like
	 * {@code builtin}.
	 */
	@Nullable LispVal builtinSequences(String name, List<LispVal> items, int n) {
		switch (name) {
			case "map":
				ClojureLowerUtil.isTrue(n >= 2, "map takes a function and collections");
				return ClojureSeqLowering.mapForm(this, ClojureBindingLowering.realFnValue(this, items.get(1)),
						verbCollections(items.get(1), items, 2));
			case "filter":
				ClojureLowerUtil.isTrue(n == 2, "filter takes a predicate and a collection");
				return ClojureSeqLowering.filterForm(this, ClojureBindingLowering.realFnValue(this, items.get(1)),
						verbCollections(items.get(1), items, 2).get(0));
			case "reduce":
				ClojureLowerUtil.isTrue(n == 2 || n == 3,
						"reduce takes a function, an optional value and a collection");
				if (n == 2) {
					return ClojureSeqLowering.reduceForm(this, ClojureBindingLowering.realFnValue(this, items.get(1)),
							lower(items.get(2)), null);
				}
				LispVal reduceFn = ClojureBindingLowering.realFnValue(this, items.get(1));
				LispVal reduceInit = lower(items.get(2));
				return ClojureSeqLowering.reduceForm(this, reduceFn, lower(items.get(3)), reduceInit);
			case "apply":
				return ClojureSeqLowering.applyOf(this, items);
			case "concat":
				if (items.size() == 1) {
					return NIL_CONST;
				}
				return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-CONCAT"),
						ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), lowers(items, 1)));
			case "take":
				return ClojureSeqLowering.takeOf(this, items);
			case "drop":
				return ClojureSeqLowering.dropOf(this, items);
			case "range":
				return ClojureLazyLowering.rangeOf(this, items);
			case "dorun":
				return ClojureLazyLowering.dorunOf(this, items);
			case "doall":
				return ClojureLazyLowering.doallOf(this, items);
			case "gensym":
				return ClojureMacroLowering.gensymOf(this, items);
			case "eval":
				return ClojureMacroLowering.evalCall(this, items);
			case "resolve":
				return ClojureVarLowering.resolveOf(this, items);
			case "ns-resolve":
				return ClojureVarLowering.nsResolveOf(this, items);
			case "macroexpand-1":
				ClojureLowerUtil.isTrue(n == 1, "macroexpand-1 takes one form");
				return ClojureMacroLowering.macroexpandCall(this, ClojureMacroLowering.MACROEXPAND_1,
						lower(items.get(1)));
			case "macroexpand":
				ClojureLowerUtil.isTrue(n == 1, "macroexpand takes one form");
				return ClojureMacroLowering.macroexpandCall(this, ClojureMacroLowering.MACROEXPAND,
						lower(items.get(1)));
			case "assoc":
				return ClojureCollectionLowering.assocOf(this, items);
			case "dissoc":
				return ClojureCollectionLowering.dissocOf(this, items);
			case "get":
				return ClojureCollectionLowering.getOf(this, items);
			case "contains?":
				return ClojureCollectionLowering.containsOf(this, items);
			case "subs":
				return ClojureStringLowering.subsOf(this, items);
			case "keep":
				ClojureLowerUtil.isTrue(n == 2, "keep takes a function and a collection");
				return ClojureFilterLowering.keepForm(this, ClojureBindingLowering.realFnValue(this, items.get(1)),
						verbCollections(items.get(1), items, 2).get(0));
			case "keep-indexed":
				ClojureLowerUtil.isTrue(n == 2, "keep-indexed takes a function and a collection");
				return ClojureFilterLowering.indexedForm(this, ClojureBindingLowering.realFnValue(this, items.get(1)),
						verbCollections(items.get(1), items, 2).get(0), true);
			case "map-indexed":
				ClojureLowerUtil.isTrue(n == 2, "map-indexed takes a function and a collection");
				return ClojureFilterLowering.indexedForm(this, ClojureBindingLowering.realFnValue(this, items.get(1)),
						verbCollections(items.get(1), items, 2).get(0), false);
			case "every?":
				ClojureLowerUtil.isTrue(n == 2, "every? takes a predicate and a collection");
				return ClojureFilterLowering.everyForm(this, ClojureBindingLowering.fnArg(this, items.get(1)),
						ClojureSeqLowering.seqForm(this, lower(items.get(2))));
			case "some":
				ClojureLowerUtil.isTrue(n == 2, "some takes a predicate and a collection");
				return ClojureFilterLowering.someForm(this, ClojureBindingLowering.fnArg(this, items.get(1)),
						ClojureSeqLowering.seqForm(this, lower(items.get(2))));
			case "remove":
				ClojureLowerUtil.isTrue(n == 2, "remove takes a predicate and a collection");
				return ClojureFilterLowering.removeForm(this, ClojureBindingLowering.realFnValue(this, items.get(1)),
						verbCollections(items.get(1), items, 2).get(0));
			case "distinct":
				ClojureLowerUtil.isTrue(n == 1, "distinct takes one collection");
				return ClojureFilterLowering.distinctForm(lower(items.get(1)));
			case "partition":
				return ClojureFilterLowering.partitionOf(this, items);
			case "take-while":
				ClojureLowerUtil.isTrue(n == 2, "take-while takes a predicate and a collection");
				return ClojureFilterLowering.takeWhileForm(this, ClojureBindingLowering.realFnValue(this, items.get(1)),
						lower(items.get(2)));
			case "drop-while":
				ClojureLowerUtil.isTrue(n == 2, "drop-while takes a predicate and a collection");
				return ClojureFilterLowering.dropWhileForm(this, ClojureBindingLowering.realFnValue(this, items.get(1)),
						lower(items.get(2)));
			case "interleave":
				return ClojureFilterLowering.interleaveOf(this, items);
			case "interpose":
				ClojureLowerUtil.isTrue(n == 2, "interpose takes a separator and a collection");
				return ClojureFilterLowering.interposeForm(lower(items.get(1)), lower(items.get(2)));
			case "zipmap":
				ClojureLowerUtil.isTrue(n == 2, "zipmap takes keys and values");
				return ClojureFilterLowering.zipmapForm(this, ClojureSeqLowering.seqForm(this, lower(items.get(1))),
						ClojureSeqLowering.seqForm(this, lower(items.get(2))));
			case "group-by":
				ClojureLowerUtil.isTrue(n == 2, "group-by takes a function and a collection");
				return ClojureFilterLowering.groupByForm(this, ClojureBindingLowering.fnArg(this, items.get(1)),
						ClojureSeqLowering.reducedAllForm(this, lower(items.get(2))));
			case "sort":
				return ClojureFilterLowering.sortOf(this, items);
			case "sort-by":
				return ClojureFilterLowering.sortByOf(this, items);
			case "last":
				ClojureLowerUtil.isTrue(n == 1, "last takes one collection");
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("car"), ClojureLowerUtil
					.list(ClojureLowerUtil.sym("last"), ClojureSeqLowering.seqAllForm(this, lower(items.get(1)))));
			case "butlast":
				ClojureLowerUtil.isTrue(n == 1, "butlast takes one collection");
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("butlast"),
						ClojureSeqLowering.seqAllForm(this, lower(items.get(1))));
			case "second":
				ClojureLowerUtil.isTrue(n == 1, "second takes one collection");
				return ClojureSeqLowering.secondForm(lower(items.get(1)));
			default:
				return builtinFunctions(name, items, n);
		}
	}

	/**
	 * The function-combinator, type and I/O verbs, sliced out of {@link #builtin} for the
	 * same reason as {@link #builtinSequences}; ends in {@link #builtinConvenience}.
	 */
	@Nullable LispVal builtinFunctions(String name, List<LispVal> items, int n) {
		switch (name) {
			case "update":
				return ClojureUpdateLowering.updateOf(this, items);
			case "update-in":
				return ClojureUpdateLowering.updateInOf(this, items);
			case "assoc-in":
				return ClojureUpdateLowering.assocInOf(this, items);
			case "get-in":
				return ClojureUpdateLowering.getInOf(this, items);
			case "select-keys":
				ClojureLowerUtil.isTrue(n == 2, "select-keys takes a map and keys");
				return ClojureUpdateLowering.selectKeysForm(this, lower(items.get(1)),
						ClojureSeqLowering.seqAllForm(this, lower(items.get(2))));
			case "merge-with":
				return ClojureUpdateLowering.mergeWithOf(this, items);
			case "into":
				return ClojureUpdateLowering.intoOf(this, items);
			case "frequencies":
				ClojureLowerUtil.isTrue(n == 1, "frequencies takes one collection");
				return ClojureUpdateLowering.frequenciesForm(this,
						ClojureSeqLowering.reducedAllForm(this, lower(items.get(1))));
			case "comp":
				return ClojureFnLowering.compOf(this, items);
			case "partial":
				ClojureLowerUtil.isTrue(n >= 1, "partial takes a function and arguments");
				return ClojureFnLowering.partialForm(this, ClojureBindingLowering.fnArg(this, items.get(1)),
						lowers(items, 2));
			case "complement":
				ClojureLowerUtil.isTrue(n == 1, "complement takes one function");
				return ClojureFnLowering.complementForm(this, ClojureBindingLowering.fnArg(this, items.get(1)));
			case "constantly":
				ClojureLowerUtil.isTrue(n == 1, "constantly takes one value");
				return ClojureFnLowering.constantlyForm(this, lower(items.get(1)));
			case "identity":
				ClojureLowerUtil.isTrue(n == 1, "identity takes one value");
				return lower(items.get(1));
			case "memoize":
				ClojureLowerUtil.isTrue(n == 1, "memoize takes one function");
				return ClojureFnLowering.memoizeForm(this, ClojureBindingLowering.fnArg(this, items.get(1)));
			case "trampoline":
				ClojureLowerUtil.isTrue(n >= 1, "trampoline takes a function and arguments");
				return ClojureFnLowering.trampolineForm(this, ClojureBindingLowering.fnArg(this, items.get(1)),
						ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), lowers(items, 2)));
			case "string?":
				ClojureLowerUtil.isTrue(n == 1, "string? takes one value");
				return booleanAnswer(plain("stringp", items));
			case "symbol?":
				ClojureLowerUtil.isTrue(n == 1, "symbol? takes one value");
				return booleanAnswer(ClojureFnLowering.symbolRaw(this, lower(items.get(1))));
			case "instance?":
				return ClojureDispatchLowering.instanceOf(this, items);
			case "class":
				ClojureLowerUtil.isTrue(n == 1, "class takes one value");
				return ClojureDispatchLowering.classForm(this, lower(items.get(1)));
			case "spit":
				if (n > 2 && ClojureIoLowering.namesEncoding(items, 3)) {
					return ClojureIoLowering.spitWithOptions(this, items);
				}
				return ClojureStringLowering.spitOf(this, items);
			case "slurp":
				ClojureLowerUtil.isTrue(n >= 1, "slurp takes a path and options");
				readsUrlOf(items.get(1));
				if (n > 1) {
					return ClojureIoLowering.slurpWithOptions(this, items);
				}
				return ClojureStringLowering.slurpForm(this, lower(items.get(1)));
			case "line-seq":
				ClojureLowerUtil.isTrue(n == 1, "line-seq takes one path or reader");
				return ClojureStringLowering.lineSeqForm(this, lower(items.get(1)));
			case "format":
				return ClojureFormatLowering.formatOf(this, items);
			case "file-seq":
				return ClojureIoLowering.fileSeqOf(this, items);
			case "keys":
				return ClojureCollectionLowering.keysOf(this, items);
			case "vals":
				return ClojureCollectionLowering.valsOf(this, items);
			case "merge":
				return ClojureCollectionLowering.mergeOf(this, items);
			case "conj":
				return ClojureCollectionLowering.conjOf(this, items);
			case "disj":
				return ClojureCollectionLowering.disjOf(this, items);
			case "set":
				return ClojureCollectionLowering.setOf(this, items);
			case "hash-map":
				return ClojureCollectionLowering.mapConstructorOf(this, items, "hash-map");
			case "array-map":
				return ClojureCollectionLowering.mapConstructorOf(this, items, "array-map");
			case "lazy-seq":
				return capturingMutableFields(() -> ClojureLazyLowering.lazySeqOf(this, items));
			case "lazy-cat":
				return ClojureLazyLowering.lazyCatOf(this, items);
			case "repeat":
				return ClojureLazyLowering.repeatOf(this, items);
			case "cycle":
				ClojureLowerUtil.isTrue(n == 1, "cycle takes one collection");
				return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-CYCLE"), lower(items.get(1)));
			case "repeatedly":
				return ClojureLazyLowering.repeatedlyOf(this, items);
			case "iterate":
				ClojureLowerUtil.isTrue(n == 2, "iterate takes a function and a value");
				return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-ITERATE"),
						ClojureBindingLowering.realFnValue(this, items.get(1)), lower(items.get(2)));
			case "future":
				return ClojureFutureLowering.futureOf(this, items);
			case "delay":
				return capturingMutableFields(() -> ClojureLazyLowering.delayOf(this, items));
			case "force":
				ClojureCoreLowering.arity(name, n, 1, 1);
				return ClojureLowerUtil.list(new LispSymbol(ClojureLazyLowering.FORCE), lower(items.get(1)));
			case "promise":
				return ClojureFutureLowering.promiseOf(this, items);
			case "deliver":
				return ClojureFutureLowering.deliverOf(this, items);
			default:
				return builtinConvenience(name, items, n);
		}
	}

	/**
	 * The core convenience fns, sliced out of {@link #builtin}: that dispatcher had
	 * crossed HotSpot's {@code HugeMethodLimit} (like the backend
	 * {@code compileConsLocated} slices before it), so these names dispatch through one
	 * more call -- null when the name is none of them, like {@code builtin} itself.
	 */
	@Nullable LispVal builtinConvenience(String name, List<LispVal> items, int n) {
		switch (name) {
			case "mapv":
				return ClojureFilterLowering.mapvOf(this, items);
			case "filterv":
				ClojureLowerUtil.isTrue(n == 2, "filterv takes a predicate and a collection");
				return ClojureFilterLowering.filtervForm(this, ClojureBindingLowering.realFnValue(this, items.get(1)),
						lower(items.get(2)));
			case "mapcat":
				return ClojureFilterLowering.mapcatOf(this, items);
			case "ffirst":
				ClojureLowerUtil.isTrue(n == 1, "ffirst takes one collection");
				return ClojureFilterLowering.ffirstForm(this, ClojureSeqLowering.seqForm(this, lower(items.get(1))));
			case "nfirst":
				ClojureLowerUtil.isTrue(n == 1, "nfirst takes one collection");
				return ClojureFilterLowering.nfirstForm(this, ClojureSeqLowering.seqForm(this, lower(items.get(1))));
			case "fnext":
				ClojureCoreLowering.arity(name, n, 1, 1);
				return ClojureFilterLowering.fnextForm(this, ClojureSeqLowering.seqForm(this, lower(items.get(1))));
			case "nnext":
				ClojureCoreLowering.arity(name, n, 1, 1);
				return ClojureFilterLowering.nnextForm(this, ClojureSeqLowering.seqForm(this, lower(items.get(1))));
			case "boolean":
				ClojureLowerUtil.isTrue(n == 1, "boolean takes one value");
				return ClojureFnLowering.booleanForm(this, lower(items.get(1)));
			case "char":
				ClojureLowerUtil.isTrue(n == 1, "char takes one value");
				return ClojureFnLowering.charForm(this, lower(items.get(1)));
			case "name":
				ClojureLowerUtil.isTrue(n == 1, "name takes one value");
				return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-NAME"), lower(items.get(1)));
			case "namespace":
				ClojureLowerUtil.isTrue(n == 1, "namespace takes one value");
				return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-NAMESPACE"), lower(items.get(1)));
			case "keyword":
				return ClojureFnLowering.keywordOf(this, items);
			case "symbol":
				return ClojureFnLowering.symbolOf(this, items);
			case "assert":
				return ClojureFnLowering.assertOf(this, items);
			case "rand":
				return ClojureFnLowering.randOf(this, items);
			case "rand-int":
				ClojureLowerUtil.isTrue(n == 1, "rand-int takes one bound");
				return ClojureFnLowering.randIntForm(this, lower(items.get(1)));
			case "rand-nth":
				ClojureLowerUtil.isTrue(n == 1, "rand-nth takes one collection");
				return ClojureFnLowering.randNthForm(this, lower(items.get(1)));
			case "shuffle":
				ClojureLowerUtil.isTrue(n == 1, "shuffle takes one collection");
				return ClojureFnLowering.shuffleForm(this, lower(items.get(1)));
			case "vec":
				return ClojureCollectionLowering.vecOf(this, items);
			case "fn?":
				ClojureLowerUtil.isTrue(n == 1, "fn? takes one argument");
				return booleanAnswer(plain("functionp", items));
			default:
				LispVal predicate = ClojurePredicateLowering.callOf(this, name, items);
				if (predicate != null) {
					return predicate;
				}
				LispVal sorted = ClojureSortedLowering.callOf(this, name, items);
				if (sorted != null) {
					return sorted;
				}
				LispVal core = ClojureCoreLowering.callOf(this, name, items);
				if (core != null) {
					return core;
				}
				LispVal transientCall = ClojureTransientLowering.callOf(this, name, items);
				return transientCall != null ? transientCall : ClojureTransducerLowering.callOf(this, name, items);
		}
	}

	/** The worker answering a core name's program-wide value ({@link #sharedValue}). */
	static final String SHARED_VALUE = "RONTOLISP::%CLOJURE-SHARED-VALUE";

	/**
	 * The program-wide value of a core name whose value is site-independent (a predicate,
	 * {@code not}, {@code boolean}): one call to the
	 * {@code rontolisp::%clojure-shared-value} worker, which stores the value on first
	 * use and answers the stored object after, so two references to one core name
	 * evaluate to one object -- {@code =} and {@code identical?}, like the oracle's var
	 * roots, and usable as a map key (malli's registry keys its schemas by their
	 * predicate values). A fresh lambda per site used to make two references distinct
	 * objects, which identity equality (f85) then told apart. The worker and its table
	 * live per environment (the program's library, the macro-time runtime), so macro-time
	 * evaluation shares macro-time-wide. Only rows whose body closes over nothing but its
	 * parameters may come here; a parameterized value (a keyword's lookup) keeps its own
	 * lambda, which compares as its value anyway. Every other site-independent core value
	 * reaches this through {@link #sharedCoreValue}. A snapshotting name
	 * ({@link #UNSHARED_VALUES}) reaches this through {@link #sharedCoreValue} too, with
	 * a cell of its own per snapshot ({@link #snapshotDigest}).
	 * @param name the Clojure name, or the name plus its snapshot digest for a
	 * snapshotting one
	 * @param lambda the one-argument value form, built as before
	 * @return the shared-value call
	 */
	LispVal sharedValue(String name, LispVal lambda) {
		return ClojureLowerUtil.list(new LispSymbol(SHARED_VALUE), LispString.literal(name),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(), lambda));
	}

	/**
	 * Names whose value closes over lower-time state that still evolves while the program
	 * lowers, so each snapshot keeps a cell of its own in the
	 * {@code rontolisp::%clojure-shared-value} table: {@code the-ns}, {@code find-ns} and
	 * {@code ns-name} close over the namespaces known where the reference stands,
	 * {@code all-ns} over the same set, {@code loaded-libs} over the libraries loaded so
	 * far, and {@code read} and {@code read-string} over the namespace and its aliases so
	 * far. Two references under one snapshot are one object -- {@code =} and
	 * {@code identical?}, like the oracle's var roots -- while references under different
	 * snapshots keep distinct objects, so a call through a value still reads the snapshot
	 * where the value was taken. Sharing them first-wins would answer a later call
	 * through an early value with the early snapshot, where today each site reads its
	 * own; reading the state at run time instead would move the calls' snapshots too, so
	 * each name keeps its per-site snapshot and only same-snapshot references share.
	 * {@code default-data-readers} is no snapshot at all -- its map always resolves the
	 * same two shipped reader vars -- so it shares one cell program-wide; as data it
	 * still compares by value.
	 */
	static final Set<String> UNSHARED_VALUES = Set.of("the-ns", "find-ns", "ns-name", "all-ns", "loaded-libs", "read",
			"read-string");

	/**
	 * A core name's value form shared program-wide, unless the form is already shared (a
	 * {@code %clojure-shared-value} call), already one object (a {@code function} of a
	 * library worker) or the name snapshots lower-time state ({@link #UNSHARED_VALUES}).
	 * A snapshotting name shares one cell per snapshot ({@link #snapshotDigest}): two
	 * references under one snapshot are one object, while references under different
	 * snapshots keep distinct objects, so no call through a value moves. The transducer
	 * widening ({@code filter}, {@code take}, ...) is shared with the verb: the whole
	 * widened form is wrapped, so the one-argument arity answers the same transducer from
	 * every site too. {@code class} and {@code type} handed the dispatch value of a
	 * {@code defmulti} answer a tag, so those sites share a cell of their own.
	 * @param name the Clojure name
	 * @param value the value form, widened where the name has a transducer arity
	 * @return the shared-value call, or the form itself
	 */
	LispVal sharedCoreValue(String name, LispVal value) {
		if (isSharedOrFunction(value)) {
			return value;
		}
		if (this.dispatchRole == ClojureDispatchLowering.Role.FUNCTION
				&& (name.equals("class") || name.equals("type"))) {
			// a cell of its own: this one answers a tag, and sharing the name would
			// store whichever site ran first for both uses
			return sharedValue(name + " (dispatch fn)", value);
		}
		if (UNSHARED_VALUES.contains(name)) {
			return sharedValue(name + "#" + snapshotDigest(name), value);
		}
		return sharedValue(name, value);
	}

	/**
	 * The digest of the lower-time state a snapshotting core value
	 * ({@link #UNSHARED_VALUES}) closes over where the reference stands: the known
	 * namespaces for the namespace verbs and {@code all-ns}, the loaded libraries for
	 * {@code loaded-libs}, the namespace and its aliases for the reading verbs. Two
	 * references digest alike exactly when their embedded snapshots answer alike, so
	 * sharing the digest's cell is unobservable except for the identity itself. The
	 * digest is FNV-1a over the canonical (sorted) state, so the lowered program is
	 * stable across runs.
	 * @param name the Clojure name
	 * @return the sixteen hex digits of the digest
	 */
	String snapshotDigest(String name) {
		String canonical = switch (name) {
			case "the-ns", "find-ns", "ns-name", "all-ns" -> String.join("\0", knownNamespaceNames());
			case "loaded-libs" -> String.join("\0", knownLoadedLibNames());
			case "read", "read-string" -> {
				StringBuilder state = new StringBuilder(this.currentNs);
				for (Map.Entry<String, String> alias : new java.util.TreeMap<>(ns().aliases).entrySet()) {
					state.append('\0').append(alias.getKey()).append('\0').append(alias.getValue());
				}
				yield state.toString();
			}
			default -> throw new IllegalArgumentException("no snapshot state for " + name);
		};
		long hash = 0xcbf29ce484222325L;
		for (int i = 0; i < canonical.length(); i++) {
			hash ^= canonical.charAt(i);
			hash *= 0x100000001b3L;
		}
		return String.format("%016x", hash);
	}

	/**
	 * Whether the value form is already one object program-wide: a
	 * {@code rontolisp::%clojure-shared-value} call, or a {@code function} of a library
	 * worker.
	 */
	static boolean isSharedOrFunction(LispVal value) {
		List<LispVal> items = ClojureLowerUtil.items(value);
		if (items == null || items.isEmpty() || !(items.get(0) instanceof LispSymbol head)) {
			return false;
		}
		return head.name().equals(SHARED_VALUE) || head.name().equalsIgnoreCase("function");
	}

	/**
	 * A builtin as a function value: a lambda with the Clojure argument order and the
	 * Clojure coercions, so {@code (map inc ...)} runs what a call would run. Only the
	 * builtins whose call lowering is more than a direct Common Lisp call need an entry
	 * here -- a direct call's {@code #'name} in {@link #builtinValue} already answers the
	 * same function. Null when the name has no value form.
	 * @param name the Clojure name
	 * @return the lambda, or null
	 */
	@Nullable LispVal valueOf(String name) {
		return switch (name) {
			case "inc", "dec" -> ClojureFnLowering.incValue(this, name);
			case "inc'", "dec'" -> ClojureFnLowering.incValue(this, name.equals("inc'") ? "inc" : "dec");
			case "default-data-readers" -> ClojureDataReaders.defaults(this);
			case "=" -> ClojureLowerUtil.list(ClojureLowerUtil.sym("function"),
					new LispSymbol("RONTOLISP::%CLOJURE-EQUAL-VALUES"));
			case "not=" -> notEqualValue();
			case "==" -> comparisonValue("=");
			case "<", ">", "<=", ">=" -> comparisonValue(name);
			case "vector?" -> sharedValue("vector?", ClojureFnLowering.predValue(this, ClojureLowering::vectorRaw));
			case "fn?" -> sharedValue("fn?", ClojureFnLowering.predValue(this,
					x -> ClojureLowerUtil.list(ClojureLowerUtil.sym("functionp"), x)));
			case "str" -> ClojureStringLowering.strValue(this);
			case "pr-str" -> ClojureStringLowering.prStrValue(this);
			case "print-str" -> ClojureStringLowering.printStrValue(false, false);
			case "prn-str" -> ClojureStringLowering.printStrValue(true, true);
			case "println-str" -> ClojureStringLowering.printStrValue(false, true);
			case "seq" -> ClojureSeqLowering.seqValue(this);
			case "first" -> ClojureSeqLowering.firstValue(this);
			case "rest" -> ClojureSeqLowering.restValue(this);
			case "next" -> ClojureSeqLowering.nextValue(this);
			case "cons" -> ClojureSeqLowering.consValue(this);
			case "count" -> ClojureCollectionLowering.countValue(this);
			case "reverse" -> {
				LispSymbol coll = new LispSymbol(mangle("reverse-coll"));
				yield ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(coll),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("reverse"),
								ClojureSeqLowering.seqAllForm(this, coll)));
			}
			case "empty?" -> ClojureCollectionLowering.emptyValue(this);
			case "map" -> ClojureSeqLowering.mapValue(this);
			case "filter" -> ClojureSeqLowering.filterValue(this);
			case "reduce" -> ClojureSeqLowering.reduceValue(this);
			case "apply" -> ClojureSeqLowering.applyValue();
			case "format" -> ClojureFormatLowering.formatValue();
			case "concat" -> ClojureSeqLowering.concatValue(this);
			case "take" -> ClojureSeqLowering.takeValue(this);
			case "drop" -> ClojureSeqLowering.dropValue(this);
			case "repeat" -> ClojureLazyLowering.repeatValue(this);
			case "cycle" -> ClojureLazyLowering.cycleValue(this);
			case "iterate" -> ClojureLazyLowering.iterateValue(this);
			case "repeatedly" -> ClojureLazyLowering.repeatedlyValue(this);
			case "range" -> ClojureLazyLowering.rangeValue(this);
			case "dorun" -> ClojureLazyLowering.dorunValue(this);
			case "force" ->
				ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), new LispSymbol("RONTOLISP::%CLOJURE-FORCE-V"));
			case "doall" -> ClojureLazyLowering.doallValue(this);
			case "subs" -> ClojureStringLowering.subsValue(this);
			case "re-pattern" -> ClojureStringLowering.reValue(this, "re-pattern", List.of(1));
			case "re-matcher" -> ClojureStringLowering.reValue(this, "re-matcher", List.of(2));
			case "re-find" -> ClojureStringLowering.reValue(this, "re-find", List.of(1, 2));
			case "re-seq" -> ClojureStringLowering.reValue(this, "re-seq", List.of(2));
			case "re-matches" -> ClojureStringLowering.reValue(this, "re-matches", List.of(2));
			case "re-groups" -> ClojureStringLowering.reValue(this, "re-groups", List.of(1));
			case "boolean" -> sharedValue("boolean", ClojureFnLowering.booleanValue(this));
			case "char" -> ClojureFnLowering.charValue(this);
			case "name" -> ClojureFnLowering.nameValue(this);
			case "namespace" -> ClojureFnLowering.namespaceValue(this);
			case "keyword" -> ClojureFnLowering.keywordValue(this);
			case "symbol" -> ClojureFnLowering.symbolValue(this);
			case "rand" -> ClojureFnLowering.randValue(this);
			case "rand-int" -> ClojureFnLowering.randIntValue(this);
			case "rand-nth" -> ClojureFnLowering.randNthValue(this);
			case "shuffle" -> ClojureFnLowering.shuffleValue(this);
			case "update" -> ClojureUpdateLowering.updateValue(this);
			case "update-in" -> ClojureUpdateLowering.updateInValue(this);
			case "assoc-in" -> ClojureUpdateLowering.assocInValue(this);
			case "get-in" -> ClojureUpdateLowering.getInValue(this);
			case "select-keys" -> ClojureUpdateLowering.selectKeysValue(this);
			case "merge-with" -> ClojureUpdateLowering.mergeWithValue(this);
			case "into" -> ClojureUpdateLowering.intoValue(this);
			case "frequencies" -> ClojureUpdateLowering.frequenciesValue(this);
			case "keys" -> ClojureCollectionLowering.keysValue(this);
			case "vals" -> ClojureCollectionLowering.valsValue(this);
			case "assoc" -> ClojureCollectionLowering.assocValue(this);
			case "dissoc" -> ClojureCollectionLowering.dissocValue(this);
			case "get" -> ClojureCollectionLowering.getValue(this);
			case "contains?" -> ClojureCollectionLowering.containsValue(this);
			case "merge" -> ClojureCollectionLowering.mergeValue(this);
			case "conj" -> ClojureCollectionLowering.conjValue(this);
			case "disj" -> ClojureCollectionLowering.disjValue(this);
			case "set" -> ClojureCollectionLowering.setValue(this);
			case "hash-map" -> ClojureCollectionLowering.mapConstructorValue(this, "hash-map");
			case "array-map" -> ClojureCollectionLowering.mapConstructorValue(this, "array-map");
			case "vec" -> ClojureCollectionLowering.vecValue(this);
			case "vector" ->
				ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), new LispSymbol("RONTOLISP::%CLOJURE-VECTOR"));
			case "comp" -> ClojureFnLowering.compValue(this);
			case "partial" -> ClojureFnLowering.partialValue(this);
			case "complement" -> ClojureFnLowering.complementValue(this);
			case "constantly" -> ClojureFnLowering.constantlyValue(this);
			case "identity" -> ClojureFnLowering.identityValue(this);
			case "memoize" -> ClojureFnLowering.memoizeValue(this);
			case "trampoline" -> ClojureFnLowering.trampolineValue(this);
			case "string?" -> sharedValue("string?", ClojureFnLowering.stringPredValue(this));
			case "symbol?" -> sharedValue("symbol?", ClojureFnLowering.symbolPredValue(this));
			case "class" -> ClojureDispatchLowering.classValue(this);
			case "spit" -> ClojureStringLowering.spitValue(this);
			case "slurp" -> ClojureStringLowering.slurpValue(this);
			case "line-seq" -> ClojureStringLowering.lineSeqValue(this);
			case "file-seq" -> ClojureIoLowering.fileSeqValue();
			case "odd?" -> sharedValue("odd?",
					ClojureFnLowering.predValue(this, x -> ClojureLowerUtil.list(ClojureLowerUtil.sym("oddp"), x)));
			case "even?" -> sharedValue("even?",
					ClojureFnLowering.predValue(this, x -> ClojureLowerUtil.list(ClojureLowerUtil.sym("evenp"), x)));
			case "zero?" -> sharedValue("zero?",
					ClojureFnLowering.predValue(this, x -> ClojureDecimalLowering.call("zerop", List.of(x))));
			case "pos?" -> sharedValue("pos?",
					ClojureFnLowering.predValue(this, x -> ClojureDecimalLowering.call("plusp", List.of(x))));
			case "neg?" -> sharedValue("neg?",
					ClojureFnLowering.predValue(this, x -> ClojureDecimalLowering.call("minusp", List.of(x))));
			case "nil?" -> sharedValue("nil?",
					ClojureFnLowering.predValue(this, x -> ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), x)));
			case "some?" -> sharedValue("some?", ClojureFnLowering.predValue(this, x -> ClojureLowerUtil
				.list(ClojureLowerUtil.sym("not"), ClojureLowerUtil.list(ClojureLowerUtil.sym("null"), x))));
			case "not" -> sharedValue("not", ClojureFnLowering.notValue(this));
			case "EMPTY-NODE" -> ClojureSeqLowering.emptyNodeValue();
			case "eval" -> ClojureMacroLowering.evalValue();
			case "gensym" -> ClojureMacroLowering.gensymValue(this);
			case "resolve" -> ClojureVarLowering.resolveValue();
			case "ns-resolve" -> ClojureVarLowering.nsResolveValue();
			case "macroexpand-1" -> ClojureMacroLowering.macroexpandValue(this, ClojureMacroLowering.MACROEXPAND_1);
			case "macroexpand" -> ClojureMacroLowering.macroexpandValue(this, ClojureMacroLowering.MACROEXPAND);
			case "refer" ->
				ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), new LispSymbol("RONTOLISP::%CLOJURE-REFER-V"));
			case "alias" ->
				ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), new LispSymbol("RONTOLISP::%CLOJURE-ALIAS-V"));
			case "ns-unmap" -> ClojureLowerUtil.list(ClojureLowerUtil.sym("function"),
					new LispSymbol("RONTOLISP::%CLOJURE-NS-UNMAP-V"));
			case "ns-unalias" -> ClojureLowerUtil.list(ClojureLowerUtil.sym("function"),
					new LispSymbol("RONTOLISP::%CLOJURE-NS-UNALIAS-V"));
			case "require" -> ClojureLowerUtil.list(ClojureLowerUtil.sym("function"),
					new LispSymbol("RONTOLISP::%CLOJURE-REQUIRE-V"));
			case "use" ->
				ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), new LispSymbol("RONTOLISP::%CLOJURE-USE-V"));
			case "in-ns" ->
				ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), new LispSymbol("RONTOLISP::%CLOJURE-IN-NS-V"));
			// the oracle's vars are unbound: their value is the unbound root
			case "unquote", "unquote-splicing" -> ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-UNBOUND"),
					LispString.literal(ClojureCoreNames.NAMESPACE + "/" + name));
			case "derive", "underive", "isa?", "parents", "ancestors", "descendants", "make-hierarchy" ->
				ClojureHierarchyLowering.valueOf(this, name);
			case "prefer-method" -> ClojureHierarchyLowering.preferMethodValue(this);
			case "prefers" -> ClojureCoreLowering.prefersValue(name);
			case "remove-all-methods" -> ClojureCoreLowering.removeAllMethodsValue(name);
			case "get-method" -> ClojureDispatchLowering.getMethodValue(this);
			case "remove-method" -> ClojureDispatchLowering.removeMethodValue();
			case "methods" -> ClojureDispatchLowering.methodsValue();
			case "instance?" -> ClojureDispatchLowering.instanceValue(this);
			case "satisfies?" -> ClojureProtocolLowering.satisfiesValue(this);
			case "extend" -> ClojureProtocolLowering.extendValue(this);
			case "aget", "alength", "aset" -> ClojureBytesLowering.valueOf(this, name);
			case "list*" -> ClojureLoopLowering.listStarValue(this);
			case "make-array" -> ClojureInteropLowering.makeArrayValue(this);
			case "load" -> ClojureNamespaceLowering.loadValue();
			case "newline" -> ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(),
					ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"),
							ClojureLowerUtil.list(ClojureLowerUtil.sym("princ"), LispString.literal("\n")), NIL_CONST));
			default -> {
				LispVal state = ClojureStateLowering.valueOf(this, name);
				if (state != null) {
					yield state;
				}
				LispVal filter = ClojureFilterLowering.valueOf(this, name);
				if (filter != null) {
					yield filter;
				}
				if (ClojureCoreNames.isMacro(name)) {
					// a core-macro name with no value arm answers the macro's function
					// as a value: its expander over (&form &env & args), shared per name
					// like every other site-independent value
					yield ClojureMacroLowering.coreMacroValue(this, name);
				}
				LispVal predicate = ClojurePredicateLowering.valueOf(this, name);
				if (predicate != null) {
					yield predicate;
				}
				LispVal sorted = ClojureSortedLowering.valueOf(name);
				if (sorted != null) {
					yield sorted;
				}
				LispVal core = ClojureCoreLowering.valueOf(this, name);
				if (core != null) {
					yield core;
				}
				LispVal transientValue = ClojureTransientLowering.valueOf(name);
				yield transientValue != null ? transientValue : ClojureTransducerLowering.valueOf(name);
			}
		};
	}

	/**
	 * One level of a {@code doseq}/{@code for} binding vector: a pattern over a
	 * collection plus the {@code :when}/{@code :while}/{@code :let} modifiers that follow
	 * it, in order.
	 */
	record SeqLevel(LispVal pattern, LispVal coll, List<SeqModifier> modifiers) {
	}

	/** One {@code :when}/{@code :while}/{@code :let} modifier and its datum. */
	record SeqModifier(String kind, LispVal datum) {
	}

	LispVal plain(String clName, List<LispVal> items) {
		return ClojureLowerUtil.cons(ClojureLowerUtil.sym(clName), lowers(items, 1));
	}

	/**
	 * A {@code +}, {@code -} or {@code *} call under {@code *unchecked-math*} as the
	 * lowering holds it where the call stands ({@link #uncheckedMath}), the oracle's
	 * compile-time read: false, the plain (decimal-aware) verb; true, the wrapping worker
	 * of the name ({@code %clojure-wrapping-+} ...), which wraps a 64-bit-integer sum,
	 * difference or product mod 2^64; unknown, the worker reading the flag as it runs
	 * ({@code %clojure-+} ...), which wraps while the flag is truthy. So test.check's
	 * SplittableRandom port wraps on whatever thread calls it, and code below no
	 * {@code set!} never wraps.
	 * @param name the Clojure name ({@code +}, {@code -} or {@code *})
	 * @param operands the lowered operands
	 * @return the call
	 */
	LispVal uncheckedMath(String name, List<LispVal> operands) {
		if (Boolean.FALSE.equals(this.uncheckedMath)) {
			return ClojureDecimalLowering.call(name, operands);
		}
		String prefix = "RONTOLISP::%CLOJURE-";
		if (Boolean.TRUE.equals(this.uncheckedMath)) {
			prefix += "WRAPPING-";
		}
		else {
			// read as the call runs: the flag's definition travels with the program
			this.usedSpecials.add("*unchecked-math*");
		}
		List<LispVal> out = new ArrayList<>();
		out.add(new LispSymbol(prefix + name.toUpperCase(java.util.Locale.ROOT)));
		out.addAll(operands);
		return ClojureLowerUtil.list(out);
	}

	/**
	 * Whether a top-level {@code set!} assigns {@code clojure.core/*unchecked-math*} (not
	 * a local or a program var spelled like it), which the forms lowered below it read
	 * ({@link #uncheckedMath}).
	 */
	boolean setsUncheckedMath(List<LispVal> items) {
		if (items.size() != 3 || !(ClojureLowerUtil.stripMeta(items.get(1)) instanceof LispSymbol target)) {
			return false;
		}
		String name = target.name();
		boolean programVar = !name.startsWith(ClojureCoreNames.PREFIX) && resolveVar(name) != null;
		return localKind(name) == null && !programVar
				&& "*unchecked-math*".equals(ClojureCoreSpecials.targetName(name));
	}

	List<LispVal> lowers(List<LispVal> items, int from) {
		List<LispVal> out = new ArrayList<>();
		for (int i = from; i < items.size(); i++) {
			out.add(lower(items.get(i)));
		}
		return out;
	}

	/**
	 * The collections of a lazy-or-strict verb over a function ({@code map},
	 * {@code filter}, {@code mapcat} ...), lowered from {@code from} on: each a lazy
	 * input when the function re-enters the definition the call stands in
	 * ({@link #reentersDefinition}), so the verb answers lazily, as the oracle's always
	 * does; else as the strict rule lowers them.
	 * @param fnDatum the verb's function, as written
	 * @param items the call's items
	 * @param from the index of the first collection
	 * @return the lowered collections
	 */
	List<LispVal> verbCollections(LispVal fnDatum, List<LispVal> items, int from) {
		List<LispVal> colls = lowers(items, from);
		if (!reentersDefinition(fnDatum)) {
			return colls;
		}
		List<LispVal> lazy = new ArrayList<>();
		for (LispVal coll : colls) {
			lazy.add(lazyInput(coll));
		}
		return lazy;
	}

	/**
	 * An already-lowered collection as a lazy input of a lazy-or-strict verb: itself when
	 * lazy, else a lazy seq over it ({@code %clojure-lazy-input}), the collection still
	 * evaluated where the call stands.
	 */
	static LispVal lazyInput(LispVal lowered) {
		return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-LAZY-INPUT"), lowered);
	}

	/**
	 * Whether a lazy-or-strict verb's function (or a {@code for}'s bindings and body)
	 * re-enters the definition the call stands in: the datum spells, outside a quote, the
	 * name of an enclosing {@code defn} or named function. Over a strict input such a
	 * verb would realize at once, and a recursion through it builds the whole recursive
	 * structure where the oracle's lazy verb builds what a consumer walks: test.check's
	 * {@code int-rose-tree}, {@code (core/map int-rose-tree (shrink-int value))}, whose
	 * shrink tree grows faster than any power of the value. A local spelled like the
	 * definition makes the verb lazy too, which only costs the laziness.
	 * @param datum the function datum, as written
	 * @return whether it names an enclosing definition
	 */
	boolean reentersDefinition(LispVal datum) {
		if (this.fnNames.isEmpty()) {
			return false;
		}
		Set<String> names = new HashSet<>();
		for (String enclosing : this.fnNames) {
			String self = enclosing.substring(enclosing.lastIndexOf('/') + 1);
			if (!self.isEmpty() && !self.equals("fn")) {
				names.add(self);
			}
		}
		// the outermost definition's qualified spelling
		names.add(this.fnNames.peekLast());
		return spellsAny(datum, names);
	}

	/** Whether a datum mentions a name outside a quote. */
	static boolean spells(LispVal datum, String name) {
		return spellsAny(datum, Set.of(name));
	}

	private static boolean spellsAny(LispVal datum, Set<String> names) {
		LispVal bare = ClojureLowerUtil.stripMeta(datum);
		if (bare instanceof LispSymbol symbol) {
			return names.contains(symbol.name());
		}
		List<LispVal> items = ClojureLowerUtil.items(bare);
		if (items == null || items.isEmpty() || ClojureLowerUtil.isSymbolNamed(items.get(0), "quote")) {
			return false;
		}
		for (LispVal item : items) {
			if (spellsAny(item, names)) {
				return true;
			}
		}
		return false;
	}

	LispVal bodyOf(List<LispVal> body) {
		List<LispVal> forms = ClojureStateLowering.frameThreadBindings(this,
				ClojureStateLowering.pairThreadBindings(this, body));
		if (forms.isEmpty()) {
			return NIL_CONST;
		}
		if (forms.size() == 1) {
			return lowerTailSlot(forms.get(0));
		}
		List<LispVal> out = new ArrayList<>();
		out.add(ClojureLowerUtil.sym("progn"));
		for (int i = 0; i < forms.size() - 1; i++) {
			out.add(lower(forms.get(i)));
		}
		out.add(lowerTailSlot(forms.get(forms.size() - 1)));
		return ClojureLowerUtil.list(out);
	}

	LispVal body(List<LispVal> items, int from) {
		if (from >= items.size()) {
			return NIL_CONST;
		}
		return bodyOf(items.subList(from, items.size()));
	}

	/** A namespace-qualified var: the namespace and the var it names. */
	record VarRef(String ns, String var) {
	}

	/**
	 * A {@code clojure.core/name} in value position: the core value of the name, never a
	 * program definition, library refer or class member of that spelling.
	 */
	LispVal coreValue(String name) {
		LispVal value = coreValueOrNull(name);
		if (value == null) {
			throw new LispReadException("unknown name: " + ClojureCoreNames.PREFIX + name);
		}
		return value;
	}

	/**
	 * A {@code clojure.core} special's value: its special variable, which the program
	 * then defines ({@link #usedSpecials}); the agent var needs the STM runtime.
	 */
	LispVal specialValue(ClojureCoreSpecials.Special special) {
		this.usedSpecials.add(special.name());
		if (special.name().equals("*agent*")) {
			this.usedStm = true;
		}
		return special.symbol();
	}

	/**
	 * A {@code clojure.core} special read as a value: {@link #specialValue}, or for a
	 * stream a call of its {@link ClojureCoreSpecials.Special#reader}, which answers a
	 * stream value where the variable holds the {@code t} designator. A binding or
	 * {@code set!} target stays the variable itself.
	 */
	LispVal specialRead(ClojureCoreSpecials.Special special) {
		LispVal variable = specialValue(special);
		return special.reader() == null ? variable : ClojureLowerUtil.list(special.reader());
	}

	/**
	 * {@link #coreValue}, or null for a core name with no value here (a macro, or a var
	 * the subset does not implement).
	 */
	@Nullable LispVal coreValueOrNull(String name) {
		switch (name) {
			case "nth":
				return sharedCoreValue(name, ClojureSeqLowering.nthValue(this));
			case "quot":
				return sharedCoreValue(name, ClojureSeqLowering.quotValue(this));
			default:
				break;
		}
		ClojureCoreSpecials.Special special = ClojureCoreSpecials.of(name);
		if (special != null) {
			return specialRead(special);
		}
		LispVal synth = valueOf(name);
		if (synth != null) {
			return sharedCoreValue(name, ClojureTransducerLowering.xformValue(this, name, synth));
		}
		String cl = builtinValue(name);
		if (cl == null) {
			return null;
		}
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), ClojureLowerUtil.sym(cl));
	}

	LispVal atom(LispVal form) {
		if (!(form instanceof LispSymbol s)) {
			return form; // numbers, strings, characters are self-evaluating
		}
		String name = s.name();
		switch (name) {
			case "nil":
				return NIL_CONST;
			case "true":
				return TRUE_CONST;
			case "false":
				return this.falseVariable;
			default:
				break;
		}
		if (name.startsWith(":")) {
			return ClojureCollectionLowering.keywordForm(ClojureCollectionLowering.resolveKeywordSpelling(this, name)); // a
																														// keyword
																														// is
																														// its
			// spelling,
			// case-preserved
		}
		if (name.startsWith("#:")) {
			// a gensym a macro expansion returned: uninterned, so it lowers to
			// itself instead of mangling behind the prefix -- but one naming a
			// function (a fn's self name, core.unify's var-unification fns) is
			// the function cell in value position, like any function name, so
			// the labels expansion rewrites it to the shared cell, and one naming
			// no local but a var (a def of it, a macro body's intern) reads the
			// var below
			if (isFunction(name)) {
				return functionValue(name);
			}
			if (isLocal(name) || resolveVar(name) == null) {
				return s;
			}
		}
		if (this.clojureScript && !known(name)) {
			// a ClojureScript port's cljs.core/, js/ and Math/ names
			LispVal port = ClojureScriptPort.value(this, name);
			if (port != null) {
				return port;
			}
		}
		String core = coreSpelling(name);
		if (core == null) {
			core = renamedCore(name);
		}
		if (core != null) {
			// clojure.core/name: the core value whatever the program defines under
			// that name
			return coreValue(core);
		}
		ClojureCoreSpecials.Special special = ClojureCoreSpecials.of(name);
		if (special != null && !isLocal(name) && resolveVar(name) == null) {
			// a clojure.core special no program var claims: its special variable
			return specialRead(special);
		}
		if ((name.equals("&env") || name.equals("&form")) && this.macroBodyDepth > 0) {
			// a macro body's implicit arguments: the call's locals and the call itself,
			// which the expansion binds (ClojureMacroLowering.expandMacro)
			this.macroReadsEnv = true;
			return new LispSymbol(
					name.equals("&env") ? ClojureMacroLowering.MACRO_ENV : ClojureMacroLowering.MACRO_FORM);
		}
		if (!known(name)) {
			if (name.equals("nth")) {
				return sharedCoreValue(name, ClojureSeqLowering.nthValue(this));
			}
			if (name.equals("quot")) {
				return sharedCoreValue(name, ClojureSeqLowering.quotValue(this));
			}
			LispVal portless = ClojureScriptPort.missingVarValue(this, name);
			if (portless != null) {
				return portless;
			}
			ClojureNamespaceLowering.refuseMissingVar(this, name);
			VarRef qualified = ClojureNamespaceLowering.resolveQualified(this, name);
			if (qualified == null) {
				qualified = ClojureNamespaceLowering.libraryRefer(this, name);
			}
			if (qualified != null) {
				return ClojureNamespaceLowering.namespaceValue(this, qualified);
			}
			LispVal synth = valueOf(name);
			if (synth != null) {
				return sharedCoreValue(name, ClojureTransducerLowering.xformValue(this, name, synth));
			}
			String cl = builtinValue(name);
			if (cl == null) {
				LispVal member = ClojureInteropLowering.interopValue(this, name);
				if (member != null) {
					return member;
				}
				LispVal classValue = ClojureInteropLowering.classValue(this, name);
				if (classValue != null) {
					return classValue;
				}
				LispVal typeTag = ClojureProtocolLowering.typeTagValue(this, name);
				if (typeTag != null) {
					return typeTag;
				}
				LispVal iface = ClojureProtocolLowering.interfaceValue(this, name);
				if (iface != null) {
					return iface;
				}
				LispVal langKeyword = ClojureValueClasses.classKeyword(this, name);
				if (langKeyword != null) {
					return langKeyword;
				}
				throw new LispReadException("unknown name: " + name);
			}
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), ClojureLowerUtil.sym(cl));
		}
		if (isMacro(name)) {
			throw new LispReadException(name + " is a macro, not a function");
		}
		String either = eitherCell(name);
		if (either != null) {
			return ClojureVarLowering.rootInEither(this, either);
		}
		if (isFunction(name)) {
			return functionValue(name);
		}
		noteDeclaredRootRead(name);
		return symOf(name);
	}

	/** A function in a value position: a local one itself, a var's root. */
	private LispVal functionValue(String name) {
		LispSymbol cell = symOf(name);
		return isLocal(name) ? ClojureLowerUtil.list(ClojureLowerUtil.sym("function"), cell)
				: ClojureRoots.rootOf(this, cell);
	}

	/**
	 * Records a read of the value cell of a name only declared so far: a {@code defn}
	 * lowered later (one a macro's expansion holds, which the pre-scan never sees, like
	 * datascript's {@code defn+}) then stores its function there too, as the oracle's
	 * {@code defn} binds the declared var's root, so the read lowered here reaches it.
	 * @param name the name read
	 */
	void noteDeclaredRootRead(String name) {
		if (isDeclaredOnly(name)) {
			String key = resolveVar(name);
			if (key != null) {
				this.declaredRootReads.add(key);
			}
		}
	}

	/**
	 * Whether the bound value is a Clojure vector: a CL vector that is no string, or a
	 * record, deftype or reify implementing {@code IPersistentVector} (a disjunct a
	 * program storing no such row sheds, {@link ClojureArms.Family#PERSISTENT_VECTOR}).
	 */
	static LispVal vectorRaw(LispVal bound) {
		LispVal vector = ClojureLowerUtil.list(ClojureLowerUtil.sym("AND"),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("VECTORP"), bound), ClojureLowerUtil
					.list(ClojureLowerUtil.sym("NOT"), ClojureLowerUtil.list(ClojureLowerUtil.sym("STRINGP"), bound)));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("OR"), vector,
				ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-IVECTOR-P"), bound));
	}

	/**
	 * {@code not=} as a value: the negated {@code =} over every argument, answering
	 * {@code T}-or-false.
	 */
	LispVal notEqualValue() {
		LispSymbol values = new LispSymbol(mangle("not=-values"));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(AMPERSAND_REST, values),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("if"), ClojureLowerUtil.list(ClojureLowerUtil.sym("eq"),
						ClojureLowerUtil.list(ClojureLowerUtil.sym("apply"),
								ClojureLowerUtil.list(ClojureLowerUtil.sym("function"),
										new LispSymbol("RONTOLISP::%CLOJURE-EQUAL-VALUES")),
								values),
						TRUE_CONST), this.falseVariable, TRUE_CONST));
	}

	/**
	 * A numeric comparison as a value ({@code ==}, {@code <}, {@code >}, {@code <=},
	 * {@code >=}): the Common Lisp function over every argument, answering
	 * {@code T}-or-false.
	 * @param clName the Common Lisp function
	 * @return the lambda
	 */
	LispVal comparisonValue(String clName) {
		LispSymbol values = new LispSymbol(mangle(clName + "-values"));
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("lambda"), ClojureLowerUtil.list(AMPERSAND_REST, values),
				booleanAnswer(ClojureLowerUtil.list(ClojureLowerUtil.sym("apply"),
						ClojureDecimalLowering.function(clName), values)));
	}

	/**
	 * The Common Lisp function a core name names as a value, or null: a numeric
	 * operator's decimal-aware helper, the operator itself once the decimal family folds
	 * ({@link ClojureDecimalLowering}).
	 */
	static @Nullable String builtinValue(String name) {
		return switch (name) {
			case "+", "-", "*", "/", "max", "min", "rem", "mod", "abs" -> ClojureDecimalLowering.helper(name).name();
			case "cons", "list", "expt", "apply", "=", "length", "car", "cdr", "equal", "evenp", "oddp", "zerop",
					"plusp", "minusp", "vector", "vectorp", "identity" ->
				name;
			case "+'" -> ClojureDecimalLowering.helper("+").name();
			case "-'" -> ClojureDecimalLowering.helper("-").name();
			case "*'" -> ClojureDecimalLowering.helper("*").name();
			case "gensym" -> "gensym";
			case "count" -> "length";
			case "first" -> "car";
			case "rest" -> "cdr";
			default -> null;
		};
	}

	LispVal quote(LispVal datum) {
		return quote(datum, false);
	}

	/**
	 * A datum as the value the oracle's reader answers for it, reader metadata
	 * ({@code (%with-meta form meta)}) included: what a quote answers and what a macro
	 * receives as an argument. A symbol carrying metadata is a fresh symbol carrying it,
	 * a collection takes it, as a map of data
	 * ({@link ClojureCoreLowering#quotedWithMeta}); a macro expansion decodes either back
	 * with it, so a mutable deftype field below a selecting macro (dynaload's
	 * {@code if-bb}) lowers with its {@code ^:volatile-mutable} flag intact.
	 * @param datum the datum
	 * @return the core form evaluating to the value
	 */
	LispVal quoteData(LispVal datum) {
		return quote(datum, true);
	}

	LispVal quote(LispVal datum, boolean keepMeta) {
		if (keepMeta) {
			List<LispVal> layers = ClojureCoreLowering.metaLayers(datum);
			if (!layers.isEmpty()) {
				return ClojureCoreLowering.quotedWithMeta(this, ClojureLowerUtil.stripMeta(datum), layers);
			}
		}
		LispVal bare = ClojureLowerUtil.stripMeta(datum);
		if (bare != datum) {
			return quote(bare, keepMeta); // reader metadata on quoted data is dropped
		}
		if (datum instanceof LispSymbol s) {
			String name = s.name();
			if (name.equals("nil")) {
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), NIL_CONST);
			}
			if (name.equals("true")) {
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), TRUE_CONST);
			}
			if (name.equals("false")) {
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), new LispSymbol(FALSE_VALUE_NAME));
			}
			if (name.startsWith(":")) {
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), ClojureCollectionLowering
					.keywordDatum(ClojureCollectionLowering.resolveKeywordSpelling(this, name)));
			}
			if (name.startsWith("#:")) {
				// a gensym a macro expansion returned: it quotes to itself
				return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), s);
			}
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), ClojureLowerUtil.dataSym(name));
		}
		if (datum instanceof LispCons) {
			List<LispVal> items = ClojureLowerUtil.items(datum, List.of());
			if (items.size() == 2 && items.get(0) == ClojureRunTime.EMBEDDED) {
				// a run-time value quoted as itself
				return items.get(1);
			}
			refusePendingTag(items);
			if (!items.isEmpty() && items.get(0) == ClojureReader.VECTOR) {
				if (items.size() == 1) {
					// a quoted [] is the reader's PersistentVector.EMPTY, the literal's
					// object
					return ClojureCollectionLowering.EMPTY_VECTOR;
				}
				List<LispVal> out = new ArrayList<>();
				out.add(ClojureLowerUtil.sym("vector"));
				for (int i = 1; i < items.size(); i++) {
					out.add(quote(items.get(i), keepMeta));
				}
				return ClojureLowerUtil.list(out);
			}
			if (!items.isEmpty() && (ClojureLowerUtil.isSymbolNamed(items.get(0), "%hash-map")
					|| ClojureLowerUtil.isSymbolNamed(items.get(0), "%hash-set"))) {
				return quotedCollection(items, keepMeta);
			}
			if (!items.isEmpty() && items.get(0) == ClojureReader.REGEX
					|| !items.isEmpty() && ClojureLowerUtil.isSymbolNamed(items.get(0), "%regex")) {
				return ClojureCollectionLowering.regexForm(items);
			}
			if (!items.isEmpty() && ClojureLowerUtil.isSymbolNamed(items.get(0), "%record")) {
				return ClojureProtocolLowering.recordLiteral(this, items);
			}
			if (!items.isEmpty() && ClojureDefaultReaders.isMarker(items.get(0))) {
				// an #inst or #uuid literal is already a value: built in place
				return ClojureDefaultReaders.construction(items);
			}
			if (!items.isEmpty() && ClojureDecimalLowering.isMarker(items.get(0))) {
				// so is a decimal literal, a constant a quoted list holds as is
				return ClojureDecimalLowering.literal(this, items);
			}
			// one constant when every element is one; a nested vector, map, set or
			// regex literal is built at run time, so the list is too (its element
			// forms in order) -- never the construction code as list data
			List<LispVal> elements = new ArrayList<>();
			boolean constant = true;
			for (LispVal item : items) {
				LispVal element = quote(item, keepMeta);
				elements.add(element);
				constant &= isQuoteForm(element);
			}
			if (!constant) {
				return ClojureLowerUtil.cons(ClojureLowerUtil.sym("list"), elements);
			}
			LispVal tail = NIL_CONST;
			for (int i = elements.size() - 1; i >= 0; i--) {
				tail = new LispCons(((LispCons) ((LispCons) elements.get(i)).cdr()).car(), tail);
			}
			return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), tail);
		}
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("quote"), datum);
	}

	/** Whether the form is {@code (QUOTE x)}: a constant a quoted list can hold as is. */
	static boolean isQuoteForm(LispVal form) {
		return form instanceof LispCons cell && cell.car() instanceof LispSymbol s && s.name().equals("QUOTE")
				&& cell.cdr() instanceof LispCons;
	}

	/**
	 * A quoted map or set literal: the construction over the quoted elements, so
	 * {@code '{:a x}} builds a table holding the symbol. Markers never reach the
	 * per-element path -- they are skipped here, not quoted.
	 */
	LispVal quotedCollection(List<LispVal> items, boolean keepMeta) {
		if (items.size() == 1) {
			// a quoted {} or #{} is the reader's EMPTY constant, the literal's object
			return ClojureLowerUtil.isSymbolNamed(items.get(0), "%hash-map") ? ClojureCollectionLowering.EMPTY_MAP
					: ClojureCollectionLowering.EMPTY_SET;
		}
		List<LispVal> quoted = new ArrayList<>();
		for (int i = 1; i < items.size(); i++) {
			quoted.add(quotedElement(items.get(i), keepMeta));
		}
		if (ClojureLowerUtil.isSymbolNamed(items.get(0), "%hash-map")) {
			return ClojureCollectionLowering.mapBuild(quoted);
		}
		return ClojureCollectionLowering.setBuild(this, quoted);
	}

	/**
	 * One element of a quoted map or set construction: the construction RUNS, so its
	 * elements are forms, not data -- each element's own quote form (a symbol or a list
	 * stays data instead of being evaluated); a keyword travels as its construction.
	 */
	LispVal quotedElement(LispVal datum, boolean keepMeta) {
		if (datum instanceof LispSymbol s && s.name().startsWith(":")) {
			return ClojureCollectionLowering
				.keywordForm(ClojureCollectionLowering.resolveKeywordSpelling(this, s.name()));
		}
		return quote(datum, keepMeta);
	}

	// errors: try over handler-case and unwind-protect, throw over error

	/**
	 * One parsed method implementation: the method name and its arities, one or more. An
	 * inline body ({@code defrecord}, {@code deftype}, {@code reify}) spells each arity
	 * as the method name again over another parameter vector; an extension spells them as
	 * the clauses of a {@code fn}, {@code (m ([x] ...) ([x y] ...))}.
	 */
	record TypeMethod(String method, List<MethodArity> arities) {

		TypeMethod(String method, LispVal params, List<LispVal> body) {
			this(method, List.of(new MethodArity(params, body)));
		}

	}

	/** One arity of a method implementation: its parameter vector and body. */
	record MethodArity(LispVal params, List<LispVal> body) {
	}

	/** One parsed implementation group: the protocol plus its method implementations. */
	record ImplGroup(String protocol, List<TypeMethod> methods) {
	}

	/**
	 * The false binding as a standalone form, for the macro-time evaluator the driver
	 * builds: the same form a file carries first, so expansions answer the false object
	 * the program compares against.
	 * @return the form
	 */
	public static LispVal falseBindingForm() {
		return ClojureLowerUtil.list(ClojureLowerUtil.sym("SETQ"), new LispSymbol(FALSE_VARIABLE),
				ClojureLowerUtil.list(ClojureLowerUtil.sym("QUOTE"), new LispSymbol(FALSE_VALUE_NAME)));
	}

	/**
	 * The definitions of every {@code clojure.core} special, for the macro-time
	 * evaluator: a macro body binding {@code *out*} (a {@code with-out-str}) or reading a
	 * flag finds it there too.
	 * @return the forms
	 */
	public static List<LispVal> coreSpecialForms() {
		return ClojureCoreSpecials.definitions(new ClojureLowering(), ClojureCoreSpecials.names());
	}

	/**
	 * The definitions of a whole program's macro runtime, the expander table empty: the
	 * library pruner keys them by name, so a program no run-time expansion reaches loses
	 * the table and every expander it holds before a backend reads the templates'
	 * spellings ({@code ClojureMacroLowering.macroRuntime}).
	 * @return the forms
	 */
	public static List<LispVal> programMacroRuntimeForms() {
		return ClojureMacroLowering.macroRuntime(new ClojureLowering(), List.of());
	}

	/**
	 * Whether a definition is one of the core macros' expanders or their helpers, the
	 * shipped {@code rontolisp.internal.core-macros} ({@link ClojureCoreMacros}): the
	 * library pruner keys them like the macro runtime, so a program loading them only for
	 * a macro body's expansion at macro time, or reaching none of them, drops them with
	 * every run-time helper they call.
	 * @param name the definition's name
	 * @return whether it is theirs
	 */
	public static boolean isCoreMacroDefinition(String name) {
		return name.startsWith(PREFIX + ClojureCoreMacros.NAMESPACE + "/");
	}

	/**
	 * Every per-program runtime a lowered definition may call, for the macro-time
	 * evaluator, in the order a program carries them: the STM, ex-info, protocol,
	 * hierarchy and macro runtimes, and the core macros' expanders the macro runtime
	 * reaches. A program carries only the ones it uses, so its output stays small; the
	 * macro-time evaluator writes no output and holds them all, since a helper a macro
	 * body calls may use one before the lowering has seen a use of it. The class rows are
	 * the built-in ones (a program's records join only its own hierarchy runtime), and
	 * exceptions are the program's own, not the host's.
	 * @return the forms
	 */
	public static List<LispVal> macroTimeRuntimeForms() {
		ClojureLowering ctx = new ClojureLowering();
		// a helper's multimethod dispatches on what class answers and its isa? asks
		// of a class (tools.analyzer's -analyze-form keys a seq by ISeq): every row
		// class may answer, walked as the host walks a class object
		ctx.usedClassChains = true;
		ctx.allClassRows = true;
		ctx.classObjects = true;
		ctx.hostClassWalk = true;
		List<LispVal> forms = new ArrayList<>(ClojureStateLowering.stmRuntime());
		forms.addAll(ClojureStateLowering.exInfoRuntime(ctx));
		forms.addAll(ClojureFnLowering.sharedValueRuntime());
		// a definition's dispatcher may walk: the walk finds no class at macro time
		forms.addAll(ClojureProtocolLowering.protocolRuntime(ctx, true));
		forms.addAll(ClojureHierarchyLowering.hierarchyRuntime(ctx));
		forms.addAll(ClojureMacroLowering.macroRuntime(ctx, null));
		forms.addAll(ClojureCoreMacros.macroTimeForms());
		return forms;
	}

	// hierarchies: derive/underive/isa?/parents/ancestors/descendants/make-hierarchy,
	// prefer-method and defmulti :hierarchy over one shared runtime

	/** A {@code ..} step's method name and argument datums. */
	record DotStep(String method, List<LispVal> args) {
	}

	/**
	 * What the host class says about a static member: a static field, the fixed arities
	 * of its non-variadic static methods, and whether a variadic one exists.
	 */
	record StaticMember(boolean field, List<Integer> arities, boolean variadic) {
	}

	/** The Common Lisp symbol name of a Clojure identifier: always behind the prefix. */
	static String mangle(String identifier) {
		StringBuilder out = new StringBuilder(PREFIX);
		for (int i = 0; i < identifier.length(); i++) {
			char c = identifier.charAt(i);
			if (c == '%') {
				out.append("%%");
			}
			else if (c == ':') {
				out.append("%c");
			}
			else {
				out.append(c);
			}
		}
		return out.toString();
	}

	/**
	 * Whether the name is bound: a local, or a var of a project namespace it resolves to
	 * ({@link #resolveVar}).
	 */
	boolean known(String name) {
		return isLocal(name) || resolveVar(name) != null;
	}

	/**
	 * Whether a qualified name can only name a host member: no local, core spelling, var,
	 * library var or project namespace claims it. Only there do {@code ^[types]} param
	 * tags select an overload; anywhere else they are plain reader metadata.
	 */
	boolean hostMemberName(String name) {
		int slash = qualifierSlash(name);
		return slash > 0 && coreSpelling(name) == null && !known(name)
				&& ClojureNamespaceLowering.resolveQualified(this, name) == null
				&& ClojureNamespaceLowering.libraryRefer(this, name) == null
				&& projectNamespaceOf(name.substring(0, slash)) == null;
	}

	boolean isFunction(String name) {
		for (int i = this.scopes.size() - 1; i >= 0; i--) {
			Kind kind = this.scopes.get(i).get(name);
			if (kind != null) {
				// the innermost binding decides, so a local shadows an outer one
				// (and a global): a parameter holding a collection routes through
				// the dispatcher, a local function stays direct
				return kind == Kind.FUNCTION;
			}
		}
		return globalKind(name) == Kind.FUNCTION;
	}

	/**
	 * The var a name resolves to where its root may stand in either of its cells as the
	 * form runs ({@link #rootInEitherCell}), or null for any other name, a local's
	 * included.
	 */
	@Nullable String eitherCell(String name) {
		String key = !this.open || isLocal(name) ? null : resolveVar(name);
		return key != null && rootInEitherCell(key) ? key : null;
	}

	/**
	 * Whether an open lowering cannot tell a var's function cell from its value cell: a
	 * var only {@code declare}d so far, which code not seen yet may define as either,
	 * and, of what lowers after the program started, one its text defines as both -- the
	 * program may not have reached the last definition.
	 * @param key the var key
	 */
	boolean rootInEitherCell(String key) {
		return this.globals.get(key) == Kind.DECLARED
				|| this.incremental && repointsRoots() && this.defnCounts.containsKey(key)
						&& this.valuedAbove.contains(key) && !this.dynamicVars.contains(key);
	}

	/**
	 * Whether the name resolves to a var only {@code declare}d so far: no local binds it
	 * and no definition has been seen. Its root is the value cell, which holds the
	 * unbound root until a definition binds it.
	 */
	boolean isDeclaredOnly(String name) {
		for (Map<String, Kind> scope : this.scopes) {
			if (scope.containsKey(name)) {
				return false;
			}
		}
		return globalKind(name) == Kind.DECLARED;
	}

	boolean isMacro(String name) {
		for (Map<String, Kind> scope : this.scopes) {
			Kind kind = scope.get(name);
			if (kind != null) {
				return kind == Kind.MACRO;
			}
		}
		return globalKind(name) == Kind.MACRO;
	}

	/** The kind of the var a name resolves to, or null when it names none. */
	@Nullable Kind globalKind(String name) {
		String key = resolveVar(name);
		return key == null ? null : this.globals.get(key);
	}

	/**
	 * Who evaluates one macro application in the macro-time environment. A session keeps
	 * one lowering across buffers and sets this once, so a macro defined in one buffer
	 * expands in a later one.
	 * @param macroEvaluator the evaluator, or null for none
	 */
	void setMacroEvaluator(@Nullable ClojureMacroEvaluator macroEvaluator) {
		this.macroEvaluator = macroEvaluator;
		if (macroEvaluator != null) {
			macroEvaluator.lowerThrough(ClojureMacroLowering.evalLowering(this));
		}
	}

	<T> T inScope(Map<String, Kind> scope, java.util.function.Supplier<T> body) {
		this.scopes.add(scope);
		this.directScopes.add(new HashSet<>());
		try {
			return body.get();
		}
		finally {
			this.scopes.remove(this.scopes.size() - 1);
			this.directScopes.remove(this.directScopes.size() - 1);
			this.localHints.remove(scope);
		}
	}

	/**
	 * Records the class hint of a local {@code scope} binds -- its binding datum's tag,
	 * else the hint of the datum it is bound to, as the oracle's local takes its init's
	 * class -- or forgets the name's hint when there is none.
	 * @param scope the scope binding the local
	 * @param name the local's name
	 * @param binding the binding datum, its reader metadata intact
	 * @param init the datum the local is bound to, or null for a parameter
	 */
	void noteLocalHint(Map<String, Kind> scope, String name, LispVal binding, @Nullable LispVal init) {
		String hint = ClojureInteropLowering.tagHint(this, binding);
		if (hint == null && init != null) {
			hint = ClojureInteropLowering.classHint(this, init);
		}
		if (hint != null) {
			this.localHints.computeIfAbsent(scope, k -> new HashMap<>()).put(name, hint);
			return;
		}
		Map<String, String> hints = this.localHints.get(scope);
		if (hints != null) {
			hints.remove(name);
		}
	}

	/**
	 * The class hint of the local a name refers to, or null when the innermost scope
	 * binding it recorded none or no scope binds it.
	 * @param name the name
	 * @return the hinted class
	 */
	@Nullable String localHint(String name) {
		for (int i = this.scopes.size() - 1; i >= 0; i--) {
			Map<String, Kind> scope = this.scopes.get(i);
			if (scope.containsKey(name)) {
				Map<String, String> hints = this.localHints.get(scope);
				return hints == null ? null : hints.get(name);
			}
		}
		return null;
	}

	/**
	 * The innermost local binding kind of a name, or null when no local scope binds it (a
	 * global or an unknown name).
	 */
	@Nullable Kind localKind(String name) {
		for (int i = this.scopes.size() - 1; i >= 0; i--) {
			Kind kind = this.scopes.get(i).get(name);
			if (kind != null) {
				return kind;
			}
		}
		return null;
	}

	/**
	 * The deftype mutable fields a closure created here would capture: every field whose
	 * innermost binding is still the field itself, in declaration order.
	 */
	List<String> visibleMutableFields() {
		List<String> names = new ArrayList<>();
		for (String name : this.mutableFieldPlaces.keySet()) {
			if (localKind(name) == Kind.MUTABLE_FIELD) {
				names.add(name);
			}
		}
		return names;
	}

	/**
	 * One closure-creating form ({@code fn}, {@code reify}, {@code lazy-seq},
	 * {@code for}, {@code dosync}, {@code proxy}) lowered inside a deftype method: the
	 * oracle compiles it to a class whose constructor copies each mutable field it reads,
	 * so the closure sees the value at creation and a {@code set!} inside it is the
	 * non-mutable refusal. Each visible mutable field rebinds as a plain local around the
	 * form, initialized from its slot; only the fields the lowered form mentions bind.
	 */
	LispVal capturingMutableFields(java.util.function.Supplier<LispVal> lowering) {
		List<String> names = visibleMutableFields();
		if (names.isEmpty()) {
			return lowering.get();
		}
		Map<String, Kind> scope = new HashMap<>();
		for (String name : names) {
			scope.put(name, Kind.VARIABLE);
		}
		LispVal value = inScope(scope, lowering);
		List<LispVal> bindings = capturedBindings(names, value);
		return bindings.isEmpty() ? value
				: ClojureLowerUtil.list(ClojureLowerUtil.sym("let*"), ClojureLowerUtil.list(bindings), value);
	}

	/** The slot form of a mutable field in scope (see {@link #mutableFieldPlaces}). */
	LispVal mutableFieldPlace(String name) {
		LispVal place = this.mutableFieldPlaces.get(name);
		if (place == null) {
			throw new IllegalStateException("no mutable field in scope: " + name);
		}
		return place;
	}

	/**
	 * The {@code (field slot)} bindings of the captured fields the lowered form mentions.
	 */
	List<LispVal> capturedBindings(List<String> names, LispVal lowered) {
		List<LispVal> bindings = new ArrayList<>();
		for (String name : names) {
			LispSymbol local = localSym(name);
			if (ClojureLowerUtil.mentions(lowered, local.name())) {
				bindings.add(ClojureLowerUtil.list(local, mutableFieldPlace(name)));
			}
		}
		return bindings;
	}

	enum Kind {

		/**
		 * {@code DECLARED}: a global only {@code declare}d so far (a definition replaces
		 * it). A file's is never defined, so it is an unbound var; a session's may be
		 * defined by a later buffer.
		 *
		 * <p>
		 * {@code MUTABLE_FIELD}: a deftype's {@code ^:unsynchronized-mutable}/
		 * {@code ^:volatile-mutable} field inside one of its inline methods, read and
		 * {@code set!} through the instance's slot ({@link #mutableFieldPlaces}).
		 */
		VARIABLE, FUNCTION, MACRO, MUTABLE_FIELD, DECLARED

	}

	// shape helpers

}
