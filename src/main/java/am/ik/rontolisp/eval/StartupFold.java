package am.ik.rontolisp.eval;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import am.ik.rontolisp.LispArray;
import am.ik.rontolisp.LispChar;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispFunction;
import am.ik.rontolisp.LispHashTable;
import am.ik.rontolisp.LispInstance;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispLambda;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispString;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageResolver;
import am.ik.rontolisp.compiler.FreeVarAnalyzer;
import org.jspecify.annotations.Nullable;

/**
 * What the code a closed module runs after its start-up can reach, given the heap the
 * start-up left ({@link StartupImage}, {@code .kb/startup-image.md}, "The fold"): from
 * the module's exports, every function a call, a funcall or an escape reaches, over
 * values that are the heap's own objects, the instances made after the start-up by their
 * class, the functions and closures by their code, immediates -- a field, an element, a
 * global holding what the start-up left there joined with what reached code writes. An
 * {@code if} whose test so decides has an arm no run takes.
 *
 * <p>
 * The analysis is flow-insensitive and context-insensitive: a variable is every value
 * assigned to it, a function's parameter every argument, a field of an instance made
 * after the start-up every value written to that field of that class. A value of more
 * objects than it keeps is widened to their classes, then to anything; a type test of a
 * variable gives each arm what passes it or what does not. What it does not model -- a
 * built-in it does not know -- is handed anything and may call any function it is handed.
 * It runs on a resolved copy of the program, each {@code if} found again in the program
 * by the copy's shape.
 *
 * <p>
 * Its mistakes cannot change an answer: an arm it finds no run takes becomes a trap
 * ({@code %startup-unreached}), and a function or a global is left out only where no kept
 * form names it.
 */
final class StartupFold {

	private static final String STRUCT_PREFIX = "%struct-";

	/** The objects a value keeps before it is widened to their classes. */
	private static final int OBJECTS = 24;

	/** The elements a value keeps at all. */
	private static final int ELEMENTS = 96;

	// --- values
	// ----------------------------------------------------------------------------

	/** An element of an abstract value. */
	private sealed interface El permits Imm, Ref, New, AnyOf, Fn, Lam, Made, Other {

	}

	/** An immediate: nil, t, an integer, a character, a symbol -- by {@code eql}. */
	private static final class Imm implements El {

		final String key;

		final LispVal value;

		Imm(String key, LispVal value) {
			this.key = key;
			this.value = value;
		}

		@Override
		public boolean equals(@Nullable Object other) {
			return other instanceof Imm imm && imm.key.equals(this.key);
		}

		@Override
		public int hashCode() {
			return this.key.hashCode();
		}

	}

	/** An object the start-up left: one of the heap, by identity. */
	private static final class Ref implements El {

		final LispVal object;

		Ref(LispVal object) {
			this.object = object;
		}

	}

	/** An instance of a structure made after the start-up. */
	private record New(String struct) implements El {
	}

	/** An instance of a structure, made by the start-up or after it. */
	private record AnyOf(String struct) implements El {
	}

	/** A function named by a {@code defun}. */
	private record Fn(String name) implements El {
	}

	/** A closure a {@code lambda} form or a local function made after the start-up. */
	private static final class Lam implements El {

		final Closure closure;

		Lam(Closure closure) {
			this.closure = closure;
		}

	}

	/**
	 * A list, a vector or a table made after the start-up where its code is: what it
	 * holds is what was put in one made there.
	 */
	private static final class Made implements El {

		final LispCons site;

		Made(LispCons site) {
			this.site = site;
		}

	}

	/**
	 * Something not nil that is no instance of a structure, no function and no container
	 * the walk follows: a string, a number, a stream; what it holds is anything.
	 */
	private enum Other implements El {

		OTHER

	}

	private static final Imm NIL_EL = new Imm("nil", LispNil.INSTANCE);

	private static final Imm T_EL = new Imm("t", LispTrue.INSTANCE);

	/** A built-in's answer of t or nil. */
	private static final Set<El> BOOLEAN = Set.of(NIL_EL, T_EL);

	/** An abstract value: nothing, a set of elements, or anything. */
	static final class Value {

		static final Value BOTTOM = new Value(Set.of(), false);

		static final Value TOP = new Value(Set.of(), true);

		static final Value NIL = new Value(Set.of(NIL_EL), false);

		static final Value T = new Value(Set.of(T_EL), false);

		static final Value OTHER = new Value(Set.of(Other.OTHER), false);

		static final Value BOOL = new Value(BOOLEAN, false);

		final Set<El> elements;

		final boolean top;

		private Value(Set<El> elements, boolean top) {
			this.elements = elements;
			this.top = top;
		}

		static Value of(El element) {
			return new Value(Set.of(element), false);
		}

		boolean isBottom() {
			return !this.top && this.elements.isEmpty();
		}

		boolean isNil() {
			return !this.top && this.elements.size() == 1 && this.elements.contains(NIL_EL);
		}

		boolean isNotNil() {
			return !this.top && !this.elements.isEmpty() && !this.elements.contains(NIL_EL);
		}

		@Nullable LispVal constant() {
			if (!this.top && this.elements.size() == 1 && this.elements.iterator().next() instanceof Imm imm) {
				return imm.value;
			}
			return null;
		}

		boolean differs(Value other) {
			return this.top != other.top || !this.elements.equals(other.elements);
		}

	}

	// --- the work
	// -------------------------------------------------------------------------

	/** A unit of the walk, walked again when what it read changes. */
	private static class Item {

		final IdentityHashMap<Object, Binding[]> bindings = new IdentityHashMap<>();

		boolean queued;

		final List<Binding> params = new ArrayList<>();

		Value result = Value.BOTTOM;

		final Set<Item> resultReaders = new HashSet<>();

		/** Whether it may be called with anything, by anything. */
		boolean escaped;

		/**
		 * Whether a call has reached it: it is walked again only when what it read
		 * changes.
		 */
		boolean entered;

		Binding param(int index) {
			while (this.params.size() <= index) {
				Binding b = new Binding();
				b.owner = this;
				this.params.add(b);
			}
			return this.params.get(index);
		}

	}

	/** A {@code defun}. */
	private static final class Defun extends Item {

		final String name;

		final LispCons form;

		/** Whether its body tests its one parameter's type and nothing else. */
		boolean typeTest;

		/**
		 * Whether it is a dispatcher -- a method's by its receiver's class, or the
		 * universal {@code %equals} and its kin -- with no loop and no assignment:
		 * evaluated where it is called, over what it is called with.
		 */
		boolean dispatcher;

		Defun(String name, LispCons form) {
			this.name = name;
			this.form = form;
		}

	}

	/**
	 * A {@code lambda} form's or a local function's code: what its closures capture is a
	 * binding of its own, every value its makers had there.
	 */
	private static final class Closure extends Item {

		final LispCons form;

		/** The lambda list and the body: (params . body). */
		final LispCons lambda;

		final Map<String, Binding> captured = new HashMap<>();

		/** The bindings of the code that makes it, which its body's writes reach. */
		final Map<String, List<Binding>> makers = new HashMap<>();

		/** The local functions its body may call. */
		final Map<String, Closure> localFns = new HashMap<>();

		@Nullable String blockName;

		Closure(LispCons form, LispCons lambda) {
			this.form = form;
			this.lambda = lambda;
		}

	}

	/** A form run whatever the heap holds: a method, a slot's default. */
	private static final class Root extends Item {

		final LispVal form;

		Root(LispVal form) {
			this.form = form;
		}

	}

	/** A variable's every value. */
	private static final class Binding {

		Value value = Value.BOTTOM;

		/** The work walked again when it changes, else the one walking it. */
		@Nullable Item owner;

		/** Whether it outlives one walk: a variable's, not a block's. */
		boolean persistent;

		/** The binding a refinement of it stands for, which its writes reach. */
		@Nullable Binding base;

		/** The closure whose captured variable it is, whose makers its writes reach. */
		@Nullable Closure capturedBy;

		@Nullable String capturedName;

	}

	/** A lexical scope: variables, local functions, blocks. */
	private record Scope(@Nullable Scope parent, Map<String, Binding> vars, Map<String, Closure> fns,
			Map<String, Binding> blocks) {

		Scope child() {
			return new Scope(this, new HashMap<>(), new HashMap<>(), new HashMap<>());
		}

		@Nullable Binding var(String name) {
			for (Scope s = this; s != null; s = s.parent) {
				Binding b = s.vars.get(name);
				if (b != null) {
					return b;
				}
			}
			return null;
		}

		@Nullable Closure fn(String name) {
			for (Scope s = this; s != null; s = s.parent) {
				Closure f = s.fns.get(name);
				if (f != null) {
					return f;
				}
			}
			return null;
		}

		@Nullable Binding block(String name) {
			for (Scope s = this; s != null; s = s.parent) {
				Binding b = s.blocks.get(name);
				if (b != null) {
					return b;
				}
			}
			return null;
		}

	}

	/** Whether an {@code if} the walk meets may be decided. */
	private static final class Walk {

		int opaque;

		/** How deep in a dispatcher evaluated where it is called the walk is. */
		int inline;

	}

	// --- the program
	// ---------------------------------------------------------------------

	private final Map<String, Defun> defuns = new HashMap<>();

	private final Set<String> globalNames = new HashSet<>();

	private final Map<String, Value> globals = new HashMap<>();

	private final Map<String, String> includes = new HashMap<>();

	private final Map<String, String> predicates = new HashMap<>();

	private final Map<String, String> constructors = new HashMap<>();

	/** The slot each accessor reads, by the accessor's name. */
	private final Map<String, String> accessors = new HashMap<>();

	/** The slots a structure declares itself, each with its default's form, in order. */
	private final Map<String, LinkedHashMap<String, LispVal>> slotForms = new HashMap<>();

	/**
	 * The lambda list of a constructor taking its slots by position; none for keywords.
	 */
	private final Map<String, LispVal> positional = new HashMap<>();

	/** Each structure and every one that includes it. */
	private final Map<String, Set<String>> descendants = new HashMap<>();

	private final List<String> exports = new ArrayList<>();

	private final List<LispVal> alwaysRun = new ArrayList<>();

	/** The program's cons of each cons of the resolved copy. */
	private final IdentityHashMap<LispCons, LispCons> sources = new IdentityHashMap<>();

	private final IdentityHashMap<LispCons, LispCons> resolvedOf = new IdentityHashMap<>();

	// --- the heap
	// -------------------------------------------------------------------------

	private final IdentityHashMap<LispVal, Ref> refs = new IdentityHashMap<>();

	private final IdentityHashMap<Closure, Lam> lams = new IdentityHashMap<>();

	private final IdentityHashMap<LispCons, Made> mades = new IdentityHashMap<>();

	/** What the containers made at a site hold. */
	private final IdentityHashMap<LispCons, Value> madeElements = new IdentityHashMap<>();

	private final IdentityHashMap<LispCons, Closure> closures = new IdentityHashMap<>();

	/** The heap's functions named by a {@code defun}. */
	private final List<LispVal> heapFunctions = new ArrayList<>();

	/** The resolved lambda form of each closure of the heap. */
	private final IdentityHashMap<LispLambda, LispCons> heapLambdas = new IdentityHashMap<>();

	/** The heap's instances of each structure. */
	private final Map<String, List<LispInstance>> instancesOf = new HashMap<>();

	/** The structures instances of which are made after the start-up. */
	private final Set<String> fresh = new HashSet<>();

	// --- the writes
	// -----------------------------------------------------------------------

	/** A slot of one of the heap's instances, by the instance and the slot's name. */
	private final IdentityHashMap<LispVal, Map<String, Value>> objectWrites = new IdentityHashMap<>();

	/**
	 * Every slot of the heap's instances of a structure written so, by class and slot.
	 */
	private final Map<String, Map<String, Value>> objectWritesOf = new HashMap<>();

	/** A slot of the instances of a structure made after the start-up. */
	private final Map<String, Map<String, Value>> freshWrites = new HashMap<>();

	/** A slot of any instance of a structure, the heap's or one made after. */
	private final Map<String, Map<String, Value>> classWrites = new HashMap<>();

	/** A slot of any instance at all, by the slot's name. */
	private final Map<String, Value> anyWrites = new HashMap<>();

	private final IdentityHashMap<LispVal, Value> elementWrites = new IdentityHashMap<>();

	private Value anyElementWrites = Value.BOTTOM;

	private final Map<String, Value> classSlots = new HashMap<>();

	private final Map<String, Value> allSlots = new HashMap<>();

	private final IdentityHashMap<LispVal, Value> elementJoins = new IdentityHashMap<>();

	// --- the walk
	// -------------------------------------------------------------------------

	private final ArrayDeque<Item> queue = new ArrayDeque<>();

	private Item current = new Item();

	private boolean again;

	private final Map<String, Set<Item>> globalReaders = new HashMap<>();

	private final Map<String, Set<Item>> slotReaders = new HashMap<>();

	private final Set<Item> elementReaders = new HashSet<>();

	/**
	 * The work that read what a container holds, by the container (an object or a site).
	 */
	private final IdentityHashMap<Object, Set<Item>> containerReaders = new IdentityHashMap<>();

	private void readsContainer(Object container) {
		this.containerReaders.computeIfAbsent(container, key -> new HashSet<>()).add(this.current);
	}

	private void changedContainer(Object container) {
		for (Item reader : this.containerReaders.getOrDefault(container, Set.of())) {
			enqueue(reader);
		}
	}

	/** The cells of a body whose form a walk evaluated. */
	private final Set<LispCons> walkedCells = Collections.newSetFromMap(new IdentityHashMap<>());

	private final IdentityHashMap<LispCons, LispVal> tailCause = new IdentityHashMap<>();

	IdentityHashMap<LispCons, LispVal> tailCauses() {
		IdentityHashMap<LispCons, LispVal> out = new IdentityHashMap<>();
		this.tailCause.forEach((tail, cause) -> {
			LispCons source = this.sources.get(tail);
			if (source != null) {
				out.put(source, cause);
			}
		});
		return out;
	}

	/** The rest of a body after a form a walk found never returns. */
	private final Set<LispCons> cutTails = Collections.newSetFromMap(new IdentityHashMap<>());

	/** Of each {@code if} walked: 1 its consequent taken, 2 its alternative. */
	private final IdentityHashMap<LispCons, int[]> arms = new IdentityHashMap<>();

	private final LinkedHashMap<String, Defun> reached = new LinkedHashMap<>();

	private boolean globalsUnknown;

	/** The time the analysis may take before it gives up deciding anything. */
	private static final long BUDGET_NANOS = Long.getLong("rontolisp.startup-image.fold.budget-ms", 60_000L)
			* 1_000_000L;

	private long walks;

	/** Whether the analysis ran past its budget: then it decides nothing. */
	private boolean abandoned;

	private boolean readsUnknown;

	/**
	 * @param program the program's top-level forms
	 * @param frozen the value a global's definition (a form of the program) holds where
	 * the start-up left it, or {@code null} for none
	 * @param heap the objects the program's globals hold, and every one they reach
	 * @param heapLambda the program's {@code lambda} form of a closure of the heap
	 */
	StartupFold(List<LispVal> program, Function<LispCons, @Nullable LispVal> frozen, List<LispVal> heap,
			Function<LispLambda, @Nullable LispCons> heapLambda) {
		List<LispVal> resolved = new PackageResolver().resolveProgram(program);
		for (int i = 0; i < program.size(); i++) {
			correspond(program.get(i), resolved.get(i));
		}
		for (LispVal form : resolved) {
			index(form);
		}
		for (Map.Entry<String, String> include : this.includes.entrySet()) {
			for (String at = include.getKey(); at != null; at = this.includes.get(at)) {
				this.descendants.computeIfAbsent(at, key -> new HashSet<>()).add(include.getKey());
			}
		}
		for (LispVal object : heap) {
			if (object instanceof LispInstance instance) {
				this.instancesOf.computeIfAbsent(structureOf(instance.layout().tag()), key -> new ArrayList<>())
					.add(instance);
			}
			else if (object instanceof LispLambda named && named.name() != null) {
				this.heapFunctions.add(named);
			}
			else if (object instanceof LispLambda closure && closure.name() == null) {
				LispCons form = heapLambda.apply(closure);
				LispCons made = form == null ? null : this.resolvedOf.get(form);
				if (made != null) {
					this.heapLambdas.put(closure, made);
				}
			}
		}
		for (LispVal form : resolved) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& ("DEFVAR".equals(head.name()) || "DEFPARAMETER".equals(head.name()))
					&& cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
				LispCons source = this.sources.get(cons);
				LispVal value = source == null ? null : frozen.apply(source);
				this.globals.put(name.name(), value == null ? Value.TOP : valueOf(value));
			}
		}
	}

	private void correspond(LispVal source, LispVal resolved) {
		ArrayDeque<LispVal[]> work = new ArrayDeque<>();
		work.push(new LispVal[] { source, resolved });
		while (!work.isEmpty()) {
			LispVal[] pair = work.pop();
			if (!(pair[0] instanceof LispCons original) || !(pair[1] instanceof LispCons made)
					|| this.sources.containsKey(made)) {
				continue;
			}
			this.sources.put(made, original);
			this.resolvedOf.putIfAbsent(original, made);
			work.push(new LispVal[] { original.cdr(), made.cdr() });
			work.push(new LispVal[] { original.car(), made.car() });
		}
	}

	private void index(LispVal form) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)) {
			return;
		}
		String op = head.name();
		switch (op) {
			case "DEFUN", "RONTOLISP:ASYNC-DEFUN" -> {
				if (cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
					this.defuns.putIfAbsent(name.name(), new Defun(name.name(), cons));
				}
			}
			case "DEFVAR", "DEFPARAMETER", "DEFCONSTANT" -> {
				if (cons.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
					this.globalNames.add(name.name());
					if ("DEFCONSTANT".equals(op) && rest.cdr() instanceof LispCons value) {
						this.globals.put(name.name(), constantValue(value.car()));
					}
				}
			}
			case "DEFSTRUCT" -> indexStruct(cons);
			case "RONTOLISP:WASM-EXPORT" -> {
				if (cons.cdr() instanceof LispCons rest && designator(rest.car()) instanceof String name) {
					this.exports.add(name);
				}
			}
			case "PROGN" -> {
				for (LispVal item = cons.cdr(); item instanceof LispCons c; item = c.cdr()) {
					index(c.car());
				}
			}
			case "DEFMETHOD", "DEFCLASS", "DEFINE-CONDITION", "DEFGENERIC" -> this.alwaysRun.add(cons);
			default -> {
			}
		}
	}

	/**
	 * After the structures are known: which functions only test their parameter's type.
	 */
	private void indexTypeTests() {
		for (Defun defun : this.defuns.values()) {
			defun.typeTest = isTypeTest(defun.form);
			if (defun.typeTest) {
				continue;
			}
			LispCons rest = (LispCons) defun.form.cdr();
			defun.dispatcher = (defun.name.endsWith("%v") || UNIVERSAL.contains(defun.name))
					&& straightLine(rest.cdr());
		}
	}

	/** The universal dispatchers of a lowered Java program's objects. */
	private static final Set<String> UNIVERSAL = Set.of("%equals", "%hash", "%string");

	/**
	 * Whether a body has no loop and no assignment: one walk sees each variable whole.
	 */
	private static boolean straightLine(LispVal form) {
		ArrayDeque<LispVal> work = new ArrayDeque<>();
		work.push(form);
		while (!work.isEmpty()) {
			if (work.pop() instanceof LispCons c) {
				if (c.car() instanceof LispSymbol head && LOOPS.contains(head.name())) {
					return false;
				}
				work.push(c.car());
				work.push(c.cdr());
			}
		}
		return true;
	}

	private static final Set<String> LOOPS = Set.of("WHILE", "DO", "DO*", "DOLIST", "DOTIMES", "LOOP", "TAGBODY", "GO",
			"SETQ", "PSETQ", "SETF", "FLET", "LABELS", "LAMBDA", "FUNCTION");

	private static Value constantValue(LispVal form) {
		if (form instanceof LispCons quoted && quoted.car() instanceof LispSymbol q && "QUOTE".equals(q.name())
				&& quoted.cdr() instanceof LispCons datum) {
			return immediate(datum.car());
		}
		if (form instanceof LispSymbol symbol && !(form instanceof LispNil) && !(form instanceof LispTrue)
				&& !symbol.name().startsWith(":")) {
			return Value.TOP;
		}
		return immediate(form);
	}

	private static Value immediate(LispVal form) {
		Imm imm = imm(form);
		return imm != null ? Value.of(imm) : Value.OTHER;
	}

	private static @Nullable Imm imm(LispVal value) {
		return switch (value) {
			case LispNil nil -> NIL_EL;
			case LispTrue t -> T_EL;
			case LispInteger i -> new Imm("i" + i.value(), value);
			case LispChar c -> new Imm("c" + c.codePoint(), value);
			case LispSymbol s -> new Imm("s" + s.name(), value);
			default -> null;
		};
	}

	private void indexStruct(LispCons cons) {
		if (!(cons.cdr() instanceof LispCons rest)) {
			return;
		}
		String name;
		String predicate;
		String conc;
		List<String> made = new ArrayList<>();
		boolean defaultConstructor = true;
		if (rest.car() instanceof LispCons spec && spec.car() instanceof LispSymbol named) {
			name = named.name();
			predicate = name + "-P";
			conc = name + "-";
			for (LispVal option = spec.cdr(); option instanceof LispCons o; option = o.cdr()) {
				if (!(o.car() instanceof LispCons opt) || !(opt.car() instanceof LispSymbol key)) {
					continue;
				}
				LispVal arg = opt.cdr() instanceof LispCons a ? a.car() : null;
				switch (key.name()) {
					case ":INCLUDE" -> {
						if (arg instanceof LispSymbol parent) {
							this.includes.put(name, parent.name());
						}
					}
					case ":PREDICATE" ->
						predicate = arg instanceof LispSymbol p && !(arg instanceof LispNil) ? p.name() : null;
					case ":CONC-NAME" ->
						conc = arg instanceof LispSymbol c && !(arg instanceof LispNil) ? c.name() : "";
					case ":CONSTRUCTOR" -> {
						defaultConstructor = false;
						if (arg instanceof LispSymbol c && !(arg instanceof LispNil)) {
							made.add(c.name());
							if (opt.cdr() instanceof LispCons a && a.cdr() instanceof LispCons list) {
								this.positional.put(c.name(), list.car());
							}
						}
					}
					default -> {
					}
				}
			}
		}
		else if (rest.car() instanceof LispSymbol named) {
			name = named.name();
			predicate = name + "-P";
			conc = name + "-";
		}
		else {
			return;
		}
		if (predicate != null) {
			this.predicates.put(predicate, name);
		}
		if (defaultConstructor) {
			made.add("MAKE-" + name);
		}
		for (String constructor : made) {
			this.constructors.put(constructor, name);
		}
		for (LispVal slot = rest.cdr(); slot instanceof LispCons c; slot = c.cdr()) {
			LispVal spec = c.car();
			LispSymbol slotName = spec instanceof LispSymbol s && !(spec instanceof LispNil) ? s
					: spec instanceof LispCons sc && sc.car() instanceof LispSymbol s && !(sc.car() instanceof LispNil)
							? s : null;
			if (slotName == null) {
				continue;
			}
			String bare = bare(slotName.name());
			this.accessors.put(conc + bare, bare);
			this.slotForms.computeIfAbsent(name, key -> new LinkedHashMap<>())
				.put(bare,
						spec instanceof LispCons sc && sc.cdr() instanceof LispCons def ? def.car() : LispNil.INSTANCE);
			// Slot defaults run where an instance is made, whatever made it.
			if (spec instanceof LispCons sc && sc.cdr() instanceof LispCons def && def.car() instanceof LispCons) {
				this.alwaysRun.add(new LispCons(def.car(), LispNil.INSTANCE));
			}
		}
	}

	private static String bare(String name) {
		int at = name.lastIndexOf(':');
		return at >= 0 ? name.substring(at + 1) : name;
	}

	/**
	 * Whether a function's body tests its one parameter's type and nothing else
	 * ({@code C%is} and its kin): a call of it is decided element by element.
	 */
	private boolean isTypeTest(LispCons defun) {
		if (!(defun.cdr() instanceof LispCons rest) || !(rest.cdr() instanceof LispCons list)
				|| !(list.car() instanceof LispCons params) || !(params.car() instanceof LispSymbol param)
				|| !(params.cdr() instanceof LispNil) || !(list.cdr() instanceof LispCons body)
				|| !(body.cdr() instanceof LispNil)) {
			return false;
		}
		return typeTestForm(body.car(), Set.of(param.name()), 0);
	}

	private boolean typeTestForm(LispVal form, Set<String> vars, int depth) {
		if (depth > 64) {
			return false;
		}
		if (form instanceof LispNil || form instanceof LispTrue) {
			return true;
		}
		if (form instanceof LispSymbol symbol) {
			return vars.contains(symbol.name());
		}
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)) {
			return false;
		}
		List<LispVal> args = cons.cdr() instanceof LispCons a ? a.toList() : List.of();
		String op = head.name();
		return switch (op) {
			case "IF", "OR", "AND", "NOT", "NULL" -> args.stream().allMatch(arg -> typeTestForm(arg, vars, depth + 1));
			case "LET" -> {
				if (args.size() != 2 || !(args.get(0) instanceof LispCons bindings)) {
					yield false;
				}
				Set<String> inner = new HashSet<>(vars);
				for (LispVal b : bindings.toList()) {
					if (!(b instanceof LispCons pair) || !(pair.car() instanceof LispSymbol v)
							|| !(pair.cdr() instanceof LispCons init) || !typeTestForm(init.car(), vars, depth + 1)) {
						yield false;
					}
					inner.add(v.name());
				}
				yield typeTestForm(args.get(1), inner, depth + 1);
			}
			case "%OBJ-WHICH", "%OBJ-IS" ->
				args.size() >= 2 && args.get(0) instanceof LispSymbol s && vars.contains(s.name())
						&& args.subList(1, args.size()).stream().allMatch(LispCons.class::isInstance);
			default -> (this.predicates.containsKey(op) || TYPE_PREDICATES.contains(op)) && args.size() == 1
					&& args.get(0) instanceof LispSymbol s && vars.contains(s.name());
		};
	}

	/** The built-in tests of a type no structure's instance and no function passes. */
	private static final Set<String> TYPE_PREDICATES = Set.of("SIMPLE-STRING-P", "STRINGP", "INTEGERP", "FLOATP",
			"CHARACTERP", "NUMBERP", "SYMBOLP", "CONSP", "LISTP", "VECTORP", "ARRAYP", "SIMPLE-VECTOR-P", "KEYWORDP",
			"HASH-TABLE-P", "RATIONALP", "REALP");

	// --- values of the heap
	// --------------------------------------------------------------

	private Ref ref(LispVal object) {
		return this.refs.computeIfAbsent(object, Ref::new);
	}

	private Value valueOf(LispVal value) {
		Imm imm = imm(value);
		return imm != null ? Value.of(imm) : Value.of(ref(value));
	}

	private Value join(Value a, Value b) {
		if (a.top || b.top) {
			if (!a.top) {
				escape(a);
			}
			if (!b.top) {
				escape(b);
			}
			return Value.TOP;
		}
		if (a.elements.isEmpty()) {
			return b;
		}
		if (b.elements.isEmpty() || a.elements.containsAll(b.elements)) {
			return a;
		}
		if (b.elements.containsAll(a.elements)) {
			return b;
		}
		Set<El> union = new LinkedHashSet<>(a.elements);
		union.addAll(b.elements);
		return widened(union);
	}

	/** A set of elements as a value: past the objects it keeps, their classes. */
	private Value widened(Set<El> elements) {
		int objects = 0;
		for (El el : elements) {
			if (el instanceof Ref || el instanceof New) {
				objects++;
			}
		}
		Set<El> kept = elements;
		if (objects > OBJECTS) {
			kept = new LinkedHashSet<>();
			for (El el : elements) {
				switch (el) {
					case Ref ref when ref.object instanceof LispInstance instance ->
						kept.add(new AnyOf(structureOf(instance.layout().tag())));
					case Ref ref -> {
						// what a widened function is called with is anything
						escape(Value.of(ref));
						kept.add(Other.OTHER);
					}
					case New made -> kept.add(new AnyOf(made.struct()));
					default -> kept.add(el);
				}
			}
		}
		if (kept.size() > ELEMENTS) {
			escape(new Value(kept, false));
			return Value.TOP;
		}
		return new Value(Collections.unmodifiableSet(normalized(kept)), false);
	}

	/**
	 * A set of elements with what another of them already stands for left out: an
	 * instance of a class any of whose instances it holds, a container where it holds
	 * something whose contents are anything. A join is then never smaller than what it
	 * joined.
	 */
	private static Set<El> normalized(Set<El> elements) {
		Set<String> classes = new HashSet<>();
		boolean other = false;
		for (El el : elements) {
			if (el instanceof AnyOf any) {
				classes.add(any.struct());
			}
			other |= el instanceof Other;
		}
		if (classes.isEmpty() && !other) {
			return elements;
		}
		Set<El> kept = new LinkedHashSet<>();
		for (El el : elements) {
			boolean subsumed = switch (el) {
				case Ref ref when ref.object instanceof LispInstance instance ->
					classes.contains(structureOf(instance.layout().tag()));
				case Ref ref -> other && !(ref.object instanceof LispLambda) && !(ref.object instanceof LispFunction);
				case New made -> classes.contains(made.struct());
				case Made made -> other;
				default -> false;
			};
			if (!subsumed) {
				kept.add(el);
			}
		}
		return kept;
	}

	/** Anything this value holds that is a function may be called with anything. */
	private void escape(Value value) {
		for (El el : value.elements) {
			switch (el) {
				case Fn fn -> {
					Defun defun = this.defuns.get(fn.name());
					if (defun != null) {
						reach(defun);
						escapeItem(defun);
					}
				}
				case Lam lam -> escapeItem(lam.closure);
				case Ref ref when ref.object instanceof LispLambda made -> {
					Item item = made.name() != null ? this.defuns.get(made.name()) : heapClosure(made);
					if (item instanceof Defun defun) {
						reach(defun);
					}
					if (item != null) {
						escapeItem(item);
					}
				}
				default -> {
				}
			}
		}
	}

	/**
	 * The functions a quoted symbol of reached code names, which a call of anything may
	 * call.
	 */
	private final Set<String> quotedNames = new HashSet<>();

	private boolean anythingCalled;

	private void callsAnything() {
		if (this.anythingCalled) {
			return;
		}
		this.anythingCalled = true;
		for (String name : this.quotedNames) {
			escape(Value.of(new Fn(name)));
		}
	}

	private void escapeItem(Item item) {
		if (item.escaped) {
			return;
		}
		item.escaped = true;
		enqueue(item);
	}

	private static @Nullable String classOf(El el) {
		return switch (el) {
			case Ref ref when ref.object instanceof LispInstance instance -> structureOf(instance.layout().tag());
			case New made -> made.struct();
			case AnyOf any -> any.struct();
			default -> null;
		};
	}

	// --- the fixpoint
	// --------------------------------------------------------------------

	/** Runs the analysis to its fixpoint. */
	void run() {
		indexTypeTests();
		for (String export : this.exports) {
			Defun defun = this.defuns.get(export);
			if (defun != null) {
				reach(defun);
				escapeItem(defun);
			}
		}
		for (LispVal form : this.alwaysRun) {
			enqueue(new Root(form));
		}
		// A closure of the heap may be called by anything that reaches it, through a path
		// the walk keeps no track of: it is called with anything.
		for (LispLambda closure : this.heapLambdas.keySet()) {
			escape(Value.of(ref(closure)));
		}
		for (LispVal function : this.heapFunctions) {
			escape(Value.of(ref(function)));
		}
		long deadline = System.nanoTime() + BUDGET_NANOS;
		while (!this.queue.isEmpty()) {
			if (++this.walks % 1024 == 0 && System.nanoTime() > deadline) {
				// past its budget the analysis decides nothing: the program compiles as
				// it is
				this.abandoned = true;
				this.queue.clear();
				break;
			}
			Item item = this.queue.poll();
			item.queued = false;
			this.current = item;
			this.again = false;
			switch (item) {
				case Defun defun -> walkDefun(defun, defun);
				case Closure closure -> walkClosure(closure);
				case Root root -> {
					Walk walk = new Walk();
					walk.opaque++;
					walkAll(root.form, root(), walk);
				}
				default -> {
				}
			}
			if (this.again) {
				enqueue(item);
			}
		}
	}

	private void enqueue(Item item) {
		if (!item.queued) {
			item.queued = true;
			this.queue.add(item);
		}
	}

	private void reach(Defun defun) {
		if (this.reached.putIfAbsent(defun.name, defun) == null) {
			enqueue(defun);
		}
	}

	private Scope root() {
		return new Scope(null, new HashMap<>(), new HashMap<>(), new HashMap<>());
	}

	private static Binding top() {
		Binding b = new Binding();
		b.value = Value.TOP;
		return b;
	}

	private void walkDefun(Defun defun, Item item) {
		LispCons rest = (LispCons) defun.form.cdr();
		if (!(rest.cdr() instanceof LispCons lambdaList)) {
			return;
		}
		Scope scope = root();
		bindLambdaList(lambdaList.car(), scope, item, new Walk());
		Binding block = new Binding();
		scope.blocks.put(defun.name, block);
		Value result = body(lambdaList.cdr(), scope, new Walk());
		answer(item, join(result, block.value));
	}

	/**
	 * A dispatcher evaluated where it is called: its parameters what it is called with
	 * here, its arms the ones this call's values take.
	 */
	private Value inline(Defun defun, List<Value> args, Walk walk) {
		LispCons rest = (LispCons) defun.form.cdr();
		if (!(rest.cdr() instanceof LispCons list)) {
			return Value.TOP;
		}
		Scope scope = root();
		boolean required = true;
		int index = 0;
		for (LispVal entry = list.car(); entry instanceof LispCons c; entry = c.cdr()) {
			if (c.car() instanceof LispSymbol symbol && symbol.name().startsWith("&")) {
				required = false;
				continue;
			}
			LispSymbol named = c.car() instanceof LispSymbol symbol ? symbol
					: c.car() instanceof LispCons spec && spec.car() instanceof LispSymbol symbol ? symbol : null;
			if (named == null) {
				continue;
			}
			Binding b = new Binding();
			b.value = required && index < args.size() ? args.get(index) : Value.TOP;
			index++;
			scope.vars.put(named.name(), b);
		}
		for (int i = index; i < args.size(); i++) {
			escape(args.get(i));
		}
		Binding block = new Binding();
		scope.blocks.put(defun.name, block);
		walk.inline++;
		try {
			return join(body(list.cdr(), scope, walk), block.value);
		}
		finally {
			walk.inline--;
		}
	}

	private void walkClosure(Closure closure) {
		Scope scope = root();
		scope.vars.putAll(closure.captured);
		scope.fns.putAll(closure.localFns);
		Scope inner = scope.child();
		bindLambdaList(closure.lambda.car(), inner, closure, new Walk());
		Binding block = new Binding();
		if (closure.blockName != null) {
			inner.blocks.put(closure.blockName, block);
		}
		Value result = body(closure.lambda.cdr(), inner, new Walk());
		answer(closure, join(result, block.value));
	}

	private void answer(Item item, Value result) {
		Value joined = join(item.result, result);
		if (joined.differs(item.result)) {
			item.result = joined;
			for (Item reader : item.resultReaders) {
				enqueue(reader);
			}
		}
	}

	/**
	 * Binds a lambda list: its required names to the item's parameters, the rest to
	 * anything.
	 */
	private void bindLambdaList(LispVal list, Scope scope, Item item, Walk walk) {
		boolean required = true;
		int index = 0;
		for (LispVal entry = list; entry instanceof LispCons c; entry = c.cdr()) {
			LispVal spec = c.car();
			if (spec instanceof LispSymbol symbol && symbol.name().startsWith("&")) {
				required = false;
				continue;
			}
			String name;
			if (spec instanceof LispSymbol symbol) {
				name = symbol.name();
			}
			else if (spec instanceof LispCons pair && pair.car() instanceof LispSymbol symbol) {
				name = symbol.name();
				if (pair.cdr() instanceof LispCons def) {
					escape(eval(def.car(), scope, walk));
				}
			}
			else if (spec instanceof LispCons pair && pair.car() instanceof LispCons keyed
					&& keyed.cdr() instanceof LispCons var && var.car() instanceof LispSymbol symbol) {
				name = symbol.name();
			}
			else {
				continue;
			}
			Binding binding;
			if (required) {
				binding = item.param(index++);
				if (item.escaped) {
					join(binding, Value.TOP);
				}
			}
			else {
				binding = top();
			}
			scope.vars.put(name, binding);
		}
	}

	private void join(Binding binding, Value value) {
		Value joined = join(binding.value, value);
		if (joined.differs(binding.value)) {
			binding.value = joined;
			if (binding.owner != null) {
				enqueue(binding.owner);
			}
			else if (binding.persistent) {
				this.again = true;
			}
		}
	}

	private void globalsAnyhow() {
		if (this.globalsUnknown) {
			return;
		}
		this.globalsUnknown = true;
		this.globals.values().forEach(this::escape);
	}

	private void write(String global, Value value) {
		Value now = this.globals.getOrDefault(global, Value.BOTTOM);
		Value joined = join(now, value);
		if (joined.differs(now)) {
			this.globals.put(global, joined);
			for (Item reader : this.globalReaders.getOrDefault(global, Set.of())) {
				enqueue(reader);
			}
		}
	}

	private final Map<String, Set<Item>> freshReaders = new HashMap<>();

	private void made(String struct) {
		if (this.fresh.add(struct)) {
			for (Item reader : this.freshReaders.getOrDefault(struct, Set.of())) {
				enqueue(reader);
			}
		}
	}

	// --- the evaluation
	// ------------------------------------------------------------------

	private Value body(LispVal forms, Scope scope, Walk walk) {
		Value last = Value.NIL;
		for (LispVal form = forms; form instanceof LispCons cons; form = cons.cdr()) {
			if (isDeclare(cons.car())) {
				continue;
			}
			if (walk.opaque == 0) {
				this.walkedCells.add(cons);
			}
			last = eval(cons.car(), scope, walk);
			if (last.isBottom() && walk.opaque == 0) {
				// a form that never returns: no run reaches what follows it
				if (cons.cdr() instanceof LispCons tail) {
					this.cutTails.add(tail);
					this.tailCause.put(tail, cons.car());
				}
				return Value.BOTTOM;
			}
		}
		return last;
	}

	private static boolean isDeclare(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head && "DECLARE".equals(head.name());
	}

	/** Walks every subform as code, deciding nothing. */
	private void walkAll(LispVal form, Scope scope, Walk walk) {
		walk.opaque++;
		try {
			for (LispVal item = form; item instanceof LispCons cons; item = cons.cdr()) {
				if (cons.car() instanceof LispCons) {
					escape(eval(cons.car(), scope, walk));
				}
			}
		}
		finally {
			walk.opaque--;
		}
	}

	private Value variable(String name, Scope scope) {
		Binding local = scope.var(name);
		if (local != null) {
			return local.value;
		}
		if (name.startsWith(":")) {
			return Value.of(new Imm("s" + name, new LispSymbol(name)));
		}
		if (!this.globalNames.contains(name) || this.globalsUnknown) {
			return Value.TOP;
		}
		this.globalReaders.computeIfAbsent(name, key -> new HashSet<>()).add(this.current);
		Value global = this.globals.get(name);
		return global != null ? global : Value.TOP;
	}

	private void assign(String name, Value value, Scope scope) {
		Binding local = scope.var(name);
		if (local == null) {
			write(name, value);
			return;
		}
		assignBinding(local, value);
	}

	private void assignBinding(Binding local, Value value) {
		join(local, value);
		if (local.base != null) {
			assignBinding(local.base, value);
		}
		if (local.capturedBy != null && local.capturedName != null) {
			for (Binding maker : local.capturedBy.makers.getOrDefault(local.capturedName, List.of())) {
				join(maker, value);
			}
		}
	}

	Value eval(LispVal form, Scope scope, Walk walk) {
		switch (form) {
			case LispNil nil -> {
				return Value.NIL;
			}
			case LispTrue t -> {
				return Value.T;
			}
			case LispSymbol symbol -> {
				return variable(symbol.name(), scope);
			}
			case LispCons cons -> {
				return evalCons(cons, scope, walk);
			}
			default -> {
				Imm imm = imm(form);
				return imm != null ? Value.of(imm) : Value.OTHER;
			}
		}
	}

	private Value evalCons(LispCons cons, Scope scope, Walk walk) {
		if (!(cons.car() instanceof LispSymbol head)) {
			if (cons.car() instanceof LispCons lambda) {
				Value fn = eval(lambda, scope, walk);
				return funcall(fn, values(cons.cdr(), scope, walk), false);
			}
			escapeAll(values(cons.cdr(), scope, walk));
			return Value.TOP;
		}
		String op = head.name();
		LispVal rest = cons.cdr();
		switch (op) {
			case "QUOTE" -> {
				if (rest instanceof LispCons datum && datum.car() instanceof LispSymbol named
						&& this.defuns.containsKey(named.name()) && this.quotedNames.add(named.name())
						&& this.anythingCalled) {
					escape(Value.of(new Fn(named.name())));
				}
				return rest instanceof LispCons datum ? immediate(datum.car()) : Value.NIL;
			}
			case "FUNCTION" -> {
				return function(rest instanceof LispCons f ? f.car() : LispNil.INSTANCE, scope);
			}
			case "LAMBDA" -> {
				return lambda(cons, cons, scope, null);
			}
			case "IF" -> {
				return evalIf(cons, scope, walk);
			}
			case "PROGN", "LOCALLY" -> {
				return body(rest, scope, walk);
			}
			case "THE" -> {
				return rest instanceof LispCons type && type.cdr() instanceof LispCons value
						? eval(value.car(), scope, walk) : Value.TOP;
			}
			case "DECLARE" -> {
				return Value.NIL;
			}
			case "LET", "LET*" -> {
				return let(rest, "LET*".equals(op), scope, walk);
			}
			case "SETQ", "PSETQ" -> {
				Value last = Value.NIL;
				for (LispVal pair = rest; pair instanceof LispCons var
						&& var.cdr() instanceof LispCons value; pair = value.cdr()) {
					last = eval(value.car(), scope, walk);
					if (last.isBottom() && walk.opaque == 0) {
						return Value.BOTTOM;
					}
					if (var.car() instanceof LispSymbol name) {
						assign(name.name(), last, scope);
					}
				}
				return last;
			}
			case "SETF" -> {
				return setf(rest, scope, walk);
			}
			case "FUNCALL", "APPLY", "MULTIPLE-VALUE-CALL" -> {
				if (!(rest instanceof LispCons fn)) {
					return Value.TOP;
				}
				Value set = setterCall(fn, scope, walk);
				if (set != null) {
					return set;
				}
				Value f = eval(fn.car(), scope, walk);
				if (f.isBottom()) {
					return Value.BOTTOM;
				}
				List<Value> args = values(fn.cdr(), scope, walk);
				return blocked(args) ? Value.BOTTOM : funcall(f, args, !"FUNCALL".equals(op));
			}
			case "BLOCK" -> {
				if (!(rest instanceof LispCons named) || !(named.car() instanceof LispSymbol name)) {
					return Value.TOP;
				}
				Scope inner = scope.child();
				Binding block = new Binding();
				inner.blocks.put(name.name(), block);
				return join(body(named.cdr(), inner, walk), block.value);
			}
			case "%BLOCK" -> {
				Scope inner = scope.child();
				Binding block = new Binding();
				inner.blocks.put("NIL", block);
				return join(body(rest, inner, walk), block.value);
			}
			case "RETURN-FROM" -> {
				if (rest instanceof LispCons named && named.car() instanceof LispSymbol name) {
					Value value = named.cdr() instanceof LispCons v ? eval(v.car(), scope, walk) : Value.NIL;
					Binding block = scope.block(name.name());
					if (block != null) {
						join(block, value);
					}
					else {
						escape(value);
					}
				}
				return Value.BOTTOM;
			}
			case "RETURN" -> {
				Value value = rest instanceof LispCons v ? eval(v.car(), scope, walk) : Value.NIL;
				Binding block = scope.block("NIL");
				if (block != null) {
					join(block, value);
				}
				else {
					escape(value);
				}
				return Value.BOTTOM;
			}
			case "WHILE" -> {
				if (rest instanceof LispCons test) {
					Value t = eval(test.car(), scope, walk);
					if (!t.isNil()) {
						body(test.cdr(), scope, walk);
					}
				}
				return Value.NIL;
			}
			case "DO", "DO*" -> {
				return evalDo(rest, scope, walk);
			}
			case "AND" -> {
				Value result = Value.BOTTOM;
				for (LispVal item = rest; item instanceof LispCons c; item = c.cdr()) {
					Value v = eval(c.car(), scope, walk);
					if (!(c.cdr() instanceof LispCons)) {
						return join(result, v);
					}
					if (v.isBottom()) {
						return result;
					}
					if (v.isNil()) {
						return join(result, Value.NIL);
					}
					if (!v.isNotNil()) {
						result = join(result, Value.NIL);
					}
				}
				return result.isBottom() ? Value.T : result;
			}
			case "OR" -> {
				Value result = Value.BOTTOM;
				for (LispVal item = rest; item instanceof LispCons c; item = c.cdr()) {
					Value v = eval(c.car(), scope, walk);
					if (!(c.cdr() instanceof LispCons)) {
						return join(result, v);
					}
					if (v.isBottom()) {
						return result;
					}
					if (v.isNotNil()) {
						return join(result, v);
					}
					if (!v.isNil()) {
						result = join(result, v);
					}
				}
				return result.isBottom() ? Value.NIL : result;
			}
			case "COND" -> {
				Value result = Value.BOTTOM;
				for (LispVal item = rest; item instanceof LispCons c; item = c.cdr()) {
					if (!(c.car() instanceof LispCons clause)) {
						continue;
					}
					Value test = eval(clause.car(), scope, walk);
					if (test.isNil()) {
						continue;
					}
					Value v = clause.cdr() instanceof LispCons ? body(clause.cdr(), scope, walk) : test;
					result = join(result, v);
					if (test.isNotNil()) {
						return result;
					}
				}
				return join(result, Value.NIL);
			}
			case "WHEN", "UNLESS" -> {
				if (!(rest instanceof LispCons test)) {
					return Value.NIL;
				}
				Value t = eval(test.car(), scope, walk);
				boolean runs = "WHEN".equals(op) ? !t.isNil() : !t.isNotNil();
				return runs ? join(body(test.cdr(), scope, walk), Value.NIL) : Value.NIL;
			}
			case "HANDLER-CASE" -> {
				if (!(rest instanceof LispCons protectedForm)) {
					return Value.TOP;
				}
				Value result = eval(protectedForm.car(), scope, walk);
				for (LispVal item = protectedForm.cdr(); item instanceof LispCons c; item = c.cdr()) {
					if (c.car() instanceof LispCons clause && clause.cdr() instanceof LispCons vars) {
						Scope inner = scope.child();
						for (LispVal var = vars.car(); var instanceof LispCons v; var = v.cdr()) {
							if (v.car() instanceof LispSymbol name) {
								inner.vars.put(name.name(), top());
							}
						}
						result = join(result, body(vars.cdr(), inner, walk));
					}
				}
				return result;
			}
			case "UNWIND-PROTECT", "MULTIPLE-VALUE-PROG1", "PROG1" -> {
				Value first = rest instanceof LispCons f ? eval(f.car(), scope, walk) : Value.NIL;
				if (rest instanceof LispCons f) {
					body(f.cdr(), scope, walk);
				}
				return first;
			}
			case "RONTOLISP:WITH-MUTEX" -> {
				if (rest instanceof LispCons spec) {
					for (LispVal m = spec.car(); m instanceof LispCons mc; m = mc.cdr()) {
						eval(mc.car(), scope, walk);
					}
					return body(spec.cdr(), scope, walk);
				}
				return Value.TOP;
			}
			case "FLET", "LABELS" -> {
				return flet(rest, "LABELS".equals(op), scope, walk);
			}
			case "MULTIPLE-VALUE-BIND", "DESTRUCTURING-BIND" -> {
				if (!(rest instanceof LispCons vars) || !(vars.cdr() instanceof LispCons valueForm)) {
					return Value.TOP;
				}
				escape(eval(valueForm.car(), scope, walk));
				Scope inner = scope.child();
				bindAnything(vars.car(), inner);
				return body(valueForm.cdr(), inner, walk);
			}
			case "DOLIST", "DOTIMES" -> {
				if (!(rest instanceof LispCons spec) || !(spec.car() instanceof LispCons var)) {
					return Value.TOP;
				}
				Scope inner = scope.child();
				if (var.cdr() instanceof LispCons over) {
					escape(eval(over.car(), scope, walk));
				}
				if (var.car() instanceof LispSymbol name) {
					inner.vars.put(name.name(), top());
				}
				Binding block = new Binding();
				inner.blocks.put("NIL", block);
				body(spec.cdr(), inner, walk);
				if (var.cdr() instanceof LispCons over && over.cdr() instanceof LispCons result) {
					return join(eval(result.car(), inner, walk), block.value);
				}
				return join(Value.NIL, block.value);
			}
			case "CATCH" -> {
				if (rest instanceof LispCons tag) {
					eval(tag.car(), scope, walk);
					escape(body(tag.cdr(), scope, walk));
				}
				return Value.TOP;
			}
			case "THROW" -> {
				escapeAll(values(rest, scope, walk));
				return Value.BOTTOM;
			}
			case "TAGBODY" -> {
				for (LispVal item = rest; item instanceof LispCons c; item = c.cdr()) {
					if (c.car() instanceof LispCons) {
						eval(c.car(), scope, walk);
					}
				}
				return Value.NIL;
			}
			case "GO" -> {
				return Value.BOTTOM;
			}
			case "VALUES" -> {
				List<Value> all = values(rest, scope, walk);
				for (int i = 1; i < all.size(); i++) {
					escape(all.get(i));
				}
				return all.isEmpty() ? Value.NIL : all.get(0);
			}
			case "PROGV" -> {
				globalsAnyhow();
				walkAll(rest, scope, walk);
				return Value.TOP;
			}
			case "SET" -> {
				Value value = Value.TOP;
				if (rest instanceof LispCons target && target.cdr() instanceof LispCons v) {
					value = eval(v.car(), scope, walk);
					String global = designator(target.car());
					if (global != null) {
						write(global, value);
					}
					else {
						eval(target.car(), scope, walk);
						globalsAnyhow();
						escape(value);
					}
				}
				return value;
			}
			case "SYMBOL-VALUE", "BOUNDP" -> {
				String global = rest instanceof LispCons a ? designator(a.car()) : null;
				if (global == null) {
					this.readsUnknown = true;
					globalsAnyhow();
				}
				values(rest, scope, walk);
				return global != null && "SYMBOL-VALUE".equals(op) ? variable(global, root()) : Value.TOP;
			}
			case "MACROLET", "SYMBOL-MACROLET", "EVAL-WHEN", "LOAD-TIME-VALUE" -> {
				walkAll(rest, scope, walk);
				return Value.TOP;
			}
			case "EQ", "EQL" -> {
				return compare(rest, scope, walk);
			}
			case "NULL", "NOT" -> {
				Value v = rest instanceof LispCons a ? eval(a.car(), scope, walk) : Value.TOP;
				return v.isNil() ? Value.T : v.isNotNil() ? Value.NIL : v.isBottom() ? Value.BOTTOM : Value.TOP;
			}
			default -> {
				return evalDataCons(cons, op, rest, scope, walk);
			}
		}
	}

	/**
	 * The data-structure, string and arithmetic operators of {@link #evalCons}, split off
	 * to stay under HotSpot's 8,000-byte HugeMethodLimit.
	 */
	private Value evalDataCons(LispCons cons, String op, LispVal rest, Scope scope, Walk walk) {
		switch (op) {
			case "%OBJ-NEW" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				escapeAll(args);
				String tag = rest instanceof LispCons t ? designator(t.car()) : null;
				if (tag == null) {
					return Value.TOP;
				}
				String struct = structureOf(tag);
				made(struct);
				return Value.of(new New(struct));
			}
			case "%OBJ-IS" -> {
				return typeTest(cons, scope, walk);
			}
			case "%OBJ-WHICH" -> {
				return which(cons, scope, walk);
			}
			case "SLOT-VALUE" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				LispVal named = args.size() == 2 ? args.get(1).constant() : null;
				if (named instanceof LispSymbol slot && !(named instanceof LispNil)) {
					return slot(args.get(0), bare(slot.name()));
				}
				slotsReadAnyhow();
				return Value.TOP;
			}
			case "COPY-STRUCTURE" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				return args.isEmpty() ? Value.TOP : copied(args.get(0));
			}
			case "%OBJ-REF" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				return args.size() < 2 ? Value.TOP : slotByIndex(args.get(0), args.get(1));
			}
			case "%OBJ-SET" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				Value value = args.size() > 2 ? args.get(2) : Value.TOP;
				if (args.size() > 1) {
					writeSlotByIndex(args.get(0), args.get(1), value);
				}
				return value;
			}
			case "CAR", "CDR", "FIRST", "REST" -> {
				Value object = rest instanceof LispCons o ? eval(o.car(), scope, walk) : Value.TOP;
				return consPart(object, "CAR".equals(op) || "FIRST".equals(op));
			}
			case "AREF", "SVREF", "ROW-MAJOR-AREF", "ELT" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				return args.isEmpty() ? Value.TOP : element(args.get(0));
			}
			case "%ASET" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				Value value = args.isEmpty() ? Value.TOP : args.get(args.size() - 1);
				if (!args.isEmpty()) {
					writeElement(args.get(0), value);
				}
				return value;
			}
			case "GETHASH" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				return args.size() < 2 ? Value.TOP : join(element(args.get(1)), Value.NIL);
			}
			case "%PUTHASH" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				if (args.size() == 3) {
					writeElement(args.get(1), join(args.get(0), args.get(2)));
				}
				return args.size() == 3 ? args.get(2) : Value.TOP;
			}
			case "RPLACA", "RPLACD" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				if (args.size() == 2) {
					writeElement(args.get(0), args.get(1));
				}
				return args.isEmpty() ? Value.TOP : args.get(0);
			}
			case "VECTOR-PUSH", "VECTOR-PUSH-EXTEND" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				if (args.size() >= 2) {
					writeElement(args.get(1), args.get(0));
				}
				return Value.TOP;
			}
			case "FILL" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				if (args.size() >= 2) {
					writeElement(args.get(0), args.get(1));
				}
				return args.isEmpty() ? Value.TOP : args.get(0);
			}
			case "REPLACE" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				if (args.size() >= 2) {
					writeElement(args.get(0), element(args.get(1)));
				}
				return args.isEmpty() ? Value.TOP : args.get(0);
			}
			case "ADJUST-ARRAY" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				escapeAll(args);
				if (!args.isEmpty()) {
					writeElement(args.get(0), Value.TOP);
				}
				return Value.TOP;
			}
			case "CONS", "LIST", "LIST*", "VECTOR", "MAKE-ARRAY", "MAKE-HASH-TABLE", "MAKE-LIST" -> {
				// a container: what it holds is what it is made with, and what is put in
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				if ("LIST".equals(op) && args.isEmpty()) {
					return Value.NIL;
				}
				Value held = Value.BOTTOM;
				for (Value arg : args) {
					held = join(held, arg);
				}
				return made(cons, held);
			}
			case "COPY-SEQ", "SUBSEQ", "REVERSE", "COPY-LIST", "APPEND", "COERCE", "REMOVE", "REMOVE-IF",
					"REMOVE-IF-NOT", "DELETE", "NREVERSE", "SORT", "STABLE-SORT", "BUTLAST", "LAST", "NTHCDR", "MEMBER",
					"ASSOC" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				Value held = Value.BOTTOM;
				for (Value arg : args) {
					held = join(held, element(arg));
					escape(arg);
				}
				return join(made(cons, held), Value.NIL);
			}
			case "MAKE-STRING", "CONCATENATE", "%STRING-CONCAT", "FORMAT", "PRINC-TO-STRING", "PRIN1-TO-STRING",
					"WRITE-TO-STRING", "STRING", "STRING-UPCASE", "STRING-DOWNCASE", "%SUBSTRING", "%STRING",
					"%DECIMAL-PIECE", "%NORMALIZE-STRING", "%STRING-UPCASE-PIECE", "%STRING-DOWNCASE-PIECE",
					"%PRINC-PIECE", "%PRIN1-PIECE", "%PRINC-TO-STRING", "GET-OUTPUT-STREAM-STRING",
					"%STRING-STREAM-CONTENTS", "SYMBOL-NAME", "%PRINT-IN-BASE" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				escapeAll(args);
				return Value.OTHER;
			}
			case "=", "/=", "<", ">", "<=", ">=" -> {
				return arithmeticTest(op, values(rest, scope, walk));
			}
			case "EQUAL", "EQUALP", "CHAR=", "CHAR/=", "STRING=", "STRING-EQUAL", "ENDP", "ZEROP", "PLUSP", "MINUSP",
					"EVENP", "ODDP", "LOGBITP", "ARRAY-HAS-FILL-POINTER-P", "ADJUSTABLE-ARRAY-P", "CHAR<", "CHAR>",
					"CHAR<=", "CHAR>=", "STRING<", "STRING>", "UPPER-CASE-P", "LOWER-CASE-P", "ALPHA-CHAR-P",
					"DIGIT-CHAR-P", "ALPHANUMERICP", "%OBJ-P" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				escapeAll(args);
				return "DIGIT-CHAR-P".equals(op) ? Value.TOP : Value.BOOL;
			}
			case "%MASK-SIGNED-FIELD", "LENGTH", "+", "-", "*", "/", "1+", "1-", "LOGAND", "LOGIOR", "LOGXOR", "LOGNOT",
					"ASH", "TRUNCATE", "FLOOR", "CEILING", "ROUND", "REM", "MOD", "ABS", "MAX", "MIN", "EXPT",
					"CHAR-CODE", "CODE-CHAR", "CHAR", "SCHAR", "%STRING-CODE", "INTEGER-LENGTH", "%SINGLE-FLOAT",
					"FLOAT", "CHAR-UPCASE", "CHAR-DOWNCASE", "%NANO-TIME", "%UNIX-NANO-TIME", "SIGNUM", "LOGCOUNT",
					"ARRAY-RANK", "ARRAY-TOTAL-SIZE", "FILL-POINTER", "HASH-TABLE-COUNT", "NUMERATOR", "DENOMINATOR",
					"SXHASH", "PARSE-INTEGER", "INTEGER-DECODE-FLOAT", "SCALE-FLOAT", "SQRT", "EXP", "LOG", "SIN",
					"COS", "ATAN", "%STRICT-MATH" -> {
				List<Value> args = values(rest, scope, walk);
				if (blocked(args)) {
					return Value.BOTTOM;
				}
				escapeAll(args);
				return Value.OTHER;
			}
			default -> {
				if (TYPE_PREDICATES.contains(op) || "FUNCTIONP".equals(op)) {
					return typeTest(cons, scope, walk);
				}
				return call(cons, op, rest, scope, walk);
			}
		}
	}

	/**
	 * A container made at a site, holding what it is made with joined with what is put
	 * in.
	 */
	private Value made(LispCons site, Value held) {
		escape(held);
		Made made = this.mades.computeIfAbsent(site, Made::new);
		Value now = this.madeElements.getOrDefault(site, Value.BOTTOM);
		Value joined = join(now, held);
		if (joined.differs(now)) {
			this.madeElements.put(site, joined);
			changedContainer(site);
		}
		return Value.of(made);
	}

	/**
	 * A comparison of numbers: decided where every pair of the integers each may be is.
	 */
	private Value arithmeticTest(String op, List<Value> args) {
		escapeAll(args);
		if (args.size() != 2 || args.get(0).top || args.get(1).top) {
			return args.stream().anyMatch(Value::isBottom) ? Value.BOTTOM : Value.BOOL;
		}
		if (args.get(0).isBottom() || args.get(1).isBottom()) {
			return Value.BOTTOM;
		}
		boolean any = false;
		boolean all = true;
		for (El a : args.get(0).elements) {
			for (El b : args.get(1).elements) {
				if (!(a instanceof Imm x && x.value instanceof LispInteger i)
						|| !(b instanceof Imm y && y.value instanceof LispInteger j)) {
					return Value.BOOL;
				}
				boolean holds = switch (op) {
					case "=" -> i.value() == j.value();
					case "/=" -> i.value() != j.value();
					case "<" -> i.value() < j.value();
					case ">" -> i.value() > j.value();
					case "<=" -> i.value() <= j.value();
					default -> i.value() >= j.value();
				};
				any |= holds;
				all &= holds;
			}
		}
		return all ? Value.T : any ? Value.BOOL : Value.NIL;
	}

	/**
	 * {@code (%obj-which object '(tag ..) '(tag ..) ..)}: the index of the first list
	 * naming the object's tag, or nil.
	 */
	private Value which(LispCons form, Scope scope, Walk walk) {
		List<Value> args = values(form.cdr(), scope, walk);
		if (args.isEmpty() || args.get(0).isBottom()) {
			return Value.BOTTOM;
		}
		Value object = args.get(0);
		if (object.top) {
			return Value.TOP;
		}
		Value result = Value.BOTTOM;
		for (El el : object.elements) {
			Integer index = whichIndex(form, el);
			if (index == null) {
				return Value.TOP;
			}
			result = join(result, index < 0 ? Value.NIL : Value.of(new Imm("i" + index, new LispInteger(index))));
		}
		return result;
	}

	/**
	 * The index of the first tag list of a {@code %obj-which} naming an element's tag, -1
	 * for none.
	 */
	private @Nullable Integer whichIndex(LispCons form, El el) {
		String struct = classOf(el);
		if (struct == null) {
			return el instanceof Ref ref && ref.object instanceof LispInstance ? null : -1;
		}
		int index = 0;
		LispVal lists = form.cdr() instanceof LispCons a ? a.cdr() : LispNil.INSTANCE;
		for (LispVal list = lists; list instanceof LispCons each; list = each.cdr(), index++) {
			if (!(each.car() instanceof LispCons quoted) || !(quoted.car() instanceof LispSymbol q)
					|| !"QUOTE".equals(q.name()) || !(quoted.cdr() instanceof LispCons datum)) {
				return null;
			}
			for (LispVal tag = datum.car(); tag instanceof LispCons t; tag = t.cdr()) {
				if (t.car() instanceof LispSymbol named && structureOf(named.name()).equals(struct)) {
					return index;
				}
			}
		}
		return -1;
	}

	/** The values of arguments, in order, up to one that never has a value. */
	private List<Value> values(LispVal args, Scope scope, Walk walk) {
		List<Value> out = new ArrayList<>();
		for (LispVal item = args; item instanceof LispCons c; item = c.cdr()) {
			Value v = eval(c.car(), scope, walk);
			out.add(v);
			if (v.isBottom() && walk.opaque == 0) {
				break;
			}
		}
		return out;
	}

	/** Whether an argument never has a value: the call is none any run makes. */
	private static boolean blocked(List<Value> values) {
		for (Value v : values) {
			if (v.isBottom()) {
				return true;
			}
		}
		return false;
	}

	private void escapeAll(List<Value> values) {
		for (Value v : values) {
			escape(v);
		}
	}

	private Value compare(LispVal rest, Scope scope, Walk walk) {
		if (!(rest instanceof LispCons a) || !(a.cdr() instanceof LispCons b)) {
			values(rest, scope, walk);
			return Value.TOP;
		}
		Value x = eval(a.car(), scope, walk);
		Value y = eval(b.car(), scope, walk);
		if (x.isBottom() || y.isBottom()) {
			return Value.BOTTOM;
		}
		LispVal cx = x.constant();
		LispVal cy = y.constant();
		if (cx != null && cy != null) {
			return Objects.equals(imm(cx), imm(cy)) ? Value.T : Value.NIL;
		}
		if (x.isNotNil() && y.isNil() || x.isNil() && y.isNotNil()) {
			return Value.NIL;
		}
		// two of the heap's objects, each one
		if (!x.top && !y.top && x.elements.size() == 1 && y.elements.size() == 1
				&& x.elements.iterator().next() instanceof Ref rx && y.elements.iterator().next() instanceof Ref ry) {
			return rx == ry ? Value.T : Value.NIL;
		}
		return Value.TOP;
	}

	/** The name a function designator spells: {@code 'f} or {@code #'f}. */
	private static @Nullable String designator(LispVal form) {
		if (form instanceof LispCons c && c.car() instanceof LispSymbol head
				&& ("QUOTE".equals(head.name()) || "FUNCTION".equals(head.name())) && c.cdr() instanceof LispCons d
				&& d.car() instanceof LispSymbol named && !(d.car() instanceof LispNil)) {
			return named.name();
		}
		return null;
	}

	private Value function(LispVal target, Scope scope) {
		if (target instanceof LispSymbol named) {
			Closure local = scope.fn(named.name());
			if (local != null) {
				return Value.of(lam(local));
			}
			if (this.defuns.containsKey(named.name())) {
				return Value.of(new Fn(named.name()));
			}
			String struct = this.constructors.get(named.name());
			if (struct != null) {
				// a constructor called where the walk keeps no track: its slots hold
				// anything
				made(struct);
				for (String slot : allSlots(struct)) {
					writeSlot(Value.of(new AnyOf(struct)), slot, Value.TOP);
				}
				return Value.TOP;
			}
			// a built-in taken as a value: what calls it is anything
			return Value.OTHER;
		}
		if (target instanceof LispCons lambda && lambda.car() instanceof LispSymbol head
				&& "LAMBDA".equals(head.name())) {
			return lambda(lambda, lambda, scope, null);
		}
		return Value.OTHER;
	}

	private Lam lam(Closure closure) {
		return this.lams.computeIfAbsent(closure, Lam::new);
	}

	/**
	 * A closure of a {@code lambda} form made where the walk is: its captured variables
	 * take what the scope holds of them.
	 */
	private Value lambda(LispCons form, LispCons lambda, Scope scope, @Nullable String blockName) {
		if (!(lambda.cdr() instanceof LispCons list)) {
			return Value.OTHER;
		}
		Closure closure = closure(form, list, blockName);
		// A return out of its body to a block of the scope that makes it: that block may
		// answer anything the closure's code does, which its own walk sees not.
		for (String exit : exits(list.cdr())) {
			Binding block = scope.block(exit);
			if (block != null) {
				join(block, Value.TOP);
			}
		}
		for (Map.Entry<String, Binding> captured : closure.captured.entrySet()) {
			Binding outer = scope.var(captured.getKey());
			if (outer == null) {
				continue;
			}
			join(captured.getValue(), outer.value);
			List<Binding> makers = closure.makers.computeIfAbsent(captured.getKey(), key -> new ArrayList<>());
			if (!makers.contains(outer)) {
				makers.add(outer);
			}
		}
		for (Scope s = scope; s != null; s = s.parent()) {
			for (Map.Entry<String, Closure> local : s.fns().entrySet()) {
				closure.localFns.putIfAbsent(local.getKey(), local.getValue());
			}
		}
		return Value.of(lam(closure));
	}

	/**
	 * The blocks a body returns to by name ({@code nil} for {@code return}), quoted data
	 * aside.
	 */
	private static Set<String> exits(LispVal body) {
		Set<String> names = new HashSet<>();
		ArrayDeque<LispVal> work = new ArrayDeque<>();
		work.push(body);
		while (!work.isEmpty()) {
			if (!(work.pop() instanceof LispCons c)) {
				continue;
			}
			if (c.car() instanceof LispSymbol head) {
				switch (head.name()) {
					case "QUOTE" -> {
						continue;
					}
					case "RETURN-FROM" -> {
						if (c.cdr() instanceof LispCons named && named.car() instanceof LispSymbol name) {
							names.add(name.name());
						}
					}
					case "RETURN" -> names.add("NIL");
					default -> {
					}
				}
			}
			work.push(c.car());
			work.push(c.cdr());
		}
		return names;
	}

	/** The code of a {@code lambda} form: one for every closure of it. */
	private Closure closure(LispCons form, LispCons lambda, @Nullable String blockName) {
		Closure closure = this.closures.get(form);
		if (closure == null) {
			closure = new Closure(form, lambda);
			closure.blockName = blockName;
			for (String free : FreeVarAnalyzer.findFreeVars(List.of(new LispCons(new LispSymbol("LAMBDA"), lambda)),
					Set.of(), this.defuns.keySet(), this.globalNames)) {
				Binding b = new Binding();
				b.owner = closure;
				b.capturedBy = closure;
				b.capturedName = free;
				closure.captured.put(free, b);
			}
			this.closures.put(form, closure);
		}
		return closure;
	}

	/** The code of a closure of the heap, what it captured joined in. */
	private @Nullable Closure heapClosure(LispLambda made) {
		LispCons form = this.heapLambdas.get(made);
		if (form == null || !(form.cdr() instanceof LispCons list)) {
			return null;
		}
		Closure closure = closure(form, list, null);
		if (made.closure() instanceof Environment scope) {
			for (Map.Entry<String, Binding> captured : closure.captured.entrySet()) {
				LispVal value = scope.lookupOrNull(captured.getKey());
				join(captured.getValue(), value != null && value != Environment.SPECIAL ? valueOf(value) : Value.TOP);
			}
		}
		return closure;
	}

	/** A call of a function value: of each function it may be. */
	private Value funcall(Value fn, List<Value> args, boolean spread) {
		if (fn.top) {
			escapeAll(args);
			callsAnything();
			return Value.TOP;
		}
		Value result = Value.BOTTOM;
		for (El el : fn.elements) {
			switch (el) {
				case Fn named -> {
					Defun defun = this.defuns.get(named.name());
					if (defun != null) {
						result = join(result, enter(defun, args, spread));
					}
				}
				case Lam lam -> result = join(result, enter(lam.closure, args, spread));
				case Ref ref when ref.object instanceof LispLambda made -> {
					Item item = made.name() != null ? this.defuns.get(made.name()) : heapClosure(made);
					if (item != null) {
						result = join(result, enter(item, args, spread));
					}
					else {
						escapeAll(args);
						result = Value.TOP;
					}
				}
				case Ref ref when ref.object instanceof LispFunction -> {
					escapeAll(args);
					result = Value.TOP;
				}
				case Imm imm when imm.value instanceof LispSymbol named && !(imm.value instanceof LispNil)
						&& this.defuns.get(named.name()) != null ->
					result = join(result, enter(this.defuns.get(named.name()), args, spread));
				case Other other -> {
					escapeAll(args);
					result = Value.TOP;
				}
				default -> {
				}
			}
		}
		return result;
	}

	private Value enter(Item item, List<Value> args, boolean spread) {
		if (item instanceof Defun defun) {
			reach(defun);
		}
		else if (!item.entered) {
			item.entered = true;
			enqueue(item);
		}
		if (spread) {
			escapeItem(item);
			escapeAll(args);
		}
		else {
			for (int i = 0; i < args.size(); i++) {
				join(item.param(i), args.get(i));
			}
		}
		item.resultReaders.add(this.current);
		return item.result;
	}

	/**
	 * A call by name: a local function, a structure's function, the program's, a
	 * built-in.
	 */
	private Value call(LispCons site, String name, LispVal args, Scope scope, Walk walk) {
		Closure local = scope.fn(name);
		if (local != null) {
			List<Value> values = values(args, scope, walk);
			return blocked(values) ? Value.BOTTOM : enter(local, values, false);
		}
		if (this.predicates.containsKey(name)) {
			return typeTest(new LispCons(new LispSymbol(name), args), scope, walk);
		}
		String slot = this.accessors.get(name);
		if (slot != null) {
			List<Value> values = values(args, scope, walk);
			return blocked(values) ? Value.BOTTOM : values.isEmpty() ? Value.TOP : slot(values.get(0), slot);
		}
		Defun defun = this.defuns.get(name);
		if (defun == null) {
			List<Value> values = values(args, scope, walk);
			if (blocked(values)) {
				return Value.BOTTOM;
			}
			escapeAll(values);
			String made = this.constructors.get(name);
			if (made != null) {
				return construct(name, made, values);
			}
			return Value.TOP;
		}
		if (defun.typeTest) {
			reach(defun);
			return typeTest(new LispCons(new LispSymbol(name), args), scope, walk);
		}
		List<Value> values = values(args, scope, walk);
		if (blocked(values)) {
			return Value.BOTTOM;
		}
		if (defun.dispatcher && walk.inline < 3) {
			reach(defun);
			return inline(defun, values, walk);
		}
		return enter(defun, values, false);
	}

	/** A copy of a structure: a new instance of its class holding what its slots hold. */
	private Value copied(Value original) {
		if (original.top) {
			return Value.TOP;
		}
		Value result = Value.BOTTOM;
		for (El el : original.elements) {
			String struct = classOf(el);
			if (struct == null) {
				continue;
			}
			made(struct);
			Value copy = Value.of(new New(struct));
			Set<String> slots = el instanceof Ref ref && ref.object instanceof LispInstance instance
					? new LinkedHashSet<>(instance.layout().slotNames()) : allSlots(struct);
			for (String slot : slots) {
				writeSlot(copy, slot, slot(Value.of(el), slot));
			}
			result = join(result, copy);
		}
		return result;
	}

	/**
	 * A structure's constructor called: a new instance whose slots hold what the call
	 * gives them -- by position or by keyword -- else their defaults.
	 */
	private Value construct(String constructor, String struct, List<Value> args) {
		made(struct);
		Value object = Value.of(new New(struct));
		LispVal list = this.positional.get(constructor);
		Set<String> slots = allSlots(struct);
		if (list != null) {
			int index = 0;
			boolean plain = true;
			for (LispVal entry = list; entry instanceof LispCons c; entry = c.cdr()) {
				if (!(c.car() instanceof LispSymbol param) || param.name().startsWith("&")) {
					plain = false;
					break;
				}
				if (index < args.size()) {
					writeSlot(object, bare(param.name()), args.get(index));
				}
				index++;
			}
			if (!plain) {
				Value any = Value.BOTTOM;
				for (Value arg : args) {
					any = join(any, arg);
				}
				for (String slot : slots) {
					writeSlot(object, slot, any);
				}
			}
		}
		else {
			for (int i = 0; i + 1 < args.size(); i += 2) {
				LispVal key = args.get(i).constant();
				if (key instanceof LispSymbol keyword && keyword.name().startsWith(":")) {
					writeSlot(object, matchSlot(slots, keyword.name().substring(1)), args.get(i + 1));
				}
				else {
					for (String slot : slots) {
						writeSlot(object, slot, args.get(i + 1));
					}
				}
			}
		}
		return object;
	}

	private static String matchSlot(Set<String> slots, String keyword) {
		for (String slot : slots) {
			if (slot.equalsIgnoreCase(keyword)) {
				return slot;
			}
		}
		return keyword;
	}

	/** Every slot of a structure, its includes' first. */
	private Set<String> allSlots(String struct) {
		List<String> chain = new ArrayList<>();
		for (String at = struct; at != null && !chain.contains(at); at = this.includes.get(at)) {
			chain.add(at);
		}
		Set<String> slots = new LinkedHashSet<>();
		for (int i = chain.size() - 1; i >= 0; i--) {
			slots.addAll(this.slotForms.getOrDefault(chain.get(i), new LinkedHashMap<>()).keySet());
		}
		return slots;
	}

	/**
	 * A slot's default where an instance of a structure is made: its form's value, if a
	 * constant.
	 */
	private Value slotDefault(String struct, String slot) {
		for (String at = struct; at != null; at = this.includes.get(at)) {
			LinkedHashMap<String, LispVal> forms = this.slotForms.get(at);
			if (forms != null && forms.containsKey(slot)) {
				LispVal form = forms.get(slot);
				Imm imm = imm(form);
				if (imm != null && !(form instanceof LispSymbol symbol && !symbol.name().startsWith(":")
						&& !(form instanceof LispNil) && !(form instanceof LispTrue))) {
					return Value.of(imm);
				}
				return form instanceof LispCons quoted && quoted.car() instanceof LispSymbol q
						&& "QUOTE".equals(q.name()) && quoted.cdr() instanceof LispCons datum ? immediate(datum.car())
								: Value.TOP;
			}
		}
		return Value.NIL;
	}

	// --- types
	// --------------------------------------------------------------------------

	/** The value of a test of a value's type, decided element by element. */
	private Value typeTest(LispCons test, Scope scope, Walk walk) {
		LispVal subject = test.cdr() instanceof LispCons a ? a.car() : LispNil.INSTANCE;
		Value value = eval(subject, scope, walk);
		if (test.cdr() instanceof LispCons a) {
			for (LispVal more = a.cdr(); more instanceof LispCons r; more = r.cdr()) {
				eval(r.car(), scope, walk);
			}
		}
		if (value.isBottom()) {
			return Value.BOTTOM;
		}
		if (value.top) {
			return Value.TOP;
		}
		boolean any = false;
		boolean all = true;
		for (El el : value.elements) {
			Boolean passes = passes(test, el);
			if (passes == null) {
				return Value.TOP;
			}
			any |= passes;
			all &= passes;
		}
		return all ? Value.T : any ? Value.TOP : Value.NIL;
	}

	/** Whether an element passes a type test: true, false, or null for either. */
	private @Nullable Boolean passes(LispCons test, El el) {
		String op = ((LispSymbol) test.car()).name();
		String struct = classOf(el);
		if ("%OBJ-WHICH".equals(op)) {
			Integer index = whichIndex(test, el);
			return index == null ? null : index >= 0;
		}
		if ("%OBJ-IS".equals(op)) {
			if (struct == null) {
				return el instanceof Ref ref && ref.object instanceof LispInstance ? null : Boolean.FALSE;
			}
			LispVal tags = test.cdr() instanceof LispCons a ? a.cdr() : LispNil.INSTANCE;
			for (LispVal tag = tags; tag instanceof LispCons t; tag = t.cdr()) {
				if (!(t.car() instanceof LispCons quoted) || !(quoted.car() instanceof LispSymbol q)
						|| !"QUOTE".equals(q.name()) || !(quoted.cdr() instanceof LispCons datum)
						|| !(datum.car() instanceof LispSymbol named)) {
					return null;
				}
				if (structureOf(named.name()).equals(struct)) {
					return true;
				}
			}
			return false;
		}
		String predicate = this.predicates.get(op);
		if (predicate != null) {
			if (struct == null) {
				return Boolean.FALSE;
			}
			return struct.equals(predicate) || this.descendants.getOrDefault(predicate, Set.of()).contains(struct);
		}
		if ("FUNCTIONP".equals(op)) {
			return el instanceof Fn || el instanceof Lam
					|| el instanceof Ref ref && (ref.object instanceof LispLambda || ref.object instanceof LispFunction)
							? Boolean.TRUE : struct != null || el instanceof Imm ? Boolean.FALSE : null;
		}
		if (TYPE_PREDICATES.contains(op)) {
			if (struct != null || el instanceof Fn || el instanceof Lam) {
				return Boolean.FALSE;
			}
			if (el instanceof Imm imm) {
				return builtinTest(op, imm.value);
			}
			if (el instanceof Ref ref) {
				return builtinTest(op, ref.object);
			}
			return null;
		}
		Defun defun = this.defuns.get(op);
		if (defun != null && defun.typeTest) {
			// its body, over this element alone
			LispCons rest = (LispCons) defun.form.cdr();
			LispCons list = (LispCons) rest.cdr();
			String param = ((LispSymbol) ((LispCons) list.car()).car()).name();
			Scope scope = root();
			Binding b = new Binding();
			b.value = Value.of(el);
			scope.vars.put(param, b);
			Walk walk = new Walk();
			walk.opaque++;
			Value v = body(list.cdr(), scope, walk);
			return v.isNil() ? Boolean.FALSE : v.isNotNil() ? Boolean.TRUE : null;
		}
		return null;
	}

	/** A built-in type test of a known value: true, false, or null for not known here. */
	private static @Nullable Boolean builtinTest(String op, LispVal value) {
		return switch (op) {
			case "INTEGERP", "RATIONALP" -> value instanceof LispInteger;
			case "CHARACTERP" -> value instanceof LispChar;
			case "SYMBOLP" -> value instanceof LispSymbol || value instanceof LispNil || value instanceof LispTrue;
			case "KEYWORDP" -> value instanceof LispSymbol s && s.name().startsWith(":");
			case "CONSP" -> value instanceof LispCons;
			case "LISTP" -> value instanceof LispCons || value instanceof LispNil;
			case "STRINGP" -> value instanceof LispString;
			case "SIMPLE-STRING-P" ->
				value instanceof LispString s && s.fillPointer() < 0 && !s.adjustable() && s.displacedTo() == null
						? Boolean.TRUE : value instanceof LispString ? null : Boolean.FALSE;
			case "HASH-TABLE-P" -> value instanceof LispHashTable;
			default -> value instanceof LispInteger || value instanceof LispChar || value instanceof LispSymbol
					|| value instanceof LispNil || value instanceof LispTrue ? numberTest(op, value) : null;
		};
	}

	private static @Nullable Boolean numberTest(String op, LispVal value) {
		return switch (op) {
			case "NUMBERP", "REALP" -> value instanceof LispInteger;
			case "FLOATP" -> false;
			case "VECTORP", "ARRAYP", "SIMPLE-VECTOR-P" -> false;
			default -> null;
		};
	}

	/** The elements of a value that pass a type test, or that do not. */
	private Value refine(Value value, LispCons test, boolean passing) {
		if (value.top) {
			return value;
		}
		Set<El> kept = new LinkedHashSet<>();
		for (El el : value.elements) {
			Boolean passes = passes(test, el);
			if (passes == null || passes == passing) {
				kept.add(el);
			}
		}
		return new Value(Collections.unmodifiableSet(kept), false);
	}

	private boolean isTypeTestCall(LispVal form) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)
				|| !(cons.cdr() instanceof LispCons a) || !(a.car() instanceof LispSymbol)) {
			return false;
		}
		String op = head.name();
		if ("%OBJ-WHICH".equals(op) || "%OBJ-IS".equals(op)) {
			return true;
		}
		if (this.predicates.containsKey(op) || TYPE_PREDICATES.contains(op) || "FUNCTIONP".equals(op)) {
			return a.cdr() instanceof LispNil;
		}
		Defun defun = this.defuns.get(op);
		return defun != null && defun.typeTest && a.cdr() instanceof LispNil;
	}

	// --- the heap's parts
	// ------------------------------------------------------------------

	private Value slot(Value object, String slot) {
		if (object.isBottom()) {
			return Value.BOTTOM;
		}
		this.slotReaders.computeIfAbsent(slot, key -> new HashSet<>()).add(this.current);
		if (object.top) {
			return slotOfAll(slot);
		}
		Value result = Value.BOTTOM;
		for (El el : object.elements) {
			switch (el) {
				case Ref ref when ref.object instanceof LispInstance instance -> {
					String struct = structureOf(instance.layout().tag());
					result = join(result, frozenSlot(instance, slot));
					Map<String, Value> own = this.objectWrites.get(instance);
					result = join(result, written(own, slot));
					result = join(result, written(this.classWrites.get(struct), slot));
				}
				case New made -> {
					result = join(result, slotDefault(made.struct(), slot));
					result = join(result, written(this.freshWrites.get(made.struct()), slot));
					result = join(result, written(this.classWrites.get(made.struct()), slot));
				}
				case AnyOf any -> {
					String struct = any.struct();
					this.freshReaders.computeIfAbsent(struct, key -> new HashSet<>()).add(this.current);
					result = join(result, frozenClassSlot(struct, slot));
					result = join(result, written(this.objectWritesOf.get(struct), slot));
					result = join(result, written(this.classWrites.get(struct), slot));
					if (this.fresh.contains(struct)) {
						result = join(result, slotDefault(struct, slot));
						result = join(result, written(this.freshWrites.get(struct), slot));
					}
				}
				default -> {
				}
			}
			if (result.top) {
				return result;
			}
		}
		return join(result, this.anyWrites.getOrDefault(slot, Value.BOTTOM));
	}

	private Value frozenSlot(LispInstance instance, String slot) {
		int at = instance.layout().slotIndex(slot);
		if (at < 0 || at >= instance.cellCount()) {
			return Value.BOTTOM;
		}
		LispVal held = instance.slot(at);
		return valueOf(held == null ? LispNil.INSTANCE : held);
	}

	private Value frozenClassSlot(String struct, String slot) {
		String key = struct + "\u0000" + slot;
		Value known = this.classSlots.get(key);
		if (known == null) {
			known = Value.BOTTOM;
			for (LispInstance instance : this.instancesOf.getOrDefault(struct, List.of())) {
				known = join(known, frozenSlot(instance, slot));
			}
			this.classSlots.put(key, known);
		}
		return known;
	}

	private static Value written(@Nullable Map<String, Value> writes, String slot) {
		return writes == null ? Value.BOTTOM : writes.getOrDefault(slot, Value.BOTTOM);
	}

	/** A slot of anything: of every instance that has one by that name. */
	private Value slotOfAll(String slot) {
		Value known = this.allSlots.get(slot);
		if (known == null) {
			known = Value.NIL;
			for (String struct : this.instancesOf.keySet()) {
				known = join(known, frozenClassSlot(struct, slot));
			}
			this.allSlots.put(slot, known);
		}
		Value result = known;
		for (Map<String, Value> writes : this.objectWritesOf.values()) {
			result = join(result, written(writes, slot));
		}
		for (Map<String, Value> writes : this.freshWrites.values()) {
			result = join(result, written(writes, slot));
		}
		for (Map<String, Value> writes : this.classWrites.values()) {
			result = join(result, written(writes, slot));
		}
		return join(result, this.anyWrites.getOrDefault(slot, Value.BOTTOM));
	}

	private void writeSlot(Value object, String slot, Value value) {
		boolean changed = false;
		if (object.top) {
			changed |= put(this.anyWrites, slot, value);
		}
		else {
			for (El el : object.elements) {
				switch (el) {
					case Ref ref when ref.object instanceof LispInstance instance -> {
						changed |= put(this.objectWrites.computeIfAbsent(instance, key -> new HashMap<>()), slot,
								value);
						put(this.objectWritesOf.computeIfAbsent(structureOf(instance.layout().tag()),
								key -> new HashMap<>()), slot, value);
					}
					case New made ->
						changed |= put(this.freshWrites.computeIfAbsent(made.struct(), key -> new HashMap<>()), slot,
								value);
					case AnyOf any ->
						changed |= put(this.classWrites.computeIfAbsent(any.struct(), key -> new HashMap<>()), slot,
								value);
					default -> {
					}
				}
			}
		}
		if (changed) {
			for (Item reader : this.slotReaders.getOrDefault(slot, Set.of())) {
				enqueue(reader);
			}
		}
	}

	private boolean put(Map<String, Value> writes, String slot, Value value) {
		if (this.slotsReadUnknown) {
			escape(value);
		}
		Value now = writes.getOrDefault(slot, Value.BOTTOM);
		Value joined = join(now, value);
		if (joined.differs(now)) {
			writes.put(slot, joined);
			return true;
		}
		return false;
	}

	private Value slotByIndex(Value object, Value index) {
		LispVal at = index.constant();
		if (object.top || !(at instanceof LispInteger i)) {
			slotsReadAnyhow();
			return Value.TOP;
		}
		Value result = Value.BOTTOM;
		for (El el : object.elements) {
			if (el instanceof Ref ref && ref.object instanceof LispInstance instance && i.value() >= 0
					&& i.value() < instance.layout().slotNames().size()) {
				result = join(result, slot(Value.of(ref), instance.layout().slotNames().get((int) i.value())));
			}
			else {
				return Value.TOP;
			}
		}
		return result;
	}

	private void writeSlotByIndex(Value object, Value index, Value value) {
		LispVal at = index.constant();
		if (at instanceof LispInteger i && i.value() < 0) {
			// a cell past the slots (a stream's pushback): no accessor reads it
			escape(value);
			return;
		}
		if (!object.top && at instanceof LispInteger i) {
			boolean known = true;
			for (El el : object.elements) {
				if (el instanceof Ref ref && ref.object instanceof LispInstance instance && i.value() >= 0
						&& i.value() < instance.layout().slotNames().size()) {
					writeSlot(Value.of(ref), instance.layout().slotNames().get((int) i.value()), value);
				}
				else {
					known = false;
				}
			}
			if (known) {
				return;
			}
		}
		// a slot no name says, of anything: every slot read anywhere
		for (String slot : new ArrayList<>(this.slotReaders.keySet())) {
			writeSlot(Value.TOP, slot, value);
		}
		this.slotsUnknown = true;
		escape(value);
	}

	/** Whether a slot may be written by a place no name says. */
	private boolean slotsUnknown;

	/**
	 * Whether a slot may be read by a place no name says: every value written escapes.
	 */
	private boolean slotsReadUnknown;

	private void slotsReadAnyhow() {
		if (this.slotsReadUnknown) {
			return;
		}
		this.slotsReadUnknown = true;
		for (Map<String, Value> writes : this.objectWrites.values()) {
			writes.values().forEach(this::escape);
		}
		for (Map<String, Map<String, Value>> byClass : List.of(this.freshWrites, this.classWrites,
				this.objectWritesOf)) {
			for (Map<String, Value> writes : byClass.values()) {
				writes.values().forEach(this::escape);
			}
		}
		this.anyWrites.values().forEach(this::escape);
	}

	/** What an element of an array, a list, a table of the heap may be. */
	private Value element(Value container) {
		if (container.isBottom()) {
			return Value.BOTTOM;
		}
		this.elementReaders.add(this.current);
		if (container.top) {
			return Value.TOP;
		}
		Value result = Value.BOTTOM;
		for (El el : container.elements) {
			if (el instanceof Made made) {
				readsContainer(made.site);
				result = join(result, join(this.madeElements.getOrDefault(made.site, Value.BOTTOM), Value.NIL));
			}
			else if (el instanceof Ref ref && !(ref.object instanceof LispInstance)) {
				readsContainer(ref.object);
				result = join(result, frozenElements(ref.object));
				Value written = this.elementWrites.get(ref.object);
				if (written != null) {
					result = join(result, written);
				}
			}
			else if (el instanceof Imm imm && imm.value instanceof LispNil) {
				result = join(result, Value.NIL);
			}
			else {
				return Value.TOP;
			}
			if (result.top) {
				return result;
			}
		}
		return join(result, this.anyElementWrites);
	}

	private Value consPart(Value container, boolean car) {
		if (container.isBottom()) {
			return Value.BOTTOM;
		}
		this.elementReaders.add(this.current);
		if (container.top) {
			return Value.TOP;
		}
		Value result = Value.BOTTOM;
		for (El el : container.elements) {
			if (el instanceof Made made) {
				readsContainer(made.site);
				result = join(result, join(this.madeElements.getOrDefault(made.site, Value.BOTTOM), Value.NIL));
			}
			else if (el instanceof Ref ref && ref.object instanceof LispCons cons) {
				readsContainer(cons);
				result = join(result, valueOf(car ? cons.car() : cons.cdr()));
				Value written = this.elementWrites.get(cons);
				if (written != null) {
					result = join(result, written);
				}
			}
			else if (el instanceof Imm imm && imm.value instanceof LispNil) {
				result = join(result, Value.NIL);
			}
			else {
				return Value.TOP;
			}
		}
		return join(result, this.anyElementWrites);
	}

	private Value frozenElements(LispVal object) {
		Value known = this.elementJoins.get(object);
		if (known != null) {
			return known;
		}
		known = Value.BOTTOM;
		switch (object) {
			case LispArray array -> {
				for (LispVal element : array.data()) {
					known = join(known, valueOf(element == null ? LispNil.INSTANCE : element));
				}
			}
			case LispHashTable table -> {
				for (LispHashTable.Entry entry : table.entries()) {
					known = join(known, valueOf(entry.key()));
					known = join(known, valueOf(entry.value()));
				}
			}
			case LispCons cons -> known = join(valueOf(cons.car()), valueOf(cons.cdr()));
			default -> known = Value.TOP;
		}
		this.elementJoins.put(object, known);
		return known;
	}

	private void writeElement(Value container, Value value) {
		// what a container holds may be read where the walk knows not which container
		escape(value);
		boolean changed = false;
		if (container.top) {
			Value joined = join(this.anyElementWrites, value);
			changed = joined.differs(this.anyElementWrites);
			this.anyElementWrites = joined;
			escape(value);
		}
		else {
			for (El el : container.elements) {
				if (el instanceof Made made) {
					made(made.site, value);
				}
				else if (el instanceof Ref ref && !(ref.object instanceof LispInstance)) {
					Value now = this.elementWrites.getOrDefault(ref.object, Value.BOTTOM);
					Value joined = join(now, value);
					if (joined.differs(now)) {
						this.elementWrites.put(ref.object, joined);
						changedContainer(ref.object);
					}
				}
				else {
					// into what the walk does not follow: a call of what it held is of
					// anything
					escape(value);
				}
			}
		}
		if (changed) {
			this.elementReaders.forEach(this::enqueue);
		}
	}

	// --- forms
	// ----------------------------------------------------------------------------

	/** {@code (funcall #'(setf accessor) value object)}: a slot written. */
	private @Nullable Value setterCall(LispCons fn, Scope scope, Walk walk) {
		if (!(fn.car() instanceof LispCons function) || !(function.car() instanceof LispSymbol f)
				|| !"FUNCTION".equals(f.name()) || !(function.cdr() instanceof LispCons named)
				|| !(named.car() instanceof LispCons setf) || !(setf.car() instanceof LispSymbol s)
				|| !"SETF".equals(s.name()) || !(setf.cdr() instanceof LispCons accessor)
				|| !(accessor.car() instanceof LispSymbol name)) {
			return null;
		}
		List<Value> args = values(fn.cdr(), scope, walk);
		Value value = args.isEmpty() ? Value.TOP : args.get(0);
		String slot = this.accessors.get(name.name());
		if (slot != null && args.size() == 2) {
			writeSlot(args.get(1), slot, value);
			return value;
		}
		if (args.size() >= 2) {
			writeElement(args.get(1), value);
		}
		escapeAll(args);
		return value;
	}

	private Value setf(LispVal rest, Scope scope, Walk walk) {
		Value last = Value.NIL;
		for (LispVal pair = rest; pair instanceof LispCons place
				&& place.cdr() instanceof LispCons value; pair = value.cdr()) {
			last = eval(value.car(), scope, walk);
			if (place.car() instanceof LispSymbol name) {
				assign(name.name(), last, scope);
			}
			else if (place.car() instanceof LispCons accessor && accessor.car() instanceof LispSymbol head) {
				List<Value> args = values(accessor.cdr(), scope, walk);
				String op = head.name();
				String slot = this.accessors.get(op);
				if (slot != null && args.size() == 1) {
					writeSlot(args.get(0), slot, last);
				}
				else if ("SYMBOL-VALUE".equals(op)) {
					String global = accessor.cdr() instanceof LispCons a ? designator(a.car()) : null;
					if (global != null) {
						write(global, last);
					}
					else {
						globalsAnyhow();
						escape(last);
					}
				}
				else if ("%OBJ-REF".equals(op) && args.size() == 2) {
					writeSlotByIndex(args.get(0), args.get(1), last);
				}
				else if ("SLOT-VALUE".equals(op) && args.size() == 2) {
					LispVal named = args.get(1).constant();
					if (named instanceof LispSymbol slotName && !(named instanceof LispNil)) {
						writeSlot(args.get(0), bare(slotName.name()), last);
					}
					else {
						writeSlotByIndex(args.get(0), Value.TOP, last);
					}
				}
				else if (!args.isEmpty()) {
					// (setf (aref a i) v), (setf (gethash k h) v), (setf (car c) v) ..
					writeElement("GETHASH".equals(op) && args.size() >= 2 ? args.get(1) : args.get(0), last);
					escapeAll(args);
				}
				else {
					escape(last);
				}
			}
		}
		return last;
	}

	private Value evalIf(LispCons cons, Scope scope, Walk walk) {
		if (!(cons.cdr() instanceof LispCons test) || !(test.cdr() instanceof LispCons then)) {
			values(cons.cdr(), scope, walk);
			return Value.TOP;
		}
		Value t = eval(test.car(), scope, walk);
		if (t.isBottom()) {
			return Value.BOTTOM;
		}
		int[] taken = walk.opaque > 0 ? null : this.arms.computeIfAbsent(cons, key -> new int[1]);
		// a type test of a variable: each arm sees what passes it, or what does not
		Scope thenScope = scope;
		Scope elseScope = scope;
		if (isTypeTestCall(test.car()) && test.car() instanceof LispCons call && call.cdr() instanceof LispCons a
				&& a.car() instanceof LispSymbol var) {
			Binding bound = scope.var(var.name());
			if (bound != null && !bound.value.top) {
				thenScope = refined(scope, var.name(), bound, refine(bound.value, call, true));
				elseScope = refined(scope, var.name(), bound, refine(bound.value, call, false));
			}
		}
		Value result = Value.BOTTOM;
		if (!t.isNil() || walk.opaque > 0) {
			if (taken != null) {
				taken[0] |= 1;
			}
			result = join(result, eval(then.car(), thenScope, walk));
		}
		if (!t.isNotNil() || walk.opaque > 0) {
			if (taken != null) {
				taken[0] |= 2;
			}
			result = join(result,
					then.cdr() instanceof LispCons otherwise ? eval(otherwise.car(), elseScope, walk) : Value.NIL);
		}
		return result;
	}

	private Scope refined(Scope scope, String name, Binding bound, Value value) {
		Scope inner = scope.child();
		Binding b = new Binding();
		b.value = value;
		b.base = bound;
		inner.vars.put(name, b);
		return inner;
	}

	private Value let(LispVal rest, boolean sequential, Scope scope, Walk walk) {
		if (!(rest instanceof LispCons bindingsForm)) {
			return Value.TOP;
		}
		Scope inner = scope.child();
		List<LispVal> specs = bindingsForm.car() instanceof LispCons list ? list.toList() : List.of();
		Binding[] made;
		if (walk.inline > 0) {
			// a dispatcher's straight line: its variables are this call's
			made = new Binding[specs.size()];
			for (int i = 0; i < made.length; i++) {
				made[i] = new Binding();
			}
		}
		else {
			made = this.current.bindings.computeIfAbsent(bindingsForm, key -> {
				Binding[] fresh = new Binding[specs.size()];
				for (int i = 0; i < fresh.length; i++) {
					fresh[i] = new Binding();
					fresh[i].persistent = true;
				}
				return fresh;
			});
		}
		for (int i = 0; i < specs.size() && i < made.length; i++) {
			LispVal spec = specs.get(i);
			String name;
			Value value = Value.NIL;
			if (spec instanceof LispSymbol symbol) {
				name = symbol.name();
			}
			else if (spec instanceof LispCons pair && pair.car() instanceof LispSymbol symbol) {
				name = symbol.name();
				if (pair.cdr() instanceof LispCons init) {
					value = eval(init.car(), sequential ? inner : scope, walk);
					if (value.isBottom() && walk.opaque == 0) {
						return Value.BOTTOM;
					}
				}
			}
			else {
				continue;
			}
			if (this.globalNames.contains(name) && scope.var(name) == null) {
				// a dynamic binding: the global holds it while the body runs
				write(name, value);
			}
			join(made[i], value);
			inner.vars.put(name, made[i]);
		}
		return body(bindingsForm.cdr(), inner, walk);
	}

	private Value flet(LispVal rest, boolean recursive, Scope scope, Walk walk) {
		if (!(rest instanceof LispCons defs)) {
			return Value.TOP;
		}
		Scope inner = scope.child();
		List<LispCons> fns = new ArrayList<>();
		for (LispVal def = defs.car(); def instanceof LispCons d; def = d.cdr()) {
			if (d.car() instanceof LispCons fn && fn.car() instanceof LispSymbol name
					&& fn.cdr() instanceof LispCons lambda) {
				fns.add(fn);
				inner.fns.put(name.name(), closure(fn, lambda, name.name()));
			}
		}
		for (LispCons fn : fns) {
			// a local function captures what its scope holds, as a lambda does
			lambda(fn, new LispCons(new LispSymbol("LAMBDA"), fn.cdr()), recursive ? inner : scope,
					((LispSymbol) fn.car()).name());
		}
		return body(defs.cdr(), inner, walk);
	}

	private void bindAnything(LispVal vars, Scope scope) {
		ArrayDeque<LispVal> work = new ArrayDeque<>();
		work.push(vars);
		while (!work.isEmpty()) {
			LispVal next = work.pop();
			if (next instanceof LispSymbol symbol && !(next instanceof LispNil) && !symbol.name().startsWith("&")) {
				scope.vars.put(symbol.name(), top());
			}
			else if (next instanceof LispCons c) {
				work.push(c.car());
				work.push(c.cdr());
			}
		}
	}

	private Value evalDo(LispVal rest, Scope scope, Walk walk) {
		if (!(rest instanceof LispCons specs) || !(specs.cdr() instanceof LispCons end)) {
			return Value.TOP;
		}
		Scope inner = scope.child();
		List<LispCons> steps = new ArrayList<>();
		Binding[] made = this.current.bindings.computeIfAbsent(specs, key -> new Binding[64]);
		int i = 0;
		for (LispVal spec = specs.car(); spec instanceof LispCons s; spec = s.cdr()) {
			if (s.car() instanceof LispCons var && var.car() instanceof LispSymbol name && i < made.length) {
				if (made[i] == null) {
					made[i] = new Binding();
					made[i].persistent = true;
				}
				Value init = var.cdr() instanceof LispCons v ? eval(v.car(), scope, walk) : Value.NIL;
				join(made[i], init);
				inner.vars.put(name.name(), made[i]);
				steps.add(var);
				i++;
			}
		}
		Binding block = new Binding();
		inner.blocks.put("NIL", block);
		for (LispCons var : steps) {
			if (var.cdr() instanceof LispCons v && v.cdr() instanceof LispCons step) {
				assign(((LispSymbol) var.car()).name(), eval(step.car(), inner, walk), inner);
			}
		}
		Value result = Value.NIL;
		if (end.car() instanceof LispCons test) {
			eval(test.car(), inner, walk);
			result = body(test.cdr(), inner, walk);
		}
		body(end.cdr(), inner, walk);
		return join(result, block.value);
	}

	// --- the answers
	// ----------------------------------------------------------------------

	/**
	 * The arms no run takes, by the program's {@code if}: 1 the consequent, 2 the
	 * alternative.
	 */
	IdentityHashMap<LispCons, Integer> deadArms() {
		IdentityHashMap<LispCons, Integer> dead = new IdentityHashMap<>();
		if (this.abandoned) {
			return dead;
		}
		for (Map.Entry<LispCons, int[]> entry : this.arms.entrySet()) {
			int taken = entry.getValue()[0];
			if (taken == 3 || taken == 0) {
				continue;
			}
			LispCons source = this.sources.get(entry.getKey());
			if (source != null) {
				dead.put(source, taken == 1 ? 2 : 1);
			}
		}
		return dead;
	}

	/**
	 * The rests of bodies no run reaches, by the program's cell: what follows a form that
	 * never returns, in every walk that met it.
	 */
	Set<LispCons> deadTails() {
		Set<LispCons> dead = Collections.newSetFromMap(new IdentityHashMap<>());
		if (this.abandoned) {
			return dead;
		}
		for (LispCons tail : this.cutTails) {
			if (!this.walkedCells.contains(tail)) {
				LispCons source = this.sources.get(tail);
				if (source != null) {
					dead.add(source);
				}
			}
		}
		return dead;
	}

	/** The names of the functions some reached code calls: every one, where abandoned. */
	Set<String> reachedFunctions() {
		return this.abandoned ? this.defuns.keySet() : this.reached.keySet();
	}

	/**
	 * Whether a global may be read by a name the program computes: none may be dropped.
	 */
	boolean readsUnknown() {
		return this.readsUnknown || this.globalsUnknown || this.abandoned;
	}

	/** The resolved name of a definition form of the program. */
	@Nullable String resolvedName(LispVal definition) {
		if (definition instanceof LispCons cons) {
			LispCons made = this.resolvedOf.get(cons);
			if (made != null && made.cdr() instanceof LispCons rest && rest.car() instanceof LispSymbol name) {
				return name.name();
			}
		}
		return null;
	}

	String summary() {
		int folded = 0;
		for (int[] taken : this.arms.values()) {
			if (taken[0] == 1 || taken[0] == 2) {
				folded++;
			}
		}
		return (this.abandoned ? "ABANDONED past its budget, " : "") + this.walks + " walks, " + this.reached.size()
				+ " of " + this.defuns.size() + " functions reached, " + folded + " of " + this.arms.size()
				+ " tests decided, " + this.fresh.size() + " structures made after the start-up"
				+ (this.globalsUnknown ? ", globals written by computed names" : "")
				+ (this.readsUnknown ? ", globals read by computed names" : "")
				+ (this.slotsUnknown ? ", slots written by computed places" : "");
	}

	static String structureOf(String tag) {
		return tag.startsWith(STRUCT_PREFIX) ? tag.substring(STRUCT_PREFIX.length()) : tag;
	}

}
