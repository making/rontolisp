package am.ik.rontolisp.eval;

import java.io.OutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;
import java.util.function.Supplier;

import am.ik.rontolisp.LispBigInteger;
import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispFunction;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispJavaObject;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispRatio;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.clojure.ClojureLowering;
import am.ik.rontolisp.clojure.ClojureMacroEvaluator;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * The Clojure front end's macro-time evaluator: what a {@code defmacro} body runs against
 * when a call site expands at lower time. One evaluator per file or session, created
 * lazily on the first expansion (a macro-free program never pays for it), holding the
 * false value, the spliced {@code clojure.lisp} library and every per-program runtime
 * beside the core builtins -- the same environment every backend's expansion agrees on,
 * since expansion happens before the backends.
 * <p>
 * The program's top-level definitions join it as the lowering hands them over, like the
 * oracle's form-by-form load: they queue, and run in order before the next evaluation, so
 * a macro body calls a helper {@code defn} above it -- its own file's, a required
 * namespace's, an earlier session buffer's. A {@code def}'s value form runs only when an
 * expansion reads the var.
 * <p>
 * {@code eval} and {@code resolve} of a computed symbol, which the run-time library
 * refuses, call back into the lowering here ({@link ClojureMacroEvaluator.Lowering}): the
 * form lowers in the namespace of the expansion and evaluates in this environment, like
 * the oracle's {@code eval} inside a macro body. Its {@code intern} tells the lowering of
 * the var, which the program's names below may then resolve to.
 */
public final class ClojureMacroTime {

	private ClojureMacroTime() {
	}

	/**
	 * A macro evaluator over a fresh macro-time evaluator, built on first use, its Java
	 * classes rontolisp's own.
	 * @return the evaluator
	 */
	public static ClojureMacroEvaluator create() {
		return new LazyEvaluator(SourceLoader.class.getClassLoader());
	}

	/**
	 * A macro evaluator over a fresh macro-time evaluator, built on first use, whose
	 * {@code java:} calls resolve through the program's Java class loader -- the one its
	 * lowering asks, which the jars of its dependencies join -- so a helper a macro body
	 * calls reaches the classes the program does.
	 * @param javaClasses the program's Java class loader
	 * @return the evaluator
	 */
	public static ClojureMacroEvaluator create(ClassLoader javaClasses) {
		return new LazyEvaluator(javaClasses);
	}

	/** One handed-over definition waiting for the next evaluation. */
	private sealed interface Pending {

	}

	private record Eager(LispVal form) implements Pending {
	}

	/** A function's definition, which runs when an expansion looks the function up. */
	private record Defun(LispSymbol name, LispVal form) implements Pending {
	}

	private record Lazy(LispSymbol var, LispVal value, boolean special, boolean once) implements Pending {
	}

	/** A store pointing a var's function or value cell at another function. */
	private record Repoint(LispSymbol cell, boolean function, LispVal form) implements Pending {
	}

	/**
	 * A cell a {@link Repoint}, or a macro body's store of a var's root, wrote.
	 *
	 * @param name its name in the global environment
	 * @param function whether it is the function cell, rather than the value cell
	 */
	private record Written(String name, boolean function) {

		/**
		 * What the cell holds, or null for nothing: a function's registered definition
		 * runs first, a value no expansion read yet stays one.
		 */
		@Nullable Supplier<@Nullable LispVal> root(Environment globals) {
			if (!this.function) {
				return globals.rootOf(this.name);
			}
			LispVal function = globals.lookupFunctionOrNull(this.name);
			return function == null ? null : () -> function;
		}

		void hold(Environment globals, Supplier<@Nullable LispVal> root) {
			if (!this.function) {
				globals.defineLazy(this.name, root);
			}
			else if (root.get() instanceof LispVal function) {
				globals.defineFunction(this.name, function);
			}
		}

	}

	/** One of the roots a {@link Written} cell had, kept here while it has another. */
	private static final class Root {

		private final Written cell;

		private Supplier<@Nullable LispVal> value;

		private Root(Written cell, Supplier<@Nullable LispVal> value) {
			this.cell = cell;
			this.value = value;
		}

	}

	/** The run-time library's {@code eval}, refused there. */
	private static final LispSymbol EVAL = new LispSymbol("RONTOLISP::%CLOJURE-EVAL");

	/** The run-time library's {@code resolve} of a computed symbol, refused there. */
	private static final LispSymbol RESOLVE = new LispSymbol("RONTOLISP::%CLOJURE-RESOLVE");

	/**
	 * The var a type body's group symbol names, which the type expanders read a
	 * protocol's interface off: nil where the program runs, resolved like {@code resolve}
	 * here.
	 */
	private static final LispSymbol TYPES_PROTOCOL_VAR = new LispSymbol("RONTOLISP::%CLOJURE-TYPES-PROTOCOL-VAR");

	/**
	 * The run-time library's {@code find-var} of a computed qualified symbol, refused
	 * there; resolved like {@code resolve} here.
	 */
	private static final LispSymbol FIND_VAR_RESOLVE = new LispSymbol("RONTOLISP::%CLOJURE-FIND-VAR-RESOLVE");

	/**
	 * The run-time library's {@code ns-resolve} of a computed namespace or symbol,
	 * refused there.
	 */
	private static final LispSymbol NS_RESOLVE_IN = new LispSymbol("RONTOLISP::%CLOJURE-NS-RESOLVE-IN");

	/**
	 * The macro runtime's scopes by namespace name, a constant in a program: here the
	 * lowering's as they stand when a macro body expands.
	 */
	private static final LispSymbol MACRO_SCOPE = new LispSymbol(ClojureLowering.MACRO_SCOPE);

	/**
	 * The run-time library's {@code intern} of a bare name, answering the var: here it
	 * tells the lowering too.
	 */
	private static final LispSymbol INTERN_BARE = new LispSymbol("RONTOLISP::%CLOJURE-INTERN-BARE");

	/**
	 * The run-time library's namespace mapping ({@code ns-map}, {@code ns-aliases} ...)
	 * of a computed namespace, refused there: here the lowering's, as it knows the
	 * namespace when the macro body asks.
	 */
	private static final LispSymbol NS_COMPUTED_HERE = new LispSymbol("RONTOLISP::%CLOJURE-NS-COMPUTED-HERE");

	/**
	 * The run-time library's {@code find-ns} over the names its call site knew, which
	 * {@code the-ns} and {@code ns-name} reach too: here over the namespaces that exist
	 * when the macro body asks.
	 */
	private static final LispSymbol FIND_NS = new LispSymbol("RONTOLISP::%CLOJURE-FIND-NS");

	/** The run-time library's merge of mappings into a fresh one, later ones winning. */
	private static final LispSymbol NS_MAP_MERGE = new LispSymbol("RONTOLISP::%CLOJURE-NS-MAP-MERGE");

	/** The run-time library's {@code all-ns}, like {@link #FIND_NS}. */
	private static final LispSymbol ALL_NS = new LispSymbol("RONTOLISP::%CLOJURE-ALL-NS");

	/** The run-time library's value as a form, every lazy seq in it realized. */
	private static final LispSymbol FORM_OF = new LispSymbol("RONTOLISP::%CLOJURE-FORM-OF");

	/** The run-time library's {@code meta} of a value. */
	private static final LispSymbol META = new LispSymbol("RONTOLISP::%CLOJURE-META");

	/** The quote of a value. */
	private static final LispSymbol QUOTE = new LispSymbol("QUOTE");

	/** The list of values. */
	private static final LispSymbol LIST = new LispSymbol("LIST");

	/** The hierarchy runtime's search for a method past an exact miss. */
	private static final LispSymbol DISPATCH_FIND = new LispSymbol(ClojureLowering.DISPATCH_FIND);

	/** How many dispatch values one method table's answers are kept for. */
	private static final int FOUND_LIMIT = 1024;

	/** One namespace mapping this image built, and the state it was built under. */
	private record Mapping(String state, LispVal value) {
	}

	/**
	 * What one method table's search answered, a cell per dispatch value, and what the
	 * search read to answer: the table and the preferences as written so far
	 * ({@link LispHashTable#writes}), the hierarchy, the default and the {@code Object}
	 * method by identity, and the definitions the image held.
	 */
	private record Found(int methodWrites, LispVal prefers, int preferWrites, LispVal hierarchy, LispVal fallback,
			LispVal object, int definitions, LispHashTable answers) {

		boolean under(LispHashTable methods, LispVal prefers, LispVal hierarchy, LispVal fallback, LispVal object,
				int definitions) {
			return this.methodWrites == methods.writes() && this.prefers == prefers
					&& (!(prefers instanceof LispHashTable table) || this.preferWrites == table.writes())
					&& this.hierarchy == hierarchy && this.fallback == fallback && this.object == object
					&& this.definitions == definitions;
		}

	}

	private static final class LazyEvaluator implements ClojureMacroEvaluator {

		private final ClassLoader javaClasses;

		private @Nullable LispEvaluator evaluator;

		private final List<Pending> pending = new ArrayList<>();

		/** The newest mapping built per verb and namespace. */
		private final Map<String, Mapping> mappings = new HashMap<>();

		/** The parts of mappings that namespaces hold alike, by what each is made of. */
		private final Map<String, LispVal> mappingParts = new HashMap<>();

		/** The roots stores replaced so far, in order. */
		private final List<Root> replaced = new CopyOnWriteArrayList<>();

		/** The root each cell has for now where it is not the newest. */
		private final Map<Written, Root> standing = new HashMap<>();

		/** What each method table's search answered, by the table. */
		private final Map<LispHashTable, Found> found = new IdentityHashMap<>();

		/**
		 * How many times definitions joined the image: the program's, handed over, and
		 * what a body's {@code eval} lowered. A class a search walks is one of them.
		 */
		private int definitions;

		private ClojureMacroEvaluator.@Nullable Lowering lowering;

		/** How many evaluations are under way, one inside another. */
		private int evaluations;

		/** The thread whose evaluation is under way, or null between two. */
		private volatile @Nullable Thread evaluatingThread;

		LazyEvaluator(ClassLoader javaClasses) {
			this.javaClasses = javaClasses;
		}

		@Override
		public synchronized boolean evaluating() {
			return this.evaluations > 0;
		}

		@Override
		public synchronized LispVal evaluate(LispVal form) {
			this.evaluations++;
			this.evaluatingThread = Thread.currentThread();
			try {
				return evaluated(form);
			}
			finally {
				this.evaluations--;
				if (this.evaluations == 0) {
					this.evaluatingThread = null;
				}
			}
		}

		private LispVal evaluated(LispVal form) {
			LispEvaluator macroEval = this.evaluator;
			if (macroEval == null) {
				macroEval = new LispEvaluator(new PrintStream(OutputStream.nullOutputStream()));
				macroEval.setSourceLoader(SourceLoader.fileSystem(this.javaClasses));
				for (LispVal library : ClojureLibrary.forms()) {
					if (definition(library) instanceof Defun(LispSymbol name, LispVal defun)) {
						macroEval.defineLazyFunction(name, defun);
					}
					else {
						macroEval.eval(library);
					}
				}
				macroEval.eval(ClojureLowering.falseBindingForm());
				for (LispVal counter : ClojureLowering.coreSpecialForms()) {
					macroEval.eval(counter);
				}
				for (LispVal runtime : ClojureLowering.macroTimeRuntimeForms()) {
					macroEval.eval(runtime);
				}
				macroEval.eval(rememberingFinds(macroEval.eval(list(new LispSymbol("FUNCTION"), DISPATCH_FIND))));
				macroEval.eval(callingBack(EVAL, ClojureMacroEvaluator.Lowering::evalForm, true));
				macroEval.eval(callingBack(RESOLVE, ClojureMacroEvaluator.Lowering::resolveForm, false));
				macroEval.eval(callingBack(FIND_VAR_RESOLVE, ClojureMacroEvaluator.Lowering::resolveForm, false));
				macroEval.eval(callingBack(TYPES_PROTOCOL_VAR, ClojureMacroEvaluator.Lowering::resolveForm, false));
				macroEval.eval(callingBack(NS_RESOLVE_IN, ClojureMacroEvaluator.Lowering::nsResolveForm, false));
				macroEval.eval(callingBack(MACRO_SCOPE, ClojureMacroEvaluator.Lowering::macroScopeForm, false));
				Environment globals = macroEval.globalEnvironment();
				ClojureRootCells.install(macroEval, this::askRoot,
						(cell, function) -> replacing(globals, new Written(cell, function)));
				macroEval.eval(tellingInterns(macroEval.eval(list(new LispSymbol("FUNCTION"), INTERN_BARE))));
				macroEval.eval(mappingNamespaces());
				macroEval
					.eval(knowingNamespaces(FIND_NS, macroEval.eval(list(new LispSymbol("FUNCTION"), FIND_NS)), true));
				macroEval
					.eval(knowingNamespaces(ALL_NS, macroEval.eval(list(new LispSymbol("FUNCTION"), ALL_NS)), false));
				this.evaluator = macroEval;
			}
			if (!this.pending.isEmpty()) {
				this.definitions++;
			}
			for (Pending definition : this.pending) {
				switch (definition) {
					case Eager eager -> {
						try {
							macroEval.eval(eager.form());
						}
						catch (RuntimeException ex) {
							// only the run time can make it; an expansion reading it
							// reports what it misses
						}
					}
					case Defun(LispSymbol name, LispVal defun) -> macroEval.defineLazyFunction(name, defun);
					case Repoint repoint -> repointed(macroEval, repoint);
					case Lazy lazy -> macroEval.defineLazyGlobal(lazy.var().name(), readAsHandedOver(lazy),
							lazy.special(), lazy.once());
				}
			}
			this.pending.clear();
			return macroEval.eval(form);
		}

		/**
		 * Has the lowering's setter of a var recorded before a verb stores its root --
		 * not for a thread a body started, which the evaluation under way may wait for.
		 */
		private void askRoot(LispString key) {
			ClojureMacroEvaluator.Lowering current = this.lowering;
			if (current == null || Thread.currentThread() != this.evaluatingThread) {
				return;
			}
			LispVal form;
			try {
				form = current.settableForm(key);
			}
			catch (LispReadException ex) {
				throw new LispEvalException(ex.getMessage() == null ? ex.toString() : ex.getMessage());
			}
			if (!(form instanceof LispNil)) {
				evaluate(form);
			}
		}

		/**
		 * A cell's store evaluated where its turn comes, what it replaces kept for the
		 * roots handed over ahead of it -- or, over no function, when an expansion looks
		 * the cell up, like a {@code defun}.
		 */
		private void repointed(LispEvaluator macroEval, Repoint repoint) {
			Written cell = new Written(macroEval.globalName(repoint.cell()), repoint.function());
			if (!replacing(macroEval.globalEnvironment(), cell) && cell.function()) {
				macroEval.defineLazyFunction(repoint.cell(), repoint.form());
				return;
			}
			try {
				macroEval.eval(repoint.form());
			}
			catch (RuntimeException ex) {
				// like any definition only the run time can make
			}
		}

		/**
		 * Keeps the root a cell holds for the roots handed over before its store.
		 * @return whether it holds one
		 */
		private boolean replacing(Environment globals, Written cell) {
			Supplier<@Nullable LispVal> root = cell.root(globals);
			return root != null && this.replaced.add(new Root(cell, root));
		}

		/**
		 * A root's value form for the evaluation its first read runs: over what the cells
		 * held when the root was handed over. So {@code (def f (memoize f))} takes the
		 * {@code defn} above it, whose cell calls the root from there on, and
		 * {@code (def g f)} the {@code f} a macro body altered since. The root's own
		 * value cell is the evaluator's to set.
		 */
		private LispVal readAsHandedOver(Lazy root) {
			int handedOver = this.replaced.size();
			Written own = new Written(root.var().name(), false);
			LispFunction read = new LispFunction("clojure-root", args -> {
				LispEvaluator macroEval = Objects.requireNonNull(this.evaluator);
				Environment globals = macroEval.globalEnvironment();
				List<Root> all = List.copyOf(this.replaced);
				Map<Written, Root> then = new LinkedHashMap<>();
				for (Root replaced : all.subList(handedOver, all.size())) {
					if (!replaced.cell.equals(own)) {
						then.putIfAbsent(replaced.cell, replaced);
					}
				}
				List<Root> now = new ArrayList<>();
				then.values().forEach(replaced -> now.add(stand(globals, replaced)));
				try {
					return macroEval.eval(root.value());
				}
				finally {
					now.forEach(stood -> stand(globals, stood));
				}
			});
			return list(new LispSymbol("FUNCALL"), list(QUOTE, read));
		}

		/**
		 * Gives a cell one of its roots, and the one it had what the cell holds, so a
		 * value form runs once whichever read is the first.
		 * @return the one it had
		 */
		private Root stand(Environment globals, Root root) {
			Root stood = this.standing.computeIfAbsent(root.cell, cell -> new Root(cell, () -> null));
			if (stood != root) {
				stood.value = Objects.requireNonNullElse(root.cell.root(globals), () -> null);
				root.cell.hold(globals, root.value);
				this.standing.put(root.cell, root);
			}
			return stood;
		}

		/**
		 * The definition replacing a run-time library function that refuses at run time
		 * by one evaluating the form the lowering answers for its argument -- realized as
		 * a form first when {@code realized} ({@code eval}'s, whose lazy seqs no datum
		 * spells). A lowering error becomes an ordinary error, so the macro body may
		 * catch it.
		 */
		private LispVal callingBack(LispSymbol name, BiFunction<ClojureMacroEvaluator.Lowering, LispVal, LispVal> form,
				boolean realized) {
			LispFunction body = new LispFunction(name.name(), args -> {
				ClojureMacroEvaluator.Lowering current = this.lowering;
				if (current == null) {
					throw new LispEvalException(name.name() + ": no lowering drives this macro-time evaluator");
				}
				LispVal lowered;
				try {
					lowered = form.apply(current, args.get(0));
				}
				catch (LispReadException ex) {
					throw new LispEvalException(ex.getMessage() == null ? ex.toString() : ex.getMessage());
				}
				if (realized) {
					// eval's form may define anything
					this.definitions++;
				}
				return evaluate(lowered);
			});
			LispSymbol arg = new LispSymbol("FORM");
			LispVal passed = realized ? list(FORM_OF, arg) : arg;
			return list(new LispSymbol("DEFUN"), name, list(arg),
					list(new LispSymbol("FUNCALL"), list(new LispSymbol("QUOTE"), body), passed));
		}

		/**
		 * The definition replacing the hierarchy runtime's search for a method past an
		 * exact miss by one that keeps its answer per method table and dispatch value:
		 * the search asks {@code isa?} of every row, and each asks the class rows and the
		 * host where the value names a class, so an analyzer dispatching on the class of
		 * each form or on a keyword no row holds spent most of its expansion there
		 * ({@code .kb/clojure-frontend.md}, "Dispatch"). An answer is kept only under
		 * what the search read ({@link Found}) and only for a value {@code equal} tells
		 * by its content ({@link #kept}); an ambiguous search signals and keeps nothing.
		 * A program's own search is the runtime's, unchanged.
		 */
		private LispVal rememberingFinds(LispVal original) {
			LispFunction known = new LispFunction(DISPATCH_FIND.name(), args -> {
				// a thread a body started searches for itself: the answers are this
				// evaluation's own
				if (Thread.currentThread() != this.evaluatingThread || !(args.get(0) instanceof LispHashTable methods)
						|| !kept(args.get(5))) {
					return LispNil.INSTANCE;
				}
				Found memo = this.found.get(methods);
				if (memo == null
						|| !memo.under(methods, args.get(1), args.get(2), args.get(3), args.get(4), this.definitions)
						|| memo.answers().count() >= FOUND_LIMIT) {
					memo = new Found(methods.writes(), args.get(1),
							args.get(1) instanceof LispHashTable prefers ? prefers.writes() : 0, args.get(2),
							args.get(3), args.get(4), this.definitions, new LispHashTable(LispHashTable.TEST_EQUAL));
					this.found.put(methods, memo);
				}
				return memo.answers().get(args.get(5), memo.answers());
			});
			LispSymbol[] params = { new LispSymbol("NAME"), new LispSymbol("METHODS"), new LispSymbol("PREFERS"),
					new LispSymbol("HIER"), new LispSymbol("DEFAULT"), new LispSymbol("OBJECT"), new LispSymbol("DV") };
			LispSymbol cell = new LispSymbol("KNOWN");
			LispSymbol answer = new LispSymbol("ANSWER");
			// (known ...) answers the cell kept for dv, the table to keep one in, or nil
			// for a value no answer is kept for
			LispVal search = list(new LispSymbol("FUNCALL"), list(QUOTE, original), params[0], params[1], params[2],
					params[3], params[4], params[5], params[6]);
			LispVal keep = list(new LispSymbol("LET"), list(list(answer, search)), list(new LispSymbol("IF"), cell,
					list(new LispSymbol("SETF"), list(new LispSymbol("GETHASH"), params[6], cell), list(LIST, answer))),
					answer);
			return list(new LispSymbol("DEFUN"), DISPATCH_FIND, list(params),
					list(new LispSymbol("LET"),
							list(list(cell,
									list(new LispSymbol("FUNCALL"), list(QUOTE, known), params[1], params[2], params[3],
											params[4], params[5], params[6]))),
							list(new LispSymbol("IF"), list(new LispSymbol("CONSP"), cell),
									list(new LispSymbol("CAR"), cell), keep)));
		}

		/**
		 * Whether a search's answer is kept for the dispatch value: one {@code equal}
		 * compares by content that nothing writes afterwards -- a symbol, a number, a
		 * character, a host class, and a tagged list of strings (a keyword, the nil
		 * marker, a class designator). A vector is a new one at each dispatch, and a
		 * string may be written.
		 */
		private static boolean kept(LispVal value) {
			if (value instanceof LispCons tagged) {
				if (!(tagged.car() instanceof LispSymbol)) {
					return false;
				}
				LispVal rest = tagged.cdr();
				while (rest instanceof LispCons cons && cons.car() instanceof LispString) {
					rest = cons.cdr();
				}
				return rest instanceof LispNil;
			}
			return value instanceof LispSymbol || value instanceof LispTrue || value instanceof LispChar
					|| value instanceof LispInteger || value instanceof LispBigInteger || value instanceof LispRatio
					|| value instanceof LispDouble
					|| value instanceof LispJavaObject host && host.ref() instanceof Class<?>;
		}

		/**
		 * The definition replacing the run-time library's {@code intern} of a bare name
		 * by one handing the var it answers -- found or made, so a later pass hears of it
		 * again -- to the lowering, after the library's own definition ran.
		 */
		private LispVal tellingInterns(LispVal original) {
			LispFunction tell = new LispFunction(INTERN_BARE.name(), args -> {
				ClojureMacroEvaluator.Lowering current = this.lowering;
				if (current != null) {
					current.interned(args.get(0));
				}
				return args.get(0);
			});
			LispSymbol[] params = { new LispSymbol("NS"), new LispSymbol("NAME"), new LispSymbol("VAL"),
					new LispSymbol("VAL-P") };
			return list(new LispSymbol("DEFUN"), INTERN_BARE, list(params),
					list(new LispSymbol("FUNCALL"), list(QUOTE, tell), list(new LispSymbol("FUNCALL"),
							list(QUOTE, original), params[0], params[1], params[2], params[3])));
		}

		/**
		 * The definition replacing the run-time library's mapping of a computed
		 * namespace, refused there, by the lowering's: the mapping the lowering knows
		 * when the macro body asks, built once per state of the namespace
		 * ({@link ClojureMacroEvaluator.Lowering#nsMappingState}) and kept until the
		 * namespace changes -- an analyzer asks for every namespace's mapping after each
		 * expansion, and one mapping is several hundred var sites.
		 */
		private LispVal mappingNamespaces() {
			LispFunction mapping = new LispFunction(NS_COMPUTED_HERE.name(), args -> {
				ClojureMacroEvaluator.Lowering current = this.lowering;
				if (current == null || !(args.get(0) instanceof LispString verb)) {
					throw new LispEvalException(
							NS_COMPUTED_HERE.name() + ": no lowering drives this macro-time evaluator");
				}
				String state;
				String key;
				List<@Nullable String> parts;
				try {
					state = current.nsMappingState(args.get(1));
					key = verb.value() + state.substring(0, state.indexOf('\0') + 1);
					Mapping built = this.mappings.get(key);
					if (built != null && built.state().equals(state)) {
						return built.value();
					}
					parts = current.nsMappingParts(verb.value(), args.get(1));
				}
				catch (LispReadException ex) {
					throw new LispEvalException(ex.getMessage() == null ? ex.toString() : ex.getMessage());
				}
				// a part other namespaces hold alike is built once: the referred core
				// vars are several hundred var sites, the same for nearly every namespace
				List<LispVal> built = new ArrayList<>();
				for (int i = 0; i < parts.size(); i++) {
					String part = parts.get(i);
					LispVal known = part == null ? null : this.mappingParts.get(part);
					if (known == null) {
						LispVal lowered;
						try {
							lowered = current.nsMappingForm(verb.value(), args.get(1), i);
						}
						catch (LispReadException ex) {
							throw new LispEvalException(ex.getMessage() == null ? ex.toString() : ex.getMessage());
						}
						known = evaluate(lowered);
						if (part != null) {
							this.mappingParts.put(part, known);
						}
					}
					built.add(known);
				}
				LispVal value = built.get(0);
				if (built.size() > 1) {
					LispVal merged = LispNil.INSTANCE;
					for (int i = built.size() - 1; i >= 0; i--) {
						merged = new LispCons(list(QUOTE, built.get(i)), merged);
					}
					value = evaluate(new LispCons(NS_MAP_MERGE, merged));
				}
				this.mappings.put(key, new Mapping(state, value));
				return value;
			});
			LispSymbol[] params = { new LispSymbol("WHAT"), new LispSymbol("X") };
			return list(new LispSymbol("DEFUN"), NS_COMPUTED_HERE, list(params),
					list(new LispSymbol("FUNCALL"), list(QUOTE, mapping), params[0], params[1]));
		}

		/**
		 * The definition replacing the run-time library's {@code find-ns} or
		 * {@code all-ns} by one over the namespaces the lowering knows when the macro
		 * body asks, where the library's takes the names its call site knew: a helper of
		 * a namespace loaded earlier finds the namespace of the call it expands.
		 */
		private LispVal knowingNamespaces(LispSymbol name, LispVal original, boolean finds) {
			LispFunction known = new LispFunction(name.name(), args -> {
				ClojureMacroEvaluator.Lowering current = this.lowering;
				if (current == null) {
					return args.get(0);
				}
				List<String> names = current.namespaceNames();
				LispVal out = LispNil.INSTANCE;
				for (int i = names.size() - 1; i >= 0; i--) {
					out = new LispCons(LispString.literal(names.get(i)), out);
				}
				return out;
			});
			LispSymbol x = new LispSymbol("X");
			LispSymbol site = new LispSymbol("KNOWN");
			LispVal now = list(new LispSymbol("FUNCALL"), list(QUOTE, known), site);
			LispVal call = list(new LispSymbol("FUNCALL"), list(QUOTE, original));
			return finds ? list(new LispSymbol("DEFUN"), name, list(x, site), append(call, x, now))
					: list(new LispSymbol("DEFUN"), name, list(site), append(call, now));
		}

		private static LispVal append(LispVal head, LispVal... items) {
			List<LispVal> all = new ArrayList<>(((LispCons) head).toList());
			all.addAll(List.of(items));
			return list(all.toArray(LispVal[]::new));
		}

		private static LispVal list(LispVal... items) {
			LispVal out = LispNil.INSTANCE;
			for (int i = items.length - 1; i >= 0; i--) {
				out = new LispCons(items[i], out);
			}
			return out;
		}

		@Override
		public synchronized void lowerThrough(ClojureMacroEvaluator.Lowering lowering) {
			this.lowering = lowering;
		}

		@Override
		public synchronized void define(LispVal form) {
			this.pending.add(definition(form));
		}

		/** A {@code defun} as the function it defines, any other form as it stands. */
		private static Pending definition(LispVal form) {
			return form instanceof LispCons defun && defun.car() instanceof LispSymbol head
					&& LispNames.DEFUN.equals(head.name()) && defun.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name ? new Defun(name, form) : new Eager(form);
		}

		@Override
		public synchronized void repoint(LispSymbol cell, boolean function, LispVal form) {
			this.pending.add(new Repoint(cell, function, form));
		}

		@Override
		public synchronized void defineLazy(LispSymbol var, LispVal value, boolean special, boolean once) {
			this.pending.add(new Lazy(var, value, special, once));
		}

		@Override
		public synchronized @Nullable List<LispVal> metasOf(List<LispVal> values) {
			if (values.isEmpty()) {
				return List.of();
			}
			// one evaluation for the whole expansion: the metadata of every
			// quoted value in order (nil where it carries none)
			LispVal reads = LispNil.INSTANCE;
			for (int i = values.size() - 1; i >= 0; i--) {
				reads = new LispCons(
						new LispCons(META, new LispCons(
								new LispCons(QUOTE, new LispCons(values.get(i), LispNil.INSTANCE)), LispNil.INSTANCE)),
						reads);
			}
			LispVal answered = evaluate(new LispCons(LIST, reads));
			List<LispVal> metas = new ArrayList<>();
			LispVal run = answered;
			while (run instanceof LispCons cell) {
				metas.add(cell.car());
				run = cell.cdr();
			}
			return run instanceof LispNil && metas.size() == values.size() ? List.copyOf(metas) : null;
		}

	}

}
