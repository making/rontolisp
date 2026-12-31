package am.ik.rontolisp.compiler;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispTrue;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.PackageRegistry;
import am.ik.rontolisp.compiler.ArgumentShapes.Callee;
import am.ik.rontolisp.compiler.ArgumentShapes.Shape;
import am.ik.rontolisp.macro.AssignedVariables;
import am.ik.rontolisp.macro.LispMacroExpander;
import am.ik.rontolisp.macro.LispMacroExpander.StructDefinedNames;
import am.ik.rontolisp.macro.SpecialVarCollector;
import am.ik.rontolisp.macro.SymbolCensus;
import org.jspecify.annotations.Nullable;

/**
 * What the forms of a whole program say about their values: {@link ArgumentShapes#of}
 * read through the program's own functions and top-level variables.
 * {@code (clackup *app*)} over a {@code (defvar *app* (make-instance 'ningle:app))}, an
 * application spelled {@code (defparameter *app* (routes ...))} over a
 * {@code (defun routes (&rest handlers) (lambda (request) ...))}, and lack's
 * {@code (reduce #'funcall (remove-if #'null (list #'wrap ...)) :initial-value (to-app app)
 * :from-end t)} each state a value one or more calls out.
 *
 * <p>
 * A form is evaluated over shapes: the operators {@link #operator} lists, a call of a
 * function of the program (its body's last form, its parameters bound to the shapes of
 * the arguments), a call of a function value whose origin is known, a variable read by a
 * name the program assembles (lack finds the {@code *lack-middleware-session*} of a
 * {@code :session} so). Everything else is {@link Shape#UNKNOWN}, and so is what these
 * cannot decide, which prunes nothing.
 *
 * <h2>When a name says anything</h2>
 *
 * The readers delete branches on the answer, so a name counts only while nothing in the
 * program can make it mean something else:
 * <ul>
 * <li>a function: defined once, at the top level, by a {@code defun} whose body leaves
 * through its end alone (or by unqualified methods of a generic function, the join of
 * which answers), not written through {@code fdefinition}/{@code symbol-function}, and no
 * local function anywhere of its name, the readers' walks not being asked which is
 * meant;</li>
 * <li>a top-level variable: defined once at any depth, never assigned, never bound, and
 * out of reach of a write by its name ({@code set}, {@code progv}, {@code makunbound}, a
 * {@code symbol-value} place);</li>
 * <li>a parameter or a {@code let} variable: not assigned in its scope, and not special
 * -- a callee may assign a special, and a closure reads whatever binding is current when
 * it runs ({@link #bound});</li>
 * <li>what a list holds: only in the expression that makes it, a variable being all it
 * takes to store into one.</li>
 * </ul>
 */
final class ProgramShapes {

	/** Forms one question evaluates before it is given up. */
	private static final int MAX_STEPS = 2000;

	/** How deep one question's evaluation nests. */
	private static final int MAX_DEPTH = 100;

	/** How deep shapes nest in what a closure captured. */
	private static final int MAX_CAPTURE = 4;

	/** The binding heads whose second element is a {@code ((var init) ...)} list. */
	private static final Set<String> PAIR_BINDING_HEADS = Set.of(LispNames.LET, LispNames.LET_STAR, LispNames.DO,
			LispNames.DO_STAR, LispNames.PROG, LispNames.PROG_STAR);

	/** The definition heads that give a name a function. */
	private static final Set<String> FUNCTION_DEFINITION_HEADS = Set.of(LispNames.DEFUN, LispNames.ASYNC_DEFUN,
			LispNames.ASYNC_DEFUN_QUALIFIED, LispNames.DEFMACRO, LispNames.DEFMETHOD, LispNames.DEFGENERIC);

	private static final Set<String> VARIABLE_DEFINITION_HEADS = Set.of(LispNames.DEFVAR, LispNames.DEFPARAMETER,
			LispNames.DEFCONSTANT);

	/** The definitions whose slot options name functions they define. */
	private static final Set<String> CLASS_DEFINITION_HEADS = Set.of(LispNames.DEFCLASS, LispNames.DEFINE_CONDITION,
			LispNames.DEFSTRUCT);

	private static final Set<String> LOCAL_FUNCTION_HEADS = Set.of(LispNames.FLET, LispNames.LABELS,
			LispNames.MACROLET);

	/** The {@code cl} variables, special in every program. */
	private static final Set<String> STANDARD_VARIABLES = PackageRegistry.standardVariableNames();

	/** One body a call of a function may run; each is its own. */
	private static final class Body {

		private final @Nullable LispVal lambdaList;

		private final List<LispVal> forms;

		private final Set<String> shadowed;

		private Body(@Nullable LispVal lambdaList, List<LispVal> forms, Set<String> shadowed) {
			this.lambdaList = lambdaList;
			this.forms = forms;
			this.shadowed = shadowed;
		}

	}

	/** A call under evaluation or evaluated: of a body or a closure. */
	private record Question(Object called, List<Shape> arguments) {
	}

	/** The variables in scope of a form, over the program's own. */
	private record Scope(@Nullable Scope outer, Map<String, Shape> bound) {

		private @Nullable Shape find(String name) {
			for (Scope scope = this; scope != null; scope = scope.outer) {
				Shape shape = scope.bound.get(name);
				if (shape != null) {
					return shape;
				}
			}
			return null;
		}

	}

	private final boolean restarts;

	/** The names whose bindings are dynamic. */
	private final Set<String> specials = new HashSet<>();

	/** The name of a function to the bodies a call of it runs one of. */
	private final Map<String, List<Body>> functions = new HashMap<>();

	/** Every name the program gives a function, at any depth, local ones included. */
	private final Set<String> defined = new HashSet<>();

	private final Map<String, Shape> globals = new HashMap<>();

	/** The variables of {@link #globals} not evaluated yet. */
	private final Map<String, LispVal> initializers = new HashMap<>();

	private final Map<Question, Shape> answers = new HashMap<>();

	private final Set<Question> asked = new HashSet<>();

	private final Map<LispCons, Set<String>> shadowed = new IdentityHashMap<>();

	private final Map<LispCons, Set<String>> mentioned = new IdentityHashMap<>();

	/** Every name a variable has a value by, known or not, in one order at every run. */
	private final Set<String> variables = new TreeSet<>(STANDARD_VARIABLES);

	/** {@link Names#writesByName}. */
	private boolean writesByName;

	private NameTemplates templates = NameTemplates.of(List.of());

	private int steps;

	private int depth;

	private ProgramShapes(boolean restarts) {
		this.restarts = restarts;
	}

	/**
	 * Reads a program.
	 * @param program the resolved, flattened top-level forms
	 * @return its shapes
	 */
	static ProgramShapes of(List<LispVal> program) {
		return of(program, LispMacroExpander.usesRestartSystem(program));
	}

	/**
	 * {@link #of(List)} of a program whose use of the restart system is known.
	 */
	static ProgramShapes of(List<LispVal> program, boolean restarts) {
		ProgramShapes shapes = new ProgramShapes(restarts);
		shapes.read(program);
		return shapes;
	}

	/**
	 * The shapes of the program's top-level variables, for the names that have one.
	 */
	Map<String, Shape> globals() {
		return this.globals;
	}

	/**
	 * The shape of a form's value.
	 * @param form the form
	 * @param env the shapes of the variables in scope; one it does not name is a
	 * top-level variable, or nothing is known about it
	 * @return the shape
	 */
	Shape of(LispVal form, Map<String, Shape> env) {
		this.steps = 0;
		this.depth = 0;
		return this.value(form, new Scope(null, env));
	}

	/**
	 * The names of a body whose bindings say nothing
	 * ({@link ArgumentShapes#shadowedNames}).
	 * @param lambdaList the lambda list, whose defaults are forms of the body too, or
	 * null
	 * @param forms the forms
	 * @return the names
	 */
	Set<String> shadowedNames(@Nullable LispVal lambdaList, List<LispVal> forms) {
		Set<String> names = ArgumentShapes.shadowedNames(forms, this.restarts);
		if (lambdaList != null) {
			names.addAll(ArgumentShapes.shadowedNames(List.of(lambdaList), this.restarts));
		}
		return names;
	}

	/**
	 * What a binding of a variable to a value of a shape says of the variable: nothing
	 * for a special, which a callee can assign and a closure does not capture, and
	 * nothing of what a list holds.
	 * @param name the variable
	 * @param shape the shape of the value
	 * @param shadowed the {@link #shadowedNames} of the scope
	 * @return the variable's shape
	 */
	Shape bound(String name, Shape shape, Set<String> shadowed) {
		return shadowed.contains(name) || this.isSpecial(name) ? Shape.UNKNOWN : shape.withoutElements();
	}

	/**
	 * {@link ArgumentShapes#bind} with the parameters {@link #bound} says nothing of.
	 */
	Map<String, Shape> bind(@Nullable LispVal lambdaList, List<Shape> arguments, Set<String> shadowed) {
		Map<String, Shape> bound = ArgumentShapes.bind(lambdaList, arguments);
		bound.replaceAll((name, shape) -> this.bound(name, shape, shadowed));
		return bound;
	}

	private boolean isSpecial(String name) {
		return this.specials.contains(name) || STANDARD_VARIABLES.contains(name);
	}

	// ---------------------------------------------------------------------------
	// Reading the program
	// ---------------------------------------------------------------------------

	private void read(List<LispVal> program) {
		for (LispVal form : program) {
			SpecialVarCollector.collectDeclared(form, this.specials);
		}
		Names names = new Names(this.restarts);
		program.forEach(names::scan);
		names.addStructureFunctions();
		this.defined.addAll(names.functions.keySet());
		this.defined.addAll(names.localFunctions);
		this.readFunctions(program, names);
		this.readGlobals(program, names);
	}

	private void readFunctions(List<LispVal> program, Names names) {
		Map<String, Integer> read = new HashMap<>();
		for (LispVal form : program) {
			if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head) || !cons.isProperList()
					|| !(cons.cdr() instanceof LispCons rest) || !(rest.car() instanceof LispSymbol name)) {
				continue;
			}
			List<LispVal> parts = cons.toList();
			switch (head.name()) {
				case LispNames.DEFUN -> this.readBody(name.name(), parts, 2, read);
				case LispNames.DEFMETHOD -> this.readMethod(name.name(), parts, 2, read);
				case LispNames.DEFGENERIC -> this.readGeneric(name.name(), parts, read);
				default -> {
				}
			}
		}
		SymbolCensus census = SymbolCensus.of(program);
		this.templates = NameTemplates.of(program);
		// Another definition of the name, nested or of a kind no body here answers for.
		this.functions.keySet()
			.removeIf(name -> !Objects.equals(names.functions.get(name), read.get(name))
					|| PackageRegistry.isClSymbol(name));
		this.functions.keySet().removeAll(names.localFunctions);
		this.functions.keySet().removeAll(names.slotFunctions);
		this.functions.keySet().removeAll(RedefinedDefuns.names(census));
		if (RedefinedDefuns.writesComputedNames(program)) {
			this.functions.keySet().removeAll(this.spelled(program, this.functions.keySet()));
		}
		if (census.holdsMember(NO_APPLICABLE_METHOD, LispNames.ADD_METHOD, LispNames.REMOVE_METHOD)) {
			this.functions.keySet().removeAll(names.generics);
		}
	}

	private static final String NO_APPLICABLE_METHOD = "NO-APPLICABLE-METHOD";

	/** The names a value of the program spells, or a name it assembles can be. */
	private Set<String> spelled(List<LispVal> program, Set<String> names) {
		Set<String> spelled = new HashSet<>(NestedDefunNamespace.spelledAsValues(program, names));
		for (LispVal form : SymbolCensus.of(program).formsHolding(0, LispNames.INTERN, LispNames.FIND_SYMBOL)) {
			LispTrees.anyCons(form, call -> {
				Pattern assembled = NameTemplates.isNameForgingCall(call) ? this.templates.of(call) : null;
				if (assembled != null) {
					names.stream()
						.filter(name -> assembled.matcher(LispSymbol.memberName(name)).matches())
						.forEach(spelled::add);
				}
				return false;
			});
		}
		return spelled;
	}

	/**
	 * Reads one body of a function, counted among the definitions of the name that say
	 * what a call answers; one that leaves early is not.
	 */
	private void readBody(String name, List<LispVal> parts, int lambdaList, Map<String, Integer> read) {
		List<LispVal> forms = parts.size() > lambdaList ? parts.subList(lambdaList + 1, parts.size()) : List.of();
		if (forms.isEmpty() || returnsEarly(forms, name)) {
			return;
		}
		this.functions.computeIfAbsent(name, k -> new ArrayList<>())
			.add(new Body(parts.get(lambdaList), forms, this.shadowedNames(parts.get(lambdaList), forms)));
		read.merge(name, 1, Integer::sum);
	}

	/** {@code ([defmethod] name (specialized-ll) body...)}: a qualifier says nothing. */
	private void readMethod(String name, List<LispVal> parts, int lambdaList, Map<String, Integer> read) {
		if (parts.size() > lambdaList && !(parts.get(lambdaList) instanceof LispSymbol)) {
			this.readBody(name, parts, lambdaList, read);
		}
	}

	/** A {@code defgeneric} and its {@code :method} clauses, each a definition. */
	private void readGeneric(String name, List<LispVal> parts, Map<String, Integer> read) {
		boolean standard = true;
		for (LispVal option : parts.subList(Math.min(3, parts.size()), parts.size())) {
			if (!(option instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)
					|| !cons.isProperList()) {
				standard = false;
			}
			else if (":METHOD".equals(head.name())) {
				this.readMethod(name, cons.toList(), 1, read);
			}
			else {
				standard &= ":DOCUMENTATION".equals(head.name());
			}
		}
		if (standard) {
			read.merge(name, 1, Integer::sum);
		}
	}

	/** Whether a body exits through {@code (return-from name ...)}. */
	private static boolean returnsEarly(List<LispVal> forms, String name) {
		for (LispVal form : forms) {
			if (returnsFrom(form, name)) {
				return true;
			}
		}
		return false;
	}

	private static boolean returnsFrom(LispVal form, String name) {
		LispVal node = form;
		while (node instanceof LispCons cons) {
			if (cons.car() instanceof LispSymbol head && LispNames.RETURN_FROM.equals(head.name())
					&& cons.cdr() instanceof LispCons target && target.car() instanceof LispSymbol block
					&& name.equals(block.name())) {
				return true;
			}
			if (returnsFrom(cons.car(), name)) {
				return true;
			}
			node = cons.cdr();
		}
		return false;
	}

	private void readGlobals(List<LispVal> program, Names names) {
		Map<String, LispVal> initializers = new HashMap<>();
		for (LispVal form : program) {
			if (form instanceof LispCons cons && cons.car() instanceof LispSymbol head
					&& VARIABLE_DEFINITION_HEADS.contains(head.name()) && cons.cdr() instanceof LispCons rest
					&& rest.car() instanceof LispSymbol name && rest.cdr() instanceof LispCons init) {
				initializers.put(name.name(), init.car());
			}
		}
		initializers.keySet()
			.removeIf(name -> names.variables.getOrDefault(name, 0) != 1 || names.assigned.contains(name)
					|| names.bound.contains(name) || PackageRegistry.isClSymbol(name));
		this.writesByName = names.writesByName;
		if (this.writesByName) {
			initializers.keySet().removeAll(this.spelled(program, initializers.keySet()));
		}
		this.variables.addAll(this.specials);
		this.variables.addAll(names.variables.keySet());
		this.variables.addAll(names.assigned);
		this.initializers.putAll(initializers);
		initializers.keySet().forEach(this::global);
		this.globals.values().removeIf(shape -> shape == Shape.UNKNOWN);
	}

	/** The shape of a top-level variable. */
	private Shape global(String name) {
		LispVal initializer = this.depth < MAX_DEPTH ? this.initializers.remove(name) : null;
		if (initializer != null) {
			int steps = this.steps;
			this.steps = 0;
			this.depth++;
			this.globals.put(name, this.value(initializer, new Scope(null, Map.of())).withoutElements());
			this.depth--;
			this.steps = steps;
		}
		return this.globals.getOrDefault(name, Shape.UNKNOWN);
	}

	/** Every name a program defines, assigns or binds, whatever the depth. */
	private static final class Names {

		private final boolean restarts;

		/** How many definitions give the name a function. */
		private final Map<String, Integer> functions = new HashMap<>();

		private final Set<String> generics = new HashSet<>();

		private final Set<String> localFunctions = new HashSet<>();

		/** What the slot options of a class mention, and what a structure defines. */
		private final Set<String> slotFunctions = new HashSet<>();

		private final Map<String, StructDefinedNames> structures = new HashMap<>();

		/** How many definitions give the variable a value. */
		private final Map<String, Integer> variables = new HashMap<>();

		private final Set<String> assigned = new HashSet<>();

		private final Set<String> bound = new HashSet<>();

		/** Whether a form may write a variable by a name it computes. */
		private boolean writesByName;

		private Names(boolean restarts) {
			this.restarts = restarts;
		}

		private void scan(LispVal form) {
			ArgumentShapes.collectUnmodelledBindings(form, this.bound);
			this.scanForm(form);
		}

		private void scanForm(LispVal form) {
			if (!(form instanceof LispCons cons)) {
				return;
			}
			if (cons.car() instanceof LispSymbol head && cons.cdr() instanceof LispCons rest) {
				String op = head.name();
				this.writesByName |= writesByName(op, rest);
				if (LispNames.isQuote(op)) {
					return;
				}
				if (VARIABLE_DEFINITION_HEADS.contains(op)) {
					if (rest.car() instanceof LispSymbol name) {
						this.variables.merge(name.name(), 1, Integer::sum);
					}
				}
				else if (AssignedVariables.writes(op, this.restarts) && cons.isProperList()) {
					for (LispVal place : AssignedVariables.places(op, cons.toList())) {
						AssignedVariables.collectPlace(place, this.assigned);
						this.writesByName |= mentions(place, LispNames.SYMBOL_VALUE);
					}
				}
				else if (FUNCTION_DEFINITION_HEADS.contains(op)) {
					this.definition(op, rest);
				}
				else if (CLASS_DEFINITION_HEADS.contains(op)) {
					ArgumentShapes.collectSymbols(rest, this.slotFunctions);
					StructDefinedNames structure = LispMacroExpander.defstructDefinedNames(cons);
					if (structure != null) {
						this.structures.put(structure.structName(), structure);
					}
				}
				else {
					this.binding(op, rest);
				}
			}
			this.scanForm(cons.car());
			LispVal rest = cons.cdr();
			while (rest instanceof LispCons cell) {
				this.scanForm(cell.car());
				rest = cell.cdr();
			}
		}

		/**
		 * Whether a form writes a variable by a name it is given, or designates a
		 * function that does. {@code (set x)} is a binding of a variable called so.
		 */
		private static boolean writesByName(String op, LispCons rest) {
			return switch (op) {
				case LispNames.PROGV, LispNames.MAKUNBOUND -> true;
				case LispNames.SET -> rest.cdr() instanceof LispCons;
				case LispNames.FUNCTION ->
					!(rest.car() instanceof LispCons lambda && isLambda(lambda)) && designatesWriter(rest);
				default -> LispNames.isQuote(op) && designatesWriter(rest);
			};
		}

		private static boolean designatesWriter(LispVal datum) {
			return mentions(datum, LispNames.SET) || mentions(datum, LispNames.MAKUNBOUND)
					|| mentions(datum, LispNames.SYMBOL_VALUE) && mentions(datum, LispNames.SETF);
		}

		private static boolean mentions(LispVal form, String name) {
			LispVal node = form;
			while (node instanceof LispCons cons) {
				if (mentions(cons.car(), name)) {
					return true;
				}
				node = cons.cdr();
			}
			return node instanceof LispSymbol symbol && name.equals(symbol.name());
		}

		/** Adds the functions the structures define, once every form is scanned. */
		private void addStructureFunctions() {
			for (StructDefinedNames structure : this.structures.values()) {
				this.slotFunctions.addAll(structure.definedNames());
				Set<StructDefinedNames> line = new HashSet<>();
				for (StructDefinedNames from = structure; from != null && line.add(
						from); from = from.includeParent() == null ? null : this.structures.get(from.includeParent())) {
					from.ownSlotBases().forEach(slot -> this.slotFunctions.addAll(structure.accessorSpellings(slot)));
				}
			}
		}

		private void definition(String op, LispCons rest) {
			if (rest.car() instanceof LispSymbol name) {
				this.functions.merge(name.name(), 1, Integer::sum);
				if (LispNames.DEFGENERIC.equals(op) || LispNames.DEFMETHOD.equals(op)) {
					this.generics.add(name.name());
				}
				if (LispNames.DEFGENERIC.equals(op)) {
					for (LispVal options = rest.cdr(); options instanceof LispCons cell; options = cell.cdr()) {
						if (cell.car() instanceof LispCons option && option.car() instanceof LispSymbol head
								&& ":METHOD".equals(head.name())) {
							this.functions.merge(name.name(), 1, Integer::sum);
							this.lambdaList(option.cdr());
						}
					}
				}
			}
			this.lambdaList(rest.cdr());
		}

		/** {@code (qualifier* (ll) ...)}. */
		private void lambdaList(LispVal tail) {
			LispVal cursor = tail;
			while (cursor instanceof LispCons cell && cell.car() instanceof LispSymbol) {
				cursor = cell.cdr();
			}
			if (cursor instanceof LispCons cell) {
				ArgumentShapes.collectSymbols(cell.car(), this.bound);
			}
		}

		private void binding(String op, LispCons rest) {
			if (PAIR_BINDING_HEADS.contains(op)) {
				for (LispVal pairs = rest.car(); pairs instanceof LispCons cell; pairs = cell.cdr()) {
					ArgumentShapes.collectSymbols(cell.car() instanceof LispCons pair ? pair.car() : cell.car(),
							this.bound);
				}
			}
			else if (LispNames.LAMBDA.equals(op) || LispNames.ASYNC_LAMBDA.equals(op)
					|| LispNames.ASYNC_LAMBDA_QUALIFIED.equals(op)) {
				ArgumentShapes.collectSymbols(rest.car(), this.bound);
			}
			else if (LOCAL_FUNCTION_HEADS.contains(op)) {
				for (LispVal locals = rest.car(); locals instanceof LispCons cell; locals = cell.cdr()) {
					if (cell.car() instanceof LispCons local && local.car() instanceof LispSymbol name) {
						this.localFunctions.add(name.name());
						if (local.cdr() instanceof LispCons afterName) {
							ArgumentShapes.collectSymbols(afterName.car(), this.bound);
						}
					}
				}
			}
		}

	}

	// ---------------------------------------------------------------------------
	// Evaluating a form
	// ---------------------------------------------------------------------------

	private Shape value(LispVal form, Scope scope) {
		if (form instanceof LispSymbol symbol) {
			if (symbol.isKeyword()) {
				return Shape.KEYWORD;
			}
			Shape shape = scope.find(symbol.name());
			return shape != null ? shape : this.global(symbol.name());
		}
		if (!(form instanceof LispCons cons)) {
			return ArgumentShapes.of(form, Map.of());
		}
		if (++this.steps > MAX_STEPS || this.depth >= MAX_DEPTH || !cons.isProperList()) {
			return Shape.UNKNOWN;
		}
		this.depth++;
		try {
			if (cons.car() instanceof LispSymbol head) {
				return this.operator(head.name(), cons, cons.toList(), scope);
			}
			if (cons.car() instanceof LispCons lambda && isLambda(lambda)) {
				return this.call(this.closure(lambda, scope), this.values(cons.toList(), 1, scope));
			}
			return Shape.UNKNOWN;
		}
		finally {
			this.depth--;
		}
	}

	private static boolean isLambda(LispCons form) {
		return form.car() instanceof LispSymbol head && LispNames.LAMBDA.equals(head.name());
	}

	private List<Shape> values(List<LispVal> parts, int from, Scope scope) {
		List<Shape> values = new ArrayList<>();
		for (int i = from; i < parts.size(); i++) {
			values.add(this.value(parts.get(i), scope));
		}
		return values;
	}

	private Shape operator(String op, LispCons form, List<LispVal> parts, Scope scope) {
		int size = parts.size();
		switch (op) {
			case LispNames.LAMBDA:
				return this.closure(form, scope);
			case LispNames.FUNCTION:
				return this.function(parts, scope);
			case LispNames.QUOTE:
				return size > 1 && parts.get(1) instanceof LispSymbol symbol && !symbol.isKeyword()
						? Shape.SYMBOL.calling(Set.of(new Callee.Named(symbol.name())))
						: ArgumentShapes.of(form, Map.of());
			case LispNames.PROGN, LispNames.LOCALLY:
				return this.last(parts, 1, scope);
			case LispNames.PROG1, LispNames.MULTIPLE_VALUE_PROG1, LispNames.UNWIND_PROTECT:
				return size > 1 ? this.value(parts.get(1), scope) : Shape.UNKNOWN;
			case LispNames.THE:
				return size == 3 ? this.value(parts.get(2), scope) : Shape.UNKNOWN;
			case LispNames.DECLARE:
				return Shape.NULL;
			case LispNames.LET, LispNames.LET_STAR:
				return size > 1 ? this.let(form, parts, scope) : Shape.UNKNOWN;
			case LispNames.FLET, LispNames.LABELS:
				return this.last(parts, 2, scope);
			case LispNames.MULTIPLE_VALUE_BIND, LispNames.DESTRUCTURING_BIND, LispNames.WITH_SLOTS,
					LispNames.WITH_ACCESSORS:
				return size > 2 ? this.last(parts, 3, this.opaque(parts.get(1), scope)) : Shape.UNKNOWN;
			case LispNames.IF:
				return size < 3 ? Shape.UNKNOWN
						: this.branches(this.value(parts.get(1), scope),
								() -> this.asked(parts.get(1), parts.get(2), this.value(parts.get(2), scope)),
								() -> size > 3 ? this.value(parts.get(3), scope) : Shape.NULL);
			case LispNames.WHEN:
				return size < 2 ? Shape.UNKNOWN : this.branches(this.value(parts.get(1), scope),
						() -> this.last(parts, 2, scope), () -> Shape.NULL);
			case LispNames.UNLESS:
				return size < 2 ? Shape.UNKNOWN : this.branches(this.value(parts.get(1), scope), () -> Shape.NULL,
						() -> this.last(parts, 2, scope));
			case LispNames.AND, LispNames.OR:
				return this.junction(LispNames.AND.equals(op), parts, scope);
			case LispNames.COND:
				return this.cond(parts, scope);
			case LispNames.TYPECASE, LispNames.ETYPECASE:
				return size < 2 ? Shape.UNKNOWN : this.typecase(LispNames.TYPECASE.equals(op), parts, scope);
			default:
				return this.defined.contains(op) ? this.call(op, this.values(parts, 1, scope))
						: this.standard(op, form, parts, scope);
		}
	}

	/** A call of a function of {@code cl}, by the form of its arguments. */
	private Shape standard(String op, LispCons form, List<LispVal> parts, Scope scope) {
		switch (op) {
			case LispNames.SUBSEQ, LispNames.COPY_SEQ:
				return parts.size() > 1 ? ArgumentShapes.ofSubsequence(this.value(parts.get(1), scope)) : Shape.UNKNOWN;
			case LispNames.REMOVE_IF:
				return parts.size() == 3 ? this.removeIf(parts, scope) : Shape.UNKNOWN;
			case LispNames.REDUCE:
				return this.reduce(parts, scope);
			case LispNames.FUNCALL, LispNames.LIST, LispNames.IDENTITY:
				return this.applied(op, this.values(parts, 1, scope));
			case LispNames.INTERN, LispNames.FIND_SYMBOL:
				Pattern names = this.templates.of(form);
				return names == null ? Shape.UNKNOWN
						: Shape.ANY_SYMBOL.calling(Set.of(new Callee.Spelled(names.pattern())));
			case LispNames.SYMBOL_VALUE:
				return parts.size() == 2 ? this.symbolValue(this.value(parts.get(1), scope)) : Shape.UNKNOWN;
			case LispNames.ERROR:
				return Shape.NONE;
			default:
				return ArgumentShapes.of(form, Map.of());
		}
	}

	/** What the variable a symbol names holds, {@code nil} and its kin themselves. */
	private Shape symbolValue(Shape symbol) {
		Set<Callee> names = symbol.symbols();
		if (names == null) {
			return Shape.UNKNOWN;
		}
		Shape value = symbol.without(Shape.SYMBOL).kindsOnly();
		for (Callee name : names) {
			value = ArgumentShapes.join(value, switch (name) {
				case Callee.Named named -> this.global(named.name());
				case Callee.Spelled spelled -> this.spelledValue(Pattern.compile(spelled.names(), Pattern.DOTALL));
				case Callee.Closure closure -> Shape.NONE;
			});
		}
		return value;
	}

	/** What some variable of an assembled name holds. */
	private Shape spelledValue(Pattern names) {
		if (this.writesByName) {
			return Shape.UNKNOWN;
		}
		Shape value = Shape.NONE;
		for (String variable : this.variables) {
			if (names.matcher(LispSymbol.memberName(variable)).matches()) {
				value = ArgumentShapes.join(value, this.global(variable));
			}
		}
		return value;
	}

	/** A call of a function of {@code cl}, by the shapes of its arguments. */
	private Shape applied(String op, List<Shape> arguments) {
		switch (op) {
			case LispNames.FUNCALL:
				return arguments.isEmpty() ? Shape.UNKNOWN
						: this.call(arguments.get(0), arguments.subList(1, arguments.size()));
			case LispNames.LIST:
				return list(arguments);
			case LispNames.IDENTITY:
				return arguments.size() == 1 ? arguments.get(0) : Shape.UNKNOWN;
			default:
				return Shape.UNKNOWN;
		}
	}

	private static Shape list(Collection<Shape> elements) {
		return elements.isEmpty() ? Shape.NULL
				: Shape.CONS.holding(elements.stream().reduce(Shape.NONE, ArgumentShapes::join));
	}

	private Shape last(List<LispVal> parts, int from, Scope scope) {
		return parts.size() > from ? this.value(parts.get(parts.size() - 1), scope) : Shape.NULL;
	}

	private interface Branch {

		Shape value();

	}

	private Shape branches(Shape test, Branch then, Branch otherwise) {
		if (!test.mayBe(Shape.NULL)) {
			return then.value();
		}
		return test.equals(Shape.NULL) ? otherwise.value() : ArgumentShapes.join(then.value(), otherwise.value());
	}

	/**
	 * The value an {@code if} selects: a function where the last thing its test asked is
	 * {@code functionp} of the very variable it reads.
	 */
	private Shape asked(LispVal test, LispVal form, Shape value) {
		if (!(test instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head) || !cons.isProperList()) {
			return value;
		}
		List<LispVal> parts = cons.toList();
		LispVal last = parts.get(parts.size() - 1);
		return switch (head.name()) {
			case LispNames.AND -> this.asked(last, form, value);
			case LispNames.FUNCTIONP -> parts.size() == 2 && last.equals(form) && isRead(form)
					? ArgumentShapes.only(value, FUNCTION_TYPE) : value;
			default -> value;
		};
	}

	private static final LispSymbol FUNCTION_TYPE = new LispSymbol(LispNames.FUNCTION);

	/** Whether a form reads a variable, by name or not. */
	private static boolean isRead(LispVal form) {
		return form instanceof LispSymbol || form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.SYMBOL_VALUE.equals(head.name()) && cons.cdr() instanceof LispCons name
				&& name.car() instanceof LispSymbol;
	}

	private Shape junction(boolean and, List<LispVal> parts, Scope scope) {
		if (parts.size() == 1) {
			return and ? Shape.TRUE : Shape.NULL;
		}
		Shape value = Shape.NONE;
		for (int i = 1; i < parts.size() - 1; i++) {
			Shape part = this.value(parts.get(i), scope);
			if (and ? part.equals(Shape.NULL) : !part.mayBe(Shape.NULL)) {
				return ArgumentShapes.join(value, part);
			}
			if (!and && part == Shape.UNKNOWN) {
				return Shape.UNKNOWN;
			}
			if (part.mayBe(Shape.NULL)) {
				value = ArgumentShapes.join(value, and ? Shape.NULL : part.without(Shape.NULL));
			}
		}
		return ArgumentShapes.join(value, this.value(parts.get(parts.size() - 1), scope));
	}

	private Shape cond(List<LispVal> parts, Scope scope) {
		Shape value = Shape.NONE;
		for (int i = 1; i < parts.size(); i++) {
			if (!(parts.get(i) instanceof LispCons clause) || !clause.isProperList()) {
				return Shape.UNKNOWN;
			}
			Shape test = this.value(clause.car(), scope);
			if (test.equals(Shape.NULL)) {
				continue;
			}
			List<LispVal> forms = clause.toList();
			value = ArgumentShapes.join(value,
					forms.size() > 1 ? this.last(forms, 1, scope) : test.without(Shape.NULL));
			if (!test.mayBe(Shape.NULL)) {
				return value;
			}
		}
		return ArgumentShapes.join(value, Shape.NULL);
	}

	/**
	 * The clauses the key can select, a variable read in one being what the clauses
	 * before it left of the key.
	 */
	private Shape typecase(boolean fallsThrough, List<LispVal> parts, Scope scope) {
		Shape key = this.value(parts.get(1), scope);
		Shape value = Shape.NONE;
		for (int i = 2; i < parts.size() && !key.equals(Shape.NONE); i++) {
			if (!(parts.get(i) instanceof LispCons clause) || !clause.isProperList()) {
				return Shape.UNKNOWN;
			}
			Shape selected = ArgumentShapes.only(key, clause.car());
			if (selected != Shape.UNKNOWN && selected.kindsOnly().equals(Shape.NONE)) {
				continue;
			}
			Scope inner = parts.get(1) instanceof LispSymbol variable && scope.find(variable.name()) != null
					? new Scope(scope, Map.of(variable.name(), selected)) : scope;
			value = ArgumentShapes.join(value, this.last(clause.toList(), 1, inner));
			key = ArgumentShapes.except(key, clause.car());
			if (isOtherwise(clause.car())) {
				return value;
			}
		}
		return fallsThrough && !key.kindsOnly().equals(Shape.NONE) ? ArgumentShapes.join(value, Shape.NULL) : value;
	}

	private static boolean isOtherwise(LispVal typeSpec) {
		return typeSpec instanceof LispTrue
				|| typeSpec instanceof LispSymbol symbol && LispNames.OTHERWISE.equals(symbol.standardTypeName());
	}

	private Shape let(LispCons form, List<LispVal> parts, Scope scope) {
		boolean sequential = parts.get(0) instanceof LispSymbol head && LispNames.LET_STAR.equals(head.name());
		Set<String> shadowed = this.shadowedNames(form);
		Map<String, Shape> bound = new HashMap<>();
		Scope inner = new Scope(scope, bound);
		for (LispVal pairs = parts.get(1); pairs instanceof LispCons cell; pairs = cell.cdr()) {
			LispVal variable = cell.car() instanceof LispCons pair ? pair.car() : cell.car();
			if (!(variable instanceof LispSymbol symbol)) {
				return Shape.UNKNOWN;
			}
			Shape value = cell.car() instanceof LispCons pair && pair.cdr() instanceof LispCons init
					? this.value(init.car(), sequential ? inner : scope) : Shape.NULL;
			bound.put(symbol.name(), this.bound(symbol.name(), value, shadowed));
		}
		return this.last(parts, 2, inner);
	}

	/** {@link #shadowedNames(LispVal, List)} of a {@code let} or a lambda, kept. */
	private Set<String> shadowedNames(LispCons form) {
		return this.shadowed.computeIfAbsent(form, k -> this.shadowedNames(null, List.of(k)));
	}

	/** A scope where the variables a form names say nothing. */
	private Scope opaque(LispVal names, Scope scope) {
		Set<String> symbols = new HashSet<>();
		ArgumentShapes.collectSymbols(names, symbols);
		Map<String, Shape> bound = new HashMap<>();
		symbols.forEach(name -> bound.put(name, Shape.UNKNOWN));
		return new Scope(scope, bound);
	}

	private Shape removeIf(List<LispVal> parts, Scope scope) {
		Shape list = this.value(parts.get(2), scope);
		Shape elements = list.elements();
		if (elements == Shape.UNKNOWN) {
			// A list, or a sequence of another kind: what is left of it may be empty.
			return Shape.UNKNOWN;
		}
		Set<Callee> test = this.value(parts.get(1), scope).callees();
		if (test != null && test.stream().allMatch(ProgramShapes::isNull) && !this.defined.contains(LispNames.NULL)) {
			elements = elements.without(Shape.NULL);
		}
		return ArgumentShapes.join(Shape.NULL, Shape.CONS.holding(elements));
	}

	private static boolean isNull(Callee callee) {
		return callee instanceof Callee.Named named && LispNames.NULL.equals(named.name());
	}

	/**
	 * {@code (reduce function sequence &key key from-end start end initial-value)}: the
	 * initial value or an element, and what the function makes of it and an element, as
	 * often as that says something new. The initial value counts whether or not the
	 * sequence can be empty.
	 */
	private Shape reduce(List<LispVal> parts, Scope scope) {
		if (parts.size() < 3 || parts.size() % 2 == 0) {
			return Shape.UNKNOWN;
		}
		Shape function = this.value(parts.get(1), scope);
		Shape sequence = this.value(parts.get(2), scope);
		Shape elements = sequence.elements();
		boolean empty = sequence.mayBe(Shape.NULL);
		Shape fromEnd = Shape.NULL;
		Shape initial = null;
		// The leftmost of a keyword given twice counts.
		for (int i = parts.size() - 2; i > 2; i -= 2) {
			Shape argument = this.value(parts.get(i + 1), scope);
			switch (parts.get(i) instanceof LispSymbol keyword ? keyword.name() : "") {
				case ":FROM-END" -> fromEnd = argument;
				case ":INITIAL-VALUE" -> initial = argument;
				case ":START", ":END" -> empty = true;
				default -> {
					return Shape.UNKNOWN;
				}
			}
		}
		if (elements == Shape.UNKNOWN || fromEnd.mayBe(Shape.NULL) && !fromEnd.equals(Shape.NULL)
				|| initial == null && empty) {
			return Shape.UNKNOWN;
		}
		boolean fromStart = fromEnd.equals(Shape.NULL);
		// The kinds alone, of which there is an end: what an accumulated closure closes
		// over is the value before it.
		Shape value = (initial == null ? elements : initial).kindsOnly();
		while (true) {
			Shape made = this.call(function, fromStart ? List.of(value, elements) : List.of(elements, value));
			Shape joined = ArgumentShapes.join(value, made).kindsOnly();
			if (joined.equals(value)) {
				return value;
			}
			value = joined;
		}
	}

	// ---------------------------------------------------------------------------
	// Functions and calls of them
	// ---------------------------------------------------------------------------

	private Shape function(List<LispVal> parts, Scope scope) {
		if (parts.size() == 2 && parts.get(1) instanceof LispSymbol name) {
			return Shape.FUNCTION.calling(Set.of(new Callee.Named(name.name())));
		}
		return parts.size() == 2 && parts.get(1) instanceof LispCons lambda && isLambda(lambda)
				? this.closure(lambda, scope) : Shape.FUNCTION;
	}

	/** A lambda and the shapes of what it closes over. */
	private Shape closure(LispCons lambda, Scope scope) {
		Map<String, Shape> captured = new HashMap<>();
		for (String name : this.mentioned.computeIfAbsent(lambda, ProgramShapes::symbols)) {
			Shape shape = scope.find(name);
			if (shape != null && shape != Shape.UNKNOWN && !this.globals.containsKey(name)) {
				captured.put(name, captureDepth(shape) < MAX_CAPTURE ? shape : shape.kindsOnly());
			}
		}
		return Shape.FUNCTION.calling(Set.of(new Callee.Closure(lambda, Map.copyOf(captured))));
	}

	private static Set<String> symbols(LispVal form) {
		Set<String> symbols = new HashSet<>();
		ArgumentShapes.collectSymbols(form, symbols);
		return symbols;
	}

	private static int captureDepth(Shape shape) {
		int depth = 0;
		Set<Callee> callees = shape.callees();
		if (callees != null) {
			for (Callee callee : callees) {
				if (callee instanceof Callee.Closure closure) {
					for (Shape captured : closure.captured().values()) {
						depth = Math.max(depth, 1 + captureDepth(captured));
					}
				}
			}
		}
		return depth;
	}

	/** What a call of a function value answers. */
	private Shape call(Shape function, List<Shape> arguments) {
		if (function.equals(Shape.NONE)) {
			return Shape.NONE;
		}
		Set<Callee> callees = function.callees();
		if (callees == null) {
			return Shape.UNKNOWN;
		}
		Shape value = Shape.NONE;
		for (Callee callee : callees) {
			value = ArgumentShapes.join(value, switch (callee) {
				case Callee.Named named -> this.defined.contains(named.name()) ? this.call(named.name(), arguments)
						: this.applied(named.name(), arguments);
				case Callee.Spelled spelled -> Shape.UNKNOWN;
				case Callee.Closure closure -> this.call(closure, arguments);
			});
		}
		return value;
	}

	private Shape call(Callee.Closure closure, List<Shape> arguments) {
		LispCons lambda = closure.lambda();
		if (!lambda.isProperList() || !(lambda.cdr() instanceof LispCons rest)) {
			return Shape.UNKNOWN;
		}
		List<LispVal> parts = lambda.toList();
		return this.answer(new Question(closure, arguments), new Scope(null, closure.captured()),
				new Body(rest.car(), parts.subList(2, parts.size()), this.shadowedNames(lambda)));
	}

	/** What a call of a function of the program answers. */
	private Shape call(String name, List<Shape> arguments) {
		List<Body> bodies = this.functions.get(name);
		if (bodies == null) {
			return Shape.UNKNOWN;
		}
		Shape value = Shape.NONE;
		for (Body body : bodies) {
			value = ArgumentShapes.join(value,
					this.answer(new Question(body, arguments), new Scope(null, Map.of()), body));
		}
		return value;
	}

	private Shape answer(Question question, Scope scope, Body body) {
		Shape answered = this.answers.get(question);
		if (answered != null) {
			return answered;
		}
		if (body.forms.isEmpty()) {
			return Shape.NULL;
		}
		if (!this.asked.add(question)) {
			// A recursion: its own answer.
			return Shape.UNKNOWN;
		}
		try {
			Map<String, Shape> bound = this.bind(body.lambdaList, question.arguments(), body.shadowed);
			Shape value = this.value(body.forms.get(body.forms.size() - 1), new Scope(scope, bound));
			if (this.steps <= MAX_STEPS) {
				this.answers.put(question, value);
			}
			return value;
		}
		finally {
			this.asked.remove(question);
		}
	}

}
