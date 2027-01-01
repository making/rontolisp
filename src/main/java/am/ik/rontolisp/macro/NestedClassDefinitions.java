package am.ik.rontolisp.macro;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispTrees;
import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.SourceProvenance;
import org.jspecify.annotations.Nullable;

/**
 * A {@code defclass} or {@code define-condition} below the top level on the compile paths
 * ({@code .kb/clos.md}, "A class defined below the top level"): snooze's
 * {@code (unless (find-class 'text nil) ... (defclass text ...))}, contextl's definitions
 * in a {@code loop}. The class's name, superclasses and slots are literal, so it is
 * registered like a top-level class: the form is HOISTED to top level, right ahead of the
 * form it stood in, where every scan for definers and the definition walk see it. What
 * the definition does as it runs stays where it stood, behind a marker the walk replaces
 * with those forms: the metaclass protocol's driver, and the end of the name's pending
 * state, before which {@code find-class} answers no class.
 *
 * <p>
 * A {@code defstruct} there is hoisted the same way ({@code .kb/defstruct.md}, "Below the
 * top level"): its functions are top-level definitions, so nothing runs where it stood,
 * and it answers its name.
 *
 * <p>
 * A {@code deftype} whose expansion is a literal type specifier is hoisted too: the
 * compile paths resolve a type at compile time.
 *
 * <p>
 * The initforms are inlined into top-level constructors and call sites. One that mentions
 * a variable or a function a form around the definition binds is closed over where the
 * definition stood: a global cell takes the closure there, each time the definition runs,
 * and the hoisted definition calls the cell.
 */
final class NestedClassDefinitions {

	/**
	 * {@code (%nested-class-defined ID)}: where hoisted definition {@code ID} ran. The
	 * definition walk replaces it with what runs there; no backend sees it.
	 */
	static final String MARKER = "%NESTED-CLASS-DEFINED";

	/** The cells of the forms closed over where a definition stood, numbered. */
	private static final String CELL_PREFIX = "%NESTED-FORM-";

	/** Operators whose body forms are evaluated in order, the last one's value theirs. */
	private static final Set<String> BODIES = Set.of(LispNames.PROGN, LispNames.LOCALLY, LispNames.EVAL_WHEN);

	/** Operators whose element 1 binds variables for the elements after it. */
	private static final Set<String> BINDERS = Set.of(LispNames.LET, LispNames.LET_STAR, LispNames.PROG,
			LispNames.PROG_STAR, LispNames.SYMBOL_MACROLET, LispNames.LAMBDA, LispNames.DOLIST, LispNames.DOTIMES,
			LispNames.DO, LispNames.DO_STAR, LispNames.MULTIPLE_VALUE_BIND, LispNames.DESTRUCTURING_BIND);

	/** The case family: element 1 is evaluated, every clause's first element is keys. */
	private static final Set<String> CASES = Set.of(LispNames.CASE, LispNames.ECASE, LispNames.CCASE,
			LispNames.TYPECASE, LispNames.ETYPECASE, LispNames.CTYPECASE);

	/** Words a {@code loop} binds the symbols after. */
	private static final Set<String> LOOP_BINDING_WORDS = Set.of("FOR", "AS", "WITH", "INTO", "USING");

	private final List<LispVal> hoisted = new ArrayList<>();

	private final Map<LispVal, Integer> ids = new IdentityHashMap<>();

	private final Set<String> classNames = new LinkedHashSet<>();

	private final Map<LispVal, LispVal> closedForms = new IdentityHashMap<>();

	/** The class definitions below the top-level form being walked, by identity. */
	private final Set<LispCons> definitions = Collections.newSetFromMap(new IdentityHashMap<>());

	private final Function<LispCons, @Nullable LispVal> refusal;

	private int cells;

	private NestedClassDefinitions(Function<LispCons, @Nullable LispVal> refusal) {
		this.refusal = refusal;
	}

	/**
	 * The names the forms around a place bind.
	 *
	 * @param variables the variables, and more: every symbol of a binding form's part
	 * @param functions the functions
	 */
	private record Scope(Set<String> variables, Set<String> functions) {

		static final Scope TOP_LEVEL = new Scope(Set.of(), Set.of());

		/** This scope with every symbol of the datum a variable. */
		Scope withVariables(LispVal datum) {
			Set<String> inner = new HashSet<>(this.variables);
			LispTrees.anyDatumNode(datum, node -> {
				if (node instanceof LispSymbol symbol && !symbol.isKeyword()) {
					inner.add(symbol.name());
				}
				return false;
			});
			return new Scope(inner, this.functions);
		}

		/** This scope with the functions a {@code flet} or {@code labels} defines. */
		Scope withFunctions(LispCons definitions) {
			Set<String> inner = new HashSet<>(this.functions);
			for (LispVal definition : definitions.toList()) {
				if (definition instanceof LispCons function && function.car() instanceof LispSymbol name) {
					inner.add(name.name());
				}
			}
			return new Scope(this.variables, inner);
		}

		/** Whether the form mentions a name of the scope outside quoted data. */
		boolean mentionedIn(LispVal form) {
			if (form instanceof LispSymbol symbol) {
				return this.variables.contains(symbol.name());
			}
			if (!(form instanceof LispCons cons) || (this.variables.isEmpty() && this.functions.isEmpty())) {
				return false;
			}
			LispVal cell = cons;
			if (cons.car() instanceof LispSymbol head) {
				if (LispNames.isQuote(head.name())) {
					return false;
				}
				if (this.functions.contains(head.name())
						|| (LispNames.FUNCTION.equals(head.name()) && cons.cdr() instanceof LispCons named
								&& named.car() instanceof LispSymbol name && this.functions.contains(name.name()))) {
					return true;
				}
				cell = cons.cdr();
			}
			while (cell instanceof LispCons c) {
				if (mentionedIn(c.car())) {
					return true;
				}
				cell = c.cdr();
			}
			return mentionedIn(cell);
		}

	}

	/**
	 * What {@link #split} made of a program.
	 *
	 * @param program the program, each nested definition hoisted ahead of its form
	 * @param ids each hoisted definition (by identity) to the id its marker carries
	 * @param marked the forms holding a marker, by identity
	 * @param classNames the names of the classes defined below the top level
	 * @param containers each hoisted definition (by identity) to the form it stood in
	 * @param closedForms each call of a cell in a hoisted definition (by identity) to the
	 * form the definition was written with
	 */
	record Split(List<LispVal> program, Map<LispVal, Integer> ids, Set<LispVal> marked, Set<String> classNames,
			Map<LispVal, LispVal> containers, Map<LispVal, LispVal> closedForms) {
	}

	/**
	 * Hoists every class definition below the top level of the program ahead of the
	 * top-level form it stood in, leaving a {@link #MARKER} in its place, followed by the
	 * class object ({@code define-condition}: the name) where the form's value is used.
	 * @param program the top-level forms
	 * @param refusal the form that stands for a definition no registry takes, which
	 * signals where the definition stood, or null for any other
	 * @return the program and what the walk needs to put the markers back
	 */
	static Split split(List<LispVal> program, Function<LispCons, @Nullable LispVal> refusal) {
		NestedClassDefinitions state = new NestedClassDefinitions(refusal);
		BitSet definers = SymbolCensus.of(program)
			.placesHolding(LispNames.DEFCLASS, LispNames.DEFINE_CONDITION, LispNames.DEFSTRUCT, LispNames.DEFTYPE);
		List<LispVal> out = null;
		Set<LispVal> marked = Collections.newSetFromMap(new IdentityHashMap<>());
		Map<LispVal, LispVal> containers = new IdentityHashMap<>();
		for (int i = 0; i < program.size(); i++) {
			LispVal form = program.get(i);
			int before = state.hoisted.size();
			LispVal rewritten = definers.get(i) && walksBelow(form) && state.findsClassDefinitions(form)
					? state.walk(form, Scope.TOP_LEVEL, false) : form;
			if (rewritten == form) {
				if (out != null) {
					out.add(form);
				}
				continue;
			}
			if (out == null) {
				out = new ArrayList<>(program.subList(0, i));
			}
			for (LispVal definition : state.hoisted.subList(before, state.hoisted.size())) {
				out.add(definition);
				containers.put(definition, rewritten);
			}
			out.add(rewritten);
			marked.add(rewritten);
		}
		return new Split(out == null ? program : out, state.ids, marked, state.classNames, containers,
				state.closedForms);
	}

	/**
	 * Replaces each {@link #MARKER} in a form the split marked with what its definition
	 * runs there.
	 * @param form the form
	 * @param runs the forms each definition runs where it stood, by id
	 * @return the form with every marker replaced
	 */
	static LispVal substitute(LispVal form, Map<Integer, List<LispVal>> runs) {
		return LispTrees.rebuildSpine(form, node -> {
			if (!(node instanceof LispCons cons)) {
				return node;
			}
			if (cons.car() instanceof LispSymbol head && LispNames.isQuote(head.name())) {
				return node;
			}
			Integer id = markerId(cons);
			if (id == null) {
				return null;
			}
			List<LispVal> run = runs.getOrDefault(id, List.of());
			return run.isEmpty() ? LispNil.INSTANCE : listOf(LispNames.PROGN, run);
		}, element -> substitute(element, runs));
	}

	/** The id of a {@code (%nested-class-defined ID)} marker, or null. */
	private static @Nullable Integer markerId(LispCons cons) {
		return cons.car() instanceof LispSymbol head && MARKER.equals(head.name()) && cons.cdr() instanceof LispCons arg
				&& arg.car() instanceof LispInteger id ? (int) id.value() : null;
	}

	/**
	 * Whether the walk looks below the top-level form: the definers whose parts are data
	 * or initforms have no class definition below them to run.
	 */
	private static boolean walksBelow(LispVal form) {
		if (!(form instanceof LispCons cons) || !(cons.car() instanceof LispSymbol head)) {
			return form instanceof LispCons;
		}
		return switch (head.name()) {
			case LispNames.DEFCLASS, LispNames.DEFINE_CONDITION, LispNames.DEFSTRUCT, LispNames.DEFTYPE,
					LispNames.DEFMACRO, LispNames.STRUCT_DEFINITION ->
				false;
			default -> !LispNames.isQuote(head.name());
		};
	}

	/**
	 * Finds the class definitions of a top-level form that are code: a lambda list or a
	 * binding headed by a variable named like a definer is none.
	 * @param form the form
	 * @return whether there is one
	 */
	private boolean findsClassDefinitions(LispVal form) {
		this.definitions.clear();
		if (LispTrees.anyCons(form, NestedClassDefinitions::isClassDefinition)) {
			CallSiteWalk.walk(form, (call, head) -> {
				if (!isClassDefinition(call)) {
					return null;
				}
				this.definitions.add(call);
				return call;
			});
		}
		return !this.definitions.isEmpty();
	}

	/** Whether one of them stands anywhere in the form: what the walk looks below. */
	private boolean holdsClassDefinition(LispVal form) {
		return LispTrees.anyCons(form, this.definitions::contains);
	}

	/**
	 * Whether the cons is a {@code defclass}/{@code define-condition} of the definition's
	 * shape -- a name, a superclass list and a slot list -- rather than a list a
	 * {@code case} clause or data spells with the operator's name.
	 */
	private static boolean isClassDefinition(LispCons cons) {
		if (isStructDefinition(cons) || isTypeDefinition(cons)) {
			return true;
		}
		if (!(cons.car() instanceof LispSymbol head)
				|| !(LispNames.DEFCLASS.equals(head.name()) || LispNames.DEFINE_CONDITION.equals(head.name()))
				|| !cons.isProperList()) {
			return false;
		}
		List<LispVal> parts = cons.toList();
		return parts.size() >= 4 && parts.get(1) instanceof LispSymbol name && !name.isKeyword()
				&& isProperListOf(parts.get(2), true) && isProperListOf(parts.get(3), false);
	}

	/**
	 * Whether the cons is a {@code deftype} whose expansion is a literal type specifier,
	 * which the definition walk registers: one of another shape stays where it stood, and
	 * the compile paths do not know its type.
	 */
	private static boolean isTypeDefinition(LispCons cons) {
		return cons.car() instanceof LispSymbol head && LispNames.DEFTYPE.equals(head.name())
				&& literalTypeExpansion(cons) != null;
	}

	/**
	 * The literal type specifier a {@code (deftype name () [doc] 'spec)} expands to, or
	 * null when the deftype has a non-empty lambda list or a non-literal body (which
	 * stays an unresolved specifier). The last body form's single {@code (quote spec)} is
	 * unwrapped; an optional leading docstring is skipped.
	 * @param cons the deftype expression
	 * @return the type specifier, or null
	 */
	static @Nullable LispVal literalTypeExpansion(LispCons cons) {
		List<LispVal> parts = cons.toList();
		// (deftype name () [doc] body): a name symbol, an empty lambda list, a literal
		// body. A parameterized lambda list would need the body evaluated per call.
		if (parts.size() < 4 || !(parts.get(1) instanceof LispSymbol) || !(parts.get(2) instanceof LispNil)) {
			return null;
		}
		LispVal body = parts.get(parts.size() - 1);
		if (body instanceof LispCons quoted && quoted.car() instanceof LispSymbol op
				&& LispNames.QUOTE.equals(op.name()) && quoted.cdr() instanceof LispCons rest) {
			return rest.car();
		}
		return null;
	}

	/**
	 * Whether the cons is a {@code defstruct} of the definition's shape: a name, or a
	 * name and options, ahead of the slots.
	 */
	private static boolean isStructDefinition(LispCons cons) {
		return cons.car() instanceof LispSymbol head && LispNames.DEFSTRUCT.equals(head.name()) && cons.isProperList()
				&& cons.cdr() instanceof LispCons rest && structName(rest.car()) != null;
	}

	/** The name a {@code defstruct}'s name-and-options part gives, or null. */
	private static @Nullable LispSymbol structName(LispVal nameAndOptions) {
		LispVal name = nameAndOptions instanceof LispCons header && header.isProperList() ? header.car()
				: nameAndOptions;
		return name instanceof LispSymbol symbol && !(name instanceof LispNil) ? symbol : null;
	}

	private static boolean isProperListOf(LispVal list, boolean symbols) {
		if (list instanceof LispNil) {
			return true;
		}
		if (!(list instanceof LispCons cons) || !cons.isProperList()) {
			return false;
		}
		return !symbols || cons.toList().stream().allMatch(LispSymbol.class::isInstance);
	}

	/**
	 * Rewrites one form: the class definitions below it hoisted, each replaced by its
	 * marker.
	 * @param form the form
	 * @param scope what the forms around it bind
	 * @param used whether its value is used
	 * @return the rewritten form, the form itself when nothing below it changed
	 */
	private LispVal walk(LispVal form, Scope scope, boolean used) {
		if (!(form instanceof LispCons cons) || !cons.isProperList() || !holdsClassDefinition(form)) {
			return form;
		}
		if (this.definitions.contains(cons)) {
			return hoist(cons, scope, used);
		}
		List<LispVal> parts = cons.toList();
		if (!(cons.car() instanceof LispSymbol head)) {
			return rebuilt(cons, parts, walkAll(parts, 0, scope));
		}
		String op = head.name();
		if (LispNames.isQuote(op) || LispNames.DECLARE.equals(op)) {
			return form;
		}
		List<LispVal> walked;
		if (BODIES.contains(op) || LispNames.BLOCK_INTERNAL.equals(op)) {
			walked = walkBody(parts, LispNames.EVAL_WHEN.equals(op) ? 2 : 1, scope, used);
		}
		else if (LispNames.WHEN.equals(op) || LispNames.UNLESS.equals(op) || LispNames.BLOCK.equals(op)
				|| LispNames.UNWIND_PROTECT.equals(op) || LispNames.WHILE.equals(op)) {
			walked = walkBody(parts, 2, scope, used && !LispNames.WHILE.equals(op));
			if (!LispNames.BLOCK.equals(op) && parts.size() > 1) {
				walked.set(1, walk(parts.get(1), scope, LispNames.UNWIND_PROTECT.equals(op) ? used : true));
			}
		}
		else if (LispNames.IF.equals(op)) {
			walked = new ArrayList<>(parts);
			for (int i = 1; i < parts.size(); i++) {
				walked.set(i, walk(parts.get(i), scope, i == 1 || used));
			}
		}
		else if (LispNames.COND.equals(op)) {
			walked = new ArrayList<>(parts);
			for (int i = 1; i < parts.size(); i++) {
				walked.set(i, walkClause(parts.get(i), scope, used, true));
			}
		}
		else if (CASES.contains(op) || LispNames.HANDLER_CASE.equals(op) || LispNames.RESTART_CASE.equals(op)) {
			walked = new ArrayList<>(parts);
			if (parts.size() > 1) {
				walked.set(1, walk(parts.get(1), scope, true));
			}
			for (int i = 2; i < parts.size(); i++) {
				walked.set(i, CASES.contains(op) ? walkClause(parts.get(i), scope, used, false)
						: walkHandlerClause(parts.get(i), scope, used));
			}
		}
		else if (LispNames.TAGBODY.equals(op)) {
			walked = walkBody(parts, 1, scope, false);
		}
		else if (BINDERS.contains(op) || op.startsWith("WITH-")) {
			walked = walkBinder(op, parts, scope, used);
		}
		else if (LispNames.FUNCTION.equals(op)) {
			walked = walkAll(parts, 0, scope);
		}
		else if (LispNames.DEFUN.equals(op) || LispNames.DEFMETHOD.equals(op) || ":METHOD".equals(op)) {
			// A defgeneric's (:method ...) option has no name ahead of its qualifiers.
			walked = walkFunctionBody(parts, ":METHOD".equals(op) ? 1 : 2, scope);
		}
		else if (LispNames.FLET.equals(op) || LispNames.LABELS.equals(op) || LispNames.MACROLET.equals(op)) {
			LispCons definitions = parts.size() > 1 && parts.get(1) instanceof LispCons list && list.isProperList()
					? list : null;
			Scope inner = definitions == null || LispNames.MACROLET.equals(op) ? scope
					: scope.withFunctions(definitions);
			walked = walkBody(parts, 2, inner, used);
			if (definitions != null) {
				Scope defining = LispNames.LABELS.equals(op) ? inner : scope;
				List<LispVal> local = new ArrayList<>();
				for (LispVal definition : definitions.toList()) {
					local.add(definition instanceof LispCons function && function.isProperList()
							? rebuilt(function, function.toList(), walkLambda(function.toList(), 1, defining))
							: definition);
				}
				walked.set(1, rebuilt(definitions, definitions.toList(), local));
			}
		}
		else if (LispNames.LOOP.equals(op)) {
			Scope inner = scope;
			for (int i = 1; i + 1 < parts.size(); i++) {
				if (parts.get(i) instanceof LispSymbol word && LOOP_BINDING_WORDS.contains(memberOf(word))) {
					inner = inner.withVariables(parts.get(i + 1));
				}
			}
			walked = walkAll(parts, 1, inner);
		}
		else {
			walked = walkAll(parts, 1, scope);
		}
		return rebuilt(cons, parts, walked);
	}

	/** Every element from {@code from}, each a form whose value is used. */
	private List<LispVal> walkAll(List<LispVal> parts, int from, Scope scope) {
		List<LispVal> walked = new ArrayList<>(parts);
		for (int i = from; i < parts.size(); i++) {
			walked.set(i, walk(parts.get(i), scope, true));
		}
		return walked;
	}

	/** A body from {@code from}: the last form's value is the body's. */
	private List<LispVal> walkBody(List<LispVal> parts, int from, Scope scope, boolean used) {
		List<LispVal> walked = new ArrayList<>(parts);
		for (int i = from; i < parts.size(); i++) {
			walked.set(i, walk(parts.get(i), scope, used && i == parts.size() - 1));
		}
		return walked;
	}

	/**
	 * A {@code cond} clause (its test evaluated) or a case-family clause (its keys not).
	 */
	private LispVal walkClause(LispVal clause, Scope scope, boolean used, boolean test) {
		if (!(clause instanceof LispCons cons) || !cons.isProperList()) {
			return clause;
		}
		List<LispVal> parts = cons.toList();
		List<LispVal> walked = walkBody(parts, 1, scope, used);
		if (test) {
			walked.set(0, walk(parts.get(0), scope, true));
		}
		return rebuilt(cons, parts, walked);
	}

	/**
	 * A {@code handler-case} or {@code restart-case} clause:
	 * {@code (type (var...) body...)}.
	 */
	private LispVal walkHandlerClause(LispVal clause, Scope scope, boolean used) {
		if (!(clause instanceof LispCons cons) || !cons.isProperList()) {
			return clause;
		}
		List<LispVal> parts = cons.toList();
		Scope inner = parts.size() > 1 ? scope.withVariables(parts.get(1)) : scope;
		return rebuilt(cons, parts, walkBody(parts, 2, inner, used));
	}

	/**
	 * A form whose element 1 binds: what it binds is every symbol there (a binding's
	 * initial value form among them, which only makes a cell of a form needing none), and
	 * the elements after it are its body.
	 */
	private List<LispVal> walkBinder(String op, List<LispVal> parts, Scope scope, boolean used) {
		if (parts.size() < 2) {
			return new ArrayList<>(parts);
		}
		Scope inner = scope.withVariables(parts.get(1));
		boolean iterates = LispNames.DOLIST.equals(op) || LispNames.DOTIMES.equals(op) || LispNames.DO.equals(op)
				|| LispNames.DO_STAR.equals(op) || LispNames.PROG.equals(op) || LispNames.PROG_STAR.equals(op);
		boolean valueForm = LispNames.MULTIPLE_VALUE_BIND.equals(op) || LispNames.DESTRUCTURING_BIND.equals(op);
		List<LispVal> walked = walkBody(parts, valueForm ? 3 : 2, inner, used && !iterates);
		walked.set(1, walk(parts.get(1), inner, true));
		if (valueForm && parts.size() > 2) {
			walked.set(2, walk(parts.get(2), scope, true));
		}
		return walked;
	}

	/**
	 * {@code (defun name lambda-list body...)}, a method's qualifiers ahead of its lambda
	 * list: the body returns the value.
	 */
	private List<LispVal> walkFunctionBody(List<LispVal> parts, int from, Scope scope) {
		int listAt = from;
		while (listAt < parts.size()
				&& !(parts.get(listAt) instanceof LispCons || parts.get(listAt) instanceof LispNil)) {
			listAt++;
		}
		return walkLambda(parts, listAt, scope);
	}

	/** A lambda list at {@code listAt} and the body after it, the parameters bound. */
	private List<LispVal> walkLambda(List<LispVal> parts, int listAt, Scope scope) {
		if (listAt >= parts.size()) {
			return new ArrayList<>(parts);
		}
		Scope inner = scope.withVariables(parts.get(listAt));
		List<LispVal> walked = walkBody(parts, listAt + 1, inner, true);
		walked.set(listAt, walk(parts.get(listAt), inner, true));
		return walked;
	}

	/**
	 * Hoists one definition: the forms that close over the scope for it stay where it
	 * stood, a class definition's marker after them, and the definition's value where it
	 * is used.
	 */
	private LispVal hoist(LispCons definition, Scope scope, boolean used) {
		LispVal refused = this.refusal.apply(definition);
		if (refused != null) {
			return refused;
		}
		if (isTypeDefinition(definition)) {
			// What a type is, is known at compile time: the definition registers it,
			// and only its value is left where it stood.
			this.hoisted.add(definition);
			return used ? quotedName(definition, definition.toList().get(1)) : LispNil.INSTANCE;
		}
		List<LispVal> forms = new ArrayList<>();
		LispCons closed = replacingLaterForms(definition, new LaterForms() {
			@Override
			public LispVal form(LispVal form, List<LispVal> parameters) {
				if (!scope.mentionedIn(form)) {
					return form;
				}
				LispVal call = cellCall(listOf(LispNames.LAMBDA, List.of(listOf(parameters), form)), parameters, forms);
				NestedClassDefinitions.this.closedForms.put(call, form);
				return call;
			}

			@Override
			public LispVal function(LispVal function, int arity) {
				LispVal value = function instanceof LispSymbol ? listOf(LispNames.FUNCTION, List.of(function))
						: function;
				return scope.mentionedIn(value) ? calling(arity, arguments -> cellCall(value, arguments, forms))
						: function;
			}
		});
		this.hoisted.add(closed);
		LispVal name = definition.toList().get(1);
		if (isStructDefinition(definition)) {
			// What it defines are top-level functions: nothing else runs where it stood.
			name = java.util.Objects.requireNonNull(structName(name));
		}
		else {
			int id = this.ids.size() + 1;
			this.ids.put(closed, id);
			this.classNames.add(((LispSymbol) name).name());
			forms.add(listOf(MARKER, List.of(new LispInteger(id))));
		}
		if (used) {
			LispVal quoted = quotedName(definition, name);
			forms.add(LispNames.DEFCLASS.equals(((LispSymbol) definition.car()).name())
					? listOf(LispNames.FIND_CLASS, List.of(quoted)) : quoted);
		}
		return forms.isEmpty() ? LispNil.INSTANCE : forms.size() == 1 ? forms.get(0) : listOf(LispNames.PROGN, forms);
	}

	private static LispVal quotedName(LispCons definition, LispVal name) {
		return SourceProvenance.inherit(definition, (LispCons) listOf(LispNames.QUOTE, List.of(name)));
	}

	/** The call of a new cell, which {@code forms} set to the function. */
	private LispVal cellCall(LispVal function, List<LispVal> arguments, List<LispVal> forms) {
		this.cells++;
		LispSymbol cell = new LispSymbol(CELL_PREFIX + this.cells + "%");
		this.hoisted.add(listOf(LispNames.DEFVAR, List.of(cell, LispNil.INSTANCE)));
		forms.add(listOf(LispNames.SETQ, List.of(cell, function)));
		return callOf(cell, arguments);
	}

	/** Whether the form is the call of a cell. */
	static boolean isCellCall(LispVal form) {
		return form instanceof LispCons cons && cons.car() instanceof LispSymbol head
				&& LispNames.FUNCALL.equals(head.name()) && cons.cdr() instanceof LispCons rest
				&& rest.car() instanceof LispSymbol cell && cell.name().startsWith(CELL_PREFIX);
	}

	/** {@code (funcall function argument...)}. */
	private static LispVal callOf(LispVal function, List<LispVal> arguments) {
		List<LispVal> call = new ArrayList<>(List.of(function));
		call.addAll(arguments);
		return listOf(LispNames.FUNCALL, call);
	}

	/**
	 * A lambda of {@code arity} parameters whose body is what {@code body} makes of them.
	 */
	private static LispVal calling(int arity, java.util.function.Function<List<LispVal>, LispVal> body) {
		List<LispVal> parameters = new ArrayList<>();
		for (int i = 0; i < arity; i++) {
			parameters.add(new LispSymbol("%a" + i));
		}
		return listOf(LispNames.LAMBDA, List.of(listOf(parameters), body.apply(parameters)));
	}

	/**
	 * A lambda of {@code arity} parameters calling the function a variable holds: what
	 * names a function where a definition takes no variable.
	 */
	static LispVal callingVariable(LispSymbol variable, int arity) {
		return calling(arity, arguments -> callOf(variable, arguments));
	}

	/** What stands for the forms of a definition that are evaluated after it. */
	interface LaterForms {

		/**
		 * A slot's initform, a default initarg or a default in a constructor's lambda
		 * list.
		 * @param form the form as written
		 * @param parameters the variables bound where it is evaluated
		 */
		LispVal form(LispVal form, List<LispVal> parameters);

		/**
		 * The function a condition's {@code :report} or a structure's print option names.
		 * @param function a function name, a lambda expression or a string
		 * @param arity the number of arguments it is called with
		 */
		LispVal function(LispVal function, int arity);

	}

	/**
	 * A {@code defclass}, {@code define-condition} or {@code defstruct} with the forms of
	 * it that are evaluated after it replaced.
	 * @param definition the definition
	 * @param later what stands for each
	 * @return the definition, itself when nothing was replaced
	 */
	static LispCons replacingLaterForms(LispCons definition, LaterForms later) {
		if (isStructDefinition(definition)) {
			return mapped(definition,
					(part, i) -> i == 0 ? part
							: i > 1 ? replacingInitform(part, later)
									: part instanceof LispCons header && header.isProperList() ? mapped(header,
											(option, j) -> j == 0 ? option : replacingStructOption(option, later))
											: part);
		}
		return mapped(definition,
				(part, i) -> i < 3 || !(part instanceof LispCons list) || !list.isProperList() ? part : i == 3
						? mapped(list,
								(slot, j) -> slot instanceof LispCons spec && spec.isProperList()
										? replacingPlist(spec, ":INITFORM", later) : slot)
						: replacingClassOption(list, later));
	}

	private static LispVal replacingClassOption(LispCons option, LaterForms later) {
		return switch (option.car() instanceof LispSymbol key ? key.name() : "") {
			case ":DEFAULT-INITARGS" -> replacingPlist(option, null, later);
			case ":REPORT" -> mapped(option, (part, i) -> i == 1 ? later.function(part, 2) : part);
			default -> option;
		};
	}

	/**
	 * The plist after the list's first element, each value (of the key alone, if any)
	 * replaced.
	 */
	private static LispCons replacingPlist(LispCons list, @Nullable String key, LaterForms later) {
		List<LispVal> parts = list.toList();
		return mapped(list,
				(part, i) -> i > 0 && i % 2 == 0
						&& (key == null || (parts.get(i - 1) instanceof LispSymbol name && key.equals(name.name())))
								? later.form(part, List.of()) : part);
	}

	/** A structure's {@code (slot initform option...)}. */
	private static LispVal replacingInitform(LispVal slot, LaterForms later) {
		return slot instanceof LispCons spec && spec.isProperList()
				? mapped(spec, (part, i) -> i == 1 ? later.form(part, List.of()) : part) : slot;
	}

	private static LispVal replacingStructOption(LispVal option, LaterForms later) {
		if (!(option instanceof LispCons cons) || !cons.isProperList() || !(cons.car() instanceof LispSymbol key)) {
			return option;
		}
		return switch (key.name()) {
			case ":INCLUDE" -> mapped(cons, (part, i) -> i > 1 ? replacingInitform(part, later) : part);
			case ":CONSTRUCTOR" ->
				mapped(cons, (part, i) -> i == 2 && part instanceof LispCons lambdaList && lambdaList.isProperList()
						? replacingDefaults(lambdaList, later) : part);
			case ":PRINT-FUNCTION" -> mapped(cons, (part, i) -> i == 1 ? later.function(part, 3) : part);
			case ":PRINT-OBJECT" -> mapped(cons, (part, i) -> i == 1 ? later.function(part, 2) : part);
			default -> option;
		};
	}

	/** A constructor's lambda list: a default sees the parameters ahead of it. */
	private static LispVal replacingDefaults(LispCons lambdaList, LaterForms later) {
		List<LispVal> before = new ArrayList<>();
		return mapped(lambdaList, (parameter, i) -> {
			if (!(parameter instanceof LispCons cons) || !cons.isProperList()) {
				if (parameter instanceof LispSymbol symbol && !symbol.name().startsWith("&")) {
					before.add(symbol);
				}
				return parameter;
			}
			LispCons replaced = mapped(cons, (part, j) -> j == 1 ? later.form(part, List.copyOf(before)) : part);
			List<LispVal> parts = cons.toList();
			before.add(parts.get(0) instanceof LispCons keyed && keyed.cdr() instanceof LispCons named ? named.car()
					: parts.get(0));
			if (parts.size() > 2) {
				before.add(parts.get(2));
			}
			return replaced;
		});
	}

	/**
	 * The proper list with each element mapped with its index, itself when none changed.
	 */
	private static LispCons mapped(LispCons list, java.util.function.BiFunction<LispVal, Integer, LispVal> element) {
		List<LispVal> parts = list.toList();
		List<LispVal> mapped = new ArrayList<>();
		for (int i = 0; i < parts.size(); i++) {
			mapped.add(element.apply(parts.get(i), i));
		}
		return (LispCons) rebuilt(list, parts, mapped);
	}

	private static String memberOf(LispSymbol symbol) {
		String name = symbol.name();
		int colon = name.lastIndexOf(':');
		return colon < 0 ? name : name.substring(colon + 1);
	}

	/** The cons rebuilt from the walked elements, itself when none changed. */
	private static LispVal rebuilt(LispCons cons, List<LispVal> parts, List<LispVal> walked) {
		for (int i = 0; i < parts.size(); i++) {
			if (parts.get(i) != walked.get(i)) {
				return SourceProvenance.inherit(cons, listOf(walked));
			}
		}
		return cons;
	}

	private static LispVal listOf(String head, List<LispVal> elements) {
		List<LispVal> all = new ArrayList<>();
		all.add(new LispSymbol(head));
		all.addAll(elements);
		return listOf(all);
	}

	private static LispVal listOf(List<LispVal> elements) {
		LispVal list = LispNil.INSTANCE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			list = new LispCons(elements.get(i), list);
		}
		return list;
	}

}
