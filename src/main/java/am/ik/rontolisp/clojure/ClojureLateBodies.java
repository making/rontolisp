package am.ik.rontolisp.clojure;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * The functions of a released library whose body lowers where a form first names the
 * function rather than where the library defines it, in an open program the interpreter
 * runs: {@code clojure.core.async} defines some twenty functions around a {@code go}
 * block, each expanded by an analyzer the interpreter runs, and a program names few of
 * them ({@code .kb/clojure-frontend.md}, "Late bodies").
 *
 * <p>
 * The definition registers in place -- the var, its metadata, its arities -- and only its
 * body waits. A function runs only where a form names it, and every form that names it
 * resolves the name through {@link ClojureLowering#lookupVar}, so the first such lookup
 * lowers the body ({@link #named}), like the first mention of a var loads the part of a
 * built-in namespace defining it ({@link ClojureLowering#loadPartOf}). While the program
 * lowers, the body's forms go where the definition stands ({@link #settle}): the program
 * may hand the lowering a form before it runs the one that named the function. Once it
 * runs they go ahead of the form at hand.
 *
 * <p>
 * A body waits only where lowering it later is lowering it in place: it defines nothing
 * and expands no macro but {@link #EXPANSIONS} ({@link #waiting}), and each of its names
 * means the same at both places -- a form about to change one lowers the bodies holding
 * it first ({@link #changing(String, String)}). A change no form announced is met where
 * the body lowers ({@link Meaning}): the program lowers again with the body in place
 * ({@link #misses}), and a running one refuses the form.
 */
final class ClojureLateBodies {

	private static final String ASYNC = "clojure.core.async";

	/**
	 * The macros a waiting body may expand, by var, and whether the expansion is what
	 * costs: each answers from its arguments and the names in reach alone, so the order
	 * the bodies expand in is no program's to see. A macro may do anything as it expands
	 * -- count its calls, read a file -- so any other keeps its body in place.
	 */
	private static final Map<String, Boolean> EXPANSIONS = Map.of(ASYNC + "/go", true, ASYNC + "/go-loop", true,
			ASYNC + "/thread", false, ASYNC + "/io-thread", false, ASYNC + "/alt!", false, ASYNC + "/alt!!", false);

	/**
	 * The {@code clojure.core} macros and the special forms a waiting body may hold: they
	 * define nothing and read nothing of the lowering but the names in them.
	 */
	private static final Set<String> FORMS = Set.of("""
			-> ->> .. amap and areduce as-> assert case comment cond cond-> cond->> condp delay doseq dotimes
			doto fn for if-let if-not if-some lazy-cat lazy-seq let letfn locking loop or reify some-> some->>
			vswap! when when-first when-let when-not when-some while with-open
			loop* recur if case* let* letfn* do fn* quote var . try throw catch finally new &
			""".strip().split("\\s+"));

	/**
	 * The {@code clojure.core} functions that keep a body in place: the ones a call of
	 * which changes what the lowering knows, or asks for more of it than the names in the
	 * body.
	 */
	private static final Set<String> VERBS = Set.of("""
			alias all-ns alter-meta! alter-var-root bound-fn* compile create-ns derive eval extend find-ns
			find-var get-thread-bindings in-ns intern load load-file load-reader load-string loaded-libs
			macroexpand macroexpand-1 ns-aliases ns-imports ns-interns ns-map ns-name ns-publics ns-refers
			ns-resolve ns-unalias ns-unmap pop-thread-bindings prefer-method push-thread-bindings refer
			remove-all-methods remove-method remove-ns require requiring-resolve reset-meta! resolve test the-ns
			underive use with-bindings* with-redefs-fn
			""".strip().split("\\s+"));

	/**
	 * One waiting body.
	 *
	 * @param key the function's var
	 * @param place where its {@code defn} stands
	 * @param names what each name in the {@code defn} means there
	 * @param locals the names that are locals of the body there and nothing else
	 * @param body the body's lowering, answering the function's forms
	 * @param stand the form standing for the function's among the program's
	 */
	private record Late(String key, ClojureLowering.Place place, List<Meaning> names, List<String> locals,
			Supplier<List<LispVal>> body, LispVal stand) {

		/** Whether the body holds a name of a namespace, or is that name's own. */
		boolean holds(String ns, String name) {
			String var = ClojureLowering.varKey(ns, name);
			return this.key.equals(var) || this.names.stream()
				.anyMatch(held -> var.equals(held.var()) || ns.equals(this.place.ns()) && (held.name().equals(name)
						|| held.name().startsWith(name + "/") || held.name().equals(name + ".")));
		}

	}

	/**
	 * What a name means at a place, with no regard to locals: the var it resolves to and
	 * what a call or a read of it lowers from, the alias, class or core name otherwise.
	 *
	 * @param name the name as written
	 * @param none whether it means nothing: no var, alias, class or core name
	 * @param var the var, or null
	 * @param state the rest of the meaning, spelled
	 * @param macro the expander, for a macro's name
	 * @param type the record or deftype, for a type's name
	 */
	private record Meaning(String name, boolean none, @Nullable String var, String state, @Nullable LispVal macro,
			ClojureLowering.@Nullable TypeDef type) {

		boolean same(Meaning other) {
			return Objects.equals(this.var, other.var()) && this.state.equals(other.state())
					&& this.macro == other.macro() && this.type == other.type();
		}

	}

	private final ClojureLowering ctx;

	/** The functions the program lowers in place, by var: what earlier passes missed. */
	private final Set<String> inPlace;

	/** The waiting bodies, by var. */
	private final Map<String, Late> waiting = new LinkedHashMap<>();

	/**
	 * The forms of the bodies lowered while the program lowers, by the form standing for
	 * them.
	 */
	private final Map<LispVal, List<LispVal>> lowered = new IdentityHashMap<>();

	/** The vars a form named above their definition, which then stands where it is. */
	private final Set<String> namedAbove = new HashSet<>();

	/** The vars defined or declared so far, the ones a pre-scan alone knows apart. */
	private final Set<String> defined = new HashSet<>();

	private final Set<String> misses = new LinkedHashSet<>();

	/** The body lowering now, or null. */
	private @Nullable Late lowering;

	/**
	 * The vars defined since whose name was a local's alone where that body stands: a
	 * lookup of one is a name the definition did not have.
	 */
	private Set<String> later = Set.of();

	/** Above zero while lookups name nothing: a pre-scan, a mapping of the image's. */
	private int asking;

	/**
	 * @param ctx the hub
	 * @param inPlace the functions the program lowers in place, by var
	 */
	ClojureLateBodies(ClojureLowering ctx, Set<String> inPlace) {
		this.ctx = ctx;
		this.inPlace = inPlace;
	}

	/**
	 * The functions whose names changed their meaning between the definition and its
	 * first mention: the pass lowered them from the wrong place, so the program lowers
	 * again with them in place.
	 */
	Set<String> misses() {
		return this.misses;
	}

	/** Whether any body waits. */
	boolean waits() {
		return !this.waiting.isEmpty();
	}

	/**
	 * The form standing for the functions of a definition whose body waits for the first
	 * form naming it, or null where the body lowers in place.
	 * @param key the function's var, registered: its metadata, its arities
	 * @param datum the {@code defn}
	 * @param items its items
	 * @param body the body's lowering, answering the function's forms
	 */
	@Nullable LispVal waiting(String key, LispVal datum, List<LispVal> items, Supplier<List<LispVal>> body) {
		String unit = this.ctx.loadingNamespaces.peek();
		if (unit == null || !this.ctx.releasedNamespaces.contains(unit) || !this.ctx.isTopDatum(datum)
				|| this.inPlace.contains(key) || this.namedAbove.contains(key)
				|| this.ctx.globals.get(key) != ClojureLowering.Kind.FUNCTION
				|| this.ctx.defnCounts.getOrDefault(key, 0) != 1 || this.ctx.valuedAbove.contains(key)
				|| this.ctx.declaredAbove.contains(key) || this.ctx.declaredRootReads.contains(key)) {
			return null;
		}
		Names names = new Names();
		names.collect(items.subList(1, items.size()));
		if (names.all.stream().noneMatch(this::mayCost)) {
			return null;
		}
		boolean costs = false;
		for (String name : names.all) {
			String var = this.ctx.varNamed(name);
			if (var != null && this.ctx.globals.get(var) == ClojureLowering.Kind.MACRO) {
				Boolean expansion = this.ctx.releasedNamespaces.contains(ASYNC) ? EXPANSIONS.get(var) : null;
				if (expansion == null) {
					return null;
				}
				costs |= expansion;
			}
			else if (var != null) {
				costs |= this.waiting.containsKey(var);
			}
			else if (!mayStand(name, names)) {
				return null;
			}
		}
		if (!costs) {
			return null;
		}
		LispVal stand = ClojureLowerUtil.list(ClojureLowerUtil.sym("progn"));
		List<Meaning> meanings = new ArrayList<>();
		List<String> locals = new ArrayList<>();
		for (String name : names.all) {
			Meaning meaning = meaning(name);
			if (meaning.none() || meaning.var() != null && names.bound.contains(name) && definedBelow(meaning.var())) {
				locals.add(name);
			}
			else {
				meanings.add(meaning);
			}
		}
		this.waiting.put(key, new Late(key, this.ctx.place(unit, datum), meanings, locals, body, stand));
		return stand;
	}

	/**
	 * Whether a var is one the pre-scan of the file alone knows here
	 * ({@link ClojureLowering#declare}): a name of it that is no local's is the oracle's
	 * refusal.
	 */
	private boolean definedBelow(String var) {
		return var.startsWith(this.ctx.currentNs + "/") && !this.defined.contains(var);
	}

	/**
	 * Whether a name may be one that costs a body its time, by its last part alone: the
	 * names of most definitions are never looked up.
	 */
	private boolean mayCost(String name) {
		String var = name.substring(ClojureLowering.qualifierSlash(name) + 1);
		return EXPANSIONS.getOrDefault(ASYNC + "/" + var, false)
				|| this.waiting.keySet().stream().anyMatch(waits -> waits.endsWith("/" + var));
	}

	/**
	 * Whether a name of no program var keeps the body lowering later what it lowers to
	 * here. One that means nothing here -- no core name, class or alias, and nothing in
	 * the body binds it -- is the refusal the program gets before it runs.
	 */
	private boolean mayStand(String name, Names names) {
		int slash = ClojureLowering.qualifierSlash(name);
		String head = slash > 0 ? name.substring(0, slash) : name;
		String ns = slash > 0 ? this.ctx.ns().aliases.getOrDefault(head, head) : ClojureCoreNames.NAMESPACE;
		String var = name.substring(slash + 1);
		if (ns.equals(ClojureCoreNames.NAMESPACE)) {
			if (FORMS.contains(var)) {
				return true;
			}
			if (VERBS.contains(var) || ClojureCoreNames.isMacro(var) || ClojureMacroLowering.SPECIAL_FORMS.contains(var)
					|| ClojureMacroLowering.SYNTAX_QUOTE_HEADS.contains(var)) {
				return false;
			}
			if (slash > 0) {
				return ClojureCoreNames.contains(var);
			}
			if (ClojureCoreNames.contains(var) && ClojureNamespaceLowering.coreAllowed(this.ctx, var)) {
				return true;
			}
		}
		if (names.bound.contains(name) || names.quoted.contains(name) || name.startsWith("%")) {
			return true;
		}
		if (ClojureNamespaceLowering.isKnownNamespace(ns)) {
			// a clojure.test macro notes where it stands
			return !ns.equals(ClojureTestLowering.NAMESPACE) && ClojureNamespaceLowering.isKnownVar(ns, var);
		}
		if (slash > 0 && this.ctx.projectNamespaceOf(head) != null) {
			return false;
		}
		return name.indexOf('.') >= 0 || !ClojureNamespaceLowering.resolveClass(this.ctx, head).equals(head)
				|| this.ctx.types.containsKey(ClojureLowering.varKey(this.ctx.currentNs, head));
	}

	private Meaning meaning(String name) {
		ClojureLowering ctx = this.ctx;
		ClojureNsState here = ctx.ns();
		String var = ctx.varNamed(name);
		StringBuilder state = new StringBuilder();
		if (var != null) {
			ClojureNamespaceLowering.varState(ctx, var, state);
			state.append(ctx.redefinable.contains(var) ? 'r' : '-');
		}
		int slash = ClojureLowering.qualifierSlash(name);
		String head = slash > 0 ? name.substring(0, slash)
				: name.length() > 1 && name.endsWith(".") ? name.substring(0, name.length() - 1) : name;
		@Nullable String alias = here.aliases.get(head);
		@Nullable String className = here.classNames.get(head);
		@Nullable String renamed = here.coreRenames.get(name);
		ClojureLowering.@Nullable VarRef referred = here.refers.get(name);
		boolean core = ClojureCoreNames.contains(name) && ClojureNamespaceLowering.coreAllowed(ctx, name);
		ClojureLowering.@Nullable TypeDef type = ctx.types.get(ClojureLowering.varKey(ctx.currentNs, head));
		boolean none = var == null && alias == null && className == null && renamed == null && referred == null && !core
				&& type == null;
		state.append('\0')
			.append(alias)
			.append('\0')
			.append(className)
			.append('\0')
			.append(renamed)
			.append('\0')
			.append(referred)
			.append(core ? 'c' : '-');
		return new Meaning(name, none, var, state.toString(), var == null ? null : ctx.macros.get(var), type);
	}

	/**
	 * A form lowering now names a var: its body lowers first if it waits, and a
	 * definition below stands in place.
	 * @param var the var
	 */
	void named(String var) {
		if (this.asking > 0) {
			return;
		}
		if (this.lowering != null && this.later.contains(var)) {
			missed(this.lowering);
		}
		Late late = this.waiting.get(var);
		if (late != null) {
			lower(late);
		}
		else if (!this.ctx.defnCounts.containsKey(var)) {
			this.namedAbove.add(var);
		}
	}

	/**
	 * Runs lookups that name nothing: what a pre-scan finds a form will name, and the
	 * vars a mapping lists for the macro-time image, whose roots {@link #rootOf} answers.
	 */
	<T extends @Nullable Object> T asking(Supplier<T> lookups) {
		this.asking++;
		try {
			return lookups.get();
		}
		finally {
			this.asking--;
		}
	}

	/** Whether the var's body waits. */
	boolean waits(String var) {
		return this.waiting.containsKey(var);
	}

	/**
	 * A waiting function's root in the macro-time image, for a var a mapping lists: the
	 * root of the var a {@code resolve} of the name answers there, which names it.
	 */
	LispVal rootOf(String var) {
		return ClojureLowerUtil.list(new LispSymbol("RONTOLISP::%CLOJURE-VAR-GET"),
				ClojureLowerUtil.list(ClojureMacroLowering.RESOLVE,
						this.ctx.lower(ClojureLowerUtil.list(new LispSymbol("quote"), new LispSymbol(var)))));
	}

	/**
	 * A name of a namespace is about to mean something else, a definition's or a flag of
	 * its var's: the bodies holding it lower first.
	 * @param ns the namespace
	 * @param name the name
	 */
	void changing(String ns, String name) {
		boolean patches = patches(ns);
		lowerEach(late -> patches || late.holds(ns, name));
		if (this.asking == 0) {
			this.defined.add(ClojureLowering.varKey(ns, name));
		}
	}

	/**
	 * The aliases, refers or imports of a namespace are about to change: the bodies
	 * standing in it lower first.
	 * @param ns the namespace
	 */
	void changing(String ns) {
		boolean patches = patches(ns);
		lowerEach(late -> patches || late.place().ns().equals(ns));
	}

	/**
	 * A multimethod is about to gain a method: every body lowers first where an expansion
	 * may call it.
	 * @param var the multimethod's var
	 */
	void extending(String var) {
		if (patches(var.substring(0, var.indexOf('/')))) {
			lowerEach(late -> true);
		}
	}

	/**
	 * Whether a change of a namespace is one of what the expansions run: core.async or a
	 * namespace it requires, loaded.
	 */
	private boolean patches(String ns) {
		if (this.waiting.isEmpty() || !this.ctx.loadedFiles.contains(ns)) {
			return false;
		}
		Set<String> run = new HashSet<>();
		Deque<String> required = new ArrayDeque<>(List.of(ASYNC));
		while (!required.isEmpty()) {
			String next = required.pop();
			if (run.add(next)) {
				required.addAll(this.ctx.namespaceDeps.getOrDefault(next, new LinkedHashSet<>()));
			}
		}
		return run.contains(ns);
	}

	private void lowerEach(Predicate<Late> changed) {
		if (this.waiting.isEmpty()) {
			return;
		}
		for (Late late : List.copyOf(this.waiting.values())) {
			// one may have named another
			if (this.waiting.containsKey(late.key()) && changed.test(late)) {
				lower(late);
			}
		}
	}

	private void lower(Late late) {
		// a name of itself inside is its own
		this.waiting.remove(late.key());
		int outerAsking = this.asking;
		@Nullable Late outer = this.lowering;
		Set<String> outerLater = this.later;
		this.asking = 0;
		this.lowering = late;
		this.later = new HashSet<>();
		boolean done = false;
		try {
			List<LispVal> forms = this.ctx.lowerAt(late.place(), () -> {
				if (!late.names().stream().allMatch(name -> name.same(meaning(name.name())))) {
					missed(late);
				}
				for (String name : late.locals()) {
					String var = this.ctx.varNamed(name);
					if (var != null && !definedBelow(var)) {
						this.later.add(var);
					}
				}
				List<LispVal> own = late.body().get();
				ClojureMacroLowering.handOver(this.ctx, late.place().datum(), own);
				return own;
			});
			if (this.ctx.incremental) {
				this.ctx.hoisted.addAll(forms);
			}
			else {
				this.lowered.put(late.stand(), forms);
			}
			done = true;
		}
		finally {
			if (!done) {
				// the next form naming it fails the same way
				this.waiting.put(late.key(), late);
			}
			this.asking = outerAsking;
			this.lowering = outer;
			this.later = outerLater;
		}
	}

	/**
	 * The body lowering now met a name that is not what it was where the body stands: the
	 * program lowers again with the body in place, and a running one gets no other.
	 */
	private void missed(Late late) {
		if (this.ctx.incremental) {
			throw new LispReadException(late.key() + ": a name in it changed its meaning since the definition");
		}
		this.misses.add(late.key());
	}

	/**
	 * Puts the forms of the bodies lowered so far where their definitions stand.
	 * @param forms the program's forms
	 */
	void settle(List<LispVal> forms) {
		if (this.lowered.isEmpty()) {
			return;
		}
		List<LispVal> settled = new ArrayList<>(forms.size());
		for (LispVal form : forms) {
			List<LispVal> functions = this.lowered.remove(form);
			if (functions == null) {
				settled.add(form);
			}
			else {
				settled.addAll(functions);
			}
		}
		forms.clear();
		forms.addAll(settled);
	}

	/** The names a definition holds, and how it holds them. */
	private static final class Names {

		/** Every symbol, keywords and constants apart. */
		private final Set<String> all = new LinkedHashSet<>();

		/** The ones a binding form of the definition may bind, wherever they stand. */
		private final Set<String> bound = new HashSet<>();

		/** The ones quoted data holds. */
		private final Set<String> quoted = new HashSet<>();

		void collect(Collection<LispVal> data) {
			Deque<LispVal> forms = new ArrayDeque<>(data);
			Deque<Collection<String>> holders = new ArrayDeque<>();
			for (LispVal ignored : data) {
				holders.add(this.all);
			}
			while (!forms.isEmpty()) {
				LispVal form = forms.pop();
				Collection<String> holder = holders.pop();
				if (form instanceof LispSymbol symbol) {
					String name = symbol.name();
					if (!name.startsWith(":") && !name.equals("nil") && !name.equals("true") && !name.equals("false")) {
						this.all.add(name);
						holder.add(name);
					}
					continue;
				}
				if (!(form instanceof LispCons cons)) {
					continue;
				}
				LispVal head = cons.car();
				String op = head instanceof LispSymbol symbol ? symbol.name() : "";
				Collection<String> inside;
				if (holder == this.quoted || LispNames.isQuote(op) || op.equals("quote")) {
					inside = this.quoted;
				}
				else if (head == ClojureReader.VECTOR || holder == this.bound && op.startsWith("%")) {
					inside = this.bound;
				}
				else {
					inside = this.all;
				}
				// (fn name [..] ..), (catch Class name ..), (as-> form name ..)
				boolean binds = op.equals("fn") || op.equals("fn*") || op.equals("catch") || op.equals("as->");
				// a hint or other reader metadata names no value
				boolean hints = op.equals(ClojureLowerUtil.READER_META);
				LispVal rest = cons;
				int at = 0;
				while (rest instanceof LispCons cell) {
					forms.push(cell.car());
					holders.push(hints ? at == 1 ? holder : this.quoted
							: binds && (at == 1 || at == 2) && cell.car() instanceof LispSymbol ? this.bound : inside);
					rest = cell.cdr();
					at++;
				}
				if (rest instanceof LispSymbol) {
					forms.push(rest);
					holders.push(inside);
				}
			}
		}

	}

}
