package am.ik.rontolisp.codegen.wasm;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import am.ik.rontolisp.LambdaLists;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.macro.LispMacroExpander;

/**
 * Whether a SYMBOL can arrive at a call through a function value: what the name registry
 * ({@code _lookup}) and the ladder cases only a name reaches are for
 * ({@code .kb/optimize-dead-code-elimination.md}, "The funcall-dispatch gate").
 *
 * <p>
 * Pass 2 tells it, as it emits them, what a variable is bound or assigned to, what a call
 * of a compiled function passes and what each dispatching site calls. From the sites the
 * values are followed back through variables, parameters and keyword arguments. A value
 * that is a function the program writes out ({@code #'name}, a {@code lambda}) or a datum
 * that names none (nil, a number, a string) is no symbol; whatever is not followed here
 * -- a quoted name, an element of a list, a call's value, a special variable -- may be
 * one.
 *
 * <p>
 * <strong>It answers for the module as a whole.</strong> While no symbol arrives
 * anywhere, a function runs only where a call told here or a call of its value reaches it
 * from the top level or the host, and the parameters of one that is no value hold what
 * those calls pass: the first symbol to arrive would have to come through them. So the
 * sites and calls of a function nothing reaches count for nothing, which is most of the
 * wrapper catalog.
 *
 * <p>
 * <strong>So do a {@code lambda}'s</strong> where every value made of it comes to a
 * variable that is only called, as a local function's is. Two counts say that it is, and
 * each sees what the other cannot: the binder's, that the name stands nowhere in its
 * scope but as the operator of a {@code funcall} ({@link #isOnlyCalled}), however the
 * emission reads it; and one here, that there is a call told of with what it passes
 * ({@link #dispatches(LispVal, List, WasmLispCompiler.Ctx)}) for each time the emission
 * reads it ({@link #reads}), whatever an expansion made of the form.
 *
 * <p>
 * <strong>Told or anything.</strong> A variable is one place per name within a function
 * -- a captured one the place it is where it is bound -- so every binding and assignment
 * of the name there meets in it. A binder says what it binds
 * ({@code Ctx.allocLocal(String, LispVal)}) or that it does not know
 * ({@code Ctx.bindLocal}); a variable nothing was told of holds anything. A direct call
 * of a compiled function tells what it passes ({@link #calls}) or that it does not know
 * ({@link #callsWithAnything}).
 */
final class WasmDesignatorFlow {

	/** The variables of the function a context compiles, by name. */
	static final class Scope {

		private final Map<String, Place> bound = new HashMap<>();

		private Map<String, Place> captured = Map.of();

	}

	/** A function whose parameters hold what its calls pass. */
	private sealed interface Callee {

		/**
		 * What the calls that can run it pass for a parameter.
		 * @param index the parameter, by its position
		 * @param running the units that run
		 * @param values the compiled functions a running unit makes a value of
		 * @return a place for each, or {@code null} where a call nothing was told of may
		 * run it
		 */
		@Nullable Collection<Place> passed(int index, Set<Unit> running, Set<Unit> values);

	}

	/** The top level, or a compiled function with the closures written in it. */
	private static final class Unit implements Callee {

		private final String name;

		/** What the calls written in each unit pass it, a place for each parameter. */
		private final Map<Unit, List<Place>> passed = new HashMap<>();

		/** The units holding a call that passes it anything. */
		private final Set<Unit> passedAnything = new HashSet<>();

		/** The functions it calls. */
		private final Set<Unit> calls = new HashSet<>();

		/** The function values it makes, by funcId. */
		private final Set<Integer> values = new HashSet<>();

		/** What it calls through a function value. */
		private final List<Site> sites = new ArrayList<>();

		/** Whether it hands a function value and a list to {@code _apply}. */
		private boolean applies;

		Unit(String name) {
			this.name = name;
		}

		@Override
		public @Nullable Collection<Place> passed(int index, Set<Unit> running, Set<Unit> values) {
			if (values.contains(this) || this.passedAnything.stream().anyMatch(running::contains)) {
				return null;
			}
			List<Place> places = new ArrayList<>();
			this.passed.forEach((caller, arguments) -> {
				if (running.contains(caller) && index < arguments.size()) {
					places.add(arguments.get(index));
				}
			});
			return places;
		}

	}

	/** A {@code lambda} the program writes. */
	private static final class Lambda implements Callee {

		/** How many values are made of it, and how many come to a place told of here. */
		private int made;

		private int followed;

		/** Those places. */
		private Set<Place> holders = Set.of();

		/** How many parameters it has before the rest list. */
		private int positional;

		// A holder is a variable of the function the lambda is written in, which runs
		// when
		// a question gets here, and so may every call of it.
		@Override
		public @Nullable Collection<Place> passed(int index, Set<Unit> running, Set<Unit> values) {
			if (this.made != this.followed || !this.holders.stream().allMatch(Place::isOnlyCalled)) {
				return null;
			}
			List<Place> places = new ArrayList<>();
			for (Place holder : this.holders) {
				for (Call call : holder.calls) {
					if (index < call.args().size()) {
						places.add(index < this.positional ? call.passed().get(index) : call.rest(index));
					}
				}
			}
			return places;
		}

	}

	/** A call through a function value: the form of the function and its value. */
	private record Site(LispVal designator, Place called) {
	}

	/**
	 * A call of what a variable holds.
	 *
	 * @param args the argument forms
	 * @param passed what it passes, a place for each
	 */
	private record Call(List<LispVal> args, List<Place> passed) {

		/** The callee's rest list, whose first element is an argument here. */
		Place rest(int from) {
			Place rest = new Place(this.passed.get(from).unit, "the rest list");
			rest.told = true;
			List<Place> keyed = keywordArguments(this.args.subList(from, this.args.size()), rest);
			for (int i = 0; i < keyed.size(); i++) {
				keyed.get(i).takes(this.passed.get(from + 2 * i + 1));
			}
			return rest;
		}

	}

	/** A parameter of a function, by its position. */
	private record Parameter(Callee function, int index) {
	}

	/** A variable, an argument or a keyword argument: where values come to. */
	private static final class Place {

		/** The unit it is in, and what it is there. */
		private final Unit unit;

		private final String name;

		/** Whether anything was told of it. */
		private boolean told;

		/** Something not followed here is in it, a symbol for all this knows. */
		private boolean anything;

		/** A symbol a form quotes is in it. */
		private boolean quoted;

		/** The parameter it is, of its unit. */
		private @Nullable Parameter parameter;

		/** The places whose values come to it. */
		private Set<Place> from = Set.of();

		/** The keyword arguments in the argument lists it holds. */
		private Map<String, Place> arguments = Map.of();

		/** The keyword arguments whose cells it holds. */
		private Set<KeyCell> cells = Set.of();

		/** The places holding the cells whose values come to it. */
		private Set<Place> cellsRead = Set.of();

		/** How often it is bound, and how often to be only called. */
		private int bindings;

		private int onlyCalled;

		/** How often it is read, and the calls told of that read it. */
		private int reads;

		private List<Call> calls = List.of();

		Place(Unit unit, String name) {
			this.unit = unit;
			this.name = name;
		}

		void holdsAnything() {
			this.told = true;
			this.anything = true;
			this.from = Set.of();
			this.arguments = Map.of();
			this.cells = Set.of();
			this.cellsRead = Set.of();
		}

		void takes(Place source) {
			if (source != this) {
				this.from = with(this.from, source);
			}
		}

		/** Whether nothing but the calls told of has what it holds. */
		boolean isOnlyCalled() {
			return this.onlyCalled > 0 && this.onlyCalled == this.bindings && this.reads == this.calls.size();
		}

		private static <T> Set<T> with(Set<T> set, T element) {
			if (set.contains(element)) {
				return set;
			}
			if (set.isEmpty()) {
				return Set.of(element);
			}
			Set<T> larger = set instanceof HashSet<T> ? set : new HashSet<>(set);
			larger.add(element);
			return larger;
		}

	}

	/** What {@code (%ll-key-cell list :key twin)} answers: a keyword argument's cell. */
	private record KeyCell(Place list, String key, @Nullable String twin) {
	}

	/** Where in a place's value the symbol asked for is. */
	private enum Asked {

		/** It is the value. */
		VALUE,
		/** It is the keyword argument whose cell the value is. */
		CELL,
		/** It is a keyword argument of the list the value is. */
		ARGUMENT

	}

	private record Question(Place place, Asked asked, @Nullable String key, @Nullable String twin) {

		static Question value(Place place) {
			return new Question(place, Asked.VALUE, null, null);
		}

		Question of(Place source) {
			return new Question(source, this.asked, this.key, this.twin);
		}

	}

	private final Unit topLevel = new Unit("the top level");

	private final Map<String, Unit> functions = new HashMap<>();

	private final Map<Integer, Map<String, Place>> closures = new HashMap<>();

	/** The lambdas by their form, and by the funcIds of the functions compiled of it. */
	private final Map<LispCons, Lambda> lambdas = new IdentityHashMap<>();

	private final Map<Integer, Lambda> compiledLambdas = new HashMap<>();

	/** The functions whose value is one {@link #keeps} was told of, or no symbol. */
	private final Set<String> answersKept = new HashSet<>();

	/**
	 * A function of the runtime's own Lisp hands back what a structure keeps, and every
	 * value stored there was marked ({@link #keeps}).
	 * @param function the function's name
	 */
	void answersKept(String function) {
		this.answersKept.add(function);
	}

	/**
	 * A variable is bound to a form's value.
	 * @param name the variable, lexical
	 * @param form the form, as {@link #gives} takes it
	 * @param ctx the compilation context
	 */
	void binds(String name, @Nullable LispVal form, WasmLispCompiler.Ctx ctx) {
		variable(name, ctx).bindings++;
		gives(name, form, ctx);
	}

	/**
	 * A binding whose scope does nothing with the variable but call it and define the
	 * function it holds ({@code LetBoundDesignators.onlyCalledLambdas}): told ahead of
	 * the binding.
	 * @param name the variable, lexical
	 * @param ctx the compilation context
	 */
	void isOnlyCalled(String name, WasmLispCompiler.Ctx ctx) {
		variable(name, ctx).onlyCalled++;
	}

	/**
	 * A variable's value is read, for whatever it is.
	 * @param name the variable, lexical
	 * @param ctx the compilation context
	 */
	void reads(String name, WasmLispCompiler.Ctx ctx) {
		variable(name, ctx).reads++;
	}

	/**
	 * A variable is bound or assigned to a form's value.
	 * @param name the variable, lexical
	 * @param form the form, whose names mean what they mean in {@code ctx}, or
	 * {@code null} for a value nothing here follows
	 * @param ctx the compilation context
	 */
	void gives(String name, @Nullable LispVal form, WasmLispCompiler.Ctx ctx) {
		Place variable = variable(name, ctx);
		if (form == null) {
			variable.holdsAnything();
			return;
		}
		variable.told = true;
		flow(form, variable, Set.of(), ctx);
	}

	/**
	 * A function's parameters are bound to what its calls pass.
	 * @param function the function, whose body {@code ctx} compiles
	 * @param names its physical parameters
	 * @param ctx the context of its body
	 */
	void bindsParameters(String function, List<String> names, WasmLispCompiler.Ctx ctx) {
		bindsParameters(function(function), names, ctx);
	}

	/**
	 * As {@link #bindsParameters(String, List, WasmLispCompiler.Ctx)}, of a function
	 * compiled of a {@code lambda}.
	 * @param funcId the function's
	 * @param names its physical parameters
	 * @param variadic whether the last holds the rest list
	 * @param ctx the context of its body
	 */
	void bindsParameters(int funcId, List<String> names, boolean variadic, WasmLispCompiler.Ctx ctx) {
		Lambda lambda = this.compiledLambdas.get(funcId);
		if (lambda == null) {
			// of the compiler's own making
			names.forEach(name -> binds(name, null, ctx));
			return;
		}
		lambda.positional = variadic ? names.size() - 1 : names.size();
		bindsParameters(lambda, names, ctx);
	}

	private void bindsParameters(Callee function, List<String> names, WasmLispCompiler.Ctx ctx) {
		for (int i = 0; i < names.size(); i++) {
			Place variable = variable(names.get(i), ctx);
			variable.told = true;
			variable.bindings++;
			variable.parameter = new Parameter(function, i);
		}
	}

	/**
	 * A closure captures variables of the function that makes it.
	 * @param funcId the closure's
	 * @param names the variables
	 * @param ctx the context that makes the closure
	 */
	void captures(int funcId, Collection<String> names, WasmLispCompiler.Ctx ctx) {
		if (names.isEmpty()) {
			return;
		}
		Map<String, Place> captured = this.closures.computeIfAbsent(funcId, k -> new HashMap<>());
		for (String name : names) {
			Place variable = variable(name, ctx);
			Place other = captured.putIfAbsent(name, variable);
			if (other != null && other != variable) {
				// made in two functions: one variable for both, and no telling which of
				// them the closure reads
				variable.takes(other);
				other.takes(variable);
				variable.reads++;
				other.reads++;
			}
		}
	}

	/**
	 * A context compiles the body of a closure.
	 * @param funcId the closure's
	 * @param ctx the context of its body
	 */
	void enters(int funcId, WasmLispCompiler.Ctx ctx) {
		ctx.variables.captured = this.closures.getOrDefault(funcId, Map.of());
	}

	/**
	 * A direct call of a compiled function.
	 * @param callee the function
	 * @param args the argument forms, whose names mean what they mean in {@code ctx}
	 * @param ctx the compilation context
	 */
	void calls(WasmLispCompiler.WasmFunctionInfo callee, List<LispVal> args, WasmLispCompiler.Ctx ctx) {
		Unit caller = unit(ctx);
		Unit function = function(callee.name());
		caller.calls.add(function);
		int positional = callee.positional();
		for (int i = 0; i < args.size() && i < positional; i++) {
			flow(args.get(i), argument(caller, function, i), Set.of(), ctx);
		}
		if (callee.variadic() && args.size() > positional) {
			List<LispVal> surplus = args.subList(positional, args.size());
			List<Place> keyed = keywordArguments(surplus, argument(caller, function, positional));
			for (int i = 0; i < keyed.size(); i++) {
				flow(surplus.get(2 * i + 1), keyed.get(i), Set.of(), ctx);
			}
		}
	}

	/**
	 * A direct call of a compiled function whose leading arguments are forms and whose
	 * rest list is a value nothing here follows.
	 * @param callee the function
	 * @param leading the forms, one for each parameter before the rest list
	 * @param ctx the compilation context
	 */
	void callsWithRest(WasmLispCompiler.WasmFunctionInfo callee, List<LispVal> leading, WasmLispCompiler.Ctx ctx) {
		calls(callee, leading, ctx);
		argument(unit(ctx), function(callee.name()), callee.positional()).holdsAnything();
	}

	/**
	 * A direct call of a compiled function whose arguments nothing here follows.
	 * @param callee the function
	 * @param ctx the compilation context
	 */
	void callsWithAnything(WasmLispCompiler.WasmFunctionInfo callee, WasmLispCompiler.Ctx ctx) {
		callsWithAnything(callee, unit(ctx));
	}

	/**
	 * A compiled function the host or a runtime body calls.
	 * @param callee the function
	 */
	void isCalledWithAnything(WasmLispCompiler.WasmFunctionInfo callee) {
		callsWithAnything(callee, this.topLevel);
	}

	private void callsWithAnything(WasmLispCompiler.WasmFunctionInfo callee, Unit caller) {
		Unit function = function(callee.name());
		caller.calls.add(function);
		function.passedAnything.add(caller);
	}

	/**
	 * The functions holding a direct call of a compiled one, where a closure's is held by
	 * the function it is written in.
	 * @param function the function's name
	 * @return their names, one no function has for the top level, the host and a runtime
	 * body
	 */
	Set<String> callers(String function) {
		Unit callee = function(function);
		Set<String> callers = new HashSet<>();
		for (Unit unit : this.functions.values()) {
			if (unit.calls.contains(callee)) {
				callers.add(unit.name);
			}
		}
		if (this.topLevel.calls.contains(callee)) {
			callers.add(this.topLevel.name);
		}
		return callers;
	}

	/**
	 * A function is made a value, which any call through one may call with anything,
	 * unless it is a {@code lambda}'s that is only called.
	 * @param funcId the function's
	 * @param ctx the compilation context
	 */
	void makes(int funcId, WasmLispCompiler.Ctx ctx) {
		unit(ctx).values.add(funcId);
		Lambda lambda = this.compiledLambdas.get(funcId);
		if (lambda != null) {
			lambda.made++;
		}
	}

	/**
	 * A {@code lambda} form is compiled to a function.
	 * @param form the form
	 * @param funcId the function's
	 */
	void compiles(LispCons form, int funcId) {
		this.compiledLambdas.put(funcId, this.lambdas.computeIfAbsent(form, f -> new Lambda()));
	}

	/**
	 * A call through a function value that passes the values of forms.
	 * @param designator the form of the function, whose names mean what they mean in
	 * {@code ctx}
	 * @param args the argument forms, likewise
	 * @param ctx the compilation context
	 */
	void dispatches(LispVal designator, List<LispVal> args, WasmLispCompiler.Ctx ctx) {
		dispatches(designator, ctx);
		if (!(designator instanceof LispSymbol symbol) || !ctx.isLexical(symbol.name())) {
			return;
		}
		Place variable = variable(symbol.name(), ctx);
		if (variable.onlyCalled == 0) {
			return;
		}
		List<Place> passed = new ArrayList<>();
		for (LispVal arg : args) {
			Place argument = new Place(unit(ctx), "argument " + passed.size() + " of " + symbol.name());
			argument.told = true;
			flow(arg, argument, Set.of(), ctx);
			passed.add(argument);
		}
		if (variable.calls.isEmpty()) {
			variable.calls = new ArrayList<>();
		}
		variable.calls.add(new Call(args, passed));
	}

	/**
	 * A call through a function value, emitted here or in the runtime the value is handed
	 * to.
	 * @param designator the form of the function, whose names mean what they mean in
	 * {@code ctx}
	 * @param ctx the compilation context
	 */
	void dispatches(LispVal designator, WasmLispCompiler.Ctx ctx) {
		// a quoted name is the function there (WasmFunctionFormCompiler.designator)
		if (!LispMacroExpander.isStaticFunctionDesignator(designator)) {
			addSite(designator, ctx);
		}
	}

	private void addSite(LispVal designator, WasmLispCompiler.Ctx ctx) {
		Unit unit = unit(ctx);
		Place called = new Place(unit, "the form");
		called.told = true;
		flow(designator, called, Set.of(), ctx);
		if (called.anything || called.quoted || !called.from.isEmpty() || !called.cellsRead.isEmpty()) {
			unit.sites.add(new Site(designator, called));
		}
	}

	/**
	 * A call of {@code _apply} is emitted.
	 * @param ctx the compilation context
	 */
	void applies(WasmLispCompiler.Ctx ctx) {
		unit(ctx).applies = true;
	}

	/**
	 * A {@code (the type form)} is compiled. The runtime's own Lisp marks a value of the
	 * program's it keeps to call later
	 * ({@link LispNames#FUNCTION_DESIGNATOR_TYPE_INTERNAL}): that call is told of here,
	 * where the value is, since the call itself reads it out of a structure.
	 * @param the the form
	 * @param ctx the compilation context
	 */
	void keeps(LispCons the, WasmLispCompiler.Ctx ctx) {
		if (isType(the, LispNames.FUNCTION_DESIGNATOR_TYPE_INTERNAL)) {
			addSite(LispMacroExpander.expandThe(the), ctx);
		}
	}

	private static boolean isType(LispCons the, String internal) {
		return the.cdr() instanceof LispCons type && type.car() instanceof LispSymbol name
				&& PackageRegistry.qualifyInternal(LispNames.RONTOLISP_PKG, internal).equals(name.name());
	}

	/** The units the top level and the host reach, and of them the values made. */
	private record Reached(Set<Unit> running, Set<Unit> values) {
	}

	private Reached reach(Collection<WasmLispCompiler.WasmFunctionInfo> compiled, Set<Integer> named) {
		Map<Integer, Unit> byFuncId = new HashMap<>();
		for (WasmLispCompiler.WasmFunctionInfo function : compiled) {
			byFuncId.put(function.funcId(), function(function.name()));
		}
		Set<Unit> running = new HashSet<>();
		Set<Unit> values = new HashSet<>();
		Deque<Unit> open = new ArrayDeque<>();
		open.add(this.topLevel);
		for (int funcId : named) {
			Unit function = byFuncId.get(funcId);
			if (function != null) {
				open.add(function);
			}
		}
		while (!open.isEmpty()) {
			Unit unit = open.poll();
			if (!running.add(unit)) {
				continue;
			}
			open.addAll(unit.calls);
			for (int funcId : unit.values) {
				Unit value = byFuncId.get(funcId);
				if (value != null && values.add(value)) {
					open.add(value);
				}
			}
		}
		return new Reached(running, values);
	}

	/**
	 * What can run, once it is decided which names are answered: what an injected
	 * function needs of a runtime counts only where the function can.
	 * @param compiled the compiled functions
	 * @param named the funcIds of the functions a symbol arriving at a call may name
	 * @return the functions the top level, the host or such a name reaches
	 */
	Running running(Collection<WasmLispCompiler.WasmFunctionInfo> compiled, Set<Integer> named) {
		Set<String> functions = new HashSet<>();
		boolean applies = false;
		for (Unit unit : reach(compiled, named).running()) {
			if (unit != this.topLevel) {
				functions.add(unit.name);
			}
			applies |= unit.applies;
		}
		return new Running(functions, applies);
	}

	/**
	 * What {@link #running} answers.
	 *
	 * @param functions the names of the functions that can run
	 * @param applies whether one of them, or the top level, calls {@code _apply}
	 */
	record Running(Set<String> functions, boolean applies) {
	}

	/** The symbols that may arrive at the calls of a module. */
	enum Arrival {

		/** None: every site that can run calls a function the program writes out. */
		NONE,
		/** Those a form of the program quotes. */
		QUOTED,
		/** Any, one made of the data a run reads included. */
		ANY

	}

	/**
	 * What symbols may arrive at a site.
	 * @param compiled the compiled functions
	 * @return the most a site that can run may be handed
	 */
	Arrival symbolArrives(Collection<WasmLispCompiler.WasmFunctionInfo> compiled) {
		Reached reached = reach(compiled, Set.of());
		Set<Unit> running = reached.running();
		Set<Unit> values = reached.values();
		boolean report = Boolean.getBoolean("rontolisp.debug.dispatchgate");
		Arrival arrival = Arrival.NONE;
		Set<Question> asked = new HashSet<>();
		for (Unit unit : running) {
			for (Site site : unit.sites) {
				Source source = mayHoldSymbol(site.called(), running, values, asked);
				if (source == null) {
					continue;
				}
				if (arrival != Arrival.ANY) {
					arrival = source.symbols();
				}
				if (report) {
					asked.clear();
					System.err.println("[dispatch-gate] " + source.symbols() + " symbol may arrive at\t"
							+ site.designator().print() + "\tin\t" + unit.name + "\tby\t" + source.place().name
							+ "\tof\t" + source.place().unit.name);
				}
				else if (arrival == Arrival.ANY) {
					return arrival;
				}
			}
		}
		return arrival;
	}

	/** A place a call's function may come from, and the symbols it may be. */
	private record Source(Place place, Arrival symbols) {
	}

	// The first place on the way back from a call that may hold any symbol, else one that
	// holds a quoted one, or null.
	private static @Nullable Source mayHoldSymbol(Place called, Set<Unit> running, Set<Unit> values,
			Set<Question> asked) {
		Source quoted = null;
		Deque<Question> open = new ArrayDeque<>();
		open.add(Question.value(called));
		while (!open.isEmpty()) {
			Question question = open.poll();
			if (!asked.add(question)) {
				continue;
			}
			Place place = question.place();
			if (place.anything || !place.told) {
				return new Source(place, Arrival.ANY);
			}
			if (place.quoted) {
				quoted = new Source(place, Arrival.QUOTED);
			}
			if (place.parameter != null) {
				Collection<Place> passed = place.parameter.function().passed(place.parameter.index(), running, values);
				if (passed == null) {
					return new Source(place, Arrival.ANY);
				}
				for (Place argument : passed) {
					open.add(question.of(argument));
				}
			}
			for (Place source : place.from) {
				open.add(question.of(source));
			}
			switch (question.asked()) {
				case VALUE -> {
					// an argument list or a cell of one is no symbol
					for (Place cell : place.cellsRead) {
						open.add(new Question(cell, Asked.CELL, null, null));
					}
				}
				case CELL -> {
					if (!place.cellsRead.isEmpty() || !place.arguments.isEmpty()) {
						return new Source(place, Arrival.ANY);
					}
					for (KeyCell cell : place.cells) {
						open.add(new Question(cell.list(), Asked.ARGUMENT, cell.key(), cell.twin()));
					}
				}
				case ARGUMENT -> {
					if (!place.cellsRead.isEmpty() || !place.cells.isEmpty() || !place.from.isEmpty()) {
						return new Source(place, Arrival.ANY);
					}
					Place argument = place.arguments.get(question.key());
					if (argument != null) {
						open.add(Question.value(argument));
					}
					Place twin = question.twin() == null ? null : place.arguments.get(question.twin());
					if (twin != null) {
						open.add(Question.value(twin));
					}
				}
			}
		}
		return quoted;
	}

	// The surplus of a call, which the callee's rest list holds: keyword arguments, a
	// place for each, or anything, and none.
	private static List<Place> keywordArguments(List<LispVal> surplus, Place rest) {
		boolean keywords = !rest.anything && surplus.size() % 2 == 0;
		for (int i = 0; keywords && i < surplus.size(); i += 2) {
			keywords = surplus.get(i) instanceof LispSymbol key && key.isKeyword();
		}
		if (!keywords) {
			rest.holdsAnything();
			return List.of();
		}
		if (rest.arguments.isEmpty()) {
			rest.arguments = new HashMap<>();
		}
		List<Place> places = new ArrayList<>();
		for (int i = 0; i < surplus.size(); i += 2) {
			places.add(rest.arguments.computeIfAbsent(((LispSymbol) surplus.get(i)).name(), key -> {
				Place made = new Place(rest.unit, key);
				made.told = true;
				return made;
			}));
		}
		return places;
	}

	// Follows a form's value into a place. inner: the variables of the lets the form
	// stands in within the one asked about, which nothing may have bound yet.
	private void flow(LispVal form, Place to, Set<String> inner, WasmLispCompiler.Ctx ctx) {
		if (to.anything) {
			return;
		}
		if (form instanceof LispSymbol symbol) {
			if (isVariable(symbol, inner, ctx)) {
				to.takes(variable(symbol.name(), ctx));
			}
			else {
				to.holdsAnything();
			}
			return;
		}
		if (!(form instanceof LispCons cons)) {
			// nil, t, a number, a string, a character, an array
			return;
		}
		if (!(cons.car() instanceof LispSymbol head) || !cons.isProperList()) {
			to.holdsAnything();
			return;
		}
		List<LispVal> parts = cons.toList();
		LispVal last = parts.size() == 1 ? LispNil.INSTANCE : parts.get(parts.size() - 1);
		switch (head.name()) {
			case LispNames.FUNCTION -> {
				if (last instanceof LispCons lambda && lambda.car() instanceof LispSymbol named
						&& LispNames.LAMBDA.equals(named.name())) {
					comesTo(lambda, to);
				}
			}
			case LispNames.LAMBDA -> comesTo(cons, to);
			case LispNames.QUOTE, LispNames.UNSPELLED_QUOTE -> {
				if (last instanceof LispSymbol && LispNames.QUOTE.equals(head.name())) {
					to.quoted = true;
				}
				else if (last instanceof LispCons || last instanceof LispSymbol) {
					to.holdsAnything();
				}
			}
			case LispNames.THE -> {
				if (!isType(cons, LispNames.FUNCTION_TYPE_INTERNAL)) {
					flow(last, to, inner, ctx);
				}
			}
			case LispNames.AND, LispNames.WHEN, LispNames.UNLESS, LispNames.PROGN, LispNames.SETQ ->
				flow(last, to, inner, ctx);
			case LispNames.IF, LispNames.OR -> {
				for (int i = LispNames.IF.equals(head.name()) ? 2 : 1; i < parts.size(); i++) {
					flow(parts.get(i), to, inner, ctx);
				}
			}
			case LispNames.COND, LispNames.CASE, LispNames.ECASE -> {
				boolean keyed = !LispNames.COND.equals(head.name());
				for (int i = keyed ? 2 : 1; i < parts.size(); i++) {
					if (!(parts.get(i) instanceof LispCons clause) || !clause.isProperList()) {
						to.holdsAnything();
						return;
					}
					List<LispVal> forms = clause.toList();
					if (!keyed || forms.size() > 1) {
						flow(forms.get(forms.size() - 1), to, inner, ctx);
					}
				}
			}
			case LispNames.LET, LispNames.LET_STAR -> {
				Set<String> bound = new HashSet<>(inner);
				if (parts.size() > 1 && LispMacroExpander.letBindingList(parts.get(1)) instanceof LispCons bindings) {
					for (LispVal binding : bindings.toList()) {
						if (!(binding instanceof LispCons pair) || !(pair.car() instanceof LispSymbol name)
								|| ctx.specialVars.contains(name.name())) {
							to.holdsAnything();
							return;
						}
						bound.add(name.name());
					}
				}
				flow(parts.size() > 2 ? last : LispNil.INSTANCE, to, bound, ctx);
			}
			case LispNames.LL_KEY_CELL -> {
				// a list the program names it may have written into before the scan
				if (parts.size() == 4 && parts.get(1) instanceof LispSymbol list
						&& LambdaLists.isGeneratedRest(list.name()) && isVariable(list, inner, ctx)
						&& parts.get(2) instanceof LispSymbol key && key.isKeyword()
						&& (last instanceof LispNil || last instanceof LispSymbol upper && upper.isKeyword())) {
					to.cells = Place.with(to.cells, new KeyCell(variable(list.name(), ctx), key.name(),
							last instanceof LispSymbol twin ? twin.name() : null));
				}
				else {
					to.holdsAnything();
				}
			}
			case LispNames.CAR -> {
				if (last instanceof LispCons cdr && cdr.car() instanceof LispSymbol of
						&& LispNames.CDR.equals(of.name()) && cdr.cdr() instanceof LispCons rest
						&& rest.car() instanceof LispSymbol cell && isVariable(cell, inner, ctx)) {
					to.cellsRead = Place.with(to.cellsRead, variable(cell.name(), ctx));
				}
				else {
					to.holdsAnything();
				}
			}
			default -> {
				if (!this.answersKept.contains(head.name())) {
					to.holdsAnything();
				}
			}
		}
	}

	// A lambda's value comes to a place, which can answer for its calls if it is only
	// called.
	private void comesTo(LispCons form, Place to) {
		if (to.onlyCalled > 0) {
			Lambda lambda = this.lambdas.computeIfAbsent(form, f -> new Lambda());
			lambda.followed++;
			lambda.holders = Place.with(lambda.holders, to);
		}
	}

	private static boolean isVariable(LispSymbol symbol, Set<String> inner, WasmLispCompiler.Ctx ctx) {
		return inner.contains(symbol.name()) || ctx.isLexical(symbol.name());
	}

	// The place of a lexical variable: the one it was captured from where the function
	// captures the name, whatever else it binds to it.
	private Place variable(String name, WasmLispCompiler.Ctx ctx) {
		Place captured = ctx.variables.captured.get(name);
		if (captured != null) {
			return captured;
		}
		Place place = ctx.variables.bound.computeIfAbsent(name, k -> new Place(unit(ctx), k));
		if (ctx.captures.containsKey(name)) {
			place.holdsAnything();
		}
		return place;
	}

	// What the calls written in a unit pass for a parameter of a function.
	private static Place argument(Unit caller, Unit function, int index) {
		List<Place> arguments = function.passed.computeIfAbsent(caller, k -> new ArrayList<>());
		while (arguments.size() <= index) {
			Place argument = new Place(caller, "argument " + arguments.size() + " of " + function.name);
			argument.told = true;
			arguments.add(argument);
		}
		return arguments.get(index);
	}

	private Unit unit(WasmLispCompiler.Ctx ctx) {
		return ctx.writtenIn == null ? this.topLevel : function(ctx.writtenIn);
	}

	private Unit function(String name) {
		return this.functions.computeIfAbsent(name, Unit::new);
	}

}
